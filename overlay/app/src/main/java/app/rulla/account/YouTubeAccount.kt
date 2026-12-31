// SPDX-License-Identifier: GPL-3.0-or-later
// Follows MediaServiceCore (MIT): see assets/rulla/NOTICE-account.txt.
package app.rulla.account

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.SecureRandom
import java.util.Locale

/** The lists and actions of the signed-in account. All functions throw [AccountException]. */
class YouTubeAccount(
    private val http: OkHttpClient,
    private val auth: Auth,
    private val endpoints: Endpoints = Endpoints(),
    private val language: String = "en",
    private val country: String = "US",
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** The number of the player script, which the player request of YouTube carries; null if it is not known. */
    private val signatureTimestamp: suspend () -> Int? = { null },
) {
    private var visitorData: String? = null

    suspend fun home(continuation: String? = null): Page = list("default", continuation)

    /** More of any [Page] or [Shelf]. */
    suspend fun more(continuation: String): Page =
        Parser.page(call("browse") { put("continuation", continuation) })

    /** All channels: each list of them is followed to its end. */
    suspend fun subscriptions(): Subscriptions {
        val root = browse("FEsubscriptions")
        val answers = mutableListOf(root)
        val channels = LinkedHashMap<String, Item.Channel>()
        var (found, by) = Parser.channels(root)
        found.forEach { channels[it.id] = it }
        val waiting = ArrayDeque(Parser.moreChannels(root))
        var asked = 0
        while (waiting.isNotEmpty() && asked++ < MOST_PAGES) {
            val next = next(waiting.removeFirst())
            val (more, way) = Parser.channels(next)
            if (channels.isEmpty() && more.isNotEmpty()) by = way
            more.forEach { channels.putIfAbsent(it.id, it) }
            waiting += Parser.moreChannels(next)
        }
        var guide = "not asked"
        if (channels.isEmpty()) {
            // a television that gets no tabs may still get the guide
            try {
                val answer = call("guide") { }
                guide = "${Parser.guideEntries(answer)} entries"
                Parser.guide(answer).forEach { channels[it.id] = it }
                if (channels.isNotEmpty()) by = "guide"
            } catch (e: AccountException.Server) {
                guide = "refused ${e.status}"
            } catch (e: AccountException.BadAnswer) {
                guide = "not read"
            }
        }
        var partial = false
        if (channels.isEmpty()) {
            var token = Parser.page(root).continuation
            var pages = 0
            while (token != null && pages++ < FEED_PAGES) {
                val next = next(token)
                answers += next
                token = Parser.page(next).continuation
            }
            answers.flatMap { Parser.channelsOfFilms(it) }.forEach { channels.putIfAbsent(it.id, it) }
            partial = channels.isNotEmpty()
            if (partial) by = "videos"
        }
        return Subscriptions(
            Parser.page(root), channels.values.toList(), Parser.places(root),
            if (channels.isEmpty()) Parser.kinds(root) else "",
            by, partial, Parser.report(root) + ", guide $guide",
        )
    }

    private suspend fun next(continuation: String) = call("browse") { put("continuation", continuation) }

    suspend fun playlists(continuation: String? = null): Page = list("FEplaylist_aggregation", continuation)

    suspend fun playlist(playlistId: String, continuation: String? = null): Page =
        list("VL$playlistId", continuation)

    suspend fun watchLater(continuation: String? = null): Page = playlist(WATCH_LATER, continuation)

    suspend fun likedVideos(continuation: String? = null): Page = playlist(LIKED, continuation)

    suspend fun history(continuation: String? = null): Page = list("FEhistory", continuation)

    suspend fun profile(): Profile? = Parser.profile(
        call("account/accounts_list") {
            putJsonObject("accountReadMask") {
                put("returnOwner", true)
                put("returnBrandAccounts", true)
                put("returnPersonaAccounts", false)
            }
        },
    )

    suspend fun setLiked(videoId: String, liked: Boolean) =
        rate(if (liked) "like/like" else "like/removelike", videoId)

    suspend fun setDisliked(videoId: String, disliked: Boolean) =
        rate(if (disliked) "like/dislike" else "like/removedislike", videoId)

    suspend fun setSubscribed(channelId: String, subscribed: Boolean) {
        call(if (subscribed) "subscription/subscribe" else "subscription/unsubscribe") {
            putJsonArray("channelIds") { add(channelId) }
            put("params", "")
        }
    }

    suspend fun setInPlaylist(playlistId: String, videoId: String, inPlaylist: Boolean) {
        val answer = call("browse/edit_playlist") {
            put("playlistId", playlistId)
            putJsonArray("actions") {
                addJsonObject {
                    put("action", if (inPlaylist) "ACTION_ADD_VIDEO" else "ACTION_REMOVE_VIDEO_BY_VIDEO_ID")
                    put(if (inPlaylist) "addedVideoId" else "removedVideoId", videoId)
                }
            }
        }
        val status = answer.text("status")
        if (status != null && status != "STATUS_SUCCEEDED") throw AccountException.BadAnswer("playlist not changed")
    }

    suspend fun setInWatchLater(videoId: String, inList: Boolean) = setInPlaylist(WATCH_LATER, videoId, inList)

    private class Watch(
        val videoId: String,
        val playback: HttpUrl,
        val watchtime: HttpUrl,
        val nonce: String,
        val startedMs: Long,
        var positionSeconds: Double,
        var recorded: Boolean = false,
    )

    private val watchLock = Mutex()
    private var watch: Watch? = null
    /** The films whose position could not be reported, with the time of the last failure. */
    private val failed = HashMap<String, Long>()

    /** Forgets what belongs to the account that was signed in. */
    suspend fun reset() = watchLock.withLock {
        visitorData = null
        watch = null
        failed.clear()
    }

    /**
     * Writes the position into the history of the account. Call it some times in a minute and at pause
     * and stop. A film without a known length, such as a live stream, is not reported.
     * After a failure the same film is tried again only after [RETRY_MS], and only the first failure is thrown.
     */
    suspend fun reportPosition(videoId: String, positionMs: Long, durationMs: Long) = watchLock.withLock {
        if (durationMs <= 0) return@withLock
        val last = failed[videoId]
        if (last != null && nowMs() - last < RETRY_MS) return@withLock
        try {
            report(videoId, positionMs, durationMs)
            failed.remove(videoId)
        } catch (e: AccountException.NotSignedIn) {
            throw e
        } catch (e: AccountException) {
            failed[videoId] = nowMs()
            if (last == null) throw e
        }
    }

    private suspend fun report(videoId: String, positionMs: Long, durationMs: Long) {
        val length = durationMs / 1000.0
        var position = (positionMs / 1000.0).coerceIn(0.0, length)
        if (length - position < length * 0.05) position = length // counts as seen
        val current = watch?.takeIf { it.videoId == videoId && nowMs() - it.startedMs < RENEW_MS }
            ?: newWatch(videoId, position).also { watch = it }
        if (!current.recorded) {
            stats(current.playback, current, "len" to length, "cmt" to current.positionSeconds)
            current.recorded = true
        }
        stats(
            current.watchtime, current,
            "len" to length, "st" to current.positionSeconds, "et" to position, "cmt" to position,
        )
        current.positionSeconds = position
    }

    private suspend fun newWatch(videoId: String, position: Double): Watch {
        val random = SecureRandom()
        val nonce = String(CharArray(16) { NONCE[random.nextInt(NONCE.length)] })
        val timestamp = signatureTimestamp()
        val answer = call("player", HISTORY_CLIENT_VERSION, HISTORY_USER_AGENT) {
            put("videoId", videoId)
            put("cpn", nonce)
            putJsonObject("playbackContext") {
                putJsonObject("contentPlaybackContext") {
                    put("html5Preference", "HTML5_PREF_WANTS")
                    timestamp?.let { put("signatureTimestamp", it) }
                }
            }
        }
        fun address(name: String): HttpUrl {
            val field = "playbackTracking.$name.baseUrl"
            val text = answer.text("playbackTracking", name, "baseUrl")
                // only the names of the fields: never a value of the answer
                ?: throw AccountException.BadAnswer(
                    "no address for the history: missing $field; the answer has " +
                        answer.keys.filter { key -> key.all { it.isLetter() } }.joinToString(","),
                )
            return text.toHttpUrlOrNull()
                // the token goes only to YouTube
                ?.takeIf { it.host == endpoints.youtube.toHttpUrlOrNull()?.host || it.host.endsWith(".youtube.com") }
                ?: throw AccountException.BadAnswer("no address for the history: $field is not an address of YouTube")
        }
        // the position of an earlier part of the same film is not known: a small start counts from 0
        val start = if (position < 180) 0.0 else position
        return Watch(videoId, address("videostatsPlaybackUrl"), address("videostatsWatchtimeUrl"), nonce, nowMs(), start)
    }

    private suspend fun stats(base: HttpUrl, watch: Watch, vararg values: Pair<String, Double>) {
        val url = base.newBuilder()
            .setQueryParameter("ver", "2")
            .setQueryParameter("cpn", watch.nonce)
            .setQueryParameter("final", "1")
        values.forEach { url.setQueryParameter(it.first, String.format(Locale.ROOT, "%.3f", it.second)) }
        authorized { token -> Request.Builder().url(url.build()).header("Authorization", "Bearer $token") }
    }

    private suspend fun rate(endpoint: String, videoId: String) {
        call(endpoint) { putJsonObject("target") { put("videoId", videoId) } }
    }

    private suspend fun list(browseId: String, continuation: String?): Page =
        if (continuation != null) more(continuation) else Parser.page(browse(browseId))

    private suspend fun browse(browseId: String) = call("browse") { put("browseId", browseId) }

    private suspend fun call(
        endpoint: String,
        version: String = TV_CLIENT_VERSION,
        agent: String = TV_USER_AGENT,
        fields: JsonObjectBuilder.() -> Unit,
    ): JsonObject {
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "TVHTML5")
                    put("clientVersion", version)
                    put("clientScreen", "WATCH")
                    put("userAgent", agent)
                    putJsonObject("tvAppInfo") {
                        put("appQuality", "TV_APP_QUALITY_FULL_ANIMATION")
                        put("zylonLeftNav", true)
                    }
                    put("webpSupport", false)
                    put("animatedWebpSupport", true)
                    put("acceptLanguage", language)
                    put("acceptRegion", country)
                    put("hl", language)
                    put("gl", country)
                    visitorData?.let { put("visitorData", it) }
                }
            }
            put("racyCheckOk", true)
            put("contentCheckOk", true)
            fields()
        }.toString()
        val answer = authorized(agent) { token ->
            Request.Builder().url("${endpoints.youtube}/youtubei/v1/$endpoint")
                .header("Authorization", "Bearer $token")
                .post(body.toRequestBody("application/json".toMediaType()))
        }
        val json = answer.json() ?: throw AccountException.BadAnswer("not JSON")
        json.text("responseContext", "visitorData")?.let { visitorData = it }
        return json
    }

    /** Refreshes the token once when YouTube refuses it. */
    private suspend fun authorized(agent: String = TV_USER_AGENT, request: (String) -> Request.Builder): HttpAnswer {
        suspend fun send(token: String) = http.fetch(
            request(token)
                .header("User-Agent", agent)
                .header("Referer", "https://www.youtube.com/tv")
                .build(),
        )
        var token = auth.accessToken() ?: throw AccountException.NotSignedIn()
        var answer = send(token)
        if (answer.status == 401) {
            token = auth.accessToken(stale = token) ?: throw AccountException.NotSignedIn()
            answer = send(token)
        }
        if (!answer.ok) throw AccountException.Server(answer.status)
        return answer
    }

    companion object {
        const val WATCH_LATER = "WL"
        const val LIKED = "LL"
        private const val MOST_PAGES = 100
        private const val FEED_PAGES = 20
        private const val RENEW_MS = 30 * 60_000L
        private const val RETRY_MS = 10 * 60_000L
        private const val NONCE = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    }
}
