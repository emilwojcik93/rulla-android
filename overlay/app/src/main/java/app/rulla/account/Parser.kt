// SPDX-License-Identifier: GPL-3.0-or-later
// Follows MediaServiceCore (MIT): see assets/rulla/NOTICE-account.txt.
package app.rulla.account

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLDecoder
import java.util.Base64

/** Reads the answers of `browse` to a television: the first page and the continuations. */
internal object Parser {
    fun page(root: JsonObject?): Page {
        val shelves = mutableListOf<Shelf>()
        var more: String? = null

        fun list(node: JsonElement?, key: String) {
            if (node == null) return
            val items = node.list(key).mapNotNull(::item)
            if (items.isNotEmpty()) shelves += Shelf(null, items)
            more = more ?: next(node)
        }

        fun rows(node: JsonElement?) {
            if (node == null) return
            node.list("contents").forEach { entry -> shelf(entry.obj("shelfRenderer"))?.let { shelves += it } }
            more = more ?: next(node)
        }

        fun surface(content: JsonElement?) {
            rows(content.obj("sectionListRenderer"))
            list(content.obj("gridRenderer"), "items")
            list(content.obj("twoColumnRenderer", "rightColumn", "playlistVideoListRenderer"), "contents")
        }

        val content = root.obj("contents", "tvBrowseRenderer", "content")
        surface(content.obj("tvSurfaceContentRenderer", "content"))
        subscriptionTabs(root).firstOrNull()?.let { surface(it.obj("content", "tvSurfaceContentRenderer", "content")) }

        val next = root.obj("continuationContents")
        rows(next.obj("sectionListContinuation"))
        list(next.obj("gridContinuation"), "items")
        list(next.obj("horizontalListContinuation"), "items")
        list(next.obj("playlistVideoListContinuation"), "contents")
        surface(next.obj("tvSurfaceContentContinuation", "content"))

        return Page(shelves, more)
    }

    /** The subscriptions page has a column of tabs: the feed first, then one for each channel. */
    private fun subscriptionTabs(root: JsonObject?): List<JsonObject> =
        root.list("contents", "tvBrowseRenderer", "content", "tvSecondaryNavRenderer", "sections")
            .flatMap { it.list("tvSecondaryNavSectionRenderer", "tabs") }
            .mapNotNull { it.obj("tabRenderer") ?: it.obj("expandableTabRenderer") }

    /** The tabs at the side, one for each channel as a rule. */
    fun tabs(root: JsonObject?): List<JsonObject> =
        root.objects().mapNotNull { it.obj("tabRenderer") ?: it.obj("expandableTabRenderer") }.toList()

    /**
     * The channels of an answer. Televisions do not all get the same shape, so there are some ways to read it; the
     * first that finds a channel counts. "browseId": the address of a tab, or tiles of channels. "params": the id is
     * packed into the parameters of the tab. "fields": it stands elsewhere in the tab.
     */
    fun channels(root: JsonObject?): Pair<List<Item.Channel>, String> {
        val tabs = tabs(root)
        val tiles = root.objects().filter { it.isChannelTile() }.mapNotNull { item(it) as? Item.Channel }.toList()
        val ways = listOf<Pair<String, (JsonObject) -> String?>>(
            "browseId" to { tab -> strings(tab.obj("endpoint"), "browseId").firstOrNull { it.startsWith("UC") } },
            "params" to { tab -> strings(tab.obj("endpoint"), "params").firstNotNullOfOrNull(::packed) },
            "fields" to { tab -> strings(tab, null).firstOrNull { CHANNEL_ID.matches(it) } },
        )
        for ((way, id) in ways) {
            val found = tabs.mapNotNull { tab ->
                val name = tab.text("title") ?: tab.label("title") ?: return@mapNotNull null
                id(tab)?.let { Item.Channel(it, name, picture(tab.obj("thumbnail"))) }
            }
            val all = (found + if (way == "browseId") tiles else emptyList()).filter { it.id.startsWith("UC") }
            if (all.isNotEmpty()) return all.distinctBy { it.id } to way
        }
        return emptyList<Item.Channel>() to "none"
    }

    /** The answer of `guide`: the section of the subscriptions, with its folded rest. */
    fun guide(root: JsonObject?): List<Item.Channel> = root.objects()
        .mapNotNull { it.obj("guideSubscriptionsSectionRenderer") }
        .flatMap { section -> section.objects().mapNotNull { it.obj("guideEntryRenderer") } }
        .mapNotNull { entry ->
            val id = strings(entry.obj("navigationEndpoint"), "browseId").firstOrNull { it.startsWith("UC") }
            val name = entry.label("formattedTitle") ?: entry.label("title")
            if (id == null || name == null) null else Item.Channel(id, name, picture(entry.obj("thumbnail")))
        }
        .distinctBy { it.id }
        .toList()

    fun guideEntries(root: JsonObject?): Int = root.objects().count { it.obj("guideEntryRenderer") != null }

    /** The channels of the films of an answer: only those that have something new. */
    fun channelsOfFilms(root: JsonObject?): List<Item.Channel> = root.objects()
        .filter { it.obj("tileRenderer") != null }
        .mapNotNull { item(it) as? Item.Video }
        .mapNotNull { film ->
            val id = film.channelId?.takeIf { it.startsWith("UC") }
            val name = film.channelName
            if (id == null || name == null) null else Item.Channel(id, name, null)
        }
        .distinctBy { it.id }
        .toList()

    /**
     * The shape of the tabs, for the log: numbers, names of JSON keys and addresses of YouTube's own pages ("FE...").
     * Never another value.
     */
    fun report(root: JsonObject?): String {
        val tabs = tabs(root)
        val keys = linkedSetOf<String>()
        val own = linkedSetOf<String>()
        val kinds = IntArray(4)
        var params = 0
        var packed = 0
        for (tab in tabs) {
            val endpoint = tab.obj("endpoint")
            endpoint?.forEach { (name, value) ->
                val inner = (value as? JsonObject)?.keys.orEmpty().filter { WORD.matches(it) }
                if (WORD.matches(name)) keys += if (inner.isEmpty()) name else "$name(${inner.joinToString(" ")})"
            }
            val id = strings(endpoint, "browseId").firstOrNull()
            kinds[
                when {
                    id == null -> 3
                    id.startsWith("UC") -> 0
                    id.startsWith("FE") -> 1
                    else -> 2
                },
            ]++
            if (id != null && OWN.matches(id)) own += id
            val packs = strings(endpoint, "params").toList()
            if (packs.isNotEmpty()) params++
            if (packs.any { packed(it) != null }) packed++
        }
        return "tabs ${tabs.size}, first endpoint keys [${keys.take(12).joinToString(", ")}], " +
            "browseId kinds {UC:${kinds[0]}, FE:${kinds[1]}, other:${kinds[2]}, none:${kinds[3]}} " +
            "${own.take(3).joinToString(" ")}, params $params, params with UC $packed, " +
            "tiles with a channel ${channelsOfFilms(root).size}"
    }

    /** All texts under [node], or those of one key. */
    private fun strings(node: JsonElement?, key: String?): Sequence<String> = node.objects().flatMap { inner ->
        inner.entries.asSequence().filter { key == null || it.key == key }
            .mapNotNull { (_, value) -> (value as? JsonPrimitive)?.takeIf { it.isString }?.content }
    }

    /** The id of a channel inside the packed parameters of an address (base64 of a binary record). */
    private fun packed(params: String): String? = try {
        val text = URLDecoder.decode(params, "UTF-8").replace('+', '-').replace('/', '_').trimEnd('=')
        PACKED_ID.find(String(Base64.getUrlDecoder().decode(text), Charsets.ISO_8859_1))?.value
    } catch (e: IllegalArgumentException) {
        null
    }

    private val CHANNEL_ID = Regex("UC[A-Za-z0-9_-]{22}")
    private val PACKED_ID = Regex("UC[A-Za-z0-9_-]{22}")
    private val WORD = Regex("[A-Za-z]{1,60}")
    private val OWN = Regex("FE[A-Za-z_]{1,40}")

    private fun JsonElement?.isChannelTile() = text("tileRenderer", "contentType") == "TILE_CONTENT_TYPE_CHANNEL"

    /** The continuations of the lists of channels in this answer: more tiles, or more tabs. */
    fun moreChannels(root: JsonObject?): List<String> = root.objects()
        .filter { node -> node.list("tabs").isNotEmpty() || node.list("items").any { it.isChannelTile() } }
        .mapNotNull { next(it) }
        .toList()

    /** How many places of the answer can hold channels: tabs and rows. */
    fun places(root: JsonObject?): Int = root.objects()
        .sumOf { it.list("tabs").size + if (it.list("items").isEmpty()) 0 else 1 }

    /** Only the names of the kinds of the answer, for the log: nothing of the account. */
    fun kinds(root: JsonObject?): String {
        val renderers = root.objects().flatMap { it.keys }.filter { KIND.matches(it) }
        val tiles = root.objects().mapNotNull { it.text("contentType") }.filter { TILE.matches(it) }
        return (renderers + tiles).distinct().take(30).joinToString(" ")
    }

    private val KIND = Regex("[a-zA-Z]{1,60}Renderer")
    private val TILE = Regex("TILE_CONTENT_TYPE_[A-Z_]{1,30}")

    private fun shelf(renderer: JsonObject?): Shelf? {
        if (renderer == null) return null
        val list = renderer.obj("content", "horizontalListRenderer") ?: renderer.obj("content", "gridRenderer")
        val items = list.list("items").mapNotNull(::item)
        if (items.isEmpty()) return null
        val header = renderer.obj("headerRenderer", "shelfHeaderRenderer")
        val title = renderer.label("title")
            ?: header.label("title")
            ?: header.label("avatarLockup", "avatarLockupRenderer", "title")
        return Shelf(title, items, next(list))
    }

    private fun next(node: JsonElement?): String? =
        node.list("continuations").firstNotNullOfOrNull { it.text("nextContinuationData", "continuation") }

    private fun item(wrapper: JsonElement): Item? {
        val tile = wrapper.obj("tileRenderer") ?: return null
        val meta = tile.obj("metadata", "tileMetadataRenderer")
        val header = tile.obj("header", "tileHeaderRenderer")
        val title = meta.label("title") ?: return null
        val select = tile.obj("onSelectCommand")
        val picture = picture(header.obj("thumbnail"))
        val lines = meta.list("lines").map { line ->
            line.list("lineRenderer", "items").mapNotNull { it.label("lineItemRenderer", "text") }.joinToString(" ")
        }.filter { it.isNotBlank() }
        val videoId = select.text("watchEndpoint", "videoId") ?: select.text("reelWatchEndpoint", "videoId")
        val browseId = select.text("browseEndpoint", "browseId")
        return when (tile.text("contentType")) {
            "TILE_CONTENT_TYPE_CHANNEL" -> browseId?.let { Item.Channel(it, title, picture) }
            "TILE_CONTENT_TYPE_PLAYLIST" -> {
                val id = select.text("watchEndpoint", "playlistId")
                    ?: select.text("watchPlaylistEndpoint", "playlistId")
                    ?: browseId?.removePrefix("VL")
                    ?: tile.text("contentId")
                // the number stands in a line of the tile or over its picture
                val labels = lines + header.list("thumbnailOverlays").mapNotNull {
                    it.label("thumbnailOverlayTimeStatusRenderer", "text")
                        ?: it.label("thumbnailOverlayBottomPanelRenderer", "text")
                }
                id?.let { Item.Playlist(it, title, picture, lines.joinToString(" · ").ifEmpty { null }, count(labels)) }
            }
            "TILE_CONTENT_TYPE_VIDEO", null -> videoId?.let { id ->
                val overlays = header.list("thumbnailOverlays")
                val status = overlays.firstNotNullOfOrNull { it.obj("thumbnailOverlayTimeStatusRenderer") }
                val style = status.text("style")
                Item.Video(
                    id = id,
                    title = title,
                    channelName = lines.firstOrNull(),
                    // the channel stands in a line of the tile or in its menu
                    channelId = tile.objects().mapNotNull { it.text("browseEndpoint", "browseId") }
                        .firstOrNull { it.startsWith("UC") },
                    thumbnailUrl = picture,
                    durationSeconds = seconds(status.label("text")),
                    info = lines.drop(1).joinToString(" · ").ifEmpty { null },
                    isLive = style == "LIVE",
                    isUpcoming = style == "UPCOMING",
                    isShort = style == "SHORTS" || tile.text("style") == "TILE_STYLE_YTLR_SHORTS" ||
                        select.obj("reelWatchEndpoint") != null,
                    percentWatched = overlays.firstNotNullOfOrNull {
                        it.long("thumbnailOverlayResumePlaybackRenderer", "percentDurationWatched")
                    }?.toInt()?.coerceIn(0, 100),
                )
            }
            else -> null
        }
    }

    /** "12 videos", "1 video": only with its word, so that no date or number of views counts. */
    private fun count(labels: List<String>): Int? = labels.firstNotNullOfOrNull { label ->
        COUNT.find(label)?.groupValues?.get(1)?.filter(Char::isDigit)?.toIntOrNull()
    }

    private val COUNT = Regex("""(?<![\p{L}\d])(\d{1,3}(?:[ \u00a0\u202f.,]\d{3})*|\d+)[ \u00a0]videos?(?!\p{L})""", RegexOption.IGNORE_CASE)

    private fun picture(node: JsonElement?): String? =
        node.list("thumbnails").lastOrNull().text("url")?.let { if (it.startsWith("//")) "https:$it" else it }

    private fun seconds(text: String?): Int? {
        val parts = text?.split(':') ?: return null
        if (parts.size !in 2..3) return null
        return parts.fold(0) { total, part -> total * 60 + (part.trim().toIntOrNull() ?: return null) }
    }

    fun profile(root: JsonObject?): Profile? {
        val accounts = root.objects().mapNotNull { it.obj("accountItem") }.toList()
        val account = accounts.firstOrNull { it.text("isSelected") == "true" } ?: accounts.firstOrNull()
        val name = account.label("accountName") ?: return null
        return Profile(name, picture(account.obj("accountPhoto")))
    }
}
