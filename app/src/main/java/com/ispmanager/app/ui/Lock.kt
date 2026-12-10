package com.ispmanager.app.ui

import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.ispmanager.app.data.tr

private fun Context.findActivity(): FragmentActivity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is FragmentActivity) return c
        c = c.baseContext
    }
    return null
}

/** Full-screen lock: asks for fingerprint, face or the phone PIN before showing anything. */
@Composable
fun LockScreen(onUnlocked: () -> Unit) {
    val context = LocalContext.current
    val activity = context.findActivity()

    fun prompt() {
        val a = activity ?: return onUnlocked()
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(tr("Unlock ISP Manager"))
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onUnlocked()
        }
        BiometricPrompt(a, ContextCompat.getMainExecutor(context), callback).authenticate(info)
    }

    LaunchedEffect(Unit) { prompt() }

    Column(
        Modifier.fillMaxSize().background(Ui.Page).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Filled.Lock, contentDescription = null, tint = Ui.Primary, modifier = Modifier.padding(bottom = 16.dp))
        Text("ISP Manager", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("Locked", color = Ui.Muted, modifier = Modifier.padding(top = 4.dp, bottom = 20.dp))
        Button(onClick = { prompt() }) { Text("Unlock") }
    }
}
