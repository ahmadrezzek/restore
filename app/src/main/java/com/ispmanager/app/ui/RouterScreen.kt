package com.ispmanager.app.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ispmanager.app.data.RouterConn
import java.util.UUID

@Composable
fun RouterScreen(vm: AppViewModel, onConnected: () -> Unit, onBack: (() -> Unit)? = null) {
    val conns by vm.connections.collectAsStateWithLifecycle()
    val activeId by vm.activeId.collectAsStateWithLifecycle()
    // null = showing the list, otherwise the draft being edited
    var draft by remember { mutableStateOf<RouterConn?>(if (conns.isEmpty()) newDraft() else null) }

    Column(Modifier.fillMaxSize()) {
        Bar(
            title = if (draft == null) "Routers" else "Connection settings",
            onBack = if (draft != null && conns.isNotEmpty()) ({ draft = null }) else onBack
        )
        val d = draft
        if (d == null) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                conns.forEach { c ->
                    Surface(
                        color = Ui.Card,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, if (c.id == activeId) Ui.Primary else Ui.Line, RoundedCornerShape(14.dp))
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(
                                Modifier.weight(1f).clickable {
                                    vm.setActive(c.id)
                                    onConnected()
                                }
                            ) {
                                Text(c.name.ifBlank { c.host }, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                                Text("${c.host}:${c.port} · ${c.username}", color = Ui.Muted, fontSize = 12.sp)
                                if (c.id == activeId) Text("In use", color = Ui.Primary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            TextButton(onClick = { draft = c }) { Text("Edit") }
                        }
                    }
                }
                Button(onClick = { draft = newDraft() }, modifier = Modifier.fillMaxWidth()) { Text("Add router") }
            }
        } else {
            DraftForm(
                initial = d,
                vm = vm,
                canCancel = conns.isNotEmpty(),
                onCancel = { draft = null },
                onSaved = {
                    draft = null
                    onConnected()
                },
                onDeleted = { draft = null }
            )
        }
    }
}

private fun newDraft() = RouterConn(
    id = UUID.randomUUID().toString(),
    name = "",
    host = "",
    port = 8443,
    username = "",
    password = "",
    useHttps = true,
    certFingerprint = null
)

@Composable
private fun DraftForm(
    initial: RouterConn,
    vm: AppViewModel,
    canCancel: Boolean,
    onCancel: () -> Unit,
    onSaved: () -> Unit,
    onDeleted: () -> Unit
) {
    var name by remember { mutableStateOf(initial.name) }
    var host by remember { mutableStateOf(initial.host) }
    var port by remember { mutableStateOf(initial.port.toString()) }
    var user by remember { mutableStateOf(initial.username) }
    var pass by remember { mutableStateOf(initial.password) }
    var https by remember { mutableStateOf(initial.useHttps) }
    var fingerprint by remember { mutableStateOf(initial.certFingerprint) }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val exists = vm.connections.value.any { it.id == initial.id }

    fun build() = RouterConn(
        id = initial.id,
        name = name.trim(),
        host = host.trim(),
        port = port.trim().toIntOrNull() ?: if (https) 8443 else 80,
        username = user.trim(),
        password = pass,
        useHttps = https,
        certFingerprint = if (https) fingerprint else null
    )

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SectionCard {
            OutlinedTextField(name, { name = it }, label = { Text("Name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                host, { host = normalizeDigits(it) },
                label = { Text("Router address (IP or name)") },
                singleLine = true,
                textStyle = numberStyle(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                port, { port = normalizeDigits(it) },
                textStyle = numberStyle(),
                label = { Text("Port") },
                supportingText = { Text("The www-ssl port set on the router, for example 8443.") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(user, { user = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                pass, { pass = it },
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Use HTTPS (recommended)", fontSize = 15.sp)
                    if (!https) Text("Without HTTPS the password travels unencrypted.", color = Ui.Bad, fontSize = 12.sp)
                }
                Switch(checked = https, onCheckedChange = { https = it; if (it && port == "80") port = "8443" })
            }
        }

        result?.let { (ok, text) ->
            Surface(color = if (ok) Ui.GoodBg else Ui.BadBg, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(if (ok) "Connected" else "Failed", fontWeight = FontWeight.Bold, color = if (ok) Ui.Good else Ui.Bad)
                    Text(text, fontSize = 13.sp)
                    if (ok && https && fingerprint != null) {
                        Text("Certificate SHA-256 saved:", color = Ui.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
                        Text(fingerprint.orEmpty(), fontSize = 10.sp)
                    }
                }
            }
        }

        OutlinedButton(
            enabled = !testing && host.isNotBlank() && user.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                testing = true
                result = null
                vm.testConnection(build()) { ok, text, fp ->
                    testing = false
                    result = ok to text
                    if (ok) fingerprint = fp
                }
            }
        ) { Text(if (testing) "Testing..." else "Test connection") }

        Button(
            enabled = host.isNotBlank() && user.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                vm.saveConnection(build())
                onSaved()
            }
        ) { Text("Save") }

        if (canCancel) TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
        if (exists) {
            TextButton(
                onClick = { vm.deleteConnection(initial.id); onDeleted() },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Delete this router", color = Ui.Bad) }
        }
    }
}
