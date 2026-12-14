package com.example.network

import android.net.Uri
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.example.ui.components.OkHttpMediaDataSource
import com.example.ui.components.extractBadHttpStatusCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@OptIn(UnstableApi::class)
class PornhubPlaybackFixTest {

    @Test
    fun pornhubCdnHostDetection_matchesCdnSubdomainsOnly() {
        assertTrue(OkHttpMediaDataSource.isPornhubCdnHost("https://ev-h.phncdn.com/hls/videos/202601/01/12345/master.m3u8?validto=9999999999"))
        assertTrue(OkHttpMediaDataSource.isPornhubCdnHost("https://cv-h.phncdn.com/videos/202601/01/12345/1080P_4000K.mp4"))
        assertTrue(OkHttpMediaDataSource.isPornhubCdnHost("https://dv-h.phprcdn.com/videos/123/720p.mp4"))
        assertFalse(OkHttpMediaDataSource.isPornhubCdnHost("https://www.pornhub.com/view_video.php?viewkey=ph123456"))
        assertFalse(OkHttpMediaDataSource.isPornhubCdnHost("https://download.real-debrid.com/d/ABC/video.mp4"))
    }

    @Test
    fun buildEffectiveHeaders_stripsCookiesAndEnforcesOriginRefererForPornhubCdn() {
        val headers = OkHttpMediaDataSource.buildEffectiveHeaders(
            requestUrl = "https://ev-h.phncdn.com/hls/videos/123/master.m3u8?ipa=1.2.3.4&validto=9999999999",
            userAgent = NetworkClient.DEFAULT_BROWSER_UA,
            defaultHeaders = mapOf(
                "Cookie" to "accessAgeDisclaimerPH=1; platform=pc; bs=secret",
                "Referer" to "https://www.pornhub.com/view_video.php?viewkey=ph123456"
            )
        )

        assertFalse("Foreign pornhub.com cookies must never be sent to phncdn.com", headers.keys.any { it.equals("Cookie", ignoreCase = true) })
        assertEquals("https://www.pornhub.com/view_video.php?viewkey=ph123456", headers["Referer"])
        assertEquals("https://www.pornhub.com", headers["Origin"])
        assertEquals("*/*", headers["Accept"])
        assertEquals(NetworkClient.DEFAULT_BROWSER_UA, headers["User-Agent"])
    }

    @Test
    fun buildEffectiveHeaders_preservesCookiesForNonPornhubCdnHosts() {
        val headers = OkHttpMediaDataSource.buildEffectiveHeaders(
            requestUrl = "https://store1.gofile.io/download/direct/video.mp4",
            userAgent = NetworkClient.DEFAULT_BROWSER_UA,
            defaultHeaders = mapOf(
                "Cookie" to "accountToken=abc123"
            )
        )

        assertEquals("accountToken=abc123", headers["Cookie"])
        assertEquals("*/*", headers["Accept"])
    }

    @Test
    fun pornhubRemoteEndpointGuard_blocksJsonEndpointsAndPageUrls() {
        assertTrue(VideoResolvers.isPornhubRemoteEndpointUrl("https://www.pornhub.com/video/get_media?s=abc&hash=123"))
        assertTrue(VideoResolvers.isPornhubRemoteEndpointUrl("https://www.pornhub.com/media/mp4?s=abc"))
        assertTrue(VideoResolvers.isPornhubRemoteEndpointUrl("https://www.pornhub.com/media/hls?s=abc"))
        assertTrue(VideoResolvers.isPornhubRemoteEndpointUrl("https://www.pornhub.com/view_video.php?viewkey=ph123456"))
        assertTrue(VideoResolvers.isPornhubRemoteEndpointUrl("https://www.pornhub.com/embed/ph123456"))

        assertFalse(VideoResolvers.isPornhubRemoteEndpointUrl("https://ev-h.phncdn.com/hls/videos/2026/master.m3u8?validto=9999999999"))
        assertFalse(VideoResolvers.isPornhubRemoteEndpointUrl("https://cv-h.phncdn.com/videos/2026/1080P_4000K.mp4?validto=9999999999"))
    }

    @Test
    fun pornhubUrlExpiry_detectsExpiredValidToAndTtlTokens() {
        val nowSec = 1_800_000_000L
        assertTrue(
            VideoResolvers.isPornhubStreamUrlExpired(
                "https://ev-h.phncdn.com/hls/master.m3u8?validto=${nowSec - 10}",
                nowSeconds = nowSec
            )
        )
        assertTrue(
            VideoResolvers.isPornhubStreamUrlExpired(
                "https://cv-h.phncdn.com/video.mp4?ttl=${nowSec + 20}",
                nowSeconds = nowSec
            )
        )
        assertFalse(
            VideoResolvers.isPornhubStreamUrlExpired(
                "https://cv-h.phncdn.com/video.mp4?validto=${nowSec + 600}",
                nowSeconds = nowSec
            )
        )
    }

    @Test
    fun extractBadHttpStatusCode_unwrapsInvalidResponseCodeFromPlaybackException() {
        val httpEx = HttpDataSource.InvalidResponseCodeException(
            403,
            "Forbidden",
            null,
            emptyMap(),
            DataSpec(Uri.parse("https://ev-h.phncdn.com/hls/master.m3u8")),
            ByteArray(0)
        )
        val playbackEx = PlaybackException(
            "Bad HTTP status",
            httpEx,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        )

        assertEquals(403, extractBadHttpStatusCode(playbackEx))
        assertNull(extractBadHttpStatusCode(RuntimeException("Generic error")))
    }
}
