package com.example.network

import com.example.ui.util.HomeSkeletonBlueprint
import com.example.util.CloudBackupCodec
import com.example.util.VaultUiPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class XhamsterCatalogScraperTest {

    @Test
    fun `buildProfilePageUrl handles all sorts qualities pages and profile types`() {
        val pornstarBase = "https://xhamster.com/pornstars/eva-elfie"
        val creatorBase = "https://xhamster.com/creators/sweetie-fox"
        val channelBase = "https://xhamster.com/channels/brazzers"

        // All 5 sorts on page 1 with Quality ALL
        assertEquals(
            "https://xhamster.com/pornstars/eva-elfie",
            XhamsterCatalogScraper.buildProfilePageUrl(pornstarBase, XhamsterProfileSort.TRENDING, XhamsterQualityFilter.ALL, 1)
        )
        assertEquals(
            "https://xhamster.com/pornstars/eva-elfie/newest",
            XhamsterCatalogScraper.buildProfilePageUrl(pornstarBase, XhamsterProfileSort.NEWEST, XhamsterQualityFilter.ALL, 1)
        )
        assertEquals(
            "https://xhamster.com/pornstars/eva-elfie/best",
            XhamsterCatalogScraper.buildProfilePageUrl(pornstarBase, XhamsterProfileSort.BEST_VIDEOS, XhamsterQualityFilter.ALL, 1)
        )
        assertEquals(
            "https://xhamster.com/pornstars/eva-elfie/most-viewed",
            XhamsterCatalogScraper.buildProfilePageUrl(pornstarBase, XhamsterProfileSort.VIEWS, XhamsterQualityFilter.ALL, 1)
        )
        assertEquals(
            "https://xhamster.com/pornstars/eva-elfie/most-commented",
            XhamsterCatalogScraper.buildProfilePageUrl(pornstarBase, XhamsterProfileSort.COMMENTS, XhamsterQualityFilter.ALL, 1)
        )

        // All 4 qualities + pagination >= 2 across Creators and Channels
        assertEquals(
            "https://xhamster.com/creators/sweetie-fox/hd/2",
            XhamsterCatalogScraper.buildProfilePageUrl(creatorBase, XhamsterProfileSort.TRENDING, XhamsterQualityFilter.Q720P, 2)
        )
        assertEquals(
            "https://xhamster.com/creators/sweetie-fox/hd/newest/3?quality=1080p",
            XhamsterCatalogScraper.buildProfilePageUrl(creatorBase, XhamsterProfileSort.NEWEST, XhamsterQualityFilter.Q1080P, 3)
        )
        assertEquals(
            "https://xhamster.com/channels/brazzers/4k/best/4",
            XhamsterCatalogScraper.buildProfilePageUrl(channelBase, XhamsterProfileSort.BEST_VIDEOS, XhamsterQualityFilter.Q2160P, 4)
        )

        // Normalizes dirty input URLs containing previous quality/sort/query/page segments
        assertEquals(
            "https://xhamster.com/pornstars/eva-elfie/hd/most-viewed/2?quality=1080p",
            XhamsterCatalogScraper.buildProfilePageUrl(
                "https://www.xhamster.com/pornstars/eva-elfie/hd/newest/5?quality=720p#top",
                XhamsterProfileSort.VIEWS,
                XhamsterQualityFilter.Q1080P,
                2
            )
        )
    }

    @Test
    fun `parseAutocompleteJson filters strictly to pornstars creators channels and ranks results`() {
        val sampleJson = """
            {
              "pornstars": [
                {
                  "name": "Eva Elfie",
                  "pageURL": "https://xhamster.com/pornstars/eva-elfie",
                  "avatar": "https://ic-nss.xhcdn.com/a/eva.jpg",
                  "videosCount": 420
                },
                {
                  "name": "Eva Elfie Duplicate",
                  "pageURL": "https://www.xhamster.com/pornstars/eva-elfie/newest",
                  "avatar": "https://ic-nss.xhcdn.com/a/eva2.jpg"
                }
              ],
              "creators": [
                {
                  "name": "Eva Studio Creator",
                  "url": "/creators/eva-studio-creator",
                  "avatarURL": "https://ic-nss.xhcdn.com/a/creator.jpg",
                  "videos": 85
                }
              ],
              "channels": [
                {
                  "name": "Best of Eva Elfie",
                  "url": "https://xhamster.com/channels/best-of-eva-elfie",
                  "logo": "https://ic-nss.xhcdn.com/a/channel.jpg"
                }
              ],
              "categories": [
                {
                  "name": "Eva Tag Category",
                  "url": "https://xhamster.com/categories/eva-tag",
                  "type": "category"
                }
              ],
              "tags": [
                {
                  "name": "Eva Tag",
                  "url": "https://xhamster.com/tags/eva",
                  "type": "tag"
                }
              ]
            }
        """.trimIndent()

        val parsed = XhamsterCatalogScraper.parseAutocompleteJson(sampleJson)
        assertEquals(3, parsed.size)
        assertTrue(parsed.any { it.profileUrl == "https://xhamster.com/pornstars/eva-elfie" && it.badgeType == "Pornstar" })
        assertTrue(parsed.any { it.profileUrl == "https://xhamster.com/creators/eva-studio-creator" && it.badgeType == "Creator" })
        assertTrue(parsed.any { it.profileUrl == "https://xhamster.com/channels/best-of-eva-elfie" && it.badgeType == "Channel" })
        assertFalse(parsed.any { it.profileUrl.contains("/categories/") || it.profileUrl.contains("/tags/") })

        val ranked = XhamsterCatalogScraper.rankSearchResults(parsed.reversed(), "Eva Elfie")
        assertEquals("Eva Elfie", ranked.first().name)
        assertEquals("Best of Eva Elfie", ranked[1].name)
        assertEquals("Eva Studio Creator", ranked[2].name)
    }

    @Test
    fun `parseProfileFeedFromHtml parses window initials preserving server order and pagination`() {
        val sampleHtml = """
            <!doctype html>
            <html>
            <head><title>Eva Elfie Porn Videos</title></head>
            <body>
            <script>
            window.initials = {
              "entity": {
                "name": "Eva Elfie",
                "avatarURL": "https://ic-nss.xhcdn.com/a/eva-avatar.jpg",
                "videosCount": 310,
                "subscribers": 950000
              },
              "pagesCategoryComponent": {
                "videoListProps": {
                  "videoThumbProps": [
                    {
                      "id": "xh101",
                      "title": "First Server Ordered Scene",
                      "pageURL": "https://xhamster.com/videos/first-scene-xh101",
                      "thumbURL": "https://thumb-p1.xhcdn.com/first.jpg",
                      "duration": 915,
                      "views": 1250000,
                      "isUHD": true,
                      "created": 1735689600
                    },
                    {
                      "id": "xh202",
                      "title": "Second Server Ordered Scene",
                      "pageURL": "/videos/second-scene-xh202",
                      "thumbURL": "https://thumb-p1.xhcdn.com/second.jpg",
                      "duration": 3665,
                      "views": 48200,
                      "isHD": true,
                      "created": 1735603200
                    }
                  ]
                },
                "paginationProps": {
                  "maxPages": 4
                }
              }
            };
            </script>
            </body>
            </html>
        """.trimIndent()

        val feed = XhamsterCatalogScraper.parseProfileFeedFromHtml(
            html = sampleHtml,
            fallbackName = "Eva Elfie",
            canonicalProfileUrl = "https://xhamster.com/pornstars/eva-elfie",
            currentPage = 1
        )

        assertTrue(feed.hasNextPage)
        assertEquals("Eva Elfie", feed.profileDetails?.name)
        assertEquals("https://ic-nss.xhcdn.com/a/eva-avatar.jpg", feed.profileDetails?.avatarUrl)
        assertEquals(2, feed.items.size)
        assertEquals("xh101", feed.items[0].id)
        assertEquals("First Server Ordered Scene", feed.items[0].title)
        assertEquals("15:15", feed.items[0].duration)
        assertEquals("4K", feed.items[0].qualityLabel)
        assertEquals("https://thumb-p1.xhcdn.com/first.jpg", feed.items[0].coverUrl)
        assertEquals("xh202", feed.items[1].id)
        assertEquals("1:01:05", feed.items[1].duration)
        assertEquals("HD", feed.items[1].qualityLabel)
        assertEquals("https://xhamster.com/videos/second-scene-xh202", feed.items[1].videoUrl)

        val lastPageFeed = XhamsterCatalogScraper.parseProfileFeedFromHtml(
            html = sampleHtml,
            fallbackName = "Eva Elfie",
            canonicalProfileUrl = "https://xhamster.com/pornstars/eva-elfie",
            currentPage = 4
        )
        assertFalse(lastPageFeed.hasNextPage)
    }

    @Test
    fun `preference key normalizes url variants and skeleton blueprint resolves 16 by 9 ratio`() {
        val k1 = XhamsterCatalogScraper.buildProfilePreferenceKey(
            "https://xhamster.com/pornstars/eva-elfie",
            "Eva Elfie"
        )
        val k2 = XhamsterCatalogScraper.buildProfilePreferenceKey(
            "https://www.xhamster.com/pornstars/eva-elfie/newest/2?quality=1080p",
            "Eva Elfie"
        )
        val k3 = XhamsterCatalogScraper.buildProfilePreferenceKey(
            XhamsterCatalogScraper.buildActorProfilePerformerId("https://xhamster.com/pornstars/eva-elfie"),
            "Eva Elfie"
        )
        assertEquals(k1, k2)
        assertEquals(k1, k3)

        val catalogId = XhamsterCatalogScraper.buildCustomCatalogueId(
            modelName = "Eva Elfie",
            profileUrl = "https://xhamster.com/pornstars/eva-elfie"
        )
        assertTrue(catalogId.startsWith(XhamsterCatalogScraper.CUSTOM_CATALOGUE_ID_PREFIX))
        assertFalse(HomeSkeletonBlueprint.resolveIsJavRatio(catalogId))
    }

    @Test
    fun `cloud backup codec round-trips custom xhamster catalogues`() {
        val sampleCatalogues = listOf(
            CustomXhamsterCatalogue(
                id = "XHAMSTER_MODEL:pornstars_eva-elfie",
                modelName = "Eva Elfie",
                profileUrl = "https://xhamster.com/pornstars/eva-elfie",
                avatarUrl = "https://ic-nss.xhcdn.com/a/eva.jpg",
                badgeType = "Pornstar",
                addedAt = 1735689600000L
            ),
            CustomXhamsterCatalogue(
                id = "XHAMSTER_MODEL:channels_brazzers",
                modelName = "Brazzers",
                profileUrl = "https://xhamster.com/channels/brazzers",
                avatarUrl = "https://ic-nss.xhcdn.com/a/brazzers.jpg",
                badgeType = "Channel",
                addedAt = 1735690000000L
            )
        )

        val encoded = CloudBackupCodec.encode(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            uiPrefs = VaultUiPreferences(customXhamsterCatalogues = sampleCatalogues)
        )
        assertEquals(2, encoded.customXhamsterCataloguesCount)
        assertEquals(2, encoded.totalItemsCount)

        val decoded = CloudBackupCodec.decode(encoded.payload).getOrThrow()
        val restored = decoded.uiPrefs?.customXhamsterCatalogues.orEmpty()
        assertEquals(2, restored.size)
        assertEquals("XHAMSTER_MODEL:pornstars_eva-elfie", restored[0].id)
        assertEquals("Eva Elfie", restored[0].modelName)
        assertEquals("https://xhamster.com/pornstars/eva-elfie", restored[0].profileUrl)
        assertEquals("Pornstar", restored[0].badgeType)
        assertEquals("XHAMSTER_MODEL:channels_brazzers", restored[1].id)
        assertEquals("Channel", restored[1].badgeType)
        assertEquals(2, decoded.totalItemCount)
    }

    @Test
    fun `parseAutocompleteJson handles live xHamster suggestModel payload and skips tag subqueries`() {
        val liveSuggestPayload = """
            [
              {
                "modelName": "suggestModel",
                "text": "<b>Eva</b> Elfie",
                "orientation": "straight",
                "type": 3,
                "type2": "pornstar",
                "plainText": "Eva Elfie",
                "link": "https://xhamster.com/pornstars/eva-elfie",
                "count": 194,
                "avatar": "https://ic-tt-nss.xhcdn.com/a/eva.png"
              },
              {
                "modelName": "suggestModel",
                "text": "<b>Eva</b> Keks",
                "orientation": "straight",
                "type": 3,
                "type2": "creator",
                "plainText": "Eva Keks",
                "link": "https://xhamster.com/creators/eva-keks",
                "count": 278,
                "avatar": "https://ic-tt-nss.xhcdn.com/a/keks.jpg"
              },
              {
                "modelName": "suggestModel",
                "text": "<b>Brazzers</b>",
                "orientation": "straight",
                "type": 2,
                "type2": "channel",
                "plainText": "Brazzers",
                "link": "https://xhamster.com/channels/brazzers",
                "count": 7152,
                "avatar": "https://thumb-v-nss.xhcdn.com/site/brazzers.jpg"
              },
              {
                "modelName": "suggestModel",
                "text": "<b>Eva</b> Elfie Anal",
                "orientation": null,
                "type": 7,
                "type2": "exactPornstar",
                "plainText": "Eva Elfie Anal",
                "link": "https://xhamster.com/pornstars/eva-elfie?tag=anal",
                "count": 0
              },
              {
                "modelName": "suggestModel",
                "text": "<b>Brazzers</b> MILF",
                "orientation": null,
                "type": 6,
                "type2": "exactChannel",
                "plainText": "Brazzers MILF",
                "link": "https://xhamster.com/channels/brazzers?tag=milf",
                "count": 0
              },
              {
                "modelName": "suggestModel",
                "text": "Eva XXX",
                "type": 9,
                "type2": "search",
                "plainText": "Eva XXX",
                "link": "https://xhamster.com/search/eva+xxx"
              }
            ]
        """.trimIndent()

        val parsed = XhamsterCatalogScraper.parseAutocompleteJson(liveSuggestPayload)
        assertEquals(3, parsed.size)

        val eva = parsed.first { it.profileUrl == "https://xhamster.com/pornstars/eva-elfie" }
        assertEquals("Eva Elfie", eva.name)
        assertEquals("Pornstar", eva.badgeType)
        assertEquals("194 videos", eva.videosCount)
        assertEquals("https://ic-tt-nss.xhcdn.com/a/eva.png", eva.avatarUrl)

        val keks = parsed.first { it.profileUrl == "https://xhamster.com/creators/eva-keks" }
        assertEquals("Eva Keks", keks.name)
        assertEquals("Creator", keks.badgeType)
        assertEquals("278 videos", keks.videosCount)

        val brazzers = parsed.first { it.profileUrl == "https://xhamster.com/channels/brazzers" }
        assertEquals("Brazzers", brazzers.name)
        assertEquals("Channel", brazzers.badgeType)
        assertEquals("7152 videos", brazzers.videosCount)
    }

    @Test
    fun `parseEntitiesFromHtml extracts window initials searchVideoSuggestions creators`() {
        val html = """
            <!doctype html>
            <html><body><script>
            window.initials = {
              "searchVideoSuggestions": {
                "creators": [
                  {
                    "type": "pornstar",
                    "name": "Iva Zan (Eva)",
                    "logo": "https://ic-tt-nss.xhcdn.com/a/iva.jpg",
                    "link": "https://xhamster.com/pornstars/iva-zan",
                    "subscribersCount": 4163
                  }
                ]
              }
            };
            </script></body></html>
        """.trimIndent()

        val parsed = XhamsterCatalogScraper.parseEntitiesFromHtml(html, "eva")
        assertEquals(1, parsed.size)
        assertEquals("Iva Zan (Eva)", parsed[0].name)
        assertEquals("https://xhamster.com/pornstars/iva-zan", parsed[0].profileUrl)
        assertEquals("https://ic-tt-nss.xhcdn.com/a/iva.jpg", parsed[0].avatarUrl)
        assertEquals("4.2K subs", parsed[0].subscribers)
    }

    @Test
    fun `parseProfileFeedFromHtml skips creator shorts merges newest and trending videos and reads paginationComponent lastPageNumber`() {
        val creatorHtml = """
            <!doctype html>
            <html>
            <body>
            <script>
            window.initials = {
              "momentsListComponent": {
                "videoThumbProps": [
                  {
                    "id": "short1",
                    "title": "Vertical Short Clip",
                    "pageURL": "https://xhamster.com/shorts/vertical-short-clip-short1",
                    "thumbURL": "https://thumb-p1.xhcdn.com/short1.jpg"
                  }
                ]
              },
              "newestVideoSectionComponent": {
                "videoListProps": {
                  "videoThumbProps": [
                    {
                      "id": "vid1",
                      "title": "Newest Creator Full Video",
                      "pageURL": "https://xhamster.com/videos/newest-creator-full-video-vid1",
                      "thumbURL": "https://thumb-p1.xhcdn.com/vid1.jpg",
                      "duration": 640,
                      "isHD": true
                    }
                  ]
                }
              },
              "trendingVideoSectionComponent": {
                "videoListProps": {
                  "videoThumbProps": [
                    {
                      "id": "vid1",
                      "title": "Newest Creator Full Video",
                      "pageURL": "https://xhamster.com/videos/newest-creator-full-video-vid1",
                      "thumbURL": "https://thumb-p1.xhcdn.com/vid1.jpg",
                      "duration": 640,
                      "isHD": true
                    },
                    {
                      "id": "vid2",
                      "title": "Trending Creator Full Video",
                      "pageURL": "https://xhamster.com/videos/trending-creator-full-video-vid2",
                      "thumbURL": "https://thumb-p1.xhcdn.com/vid2.jpg",
                      "duration": 1220,
                      "isUHD": true
                    }
                  ]
                }
              },
              "paginationComponent": {
                "currentPageNumber": 1,
                "lastPageNumber": 7
              }
            };
            </script>
            </body>
            </html>
        """.trimIndent()

        val page1 = XhamsterCatalogScraper.parseProfileFeedFromHtml(
            html = creatorHtml,
            fallbackName = "Sweetie Fox",
            canonicalProfileUrl = "https://xhamster.com/creators/sweetie-fox",
            currentPage = 1
        )
        assertEquals(2, page1.items.size)
        assertEquals("vid1", page1.items[0].id)
        assertEquals("vid2", page1.items[1].id)
        assertFalse(page1.items.any { it.videoUrl.contains("/shorts/") })
        assertTrue(page1.hasNextPage)

        val page7 = XhamsterCatalogScraper.parseProfileFeedFromHtml(
            html = creatorHtml,
            fallbackName = "Sweetie Fox",
            canonicalProfileUrl = "https://xhamster.com/creators/sweetie-fox",
            currentPage = 7
        )
        assertFalse(page7.hasNextPage)
    }

    @Test
    fun `pornhub v1 search autocomplete parses ranks and orders main search bar matches cleanly`() {
        val miaJson = """
            {
              "queries": ["Mia Khalifa", "Mia Malkova"],
              "models": [
                {"slug": "miulio", "name": "miulio", "rank": 0, "id": 1},
                {"slug": "mia-maripolla", "name": "Mia Maripolla", "rank": 2, "id": 2}
              ],
              "pornstars": [
                {"slug": "mia-malkova", "name": "Mia Malkova", "rank": 15, "id": 3},
                {"slug": "mia-khalifa", "name": "Mia Khalifa", "rank": 8, "id": 4}
              ],
              "channels": [
                {"slug": "mia-isabella", "name": "Mia Isabella", "rank": 1517, "id": 5},
                {"slug": "HeyMilf", "name": "Hey Milf", "rank": 86, "id": 6}
              ]
            }
        """.trimIndent()

        val parsed = PornhubScraper.parseSearchSuggestionsJson(miaJson)
        val ordered = PornhubScraper.orderAutocompletePerformers(parsed.performerItems, "mia")
        assertTrue(ordered.isNotEmpty())
        assertEquals("Mia Khalifa", ordered[0].name)
        assertEquals("#8", ordered[0].rank)
        assertEquals("Mia Malkova", ordered[1].name)
        assertFalse(ordered.any { it.name == "Hey Milf" })

        val brazzersJson = """
            {
              "models": [
                {"slug": "juan-brazzers", "name": "Juan Brazzers", "rank": 0}
              ],
              "channels": [
                {"slug": "Brazzers", "name": "Brazzers", "rank": 1},
                {"slug": "the-abella-show", "name": "The Abella Show", "rank": 904}
              ]
            }
        """.trimIndent()
        val orderedBrazzers = PornhubScraper.orderAutocompletePerformers(
            PornhubScraper.parseSearchSuggestionsJson(brazzersJson).performerItems,
            "brazzers"
        )
        assertEquals("Brazzers", orderedBrazzers.first().name)
        assertEquals("Channel", orderedBrazzers.first().badgeType)
        assertFalse(orderedBrazzers.any { it.name == "The Abella Show" })
    }

    @Test
    fun `xhamster html fallback excludes unrelated sidebar channels and result-count titles`() {
        val html = """
            <!doctype html>
            <html><body>
            <aside><a href="/channels/mature">Mature</a><a href="/channels/milf">MILF</a></aside>
            <main>
              <a href="/channels/search-celebrity-hd">Lana Porn Videos 3213 Results</a>
              <a href="/pornstars/lana-rhoades" title="Lana Rhoades">Lana Rhoades</a>
              <a href="/channels/hentai">Hentai</a>
            </main>
            </body></html>
        """.trimIndent()

        val parsed = XhamsterCatalogScraper.parseEntitiesFromHtml(html, "lana")
        assertEquals(1, parsed.size)
        assertEquals("Lana Rhoades", parsed[0].name)
        assertEquals("https://xhamster.com/pornstars/lana-rhoades", parsed[0].profileUrl)
    }
}
