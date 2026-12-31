// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.ui

import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import io.github.aedev.flow.data.local.AppFontPreferences
import io.github.aedev.flow.data.local.LocalDataManager
import io.github.aedev.flow.ui.startup.FlowTheme
import io.github.aedev.flow.ui.startup.themeSettings

/** The theme that the person chose in Flow. Nothing is drawn until it is read, as Flow does it. */
@Composable
fun RullaTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    val theme = remember { LocalDataManager(context).themeSettings(AppFontPreferences(context)) }
    val settings = theme.collectAsState(initial = null).value ?: return
    FlowTheme(settings) { content() }
}

/** A screen of ours, drawn to the edges, with icons of the system bars that fit the theme. */
fun ComponentActivity.rullaContent(content: @Composable () -> Unit) {
    enableEdgeToEdge()
    setContent {
        RullaTheme {
            val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
            SideEffect { barIcons(light) }
            // The top bar and the pages of Flow leave the system bars to the screen around them.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .safeDrawingPadding(),
            ) { content() }
        }
    }
}

private fun Activity.barIcons(dark: Boolean) {
    WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = dark
        isAppearanceLightNavigationBars = dark
    }
}
