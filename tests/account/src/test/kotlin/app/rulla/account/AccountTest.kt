package app.rulla.account

import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val BROWSE = "/youtubei/v1/browse"

class AccountTest {
    private val server = StandIn()
    private var now = 1_000_000L
    private val store = MemoryTokenStore(Token("acc-1", "ref-1", Long.MAX_VALUE, "id", "sec"))
    private val account = YouTubeAccount(
        server.http, Auth(server.http, store, server.endpoints, { now }), server.endpoints, nowMs = { now },
    )

    @AfterTest
    fun stop() = server.close()

    private fun video(id: String, extra: String = "") = """
        {"tileRenderer":{"contentType":"TILE_CONTENT_TYPE_VIDEO","contentId":"$id",
          "onSelectCommand":{"watchEndpoint":{"videoId":"$id"}},
          "header":{"tileHeaderRenderer":{"thumbnail":{"thumbnails":[{"url":"//img/small"},{"url":"//img/big"}]},
            "thumbnailOverlays":[{"thumbnailOverlayTimeStatusRenderer":{"style":"DEFAULT","text":{"simpleText":"1:02:03"}}},
              {"thumbnailOverlayResumePlaybackRenderer":{"percentDurationWatched":40}}]}},
          "metadata":{"tileMetadataRenderer":{"title":{"simpleText":"Invented film $id"},"lines":[
            {"lineRenderer":{"items":[{"lineItemRenderer":{"text":{"runs":[{"text":"Invented channel",
              "navigationEndpoint":{"browseEndpoint":{"browseId":"UCinvented"}}}]}}}]}},
            {"lineRenderer":{"items":[{"lineItemRenderer":{"text":{"simpleText":"12 views"}}},
              {"lineItemRenderer":{"text":{"simpleText":"1 day ago"}}}]}}]}}$extra}}"""

    private val playlistTile = """
        {"tileRenderer":{"contentType":"TILE_CONTENT_TYPE_PLAYLIST","onSelectCommand":{"browseEndpoint":{"browseId":"VLPLinvented"}},
          "metadata":{"tileMetadataRenderer":{"title":{"runs":[{"text":"Invented list"}]}}}}}"""

    private val channelTile = """
        {"tileRenderer":{"contentType":"TILE_CONTENT_TYPE_CHANNEL","onSelectCommand":{"browseEndpoint":{"browseId":"UCother"}},
          "metadata":{"tileMetadataRenderer":{"title":{"simpleText":"Invented person"}}}}}"""

    /** Things that the parser does not know, or that lack a needed field. */
    private val junk = """{"gridButtonRenderer":{}},{"tileRenderer":{}},{"tileRenderer":"text"},null,7,
        {"tileRenderer":{"contentType":"TILE_CONTENT_TYPE_NEW","metadata":{"tileMetadataRenderer":{"title":{"simpleText":"x"}}}}},
        {"tileRenderer":{"metadata":{"tileMetadataRenderer":{"title":{"simpleText":"no id"}}}}}"""

    private fun more(token: String) = """"continuations":[{"nextContinuationData":{"continuation":"$token"}}]"""

    private fun surface(content: String) =
        """{"contents":{"tvBrowseRenderer":{"content":{"tvSurfaceContentRenderer":{"content":$content}}}}}"""

    private fun next(content: String) = """{"continuationContents":$content}"""

    @Test
    fun homeWithShelvesAndBothContinuations() = runBlocking {
        server.on(
            BROWSE,
            Reply(
                surface(
                    """{"sectionListRenderer":{"contents":[
                    {"feedNudgeRenderer":{}},
                    {"shelfRenderer":{"title":{"runs":[{"text":"Invented row"}]},"content":{"horizontalListRenderer":{
                      "items":[${video("v1")},$junk,$playlistTile,$channelTile],${more("row-more")}}}}},
                    {"shelfRenderer":{"headerRenderer":{"shelfHeaderRenderer":{"avatarLockup":{"avatarLockupRenderer":
                      {"title":{"runs":[{"text":"Second row"}]}}}}},"content":{"horizontalListRenderer":{"items":[${video("v2")}]}}}},
                    {"shelfRenderer":{"content":{"horizontalListRenderer":{"items":[$junk]}}}}
                    ],${more("page-more")}}}""",
                ),
            ),
            Reply(next("""{"sectionListContinuation":{"contents":[{"shelfRenderer":{"content":{"horizontalListRenderer":{"items":[${video("v3")}]}}}}]}}""")),
            Reply(next("""{"horizontalListContinuation":{"items":[${video("v4")}],${more("row-more-2")}}}""")),
        )
        val page = account.home()
        assertEquals("page-more", page.continuation)
        assertEquals(listOf("Invented row", "Second row"), page.shelves.map { it.title })
        assertEquals(listOf("v1", "PLinvented", "UCother", "v2"), page.items.map { it.id })
        assertEquals("row-more", page.shelves[0].continuation)

        val film = page.items[0] as Item.Video
        assertEquals("Invented film v1", film.title)
        assertEquals("Invented channel", film.channelName)
        assertEquals("UCinvented", film.channelId)
        assertEquals("https://img/big", film.thumbnailUrl)
        assertEquals(3723, film.durationSeconds)
        assertEquals("12 views 1 day ago", film.info?.replace(" · ", " "))
        assertEquals(40, film.percentWatched)

        assertEquals(listOf("v3"), account.home(page.continuation).items.map { it.id })
        val row = account.more("row-more")
        assertEquals(listOf("v4"), row.items.map { it.id })
        assertEquals("row-more-2", row.continuation)

        val sent = server.requests(BROWSE)
        assertEquals("Bearer acc-1", sent[0].auth)
        assertTrue("\"clientName\":\"TVHTML5\"" in sent[0].body && "\"browseId\":\"default\"" in sent[0].body)
        assertTrue("\"continuation\":\"page-more\"" in sent[1].body)
    }

    @Test
    fun subscriptionsFeedAndChannels() = runBlocking {
        fun tab(id: String, title: String, content: String = "") =
            """{"tabRenderer":{"title":"$title","endpoint":{"browseEndpoint":{"browseId":"$id"}},
               "thumbnail":{"thumbnails":[{"url":"https://img/$id"}]}$content}}"""
        val feed = ""","content":{"tvSurfaceContentRenderer":{"content":{"gridRenderer":{"items":[${video("s1")}],${more("feed-more")}}}}}"""
        server.on(
            BROWSE,
            """{"contents":{"tvBrowseRenderer":{"content":{"tvSecondaryNavRenderer":{"sections":[{"tvSecondaryNavSectionRenderer":{"tabs":[
              ${tab("FEsubscriptions", "All", feed)},${tab("UCa", "Channel A")},{"unknownTab":{}},${tab("UCb", "Channel B")}]}}]}}}}}""",
        )
        val result = account.subscriptions()
        assertEquals(listOf("s1"), result.feed.items.map { it.id })
        assertEquals("feed-more", result.feed.continuation)
        assertEquals(listOf("UCa", "UCb"), result.channels.map { it.id })
        assertEquals("Channel A", result.channels[0].name)

        server.on(BROWSE, next("""{"gridContinuation":{"items":[${video("s2")}]}}"""))
        val more = account.more("feed-more")
        assertEquals(listOf("s2"), more.items.map { it.id })
        assertNull(more.continuation)
    }

    private fun counted(id: String, line: String, overlay: String = "") = """
        {"tileRenderer":{"contentType":"TILE_CONTENT_TYPE_PLAYLIST","onSelectCommand":{"browseEndpoint":{"browseId":"VL$id"}},
          "header":{"tileHeaderRenderer":{"thumbnailOverlays":[{"thumbnailOverlayTimeStatusRenderer":{"text":{"simpleText":"$overlay"}}}]}},
          "metadata":{"tileMetadataRenderer":{"title":{"simpleText":"Invented list"},"lines":[
            {"lineRenderer":{"items":[{"lineItemRenderer":{"text":{"simpleText":"$line"}}}]}}]}}}}"""

    @Test
    fun theNumberOfFilmsOfAPlaylist() = runBlocking {
        val tiles = listOf(
            counted("a", "12 videos"),
            counted("b", "Private", "1 234 videos"),
            counted("c", "1 video"),
            counted("d", "Updated 3 days ago"),
            counted("e", "1,204 views"),
            playlistTile,
        ).joinToString(",")
        server.on(BROWSE, surface("""{"gridRenderer":{"items":[$tiles]}}"""))
        val counts = account.playlists().items.map { (it as Item.Playlist).count }
        assertEquals(listOf(12, 1234, 1, null, null, null), counts)
    }

    @Test
    fun playlistsWatchLaterHistory() = runBlocking {
        server.on(BROWSE, surface("""{"gridRenderer":{"items":[$playlistTile,$junk],${more("g")}}}"""))
        assertEquals(listOf("PLinvented"), account.playlists().items.map { it.id })

        server.on(
            BROWSE,
            Reply(surface("""{"twoColumnRenderer":{"rightColumn":{"playlistVideoListRenderer":{"contents":[${video("w1")}],${more("w-more")}}}}}""")),
            Reply(next("""{"playlistVideoListContinuation":{"contents":[${video("w2")}]}}""")),
        )
        val later = account.watchLater()
        assertEquals(listOf("w1"), later.items.map { it.id })
        assertEquals(listOf("w2"), account.watchLater(later.continuation).items.map { it.id })
        assertTrue("\"browseId\":\"VLWL\"" in server.requests(BROWSE)[1].body)

        server.on(BROWSE, surface("""{"gridRenderer":{"items":[${video("h1")}]}}"""))
        assertEquals(listOf("h1"), account.history().items.map { it.id })
        assertTrue("\"browseId\":\"FEhistory\"" in server.requests(BROWSE).last().body)
    }

    private fun channelTile(id: String) = """
        {"tileRenderer":{"contentType":"TILE_CONTENT_TYPE_CHANNEL","onSelectCommand":{"browseEndpoint":{"browseId":"$id"}},
          "metadata":{"tileMetadataRenderer":{"title":{"simpleText":"Invented $id"}}}}}"""

    private fun tab(id: String) =
        """{"tabRenderer":{"title":"Invented $id","endpoint":{"browseEndpoint":{"browseId":"$id"}}}}"""

    @Test
    fun allChannelsFromTabsAtTheSide() = runBlocking {
        server.on(
            BROWSE,
            """{"contents":{"tvBrowseRenderer":{"content":{"tvSecondaryNavRenderer":{"sections":[
                {"tvSecondaryNavSectionRenderer":{"tabs":[${tab("UCa")},{"expandableTabRenderer":
                  {"title":"More","endpoint":{"browseEndpoint":{"browseId":"FEx"}},"items":[${tab("UCb")}]}}]}}]}}}}}""",
        )
        val found = account.subscriptions()
        assertEquals(listOf("UCa", "UCb"), found.channels.map { it.id })
        assertEquals("", found.kinds)
    }

    @Test
    fun allChannelsFromAGridToItsEnd() = runBlocking {
        server.on(
            BROWSE,
            Reply(surface("""{"gridRenderer":{"items":[${channelTile("UCa")}],${more("c1")}}}""")),
            Reply(next("""{"gridContinuation":{"items":[${channelTile("UCb")}],${more("c2")}}}""")),
            Reply(next("""{"gridContinuation":{"items":[${channelTile("UCc")}]}}""")),
        )
        assertEquals(listOf("UCa", "UCb", "UCc"), account.subscriptions().channels.map { it.id })
        assertEquals(3, server.requests(BROWSE).size)
    }

    @Test
    fun anAnswerWithoutChannelsNamesOnlyItsKinds() = runBlocking {
        server.on("/youtubei/v1/guide", "{}")
        server.on(BROWSE, surface("""{"gridRenderer":{"items":[{"tileRenderer":{"contentType":"TILE_CONTENT_TYPE_VIDEO",
            "onSelectCommand":{"watchEndpoint":{"videoId":"secret"}},
            "metadata":{"tileMetadataRenderer":{"title":{"simpleText":"Invented"}}}}}]}}"""))
        val found = account.subscriptions()
        assertTrue(found.channels.isEmpty())
        assertTrue("gridRenderer" in found.kinds && "TILE_CONTENT_TYPE_VIDEO" in found.kinds)
        assertTrue("secret" !in found.kinds && "Invented" !in found.kinds)
    }

    private val invented = "UCinventedchannel1234567"

    private fun side(tabs: String) =
        """{"contents":{"tvBrowseRenderer":{"content":{"tvSecondaryNavRenderer":{"sections":[
            {"tvSecondaryNavSectionRenderer":{"tabs":[$tabs]}}]}}}}}"""

    private fun packedTab(params: String) =
        """{"tabRenderer":{"title":"Invented person","endpoint":{"browseEndpoint":
            {"browseId":"FEsubscriptions","params":"$params"}}}}"""

    @Test
    fun channelFromThePackedParameters() = runBlocking {
        val params = java.util.Base64.getUrlEncoder().encodeToString(("\u0012\u0018" + invented + "\u0001").toByteArray())
            .replace("=", "%3D")
        server.on(BROWSE, side(packedTab(params)))
        val found = account.subscriptions()
        assertEquals(listOf(invented), found.channels.map { it.id })
        assertEquals("params", found.by)
        assertTrue("params with UC 1" in found.report && "browseEndpoint(browseId params)" in found.report)
        assertTrue("FE:1" in found.report && "FEsubscriptions" in found.report)
        assertTrue("Invented" !in found.report && invented !in found.report && params !in found.report)
    }

    @Test
    fun channelFromANestedCommandAndFromAField() = runBlocking {
        server.on(BROWSE, side("""{"tabRenderer":{"title":"a","endpoint":{"commandExecutorCommand":{"commands":[
            {"browseEndpoint":{"browseId":"$invented"}}]}}}}"""))
        assertEquals("browseId", account.subscriptions().by)
        server.on(BROWSE, side("""{"tabRenderer":{"title":"a","trackingId":"$invented"}}"""))
        val found = account.subscriptions()
        assertEquals("fields", found.by)
        assertEquals(listOf(invented), found.channels.map { it.id })
    }

    @Test
    fun channelFromTheGuide() = runBlocking {
        server.on(BROWSE, side(packedTab("x")))
        server.on("/youtubei/v1/guide", """{"items":[{"guideSubscriptionsSectionRenderer":{"items":[
            {"guideCollapsibleEntryRenderer":{"expandableItems":[{"guideEntryRenderer":{"formattedTitle":{"simpleText":"a"},
              "navigationEndpoint":{"browseEndpoint":{"browseId":"$invented"}}}}]}}]}}]}""")
        val found = account.subscriptions()
        assertEquals("guide", found.by)
        assertEquals(listOf(invented), found.channels.map { it.id })
    }

    @Test
    fun onlyTheChannelsOfTheNewFilms() = runBlocking {
        server.on(BROWSE, surface("""{"gridRenderer":{"items":[${video("v1")}]}}"""))
        server.on("/youtubei/v1/guide", Reply("{}", 400))
        val found = account.subscriptions()
        assertTrue(found.partial)
        assertEquals("videos", found.by)
        assertEquals(listOf("UCinvented"), found.channels.map { it.id })
        assertTrue("guide refused 400" in found.report)
    }

    @Test
    fun emptyAndStrangeAnswersGiveAnEmptyPage() = runBlocking {
        for (answer in listOf("{}", """{"contents":[]}""", """{"contents":{"tvBrowseRenderer":7}}""", """{"continuationContents":"x"}""")) {
            server.on(BROWSE, answer)
            assertTrue(account.home().items.isEmpty())
            assertTrue(account.subscriptions().channels.isEmpty())
        }
        server.on(BROWSE, "<html>")
        assertFailsWith<AccountException.BadAnswer> { account.home() }
        server.on(BROWSE, Reply("{}", 500))
        assertFailsWith<AccountException.Server> { account.home() }
        Unit
    }

    @Test
    fun refusedTokenIsRefreshedOnce() = runBlocking {
        server.on(BROWSE, Reply("{}", 401), Reply("{}"))
        server.on("/o/oauth2/token", """{"access_token":"acc-2","expires_in":3600}""")
        account.home()
        assertEquals(listOf("Bearer acc-1", "Bearer acc-2"), server.requests(BROWSE).map { it.auth })
    }

    @Test
    fun withoutAccountNothingIsSent() = runBlocking {
        store.clear()
        assertFailsWith<AccountException.NotSignedIn> { account.home() }
        assertTrue(server.seen.isEmpty())
    }

    @Test
    fun actions() = runBlocking {
        val paths = listOf(
            "like/like", "like/removelike", "like/dislike", "subscription/subscribe", "subscription/unsubscribe",
        )
        paths.forEach { server.on("/youtubei/v1/$it", "{}") }
        server.on("/youtubei/v1/browse/edit_playlist", """{"status":"STATUS_SUCCEEDED"}""")
        account.setLiked("v1", true)
        account.setLiked("v1", false)
        account.setDisliked("v1", true)
        account.setSubscribed("UCa", true)
        account.setSubscribed("UCa", false)
        paths.forEach { assertEquals(1, server.requests("/youtubei/v1/$it").size, it) }
        assertTrue("\"target\":{\"videoId\":\"v1\"}" in server.requests("/youtubei/v1/like/like").single().body)
        assertTrue("\"channelIds\":[\"UCa\"]" in server.requests("/youtubei/v1/subscription/subscribe").single().body)

        account.setInWatchLater("v1", true)
        account.setInWatchLater("v1", false)
        val edits = server.requests("/youtubei/v1/browse/edit_playlist").map { it.body }
        assertTrue("\"playlistId\":\"WL\"" in edits[0] && "\"addedVideoId\":\"v1\"" in edits[0])
        assertTrue("ACTION_REMOVE_VIDEO_BY_VIDEO_ID" in edits[1] && "\"removedVideoId\":\"v1\"" in edits[1])

        server.on("/youtubei/v1/browse/edit_playlist", """{"status":"STATUS_FAILED"}""")
        assertFailsWith<AccountException.BadAnswer> { account.setInWatchLater("v1", true) }
        Unit
    }

    @Test
    fun watchedPosition() = runBlocking {
        server.on(
            "/youtubei/v1/player",
            """{"playbackTracking":{"videostatsPlaybackUrl":{"baseUrl":"${server.url}/api/stats/playback?ei=E&docid=v1"},
               "videostatsWatchtimeUrl":{"baseUrl":"${server.url}/api/stats/watchtime?ei=E&docid=v1"}}}""",
        )
        server.on("/api/stats/playback", Reply("", 204))
        server.on("/api/stats/watchtime", Reply("", 204))
        account.reportPosition("v1", 10_000, 600_000)
        account.reportPosition("v1", 40_000, 600_000)
        account.reportPosition("v1", 590_000, 600_000)

        assertEquals(1, server.requests("/youtubei/v1/player").size)
        val record = server.requests("/api/stats/playback").single()
        val times = server.requests("/api/stats/watchtime")
        assertEquals("GET", record.method)
        assertEquals("Bearer acc-1", record.auth)
        assertEquals("E", record.query["ei"])
        assertEquals(listOf("0.000", "10.000", "40.000"), times.map { it.query["st"] })
        assertEquals(listOf("10.000", "40.000", "600.000"), times.map { it.query["et"] })
        assertEquals(record.query["cpn"], times.last().query["cpn"])

        now += 31 * 60_000
        account.reportPosition("v1", 300_000, 600_000)
        assertEquals(2, server.requests("/api/stats/playback").size)
        account.reportPosition("live", 1000, 0)
        assertEquals(2, server.requests("/youtubei/v1/player").size)
    }

    @Test
    fun nothingOfTheOldAccountAfterAReset() = runBlocking {
        server.on(
            "/youtubei/v1/player",
            """{"responseContext":{"visitorData":"visitor-of-the-first"},
               "playbackTracking":{"videostatsPlaybackUrl":{"baseUrl":"${server.url}/api/stats/playback"},
               "videostatsWatchtimeUrl":{"baseUrl":"${server.url}/api/stats/watchtime"}}}""",
        )
        server.on("/api/stats/playback", Reply("", 204))
        server.on("/api/stats/watchtime", Reply("", 204))
        account.reportPosition("v1", 10_000, 600_000)
        account.reset() // sign-out
        account.reportPosition("v1", 20_000, 600_000) // the same film, a short time later
        val asked = server.requests("/youtubei/v1/player")
        assertEquals(2, asked.size) // new addresses for the history
        assertTrue("visitor-of-the-first" !in asked.last().body)
    }

    @Test
    fun historyAddressesAreAskedAsTheOlderTelevision() = runBlocking {
        val asking = YouTubeAccount(
            server.http, Auth(server.http, store, server.endpoints, { now }), server.endpoints, nowMs = { now },
            signatureTimestamp = { 20500 },
        )
        server.on(
            "/youtubei/v1/player",
            """{"playbackTracking":{"videostatsPlaybackUrl":{"baseUrl":"${server.url}/api/stats/playback"},
               "videostatsWatchtimeUrl":{"baseUrl":"${server.url}/api/stats/watchtime"}}}""",
        )
        server.on("/api/stats/playback", Reply("", 204))
        server.on("/api/stats/watchtime", Reply("", 204))
        asking.reportPosition("v1", 10_000, 600_000)
        val body = server.requests("/youtubei/v1/player").single().body
        val nonce = server.requests("/api/stats/watchtime").single().query["cpn"]
        assertTrue("\"clientVersion\":\"5.20260901\"" in body)
        assertTrue("\"signatureTimestamp\":20500" in body)
        assertTrue("\"cpn\":\"$nonce\"" in body)
    }

    @Test
    fun aFailedReportNamesTheFieldAndWaitsTenMinutes() = runBlocking {
        server.on("/youtubei/v1/player", """{"responseContext":{},"playabilityStatus":{"status":"secret-value"}}""")
        val first = assertFailsWith<AccountException.BadAnswer> { account.reportPosition("v1", 10_000, 600_000) }
        val text = first.message!!
        assertTrue("playbackTracking.videostatsPlaybackUrl.baseUrl" in text)
        assertTrue("playabilityStatus" in text)
        assertTrue("secret-value" !in text)
        now += 9 * 60_000
        account.reportPosition("v1", 20_000, 600_000) // nothing is asked, nothing is thrown
        assertEquals(1, server.requests("/youtubei/v1/player").size)
        now += 2 * 60_000
        account.reportPosition("v1", 30_000, 600_000) // tried again, and no second error
        assertEquals(2, server.requests("/youtubei/v1/player").size)
        assertFailsWith<AccountException.BadAnswer> { account.reportPosition("v2", 1000, 600_000) }
        Unit
    }

    @Test
    fun tokenDoesNotGoToAForeignHost() = runBlocking {
        server.on(
            "/youtubei/v1/player",
            """{"playbackTracking":{"videostatsPlaybackUrl":{"baseUrl":"https://youtube.com.example.invalid/a"},
               "videostatsWatchtimeUrl":{"baseUrl":"https://example.invalid/b"}}}""",
        )
        assertFailsWith<AccountException.BadAnswer> { account.reportPosition("v1", 0, 1000) }
        Unit
    }

    @Test
    fun profileNameAndNoNamesInText() = runBlocking {
        server.on(
            "/youtubei/v1/account/accounts_list",
            """{"contents":[{"accountSectionListRenderer":{"contents":[{"accountItemSectionRenderer":{"contents":[
              {"accountItem":{"accountName":{"simpleText":"Other"}}},
              {"accountItem":{"accountName":{"simpleText":"Invented Name"},"isSelected":true}}]}}]}}]}""",
        )
        val profile = account.profile()!!
        assertEquals("Invented Name", profile.name)
        server.on(BROWSE, surface("""{"gridRenderer":{"items":[${video("h1")},$playlistTile,$channelTile]}}"""))
        val page = account.history()
        val texts = listOf(profile, page, page.shelves[0], account.subscriptions()).map { it.toString() } +
            page.items.map { it.toString() }
        assertTrue(texts.none { "Invented" in it || "h1" in it }, texts.toString())
    }
}
