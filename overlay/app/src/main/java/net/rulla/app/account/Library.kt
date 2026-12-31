// SPDX-License-Identifier: GPL-3.0-or-later
@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package net.rulla.app.account

import android.content.Context
import app.rulla.account.Item
import app.rulla.account.Page
import app.rulla.account.YouTubeAccount
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.aedev.flow.R
import io.github.aedev.flow.data.account.AccountLibrary
import io.github.aedev.flow.data.account.AccountLibraryPlaylist
import io.github.aedev.flow.data.account.AccountList
import io.github.aedev.flow.data.account.AccountListRead
import io.github.aedev.flow.data.model.PlaylistInfo
import io.github.aedev.flow.data.model.Video
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** A list is read again after this time, when a screen asks for it. */
private const val FRESH_MS = 5 * 60_000L

/** Watch later, liked videos, history and playlists of the account. */
@Singleton
class Library @Inject constructor(@ApplicationContext private val context: Context) : AccountLibrary {
    // never shown, the list stays empty; but Flow reads the title of every build with an account
    override val librarySongsTitle = R.string.rulla_account_title

    private val account = FlowAccount.get(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** One list of the account: what was read of it, for which sign-in and when. */
    private class Cached<T>(private val empty: T) {
        val state = MutableStateFlow(empty)
        val lock = Mutex()
        var key: String? = null
        var at = 0L
        var more: String? = null

        fun isFor(account: String) = key == account && System.currentTimeMillis() - at < FRESH_MS

        /** Before the list is shown: nothing of another account. */
        fun forget(account: String) {
            if (key != null && key != account) {
                key = null
                more = null
                state.value = empty
            }
        }
    }

    private val lists = listOf(AccountList.WATCH_LATER, AccountList.LIKED_VIDEOS, AccountList.HISTORY)
        .associateWith { Cached(AccountListRead()) }
    private val playlists = Cached(emptyList<AccountLibraryPlaylist>())

    /** Emits at once, also before the answer of YouTube: the screens wait for it with the list of Flow. */
    private fun <T> shown(cached: Cached<T>, load: suspend () -> Unit, none: T): Flow<T> = account.keys.flatMapLatest { key ->
        if (key == null) {
            flowOf(none)
        } else {
            flow {
                cached.forget(key)
                scope.launch { load() }
                emitAll(cached.state)
            }
        }
    }

    override fun playlists(music: Boolean): Flow<List<AccountLibraryPlaylist>> =
        if (music) flowOf(emptyList()) else shown(playlists, ::loadPlaylists, emptyList())

    override fun read(list: AccountList): Flow<AccountListRead> {
        val cached = lists[list] ?: return flowOf(AccountListRead())
        return shown(cached, { load(list, cached) }, AccountListRead())
    }

    private suspend fun YouTubeAccount.first(list: AccountList): Page = when (list) {
        AccountList.WATCH_LATER -> watchLater()
        AccountList.LIKED_VIDEOS -> likedVideos()
        else -> history()
    }

    private suspend fun load(list: AccountList, cached: Cached<AccountListRead>) = cached.lock.withLock {
        val key = account.currentKey() ?: return@withLock
        if (cached.isFor(key)) return@withLock
        val page = account.attempt(R.string.rulla_account_list_failed) { first(list) } ?: return@withLock
        cached.key = key
        cached.at = System.currentTimeMillis()
        cached.more = page.continuation
        cached.state.value = read(page.videos(), page.continuation != null)
    }

    override fun loadMore(list: AccountList) {
        val cached = lists[list] ?: return
        if (cached.lock.isLocked) return
        scope.launch {
            cached.lock.withLock {
                val token = cached.more ?: return@withLock
                val page = account.attempt(R.string.rulla_account_list_failed) { more(token) } ?: return@withLock
                cached.more = page.continuation
                val old = cached.state.value
                val added = read(page.videos(), page.continuation != null)
                cached.state.value = AccountListRead(
                    videos = (old.videos + added.videos).distinctBy { it.id },
                    hasMore = added.hasMore,
                    positions = old.positions + added.positions,
                )
            }
        }
    }

    private fun Page.videos() = items.filterIsInstance<Item.Video>()

    private fun read(videos: List<Item.Video>, more: Boolean) = AccountListRead(
        videos = videos.map { it.toFlow() }.distinctBy { it.id },
        hasMore = more,
        positions = videos.mapNotNull { video ->
            val percent = video.percentWatched ?: return@mapNotNull null
            video.id to (video.durationSeconds ?: 0) * 10L * percent
        }.toMap(),
    )

    private suspend fun loadPlaylists() = playlists.lock.withLock {
        val key = account.currentKey() ?: return@withLock
        if (playlists.isFor(key)) return@withLock
        val found = account.attempt(R.string.rulla_account_list_failed) {
            var page = playlists()
            val items = page.items.toMutableList()
            var pages = 1
            while (pages++ < PAGES) {
                page = more(page.continuation ?: break)
                items += page.items
            }
            items.filterIsInstance<Item.Playlist>()
        } ?: return@withLock
        playlists.key = key
        playlists.at = System.currentTimeMillis()
        playlists.state.value = found
            // Watch later and liked videos are inside the lists of Flow of the same name
            .filterNot { it.id == YouTubeAccount.WATCH_LATER || it.id == YouTubeAccount.LIKED }
            .distinctBy { it.id }
            .map { list ->
                AccountLibraryPlaylist(
                    // -1: not known, then no screen shows a number
                    PlaylistInfo(list.id, list.title, "", list.count ?: -1, list.thumbnailUrl.orEmpty(), isPrivate = false, createdAt = 0),
                    isOwn = false, // the app can not rename or delete it
                )
            }
    }

    /**
     * The name and the films of a playlist of the account, for one that YouTube does not show without the account.
     * Null: it is not one of the account's, or it did not load.
     */
    internal suspend fun playlist(id: String): Pair<PlaylistInfo, List<Video>>? {
        loadPlaylists()
        val found = playlists.state.value.firstOrNull { it.playlist.id == id }?.playlist ?: return null
        val videos = account.attempt(R.string.rulla_account_list_failed) {
            var page = playlist(id)
            val items = page.videos().toMutableList()
            var pages = 1
            while (pages++ < PAGES) {
                page = more(page.continuation ?: break)
                items += page.videos()
            }
            items
        } ?: return null
        return found to videos.map { it.toFlow() }.distinctBy { it.id }
    }

    override suspend fun remove(list: AccountList, videoIds: Set<String>) {
        val cached = lists[list] ?: return
        val done = videoIds.filter { id ->
            account.attempt(R.string.rulla_account_change_failed) {
                when (list) {
                    AccountList.WATCH_LATER -> setInWatchLater(id, false)
                    AccountList.LIKED_VIDEOS -> setLiked(id, false)
                    else -> account.tell(R.string.rulla_account_history_fixed)
                }
            } != null && list != AccountList.HISTORY
        }.toSet()
        cached.state.update { read -> read.copy(videos = read.videos.filterNot { it.id in done }) }
    }

    override suspend fun removeFromHistory(videoId: String, isMusic: Boolean) {
        if (lists.getValue(AccountList.HISTORY).state.value.videos.any { it.id == videoId }) {
            account.tell(R.string.rulla_account_history_fixed)
        }
    }

    /** Null: the list did not load. Only its first page is looked at. */
    internal suspend fun holdsWatchLater(videoId: String): Boolean? {
        val cached = lists.getValue(AccountList.WATCH_LATER)
        load(AccountList.WATCH_LATER, cached)
        if (cached.key != account.currentKey()) return null
        return cached.state.value.videos.any { it.id == videoId }
    }

    /** After a change: read again the next time. */
    internal fun changed(list: AccountList) {
        lists[list]?.at = 0
    }

    private companion object {
        const val PAGES = 5
    }
}
