// SPDX-License-Identifier: GPL-3.0-or-later
// Follows MediaServiceCore (MIT): see assets/rulla/NOTICE-account.txt.
package app.rulla.account

import kotlinx.serialization.Serializable

/**
 * What the app has to keep, encrypted. The client id and secret are those of the television app that
 * gave the refresh token; Google accepts the token only with them.
 */
@Serializable
class Token(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtMs: Long,
    val clientId: String,
    val clientSecret: String,
) {
    override fun toString() = "Token(hidden)"
}

interface TokenStore {
    suspend fun load(): Token?
    suspend fun save(token: Token)
    suspend fun clear()
}

class MemoryTokenStore(private var token: Token? = null) : TokenStore {
    override suspend fun load() = token
    override suspend fun save(token: Token) {
        this.token = token
    }

    override suspend fun clear() {
        token = null
    }
}
