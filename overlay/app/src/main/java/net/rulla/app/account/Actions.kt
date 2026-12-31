// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.account

import android.content.Context
import app.rulla.account.YouTubeAccount
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.aedev.flow.R
import io.github.aedev.flow.data.account.AccountActions
import io.github.aedev.flow.data.account.AccountList
import io.github.aedev.flow.data.account.VideoRating
import io.github.aedev.flow.data.account.WatchKind
import io.github.aedev.flow.data.local.PlayerPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Like, subscribe and the position in a film, in the order in which they happen. */
@Singleton
class Actions @Inject constructor(
    @ApplicationContext context: Context,
    private val library: Library,
) : AccountActions {
    private val account = FlowAccount.get(context)
    private val preferences = PlayerPreferences(context)
    private val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private var reported: String? = null
    private var reportedAt = 0L
    private var duration = 0L

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { for (next in queue) next() }
    }

    private fun send(message: Int, change: suspend YouTubeAccount.() -> Unit) {
        queue.trySend { account.attempt(message, change) }
    }

    override fun onVideoRated(videoId: String, rating: VideoRating, music: Boolean) {
        if (music) return
        send(R.string.rulla_account_change_failed) {
            when (rating) {
                VideoRating.LIKE -> setLiked(videoId, true)
                VideoRating.DISLIKE -> setDisliked(videoId, true)
                // Flow does not say which of the two is taken back
                VideoRating.NONE -> {
                    setLiked(videoId, false)
                    setDisliked(videoId, false)
                }
            }
            library.changed(AccountList.LIKED_VIDEOS)
        }
    }

    override fun onSubscriptionChanged(channelId: String, subscribed: Boolean, music: Boolean, flowChannelId: String) {
        if (music || !channelId.startsWith("UC")) return
        send(R.string.rulla_account_change_failed) { setSubscribed(channelId, subscribed) }
    }

    override fun onWatchProgress(videoId: String, positionMs: Long, durationMs: Long, kind: WatchKind) {
        if (kind != WatchKind.VIDEO) return
        val now = System.currentTimeMillis()
        duration = durationMs
        if (videoId == reported && now - reportedAt < EVERY_MS) return
        reported = videoId
        reportedAt = now
        report(videoId, positionMs, durationMs)
    }

    override fun onWatchPaused(videoId: String, positionMs: Long) {
        if (videoId == reported) report(videoId, positionMs, duration)
    }

    override fun onWatchClosed(videoId: String, positionMs: Long?) {
        if (videoId == reported && positionMs != null) report(videoId, positionMs, duration)
        reported = null
    }

    override fun onSongStarted(videoId: String, positionOf: () -> Long?) = Unit

    /** Nothing while the history of Flow is paused. A failed report says nothing: the next one comes soon. */
    private fun report(videoId: String, positionMs: Long, durationMs: Long) {
        queue.trySend {
            if (!preferences.isWatchHistorySavingBlocked()) {
                account.attempt(0) { reportPosition(videoId, positionMs, durationMs) }
                library.changed(AccountList.HISTORY)
            }
        }
    }

    private companion object {
        const val EVERY_MS = 15_000L
    }
}
