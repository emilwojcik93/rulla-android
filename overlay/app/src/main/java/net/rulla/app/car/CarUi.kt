// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.ui.graphics.Shape
import io.github.aedev.flow.ui.components.shared.FlowNavRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.aedev.flow.R
import kotlinx.coroutines.delay

/** In place of the film while the car shows it. */
@Composable
fun CarNotice() {
    KeepThemeColour()
    val there by produceState(Car.takes()) {
        while (true) {
            value = Car.takes()
            delay(300)
        }
    }
    if (there) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.rulla_plays), color = Color.White)
        }
    }
}

/** For "colour of the theme" around the film: the car link has no screen of its own to ask. */
@Composable
internal fun KeepThemeColour() {
    val context = LocalContext.current
    val colour = MaterialTheme.colorScheme.primary.toArgb()
    LaunchedEffect(colour) { CarSettings(context).preferences().edit().putInt("themeColour", colour).apply() }
}

/** The way from the settings of the app to the screen "Car". */
@Composable
fun CarEntry(shape: Shape) {
    val context = LocalContext.current
    KeepThemeColour()
    val live by produceState(LiveStatus.now()) {
        while (true) {
            value = LiveStatus.now()
            delay(500)
        }
    }
    FlowNavRow(
        title = stringResource(R.string.rulla_title),
        supportingText = stringResource(live.short()),
        leadingIcon = Icons.Outlined.DirectionsCar,
        shape = shape,
        onClick = { context.startActivity(Intent(context, CarActivity::class.java)) },
    )
}
