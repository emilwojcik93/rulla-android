// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.account

import android.content.Context
import io.github.aedev.flow.R
import io.github.aedev.flow.data.local.ChannelSubscription
import io.github.aedev.flow.data.local.SubscriptionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.rulla.app.car.Journal

/** How the last reading of the channels of the account ended. [added]: null if the list did not load. */
internal class Synced(
    val at: Long,
    val listed: Int,
    val added: Int?,
    val loading: Boolean = false,
    /** Only the channels of the new films were found. */
    val partial: Boolean = false,
)

/**
 * Adds the channels of the account to those of Flow on the phone: after the sign-in and then at most once in 12 hours.
 * One way: nothing is removed, and YouTube is not changed. A channel that the person unsubscribed in the app has a
 * mark of Flow and is not added again.
 */
object SubscriptionSync {
    private const val EVERY_MS = 12 * 3600_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    internal val state = MutableStateFlow<Synced?>(null)

    private fun stored(context: Context) = context.getSharedPreferences("rulla_account", Context.MODE_PRIVATE)

    /** At each start of the app. */
    @JvmStatic
    fun start(context: Context) {
        val app = context.applicationContext
        scope.launch { run(app, force = false) }
    }

    /** At once, for a tap of the person. */
    internal fun now(context: Context) {
        val app = context.applicationContext
        scope.launch { run(app, force = true) }
    }

    private suspend fun run(context: Context, force: Boolean) = lock.withLock {
        val account = FlowAccount.get(context)
        val key = account.currentKey() ?: return@withLock
        val stored = stored(context)
        val last = if (stored.getString("synced", null) == key) stored.getLong("syncedAt", 0) else 0L
        if (last != 0L) {
            state.value = Synced(
                last, stored.getInt("syncedListed", 0), stored.getInt("syncedAdded", -1).takeIf { it >= 0 },
                partial = stored.getBoolean("syncedPartial", false),
            )
        }
        if (!force && System.currentTimeMillis() - last in 0 until EVERY_MS) return@withLock
        state.value = Synced(last, 0, null, loading = true)
        // a tap says on its row that the list did not load
        val all = account.attempt(0) { subscriptions() }
        if (all == null) {
            // not stored: the next start of the app tries again
            state.value = Synced(System.currentTimeMillis(), 0, null)
            return@withLock
        }
        Journal.say("account: subscriptions, ${all.channels.size} channels in ${all.places} tabs/rows, kind of answer ${all.kinds.ifEmpty { "-" }}, by ${all.by}")
        // the shape of the answer only helps while not all channels are found
        if (all.channels.isEmpty() || all.partial) Journal.say("account: ${all.report}")
        val repository = SubscriptionRepository.getInstance(context)
        val skip = repository.getAllSubscriptionIds() + repository.unsubscribedTombstones().keys
        val add = all.channels.filterNot { it.id in skip }
            .map { ChannelSubscription(it.id, it.name, it.thumbnailUrl.orEmpty()) }
        // signed out in the meantime: nothing of the account is added
        if (account.currentKey() != key) return@withLock
        repository.subscribeAll(add)
        val done = Synced(System.currentTimeMillis(), all.channels.size, add.size, partial = all.partial)
        stored.edit().putString("synced", key).putLong("syncedAt", done.at).putInt("syncedListed", done.listed)
            .putInt("syncedAdded", add.size).putBoolean("syncedPartial", all.partial).apply()
        state.value = done
    }

    /** The state as one line for the screen of the account. */
    internal fun text(context: Context, synced: Synced?): String = when {
        synced == null -> context.getString(R.string.rulla_subscriptions_never)
        synced.loading -> context.getString(R.string.rulla_subscriptions_loading)
        synced.added == null -> context.getString(R.string.rulla_subscriptions_failed)
        synced.listed == 0 -> context.getString(R.string.rulla_subscriptions_none)
        else -> {
            val age = System.currentTimeMillis() - synced.at
            val ago = if (age < 60_000) {
                context.getString(R.string.rulla_subscriptions_just_now)
            } else {
                android.text.format.DateUtils.getRelativeTimeSpanString(synced.at).toString()
            }
            val added = context.getString(R.string.rulla_subscriptions_added, synced.added, ago)
            if (synced.partial) "$added (${context.getString(R.string.rulla_subscriptions_partial)})" else added
        }
    }
}
