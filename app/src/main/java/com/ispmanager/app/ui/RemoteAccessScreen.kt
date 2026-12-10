package com.ispmanager.app.ui

import com.ispmanager.app.MainActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ispmanager.app.data.ServerApi
import com.ispmanager.app.data.ServerException
import com.ispmanager.app.data.Session
import com.ispmanager.app.data.tr
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import com.wireguard.config.InetNetwork
import com.wireguard.config.Interface
import com.wireguard.config.Peer
import com.wireguard.crypto.KeyPair
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Connects this phone to the hub, so the app reaches routers from outside the local network. */
private object PhoneTunnel : Tunnel {
    override fun getName(): String = "aramtek"
    override fun onStateChange(newState: Tunnel.State) { /* state is read on demand */ }
}

/** Builds the WireGuard config from the server's registration answer. Split tunnel: only the tunnel network. */
private fun buildConfig(privateKey: String, info: JSONObject): Config {
    val iface = Interface.Builder()
        .parsePrivateKey(privateKey)
        .addAddress(InetNetwork.parse("${info.getString("tunnel_ip")}/32"))
        .build()
    val peer = Peer.Builder()
        .parsePublicKey(info.getString("server_public_key"))
        .parseEndpoint("${info.getString("endpoint")}:${info.getInt("endpoint_port")}")
        .addAllowedIp(InetNetwork.parse(info.getString("allowed_ips")))
        .setPersistentKeepalive(25)
        .build()
    return Config.Builder().setInterface(iface).addPeer(peer).build()
}

@Composable
fun RemoteAccessScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val session = remember { Session(context) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var connected by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    val backend = remember { GoBackend(context.applicationContext) }

    fun connect() {
        scope.launch {
            busy = true
            status = null
            try {
                withContext(Dispatchers.IO) {
                    val token = session.token ?: throw ServerException("Sign in again")
                    var priv = session.vpnPrivateKey
                    var info = session.vpnInfo?.let { JSONObject(it) }
                    if (priv == null || info == null) {
                        val kp = KeyPair()
                        priv = kp.privateKey.toBase64()
                        val pub = kp.publicKey.toBase64()
                        info = ServerApi.registerVpn(token, pub)
                        session.vpnPrivateKey = priv
                        session.vpnInfo = info.toString()
                    }
                    backend.setState(PhoneTunnel, Tunnel.State.UP, buildConfig(priv!!, info!!))
                }
                connected = true
            } catch (e: ServerException) {
                status = tr(e.message ?: "Could not reach the server")
            } catch (e: Exception) {
                status = tr("Could not start the connection")
            } finally {
                busy = false
            }
        }
    }

    // A plain startActivityForResult via MainActivity, like file picking: the androidx
    // ActivityResultContracts launcher crashes in this activity (see MainActivity.requestVpnPermission).
    fun start() {
        (context as? MainActivity)?.requestVpnPermission { granted ->
            if (granted) connect() else status = tr("Permission to use the VPN was not granted")
        } ?: connect()
    }

    fun stop() {
        scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) { backend.setState(PhoneTunnel, Tunnel.State.DOWN, null) }
                connected = false
            } catch (e: Exception) {
                status = tr("Could not stop the connection")
            } finally {
                busy = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(tr("Remote access"), style = MaterialTheme.typography.titleLarge)
        Text(tr("Connect this phone to your network from outside. Only traffic to the router network goes through the tunnel; the rest of the internet is unaffected."))
        status?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text(if (connected) tr("Connected") else tr("Not connected"), style = MaterialTheme.typography.titleMedium)
        if (busy) CircularProgressIndicator()
        if (connected) {
            OutlinedButton(onClick = { stop() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(tr("Disconnect")) }
        } else {
            Button(onClick = { start() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(tr("Connect")) }
        }
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text(tr("Back")) }
    }
}
