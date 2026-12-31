// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car

import android.content.Context
import io.github.aedev.flow.data.local.PlayerPreferences
import io.github.aedev.flow.utils.NetworkState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** The setting of Flow that switches the audio focus of its player off. */
fun playDuringCalls(context: Context): Boolean = runBlocking { PlayerPreferences(context).playDuringCalls.first() }

/** The default quality of Flow for the network of this moment, as "720p mobile data". */
fun defaultQuality(context: Context): String = runBlocking {
    val preferences = PlayerPreferences(context)
    val wifi = NetworkState.isOnWifi(context)
    val quality = if (wifi) preferences.defaultQualityWifi.first() else preferences.defaultQualityCellular.first()
    quality.label + if (wifi) " on Wi-Fi" else " on mobile data"
}

/** The setting "Skip silence" of Flow. */
fun skipSilence(context: Context): Boolean = runBlocking { PlayerPreferences(context).skipSilenceEnabled.first() }
