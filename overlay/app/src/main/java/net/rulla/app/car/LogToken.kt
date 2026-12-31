// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car

import android.content.Context
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.serializer
import net.rulla.app.account.SecretFile

/** The token of the log server, encrypted with a key of the Android Keystore. It goes into no text and no log. */
object LogToken {
    @Volatile private var cached: String? = null

    private fun file(context: Context) = SecretFile(context.applicationContext, "rulla_logtoken", String.serializer())

    @JvmStatic
    fun get(context: Context): String = cached ?: runBlocking { file(context).load() }.orEmpty().also { cached = it }

    /** An empty token removes it. */
    @JvmStatic
    fun set(
        context: Context,
        token: String,
    ) {
        runBlocking { if (token.isEmpty()) file(context).clear() else file(context).save(token) }
        cached = token
    }
}
