package com.ispmanager.app.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.ispmanager.app.data.tr
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ispmanager.app.data.AlertEvent
import com.ispmanager.app.data.eventDetail
import com.ispmanager.app.data.eventIsBad
import com.ispmanager.app.data.eventTitle
import com.ispmanager.app.data.MonitorPrefs

@Composable
fun AlertsScreen(vm: AppViewModel, onOpenSector: (String) -> Unit, onOpenSub: (String) -> Unit, onOpenTools: () -> Unit, embedded: Boolean = false) {
    val sectors by vm.sectors.collectAsStateWithLifecycle()
    val dishes by vm.dishes.collectAsStateWithLifecycle()
    val subs by vm.subscribers.collectAsStateWithLifecycle()
    val events by vm.events.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val security by vm.security.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.loadSecurity() }
    val alertsOn = MonitorPrefs(context).enabled

    val downSectors = sectors.filter { it.isDown }
    val downNums = downSectors.map { it.num }.toSet()
    val subsByUser = subs.associateBy { it.username }
    // A dish that is down only counts on its own when its sector is still up.
    val lonelyDishes = dishes.filter { d ->
        d.isDown && (subsByUser[d.user]?.info?.sector).let { it == null || it !in downNums }
    }
    val almostFull = sectors.filter { s ->
        val used = subs.count { it.info.sector == s.num }
        s.max > 0 && used.toFloat() / s.max >= 0.9f
    }
    val clear = downSectors.isEmpty() && lonelyDishes.isEmpty()

    Column(Modifier.fillMaxSize()) {
        if (!embedded) Bar("Alerts", actions = {
            IconButton(onClick = { vm.refresh() }) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
        })
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!alertsOn) {
                Surface(color = Ui.WarnBg, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().clickable { onOpenTools() }) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Background alerts are off", fontWeight = FontWeight.Bold, color = Ui.Warn)
                        Text("Turn them on in Settings to get a notification when a sector goes down.", fontSize = 13.sp)
                    }
                }
            }

            if (clear) {
                Surface(color = Ui.GoodBg, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Everything is replying", fontWeight = FontWeight.Bold, color = Ui.Good)
                        Text(tr("%s sectors up · %s dishes up", sectors.count { it.isUp }, dishes.count { it.isUp }), fontSize = 13.sp)
                    }
                }
            }

            downSectors.forEach { s ->
                val affected = subs.filter { it.info.sector == s.num }
                Surface(
                    color = Ui.BadBg,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().clickable { onOpenSector(s.id) }
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(tr("ACTIVE INCIDENT") + if (s.since.isNotBlank()) " · " + tr("since %s", s.since) else "", color = Ui.Bad, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(
                            tr("%s is not replying", sectorTitle(s.num, s.name)),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(tr("%s · %s subscribers affected (%s offline)", s.host, affected.size, affected.count { !it.online }), fontSize = 13.sp)
                    }
                }
            }

            if (lonelyDishes.isNotEmpty()) {
                Text("Dishes not replying (sector is up)", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                lonelyDishes.forEach { d ->
                    val sub = subsByUser[d.user]
                    Surface(
                        color = Ui.Card,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, Ui.BadLine, RoundedCornerShape(14.dp))
                            .clickable { sub?.let { onOpenSub(it.id) } }
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(sub?.label ?: d.user, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                Text(
                                    listOf(d.host, sub?.info?.sector?.let { tr("Sector %s", it) }.orEmpty())
                                        .filter { it.isNotBlank() }.joinToString(" · "),
                                    color = Ui.Muted,
                                    fontSize = 12.sp
                                )
                            }
                            StatusDot(if (sub?.online == true) "Account online" else "No reply", Ui.Bad)
                        }
                    }
                }
            }

            if (almostFull.isNotEmpty()) {
                Text("Sectors almost full", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                almostFull.forEach { s ->
                    val used = subs.count { it.info.sector == s.num }
                    Text(tr("Sector %s: %s / %s receivers", s.num, used, s.max), color = Ui.Warn, fontSize = 13.sp)
                }
            }

            security?.let { sec ->
                if (sec.pppFailures.isNotEmpty() || sec.routerFailures.isNotEmpty()) {
                    SectionCard("Security") {
                        if (sec.pppFailures.isNotEmpty()) {
                            Text("Failed subscriber logins (router log)", color = Ui.Muted, fontSize = 12.sp)
                            sec.pppFailures.take(5).forEach { (u, n) ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(u, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    Pill(tr("%s times", n), Ui.Warn, Ui.WarnBg)
                                }
                            }
                        }
                        if (sec.routerFailures.isNotEmpty()) {
                            Text("Failed logins to the router itself", color = Ui.Bad, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            sec.routerFailures.take(5).forEach { (u, n) ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(u, fontSize = 13.sp)
                                    Pill(tr("%s times", n), Ui.Bad, Ui.BadBg)
                                }
                            }
                        }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Recent events", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                if (events.isNotEmpty()) TextButton(onClick = { vm.clearEvents() }) { Text("Clear") }
            }
            if (events.isEmpty()) {
                Text(
                    "No events yet. They are recorded while background alerts are on.",
                    color = Ui.Muted,
                    fontSize = 13.sp
                )
            } else {
                SectionCard {
                    events.take(40).forEach { e -> EventRow(e) }
                }
            }
        }
    }
}

@Composable
private fun EventRow(e: AlertEvent) {
    val color = when {
        e.kind == "port_rate" -> Ui.Warn
        eventIsBad(e.kind) -> Ui.Bad
        else -> Ui.Good
    }
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(ago(e.time), color = Ui.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp).fillMaxWidth(0.22f))
        Column {
            Text(eventTitle(e), color = color, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            eventDetail(e).let { d -> if (d.isNotBlank()) Text(d, color = Ui.Muted, fontSize = 12.sp) }
        }
    }
}
