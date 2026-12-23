package com.ncell.mod.core

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object NepalTime {
    const val ZONE_ID = "Asia/Kathmandu"
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    // SimpleDateFormat mutates its calendar during parsing. Each worker owns its
    // formatters and only allocates the fixed patterns it actually encounters.
    private val formats = ThreadLocal<HashMap<String, SimpleDateFormat>>()

    private fun format(pattern: String): SimpleDateFormat {
        val local = formats.get() ?: HashMap<String, SimpleDateFormat>().also { formats.set(it) }
        return local.getOrPut(pattern) {
            SimpleDateFormat(pattern, Locale.US).apply {
                isLenient = false
                timeZone = TimeZone.getTimeZone(if (pattern.endsWith("'Z'")) "UTC" else "GMT+05:45")
            }
        }
    }

    fun nowUtcIsoMillis(): String = format("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").format(Date())

    fun nowTroubleTicketDateTime(offsetMs: Long = 0L): String =
        format("yyyy-MM-dd HH:mm:ss")
            .format(Date(System.currentTimeMillis() + offsetMs))

    data class DateBounds(
        val startDate: String,
        val endDate: String,
        val fromIso: String,
        val toIso: String,
    )

    fun dateBounds(days: Int): DateBounds {
        val safeDays = days.coerceAtLeast(1)
        val todayMs = System.currentTimeMillis()
        val startMs = todayMs - (safeDays - 1).toLong() * DAY_MS
        val fmt = format("yyyy-MM-dd")
        val startDate = fmt.format(Date(startMs))
        val endDate = fmt.format(Date(todayMs))
        return DateBounds(
            startDate = startDate,
            endDate = endDate,
            fromIso = "${startDate}T00:00:00.000Z",
            toIso = "${endDate}T23:59:59.000Z",
        )
    }

    private val DATE_PATTERNS = arrayOf(
        "MMM dd yyyy HH:mm:ss",
        "MMM d yyyy HH:mm:ss",
        "MMM dd yyyy",
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss.SSS",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd",
        "dd-MM-yyyy",
        "dd/MM/yyyy",
    )

    fun parseDate(raw: String?): Date? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.equals("null", ignoreCase = true)) return null
        val position = ParsePosition(0)
        // Numeric dates never use an English month prefix.
        val start = if (text[0].isDigit()) 3 else 0
        for (i in start until DATE_PATTERNS.size) {
            position.index = 0
            position.errorIndex = -1
            format(DATE_PATTERNS[i]).parse(text, position)?.let { return it }
        }
        return null
    }

    private fun friendly(date: Date) = format("dd MMM yyyy").format(date)

    fun formatFriendlyDate(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.equals("null", ignoreCase = true)) return ""
        val parsed = parseDate(text) ?: return text
        return friendly(parsed)
    }

    /** Formats ISO/server timestamps into "YYYY/MM/DD" matching My Account dates (e.g. "2026/12/28"). */
    fun formatSlashDate(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.equals("null", ignoreCase = true)) return ""
        val parsed = parseDate(text)
        if (parsed != null) {
            val out = format("yyyy/MM/dd")
            return out.format(parsed)
        }
        val iso = text.take(10)
        if (iso.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) return iso.replace('-', '/')
        return text.take(10)
    }

    fun formatRechargeDate(text: String): String {
        if (text.length != 14 || !text.all { it.isDigit() }) return formatFriendlyDateTime(text).ifEmpty { text }
        val date = format("yyyyMMddHHmmss").parse(text, ParsePosition(0)) ?: return text
        return format("MMM d, yyyy | HH:mm").format(date)
    }

    fun formatFriendlyDateTime(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.equals("null", ignoreCase = true)) return ""
        val parsed = parseDate(text) ?: return text
        val out = format("dd MMM yyyy, hh:mm a")
        return out.format(parsed)
    }

    /** Matches original Ncell Home quota hint ("Less than a day left", "3 days left", or "28 Dec 2026"). */
    fun formatRemainingHint(raw: String?): String {
        val parsed = parseDate(raw) ?: return raw?.trim()?.takeUnless { it.equals("null", true) }.orEmpty()
        val diffMs = parsed.time - System.currentTimeMillis()
        if (diffMs <= 0L) return friendly(parsed)
        val days = diffMs / DAY_MS
        return when {
            days < 1L -> "Less than a day left"
            days == 1L -> "1 day left"
            days <= 30L -> "$days days left"
            else -> friendly(parsed)
        }
    }

    fun parseExpiryEpochMs(raw: Any?): Long? {
        if (raw == null) return null
        if (raw is Number) {
            val secs = raw.toLong()
            if (secs > 0) return System.currentTimeMillis() + secs * 1000L
        }
        val s = raw.toString().trim()
        if (s.isEmpty() || s.equals("null", ignoreCase = true)) return null
        s.toLongOrNull()?.let { secs ->
            if (secs > 0) return System.currentTimeMillis() + secs * 1000L
        }
        return parseDate(s)?.time
    }
}
