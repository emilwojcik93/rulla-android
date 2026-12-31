// SPDX-License-Identifier: GPL-3.0-or-later
// Follows MediaServiceCore (MIT): see assets/rulla/NOTICE-account.txt.
package app.rulla.account

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The hosts. Only the tests change them. */
data class Endpoints(
    val youtube: String = "https://www.youtube.com",
    val revoke: String = "https://oauth2.googleapis.com/revoke",
)

/** Messages are fixed texts: no address, token or body goes into them. */
sealed class AccountException(message: String) : Exception(message) {
    class NotSignedIn : AccountException("not signed in")
    class Network : AccountException("network failure")
    class Server(val status: Int) : AccountException("server answered $status")
    class BadAnswer(what: String) : AccountException("unusable answer: $what")
}

// A television. The token of the sign-in works only for requests of this client.
internal const val TV_USER_AGENT =
    "Mozilla/5.0 (Linux armeabi-v7a; Android 7.1.2; Fire OS 6.0) Cobalt/22.lts.3.306369-gold (unlike Gecko) " +
        "v8/8.8.278.8-jit gles Starboard/13, Amazon_ATV_mediatek8695_2019/NS6294 (Amazon, AFTMM, Wireless) " +
        "com.amazon.firetv.youtube/22.3.r2.v66.0"
internal const val TV_CLIENT_VERSION = "7.20260901.15.00"

// For the addresses of the history: a signed-in television gets them with the older television client, as the model
// (MediaServiceCore, TV_DOWNGRADED) asks for them.
internal const val HISTORY_CLIENT_VERSION = "5.20260901"
internal const val HISTORY_USER_AGENT = "Mozilla/5.0 (DirectFB; Linux x86_64) Cobalt/4.13031-qa (unlike Gecko) Starboard/1"

internal class HttpAnswer(val status: Int, val body: String) {
    val ok get() = status in 200..299
    fun json(): JsonObject? = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
}

internal suspend fun OkHttpClient.fetch(request: Request): HttpAnswer =
    suspendCancellableCoroutine { continuation ->
        val call = newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(AccountException.Network())

            override fun onResponse(call: Call, response: Response) {
                val answer = try {
                    response.use { HttpAnswer(it.code, it.body.string()) }
                } catch (e: IOException) {
                    return continuation.resumeWithException(AccountException.Network())
                }
                continuation.resume(answer)
            }
        })
    }
