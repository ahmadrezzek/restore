package com.ispmanager.app.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import com.ispmanager.app.data.tr
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.ispmanager.app.data.Monitor
import com.ispmanager.app.data.Port
import com.ispmanager.app.data.formatBps
import kotlinx.coroutines.delay

@Composable
fun PortsScreen(vm: AppViewModel, embedded: Boolean = false) {
    val ports by vm.ports.collectAsStateWithLifecycle()
    val history by vm.portHistory.collectAsStateWithLifecycle()
    val res by vm.resource.collectAsStateWithLifecycle()
    val error by vm.portError.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current

    // Poll every 2 seconds, but only while the screen is really visible.
    LaunchedEffect(Unit) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            vm.loadPorts()
            while (true) {
                delay(2000)
                vm.tickPorts()
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (!embedded) Bar("Ports")
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            res?.let { r ->
                SectionCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text(r.board.ifBlank { "Router" }, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(tr("RouterOS %s · up %s", r.version, r.uptime), color = Ui.Muted, fontSize = 12.sp)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Metric("CPU", "${r.cpu}%", if (r.cpu >= 80) Ui.Bad else Ui.Good)
                        Metric("Memory", "${r.memUsedPercent}%", if (r.memUsedPercent >= 90) Ui.Bad else Ui.Good)
                        Metric("Temp", r.temperature?.let { "$it°C" } ?: "-", Ui.Off)
                    }
                }
            }
            error?.let {
                Surface(color = Ui.BadBg, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(it, color = Ui.Bad, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
                }
            }
            Text("Live · refreshes every 2 seconds", color = Ui.Muted, fontSize = 12.sp)

            val sorted = ports.sortedWith(compareBy({ if (it.type == "ether") 0 else 1 }, { it.name }))
            if (sorted.isEmpty() && error == null) Text("Loading ports...", color = Ui.Muted)
            sorted.forEach { p -> PortCard(p, history[p.name].orEmpty()) }
        }
    }
}

@Composable
private fun Metric(label: String, value: String, color: Color) {
    Column {
        Text(label, color = Ui.Muted, fontSize = 12.sp)
        Text(value, color = color, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    }
}

@Composable
private fun PortCard(p: Port, samples: List<Pair<Long, Long>>) {
    val slow = p.type == "ether" && p.running && Monitor.speedValue(p.rate).let { it in 1..100 }
    val (badge, fg, bg) = when {
        p.disabled -> Triple(tr("DISABLED"), Ui.Off, Ui.OffBg)
        !p.running -> Triple(tr("NO LINK"), Ui.Bad, Ui.BadBg)
        slow -> Triple(tr("UP %s", p.rate), Ui.Warn, Ui.WarnBg)
        p.rate.isNotBlank() -> Triple(tr("UP %s", p.rate), Ui.Good, Ui.GoodBg)
        else -> Triple(tr("UP"), Ui.Good, Ui.GoodBg)
    }
    Surface(
        color = Ui.Card,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, if (slow) Ui.WarnLine else Ui.Line, RoundedCornerShape(14.dp))
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    p.name + if (p.comment.isNotBlank()) " · ${p.comment}" else "",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    modifier = Modifier.weight(1f)
                )
                Pill(badge, fg, bg)
            }
            if (slow) {
                Text(tr("Linked at %s. Check the cable or the device on this port.", p.rate), color = Ui.Warn, fontSize = 12.sp)
            }
            if (p.running && !p.disabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Text("↓ ${formatBps(p.rxBps)}", color = Ui.Primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text("↑ ${formatBps(p.txBps)}", color = Ui.Orange, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    p.fullDuplex?.let {
                        Text(if (it) "Full duplex" else "Half duplex", color = if (it) Ui.Muted else Ui.Bad, fontSize = 12.sp)
                    }
                }
                Sparkline(
                    down = samples.map { it.first },
                    up = samples.map { it.second },
                    modifier = Modifier.fillMaxWidth().height(44.dp)
                )
            }
        }
    }
}
