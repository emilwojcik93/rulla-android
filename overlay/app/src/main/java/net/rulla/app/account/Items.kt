// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.account

import app.rulla.account.Item
import io.github.aedev.flow.data.model.Video
import io.github.aedev.flow.innertube.pages.renderer.FeedItem

/** The types of the library as those of Flow. */
internal fun Item.Video.toFlow() = Video(
    id = id,
    title = title,
    channelName = channelName.orEmpty(),
    channelId = channelId.orEmpty(),
    thumbnailUrl = thumbnailUrl ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg",
    duration = durationSeconds ?: 0,
    viewCount = 0,
    uploadDate = info.orEmpty(), // views and age in one text, as YouTube words them
    timestamp = 0,
    isLive = isLive,
    isUpcoming = isUpcoming,
    isShort = isShort,
)

internal fun Item.Video.toFeedItem(): FeedItem =
    if (isShort) FeedItem.ShortItem(toFlow()) else FeedItem.VideoItem(toFlow())
