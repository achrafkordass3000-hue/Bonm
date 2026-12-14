package com.example.network

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ManhwaReadScraperTest {

    @Test
    fun parseCatalogPageHtml_parsesRealManhwaReadMangaItemsAndPagination() {
        val html = """
            <html>
              <body>
                <div class="main-container">
                  <div class="manga-item">
                    <div class="manga-item__img">
                      <img data-src="https://cdn.manhwaread.com/covers/solo-awakening.webp" alt="Solo Awakening" />
                    </div>
                    <a class="manga-item__link" href="https://manhwaread.com/manhwa/solo-awakening/">Solo Awakening</a>
                    <div class="manga-item__chapters"><a href="/manhwa/solo-awakening/chapter-42/">Chapter 42</a></div>
                    <div class="manga-item__rating">9.4</div>
                  </div>
                  <div class="manga-item">
                    <div class="manga-item__img">
                      <img src="/wp-content/uploads/crimson.jpg" alt="Crimson Tower" />
                    </div>
                    <a class="manga-item__link" href="/manhwa/crimson-tower/">Crimson Tower</a>
                    <div class="manga-item__latest">Ch. 19</div>
                  </div>
                </div>
                <div class="wp-pagenavi">
                  <a class="nextpostslink" href="https://manhwaread.com/page/2/?sortby=release&order=desc">Next</a>
                  <a class="last" href="https://manhwaread.com/page/12/?sortby=release&order=desc">12</a>
                </div>
              </body>
            </html>
        """.trimIndent()

        val page = ManhwaReadScraper.parseCatalogPageHtml(html)
        assertTrue(page.hasNextPage)
        assertEquals(2, page.items.size)

        val first = page.items[0]
        assertEquals("Solo Awakening", first.title)
        assertEquals("https://cdn.manhwaread.com/covers/solo-awakening.webp", first.posterUrl)
        assertEquals("https://manhwaread.com/manhwa/solo-awakening/", first.seriesUrl)
        assertEquals("Chapter 42", first.latestChapter)
        assertEquals("9.4", first.rating)

        val second = page.items[1]
        assertEquals("Crimson Tower", second.title)
        assertEquals("https://manhwaread.com/wp-content/uploads/crimson.jpg", second.posterUrl)
        assertEquals("https://manhwaread.com/manhwa/crimson-tower/", second.seriesUrl)
        assertEquals("Ch. 19", second.latestChapter)
    }

    @Test
    fun parseCatalogHtml_ignoresCloudflareChallengePage() {
        val challengeHtml = """
            <html>
              <head><title>Just a moment...</title></head>
              <body>Checking your browser before accessing manhwaread.com __cf_chl_opt</body>
            </html>
        """.trimIndent()

        assertTrue(ManhwaReadScraper.isCloudflareChallengeHtml(challengeHtml))
        assertTrue(ManhwaReadScraper.parseCatalogHtml(challengeHtml).isEmpty())
    }

    @Test
    fun parseSeriesDetailsHtml_extractsRealManhwaReadSummaryAndChapters() {
        val html = """
            <html>
              <head>
                <meta property="og:image" content="https://cdn.manhwaread.com/covers/frost-og.jpg" />
              </head>
              <body>
                <div id="mangaSummary">
                  <div class="manga-titles">
                    <h1>Tower of Frost</h1>
                    <h2>Frost Citadel</h2>
                  </div>
                  <div class="manga-status" data-status="ongoing">Ongoing</div>
                  <div class="manga-genres">
                    <a href="/genres/action/">Action</a>
                    <a href="/genres/fantasy/">Fantasy</a>
                  </div>
                  <div>
                    <span class="text-primary">Author:</span>
                    <div class="flex"><a href="#"><span>Kim Minsoo</span></a></div>
                  </div>
                  <div>
                    <span class="text-primary">Artist:</span>
                    <div class="flex"><a href="#"><span>Lee Hana</span></a></div>
                  </div>
                  <div id="mangaRating"><span class="rating__current">9.2</span></div>
                </div>
                <div id="mangaDesc">
                  <div class="manga-desc__content">A thrilling climb up a frozen spire.</div>
                </div>
                <div id="chaptersList">
                  <a class="chapter-item" href="https://manhwaread.com/manhwa/tower-of-frost/chapter-1/">
                    <span class="chapter-item__name">Chapter 1</span>
                    <span class="chapter-item__date">Jan 1, 2026</span>
                  </a>
                  <a class="chapter-item" href="https://manhwaread.com/manhwa/tower-of-frost/chapter-2-5/">
                    <span class="chapter-item__name">Chapter 2.5</span>
                    <span class="chapter-item__date">Jan 8, 2026</span>
                  </a>
                  <a class="chapter-item" href="https://manhwaread.com/manhwa/tower-of-frost/chapter-10/">
                    <span class="chapter-item__name">Chapter 10</span>
                    <span class="chapter-item__date">Jan 15, 2026</span>
                  </a>
                </div>
              </body>
            </html>
        """.trimIndent()

        val fallback = ManhwaMediaItem(
            id = "tower_of_frost",
            title = "Fallback",
            posterUrl = "",
            seriesUrl = "https://manhwaread.com/manhwa/tower-of-frost/"
        )
        val details = ManhwaReadScraper.parseSeriesDetailsHtml(html, fallback)
        assertEquals("Tower of Frost", details.title)
        assertEquals("Frost Citadel", details.alternativeTitles)
        assertEquals("https://cdn.manhwaread.com/covers/frost-og.jpg", details.posterUrl)
        assertEquals(listOf("Kim Minsoo"), details.authors)
        assertEquals(listOf("Lee Hana"), details.artists)
        assertEquals("Ongoing", details.status)
        assertEquals(listOf("Action", "Fantasy"), details.genres)
        assertEquals("9.2", details.rating)
        assertEquals("A thrilling climb up a frozen spire.", details.description)
        assertEquals(3, details.chapters.size)
        assertEquals(10.0, details.chapters[0].chapterNumber, 0.01)
        assertEquals("Jan 15, 2026", details.chapters[0].releaseDate)
        assertEquals(2.5, details.chapters[1].chapterNumber, 0.01)
        assertEquals(1.0, details.chapters[2].chapterNumber, 0.01)
    }

    @Test
    fun parseChapterPagesHtml_decodesBase64ChapterDataAndSupportsFallbacks() {
        val rawPagesJson = """[{"src":"ch10/01.jpg"},{"src":"https://othercdn.manhwaread.com/ch10/02.webp"}]"""
        val base64Data = Base64.getEncoder().encodeToString(rawPagesJson.toByteArray(StandardCharsets.UTF_8))
        val chapterDataHtml = """
            <html>
              <body>
                <h1 class="entry-title">Tower of Frost - Chapter 10</h1>
                <script>
                  var chapterData = {"data":"$base64Data","base":"https://cdn.manhwaread.com/images"};
                </script>
              </body>
            </html>
        """.trimIndent()

        val parsed = ManhwaReadScraper.parseChapterPagesHtml(
            html = chapterDataHtml,
            chapterUrl = "https://manhwaread.com/manhwa/tower-of-frost/chapter-10/"
        )
        assertEquals("Tower of Frost - Chapter 10", parsed.chapterTitle)
        assertEquals(
            listOf(
                "https://cdn.manhwaread.com/images/ch10/01.jpg",
                "https://othercdn.manhwaread.com/ch10/02.webp"
            ),
            parsed.imageUrls
        )

        val domHtml = """
            <html>
              <body>
                <h1 id="chapter-heading">Tower of Frost - Chapter 11</h1>
                <div class="reading-content">
                  <div class="page-break"><img data-src="https://cdn.manhwaread.com/ch11/01.jpg" class="wp-manga-chapter-img" /></div>
                  <div class="page-break"><img src="data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7" /></div>
                </div>
              </body>
            </html>
        """.trimIndent()

        val domPages = ManhwaReadScraper.parseChapterPagesHtml(
            html = domHtml,
            chapterUrl = "https://manhwaread.com/manhwa/tower-of-frost/chapter-11/"
        )
        assertEquals(listOf("https://cdn.manhwaread.com/ch11/01.jpg"), domPages.imageUrls)
    }

    @Test
    fun buildFeedCandidateUrls_buildsRealManhwaReadSortStatusAndGenreQueries() {
        val searchUrls = ManhwaReadScraper.buildFeedCandidateUrls(
            page = 2,
            cleanQuery = "solo leveling",
            order = ManhwaSortOrder.LATEST_RELEASE
        )
        assertTrue(
            searchUrls.any {
                it.startsWith("https://manhwaread.com/page/2/?s=solo+leveling&sortby=release&order=desc")
            }
        )

        val filteredUrls = ManhwaReadScraper.buildFeedCandidateUrls(
            page = 1,
            cleanQuery = "",
            order = ManhwaSortOrder.DAILY_TOP,
            status = ManhwaStatusFilter.ONGOING,
            genreIds = setOf("650", "646")
        )
        assertTrue(
            filteredUrls.first() ==
                "https://manhwaread.com/?sortby=daily_top&order=desc&status=ongoing&genres[]=646&genres[]=650"
        )
        assertTrue(
            filteredUrls.any {
                it == "https://manhwaread.com/?s=&sortby=daily_top&order=desc&status=ongoing&genres[]=646&genres[]=650"
            }
        )

        val azUrls = ManhwaReadScraper.buildFeedCandidateUrls(
            page = 1,
            cleanQuery = "",
            order = ManhwaSortOrder.AZ
        )
        assertTrue(azUrls.any { it.contains("sortby=alphabet&order=asc") })

        val turnstileHtml = """<html><body><div class="cf-turnstile"></div><script src="/cdn-cgi/challenge-platform/h/g/orchestrate/chl_page/v1"></script></body></html>"""
        assertTrue(ManhwaReadScraper.isCloudflareChallengeHtml(turnstileHtml))
        assertFalse(ManhwaReadScraper.isValidManhwaReadDocument("<html><body>Domain for sale</body></html>"))

        val key1 = ManhwaReadScraper.normalizeSeriesKey(
            id = "",
            title = "Solo Awakening",
            seriesUrl = "https://manhwaread.com/manhwa/solo-awakening/"
        )
        val key2 = ManhwaReadScraper.normalizeSeriesKey(
            id = "other",
            title = "Different Title",
            seriesUrl = "https://manhwaread.com/manhwa/solo-awakening"
        )
        assertFalse(key1.isBlank())
        assertEquals(key1, key2)
    }

    @Test
    fun parseChaptersFromDocument_handlesRealAndFallbackChapterItemsSafely() {
        val doc = Jsoup.parse(
            """
            <div id="chaptersList">
              <a class="chapter-item" href="#"><span class="chapter-item__name">Ignored</span></a>
              <a class="chapter-item" href="javascript:void(0)"><span class="chapter-item__name">Ignored JS</span></a>
              <a class="chapter-item" href="https://manhwaread.com/manhwa/abc/chapter-3/">
                <span class="chapter-item__name">Ch 3</span>
                <span class="chapter-item__date">Feb 2, 2026</span>
              </a>
            </div>
            """.trimIndent(),
            ManhwaReadScraper.BASE_URL
        )
        val chapters = ManhwaReadScraper.parseChaptersFromDocument(doc)
        assertEquals(1, chapters.size)
        assertEquals(3.0, chapters.first().chapterNumber, 0.01)
        assertEquals("Feb 2, 2026", chapters.first().releaseDate)
    }

    @Test
    fun ingestVerifiedFeedHtml_cachesVerifiedDomAndServesEvenWithForceRefresh() = kotlinx.coroutines.runBlocking {
        ManhwaReadScraper.clearCaches()
        val html = """
            <html>
              <body>
                <div class="main-container">
                  <div class="manga-item">
                    <div class="manga-item__img" style="background-image: url('https://cdn.manhwaread.com/covers/shadow-crown.webp');"></div>
                    <a class="manga-item__link" href="https://manhwaread.com/manhwa/shadow-crown/">Shadow Crown</a>
                    <div class="manga-item__chapters"><a href="/manhwa/shadow-crown/chapter-12/">Chapter 12</a></div>
                  </div>
                </div>
              </body>
            </html>
        """.trimIndent()
        val targetUrl = ManhwaReadScraper.buildPrimaryFeedUrl(
            page = 1,
            order = ManhwaSortOrder.LATEST_RELEASE
        )
        val ingested = ManhwaReadScraper.ingestVerifiedFeedHtml(
            url = targetUrl,
            html = html,
            order = ManhwaSortOrder.LATEST_RELEASE
        )
        assertTrue(ingested)

        val feedPage = ManhwaReadScraper.getFeedPage(
            page = 1,
            order = ManhwaSortOrder.LATEST_RELEASE,
            forceRefresh = true,
            context = null
        )
        assertEquals(1, feedPage.items.size)
        assertEquals("Shadow Crown", feedPage.items.first().title)
        assertEquals("https://cdn.manhwaread.com/covers/shadow-crown.webp", feedPage.items.first().posterUrl)
        ManhwaReadScraper.clearCaches()
    }

    @Test
    fun sanitizeWebViewUserAgent_stripsWebViewMarkersCleanly() {
        val raw = "Mozilla/5.0 (Linux; Android 14; Pixel 8; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/126.0.6478.122 Mobile Safari/537.36"
        val sanitized = ManhwaReadScraper.sanitizeWebViewUserAgent(raw)
        assertEquals(
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.6478.122 Mobile Safari/537.36",
            sanitized
        )
        assertEquals(null, ManhwaReadScraper.sanitizeWebViewUserAgent("   "))
        assertEquals(null, ManhwaReadScraper.sanitizeWebViewUserAgent(null))
    }

    @Test
    fun isCloudflareChallengeHtml_ignoresRealManhwaPagesContainingTurnstileWidget() {
        val realCatalogWithTurnstile = """
            <html>
              <head><title>ManhwaRead - Latest Releases</title></head>
              <body>
                <div class="cf-turnstile" data-sitekey="0x123"></div>
                <script src="https://challenges.cloudflare.com/turnstile/v0/api.js"></script>
                <div class="main-container">
                  <div class="manga-item">
                    <div class="manga-item__img" data-bg="https://cdn.manhwaread.com/covers/iron-fang.webp">
                      <a href="/manhwa/iron-fang/"></a>
                    </div>
                    <div class="manga-item__title"><a href="/manhwa/iron-fang/">Iron Fang</a></div>
                  </div>
                </div>
              </body>
            </html>
        """.trimIndent()

        assertFalse(ManhwaReadScraper.isCloudflareChallengeHtml(realCatalogWithTurnstile))
        val parsed = ManhwaReadScraper.parseCatalogPageHtml(realCatalogWithTurnstile)
        assertEquals(1, parsed.items.size)
        assertEquals("Iron Fang", parsed.items.first().title)
        assertEquals("https://cdn.manhwaread.com/covers/iron-fang.webp", parsed.items.first().posterUrl)

        val realChallengePage = """
            <html>
              <head><title>Just a moment...</title></head>
              <body>
                <div class="cf-turnstile"></div>
                <div class="manga-item">Fake placeholder</div>
              </body>
            </html>
        """.trimIndent()
        assertTrue(ManhwaReadScraper.isCloudflareChallengeHtml(realChallengePage))
    }

    @Test
    fun isCloudflareErrorMessage_detectsChallengeAndForbiddenMessages() {
        assertTrue(ManhwaReadScraper.isCloudflareErrorMessage("Cloudflare verification required on manhwaread.com. Tap Verify Site to continue."))
        assertTrue(ManhwaReadScraper.isCloudflareErrorMessage("HTTP 403 Forbidden"))
        assertFalse(ManhwaReadScraper.isCloudflareErrorMessage("No internet connection"))
        assertTrue(ManhwaReadScraper.ingestVerifiedHtml("https://manhwaread.com/manhwa/iron-fang/", "<html><div id=\"chaptersList\"></div></html>"))
        assertFalse(ManhwaReadScraper.ingestVerifiedHtml("https://manhwaread.com/", "<html><title>Just a moment...</title></html>"))
        ManhwaReadScraper.clearCaches()
    }

    @Test
    fun saveWebViewSession_persistsUserAgentAndTimestampAcrossColdRestart() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = context.getSharedPreferences("manhwa_cf_session_v1", android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        ManhwaReadScraper.resetSessionStateForTesting()

        ManhwaReadScraper.initialize(context)
        val rawWebViewUa =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/126.0.6478.122 Mobile Safari/537.36"
        val expectedSanitizedUa =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.6478.122 Mobile Safari/537.36"

        ManhwaReadScraper.saveWebViewSession("https://manhwaread.com/", rawWebViewUa)

        assertEquals(expectedSanitizedUa, ManhwaReadScraper.effectiveUserAgent())
        assertEquals(expectedSanitizedUa, prefs.getString("solved_user_agent", null))
        assertTrue(prefs.getLong("solved_at_ms", 0L) > 0L)

        // Simulate process restart in memory and verify initialize() restores the persisted UA
        ManhwaReadScraper.resetSessionStateForTesting()
        assertEquals(NetworkClient.DEFAULT_BROWSER_UA, ManhwaReadScraper.effectiveUserAgent())

        ManhwaReadScraper.initialize(context)
        assertEquals(expectedSanitizedUa, ManhwaReadScraper.effectiveUserAgent())

        prefs.edit().clear().commit()
        ManhwaReadScraper.resetSessionStateForTesting()
    }
}
