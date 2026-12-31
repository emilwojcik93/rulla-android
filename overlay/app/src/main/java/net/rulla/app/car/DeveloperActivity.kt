// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import io.github.aedev.flow.R
import io.github.aedev.flow.ui.components.settings.SettingsPage
import io.github.aedev.flow.ui.components.shared.FlowAlertDialog
import io.github.aedev.flow.ui.components.shared.FlowNavRow
import io.github.aedev.flow.ui.components.shared.FlowSwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.rulla.app.ui.rullaContent

/** The screen "For developers": the log server, "Detailed log" and "Copy log". */
class DeveloperActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.rulla_developer)
        rullaContent { DeveloperScreen(onBack = ::finish) }
    }
}

private enum class Ask { ADDRESS, TOKEN }

@Composable
private fun DeveloperScreen(onBack: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val settings = remember { CarSettings(context) }
    val scope = rememberCoroutineScope()
    var changes by remember { mutableIntStateOf(0) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    var answer by remember { mutableStateOf("") }
    val state by produceState<String?>(null) {
        while (true) {
            value = RemoteLog.state(context)
            delay(1000)
        }
    }

    // read here, after `changes`: a row draws again only when the value that it got has changed
    @Suppress("UNUSED_VARIABLE") val read = changes
    val server = settings.remoteLogServer()
    val hasToken = LogToken.get(context).isNotEmpty()
    val on = settings.remoteLog()
    val detail = settings.logDetail()

    fun edit(
        key: String,
        value: Any,
    ) {
        val editor = settings.preferences().edit()
        if (value is Boolean) editor.putBoolean(key, value) else editor.putString(key, value.toString())
        editor.apply()
        changes++
    }

    val testing = stringResource(R.string.rulla_log_testing)
    val copied = stringResource(R.string.rulla_log_copied)
    SettingsPage(title = stringResource(R.string.rulla_developer), onBack = onBack) {
        group("server") {
            row("on") { shape ->
                FlowSwitchRow(
                    title = stringResource(R.string.rulla_log_server),
                    supportingText = state ?: stringResource(R.string.rulla_log_server_note),
                    checked = on,
                    onCheckedChange = { edit("remoteLog", it) },
                    leadingIcon = Icons.Outlined.CloudUpload,
                    shape = shape,
                )
            }
            row("address") { shape ->
                FlowNavRow(
                    title = stringResource(R.string.rulla_log_address),
                    supportingText = server.ifEmpty { stringResource(R.string.rulla_log_address_none) },
                    leadingIcon = Icons.Outlined.Dns,
                    shape = shape,
                    onClick = { ask = Ask.ADDRESS },
                )
            }
            row("token") { shape ->
                FlowNavRow(
                    title = stringResource(R.string.rulla_log_token),
                    supportingText =
                        stringResource(
                            if (!hasToken) R.string.rulla_log_token_none else R.string.rulla_log_token_set,
                        ),
                    leadingIcon = Icons.Outlined.Key,
                    shape = shape,
                    onClick = { ask = Ask.TOKEN },
                )
            }
            row("test") { shape ->
                FlowNavRow(
                    title = stringResource(R.string.rulla_log_test),
                    supportingText = answer.ifEmpty { null },
                    leadingIcon = Icons.Outlined.NetworkCheck,
                    shape = shape,
                    showChevron = false,
                    onClick = {
                        answer = testing
                        scope.launch { answer = withContext(Dispatchers.IO) { RemoteLog.check(context) } }
                    },
                )
            }
        }
        group("log") {
            row("detail") { shape ->
                FlowSwitchRow(
                    title = stringResource(R.string.rulla_log_detail),
                    supportingText = stringResource(R.string.rulla_log_detail_note),
                    checked = detail,
                    onCheckedChange = { edit("logDetail", it) },
                    leadingIcon = Icons.AutoMirrored.Outlined.Article,
                    shape = shape,
                )
            }
            row("copy") { shape ->
                FlowNavRow(
                    title = stringResource(R.string.rulla_log_copy),
                    leadingIcon = Icons.Outlined.ContentCopy,
                    shape = shape,
                    showChevron = false,
                    onClick = {
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("Rulla", Journal.text()))
                        Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }
    }

    ask?.let { what ->
        val secret = what == Ask.TOKEN
        // the token is never put back into the field
        var text by remember(what) { mutableStateOf(if (secret) "" else settings.remoteLogServer()) }
        FlowAlertDialog(
            onDismissRequest = { ask = null },
            title = { Text(stringResource(if (secret) R.string.rulla_log_token else R.string.rulla_log_address)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (secret) {
                            LogToken.set(context, text.trim())
                            RemoteLog.tokenChanged()
                            changes++
                        } else {
                            settings.remoteLogServer(text) {
                                LogToken.set(context, "")
                                RemoteLog.tokenChanged()
                            }
                            changes++
                        }
                        answer = ""
                        ask = null
                    },
                ) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { ask = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}
