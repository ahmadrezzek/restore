package com.ispmanager.app.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ispmanager.app.data.Subscriber
import com.ispmanager.app.data.clockText
import com.ispmanager.app.data.decodeQueueTime
import com.ispmanager.app.data.encodeQueueTime
import com.ispmanager.app.data.parseClock
import com.ispmanager.app.data.tr

private val dayLabels = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

/** "Open speed for everyone": one simple queue at the top of the list with a 1G limit, optionally on a schedule. */
@Composable
fun FreeAllCard(vm: AppViewModel) {
    val queues by vm.freeQueues.collectAsStateWithLifecycle()
    val q = queues.firstOrNull { it.name == "free-all" }
    var dialog by remember { mutableStateOf(false) }
    val active = q != null && !q.disabled
    val sched = q?.let { decodeQueueTime(it.time) }

    SectionCard("Open speed for everyone") {
        Text(
            when {
                q == null -> "Off. Every subscriber uses the limit of his package."
                !active -> "Stopped. Every subscriber uses the limit of his package."
                sched != null && !sched.always ->
                    tr("On during %s to %s", clockText(sched.fromMin), clockText(sched.toMin))
                else -> "On now. Everyone gets the full speed."
            },
            color = if (active) Ui.Good else Ui.Muted, fontWeight = FontWeight.SemiBold, fontSize = 13.sp
        )
        Text(
            "Adds a simple queue at the top of the list with max limit 1G. Remove or stop it to go back to the package limits.",
            color = Ui.Muted, fontSize = 12.sp
        )
        OutlinedButton(onClick = { dialog = true }, modifier = Modifier.fillMaxWidth()) {
            Text(if (q == null) "Set up" else "Change")
        }
    }

    if (dialog) {
        var target by remember { mutableStateOf(q?.target?.ifBlank { null } ?: "0.0.0.0/0") }
        var scheduled by remember { mutableStateOf(sched?.always == false) }
        var from by remember { mutableStateOf(clockText(sched?.fromMin ?: 0)) }
        var to by remember { mutableStateOf(clockText(if ((sched?.toMin ?: 1440) >= 1440) 0 else sched!!.toMin)) }
        var days by remember { mutableStateOf(sched?.days ?: (0..6).toSet()) }
        val fromMin = parseClock(from)
        val toMin = parseClock(to)?.let { if (it == 0 && scheduled) 1440 else it }
        val valid = target.isNotBlank() && (!scheduled || (fromMin != null && toMin != null && days.isNotEmpty()))
        AlertDialog(
            onDismissRequest = { dialog = false },
            title = { Text("Open speed for everyone") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        target, { target = it }, singleLine = true,
                        label = { Text("Applies to (address or network)") },
                        supportingText = { Text("0.0.0.0/0 means all subscribers. Use your subscribers' network to be exact, for example 10.10.0.0/16.") }
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Use a schedule", Modifier.weight(1f))
                        Switch(checked = scheduled, onCheckedChange = { scheduled = it })
                    }
                    if (scheduled) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(from, { from = it }, singleLine = true, label = { Text("From (HH:MM)") }, modifier = Modifier.weight(1f))
                            OutlinedTextField(to, { to = it }, singleLine = true, label = { Text("To (HH:MM)") }, modifier = Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            dayLabels.forEachIndexed { i, d ->
                                val on = i in days
                                Surface(
                                    color = if (on) Ui.Primary else Ui.Card,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f).border(1.dp, Ui.Line, RoundedCornerShape(10.dp))
                                        .clickable { days = if (on) days - i else days + i }
                                ) {
                                    Text(
                                        tr(d), fontSize = 11.sp, color = if (on) androidx.compose.ui.graphics.Color.White else Ui.Muted,
                                        modifier = Modifier.padding(vertical = 8.dp).fillMaxWidth(),
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                    )
                                }
                            }
                        }
                        Text("Between these hours, on the chosen days, everyone gets the full speed.", color = Ui.Muted, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = valid, onClick = {
                    val time = if (scheduled) encodeQueueTime(fromMin!!, toMin!!, days) else encodeQueueTime(0, 1440, (0..6).toSet())
                    vm.saveFree("free-all", target.trim(), time, true, tr("Open speed is on"))
                    dialog = false
                }) { Text("Turn on") }
            },
            dismissButton = {
                Row {
                    if (q != null) {
                        TextButton(onClick = {
                            vm.saveFree("free-all", q.target, q.time, false, tr("Stopped")); dialog = false
                        }) { Text("Stop") }
                        TextButton(onClick = { vm.removeFree(q); dialog = false }) { Text("Remove", color = Ui.Bad) }
                    }
                    TextButton(onClick = { dialog = false }) { Text("Cancel") }
                }
            }
        )
    }
}

/** Opens the speed for one subscriber with a queue on his PPPoE address. */
@Composable
fun FreeSubCard(vm: AppViewModel, s: Subscriber) {
    val queues by vm.freeQueues.collectAsStateWithLifecycle()
    val q = queues.firstOrNull { it.name == "free-u-" + s.username }
    val active = q != null && !q.disabled
    val target = s.address.takeIf { it.isNotBlank() }?.let { "$it/32" }
    val stale = active && target != null && !q!!.target.startsWith(s.address)

    SectionCard("Open speed for this subscriber") {
        Text(
            when {
                active -> tr("On for %s. He gets the full speed.", q!!.target)
                else -> tr("Off. He uses the limit of his package.")
            },
            color = if (active) Ui.Good else Ui.Muted, fontWeight = FontWeight.SemiBold, fontSize = 13.sp
        )
        if (stale) Text("He reconnected with a new address. Update the queue.", color = Ui.Warn, fontSize = 12.sp)
        Text("Adds a simple queue on his account address with max limit 1G at the top of the list.", color = Ui.Muted, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            if (!active || stale) {
                IconAction(Icons.Filled.Speed, if (stale) "Update address" else "Open speed", Modifier.weight(1f), enabled = target != null, tint = Ui.Good) {
                    vm.saveFree("free-u-" + s.username, target!!, "0s-1d,sun,mon,tue,wed,thu,fri,sat", true, tr("Open speed is on"))
                }
            }
            if (q != null) {
                if (active) IconAction(Icons.Filled.StopCircle, "Stop", Modifier.weight(1f), tint = Ui.Warn) {
                    vm.saveFree(q.name, q.target, q.time, false, tr("Stopped"))
                }
                IconAction(Icons.Filled.Delete, "Remove", Modifier.weight(1f), tint = Ui.Bad) { vm.removeFree(q) }
            }
        }
        if (target == null && q == null) Text("The subscriber must be online to open his speed.", color = Ui.Muted, fontSize = 12.sp)
    }
}
