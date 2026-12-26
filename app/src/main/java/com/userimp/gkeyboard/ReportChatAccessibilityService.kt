package com.userimp.gkeyboard

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque

/**
 * KSG Observer's own event-driven collector.
 *
 * It reads only text exposed through Android Accessibility. It does not use OCR,
 * screenshots, overlays, screen coordinates or a continuously running scan loop.
 */
class ReportChatAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var scanQueued = false
    private var lastScanAt = 0L
    private var lastSnapshot = ""
    private val gamePackages = mutableSetOf<String>()
    private var activeGamePackage: String? = null
    private var playSessionStartedAt = 0L

    private var antiMpOverlay: AntiMpCrossView? = null
    private var antiMpWindowParams: WindowManager.LayoutParams? = null
    private var antiMpPrefsListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    private val antiMpWindowManager by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private val playtimeTick = object : Runnable {
        override fun run() {
            if (activeGamePackage == null || playSessionStartedAt <= 0L) return
            val now = System.currentTimeMillis()
            ActivityStats.addPlaytime(this@ReportChatAccessibilityService, playSessionStartedAt, now)
            playSessionStartedAt = now
            mainHandler.postDelayed(this, PLAYTIME_FLUSH_MS)
        }
    }

    private val scanRunnable = Runnable {
        scanQueued = false
        val now = SystemClock.uptimeMillis()
        if (now - lastScanAt < MIN_SCAN_GAP_MS) {
            scheduleScan(MIN_SCAN_GAP_MS - (now - lastScanAt))
            return@Runnable
        }
        lastScanAt = now
        scanActiveWindow()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        resolveGamePackages()
        val current = rootInActiveWindow?.packageName?.toString()
        if (current != null && current in gamePackages) startGameSession(current)
        registerAntiMpPreferences()
        updateAntiMpOverlay()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val eventPackage = event.packageName?.toString().orEmpty()
        if (eventPackage != packageName && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            updateGameForeground(eventPackage)
        } else if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            val foregroundPackage = rootInActiveWindow?.packageName?.toString().orEmpty()
            if (foregroundPackage.isNotBlank() && foregroundPackage != packageName) {
                updateGameForeground(foregroundPackage)
            }
        }
        if (eventPackage == packageName) return
        captureRequestedAccessibilitySnapshot(eventPackage, event.eventType)
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> scheduleScan(EVENT_DEBOUNCE_MS)
            else -> Unit
        }
    }

    /**
     * One-shot diagnostic capture requested from Anti-MP settings.
     * Captures only the next event from the game, then stops immediately.
     */
    private fun captureRequestedAccessibilitySnapshot(eventPackage: String, eventType: Int) {
        val prefs = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
        val requested = prefs.getString("accessibility_diag_request", "").orEmpty()
        if (requested.isBlank() || eventPackage.isBlank() || eventPackage == packageName) return
        val selectedWindow = findExternalApplicationWindow() ?: return
        val root = selectedWindow
        try {
            val output = StringBuilder()
            output.append("Состояние: ").append(requested).append('\n')
            output.append("Пакет события: ").append(eventPackage).append('\n')
            output.append("Пакет игрового окна: ").append(root.packageName ?: "—").append('\n')
            output.append("Доступные окна: ").append(describeAccessibilityWindows()).append('\n')
            output.append("Событие: ").append(eventType).append('\n')
            output.append("Корневой класс: ").append(root.className ?: "—").append('\n')
            val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
            queue.add(root to 0)
            var visited = 0
            while (queue.isNotEmpty() && visited < 140 && output.length < 14000) {
                val (node, depth) = queue.removeFirst()
                visited++
                try {
                    val bounds = android.graphics.Rect()
                    node.getBoundsInScreen(bounds)
                    val text = node.text?.toString().orEmpty().replace('\n', ' ').take(100)
                    val desc = node.contentDescription?.toString().orEmpty().replace('\n', ' ').take(100)
                    val viewId = if (Build.VERSION.SDK_INT >= 18) node.viewIdResourceName.orEmpty() else ""
                    output.append("\n".repeat(1))
                        .append("  ".repeat(depth))
                        .append("#").append(visited)
                        .append(" ").append(node.className ?: "?")
                        .append(" id=").append(viewId.ifBlank { "—" })
                        .append(" text=").append(text.ifBlank { "—" })
                        .append(" desc=").append(desc.ifBlank { "—" })
                        .append(" click=").append(node.isClickable)
                        .append(" edit=").append(node.isEditable)
                        .append(" enabled=").append(node.isEnabled)
                        .append(" focus=").append(node.isFocused)
                        .append(" bounds=").append(bounds.flattenToString())
                    if (depth < 12) {
                        for (i in 0 until node.childCount) {
                            node.getChild(i)?.let { queue.add(it to depth + 1) }
                        }
                    }
                } finally {
                    if (node !== root) node.recycle()
                }
            }
            while (queue.isNotEmpty()) queue.removeFirst().first.recycle()
            prefs.edit()
                .putString("accessibility_diag_last_snapshot", output.toString())
                .putString("accessibility_diag_last_label", requested)
                .putLong("accessibility_diag_last_at", System.currentTimeMillis())
                .putString("accessibility_diag_request", "")
                .apply()
            mainHandler.post {
                Toast.makeText(this, "Диагностика «$requested» сохранена", Toast.LENGTH_SHORT).show()
            }
        } catch (_: Exception) {
            prefs.edit().putString("accessibility_diag_request", "").apply()
        } finally {
            root.recycle()
        }
    }

    /**
     * rootInActiveWindow may point to KSG or System UI while an IME/overlay is
     * visible. Inspect interactive windows and select an external application
     * window instead. Prefer a package already identified as Grand Mobile.
     */
    private fun findExternalApplicationWindow(): AccessibilityNodeInfo? {
        if (Build.VERSION.SDK_INT < 21) return rootInActiveWindow
        val candidates = mutableListOf<Triple<AccessibilityNodeInfo, String, Boolean>>()
        try {
            for (window in windows) {
                if (window.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val node = window.root ?: continue
                val pkg = node.packageName?.toString().orEmpty()
                val isSystem = pkg.isBlank() || pkg == packageName ||
                    pkg == "com.android.systemui" ||
                    pkg.startsWith("com.android.inputmethod") ||
                    pkg.startsWith("com.google.android.inputmethod") ||
                    pkg.startsWith("com.miui.") ||
                    pkg.startsWith("com.swiftkey")
                if (isSystem) {
                    node.recycle()
                    continue
                }
                candidates.add(Triple(node, pkg, window.isActive))
            }
        } catch (_: Exception) {
            candidates.forEach { it.first.recycle() }
            return null
        }
        if (candidates.isEmpty()) return null
        // AccessibilityNodeInfo has no isActive property; activity belongs to its window.
        // Prefer a known Grand Mobile package, then the active application window.
        val selected = candidates.firstOrNull { it.second in gamePackages }
            ?: candidates.firstOrNull { it.third }
            ?: candidates.first()
        candidates.forEach { if (it.first !== selected.first) it.first.recycle() }
        return selected.first
    }

    private fun describeAccessibilityWindows(): String {
        if (Build.VERSION.SDK_INT < 21) return "API ниже 21"
        return try {
            windows.joinToString("; ") { window ->
                val node = window.root
                val pkg = node?.packageName?.toString().orEmpty().ifBlank { "—" }
                node?.recycle()
                "type=${window.type}, active=${window.isActive}, focused=${window.isFocused}, package=$pkg"
            }.take(2000).ifBlank { "нет окон" }
        } catch (e: Exception) {
            "ошибка списка окон: ${e.javaClass.simpleName}"
        }
    }

    private fun updateGameForeground(appPackage: String) {
        if (appPackage.isBlank() || appPackage == packageName) return
        if (appPackage in gamePackages) {
            startGameSession(appPackage)
            updateAntiMpOverlay()
            return
        }
        if (appPackage == "com.android.systemui" ||
            appPackage.startsWith("com.android.inputmethod") ||
            appPackage.startsWith("com.google.android.inputmethod") ||
            appPackage.startsWith("com.miui.") ||
            appPackage.startsWith("com.swiftkey")
        ) return
        if (activeGamePackage != null) stopGameSession()
        updateAntiMpOverlay()
    }

    private fun resolveGamePackages() {
        try {
            @Suppress("DEPRECATION")
            val apps = packageManager.getInstalledApplications(0)
            apps.forEach { app ->
                val label = packageManager.getApplicationLabel(app).toString().lowercase(java.util.Locale.ROOT)
                val pkg = app.packageName.lowercase(java.util.Locale.ROOT)
                if (label.contains("grand mobile") || label.contains("гранд мобайл") ||
                    pkg.contains("grandmobile") || pkg.contains("grand_mobile")
                ) gamePackages.add(app.packageName)
            }
        } catch (_: Exception) {
            // Do not count unrelated applications if package visibility is restricted.
        }
    }

    private fun startGameSession(appPackage: String) {
        if (activeGamePackage == appPackage) return
        stopGameSession()
        activeGamePackage = appPackage
        playSessionStartedAt = System.currentTimeMillis()
        mainHandler.removeCallbacks(playtimeTick)
        mainHandler.postDelayed(playtimeTick, PLAYTIME_FLUSH_MS)
    }

    private fun stopGameSession() {
        mainHandler.removeCallbacks(playtimeTick)
        if (activeGamePackage != null && playSessionStartedAt > 0L) {
            ActivityStats.addPlaytime(this, playSessionStartedAt, System.currentTimeMillis())
        }
        activeGamePackage = null
        playSessionStartedAt = 0L
    }

    private fun scheduleScan(delay: Long) {
        if (scanQueued) return
        scanQueued = true
        mainHandler.postDelayed(scanRunnable, delay)
    }

    private data class VisibleText(
        val text: String,
        val top: Int,
        val centerY: Int,
        val left: Int
    )

    private fun scanActiveWindow() {
        val root = rootInActiveWindow ?: return
        val visibleText = ArrayList<VisibleText>()
        try {
            collectVisibleText(root, visibleText)
        } finally {
            @Suppress("DEPRECATION")
            root.recycle()
        }

        if (visibleText.isEmpty()) return
        // Accessibility traversal order is not visual order. Sort by screen
        // row and then left edge so a chat timestamp is placed before its
        // message even when Android exposes them as separate nodes.
        visibleText.sortWith(
            compareBy<VisibleText> { it.centerY }
                .thenBy { it.top }
                .thenBy { it.left }
        )
        val lines = visibleText.map { it.text }
        captureVisiblePlayerNames(lines)
        val signature = lines.joinToString("\n")
        if (signature == lastSnapshot) return
        lastSnapshot = signature
        processCandidates(lines)
    }

    /**
     * Cache explicit Nick[ID] chat headers. Accessibility may expose the
     * nickname, bracketed ID and message as separate adjacent text nodes, so
     * inspect short joined windows as well as individual lines.
     */
    private fun captureVisiblePlayerNames(lines: List<String>) {
        val candidates = LinkedHashSet<String>()
        candidates.addAll(lines.map { it.trim() }.filter { it.isNotEmpty() })
        for (start in lines.indices) {
            val joined = StringBuilder()
            for (end in start until minOf(lines.size, start + MAX_JOINED_LINES)) {
                if (joined.isNotEmpty()) joined.append(' ')
                joined.append(lines[end].trim())
                candidates.add(joined.toString())
            }
        }

        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val editor = prefs.edit()
        var changed = false
        for (candidate in candidates) {
            for (match in PLAYER_HEADER_PARTS.findAll(candidate)) {
                val nick = match.groupValues[1].trim()
                val playerId = match.groupValues[2].trim()
                if (nick.isBlank() || playerId.isBlank()) continue
                val previousNick = prefs.getString("spec_nick_$playerId", "").orEmpty()
                val previousSeen = prefs.getLong("spec_nick_seen_$playerId", 0L)
                if (previousNick != nick || now - previousSeen >= 60_000L) {
                    editor.putString("spec_nick_$playerId", nick)
                        .putLong("spec_nick_seen_$playerId", now)
                    changed = true
                }
            }
        }
        if (changed) editor.apply()
    }

    /**
     * Bounded breadth-first traversal. Keep screen bounds with each text node:
     * the accessibility tree's traversal order is not guaranteed to match
     * the order in which chat lines are rendered.
     */
    private fun collectVisibleText(root: AccessibilityNodeInfo, out: MutableList<VisibleText>) {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES && out.size < MAX_TEXT_ITEMS) {
            val (node, depth) = queue.removeFirst()
            visited++
            try {
                val bounds = android.graphics.Rect()
                node.getBoundsInScreen(bounds)
                node.text?.toString()?.let { addTextParts(it, bounds, out) }
                node.contentDescription?.toString()?.let { addTextParts(it, bounds, out) }
                if (depth < MAX_DEPTH) {
                    for (index in 0 until node.childCount) {
                        val child = node.getChild(index) ?: continue
                        queue.add(child to depth + 1)
                    }
                }
            } finally {
                if (node !== root) {
                    @Suppress("DEPRECATION")
                    node.recycle()
                }
            }
        }
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst().first
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    private fun addTextParts(value: String, bounds: android.graphics.Rect, out: MutableList<VisibleText>) {
        value.lineSequence()
            .map { it.replace('\u00a0', ' ').trim() }
            .filter { it.isNotEmpty() }
            .forEach {
                if (out.size < MAX_TEXT_ITEMS) {
                    out.add(VisibleText(it, bounds.top, bounds.centerY(), bounds.left))
                }
            }
    }

    /**
     * Game chat may expose the nickname, message and report marker as
     * separate accessibility nodes. Build short adjacent windows, then apply
     * our exact report signature; ordinary chat lines remain ignored.
     */
    private fun processCandidates(lines: List<String>) {
        val candidates = LinkedHashSet<String>()
        candidates.addAll(lines)
        for (start in lines.indices) {
            val joined = StringBuilder()
            for (end in start until minOf(lines.size, start + MAX_JOINED_LINES)) {
                // Never merge two separate chat messages into one report.
                // Accessibility may split a single report across nodes, but a
                // new "Nick[ID]:" header (optionally preceded by time) starts
                // a new message and must terminate the current join window.
                if (end > start && PLAYER_LINE_START.containsMatchIn(lines[end])) break
                if (joined.isNotEmpty()) joined.append(' ')
                joined.append(lines[end])
                candidates.add(joined.toString())
            }
        }

        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val stored = try {
            JSONArray(prefs.getString(KEY, "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }

        // Migrate old raw-string fingerprints and remove duplicates already
        // accumulated in the saved list. Time is deliberately not part of identity.
        val known = HashSet<String>()
        val cleanedStored = JSONArray()
        for (index in 0 until stored.length()) {
            val item = stored.optJSONObject(index) ?: continue
            val nick = item.optString("nick")
            val playerId = item.optString("player_id")
            val message = item.optString("message")
            val reportCount = item.optInt("report_count", -1)
            val fingerprint = if (nick.isNotBlank() && playerId.isNotBlank() &&
                message.isNotBlank() && reportCount >= 0
            ) {
                reportFingerprint(nick, playerId, message, reportCount)
            } else {
                fingerprintFromRaw(item.optString("raw"))
            }
            if (fingerprint.isBlank() || !known.add(fingerprint)) continue
            cleanedStored.put(item)
        }

        val legacyKnown = prefs.getStringSet(KEY_KNOWN, emptySet()) ?: emptySet()
        for (savedFingerprint in legacyKnown) {
            // Current builds store the stable fingerprint as a JSON object.
            // Older builds may still contain the original raw chat line.
            val migrated = fingerprintFromSaved(savedFingerprint)
            if (migrated.isNotBlank()) known.add(migrated)
        }

        var changed = cleanedStored.length() != stored.length()
        for (candidate in candidates) {
            val raw = candidate.trim()
            if (raw.isBlank() || raw.length > MAX_REPORT_LENGTH) continue
            val match = PLAYER_REPORT.matchEntire(raw) ?: continue
            val nick = match.groupValues[2]
            val playerId = match.groupValues[3]
            val message = match.groupValues[4].trim()
            val reportCount = match.groupValues[5].toIntOrNull() ?: continue
            if (message.isBlank()) continue
            if (EXCLUDED_PREFIXES.any { raw.startsWith(it, ignoreCase = true) }) continue

            // Only use the timestamp read from the game chat itself.
            // Never substitute the phone's local clock: it may use another timezone.
            val embeddedTime = match.groupValues[1].trim()
            val adjacentTime = if (embeddedTime.isEmpty()) {
                val startIndex = lines.indexOfFirst { line ->
                    raw == line || raw.startsWith(line)
                }
                if (startIndex > 0) {
                    (startIndex - 1 downTo maxOf(0, startIndex - 3))
                        .firstNotNullOfOrNull { index ->
                            CHAT_TIME.matchEntire(lines[index])?.value
                        }.orEmpty()
                } else ""
            } else ""
            val displayTime = embeddedTime.ifEmpty { adjacentTime }
            val capturedAt = System.currentTimeMillis()

            val fingerprint = reportFingerprint(nick, playerId, message, reportCount)
            if (!known.add(fingerprint)) continue

            cleanedStored.put(JSONObject().apply {
                put("raw", raw)
                put("nick", nick)
                put("player_id", playerId)
                put("message", message)
                put("report_count", reportCount)
                put("time", displayTime)
                put("received_at", capturedAt)
            })
            changed = true
        }

        if (!changed) return
        while (cleanedStored.length() > MAX_STORED_REPORTS) cleanedStored.remove(0)
        prefs.edit()
            .putString(KEY, cleanedStored.toString())
            .putStringSet(KEY_KNOWN, known.filter { it.isNotBlank() }.takeLast(MAX_KNOWN_FINGERPRINTS).toSet())
            .apply()
        updateAntiMpOverlay()

    }

    /**
     * Stable identity for one report. Display time is intentionally excluded,
     * because Android may expose the same chat line with or without its timestamp.
     */
    private fun reportFingerprint(nick: String, playerId: String, message: String, reportCount: Int): String {
        val normalizedNick = nick.trim().lowercase(java.util.Locale.ROOT)
        val normalizedMessage = message.replace('\u00a0', ' ')
            .trim()
            .replace(Regex("\\s+"), " ")
            .lowercase(java.util.Locale.ROOT)
        return JSONObject().apply {
            put("nick", normalizedNick)
            put("player_id", playerId.trim())
            put("message", normalizedMessage)
            put("report_count", reportCount)
        }.toString()
    }

    /**
     * Restores a known fingerprint saved by this or an older build.
     * Current builds store the fingerprint as JSON; legacy builds stored the raw chat line.
     */
    private fun fingerprintFromSaved(value: String): String {
        val saved = value.trim()
        if (saved.startsWith("{")) {
            try {
                val item = JSONObject(saved)
                val nick = item.optString("nick")
                val playerId = item.optString("player_id")
                val message = item.optString("message")
                val reportCount = item.optInt("report_count", -1)
                if (nick.isNotBlank() && playerId.isNotBlank() &&
                    message.isNotBlank() && reportCount >= 0
                ) {
                    return reportFingerprint(nick, playerId, message, reportCount)
                }
            } catch (_: Exception) {
                // Fall through and try the legacy raw-line format.
            }
        }
        return fingerprintFromRaw(saved)
    }

    /** Converts legacy raw chat lines to the current stable fingerprint format. */
    private fun fingerprintFromRaw(raw: String): String {
        val match = PLAYER_REPORT.matchEntire(raw.trim()) ?: return ""
        val reportCount = match.groupValues[5].toIntOrNull() ?: return ""
        return reportFingerprint(
            match.groupValues[2],
            match.groupValues[3],
            match.groupValues[4],
            reportCount
        )
    }


    private fun registerAntiMpPreferences() {
        if (antiMpPrefsListener != null) return
        val prefs = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
        antiMpPrefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "anti_mp_enabled" || key == "anti_mp_enabled_since" || key == "anti_mp_trigger" ||
                key == "anti_mp_reply" || key == "anti_mp_action"
            ) mainHandler.post { updateAntiMpOverlay() }
        }
        prefs.registerOnSharedPreferenceChangeListener(antiMpPrefsListener)
    }

    private fun matchingAntiMpReports(): List<JSONObject> {
        val settings = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
        if (!settings.getBoolean("anti_mp_enabled", false)) return emptyList()
        val trigger = settings.getString("anti_mp_trigger", "") ?: ""
        if (trigger.isEmpty()) return emptyList()
        val enabledSince = settings.getLong("anti_mp_enabled_since", Long.MAX_VALUE)
        val raw = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        val array = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        val matches = mutableListOf<JSONObject>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val receivedAt = item.optLong("received_at", 0L)
            if (receivedAt >= enabledSince && item.optString("message") == trigger &&
                item.optString("player_id").isNotBlank()
            ) {
                matches.add(item)
            }
        }
        return matches.sortedWith(
            compareBy<JSONObject> { it.optLong("received_at", Long.MAX_VALUE) }
                .thenBy { it.optString("time") }
                .thenBy { it.optString("player_id") }
                .thenBy { it.optInt("report_count", -1) }
        )
    }

    private fun updateAntiMpOverlay() {
        if (!getSharedPreferences("gkeyboard_settings", MODE_PRIVATE).getBoolean("anti_mp_enabled", false) ||
            activeGamePackage == null || matchingAntiMpReports().isEmpty()
        ) {
            hideAntiMpOverlay()
            return
        }
        if (antiMpOverlay != null) return
        val density = resources.displayMetrics.density
        val size = (58f * density).toInt()
        val prefs = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
        val view = AntiMpCrossView()
        val params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("anti_mp_x", (resources.displayMetrics.widthPixels - size - dp(20)).coerceAtLeast(0))
            y = prefs.getInt("anti_mp_y", (resources.displayMetrics.heightPixels / 2).coerceAtLeast(0))
        }
        view.onTap = { handleAntiMpTap() }
        view.onMoved = { x, y ->
            params.x = x
            params.y = y
            try { antiMpWindowManager.updateViewLayout(view, params) } catch (_: Exception) { }
            prefs.edit().putInt("anti_mp_x", x).putInt("anti_mp_y", y).apply()
        }
        try {
            antiMpWindowManager.addView(view, params)
            antiMpOverlay = view
            antiMpWindowParams = params
        } catch (_: Exception) {
            antiMpOverlay = null
            antiMpWindowParams = null
        }
    }

    private fun hideAntiMpOverlay() {
        val view = antiMpOverlay ?: return
        try { antiMpWindowManager.removeView(view) } catch (_: Exception) { }
        antiMpOverlay = null
        antiMpWindowParams = null
    }

    private fun handleAntiMpTap() {
        val report = matchingAntiMpReports().firstOrNull() ?: run {
            updateAntiMpOverlay()
            return
        }
        val settings = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
        val reply = settings.getString("anti_mp_reply", "").orEmpty()
        if (reply.isBlank()) {
            Toast.makeText(this, "Заполни текст ответа в настройках «Анти-МП»", Toast.LENGTH_SHORT).show()
            return
        }
        val authorId = report.optString("player_id")
        val action = settings.getString("anti_mp_action", "").orEmpty().trim()
        if (!sendAntiMpCommand("/ans $authorId $reply")) {
            Toast.makeText(this, "Не удалось отправить ответ: открой чат Grand Mobile", Toast.LENGTH_SHORT).show()
            return
        }
        if (action.isNotBlank()) {
            val command = action.trimEnd() + " " + authorId
            if (!sendAntiMpCommand(command)) {
                Toast.makeText(this, "Ответ отправлен, но команда действия не выполнена", Toast.LENGTH_LONG).show()
                return
            }
        }
        removeAntiMpReport(report)
        Toast.makeText(this, "Анти-МП: репорт обработан", Toast.LENGTH_SHORT).show()
        updateAntiMpOverlay()
    }

    private fun sendAntiMpCommand(command: String): Boolean {
        if (Build.VERSION.SDK_INT < 21) return false
        val root = findGrandMobileWindowRoot() ?: return false
        try {
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            val target = if (focused?.isEditable == true && focused.isEnabled) {
                focused
            } else {
                focused?.recycle()
                findFocusedEditableNode(root)
            } ?: return false

            return try {
                val args = Bundle().apply {
                    putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        command
                    )
                }
                val textSet = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                if (!textSet) return false

                // Submit only through the input field belonging to Grand Mobile.
                target.performAction(
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
                )
            } finally {
                target.recycle()
            }
        } finally {
            root.recycle()
        }
    }

    /**
     * Never use rootInActiveWindow here: it can belong to KSG or the keyboard.
     * The command target must come from Grand Mobile's own application window.
     */
    private fun findGrandMobileWindowRoot(): AccessibilityNodeInfo? {
        if (Build.VERSION.SDK_INT < 21) return null
        val gameWindowRoots = mutableListOf<Pair<AccessibilityNodeInfo, Boolean>>()
        try {
            for (window in windows) {
                if (window.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val node = window.root ?: continue
                val pkg = node.packageName?.toString().orEmpty()
                if (pkg != "com.grand.cr") {
                    node.recycle()
                    continue
                }
                gameWindowRoots.add(node to (window.isActive || window.isFocused))
            }
        } catch (_: Exception) {
            gameWindowRoots.forEach { it.first.recycle() }
            return null
        }
        if (gameWindowRoots.isEmpty()) return null
        val selected = gameWindowRoots.firstOrNull { it.second } ?: gameWindowRoots.first()
        gameWindowRoots.forEach { if (it.first !== selected.first) it.first.recycle() }
        return selected.first
    }

    private fun findFocusedEditableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(AccessibilityNodeInfo.obtain(root))
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 160) {
            val node = queue.removeFirst()
            if (node.isEditable && node.isEnabled && node.isFocused) {
                while (queue.isNotEmpty()) queue.removeFirst().recycle()
                return node
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
            node.recycle()
        }
        return null
    }

    private fun removeAntiMpReport(target: JSONObject) {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val current = try { JSONArray(prefs.getString(KEY, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val updated = JSONArray()
        var removed = false
        for (i in 0 until current.length()) {
            val item = current.optJSONObject(i) ?: continue
            val same = !removed &&
                item.optString("player_id") == target.optString("player_id") &&
                item.optString("time") == target.optString("time") &&
                item.optInt("report_count", -1) == target.optInt("report_count", -1) &&
                item.optLong("received_at", -1L) == target.optLong("received_at", -1L) &&
                item.optString("message") == target.optString("message")
            if (same) removed = true else updated.put(item)
        }
        if (removed) prefs.edit().putString(KEY, updated.toString()).apply()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private inner class AntiMpCrossView : View(this@ReportChatAccessibilityService) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var downRawX = 0f
        private var downRawY = 0f
        private var startX = 0
        private var startY = 0
        private var moved = false
        var onTap: (() -> Unit)? = null
        var onMoved: ((Int, Int) -> Unit)? = null

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w / 2f
            val cy = h / 2f
            val unit = w / 12f

            // Dark round emblem with a bright red neon outline.
            paint.style = Paint.Style.FILL
            paint.color = Color.rgb(25, 7, 15)
            paint.setShadowLayer(unit * 1.5f, 0f, unit * 0.3f, Color.rgb(255, 25, 55))
            canvas.drawCircle(cx, cy + unit * 0.7f, unit * 4.5f, paint)
            paint.clearShadowLayer()

            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeWidth = unit * 0.55f
            paint.color = Color.rgb(255, 48, 76)
            paint.setShadowLayer(unit * 1.2f, 0f, 0f, Color.RED)
            canvas.drawCircle(cx, cy + unit * 0.7f, unit * 4.5f, paint)

            // Two curved horns rising from the top of the emblem.
            val leftHorn = Path().apply {
                moveTo(cx - unit * 2.8f, cy - unit * 2.1f)
                cubicTo(cx - unit * 5.8f, cy - unit * 4.0f,
                    cx - unit * 5.8f, cy - unit * 6.0f,
                    cx - unit * 4.1f, cy - unit * 6.0f)
                cubicTo(cx - unit * 4.0f, cy - unit * 4.6f,
                    cx - unit * 2.9f, cy - unit * 4.1f,
                    cx - unit * 1.8f, cy - unit * 3.4f)
            }
            val rightHorn = Path().apply {
                moveTo(cx + unit * 2.8f, cy - unit * 2.1f)
                cubicTo(cx + unit * 5.8f, cy - unit * 4.0f,
                    cx + unit * 5.8f, cy - unit * 6.0f,
                    cx + unit * 4.1f, cy - unit * 6.0f)
                cubicTo(cx + unit * 4.0f, cy - unit * 4.6f,
                    cx + unit * 2.9f, cy - unit * 4.1f,
                    cx + unit * 1.8f, cy - unit * 3.4f)
            }
            canvas.drawPath(leftHorn, paint)
            canvas.drawPath(rightHorn, paint)
            paint.clearShadowLayer()

            // Illuminated X in the center.
            paint.strokeWidth = unit * 0.62f
            paint.color = Color.rgb(255, 190, 198)
            paint.setShadowLayer(unit * 0.8f, 0f, 0f, Color.rgb(255, 65, 90))
            canvas.drawLine(cx - unit * 1.6f, cy - unit * 0.9f,
                cx + unit * 1.6f, cy + unit * 2.3f, paint)
            canvas.drawLine(cx + unit * 1.6f, cy - unit * 0.9f,
                cx - unit * 1.6f, cy + unit * 2.3f, paint)
            paint.clearShadowLayer()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val params = antiMpWindowParams ?: return false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > dp(7)) moved = true
                    if (moved) {
                        val maxX = (resources.displayMetrics.widthPixels - width).coerceAtLeast(0)
                        val maxY = (resources.displayMetrics.heightPixels - height).coerceAtLeast(0)
                        onMoved?.invoke((startX + dx).coerceIn(0, maxX), (startY + dy).coerceIn(0, maxY))
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) onTap?.invoke()
                    return true
                }
            }
            return true
        }
    }

    override fun onInterrupt() {
        // Interruptions can be temporary (for example, the IME opening).
        // Keep the foreground session; onDestroy or a real app switch will close it.
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(scanRunnable)
        stopGameSession()
        mainHandler.removeCallbacks(playtimeTick)
        antiMpPrefsListener?.let {
            getSharedPreferences("gkeyboard_settings", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(it)
        }
        hideAntiMpOverlay()
        super.onDestroy()
    }

    companion object {
        const val PREFS = "ksg_observer"
        const val KEY = "captured_player_lines"
        private const val KEY_KNOWN = "known_report_fingerprints"

        private const val EVENT_DEBOUNCE_MS = 90L
        private const val PLAYTIME_FLUSH_MS = 30_000L
        private const val MIN_SCAN_GAP_MS = 180L
        private const val MAX_NODES = 650
        private const val MAX_DEPTH = 22
        private const val MAX_TEXT_ITEMS = 220
        private const val MAX_JOINED_LINES = 6
        private const val MAX_REPORT_LENGTH = 420
        private const val MAX_STORED_REPORTS = 100
        private const val MAX_KNOWN_FINGERPRINTS = 500

        private val CHAT_TIME = Regex("""^\d{1,2}:\d{2}$""")
        private val PLAYER_HEADER = Regex(
            """^((?:\d{1,2}:\d{2})\s+)?([A-Za-zА-Яа-яЁё0-9_]{2,24})\[(\d{1,6})]:(?:\s.*)?$"""
        )
        private val PLAYER_HEADER_PARTS = Regex(
            """(?:^|\s)(?:\d{1,2}:\d{2}\s+)?([A-Za-zА-Яа-яЁё0-9_]{2,24})\s*\[(\d{1,6})]\s*:"""
        )
        private val PLAYER_LINE_START = Regex(
            """^(?:\d{1,2}:\d{2}\s+)?[A-Za-zА-Яа-яЁё0-9_]{2,24}\[\d{1,6}]: """
        )
        private val PLAYER_REPORT = Regex(
            """^((?:\d{1,2}:\d{2})\s+)?([A-Za-zА-Яа-яЁё0-9_]{2,24})\[(\d{1,6})]:\s*(.*?)\s*\[К-во репорта:\s*(\d+)\]\s*$"""
        )
        private val EXCLUDED_PREFIXES = listOf("<ADM>", "[ADM]", "Администратор", "Система", "SERVER")
    }
}
