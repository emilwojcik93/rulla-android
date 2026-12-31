// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.account

import android.content.Context
import app.rulla.account.Item
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.aedev.flow.R
import io.github.aedev.flow.data.account.AccountFeedUnavailable
import io.github.aedev.flow.data.account.AccountFeeds
import io.github.aedev.flow.innertube.pages.HomePage
import io.github.aedev.flow.innertube.pages.WebGridPage
import io.github.aedev.flow.innertube.pages.reel.ReelSequencePage
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/** The home page of the account. A television has no row of Shorts and no YouTube Music. */
@Singleton
class Feeds @Inject constructor(@ApplicationContext context: Context) : AccountFeeds {
    private val account = FlowAccount.get(context)

    override val homeLabel = R.string.rulla_account_home
    // A real text: without the hook account-music-home the settings offer the choice, and the home of Flow shows.
    override val musicHomeLabel = R.string.rulla_account_home
    override val accountKey: Flow<String?> = account.keys

    override suspend fun currentAccountKey() = account.currentKey()

    override suspend fun homePage(continuation: String?): Result<WebGridPage> {
        // no message here: Flow shows the one that the failure carries, and its own feed
        val page = account.attempt(0) { home(continuation) }
            ?: return Result.failure(AccountFeedUnavailable(R.string.rulla_account_list_failed))
        val rows = page.shelves.flatMap { shelf -> shelf.items.filterIsInstance<Item.Video>().map { shelf.title to it } }
        return Result.success(
            WebGridPage(
                items = rows.map { it.second.toFeedItem() },
                continuation = page.continuation,
                sections = rows.map { it.first },
            ),
        )
    }

    override suspend fun shortsPage(sequenceParams: String?): Result<ReelSequencePage> =
        Result.failure(UnsupportedOperationException())

    override suspend fun musicHome(continuation: String?, params: String?): Result<HomePage> =
        Result.failure(UnsupportedOperationException())
}
