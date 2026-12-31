// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car

import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.annotation.ArrayRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.FormatColorText
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PhotoSizeSelectLarge
import androidx.compose.material.icons.outlined.Rectangle
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.VerticalAlignBottom
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.aedev.flow.R
import io.github.aedev.flow.ui.components.settings.SettingsGroupScope
import io.github.aedev.flow.ui.components.settings.SettingsPage
import io.github.aedev.flow.ui.components.shared.FlowAlertDialog
import io.github.aedev.flow.ui.components.shared.FlowNavRow
import io.github.aedev.flow.ui.components.shared.FlowSelectionRow
import io.github.aedev.flow.ui.components.shared.FlowSwitchRow
import kotlinx.coroutines.delay
import net.rulla.app.ui.rullaContent

/** The screen "Car": all settings of the car. */
class CarActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle(R.string.rulla_title)
        rullaContent {
            KeepThemeColour()
            CarScreen(onBack = ::finish, onPlayer = ::openPlayer)
        }
    }

    /** Language, track and delay of the subtitles are in the settings of Flow's player. */
    private fun openPlayer() {
        val app = packageManager.getLaunchIntentForPackage(packageName) ?: return
        startActivity(
            app.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("open_video_player", true),
        )
    }
}

/** A choice with radio rows: the title, the names, the chosen one, and what a tap does. */
private class Choice(val heading: Int, val names: List<String>, val chosen: Int, val take: (Int) -> Unit)

private val KBPS = listOf(0, 2000, 3000, 5000, 8000)
private val DELAYS = listOf(-200, -100, -50, 0, 50, 100, 200, 300, 500)
private val SUB_COLOURS = listOf("FFFFFF", "FFFF00", "00FFFF", "00FF00")

@Composable
private fun CarScreen(
    onBack: () -> Unit,
    onPlayer: () -> Unit,
) {
    val context = LocalContext.current
    val settings = remember { CarSettings(context.applicationContext) }
    val p = settings.preferences()
    // counts the changes of the preferences: from this screen, from the notification and from the service
    var changes by remember { mutableIntStateOf(0) }
    DisposableEffect(p) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> changes++ }
        p.registerOnSharedPreferenceChangeListener(listener)
        onDispose { p.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val live by produceState(LiveStatus.now()) {
        while (true) {
            value = LiveStatus.now()
            delay(500)
        }
    }
    var choice by remember { mutableStateOf<Choice?>(null) }
    var passenger by rememberSaveable { mutableStateOf(false) }
    var cars by rememberSaveable { mutableStateOf(false) }
    var log by rememberSaveable { mutableStateOf(false) }

    fun edit(block: SharedPreferences.Editor.() -> Unit) = p.edit().apply(block).apply()

    // read after `changes`, so that a change draws the rows again
    @Suppress("UNUSED_VARIABLE") val read = changes
    val automatic = stringResource(R.string.rulla_automatic)
    val kbpsNames = KBPS.map { if (it == 0) automatic else "${it / 1000} Mbit/s" }
    val delayNames = DELAYS.map { (if (it > 0) "+" else "") + "$it ms" }

    @Composable
    fun <T> options(
        values: List<T>,
        now: T,
        names: List<String>,
        @StringRes title: Int,
        take: (T) -> Unit,
    ) = Choice(title, names, values.indexOf(now).coerceAtLeast(0)) { take(values[it]) }

    @Composable
    fun names(@ArrayRes id: Int) = stringArrayResource(id).toList()

    val quality = options(KBPS, settings.kbps(), kbpsNames, R.string.rulla_quality) { edit { putInt("kbps", it) } }
    val delayChoice = options(DELAYS, settings.delayMs(), delayNames, R.string.rulla_delay) { edit { putInt("delayMs", it) } }
    val source = options(listOf(720, 480, 0), settings.sourceMost(), names(R.array.rulla_source_names), R.string.rulla_source) {
        edit { putInt("sourceMost", it) }
    }
    val around = options(Looks.AROUND.toList(), settings.around(), names(R.array.rulla_around_names), R.string.rulla_around) {
        edit { putString("around", it) }
    }
    val light = options(listOf(20, 40, 60, 80, 100), settings.aroundLight(), names(R.array.rulla_light_names), R.string.rulla_light) {
        edit { putInt("aroundLight", it) }
    }
    val size = options(listOf(0, 1, 2, 3), settings.subSize(), names(R.array.rulla_sub_size_names), R.string.rulla_sub_size) {
        edit { putInt("subSize", it) }
    }
    val colour = options(SUB_COLOURS, settings.subColour(), names(R.array.rulla_sub_colour_names), R.string.rulla_sub_colour) {
        edit { putString("subColour", it) }
    }
    val edge = options(listOf(0, 1, 2), settings.subEdge(), names(R.array.rulla_sub_edge_names), R.string.rulla_sub_edge) {
        edit { putInt("subEdge", it) }
    }
    val back = options(listOf(0, 1, 2), settings.subBack(), names(R.array.rulla_sub_back_names), R.string.rulla_sub_back) {
        edit { putInt("subBack", it) }
    }
    val place = options(listOf("under", "above"), settings.subPlace(), names(R.array.rulla_sub_place_names), R.string.rulla_sub_place) {
        edit { putString("subPlace", it) }
    }
    val small = options(listOf("whole", "fill", "stretch"), settings.fitSmall(), names(R.array.rulla_fit_small_names), R.string.rulla_fit_small) {
        edit { putString("fitSmall", it) }
    }
    val time = options(listOf(3000, 5000, 10000), settings.controlsMs(), names(R.array.rulla_controls_time_names), R.string.rulla_controls_time) {
        edit { putInt("controlsMs", it) }
    }
    val buttons = options(Looks.BUTTONS.toList(), settings.buttons(), names(R.array.rulla_buttons_names), R.string.rulla_buttons) {
        edit { putString("buttons", it) }
    }

    val on = settings.on()
    val driving = settings.driving()
    val background = settings.background()
    val metrics = settings.metrics()

    fun SettingsGroupScope.pick(
        key: String,
        it: Choice,
        icon: ImageVector,
        dot: Color? = null,
    ) = row(key) { shape ->
        FlowNavRow(
            title = stringResource(it.heading),
            supportingText = it.names[it.chosen],
            leadingIcon = icon,
            shape = shape,
            onClick = { choice = it },
            trailingContent =
                dot?.let { colourNow ->
                    {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(16.dp).background(colourNow, CircleShape))
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.Filled.ChevronRight, null, Modifier.size(20.dp))
                        }
                    }
                },
        )
    }

    fun SettingsGroupScope.toggle(
        key: String,
        title: Int,
        note: Int?,
        icon: ImageVector,
        checked: Boolean,
        change: (Boolean) -> Unit,
    ) = row(key) { shape ->
        FlowSwitchRow(
            title = stringResource(title),
            supportingText = note?.let { stringResource(it) },
            checked = checked,
            onCheckedChange = change,
            leadingIcon = icon,
            shape = shape,
        )
    }

    fun SettingsGroupScope.open(
        key: String,
        title: Int,
        icon: ImageVector,
        note: Int? = null,
        click: () -> Unit,
    ) = row(key) { shape ->
        FlowNavRow(
            title = stringResource(title),
            supportingText = note?.let { stringResource(it) },
            leadingIcon = icon,
            shape = shape,
            onClick = click,
        )
    }

    SettingsPage(title = stringResource(R.string.rulla_title), onBack = onBack) {
        group("status") {
            row("status.row") { shape ->
                FlowNavRow(
                    title = live.head(),
                    supportingText = live.detail(),
                    leadingIcon = live.icon(),
                    shape = shape,
                    showChevron = false,
                    onClick = {},
                )
            }
        }
        group("connection", header = R.string.rulla_group_link) {
            // a switch says what is so at this moment
            toggle("on", R.string.rulla_link, if (on) R.string.rulla_link_note else R.string.rulla_link_off_note, Icons.Outlined.DirectionsCar, on) {
                edit { putBoolean("on", it) }
                Car.start(context, it)
            }
            toggle("driving", R.string.rulla_driving, if (driving) R.string.rulla_driving_on_note else R.string.rulla_driving_note, Icons.Outlined.Route, driving) {
                // The first time, a text says whom the picture is for. It is never asked again.
                if (!it || settings.passengerRead()) edit { putBoolean("driving", it) } else passenger = true
            }
        }
        group("picture", header = R.string.rulla_group_picture) {
            pick("kbps", quality, Icons.Outlined.HighQuality)
            pick("delayMs", delayChoice, Icons.Outlined.Timer)
            pick("sourceMost", source, Icons.Outlined.PhotoSizeSelectLarge)
            pick("fitSmall", small, Icons.Outlined.AspectRatio)
        }
        group("around", header = R.string.rulla_group_around) {
            pick("around", around, Icons.Outlined.Wallpaper)
            pick("aroundLight", light, Icons.Outlined.Brightness6)
        }
        group("subtitles", header = R.string.rulla_group_subtitles, footer = R.string.rulla_sub_flow_note) {
            pick("subSize", size, Icons.Outlined.FormatSize)
            pick("subColour", colour, Icons.Outlined.FormatColorText, Color(0xff000000 or SUB_COLOURS[colour.chosen].toLong(16)))
            pick("subEdge", edge, Icons.Outlined.BorderColor)
            pick("subBack", back, Icons.Outlined.Rectangle)
            pick("subPlace", place, Icons.Outlined.VerticalAlignBottom)
            open("subFlow", R.string.rulla_sub_flow, Icons.Outlined.ClosedCaption, R.string.rulla_sub_flow_where, onPlayer)
        }
        group("controls", header = R.string.rulla_group_controls) {
            pick("controlsMs", time, Icons.Outlined.Timer)
            pick("buttons", buttons, Icons.Outlined.SkipNext)
        }
        group("sound", header = R.string.rulla_group_sound) {
            toggle("background", R.string.rulla_background, null, Icons.Outlined.GraphicEq, background) {
                edit { putBoolean("background", it) }
            }
        }
        group("other", header = R.string.rulla_group_other) {
            toggle("metrics", R.string.rulla_metrics, null, Icons.Outlined.Speed, metrics) {
                edit { putBoolean("metrics", it) }
            }
            open("developer", R.string.rulla_developer, Icons.Outlined.Build) {
                context.startActivity(Intent(context, DeveloperActivity::class.java))
            }
            open("cars", R.string.rulla_cars, Icons.Outlined.DirectionsCar) { cars = true }
            open("log", R.string.rulla_log, Icons.AutoMirrored.Outlined.Article) { log = true }
            row("numbers") { shape ->
                FlowNavRow(
                    title = stringResource(R.string.rulla_numbers),
                    supportingText = live.numbers.ifEmpty { stringResource(R.string.rulla_numbers_none) },
                    leadingIcon = Icons.Outlined.Info,
                    shape = shape,
                    showChevron = false,
                    onClick = {},
                )
            }
        }
    }

    // the dialog shows the choice of this moment, also after a change
    choice?.let { c ->
        ChoiceDialog(c, onDismiss = { choice = null })
    }
    if (passenger) {
        FlowAlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.rulla_driving)) },
            text = { Text(stringResource(R.string.rulla_passenger)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        passenger = false
                        edit {
                            putBoolean("passengerRead", true)
                            putBoolean("driving", true)
                        }
                    },
                ) { Text(stringResource(R.string.rulla_understood)) }
            },
            dismissButton = {
                TextButton(onClick = { passenger = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
    if (cars) CarsDialog(onDismiss = { cars = false })
    if (log) {
        FlowAlertDialog(
            onDismissRequest = { log = false },
            title = { Text(stringResource(R.string.rulla_log)) },
            text = {
                val text = remember { Journal.text() }
                Box(Modifier.verticalScroll(rememberScrollState())) { Text(text) }
            },
            confirmButton = { TextButton(onClick = { log = false }) { Text(stringResource(android.R.string.ok)) } },
        )
    }
}

@Composable
private fun ChoiceDialog(
    choice: Choice,
    onDismiss: () -> Unit,
) {
    FlowAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(choice.heading)) },
        text = {
            LazyColumn {
                itemsIndexed(choice.names) { i, name ->
                    FlowSelectionRow(
                        title = name,
                        selected = i == choice.chosen,
                        onClick = {
                            choice.take(i)
                            onDismiss()
                        },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/** The allowed cars; a tap forgets one. */
@Composable
private fun CarsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val cars = remember { Cars.prefs(context).all.map { it.key to it.value.toString() } }
    FlowAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (cars.isEmpty()) R.string.rulla_cars else R.string.rulla_cars_forget)) },
        text = {
            if (cars.isEmpty()) {
                Text(stringResource(R.string.rulla_cars_none))
            } else {
                LazyColumn {
                    itemsIndexed(cars) { _, car ->
                        FlowNavRow(
                            title = car.second,
                            leadingIcon = Icons.Outlined.DirectionsCar,
                            showChevron = false,
                            onClick = {
                                Car.server?.forget(car.first) ?: Cars.prefs(context).edit().remove(car.first).apply()
                                onDismiss()
                            },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}
