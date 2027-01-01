package com.userimp.gkeyboard

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Local-only activity statistics. All day/week boundaries use Moscow time. */
object ActivityStats {
    private const val PREFS = "ksg_activity"
    private const val DAYS = "daily_stats"
    private const val TOTAL_REPORTS = "total_reports"
    private val zone: TimeZone get() = TimeZone.getTimeZone("Europe/Moscow")

    data class Day(val reports: Int, val playMillis: Long, val smartPlayMillis: Long, val isToday: Boolean)
    data class Snapshot(
        val weekReports: Int,
        val weekPlayMillis: Long,
        val weekSmartPlayMillis: Long,
        val totalReports: Int,
        val totalPlayMillis: Long,
        val totalSmartPlayMillis: Long,
        val days: List<Day>
    )

    @Synchronized
    fun recordAnsweredReport(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val data = readDays(prefs.getString(DAYS, "{}"))
        val key = dayKey(System.currentTimeMillis())
        val day = data.optJSONObject(key) ?: JSONObject()
        day.put("reports", day.optInt("reports", 0) + 1)
        day.put("play_ms", day.optLong("play_ms", 0L))
        day.put("smart_play_ms", day.optLong("smart_play_ms", 0L))
        data.put(key, day)
        prefs.edit()
            .putString(DAYS, data.toString())
            .putInt(TOTAL_REPORTS, prefs.getInt(TOTAL_REPORTS, 0) + 1)
            .apply()
    }

    /** Adds an elapsed foreground interval, splitting it at Moscow midnight. */
    @Synchronized
    fun addPlaytime(context: Context, startMillis: Long, endMillis: Long) {
        if (endMillis <= startMillis) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val data = readDays(prefs.getString(DAYS, "{}"))
        var cursor = startMillis
        while (cursor < endMillis) {
            val calendar = Calendar.getInstance(zone, Locale.ROOT).apply { timeInMillis = cursor }
            calendar.add(Calendar.DAY_OF_MONTH, 1)
            calendar.set(Calendar.HOUR_OF_DAY, 0)
            calendar.set(Calendar.MINUTE, 0)
            calendar.set(Calendar.SECOND, 0)
            calendar.set(Calendar.MILLISECOND, 0)
            val boundary = calendar.timeInMillis
            val segmentEnd = minOf(endMillis, boundary)
            val key = dayKey(cursor)
            val day = data.optJSONObject(key) ?: JSONObject()
            day.put("reports", day.optInt("reports", 0))
            day.put("play_ms", day.optLong("play_ms", 0L) + (segmentEnd - cursor))
            val smartStart = (calendar.clone() as Calendar).apply {
                timeInMillis = cursor
                set(Calendar.HOUR_OF_DAY, 8); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val smartSegmentStart = maxOf(cursor, smartStart)
            val smartDuration = (segmentEnd - smartSegmentStart).coerceAtLeast(0L)
            day.put("smart_play_ms", day.optLong("smart_play_ms", 0L) + smartDuration)
            data.put(key, day)
            cursor = segmentEnd
        }
        prefs.edit().putString(DAYS, data.toString()).apply()
    }

    @Synchronized
    fun snapshot(context: Context): Snapshot {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val data = readDays(prefs.getString(DAYS, "{}"))
        val today = Calendar.getInstance(zone, Locale.ROOT)
        val monday = (today.clone() as Calendar).apply {
            val offset = (get(Calendar.DAY_OF_WEEK) + 5) % 7
            add(Calendar.DAY_OF_MONTH, -offset)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val days = (0..6).map { index ->
            val dayCalendar = (monday.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, index) }
            val key = dayKey(dayCalendar.timeInMillis)
            val value = data.optJSONObject(key) ?: JSONObject()
            Day(value.optInt("reports", 0), value.optLong("play_ms", 0L), value.optLong("smart_play_ms", 0L), key == dayKey(System.currentTimeMillis()))
        }
        var totalPlayMillis = 0L
        var totalSmartPlayMillis = 0L
        val keys = data.keys()
        while (keys.hasNext()) {
            val value = data.optJSONObject(keys.next()) ?: continue
            totalPlayMillis += value.optLong("play_ms", 0L)
            totalSmartPlayMillis += value.optLong("smart_play_ms", 0L)
        }
        return Snapshot(
            weekReports = days.sumOf { it.reports },
            weekPlayMillis = days.sumOf { it.playMillis },
            weekSmartPlayMillis = days.sumOf { it.smartPlayMillis },
            totalReports = prefs.getInt(TOTAL_REPORTS, 0),
            totalPlayMillis = totalPlayMillis,
            totalSmartPlayMillis = totalSmartPlayMillis,
            days = days
        )
    }

    /** Clears only the current Moscow week. Lifetime report total is preserved. */
    @Synchronized
    fun clearCurrentWeek(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val data = readDays(prefs.getString(DAYS, "{}"))
        val today = Calendar.getInstance(zone, Locale.ROOT)
        val offset = (today.get(Calendar.DAY_OF_WEEK) + 5) % 7
        today.add(Calendar.DAY_OF_MONTH, -offset)
        for (i in 0..6) {
            data.remove(dayKey(today.timeInMillis))
            today.add(Calendar.DAY_OF_MONTH, 1)
        }
        prefs.edit().putString(DAYS, data.toString()).apply()
    }

    private fun readDays(raw: String?): JSONObject = try {
        JSONObject(raw ?: "{}")
    } catch (_: Exception) {
        JSONObject()
    }

    private fun dayKey(time: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = zone }.format(Date(time))
}
