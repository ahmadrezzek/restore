package com.ispmanager.app.data

import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** RouterOS durations such as "1w2d3h4m5s" to seconds. */
fun rosSeconds(text: String): Long {
    if (text.isBlank()) return 0
    var total = 0L
    for (m in Regex("(\\d+)([wdhms])").findAll(text)) {
        val n = m.groupValues[1].toLong()
        total += n * when (m.groupValues[2]) {
            "w" -> 604800L; "d" -> 86400L; "h" -> 3600L; "m" -> 60L; else -> 1L
        }
    }
    return total
}

private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

/** RouterOS dates: "nov/15/2026 10:20:30" or "2026-11-15 10:20:30". The router clock is assumed to match the phone. */
fun parseRosDateTime(text: String): LocalDateTime? {
    val t = text.trim()
    if (t.isEmpty()) return null
    try {
        Regex("^([a-zA-Z]{3})/(\\d{1,2})/(\\d{4})\\s+(\\d{2}):(\\d{2}):(\\d{2})$").find(t)?.let { m ->
            val mo = months.indexOf(m.groupValues[1].lowercase()) + 1
            if (mo == 0) return null
            return LocalDateTime.of(m.groupValues[3].toInt(), mo, m.groupValues[2].toInt(),
                m.groupValues[4].toInt(), m.groupValues[5].toInt(), m.groupValues[6].toInt())
        }
        return LocalDateTime.parse(t.replace(' ', 'T'), DateTimeFormatter.ISO_LOCAL_DATE_TIME)
    } catch (e: Exception) {
        return null
    }
}

fun secondsSince(text: String): Long? =
    parseRosDateTime(text)?.let { Duration.between(it, LocalDateTime.now()).seconds.coerceAtLeast(0) }

/** Duration in the language selected in the app. */
fun durationText(sec: Long): String {
    val d = sec / 86400
    val h = sec % 86400 / 3600
    val m = sec % 3600 / 60
    val parts = mutableListOf<String>()
    if (d > 0) parts += tr("%s d", d)
    if (h > 0) parts += tr("%s h", h)
    if (d == 0L && (m > 0 || h == 0L)) parts += tr("%s min", m)
    return parts.joinToString(" ")
}

/** Duration in Arabic, for messages sent to subscribers. */
fun durationAr(sec: Long): String {
    val d = sec / 86400
    val h = sec % 86400 / 3600
    val m = sec % 3600 / 60
    val parts = mutableListOf<String>()
    if (d > 0) parts += (if (d == 1L) "يوم" else if (d == 2L) "يومان" else "$d أيام")
    if (h > 0) parts += (if (h == 1L) "ساعة" else if (h == 2L) "ساعتان" else if (h <= 10) "$h ساعات" else "$h ساعة")
    if (d == 0L && (m > 0 || h == 0L)) parts += (if (m == 1L) "دقيقة" else if (m == 2L) "دقيقتان" else if (m <= 10) "$m دقائق" else "$m دقيقة")
    return parts.joinToString(" و")
}

fun mbps(bps: Long): String = String.format(Locale.US, "%.2f", bps / 1e6)

/** Why the last session ended, in plain words. Returns (English key text, Arabic text). */
fun disconnectHint(reason: String): Pair<String, String>? {
    val r = reason.lowercase()
    return when {
        r.isBlank() -> null
        "not responding" in r || "lcp" in r || "keepalive" in r || "timeout" in r ->
            "The link stopped replying (signal, power or cable on the subscriber side)." to
                "توقف الرد على الوصلة (إشارة أو كهرباء أو كبل من جهة المشترك)."
        "user request" in r || "terminated" in r || "peer" in r && "request" in r ->
            "The subscriber's router closed the connection (restart or power off)." to
                "راوتر المشترك أغلق الاتصال (إعادة تشغيل أو إطفاء)."
        "auth" in r || "password" in r || "chap" in r || "pap" in r ->
            "Login failed (wrong password or the account was changed)." to
                "فشل تسجيل الدخول (كلمة المرور خاطئة أو تغيّر الحساب)."
        "admin" in r || "kicked" in r || "removed" in r ->
            "The connection was closed from the router." to "تم إغلاق الاتصال من جهة الراوتر."
        "carrier" in r || "link" in r || "down" in r ->
            "The physical link went down." to "انقطعت الوصلة الفيزيائية."
        else -> reason to reason
    }
}

private val dayNames = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")

private fun queueClock(min: Int): String = when {
    min <= 0 -> "0s"
    min >= 1440 -> "1d"
    min % 60 == 0 -> "${min / 60}h"
    else -> "${min / 60}h${min % 60}m"
}

/** RouterOS simple-queue time, e.g. "8h-20h,mon,tue". [days] are 0=Sunday .. 6=Saturday. */
fun encodeQueueTime(fromMin: Int, toMin: Int, days: Set<Int>): String =
    queueClock(fromMin) + "-" + queueClock(toMin) + "," + (0..6).filter { it in days }.joinToString(",") { dayNames[it] }

class QueueSchedule(val fromMin: Int, val toMin: Int, val days: Set<Int>) {
    val always: Boolean get() = fromMin == 0 && toMin >= 1440 && days.size == 7
}

fun decodeQueueTime(t: String): QueueSchedule {
    val parts = t.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    val range = parts.firstOrNull { it.contains("-") }?.split("-")
    val from = range?.getOrNull(0)?.let { (rosSeconds(it) / 60).toInt() } ?: 0
    val to = range?.getOrNull(1)?.let { (rosSeconds(it) / 60).toInt() } ?: 1440
    val d = parts.mapNotNull { p -> dayNames.indexOf(p.lowercase()).takeIf { it >= 0 } }.toSet()
    return QueueSchedule(from, to, if (d.isEmpty()) (0..6).toSet() else d)
}

fun clockText(min: Int): String = String.format(Locale.US, "%02d:%02d", (min / 60) % 24, min % 60)

fun parseClock(t: String): Int? {
    val m = Regex("^(\\d{1,2}):(\\d{2})$").find(t.trim()) ?: return null
    val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt()
    return if (h in 0..24 && mi in 0..59) h * 60 + mi else null
}
