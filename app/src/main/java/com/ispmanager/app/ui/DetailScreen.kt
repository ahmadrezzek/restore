package com.ispmanager.app.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Router
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.delay
import com.ispmanager.app.data.tr
import com.ispmanager.app.data.formatBps
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ispmanager.app.data.CommentCodec
import com.ispmanager.app.data.DishWatch
import com.ispmanager.app.data.Sector
import com.ispmanager.app.data.Subscriber
import com.ispmanager.app.data.payStatus
import java.time.LocalDate

private fun openWeb(context: android.content.Context, host: String, onFail: () -> Unit) {
    if (host.isBlank()) return onFail()
    val url = if (host.startsWith("http")) host else "http://$host"
    try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { onFail() }
}

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

@Composable
fun DetailScreen(vm: AppViewModel, id: String, onBack: () -> Unit, onEdit: () -> Unit) {
    val subs by vm.subscribers.collectAsStateWithLifecycle()
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val dishes by vm.dishes.collectAsStateWithLifecycle()
    val sectors by vm.sectors.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val s = subs.firstOrNull { it.id == id }

    var confirmDelete by remember { mutableStateOf(false) }
    var extendDialog by remember { mutableStateOf(false) }
    var receiptFor by remember { mutableStateOf<List<Pair<Int, Int>>?>(null) }
    var qualityTick by remember { mutableStateOf(0) }
    var testing by remember { mutableStateOf(false) }
    var pingText by remember { mutableStateOf<String?>(null) }
    var pinging by remember { mutableStateOf(false) }
    var dishPingText by remember { mutableStateOf<String?>(null) }
    var dishPinging by remember { mutableStateOf(false) }
    val traffic by vm.subTraffic.collectAsStateWithLifecycle()

    // Live traffic of this subscriber's PPPoE session, refreshed every 2 seconds while the page is open.
    val username = s?.username
    val online = s?.online == true
    LaunchedEffect(username, online) {
        vm.clearSubTraffic()
        if (username != null && online) {
            while (true) {
                vm.tickSubTraffic(username)
                delay(2000)
            }
        }
    }
    DisposableEffect(Unit) { onDispose { vm.clearSubTraffic() } }

    Column(Modifier.fillMaxSize()) {
        Bar(
            title = "Subscriber",
            onBack = onBack,
            actions = { TextButton(onClick = onEdit) { Text("Edit") } }
        )
        if (s == null) {
            Text("This subscriber is no longer in the list.", color = Ui.Muted, modifier = Modifier.padding(20.dp))
            return@Column
        }
        val today = LocalDate.now()
        val pay = payStatus(s.info)
        val (payFg, payBg) = payColors(pay.kind)
        val (statusText, statusColor) = when {
            s.disabled -> "Disabled" to Ui.Off
            s.online -> "Online" to Ui.Good
            else -> "Offline" to Ui.Bad
        }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(s.label, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(
                        listOf(s.info.phone, s.info.day?.let { tr("pays on day %s", it) }.orEmpty())
                            .filter { it.isNotBlank() }.joinToString(" · "),
                        color = Ui.Muted,
                        fontSize = 13.sp
                    )
                }
                StatusDot(statusText, statusColor)
            }

            if (s.info.phone.isNotBlank()) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    IconAction(Icons.Filled.Call, "Call", Modifier.weight(1f)) {
                        try { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + s.info.phone.filter { it.isDigit() || it == '+' }))) }
                        catch (e: Exception) { vm.message.value = tr("No app can make calls.") }
                    }
                    IconAction(Icons.Filled.Chat, "WhatsApp", Modifier.weight(1f), tint = Ui.Good) {
                        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + whatsappNumber(s.info.phone)))) }
                        catch (e: Exception) { vm.message.value = tr("No app can open WhatsApp links.") }
                    }
                }
            }

            SectionCard("Account") {
                KeyValue("Username", s.username)
                KeyValue("Address", s.address)
                if (s.online) {
                    KeyValue("Connected for", com.ispmanager.app.data.rosSeconds(s.uptime).let { if (it > 0) com.ispmanager.app.data.durationText(it) else s.uptime })
                } else if (!s.disabled) {
                    val off = com.ispmanager.app.data.secondsSince(s.lastLoggedOut)
                    if (off != null) KeyValue("Offline for", com.ispmanager.app.data.durationText(off))
                    KeyValue("Went offline at", s.lastLoggedOut)
                }
                if (s.lastReason.isNotBlank()) KeyValue("Last disconnect reason", s.lastReason)
                KeyValue("Sector", s.info.sector?.toString() ?: "")
                if (s.online) {
                    val last = traffic.lastOrNull()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Live traffic", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Text("↓ " + formatBps(last?.first ?: 0L), color = Ui.Primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text("   ↑ " + formatBps(last?.second ?: 0L), color = Ui.Orange, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    Sparkline(
                        down = traffic.map { it.first }, up = traffic.map { it.second },
                        modifier = Modifier.fillMaxWidth().height(70.dp)
                    )
                } else {
                    Text("Live traffic appears when the subscriber is online.", color = Ui.Muted, fontSize = 12.sp)
                }
                pingText?.let { KeyValue("Ping now", it) }
                val sectorOf = sectors.firstOrNull { it.num == s.info.sector }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    IconAction(Icons.Filled.NetworkCheck, "Ping", Modifier.weight(1f), enabled = s.online, busy = pinging) {
                        pinging = true
                        pingText = null
                        vm.pingAccount(s) { r, err ->
                            pinging = false
                            pingText = when {
                                err != null -> err
                                r == null || r.avgMs == null -> tr("No reply (%s%% loss)", r?.lossPercent ?: 100)
                                else -> String.format(java.util.Locale.US, "%.1f ms · %d%%", r.avgMs, r.lossPercent) + " " + tr("loss")
                            }
                        }
                    }
                    IconAction(Icons.Filled.RestartAlt, "Restart", Modifier.weight(1f), enabled = s.online, tint = Ui.Warn) {
                        vm.restartConnection(s)
                    }
                    IconAction(Icons.Filled.Router, "Router", Modifier.weight(1f), enabled = s.online) {
                        openWeb(context, s.address) { vm.message.value = tr("Cannot open the page.") }
                    }
                    IconAction(Icons.Filled.CellTower, "Sector", Modifier.weight(1f), enabled = sectorOf != null) {
                        openWeb(context, sectorOf?.host.orEmpty()) { vm.message.value = tr("Cannot open the page.") }
                    }
                }
            }

            val dish = dishes.firstOrNull { it.user == s.username }
            val diag = diagnose(s, dish, sectors.firstOrNull { it.num == s.info.sector })
            Surface(color = diag.bg, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text(tr("Diagnosis: %s", diag.title), fontWeight = FontWeight.Bold, color = diag.fg, fontSize = 14.sp)
                    Text(diag.text, fontSize = 13.sp)
                }
            }

            GroupLabel("Line and dish")
            SectionCard("Dish") {
                KeyValue("Dish IP", s.info.dishIp)
                KeyValue("Dish MAC", s.info.dishMac)
                KeyValue(
                    "Router check",
                    when {
                        dish == null -> "Not monitored"
                        dish.isUp -> if (dish.since.isNotBlank()) tr("Replying since %s", dish.since) else tr("Replying")
                        dish.isDown -> if (dish.since.isNotBlank()) tr("Not replying since %s", dish.since) else tr("Not replying")
                        else -> "Waiting for first check"
                    }
                )
                dishPingText?.let { KeyValue("Ping now", it) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    IconAction(Icons.Filled.NetworkCheck, "Ping", Modifier.weight(1f), enabled = s.info.dishIp.isNotBlank(), busy = dishPinging) {
                        dishPinging = true
                        dishPingText = null
                        vm.ping(s.info.dishIp) { r, err ->
                            dishPinging = false
                            dishPingText = when {
                                err != null -> err
                                r == null || r.avgMs == null -> tr("No reply (%s%% loss)", r?.lossPercent ?: 100)
                                else -> String.format(java.util.Locale.US, "%.1f ms · %d%%", r.avgMs, r.lossPercent) + " " + tr("loss")
                            }
                        }
                    }
                    IconAction(Icons.Filled.OpenInBrowser, "Open dish", Modifier.weight(1f), enabled = s.info.dishIp.isNotBlank()) {
                        openWeb(context, s.info.dishIp) { vm.message.value = tr("Cannot open the page.") }
                    }
                }
            }

            DishFromSectorCard(vm, s, sectors)

            SectionCard("Connection quality") {
                val acct = remember(s.username, qualityTick) { vm.quality(s.username + ":acct") }
                val dishQ = remember(s.username, qualityTick) { vm.quality(s.username + ":dish") }
                @Composable
                fun line(title: String, list: List<com.ispmanager.app.data.QualitySample>) {
                    val last = list.lastOrNull()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(title, color = Ui.Muted, fontSize = 13.sp)
                        Text(
                            if (last == null) "-" else (last.avgMs?.let { String.format(java.util.Locale.US, "%.1f ms", it) } ?: tr("no reply")) + " · " + tr("%s%% loss", last.lossPercent),
                            fontWeight = FontWeight.SemiBold, fontSize = 13.sp
                        )
                    }
                    if (list.size >= 2) {
                        Sparkline(
                            down = list.map { ((it.avgMs ?: 0.0) * 1_000_000).toLong() }, up = emptyList(),
                            modifier = Modifier.fillMaxWidth().height(36.dp)
                        )
                    }
                }
                line(tr("Account"), acct)
                if (s.info.dishIp.isNotBlank()) line(tr("Dish"), dishQ)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        enabled = s.online && !testing,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            testing = true
                            vm.runQuality(s.username + ":acct", s.address) { err ->
                                testing = false
                                qualityTick++
                                if (err.isNotBlank()) vm.message.value = err
                            }
                        }
                    ) { Text(if (testing) "Testing..." else "Test account") }
                    OutlinedButton(
                        enabled = s.info.dishIp.isNotBlank() && !testing,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            testing = true
                            vm.runQuality(s.username + ":dish", s.info.dishIp) { err ->
                                testing = false
                                qualityTick++
                                if (err.isNotBlank()) vm.message.value = err
                            }
                        }
                    ) { Text(if (testing) "Testing..." else "Test dish") }
                }
                Text("Each test sends 10 pings from the router. Results are kept to show the trend.", color = Ui.Muted, fontSize = 11.sp)
            }

            SectionCard("Data usage") {
                if (!vm.hasUsage()) {
                    Text("Usage is collected by the background service. Turn on background alerts in Settings and check again later.", color = Ui.Muted, fontSize = 12.sp)
                } else {
                    val days = remember(s.username, traffic.size / 10) { vm.usageDays(s.username, 14) }
                    val month = remember(s.username) { vm.monthUsage()[s.username] }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("This month", color = Ui.Muted, fontSize = 13.sp)
                        Text(
                            "↓ " + formatBytes(month?.first ?: 0L) + "   ↑ " + formatBytes(month?.second ?: 0L),
                            fontWeight = FontWeight.Bold, fontSize = 13.sp
                        )
                    }
                    UsageBars(days, Modifier.fillMaxWidth().height(70.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Last 14 days", color = Ui.Muted, fontSize = 11.sp)
                        Text("Download", color = Ui.Primary, fontSize = 11.sp)
                        Text("Upload", color = Ui.Orange, fontSize = 11.sp)
                    }
                }
            }

            SectionCard("Complaint report") {
                Text("Measures the real traffic for 2 minutes, checks the line and writes an Arabic report you can send to the subscriber.", color = Ui.Muted, fontSize = 12.sp)
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = s.info.phone.isNotBlank(),
                    onClick = { vm.runReport(s, if (s.online) 120 else 0) }
                ) { Text(if (s.online) "Measure 2 min and prepare report" else "Prepare report") }
                if (s.info.phone.isBlank()) Text("Add the subscriber's phone number to send the report.", color = Ui.Warn, fontSize = 12.sp)
            }
            val rep by vm.report.collectAsStateWithLifecycle()
            rep?.let { r ->
                AlertDialog(
                    onDismissRequest = { if (!r.running) vm.clearReport() },
                    title = { Text("Complaint report") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                            when {
                                r.running -> {
                                    Text("Measuring the line. Keep the app open.", fontSize = 13.sp)
                                    androidx.compose.material3.LinearProgressIndicator(progress = { r.progress }, modifier = Modifier.fillMaxWidth())
                                }
                                r.error.isNotBlank() -> Text(r.error, color = Ui.Bad)
                                else -> Text(r.text, fontSize = 13.sp)
                            }
                        }
                    },
                    confirmButton = {
                        if (!r.running && r.text.isNotBlank()) Row {
                            TextButton(onClick = {
                                try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + whatsappNumber(s.info.phone) + "?text=" + Uri.encode(r.text)))) }
                                catch (e: Exception) { vm.message.value = tr("No app can open WhatsApp links.") }
                            }) { Text("WhatsApp") }
                            TextButton(onClick = {
                                try {
                                    context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + s.info.phone.filter { it.isDigit() || it == '+' })).putExtra("sms_body", r.text))
                                } catch (e: Exception) { vm.message.value = tr("No app can send SMS.") }
                            }) { Text("SMS") }
                        }
                    },
                    dismissButton = { TextButton(onClick = { vm.clearReport() }) { Text(if (r.running) "Cancel" else "Close") } }
                )
            }

            GroupLabel("Speed")
            SectionCard("Speed") {
                PickerField(
                    label = "PPP profile",
                    value = s.profile,
                    options = profiles,
                    optionLabel = { p -> if (p.rateLimit.isBlank()) p.name else "${p.name}  (${p.rateLimit})" },
                    onPick = { p -> if (p.name != s.profile) vm.changeProfile(s, p.name) }
                )
                Text("The connection restarts for a moment after changing the speed.", color = Ui.Muted, fontSize = 12.sp)
            }

            FreeSubCard(vm, s)

            GroupLabel("Billing")
            SectionCard(tr("Payments %s", today.year)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        s.info.net?.let { n ->
                            tr("$%s per month", CommentCodec.fmtFee(n)) +
                                (s.info.discount?.takeIf { it > 0 }?.let { "  (" + tr("discount $%s", CommentCodec.fmtFee(it)) + ")" } ?: "")
                        } ?: tr("No monthly fee set"),
                        color = Ui.Muted,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f)
                    )
                    androidx.compose.material3.Surface(color = payBg, shape = RoundedCornerShape(50)) {
                        Text(
                            pay.label,
                            color = payFg,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                for (rowStart in 0 until 12 step 6) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        for (m in rowStart + 1..rowStart + 6) {
                            val paid = s.info.isPaid(today.year, m)
                            val (fg, bg) = when (paid) {
                                true -> Ui.Good to Ui.GoodBg
                                false -> Ui.Warn to Ui.WarnBg
                                null -> Ui.Off to Ui.OffBg
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .background(bg, RoundedCornerShape(10.dp))
                                    .clickable { vm.setPaid(s, today.year, m, paid != true) }
                                    .padding(vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(MONTHS[m - 1], color = fg, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Text(
                                    when (paid) { true -> "paid"; false -> "unpaid"; null -> "-" },
                                    color = fg,
                                    fontSize = 11.sp,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }
                Text("Tap a month to switch it between paid and unpaid.", color = Ui.Muted, fontSize = 12.sp)
                s.info.until?.let { KeyValue("Extended until", it.toString()) }
                OutlinedButton(onClick = { extendDialog = true }, modifier = Modifier.fillMaxWidth()) { Text("Extend payment deadline") }
            }

            SectionCard("Stored in the router comment") {
                Text(
                    s.rawComment.ifBlank { "(empty)" },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        vm.setPaid(s, today.year, today.monthValue, true)
                        receiptFor = listOf(today.year to today.monthValue)
                    },
                    modifier = Modifier.weight(1.4f)
                ) { Text(tr("Mark %s as paid", tr(MONTHS[today.monthValue - 1]))) }
                OutlinedButton(
                    onClick = { vm.setDisabled(s, !s.disabled) },
                    modifier = Modifier.weight(1f)
                ) { Text(if (s.disabled) "Enable" else "Disable") }
            }
            OutlinedButton(
                onClick = {
                    val paid = s.info.months.flatMap { (y, m) -> m.filter { it.value }.keys.map { y to it } }
                    val cur = today.year to today.monthValue
                    receiptFor = listOf(if (cur in paid) cur else paid.maxWithOrNull(compareBy({ it.first }, { it.second })) ?: cur)
                },
                enabled = s.info.months.any { (_, m) -> m.values.any { it } },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Payment receipt") }
            OutlinedButton(
                onClick = { confirmDelete = true },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Ui.Bad),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Delete subscriber") }
        }

        receiptFor?.let { ReceiptDialog(vm, s, it) { receiptFor = null } }

        if (extendDialog) {
            ChoiceDialog(
                title = tr("Extend payment deadline"),
                options = listOf(3, 7, 14, 30, 0),
                optionLabel = { if (it == 0) tr("Remove the extension") else tr("%s days from today", it) },
                onPick = { vm.extend(s, if (it == 0) null else it) },
                onDismiss = { extendDialog = false }
            )
        }

        if (confirmDelete) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text(tr("Delete %s?", s.label)) },
                text = { Text("The PPP secret is removed from the router. This cannot be undone.") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmDelete = false
                        vm.deleteSubscriber(s) { onBack() }
                    }) { Text("Delete", color = Ui.Bad) }
                },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
            )
        }
    }
}

private data class Diag(val title: String, val text: String, val fg: Color, val bg: Color)

private fun hint(s: Subscriber): String =
    com.ispmanager.app.data.disconnectHint(s.lastReason)?.let { "\n" + tr("Likely cause: %s", tr(it.first)) } ?: ""

private fun diagnose(s: Subscriber, dish: DishWatch?, sector: Sector?): Diag {
    val dishUp = when {
        dish == null -> null
        dish.isUp -> true
        dish.isDown -> false
        else -> null
    }
    return when {
        s.disabled -> Diag(tr("account is disabled"), tr("This subscriber is switched off on purpose."), Ui.Off, Ui.OffBg)
        sector != null && sector.isDown -> Diag(
            tr("Sector %s is down", sector.num),
            tr("The transmitter dish does not reply, so every receiver behind it is offline."), Ui.Bad, Ui.BadBg
        )
        dish == null && s.online -> Diag(tr("account is online"), tr("No dish is monitored for this subscriber. Add the dish IP and sync from Settings."), Ui.Good, Ui.GoodBg)
        dish == null -> Diag(tr("account is offline"), tr("No dish is monitored, so the cause is unknown. Add the dish IP and sync from Settings.") + hint(s), Ui.Warn, Ui.WarnBg)
        dishUp == true && s.online -> Diag(tr("all healthy"), tr("The dish replies to ping and the PPPoE account is connected."), Ui.Good, Ui.GoodBg)
        dishUp == true -> Diag(tr("problem at the subscriber"), tr("The dish replies but the account is offline. Check the customer's router, cable or password.") + hint(s), Ui.Warn, Ui.WarnBg)
        dishUp == false && !s.online -> Diag(tr("dish is not replying"), tr("Check the dish, its power or the link to the sector.") + hint(s), Ui.Bad, Ui.BadBg)
        dishUp == false -> Diag(tr("dish does not answer ping"), tr("The account is online, so check that the dish IP saved here is correct."), Ui.Warn, Ui.WarnBg)
        else -> Diag(tr("waiting for the first check"), tr("The router has not tested this dish yet."), Ui.Off, Ui.OffBg)
    }
}
