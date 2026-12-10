package com.ispmanager.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ispmanager.app.data.Binding
import com.ispmanager.app.data.DhcpGuard
import com.ispmanager.app.data.HotspotProfile
import com.ispmanager.app.data.tr

/** Hotspot tools. The router is asked first whether it has a hotspot server at all; nothing is changed by looking. */
@Composable
fun HotspotScreen(vm: AppViewModel, onBack: () -> Unit) {
    val info by vm.hotspotInfo.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { vm.loadHotspot() }

    val i = info
    val hasHotspot = i != null && i.servers.isNotEmpty()
    // Without a hotspot server only the status page and the DHCP guard (which does not need a hotspot) are offered.
    val tabs = if (hasHotspot) listOf(0, 1, 2, 4, 3) else listOf(0, 3)
    val labels = tabs.map { when (it) { 0 -> tr("Status"); 1 -> tr("Cards"); 2 -> tr("Skip login"); 4 -> tr("Pages"); else -> tr("DHCP guard") } }
    val shown = tabs.getOrElse(tab) { 0 }

    Column(Modifier.fillMaxSize()) {
        Bar("Hotspot", onBack = onBack)
        if (i == null) {
            Text(if (loading) "Checking the router for a hotspot server..." else "Could not read the hotspot. Check the router connection.", color = Ui.Muted, modifier = Modifier.padding(16.dp))
            OutlinedButton(onClick = { vm.loadHotspot() }, enabled = !loading, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { Text("Refresh") }
            return@Column
        }
        SegmentTabs(labels, tab.coerceAtMost(tabs.size - 1), emptyMap()) { tab = it }
        when (shown) {
            0 -> HotspotStatus(vm)
            1 -> CardsTab(vm)
            2 -> BypassList(vm)
            4 -> HotspotPagesScreen(vm)
            else -> DhcpGuardTab(vm)
        }
    }
}

@Composable
private fun HotspotStatus(vm: AppViewModel) {
    val info by vm.hotspotInfo.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val monitor by vm.monitorInstalled.collectAsStateWithLifecycle()
    val test by vm.hotspotTest.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<HotspotProfile?>(null) }
    var adding by remember { mutableStateOf(false) }
    var scriptFor by remember { mutableStateOf<HotspotProfile?>(null) }
    var deleting by remember { mutableStateOf<HotspotProfile?>(null) }
    var showTest by remember { mutableStateOf(false) }
    var confirmActivate by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val i = info
        if (i == null) {
            item { Text(if (loading) "Loading..." else "Nothing loaded yet.", color = Ui.Muted) }
            return@LazyColumn
        }
        if (i.servers.isEmpty()) {
            item {
                SectionCard("No hotspot found") {
                    Text("This router has no hotspot server. Nothing was changed.", color = Ui.Muted, fontSize = 13.sp)
                }
            }
        }
        item {
            SectionCard("Overview") {
                Text(tr("Hotspot users: %s", i.userCount))
                Text(tr("Connected now: %s", i.activeCount))
                OutlinedButton(onClick = { vm.loadHotspot() }, enabled = !loading, modifier = Modifier.fillMaxWidth()) { Text("Refresh") }
            }
        }
        items(i.servers, key = { "server-" + it.id }) { sv ->
            SectionCard(sv.name) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Interface") + ": " + sv.iface, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    if (sv.disabled) Pill(tr("Disabled"), Color.White, Ui.Warn) else Pill(tr("Active"), Color.White, Ui.Good)
                }
                if (sv.profile.isNotBlank()) Text(tr("Profile") + ": " + sv.profile, color = Ui.Muted, fontSize = 12.sp)
                if (sv.pool.isNotBlank()) Text(tr("Address pool") + ": " + sv.pool, color = Ui.Muted, fontSize = 12.sp)
            }
        }
        if (i.servers.isNotEmpty()) {
            item { GroupLabel("Card expiry") }
            item {
                val missing = i.profiles.count { !it.hasOurScript }
                val ready = monitor == true && missing == 0 && i.profiles.isNotEmpty()
                SectionCard("Validity") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("State"), modifier = Modifier.weight(1f))
                        if (ready) Pill(tr("Active"), Color.White, Ui.Good) else Pill(tr("Not active"), Color.White, Ui.Warn)
                    }
                    if (!ready) {
                        Text(
                            tr("Adds the first-login script to %s packages and the script that ends expired cards. Scripts that are already there are kept.", missing),
                            color = Ui.Muted, fontSize = 12.sp
                        )
                        Button(onClick = { confirmActivate = true }, enabled = !loading && i.profiles.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("Activate validity") }
                        if (i.profiles.isEmpty()) Text("Add a package first.", color = Ui.Muted, fontSize = 12.sp)
                    }
                }
            }
            item {
                SectionCard("Expiry monitor") {
                    Text("Cards end a set time after their first login. A small script on the router checks every minute and ends the cards whose time is up, even when the phone is off.", color = Ui.Muted, fontSize = 12.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("State"), modifier = Modifier.weight(1f))
                        when (monitor) {
                            true -> Pill(tr("Installed"), Color.White, Ui.Good)
                            false -> Pill(tr("Not installed"), Color.White, Ui.Warn)
                            null -> Pill("?", Color.White, Ui.Muted)
                        }
                    }
                    OutlinedButton(onClick = { vm.runHotspotTest(); showTest = true }, enabled = !loading, modifier = Modifier.fillMaxWidth()) { Text("Test the router") }
                    if (monitor == true) {
                        OutlinedButton(onClick = { vm.setExpiryMonitor(false) }, enabled = !loading, modifier = Modifier.fillMaxWidth()) { Text("Remove the monitor") }
                    } else {
                        Button(onClick = { vm.setExpiryMonitor(true) }, enabled = !loading, modifier = Modifier.fillMaxWidth()) { Text("Install the monitor") }
                    }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.weight(1f)) { GroupLabel("Packages") }
                    TextButton(onClick = { adding = true }, enabled = !loading) { Text("Add a package") }
                }
            }
            items(i.profiles, key = { "profile-" + it.id }) { p ->
                SectionCard(p.name) {
                    if (p.rateLimit.isNotBlank()) Text(tr("Speed") + ": " + p.rateLimit, fontSize = 13.sp)
                    if (p.sharedUsers.isNotBlank()) Text(tr("Devices per card") + ": " + p.sharedUsers, fontSize = 13.sp)
                    Text(
                        when {
                            p.hasOurScript -> tr("Card script installed")
                            p.hasOtherScript -> tr("Has another login script")
                            else -> tr("No login script")
                        },
                        color = if (p.hasOurScript) Ui.Good else Ui.Muted, fontSize = 12.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = { editing = p }, enabled = !loading, modifier = Modifier.weight(1f)) { Text("Edit") }
                        if (p.hasOurScript) {
                            OutlinedButton(onClick = { vm.setLoginScript(p, false) }, enabled = !loading, modifier = Modifier.weight(1f)) { Text("Remove script") }
                        } else {
                            Button(onClick = { scriptFor = p }, enabled = !loading, modifier = Modifier.weight(1f)) { Text("Install script") }
                        }
                    }
                    TextButton(onClick = { deleting = p }, enabled = !loading) { Text("Remove this package") }
                }
            }
        }
    }

    if (adding || editing != null) {
        val e = editing
        ProfileDialog(
            initial = e,
            onSave = { n, r, sh -> vm.saveHsProfile(e?.id, n, r, sh) { adding = false; editing = null } },
            onDismiss = { adding = false; editing = null }
        )
    }
    scriptFor?.let { p ->
        AlertDialog(
            onDismissRequest = { scriptFor = null },
            title = { Text(tr("Install the card script on %s?", p.name)) },
            text = {
                Text(
                    if (p.hasOtherScript) tr("This package already has a login script. It is kept, and the card script is added after it. You can remove only the card script later.")
                    else tr("The package gets a small login script that records the first login of each card. You can remove it later.")
                )
            },
            confirmButton = { TextButton(onClick = { vm.setLoginScript(p, true); scriptFor = null }) { Text("Install script") } },
            dismissButton = { TextButton(onClick = { scriptFor = null }) { Text("Cancel") } }
        )
    }
    deleting?.let { p ->
        ConfirmDialog(
            title = tr("Remove %s?", p.name),
            text = tr("Users on this package keep working only if another package is set for them."),
            confirm = "Remove", danger = true,
            onConfirm = { vm.deleteHsProfile(p); deleting = null },
            onDismiss = { deleting = null }
        )
    }
    if (confirmActivate) {
        ConfirmDialog(
            title = tr("Activate validity?"),
            text = tr("The first-login script is added to every package that lacks it, and the monitor that ends expired cards is installed. Nothing else on the router is changed."),
            confirm = "Activate", danger = false,
            onConfirm = { vm.activateValidity(); confirmActivate = false },
            onDismiss = { confirmActivate = false }
        )
    }
    if (showTest) {
        val lines = test
        val ok = lines != null && lines.any { it.startsWith("ts=") } && lines.any { it == "cmp-ok" } && lines.any { it.startsWith("find=") } &&
            lines.none { it.endsWith("fail") }
        AlertDialog(
            onDismissRequest = { showTest = false },
            title = { Text("Test the router") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    when {
                        lines == null -> Text(if (loading) "Running the test on the router..." else "The test could not run.")
                        lines.isEmpty() -> Text("The test left no answer in the router log. Check that logging of script messages is on.")
                        else -> {
                            Text(
                                if (ok) tr("The router supports everything the card scripts need.") else tr("The router did not pass the test. Do not install the scripts."),
                                color = if (ok) Ui.Good else Ui.Bad, fontWeight = FontWeight.Bold
                            )
                            lines.forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTest = false }) { Text("Close") } }
        )
    }
}

@Composable
private fun ProfileDialog(initial: HotspotProfile?, onSave: (String, String, String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var rate by remember { mutableStateOf(initial?.rateLimit.orEmpty()) }
    var shared by remember { mutableStateOf(initial?.sharedUsers.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) tr("Add a package") else tr("Edit")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    rate, { rate = normalizeDigits(it) }, label = { Text("Speed limit") }, singleLine = true, textStyle = numberStyle(),
                    supportingText = { Text("Example: 2M/2M. The first value is what the user uploads.") }, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    shared, { shared = normalizeDigits(it).filter { c -> c.isDigit() } }, label = { Text("Devices per card") }, singleLine = true, textStyle = numberStyle(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name, rate, shared) }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun BypassList(vm: AppViewModel) {
    val list by vm.bindings.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Binding?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Binding?>(null) }
    LaunchedEffect(Unit) { vm.loadBindings() }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Devices listed here do not have to log in to the hotspot. Use the MAC address together with the IP, so a device that copies the IP is not let in.", color = Ui.Muted, fontSize = 12.sp)
                Button(onClick = { adding = true }, enabled = !loading, modifier = Modifier.fillMaxWidth()) { Text("Add a device") }
            }
        }
        if (list.isEmpty()) item { Text("Nothing here yet.", color = Ui.Muted, modifier = Modifier.padding(8.dp)) }
        items(list, key = { "binding-" + it.id }) { b ->
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(b.address.ifBlank { b.mac }, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Pill(
                        if (b.type == "bypassed") tr("Skips login") else b.type,
                        Color.White, if (b.type == "bypassed") Ui.Good else Ui.Muted
                    )
                }
                if (b.address.isNotBlank() && b.mac.isNotBlank()) Text(b.mac, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                if (b.comment.isNotBlank()) Text(b.comment, color = Ui.Muted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { editing = b }, enabled = !loading, modifier = Modifier.weight(1f)) { Text("Edit") }
                    OutlinedButton(onClick = { deleting = b }, enabled = !loading, modifier = Modifier.weight(1f)) { Text("Remove") }
                }
            }
        }
    }

    if (adding || editing != null) {
        val e = editing
        BindingDialog(
            initial = e,
            onSave = { a, m, c -> vm.saveBinding(e?.id, a, m, c) { adding = false; editing = null } },
            onDismiss = { adding = false; editing = null }
        )
    }
    deleting?.let { b ->
        ConfirmDialog(
            title = tr("Remove %s?", b.address.ifBlank { b.mac }),
            text = tr("The device will have to log in to the hotspot again."),
            confirm = "Remove", danger = true,
            onConfirm = { vm.removeBinding(b); deleting = null },
            onDismiss = { deleting = null }
        )
    }
}

@Composable
private fun BindingDialog(initial: Binding?, onSave: (String, String, String) -> Unit, onDismiss: () -> Unit) {
    var address by remember { mutableStateOf(initial?.address.orEmpty()) }
    var mac by remember { mutableStateOf(initial?.mac.orEmpty()) }
    var comment by remember { mutableStateOf(initial?.comment.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) tr("Add a device") else tr("Edit")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    address, { address = normalizeDigits(it) }, label = { Text("IP address") }, singleLine = true,
                    textStyle = numberStyle(), modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    mac, { mac = normalizeDigits(it) }, label = { Text("MAC address") }, singleLine = true,
                    textStyle = numberStyle(), modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(comment, { comment = it }, label = { Text("Note") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(address, mac, comment) }, enabled = address.isNotBlank() || mac.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun DhcpGuardTab(vm: AppViewModel) {
    val guards by vm.dhcpGuards.collectAsStateWithLifecycle()
    val rogue by vm.rogueNow.collectAsStateWithLifecycle()
    val bridges by vm.bridgeNames.collectAsStateWithLifecycle()
    val info by vm.hotspotInfo.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf(false) }
    var extra by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<DhcpGuard?>(null) }
    LaunchedEffect(Unit) { vm.loadDhcpGuards() }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("The router listens on an interface and tells you when a DHCP server it does not know starts answering, usually a home router plugged in by mistake. It only reports, it blocks nothing.", color = Ui.Muted, fontSize = 12.sp)
                Button(onClick = { picking = true }, enabled = !loading, modifier = Modifier.fillMaxWidth()) { Text("Watch an interface") }
                OutlinedButton(onClick = { vm.loadDhcpGuards() }, enabled = !loading, modifier = Modifier.fillMaxWidth()) { Text("Refresh") }
            }
        }
        if (rogue.isNotEmpty()) {
            item { GroupLabel("Unknown DHCP servers now") }
            items(rogue, key = { "rogue-" + it.iface + it.mac }) { r ->
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(r.mac, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Pill(tr("Unknown"), Color.White, Ui.Bad)
                    }
                    Text(tr("Interface") + ": " + r.iface, fontSize = 13.sp)
                    Text(
                        if (r.port.isNotBlank()) tr("Behind port %s", r.port) else tr("The port could not be found."),
                        fontSize = 13.sp, color = if (r.port.isNotBlank()) Ui.Text else Ui.Muted
                    )
                }
            }
        }
        item { GroupLabel("Watched interfaces") }
        if (guards.isEmpty()) item { Text("No interface is watched yet.", color = Ui.Muted, modifier = Modifier.padding(8.dp)) }
        items(guards, key = { "guard-" + it.id }) { g ->
            SectionCard(g.iface) {
                Text(tr("Valid servers") + ": " + g.valid.ifBlank { "-" }, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                if (g.disabled) Pill(tr("Disabled"), Color.White, Ui.Warn)
                OutlinedButton(onClick = { removing = g }, enabled = !loading, modifier = Modifier.fillMaxWidth()) { Text("Stop watching") }
            }
        }
    }

    if (picking) {
        val options = (info?.servers?.map { it.iface }.orEmpty() + bridges).filter { it.isNotBlank() }.distinct()
            .filter { n -> guards.none { it.iface == n } }
        if (options.isEmpty()) {
            AlertDialog(
                onDismissRequest = { picking = false },
                title = { Text("Watch an interface") },
                text = { Text("No interface left to choose.") },
                confirmButton = { TextButton(onClick = { picking = false }) { Text("Close") } }
            )
        } else {
            ChoiceDialog(
                title = tr("Watch an interface"),
                options = options,
                optionLabel = { it },
                onPick = { vm.addDhcpGuard(it, emptyList()); picking = false },
                onDismiss = { picking = false }
            )
        }
    }
    removing?.let { g ->
        ConfirmDialog(
            title = tr("Stop watching %s?", g.iface),
            text = tr("You will no longer be told about unknown DHCP servers there."),
            confirm = "Stop watching", danger = true,
            onConfirm = { vm.removeDhcpGuard(g); removing = null },
            onDismiss = { removing = null }
        )
    }
}
