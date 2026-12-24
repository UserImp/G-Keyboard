package com.userimp.gkeyboard

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject

/**
 * Observer reads text exposed by Android Accessibility only.
 * No screenshots, OCR, periodic polling, overlay or selected screen region.
 */
class ReportChatAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val packageName = event.packageName?.toString() ?: return
        if (packageName == this.packageName) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> Unit
            else -> return
        }

        val lines = LinkedHashSet<String>()
        event.text?.forEach { addCandidateText(it?.toString().orEmpty(), lines) }
        event.source?.let { source ->
            collectNodeText(source, lines, 0)
            source.recycle()
        }
        rootInActiveWindow?.let { root ->
            collectNodeText(root, lines, 0)
            root.recycle()
        }
        storeLines(lines)
    }

    private fun storeLines(lines: MutableSet<String>) {
        if (lines.isEmpty()) return
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val stored = try { JSONArray(prefs.getString(KEY, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val known = HashSet(prefs.getStringSet(KEY_KNOWN, emptySet()) ?: emptySet())
        for (i in 0 until stored.length()) known.add(stored.optJSONObject(i)?.optString("raw").orEmpty())

        val orderedLines = lines.map { it.trim() }.filter { it.isNotBlank() }
        val candidates = LinkedHashSet<String>()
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
        prefs.edit()
            .putString(KEY, stored.toString())
            .putStringSet(KEY_KNOWN, known.filter { it.isNotBlank() }.toSet())
            .apply()
    }

    private fun addCandidateText(value: String, out: MutableSet<String>) {
        value.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.forEach(out::add)
    }

    private fun collectNodeText(node: AccessibilityNodeInfo?, out: MutableSet<String>, depth: Int) {
        if (node == null || depth > 18 || out.size > 150) return
        node.text?.toString()?.let { addCandidateText(it, out) }
        node.contentDescription?.toString()?.let { addCandidateText(it, out) }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectNodeText(child, out, depth + 1)
            child.recycle()
        }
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
