package com.userimp.gkeyboard

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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

    private fun updateGameForeground(appPackage: String) {
        if (appPackage.isBlank() || appPackage == packageName) return
        if (appPackage in gamePackages) {
            startGameSession(appPackage)
            return
        }
        if (appPackage == "com.android.systemui" ||
            appPackage.startsWith("com.android.inputmethod") ||
            appPackage.startsWith("com.google.android.inputmethod") ||
            appPackage.startsWith("com.miui.") ||
            appPackage.startsWith("com.swiftkey")
        ) return
        if (activeGamePackage != null) stopGameSession()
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

    override fun onInterrupt() {
        // Interruptions can be temporary (for example, the IME opening).
        // Keep the foreground session; onDestroy or a real app switch will close it.
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(scanRunnable)
        stopGameSession()
        mainHandler.removeCallbacks(playtimeTick)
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
