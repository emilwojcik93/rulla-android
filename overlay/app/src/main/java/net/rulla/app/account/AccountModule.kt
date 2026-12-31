// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.account

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import io.github.aedev.flow.data.account.AccountActions
import io.github.aedev.flow.data.account.AccountFeeds
import io.github.aedev.flow.data.account.AccountLibrary
import io.github.aedev.flow.data.account.AccountPlaylists
import io.github.aedev.flow.data.model.PlaylistInfo
import io.github.aedev.flow.data.model.Video

/**
 * The places of Flow for an account (AccountSeamsModule) that the sign-in with a code can fill. The others stay
 * empty, so the app behaves there as signed out.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class AccountModule {
    @Binds
    abstract fun feeds(feeds: Feeds): AccountFeeds

    @Binds
    abstract fun actions(actions: Actions): AccountActions

    @Binds
    abstract fun library(library: Library): AccountLibrary

    @Binds
    abstract fun playlists(playlists: Playlists): AccountPlaylists
}

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface AccountLists {
    fun library(): Library
}

/** For the patch in the playlist screen of Flow. */
object AccountPlaylist {
    suspend fun read(context: Context, id: String): Pair<PlaylistInfo, List<Video>>? =
        EntryPointAccessors.fromApplication(context, AccountLists::class.java).library().playlist(id)
}
