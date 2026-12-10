package com.ispmanager.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ispmanager.app.data.ServerApi
import com.ispmanager.app.data.ServerException
import com.ispmanager.app.data.Session
import com.ispmanager.app.data.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant

/** A router is online when it sent a heartbeat in the last 3 minutes. */
private const val ONLINE_MS = 180_000L

private data class RouterRow(
    val id: Int, val name: String, val serial: String, val tunnelIp: String, val lastSeenMs: Long?, val latencyMs: Int?,
    val cpu: Int?, val memFreeKb: Int?, val memTotalKb: Int?,
)

private fun parseRows(arr: org.json.JSONArray): List<RouterRow> = (0 until arr.length()).map {
    val o: JSONObject = arr.getJSONObject(it)
    RouterRow(
        id = o.getInt("id"),
        name = o.optString("name"),
        serial = o.optString("serial"),
        tunnelIp = o.optString("tunnel_ip"),
        lastSeenMs = o.optString("last_seen").takeIf { s -> s.isNotBlank() && s != "null" }
            ?.let { s -> runCatching { Instant.parse(s).toEpochMilli() }.getOrNull() },
        latencyMs = if (o.isNull("latency_ms")) null else o.optInt("latency_ms"),
        cpu = if (o.isNull("cpu")) null else o.optInt("cpu"),
        memFreeKb = if (o.isNull("mem_free_kb")) null else o.optInt("mem_free_kb"),
        memTotalKb = if (o.isNull("mem_total_kb")) null else o.optInt("mem_total_kb"),
    )
}

/** The account's routers with their online state, from the server. */
@Composable
fun RoutersScreen(onBack: () -> Unit, onAdd: () -> Unit, onScript: (Int) -> Unit) {
    val context = LocalContext.current
    val session = remember { Session(context) }
    var rows by remember { mutableStateOf<List<RouterRow>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(reload) {
        val token = session.token
        if (token == null) { error = tr("Sign in again"); return@LaunchedEffect }
        error = null
        try {
            rows = withContext(Dispatchers.IO) { parseRows(ServerApi.routers(token)) }
        } catch (e: ServerException) {
            error = tr(e.message ?: "Could not reach the server")
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(tr("My routers"), style = MaterialTheme.typography.titleLarge)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val list = rows
        when {
            list == null && error == null -> CircularProgressIndicator()
            list != null && list.isEmpty() -> Text(tr("No routers yet. Add one by its serial."))
            list != null -> list.forEach { RouterCard(it, onScript) }
        }
        Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text(tr("Add router by serial")) }
        OutlinedButton(onClick = { reload++ }, modifier = Modifier.fillMaxWidth()) { Text(tr("Refresh")) }
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text(tr("Back")) }
    }
}

@Composable
private fun RouterCard(r: RouterRow, onScript: (Int) -> Unit) {
    val now = System.currentTimeMillis()
    val online = r.lastSeenMs != null && now - r.lastSeenMs < ONLINE_MS
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text(r.name.ifBlank { r.serial }, fontWeight = FontWeight.Bold)
            Text(if (online) tr("Online") else tr("Offline"), color = if (online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        }
        Text("${tr("Serial")}: ${r.serial}  ·  ${r.tunnelIp}")
        Text(
            if (r.lastSeenMs == null) tr("Not connected yet. Run the setup script on the router.")
            else (r.latencyMs?.let { "${tr("Latency")}: $it ms  ·  " } ?: "") + tr("Last seen") + ": " +
                java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(r.lastSeenMs))
        )
        if (r.cpu != null || (r.memFreeKb != null && r.memTotalKb != null && r.memTotalKb > 0)) {
            val parts = mutableListOf<String>()
            r.cpu?.let { parts += "${tr("CPU")}: $it%" }
            if (r.memFreeKb != null && r.memTotalKb != null && r.memTotalKb > 0) {
                val usedPct = 100 - (r.memFreeKb * 100 / r.memTotalKb)
                parts += "${tr("Memory")}: $usedPct% (${r.memTotalKb / 1024}MB)"
            }
            Text(parts.joinToString("  ·  "), style = MaterialTheme.typography.bodySmall)
        }
        OutlinedButton(onClick = { onScript(r.id) }, modifier = Modifier.fillMaxWidth()) {
            Text(tr("Get a new setup script"))
        }
    }
}
