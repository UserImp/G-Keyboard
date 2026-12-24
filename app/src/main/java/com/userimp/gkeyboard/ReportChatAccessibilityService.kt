package com.userimp.gkeyboard

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject

/**
 * Experimental Observer source. It stores only player-like chat lines and
 * deliberately excludes explicit administrator/system response prefixes.
 * Actual report-vs-chat classification is validated on-device because the
 * game may expose plain text without its yellow color metadata.
 */
class ReportChatAccessibilityService : AccessibilityService() {
    private var lastScreenshotAt = 0L
    private val regionPollHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val regionPoll = object : Runnable {
        override fun run() {
            val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
            if (prefs.getBoolean("region_configured", false) && android.os.Build.VERSION.SDK_INT >= 30) {
                val rect = android.graphics.Rect(
                    prefs.getInt("region_left", 0), prefs.getInt("region_top", 0),
                    prefs.getInt("region_right", 0), prefs.getInt("region_bottom", 0)
                )
                captureSelectedRegion(rect)
            }
            regionPollHandler.postDelayed(this, 1100L)
        }
    }
    private val recognizer by lazy {
        com.google.mlkit.vision.text.TextRecognition.getClient(
            com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val packageName = event.packageName?.toString() ?: return
        if (packageName == this.packageName) return

        val lines = LinkedHashSet<String>()
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val regionEnabled = prefs.getBoolean("region_configured", false)
        val region = if (regionEnabled) android.graphics.Rect(
            prefs.getInt("region_left", 0), prefs.getInt("region_top", 0),
            prefs.getInt("region_right", 0), prefs.getInt("region_bottom", 0)
        ) else null
        if (region != null && android.os.Build.VERSION.SDK_INT >= 30) {
            captureSelectedRegion(region)
            return
        }
        if (region == null) {
            event.text?.forEach { value -> value?.toString()?.let { addCandidateText(it, lines) } }
        }
        collectNodeText(rootInActiveWindow, lines, 0, region)
        storeLines(lines)
    }

    private fun captureSelectedRegion(region: android.graphics.Rect) {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastScreenshotAt < 700L) return
        lastScreenshotAt = now
        try {
            takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        val hardware = result.hardwareBuffer
                        try {
                            val full = android.graphics.Bitmap.wrapHardwareBuffer(hardware, result.colorSpace)
                                ?.copy(android.graphics.Bitmap.Config.ARGB_8888, false) ?: return
                            val left = region.left.coerceIn(0, full.width - 1)
                            val top = region.top.coerceIn(0, full.height - 1)
                            val right = region.right.coerceIn(left + 1, full.width)
                            val bottom = region.bottom.coerceIn(top + 1, full.height)
                            val crop = android.graphics.Bitmap.createBitmap(full, left, top, right-left, bottom-top)
                            full.recycle()
                            val image = com.google.mlkit.vision.common.InputImage.fromBitmap(crop, 0)
                            recognizer.process(image)
                                .addOnSuccessListener { resultText ->
                                    val found = LinkedHashSet<String>()
                                    addCandidateText(resultText.text, found)
                                    storeLines(found)
                                    crop.recycle()
                                }
                                .addOnFailureListener { crop.recycle() }
                        } catch (_: Exception) {
                        } finally {
                            hardware.close()
                        }
                    }
                    override fun onFailure(errorCode: Int) = Unit
                })
        } catch (_: Exception) { }
    }

    private fun storeLines(lines: MutableSet<String>) {
        if (lines.isEmpty()) return
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val stored = try { JSONArray(prefs.getString(KEY, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        // Keep a persistent fingerprint history separate from the visible list.
        // This prevents an old report from reappearing after the visible list is trimmed.
        val known = HashSet(prefs.getStringSet(KEY_KNOWN, emptySet()) ?: emptySet())
        for (i in 0 until stored.length()) known.add(stored.optJSONObject(i)?.optString("raw").orEmpty())

        // Accessibility may expose one visual chat message as several text
        // nodes/lines. Try both individual lines and short adjacent-line groups,
        // so a report marker wrapped onto the next line is still recognized.
        val candidates = LinkedHashSet<String>()
        val orderedLines = lines.map { it.trim() }.filter { it.isNotBlank() }
        candidates.addAll(orderedLines)
        for (start in orderedLines.indices) {
            val combined = StringBuilder()
            for (end in start until minOf(orderedLines.size, start + 4)) {
                if (combined.isNotEmpty()) combined.append(' ')
                combined.append(orderedLines[end])
                candidates.add(combined.toString())
            }
        }

        candidates.forEach { line ->
            val match = PLAYER_LINE.matchEntire(line.trim()) ?: return@forEach
            val raw = line.trim()
            if (raw.isBlank() || raw.length > 420 || raw in known) return@forEach
            if (EXCLUDED.any { raw.startsWith(it, ignoreCase = true) }) return@forEach
            val nick = match.groupValues[2]
            val id = match.groupValues[3]
            val message = match.groupValues[4].trim()
            val reportCount = match.groupValues[5].toIntOrNull() ?: return@forEach
            if (message.isBlank()) return@forEach
            stored.put(JSONObject().apply {
                put("raw", raw)
                put("nick", nick)
                put("player_id", id)
                put("message", message)
                put("report_count", reportCount)
                put("time", match.groupValues[1].trim().take(5))
                put("received_at", System.currentTimeMillis())
            })
            known.add(raw)
        }
        while (stored.length() > 100) stored.remove(0)
        // The fingerprint contains the complete source line: time, nickname, ID,
        // message text and report marker/count. Save it across service restarts.
        prefs.edit()
            .putString(KEY, stored.toString())
            .putStringSet(KEY_KNOWN, known.filter { it.isNotBlank() }.toSet())
            .apply()
    }

    private fun addCandidateText(value: String, out: MutableSet<String>) {
        value.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.forEach(out::add)
    }

    private fun collectNodeText(node: AccessibilityNodeInfo?, out: MutableSet<String>, depth: Int, region: android.graphics.Rect?) {
        if (node == null || depth > 18 || out.size > 100) return
        if (region != null) {
            val bounds = android.graphics.Rect()
            node.getBoundsInScreen(bounds)
            if (!android.graphics.Rect.intersects(region, bounds)) return
        }
        node.text?.toString()?.let { addCandidateText(it, out) }
        node.contentDescription?.toString()?.let { addCandidateText(it, out) }
        for (i in 0 until node.childCount) collectNodeText(node.getChild(i), out, depth + 1, region)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        regionPollHandler.removeCallbacks(regionPoll)
        regionPollHandler.post(regionPoll)
    }

    override fun onDestroy() {
        regionPollHandler.removeCallbacks(regionPoll)
        try { recognizer.close() } catch (_: Exception) { }
        super.onDestroy()
    }

    override fun onInterrupt() = Unit

    companion object {
        const val PREFS = "ksg_observer"
        const val KEY = "captured_player_lines"
        private const val KEY_KNOWN = "known_report_fingerprints"
        private val PLAYER_LINE = Regex("""^((?:\d{1,2}:\d{2})\s+)?([A-Za-zА-Яа-яЁё0-9_]{2,24})\[(\d{1,6})]:\s*(.*?)\s*\[К-во репорта:\s*(\d+)\]\s*$""")
        private val EXCLUDED = listOf("<ADM>", "[ADM]", "Администратор", "Система", "SERVER")
    }
}