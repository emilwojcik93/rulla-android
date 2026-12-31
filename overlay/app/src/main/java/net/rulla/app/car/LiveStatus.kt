// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import io.github.aedev.flow.R

internal enum class Link { OFF, WAITING, PORT_TAKEN, USB, HOTSPOT }

/** The car link at this moment, for the screens. width 0: no film goes to the car. */
internal data class LiveStatus(
    val link: Link,
    val width: Int = 0,
    val height: Int = 0,
    val pictures: Long = 0,
    val numbers: String = "",
) {
    @Composable
    fun head(): String =
        stringResource(
            when (link) {
                Link.OFF -> R.string.rulla_status_off
                Link.WAITING -> R.string.rulla_waiting
                Link.PORT_TAKEN -> R.string.rulla_port_taken
                Link.USB -> R.string.rulla_status_usb
                Link.HOTSPOT -> R.string.rulla_status_hotspot
            },
        )

    @Composable
    fun detail(): String =
        when (link) {
            Link.OFF -> stringResource(R.string.rulla_status_off_note)
            Link.WAITING, Link.PORT_TAKEN -> stringResource(R.string.rulla_link_note)
            Link.USB, Link.HOTSPOT ->
                if (width == 0) {
                    stringResource(R.string.rulla_status_idle)
                } else {
                    stringResource(R.string.rulla_status_film, width, height, pictures.toInt())
                }
        }

    fun icon(): ImageVector =
        when (link) {
            Link.USB -> Icons.Outlined.Usb
            Link.HOTSPOT -> Icons.Outlined.WifiTethering
            else -> Icons.Outlined.DirectionsCar
        }

    /** The state in one short line, for the row in the settings of the app. */
    fun short(): Int =
        when (link) {
            Link.OFF -> R.string.rulla_short_off
            Link.WAITING, Link.PORT_TAKEN -> R.string.rulla_waiting
            Link.USB -> R.string.rulla_status_usb
            Link.HOTSPOT -> R.string.rulla_status_hotspot
        }

    companion object {
        /** Main thread. */
        fun now(): LiveStatus = CarService.self?.status() ?: LiveStatus(Link.OFF)
    }
}
