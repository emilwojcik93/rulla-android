// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.account

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.aedev.flow.R
import io.github.aedev.flow.data.account.AccountList
import io.github.aedev.flow.data.account.AccountPlaylistChoice
import io.github.aedev.flow.data.account.AccountPlaylists
import io.github.aedev.flow.data.account.PlaylistPrivacy
import javax.inject.Inject
import javax.inject.Singleton

/** Adds a film to a list of the account and takes it out, above all Watch later. The rest of Flow's places stay empty. */
@Singleton
class Playlists @Inject constructor(
    @ApplicationContext private val context: Context,
    private val library: Library,
) : AccountPlaylists {
    private val account = FlowAccount.get(context)

    override fun privacyLabel(privacy: PlaylistPrivacy) = R.string.rulla_account_private

    /** Watch later only: the save sheet of Flow adds to it through this. The library can not read the other choices. */
    override suspend fun choicesFor(videoId: String, music: Boolean): Result<List<AccountPlaylistChoice>>? {
        if (music || account.currentKey() == null) return null
        val contains = library.holdsWatchLater(videoId) ?: return null
        val title = context.getString(R.string.watch_later)
        return Result.success(listOf(AccountPlaylistChoice("WL", title, PlaylistPrivacy.PRIVATE, contains)))
    }

    override suspend fun setSaved(playlistId: String, videoId: String, saved: Boolean): Boolean {
        val done = account.attempt(R.string.rulla_account_change_failed) { setInPlaylist(playlistId, videoId, saved) } != null
        if (done) library.changed(AccountList.WATCH_LATER)
        return done
    }

    override suspend fun setInLibrary(playlistId: String, saved: Boolean): Boolean {
        account.tell(R.string.rulla_account_playlist_fixed)
        return false
    }
}
