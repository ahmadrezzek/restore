package com.ispmanager.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ispmanager.app.data.tr

/** Receiver dishes: search, pick by sector or all, then continue to the bulk tools. */
@Composable
fun ReceiversScreen(vm: AppViewModel, onContinue: () -> Unit) {
    val subs by vm.subscribers.collectAsStateWithLifecycle()
    val sectors by vm.sectors.collectAsStateWithLifecycle()
    val dishes by vm.dishes.collectAsStateWithLifecycle()
    val reports by vm.sectorReports.collectAsStateWithLifecycle()
    val sel by vm.dishSel.collectAsStateWithLifecycle()
    var q by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf<Int?>(null) }

    val withIp = subs.filter { it.info.dishIp.isNotBlank() }
    val noIp = subs.count { it.info.dishIp.isBlank() && it.info.dishMac.isNotBlank() }
    val shown = withIp
        .filter { filter == null || it.info.sector == filter }
        .filter {
            q.isBlank() || it.label.contains(q, true) || it.username.contains(q, true) ||
                it.info.dishIp.contains(q) || it.info.dishMac.contains(q, true)
        }
        .sortedBy { it.label.lowercase() }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            q, { q = it }, singleLine = true,
            label = { Text("Search receivers") },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
        )
        LazyRow(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item { FilterPill(tr("All sectors"), filter == null) { filter = null } }
            items(sectors.sortedBy { it.num }, key = { it.num }) { s ->
                FilterPill(tr("Sector %s", s.num) + " · " + withIp.count { it.info.sector == s.num }, filter == s.num) {
                    filter = if (filter == s.num) null else s.num
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.setDishSelection(sel + shown.map { it.username }) }) {
                Text(tr("Select shown (%s)", shown.size))
            }
            TextButton(onClick = { vm.setDishSelection(emptySet()) }, enabled = sel.isNotEmpty()) { Text("Clear") }
            Text(tr("%s selected", sel.size), color = Ui.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
        }
        LazyColumn(Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 8.dp)) {
            items(shown, key = { it.username }) { s ->
                val watch = dishes.firstOrNull { it.user == s.username }
                val sec = sectors.firstOrNull { it.num == s.info.sector }
                val st = stationFor(sec?.let { reports[it.host] }, s)
                Row(
                    Modifier.fillMaxWidth()
                        .clickable { vm.setDishSelection(if (s.username in sel) sel - s.username else sel + s.username) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = s.username in sel, onCheckedChange = {
                        vm.setDishSelection(if (it) sel + s.username else sel - s.username)
                    })
                    Box(
                        Modifier.size(10.dp).background(
                            when { watch == null -> Ui.Muted; watch.isUp -> Ui.Good; watch.isDown -> Ui.Bad; else -> Ui.Muted },
                            CircleShape
                        )
                    )
                    Column(Modifier.padding(start = 10.dp).weight(1f)) {
                        Text(s.label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
                        Text(
                            listOfNotNull(
                                s.info.dishIp,
                                s.info.sector?.let { tr("Sector %s", it) },
                                st?.signal?.let { "$it dBm" }
                            ).joinToString(" · "),
                            color = Ui.Muted, fontSize = 12.sp, maxLines = 1
                        )
                    }
                }
            }
            if (shown.isEmpty()) item {
                Text("No receivers found.", color = Ui.Muted, modifier = Modifier.padding(24.dp))
            }
            if (noIp > 0) item {
                Text(
                    tr("%s receivers have no address and cannot be reached over SSH.", noIp),
                    color = Ui.Muted, fontSize = 12.sp, modifier = Modifier.padding(16.dp)
                )
            }
        }
        if (sel.isNotEmpty()) {
            Button(onClick = onContinue, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                Text(tr("Continue with %s receivers", sel.size))
            }
        }
    }
}

@Composable
fun FilterPill(label: String, on: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (on) Ui.Primary else Ui.Card,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.border(1.dp, Ui.Line, RoundedCornerShape(20.dp)).clickable(onClick = onClick)
    ) {
        Text(
            label, fontSize = 12.sp, color = if (on) Color.White else Ui.Muted,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}
