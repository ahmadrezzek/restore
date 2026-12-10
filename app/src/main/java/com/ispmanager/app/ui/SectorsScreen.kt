package com.ispmanager.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.ispmanager.app.data.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ispmanager.app.data.Sector
import com.ispmanager.app.data.Subscriber

private fun sectorStatus(s: Sector): Pair<String, Color> = when {
    s.isDown -> "Down" to Ui.Bad
    s.isUp -> "Up" to Ui.Good
    else -> "Unknown" to Ui.Off
}

@Composable
private fun CapacityBar(used: Int, max: Int) {
    val fraction = if (max <= 0) 0f else (used.toFloat() / max).coerceIn(0f, 1f)
    val color = when {
        max > 0 && used >= max -> Ui.Bad
        max > 0 && used.toFloat() / max >= 0.9f -> Ui.Warn
        else -> Ui.Primary
    }
    Box(Modifier.fillMaxWidth().height(6.dp).background(Ui.Track, RoundedCornerShape(3.dp))) {
        Box(Modifier.fillMaxWidth(fraction).height(6.dp).background(color, RoundedCornerShape(3.dp)))
    }
}

@Composable
fun SectorsScreen(vm: AppViewModel, onOpen: (String) -> Unit, onAdd: () -> Unit, embedded: Boolean = false) {
    val sectors by vm.sectors.collectAsStateWithLifecycle()
    val subs by vm.subscribers.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val noSector = subs.count { it.info.sector == null || sectors.none { s -> s.num == it.info.sector } }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (!embedded) Bar(
                title = "Sectors",
                actions = {
                    IconButton(onClick = { vm.refresh() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                    }
                }
            )
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                item {
                    val down = sectors.count { it.isDown }
                    Text(
                        tr("%s sectors · %s up · %s down", sectors.size, sectors.size - down, down),
                        color = Ui.Muted,
                        fontSize = 13.sp
                    )
                }
                items(sectors, key = { it.id }) { s ->
                    val members = subs.filter { it.info.sector == s.num }
                    val online = members.count { it.online }
                    val (statusText, statusColor) = sectorStatus(s)
                    Surface(
                        color = Ui.Card,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, if (s.isDown) Ui.BadLine else Ui.Line, RoundedCornerShape(16.dp))
                            .clickable { onOpen(s.id) }
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        sectorTitle(s.num, s.name),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp
                                    )
                                    Text(
                                        listOf(s.host, s.band).filter { it.isNotBlank() }.joinToString(" · "),
                                        color = Ui.Muted,
                                        fontSize = 12.sp
                                    )
                                }
                                StatusDot(statusText, statusColor)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(tr("%s / %s receivers", members.size, s.max), fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                Text(
                                    tr("%s online", online) + if (members.size >= s.max) " · " + tr("full") else if (s.max > 0 && members.size.toFloat() / s.max >= 0.9f) " · " + tr("almost full") else "",
                                    color = if (members.size >= s.max) Ui.Bad else Ui.Muted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            CapacityBar(members.size, s.max)
                        }
                    }
                }
                if (sectors.isEmpty() && !loading) {
                    item {
                        Text(
                            "No sectors yet. Tap + to add the first one.",
                            color = Ui.Muted,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
                if (noSector > 0 && sectors.isNotEmpty()) {
                    item {
                        Text(
                            tr("%s subscribers are not linked to any sector.", noSector),
                            color = Ui.Warn,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
            }
        }
        FloatingActionButton(
            onClick = onAdd,
            containerColor = Ui.Primary,
            contentColor = Color.White,
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp)
        ) { Icon(Icons.Filled.Add, contentDescription = "Add sector") }
    }
}

@Composable
fun SectorDetailScreen(
    vm: AppViewModel,
    id: String,
    onBack: () -> Unit,
    onEdit: () -> Unit
) {
    val sectors by vm.sectors.collectAsStateWithLifecycle()
    val subs by vm.subscribers.collectAsStateWithLifecycle()
    val s = sectors.firstOrNull { it.id == id }
    var confirmDelete by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Bar(
            title = if (s != null) tr("Sector %s", s.num) else tr("Sector"),
            onBack = onBack,
            actions = { TextButton(onClick = onEdit, enabled = s != null) { Text("Edit") } }
        )
        if (s == null) {
            Text("This sector is no longer in the list.", color = Ui.Muted, modifier = Modifier.padding(20.dp))
            return@Column
        }
        val members: List<Subscriber> = subs.filter { it.info.sector == s.num }
        val (statusText, statusColor) = sectorStatus(s)

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        s.name.takeIf { it.isNotBlank() && it != "-" } ?: tr("Sector %s", s.num),
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        listOf(s.host, s.band, s.azimuth?.let { tr("azimuth %s°", it) }.orEmpty())
                            .filter { it.isNotBlank() }.joinToString(" · "),
                        color = Ui.Muted,
                        fontSize = 13.sp
                    )
                }
                StatusDot(statusText, statusColor)
            }

            if (s.isDown) {
                Surface(color = Ui.BadBg, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Not replying to ping", fontWeight = FontWeight.Bold, color = Ui.Bad)
                        Text(
                            tr("%s subscribers on this sector are affected.", members.size),
                            fontSize = 13.sp
                        )
                    }
                }
            }

            SectionCard("Details") {
                KeyValue("AP address", s.host)
                KeyValue("Location", s.location.takeIf { it != "-" }.orEmpty())
                KeyValue("Brand", s.brand)
                KeyValue("Check every", s.interval)
                KeyValue("Capacity", "${members.size} / ${s.max}")
                KeyValue("Since", s.since)
            }

            SectorSshCard(vm, s, members.size)

            Text(
                "Subscribers are added from the Clients tab. Pick this sector in the subscriber form.",
                color = Ui.Muted,
                fontSize = 12.sp
            )
            OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Delete sector", color = Ui.Bad)
            }
        }

        if (confirmDelete) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text(tr("Delete Sector %s?", s.num)) },
                text = {
                    Text(
                        if (members.isEmpty()) "The Netwatch entry is removed from the router."
                        else tr("%s subscribers still point to this sector. They stay in the router, but will show no sector.", members.size)
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmDelete = false
                        vm.deleteSector(s) { onBack() }
                    }) { Text("Delete", color = Ui.Bad) }
                },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
            )
        }
    }
}

@Composable
fun SectorFormScreen(vm: AppViewModel, id: String?, onBack: () -> Unit, onSaved: () -> Unit) {
    val sectors by vm.sectors.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val existing = id?.let { key -> sectors.firstOrNull { it.id == key } }
    val isNew = existing == null

    var num by remember { mutableStateOf((existing?.num ?: ((sectors.maxOfOrNull { it.num } ?: 0) + 1)).toString()) }
    var name by remember { mutableStateOf(existing?.name?.takeIf { it != "-" }.orEmpty()) }
    var location by remember { mutableStateOf(existing?.location?.takeIf { it != "-" }.orEmpty()) }
    var host by remember { mutableStateOf(existing?.host.orEmpty()) }
    var brand by remember { mutableStateOf(existing?.brand?.ifBlank { "Ubiquiti" } ?: "Ubiquiti") }
    var band by remember { mutableStateOf(existing?.band?.ifBlank { "5GHz" } ?: "5GHz") }
    var az by remember { mutableStateOf(existing?.azimuth?.toString().orEmpty()) }
    var max by remember { mutableStateOf((existing?.max ?: 40).toString()) }
    var interval by remember { mutableStateOf(existing?.interval?.ifBlank { "10s" } ?: "10s") }
    var error by remember { mutableStateOf<String?>(null) }

    @Composable
    fun field(value: String, onChange: (String) -> Unit, label: String, kb: KeyboardType = KeyboardType.Text, hint: String? = null) {
        OutlinedTextField(
            value = value,
            onValueChange = { onChange(if (isNumeric(kb)) normalizeDigits(it) else it) },
            label = { Text(label) },
            singleLine = true,
            textStyle = if (isNumeric(kb)) numberStyle() else androidx.compose.material3.LocalTextStyle.current,
            keyboardOptions = KeyboardOptions(keyboardType = kb),
            supportingText = hint?.let { { Text(it) } },
            modifier = Modifier.fillMaxWidth()
        )
    }

    Column(Modifier.fillMaxSize()) {
        Bar(if (isNew) "Add sector" else "Edit sector", onBack = onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SectionCard("Sector") {
                field(num, { num = it }, "Sector number", KeyboardType.Number, tr("Shown as Sector %s across the app.", num))
                field(name, { name = it }, "AP name", hint = "A short name you recognize.")
                field(location, { location = it }, "Tower or location")
            }
            SectionCard("Access point (transmitter dish)") {
                field(host, { host = it }, "AP IP address", KeyboardType.Uri, "The router pings this address with Netwatch.")
                PickerField("Brand", brand, listOf("Ubiquiti", "MikroTik", "Other"), { it }, { brand = it })
                PickerField("Frequency band", band, listOf("5GHz", "2.4GHz", "60GHz"), { it }, { band = it })
                field(az, { az = it }, "Direction (azimuth, degrees)", KeyboardType.Number, "Optional.")
            }
            SectionCard("Capacity and monitoring") {
                field(max, { max = it }, "Maximum receivers", KeyboardType.Number, "You see a warning when the sector is almost full.")
                PickerField("Check every", interval, listOf("10s", "30s", "1m"), { it }, { interval = it })
            }
            error?.let { Text(it, color = Ui.Bad) }
            Button(
                enabled = !loading,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val n = num.trim().toIntOrNull()
                    error = when {
                        n == null || n < 1 -> "Enter a sector number."
                        sectors.any { it.num == n && it.id != existing?.id } -> tr("Sector %s already exists.", n)
                        host.isBlank() -> "Enter the AP IP address."
                        else -> null
                    }
                    if (error == null && n != null) {
                        vm.saveSector(
                            id = existing?.id,
                            num = n,
                            host = host.trim(),
                            name = name,
                            location = location,
                            band = band,
                            brand = brand,
                            az = az.trim().toIntOrNull(),
                            max = max.trim().toIntOrNull()?.coerceAtLeast(1) ?: 40,
                            interval = interval,
                            onDone = onSaved
                        )
                    }
                }
            ) { Text(if (loading) "Saving..." else "Save to router") }
        }
    }
}
