// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app

import android.content.Context
import android.telephony.TelephonyManager
import java.util.Locale

/** The country for charts and trends while the person has chosen none. */
object Region {
    /** Of the SIM, else of the network, else of the language of the phone, else "US". */
    fun ofPhone(context: Context): String {
        val telephony = context.getSystemService(TelephonyManager::class.java)
        return first(telephony?.simCountryIso, telephony?.networkCountryIso, Locale.getDefault().country)
    }

    internal fun first(vararg codes: String?): String =
        codes.firstOrNull { it != null && it.length == 2 && it.all(Char::isLetter) }?.uppercase(Locale.ROOT) ?: "US"
}
