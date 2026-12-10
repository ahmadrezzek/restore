package com.ispmanager.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import com.ispmanager.app.ui.AccountGate
import com.ispmanager.app.ui.AppRoot
import java.io.File

class MainActivity : FragmentActivity() {
    companion object {
        const val PICK_FILE = 4711
        const val VPN_PERMISSION = 4712
        /** Called with the chosen file, or null when the person backed out. */
        var onPicked: ((android.net.Uri?) -> Unit)? = null
        /** Called with whether VPN permission was granted. */
        var onVpnPermission: ((Boolean) -> Unit)? = null
    }

    /** Opens the system file picker for [mime] and calls [done] with the chosen file, or null. */
    fun pickFile(mime: String, done: (android.net.Uri?) -> Unit) {
        onPicked = done
        val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(android.content.Intent.CATEGORY_OPENABLE).setType(mime)
        @Suppress("DEPRECATION")
        startActivityForResult(intent, PICK_FILE)
    }

    /**
     * Shows the system VPN confirmation dialog if needed, then calls [done] with whether
     * permission is granted. Uses a plain startActivityForResult, like pickFile: the
     * androidx ActivityResultContracts launcher crashes in this activity
     * ("Can only use lower 16 bits for requestCode").
     */
    fun requestVpnPermission(done: (Boolean) -> Unit) {
        val intent = android.net.VpnService.prepare(this)
        if (intent == null) {
            done(true)
            return
        }
        onVpnPermission = done
        @Suppress("DEPRECATION")
        startActivityForResult(intent, VPN_PERMISSION)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        if (requestCode == PICK_FILE) {
            val cb = onPicked
            onPicked = null
            cb?.invoke(if (resultCode == RESULT_OK) data?.data else null)
            return
        }
        if (requestCode == VPN_PERMISSION) {
            val cb = onVpnPermission
            onVpnPermission = null
            cb?.invoke(resultCode == RESULT_OK)
            return
        }
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val crashFile = File(filesDir, "last-crash.txt")
        val previous = try { if (crashFile.exists()) crashFile.readText() else null } catch (e: Exception) { null }
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val version = packageManager.getPackageInfo(packageName, 0).versionName
                crashFile.writeText("Version $version\n" + e.stackTraceToString().take(3500))
            } catch (_: Exception) {
            }
            old?.uncaughtException(t, e)
        }
        enableEdgeToEdge()
        setContent {
            var shown by remember { mutableStateOf(previous) }
            AccountGate { AppRoot() }
            shown?.let { text ->
                AlertDialog(
                    onDismissRequest = { crashFile.delete(); shown = null },
                    title = { Text("The app closed last time") },
                    text = { Text(text, fontFamily = FontFamily.Monospace, fontSize = 10.sp, modifier = androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())) },
                    confirmButton = {
                        TextButton(onClick = {
                            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("crash", text))
                            crashFile.delete(); shown = null
                        }) { Text("Copy and close") }
                    },
                    dismissButton = { TextButton(onClick = { crashFile.delete(); shown = null }) { Text("Close") } }
                )
            }
        }
    }
}
