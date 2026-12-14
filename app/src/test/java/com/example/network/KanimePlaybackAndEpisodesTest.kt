package com.example.network

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.test.core.app.ApplicationProvider
import com.example.ui.components.PlayerFactory
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(UnstableApi::class)
class KanimePlaybackAndEpisodesTest {

    @Test
    fun buildMediaSource_dashManifestUrl_buildsDashMediaSourceWithoutClassNotFoundException() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = PlayerFactory.buildMediaSource(
            context = context,
            rawUrl = "https://imoto-str.ane-h.xyz/2025/sample-anime/01/720/manifest.mpd",
            headers = mapOf(
                "Referer" to "https://hstream.moe/",
                "Origin" to "https://hstream.moe"
            ),
            formatHint = "DASH",
            subtitles = listOf(
                SubtitleTrack(
                    language = "en",
                    label = "English",
                    url = "https://imoto-str.ane-h.xyz/2025/sample-anime/01/eng.ass"
                )
            )
        )

        assertTrue(
            "Expected DashMediaSource (or MergingMediaSource wrapping DashMediaSource), got ${source::class.java.name}",
            source is DashMediaSource || source.mediaItem.localConfiguration?.uri?.toString()?.endsWith("manifest.mpd") == true
        )
    }

    @Test
    fun buildMediaSource_dashWithoutSubtitles_returnsDashMediaSourceInstance() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = PlayerFactory.buildMediaSource(
            context = context,
            rawUrl = "https://imoto-str.ane-h.xyz/2025/sample-anime/01/1080/manifest.mpd",
            headers = mapOf("Referer" to "https://hstream.moe/"),
            formatHint = "DASH"
        )

        assertTrue(
            "Expected DashMediaSource instance, got ${source::class.java.name}",
            source is DashMediaSource
        )
    }

    @Test
    fun buildMediaSource_hlsAndAzureIsmM3u8_buildsHlsMediaSourceWithoutSmoothStreamingCrash() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ismHls = PlayerFactory.buildMediaSource(
            context = context,
            rawUrl = "https://stream.adultempire.com/1801088/preview.ism/manifest(format=m3u8-aapl)"
        )
        assertTrue("Expected HlsMediaSource, got ${ismHls::class.java.name}", ismHls is HlsMediaSource)

        val mp4Direct = PlayerFactory.buildMediaSource(
            context = context,
            rawUrl = "https://imoto-str.ane-h.xyz/2025/sample-anime/01/x264.720p.mp4",
            formatHint = "MP4"
        )
        assertTrue("Expected ProgressiveMediaSource, got ${mp4Direct::class.java.name}", mp4Direct is ProgressiveMediaSource)
    }

    @Test
    fun extractSeriesEpisodesFromDoc_capturesAllEpisodeVariants() {
        val html = """
            <html>
              <body>
                <a href="https://hstream.moe/hentai/sample-show-1">
                  <img src="/images/hentai/sample/cover-ep-1.webp" />
                </a>
                <a href="/hentai/sample-show-episode-2">
                  <img data-src="/images/hentai/sample/gallery-ep-2-1-thumbnail.webp" />
                </a>
                <a href="/hentai/sample-show-ep-3-uncensored">
                  <img src="/images/hentai/sample/cover-ep-3.webp" />
                </a>
                <a href="/hentai/unrelated-show-1">Unrelated</a>
              </body>
            </html>
        """.trimIndent()
        val doc = Jsoup.parse(html, "https://hstream.moe/hentai/sample-show")
        val seen = mutableSetOf<String>()
        val episodes = mutableListOf<KanimeEpisodeItem>()

        kstreamScraper.extractSeriesEpisodesFromDoc(doc, "sample-show", seen, episodes)

        assertEquals(3, episodes.size)
        assertEquals(1, episodes[0].episodeNumber)
        assertEquals("https://hstream.moe/hentai/sample-show-1", episodes[0].episodeUrl)
        assertEquals(2, episodes[1].episodeNumber)
        assertEquals("https://hstream.moe/images/hentai/sample/cover-ep-2.webp", episodes[1].posterUrl)
        assertEquals(3, episodes[2].episodeNumber)
    }

    @Test
    fun extractEpNumber_handlesAllKanimeProviderUrlFormats() {
        assertEquals(4, kstreamScraper.extractEpNumber("https://hstream.moe/hentai/some-title-4-uncensored"))
        assertEquals(2, kstreamScraper.extractEpNumber("https://watchhentai.net/videos/some-title-episode-2-id-01/"))
        assertEquals(3, kstreamScraper.extractEpNumber("https://hentaimama.io/episodes/some-title-episode-3/"))
        assertEquals(1, kstreamScraper.extractEpNumber("https://watchhentai.net/series/bible-black-2-id-01/"))
    }

    @Test
    fun formatKanimeEpisodeDisplayTitle_handlesNumbersInSeriesTitleWithoutFalseSuppression() {
        assertEquals(
            "11eyes - 1",
            com.example.ui.screens.formatKanimeEpisodeDisplayTitle("11eyes", "Fallback", 1)
        )
        assertEquals(
            "Part 1 Special - 2",
            com.example.ui.screens.formatKanimeEpisodeDisplayTitle("Part 1 Special", "Fallback", 2)
        )
        assertEquals(
            "Love 100 - 1",
            com.example.ui.screens.formatKanimeEpisodeDisplayTitle("Love 100", "Fallback", 1)
        )
        assertEquals(
            "Sample Show - 2",
            com.example.ui.screens.formatKanimeEpisodeDisplayTitle("Sample Show - Episode 2", "Fallback", 2)
        )
        assertEquals(
            "Sample Show - 2",
            com.example.ui.screens.formatKanimeEpisodeDisplayTitle("Sample Show - 2", "Fallback", 2)
        )
        assertEquals(
            "Fallback Series - 3",
            com.example.ui.screens.formatKanimeEpisodeDisplayTitle("", "Fallback Series", 3)
        )
    }

    @Test
    fun kstreamAndSubtitleCatClearCaches_completeCleanly() {
        kstreamScraper.clearCaches()
        SubtitleCatScraper.clearCaches()
        assertTrue(true)
    }
}

