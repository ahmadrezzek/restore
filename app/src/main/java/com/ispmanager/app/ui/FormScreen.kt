package com.ispmanager.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import com.ispmanager.app.data.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ispmanager.app.data.CommentCodec

@Composable
internal fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    keyboard: KeyboardType = KeyboardType.Text,
    hint: String? = null
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(if (isNumeric(keyboard)) normalizeDigits(it) else it) },
        label = { Text(label) },
        singleLine = true,
        textStyle = if (isNumeric(keyboard)) numberStyle() else androidx.compose.material3.LocalTextStyle.current,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        supportingText = hint?.let { { Text(it) } },
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
fun FormScreen(
    vm: AppViewModel,
    id: String?,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    presetSector: Int? = null
) {
    val subs by vm.subscribers.collectAsStateWithLifecycle()
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val sectors by vm.sectors.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val existing = id?.let { key -> subs.firstOrNull { it.id == key } }
    val isNew = existing == null

    var name by remember { mutableStateOf(existing?.info?.name.orEmpty()) }
    var phone by remember { mutableStateOf(existing?.info?.phone.orEmpty()) }
    var username by remember { mutableStateOf(existing?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var profile by remember { mutableStateOf(existing?.profile ?: profiles.firstOrNull()?.name.orEmpty()) }
    var sector by remember { mutableStateOf((existing?.info?.sector ?: presetSector)?.toString().orEmpty()) }
    var dish by remember { mutableStateOf(existing?.info?.dishIp.orEmpty()) }
    var dishMac by remember { mutableStateOf(existing?.info?.dishMac.orEmpty()) }
    var day by remember { mutableStateOf(existing?.info?.day?.toString().orEmpty()) }
    var fee by remember { mutableStateOf(existing?.info?.fee?.let { CommentCodec.fmtFee(it) }.orEmpty()) }
    var discount by remember { mutableStateOf(existing?.info?.discount?.let { CommentCodec.fmtFee(it) }.orEmpty()) }
    var paid by remember { mutableStateOf(true) }
    var enabled by remember { mutableStateOf(existing?.disabled?.not() ?: true) }
    var error by remember { mutableStateOf<String?>(null) }

    // The profiles can still be loading when the form opens; pick the first one once they arrive.
    if (profile.isBlank() && profiles.isNotEmpty()) profile = profiles.first().name

    Column(Modifier.fillMaxSize()) {
        Bar(title = if (isNew) "Add subscriber" else "Edit subscriber", onBack = onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SectionCard("Subscriber") {
                Field(name, { name = it }, "Full name")
                Field(phone, { phone = it }, "Phone number", KeyboardType.Phone)
            }
            SectionCard("Internet account (PPP secret)") {
                Field(username, { username = it }, "Username", hint = "The PPPoE login of this subscriber.")
                Field(
                    password, { password = it },
                    if (isNew) "Password" else "New password (leave empty to keep)"
                )
                PickerField(
                    label = "Speed (PPP profile)",
                    value = profile,
                    options = profiles,
                    optionLabel = { p -> if (p.rateLimit.isBlank()) p.name else "${p.name}  (${p.rateLimit})" },
                    onPick = { profile = it.name }
                )
            }
            SectionCard("Sector and dish") {
                if (sectors.isEmpty()) {
                    Field(sector, { sector = it }, "Sector number", KeyboardType.Number, "Add sectors in the Sectors tab to pick them from a list.")
                } else {
                    val chosen = sectors.firstOrNull { it.num.toString() == sector.trim() }
                    PickerField(
                        label = "Connected to sector",
                        value = chosen?.let { sectorTitle(it.num, it.name) }
                            ?: sector.trim().let { if (it.isEmpty()) "" else tr("Sector %s (not defined)", it) },
                        options = sectors,
                        optionLabel = { sc ->
                            val used = subs.count { it.info.sector == sc.num && it.id != existing?.id }
                            val full = if (used >= sc.max) " · " + tr("full") else ""
                            sectorTitle(sc.num, sc.name) + "  ($used/${sc.max}$full)"
                        },
                        onPick = { sector = it.num.toString() }
                    )
                }
                Field(dish, { dish = it }, "Receiver dish IP", KeyboardType.Uri, "The router pings this address.")
                Field(dishMac, { dishMac = it }, "Receiver dish MAC", KeyboardType.Ascii, "Used to find the dish on the sector radio, even when it shows no address.")
            }
            SectionCard("Billing") {
                Field(day, { day = it }, "Payment day of the month (1 to 28)", KeyboardType.Number)
                val pPrice = profiles.firstOrNull { it.name == profile }?.price
                if (pPrice != null) {
                    Text(tr("Monthly fee: $%s (from the package %s)", CommentCodec.fmtFee(pPrice), profile), color = Ui.Muted, fontSize = 13.sp)
                } else {
                    Field(fee, { fee = it }, "Monthly fee (USD)", KeyboardType.Decimal, "Set a price on the package in Speeds to apply it to everyone.")
                }
                Field(discount, { discount = it }, "Discount (USD per month, fixed amount)", KeyboardType.Decimal, "Taken off the monthly fee for this subscriber. Leave empty for none.")
                if (isNew) {
                    Text("Current month")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = paid, onClick = { paid = true })
                        Text("Paid")
                        RadioButton(selected = !paid, onClick = { paid = false }, modifier = Modifier.padding(start = 12.dp))
                        Text("Unpaid")
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Account enabled", Modifier.weight(1f), fontSize = 15.sp)
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
            }
            CommentPreview(
                CommentCodec.encode(SubForm(name, phone, username, password, profile, sector, dish, day, fee, paid, enabled, dishMac, discount).toInfo(existing?.info))
            )
            error?.let { Text(it, color = Ui.Bad) }
            Button(
                enabled = !loading,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    error = when {
                        username.isBlank() -> tr("Enter a username.")
                        isNew && password.isBlank() -> tr("Enter a password.")
                        profile.isBlank() -> tr("Choose a speed profile.")
                        else -> null
                    }
                    if (error == null) {
                        val form = SubForm(
                            name, phone, username, password, profile,
                            sector, dish, day, if (profiles.firstOrNull { it.name == profile }?.price != null) "" else fee, paid, enabled, dishMac, discount
                        )
                        if (existing == null) vm.addSubscriber(form, onSaved)
                        else vm.updateSubscriber(existing, form, onSaved)
                    }
                }
            ) { Text(if (loading) "Saving..." else "Save to router") }
        }
    }
}

/** Dark box that shows exactly what will be written into the router comment. */
@Composable
internal fun CommentPreview(text: String) {
    androidx.compose.material3.Surface(
        color = androidx.compose.ui.graphics.Color(0xFF0F1B2D),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Will be saved in the router comment", color = androidx.compose.ui.graphics.Color(0xFF9FB3C8), fontSize = 11.sp)
            Text(
                text.ifBlank { "-" },
                color = androidx.compose.ui.graphics.Color.White,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                fontSize = 12.sp
            )
        }
    }
}
