package com.wallhub.android.data.steam

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression cover for the unified author-page read (myworkshopfiles page): name, author avatar
 * URL and the followStat/followStatName follower number in one response, plus the safety rules —
 * missing fields stay missing, marker-less variants parse to nothing, workshop thumbnails are never
 * mistaken for the author avatar, 429/private are marked not mis-parsed, concurrent reads merge into
 * one request and a failed read degrades to the cached snapshot. Every test uses its own steamId
 * because the reader caches successes process-locally across the whole JVM.
 */
class AuthorWorkshopPageReaderTest {

    @Test
    fun `full page parses name avatar and follower number in one read`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(fullPage(72_001L)))
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 72_001L)
            assertEquals("TestAuthor", snapshot.name)
            assertEquals(AVATAR, snapshot.avatarUrl)
            assertEquals(97_036L, snapshot.followers)
            assertFalse(snapshot.rateLimited)
            assertFalse(snapshot.privateProfile)
            assertTrue(snapshot.parsed)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `the page request pins the wallpaper-engine app id`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(fullPage(72_002L)))
        server.start()
        try {
            AuthorWorkshopPageReader.fetch(mockClient(server), 72_002L)
            val path = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))?.path
            assertTrue(path?.startsWith("/profiles/72002/myworkshopfiles/") == true, path ?: "")
            assertTrue(path?.contains("appid=431960") == true, path ?: "")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `missing avatar leaves only the name and followers parsed`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(fullPage(72_003L, avatarUrl = null)))
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 72_003L)
            assertEquals("TestAuthor", snapshot.name)
            assertEquals(97_036L, snapshot.followers)
            assertNull(snapshot.avatarUrl)
            assertTrue(snapshot.parsed)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `missing follow stat stays null even with unrelated numbers on the page`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setBody(
                    fullPage(
                        72_004L,
                        followStat = null,
                        decoy = """<div class="itemStat">28K subscribers</div><div class="votes">4,712</div>""",
                    ),
                ),
        )
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 72_004L)
            assertEquals("TestAuthor", snapshot.name)
            assertEquals(AVATAR, snapshot.avatarUrl)
            assertNull(snapshot.followers)
            assertTrue(snapshot.parsed)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a marker-less variant parses to nothing`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setBody(
                    """<html><head><title>Steam Community</title></head><body><div class="workshopItem">12,345 items</div><img src="https://shared.fastly.steamstatic.com/community_assets/images/items/570/x.png"></body></html>""",
                ),
        )
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 72_005L)
            assertNull(snapshot.name)
            assertNull(snapshot.avatarUrl)
            assertNull(snapshot.followers)
            assertFalse(snapshot.parsed)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `workshop thumbnails are never mistaken for the author avatar`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setBody(
                    fullPage(
                        72_006L,
                        decoy =
                            """<img src="https://shared.fastly.steamstatic.com/community_assets/images/items/570/c6a479.png"><img src="https://avatars.fastly.steamstatic.com/00000000000000000000000000000000_small.jpg">""",
                    ),
                ),
        )
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 72_006L)
            // The first avatars-CDN URL on the page is the author/uploader avatar; shared.fastly item
            // images are thumbnails and must never win.
            assertEquals(AVATAR, snapshot.avatarUrl)
            assertFalse(snapshot.avatarUrl?.contains("shared.fastly") == true)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `rate limited page is marked and not mis-parsed`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(429).setBody("""<div class="followStat">97,036</div>"""))
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 72_007L)
            assertTrue(snapshot.rateLimited)
            assertNull(snapshot.name)
            assertNull(snapshot.followers)
            assertFalse(snapshot.parsed)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `private profile page is marked`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""<html><body>This profile is private</body></html>"""))
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 72_008L)
            assertTrue(snapshot.privateProfile)
            // Contract change: a confirmed private page is a cacheable outcome (it must win over a
            // stale cached public snapshot), so the marker counts as parsed; with no public fields
            // present, name/avatar/followers all stay null.
            assertTrue(snapshot.parsed)
            assertNull(snapshot.followers)
            assertNull(snapshot.name)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `concurrent reads for one author merge into a single request`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(fullPage(72_009L)))
        server.start()
        try {
            val client = mockClient(server)
            val results =
                listOf(72_009L).flatMap { id ->
                    listOf(async { AuthorWorkshopPageReader.fetch(client, id) }, async { AuthorWorkshopPageReader.fetch(client, id) }).awaitAll()
                }
            assertEquals(2, results.size)
            assertEquals(results.first().followers, results.last().followers)
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a second read within the cache window does not hit the network`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(fullPage(72_010L)))
        server.enqueue(MockResponse().setResponseCode(429))
        server.start()
        try {
            val client = mockClient(server)
            val first = AuthorWorkshopPageReader.fetch(client, 72_010L)
            assertEquals(97_036L, first.followers)
            // Within the TTL window the cached snapshot is served; the second (429) enqueue must stay
            // unconsumed, proving the single page read feeds all three fields without repetition.
            val cached = AuthorWorkshopPageReader.fetch(client, 72_010L)
            assertEquals(97_036L, cached.followers)
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    private val AVATAR = "https://avatars.fastly.steamstatic.com/bdb8bd5ea5509b30eaa0d370cc149b13730ee5a2_medium.jpg"

    private fun fullPage(
        steamId: Long,
        titleName: String? = "TestAuthor",
        followStat: String? = "97,036",
        avatarUrl: String? = AVATAR,
        decoy: String? = null,
    ): String {
        val title = if (titleName == null) "Steam Community" else "Steam Community :: $titleName :: Workshop Items"
        val stats =
            if (followStat == null) {
                ""
            } else {
                """<div class="followStatsBlock"><div class="followStatsContainer"><div class="followStat">$followStat</div></div><div class="followStatsTitleContainer"><div class="followStatName">Followers</div></div></div>"""
            }
        val avatarBlock =
            if (avatarUrl == null) {
                ""
            } else {
                """<a href="https://steamcommunity.com/profiles/$steamId"><div class="playerAvatar medium offline"><picture><source srcset="$avatarUrl"></source><img srcset="$avatarUrl"></picture></div></a>"""
            }
        // Decoy content precedes the author anchor on purpose: a page-wide "first avatars URL" rule
        // would pick the decoy, the author-anchor rule must not.
        return "<html><head><title>$title</title></head><body>${decoy.orEmpty()}<div class=\"rightSectionHolder\"><div class=\"authorSection\">$stats</div></div>$avatarBlock<div class=\"workshopItem\" data-publishedfileid=\"123\">28K</div></body></html>"
    }

    @Test
    fun `avatar hash length variants parse because the url is taken as given`() = runBlocking {
        val shortHashAvatar = "https://avatars.akamai.steamstatic.com/0123456789abcdef0123456789abcdef.jpg"
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(fullPage(72_011L, avatarUrl = shortHashAvatar)))
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 72_011L)
            assertEquals(shortHashAvatar, snapshot.avatarUrl)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a non-adjacent follow stat structure yields null instead of a guessed number`() = runBlocking {
        // Real page variants (device evidence 0.9.70) interleave markup between the count div and
        // the label container; the strict adjacency rule must refuse those instead of grabbing an
        // unrelated digit (the windowed rule rendered 10 for a 6.7万-follower author).
        val loose =
            """<html><head><title>Steam Community :: TestAuthor :: Workshop Items</title></head><body><div class="followStatsBlock"><div class="followStatsContainer"><div class="followStat">97,036</div></div><div class="banner">10</div><div class="followStatsTitleContainer"><div class="followStatName">Followers</div></div></div></body></html>"""
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(loose))
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 72_012L)
            assertEquals("TestAuthor", snapshot.name)
            assertNull(snapshot.followers)
            assertTrue(snapshot.parsed)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `an avatars url outside the author anchor is never taken as the avatar`() = runBlocking {
        // A playerAvatar block that is NOT inside an anchor to the author's profile is page
        // furniture, not a verified author avatar; the read must refuse it.
        val outside =
            fullPage(
                72_013L,
                avatarUrl = null,
                decoy = """<div class="playerAvatar medium"><img srcset="$AVATAR"></div>""",
            )
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(outside))
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 72_013L)
            assertEquals("TestAuthor", snapshot.name)
            assertEquals(97_036L, snapshot.followers)
            assertNull(snapshot.avatarUrl)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a singular follower label parses the adjacent count`() = runBlocking {
        // Steam uses the singular "Follower" label when the count is 1 (device review batch,
        // page 76561199046958173); the strict adjacency rule must accept both forms.
        val singular =
            """<html><head><title>Steam Community :: MurMuawa :: Workshop Items</title></head><body><div class="authorSection"><div class="followStatsBlock"><div class="followStatsContainer"><div class="followStat">1</div></div><div class="followStatsTitleContainer"><div class="followStatName">Follower</div></div></div></div></body></html>"""
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(singular))
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 72_014L)
            assertEquals(1L, snapshot.followers)
            assertEquals("MurMuawa", snapshot.name)
            assertTrue(snapshot.parsed)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a header user avatar gif inside the header block parses as the author avatar`() = runBlocking {
        // Device review: the profile header can carry the avatar as a shared.fastly GIF inside
        // #HeaderUserAvatar > a.playerAvatar… > picture > img, with a vanity href; the header-scoped
        // rule must adopt it and must not depend on the anchor href being numeric.
        val gif = "https://shared.fastly.steamstatic.com/community/assets/shared/avatar_97217573d5f0b96b.gif"
        val page =
            "<html><head><title>Steam Community :: TestAuthor :: Workshop Items</title></head>" +
                "<body><div id=\"HeaderUserAvatar\">" +
                "<a class=\"playerAvatar medium offline\" href=\"https://steamcommunity.com/id/TestAuthor\">" +
                "<picture><source media=\"(prefers-reduced-motion: reduce)\" srcset=\"$gif\"></source>" +
                "<img src=\"$gif\"></picture></a></div>" +
                "<div class=\"followStatsBlock\"><div class=\"followStatsContainer\"><div class=\"followStat\">5</div></div>" +
                "<div class=\"followStatsTitleContainer\"><div class=\"followStatName\">Followers</div></div></div>" +
                "<div class=\"workshopItem\"><img src=\"https://shared.fastly.steamstatic.com/community_assets/images/items/570/thumb.png\"></div>" +
                "</body></html>"
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(page))
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 72_015L)
            assertEquals(gif, snapshot.avatarUrl)
            assertEquals("TestAuthor", snapshot.name)
            assertEquals(5L, snapshot.followers)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `non-author-area images are never taken when the header block carries no image`() = runBlocking {
        val page =
            "<html><head><title>Steam Community :: TestAuthor :: Workshop Items</title></head>" +
                "<body><div id=\"HeaderUserAvatar\">" +
                "<a class=\"playerAvatar medium offline\" href=\"https://steamcommunity.com/profiles/72016L\"></a></div>" +
                "<div class=\"followStatsBlock\"><div class=\"followStatsContainer\"><div class=\"followStat\">3</div></div>" +
                "<div class=\"followStatsTitleContainer\"><div class=\"followStatName\">Followers</div></div></div>" +
                "<img src=\"https://shared.fastly.steamstatic.com/community_assets/images/items/570/thumb.png\">" +
                "<img src=\"https://avatars.fastly.steamstatic.com/0123456789abcdef0123456789abcdef_medium.jpg\">" +
                "</body></html>"
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(page))
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 72_016L)
            assertEquals("TestAuthor", snapshot.name)
            assertEquals(3L, snapshot.followers)
            assertNull(snapshot.avatarUrl)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `the real header DOM carries playerAvatar on the inner div and the frame decoy first`() = runBlocking {
        // Real saved Steam body: the header anchor has NO class (class sits on the inner div), and the
        // first picture inside the anchor is the profile_avatar_frame decoy (shared.fastly items png);
        // the true avatar picture follows on the avatars CDN. The parser must skip the frame and take
        // the avatar picture, never the frame url.
        val avatar = "https://avatars.fastly.steamstatic.com/d15810a5515b0fd44ce3a3c54e396576ce817898_medium.jpg"
        val frame = "https://shared.fastly.steamstatic.com/community_assets/images/items/1000470/dd85d771c87de0ade5c3f31fe80b789af32a6ddd.png"
        val page =
            "<html><head><title>Steam Community :: TestAuthor :: Workshop Items</title></head>" +
                "<body><div id=\"BG_top_sharedfiles\"><div id=\"HeaderUserAvatar\" >" +
                "<a href=\"https://steamcommunity.com/profiles/76561199058242023\">" +
                "<div class=\"playerAvatar medium offline\">" +
                "<div class=\"profile_avatar_frame\">" +
                "<picture><source media=\"(prefers-reduced-motion: reduce)\" srcset=\"$frame\"></source>" +
                "<img src=\"$frame\"></picture></div>" +
                "<picture><source media=\"(prefers-reduced-motion: reduce)\" srcset=\"$avatar\"></source>" +
                "<img src=\"$avatar\"></picture></div></a></div></div>" +
                "<div class=\"followStatsBlock\"><div class=\"followStatsContainer\"><div class=\"followStat\">7</div></div>" +
                "<div class=\"followStatsTitleContainer\"><div class=\"followStatName\">Followers</div></div></div>" +
                "</body></html>"
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(page))
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 76_561_199_058_242_023L)
            assertEquals(avatar, snapshot.avatarUrl)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `a header avatar served as gif on the avatars CDN parses inside the real header shape`() = runBlocking {
        val gif = "https://avatars.akamai.steamstatic.com/1186ac1e4b2c60697573c36baf8a5d845e42c6dd_full.gif"
        val frame = "https://shared.akamai.steamstatic.com/community_assets/images/items/1263950/77a5bfca9dcc44e2e3aaaabea62249407f9f4ec0.png"
        val page =
            "<html><head><title>Steam Community :: TestAuthor :: Workshop Items</title></head>" +
                "<body><div id=\"HeaderUserAvatar\" >" +
                "<a href=\"https://steamcommunity.com/id/TestAuthor\">" +
                "<div class=\"playerAvatar medium\">" +
                "<div class=\"profile_avatar_frame\">" +
                "<picture><source srcset=\"$frame\"></source><img src=\"$frame\"></picture></div>" +
                "<picture><source srcset=\"$gif\"></source><img src=\"$gif\"></picture></div></a></div>" +
                "<div class=\"followStatsBlock\"><div class=\"followStatsContainer\"><div class=\"followStat\">2</div></div>" +
                "<div class=\"followStatsTitleContainer\"><div class=\"followStatName\">Followers</div></div></div>" +
                "</body></html>"
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(page))
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 76_561_199_046_958_173L)
            assertEquals(gif, snapshot.avatarUrl)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `an animated header avatar on shared akamai with a vanity header href parses`() = runBlocking {
        // Real saved body (Periphery variant): header anchor href is a vanity /id/… alias; the avatar
        // picture (outside the frame) serves static jpg + animated gif from shared.akamai item-image
        // paths. The allowlist must cover shared.<cdn>.steamstatic.com inside the header scope; the
        // frame png decoy still must not win.
        val avatarJpg = "https://shared.akamai.steamstatic.com/community_assets/images/items/2861720/77f35a5bad82c6e052a18712c6188aa2a9430da4.jpg"
        val frame = "https://shared.akamai.steamstatic.com/community_assets/images/items/2861720/410eecdbc6f2505e98863ab4200ca454032b40a2.png"
        val page =
            "<html><head><title>Steam Community :: TestAuthor :: Workshop Items</title></head>" +
                "<body><div id=\"HeaderUserAvatar\" >" +
                "<a href=\"https://steamcommunity.com/id/TestAuthor\">" +
                "<div class=\"playerAvatar medium online\">" +
                "<div class=\"profile_avatar_frame\">" +
                "<picture><source srcset=\"$frame\"></source><img src=\"$frame\"></picture></div>" +
                "<picture><source srcset=\"$avatarJpg\"></source>" +
                "<img srcset=\"https://shared.akamai.steamstatic.com/community_assets/images/items/2861720/5ae020a665661d3e6499da7fb601f373fa998228.gif\" ></picture></div></a></div>" +
                "<div class=\"followStatsBlock\"><div class=\"followStatsContainer\"><div class=\"followStat\">11</div></div>" +
                "<div class=\"followStatsTitleContainer\"><div class=\"followStatName\">Followers</div></div></div>" +
                "</body></html>"
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(page))
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 76_561_198_281_576_431L)
            assertEquals(avatarJpg, snapshot.avatarUrl)
            assertEquals(11L, snapshot.followers)
        } finally {
            server.shutdown()
        }
    }

    /** Reroutes the reader's hard-coded steamcommunity.com URL to the local mock server. */
    @Test
    fun `the regional china cdn header avatar form parses inside the real header shape`() = runBlocking {
        // Device evidence 0.9.81/0.9.86: regional edges of the enhanced lane rewrite static hosts
        // to regional CDN mirrors (here the eccdnx family); the header frame decoy and the true
        // avatar (still jpg, animated gif) both carry that regional form and must parse like the
        // global CDN form.
        val still = "https://shared.st.dl.eccdnx.com/community_assets/images/items/2861720/77f35a5b.jpg"
        val animated = "https://shared.st.dl.eccdnx.com/community_assets/images/items/2861720/5ae020a6.gif"
        val body =
            "<html><head><title>Steam Community :: TestAuthor :: Workshop Items</title></head><body>" +
                "<div class=\"rightSectionHolder\"><div class=\"followStatsBlock\"><div class=\"followStatsContainer\"><div class=\"followStat\">97,036</div></div><div class=\"followStatsTitleContainer\"><div class=\"followStatName\">Followers</div></div></div></div>" +
                "<div id=\"HeaderUserAvatar\" ><a href=\"https://steamcommunity.com/id/TestAuthor\"><div class=\"playerAvatar medium online\"><div class=\"profile_avatar_frame\"><picture><source srcset=\"https://shared.st.dl.eccdnx.com/community_assets/images/items/2861720/e3747b76.png\"></source></picture></div><picture><source media=\"(prefers-reduced-motion: reduce)\" srcset=\"$still\"></source><img srcset=\"$animated\" ></picture></div></a></div>" +
                "</body></html>"
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(body))
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 72_021L)
            assertEquals(still, snapshot.avatarUrl)
            assertEquals("TestAuthor", snapshot.name)
            assertEquals(97_036L, snapshot.followers)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `scheme-relative regional header avatar normalizes to an absolute https url`() = runBlocking {
        // Device evidence 0.9.83: some enhanced-lane edges serve the regional CDN assets without a
        // scheme; the extracted avatar must still be an absolute https URL for the image loader.
        val still = "//shared.cdn.queniuqe.com/community_assets/images/items/2861720/77f35a5b.jpg"
        val body =
            "<html><head><title>Steam Community :: TestAuthor :: Workshop Items</title></head><body>" +
                "<div class=\"rightSectionHolder\"><div class=\"followStatsBlock\"><div class=\"followStatsContainer\"><div class=\"followStat\">97,036</div></div><div class=\"followStatsTitleContainer\"><div class=\"followStatName\">Followers</div></div></div></div>" +
                "<div id=\"HeaderUserAvatar\" ><a href=\"https://steamcommunity.com/id/TestAuthor\"><div class=\"playerAvatar medium online\"><div class=\"profile_avatar_frame\"><picture><source srcset=\"//shared.cdn.queniuqe.com/community_assets/images/items/2861720/e3747b76.png\"></source></picture></div><picture><source media=\"(prefers-reduced-motion: reduce)\" srcset=\"$still\"></source><img srcset=\"$still\" ></picture></div></a></div>" +
                "</body></html>"
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(body))
        server.start()
        try {
            val snapshot = AuthorWorkshopPageReader.fetch(mockClient(server), 72_022L)
            assertEquals("https:$still", snapshot.avatarUrl)
            assertEquals("TestAuthor", snapshot.name)
        } finally {
            server.shutdown()
        }
    }

    private fun mockClient(server: MockWebServer): OkHttpClient =
        OkHttpClient
            .Builder()
            .addInterceptor { chain ->
                val original = chain.request().url
                val query = original.encodedQuery?.let { "?$it" }.orEmpty()
                chain.proceed(chain.request().newBuilder().url(server.url(original.encodedPath + query)).build())
            }
            .build()
}