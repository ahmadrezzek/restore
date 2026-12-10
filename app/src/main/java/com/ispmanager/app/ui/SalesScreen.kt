package com.ispmanager.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ispmanager.app.data.CommentCodec
import com.ispmanager.app.data.SaleEntry
import com.ispmanager.app.data.tr

private class Bucket(val label: String, var hsSum: Double = 0.0, var hsN: Int = 0, var bbSum: Double = 0.0, var bbN: Int = 0)

private fun money(v: Double) = "$" + CommentCodec.fmtFee(v)

/** Daily and monthly sales, hotspot cards and broadband payments apart. */
@Composable
fun SalesScreen(vm: AppViewModel, onBack: () -> Unit) {
    val sales by vm.sales.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(0) }
    val unit = remember { vm.hotspotUnit() }
    // Reading the cards records the ones used since the last visit.
    LaunchedEffect(Unit) { vm.loadCards() }

    val buckets = sales.groupBy { if (tab == 0) it.date else it.date.take(7) }
        .map { (key, list) ->
            Bucket(key).also { b ->
                list.forEach { e ->
                    if (e.kind == SaleEntry.HOTSPOT) { b.hsSum += e.amount; b.hsN++ } else { b.bbSum += e.amount; b.bbN++ }
                }
            }
        }.sortedByDescending { it.label }

    Column(Modifier.fillMaxSize()) {
        Bar("Sales", onBack = onBack)
        SegmentTabs(listOf(tr("Daily"), tr("Monthly")), tab, emptyMap()) { tab = it }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("A hotspot card counts on the day it is first used. A broadband month counts on the day it is marked paid.", color = Ui.Muted, fontSize = 12.sp)
                    OutlinedButton(onClick = { vm.loadCards() }, enabled = !loading, modifier = Modifier.fillMaxWidth()) { Text("Refresh") }
                }
            }
            if (buckets.isEmpty()) item { Text("No sales recorded yet.", color = Ui.Muted, modifier = Modifier.padding(8.dp)) }
            items(buckets, key = { "sales-" + it.label }) { b ->
                SectionCard {
                    Text(b.label, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(tr("Hotspot") + " (" + b.hsN + ")")
                        Text(CommentCodec.fmtFee(b.hsSum) + if (unit.isBlank()) "" else " $unit", fontWeight = FontWeight.SemiBold)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(tr("Broadband") + " (" + b.bbN + ")")
                        Text(money(b.bbSum), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
