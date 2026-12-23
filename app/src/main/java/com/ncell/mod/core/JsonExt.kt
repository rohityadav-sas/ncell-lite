package com.ncell.mod.core

import org.json.JSONObject

fun JSONObject?.str(key: String): String {
    if (this == null || isNull(key)) return ""
    val v = optString(key, "").trim()
    return if (v.equals("null", ignoreCase = true)) "" else v
}

fun JSONObject?.firstStr(vararg keys: String): String {
    if (this == null) return ""
    for (k in keys) {
        val v = str(k)
        if (v.isNotEmpty()) return v
    }
    return ""
}

object NcellFormat {
    fun subscriberStatus(code: String): String = when (code.trim().uppercase()) {
        "B01", "ACTIVE", "1", "2", "" -> "Active"
        "B03" -> "Suspended"
        "B04" -> "Outgoing Blocked"
        else -> code.trim()
    }

    fun normalizeUom(raw: String): String = when {
        raw.equals("SMS-Items", ignoreCase = true) || raw.equals("SMS-Item", ignoreCase = true) -> "SMS"
        raw.equals("Minutes", ignoreCase = true) || raw.equals("Minute", ignoreCase = true) -> "mins"
        else -> raw.trim()
    }

    fun displayMetric(obj: JSONObject?): String {
        if (obj == null) return ""
        val formatted = obj.str("formatted")
        if (formatted.isNotEmpty()) return formatted
        val raw = obj.opt("value") ?: return ""
        if (raw === JSONObject.NULL) return ""
        val num = when (raw) {
            is Number -> raw.toDouble()
            else -> raw.toString().trim().toDoubleOrNull()
        }
        val unit = obj.firstStr("unit", "uom", "currency")
        if (num == null) {
            val s = raw.toString().trim()
            return if (unit.isEmpty()) s else "$s $unit"
        }
        return when (unit.uppercase()) {
            "B", "BYTES" -> when {
                num >= 1024.0 * 1024.0 * 1024.0 -> String.format(java.util.Locale.US, "%.2f GB", num / (1024.0 * 1024.0 * 1024.0))
                num >= 1024.0 * 1024.0 -> String.format(java.util.Locale.US, "%.1f MB", num / (1024.0 * 1024.0))
                num >= 1024.0 -> String.format(java.util.Locale.US, "%.1f KB", num / 1024.0)
                else -> "${num.toLong()} B"
            }
            "S", "SEC", "SECONDS" -> {
                val total = num.toLong()
                val m = total / 60
                val s = total % 60
                if (m > 0) "${m}m ${s}s" else "${s}s"
            }
            "ITEM", "ITEMS", "SMS-ITEM", "SMS-ITEMS" -> "${num.toLong()} SMS"
            "RS", "RS.", "NPR" -> String.format(java.util.Locale.US, "Rs. %.2f", num)
            "" -> if (num == num.toLong().toDouble()) num.toLong().toString() else String.format(java.util.Locale.US, "%.2f", num)
            else -> {
                val nStr = if (num == num.toLong().toDouble()) num.toLong().toString() else String.format(java.util.Locale.US, "%.2f", num)
                "$nStr $unit"
            }
        }
    }
}
