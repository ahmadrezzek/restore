package com.ispmanager.app.ui

import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ispmanager.app.data.AdminNumber
import com.ispmanager.app.data.HOTSPOT_SKINS
import com.ispmanager.app.data.HotspotSkin
import com.ispmanager.app.data.HotspotTemplateData
import com.ispmanager.app.data.PosEntry
import com.ispmanager.app.data.buildLoginPage
import com.ispmanager.app.data.tr

/**
 * One tab of the Hotspot screen: pick a visual skin, fill in the account's
 * network name/welcome/points-of-sale/admin numbers, preview the login page,
 * and push the three pages to the active router's hotspot.
 */
@Composable
fun HotspotPagesScreen(vm: AppViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var saved by remember(vm) { mutableStateOf(vm.loadHotspotTemplate()) }
    val pushing by vm.hotspotPushInProgress.collectAsStateWithLifecycle()

    var draft by remember(vm) { mutableStateOf(saved) }
    var restore by remember { mutableStateOf(false) }
    var showPreview by remember { mutableStateOf(false) }
    var confirmPush by remember { mutableStateOf(false) }
    var addingPos by remember { mutableStateOf(false) }
    var editingPosAt by remember { mutableStateOf(-1) }
    var addingAdmin by remember { mutableStateOf(false) }
    var editingAdminAt by remember { mutableStateOf(-1) }

    val selectedSkin = HOTSPOT_SKINS.firstOrNull { it.id == draft.skinId } ?: HOTSPOT_SKINS.first()

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            SectionCard(tr("Visual style")) {
                SkinGrid(selectedId = draft.skinId, onSelect = { draft = draft.copy(skinId = it) })
            }
        }
        item {
            SectionCard(tr("Network")) {
                OutlinedTextField(
                    draft.networkName, { draft = draft.copy(networkName = it) },
                    label = { Text(tr("Network name")) }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    draft.welcome, { draft = draft.copy(welcome = it) },
                    label = { Text(tr("Welcome message")) }, modifier = Modifier.fillMaxWidth()
                )
            }
        }
        item {
            SectionCard(tr("Points of sale")) {
                Button(onClick = { addingPos = true }, modifier = Modifier.fillMaxWidth()) { Text(tr("Add a point of sale")) }
            }
        }
        itemsIndexed(draft.pos) { index, p ->
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(p.name, fontWeight = FontWeight.Bold)
                        if (p.note.isNotBlank()) Text(p.note, color = Ui.Muted, fontSize = 12.sp)
                    }
                    TextButton(onClick = { editingPosAt = index }) { Text(tr("Edit")) }
                    TextButton(onClick = { draft = draft.copy(pos = draft.pos.filterIndexed { i, _ -> i != index }) }) {
                        Text(tr("Remove"), color = Ui.Bad)
                    }
                }
            }
        }
        item {
            SectionCard(tr("Admin and maintenance numbers")) {
                Button(onClick = { addingAdmin = true }, modifier = Modifier.fillMaxWidth()) { Text(tr("Add a number")) }
            }
        }
        itemsIndexed(draft.adminNumbers) { index, a ->
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        if (a.label.isNotBlank()) Text(a.label, fontWeight = FontWeight.Bold)
                        Text(a.number, color = Ui.Muted, fontSize = 13.sp)
                    }
                    TextButton(onClick = { editingAdminAt = index }) { Text(tr("Edit")) }
                    TextButton(onClick = { draft = draft.copy(adminNumbers = draft.adminNumbers.filterIndexed { i, _ -> i != index }) }) {
                        Text(tr("Remove"), color = Ui.Bad)
                    }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { showPreview = true }, modifier = Modifier.fillMaxWidth()) { Text(tr("Preview")) }
                OutlinedButton(
                    onClick = {
                        vm.message.value = if (vm.saveHotspotTemplateLocally(draft)) {
                            saved = draft
                            tr("Saved")
                        } else tr("Sign in to save hotspot templates.")
                    },
                    enabled = draft != saved && !pushing,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(tr("Save")) }
                OutlinedButton(
                    onClick = {
                        val pages = com.ispmanager.app.data.buildHotspotPages(selectedSkin, draft)
                        shareHotspotPages(context, pages, tr("Export hotspot pages"))
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(tr("Export hotspot pages")) }
                Button(onClick = { confirmPush = true }, enabled = !pushing, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Push to router"))
                }
                OutlinedButton(onClick = { restore = true }, enabled = !pushing, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Restore hotspot backup"))
                }
            }
        }
    }

    if (showPreview) {
        PreviewDialog(selectedSkin, draft, onDismiss = { showPreview = false })
    }

    if (restore) {
        var backupId by remember { mutableStateOf("") }
        val validId = runCatching { java.util.UUID.fromString(backupId.trim()).toString() }
            .getOrNull()?.equals(backupId.trim(), ignoreCase = true) == true
        AlertDialog(
            onDismissRequest = { restore = false },
            title = { Text(tr("Restore hotspot backup")) },
            text = {
                Column {
                    Text(tr("Restore the saved files on the active router. The current files will be backed up first."))
                    OutlinedTextField(backupId, { backupId = it }, label = { Text(tr("Backup ID")) }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(enabled = validId, onClick = {
                    restore = false
                    vm.restoreHotspotPages(backupId.trim()) { result ->
                        vm.message.value = result.fold(
                            onSuccess = { if (it == null) tr("Hotspot backup restored") else tr("Hotspot backup restored. Previous pages backup ID: %s", it) },
                            onFailure = { it.message ?: tr("Could not restore the hotspot backup") }
                        )
                    }
                }) { Text(tr("Restore")) }
            },
            dismissButton = { TextButton(onClick = { restore = false }) { Text(tr("Cancel")) } }
        )
    }

    if (confirmPush) {
        ConfirmDialog(
            title = tr("Push the hotspot pages?"),
            text = tr("The pages already on the router will be kept as a backup, not deleted, in case you need to go back."),
            confirm = tr("Push"),
            onConfirm = {
                confirmPush = false
                vm.pushHotspotTemplate(draft) { result ->
                    vm.message.value = result.fold(
                        onSuccess = { backupId ->
                            saved = vm.loadHotspotTemplate()
                            if (backupId == null) tr("Hotspot pages pushed to the router")
                            else tr("Hotspot pages published. Router backup ID: %s", backupId)
                        },
                        onFailure = { it.message ?: tr("Could not push the hotspot pages") }
                    )
                }
            },
            onDismiss = { confirmPush = false }
        )
    }

    if (addingPos || editingPosAt >= 0) {
        val existing = if (editingPosAt >= 0) draft.pos.getOrNull(editingPosAt) else null
        PosDialog(
            initial = existing,
            onSave = { p ->
                draft = if (editingPosAt >= 0) {
                    draft.copy(pos = draft.pos.mapIndexed { i, old -> if (i == editingPosAt) p else old })
                } else {
                    draft.copy(pos = draft.pos + p)
                }
                addingPos = false; editingPosAt = -1
            },
            onDismiss = { addingPos = false; editingPosAt = -1 }
        )
    }

    if (addingAdmin || editingAdminAt >= 0) {
        val existing = if (editingAdminAt >= 0) draft.adminNumbers.getOrNull(editingAdminAt) else null
        AdminDialog(
            initial = existing,
            onSave = { a ->
                draft = if (editingAdminAt >= 0) {
                    draft.copy(adminNumbers = draft.adminNumbers.mapIndexed { i, old -> if (i == editingAdminAt) a else old })
                } else {
                    draft.copy(adminNumbers = draft.adminNumbers + a)
                }
                addingAdmin = false; editingAdminAt = -1
            },
            onDismiss = { addingAdmin = false; editingAdminAt = -1 }
        )
    }
}

/** A plain (non-lazy) grid of skin swatches: 20 items is small enough that this never needs to be lazy, which also avoids nesting a scrollable grid inside the screen's own LazyColumn. */
@Composable
private fun SkinGrid(selectedId: Int, onSelect: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HOTSPOT_SKINS.chunked(4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { skin ->
                    val selected = skin.id == selectedId
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(android.graphics.Color.parseColor(skin.palette.bg)))
                            .border(
                                if (selected) 2.dp else 1.dp,
                                if (selected) Color(android.graphics.Color.parseColor(skin.palette.accent)) else Ui.Muted,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable { onSelect(skin.id) }
                            .padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(Color(android.graphics.Color.parseColor(skin.palette.accent)))
                        )
                        androidx.compose.material3.Text(
                            skin.name,
                            color = Color(android.graphics.Color.parseColor(skin.palette.text)),
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                    }
                }
                repeat(4 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PreviewDialog(skin: HotspotSkin, data: HotspotTemplateData, onDismiss: () -> Unit) {
    val html = remember(skin, data) { buildLoginPage(skin, data) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(8.dp),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss) { Text(tr("Close")) }
            }
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx -> WebView(ctx).apply { settings.javaScriptEnabled = true } },
                update = { wv -> wv.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null) }
            )
        }
    }
}

@Composable
private fun PosDialog(initial: PosEntry?, onSave: (PosEntry) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var note by remember { mutableStateOf(initial?.note.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) tr("Add a point of sale") else tr("Edit")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(tr("Name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(note, { note = it }, label = { Text(tr("Note")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(PosEntry(name, note)) }, enabled = name.isNotBlank()) { Text(tr("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } }
    )
}

@Composable
private fun AdminDialog(initial: AdminNumber?, onSave: (AdminNumber) -> Unit, onDismiss: () -> Unit) {
    var label by remember { mutableStateOf(initial?.label.orEmpty()) }
    var number by remember { mutableStateOf(initial?.number.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) tr("Add a number") else tr("Edit")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(label, { label = it }, label = { Text(tr("Label")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    number, { number = normalizeDigits(it) }, label = { Text(tr("Number")) }, singleLine = true,
                    textStyle = numberStyle(), modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(AdminNumber(label, number)) }, enabled = number.isNotBlank()) { Text(tr("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } }
    )
}

