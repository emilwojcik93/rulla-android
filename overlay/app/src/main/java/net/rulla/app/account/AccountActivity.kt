// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.account

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.aedev.flow.R
import io.github.aedev.flow.data.account.HomeSource
import io.github.aedev.flow.data.local.PlayerPreferences
import io.github.aedev.flow.ui.components.settings.SettingsPage
import io.github.aedev.flow.ui.components.shared.FlowAlertDialog
import io.github.aedev.flow.ui.components.shared.FlowNavRow
import io.github.aedev.flow.ui.components.shared.FlowSelectionRow
import kotlinx.coroutines.launch
import net.rulla.app.ui.rullaContent

/** The screen "YouTube account". There is no field for a password and no web page inside the app. */
class AccountActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.rulla_account_title)
        val account = FlowAccount.get(this)
        rullaContent { AccountScreen(account, ::finish) }
    }
}

@Composable
private fun AccountScreen(
    account: FlowAccount,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val key by account.key.collectAsState()
    val signIn by account.signIn.collectAsState()
    var notTakenBack by rememberSaveable { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var name by remember(key) { mutableStateOf<String?>(null) }
    LaunchedEffect(key) {
        if (key != null) name = account.attempt(R.string.rulla_account_no_name) { profile()?.name }
    }
    val synced by SubscriptionSync.state.collectAsState()
    val preferences = remember { PlayerPreferences(context.applicationContext) }
    val home by preferences.homeSource.collectAsState(initial = HomeSource.ACCOUNT)
    var choosingHome by rememberSaveable { mutableStateOf(false) }
    // reads the state of the last time, and loads if that is old
    LaunchedEffect(key) { SubscriptionSync.start(context) }
    if (choosingHome) {
        FlowAlertDialog(
            onDismissRequest = { choosingHome = false },
            title = { Text(stringResource(R.string.rulla_account_home_row)) },
            text = {
                Column {
                    HomeSource.entries.forEach { source ->
                        FlowSelectionRow(
                            title = stringResource(homeName(source)),
                            selected = source == home,
                            onClick = {
                                choosingHome = false
                                scope.launch { preferences.setHomeSource(source) }
                            },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choosingHome = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }

    SettingsPage(title = stringResource(R.string.rulla_account_title), onBack = onBack) {
        if (key != null) {
            group("signedIn") {
                row("who") { shape ->
                    FlowNavRow(
                        title = name ?: stringResource(R.string.rulla_account_signed_in),
                        supportingText = name?.let { stringResource(R.string.rulla_account_signed_in) },
                        leadingIcon = Icons.Outlined.AccountCircle,
                        shape = shape,
                        showChevron = false,
                        onClick = {},
                    )
                }
                row("subscriptions") { shape ->
                    FlowNavRow(
                        title = stringResource(R.string.rulla_subscriptions_row),
                        supportingText = SubscriptionSync.text(context, synced),
                        leadingIcon = Icons.Outlined.Subscriptions,
                        shape = shape,
                        showChevron = false,
                        onClick = { SubscriptionSync.now(context) },
                    )
                }
                row("home") { shape ->
                    FlowNavRow(
                        title = stringResource(R.string.rulla_account_home_row),
                        supportingText = stringResource(homeName(home)),
                        leadingIcon = Icons.Outlined.Home,
                        shape = shape,
                        onClick = { choosingHome = true },
                    )
                }
                row("out") { shape ->
                    FlowNavRow(
                        title = stringResource(R.string.rulla_account_sign_out),
                        leadingIcon = Icons.AutoMirrored.Outlined.Logout,
                        shape = shape,
                        showChevron = false,
                        destructive = true,
                        enabled = !leaving,
                        onClick = {
                            leaving = true
                            scope.launch {
                                notTakenBack = !account.signOut()
                                leaving = false
                            }
                        },
                    )
                }
            }
            return@SettingsPage
        }
        if (notTakenBack) {
            group("notTakenBack") {
                row("open") { shape ->
                    FlowNavRow(
                        title = stringResource(R.string.rulla_account_open_google),
                        supportingText = stringResource(R.string.rulla_account_not_taken_back),
                        leadingIcon = Icons.Outlined.ErrorOutline,
                        shape = shape,
                        destructive = true,
                        onClick = { browse(context, "https://myaccount.google.com/connections") },
                    )
                }
            }
        }
        item("warning") { Note(stringResource(R.string.rulla_account_warning)) }
        item("signIn") { SignInCard(account, signIn) { notTakenBack = false } }
    }
}

private fun homeName(source: HomeSource) =
    if (source == HomeSource.ACCOUNT) R.string.rulla_home_account else R.string.rulla_home_app

/** On the empty page of the subscriptions of Flow, for the patch there: only with an account. */
@Composable
fun SubscriptionsFetch() {
    val context = LocalContext.current
    val key by FlowAccount.get(context).key.collectAsState()
    if (key == null) return
    val synced by SubscriptionSync.state.collectAsState()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Button(enabled = synced?.loading != true, onClick = { SubscriptionSync.now(context) }) {
            Text(stringResource(R.string.rulla_subscriptions_fetch))
        }
        if (synced != null) Text(SubscriptionSync.text(context, synced), style = MaterialTheme.typography.bodySmall)
    }
}

/** A rounded card as the groups of the settings are. */
@Composable
private fun Note(text: String) {
    Surface(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(Icons.Outlined.Info, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun SignInCard(
    account: FlowAccount,
    state: SignIn,
    onBegin: () -> Unit,
) {
    val context = LocalContext.current
    Surface(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (state) {
                is SignIn.Waiting -> {
                    Text(stringResource(R.string.rulla_account_code_is))
                    SelectionContainer {
                        Text(state.userCode, style = MaterialTheme.typography.displayMedium, fontFamily = FontFamily.Monospace)
                    }
                    Text(
                        state.url,
                        Modifier.clickable { browse(context, state.url) },
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            context.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText("code", state.userCode))
                            browse(context, state.url)
                        },
                    ) { Text(stringResource(R.string.rulla_account_copy_open)) }
                    CircularProgressIndicator()
                    Text(stringResource(R.string.rulla_account_waiting), textAlign = TextAlign.Center)
                    TextButton(onClick = account::cancel) { Text(stringResource(R.string.rulla_account_cancel)) }
                }
                SignIn.Asking -> CircularProgressIndicator()
                else -> {
                    if (state is SignIn.Failed) Text(stringResource(state.message), color = MaterialTheme.colorScheme.error)
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            onBegin()
                            account.begin()
                        },
                    ) { Text(stringResource(R.string.rulla_account_sign_in)) }
                }
            }
        }
    }
}

/** In the browser of the phone, never inside the app. Only addresses of the web. */
private fun browse(context: Context, address: String) {
    val uri = Uri.parse(address)
    if (uri.scheme != "https" && uri.scheme != "http") return
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (e: ActivityNotFoundException) {
        // the address stays on the screen, the person can type it on another device
    }
}

/** The way from the settings of the app to this screen. It never shows the name of the account. */
@Composable
fun AccountEntry(shape: Shape) {
    val context = LocalContext.current
    val key by FlowAccount.get(context).key.collectAsState()
    FlowNavRow(
        title = stringResource(R.string.rulla_account_title),
        supportingText = stringResource(if (key == null) R.string.rulla_short_signed_out else R.string.rulla_short_signed_in),
        leadingIcon = Icons.Outlined.AccountCircle,
        shape = shape,
        onClick = { context.startActivity(Intent(context, AccountActivity::class.java)) },
    )
}
