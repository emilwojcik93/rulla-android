// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car

import android.app.Activity
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import io.github.aedev.flow.R
import io.github.aedev.flow.ui.components.shared.FlowAlertDialog
import net.rulla.app.ui.RullaTheme

/** "Allow the car?" for the activity that is in front, as a dialog of the app in its theme. */
internal class AllowDialog(private val activity: Activity) {
    private var view: ComposeView? = null

    /** The token of the car that the dialog asks about. */
    private var asked: String? = null

    fun update(server: CarServer?) {
        val question = server?.question()
        if (view != null && question?.get(0) != asked) dismiss()
        if (question == null || view != null || activity !is ComponentActivity) return
        val hash = question[0]
        val name = question[1]
        asked = hash
        // a view without a size: it only holds the window of the dialog
        view = ComposeView(activity).also {
            activity.addContentView(it, ViewGroup.LayoutParams(0, 0))
            it.setContent {
                RullaTheme {
                    FlowAlertDialog(
                        onDismissRequest = {},
                        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
                        icon = { Icon(Icons.Outlined.DirectionsCar, null) },
                        title = { Text(stringResource(R.string.rulla_ask_title)) },
                        text = { Text(stringResource(R.string.rulla_ask_text, name)) },
                        confirmButton = {
                            TextButton(onClick = { decide(hash, true) }) { Text(stringResource(R.string.rulla_allow)) }
                        },
                        dismissButton = {
                            TextButton(onClick = { decide(hash, false) }) { Text(stringResource(R.string.rulla_deny)) }
                        },
                    )
                }
            }
        }
    }

    fun dismiss() {
        view?.let {
            it.disposeComposition()
            (it.parent as? ViewGroup)?.removeView(it)
        }
        view = null
    }

    private fun decide(hash: String, allow: Boolean) {
        dismiss()
        Car.server?.decide(hash, allow)
    }
}
