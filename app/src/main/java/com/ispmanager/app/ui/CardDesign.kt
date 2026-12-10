package com.ispmanager.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ispmanager.app.data.CardFace
import com.ispmanager.app.data.CardSheet
import com.ispmanager.app.data.CardTemplate
import com.ispmanager.app.data.CommentCodec
import com.ispmanager.app.data.FieldPos
import com.ispmanager.app.data.SheetSpec
import com.ispmanager.app.data.tr

internal fun mainActivityOf(context: android.content.Context): com.ispmanager.app.MainActivity? {
    var c = context
    while (c is android.content.ContextWrapper && c !is com.ispmanager.app.MainActivity) c = c.baseContext
    return c as? com.ispmanager.app.MainActivity
}

@Composable
internal fun SizeField(value: String, onChange: (String) -> Unit, label: String) {
    OutlinedTextField(
        value = value, onValueChange = { onChange(normalizeDigits(it).filter { c -> c.isDigit() || c == '.' }.take(5)) },
        label = { Text(label) }, singleLine = true, textStyle = numberStyle(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth()
    )
}

/** The look of the cards: size, one of ten ready-made luxury designs or the owner's own picture. Saved on the phone as it is changed. */
@Composable
fun CardDesignScreen(vm: AppViewModel, onDone: () -> Unit, doneLabel: String = "Done") {
    val context = LocalContext.current
    val network by vm.networkName.collectAsStateWithLifecycle()
    val phone by vm.networkPhone.collectAsStateWithLifecycle()
    val store = remember { CardTemplate(context) }
    var spec by remember { mutableStateOf(store.spec()) }
    var w by remember { mutableStateOf(CommentCodec.fmtFee(spec.widthMm.toDouble())) }
    var h by remember { mutableStateOf(CommentCodec.fmtFee(spec.heightMm.toDouble())) }
    var selected by remember { mutableStateOf("user") }
    val sample = CardFace(network.ifBlank { "Wi-Fi" }, "482915", "482915", "1d", "5000", "", phone)

    fun change(s: SheetSpec) { spec = s; store.saveSpec(s) }
    fun setSize(nw: String, nh: String) {
        w = nw; h = nh
        change(spec.copy(widthMm = (nw.toFloatOrNull() ?: spec.widthMm).coerceIn(30f, 200f), heightMm = (nh.toFloatOrNull() ?: spec.heightMm).coerceIn(20f, 280f)))
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionCard("Card design") {
            val bmp = remember(spec, network, phone) { CardSheet.previewCard(sample, spec, 900) }
            var boxW by remember { mutableStateOf(1) }
            var boxH by remember { mutableStateOf(1) }
            val own = spec.design == 3 && spec.template != null
            fun move(px: Float, py: Float) {
                spec = spec.copy(fields = spec.fields.map { if (it.key == selected) it.copy(x = (px / boxW).coerceIn(0f, 1f), y = (py / boxH).coerceIn(0f, 1f)) else it })
            }
            Image(
                bitmap = bmp.asImageBitmap(), contentDescription = null,
                modifier = Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height).border(1.dp, Ui.Muted)
                    .onSizeChanged { boxW = it.width.coerceAtLeast(1); boxH = it.height.coerceAtLeast(1) }
                    .then(
                        if (own) Modifier.pointerInput(selected) {
                            detectDragGestures(
                                onDragStart = { p -> move(p.x, p.y) },
                                onDragEnd = { store.saveFields(spec.fields) },
                                onDragCancel = { store.saveFields(spec.fields) },
                                onDrag = { change, _ -> change.consume(); move(change.position.x, change.position.y) }
                            )
                        } else Modifier
                    )
            )
            if (own) Text(tr("Touch the picture to place: %s", fieldLabel(selected)), color = Ui.Muted, fontSize = 12.sp)
        }

        SectionCard("Ready-made designs") {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                com.ispmanager.app.data.CardDesigns.NAMES.forEachIndexed { i, name ->
                    val thumb = remember(network, phone, i, spec.widthMm, spec.heightMm) { CardSheet.previewCard(sample, spec.copy(design = 10 + i), 360) }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(150.dp).clickable { change(spec.copy(design = 10 + i)) }) {
                        Image(
                            bitmap = thumb.asImageBitmap(), contentDescription = null,
                            modifier = Modifier.fillMaxWidth().aspectRatio(thumb.width.toFloat() / thumb.height)
                                .border(if (spec.design == 10 + i) 3.dp else 1.dp, if (spec.design == 10 + i) Ui.Primary else Ui.Muted)
                        )
                        Text(tr(name), fontSize = 12.sp, color = if (spec.design == 10 + i) Ui.Primary else Ui.Muted)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                FilterPill(tr("Header"), spec.design == 1) { change(spec.copy(design = 1)) }
                FilterPill(tr("Plain"), spec.design == 0) { change(spec.copy(design = 0)) }
                FilterPill(tr("Compact"), spec.design == 2) { change(spec.copy(design = 2)) }
                FilterPill(tr("My template"), spec.design == 3) { change(spec.copy(design = 3)) }
            }
        }

        if (spec.design == 3) SectionCard("My template") {
            val tpl = spec.template
            Text("Pick a picture of your card from the phone, then drag the values to their places on it.", color = Ui.Muted, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = {
                    val a = mainActivityOf(context)
                    if (a == null) { vm.message.value = tr("Cannot open the file picker: %s", ""); return@Button }
                    try {
                        a.pickFile("image/*") { uri ->
                            if (uri != null) try { store.saveFrom(uri); spec = spec.copy(template = store.bitmap()) } catch (e: Exception) { vm.message.value = tr("Cannot read that file: %s", e.message ?: "") }
                        }
                    } catch (e: Exception) { vm.message.value = tr("Cannot open the file picker: %s", e.message ?: "") }
                }, modifier = Modifier.weight(1f)) { Text(if (tpl == null) "Choose a picture" else "Change the picture") }
                if (tpl != null) OutlinedButton(onClick = { store.remove(); spec = spec.copy(template = null) }, modifier = Modifier.weight(1f)) { Text("Remove") }
            }
            if (tpl == null) {
                Text("No picture yet. Until you choose one, the card is drawn plain.", color = Ui.Warn, fontSize = 12.sp)
            } else {
                OutlinedButton(onClick = {
                    val ratio = tpl.height.toFloat() / tpl.width
                    setSize(w, CommentCodec.fmtFee((Math.round((spec.widthMm * ratio) * 10) / 10.0)))
                }, modifier = Modifier.fillMaxWidth()) { Text("Make the card the same shape as the picture") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    FieldPos.KEYS.forEach { k -> FilterPill(fieldLabel(k), selected == k) { selected = k } }
                }
                val cur = spec.fields.first { it.key == selected }
                fun upd(f: (FieldPos) -> FieldPos) { val l = spec.fields.map { if (it.key == selected) f(it) else it }; store.saveFields(l); spec = spec.copy(fields = l) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { upd { it.copy(size = (it.size - 0.01f).coerceAtLeast(0.03f)) } }) { Text("A-") }
                    OutlinedButton(onClick = { upd { it.copy(size = (it.size + 0.01f).coerceAtMost(0.4f)) } }) { Text("A+") }
                    FilterPill(tr("White text"), cur.white) { upd { it.copy(white = !it.white) } }
                    FilterPill(tr("Show"), cur.show) { upd { it.copy(show = !it.show) } }
                }
            }
        }

        SectionCard("Card size (mm)") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                FilterPill("85 x 50", w == "85" && h == "50") { setSize("85", "50") }
                FilterPill("70 x 40", w == "70" && h == "40") { setSize("70", "40") }
                FilterPill("55 x 35", w == "55" && h == "35") { setSize("55", "35") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { SizeField(w, { setSize(it, h) }, "Width") }
                Box(Modifier.weight(1f)) { SizeField(h, { setSize(w, it) }, "Height") }
            }
        }
        SectionCard("What is printed") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                FilterPill(tr("Price"), spec.showPrice) { change(spec.copy(showPrice = !spec.showPrice)) }
                FilterPill(tr("Valid for"), spec.showValidity) { change(spec.copy(showValidity = !spec.showValidity)) }
                FilterPill(tr("Package"), spec.showProfile) { change(spec.copy(showProfile = !spec.showProfile)) }
            }
        }
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text(doneLabel) }
    }
}

private fun fieldLabel(k: String) = when (k) { "user" -> tr("User"); "pass" -> tr("Password"); "valid" -> tr("Valid for"); "network" -> tr("Network name"); "phone" -> tr("Phone number"); else -> tr("Price") }
