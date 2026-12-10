package com.ispmanager.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ispmanager.app.data.tr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the user changed in the app, newest first. */
@Composable
fun ActivityScreen(vm: AppViewModel, onBack: () -> Unit) {
    val items by vm.activity.collectAsStateWithLifecycle()
    val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.US)
    Column(Modifier.fillMaxSize()) {
        Bar("Activity log", onBack = onBack, actions = {
            if (items.isNotEmpty()) TextButton(onClick = { vm.clearActivity() }) { Text("Clear") }
        })
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (items.isEmpty()) Text("Nothing yet. Changes you make are listed here.", color = Ui.Muted)
            else SectionCard {
                items.forEach {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(fmt.format(Date(it.time)), color = Ui.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
                        Text(it.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

private val GROUP_COMMAND = "/user group add name=isp-app policy=read,write,test,api,rest-api,sensitive,ftp"
private val USER_COMMAND = "/user add name=ispapp group=isp-app password=CHOOSE_A_LONG_PASSWORD"

/** Explains how to create a router user that can only do what the app needs. */
@Composable
fun ApiGuideScreen(onBack: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxSize()) {
        Bar("Limited router user", onBack = onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SectionCard("Why") {
                Text("The app currently logs in with the full admin user. If the phone is lost, the thief gets the whole router.", fontSize = 13.sp)
                Text("A limited user cannot change users, reboot the router or open it from WinBox.", fontSize = 13.sp)
            }
            SectionCard("1. Run these two lines in the router terminal") {
                Text(GROUP_COMMAND, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(GROUP_COMMAND)) }, modifier = Modifier.fillMaxWidth()) { Text("Copy line 1") }
                Text(USER_COMMAND, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(USER_COMMAND)) }, modifier = Modifier.fillMaxWidth()) { Text("Copy line 2") }
                Text("Change the password in line 2 before you run it.", color = Ui.Warn, fontSize = 12.sp)
            }
            SectionCard("2. Use it in the app") {
                Text("Settings > Router connection > Edit: change the username and password to the new user, then press Test connection and Save.", fontSize = 13.sp)
            }
            SectionCard("3. Optional: limit where it can log in") {
                Text("/user set ispapp address=YOUR_PUBLIC_IP/32", fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                Text("Only do this if your phone has a fixed address, otherwise you lock yourself out.", color = Ui.Muted, fontSize = 12.sp)
            }
            Text(
                "If something stops working with the limited user (for example backup), add the missing permission to the group isp-app from WinBox.",
                color = Ui.Muted, fontSize = 12.sp
            )
        }
    }
}

/** Sectors, ports and alerts together: everything about the network, split by tabs. */
@Composable
fun NetworkScreen(
    vm: AppViewModel,
    tab: Int,
    onTab: (Int) -> Unit,
    badge: Int,
    onOpenSector: (String) -> Unit,
    onOpenSub: (String) -> Unit,
    onAddSector: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDishTools: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Bar("Network")
        SegmentTabs(listOf(tr("Sectors"), tr("Receivers"), tr("Discover"), tr("Ports"), tr("Alerts")), tab, mapOf(4 to badge), onTab)
        when (tab) {
            0 -> SectorsScreen(vm, onOpen = onOpenSector, onAdd = onAddSector, embedded = true)
            1 -> ReceiversScreen(vm, onContinue = onOpenDishTools)
            2 -> DiscoveryScreen(vm, onOpenSub = onOpenSub)
            3 -> PortsScreen(vm, embedded = true)
            else -> AlertsScreen(vm, onOpenSector = onOpenSector, onOpenSub = onOpenSub, onOpenTools = onOpenSettings, embedded = true)
        }
    }
}
