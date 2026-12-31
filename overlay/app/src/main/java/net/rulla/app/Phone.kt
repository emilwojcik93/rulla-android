// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app

import java.util.Locale

/**
 * The language of the phone, for what follows the person and not the interface: subtitles, the charset of their
 * files, the languages that they read. The interface is English, so Locale.getDefault() does not name it.
 */
object Phone {
    @Volatile
    private var chosen: Locale? = null

    /** Set when the app starts. Before that, the default of the process is still the phone's. */
    var locale: Locale
        get() = chosen ?: Locale.getDefault()
        set(value) {
            chosen = value
        }
}
