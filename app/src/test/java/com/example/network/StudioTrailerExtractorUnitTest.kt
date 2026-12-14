package com.example.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StudioTrailerExtractorUnitTest {

    @Test
    fun `extracts trailer from NextJS __NEXT_DATA__ VMG structure`() {
        val html = """
            <!DOCTYPE html>
            <html>
            <head><title>Scene</title></head>
            <body>
            <script id="__NEXT_DATA__" type="application/json">
            {
              "props": {
                "pageProps": {
                  "video": {
                    "title": "Midterm",
                    "slug": "midterm",
                    "previews": {
                      "listing": [
                        { "src": "https://prog.vixenmediagroup.com/preview_360p.mp4", "width": 640, "height": 360 }
                      ]
                    },
                    "trailer": {
                      "src": "https://prog.vixenmediagroup.com/trailers/midterm_1080p.mp4"
                    }
                  }
                }
              }
            }
            </script>
            </body>
            </html>
        """.trimIndent()

        val candidates = StudioTrailerExtractor.extractFromHtmlDocument(
            html = html,
            pageUrl = "https://www.example-vmg.com/videos/midterm"
        )
        val best = StudioTrailerExtractor.pickBestCandidate(candidates)
        assertNotNull(best)
        assertEquals("https://prog.vixenmediagroup.com/trailers/midterm_1080p.mp4", best!!.url)
        assertEquals("MP4", best.format)
    }

    @Test
    fun `extracts trailer from NextJS App Router __next_f RSC payload on VMG sites`() {
        val html = """
            <!DOCTYPE html>
            <html>
            <body>
            <script>
            self.__next_f = self.__next_f || [];
            self.__next_f.push([1, "12:[\"$\",\"div\",null,{\"video\":{\"id\":99123,\"slug\":\"cheating-cutie-rides-cock\",\"title\":\"Cheating Cutie Rides Cock\",\"trailer\":{\"src\":\"https:\\/\\/prog.vixenmediagroup.com\\/trailers\\/cheating-cutie-rides-cock_1080p.mp4\"},\"previews\":{\"listing\":[{\"src\":\"https:\\/\\/prog.vixenmediagroup.com\\/previews\\/cheating-cutie_360p.mp4\"}]}},\"relatedVideos\":[{\"slug\":\"other-scene\",\"trailer\":{\"src\":\"https:\\/\\/prog.vixenmediagroup.com\\/trailers\\/other-scene_1080p.mp4\"}}]}]"]);
            </script>
            </body>
            </html>
        """.trimIndent()

        val pageUrl = "https://www.vixen.com/videos/cheating-cutie-rides-cock"
        val anchor = StudioTrailerExtractor.buildSceneAnchor(pageUrl, "Cheating Cutie Rides Cock")
        val candidates = StudioTrailerExtractor.extractFromHtmlDocument(
            html = html,
            pageUrl = pageUrl,
            sceneTitle = "Cheating Cutie Rides Cock",
            anchor = anchor
        )
        val best = StudioTrailerExtractor.pickBestCandidate(candidates, anchor)
        assertNotNull(best)
        assertEquals(
            "https://prog.vixenmediagroup.com/trailers/cheating-cutie-rides-cock_1080p.mp4",
            best!!.url
        )
    }

    @Test
    fun `ignores related movie card previews on pages like reptyle movies 32681`() {
        val html = """
            <!DOCTYPE html>
            <html>
            <body>
              <div id="main-player" class="movie-player-container">
                <video id="player" data-trailer="https://cdn.reptyle.com/movies/32681/trailer_1080p.mp4"></video>
              </div>
              <section class="related-movies-grid">
                <h2>Related Movies</h2>
                <a href="/movies/32699" class="movie-card">
                  <video src="https://cdn.reptyle.com/movies/32699/preview_1080p.mp4"></video>
                </a>
                <a href="/movies/31500" class="movie-card">
                  <video data-trailer="https://cdn.reptyle.com/movies/31500/trailer_1080p.mp4"></video>
                </a>
              </section>
            </body>
            </html>
        """.trimIndent()

        val pageUrl = "https://app.reptyle.com/movies/32681"
        val anchor = StudioTrailerExtractor.buildSceneAnchor(pageUrl, null)
        val candidates = StudioTrailerExtractor.extractFromHtmlDocument(
            html = html,
            pageUrl = pageUrl,
            anchor = anchor
        )
        val best = StudioTrailerExtractor.pickBestCandidate(candidates, anchor)
        assertNotNull(best)
        assertEquals("https://cdn.reptyle.com/movies/32681/trailer_1080p.mp4", best!!.url)
    }

    @Test
    fun `rejects related movie preview when main player requires WebView so WebView fallback can run`() {
        val htmlOnlyRelated = """
            <!DOCTYPE html>
            <html>
            <body>
              <div id="app-root"></div>
              <div class="related-movies">
                <a href="/movies/32699">
                  <video src="https://cdn.reptyle.com/movies/32699/trailer_1080p.mp4"></video>
                </a>
              </div>
            </body>
            </html>
        """.trimIndent()

        val pageUrl = "https://app.reptyle.com/movies/32681"
        val anchor = StudioTrailerExtractor.buildSceneAnchor(pageUrl, null)
        val candidates = StudioTrailerExtractor.extractFromHtmlDocument(
            html = htmlOnlyRelated,
            pageUrl = pageUrl,
            anchor = anchor
        )
        val best = StudioTrailerExtractor.pickBestCandidate(candidates, anchor)
        // Must be null so StudioTrailerExtractor falls back to HeadlessWebViewTrailerSniffer instead of playing movie 32699!
        assertNull(best)
    }

    @Test
    fun `extracts full 1080p trailer over mediabook from Project1Service release JSON`() {
        val project1Json = """
            {
              "result": {
                "id": 11528120,
                "title": "Scene Release",
                "children": [
                  {
                    "id": 11528121,
                    "type": "trailer",
                    "videos": {
                      "full": {
                        "files": {
                          "1080p": {
                            "format": "mp4",
                            "urls": {
                              "view": "https://cdn.project1service.com/trailers/11528120_1080p.mp4?token=abc"
                            }
                          },
                          "720p": {
                            "format": "mp4",
                            "urls": {
                              "view": "https://cdn.project1service.com/trailers/11528120_720p.mp4?token=abc"
                            }
                          }
                        }
                      }
                    }
                  }
                ],
                "videos": {
                  "mediabook": {
                    "files": {
                      "mp4": {
                        "urls": {
                          "view": "https://cdn.project1service.com/mediabook/11528120_hover.mp4"
                        }
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val candidates = StudioTrailerExtractor.extractFromJsonString(
            jsonStr = project1Json,
            baseUrl = "https://www.example-p1.com/video/11528120/scene-release"
        )
        val best = StudioTrailerExtractor.pickBestCandidate(candidates)
        assertNotNull(best)
        assertEquals("https://cdn.project1service.com/trailers/11528120_1080p.mp4?token=abc", best!!.url)
    }

    @Test
    fun `extracts protocol-relative HTML5 video source and KVS obfuscated trailer URLs`() {
        val html = """
            <html>
            <body>
              <video id="player" poster="//cdn.example.com/poster.jpg">
                <source src="//trailers.example.com/videos/11527589/trailer_720p.mp4" type="video/mp4" label="720p" />
              </video>
              <script>
                var playerConfig = {
                  video_url: 'function/0/https://cdn.example.com/streams/trailer_1080p.mp4/'
                };
              </script>
            </body>
            </html>
        """.trimIndent()

        val candidates = StudioTrailerExtractor.extractFromHtmlDocument(
            html = html,
            pageUrl = "https://example.com/video/11527589/exposure"
        )
        val best = StudioTrailerExtractor.pickBestCandidate(candidates)
        assertNotNull(best)
        assertTrue(best!!.url.contains("1080p.mp4") || best.url.contains("720p.mp4"))
    }

    @Test
    fun `prioritizes studio-matching link www_freeuse_com over generic app_reptyle_com for Freeuse Fantasy`() {
        val scene = StashScene(
            id = "stash-freeuse-1",
            title = "Freeuse Security: Busty Officer Gets Groped and Fucked at Work",
            details = null,
            date = "2026-03-01",
            studioId = "fuf-1",
            studioName = "Freeuse Fantasy",
            studioLogo = null,
            parentStudioId = "ts-1",
            parentStudioName = "TeamSkeet",
            coverUrl = null,
            femalePerformers = emptyList(),
            allPerformers = emptyList(),
            studioUrl = "https://app.reptyle.com/movies/32711",
            sceneUrls = listOf(
                StashSceneLink(url = "https://app.reptyle.com/movies/32711", type = "STUDIO"),
                StashSceneLink(
                    url = "https://www.freeuse.com/movies/freeuse-security-busty-officer-gets-groped-and-fucked-at-work",
                    type = "STUDIO"
                )
            )
        )

        val bestStudioUrl = StashDbApiService.selectBestStudioUrlForScene(scene)
        assertEquals(
            "https://www.freeuse.com/movies/freeuse-security-busty-officer-gets-groped-and-fucked-at-work",
            bestStudioUrl
        )

        val candidates = StudioTrailerExtractor.buildCandidateSceneUrls(scene)
        assertEquals(
            "https://www.freeuse.com/movies/freeuse-security-busty-officer-gets-groped-and-fucked-at-work",
            candidates.first()
        )
    }

    @Test
    fun `extracts 1080p trailer from Gamma Entertainment Algolia response for Girlsway CuckoldSessions MommysBoy TabooHeat`() {
        val htmlWithEnv = """
            <html><head><script>
            window.env = {"api":{"algolia":{"applicationID":"TSMKFA364Q","apiKey":"testAlgoliaKey123"}}};
            </script></head><body></body></html>
        """.trimIndent()

        val creds = StudioTrailerExtractor.extractAlgoliaCredentials(htmlWithEnv, "https://www.girlsway.com")
        assertNotNull(creds)
        assertEquals("TSMKFA364Q", creds!!.first)
        assertEquals("testAlgoliaKey123", creds.second)

        val algoliaResponse = """
            {
              "results": [
                {
                  "hits": [
                    {
                      "clip_id": 288203,
                      "title": "Presentation Temptation",
                      "url_title": "Presentation-Temptation",
                      "video_formats": [
                        {
                          "format": "432p",
                          "trailer_url": "https://trailers-fame.gammacdn.com/6/3/1/9/61952/trailers/tr_147120_01_girlsway_432p.mp4"
                        },
                        {
                          "format": "1080p",
                          "trailer_url": "https://trailers-fame.gammacdn.com/6/3/1/9/61952/trailers/tr_147120_01_girlsway_1080p.mp4"
                        }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val pageUrl = "https://www.girlsway.com/en/video/girlsway/Presentation-Temptation/288203"
        val anchor = StudioTrailerExtractor.buildSceneAnchor(pageUrl, "Presentation Temptation")
        val candidates = StudioTrailerExtractor.parseGammaAlgoliaResponse(
            jsonStr = algoliaResponse,
            baseUrl = pageUrl,
            defaultHeaders = emptyMap(),
            anchor = anchor
        )
        val best = StudioTrailerExtractor.pickBestCandidate(candidates, anchor)
        assertNotNull(best)
        assertEquals(
            "https://trailers-fame.gammacdn.com/6/3/1/9/61952/trailers/tr_147120_01_girlsway_1080p.mp4",
            best!!.url
        )
    }

    @Test
    fun `extracts 720p mediabook from Project1Service API when Brazzers or Bangbros scene has only mediabook`() {
        val brazzersJson = """
            {
              "result": {
                "id": 11528328,
                "title": "Flexibly Yours",
                "type": "scene",
                "videos": {
                  "mediabook": {
                    "files": {
                      "320p": {
                        "format": "mp4",
                        "urls": {
                          "view": "https://prog-public-ht.project1content.com/eb338654/a/eb338654/mediabook/mediabook_320p.mp4"
                        }
                      },
                      "720p": {
                        "format": "mp4",
                        "urls": {
                          "view": "https://prog-public-ht.project1content.com/eb338654/a/eb338654/mediabook/mediabook_720p.mp4"
                        }
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val pageUrl = "https://www.brazzers.com/video/11528328/flexibly-yours"
        val anchor = StudioTrailerExtractor.buildSceneAnchor(pageUrl, "Flexibly Yours")
        val candidates = StudioTrailerExtractor.extractFromJsonString(
            jsonStr = brazzersJson,
            baseUrl = pageUrl,
            baseKeyPath = "project1_api",
            anchor = anchor
        )
        val best = StudioTrailerExtractor.pickBestCandidate(candidates, anchor)
        assertNotNull(best)
        assertEquals(
            "https://prog-public-ht.project1content.com/eb338654/a/eb338654/mediabook/mediabook_720p.mp4",
            best!!.url
        )
    }

    @Test
    fun `resolves Paper Street Media Cloudflare Stream 32-char hex ID from window __INITIAL_STATE__`() {
        val html = """
            <html><body><script>
            window.__INITIAL_STATE__ = {
              "content": {
                "moviesContent": {
                  "office-rivalry": {
                    "id": "office-rivalry",
                    "title": "Office Rivalry",
                    "video": "d5dafc5dcf6bb8ef68825e7aa3744815",
                    "videoSrc": "d5dafc5dcf6bb8ef68825e7aa3744815"
                  }
                },
                "homepageGallery": {
                  "other-scene": {
                    "id": "other-scene",
                    "title": "Other Scene",
                    "video": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
                  }
                }
              }
            };
            </script></body></html>
        """.trimIndent()

        val pageUrl = "https://www.freeuse.com/movies/office-rivalry"
        val anchor = StudioTrailerExtractor.buildSceneAnchor(pageUrl, "Office Rivalry")
        val candidates = StudioTrailerExtractor.extractFromHtmlDocument(
            html = html,
            pageUrl = pageUrl,
            sceneTitle = "Office Rivalry",
            anchor = anchor
        )
        val best = StudioTrailerExtractor.pickBestCandidate(candidates, anchor)
        assertNotNull(best)
        assertEquals("https://videodelivery.net/d5dafc5dcf6bb8ef68825e7aa3744815/manifest/video.m3u8", best!!.url)
        assertEquals("HLS", best.format)
    }

    @Test
    fun `rejects generic banner and slider promo videos on redirected landing pages`() {
        val redirectedHtml = """
            <html><body>
              <video id="bannerplayer">
                <source src="https://newsensations.com/tour_ns/slidervideo/FallSale/promo.mp4" type="video/mp4" />
              </video>
              <video class="bg-video">
                <source src="https://cdn.spizoo.com/promotion/media/sliders/background_desktop.webm" type="video/webm" />
              </video>
            </body></html>
        """.trimIndent()

        val pageUrl = "https://www.newsensations.com/tour_ns/updates/New-Sensations-Ashley-Tee-In-The-Room-Hotwife-Sharing-Rimming-Facial.html"
        val finalUrl = "https://newsensations.com/tour_ns_sfw/?nats=MC4w"
        assertTrue(StudioTrailerExtractor.wasRedirectedToGenericLandingPage(pageUrl, finalUrl))

        val anchor = StudioTrailerExtractor.buildSceneAnchor(pageUrl, "In The Room Hotwife")
        val candidates = StudioTrailerExtractor.extractFromHtmlDocument(
            html = redirectedHtml,
            pageUrl = pageUrl,
            anchor = anchor,
            requireStrictAnchorMatch = true
        )
        val best = StudioTrailerExtractor.pickBestCandidate(candidates, anchor)
        assertNull(best)
    }

    @Test
    fun `extracts trailing numeric release ID and dl8 or inline trailer for NaughtyAmerica scene URLs`() {
        val pageUrl = "https://www.naughtyamerica.com/scene/sample-scene-title-34079"
        assertEquals("34079", StudioTrailerExtractor.extractNumericReleaseId(pageUrl))

        val html = """
            <html>
            <head><script>console.log('analytics');</script></head>
            <body>
              <div class="main-player">
                <dl8-video>
                  <dl8-source src="https://trailers-ll.naughtyamerica.com/videos/34079/trailer_1080p.mp4" type="video/mp4" />
                </dl8-video>
              </div>
              <section class="related-scenes">
                <a href="/scene/other-scene-99999">
                  <video src="https://trailers-ll.naughtyamerica.com/videos/99999/trailer_1080p.mp4"></video>
                </a>
              </section>
            </body>
            </html>
        """.trimIndent()

        val anchor = StudioTrailerExtractor.buildSceneAnchor(pageUrl, "Sample Scene Title")
        val candidates = StudioTrailerExtractor.extractFromHtmlDocument(
            html = html,
            pageUrl = pageUrl,
            sceneTitle = "Sample Scene Title",
            anchor = anchor
        )
        val best = StudioTrailerExtractor.pickBestCandidate(candidates, anchor)
        assertNotNull(best)
        assertEquals("https://trailers-ll.naughtyamerica.com/videos/34079/trailer_1080p.mp4", best!!.url)
    }

    @Test
    fun `detects AdultEmpire storefronts jayspov and elegantangel extracts preview endpoints and recognizes m3u8-aapl streams`() {
        val jaysUrl = "https://www.jayspov.net/1801088/sample-streaming-scene-video.html"
        val elegantUrl = "https://www.elegantangel.com/1803000/sample-streaming-scene-video.html"

        assertTrue(StudioTrailerExtractor.isAdultEmpireStyleUrl(jaysUrl))
        assertTrue(StudioTrailerExtractor.isAdultEmpireStyleUrl(elegantUrl))
        assertEquals("1801088", StudioTrailerExtractor.extractNumericReleaseId(jaysUrl))
        assertEquals("1803000", StudioTrailerExtractor.extractNumericReleaseId(elegantUrl))
        assertTrue(StudioTrailerExtractor.AGE_GATE_COOKIES.contains("ageConfirmed=true"))

        val html = """
            <html><body>
              <a class="btn-trailer" data-href="/item/trailer/1801088">Watch Trailer</a>
            </body></html>
        """.trimIndent()
        val previewUrls = StudioTrailerExtractor.extractAdultEmpirePreviewUrls(html, jaysUrl, "1801088")
        assertTrue(previewUrls.contains("https://www.jayspov.net/item/trailer/1801088"))

        val azureHls = "https://stream.adultempire.com/1801088/preview.ism/manifest(format=m3u8-aapl)"
        assertTrue(StudioTrailerExtractor.isDirectMediaFileUrl(azureHls))
        assertEquals("HLS", StudioTrailerExtractor.detectFormat(azureHls))
    }

    @Test
    fun `extracts Inertia data-page trailer and fallback studio URL from ThePornDB scene pages`() {
        val tpdbUrl = "https://theporndb.net/scenes/c0dbe6d1-2424-4d35-9a3a-dbfe4a4cb98d"
        assertTrue(StudioTrailerExtractor.isThePornDbSceneUrl(tpdbUrl))

        val html = """
            <html>
            <head><script>window.appReady = true;</script></head>
            <body>
              <div id="app" data-page="{&quot;component&quot;:&quot;Scene&quot;,&quot;props&quot;:{&quot;scene&quot;:{&quot;id&quot;:&quot;c0dbe6d1-2424-4d35-9a3a-dbfe4a4cb98d&quot;,&quot;title&quot;:&quot;Sample Scene&quot;,&quot;url&quot;:&quot;https://www.brazzers.com/video/123456/sample-scene&quot;,&quot;trailer&quot;:&quot;https://cdn.example.com/trailers/sample_1080p.mp4&quot;}}}"></div>
            </body>
            </html>
        """.trimIndent()

        val (trailers, studioUrl) = StudioTrailerExtractor.extractThePornDbScenePayload(html)
        assertEquals(listOf("https://cdn.example.com/trailers/sample_1080p.mp4"), trailers)
        assertEquals("https://www.brazzers.com/video/123456/sample-scene", studioUrl)

        val candidates = StudioTrailerExtractor.extractFromHtmlDocument(html, tpdbUrl, sceneTitle = "Sample Scene")
        val best = StudioTrailerExtractor.pickBestCandidate(candidates)
        assertNotNull(best)
        assertEquals("https://cdn.example.com/trailers/sample_1080p.mp4", best!!.url)
    }

    @Test
    fun `supports MYLF and FamilyStrokes age-gate redirect detection and Cloudflare Stream trailer keys`() {
        assertTrue(StudioTrailerExtractor.PAPER_STREET_DOMAINS.any { it.equals("mylf.com", ignoreCase = true) })
        assertTrue(StudioTrailerExtractor.PAPER_STREET_DOMAINS.any { it.equals("familystrokes.com", ignoreCase = true) })
        assertTrue(
            StudioTrailerExtractor.wasRedirectedToGenericLandingPage(
                "https://www.mylf.com/movies/sample-movie",
                "https://www.mylf.com/age-verification"
            )
        )

        val firebaseJson = """
            {
              "id": "sample-movie",
              "title": "Sample Movie",
              "trailerId": "a1b2c3d4e5f60718293a4b5c6d7e8f90"
            }
        """.trimIndent()
        val pageUrl = "https://www.familystrokes.com/movies/sample-movie"
        val anchor = StudioTrailerExtractor.buildSceneAnchor(pageUrl, "Sample Movie")
        val candidates = StudioTrailerExtractor.extractFromJsonString(
            jsonStr = firebaseJson,
            baseUrl = pageUrl,
            baseKeyPath = "psm_firebase.scene_slug_match",
            anchor = anchor
        )
        val best = StudioTrailerExtractor.pickBestCandidate(candidates, anchor)
        assertNotNull(best)
        assertEquals("https://videodelivery.net/a1b2c3d4e5f60718293a4b5c6d7e8f90/manifest/video.m3u8", best!!.url)
        assertEquals("HLS", best.format)
    }
}


