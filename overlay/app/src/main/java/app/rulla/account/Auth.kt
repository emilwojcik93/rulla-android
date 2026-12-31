// SPDX-License-Identifier: GPL-3.0-or-later
// Follows MediaServiceCore (MIT): see assets/rulla/NOTICE-account.txt.
package app.rulla.account

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.util.UUID

/** Show [userCode] and open [verificationUrl]; then call [Auth.awaitConfirmation]. */
class DeviceCode internal constructor(
    val userCode: String,
    val verificationUrl: String,
    val expiresInSeconds: Long,
    val intervalSeconds: Long,
    internal val deviceCode: String,
    internal val clientId: String,
    internal val clientSecret: String,
) {
    override fun toString() = "DeviceCode(hidden, expiresInSeconds=$expiresInSeconds)"
}

enum class SignInResult { SIGNED_IN, DENIED, EXPIRED, FAILED }

class Auth(
    private val http: OkHttpClient,
    private val store: TokenStore,
    private val endpoints: Endpoints = Endpoints(),
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    private val lock = Mutex()
    private var client: Pair<String, String>? = null

    suspend fun isSignedIn() = store.load() != null

    /** Changes only with a new sign-in. It does not show the token. */
    suspend fun accountKey(): String? = store.load()?.let { token ->
        MessageDigest.getInstance("SHA-256").digest(token.refreshToken.toByteArray())
            .take(8).joinToString("") { "%02x".format(it) }
    }

    suspend fun requestCode(): DeviceCode {
        val (id, secret) = televisionClient()
        val answer = post(
            "/o/oauth2/device/code",
            "client_id" to id,
            "device_id" to UUID.randomUUID().toString(),
            "model_name" to "ytlr::",
            "scope" to SCOPE,
        )
        val json = answer.json()
        val device = json.text("device_code")
        val user = json.text("user_code")
        if (!answer.ok || device == null || user == null) {
            client = null
            throw if (answer.ok) AccountException.BadAnswer("code") else AccountException.Server(answer.status)
        }
        return DeviceCode(
            userCode = user,
            verificationUrl = json.text("verification_url") ?: "https://www.youtube.com/activate",
            expiresInSeconds = json.long("expires_in") ?: 1800,
            intervalSeconds = (json.long("interval") ?: 5).coerceAtLeast(1),
            deviceCode = device,
            clientId = id,
            clientSecret = secret,
        )
    }

    /** Asks at the interval of the server until the user answered or the code is too old. Cancel to stop. */
    suspend fun awaitConfirmation(code: DeviceCode): SignInResult {
        val deadline = nowMs() + code.expiresInSeconds * 1000
        var interval = code.intervalSeconds
        while (true) {
            wait(interval * 1000)
            if (nowMs() >= deadline) return SignInResult.EXPIRED
            val json = try {
                post(
                    "/o/oauth2/token",
                    "code" to code.deviceCode,
                    "client_id" to code.clientId,
                    "client_secret" to code.clientSecret,
                    "grant_type" to "http://oauth.net/grant_type/device/1.0",
                ).json()
            } catch (e: AccountException.Network) {
                continue // the phone changes networks while the user is in the browser
            } ?: continue
            when (json.text("error")) {
                null -> {
                    val access = json.text("access_token")
                    val refresh = json.text("refresh_token")
                    if (access == null || refresh == null) return SignInResult.FAILED
                    lock.withLock {
                        store.save(Token(access, refresh, expiry(json.long("expires_in")), code.clientId, code.clientSecret))
                    }
                    return SignInResult.SIGNED_IN
                }
                "authorization_pending" -> {}
                "slow_down" -> interval += 5
                "access_denied" -> return SignInResult.DENIED
                "expired_token" -> return SignInResult.EXPIRED
                else -> return SignInResult.FAILED
            }
        }
    }

    /**
     * A valid access token, or null without an account. [stale] is a token that YouTube refused.
     * The store is cleared only when Google says that the refresh token is no longer valid.
     */
    suspend fun accessToken(stale: String? = null): String? = lock.withLock {
        val token = store.load() ?: return null
        if (token.accessToken != stale && nowMs() < token.expiresAtMs - EARLY_MS) return token.accessToken
        val answer = post(
            "/o/oauth2/token",
            "refresh_token" to token.refreshToken,
            "client_id" to token.clientId,
            "client_secret" to token.clientSecret,
            "grant_type" to "refresh_token",
        )
        val json = answer.json()
        if (json.text("error") == "invalid_grant") {
            store.clear()
            return null
        }
        val access = json.text("access_token") ?: throw AccountException.Server(answer.status)
        store.save(
            Token(
                access,
                json.text("refresh_token") ?: token.refreshToken,
                expiry(json.long("expires_in")),
                token.clientId,
                token.clientSecret,
            ),
        )
        access
    }

    /**
     * Deletes the token on the phone in every case. False: Google did not confirm, and the user has to
     * remove the access in the Google account.
     */
    suspend fun signOut(): Boolean = withContext(NonCancellable) {
        // it goes on when the caller is cancelled, for example by a screen that closes
        lock.withLock {
            val token = store.load() ?: return@withLock true
            try {
                val answer = http.fetch(
                    Request.Builder().url(endpoints.revoke)
                        .post(FormBody.Builder().add("token", token.refreshToken).build())
                        .build(),
                )
                // invalid_token: it was already taken back
                answer.ok || answer.json().text("error") == "invalid_token"
            } catch (e: AccountException.Network) {
                false
            } finally {
                store.clear()
            }
        }
    }

    private fun expiry(seconds: Long?) = nowMs() + (seconds ?: 3600) * 1000

    private suspend fun post(path: String, vararg fields: Pair<String, String>): HttpAnswer {
        val body = buildJsonObject { fields.forEach { put(it.first, it.second) } }.toString()
        return http.fetch(
            Request.Builder().url(endpoints.youtube + path)
                .header("User-Agent", TV_USER_AGENT)
                .post(body.toRequestBody("application/json".toMediaType()))
                .build(),
        )
    }

    /** The client id and secret stand in the script of the television page of YouTube. */
    private suspend fun televisionClient(): Pair<String, String> {
        client?.let { return it }
        val page = get((endpoints.youtube + "/tv").toHttpUrl().toString())
        val source = SCRIPT.firstNotNullOfOrNull { it.find(page)?.groupValues?.get(1) }
            ?: throw AccountException.BadAnswer("television page")
        val url = endpoints.youtube.toHttpUrl().resolve(source.replace("\\/", "/"))
            ?.takeIf { it.host == endpoints.youtube.toHttpUrl().host || it.host.endsWith(".youtube.com") }
            ?: throw AccountException.BadAnswer("television script address")
        val match = CLIENT.find(get(url.toString())) ?: throw AccountException.BadAnswer("television script")
        return (match.groupValues[1] to match.groupValues[2]).also { client = it }
    }

    private suspend fun get(url: String): String {
        val answer = http.fetch(
            Request.Builder().url(url)
                .header("User-Agent", TV_USER_AGENT)
                .header("Referer", "https://www.youtube.com/tv")
                .build(),
        )
        if (!answer.ok) throw AccountException.Server(answer.status)
        return answer.body
    }

    private companion object {
        const val SCOPE = "http://gdata.youtube.com https://www.googleapis.com/auth/youtube-paid-content"
        const val EARLY_MS = 60_000L
        val SCRIPT = listOf(
            Regex("""id="base-js" src="(.*?)""""),
            Regex("""\.src = '(.*?m=base)'"""),
            Regex("""\.src = '(.*?)'; .\.id = 'base-js'"""),
        )
        val CLIENT = Regex("""clientId:"([-\w]+\.apps\.googleusercontent\.com)",\n?[$\w]+:"(\w+)"""")
    }
}
