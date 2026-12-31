// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.account

import android.annotation.SuppressLint
import android.content.Context
import android.widget.Toast
import app.rulla.account.AccountException
import app.rulla.account.Auth
import app.rulla.account.DeviceCode
import app.rulla.account.Endpoints
import app.rulla.account.SignInResult
import app.rulla.account.YouTubeAccount
import io.github.aedev.flow.BuildConfig
import io.github.aedev.flow.R
import io.github.aedev.flow.data.account.HomeSource
import io.github.aedev.flow.data.local.PlayerPreferences
import io.github.aedev.flow.utils.cipher.CipherDeobfuscator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import net.rulla.app.car.Journal
import okhttp3.OkHttpClient
import java.util.Locale

/** What the screen shows of a sign-in. */
internal sealed interface SignIn {
    data object Idle : SignIn
    data object Asking : SignIn
    class Waiting(val userCode: String, val url: String) : SignIn
    /** The sign-in ended without a token; [message] says why. */
    class Failed(val message: Int) : SignIn
}

/** A code that waits for the person, kept so that the wait goes on after Android ended the process. */
@Serializable
internal class Pending(
    val userCode: String,
    val url: String,
    val expiresAtMs: Long,
    val intervalSeconds: Long,
    val deviceCode: String,
    val clientId: String,
    val clientSecret: String,
)

/** The one account of the app. It writes only fixed words to the log. */
class FlowAccount private constructor(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val endpoints = BuildConfig.RULLA_ACCOUNT_SERVER.let { server ->
        // a test build only: a stand-in server on the PC in place of YouTube
        if (server.isEmpty()) Endpoints() else Endpoints(youtube = server, revoke = "$server/revoke")
    }
    private val http = OkHttpClient()
    private val auth = Auth(http, KeystoreTokenStore(context), endpoints)
    private val pending = SecretFile(context, "rulla_account_code", Pending.serializer())
    internal val api = YouTubeAccount(
        http, auth, endpoints,
        language = "en", // the app is in English only
        country = Locale.getDefault().country.ifEmpty { "US" },
        signatureTimestamp = { CipherDeobfuscator.ensureSignatureTimestamp() },
    )

    /** Changes with each sign-in; null without an account. */
    internal val key = MutableStateFlow<String?>(null)
    internal val signIn = MutableStateFlow<SignIn>(SignIn.Idle)
    private val ready = CompletableDeferred<Unit>()
    private var job: Job? = null
    private var told = 0L

    init {
        scope.launch {
            key.value = auth.accountKey()
            ready.complete(Unit)
            if (job != null) return@launch // the person asked for a new code already
            val waiting = pending.load() ?: return@launch
            if (key.value == null) job = scope.launch { await(waiting) } else pending.clear()
        }
    }

    /** [key], once the stored sign-in has been read. */
    internal val keys: Flow<String?> = flow {
        ready.await()
        emitAll(key)
    }

    internal suspend fun currentKey(): String? {
        ready.await()
        return key.value
    }

    internal fun begin() {
        job?.cancel()
        job = scope.launch {
            signIn.value = SignIn.Asking
            val code = try {
                auth.requestCode()
            } catch (e: AccountException) {
                Journal.error("account code", e)
                signIn.value = SignIn.Failed(R.string.rulla_account_no_code)
                return@launch
            }
            val waiting = Pending(
                code.userCode, code.verificationUrl, System.currentTimeMillis() + code.expiresInSeconds * 1000,
                code.intervalSeconds, code.deviceCode, code.clientId, code.clientSecret,
            )
            pending.save(waiting)
            await(waiting)
        }
    }

    private suspend fun await(waiting: Pending) {
        signIn.value = SignIn.Waiting(waiting.userCode, waiting.url)
        val code = DeviceCode(
            waiting.userCode, waiting.url, (waiting.expiresAtMs - System.currentTimeMillis()) / 1000,
            waiting.intervalSeconds, waiting.deviceCode, waiting.clientId, waiting.clientSecret,
        )
        val result = try {
            auth.awaitConfirmation(code)
        } catch (e: AccountException) {
            Journal.error("account sign-in", e)
            SignInResult.FAILED
        }
        pending.clear()
        Journal.say("account: sign-in ${result.name}")
        if (result == SignInResult.SIGNED_IN) {
            api.reset() // an account can go away without a sign-out
            key.value = auth.accountKey()
            PlayerPreferences(context).setHomeSource(HomeSource.ACCOUNT)
            SubscriptionSync.now(context)
            signIn.value = SignIn.Idle
        } else {
            signIn.value = SignIn.Failed(
                when (result) {
                    SignInResult.DENIED -> R.string.rulla_account_denied
                    SignInResult.EXPIRED -> R.string.rulla_account_expired
                    else -> R.string.rulla_account_failed
                },
            )
        }
    }

    internal fun cancel() {
        job?.cancel()
        job = scope.launch {
            pending.clear()
            signIn.value = SignIn.Idle
        }
    }

    /** False: the token is gone from the phone, but Google did not confirm that it is no longer valid. */
    internal suspend fun signOut(): Boolean = withContext(NonCancellable + Dispatchers.IO) {
        // the screen can close or turn during the request: all of this is done then, too
        val preferences = PlayerPreferences(context)
        if (preferences.homeSource.first() == HomeSource.ACCOUNT) preferences.setHomeSource(HomeSource.FLOW)
        val taken = auth.signOut()
        api.reset()
        key.value = null
        Journal.say("account: signed out, confirmed=$taken")
        taken
    }

    /** A call for a list or an action. Null when it failed; the person then sees [message], a short one. */
    internal suspend fun <T> attempt(message: Int, block: suspend YouTubeAccount.() -> T): T? {
        if (currentKey() == null) return null
        return try {
            api.block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // only the kind of the failure: the message of another error could hold data of the account
            Journal.error("account", e)
            // the text of this kind is our own, with names of fields only
            if (e is AccountException.BadAnswer) Journal.say("account: ${e.message}")
            if (e is AccountException.NotSignedIn) {
                key.value = auth.accountKey()
                tell(R.string.rulla_account_gone)
            } else if (message != 0) {
                tell(message)
            }
            null
        }
    }

    /** A short message on the screen, not more than one in 5 s. */
    internal fun tell(message: Int) {
        val now = System.currentTimeMillis()
        if (now - told < 5000) return
        told = now
        scope.launch(Dispatchers.Main) { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
    }

    companion object {
        /** A list of the account that Flow can not make or change. */
        const val MAKES_PLAYLISTS = false

        /** The account has no home page for music. */
        const val HAS_MUSIC_HOME = false

        @SuppressLint("StaticFieldLeak") // the application context
        @Volatile
        private var instance: FlowAccount? = null

        fun get(context: Context): FlowAccount = instance ?: synchronized(this) {
            instance ?: FlowAccount(context.applicationContext).also { instance = it }
        }
    }
}
