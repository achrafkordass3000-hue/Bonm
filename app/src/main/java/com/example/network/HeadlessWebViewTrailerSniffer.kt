package com.example.network

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Off-screen Headless WebView Stream & API Sniffer (Layer 5 Fallback).
 * Executes client-side JavaScript on dynamic SPA studio pages (React/Next/Vue/Project1/VMG/Custom),
 * spoofs a 1280x720 HD viewport and bounding rects in JS (avoiding offscreen GPU surface crashes),
 * mocks IntersectionObserver & Page Visibility so lazy video players load immediately, filters out
 * "Related Movies" card previews, hooks fetch/XHR JSON responses, and intercepts direct .mp4 / .m3u8
 * media stream requests without decoding heavy video streams inside the headless renderer.
 */
object HeadlessWebViewTrailerSniffer {
    private const val TAG = "WebViewTrailerSniffer"

    // Serialize headless WebView instances so concurrent extractions never exhaust Chromium renderer memory
    private val webViewSemaphore = Semaphore(1)

    private val AD_AND_TRACKER_HOSTS = listOf(
        "doubleclick.net", "googlesyndication.com", "google-analytics.com",
        "googletagmanager.com", "juicyads.com", "exoclick.com", "tsyndicate.com",
        "trafficjunky.net", "realsrv.com", "popads.net", "magsrv.com", "clarity.ms",
        "hotjar.com", "sentry.io", "newrelic.com"
    )

    private const val INJECTED_SNIFFER_JS = """
        (function() {
            if (window.__vaultTrailerSnifferInstalled) return;
            window.__vaultTrailerSnifferInstalled = true;

            // 0. Spoof Page Visibility, Viewport dimensions & Element bounding rects in JS
            // so lazy video players initialize immediately without needing a huge GPU hardware surface
            try {
                Object.defineProperty(document, 'hidden', { get: function() { return false; }, configurable: true });
                Object.defineProperty(document, 'visibilityState', { get: function() { return 'visible'; }, configurable: true });
                Object.defineProperty(window, 'innerWidth', { get: function() { return 1280; }, configurable: true });
                Object.defineProperty(window, 'innerHeight', { get: function() { return 720; }, configurable: true });
                if (document.documentElement) {
                    Object.defineProperty(document.documentElement, 'clientWidth', { get: function() { return 1280; }, configurable: true });
                    Object.defineProperty(document.documentElement, 'clientHeight', { get: function() { return 720; }, configurable: true });
                }
                var origGetBCR = Element.prototype.getBoundingClientRect;
                if (origGetBCR) {
                    Element.prototype.getBoundingClientRect = function() {
                        var r = origGetBCR.apply(this, arguments);
                        if (r && r.width > 0 && r.height > 0) return r;
                        return {
                            top: 0, left: 0, bottom: 720, right: 1280,
                            width: 1280, height: 720, x: 0, y: 0,
                            toJSON: function() { return this; }
                        };
                    };
                }
            } catch (e) {}

            // 0b. Mock IntersectionObserver so lazy-loaded players (VMG / React / Next.js) believe they are 100% visible
            try {
                var MockIntersectionObserver = function(callback, options) {
                    this.callback = callback;
                    this.observe = function(target) {
                        var self = this;
                        setTimeout(function() {
                            try {
                                self.callback([{
                                    isIntersecting: true,
                                    intersectionRatio: 1.0,
                                    target: target,
                                    boundingClientRect: { top: 0, left: 0, width: 1280, height: 720, right: 1280, bottom: 720 },
                                    intersectionRect: { top: 0, left: 0, width: 1280, height: 720, right: 1280, bottom: 720 },
                                    rootBounds: { top: 0, left: 0, width: 1280, height: 720, right: 1280, bottom: 720 },
                                    time: Date.now()
                                }], self);
                            } catch (err) {}
                        }, 15);
                    };
                    this.unobserve = function() {};
                    this.disconnect = function() {};
                    this.takeRecords = function() { return []; };
                };
                window.IntersectionObserver = MockIntersectionObserver;
            } catch (e) {}

            var relatedTokens = [
                'related', 'similar', 'recommend', 'more-movies', 'more_movies', 'more-videos',
                'more_videos', 'more-scenes', 'other-scenes', 'other-movies', 'also-like',
                'you-may-like', 'suggestions', 'up-next', 'upnext', 'latest-releases',
                'recent-movies', 'sidebar', 'footer', 'widget-grid', 'relatedscenelistblock'
            ];

            function isInsideRelatedContainer(el) {
                try {
                    var cur = el;
                    var depth = 0;
                    var currentPath = (window.location.pathname || '').toLowerCase();
                    while (cur && depth < 12) {
                        var tag = (cur.tagName || '').toLowerCase();
                        if (tag === 'body' || tag === 'html') break;
                        var meta = ((cur.id || '') + ' ' + (cur.className || '') + ' ' + (cur.getAttribute && (cur.getAttribute('data-testid') || '') || '') + ' ' + (cur.getAttribute && (cur.getAttribute('data-block') || '') || '') + ' ' + (cur.getAttribute && (cur.getAttribute('aria-label') || '') || '')).toLowerCase();
                        for (var r = 0; r < relatedTokens.length; r++) {
                            if (meta.indexOf(relatedTokens[r]) !== -1) return true;
                        }
                        if (tag === 'a' && cur.getAttribute) {
                            var href = (cur.getAttribute('href') || '').trim().toLowerCase();
                            var isJoinLink = href.indexOf('/join') !== -1 || href.indexOf('signup') !== -1 || href.indexOf('register') !== -1 || href.indexOf('/login') !== -1 || href.indexOf('nats=') !== -1;
                            if (href && !isJoinLink && href.indexOf('#') !== 0 && href.indexOf('javascript:') !== 0 && currentPath.length > 4 && href.indexOf(currentPath) === -1) {
                                return true;
                            }
                        }
                        cur = cur.parentElement;
                        depth++;
                    }
                } catch (e) {}
                return false;
            }

            function isMainPlayerElement(el) {
                try {
                    var cur = el;
                    var depth = 0;
                    while (cur && depth < 8) {
                        var meta = ((cur.id || '') + ' ' + (cur.className || '') + ' ' + (cur.getAttribute && (cur.getAttribute('data-testid') || '') || '')).toLowerCase();
                        if (meta.indexOf('bannerplayer') !== -1 || meta.indexOf('slider') !== -1 || meta.indexOf('bg-video') !== -1) {
                            return false;
                        }
                        if (meta.indexOf('main-player') !== -1 || meta.indexOf('video-player') !== -1 ||
                            meta.indexOf('scene-player') !== -1 || meta.indexOf('movie-player') !== -1 ||
                            meta.indexOf('hero-player') !== -1 || meta.indexOf('player-container') !== -1 ||
                            (cur.id || '').toLowerCase() === 'player' || (cur.id || '').toLowerCase() === 'my-video') {
                            return true;
                        }
                        cur = cur.parentElement;
                        depth++;
                    }
                } catch (e) {}
                return false;
            }

            function reportCandidate(url, hint) {
                try {
                    if (url && typeof url === 'string' && url.length > 6 && window.__VaultTrailerBridge) {
                        window.__VaultTrailerBridge.onMediaCandidate(url, hint || 'js_dom');
                    }
                } catch (e) {}
            }

            function reportJson(url, text) {
                try {
                    if (text && typeof text === 'string' && text.length > 20 && window.__VaultTrailerBridge) {
                        var lower = text.toLowerCase();
                        if (lower.indexOf('.mp4') !== -1 || lower.indexOf('.m3u8') !== -1 || lower.indexOf('.mpd') !== -1 ||
                            lower.indexOf('trailer') !== -1 || lower.indexOf('preview') !== -1 ||
                            lower.indexOf('mediabook') !== -1 || lower.indexOf('videourl') !== -1 ||
                            lower.indexOf('video_url') !== -1 || lower.indexOf('videosrc') !== -1) {
                            window.__VaultTrailerBridge.onJsonPayload(url || window.location.href, text);
                        }
                    }
                } catch (e) {}
            }

            function shouldInspectResponseUrl(u) {
                if (!u) return true;
                var lu = String(u).toLowerCase();
                if (lu.indexOf('.png') !== -1 || lu.indexOf('.jpg') !== -1 || lu.indexOf('.jpeg') !== -1 ||
                    lu.indexOf('.webp') !== -1 || lu.indexOf('.gif') !== -1 || lu.indexOf('.svg') !== -1 ||
                    lu.indexOf('.css') !== -1 || lu.indexOf('.woff') !== -1 || lu.indexOf('.mp4') !== -1 ||
                    lu.indexOf('.ts') !== -1 || lu.indexOf('.m4s') !== -1) {
                    return false;
                }
                return true;
            }

            // 1. Hook window.fetch (filtered by URL & text/json Content-Type before cloning)
            try {
                var origFetch = window.fetch;
                if (origFetch) {
                    window.fetch = function() {
                        var fetchArgs = arguments;
                        var reqUrl = (fetchArgs[0] && fetchArgs[0].url) ? fetchArgs[0].url : String(fetchArgs[0] || '');
                        return origFetch.apply(this, fetchArgs).then(function(response) {
                            try {
                                if (shouldInspectResponseUrl(reqUrl)) {
                                    var ct = (response.headers && response.headers.get && response.headers.get('content-type') || '').toLowerCase();
                                    if (!ct || ct.indexOf('json') !== -1 || ct.indexOf('text') !== -1 || ct.indexOf('javascript') !== -1 || ct.indexOf('mpegurl') !== -1) {
                                        var clone = response.clone();
                                        clone.text().then(function(bodyText) {
                                            if (bodyText && bodyText.length <= 512000) {
                                                reportJson(reqUrl, bodyText);
                                            }
                                        }).catch(function(){});
                                    }
                                }
                            } catch (e) {}
                            return response;
                        });
                    };
                }
            } catch (e) {}

            // 2. Hook XMLHttpRequest (URL-filtered)
            try {
                var origOpen = XMLHttpRequest.prototype.open;
                var origSend = XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.open = function(method, url) {
                    this.__vaultUrl = String(url || '');
                    return origOpen.apply(this, arguments);
                };
                XMLHttpRequest.prototype.send = function() {
                    var xhr = this;
                    if (shouldInspectResponseUrl(xhr.__vaultUrl)) {
                        xhr.addEventListener('load', function() {
                            try {
                                if (xhr.responseType === '' || xhr.responseType === 'text') {
                                    if (xhr.responseText && xhr.responseText.length <= 512000) {
                                        reportJson(xhr.__vaultUrl, xhr.responseText);
                                    }
                                } else if (xhr.responseType === 'json' && xhr.response) {
                                    reportJson(xhr.__vaultUrl, JSON.stringify(xhr.response));
                                }
                            } catch (e) {}
                        });
                    }
                    return origSend.apply(this, arguments);
                };
            } catch (e) {}

            // 3. Hook HTMLMediaElement.play & load so we capture the stream URL without spinning up
            // Chromium's hardware video decoder inside the headless off-screen WebView!
            try {
                HTMLMediaElement.prototype.play = function() {
                    try {
                        this.muted = true;
                        var s = this.currentSrc || this.src || this.getAttribute('src');
                        if (s && s.indexOf('blob:') !== 0 && !isInsideRelatedContainer(this)) {
                            reportCandidate(s, isMainPlayerElement(this) ? 'main_player_trailer' : 'media_play_hook');
                        }
                        var sources = this.querySelectorAll ? this.querySelectorAll('source') : [];
                        for (var i = 0; i < sources.length; i++) {
                            var srcVal = sources[i].src || sources[i].getAttribute('src');
                            if (srcVal && srcVal.indexOf('blob:') !== 0 && !isInsideRelatedContainer(this)) {
                                reportCandidate(srcVal, isMainPlayerElement(this) ? 'main_player_trailer' : 'media_source_hook');
                            }
                        }
                    } catch (e) {}
                    return Promise.resolve();
                };
            } catch (e) {}

            function scanDomAndAutoTrigger() {
                try {
                    // Check __NEXT_DATA__, __NUXT_DATA__, window.__NUXT__, window.__INITIAL_STATE__, or Next.js App Router __next_f if hydrated
                    var nextScript = document.getElementById('__NEXT_DATA__');
                    if (nextScript && nextScript.textContent && !window.__vaultNextReported) {
                        window.__vaultNextReported = true;
                        reportJson(window.location.href, nextScript.textContent);
                    }
                    var nuxtScript = document.getElementById('__NUXT_DATA__');
                    if (nuxtScript && nuxtScript.textContent && !window.__vaultNuxtDataReported) {
                        window.__vaultNuxtDataReported = true;
                        reportJson(window.location.href, nuxtScript.textContent);
                    }
                    if (window.__NUXT__ && !window.__vaultNuxtObjReported) {
                        window.__vaultNuxtObjReported = true;
                        try {
                            reportJson(window.location.href, JSON.stringify(window.__NUXT__));
                        } catch (e) {}
                    }
                    if (window.__INITIAL_STATE__ && !window.__vaultInitialStateReported) {
                        window.__vaultInitialStateReported = true;
                        try {
                            reportJson(window.location.href, JSON.stringify(window.__INITIAL_STATE__));
                        } catch (e) {}
                    }
                    if (window.__next_f && Array.isArray(window.__next_f) && !window.__vaultNextFlightReported) {
                        window.__vaultNextFlightReported = true;
                        try {
                            reportJson(window.location.href, JSON.stringify(window.__next_f));
                        } catch (e) {}
                    }
                    if (!window.__vaultInertiaReported) {
                        var inertiaEl = document.querySelector('[data-page]');
                        var dataPage = inertiaEl && inertiaEl.getAttribute('data-page');
                        if (dataPage && dataPage.length > 20) {
                            window.__vaultInertiaReported = true;
                            reportJson(window.location.href, dataPage);
                        }
                    }

                    // Scan all <video>, <source>, <dl8-video>, and Cloudflare <stream> elements (excluding Related Movies grids!)
                    var mediaEls = document.querySelectorAll('video, video source, dl8-video, dl8-source, stream[src], [data-trailer], [data-trailer-url], [data-preview], [data-preview-url], [data-video-src], [data-video-url], [data-source], [data-file], [data-stream], [data-clip], [data-mp4], [data-hls]');
                    for (var i = 0; i < mediaEls.length; i++) {
                        var el = mediaEls[i];
                        if (isInsideRelatedContainer(el)) continue;
                        var isMain = isMainPlayerElement(el);
                        var prefix = isMain ? 'main_player_trailer_' : 'dom_';
                        var attrs = ['currentSrc', 'src', 'data-trailer', 'data-trailer-url', 'data-video-src', 'data-video-url', 'data-source', 'data-file', 'data-stream', 'data-clip', 'data-mp4', 'data-hls', 'data-src', 'data-preview', 'data-preview-url'];
                        for (var j = 0; j < attrs.length; j++) {
                            var a = attrs[j];
                            var val = (a === 'currentSrc' || a === 'src') ? (el[a] || (el.getAttribute && el.getAttribute(a))) : (el.getAttribute && el.getAttribute(a));
                            if (val && typeof val === 'string' && val.indexOf('blob:') !== 0 && val.indexOf('data:') !== 0) {
                                if (/^[a-f0-9]{32}$/i.test(val.trim())) {
                                    reportCandidate('https://videodelivery.net/' + val.trim() + '/manifest/video.m3u8', prefix + 'cf_stream');
                                } else {
                                    reportCandidate(val, prefix + a);
                                }
                            }
                        }
                    }

                    // Auto-click Age Verification & Main Trailer/Play buttons safely (ignoring related cards & signup links)
                    var clickables = document.querySelectorAll('button, a, div[role="button"], span[role="button"], [class*="trailer"], [data-testid*="trailer"], [class*="preview"], [class*="play-btn"], [class*="playButton"], [id*="age"], [class*="age-confirm"], [data-action*="trailer"], [data-action*="preview"]');
                    for (var k = 0; k < clickables.length; k++) {
                        var btn = clickables[k];
                        if (btn.__vaultClicked) continue;
                        if (isInsideRelatedContainer(btn)) continue;
                        var rawText = (btn.innerText || btn.textContent || '').trim().toLowerCase();
                        var txt = (rawText + ' ' + (btn.id || '') + ' ' + (btn.getAttribute('aria-label') || '') + ' ' + (btn.getAttribute('title') || '') + ' ' + (btn.className || '')).toLowerCase();
                        var href = (btn.getAttribute('href') || '').toLowerCase();
                        if (href.indexOf('join') !== -1 || href.indexOf('signup') !== -1 || href.indexOf('register') !== -1 ||
                            href.indexOf('login') !== -1 || href.indexOf('/cart') !== -1 || href.indexOf('/buy') !== -1 ||
                            href.indexOf('download') !== -1) {
                            continue;
                        }
                        var isAgeGate = (
                            txt.indexOf('18+') !== -1 || txt.indexOf('i am 18') !== -1 || txt.indexOf('over 18') !== -1 ||
                            txt.indexOf('enter site') !== -1 || txt.indexOf('i agree') !== -1 ||
                            txt.indexOf('ageconfirm') !== -1 || txt.indexOf('age-confirm') !== -1 ||
                            txt.indexOf('age_confirm') !== -1 || txt.indexOf('confirm age') !== -1 ||
                            txt.indexOf('yes, i am') !== -1 ||
                            (rawText === 'enter' && (txt.indexOf('age') !== -1 || txt.indexOf('modal') !== -1 || txt.indexOf('disclaimer') !== -1 || txt.indexOf('verify') !== -1))
                        );
                        var isTrailerBtn = (
                            txt.indexOf('trailer') !== -1 || txt.indexOf('watch preview') !== -1 ||
                            txt.indexOf('play preview') !== -1 || txt.indexOf('free preview') !== -1 ||
                            txt.indexOf('scene preview') !== -1 || txt.indexOf('btn-preview') !== -1 ||
                            rawText === 'preview' ||
                            (isMainPlayerElement(btn) && txt.indexOf('play') !== -1)
                        );
                        if (isAgeGate || isTrailerBtn) {
                            btn.__vaultClicked = true;
                            try { btn.click(); } catch (e) {}
                        }
                    }
                } catch (e) {}
            }

            scanDomAndAutoTrigger();
            var __vaultScanTimer = null;
            var __vaultScanCount = 0;
            function scheduleDomScan() {
                if (__vaultScanTimer || __vaultScanCount >= 10) return;
                __vaultScanTimer = setTimeout(function() {
                    __vaultScanTimer = null;
                    __vaultScanCount++;
                    scanDomAndAutoTrigger();
                }, 350);
            }
            try {
                if (window.MutationObserver && document.documentElement) {
                    var mo = new MutationObserver(scheduleDomScan);
                    mo.observe(document.documentElement, { childList: true, subtree: true });
                    setTimeout(function() { try { mo.disconnect(); } catch (e) {} }, 8500);
                }
            } catch (e) {}
            var __vaultFallbackInterval = setInterval(function() {
                if (__vaultScanCount >= 10) {
                    clearInterval(__vaultFallbackInterval);
                    return;
                }
                __vaultScanCount++;
                scanDomAndAutoTrigger();
            }, 900);
            setTimeout(function() { clearInterval(__vaultFallbackInterval); }, 8500);
        })();
    """

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun sniffTrailer(
        context: Context,
        targetUrl: String,
        sceneTitle: String? = null,
        timeoutMs: Long = 9_500L
    ): ResolvedTrailer? = webViewSemaphore.withPermit {
        val resultDeferred = CompletableDeferred<ResolvedTrailer?>()
        val candidates = CopyOnWriteArrayList<ScoredTrailerCandidate>()
        val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val origin = StudioTrailerExtractor.extractOrigin(targetUrl)
        val anchor = StudioTrailerExtractor.buildSceneAnchor(targetUrl, sceneTitle)
        val mainHandler = Handler(Looper.getMainLooper())
        val isCleanedUp = AtomicBoolean(false)
        val seenInstanceTokens = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        var webViewRef: WebView? = null

        fun safeCleanupWebView() {
            if (!isCleanedUp.compareAndSet(false, true)) return
            mainHandler.post {
                try {
                    webViewRef?.apply {
                        stopLoading()
                        loadUrl("about:blank")
                        onPause()
                        pauseTimers()
                        webChromeClient = null
                        webViewClient = WebViewClient()
                        removeJavascriptInterface("__VaultTrailerBridge")
                        clearCache(false)
                        clearHistory()
                        removeAllViews()
                        destroy()
                    }
                } catch (_: Throwable) {
                } finally {
                    webViewRef = null
                }
            }
        }

        fun completeAndCleanup(resolved: ResolvedTrailer?) {
            if (resultDeferred.complete(resolved)) {
                safeCleanupWebView()
            }
        }

        fun evaluateAndMaybeComplete(candidate: ScoredTrailerCandidate) {
            if (resultDeferred.isCompleted) return
            if (!StudioTrailerExtractor.isPlayableCandidateUrl(candidate.url)) return
            if (anchor.conflictsWithOtherNumericId(candidate.url)) return
            if (candidate.score < 320) return

            candidates.add(candidate)
            // Complete immediately if it's a verified main-player or scene-anchored trailer (score >= 700);
            // otherwise wait 500ms so if the main player stream loads right after a generic preview, the main stream wins!
            if (candidate.score >= 700) {
                completeAndCleanup(
                    ResolvedTrailer(
                        url = candidate.url,
                        format = candidate.format,
                        headers = candidate.headers,
                        qualityLabel = candidate.qualityLabel,
                        fromWebView = true
                    )
                )
            } else {
                bgScope.launch {
                    delay(500L)
                    if (!resultDeferred.isCompleted) {
                        val best = candidates.maxByOrNull { it.score } ?: candidate
                        completeAndCleanup(
                            ResolvedTrailer(
                                url = best.url,
                                format = best.format,
                                headers = best.headers,
                                qualityLabel = best.qualityLabel,
                                fromWebView = true
                            )
                        )
                    }
                }
            }
        }

        try {
            withContext(Dispatchers.Main) {
                val appContext = context.applicationContext
                val webView = WebView(appContext)
                webViewRef = webView

                // Use software layer on a minimal surface while spoofing 1280x720 in JS;
                // this prevents Chromium GPU rendernode & hardware surface crashes on emulators.
                webView.setLayerType(View.LAYER_TYPE_SOFTWARE, null)

                val cookieManager = CookieManager.getInstance()
                cookieManager.setAcceptCookie(true)
                cookieManager.setAcceptThirdPartyCookies(webView, true)

                // Seed age verification cookies on both the target origin and root domain (for subdomains)
                val rootDomain = try {
                    val host = java.net.URI(origin).host?.lowercase().orEmpty()
                    val parts = host.split('.')
                    if (parts.size >= 2) ".${parts[parts.size - 2]}.${parts[parts.size - 1]}" else null
                } catch (_: Exception) {
                    null
                }
                for (cookiePair in StudioTrailerExtractor.AGE_GATE_COOKIES.split(";")) {
                    val trimmed = cookiePair.trim()
                    if (trimmed.isNotEmpty()) {
                        cookieManager.setCookie(origin, "$trimmed; path=/")
                        if (!rootDomain.isNullOrBlank()) {
                            cookieManager.setCookie(origin, "$trimmed; domain=$rootDomain; path=/")
                        }
                    }
                }

                webView.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    databaseEnabled = true
                    mediaPlaybackRequiresUserGesture = false
                    loadsImagesAutomatically = false
                    blockNetworkImage = true
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                    userAgentString = StudioTrailerExtractor.DEFAULT_UA
                    cacheMode = WebSettings.LOAD_NO_CACHE
                }

                webView.addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun onMediaCandidate(rawUrl: String?, hint: String?) {
                            if (rawUrl.isNullOrBlank() || resultDeferred.isCompleted) return
                            val resolved = StudioTrailerExtractor.resolveStreamUrl(rawUrl, targetUrl) ?: return
                            if (anchor.conflictsWithOtherNumericId(resolved)) return

                            if (StudioTrailerExtractor.isLikelyVideoStreamUrl(resolved, hint ?: "js_dom") ||
                                StudioTrailerExtractor.isDirectMediaFileUrl(resolved)
                            ) {
                                val cookies = try {
                                    cookieManager.getCookie(resolved) ?: cookieManager.getCookie(targetUrl) ?: ""
                                } catch (_: Exception) {
                                    ""
                                }
                                val headers = buildMap {
                                    put("User-Agent", StudioTrailerExtractor.DEFAULT_UA)
                                    put("Referer", targetUrl)
                                    put("Origin", origin)
                                    if (cookies.isNotBlank()) put("Cookie", cookies)
                                }
                                val hintStr = hint ?: "trailer"
                                val base = if (hintStr.contains("main_player")) 660 else 560
                                val score = base + StudioTrailerExtractor.scoreResolutionAndKeywords(resolved, hintStr, anchor)
                                evaluateAndMaybeComplete(
                                    ScoredTrailerCandidate(
                                        url = resolved,
                                        format = StudioTrailerExtractor.detectFormat(resolved),
                                        score = score,
                                        qualityLabel = "Trailer",
                                        headers = headers
                                    )
                                )
                            }
                        }

                        @JavascriptInterface
                        fun onJsonPayload(endpointUrl: String?, jsonText: String?) {
                            if (jsonText.isNullOrBlank() || resultDeferred.isCompleted) return
                            bgScope.launch {
                                val cookies = try {
                                    cookieManager.getCookie(targetUrl).orEmpty()
                                } catch (_: Exception) {
                                    ""
                                }
                                val headers = buildMap {
                                    put("User-Agent", StudioTrailerExtractor.DEFAULT_UA)
                                    put("Referer", targetUrl)
                                    put("Origin", origin)
                                    if (cookies.isNotBlank()) put("Cookie", cookies)
                                }
                                val extracted = StudioTrailerExtractor.extractFromJsonString(
                                    jsonStr = jsonText,
                                    baseUrl = endpointUrl?.takeIf { it.startsWith("http") } ?: targetUrl,
                                    defaultHeaders = headers,
                                    baseKeyPath = "xhr_json",
                                    anchor = anchor
                                )
                                val best = extracted.maxByOrNull { it.score }
                                if (best != null) {
                                    evaluateAndMaybeComplete(best)
                                }
                            }
                        }
                    },
                    "__VaultTrailerBridge"
                )

                webView.webChromeClient = WebChromeClient()

                webView.webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        if (!isCleanedUp.get()) {
                            view?.evaluateJavascript(INJECTED_SNIFFER_JS, null)
                        }
                    }

                    override fun onPageCommitVisible(view: WebView?, url: String?) {
                        super.onPageCommitVisible(view, url)
                        if (!isCleanedUp.get()) {
                            view?.evaluateJavascript(INJECTED_SNIFFER_JS, null)
                        }
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (!isCleanedUp.get()) {
                            view?.evaluateJavascript(INJECTED_SNIFFER_JS, null)
                        }
                    }

                    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                        handler?.cancel()
                    }

                    // CRITICAL: Prevent Chromium isolated renderer process crashes from terminating the host app!
                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: RenderProcessGoneDetail?
                    ): Boolean {
                        val didCrash = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            detail?.didCrash() == true
                        } else {
                            false
                        }
                        Log.w(TAG, "WebView renderer process gone (didCrash=$didCrash) for $targetUrl; recovering gracefully.")
                        val fallback = candidates.maxByOrNull { it.score }?.let { best ->
                            ResolvedTrailer(
                                url = best.url,
                                format = best.format,
                                headers = best.headers,
                                qualityLabel = best.qualityLabel,
                                fromWebView = true
                            )
                        }
                        completeAndCleanup(fallback)
                        return true
                    }

                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val reqUrl = request?.url?.toString() ?: return null
                        val lowerUrl = reqUrl.lowercase()

                        // 1. Block known ad & analytics trackers, fonts, CSS, and images for speed and low memory
                        val cleanPath = lowerUrl.substringBefore("?")
                        if (AD_AND_TRACKER_HOSTS.any { lowerUrl.contains(it) } ||
                            cleanPath.endsWith(".woff2") || cleanPath.endsWith(".woff") ||
                            cleanPath.endsWith(".ttf") || cleanPath.endsWith(".otf") ||
                            cleanPath.endsWith(".css") || cleanPath.endsWith(".png") ||
                            cleanPath.endsWith(".jpg") || cleanPath.endsWith(".jpeg") ||
                            cleanPath.endsWith(".webp") || cleanPath.endsWith(".gif") ||
                            cleanPath.endsWith(".svg") || cleanPath.endsWith(".ico") ||
                            cleanPath.endsWith(".avif")
                        ) {
                            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        }

                        val reqHeaders = request.requestHeaders ?: emptyMap()

                        // 2. Intercept Project1Service API token or JSON API requests (deduplicated per token)
                        val instanceHeader = reqHeaders.entries.firstOrNull {
                            it.key.equals("Instance", ignoreCase = true)
                        }?.value

                        if (!instanceHeader.isNullOrBlank() && !resultDeferred.isCompleted && seenInstanceTokens.add(instanceHeader)) {
                            val releaseId = anchor.releaseId ?: StudioTrailerExtractor.extractNumericReleaseId(reqUrl)
                            bgScope.launch {
                                val cookies = try {
                                    cookieManager.getCookie(targetUrl).orEmpty()
                                } catch (_: Exception) {
                                    ""
                                }
                                val playbackHeaders = buildMap {
                                    put("User-Agent", StudioTrailerExtractor.DEFAULT_UA)
                                    put("Referer", targetUrl)
                                    put("Origin", origin)
                                    if (cookies.isNotBlank()) put("Cookie", cookies)
                                }
                                val apiCandidates = StudioTrailerExtractor.queryProject1ServiceApi(
                                    releaseId = releaseId,
                                    sceneTitle = sceneTitle,
                                    instanceToken = instanceHeader,
                                    origin = origin,
                                    referer = targetUrl,
                                    playbackHeaders = playbackHeaders,
                                    anchor = anchor
                                )
                                val best = apiCandidates.maxByOrNull { it.score }
                                if (best != null) {
                                    evaluateAndMaybeComplete(best)
                                }
                            }
                        }

                        // 3. Intercept direct media stream requests (.mp4, .m3u8, .webm)
                        val acceptHeader = reqHeaders["Accept"].orEmpty().lowercase()
                        val isVideoDestination = reqHeaders["Sec-Fetch-Dest"].equals("video", ignoreCase = true) ||
                            acceptHeader.startsWith("video/")

                        if (!anchor.conflictsWithOtherNumericId(reqUrl) &&
                            (StudioTrailerExtractor.isDirectMediaFileUrl(reqUrl) ||
                                (isVideoDestination && StudioTrailerExtractor.isPlayableCandidateUrl(reqUrl)) ||
                                StudioTrailerExtractor.isLikelyVideoStreamUrl(reqUrl, "network_intercept_video_stream"))
                        ) {
                            val cookies = try {
                                cookieManager.getCookie(reqUrl) ?: cookieManager.getCookie(targetUrl) ?: ""
                            } catch (_: Exception) {
                                ""
                            }
                            val capturedHeaders = buildMap {
                                put("User-Agent", reqHeaders["User-Agent"] ?: StudioTrailerExtractor.DEFAULT_UA)
                                put("Referer", reqHeaders["Referer"] ?: targetUrl)
                                put("Origin", reqHeaders["Origin"] ?: origin)
                                if (cookies.isNotBlank()) put("Cookie", cookies)
                            }
                            val score = 600 + StudioTrailerExtractor.scoreResolutionAndKeywords(reqUrl, "network_intercept_video_stream", anchor)
                            evaluateAndMaybeComplete(
                                ScoredTrailerCandidate(
                                    url = reqUrl,
                                    format = StudioTrailerExtractor.detectFormat(reqUrl),
                                    score = score,
                                    qualityLabel = "Trailer",
                                    headers = capturedHeaders
                                )
                            )

                            // Block heavy binary video downloads (.mp4/.webm/.ts) inside the headless WebView once captured
                            // so Chromium never spawns an offscreen hardware video decoder that could crash the renderer!
                            if (isVideoDestination || lowerUrl.contains(".mp4") || lowerUrl.contains(".webm") || lowerUrl.contains(".m4s")) {
                                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                            }
                        }

                        return super.shouldInterceptRequest(view, request)
                    }
                }

                val extraHeaders = mapOf(
                    "Referer" to "$origin/",
                    "Accept-Language" to "en-US,en;q=0.9"
                )
                webView.loadUrl(targetUrl, extraHeaders)
            }

            val immediateWinner = withTimeoutOrNull(timeoutMs) {
                resultDeferred.await()
            }
            if (immediateWinner != null) {
                val cand = ScoredTrailerCandidate(
                    url = immediateWinner.url,
                    format = immediateWinner.format,
                    score = 600,
                    qualityLabel = immediateWinner.qualityLabel,
                    headers = immediateWinner.headers
                )
                StudioTrailerExtractor.verifyPlayableStream(cand, fromWebView = true)?.let {
                    return it
                }
            }

            return StudioTrailerExtractor.selectAndVerifyPlayableCandidate(candidates, anchor)?.copy(fromWebView = true)
        } catch (e: Exception) {
            Log.w(TAG, "HeadlessWebViewTrailerSniffer error for $targetUrl: ${e.message}")
            return null
        } finally {
            bgScope.cancel()
            safeCleanupWebView()
        }
    }
}
