package com.ispmanager.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ispmanager.app.data.BtPrinter
import com.ispmanager.app.data.Subscriber
import com.ispmanager.app.data.tr
import kotlinx.coroutines.launch

/** Months already marked paid for this subscriber, newest first (at most 12), plus [extra] that may not be saved yet. */
private fun paidMonths(s: Subscriber, extra: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
    val saved = s.info.months.flatMap { (y, m) -> m.filter { it.value }.keys.map { y to it } }
    return (saved + extra).distinct().sortedWith(compareByDescending<Pair<Int, Int>> { it.first }.thenByDescending { it.second }).take(12)
}

/** Choose the months, then print the receipt, send it on WhatsApp or share it as a picture. */
@SuppressLint("MissingPermission")
@Composable
fun ReceiptDialog(vm: AppViewModel, s: Subscriber, initial: List<Pair<Int, Int>>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val netName by vm.networkName.collectAsStateWithLifecycle()
    val netPhone by vm.networkPhone.collectAsStateWithLifecycle()
    val options = remember(s.id) { paidMonths(s, initial) }
    var chosen by remember { mutableStateOf(initial.toSet()) }
    var busy by remember { mutableStateOf(false) }
    var devices by remember { mutableStateOf<List<android.bluetooth.BluetoothDevice>?>(null) }

    fun receipt() = buildReceipt(s, chosen.toList(), netName, netPhone)

    fun send(dev: android.bluetooth.BluetoothDevice) {
        scope.launch {
            busy = true
            try {
                BtPrinter.print(dev, drawReceipt(receipt()))
                vm.setPrinterAddress(dev.address)
                vm.message.value = tr("Receipt printed")
                onDismiss()
            } catch (e: Exception) {
                vm.message.value = tr("Could not print: %s", e.message ?: e.javaClass.simpleName)
            } finally {
                busy = false
            }
        }
    }

    fun print() {
        val found = BtPrinter.paired(context)
        if (found.isEmpty()) {
            vm.message.value = tr("No paired Bluetooth printer. Pair it in the phone's Bluetooth settings first.")
            return
        }
        val dev = found.firstOrNull { it.address == vm.printerAddress() } ?: found.singleOrNull()
        if (dev == null) devices = found else send(dev)
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) print() else vm.message.value = tr("Bluetooth permission is needed to print.")
    }

    fun printWithPermission() {
        if (Build.VERSION.SDK_INT >= 31 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) permission.launch(Manifest.permission.BLUETOOTH_CONNECT) else print()
    }

    val picking = devices
    if (picking != null) {
        AlertDialog(
            onDismissRequest = { devices = null },
            title = { Text(tr("Choose the printer")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    picking.forEach { d ->
                        Text(
                            d.name ?: d.address,
                            fontSize = 16.sp,
                            modifier = Modifier.fillMaxWidth().clickable { devices = null; send(d) }.padding(vertical = 12.dp)
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { devices = null }) { Text("Cancel") } }
        )
        return
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(tr("Payment receipt")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(s.label, fontSize = 15.sp)
                Text(tr("Choose the months on the receipt"), fontSize = 13.sp)
                options.forEach { (y, m) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable {
                            chosen = if ((y to m) in chosen) chosen - (y to m) else chosen + (y to m)
                        }
                    ) {
                        Checkbox(checked = (y to m) in chosen, onCheckedChange = null)
                        Text("$m/$y", modifier = Modifier.padding(start = 8.dp))
                    }
                }
                if (netName.isBlank()) {
                    Text(tr("Add your network name and phone in Settings so they appear on the receipt."), fontSize = 12.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    IconAction(Icons.Filled.Print, "Print", Modifier.weight(1f), enabled = chosen.isNotEmpty() && !busy, busy = busy) { printWithPermission() }
                    IconAction(Icons.Filled.Chat, "WhatsApp", Modifier.weight(1f), enabled = chosen.isNotEmpty() && !busy) {
                        val url = "https://wa.me/" + whatsappNumber(s.info.phone) + "?text=" + Uri.encode(receiptText(receipt()))
                        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        catch (e: Exception) { vm.message.value = tr("No app can open WhatsApp links.") }
                    }
                    IconAction(Icons.Filled.Share, "Picture", Modifier.weight(1f), enabled = chosen.isNotEmpty() && !busy) {
                        val r = receipt()
                        shareReceiptImage(context, r, drawReceipt(r))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Close") } }
    )
}
