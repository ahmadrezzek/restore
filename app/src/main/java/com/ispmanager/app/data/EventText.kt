package com.ispmanager.app.data

/** Turns a stored event into text in the language selected right now. */
private fun AlertEvent.arg(i: Int): String = args.getOrElse(i) { "" }

fun eventTitle(e: AlertEvent): String = when (e.kind) {
    "sector_down" -> tr("Sector %s%s is down", e.arg(0), e.arg(1))
    "sector_up" -> tr("Sector %s%s is back", e.arg(0), e.arg(1))
    "dish_down" -> tr("%s: dish stopped replying", e.arg(0))
    "dish_up" -> tr("%s: dish is replying again", e.arg(0))
    "port_down" -> tr("%s lost link", e.arg(0))
    "port_up" -> tr("%s is up again", e.arg(0))
    "port_rate" -> tr("%s slowed down", e.arg(0))
    "mass_drop" -> tr("%s subscribers disconnected at once", e.arg(0))
    "dup_session" -> tr("%s is connected from two places", e.arg(0))
    "rogue_dhcp" -> tr("Unknown DHCP server on the network (%s)", e.arg(0))
    "card_used" -> tr("Card %s was used for the first time", e.arg(0))
    "card_expired" -> tr("Card %s has expired", e.arg(0))
    "router_down" -> tr("Cannot reach the router")
    "router_up" -> tr("Router reachable again")
    else -> e.kind
}

fun eventDetail(e: AlertEvent): String = when (e.kind) {
    "sector_down" -> tr("%s subscribers affected · %s", e.arg(2), e.arg(3))
    "sector_up" -> tr("%s subscribers should reconnect", e.arg(2))
    "dish_down", "dish_up" -> e.arg(1)
    "port_down" -> e.arg(1)
    "port_up" -> e.arg(1)
    "port_rate" -> "${e.arg(1)} -> ${e.arg(2)}"
    "mass_drop" -> tr("%s online now, %s before", e.arg(1), e.arg(2))
    "dup_session" -> tr("The same account has two sessions. Check for a shared password.")
    "rogue_dhcp" -> if (e.arg(2).isNotBlank()) tr("Behind port %s (on %s)", e.arg(2), e.arg(1)) else tr("On %s. The port could not be found.", e.arg(1))
    "card_used", "card_expired" -> e.arg(1)
    "router_down", "router_up" -> e.arg(0)
    else -> ""
}

/** Events that deserve a phone notification (the rest only go to the log). */
val NOTIFY_KINDS = setOf("sector_down", "sector_up", "dish_down", "port_down", "port_rate", "router_down", "mass_drop", "dup_session", "rogue_dhcp", "card_used", "card_expired")

/** True for events that are bad news (red), false for recoveries (green). */
fun eventIsBad(kind: String) = kind in setOf("sector_down", "dish_down", "port_down", "router_down", "port_rate", "mass_drop", "dup_session", "rogue_dhcp")
