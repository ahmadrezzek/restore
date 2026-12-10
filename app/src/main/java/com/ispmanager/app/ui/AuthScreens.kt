package com.ispmanager.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.ispmanager.app.BuildConfig
import com.ispmanager.app.data.LicenceCheck
import com.ispmanager.app.data.tr
import com.ispmanager.app.data.ServerApi
import com.ispmanager.app.data.ServerException
import com.ispmanager.app.data.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

sealed interface GateState {
    data object Checking : GateState
    data object SignedOut : GateState
    data class Pending(val waText: String) : GateState
    data class Blocked(val message: String) : GateState
    data object Granted : GateState
}

/** Shows the app only for a signed-in account with at least one valid licence. */
@Composable
fun AccountGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val session = remember { Session(context) }
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<GateState>(GateState.Checking) }
    var round by remember { mutableIntStateOf(0) }

    LaunchedEffect(round) {
        state = withContext(Dispatchers.IO) { checkAccess(session) }
    }

    when (val s = state) {
        GateState.Checking -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        GateState.SignedOut -> AuthScreen(
            session = session,
            onSignedIn = { state = GateState.Checking; round++ },
            onPending = { state = GateState.Pending(it) },
        )
        is GateState.Pending -> PendingScreen(
            waText = s.waText,
            onBack = { state = GateState.SignedOut },
        )
        is GateState.Blocked -> BlockedScreen(
            message = s.message,
            onRetry = { state = GateState.Checking; round++ },
            onSignOut = {
                scope.launch {
                    withContext(Dispatchers.IO) { signOut(session) }
                    state = GateState.SignedOut
                }
            },
        )
        GateState.Granted -> content()
    }
}

/** Runs on Dispatchers.IO. Online: fresh licence list. Offline: cached list within its grace period. */
private fun checkAccess(session: Session): GateState {
    val token = session.token ?: return GateState.SignedOut
    return try {
        val pem = session.publicKeyPem ?: ServerApi.publicKey().also { session.publicKeyPem = it }
        val list = ServerApi.licenceTokens(token)
        session.licenceTokens = list.toString()
        grant(list, pem)
    } catch (e: ServerException) {
        when (e.code) {
            401 -> { session.clearSession(); GateState.SignedOut }
            0 -> offline(session)
            else -> GateState.Blocked(tr(e.message ?: "Could not reach the server"))
        }
    }
}

private fun offline(session: Session): GateState {
    val message = GateState.Blocked(tr("Connect to the internet to verify your licence."))
    val cached = session.licenceTokens ?: return message
    val pem = session.publicKeyPem ?: return message
    return try { grant(JSONArray(cached), pem) } catch (_: Exception) { message }
}

private fun grant(list: JSONArray, pem: String): GateState =
    if (LicenceCheck.validCount(list, pem) > 0) GateState.Granted
    else GateState.Blocked(tr("No active licence on your account. Contact the owner to activate or renew it."))

private fun signOut(session: Session) {
    val token = session.token
    if (token != null) {
        try { ServerApi.logout(token) } catch (_: Exception) { /* offline: local sign-out still applies */ }
    }
    session.clearSession()
}

private fun activationText(email: String, fullName: String = "", networkName: String = "", phone: String = ""): String =
    buildString {
        append("طلب تفعيل حساب ARAM-TEK\n")
        if (fullName.isNotBlank()) append("الاسم: $fullName\n")
        if (networkName.isNotBlank()) append("اسم الشبكة: $networkName\n")
        append("البريد: $email\n")
        if (phone.isNotBlank()) append("الهاتف: $phone")
    }.trimEnd()

private fun openWhatsApp(context: android.content.Context, text: String) {
    val url = "https://wa.me/${BuildConfig.OWNER_WHATSAPP}?text=" +
        URLEncoder.encode(text, "UTF-8").replace("+", "%20")
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
}

@Composable
private fun AuthScreen(session: Session, onSignedIn: () -> Unit, onPending: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var signup by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var fullName by remember { mutableStateOf("") }
    var networkName by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }

    fun submit() {
        error = null
        if (email.isBlank() || password.isBlank() || (signup && (fullName.isBlank() || networkName.isBlank() || phone.isBlank()))) {
            error = tr("Fill in all fields")
            return
        }
        busy = true
        scope.launch {
            try {
                if (signup) {
                    withContext(Dispatchers.IO) {
                        ServerApi.signup(email.trim(), phone.trim(), fullName.trim(), networkName.trim(), password)
                    }
                    onPending(activationText(email.trim(), fullName.trim(), networkName.trim(), phone.trim()))
                } else {
                    val token = withContext(Dispatchers.IO) {
                        ServerApi.login(email.trim(), password, session.clientId, Build.MODEL ?: "phone")
                    }
                    session.token = token
                    session.licenceTokens = null
                    onSignedIn()
                }
            } catch (e: ServerException) {
                if (!signup && e.code == 403 && e.message?.contains("pending", ignoreCase = true) == true) {
                    onPending(activationText(email.trim()))
                } else {
                    error = tr(e.message ?: "Could not reach the server")
                }
            } finally {
                busy = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("ARAM-TEK", style = MaterialTheme.typography.headlineMedium)
        Text(if (signup) tr("Create account") else tr("Sign in"), style = MaterialTheme.typography.titleMedium)
        if (signup) {
            OutlinedTextField(fullName, { fullName = it }, label = { Text(tr("Full name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(networkName, { networkName = it }, label = { Text(tr("Network name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(phone, { phone = it }, label = { Text(tr("Phone (with country code)")) }, singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
        }
        OutlinedTextField(email, { email = it }, label = { Text(tr("Email")) }, singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(password, { password = it }, label = { Text(tr("Password")) }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(onClick = { submit() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text(if (signup) tr("Create account") else tr("Sign in"))
        }
        TextButton(onClick = { signup = !signup; error = null }) {
            Text(if (signup) tr("Already have an account? Sign in") else tr("No account? Create one"))
        }
        if (busy) CircularProgressIndicator()
    }
}

@Composable
private fun PendingScreen(waText: String, onBack: () -> Unit) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(tr("Your account is waiting for activation"), style = MaterialTheme.typography.titleMedium)
        Text(tr("Send the activation request to the owner on WhatsApp. The account is activated after the owner confirms it, then sign in again."))
        Button(onClick = { openWhatsApp(context, waText) }, modifier = Modifier.fillMaxWidth()) {
            Text(tr("Send activation request on WhatsApp"))
        }
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
            Text(tr("Back to sign in"))
        }
    }
}

@Composable
private fun BlockedScreen(message: String, onRetry: () -> Unit, onSignOut: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(tr("Your licence is not active"), style = MaterialTheme.typography.titleMedium)
        Text(message)
        Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text(tr("Check again")) }
        OutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) { Text(tr("Sign out")) }
    }
}
