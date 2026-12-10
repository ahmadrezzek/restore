package com.ispmanager.app.data

import java.time.LocalDate
import java.util.Locale

data class RouterConn(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val username: String,
    val password: String,
    val useHttps: Boolean,
    val certFingerprint: String?
)

data class Profile(
    val id: String,
    val name: String,
    val rateLimit: String,
    val localAddress: String,
    val remoteAddress: String,
    /** Monthly price in USD, kept in the profile comment as "price:15". */
    val price: Double? = null,
    /** Any other text that was already in the profile comment. */
    val extraComment: String = ""
)

/** Everything the app keeps inside the PPP secret comment. */
data class PayInfo(
    val name: String = "",
    val phone: String = "",
    val day: Int? = null,
    val fee: Double? = null,
    val sector: Int? = null,
    val dishIp: String = "",
    /** year -> (month -> paid) */
    val months: Map<Int, Map<Int, Boolean>> = emptyMap(),
    /** Grace date: the subscriber may stay unpaid until this day. */
    val until: LocalDate? = null,
    /** MAC address of the dish. Some dishes show no address on the sector radio, so the MAC is the reliable key. */
    val dishMac: String = "",
    /** A fixed amount taken off the monthly fee for this subscriber (not a percentage). */
    val discount: Double? = null
) {
    /** The fee after the discount. This is what the subscriber pays. */
    val net: Double? get() = fee?.let { (it - (discount ?: 0.0)).coerceAtLeast(0.0) }

    fun isPaid(year: Int, month: Int): Boolean? = months[year]?.get(month)

    fun withMonth(year: Int, month: Int, paid: Boolean): PayInfo {
        val updated = (months[year] ?: emptyMap()) + (month to paid)
        return copy(months = months + (year to updated))
    }
}

data class Subscriber(
    val id: String,
    val username: String,
    val profile: String,
    val disabled: Boolean,
    val rawComment: String,
    val info: PayInfo,
    val online: Boolean,
    val address: String,
    val uptime: String,
    val lastLoggedOut: String = "",
    val lastReason: String = ""
) {
    val label: String get() = info.name.ifBlank { username }
}

enum class PayKind { PAID, SOON, UNPAID }

data class PayStatus(val kind: PayKind, val label: String)

fun payStatus(info: PayInfo, today: LocalDate = LocalDate.now()): PayStatus {
    if (info.isPaid(today.year, today.monthValue) == true) {
        return PayStatus(PayKind.PAID, "Paid")
    }
    val until = info.until
    if (until != null && !until.isBefore(today)) {
        return PayStatus(PayKind.SOON, tr("Extended to %s", until.monthValue.toString() + "/" + until.dayOfMonth))
    }
    val day = info.day
    if (day != null) {
        val left = day - today.dayOfMonth
        if (left == 0) return PayStatus(PayKind.SOON, "Due today")
        if (left > 0) return PayStatus(PayKind.SOON, tr("Due in %sd", left))
    }
    return PayStatus(PayKind.UNPAID, "Unpaid")
}

/**
 * Every month the subscriber still owes, oldest first, as (year, month).
 * It starts at the earliest month recorded for him; any month after that without a "paid"
 * mark counts as owed. The current month counts only when his status is Unpaid.
 */
fun unpaidMonths(info: PayInfo, today: LocalDate = LocalDate.now()): List<Pair<Int, Int>> {
    val recorded = info.months.flatMap { (y, m) -> m.keys.map { y to it } }
    val currentOwed = payStatus(info, today).kind == PayKind.UNPAID
    val start = recorded.minWithOrNull(compareBy({ it.first }, { it.second }))
        ?: return if (currentOwed) listOf(today.year to today.monthValue) else emptyList()
    val out = mutableListOf<Pair<Int, Int>>()
    var d = LocalDate.of(start.first, start.second, 1)
    val end = LocalDate.of(today.year, today.monthValue, 1)
    while (!d.isAfter(end)) {
        val isCurrent = d == end
        val paid = info.isPaid(d.year, d.monthValue) == true
        if (!paid && (!isCurrent || currentOwed)) out += d.year to d.monthValue
        d = d.plusMonths(1)
    }
    return out
}

/**
 * A sector is one transmitter dish (AP). It lives in the router as a Netwatch
 * entry that pings the AP; its details are kept in the Netwatch comment.
 */
data class Sector(
    val id: String,
    val host: String,
    val num: Int,
    val name: String,
    val location: String,
    val band: String,
    val brand: String,
    val azimuth: Int?,
    val max: Int,
    val interval: String,
    val status: String,
    val since: String,
    val rawComment: String
) {
    val isDown: Boolean get() = status.equals("down", ignoreCase = true)
    val isUp: Boolean get() = status.equals("up", ignoreCase = true)
}

/** A Netwatch entry that pings one subscriber's receiver dish. Comment: "Dish | username". */
data class DishWatch(
    val id: String,
    val host: String,
    val user: String,
    val status: String,
    val since: String
) {
    val isDown: Boolean get() = status.equals("down", ignoreCase = true)
    val isUp: Boolean get() = status.equals("up", ignoreCase = true)
}

data class Port(
    val name: String,
    val type: String,
    val running: Boolean,
    val disabled: Boolean,
    val comment: String,
    val rate: String = "",
    val fullDuplex: Boolean? = null,
    val rxBps: Long = 0,
    val txBps: Long = 0
)

data class PingResult(val avgMs: Double?, val lossPercent: Int, val sent: Int, val received: Int)

data class ResourceInfo(
    val identity: String,
    val board: String,
    val version: String,
    val cpu: Int,
    val memUsedPercent: Int,
    val uptime: String,
    val temperature: String?,
    val voltage: String?,
    val storageUsedPercent: Int
)

data class RouterFile(val name: String, val sizeBytes: Long, val created: String, val id: String = "")

/**
 * One thing the monitor saw. It keeps the kind and the raw values, not a sentence, so the
 * text can be shown in whichever language is selected (see EventText.kt).
 */
data class AlertEvent(val time: Long, val kind: String, val args: List<String>)

fun formatBps(bps: Long): String = when {
    bps >= 1_000_000_000L -> String.format(Locale.US, "%.2f Gbps", bps / 1e9)
    bps >= 1_000_000L -> String.format(Locale.US, "%.1f Mbps", bps / 1e6)
    bps >= 1_000L -> String.format(Locale.US, "%.0f Kbps", bps / 1e3)
    else -> "$bps bps"
}

/** Failed logins found in the router log: PPP users (name, count) and router logins (text, count). */
data class SecurityInfo(val pppFailures: List<Pair<String, Int>>, val routerFailures: List<Pair<String, Int>>)

/** A simple queue made by the app that lifts the speed limit. Name "free-all" or "free-u-USER". */
data class FreeQueue(
    val id: String,
    val name: String,
    val target: String,
    val time: String,
    val disabled: Boolean
)
