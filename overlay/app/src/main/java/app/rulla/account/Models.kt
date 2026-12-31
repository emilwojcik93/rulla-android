// SPDX-License-Identifier: GPL-3.0-or-later
// Follows MediaServiceCore (MIT): see assets/rulla/NOTICE-account.txt.
package app.rulla.account

sealed interface Item {
    val id: String

    class Video(
        override val id: String,
        val title: String,
        val channelName: String?,
        val channelId: String?,
        val thumbnailUrl: String?,
        val durationSeconds: Int?,
        /** Views and age, as YouTube words them. */
        val info: String?,
        val isLive: Boolean = false,
        val isUpcoming: Boolean = false,
        val isShort: Boolean = false,
        val percentWatched: Int? = null,
    ) : Item {
        override fun toString() = "Video(hidden)"
    }

    class Channel(override val id: String, val name: String, val thumbnailUrl: String?) : Item {
        override fun toString() = "Channel(hidden)"
    }

    class Playlist(
        override val id: String,
        val title: String,
        val thumbnailUrl: String?,
        val info: String?,
        /** The number of films that the tile says; null: it says none. */
        val count: Int? = null,
    ) : Item {
        override fun toString() = "Playlist(hidden)"
    }
}

/** A row of the page. [continuation] gives more items of this row. */
class Shelf(val title: String?, val items: List<Item>, val continuation: String? = null) {
    override fun toString() = "Shelf(items=${items.size})"
}

/**
 * A grid or a list is one shelf without a title. [continuation] gives more of the page: more rows of the
 * home page, or more items of a grid or list.
 */
class Page(val shelves: List<Shelf>, val continuation: String? = null) {
    val items: List<Item> get() = shelves.flatMap { it.items }
    override fun toString() = "Page(shelves=${shelves.size}, items=${items.size}, more=${continuation != null})"
}

/**
 * [places]: tabs and rows of the first answer. [kinds]: the types of the first answer, only without a channel.
 * [by]: the way that found the channels. [partial]: only the channels of the new films. [report]: the shape of the
 * tabs, for the log.
 */
class Subscriptions(
    val feed: Page,
    val channels: List<Item.Channel>,
    val places: Int = 0,
    val kinds: String = "",
    val by: String = "none",
    val partial: Boolean = false,
    val report: String = "",
) {
    override fun toString() = "Subscriptions(feed=${feed.items.size}, channels=${channels.size})"
}

class Profile(val name: String, val pictureUrl: String?) {
    override fun toString() = "Profile(hidden)"
}
