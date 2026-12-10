package com.ispmanager.app.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ispmanager.app.data.SectorReport
import com.ispmanager.app.data.Sector
import com.ispmanager.app.data.SshCreds
import com.ispmanager.app.data.Station
import com.ispmanager.app.data.Subscriber
import com.ispmanager.app.data.durationText
import com.ispmanager.app.data.tr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The subscriber whose dish matches a station of the sector: by dish IP, then by name. */
fun matchSub(st: Station, subs: List<Subscriber>): Subscriber? =
    subs.firstOrNull {
        it.info.dishMac.isNotBlank() && com.ispmanager.app.data.CommentCodec.normalizeMac(st.mac) == it.info.dishMac
    } ?: subs.firstOrNull { it.info.dishIp.isNotBlank() && it.info.dishIp == st.ip }
        ?: subs.firstOrNull { st.name.isNotBlank() && (it.username.equals(st.name, true) || it.info.name.equals(st.name, true)) }

fun stationFor(rep: SectorReport?, s: Subscriber): Station? =
    rep?.stations?.firstOrNull { matchSub(it, listOf(s)) != null }

@Composable
fun SectorSshCard(vm: AppViewModel, sector: Sector, linkedCount: Int) {
    val reports by vm.sectorReports.collectAsStateWithLifecycle()
    val busy by vm.sectorBusy.collectAsStateWithLifecycle()
    val rep = reports[sector.host]
    var login by remember { mutableStateOf(false) }
    var changingPassword by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var showPw by remember { mutableStateOf(false) }
    val creds = vm.sshCreds(sector.host)

    // While this page is open the radio is read again every two minutes.
    androidx.compose.runtime.LaunchedEffect(sector.host, creds != null) {
        if (creds == null) return@LaunchedEffect
        while (true) {
            vm.reloadSectorReports()
            val last = vm.sectorReports.value[sector.host]?.time ?: 0L
            if (System.currentTimeMillis() - last > 100_000L) vm.fetchSectorReport(sector, quiet = true)
            kotlinx.coroutines.delay(30_000)
        }
    }

    val airOs = sector.brand.equals("ubiquiti", true)
    SectionCard("Sector report (SSH)") {
        if (creds == null) {
            Text("Save the SSH login of this radio to read its name, SSID, password, channel and connected dishes.", color = Ui.Muted, fontSize = 12.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            IconAction(Icons.Filled.VpnKey, if (creds == null) "Set SSH login" else "SSH login", Modifier.weight(1f)) { login = true }
            if (creds != null) IconAction(Icons.Filled.Refresh, "Read now", Modifier.weight(1f), enabled = busy == null, busy = busy == sector.host) {
                vm.fetchSectorReport(sector)
            }
        }
        if (rep != null) {
            Text(
                tr("Updated %s", SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(rep.time))) + " · " + rep.vendor,
                color = Ui.Muted, fontSize = 11.sp
            )
            Text("Updates by itself every 2 minutes while this page is open.", color = Ui.Muted, fontSize = 11.sp)
            KeyValue("Identity", rep.deviceName)
            KeyValue("SSID", rep.ssid)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Wireless password", color = Ui.Muted, fontSize = 14.sp)
                Text(
                    if (rep.password.isBlank()) "-" else if (showPw) rep.password else "••••••••",
                    fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
            if (rep.password.isNotBlank()) TextButton(onClick = { showPw = !showPw }) { Text(if (showPw) "Hide" else "Show") }
            KeyValue("Frequency", rep.frequency)
            KeyValue("Channel width", rep.channelWidth)
            KeyValue("Connected dishes", rep.stations.size.toString())
        }
        if (creds != null && (airOs || sector.brand.equals("mikrotik", true))) {
            TextButton(onClick = { editing = true }, enabled = busy == null) {
                Text(if (airOs) "Edit Ubiquiti radio settings" else "Edit MikroTik radio settings")
            }
        }
        if (creds != null && (airOs || sector.brand.equals("mikrotik", true))) {
            TextButton(onClick = { changingPassword = true }, enabled = busy == null) {
                Text("Change SSH login password")
            }
        }
        KeyValue("Linked subscribers", linkedCount.toString())
    }

    if (editing) {
        SectorRadioEditDialog(rep?.stations?.size, airOs, onDismiss = { editing = false }) { identity, ssid, password, frequency, width ->
            editing = false
            vm.updateSectorRadio(sector, identity, ssid, password, frequency, width)
        }
    }

    if (changingPassword) {
        var newPassword by remember { mutableStateOf("") }
        var confirmation by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { changingPassword = false },
            title = { Text("Change SSH login password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(newPassword, { newPassword = it }, label = { Text("New password") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation())
                    OutlinedTextField(confirmation, { confirmation = it }, label = { Text("Confirm password") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newPassword.length in 8..(if (airOs) 40 else 64) && newPassword == confirmation && newPassword != creds?.password,
                    onClick = {
                        changingPassword = false
                        vm.changeSectorLoginPassword(sector, newPassword)
                    }
                ) { Text("Apply") }
            },
            dismissButton = { TextButton(onClick = { changingPassword = false }) { Text("Cancel") } }
        )
    }

    if (login) {
        var user by remember { mutableStateOf(creds?.user ?: "ubnt") }
        var pass by remember { mutableStateOf(creds?.password.orEmpty()) }
        var port by remember { mutableStateOf((creds?.port ?: 22).toString()) }
        AlertDialog(
            onDismissRequest = { login = false },
            title = { Text("SSH login of the radio") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(user, { user = it }, singleLine = true, label = { Text("Username") })
                    OutlinedTextField(pass, { pass = it }, singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation())
                    OutlinedTextField(port, { port = it }, singleLine = true, label = { Text("SSH port") })
                    Text("Stored encrypted on this phone only. The phone must reach the radio's address.", color = Ui.Muted, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(enabled = user.isNotBlank(), onClick = {
                    vm.saveSshCreds(sector.host, SshCreds(user.trim(), pass, port.trim().toIntOrNull() ?: 22))
                    login = false
                }) { Text("Save") }
            },
            dismissButton = {
                Row {
                    if (creds != null) TextButton(onClick = { vm.clearSsh(sector.host); login = false }) { Text("Remove", color = Ui.Bad) }
                    TextButton(onClick = { login = false }) { Text("Cancel") }
                }
            }
        )
    }
}

@Composable
private fun SectorRadioEditDialog(
    connected: Int?,
    airOs: Boolean,
    onDismiss: () -> Unit,
    onApply: (String, String, String, String, String) -> Unit
) {
    var identity by remember { mutableStateOf("") }
    var ssid by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var frequency by remember { mutableStateOf("") }
    var width by remember { mutableStateOf("") }
    val valid = listOf(identity, ssid, password, frequency, width).any { it.isNotEmpty() } &&
        identity.toByteArray().size <= 64 && ssid.toByteArray().size <= 32 &&
        (password.isEmpty() || password.length in 8..63) &&
        (frequency.isEmpty() || frequency.toIntOrNull()?.let { it in 2300..7125 } == true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (airOs) "Edit Ubiquiti radio settings" else "Edit MikroTik radio settings") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Leave a field empty to keep its current value.")
                Text("Wireless changes can disconnect connected dishes.", color = Ui.Warn)
                if (airOs) Text("Save all radio changes together, then reboot before saving again.")
                if (connected != null) KeyValue("Connected dishes", connected.toString())
                OutlinedTextField(identity, { identity = it }, label = { Text("Identity") }, singleLine = true)
                OutlinedTextField(ssid, { ssid = it }, label = { Text("SSID") }, singleLine = true)
                OutlinedTextField(password, { password = it }, label = { Text("Wireless password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation())
                OutlinedTextField(frequency, { frequency = normalizeDigits(it) }, label = { Text("Frequency (MHz)") }, singleLine = true)
                PickerField(
                    label = "Channel width", value = width, options = listOf("") + if (airOs) com.ispmanager.app.data.SectorSsh.airOsChannelWidths
                        else com.ispmanager.app.data.SectorSsh.legacyChannelWidths,
                    optionLabel = { it.ifEmpty { tr("Keep current value") } }, onPick = { width = it }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(identity, ssid, password, frequency, width) }, enabled = valid) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Shown on the subscriber page: what the sector radio sees of this subscriber's dish. */
@Composable
fun DishFromSectorCard(vm: AppViewModel, s: Subscriber, sectors: List<Sector>) {
    val reports by vm.sectorReports.collectAsStateWithLifecycle()
    val sec = sectors.firstOrNull { it.num == s.info.sector } ?: return
    val rep = reports[sec.host] ?: return
    val st = stationFor(rep, s)
    SectionCard("Dish seen by the sector") {
        Text(
            tr("From the last reading of Sector %s at %s", sec.num, SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(rep.time))),
            color = Ui.Muted, fontSize = 11.sp
        )
        if (st == null) {
            Text("This dish was not connected to the sector radio in the last reading.", color = Ui.Warn, fontSize = 13.sp)
        } else {
            KeyValue("Name", st.name)
            KeyValue("MAC", st.mac)
            KeyValue("Address", st.ip)
            KeyValue("Signal", st.signal?.let { "$it dBm" } ?: "")
            KeyValue("CCQ", st.ccq?.let { "$it%" } ?: "")
            KeyValue("TX / RX rate", listOf(st.txRate, st.rxRate).filter { it.isNotBlank() }.joinToString(" / "))
            KeyValue("Link uptime", if (st.uptimeSec > 0) durationText(st.uptimeSec) else "")
            KeyValue("Model", st.platform)
        }
    }
}
