package com.userimp.gkeyboard

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
    private var antiMpResultReceiver: BroadcastReceiver? = null
    private var formRegionReceiver: BroadcastReceiver? = null
    private var pendingAntiMpReport: JSONObject? = null
    private var pendingAntiMpCommand: String = ""
    private var pendingAntiMpStage: Int = 0
    private var pendingAntiMpObserved: Boolean = false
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
        if (current != null && (current in gamePackages || current == "com.grand.cr")) startGameSession(current)
        registerAntiMpPreferences()
        registerAntiMpResultReceiver()
        registerFormRegionReceiver()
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
        // Only events originating from Grand Mobile may trigger chat capture.
        // System notifications, shade contents and other apps must never enter
        // the form/report parser, even when they are displayed over the game.
        if (eventPackage !in gamePackages && eventPackage != "com.grand.cr") return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> scheduleScan(EVENT_DEBOUNCE_MS)
            else -> Unit
        }
    }

    private fun updateGameForeground(appPackage: String) {
        if (appPackage.isBlank() || appPackage == packageName) return
        if (appPackage in gamePackages || appPackage == "com.grand.cr") {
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
            try {
                packageManager.getApplicationInfo("com.grand.cr", 0)
                gamePackages.add("com.grand.cr")
            } catch (_: Exception) {
                // The known package is added only when Grand Mobile is installed.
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
        val left: Int,
        val right: Int
    )

    private fun scanActiveWindow() {
        val root = rootInActiveWindow ?: return
        val sourcePackage = root.packageName?.toString() ?: "unknown"
        // Read only the actual Grand Mobile accessibility tree. If a notification
        // shade, popup, keyboard or another app owns the active window, discard it.
        if (sourcePackage !in gamePackages && sourcePackage != "com.grand.cr") {
            @Suppress("DEPRECATION")
            root.recycle()
            return
        }
        val visibleText = ArrayList<VisibleText>()
        try {
            collectVisibleText(root, visibleText)
        } finally {
            @Suppress("DEPRECATION")
            root.recycle()
        }

        // Form and report capture must not depend on playtime foreground tracking.
        // Keep the original empty-tree guard; foreground tracking remains separate.
        if (visibleText.isEmpty()) {
            updateAntiMpOverlay()
            return
        }
        // Accessibility traversal order is not visual order. Sort by screen
        // row and then left edge so a chat timestamp is placed before its
        // message even when Android exposes them as separate nodes.
        visibleText.sortWith(
            compareBy<VisibleText> { it.centerY }
                .thenBy { it.top }
                .thenBy { it.left }
        )
        val lines = visibleText.map { it.text }
        captureVisiblePlayerNames(lines, visibleText)
        // Include saved form-region geometry in snapshot identity so a newly
        // saved selection is parsed even when visible chat text is unchanged.
        val formRegionPrefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val formRegionSignature = listOf(
            formRegionPrefs.getBoolean("forms_region_configured", false),
            formRegionPrefs.getInt("forms_region_left", 0),
            formRegionPrefs.getInt("forms_region_top", 0),
            formRegionPrefs.getInt("forms_region_right", 0),
            formRegionPrefs.getInt("forms_region_bottom", 0)
        ).joinToString(":")
        val signature = lines.joinToString("\n") + "\n#forms-region:" + formRegionSignature
        if (signature == lastSnapshot) {
            // Keep retrying the floating Anti-MP control even when chat text
            // has not changed (for example, after a transient window attach failure).
            updateAntiMpOverlay()
            return
        }
        lastSnapshot = signature
        processCandidates(lines, visibleText)
    }

    /**
     * Cache explicit Nick[ID] chat headers. Accessibility may expose the
     * nickname, bracketed ID and message as separate adjacent text nodes, so
     * inspect short joined windows as well as individual lines.
     */
    private fun captureVisiblePlayerNames(lines: List<String>, visibleText: List<VisibleText>) {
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

        val namesById = LinkedHashMap<String, String>()
        // First, keep the existing reliable source: explicit Nick[ID] chat headers.
        for (candidate in candidates) {
            for (match in PLAYER_HEADER_PARTS.findAll(candidate)) {
                val nick = match.groupValues[1].trim()
                val playerId = match.groupValues[2].trim()
                if (nick.isNotBlank() && playerId.isNotBlank()) namesById[playerId] = nick
            }
        }

        // When spectating, Grand Mobile draws the target's nickname above the
        // character and an ID/level row immediately below it. Accessibility may
        // expose these as separate text nodes, so pair them by screen position.
        val nickPattern = Regex("""^[A-Za-zА-Яа-яЁё0-9_]{2,24}$""")
        val idLevelPattern = Regex("""^(\d{1,6})\s+\d{1,3}\s*LVL$""", RegexOption.IGNORE_CASE)
        val plainIdPattern = Regex("""^\d{1,6}$""")
        val levelPattern = Regex("""^\d{1,3}\s*LVL$""", RegexOption.IGNORE_CASE)
        val ordered = visibleText.sortedBy { it.centerY }
        for (index in ordered.indices) {
            val levelLine = ordered[index]
            val combined = idLevelPattern.matchEntire(levelLine.text.trim())
            var playerId = combined?.groupValues?.getOrNull(1).orEmpty()
            var idLineIndex = index
            if (playerId.isBlank() && levelPattern.matches(levelLine.text.trim()) && index > 0) {
                val possibleId = ordered[index - 1]
                if (plainIdPattern.matches(possibleId.text.trim()) &&
                    kotlin.math.abs(possibleId.centerY - levelLine.centerY) <= 55 &&
                    kotlin.math.abs(possibleId.left - levelLine.left) <= 260
                ) {
                    playerId = possibleId.text.trim()
                    idLineIndex = index - 1
                }
            }
            if (playerId.isBlank()) continue
            val idLine = ordered[idLineIndex]
            val nick = ordered.asSequence()
                .filter { it.centerY < idLine.centerY && idLine.centerY - it.centerY <= 125 }
                .filter { kotlin.math.abs(it.left - idLine.left) <= 320 }
                .filter { nickPattern.matches(it.text.trim()) }
                .maxByOrNull { it.centerY }
                ?.text?.trim()
                ?: continue
            namesById[playerId] = nick
        }

        if (namesById.isEmpty()) return
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val editor = prefs.edit()
        var changed = false
        for ((playerId, nick) in namesById) {
            val previousNick = prefs.getString("spec_nick_$playerId", "").orEmpty()
            val previousSeen = prefs.getLong("spec_nick_seen_$playerId", 0L)
            if (previousNick != nick || now - previousSeen >= 60_000L) {
                editor.putString("spec_nick_$playerId", nick)
                    .putLong("spec_nick_seen_$playerId", now)
                changed = true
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
                    out.add(VisibleText(it, bounds.top, bounds.centerY(), bounds.left, bounds.right))
                }
            }
    }

    /**
     * Game chat may expose the nickname, message and report marker as
     * separate accessibility nodes. Build short adjacent windows, then apply
     * our exact report signature; ordinary chat lines remain ignored.
     */
    private fun processCandidates(lines: List<String>, visibleText: List<VisibleText>) {
        // Keep the existing multi-node candidate logic for player reports.
        val candidates = LinkedHashSet<String>()
        candidates.addAll(lines)
        for (start in lines.indices) {
            val joined = StringBuilder()
            for (end in start until minOf(lines.size, start + MAX_JOINED_LINES)) {
                if (end > start && PLAYER_LINE_START.containsMatchIn(lines[end])) break
                if (end > start && ADMIN_FORM_START.containsMatchIn(lines[end]) &&
                    !(end == start + 1 && CHAT_TIME.matches(lines[start].trim()))
                ) break
                if (joined.isNotEmpty()) joined.append(' ')
                joined.append(lines[end])
                candidates.add(joined.toString())
            }
        }

        // Forms use a stricter, separate candidate set: only text nodes on the
        // same screen row may be combined. A neighboring chat row or editor
        // toolbar item can therefore never extend an admin command.
        val formCandidates = LinkedHashSet<String>()
        val regionPrefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val regionConfigured = regionPrefs.getBoolean("forms_region_configured", false)
        val regionLeft = regionPrefs.getInt("forms_region_left", 0)
        val regionTop = regionPrefs.getInt("forms_region_top", 0)
        val regionRight = regionPrefs.getInt("forms_region_right", 0)
        val regionBottom = regionPrefs.getInt("forms_region_bottom", 0)
        val ordered = if (regionConfigured && regionRight > regionLeft && regionBottom > regionTop) {
            visibleText.filter {
                it.right >= regionLeft && it.left <= regionRight &&
                    it.centerY >= regionTop && it.centerY <= regionBottom
            }.sortedWith(compareBy<VisibleText> { it.centerY }.thenBy { it.left })
        } else emptyList()
        val rows = ArrayList<MutableList<VisibleText>>()
        for (item in ordered) {
            val row = rows.lastOrNull()
            if (row == null || kotlin.math.abs(row.map { it.centerY }.average() - item.centerY) > 24) {
                rows.add(mutableListOf(item))
            } else {
                row.add(item)
            }
        }
        for (row in rows) {
            val rowParts = row.sortedBy { it.left }.map { it.text.trim() }.filter { it.isNotEmpty() }
            formCandidates.addAll(rowParts)
            if (rowParts.size > 1) formCandidates.add(rowParts.joinToString(" "))
        }
        if (regionConfigured) captureAdminForms(formCandidates)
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
                reportFingerprint(nick, playerId, message, reportCount, item.optString("time"))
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

            // Chat time is display metadata only. Accessibility may expose the same
            // visible report with its timestamp embedded, adjacent, or temporarily absent.
            // Excluding it from identity prevents old reports returning during chat scrolling.
            val fingerprint = reportFingerprint(nick, playerId, message, reportCount, displayTime)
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

    private fun captureAdminForms(candidates: Set<String>) {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        var saved = try { JSONArray(prefs.getString(KEY_FORMS, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        var changed = false
        val now = System.currentTimeMillis()
        val unexpired = JSONArray()
        for (i in 0 until saved.length()) {
            val item = saved.optJSONObject(i) ?: continue
            if (item.optLong("expires_at", 0L) > now) unexpired.put(item) else changed = true
        }
        // Accessibility may append labels from the Android text editor toolbar
        // to the end of a chat node. Strip that UI tail before deduplication,
        // and clean already persisted contaminated cards on the next scan.
        val cleanedForms = JSONArray()
        val cleanedKeys = HashSet<String>()
        for (i in 0 until unexpired.length()) {
            val item = unexpired.optJSONObject(i) ?: continue
            val originalCommand = item.optString("command")
            val cleanCommand = stripAdminFormUiTail(originalCommand)
            if (cleanCommand.isBlank()) { changed = true; continue }
            val storedToken = cleanCommand.trim().split(Regex("\\s+"), limit = 2)
                .firstOrNull().orEmpty().lowercase(java.util.Locale.ROOT)
            if (storedToken.startsWith("/off")) { changed = true; continue }
            if (cleanCommand != originalCommand) changed = true
            item.put("command", cleanCommand)
            val key = adminFormKey(item.optString("time"), item.optString("nick"), item.optString("author_id"), cleanCommand)
            if (cleanedKeys.add(key)) cleanedForms.put(item) else changed = true
        }
        saved = cleanedForms
        val jailExecution = Regex("""^Администратор\s+\S+\s+посадил\s+игрока\s+(\S+)\s+на\s+(\d+)\s+минут\.\s*Причина:\s*(.*?)\s*\|\s*([A-ZА-ЯЁ]\.[A-Za-zА-Яа-яЁё]+)\.?$""", RegexOption.IGNORE_CASE)
        val muteExecution = Regex("""^Администратор\s+\S+\s+выдал\s+мут\s+(\S+)\s+на\s+(\d+)\s+минут\.\s*Причина:\s*(.*?)\s*\|\s*([A-ZА-ЯЁ]\.[A-Za-zА-Яа-яЁё]+)\.?$""", RegexOption.IGNORE_CASE)
        val warnExecution = Regex("""^Администратор\s+\S+\s+выдал\s+предупреждение\s+(\S+)\.\s*Причина:\s*(.*?)\s*\|\s*([A-ZА-ЯЁ]\.[A-Za-zА-Яа-яЁё]+)\.?$""", RegexOption.IGNORE_CASE)
        val banExecution = Regex("""^Администратор\s+\S+\s+заблокировал\s+(\S+)\s+на\s+(.+?)\.\s*Причина:\s*(.*?)\s*\|\s*([A-ZА-ЯЁ]\.[A-Za-zА-Яа-яЁё]+)\.?$""", RegexOption.IGNORE_CASE)
        val kickExecution = Regex("""^Администратор\s+\S+\s+кикнул\s+(\S+)\.\s*Причина:\s*(.*?)\s*\|\s*([A-ZА-ЯЁ]\.[A-Za-zА-Яа-яЁё]+)\.?$""", RegexOption.IGNORE_CASE)
        val removeIndexes = HashSet<Int>()
        val completedFormKeys = HashSet<String>()
        for (candidate in candidates) {
            val line = candidate.replace('\u00a0', ' ').trim()
            val jail = jailExecution.matchEntire(line)
            val mute = muteExecution.matchEntire(line)
            val warn = warnExecution.matchEntire(line)
            val ban = banExecution.matchEntire(line)
            val kick = kickExecution.matchEntire(line)
            if (jail == null && mute == null && warn == null && ban == null && kick == null) continue
            val reason = when {
                jail != null -> jail.groupValues[3].trim()
                mute != null -> mute.groupValues[3].trim()
                warn != null -> warn.groupValues[2].trim()
                ban != null -> ban.groupValues[3].trim()
                else -> kick!!.groupValues[2].trim()
            }
            val suffix = when {
                jail != null -> jail.groupValues[4]
                mute != null -> mute.groupValues[4]
                warn != null -> warn.groupValues[3]
                ban != null -> ban.groupValues[4]
                else -> kick!!.groupValues[3]
            }.trim().trimEnd('.')
            val duration = when {
                jail != null -> jail.groupValues[2]
                mute != null -> mute.groupValues[2]
                ban != null -> ban.groupValues[2].trim()
                else -> ""
            }
            val matchingIndexes = LinkedHashSet<Int>()
            for (i in 0 until saved.length()) {
                val form = saved.optJSONObject(i) ?: continue
                val parts = form.optString("command").trim().split(Regex("\\s+"))
                if (parts.size < 2) continue
                val commandName = parts[0].lowercase(java.util.Locale.ROOT)
                val isJail = jail != null && commandName == "/jail"
                val isMute = mute != null && commandName == "/mute"
                val isWarn = warn != null && commandName == "/warn"
                val isBan = ban != null && commandName == "/ban"
                val isKick = kick != null && commandName == "/kick"
                if (!isJail && !isMute && !isWarn && !isBan && !isKick) continue
                val author = form.optString("nick").split('_', limit = 2)
                if (author.size != 2) continue
                val expectedSuffix = author[0].take(1) + "." + author[1]
                val expectedTarget = parts.getOrNull(1).orEmpty()
                val actualTarget = when {
                    jail != null -> jail.groupValues[1]
                    mute != null -> mute.groupValues[1]
                    warn != null -> warn.groupValues[1]
                    ban != null -> ban.groupValues[1]
                    else -> kick!!.groupValues[1]
                }
                val expectedReason = when {
                    isJail || isMute || isBan -> parts.drop(3).joinToString(" ")
                    isWarn || isKick -> parts.drop(2).joinToString(" ")
                    else -> ""
                }
                val durationMatches = when {
                    isJail || isMute -> parts.getOrNull(2) == duration
                    isBan -> parts.getOrNull(2).equals(duration, true)
                    else -> true
                }
                // A matching signature and reason are not enough: two admins can
                // submit the same punishment text for different players. Require
                // the exact target ID/name as well before consuming a queued form.
                val rememberedTargetNick = prefs.getString("spec_nick_$expectedTarget", "").orEmpty()
                val targetMatches = expectedTarget.equals(actualTarget, true) || rememberedTargetNick.equals(actualTarget, true)
                if (targetMatches && durationMatches && expectedReason.equals(reason, true) &&
                    expectedSuffix.equals(suffix, true)) matchingIndexes.add(i)
            }
            // Remove only an unambiguous single form. Duplicate matching forms
            // remain untouched rather than being deleted together.
            if (matchingIndexes.size == 1) {
                val matchedIndex = matchingIndexes.first()
                val matched = saved.optJSONObject(matchedIndex)
                if (matched != null) completedFormKeys.add(adminFormKey(matched.optString("time"), matched.optString("nick"), matched.optString("author_id"), matched.optString("command")))
                removeIndexes.add(matchedIndex)
            }
        }
        if (removeIndexes.isNotEmpty()) {
            val remaining = JSONArray()
            for (i in 0 until saved.length()) if (i !in removeIndexes) remaining.put(saved.getJSONObject(i))
            saved = remaining
            changed = true
        }
        // Deduplicate only against cards that are currently active.
        // Once a card is removed, a later submission by the admin can create it again.
        val known = HashSet<String>()
        for (i in 0 until saved.length()) {
            val item = saved.optJSONObject(i) ?: continue
            known.add(adminFormKey(item.optString("time"), item.optString("nick"), item.optString("author_id"), item.optString("command")))
        }
        val handledFingerprints = prefs.getStringSet("handled_admin_form_fingerprints", emptySet())?.toMutableSet() ?: mutableSetOf()
        val visibleFormFingerprints = HashSet<String>()
        for (candidate in candidates) {
            // Accessibility can return two or more chat messages inside one node.
            // Split at every embedded admin header before applying the strict form
            // signature, so the next message can never become part of a command.
            val segments = candidate.replace('\u00a0', ' ')
                .split(ADMIN_FORM_EMBEDDED_START)
            for (segment in segments) {
                val raw = segment.trim().trimEnd('\uFFFD', '\u200B', '\u200C', '\u200D')
                if (raw.length !in 20..MAX_REPORT_LENGTH) continue
                val match = ADMIN_FORM.matchEntire(raw) ?: continue
                val time = match.groupValues[1]
                val level = match.groupValues[2].toIntOrNull() ?: continue
                val nick = match.groupValues[3]
                val authorId = match.groupValues[4]
                // Reject contaminated captures rather than saving UI/accessibility
                // debris as part of a command.
                val command = stripAdminFormUiTail(match.groupValues[5])
                if (command.contains("<ADM>", ignoreCase = true) || command.contains('\uFFFD')) continue
                val token = command.trim().split(Regex("\\s+"), limit = 2).first().lowercase(java.util.Locale.ROOT)
                // Offline commands are excluded from the live form workflow.
                if (token.startsWith("/off")) continue
                // The administrator command list is the source of truth. Include
                // every configured command with an assigned level; punishment
                // commands receive their special signature/confirmation flow later.
                // Admin commands are configured by MainActivity in the
                // gkeyboard_settings preferences, not in the observer storage.
                // Keep observer cards in PREFS, but read the allowlist from its
                // actual settings store.
                val configuredCommands = try {
                    val settingsPrefs = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
                    val raw = settingsPrefs.getString("admin_commands", "[]") ?: "[]"
                    val array = JSONArray(raw)
                    buildMap<String, Int> {
                        for (index in 0 until array.length()) {
                            val entry = array.optJSONObject(index) ?: continue
                            val configured = entry.optString("command").trim()
                                .split(Regex("\\s+"), limit = 2).first()
                                .lowercase(java.util.Locale.ROOT)
                            val requiredLevel = entry.optInt("level", 0)
                            if (configured.startsWith("/") && requiredLevel in 1..6) {
                                put(configured, requiredLevel)
                            }
                        }
                    }
                } catch (_: Exception) { emptyMap<String, Int>() }
                // Eligibility is based on the user's own admin level selected
                // in the app's Administrator settings, not the submitting
                // administrator's displayed chat level.
                val personalAdminLevel = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
                    .getInt("admin_personal_level", 1).coerceIn(1, 5)
                if (token !in configuredCommands || personalAdminLevel < (configuredCommands[token] ?: 7)) continue
                val fingerprint = "$time|$nick|$authorId|$command"
                val formKey = adminFormKey(time, nick, authorId, command)
                visibleFormFingerprints.add(fingerprint)
                if (fingerprint in handledFingerprints) continue
                if (formKey in completedFormKeys || !known.add(formKey)) continue
                saved.put(JSONObject().apply {
                    put("fingerprint", fingerprint); put("dedupe_key", formKey); put("time", time); put("author_level", level)
                    put("nick", nick); put("author_id", authorId); put("command", command)
                    put("received_at", now)
                    put("expires_at", now + if (token == "/ban" || token == "/warn") 15_000L else 25_000L)
                })
                changed = true
            }
        }
        while (saved.length() > MAX_STORED_FORMS) saved.remove(0)
        // Keep accepted markers only while the corresponding original chat line
        // is still visible. Once it scrolls away, a later identical submission
        // by the same admin can be captured as a new form.
        handledFingerprints.retainAll(visibleFormFingerprints)
        prefs.edit()
            .putStringSet("handled_admin_form_fingerprints", handledFingerprints)
            .putString(KEY_FORMS, saved.toString())
            .remove("recent_admin_form_keys")
            .apply()
        if (changed) prefs.edit().putBoolean("forms_unread", true).apply()
    }

    // Remove labels that belong to the Android text-editor toolbar, not to
    // the in-game admin command. They can be appended as Accessibility nodes
    // are joined, creating progressively longer false duplicate cards.
    private fun stripAdminFormUiTail(value: String): String {
        var cleaned = value
        // Android editor/accessibility toolbar labels are not part of a form.
        cleaned = cleaned.replace(
            Regex("""\s+(?:Голос|Изображение|Набросок|Контрольный\s+список|Показывать\s+редактор\s+текста)\b.*$""", RegexOption.IGNORE_CASE),
            ""
        )
        // HUD timer/status counters may be appended to the last chat node.
        cleaned = cleaned.replace(
            Regex("""\s+\d+м\s*\d+с\s+\d{1,3}/\d{1,3}\s+\d{1,4}/\d{1,4}\s*$""", RegexOption.IGNORE_CASE),
            ""
        )
        return cleaned.trim()
    }

    // One active form per author and normalized command. Chat timestamp is
    // deliberately excluded so repeated identical submissions do not create cards.
    private fun adminFormKey(time: String, nick: String, authorId: String, command: String): String =
        nick.trim().lowercase(java.util.Locale.ROOT) + "|" + authorId.trim() + "|" +
            command.trim().replace(Regex("\\s+"), " ").lowercase(java.util.Locale.ROOT)

    /**
     * Identity for one chat report occurrence. The in-game chat timestamp is
     * included so the same player can submit the same text again later.
     * When Accessibility omits the timestamp, the timestamp-free key is used.
     */
    private fun reportFingerprint(
        nick: String,
        playerId: String,
        message: String,
        reportCount: Int,
        chatTime: String = ""
    ): String {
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
            if (chatTime.isNotBlank()) put("chat_time", chatTime.trim())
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
                val chatTime = item.optString("chat_time")
                if (nick.isNotBlank() && playerId.isNotBlank() &&
                    message.isNotBlank() && reportCount >= 0
                ) {
                    return reportFingerprint(nick, playerId, message, reportCount, chatTime)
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
            reportCount,
            match.groupValues[1]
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
        if (activeGamePackage == null) {
            val detectedPackage = findVisibleGamePackage()
            if (detectedPackage != null) startGameSession(detectedPackage)
        }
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

    private fun findVisibleGamePackage(): String? {
        if (Build.VERSION.SDK_INT < 21) return null
        try {
            for (window in windows) {
                if (window.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val root = window.root ?: continue
                val pkg = try { root.packageName?.toString().orEmpty() } finally { root.recycle() }
                if (pkg == "com.grand.cr" || pkg in gamePackages) return pkg
            }
        } catch (_: Exception) {
            // Window enumeration can be temporarily unavailable during transitions.
        }
        return null
    }

    private fun hideAntiMpOverlay() {
        val view = antiMpOverlay ?: return
        try { antiMpWindowManager.removeView(view) } catch (_: Exception) { }
        antiMpOverlay = null
        antiMpWindowParams = null
    }

    private fun handleAntiMpTap() {
        if (pendingAntiMpReport != null) {
            Toast.makeText(this, "Анти-МП: ожидаю подтверждения отправки предыдущей команды", Toast.LENGTH_SHORT).show()
            return
        }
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
        val command = "/ans ${report.optString("player_id")} $reply"
        if (!sendAntiMpCommand(command)) {
            Toast.makeText(this, "Не удалось вставить ответ: открой чат Grand Mobile", Toast.LENGTH_SHORT).show()
            return
        }
        pendingAntiMpReport = JSONObject(report.toString())
        pendingAntiMpCommand = command
        pendingAntiMpStage = 0
        Toast.makeText(this, "Анти-МП: отправляю ответ через KSG Keyboard", Toast.LENGTH_SHORT).show()
    }

    private fun registerFormRegionReceiver() {
        if (formRegionReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ObserverSelectionService.ACTION_REGION_SAVED) return
                lastSnapshot = ""
                scheduleScan(0L)
            }
        }
        formRegionReceiver = receiver
        val filter = IntentFilter(ObserverSelectionService.ACTION_REGION_SAVED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(receiver, filter)
    }

    private fun registerAntiMpResultReceiver() {
        if (antiMpResultReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ACTION_ANTI_MP_RESULT) return
                val command = intent.getStringExtra(EXTRA_ANTI_MP_COMMAND).orEmpty()
                val success = intent.getBooleanExtra(EXTRA_ANTI_MP_SUCCESS, false)
                if (pendingAntiMpReport == null || command != pendingAntiMpCommand) return
                if (!success) {
                    Toast.makeText(this@ReportChatAccessibilityService, "KSG Keyboard не смог отправить команду. Репорт сохранён.", Toast.LENGTH_LONG).show()
                    return
                }
                val report = pendingAntiMpReport ?: return
                if (pendingAntiMpStage == 0) {
                    val action = getSharedPreferences("gkeyboard_settings", MODE_PRIVATE)
                        .getString("anti_mp_action", "").orEmpty().trim()
                    if (action.isNotBlank()) {
                        val nextCommand = "$action ${report.optString("player_id")}"
                        pendingAntiMpStage = 1
                        pendingAntiMpCommand = nextCommand
                        if (sendAntiMpCommand(nextCommand)) {
                            Toast.makeText(this@ReportChatAccessibilityService, "Ответ отправлен. Выполняю дополнительное действие", Toast.LENGTH_SHORT).show()
                            return
                        }
                        Toast.makeText(this@ReportChatAccessibilityService, "Не удалось передать дополнительную команду. Репорт сохранён.", Toast.LENGTH_LONG).show()
                        return
                    }
                }
                removeAntiMpReport(report)
                pendingAntiMpReport = null
                pendingAntiMpCommand = ""
                pendingAntiMpObserved = false
                pendingAntiMpStage = 0
                Toast.makeText(this@ReportChatAccessibilityService, "Анти-МП: команда отправлена, репорт удалён", Toast.LENGTH_SHORT).show()
                updateAntiMpOverlay()
            }
        }
        antiMpResultReceiver = receiver
        val filter = IntentFilter(ACTION_ANTI_MP_RESULT)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(receiver, filter)
    }

    private fun sendAntiMpCommand(command: String): Boolean {
        if (Build.VERSION.SDK_INT < 21) return false
        return try {
            sendBroadcast(Intent(ACTION_ANTI_MP_SEND).setPackage(packageName)
                .putExtra(EXTRA_ANTI_MP_COMMAND, command))
            true
        } catch (_: Exception) {
            false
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
        antiMpResultReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) { } }
        antiMpResultReceiver = null
        formRegionReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) { } }
        formRegionReceiver = null
        hideAntiMpOverlay()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_ANTI_MP_SEND = "com.userimp.gkeyboard.action.ANTI_MP_SEND"
        private const val ACTION_ANTI_MP_RESULT = "com.userimp.gkeyboard.action.ANTI_MP_RESULT"
        private const val EXTRA_ANTI_MP_COMMAND = "anti_mp_command"
        private const val EXTRA_ANTI_MP_SUCCESS = "anti_mp_success"
        const val PREFS = "ksg_observer"
        const val KEY = "captured_player_lines"
        const val KEY_FORMS = "captured_forms"
        private const val MAX_STORED_FORMS = 40
        // Be tolerant of Accessibility splitting or spacing header fragments:
        // timestamp is optional; spaces around ADM, level, nickname/ID and colon
        // are accepted instead of requiring one exact layout.
        private val ADMIN_FORM = Regex("""^(?:(\d{1,2}:\d{2})\s*)?<\s*ADM\s*>\s*\(\s*([1-6])\s*\)\s*([A-Za-zА-Яа-яЁё0-9_]{2,24})\s*\[\s*(\d{1,6})\s*]\s*:\s*(/\S.*)$""")
        private val ADMIN_FORM_START = Regex("""^(?:(?:\d{1,2}:\d{2})\s*)?<\s*ADM\s*>\s*\(\s*[1-6]\s*\)""")
        // A look-ahead boundary for messages concatenated inside one Accessibility node.
        private val ADMIN_FORM_EMBEDDED_START = Regex("""(?=(?:(?:\d{1,2}:\d{2})\s*)?<\s*ADM\s*>\s*\(\s*[1-6]\s*\)\s*[A-Za-zА-Яа-яЁё0-9_]{2,24}\s*\[\s*\d{1,6}\s*]\s*:)""")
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
