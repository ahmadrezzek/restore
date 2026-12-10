package com.ispmanager.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.ispmanager.app.data.Lang
import com.ispmanager.app.data.tr
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ispmanager.app.data.Csv
import com.ispmanager.app.data.ImportRow
import com.ispmanager.app.data.MonitorPrefs
import com.ispmanager.app.service.MonitorService

@Composable
private fun MenuItem(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Surface(
        color = Ui.Card,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().border(1.dp, Ui.Line, RoundedCornerShape(16.dp)).clickable(onClick = onClick)
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Surface(color = Ui.Primary.copy(alpha = 0.12f), shape = androidx.compose.foundation.shape.CircleShape, modifier = Modifier.size(42.dp)) {
                Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null, tint = Ui.Primary) }
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(subtitle, color = Ui.Muted, fontSize = 13.sp)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Ui.Muted)
        }
    }
}

private fun settingsTitle(page: String) = when (page) {
    "router" -> tr("Router and network")
    "services" -> tr("Hotspot and sales")
    "billing" -> tr("Subscribers and billing")
    "monitor" -> tr("Monitoring and alerts")
    "backup" -> tr("Backup")
    "security" -> tr("Security")
    else -> tr("Appearance")
}

/** The first page of Settings: the settings grouped by what they are for. */
@Composable
private fun SettingsHub(onPage: (String) -> Unit, onActivity: () -> Unit, summary: String) {
    SectionCard {
        Text(tr("Your network"), color = Ui.Muted, fontSize = 12.sp)
        Text(summary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
    MenuItem(Icons.Filled.Router, "Router and network", "Router connection, network name and phone, WAN port", { onPage("router") })
    MenuItem(Icons.Filled.Wifi, "Hotspot and sales", "Hotspot cards, packages, sales and sales reports", { onPage("services") })
    MenuItem(Icons.Filled.People, "Subscribers and billing", "Late subscribers, reminder message, import and export", { onPage("billing") })
    MenuItem(Icons.Filled.Notifications, "Monitoring and alerts", "Background alerts, dish monitoring", { onPage("monitor") })
    MenuItem(Icons.Filled.Backup, "Backup", "Backups on the router, daily automatic backup", { onPage("backup") })
    MenuItem(Icons.Filled.Lock, "Security", "App lock", { onPage("security") })
    MenuItem(Icons.Filled.Palette, "Appearance", "Language, theme, text size", { onPage("appearance") })
    MenuItem(Icons.Filled.History, "Activity log", "What you changed in the app and when", onActivity)
}

@Composable
fun SettingsScreen(vm: AppViewModel, onRouter: () -> Unit, onSpeeds: () -> Unit, onHotspot: () -> Unit, onSales: () -> Unit, onActivity: () -> Unit, onApiGuide: () -> Unit, onAddRouter: () -> Unit, onRouters: () -> Unit, onRemoteAccess: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { MonitorPrefs(context) }
    val subs by vm.subscribers.collectAsStateWithLifecycle()
    val dishes by vm.dishes.collectAsStateWithLifecycle()
    val backups by vm.backups.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val language by vm.language.collectAsStateWithLifecycle()
    val theme by vm.theme.collectAsStateWithLifecycle()
    val fontSize by vm.fontSize.collectAsStateWithLifecycle()
    val lockOn by vm.lockEnabled.collectAsStateWithLifecycle()
    val autoBackup by vm.autoBackup.collectAsStateWithLifecycle()
    val salesReports by vm.salesReports.collectAsStateWithLifecycle()
    val cutoff by vm.cutoffDays.collectAsStateWithLifecycle()
    val reminder by vm.reminder.collectAsStateWithLifecycle()
    var reminderText by remember { mutableStateOf(reminder) }
    val netNameSaved by vm.networkName.collectAsStateWithLifecycle()
    val netPhoneSaved by vm.networkPhone.collectAsStateWithLifecycle()
    var netName by remember { mutableStateOf(netNameSaved) }
    var netPhone by remember { mutableStateOf(netPhoneSaved) }
    val countrySaved by vm.countryCode.collectAsStateWithLifecycle()
    var country by remember { mutableStateOf(countrySaved) }
    var pickCutoff by remember { mutableStateOf(false) }
    val ports by vm.ports.collectAsStateWithLifecycle()
    var wan by remember { mutableStateOf(vm.chosenWan()) }

    var alertsOn by remember { mutableStateOf(prefs.enabled) }
    var interval by remember { mutableStateOf(prefs.intervalSec) }
    var pickInterval by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Pair<List<ImportRow>, List<String>>?>(null) }

    LaunchedEffect(Unit) {
        vm.loadBackups()
        if (vm.ports.value.isEmpty()) vm.loadPorts()
    }

    fun startAlerts() {
        prefs.enabled = true
        alertsOn = true
        MonitorService.start(context)
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) vm.message.value = tr("Notifications are blocked. Alerts will be recorded but not shown.")
        startAlerts()
    }
    // The system file picker is started directly: the launcher API fails on this device ("lower 16 bits for requestCode").
    fun pickFile() {
        var c: android.content.Context = context
        while (c is android.content.ContextWrapper && c !is android.app.Activity) c = c.baseContext
        val activity = c as? com.ispmanager.app.MainActivity
        if (activity == null) { vm.message.value = tr("Cannot open the file picker: %s", ""); return }
        com.ispmanager.app.MainActivity.onPicked = { uri ->
            if (uri != null) {
                try {
                    val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    pending = Csv.parse(text)
                } catch (e: Exception) {
                    vm.message.value = tr("Cannot read that file: %s", e.message ?: "")
                }
            }
        }
        try {
            val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("*/*")
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, com.ispmanager.app.MainActivity.PICK_FILE)
        } catch (e: Exception) {
            vm.message.value = tr("Cannot open the file picker: %s", e.message ?: "")
        }
    }

    var page by remember { mutableStateOf<String?>(null) }
    val withDish = subs.count { it.info.dishIp.isNotBlank() }
    val monitored = dishes.size

    androidx.activity.compose.BackHandler(enabled = page != null) { page = null }
    Column(Modifier.fillMaxSize()) {
        Bar(if (page == null) tr("Settings") else settingsTitle(page!!), onBack = if (page != null) ({ page = null }) else null)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (page == null) {
                SettingsHub(
                    onPage = { page = it }, onActivity = onActivity,
                    summary = if (netNameSaved.isBlank()) tr("Set your network name and phone in Router and network.") else netNameSaved + if (netPhoneSaved.isBlank()) "" else "  ·  " + netPhoneSaved
                )
                val version = try { context.packageManager.getPackageInfo(context.packageName, 0).versionName } catch (e: Exception) { "" }
                Text("Build " + version, color = Ui.Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
            } else when (page) {
                "router" -> {
                    MenuItem(Icons.Filled.Router, "Router connection", "Address, port, username and password. Switch between routers", onRouter)
                    MenuItem(Icons.Filled.VpnKey, "Limited router user", "Create a safer user for this app instead of admin", onApiGuide)
                    MenuItem(Icons.Filled.Router, "Remote access", "Reach your routers from outside the local network", onRemoteAccess)
                    MenuItem(Icons.Filled.Router, "My routers", "Routers on your account and whether they are online", onRouters)
                    MenuItem(Icons.Filled.Router, "Add router by serial", "Register a licensed router and get its setup script", onAddRouter)
            SectionCard("Network details") {
                Text("Printed on every payment receipt.", color = Ui.Muted, fontSize = 12.sp)
                OutlinedTextField(
                    value = netName, onValueChange = { netName = it.take(40) },
                    label = { Text("Network name") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = netPhone, onValueChange = { netPhone = normalizeDigits(it).take(20) },
                    textStyle = numberStyle(),
                    label = { Text("Phone number") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = country, onValueChange = { country = normalizeDigits(it).filter { c -> c.isDigit() }.take(4) },
                    textStyle = numberStyle(),
                    label = { Text("Country calling code") },
                    supportingText = { Text("Digits only, without + or 00. Added to subscriber numbers that start with 0, so WhatsApp can open them. Leave empty to use numbers as typed.") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(onClick = { vm.setNetwork(netName.trim(), netPhone.trim()); vm.setCountryCode(country); vm.message.value = tr("Saved") }, modifier = Modifier.fillMaxWidth()) {
                    Text("Save network details")
                }
            }
            SectionCard("WAN port (dashboard graph)") {
                val autoLabel = tr("Automatic (default route)")
                PickerField(
                    label = tr("WAN port"),
                    value = if (wan.isBlank()) autoLabel else wan,
                    options = listOf("") + ports.map { it.name },
                    optionLabel = { if (it.isBlank()) autoLabel else it },
                    onPick = { wan = it; vm.setWanPort(it) }
                )
                Text("The dashboard graph shows the traffic of this port.", color = Ui.Muted, fontSize = 12.sp)
            }

                }
                "services" -> {
                    MenuItem(Icons.Filled.Wifi, "Hotspot", "Status, cards and their validity, devices that skip the login, unknown DHCP servers", onHotspot)
                    MenuItem(Icons.Filled.Speed, "Speeds", "PPP profiles: add, edit or remove packages", onSpeeds)
                    MenuItem(Icons.Filled.BarChart, "Sales", "Daily and monthly sales: hotspot cards and broadband apart", onSales)
            SectionCard("Sales reports") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Report at the end of each day and month", fontSize = 15.sp)
                        Text("A notification with the hotspot cards and broadband payments of the day or month. Needs background alerts on.", color = Ui.Muted, fontSize = 12.sp)
                    }
                    Switch(checked = salesReports, onCheckedChange = { vm.setSalesReports(it) })
                }
            }

                }
                "billing" -> {
            SectionCard("Late subscribers") {
                OutlinedButton(onClick = { pickCutoff = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Show in the cut-off list after %s days late", cutoff))
                }
                OutlinedTextField(
                    value = reminderText,
                    onValueChange = { reminderText = it },
                    label = { Text("Reminder message") },
                    supportingText = { Text("Use {name}, {months}, {count}, {total} and {day}. Leave empty for the default text.") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(onClick = { vm.setReminder(reminderText.trim()); vm.message.value = tr("Saved") }, modifier = Modifier.fillMaxWidth()) {
                    Text("Save reminder message")
                }
            }

            SectionCard("Import and export") {
                Button(onClick = { shareText(context, "subscribers.csv", "text/csv", vm.exportCsv(), "Export subscribers") }, modifier = Modifier.fillMaxWidth()) {
                    Text("Export subscribers (CSV)")
                }
                OutlinedButton(onClick = { pickFile() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Import subscribers from CSV")
                }
                TextButton(
                    onClick = { shareText(context, "import-template.csv", "text/csv", Csv.TEMPLATE, "Import template") },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Share an empty import template") }
                Text("Passwords are never exported. Imported subscribers that already exist are skipped.", color = Ui.Muted, fontSize = 12.sp)
            }
                }
                "monitor" -> {
            SectionCard("Background alerts") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Notify me about outages", fontSize = 15.sp)
                        Text("A sector or dish stops replying, a port loses link or slows down.", color = Ui.Muted, fontSize = 12.sp)
                    }
                    Switch(checked = alertsOn, onCheckedChange = { on ->
                        if (on) {
                            val needs = Build.VERSION.SDK_INT >= 33 &&
                                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                            if (needs) permission.launch(Manifest.permission.POST_NOTIFICATIONS) else startAlerts()
                        } else {
                            prefs.enabled = false
                            alertsOn = false
                            MonitorService.stop(context)
                        }
                    })
                }
                OutlinedButton(onClick = { pickInterval = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Check every") + " " + if (interval >= 60) tr("%s min", interval / 60) else tr("%s s", interval))
                }
                Text("A small notification stays visible while this is on, so Android keeps the app running.", color = Ui.Muted, fontSize = 12.sp)
                Text("On some phones also set the app battery use to Unrestricted, otherwise Android may stop it.", color = Ui.Muted, fontSize = 12.sp)
            }

            SectionCard("Dish monitoring") {
                Text(tr("Dishes watched by the router (Netwatch): %s", monitored), fontSize = 14.sp)
                Text(tr("Subscribers with a dish IP saved: %s", withDish), color = Ui.Muted, fontSize = 13.sp)
                OutlinedButton(onClick = { vm.syncAllDishes() }, enabled = !loading, modifier = Modifier.fillMaxWidth()) {
                    Text("Sync dish monitoring")
                }
            }

                }
                "backup" -> {
            SectionCard("Router backup") {
                Button(onClick = { vm.createBackup() }, enabled = !loading, modifier = Modifier.fillMaxWidth()) {
                    Text("Create backup on the router")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Daily automatic backup", fontSize = 15.sp)
                        Text("Needs background alerts on. Keeps the last 7 days.", color = Ui.Muted, fontSize = 12.sp)
                    }
                    Switch(checked = autoBackup, onCheckedChange = { vm.setAutoBackup(it) })
                }
                Text(
                    "Creates a .backup and a .rsc export file inside the router. Download them with WinBox or FTP when you need them.",
                    color = Ui.Muted,
                    fontSize = 12.sp
                )
                backups.take(6).forEach {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(it.name, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text("${it.sizeBytes / 1024} KB", color = Ui.Muted, fontSize = 12.sp)
                    }
                }
            }

                }
                "security" -> {
            SectionCard("App lock") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Lock the app", fontSize = 15.sp)
                        Text("Asks for your fingerprint, face or phone PIN when you open the app.", color = Ui.Muted, fontSize = 12.sp)
                    }
                    Switch(checked = lockOn, onCheckedChange = { on ->
                        if (!on) vm.setLock(false)
                        else {
                            val ok = androidx.biometric.BiometricManager.from(context).canAuthenticate(
                                androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK or
                                    androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
                            ) == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
                            if (ok) vm.setLock(true) else vm.message.value = tr("Set a screen lock or fingerprint on the phone first.")
                        }
                    })
                }
            }
                }
                "appearance" -> {
            SectionCard("Language") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    if (language == Lang.AR) {
                        Button(onClick = { vm.setLanguage(Lang.AR) }, modifier = Modifier.weight(1f)) { Text("العربية") }
                        OutlinedButton(onClick = { vm.setLanguage(Lang.EN) }, modifier = Modifier.weight(1f)) { Text("English") }
                    } else {
                        OutlinedButton(onClick = { vm.setLanguage(Lang.AR) }, modifier = Modifier.weight(1f)) { Text("العربية") }
                        Button(onClick = { vm.setLanguage(Lang.EN) }, modifier = Modifier.weight(1f)) { Text("English") }
                    }
                }
            }

            SectionCard("Theme") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(0 to "Phone", 1 to "Light", 2 to "Dark").forEach { (v, label) ->
                        if (theme == v) Button(onClick = { vm.setTheme(v) }, modifier = Modifier.weight(1f)) { Text(label, fontSize = 13.sp) }
                        else OutlinedButton(onClick = { vm.setTheme(v) }, modifier = Modifier.weight(1f)) { Text(label, fontSize = 13.sp) }
                    }
                }
            }
            SectionCard("Text size") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(0 to "Small", 1 to "Normal", 2 to "Large").forEach { (v, label) ->
                        if (fontSize == v) Button(onClick = { vm.setFontSize(v) }, modifier = Modifier.weight(1f)) { Text(label, fontSize = 13.sp) }
                        else OutlinedButton(onClick = { vm.setFontSize(v) }, modifier = Modifier.weight(1f)) { Text(label, fontSize = 13.sp) }
                    }
                }
            }

                }
            }
        }
    }

    if (pickCutoff) {
        ChoiceDialog(
            title = tr("Cut-off list"),
            options = listOf(1, 3, 5, 7, 10, 15),
            optionLabel = { tr("%s days late", it) },
            onPick = { vm.setCutoffDays(it) },
            onDismiss = { pickCutoff = false }
        )
    }

    if (pickInterval) {
        ChoiceDialog(
            title = "Check every",
            options = listOf(30, 60, 120, 300),
            optionLabel = { if (it >= 60) tr("%s min", it / 60) else tr("%s seconds", it) },
            onPick = {
                interval = it
                prefs.intervalSec = it
            },
            onDismiss = { pickInterval = false }
        )
    }

    pending?.let { (rows, errors) ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(tr("Import %s subscribers?", rows.size)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Existing usernames are skipped. They are created enabled, on the profile named in the file.")
                    if (errors.isNotEmpty()) {
                        Text(tr("%s lines will be skipped:", errors.size), color = Ui.Warn, fontWeight = FontWeight.SemiBold)
                        errors.take(5).forEach { Text(it, fontSize = 12.sp, color = Ui.Muted) }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = rows.isNotEmpty(), onClick = {
                    vm.importRows(rows, errors.size) {}
                    pending = null
                }) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } }
        )
    }
}
