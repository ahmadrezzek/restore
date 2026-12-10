package com.ispmanager.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ispmanager.app.data.CardState
import com.ispmanager.app.data.HotspotCard
import com.ispmanager.app.data.tr
import java.time.format.DateTimeFormatter

private val shownTime = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/** Hotspot cards: make a batch, see which are new, used or expired, clear the expired ones. */
@Composable
fun CardsTab(vm: AppViewModel) {
    val cards by vm.cards.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    // 0 = the list, 1 = design, 2 = details, 3 = PDF. In the guided flow ("wizard") the steps follow each other.
    var mode by remember { mutableStateOf(0) }
    var wizard by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf<CardState?>(null) }
    var confirmExpired by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.loadCards() }

    if (mode != 0) {
        Column(Modifier.fillMaxSize()) {
            if (wizard) Stepper(mode)
            Box(Modifier.weight(1f)) {
                when (mode) {
                    1 -> CardDesignScreen(
                        vm,
                        doneLabel = if (wizard) "Next: card details" else "Done",
                        onDone = { if (wizard) mode = 2 else mode = 0 }
                    )
                    2 -> CardForm(vm, onDone = { mode = 3 }, onBack = { mode = 1 }, onDesign = { mode = 1 })
                    else -> CardPrint(
                        vm, cards, onDesign = { mode = 1 },
                        finishLabel = if (wizard) "Finish" else "Back",
                        onDone = { mode = 0; wizard = false }
                    )
                }
            }
        }
        return
    }

    val shown = cards.filter { filter == null || it.state == filter }
        .sortedWith(compareByDescending<HotspotCard> { it.batch }.thenBy { it.name })
    val expired = cards.filter { it.state == CardState.EXPIRED }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { wizard = true; mode = 1 }, enabled = !loading, modifier = Modifier.fillMaxWidth()) { Text("Make new cards") }
                Text("Three steps: choose the design, enter the details, then make the PDF.", color = Ui.Muted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { wizard = false; mode = 1 }, modifier = Modifier.weight(1f)) { Text("Card design") }
                    OutlinedButton(onClick = { wizard = false; mode = 3 }, enabled = cards.isNotEmpty(), modifier = Modifier.weight(1f)) { Text("PDF of existing cards") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    FilterPill(tr("All") + " (" + cards.size + ")", filter == null) { filter = null }
                    FilterPill(tr("New") + " (" + cards.count { it.state == CardState.NEW } + ")", filter == CardState.NEW) { filter = CardState.NEW }
                    FilterPill(tr("Used") + " (" + cards.count { it.state == CardState.USED } + ")", filter == CardState.USED) { filter = CardState.USED }
                    FilterPill(tr("Expired") + " (" + expired.size + ")", filter == CardState.EXPIRED) { filter = CardState.EXPIRED }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { vm.loadCards() }, enabled = !loading, modifier = Modifier.weight(1f)) { Text("Refresh") }
                    OutlinedButton(onClick = { confirmExpired = true }, enabled = !loading && expired.isNotEmpty(), modifier = Modifier.weight(1f)) {
                        Text(tr("Delete expired") + " (" + expired.size + ")")
                    }
                }
            }
        }
        if (shown.isEmpty()) item { Text("No cards here yet.", color = Ui.Muted, modifier = Modifier.padding(8.dp)) }
        items(shown, key = { "card-" + it.id }) { c -> CardRow(c) }
    }

    if (confirmExpired) {
        ConfirmDialog(
            title = tr("Delete %s expired cards?", expired.size),
            text = tr("They are removed from the router. This cannot be undone."),
            confirm = "Delete", danger = true,
            onConfirm = { vm.deleteCards(expired); confirmExpired = false },
            onDismiss = { confirmExpired = false }
        )
    }
}

@Composable
private fun CardRow(c: HotspotCard) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(c.name, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
            when (c.state) {
                CardState.NEW -> Pill(tr("New"), Color.White, Ui.Primary)
                CardState.USED -> Pill(tr("Used"), Color.White, Ui.Warn)
                CardState.EXPIRED -> Pill(tr("Expired"), Color.White, Ui.Muted)
            }
        }
        if (c.password.isNotBlank() && c.password != c.name) Text(tr("Password") + ": " + c.password, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
        if (c.price.isNotBlank()) Text(tr("Price") + ": " + c.price, fontSize = 13.sp)
        Text(c.profile + if (c.validity.isNotBlank()) "  ·  " + tr("Valid for") + " " + c.validity else "", color = Ui.Muted, fontSize = 12.sp)
        if (c.firstAt.isNotBlank()) {
            val first = c.firstTime
            Text(tr("First login") + ": " + (first?.format(shownTime) ?: c.firstAt), fontSize = 13.sp)
            c.expiresAt?.let { Text(tr("Ends") + ": " + it.format(shownTime), fontSize = 13.sp) }
        }
    }
}

@Composable
private fun CardForm(vm: AppViewModel, onDone: () -> Unit, onBack: () -> Unit, onDesign: () -> Unit) {
    val info by vm.hotspotInfo.collectAsStateWithLifecycle()
    val monitor by vm.monitorInstalled.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val progress by vm.cardProgress.collectAsStateWithLifecycle()
    val profiles = info?.profiles.orEmpty()
    var profileName by remember { mutableStateOf(profiles.firstOrNull { it.hasOurScript }?.name ?: profiles.firstOrNull()?.name.orEmpty()) }
    var pickProfile by remember { mutableStateOf(false) }
    var count by remember { mutableStateOf("50") }
    var prefix by remember { mutableStateOf("") }
    var nameLen by remember { mutableStateOf("6") }
    var nameMode by remember { mutableStateOf(0) }
    var passMode by remember { mutableStateOf(0) }
    var passLen by remember { mutableStateOf("6") }
    var passChars by remember { mutableStateOf(0) }
    var valid by remember { mutableStateOf("1") }
    var unit by remember { mutableStateOf("d") }
    var price by remember { mutableStateOf("") }
    val designTick = remember { System.nanoTime() }
    var limitH by remember { mutableStateOf("") }
    var limitMb by remember { mutableStateOf("") }

    val chosen = profiles.firstOrNull { it.name == profileName }
    val countN = count.toIntOrNull()
    val nameN = nameLen.toIntOrNull()
    val passN = passLen.toIntOrNull()
    val validN = valid.toIntOrNull()
    val ready = chosen != null && chosen.hasOurScript && monitor == true &&
        countN in 1..500 && nameN in 3..12 && (passMode != 1 || passN in 3..12) && validN != null && validN > 0
    val problem = when {
        profiles.isEmpty() -> tr("There are no hotspot packages. Add one in the Status tab.")
        chosen != null && !chosen.hasOurScript -> tr("Install the card script on this package first (Status tab). Without it the first login is not recorded.")
        monitor != true -> tr("Install the expiry monitor first (Status tab). Without it the cards do not end.")
        else -> null
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionCard("Card design") {
            val sample = com.ispmanager.app.data.CardFace(vm.networkName.value.ifBlank { "Wi-Fi" }, "482915", "482915", validityCode(valid, unit), price.trim(), "", vm.networkPhone.value)
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val spec = remember(designTick) { com.ispmanager.app.data.CardTemplate(ctx).spec() }
            val thumb = remember(sample, spec) { com.ispmanager.app.data.CardSheet.previewCard(sample, spec, 600) }
            androidx.compose.foundation.Image(bitmap = thumb.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxWidth(0.7f).aspectRatio(thumb.width.toFloat() / thumb.height))
            Text("Choose the picture and the look of the card first. The cards are printed with it.", color = Ui.Muted, fontSize = 12.sp)
            OutlinedButton(onClick = onDesign, modifier = Modifier.fillMaxWidth()) { Text("Change the design") }
        }
        SectionCard("Package") {
            OutlinedButton(onClick = { pickProfile = true }, enabled = profiles.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Text(profileName.ifBlank { tr("Choose a package") })
            }
            problem?.let { Text(it, color = Ui.Warn, fontSize = 13.sp) }
        }
        SectionCard("How many") {
            NumField(count, { count = it }, "Number of cards", "From 1 to 500.")
        }
        SectionCard("Price") {
            OutlinedTextField(
                price, { price = normalizeDigits(it).take(16) }, label = { Text("Price of each card") }, singleLine = true,
                supportingText = { Text("Write it as it should be printed, with your own currency. For example 5000 SYP.") }, modifier = Modifier.fillMaxWidth()
            )
        }
        SectionCard("User name") {
            OutlinedTextField(prefix, { prefix = it.filter { c -> c.code in 33..126 }.take(6) }, label = { Text("Prefix (optional)") }, singleLine = true, textStyle = numberStyle(), modifier = Modifier.fillMaxWidth())
            NumField(nameLen, { nameLen = it }, "Length of the code", "From 3 to 12 characters, not counting the prefix.")
            CharsPills(nameMode) { nameMode = it }
        }
        SectionCard("Password") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                FilterPill(tr("Same as the code"), passMode == 0) { passMode = 0 }
                FilterPill(tr("Separate"), passMode == 1) { passMode = 1 }
                FilterPill(tr("None"), passMode == 2) { passMode = 2 }
            }
            if (passMode == 1) {
                NumField(passLen, { passLen = it }, "Length of the password", "From 3 to 12 characters.")
                CharsPills(passChars) { passChars = it }
            }
        }
        SectionCard("Validity") {
            Text("Counted from the first login: a card first used at 11:00 with one day ends the next day at 11:00.", color = Ui.Muted, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { NumField(valid, { valid = it }, "Validity", null) }
                FilterPill(tr("Hours"), unit == "h") { unit = "h" }
                FilterPill(tr("Days"), unit == "d") { unit = "d" }
            }
        }
        SectionCard("Optional limits") {
            Text("Leave empty for no limit. The time limit counts only the time spent connected.", color = Ui.Muted, fontSize = 12.sp)
            NumField(limitH, { limitH = it }, "Connected hours", null)
            NumField(limitMb, { limitMb = it }, "Data (MB)", null)
        }
        progress?.let {
            LinearProgressIndicator(progress = { it.first.toFloat() / it.second }, modifier = Modifier.fillMaxWidth())
            Text(tr("Creating %s of %s", it.first, it.second), color = Ui.Muted, fontSize = 13.sp)
        }
        Button(
            onClick = {
                if (!ready) {
                    vm.message.value = problem ?: when {
                        countN == null || countN !in 1..500 -> tr("Number of cards") + ": 1 - 500"
                        nameN == null || nameN !in 3..12 -> tr("Length of the code") + ": 3 - 12"
                        passMode == 1 && passN !in 3..12 -> tr("Length of the password") + ": 3 - 12"
                        else -> tr("Validity") + ": > 0"
                    }
                    return@Button
                }
                vm.generateCards(
                    CardSpec(
                        profile = profileName, count = countN ?: 1, prefix = prefix, nameLen = nameN ?: 6, nameMode = nameMode,
                        passMode = passMode, passLen = passN ?: 6, passMode2 = passChars, price = price.trim(), validityValue = validN ?: 1, validityUnit = unit,
                        limitHours = limitH.toIntOrNull(), limitMb = limitMb.toIntOrNull()
                    ), onDone
                )
            },
            enabled = !loading, modifier = Modifier.fillMaxWidth()
        ) { Text("Create the cards and go to the PDF") }
        OutlinedButton(onClick = onBack, enabled = !loading, modifier = Modifier.fillMaxWidth()) { Text("Back") }
    }

    if (pickProfile) {
        ChoiceDialog(
            title = tr("Choose a package"), options = profiles,
            optionLabel = { it.name + if (it.hasOurScript) "" else "  (" + tr("no card script") + ")" },
            onPick = { profileName = it.name; pickProfile = false },
            onDismiss = { pickProfile = false }
        )
    }
}

@Composable
private fun NumField(value: String, onChange: (String) -> Unit, label: String, hint: String?) {
    OutlinedTextField(
        value = value, onValueChange = { onChange(normalizeDigits(it).filter { c -> c.isDigit() }.take(6)) },
        label = { Text(label) }, singleLine = true, textStyle = numberStyle(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        supportingText = hint?.let { { Text(it) } }, modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun CharsPills(mode: Int, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
        FilterPill(tr("Digits"), mode == 0) { onPick(0) }
        FilterPill(tr("Letters"), mode == 1) { onPick(1) }
        FilterPill(tr("Letters and digits"), mode == 2) { onPick(2) }
    }
}

@Composable
private fun CardPrint(vm: AppViewModel, cards: List<HotspotCard>, onDesign: () -> Unit, finishLabel: String, onDone: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val network by vm.networkName.collectAsStateWithLifecycle()
    val phone by vm.networkPhone.collectAsStateWithLifecycle()
    val store = remember { com.ispmanager.app.data.CardTemplate(context) }
    val saved = remember { store.spec() }
    val batches = cards.map { it.batch }.distinct().sortedDescending()
    var batch by remember { mutableStateOf<String?>(batches.firstOrNull()) }
    var onlyNew by remember { mutableStateOf(true) }
    var margin by remember { mutableStateOf("5") }
    var centered by remember { mutableStateOf(true) }
    var gap by remember { mutableStateOf("2") }

    val spec = saved.copy(marginMm = (margin.toFloatOrNull() ?: 5f).coerceIn(0f, 30f), gapMm = (gap.toFloatOrNull() ?: 2f).coerceIn(0f, 20f), centered = centered)
    val chosen = cards.filter { (batch == null || it.batch == batch) && (!onlyNew || it.state == CardState.NEW) }.sortedBy { it.name }
    val faces = chosen.map { com.ispmanager.app.data.CardFace(network.ifBlank { "Wi-Fi" }, it.name, it.password, it.validity, it.price, it.profile, phone) }
    val per = com.ispmanager.app.data.CardSheet.perPage(spec)
    val pages = com.ispmanager.app.data.CardSheet.pages(faces.size, spec)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionCard("Which cards") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                FilterPill(tr("All batches"), batch == null) { batch = null }
                batches.forEach { b -> FilterPill(b.ifBlank { "-" }, batch == b) { batch = b } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterPill(tr("New only"), onlyNew) { onlyNew = true }
                FilterPill(tr("All states"), !onlyNew) { onlyNew = false }
            }
            Text(tr("%s cards selected", chosen.size), color = Ui.Muted, fontSize = 13.sp)
        }
        SectionCard("Card design") {
            val sample = faces.firstOrNull() ?: com.ispmanager.app.data.CardFace(network.ifBlank { "Wi-Fi" }, "482915", "482915", "1d", "", "", phone)
            val thumb = remember(sample, saved) { com.ispmanager.app.data.CardSheet.previewCard(sample, saved, 600) }
            androidx.compose.foundation.Image(bitmap = thumb.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxWidth(0.7f).aspectRatio(thumb.width.toFloat() / thumb.height))
            Text(tr("Card size: %s x %s mm", com.ispmanager.app.data.CommentCodec.fmtFee(saved.widthMm.toDouble()), com.ispmanager.app.data.CommentCodec.fmtFee(saved.heightMm.toDouble())), color = Ui.Muted, fontSize = 13.sp)
            OutlinedButton(onClick = onDesign, modifier = Modifier.fillMaxWidth()) { Text("Change the design") }
        }
        SectionCard("Page") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { SizeField(margin, { margin = it }, "Least page margin") }
                Box(Modifier.weight(1f)) { SizeField(gap, { gap = it }, "Gap between cards") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterPill(tr("Centre on the page"), centered) { centered = true }
                FilterPill(tr("Start at the margin"), !centered) { centered = false }
            }
            Text(
                if (per == 0) tr("The card is bigger than the page.")
                else tr("%s cards per page (%s x %s), %s pages", per, com.ispmanager.app.data.CardSheet.columns(spec), com.ispmanager.app.data.CardSheet.rows(spec), pages),
                color = if (per == 0) Ui.Bad else Ui.Muted, fontSize = 13.sp
            )
            Text(
                tr("Printed size: %s x %s mm. When printing the PDF, choose actual size (100%%), not fit to page.", com.ispmanager.app.data.CommentCodec.fmtFee(spec.widthMm.toDouble()), com.ispmanager.app.data.CommentCodec.fmtFee(spec.heightMm.toDouble())),
                color = Ui.Muted, fontSize = 12.sp
            )
        }
        SectionCard("Preview") {
            if (faces.isEmpty() || per == 0) {
                Text("Nothing to show.", color = Ui.Muted)
            } else {
                val shown = minOf(pages, 6)
                for (p in 0 until shown) {
                    val bmp = remember(faces, spec, p) { com.ispmanager.app.data.CardSheet.previewPage(faces, p, spec) }
                    androidx.compose.foundation.Image(
                        bitmap = bmp.asImageBitmap(), contentDescription = null,
                        modifier = Modifier.fillMaxWidth().aspectRatio(210f / 297f).border(1.dp, Ui.Muted)
                    )
                    Text(tr("Page %s of %s", p + 1, pages), color = Ui.Muted, fontSize = 12.sp)
                }
                if (pages > shown) Text(tr("Only the first %s pages are previewed. The PDF has all of them.", shown), color = Ui.Muted, fontSize = 12.sp)
            }
        }
        Button(
            onClick = { try { shareCardsPdf(context, faces, spec) } catch (e: Exception) { vm.message.value = e.message ?: tr("Request failed") } },
            enabled = faces.isNotEmpty() && per > 0, modifier = Modifier.fillMaxWidth()
        ) { Text("Make PDF and share") }
        OutlinedButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text(finishLabel) }
    }
}

private fun validityCode(value: String, unit: String): String = (value.toIntOrNull() ?: 1).toString() + unit

/** The three steps of making cards, with the current one marked. */
@Composable
private fun Stepper(step: Int) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(tr("Design"), tr("Details"), "PDF").forEachIndexed { i, label ->
            val n = i + 1
            val on = n == step
            val done = n < step
            Pill(n.toString(), Color.White, if (on) Ui.Primary else if (done) Ui.Good else Ui.Muted)
            Text(label, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, color = if (on) Ui.Primary else Ui.Muted, fontSize = 14.sp)
            if (n < 3) Text("›", color = Ui.Muted)
        }
    }
}
