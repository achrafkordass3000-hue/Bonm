package com.example.ui

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.AppDatabase
import com.example.data.local.entity.*
import com.example.data.repository.VaultRepository
import com.example.network.*
import com.example.data.util.CloudSyncSafetyEngine
import com.example.data.util.CloudUploadSafetyDecision
import com.example.data.util.SupabaseSyncConflictPrompt
import com.example.data.util.VaultSnapshotEntry
import com.example.data.util.VaultSnapshotReason
import com.example.data.util.VaultSnapshotStore
import com.example.notifications.BackgroundSyncState
import com.example.notifications.NotificationSyncEngine
import com.example.notifications.NotificationSyncMetadata
import com.example.notifications.NotificationSyncScheduler
import com.example.ui.player.SharedPlayerManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class SortMode {
    CARD_NEWEST,      // New (Card Date - Newest)
    CARD_OLDEST,      // Old (Card Date - Oldest)
    RECENTLY_ADDED,   // Recently Added (Added to app date - Newest)
    OLDEST_ADDED,     // Oldest Added (Added to app date - Oldest)
    NEWEST,           // Backward compatibility (maps to CARD_NEWEST)
    OLDEST,           // Backward compatibility (maps to CARD_OLDEST)
    TITLE_AZ,
    TITLE_ZA
}

enum class SettingsSection {
    MAIN_MENU,
    PROFILE,
    DISPLAY,
    CAPTIONS,
    PRIVACY,
    NOTIFICATIONS,
    INTEGRATIONS,
    FILTER,
    SAMPLE_DATA,
    CATALOGUES_MANAGEMENT
}

enum class ActorStudioTab {
    ACTORS,
    STUDIOS
}

enum class RouteLayer {
    PRIMARY_TAB,
    SECONDARY
}

data class RoutePolicy(
    val layer: RouteLayer,
    val ownerTabId: String,
    val showBottomBar: Boolean,
    val preserveHomeSearch: Boolean = false,
    val hideBottomBarOnSettingsSubScreen: Boolean = false
)

sealed class ScreenState {
    abstract val canonicalKey: String
    abstract val routePolicy: RoutePolicy

    object Home : ScreenState() {
        override val canonicalKey: String = "primary_tab_0"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.PRIMARY_TAB,
            ownerTabId = "home",
            showBottomBar = true,
            preserveHomeSearch = true
        )
    }

    object Bookmarks : ScreenState() {
        override val canonicalKey: String = "secondary:bookmarks"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = true,
            preserveHomeSearch = true
        )
    }

    data class AddEditLink(val linkId: String? = null) : ScreenState() {
        override val canonicalKey: String
            get() = "secondary:add_edit_link:${linkId?.trim().orEmpty().ifEmpty { "new" }}"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = false,
            preserveHomeSearch = true
        )
    }

    @Deprecated("Mapped to ActorStudio with ACTORS tab in navigateTo")
    object Actors : ScreenState() {
        override val canonicalKey: String = "primary_tab_1"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.PRIMARY_TAB,
            ownerTabId = "actor_studio",
            showBottomBar = true
        )
    }

    @Deprecated("Mapped to ActorStudio with STUDIOS tab in navigateTo")
    object Studios : ScreenState() {
        override val canonicalKey: String = "primary_tab_1"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.PRIMARY_TAB,
            ownerTabId = "actor_studio",
            showBottomBar = true
        )
    }

    object ActorStudio : ScreenState() {
        override val canonicalKey: String = "primary_tab_1"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.PRIMARY_TAB,
            ownerTabId = "actor_studio",
            showBottomBar = true
        )
    }

    object Onlyhaven : ScreenState() {
        override val canonicalKey: String = "primary_tab_2"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.PRIMARY_TAB,
            ownerTabId = "onlyhaven",
            showBottomBar = true
        )
    }

    data class OnlyhavenCreatorDetails(val creator: com.example.network.OnlyhavenCreator) : ScreenState() {
        override val canonicalKey: String
            get() = "secondary:onlyhaven_creator:${creator.service.trim().lowercase()}:${creator.id.trim()}"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "onlyhaven",
            showBottomBar = false
        )
    }

    object OnlyhavenSavedCreators : ScreenState() {
        override val canonicalKey: String = "secondary:onlyhaven_saved_creators"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "onlyhaven",
            showBottomBar = false
        )
    }

    object Pawchive : ScreenState() {
        override val canonicalKey: String = "secondary:pawchive"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "onlyhaven",
            showBottomBar = false
        )
    }

    object PawchiveSaved : ScreenState() {
        override val canonicalKey: String = "secondary:pawchive_saved"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "onlyhaven",
            showBottomBar = false
        )
    }

    object Settings : ScreenState() {
        override val canonicalKey: String = "primary_tab_4"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.PRIMARY_TAB,
            ownerTabId = "settings",
            showBottomBar = true,
            hideBottomBarOnSettingsSubScreen = true
        )
    }

    object Kanime : ScreenState() {
        override val canonicalKey: String = "primary_tab_3"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.PRIMARY_TAB,
            ownerTabId = "kanime",
            showBottomBar = true
        )
    }

    data class KanimeCatalog(val order: com.example.network.KanimeSortOrder) : ScreenState() {
        override val canonicalKey: String
            get() = "secondary:kanime_catalog:${order.name}"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "kanime",
            showBottomBar = false
        )
    }

    data class KanimeEpisodes(val item: com.example.network.KstreamMediaItem) : ScreenState() {
        override val canonicalKey: String
            get() = "secondary:kanime_episodes:${item.id.trim()}"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "kanime",
            showBottomBar = false
        )
    }

    object KanimeSaved : ScreenState() {
        override val canonicalKey: String = "secondary:kanime_saved"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "kanime",
            showBottomBar = false
        )
    }

    object KanimeHistory : ScreenState() {
        override val canonicalKey: String = "secondary:kanime_history"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "kanime",
            showBottomBar = false
        )
    }

    object Manhwa : ScreenState() {
        override val canonicalKey: String = "secondary:manhwa"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "kanime",
            showBottomBar = false
        )
    }

    data class ManhwaCatalog(val order: com.example.network.ManhwaSortOrder) : ScreenState() {
        override val canonicalKey: String
            get() = "secondary:manhwa_catalog:${order.name}"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "kanime",
            showBottomBar = false
        )
    }

    data class ManhwaSeries(val item: com.example.network.ManhwaMediaItem) : ScreenState() {
        override val canonicalKey: String
            get() = "secondary:manhwa_series:${com.example.network.ManhwaReadScraper.normalizeSeriesKey(item)}"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "kanime",
            showBottomBar = false
        )
    }

    data class ManhwaReader(
        val series: com.example.network.ManhwaMediaItem,
        val chapter: com.example.network.ManhwaChapterItem,
        val chapters: List<com.example.network.ManhwaChapterItem> = emptyList()
    ) : ScreenState() {
        override val canonicalKey: String
            get() = "secondary:manhwa_reader:${com.example.network.ManhwaReadScraper.normalizeSeriesKey(series)}:${chapter.chapterUrl.trim().trimEnd('/').hashCode()}"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "kanime",
            showBottomBar = false
        )
    }

    object ManhwaSaved : ScreenState() {
        override val canonicalKey: String = "secondary:manhwa_saved"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "kanime",
            showBottomBar = false
        )
    }

    object ManhwaDownloads : ScreenState() {
        override val canonicalKey: String = "secondary:manhwa_downloads"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "kanime",
            showBottomBar = false
        )
    }

    data class CatalogFeed(val type: CatalogFeedType) : ScreenState() {
        override val canonicalKey: String
            get() = "secondary:catalog_feed:${type.name}"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = true,
            preserveHomeSearch = true
        )
    }

    data class StashSceneDetails(val scene: StashScene) : ScreenState() {
        override val canonicalKey: String
            get() = "secondary:scene_details:${scene.isJavStash}:${scene.id.trim()}"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = true,
            preserveHomeSearch = true
        )
    }

    data class Photoset(
        val sceneId: String,
        val title: String,
        val items: List<com.example.network.ViperPhotosetItem>,
        val initialPreviewIndex: Int? = null,
        val femalePerformers: List<StashPerformer> = emptyList(),
        val isJavStash: Boolean = false
    ) : ScreenState() {
        override val canonicalKey: String
            get() = "secondary:photoset:${sceneId.trim()}:$isJavStash"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = false,
            preserveHomeSearch = true
        )
    }

    data class HomeActor(val performer: StashPerformer) : ScreenState() {
        override val canonicalKey: String
            get() = "secondary:home_actor:${performer.isJavStash}:${performer.id.trim()}:${performer.name.trim().lowercase()}"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = true,
            preserveHomeSearch = true
        )
    }

    data class SexMexPerformer(val performer: StashPerformer) : ScreenState() {
        override val canonicalKey: String
            get() = "secondary:sexmex_performer:${performer.id.trim()}:${performer.name.trim().lowercase()}"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = true,
            preserveHomeSearch = true
        )
    }

    data class PornhubPerformer(val performer: StashPerformer) : ScreenState() {
        override val canonicalKey: String
            get() = "secondary:pornhub_performer:${performer.id.trim()}:${performer.name.trim().lowercase()}"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = true,
            preserveHomeSearch = true
        )
    }

    object PornhubFeed : ScreenState() {
        override val canonicalKey: String = "secondary:pornhub_feed"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = true,
            preserveHomeSearch = true
        )
    }

    data class XhamsterPerformer(val performer: StashPerformer) : ScreenState() {
        override val canonicalKey: String
            get() = "secondary:xhamster_performer:${performer.id.trim()}:${performer.name.trim().lowercase()}"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = true,
            preserveHomeSearch = true
        )
    }

    object XhamsterFeed : ScreenState() {
        override val canonicalKey: String = "secondary:xhamster_feed"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = true,
            preserveHomeSearch = true
        )
    }

    data class HomeStudio(val studioId: String?, val studioName: String, val isJavStash: Boolean = false) : ScreenState() {
        override val canonicalKey: String
            get() = "secondary:home_studio:$isJavStash:${studioId.orEmpty().trim()}:${studioName.trim().lowercase()}"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = true,
            preserveHomeSearch = true
        )
    }

    data class SubStudios(
        val parentStudioId: String?,
        val parentStudioName: String,
        val isJavStash: Boolean = false,
        val preloadedSubStudios: List<com.example.network.StashStudioRef> = emptyList()
    ) : ScreenState() {
        override val canonicalKey: String
            get() = "secondary:sub_studios:$isJavStash:${parentStudioId.orEmpty().trim()}:${parentStudioName.trim().lowercase()}"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = true,
            preserveHomeSearch = true
        )
    }

    data class HomeSearchScenes(val query: String, val isJavStash: Boolean) : ScreenState() {
        override val canonicalKey: String
            get() = "secondary:home_search:$isJavStash:${query.trim().lowercase()}"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = true,
            preserveHomeSearch = true
        )
    }

    object Saved : ScreenState() {
        override val canonicalKey: String = "secondary:saved"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = true,
            preserveHomeSearch = true
        )
    }

    object History : ScreenState() {
        override val canonicalKey: String = "secondary:history"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = true,
            preserveHomeSearch = true
        )
    }

    object Notifications : ScreenState() {
        override val canonicalKey: String = "secondary:notifications"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = true,
            preserveHomeSearch = true
        )
    }

    object Downloads : ScreenState() {
        override val canonicalKey: String = "secondary:downloads"
        override val routePolicy: RoutePolicy = RoutePolicy(
            layer = RouteLayer.SECONDARY,
            ownerTabId = "home",
            showBottomBar = true,
            preserveHomeSearch = true
        )
    }
}

enum class CatalogFeedType(val title: String, val isDirectVideo: Boolean) {
    STASHDB("StashDB - Trending", false),
    JAVSTASH("JAVStash - Trending", false),
    SEXMEX("SexMex - Latest", false)
}

data class ActiveVideoPlayback(
    val title: String,
    val qualities: List<StreamQuality>,
    val subtitles: List<SubtitleTrack> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val initialPositionMs: Long = 0L,
    val startInLandscape: Boolean = false,
    val startInVrMode: Boolean = false
)

data class ActiveInlineVideoPlayback(
    val cardId: String,
    val title: String,
    val qualities: List<StreamQuality>,
    val subtitles: List<SubtitleTrack> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val initialPositionMs: Long = 0L
)

data class EmbeddedSceneStreams(
    val magnetHD: String = "",
    val magnet4K: String = "",
    val urlHD: String = "",
    val url4K: String = "",
    val magnetVR: String = "",
    val urlVR: String = ""
) {
    val hasAnyStream: Boolean
        get() = magnetHD.isNotBlank() ||
            magnet4K.isNotBlank() ||
            urlHD.isNotBlank() ||
            url4K.isNotBlank() ||
            magnetVR.isNotBlank() ||
            urlVR.isNotBlank()
}

data class SupabaseSyncUiState(
    val isAuthenticated: Boolean = false,
    val email: String = "",
    val username: String = "",
    val userId: String = "",
    val avatarUrl: String = "",
    val avatarPosX: Float = 50f,
    val avatarPosY: Float = 50f,
    val avatarZoom: Float = 1.0f,
    val backgroundUrl: String = "",
    val backgroundPosX: Float = 50f,
    val backgroundPosY: Float = 50f,
    val backgroundZoom: Float = 1.0f,
    val isUpdatingAvatar: Boolean = false,
    val isDeletingAccount: Boolean = false,
    val awaitingEmailConfirmation: Boolean = false,
    val pendingConfirmationEmail: String = "",
    val hasPendingConfirmationPassword: Boolean = false,
    val isLoadingAuth: Boolean = false,
    val isSyncing: Boolean = false,
    val isRestoring: Boolean = false,
    val autoSyncEnabled: Boolean = true,
    val lastSyncAt: Long = 0L,
    val uploadedCompressedBytes: Int = 0,
    val cloudItemsCount: Int = 0,
    val isCloudHydrated: Boolean = false,
    val isSyncBlockedByProtection: Boolean = false,
    val protectionBannerMessage: String? = null,
    val pendingConflictPrompt: SupabaseSyncConflictPrompt? = null,
    val availableSnapshots: List<VaultSnapshotEntry> = emptyList(),
    val projectUrl: String = com.example.network.SupabaseSyncService.DEFAULT_PROJECT_URL,
    val publishableKey: String = com.example.network.SupabaseSyncService.DEFAULT_PUBLISHABLE_KEY,
    val statusMessage: String? = null,
    val isError: Boolean = false
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    companion object {
        private const val MAX_SCREEN_STACK_SIZE = 40
        private const val MAX_WATCH_HISTORY_SCENES = 500
        private const val MAX_KANIME_HISTORY_ITEMS = 300
        private const val MAX_SCROLL_REGISTRY_SIZE = 300
        private const val MAX_PER_ENTITY_SORT_MODES = 100
        private const val MAX_SEXMEX_REFRESH_TIMESTAMPS = 150
        private const val MAX_ONLYHAVEN_CREATOR_CACHE = 20
        private const val MAX_PORNHUB_META_CACHE = 150
        private const val MAX_HOME_PORNHUB_ITEMS = 200

        private val WHITESPACE_REGEX = Regex("\\s+")
        private val SEARCH_TOKEN_SPLIT_REGEX = Regex("[\\s\\-_]+")
        private val CANDIDATE_TOKEN_SPLIT_REGEX = Regex("[\\s\\-_(),]+")
        private val NON_ALNUM_REGEX = Regex("[^a-z0-9]")
        private val NON_ALNUM_RUN_REGEX = Regex("[^a-z0-9]+")
        private val KANIME_EP_DASH_REGEX = Regex("""\s*-\s*Episode\s*\d+.*$""", RegexOption.IGNORE_CASE)
        private val KANIME_EP_SPACE_REGEX = Regex("""\s+Episode\s*\d+.*$""", RegexOption.IGNORE_CASE)
        private val XXXCLUB_DIRECT_URL_REGEX = Regex("https?://[^\\s<>\"']*(?:xxxclub\\.to/torrents/details/\\d+[^\\s<>\"']*)")
    }

    private val repository: VaultRepository

    // App Initial Resource, 5-Tab Draw-Pass & UI Engine Pre-Warmup States
    data class StartupWarmupUiState(
        val progress: Float = 0.08f,
        val stageLabel: String = "Preparing workspace…",
        val isBackendReady: Boolean = false,
        val isTabDrawPassActive: Boolean = false,
        val isUiEngineReady: Boolean = false,
        val isLoadingOverlayVisible: Boolean = true,
        val isRevealFinished: Boolean = false
    )

    private val _startupWarmupState = MutableStateFlow(StartupWarmupUiState())
    val startupWarmupState: StateFlow<StartupWarmupUiState> = _startupWarmupState.asStateFlow()

    private val _isAppResourcesLoading = MutableStateFlow(true)
    val isAppResourcesLoading: StateFlow<Boolean> = _isAppResourcesLoading.asStateFlow()

    private val _isBackendWarmupReady = MutableStateFlow(false)
    val isBackendWarmupReady: StateFlow<Boolean> = _isBackendWarmupReady.asStateFlow()

    private val _isUiEngineWarmupReady = MutableStateFlow(false)
    private val _isTabDrawPassComplete = MutableStateFlow(false)

    @Volatile
    private var postLaunchIdleWarmupJob: Job? = null

    fun updateWarmupProgress(progress: Float, stageLabel: String) {
        val clamped = progress.coerceIn(0.05f, 0.99f)
        _startupWarmupState.update { cur ->
            val nextProgress = maxOf(cur.progress, clamped)
            val nextLabel = if (stageLabel.isNotBlank()) stageLabel else cur.stageLabel
            if (nextProgress == cur.progress && nextLabel == cur.stageLabel) cur
            else cur.copy(progress = nextProgress, stageLabel = nextLabel)
        }
    }

    fun markUiEngineWarmupComplete() {
        _isUiEngineWarmupReady.value = true
        _startupWarmupState.update { cur ->
            cur.copy(
                progress = maxOf(cur.progress, 0.94f),
                isUiEngineReady = true
            )
        }
    }

    fun markTabDrawPassComplete() {
        if (_isTabDrawPassComplete.value) return
        _isTabDrawPassComplete.value = true
        _startupWarmupState.update { cur ->
            cur.copy(
                progress = maxOf(cur.progress, 0.88f),
                isTabDrawPassActive = false
            )
        }
    }

    // Saved Onlyhaven Creators
    private val _savedOnlyhavenCreators = MutableStateFlow<List<OnlyhavenCreator>>(emptyList())
    val savedOnlyhavenCreators: StateFlow<List<OnlyhavenCreator>> = _savedOnlyhavenCreators.asStateFlow()

    private val _savedCreatorKeys = MutableStateFlow<Set<String>>(emptySet())
    val savedCreatorKeys: StateFlow<Set<String>> = _savedCreatorKeys.asStateFlow()

    // Saved Onlyhaven Posts
    private val _savedOnlyhavenPosts = MutableStateFlow<List<OnlyhavenSavedPost>>(emptyList())
    val savedOnlyhavenPosts: StateFlow<List<OnlyhavenSavedPost>> = _savedOnlyhavenPosts.asStateFlow()

    private val _savedPostKeys = MutableStateFlow<Set<String>>(emptySet())
    val savedPostKeys: StateFlow<Set<String>> = _savedPostKeys.asStateFlow()

    // Saved Pawchive Creators (independent from Onlyhaven)
    private val _savedPawchiveCreators = MutableStateFlow<List<OnlyhavenCreator>>(emptyList())
    val savedPawchiveCreators: StateFlow<List<OnlyhavenCreator>> = _savedPawchiveCreators.asStateFlow()

    private val _savedPawchiveCreatorKeys = MutableStateFlow<Set<String>>(emptySet())
    val savedPawchiveCreatorKeys: StateFlow<Set<String>> = _savedPawchiveCreatorKeys.asStateFlow()

    // Saved Pawchive Posts (independent from Onlyhaven)
    private val _savedPawchivePosts = MutableStateFlow<List<OnlyhavenSavedPost>>(emptyList())
    val savedPawchivePosts: StateFlow<List<OnlyhavenSavedPost>> = _savedPawchivePosts.asStateFlow()

    private val _savedPawchivePostKeys = MutableStateFlow<Set<String>>(emptySet())
    val savedPawchivePostKeys: StateFlow<Set<String>> = _savedPawchivePostKeys.asStateFlow()

    // Saved Kanime Series (synced to Supabase)
    private val _savedKanimeItems = MutableStateFlow<List<KanimeSavedItem>>(emptyList())
    val savedKanimeItems: StateFlow<List<KanimeSavedItem>> = _savedKanimeItems.asStateFlow()

    private val _savedKanimeKeys = MutableStateFlow<Set<String>>(emptySet())
    val savedKanimeKeys: StateFlow<Set<String>> = _savedKanimeKeys.asStateFlow()

    // Watch History for Kanime Episodes (strictly local-only, never synced to Supabase)
    private val _kanimeHistoryItems = MutableStateFlow<List<KanimeHistoryItem>>(emptyList())
    val kanimeHistoryItems: StateFlow<List<KanimeHistoryItem>> = _kanimeHistoryItems.asStateFlow()

    // Saved Manhwa Titles (persisted locally + cloud-synced to Supabase)
    private val _savedManhwaItems = MutableStateFlow<List<ManhwaSavedItem>>(emptyList())
    val savedManhwaItems: StateFlow<List<ManhwaSavedItem>> = _savedManhwaItems.asStateFlow()

    private val _savedManhwaKeys = MutableStateFlow<Set<String>>(emptySet())
    val savedManhwaKeys: StateFlow<Set<String>> = _savedManhwaKeys.asStateFlow()

    // Saved Catalog Scenes (for Saved.kt screen)
    private val _savedCatalogScenes = MutableStateFlow<List<StashScene>>(emptyList())
    val savedCatalogScenes: StateFlow<List<StashScene>> = _savedCatalogScenes.asStateFlow()

    // Watch History Scenes (for History.kt screen — ordered most recently played first)
    private val _historyScenes = MutableStateFlow<List<StashScene>>(emptyList())
    val historyScenes: StateFlow<List<StashScene>> = _historyScenes.asStateFlow()

    // Session-level embedded streams for scenes (supports "Watch Only" without saving scene to Vault)
    private val _sessionSceneStreams = MutableStateFlow<Map<String, EmbeddedSceneStreams>>(emptyMap())
    val sessionSceneStreams: StateFlow<Map<String, EmbeddedSceneStreams>> = _sessionSceneStreams.asStateFlow()

    // Supabase Account & Cloud Sync State (declared before init so startup hydration never hits uninitialized state)
    private val _supabaseSyncState = MutableStateFlow(SupabaseSyncUiState())
    val supabaseSyncState: StateFlow<SupabaseSyncUiState> = _supabaseSyncState.asStateFlow()

    // Startup readiness signals to avoid reading empty in-memory collections before disk hydration finishes
    private val initialSeedReadySignal = CompletableDeferred<Unit>()
    private val savedCatalogHydratedSignal = CompletableDeferred<Unit>()
    private val historyHydratedSignal = CompletableDeferred<Unit>()
    private val onlyhavenCreatorsHydratedSignal = CompletableDeferred<Unit>()
    private val onlyhavenPostsHydratedSignal = CompletableDeferred<Unit>()
    private val pawchiveCreatorsHydratedSignal = CompletableDeferred<Unit>()
    private val pawchivePostsHydratedSignal = CompletableDeferred<Unit>()
    private val kanimeSavedHydratedSignal = CompletableDeferred<Unit>()
    private val kanimeHistoryHydratedSignal = CompletableDeferred<Unit>()
    private val manhwaSavedHydratedSignal = CompletableDeferred<Unit>()
    private val bookmarksHydratedSignal = CompletableDeferred<Unit>()
    private val uiPrefsHydratedSignal = CompletableDeferred<Unit>()
    private val _isUiPrefsHydrated = MutableStateFlow(false)
    private val _hasStartedInitialSavedCatalogsSync = MutableStateFlow(false)
    val hasStartedInitialSavedCatalogsSync: StateFlow<Boolean> = _hasStartedInitialSavedCatalogsSync.asStateFlow()

    // Dedicated in-memory state & serialized disk locks for SharedPreferences-backed Saved stores
    private val savedCatalogStateLock = Any()
    private val savedCatalogDiskLock = Any()
    private val bookmarksStateLock = Any()
    private val bookmarksDiskLock = Any()
    private val onlyhavenCreatorsLock = Any()
    private val onlyhavenCreatorsDiskLock = Any()
    private val pawchiveCreatorsLock = Any()
    private val pawchiveCreatorsDiskLock = Any()
    private val onlyhavenPostsLock = Any()
    private val onlyhavenPostsDiskLock = Any()
    private val pawchivePostsLock = Any()
    private val pawchivePostsDiskLock = Any()
    private val kanimeSavedLock = Any()
    private val kanimeSavedDiskLock = Any()
    private val kanimeHistoryLock = Any()
    private val kanimeHistoryDiskLock = Any()
    private val manhwaSavedLock = Any()
    private val manhwaSavedDiskLock = Any()

    private val preHydrationDeletedSavedSceneKeys = Collections.synchronizedSet(HashSet<String>())
    private val preHydrationRemovedOnlyhavenCreatorKeys = Collections.synchronizedSet(HashSet<String>())
    private val preHydrationRemovedPawchiveCreatorKeys = Collections.synchronizedSet(HashSet<String>())
    private val preHydrationRemovedOnlyhavenPostKeys = Collections.synchronizedSet(HashSet<String>())
    private val preHydrationRemovedPawchivePostKeys = Collections.synchronizedSet(HashSet<String>())
    private val preHydrationRemovedKanimeSavedKeys = Collections.synchronizedSet(HashSet<String>())
    private val preHydrationRemovedKanimeHistoryIds = Collections.synchronizedSet(HashSet<String>())
    private val preHydrationRemovedManhwaSavedKeys = Collections.synchronizedSet(HashSet<String>())
    private val attemptedSavedStashHydrationIds = Collections.synchronizedSet(HashSet<String>())

    private val _homeSkeletonBlueprint = MutableStateFlow(loadHomeSkeletonBlueprintSync())
    val homeSkeletonBlueprint: StateFlow<List<com.example.ui.util.HomeSkeletonCatalogSlot>> =
        _homeSkeletonBlueprint.asStateFlow()

    private fun loadHomeSkeletonBlueprintSync(): List<com.example.ui.util.HomeSkeletonCatalogSlot> {
        return runCatching {
            val prefs = getApplication<Application>().getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
            com.example.ui.util.HomeSkeletonBlueprint.fromJson(
                prefs.getString(com.example.ui.util.HomeSkeletonBlueprint.PREFS_KEY, null)
            )
        }.getOrElse { com.example.ui.util.HomeSkeletonBlueprint.defaultSlots() }
    }

    @Volatile
    private var blueprintWriteJob: Job? = null

    fun updateHomeSkeletonBlueprint(slots: List<com.example.ui.util.HomeSkeletonCatalogSlot>) {
        val normalized = slots
            .filter { it.catalogId.isNotBlank() }
            .distinctBy { it.catalogId }
            .take(com.example.ui.util.HomeSkeletonBlueprint.MAX_SLOTS)
        if (normalized.isEmpty() || normalized == _homeSkeletonBlueprint.value) return
        _homeSkeletonBlueprint.value = normalized
        blueprintWriteJob?.cancel()
        blueprintWriteJob = viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(300L)
            runCatching {
                val prefs = getApplication<Application>().getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
                prefs.edit()
                    .putString(
                        com.example.ui.util.HomeSkeletonBlueprint.PREFS_KEY,
                        com.example.ui.util.HomeSkeletonBlueprint.toJson(normalized)
                    )
                    .apply()
            }
        }
    }

    // Suppresses auto-sync triggers while applying a remote restore or smart merge
    @Volatile
    private var isApplyingRemoteRestore: Boolean = false

    init {
        val db = AppDatabase.getInstance(application)
        repository = VaultRepository(db)
    }

    private fun loadCachedStartupSettingsSync(): SettingsEntity {
        return runCatching {
            val fastPrefs = getApplication<Application>().getSharedPreferences("startup_prefs_v1", Context.MODE_PRIVATE)
            val prefs = if (fastPrefs.getBoolean("startup_theme_snapshot_saved", false)) {
                fastPrefs
            } else {
                val legacy = getApplication<Application>().getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
                if (!legacy.getBoolean("startup_theme_snapshot_saved", false)) {
                    return@runCatching SettingsEntity()
                }
                legacy
            }
            fun parseStringArray(raw: String?): List<String> {
                if (raw.isNullOrBlank()) return emptyList()
                return runCatching {
                    val arr = JSONArray(raw)
                    buildList {
                        for (i in 0 until arr.length()) {
                            val item = arr.optString(i, "").trim()
                            if (item.isNotEmpty()) add(item)
                        }
                    }
                }.getOrDefault(emptyList())
            }
            SettingsEntity(
                currentTheme = prefs.getString("startup_theme_name", "Dark") ?: "Dark",
                accentColorHex = prefs.getString("startup_accent_hex", "solarized_dark") ?: "solarized_dark",
                iconStyle = prefs.getString("startup_icon_style", "OUTLINE") ?: "OUTLINE",
                betaTestPrivacy = prefs.getBoolean("startup_beta_privacy", false),
                edgeEffectEnabled = prefs.getBoolean("startup_edge_effect", false),
                navBarHeightDp = prefs.getInt("startup_nav_height_dp", 70),
                navBarTransparency = prefs.getFloat("startup_nav_transparency", 0.65f),
                navBarBlurDp = prefs.getInt("startup_nav_blur_dp", 24),
                navBarActiveTabBlurDp = prefs.getInt("startup_nav_active_blur_dp", 16),
                navBarActiveTabIntensity = prefs.getFloat("startup_nav_active_intensity", 0.6f),
                showSavedPerformerHeartBadge = prefs.getBoolean("startup_saved_performer_heart_badge", true),
                animationDurationMs = prefs.getInt(
                    "startup_animation_duration_ms",
                    com.example.ui.components.AppMotion.DefaultNormalDurationMs
                ).coerceIn(100, 700),
                showHeaderIconCircles = prefs.getBoolean("startup_header_icon_circles", false),
                hideUpcomingJavScenes = prefs.getBoolean("startup_hide_upcoming_jav_scenes", false),
                hideStashCompilations = prefs.getBoolean("startup_hide_stash_compilations", false),
                disabledCatalogIds = parseStringArray(prefs.getString("startup_disabled_catalog_ids_json", null)),
                catalogOrder = parseStringArray(prefs.getString("startup_catalog_order_json", null)),
                hideHomeCatalogSortLabels = prefs.getBoolean("startup_hide_home_catalog_sort_labels", true),
                customCatalogNamesJson = prefs.getString("startup_custom_catalog_names_json", "{}").orEmpty().ifBlank { "{}" },
                logoOnLandscape = prefs.getBoolean("startup_logo_on_landscape", true),
                javstashLogoOnLandscape = prefs.getBoolean("startup_javstash_logo_on_landscape", false),
                logoOnDetails = prefs.getBoolean("startup_logo_on_details", false),
                studioLogoConfigsJson = prefs.getString("startup_studio_logo_configs_json", "{}").orEmpty().ifBlank { "{}" }
            ).also {
                com.example.ui.components.AppMotion.updateDurationMs(it.animationDurationMs)
            }
        }.getOrElse { SettingsEntity() }
    }

    private fun persistStartupSettingsSnapshot(sett: SettingsEntity) {
        com.example.ui.components.AppMotion.updateDurationMs(sett.animationDurationMs)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val prefs = getApplication<Application>().getSharedPreferences("startup_prefs_v1", Context.MODE_PRIVATE)
                prefs.edit()
                    .putBoolean("startup_theme_snapshot_saved", true)
                    .putString("startup_theme_name", sett.currentTheme)
                    .putString("startup_accent_hex", sett.accentColorHex)
                    .putString("startup_icon_style", sett.iconStyle)
                    .putBoolean("startup_beta_privacy", sett.betaTestPrivacy)
                    .putBoolean("startup_edge_effect", sett.edgeEffectEnabled)
                    .putInt("startup_nav_height_dp", sett.navBarHeightDp)
                    .putFloat("startup_nav_transparency", sett.navBarTransparency)
                    .putInt("startup_nav_blur_dp", sett.navBarBlurDp)
                    .putInt("startup_nav_active_blur_dp", sett.navBarActiveTabBlurDp)
                    .putFloat("startup_nav_active_intensity", sett.navBarActiveTabIntensity)
                    .putBoolean("startup_saved_performer_heart_badge", sett.showSavedPerformerHeartBadge)
                    .putInt("startup_animation_duration_ms", sett.animationDurationMs.coerceIn(100, 700))
                    .putBoolean("startup_header_icon_circles", sett.showHeaderIconCircles)
                    .putBoolean("startup_hide_upcoming_jav_scenes", sett.hideUpcomingJavScenes)
                    .putBoolean("startup_hide_stash_compilations", sett.hideStashCompilations)
                    .putString("startup_disabled_catalog_ids_json", JSONArray(sett.disabledCatalogIds).toString())
                    .putString("startup_catalog_order_json", JSONArray(sett.catalogOrder).toString())
                    .putBoolean("startup_hide_home_catalog_sort_labels", sett.hideHomeCatalogSortLabels)
                    .putString("startup_custom_catalog_names_json", sett.customCatalogNamesJson.trim().ifBlank { "{}" })
                    .putBoolean("startup_logo_on_landscape", sett.logoOnLandscape)
                    .putBoolean("startup_javstash_logo_on_landscape", sett.javstashLogoOnLandscape)
                    .putBoolean("startup_logo_on_details", sett.logoOnDetails)
                    .putString("startup_studio_logo_configs_json", sett.studioLogoConfigsJson.trim().ifBlank { "{}" })
                    .apply()
            }
        }
    }

    private fun seedInitialDataIfEmpty() {
        viewModelScope.launch(Dispatchers.IO) {
            val startupStartMs = android.os.SystemClock.elapsedRealtime()
            _isAppResourcesLoading.value = true
            _isBackendWarmupReady.value = false
            _isUiEngineWarmupReady.value = false
            _isTabDrawPassComplete.value = false
            _startupWarmupState.value = StartupWarmupUiState(
                progress = 0.08f,
                stageLabel = "Preparing workspace…",
                isBackendReady = false,
                isTabDrawPassActive = false,
                isUiEngineReady = false,
                isLoadingOverlayVisible = true,
                isRevealFinished = false
            )

            var activeSettings = SettingsEntity()
            var linksSnapshot: List<LinkEntity> = emptyList()
            var actorsSnapshot: List<ActorEntity> = emptyList()
            var studiosSnapshot: List<StudioEntity> = emptyList()

            try {
                // Single parallel Room snapshot instead of redundant sequential .first() queries
                val (loadedSettings, existingLinks, existingActors, existingStudios) = coroutineScope {
                    val settingsDeferred = async { repository.settings.first() ?: SettingsEntity() }
                    val linksDeferred = async { repository.allLinks.first() }
                    val actorsDeferred = async { repository.allActors.first() }
                    val studiosDeferred = async { repository.allStudios.first() }
                    Quadruple(
                        settingsDeferred.await(),
                        linksDeferred.await(),
                        actorsDeferred.await(),
                        studiosDeferred.await()
                    )
                }

                activeSettings = loadedSettings
                com.example.ui.components.AppMotion.updateDurationMs(activeSettings.animationDurationMs)
                linksSnapshot = existingLinks
                actorsSnapshot = existingActors
                studiosSnapshot = existingStudios

                // Clean obsolete test & demo scenes
                val demoLinksToDelete = existingLinks.filter {
                    it.id.startsWith("demo_") || it.id.startsWith("test_scene_") || it.id.startsWith("scene_raissa_")
                }
                if (demoLinksToDelete.isNotEmpty()) {
                    demoLinksToDelete.forEach { repository.deleteLinkById(it.id) }
                    val deletedIds = demoLinksToDelete.mapTo(HashSet()) { it.id }
                    linksSnapshot = existingLinks.filterNot { it.id in deletedIds }
                }

                // Seed default API Keys ONLY ONCE on first install using defaultKeysSeeded flag (and seed javstashApiKey on upgrade)
                if (!activeSettings.defaultKeysSeeded || activeSettings.javstashApiKey.isBlank()) {
                    var updatedSett = activeSettings.copy(defaultKeysSeeded = true)
                    if (updatedSett.realDebridApiKey.isBlank()) {
                        updatedSett = updatedSett.copy(realDebridApiKey = com.example.data.TestDefaults.RD_KEY)
                    }
                    if (updatedSett.stashDbApiKey.isBlank()) {
                        updatedSett = updatedSett.copy(stashDbApiKey = com.example.data.TestDefaults.STASHDB_KEY)
                    }
                    if (updatedSett.javstashApiKey.isBlank()) {
                        updatedSett = updatedSett.copy(javstashApiKey = com.example.data.TestDefaults.JAVSTASH_KEY)
                    }
                    repository.updateSettings(updatedSett)
                    activeSettings = updatedSett
                }

                // Persist startup theme/navbar snapshot so the next cold start matches Frame 0 with zero flash
                persistStartupSettingsSnapshot(activeSettings)

                val vaultPrefs = getApplication<Application>().getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
                val sampleSeededOnce = vaultPrefs.getBoolean("sample_dataset_seeded_once", false)
                val hasAnyRealData = linksSnapshot.any { it.id !in com.example.data.util.SampleTestDataset.sampleSceneIds } ||
                    actorsSnapshot.any { it.id !in com.example.data.util.SampleTestDataset.sampleActorIds } ||
                    studiosSnapshot.any { it.id !in com.example.data.util.SampleTestDataset.sampleStudioIds }

                if (!sampleSeededOnce && !hasAnyRealData &&
                    linksSnapshot.isEmpty() && actorsSnapshot.isEmpty() && studiosSnapshot.isEmpty()
                ) {
                    // Seed sample dataset strictly ONCE on a fresh empty database
                    repository.runInTransaction {
                        repository.insertActors(com.example.data.util.SampleTestDataset.sampleActors)
                        repository.insertStudios(com.example.data.util.SampleTestDataset.sampleStudios)
                        repository.insertLinks(com.example.data.util.SampleTestDataset.sampleScenes)
                    }
                    linksSnapshot = com.example.data.util.SampleTestDataset.sampleScenes
                    actorsSnapshot = com.example.data.util.SampleTestDataset.sampleActors
                    studiosSnapshot = com.example.data.util.SampleTestDataset.sampleStudios
                    vaultPrefs.edit().putBoolean("sample_dataset_seeded_once", true).apply()
                } else {
                    if (!sampleSeededOnce) {
                        vaultPrefs.edit().putBoolean("sample_dataset_seeded_once", true).apply()
                    }
                    // Auto-repair any previously saved concatenated or all-caps SexMex actor names
                    if (actorsSnapshot.isNotEmpty()) {
                        val repairedActors = actorsSnapshot.mapNotNull { actor ->
                            val raw = actor.name.trim()
                            if (!raw.contains(" ") || raw == raw.uppercase()) {
                                val normalized = com.example.network.SexMexScraper.normalizePerformerName(raw)
                                if (normalized.isNotBlank() && normalized != raw) {
                                    actor.copy(name = normalized)
                                } else null
                            } else null
                        }
                        if (repairedActors.isNotEmpty()) {
                            repository.insertActors(repairedActors)
                        }
                    }
                }
                if (actorsSnapshot.isNotEmpty()) {
                    scheduleWarmActorImages(actorsSnapshot)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.util.Log.e("MainViewModel", "Error during initial seed", e)
            } finally {
                initialSeedReadySignal.complete(Unit)
            }

            // 1. Security Gate: Verify passcode status BEFORE mounting MainAppShell or starting Home feeds
            val lockedNow = activeSettings.isPasscodeEnabled &&
                activeSettings.passcodeHash.isNotBlank() &&
                !_hasUnlockedThisSession
            if (lockedNow) {
                _isAppLocked.value = true
                _isTabDrawPassComplete.value = true
            }

            // 2. Signal backend & security gate verified so MainAppShell mounts underneath the opaque curtain
            //    and executes the real 5-tab draw-pass while LoadingScreen runs the GPU/Animation warmup sandbox.
            _isBackendWarmupReady.value = true
            _startupWarmupState.update { cur ->
                cur.copy(
                    progress = maxOf(cur.progress, 0.24f),
                    stageLabel = if (lockedNow) "Preparing security check…" else "Warming navigation & shaders…",
                    isBackendReady = true,
                    isTabDrawPassActive = !lockedNow
                )
            }

            // 3. Background ExoPlayer & MediaCodec Decoder Registry Pre-Warming (H.264 / H.265 / AAC + SimpleCache)
            launch {
                try {
                    com.example.ui.components.PlayerFactory.prewarmPlayerPipeline(getApplication())
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                }
            }

            // 4. Silent TLS & Debrid Handshake Pre-Warming (StashDB, JAVStash, Real-Debrid, TorBox)
            launch {
                try {
                    com.example.network.StashDbApiService.prewarmConnections()
                    com.example.network.Vipercrape.prewarmConnection()
                    val rdKey = activeSettings.realDebridApiKey.trim()
                    if (rdKey.isNotEmpty()) {
                        val pingReq = okhttp3.Request.Builder()
                            .url("https://api.real-debrid.com/rest/1.0/user")
                            .header("Authorization", "Bearer $rdKey")
                            .build()
                        com.example.network.NetworkClient.apiClient.newCall(pingReq).enqueue(object : okhttp3.Callback {
                            override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {}
                            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                                response.close()
                            }
                        })
                    }
                    val tbKey = activeSettings.torboxApiKey.trim()
                    if (tbKey.isNotEmpty()) {
                        val tbPingReq = okhttp3.Request.Builder()
                            .url("https://api.torbox.app/v1/api/user/me")
                            .header("Authorization", "Bearer $tbKey")
                            .build()
                        com.example.network.NetworkClient.apiClient.newCall(tbPingReq).enqueue(object : okhttp3.Callback {
                            override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {}
                            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                                response.close()
                            }
                        })
                    }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                }
            }

            // 5. Early Home-Only Catalog Pre-Fetch (starts immediately on launch; Onlyhaven/Kanime stay on-demand)
            if (!lockedNow) {
                launch {
                    runCatching {
                        loadHomeCatalogIfNeeded(forceRefresh = false)
                    }
                }
            }

            // 6. Priority Home Cover Pre-Decoding (strictly top 6 visible covers with dimension-aware cache keys matching CompactCatalogLinkCard)
            launch {
                runCatching {
                    val context = getApplication<Application>()
                    val imageLoader = coil.Coil.imageLoader(context)
                    linksSnapshot.take(6).forEach { link ->
                        val cover = link.coverImage.trim()
                        if (cover.isNotEmpty()) {
                            val isJav = link.aspectRatio.equals("JAV", ignoreCase = true)
                            val req = coil.request.ImageRequest.Builder(context)
                                .data(cover)
                                .size(960, if (isJav) 645 else 540)
                                .precision(coil.size.Precision.INEXACT)
                                .allowHardware(true)
                                .memoryCacheKey(cover)
                                .diskCacheKey(cover)
                                .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                                .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                                .build()
                            imageLoader.enqueue(req)
                        }
                    }
                }
            }

            // 7. Silent Orphaned Temp Cache Cleanup
            launch {
                runCatching {
                    val cacheDir = getApplication<Application>().cacheDir
                    val now = System.currentTimeMillis()
                    cacheDir.listFiles()?.forEach { file ->
                        if (file.isFile && file.name.startsWith("temp_") && (now - file.lastModified() > 24 * 3600 * 1000L)) {
                            file.delete()
                        }
                    }
                }
            }

            // 8. Adaptive Frame-Driven Warmup Budget (0.8s min floor for calm visual pacing, 1.8s hard cap)
            val hardCapMs = 1_800L
            val minDurationMs = 800L
            val remainingBudgetMs = (hardCapMs - (android.os.SystemClock.elapsedRealtime() - startupStartMs))
                .coerceAtLeast(120L)

            withTimeoutOrNull(remainingBudgetMs) {
                coroutineScope {
                    val uiJob = async { _isUiEngineWarmupReady.first { it } }
                    val tabsJob = async {
                        if (!lockedNow) {
                            _isTabDrawPassComplete.first { it }
                        }
                    }
                    uiJob.await()
                    tabsJob.await()
                }
            }

            // Ensure smooth, non-jarring minimum display floor (800ms total from launch)
            val elapsedMs = android.os.SystemClock.elapsedRealtime() - startupStartMs
            if (elapsedMs < minDurationMs) {
                delay(minDurationMs - elapsedMs)
            }

            _startupWarmupState.update { cur ->
                cur.copy(
                    progress = 1f,
                    stageLabel = "Ready",
                    isTabDrawPassActive = false,
                    isUiEngineReady = true
                )
            }
            delay(65L)

            // 9. Trigger synchronized exit reveal (LoadingScreen fade+scaleOut, MainAppShell scale+alpha reveal)
            _startupWarmupState.update { cur ->
                cur.copy(isLoadingOverlayVisible = false)
            }
            _isAppResourcesLoading.value = false

            // Wait for the 320ms reveal transition to complete, then kick off memory-guarded idle warmup
            delay(340L)
            _startupWarmupState.update { cur ->
                cur.copy(isRevealFinished = true)
            }
            if (!_isAppLocked.value) {
                startPostLaunchIdleWarmup(
                    actorsSnapshot = actorsSnapshot,
                    studiosSnapshot = studiosSnapshot
                )
            }
        }
    }

    /**
     * Progressive Post-Launch Idle Warmup:
     * Runs silently after the reveal transition settles, pre-decoding secondary screen artwork
     * (Saved scenes, Watch History, Notifications, Actor avatars, Studio logos + WCAG contrast colors)
     * in small throttled batches. Automatically pauses whenever [com.example.AppMemoryGuard]
     * detects memory pressure or the app moves to the background.
     */
    private fun startPostLaunchIdleWarmup(
        actorsSnapshot: List<ActorEntity>? = null,
        studiosSnapshot: List<StudioEntity>? = null
    ) {
        if (postLaunchIdleWarmupJob?.isActive == true) return
        postLaunchIdleWarmupJob = viewModelScope.launch(Dispatchers.IO) {
            // Give Home's first interactive frames breathing room before starting background decodes
            delay(450L)

            val context = getApplication<Application>()
            val imageLoader = coil.Coil.imageLoader(context)

            suspend fun waitUntilIdleAndHealthy(): Boolean {
                if (com.example.AppMemoryGuard.isMemoryConstrained.value) return false
                if (!_isAppInForeground.value) {
                    _isAppInForeground.first { it }
                }
                return !com.example.AppMemoryGuard.isMemoryConstrained.value
            }

            // Wait briefly for Saved/History hydration signals (non-blocking if already done)
            withTimeoutOrNull(1500L) { savedCatalogHydratedSignal.await() }
            withTimeoutOrNull(1500L) { historyHydratedSignal.await() }

            // Lightweight idle warmup: strictly top 6 Saved/History covers (no 92-image speculative storm)
            val secondaryCovers = buildList {
                _savedCatalogScenes.value.take(3).forEach { scene ->
                    val img = scene.coverUrl?.trim().orEmpty()
                    if (img.isNotEmpty()) add(img)
                }
                _historyScenes.value.take(3).forEach { scene ->
                    val img = scene.coverUrl?.trim().orEmpty()
                    if (img.isNotEmpty()) add(img)
                }
            }.distinct()

            secondaryCovers.chunked(2).forEach { batch ->
                if (!waitUntilIdleAndHealthy()) return@launch
                batch.forEach { cover ->
                    runCatching {
                        val req = coil.request.ImageRequest.Builder(context)
                            .data(cover)
                            .size(960, 540)
                            .precision(coil.size.Precision.INEXACT)
                            .allowHardware(true)
                            .diskCacheKey(cover)
                            .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                            .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                            .build()
                        imageLoader.enqueue(req)
                    }
                }
                delay(240L)
            }
        }
    }

    private data class Quadruple<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D
    )

    // Navigation Stack / Current Screen & Direction
    enum class NavigationDirection { FORWARD, BACK }

    private val _navDirection = MutableStateFlow(NavigationDirection.FORWARD)
    val navDirection: StateFlow<NavigationDirection> = _navDirection.asStateFlow()

    private val _screenState = MutableStateFlow<ScreenState>(ScreenState.Home)
    val screenState: StateFlow<ScreenState> = _screenState.asStateFlow()

    private val screenStack = Collections.synchronizedList(mutableListOf<ScreenState>(ScreenState.Home))

    // Single-shot targeted Scroll-to-Top Events (no replay -> never wipes scroll on screen remount!)
    private val _scrollToTopEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val scrollToTopEvents: SharedFlow<String> = _scrollToTopEvents.asSharedFlow()

    private val _evictedBackstackScreens = MutableSharedFlow<ScreenState>(extraBufferCapacity = 16)
    val evictedBackstackScreens: SharedFlow<ScreenState> = _evictedBackstackScreens.asSharedFlow()

    fun triggerScrollToTop(targetTab: String = "home") {
        _scrollToTopEvents.tryEmit(targetTab)
    }

    // App Lock State (PIN Security)
    private val _isAppLocked = MutableStateFlow(false)
    val isAppLocked: StateFlow<Boolean> = _isAppLocked.asStateFlow()

    private var _hasUnlockedThisSession = false
    private var suppressNextBackgroundLockCount: Int = 0

    fun suppressNextBackgroundLock() {
        suppressNextBackgroundLockCount = (suppressNextBackgroundLockCount + 1).coerceAtMost(2)
    }

    fun clearBackgroundLockSuppression() {
        suppressNextBackgroundLockCount = 0
    }

    fun lockAppOnBackground(
        isInPipMode: Boolean = false,
        isChangingConfigurations: Boolean = false
    ) {
        if (isInPipMode || isChangingConfigurations) return
        if (suppressNextBackgroundLockCount > 0) {
            suppressNextBackgroundLockCount--
            return
        }
        val currentSettings = settings.value
        if (currentSettings.isPasscodeEnabled && currentSettings.passcodeHash.isNotBlank()) {
            _hasUnlockedThisSession = false
            _isAppLocked.value = true
        }
    }

    fun unlockApp(enteredPin: String): Boolean {
        val currentSettings = settings.value
        if (!currentSettings.isPasscodeEnabled || currentSettings.passcodeHash.isBlank()) {
            _isAppLocked.value = false
            _hasUnlockedThisSession = true
            loadHomeCatalogIfNeeded(forceRefresh = false)
            startPostLaunchIdleWarmup()
            return true
        }
        val isValid = com.example.util.PasscodeManager.verifyPasscode(enteredPin, currentSettings.passcodeHash)
        if (isValid) {
            _hasUnlockedThisSession = true
            _isAppLocked.value = false
            loadHomeCatalogIfNeeded(forceRefresh = false)
            startPostLaunchIdleWarmup()
        }
        return isValid
    }

    fun enablePasscode(newPin: String) {
        val hash = com.example.util.PasscodeManager.hashPasscode(newPin)
        updateSettings(settings.value.copy(isPasscodeEnabled = true, passcodeHash = hash))
        _hasUnlockedThisSession = true
        _isAppLocked.value = false
    }

    fun disablePasscode() {
        updateSettings(settings.value.copy(isPasscodeEnabled = false, passcodeHash = ""))
        _hasUnlockedThisSession = true
        _isAppLocked.value = false
    }

    fun changePasscode(newPin: String) {
        val hash = com.example.util.PasscodeManager.hashPasscode(newPin)
        updateSettings(settings.value.copy(isPasscodeEnabled = true, passcodeHash = hash))
    }

    // Multi-Key LRU Scroll Position Memory Store (pinned core keys + reset version tracking)
    private val scrollPositionRegistry = com.example.ui.components.ScrollPositionStore(
        maxCapacity = MAX_SCROLL_REGISTRY_SIZE
    )

    fun saveScrollPosition(key: String, index: Int, offset: Int) {
        scrollPositionRegistry.save(key, index, offset)
    }

    fun getScrollPosition(key: String): Pair<Int, Int> = scrollPositionRegistry.get(key)

    fun resetScrollPosition(key: String, emitEvent: Boolean = true) {
        scrollPositionRegistry.reset(key, emitEvent = emitEvent)
    }

    fun getScrollResetVersion(key: String): Int = scrollPositionRegistry.getResetVersion(key)

    val scrollResetEvents: SharedFlow<String> = scrollPositionRegistry.resetEvents

    data class ActorScreenCacheEntry(
        val resolvedPerformerId: String = "",
        val scenes: List<StashScene> = emptyList(),
        val rawScenes: List<StashScene> = emptyList(),
        val currentPage: Int = 1,
        val canLoadMore: Boolean = false,
        val sortMode: StashSceneSortMode = StashSceneSortMode.RELEASE_DATE,
        val studioQuery: String = "",
        val blockMalePerformers: Boolean = true,
        val hideCompilations: Boolean = false,
        val hideStashCompilations: Boolean = false,
        val hideVr: Boolean = false,
        val hideUpcoming: Boolean = false,
        val studioFilterSignature: String = "",
        val isJavStash: Boolean = false,
        val isPornhubMode: Boolean = false,
        val hasLoadedSuccessfully: Boolean = false
    )

    data class StudioScreenCacheEntry(
        val resolvedStudioId: String = "",
        val resolvedChildIds: List<String>? = null,
        val scenes: List<StashScene> = emptyList(),
        val rawScenes: List<StashScene> = emptyList(),
        val currentPage: Int = 1,
        val canLoadMore: Boolean = false,
        val sexMexNextPageUrl: String? = null,
        val sortMode: StashSceneSortMode = StashSceneSortMode.RELEASE_DATE,
        val performerQuery: String = "",
        val blockMalePerformers: Boolean = true,
        val hideCompilations: Boolean = false,
        val hideStashCompilations: Boolean = false,
        val hideVr: Boolean = false,
        val hideUpcoming: Boolean = false,
        val studioFilterSignature: String = "",
        val parentStudioId: String? = null,
        val parentStudioName: String? = null,
        val parentStudioLogoUrl: String? = null,
        val subStudios: List<com.example.network.StashStudioRef> = emptyList(),
        val isJavStash: Boolean = false,
        val hasLoadedSuccessfully: Boolean = false
    )

    data class SexMexPerformerCacheEntry(
        val resolvedUrl: String? = null,
        val scenes: List<StashScene> = emptyList(),
        val nextPageUrl: String? = null
    )

    data class PornhubPerformerCacheEntry(
        val resolvedProfileUrl: String = "",
        val profileDetails: PornhubProfileDetails? = null,
        val scenes: List<StashScene> = emptyList(),
        val currentPage: Int = 1,
        val canLoadMore: Boolean = false,
        val sort: PornhubProfileSort = PornhubProfileSort.MOST_RECENT
    )

    data class PornhubFeedCacheEntry(
        val scenes: List<StashScene> = emptyList(),
        val currentPage: Int = 1,
        val canLoadMore: Boolean = false,
        val sort: PornhubFeedSort = PornhubFeedSort.RECOMMENDED,
        val timeFilter: PornhubFeedTimeFilter = PornhubFeedTimeFilter.WEEKLY,
        val searchQuery: String = ""
    )

    data class XhamsterPerformerCacheEntry(
        val resolvedProfileUrl: String = "",
        val profileDetails: XhamsterProfileDetails? = null,
        val scenes: List<StashScene> = emptyList(),
        val currentPage: Int = 1,
        val canLoadMore: Boolean = false,
        val sort: XhamsterProfileSort = XhamsterProfileSort.NEWEST,
        val quality: XhamsterQualityFilter = XhamsterQualityFilter.ALL
    )

    data class XhamsterFeedCacheEntry(
        val scenes: List<StashScene> = emptyList(),
        val currentPage: Int = 1,
        val canLoadMore: Boolean = false,
        val sort: XhamsterFeedSort = XhamsterFeedSort.TRENDING,
        val quality: XhamsterQualityFilter = XhamsterQualityFilter.ALL,
        val timeFilter: XhamsterFeedTimeFilter = XhamsterFeedTimeFilter.WEEKLY,
        val searchQuery: String = ""
    )

    private fun <K : Any, V : Any> synchronizedLruMap(maxEntries: Int): MutableMap<K, V> {
        val capacity = maxEntries.coerceAtLeast(1)
        val lru = object : LinkedHashMap<K, V>(capacity, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > capacity
        }
        return java.util.Collections.synchronizedMap(lru)
    }

    private val actorScreenCache = synchronizedLruMap<String, ActorScreenCacheEntry>(12)
    private val studioScreenCache = synchronizedLruMap<String, StudioScreenCacheEntry>(12)
    private val sexMexPerformerCache = synchronizedLruMap<String, SexMexPerformerCacheEntry>(16)
    private val pornhubPerformerCache = synchronizedLruMap<String, PornhubPerformerCacheEntry>(24)
    private val pornhubFeedCache = synchronizedLruMap<String, PornhubFeedCacheEntry>(16)
    private val xhamsterPerformerCache = synchronizedLruMap<String, XhamsterPerformerCacheEntry>(24)
    private val xhamsterFeedCache = synchronizedLruMap<String, XhamsterFeedCacheEntry>(16)
    private val resolvedSceneMetadataMap = synchronizedLruMap<String, StashScene>(160)

    private fun trimLruMapByRatio(map: MutableMap<*, *>, keepRatio: Float) {
        synchronized(map) {
            if (keepRatio <= 0f) {
                map.clear()
                return
            }
            val targetSize = (map.size * keepRatio).toInt().coerceAtLeast(0)
            val toRemove = map.size - targetSize
            if (toRemove <= 0) return
            val iterator = map.entries.iterator()
            var removed = 0
            while (iterator.hasNext() && removed < toRemove) {
                iterator.next()
                iterator.remove()
                removed++
            }
        }
    }

    internal fun trimProfileScreenCaches(keepRatio: Float) {
        trimLruMapByRatio(actorScreenCache, keepRatio)
        trimLruMapByRatio(studioScreenCache, keepRatio)
        trimLruMapByRatio(sexMexPerformerCache, keepRatio)
        trimLruMapByRatio(pornhubPerformerCache, keepRatio)
        trimLruMapByRatio(xhamsterPerformerCache, keepRatio)
        trimLruMapByRatio(resolvedSceneMetadataMap, keepRatio)
        trimLruMapByRatio(onlyhavenCreatorMediaCache, keepRatio)
        if (keepRatio <= 0f) {
            attemptedSavedStashHydrationIds.clear()
        }
    }

    fun updateResolvedSceneMetadata(scene: StashScene) {
        if (scene.id.isNotBlank()) {
            resolvedSceneMetadataMap[scene.id] = scene
        }
    }

    fun getActorScreenCache(key: String): ActorScreenCacheEntry? = actorScreenCache[key]

    fun putActorScreenCache(key: String, entry: ActorScreenCacheEntry) {
        actorScreenCache[key] = entry
    }

    fun getStudioScreenCache(key: String): StudioScreenCacheEntry? = studioScreenCache[key]

    fun putStudioScreenCache(key: String, entry: StudioScreenCacheEntry) {
        studioScreenCache[key] = entry
    }

    fun getSexMexPerformerCache(key: String): SexMexPerformerCacheEntry? = sexMexPerformerCache[key]

    fun putSexMexPerformerCache(key: String, entry: SexMexPerformerCacheEntry) {
        sexMexPerformerCache[key] = entry
    }

    fun getPornhubPerformerCache(key: String): PornhubPerformerCacheEntry? = pornhubPerformerCache[key]

    fun putPornhubPerformerCache(key: String, entry: PornhubPerformerCacheEntry) {
        pornhubPerformerCache[key] = entry
    }

    fun getPornhubFeedCache(key: String): PornhubFeedCacheEntry? = pornhubFeedCache[key]

    fun putPornhubFeedCache(key: String, entry: PornhubFeedCacheEntry) {
        pornhubFeedCache[key] = entry
    }

    fun clearPornhubFeedCache(key: String? = null) {
        if (key == null) {
            pornhubFeedCache.clear()
        } else {
            pornhubFeedCache.remove(key)
        }
    }

    private val _pornhubFeedSort = MutableStateFlow(PornhubFeedSort.RECOMMENDED)
    val pornhubFeedSort: StateFlow<PornhubFeedSort> = _pornhubFeedSort.asStateFlow()

    private val _pornhubFeedTimeFilter = MutableStateFlow(PornhubFeedTimeFilter.WEEKLY)
    val pornhubFeedTimeFilter: StateFlow<PornhubFeedTimeFilter> = _pornhubFeedTimeFilter.asStateFlow()

    fun setPornhubFeedSort(sort: PornhubFeedSort) {
        _pornhubFeedSort.value = sort
    }

    fun setPornhubFeedTimeFilter(timeFilter: PornhubFeedTimeFilter) {
        _pornhubFeedTimeFilter.value = timeFilter
    }

    fun resetPornhubFeedFilters() {
        _pornhubFeedSort.value = PornhubFeedSort.RECOMMENDED
        _pornhubFeedTimeFilter.value = PornhubFeedTimeFilter.WEEKLY
    }

    fun getXhamsterPerformerCache(key: String): XhamsterPerformerCacheEntry? = xhamsterPerformerCache[key]

    fun putXhamsterPerformerCache(key: String, entry: XhamsterPerformerCacheEntry) {
        xhamsterPerformerCache[key] = entry
    }

    fun getXhamsterFeedCache(key: String): XhamsterFeedCacheEntry? = xhamsterFeedCache[key]

    fun putXhamsterFeedCache(key: String, entry: XhamsterFeedCacheEntry) {
        xhamsterFeedCache[key] = entry
    }

    fun clearXhamsterFeedCache(key: String? = null) {
        if (key == null) {
            xhamsterFeedCache.clear()
        } else {
            xhamsterFeedCache.remove(key)
        }
    }

    private val _xhamsterFeedSort = MutableStateFlow(XhamsterFeedSort.TRENDING)
    val xhamsterFeedSort: StateFlow<XhamsterFeedSort> = _xhamsterFeedSort.asStateFlow()

    private val _xhamsterFeedQuality = MutableStateFlow(XhamsterQualityFilter.ALL)
    val xhamsterFeedQuality: StateFlow<XhamsterQualityFilter> = _xhamsterFeedQuality.asStateFlow()

    private val _xhamsterFeedTimeFilter = MutableStateFlow(XhamsterFeedTimeFilter.WEEKLY)
    val xhamsterFeedTimeFilter: StateFlow<XhamsterFeedTimeFilter> = _xhamsterFeedTimeFilter.asStateFlow()

    fun setXhamsterFeedSort(sort: XhamsterFeedSort) {
        _xhamsterFeedSort.value = sort
    }

    fun setXhamsterFeedQuality(quality: XhamsterQualityFilter) {
        _xhamsterFeedQuality.value = quality
    }

    fun setXhamsterFeedTimeFilter(timeFilter: XhamsterFeedTimeFilter) {
        _xhamsterFeedTimeFilter.value = timeFilter
    }

    fun resetXhamsterFeedFilters() {
        _xhamsterFeedSort.value = XhamsterFeedSort.TRENDING
        _xhamsterFeedQuality.value = XhamsterQualityFilter.ALL
        _xhamsterFeedTimeFilter.value = XhamsterFeedTimeFilter.WEEKLY
    }

    private val _actorSceneSortMode = MutableStateFlow(StashSceneSortMode.RELEASE_DATE)
    val actorSceneSortMode: StateFlow<StashSceneSortMode> = _actorSceneSortMode.asStateFlow()

    private val _studioSceneSortMode = MutableStateFlow(StashSceneSortMode.RELEASE_DATE)
    val studioSceneSortMode: StateFlow<StashSceneSortMode> = _studioSceneSortMode.asStateFlow()

    private val perEntitySceneSortModes = ConcurrentHashMap<String, StashSceneSortMode>()
    private val perPornhubProfileSortModes = ConcurrentHashMap<String, PornhubProfileSort>()
    private val perXhamsterProfileSortModes = ConcurrentHashMap<String, XhamsterProfileSort>()
    private val perXhamsterProfileQualityFilters = ConcurrentHashMap<String, XhamsterQualityFilter>()

    fun getPornhubProfileSortMode(profileUrl: String?, profileName: String): PornhubProfileSort {
        val key = PornhubScraper.buildProfileSortPreferenceKey(profileUrl, profileName)
        return perPornhubProfileSortModes[key] ?: PornhubProfileSort.MOST_RECENT
    }

    fun setPornhubProfileSortMode(
        profileUrl: String?,
        profileName: String,
        sort: PornhubProfileSort
    ) {
        val key = PornhubScraper.buildProfileSortPreferenceKey(profileUrl, profileName)
        if (perPornhubProfileSortModes.size >= MAX_PER_ENTITY_SORT_MODES && !perPornhubProfileSortModes.containsKey(key)) {
            perPornhubProfileSortModes.keys.firstOrNull()?.let { perPornhubProfileSortModes.remove(it) }
        }
        val prev = perPornhubProfileSortModes.put(key, sort)
        if (prev != sort) {
            persistUiPreferencesToDisk()
        }
    }

    fun getXhamsterProfileSortMode(profileUrl: String?, profileName: String): XhamsterProfileSort {
        val key = XhamsterCatalogScraper.buildProfilePreferenceKey(profileUrl, profileName)
        return perXhamsterProfileSortModes[key] ?: XhamsterProfileSort.NEWEST
    }

    fun setXhamsterProfileSortMode(
        profileUrl: String?,
        profileName: String,
        sort: XhamsterProfileSort
    ) {
        val key = XhamsterCatalogScraper.buildProfilePreferenceKey(profileUrl, profileName)
        if (perXhamsterProfileSortModes.size >= MAX_PER_ENTITY_SORT_MODES && !perXhamsterProfileSortModes.containsKey(key)) {
            perXhamsterProfileSortModes.keys.firstOrNull()?.let { perXhamsterProfileSortModes.remove(it) }
        }
        val prev = perXhamsterProfileSortModes.put(key, sort)
        if (prev != sort) {
            persistUiPreferencesToDisk()
        }
    }

    fun getXhamsterProfileQualityFilter(profileUrl: String?, profileName: String): XhamsterQualityFilter {
        val key = XhamsterCatalogScraper.buildProfilePreferenceKey(profileUrl, profileName)
        return perXhamsterProfileQualityFilters[key] ?: XhamsterQualityFilter.ALL
    }

    fun setXhamsterProfileQualityFilter(
        profileUrl: String?,
        profileName: String,
        quality: XhamsterQualityFilter
    ) {
        val key = XhamsterCatalogScraper.buildProfilePreferenceKey(profileUrl, profileName)
        if (perXhamsterProfileQualityFilters.size >= MAX_PER_ENTITY_SORT_MODES && !perXhamsterProfileQualityFilters.containsKey(key)) {
            perXhamsterProfileQualityFilters.keys.firstOrNull()?.let { perXhamsterProfileQualityFilters.remove(it) }
        }
        val prev = perXhamsterProfileQualityFilters.put(key, quality)
        if (prev != quality) {
            persistUiPreferencesToDisk()
        }
    }

    fun resetXhamsterProfileFilters(profileUrl: String?, profileName: String) {
        val key = XhamsterCatalogScraper.buildProfilePreferenceKey(profileUrl, profileName)
        val prevSort = perXhamsterProfileSortModes.put(key, XhamsterProfileSort.NEWEST)
        val prevQuality = perXhamsterProfileQualityFilters.put(key, XhamsterQualityFilter.ALL)
        if (prevSort != XhamsterProfileSort.NEWEST || prevQuality != XhamsterQualityFilter.ALL) {
            persistUiPreferencesToDisk()
        }
    }

    fun getActorPreferredSortMode(actorCacheKey: String, fallbackKey: String? = null): StashSceneSortMode {
        return actorScreenCache[actorCacheKey]?.sortMode
            ?: perEntitySceneSortModes[actorCacheKey]
            ?: fallbackKey?.let { actorScreenCache[it]?.sortMode ?: perEntitySceneSortModes[it] }
            ?: _actorSceneSortMode.value
    }

    fun getStudioPreferredSortMode(screenKey: String, fallbackKey: String? = null): StashSceneSortMode {
        return studioScreenCache[screenKey]?.sortMode
            ?: perEntitySceneSortModes[screenKey]
            ?: fallbackKey?.let { studioScreenCache[it]?.sortMode ?: perEntitySceneSortModes[it] }
            ?: _studioSceneSortMode.value
    }

    fun getActorSortModeForHome(actor: ActorEntity): StashSceneSortMode {
        val prefix = if (actor.isJavStash) "jav_" else "stash_"
        val idPart = actor.stashDbId.orEmpty().trim()
        val rawLower = actor.name.trim().lowercase()
        val cleanLower = com.example.data.util.ActorPhotoFraming.cleanActorNameForLookup(actor.name).lowercase()
        val candidateKeys = buildList {
            add("${prefix}${idPart}_${rawLower}")
            if (cleanLower.isNotEmpty() && cleanLower != rawLower) {
                add("${prefix}${idPart}_${cleanLower}")
            }
            if (idPart.isNotEmpty()) {
                add("${prefix}_${cleanLower.ifEmpty { rawLower }}")
            }
            if (!actor.isJavStash) {
                add("ph_${idPart}_${cleanLower.ifEmpty { rawLower }}")
            }
            add(idPart.ifBlank { actor.name })
        }
        for (k in candidateKeys) {
            actorScreenCache[k]?.sortMode?.let { return it }
            perEntitySceneSortModes[k]?.let { return it }
        }
        return _actorSceneSortMode.value
    }

    fun getStudioSortModeForHome(studio: StudioEntity): StashSceneSortMode {
        val prefix = if (studio.isJavStash) "jav_" else "stash_"
        val idPart = studio.stashDbId.orEmpty().trim()
        val rawLower = studio.name.trim().lowercase()
        val candidateKeys = buildList {
            add("${prefix}${idPart}_${rawLower}")
            if (idPart.isNotEmpty()) {
                add("${prefix}_${rawLower}")
            }
            add(idPart.ifBlank { studio.name })
        }
        for (k in candidateKeys) {
            studioScreenCache[k]?.sortMode?.let { return it }
            perEntitySceneSortModes[k]?.let { return it }
        }
        return _studioSceneSortMode.value
    }

    fun setActorSceneSortMode(actorCacheKey: String, sortMode: StashSceneSortMode) {
        if (perEntitySceneSortModes.size >= MAX_PER_ENTITY_SORT_MODES && !perEntitySceneSortModes.containsKey(actorCacheKey)) {
            perEntitySceneSortModes.keys.firstOrNull()?.let { perEntitySceneSortModes.remove(it) }
        }
        val prevPerEntity = perEntitySceneSortModes.put(actorCacheKey, sortMode)
        val prevGlobal = _actorSceneSortMode.value
        _actorSceneSortMode.value = sortMode
        if (prevPerEntity != sortMode || prevGlobal != sortMode) {
            persistUiPreferencesToDisk()
            scheduleAutoCloudSync()
        }
    }

    fun setStudioSceneSortMode(screenKey: String, sortMode: StashSceneSortMode) {
        if (perEntitySceneSortModes.size >= MAX_PER_ENTITY_SORT_MODES && !perEntitySceneSortModes.containsKey(screenKey)) {
            perEntitySceneSortModes.keys.firstOrNull()?.let { perEntitySceneSortModes.remove(it) }
        }
        val prevPerEntity = perEntitySceneSortModes.put(screenKey, sortMode)
        val prevGlobal = _studioSceneSortMode.value
        _studioSceneSortMode.value = sortMode
        if (prevPerEntity != sortMode || prevGlobal != sortMode) {
            persistUiPreferencesToDisk()
            scheduleAutoCloudSync()
        }
    }

    private val _initialSettingsSectionRequest = MutableStateFlow<String?>(null)
    val initialSettingsSectionRequest: StateFlow<String?> = _initialSettingsSectionRequest.asStateFlow()

    fun requestSettingsSection(section: String?) {
        _initialSettingsSectionRequest.value = section
    }

    fun consumeInitialSettingsSection(): String? {
        val current = _initialSettingsSectionRequest.value
        _initialSettingsSectionRequest.value = null
        return current
    }

    fun prepareExternalNavigation() {
        if (_activeVideo.value != null) {
            closeVideo()
        }
        closeInlineVideo()
        if (_resolvingCardId.value != null || _resolvingVideoStatus.value != null || _videoResolutionError.value != null) {
            cancelVideoResolution()
        }
    }

    data class PendingLandscapeLogoEditTarget(
        val studioName: String,
        val logoUrl: String? = null,
        val previewCoverUrl: String? = null,
        val isJavStash: Boolean = false
    )

    private val _pendingLandscapeLogoEditTarget = MutableStateFlow<PendingLandscapeLogoEditTarget?>(null)
    val pendingLandscapeLogoEditTarget: StateFlow<PendingLandscapeLogoEditTarget?> = _pendingLandscapeLogoEditTarget.asStateFlow()

    fun consumePendingLandscapeLogoEditTarget(): PendingLandscapeLogoEditTarget? {
        val current = _pendingLandscapeLogoEditTarget.value
        _pendingLandscapeLogoEditTarget.value = null
        return current
    }

    private val _activeSettingsSection = MutableStateFlow(SettingsSection.MAIN_MENU)
    val activeSettingsSection: StateFlow<SettingsSection> = _activeSettingsSection.asStateFlow()

    fun setActiveSettingsSection(section: SettingsSection) {
        _activeSettingsSection.value = section
    }

    private fun onScreenChanged(previous: ScreenState, next: ScreenState) {
        if (previous.canonicalKey != next.canonicalKey) {
            closeInlineVideo()
            if (_resolvingCardId.value != null || _resolvingVideoStatus.value != null || _videoResolutionError.value != null) {
                cancelVideoResolution()
            }
            val preservesHomeSearch = previous.routePolicy.preserveHomeSearch &&
                next.routePolicy.preserveHomeSearch
            if (!preservesHomeSearch) {
                if (_isHomeSearchExpanded.value) {
                    _isHomeSearchExpanded.value = false
                }
                if (searchQuery.value.isNotEmpty()) {
                    searchQuery.value = ""
                }
            }
        }
    }

    fun openScenePhotoset(
        scene: StashScene,
        items: List<com.example.network.ViperPhotosetItem>,
        initialPreviewIndex: Int? = null
    ) {
        if (items.isEmpty()) return
        val displayTitle = if (scene.isJavStash) {
            StashDbApiService.extractJavCode(scene.code, scene.title)
                ?.takeIf { it.isNotBlank() }
                ?: scene.title.ifBlank { "Photoset" }
        } else {
            scene.title.ifBlank {
                StashDbApiService.extractStrictJavCode(scene) ?: "Photoset"
            }
        }
        val femalePerfs = scene.femalePerformers.ifEmpty {
            scene.allPerformers.filter {
                !it.gender.equals("MALE", ignoreCase = true) &&
                    !it.gender.equals("TRANSGENDER_MALE", ignoreCase = true)
            }
        }.distinctBy { it.name.trim().lowercase() }
        navigateTo(
            ScreenState.Photoset(
                sceneId = scene.id,
                title = displayTitle,
                items = items,
                initialPreviewIndex = initialPreviewIndex,
                femalePerformers = femalePerfs,
                isJavStash = scene.isJavStash
            )
        )
    }

    /**
     * Saves or updates an actress's profile photo & framing selected from the Photoset viewer.
     * If the actress is not yet in the user's Actors list, she is automatically created and saved.
     */
    fun saveActorProfilePhotoFromPhotoset(
        performer: StashPerformer,
        isJavStash: Boolean,
        updatedActor: ActorEntity,
        onResult: (String) -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val cleanName = updatedActor.name.trim().ifBlank { performer.name.trim() }
            if (cleanName.isBlank()) return@launch
            val existingActors = repository.allActors.first()
            val matchedExisting = com.example.data.util.ActorPhotoFraming.findMatchingSavedActor(
                actors = existingActors,
                id = performer.id,
                name = cleanName
            )
            val chosenImageUrl = updatedActor.imageUrl.trim()
            val validStashId = performer.id.trim().takeIf { id ->
                id.isNotBlank() &&
                    !id.startsWith("http", ignoreCase = true) &&
                    !id.startsWith("sexmex:", ignoreCase = true) &&
                    !id.startsWith("ph_", ignoreCase = true) &&
                    !id.startsWith("xh_", ignoreCase = true)
            }
            val entityToSave = if (matchedExisting != null) {
                matchedExisting.copy(
                    imageUrl = chosenImageUrl.ifBlank { matchedExisting.imageUrl },
                    originalImageUrl = chosenImageUrl.takeIf { it.isNotBlank() } ?: matchedExisting.originalImageUrl,
                    imagePositionX = updatedActor.imagePositionX,
                    imagePositionY = updatedActor.imagePositionY,
                    imageZoom = updatedActor.imageZoom,
                    stashDbId = matchedExisting.stashDbId ?: validStashId
                )
            } else {
                ActorEntity(
                    id = UUID.randomUUID().toString(),
                    stashDbId = validStashId,
                    name = cleanName,
                    imageUrl = chosenImageUrl,
                    originalImageUrl = chosenImageUrl.takeIf { it.isNotBlank() },
                    imagePositionX = updatedActor.imagePositionX,
                    imagePositionY = updatedActor.imagePositionY,
                    imageZoom = updatedActor.imageZoom,
                    isJavStash = isJavStash || performer.isJavStash,
                    createdAt = System.currentTimeMillis()
                )
            }
            repository.insertActor(entityToSave)
            if (matchedExisting != null && !com.example.data.util.ActorPhotoFraming.isSameFraming(matchedExisting, entityToSave)) {
                cleanupUnusedActorFraming(matchedExisting)
            }
            scheduleOptimizeActorImage(entityToSave)
            scheduleAutoCloudSync()
            val feedback = if (matchedExisting != null) {
                "Updated profile photo for $cleanName"
            } else {
                "Saved $cleanName with new profile photo"
            }
            withContext(Dispatchers.Main) {
                onResult(feedback)
            }
        }
    }

    /**
     * Deletes one or multiple saved scenes from Saved & linked Vault entries atomically.
     */
    fun deleteSavedScenes(
        scenes: List<StashScene>,
        onComplete: (Int) -> Unit = {}
    ) {
        if (scenes.isEmpty()) return
        val targets = scenes.distinctBy { it.id.trim().lowercase() }
        targets.forEach { target ->
            val key = target.id.trim().lowercase()
            savingHomeSceneJobs.remove(key)?.cancel()
            if (!savedCatalogHydratedSignal.isCompleted && key.isNotEmpty()) {
                preHydrationDeletedSavedSceneKeys.add(key)
            }
        }
        var removedFromSavedCount = 0
        synchronized(savedCatalogStateLock) {
            val currentSaved = _savedCatalogScenes.value
            val updatedSaved = currentSaved.filterNot { existing ->
                targets.any { target ->
                    com.example.data.util.SceneSavePolicy.doesCatalogSceneMatchTarget(existing, target)
                }
            }
            removedFromSavedCount = (currentSaved.size - updatedSaved.size).coerceAtLeast(0)
            _savedCatalogScenes.value = updatedSaved
        }
        val initialCleanupKeys = targets.mapNotNull { it.id.trim().takeIf { id -> id.isNotEmpty() } }
        clearSessionSceneStreams(initialCleanupKeys)
        removeBookmarks(initialCleanupKeys)
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            targets.forEach { target ->
                if (com.example.util.SexMexCoverCache.isSexMexScene(target)) {
                    com.example.util.SexMexCoverCache.evictCover(appCtx, target.id)
                }
                if (com.example.util.PornhubCoverCache.isPornhubScene(target)) {
                    com.example.util.PornhubCoverCache.evictCover(appCtx, target.id)
                }
            }
            awaitAndPersistLatestSavedCatalogScenes()
            val allExistingLinks = repository.allLinks.first()
            val toDeleteIds = HashSet<String>()
            val extraCleanupKeys = HashSet<String>()
            for (link in allExistingLinks) {
                if (targets.any { target ->
                        com.example.data.util.SceneSavePolicy.doesLinkMatchCatalogScene(link, target)
                    }
                ) {
                    toDeleteIds.add(link.id)
                    extraCleanupKeys.add(link.id)
                    link.stashDbId?.trim()?.takeIf { it.isNotEmpty() }?.let { extraCleanupKeys.add(it) }
                }
            }
            for (linkId in toDeleteIds) {
                repository.deleteLinkById(linkId)
            }
            if (extraCleanupKeys.isNotEmpty()) {
                clearSessionSceneStreams(extraCleanupKeys)
                removeBookmarks(extraCleanupKeys)
            }
            scheduleAutoCloudSync()
            val actualRemoved = maxOf(removedFromSavedCount, toDeleteIds.size)
            withContext(Dispatchers.Main) {
                onComplete(actualRemoved)
            }
        }
    }

    private val catalogueNativeAvatarCache = ConcurrentHashMap<String, String>()

    private fun isLikelyVideoCoverAvatar(candidateUrl: String?, scene: StashScene): Boolean {
        val clean = candidateUrl?.trim().orEmpty()
        if (clean.isEmpty()) return true
        val sceneCover = scene.coverUrl?.trim().orEmpty()
        if (sceneCover.isNotEmpty() && clean.equals(sceneCover, ignoreCase = true)) return true
        val fallbackCover = scene.fallbackCoverUrl?.trim().orEmpty()
        if (fallbackCover.isNotEmpty() && clean.equals(fallbackCover, ignoreCase = true)) return true
        if (isXhamsterCatalogScene(scene)) {
            val anySceneCover = _customXhamsterCatalogScenes.value.values.any { scenes ->
                scenes.any { s ->
                    val sCover = s.coverUrl?.trim().orEmpty()
                    val sFallback = s.fallbackCoverUrl?.trim().orEmpty()
                    (sCover.isNotEmpty() && sCover.equals(clean, ignoreCase = true)) ||
                        (sFallback.isNotEmpty() && sFallback.equals(clean, ignoreCase = true))
                }
            }
            if (anySceneCover) return true
        }
        return false
    }

    fun peekCatalogueNativePerformerAvatar(
        scene: StashScene,
        performer: StashPerformer
    ): String? {
        val isPh = isPornhubCatalogScene(scene)
        val isXh = isXhamsterCatalogScene(scene)
        if (!isPh && !isXh) {
            val raw = performer.imageUrl?.trim().orEmpty()
            return raw.takeIf { it.isNotEmpty() && !isStashDbOrJavStashAvatarUrl(it) }
        }

        val perfName = performer.name.trim()
        val cacheKey = "${if (isPh) "ph" else "xh"}:${performer.id.trim().lowercase()}:${perfName.lowercase()}"

        if (isXh) {
            val xhProfileUrl = XhamsterCatalogScraper.extractActorProfileUrl(performer.id)
                ?: scene.studioUrl?.takeIf { XhamsterCatalogScraper.isAllowedProfileUrl(it) }
            val matchedCat = _customXhamsterCatalogues.value.firstOrNull { cat ->
                (xhProfileUrl != null && cat.profileUrl.equals(xhProfileUrl, ignoreCase = true)) ||
                    cat.modelName.equals(perfName, ignoreCase = true)
            }
            matchedCat?.avatarUrl?.trim()?.takeIf {
                it.isNotEmpty() && !isStashDbOrJavStashAvatarUrl(it) && !isLikelyVideoCoverAvatar(it, scene)
            }?.let {
                catalogueNativeAvatarCache[cacheKey] = it
                return it
            }

            // Check live XhamsterPerformerScreen profile cache so Scene Details matches Actor 1:1
            val cachedProfileAvatar = xhamsterPerformerCache.values.firstNotNullOfOrNull { entry ->
                val details = entry.profileDetails ?: return@firstNotNullOfOrNull null
                val matchesUrl = xhProfileUrl != null && details.profileUrl.equals(xhProfileUrl, ignoreCase = true)
                val matchesName = details.name.equals(perfName, ignoreCase = true)
                if ((matchesUrl || matchesName) &&
                    details.avatarUrl.isNotBlank() &&
                    !isLikelyVideoCoverAvatar(details.avatarUrl, scene)
                ) {
                    details.avatarUrl.trim()
                } else {
                    null
                }
            }
            if (!cachedProfileAvatar.isNullOrBlank()) {
                catalogueNativeAvatarCache[cacheKey] = cachedProfileAvatar
                return cachedProfileAvatar
            }
        } else if (isPh) {
            val phProfileUrl = PornhubScraper.extractActorProfileUrl(performer.id)
                ?: scene.studioUrl?.takeIf { it.contains("pornhub.com", ignoreCase = true) }
            val matchedCat = _customPornhubCatalogues.value.firstOrNull { cat ->
                (phProfileUrl != null && cat.profileUrl.equals(phProfileUrl, ignoreCase = true)) ||
                    cat.modelName.equals(perfName, ignoreCase = true)
            }
            matchedCat?.avatarUrl?.trim()?.takeIf { it.isNotEmpty() && !isStashDbOrJavStashAvatarUrl(it) }?.let {
                catalogueNativeAvatarCache[cacheKey] = it
                return it
            }
        }

        catalogueNativeAvatarCache[cacheKey]?.takeIf {
            it.isNotBlank() && !isLikelyVideoCoverAvatar(it, scene)
        }?.let { return it }

        val raw = performer.imageUrl?.trim().orEmpty()
        if (raw.isNotEmpty() && !isStashDbOrJavStashAvatarUrl(raw) && !isLikelyVideoCoverAvatar(raw, scene)) {
            return raw
        }
        return null
    }

    /**
     * Resolves the default performer avatar directly from Pornhub or xHamster (never StashDB)
     * for Saved Pornhub/xHamster scenes, and caches/backfills it for instant future loads.
     */
    suspend fun resolveCatalogueNativePerformerAvatar(
        scene: StashScene,
        performer: StashPerformer
    ): String? {
        peekCatalogueNativePerformerAvatar(scene, performer)?.let { return it }

        val isPh = isPornhubCatalogScene(scene)
        val isXh = isXhamsterCatalogScene(scene)
        if (!isPh && !isXh) return null

        val perfName = performer.name.trim()
        if (perfName.isBlank()) return null

        val cacheKey = "${if (isPh) "ph" else "xh"}:${performer.id.trim().lowercase()}:${perfName.lowercase()}"
        val cached = catalogueNativeAvatarCache[cacheKey]
        if (cached != null) return cached.takeIf { it.isNotBlank() }

        val fetchedUrl: String? = withContext(Dispatchers.IO) {
            runCatching {
                if (isPh) {
                    val profileUrl = PornhubScraper.extractActorProfileUrl(performer.id)
                        ?: scene.studioUrl?.takeIf {
                            it.contains("pornhub.com/", ignoreCase = true) && !it.contains("view_video.php", ignoreCase = true)
                        }
                    val feedAvatar = if (!profileUrl.isNullOrBlank()) {
                        PornhubScraper.fetchProfileVideos(
                            profileName = perfName,
                            profileUrl = profileUrl,
                            page = 1
                        ).profileDetails?.avatarUrl?.trim()?.takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                    feedAvatar ?: PornhubScraper.searchPerformers(perfName)
                        .firstOrNull { it.avatarUrl.isNotBlank() }
                        ?.avatarUrl
                } else {
                    val profileUrl = XhamsterCatalogScraper.extractActorProfileUrl(performer.id)
                        ?: scene.studioUrl?.takeIf { XhamsterCatalogScraper.isAllowedProfileUrl(it) }
                    val feedPage = if (!profileUrl.isNullOrBlank()) {
                        XhamsterCatalogScraper.fetchProfileVideos(
                            profileName = perfName,
                            profileUrl = profileUrl,
                            page = 1
                        )
                    } else {
                        null
                    }
                    val pageVideoCovers = feedPage?.items.orEmpty()
                        .flatMap { listOfNotNull(it.coverUrl, it.fallbackCoverUrl) }
                        .map { it.trim() }
                        .toSet()
                    val feedAvatar = feedPage?.profileDetails?.avatarUrl?.trim()
                        ?.takeIf { it.isNotBlank() && it !in pageVideoCovers && !isLikelyVideoCoverAvatar(it, scene) }
                    val searchedAvatar = if (feedAvatar.isNullOrBlank()) {
                        XhamsterCatalogScraper.searchPerformers(perfName)
                            .firstOrNull { candidate ->
                                val av = candidate.avatarUrl.trim()
                                av.isNotBlank() && av !in pageVideoCovers && !isLikelyVideoCoverAvatar(av, scene)
                            }
                            ?.avatarUrl
                    } else {
                        null
                    }
                    feedAvatar ?: searchedAvatar
                }
            }.getOrNull()?.trim()?.takeIf { it.isNotBlank() && !isStashDbOrJavStashAvatarUrl(it) }
        }

        catalogueNativeAvatarCache[cacheKey] = fetchedUrl.orEmpty()

        // Opportunistically backfill stored Saved scene so subsequent renders have zero network wait
        if (!fetchedUrl.isNullOrBlank()) {
            val currentSaved = _savedCatalogScenes.value
            var mutated = false
            val updatedSaved = currentSaved.map { saved ->
                if (!saved.id.equals(scene.id, ignoreCase = true)) {
                    saved
                } else {
                    val newFemale = saved.femalePerformers.map { p ->
                        if (p.name.equals(perfName, ignoreCase = true) &&
                            (p.imageUrl.isNullOrBlank() || isStashDbOrJavStashAvatarUrl(p.imageUrl))
                        ) {
                            mutated = true
                            p.copy(imageUrl = fetchedUrl)
                        } else {
                            p
                        }
                    }
                    val newAll = saved.allPerformers.map { p ->
                        if (p.name.equals(perfName, ignoreCase = true) &&
                            (p.imageUrl.isNullOrBlank() || isStashDbOrJavStashAvatarUrl(p.imageUrl))
                        ) {
                            mutated = true
                            p.copy(imageUrl = fetchedUrl)
                        } else {
                            p
                        }
                    }
                    saved.copy(femalePerformers = newFemale, allPerformers = newAll)
                }
            }
            if (mutated) {
                _savedCatalogScenes.value = updatedSaved
                viewModelScope.launch(Dispatchers.IO) {
                    persistSavedCatalogScenes(updatedSaved)
                }
            }
        }
        return fetchedUrl
    }

    fun openSavedActorProfile(actor: ActorEntity) {
        val isSexMexActor = com.example.network.SexMexScraper.isSexMexActorId(actor.stashDbId)
        if (isSexMexActor) {
            openSexMexPerformer(
                StashPerformer(
                    id = com.example.network.SexMexScraper.extractSexMexActorRef(actor.stashDbId)
                        ?: actor.stashDbId.orEmpty(),
                    name = com.example.network.SexMexScraper.stripSexMexCatalogSuffix(actor.name),
                    imageUrl = actor.imageUrl,
                    isJavStash = false
                )
            )
        } else {
            navigateTo(
                ScreenState.HomeActor(
                    StashPerformer(
                        id = actor.stashDbId ?: actor.id,
                        name = actor.name,
                        imageUrl = actor.imageUrl,
                        isJavStash = actor.isJavStash
                    )
                )
            )
        }
    }

    fun openSavedActorById(actorId: String) {
        val matched = allActors.value.firstOrNull {
            it.id == actorId || it.stashDbId == actorId
        }
        if (matched != null) {
            openSavedActorProfile(matched)
        } else {
            _actorStudioActiveTab.value = ActorStudioTab.ACTORS
            navigateTo(ScreenState.ActorStudio)
        }
    }

    fun openStudioProfile(studio: StudioEntity) {
        if (studio.name.trim().equals("SexMex", ignoreCase = true) ||
            studio.stashDbId.equals("sexmex", ignoreCase = true)
        ) {
            openSexMexFromHome()
            return
        }
        navigateTo(
            ScreenState.HomeStudio(
                studioId = studio.stashDbId ?: studio.id,
                studioName = studio.name,
                isJavStash = studio.isJavStash
            )
        )
    }

    fun openSavedStudioById(studioId: String) {
        val matched = allStudios.value.firstOrNull {
            it.id == studioId || it.stashDbId == studioId
        }
        if (matched != null) {
            openStudioProfile(matched)
        } else {
            _actorStudioActiveTab.value = ActorStudioTab.STUDIOS
            navigateTo(ScreenState.ActorStudio)
        }
    }

    fun navigateTo(screen: ScreenState) {
        val targetScreen = when (screen) {
            is ScreenState.Actors -> {
                _actorStudioActiveTab.value = ActorStudioTab.ACTORS
                ScreenState.ActorStudio
            }
            is ScreenState.Studios -> {
                _actorStudioActiveTab.value = ActorStudioTab.STUDIOS
                ScreenState.ActorStudio
            }
            else -> screen
        }
        val previous = _screenState.value
        val targetCanonicalKey = targetScreen.canonicalKey
        if (previous.canonicalKey == targetCanonicalKey) {
            if (targetScreen != previous) {
                synchronized(screenStack) {
                    if (screenStack.isNotEmpty() && screenStack.last().canonicalKey == targetCanonicalKey) {
                        screenStack[screenStack.lastIndex] = targetScreen
                    }
                }
                _screenState.value = targetScreen
            }
            return
        }
        onScreenChanged(previous, targetScreen)
        synchronized(screenStack) {
            if (targetScreen is ScreenState.Home) {
                _navDirection.value = if (previous.routePolicy.layer == RouteLayer.SECONDARY) {
                    NavigationDirection.BACK
                } else {
                    NavigationDirection.FORWARD
                }
                while (screenStack.size > 1) {
                    val popped = screenStack.removeAt(screenStack.lastIndex)
                    if (popped != ScreenState.Home) {
                        _evictedBackstackScreens.tryEmit(popped)
                    }
                }
                if (screenStack.isEmpty()) {
                    screenStack.add(ScreenState.Home)
                } else {
                    screenStack[0] = ScreenState.Home
                }
            } else {
                _navDirection.value = NavigationDirection.FORWARD
                val existingIndex = screenStack.indexOfFirst {
                    it.canonicalKey == targetCanonicalKey && it !is ScreenState.Home
                }
                if (existingIndex >= 1) {
                    screenStack.removeAt(existingIndex)
                }
                if (screenStack.isEmpty() || screenStack[0] !is ScreenState.Home) {
                    screenStack.removeAll { it is ScreenState.Home }
                    screenStack.add(0, ScreenState.Home)
                }
                screenStack.add(targetScreen)
                // Keep back-stack bounded while always preserving Home at index 0
                while (screenStack.size > MAX_SCREEN_STACK_SIZE) {
                    val pruned = screenStack.removeAt(1)
                    _evictedBackstackScreens.tryEmit(pruned)
                }
            }
        }
        _screenState.value = targetScreen
    }

    fun navigateBack(): Boolean {
        val previous = _screenState.value
        val target: ScreenState? = synchronized(screenStack) {
            if (screenStack.size > 1) {
                _navDirection.value = NavigationDirection.BACK
                val popped = screenStack.removeAt(screenStack.size - 1)
                _evictedBackstackScreens.tryEmit(popped)
                screenStack.last()
            } else if (previous !is ScreenState.Home) {
                _navDirection.value = NavigationDirection.BACK
                screenStack.forEach { if (it !is ScreenState.Home) _evictedBackstackScreens.tryEmit(it) }
                screenStack.clear()
                screenStack.add(ScreenState.Home)
                ScreenState.Home
            } else {
                null
            }
        }
        if (target != null) {
            onScreenChanged(previous, target)
            _screenState.value = target
            return true
        }
        return false
    }

    // Video Player Overlay & Inline State
    private val _activeVideo = MutableStateFlow<ActiveVideoPlayback?>(null)
    val activeVideo: StateFlow<ActiveVideoPlayback?> = _activeVideo.asStateFlow()

    private val _activeInlineVideo = MutableStateFlow<ActiveInlineVideoPlayback?>(null)
    val activeInlineVideo: StateFlow<ActiveInlineVideoPlayback?> = _activeInlineVideo.asStateFlow()

    private val sharedPlayerDelegate = lazy { SharedPlayerManager(application) }
    val sharedPlayerManager: SharedPlayerManager by sharedPlayerDelegate
    private var lastInlineCardId: String? = null

    private val _resolvingCardId = MutableStateFlow<String?>(null)
    val resolvingCardId: StateFlow<String?> = _resolvingCardId.asStateFlow()

    private val _resolvingVideoStatus = MutableStateFlow<String?>(null)
    val resolvingVideoStatus: StateFlow<String?> = _resolvingVideoStatus.asStateFlow()

    private val _videoResolutionError = MutableStateFlow<String?>(null)
    val videoResolutionError: StateFlow<String?> = _videoResolutionError.asStateFlow()

    private var resolveVideoJob: Job? = null

    fun playVideo(
        rawUrl: String,
        title: String = "Media Stream",
        cardId: String? = null,
        initialPositionMs: Long = 0L,
        startInLandscape: Boolean = false,
        scene: com.example.data.local.entity.LinkEntity? = null,
        subtitles: List<SubtitleTrack> = emptyList(),
        javCodeHint: String? = null
    ) {
        resolveVideoJob?.cancel()
        resolveVideoJob = null
        kanimeStreamJob?.cancel()
        kanimeStreamJob = null
        _videoResolutionError.value = null
        _resolvingCardId.value = cardId

        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            _videoResolutionError.value = "Cannot play empty stream URL."
            _resolvingCardId.value = null
            return
        }

        if (scene != null) {
            val topHistoryId = _historyScenes.value.firstOrNull()?.id
            val candidateId = scene.stashDbId?.trim()?.takeIf { it.isNotEmpty() } ?: scene.id.trim()
            if (candidateId.isNotEmpty() && !candidateId.equals(topHistoryId, ignoreCase = true)) {
                val actorsMap = allActors.value.associateBy { it.id }
                val studiosMap = allStudios.value.associateBy { it.id }
                recordWatchedScene(linkToSavedStashScene(scene, actorsMap, studiosMap))
            }
        }

        resolveVideoJob = viewModelScope.launch(Dispatchers.IO) {
            _resolvingVideoStatus.value = if (com.example.network.torrent.MagnetParser.parseHash(trimmed) != null) {
                "Resolving torrent magnet via Debrid..."
            } else {
                "Resolving media stream..."
            }

            try {
                val settingsEntity = repository.getSettingsOnce()
                val orderEnum = when (settingsEntity.debridOrder) {
                    "REAL_DEBRID_FIRST" -> com.example.network.debrid.DebridOrder.REAL_DEBRID_FIRST
                    "TORBOX_FIRST" -> com.example.network.debrid.DebridOrder.TORBOX_FIRST
                    else -> com.example.network.debrid.DebridOrder.AUTO
                }

                val episodeHint = scene?.title?.takeIf { it.isNotBlank() }
                    ?: title.takeIf { it.isNotBlank() && it != "Media Stream" }

                val resolved = withTimeout(95_000L) {
                    VideoResolvers.resolve(
                        rawUrl = trimmed,
                        torboxApiKey = settingsEntity.torboxApiKey,
                        realDebridApiKey = settingsEntity.realDebridApiKey,
                        debridOrder = orderEnum,
                        episodeHint = episodeHint,
                        onProgressUpdate = { liveStatus ->
                            _resolvingVideoStatus.value = liveStatus
                        }
                    )
                }

                val combinedQualities = resolved.qualities.toMutableList()

                val vrCandidate = scene?.urlVR?.trim()?.takeIf { it.isNotBlank() }
                    ?: scene?.magnetVR?.trim()?.takeIf { it.isNotBlank() }
                    ?: scene?.torrentUrlVR?.trim()?.takeIf { it.isNotBlank() }

                val isVrSelection = scene != null && (
                    trimmed == scene.urlVR?.trim() ||
                    trimmed == scene.magnetVR?.trim() ||
                    trimmed == scene.torrentUrlVR?.trim()
                )

                if (isVrSelection) {
                    for (i in combinedQualities.indices) {
                        val q = combinedQualities[i]
                        if (!q.quality.contains("vr", ignoreCase = true)) {
                            combinedQualities[i] = q.copy(quality = "VR 360")
                        }
                    }
                }

                if (scene != null) {
                    val fourKCandidate = scene.url4K?.trim()?.takeIf { it.isNotBlank() }
                        ?: scene.magnet4K?.trim()?.takeIf { it.isNotBlank() }
                        ?: scene.torrentUrl4K?.trim()?.takeIf { it.isNotBlank() }

                    val hdCandidate = scene.urlHD?.trim()?.takeIf { it.isNotBlank() }
                        ?: scene.magnet?.trim()?.takeIf { it.isNotBlank() }
                        ?: scene.torrentUrlHD?.trim()?.takeIf { it.isNotBlank() }

                    if (trimmed == hdCandidate && combinedQualities.size == 1) {
                        combinedQualities[0] = combinedQualities[0].copy(quality = "1080p", isDefault = true)
                    } else if (trimmed == fourKCandidate && combinedQualities.size == 1) {
                        combinedQualities[0] = combinedQualities[0].copy(quality = "2160p", isDefault = true)
                    }

                    // 1. Check for 4K / 2160p candidate
                    if (fourKCandidate != null && trimmed != fourKCandidate && combinedQualities.none { it.quality.contains("2160") || it.quality.contains("4k", ignoreCase = true) }) {
                        combinedQualities.add(
                            StreamQuality(
                                quality = "2160p",
                                url = fourKCandidate,
                                format = if (fourKCandidate.contains(".m3u8")) "HLS" else "MP4",
                                isDefault = false
                            )
                        )
                    }

                    // 2. Check for HD / 1080p candidate
                    if (hdCandidate != null && trimmed != hdCandidate && combinedQualities.none { it.quality.contains("1080") || it.quality.equals("hd", ignoreCase = true) }) {
                        combinedQualities.add(
                            StreamQuality(
                                quality = "1080p",
                                url = hdCandidate,
                                format = if (hdCandidate.contains(".m3u8")) "HLS" else "MP4",
                                isDefault = false
                            )
                        )
                    }

                    // 3. Check for VR candidate
                    if (vrCandidate != null && !isVrSelection && combinedQualities.none { it.quality.contains("vr", ignoreCase = true) }) {
                        combinedQualities.add(
                            StreamQuality(
                                quality = "VR 360",
                                url = vrCandidate,
                                format = if (vrCandidate.contains(".m3u8")) "HLS" else "MP4",
                                isDefault = false
                            )
                        )
                    }
                }

                // Normalize, filter to allowed tiers (VR 360, 2160p, 1440p, 1080p, 720p), deduplicate, and sort descending
                val finalQualities = normalizeAndSortQualities(combinedQualities)

                if (finalQualities.isEmpty()) {
                    if (VideoResolvers.isPornhubUrl(trimmed)) {
                        VideoResolvers.invalidatePornhubCache(trimmed)
                    }
                    _videoResolutionError.value = "No playable media qualities found for this source."
                    _resolvingVideoStatus.value = null
                    return@launch
                }

                val primaryQuality = finalQualities.firstOrNull { it.isDefault } ?: finalQualities.first()
                val isTrustedFastStream = com.example.network.torrent.MagnetParser.parseHash(trimmed) != null ||
                    VideoResolvers.isHosterUrl(trimmed) ||
                    GofileScraper.isGofileUrl(trimmed) ||
                    CyberFileScraper.isCyberfileUrl(trimmed) ||
                    VideoResolvers.isPornhubUrl(trimmed) ||
                    com.example.network.Scraping.isSupportedUrl(trimmed) ||
                    primaryQuality.url.contains("real-debrid.com", ignoreCase = true) ||
                    primaryQuality.url.contains("rdeb.io", ignoreCase = true) ||
                    primaryQuality.url.contains("rdb.so", ignoreCase = true) ||
                    primaryQuality.url.contains("torbox.app", ignoreCase = true) ||
                    primaryQuality.url.contains("tb-cdn.st", ignoreCase = true) ||
                    primaryQuality.format.equals("HLS", ignoreCase = true) ||
                    primaryQuality.format.equals("DASH", ignoreCase = true)

                val displayTitle = if (resolved.title.isNotBlank() && resolved.title != "Media Stream") resolved.title else title
                val isVrModeLaunch = isVrSelection || primaryQuality.quality.contains("vr", ignoreCase = true)
                val shouldPlayInline = cardId != null && !isVrModeLaunch

                val subtitleCatTracks = if (settingsEntity.enableSubtitleCat) {
                    val detectedJavCode = com.example.network.SubtitleCatScraper.extractFirstJavCode(
                        javCodeHint,
                        scene?.title,
                        title,
                        resolved.title,
                        trimmed,
                        primaryQuality.url
                    )
                    if (!detectedJavCode.isNullOrBlank()) {
                        _resolvingVideoStatus.value = "Fetching JAV subtitles ($detectedJavCode)..."
                        runCatching {
                            withTimeout(12_000L) {
                                com.example.network.SubtitleCatScraper.resolveSubtitlesForJav(
                                    context = getApplication(),
                                    preferredLanguage = settingsEntity.preferredCaptionLang,
                                    enableAiFallback = false,
                                    detectedJavCode,
                                    scene?.title,
                                    title,
                                    resolved.title,
                                    trimmed
                                )
                            }
                        }.getOrDefault(emptyList())
                    } else {
                        emptyList()
                    }
                } else {
                    emptyList()
                }

                val combinedSubtitles = (subtitleCatTracks + resolved.subtitles + subtitles).distinctBy { it.url }

                withContext(Dispatchers.Main) {
                    val player = sharedPlayerManager.getPlayer()
                    com.example.ui.components.PlayerSessionTracker.clearSession(player)
                    player.playWhenReady = true
                }

                fun launchTargetPlayer() {
                    if (shouldPlayInline) {
                        _activeInlineVideo.value = ActiveInlineVideoPlayback(
                            cardId = cardId!!,
                            title = displayTitle,
                            qualities = finalQualities,
                            subtitles = combinedSubtitles,
                            headers = resolved.headers,
                            initialPositionMs = initialPositionMs
                        )
                    } else {
                        if (cardId != null) {
                            _activeInlineVideo.value = null
                            lastInlineCardId = null
                        }
                        _activeVideo.value = ActiveVideoPlayback(
                            title = displayTitle,
                            qualities = finalQualities,
                            subtitles = combinedSubtitles,
                            headers = resolved.headers,
                            initialPositionMs = initialPositionMs,
                            startInLandscape = startInLandscape || isVrModeLaunch,
                            startInVrMode = isVrModeLaunch
                        )
                    }
                }

                if (isTrustedFastStream) {
                    // Instant playback for verified Debrid/CDN/HLS streams: bypass redundant network probing
                    launchTargetPlayer()
                } else {
                    _resolvingVideoStatus.value = "Verifying media stream..."

                    val validation = MediaUrlValidator.validate(
                        primaryQuality.url,
                        resolved.headers + primaryQuality.headers
                    )

                    when (validation) {
                        is ValidatedMediaResult.Valid -> {
                            launchTargetPlayer()
                        }
                        is ValidatedMediaResult.Invalid -> {
                            val reason = validation.reason
                            val isDefinitiveFailure = reason.contains("HTML", ignoreCase = true) ||
                                reason.contains("HTTP 404", ignoreCase = true) ||
                                reason.contains("HTTP 410", ignoreCase = true) ||
                                reason.contains("HTTP 401", ignoreCase = true)
                            if (!isDefinitiveFailure &&
                                (primaryQuality.url.startsWith("http://", ignoreCase = true) ||
                                    primaryQuality.url.startsWith("https://", ignoreCase = true))
                            ) {
                                launchTargetPlayer()
                            } else {
                                _videoResolutionError.value = reason
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _videoResolutionError.value = e.message ?: "Failed to resolve media stream"
            } finally {
                if (resolveVideoJob == coroutineContext[Job]) {
                    _resolvingVideoStatus.value = null
                    _resolvingCardId.value = null
                }
            }
        }
    }

    fun dismissVideoError() {
        _videoResolutionError.value = null
        _resolvingCardId.value = null
    }

    fun closeVideo() {
        val currentVideo = _activeVideo.value
        val inlineId = lastInlineCardId
        _activeVideo.value = null

        if (inlineId != null && currentVideo != null) {
            val resumePosMs = if (sharedPlayerDelegate.isInitialized()) {
                sharedPlayerManager.getPlayer().currentPosition.coerceAtLeast(0L)
            } else {
                0L
            }
            _activeInlineVideo.value = ActiveInlineVideoPlayback(
                cardId = inlineId,
                title = currentVideo.title,
                qualities = currentVideo.qualities,
                subtitles = currentVideo.subtitles,
                headers = currentVideo.headers,
                initialPositionMs = resumePosMs
            )
            lastInlineCardId = null
        } else if (sharedPlayerDelegate.isInitialized()) {
            sharedPlayerManager.stopPlayer()
        }
    }

    fun closeInlineVideo(cardId: String? = null) {
        if (cardId == null || _activeInlineVideo.value?.cardId == cardId) {
            _activeInlineVideo.value = null
            lastInlineCardId = null
            if (sharedPlayerDelegate.isInitialized()) {
                sharedPlayerManager.stopPlayer()
            }
        }
    }

    fun terminateAllVideoPlayback() {
        _activeVideo.value = null
        _activeInlineVideo.value = null
        lastInlineCardId = null
        enteredPipFromInlineCard = false
        if (sharedPlayerDelegate.isInitialized()) {
            sharedPlayerManager.stopPlayer()
        }
    }

    var enteredPipFromInlineCard: Boolean = false
        private set

    fun enterPipFromInline(cardId: String, currentPositionMs: Long = 0L) {
        enteredPipFromInlineCard = true
        openFullscreenFromInline(cardId, currentPositionMs, startInLandscape = false)
    }

    fun returnToInlineFromPip() {
        if (enteredPipFromInlineCard) {
            enteredPipFromInlineCard = false
            closeVideo()
        }
    }

    fun openFullscreenFromInline(cardId: String, currentPositionMs: Long = 0L, startInLandscape: Boolean = true) {
        val inline = _activeInlineVideo.value ?: return
        if (inline.cardId == cardId) {
            lastInlineCardId = cardId
            _activeInlineVideo.value = null
            _activeVideo.value = ActiveVideoPlayback(
                title = inline.title,
                qualities = inline.qualities,
                subtitles = inline.subtitles,
                headers = inline.headers,
                initialPositionMs = currentPositionMs,
                startInLandscape = startInLandscape
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopHomeNetworkRecoveryObserver()
        resolveVideoJob?.cancel()
        resolveVideoJob = null
        kanimeStreamJob?.cancel()
        kanimeStreamJob = null
        kanimeJob?.cancel()
        kanimeJob = null
        kanimeLoadMoreJob?.cancel()
        kanimeLoadMoreJob = null
        kanimeCatalogJobs.values.forEach { it.cancel() }
        kanimeCatalogJobs.clear()
        kanimeCatalogLoadMoreJobs.values.forEach { it.cancel() }
        kanimeCatalogLoadMoreJobs.clear()
        if (sharedPlayerDelegate.isInitialized()) {
            sharedPlayerManager.release()
        }
        actorScreenCache.clear()
        studioScreenCache.clear()
        sexMexPerformerCache.clear()
        pornhubPerformerCache.clear()
        pornhubFeedCache.clear()
        xhamsterPerformerCache.clear()
        xhamsterFeedCache.clear()
        resolvedSceneMetadataMap.clear()
        onlyhavenCreatorMediaCache.clear()
        pornhubSceneMetaCache.clear()
        _homePornhubItemsMap.clear()
        _homeXhamsterItemsMap.clear()
        scrollPositionRegistry.clear()
        sexmexCoverRefreshTimestamps.clear()
        sexMexCoverRefreshCooldowns.clear()
        pornhubCoverRefreshCooldowns.clear()
        perEntitySceneSortModes.clear()
        blockedStudioNameIdMap.clear()
        savingHomeSceneJobs.clear()
        com.example.util.CentralCacheRegistry.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
    }

    // ==========================================
    // SHARED CONTENT FILTERS & SEARCH SCORING
    // ==========================================
    private val _hideJavCompilations = MutableStateFlow(
        application.getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
            .getBoolean("jav_hide_compilations", false)
    )
    val hideJavCompilations: StateFlow<Boolean> = _hideJavCompilations.asStateFlow()

    private val _hideJavVr = MutableStateFlow(
        application.getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
            .getBoolean("jav_hide_vr", false)
    )
    val hideJavVr: StateFlow<Boolean> = _hideJavVr.asStateFlow()

    fun setJavHideCompilations(enabled: Boolean) {
        if (_hideJavCompilations.value == enabled) return
        _hideJavCompilations.value = enabled
        getApplication<Application>().getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("jav_hide_compilations", enabled)
            .apply()
        refreshHomeSearchFilter()
        scheduleAutoCloudSync()
    }

    fun setJavHideVr(enabled: Boolean) {
        if (_hideJavVr.value == enabled) return
        _hideJavVr.value = enabled
        getApplication<Application>().getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("jav_hide_vr", enabled)
            .apply()
        refreshHomeSearchFilter()
        scheduleAutoCloudSync()
    }

    fun setHideUpcomingJavScenes(enabled: Boolean) {
        updateSettings { current ->
            if (current.hideUpcomingJavScenes == enabled) current else current.copy(hideUpcomingJavScenes = enabled)
        }
    }

    private val blockedStudioNameIdMap = ConcurrentHashMap<String, String>()

    private fun scoreSearchMatch(name: String, aliases: List<String>, query: String): Int {
        val q = query.trim().lowercase().replace(WHITESPACE_REGEX, " ")
        if (q.isEmpty()) return 10
        val n = name.trim().lowercase().replace(WHITESPACE_REGEX, " ")
        val a = aliases.map { it.trim().lowercase().replace(WHITESPACE_REGEX, " ") }
        val qTokens = q.split(SEARCH_TOKEN_SPLIT_REGEX).filter { it.length >= 2 }

        fun tokenMatchScore(candidate: String): Int {
            if (qTokens.size < 2) return 0
            val cTokens = candidate.split(CANDIDATE_TOKEN_SPLIT_REGEX).filter { it.isNotEmpty() }
            if (cTokens.isEmpty()) return 0
            val matchedTokens = qTokens.count { qt ->
                cTokens.any { ct -> ct == qt || ct.startsWith(qt) }
            }
            return when {
                matchedTokens == qTokens.size && cTokens.size == qTokens.size -> 92
                matchedTokens == qTokens.size -> 76
                matchedTokens > 0 -> 25 + ((matchedTokens * 20) / qTokens.size)
                else -> 0
            }
        }

        val nameTokenScore = tokenMatchScore(n)
        val bestAliasTokenScore = a.maxOfOrNull { tokenMatchScore(it) } ?: 0

        return maxOf(
            when {
                n == q -> 100
                a.contains(q) -> 90
                n.startsWith(q) -> 80
                a.any { it.startsWith(q) } -> 70
                n.contains(q) -> 60
                a.any { it.contains(q) } -> 50
                else -> 10
            },
            nameTokenScore,
            if (bestAliasTokenScore >= 92) 86 else bestAliasTokenScore
        )
    }

    private val sexmexCoverRefreshTimestamps = synchronizedLruMap<String, Long>(MAX_SEXMEX_REFRESH_TIMESTAMPS)
    private val sexmexRefreshSemaphore = kotlinx.coroutines.sync.Semaphore(2)

    fun autoRefreshSexMexCoverIfNeeded(link: LinkEntity) {
        val sceneUrl = link.stashDbId?.trim() ?: return
        if (!sceneUrl.contains("sexmex.xxx", ignoreCase = true) && !sceneUrl.contains("sexmex.com", ignoreCase = true)) {
            return
        }

        val now = System.currentTimeMillis()
        val lastAttempt = sexmexCoverRefreshTimestamps[link.id] ?: 0L
        if (now - lastAttempt < 10 * 60 * 1000L) return
        sexmexCoverRefreshTimestamps[link.id] = now

        viewModelScope.launch(Dispatchers.IO) {
            sexmexRefreshSemaphore.acquire()
            try {
                val freshUrl = com.example.network.SexMexScraper.fetchFreshCoverUrl(sceneUrl)
                if (!freshUrl.isNullOrBlank() && freshUrl != link.coverImage) {
                    repository.updateLink(link.copy(coverImage = freshUrl))
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.util.Log.e("MainViewModel", "Failed to auto-refresh SexMex cover for ${link.id}", e)
            } finally {
                sexmexRefreshSemaphore.release()
            }
        }
    }

    fun updateLinkCoverIfChanged(linkId: String, workingCoverUrl: String) {
        val cleanUrl = workingCoverUrl.trim()
        if (cleanUrl.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val link = repository.getLinkById(linkId) ?: return@launch
            if (link.coverImage != cleanUrl) {
                val updatedGallery = (listOf(link.coverImage) + link.galleryUrls)
                    .filter { it.isNotBlank() && it != cleanUrl }
                    .distinct()
                repository.updateLink(link.copy(coverImage = cleanUrl, galleryUrls = updatedGallery))
            }
        }
    }

    fun buildStudioFilterSignature(currentSettings: SettingsEntity = settings.value): String {
        val blockedNames = currentSettings.blockedStudioNames
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .sorted()
            .joinToString(",")
        val blockedIds = currentSettings.blockedStudioIds
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .sorted()
            .joinToString(",")
        return "${currentSettings.enableStudioFilter}|$blockedNames|$blockedIds"
    }

    fun isStudioBlocked(
        studioId: String?,
        studioName: String?,
        currentSettings: SettingsEntity = settings.value
    ): Boolean {
        if (!currentSettings.enableStudioFilter) return false
        val sName = studioName?.trim()
        val sId = studioId?.trim()
        if (!sName.isNullOrBlank()) {
            if (!sId.isNullOrBlank()) {
                blockedStudioNameIdMap[sName.lowercase()] = sId
            }
            if (currentSettings.blockedStudioNames.any { it.equals(sName, ignoreCase = true) }) return true
        }
        if (!sId.isNullOrBlank() && currentSettings.blockedStudioIds.any { it.equals(sId, ignoreCase = true) }) {
            return true
        }
        return false
    }

    private fun applyStudioFilter(
        rawScenes: List<StashScene>,
        currentSettings: SettingsEntity = settings.value
    ): List<StashScene> {
        rawScenes.forEach { scene ->
            val sName = scene.studioName?.trim()
            val sId = scene.studioId?.trim()
            if (!sName.isNullOrBlank() && !sId.isNullOrBlank()) {
                blockedStudioNameIdMap[sName.lowercase()] = sId
            }
            val pName = scene.parentStudioName?.trim()
            val pId = scene.parentStudioId?.trim()
            if (!pName.isNullOrBlank() && !pId.isNullOrBlank()) {
                blockedStudioNameIdMap[pName.lowercase()] = pId
            }
        }
        return if (currentSettings.enableStudioFilter) {
            rawScenes.filterNot { scene ->
                isStudioBlocked(scene.studioId, scene.studioName, currentSettings) ||
                    isStudioBlocked(scene.parentStudioId, scene.parentStudioName, currentSettings)
            }.distinctBy { it.id }
        } else {
            rawScenes.distinctBy { it.id }
        }
    }

    private fun applySceneFilters(
        rawScenes: List<StashScene>,
        currentSettings: SettingsEntity = settings.value
    ): List<StashScene> {
        val studioFiltered = applyStudioFilter(rawScenes, currentSettings)
        val compilationFiltered = if (currentSettings.hideStashCompilations) {
            studioFiltered.filterNot { StashDbApiService.isStashDbCompilationTitleScene(it) }
        } else {
            studioFiltered
        }
        return compilationFiltered.map { scene ->
            StashDbApiService.applyBlockMalePerformersToScene(scene, currentSettings.blockMalePerformers)
        }
    }

    private fun applyHomeFeedFiltersAndOrder(
        rawScenes: List<StashScene>,
        currentSettings: SettingsEntity = settings.value,
        isLatestSorted: Boolean = false
    ): List<StashScene> {
        val filtered = applySceneFilters(rawScenes, currentSettings).let { base ->
            if (currentSettings.hideUpcomingJavScenes) {
                val todayKey = com.example.data.util.SceneReleasePolicy.currentLocalDateKey()
                base.filterNot { com.example.data.util.SceneReleasePolicy.isUpcomingScene(it, todayKey) }
            } else {
                base
            }
        }
        return if (isLatestSorted) {
            com.example.data.util.SceneReleasePolicy.sortWithReleasedFirst(filtered)
        } else {
            com.example.data.util.SceneReleasePolicy.demoteUpcomingAfterReleased(filtered)
        }
    }

    private fun refreshActorScreenCaches(currentSettings: SettingsEntity = settings.value) {
        val newSignature = buildStudioFilterSignature(currentSettings)
        val keys = synchronized(actorScreenCache) { actorScreenCache.keys.toList() }
        for (key in keys) {
            val entry = actorScreenCache[key] ?: continue
            val baseRaw = entry.rawScenes.ifEmpty { entry.scenes }
            val effectiveHideStash = !entry.isJavStash && !entry.isPornhubMode && currentSettings.hideStashCompilations
            val filtered = if (entry.isPornhubMode) {
                baseRaw
            } else {
                val filterSettings = if (effectiveHideStash == currentSettings.hideStashCompilations) {
                    currentSettings
                } else {
                    currentSettings.copy(hideStashCompilations = false)
                }
                applySceneFilters(baseRaw, filterSettings)
            }
            synchronized(actorScreenCache) {
                if (actorScreenCache[key] !== entry) return@synchronized
                if (filtered.isEmpty() && entry.canLoadMore) {
                    actorScreenCache.remove(key)
                } else {
                    val storedRaw = if (filtered.size == baseRaw.size) emptyList() else baseRaw
                    actorScreenCache[key] = entry.copy(
                        scenes = filtered,
                        rawScenes = storedRaw,
                        blockMalePerformers = currentSettings.blockMalePerformers,
                        hideStashCompilations = effectiveHideStash,
                        hideUpcoming = currentSettings.hideUpcomingJavScenes,
                        studioFilterSignature = newSignature
                    )
                }
            }
        }
    }

    private fun refreshStudioScreenCaches(currentSettings: SettingsEntity = settings.value) {
        val newSignature = buildStudioFilterSignature(currentSettings)
        val keys = synchronized(studioScreenCache) { studioScreenCache.keys.toList() }
        for (key in keys) {
            val entry = studioScreenCache[key] ?: continue
            val baseRaw = entry.rawScenes.ifEmpty { entry.scenes }
            val effectiveHideStash = !entry.isJavStash && currentSettings.hideStashCompilations
            val filterSettings = if (effectiveHideStash == currentSettings.hideStashCompilations) {
                currentSettings
            } else {
                currentSettings.copy(hideStashCompilations = false)
            }
            val filtered = applySceneFilters(baseRaw, filterSettings)
            synchronized(studioScreenCache) {
                if (studioScreenCache[key] !== entry) return@synchronized
                if (filtered.isEmpty() && entry.canLoadMore) {
                    studioScreenCache.remove(key)
                } else {
                    val storedRaw = if (filtered.size == baseRaw.size) emptyList() else baseRaw
                    studioScreenCache[key] = entry.copy(
                        scenes = filtered,
                        rawScenes = storedRaw,
                        blockMalePerformers = currentSettings.blockMalePerformers,
                        hideStashCompilations = effectiveHideStash,
                        hideUpcoming = currentSettings.hideUpcomingJavScenes,
                        studioFilterSignature = newSignature
                    )
                }
            }
        }
    }

    private fun isSceneFromBlockedStudio(scene: StashScene, currentSettings: SettingsEntity): Boolean {
        val enriched = resolvedSceneMetadataMap[scene.id]
        val candidates = if (enriched != null && enriched !== scene) listOf(scene, enriched) else listOf(scene)
        return candidates.any { s ->
            isStudioBlocked(s.studioId, s.studioName, currentSettings) ||
                isStudioBlocked(s.parentStudioId, s.parentStudioName, currentSettings)
        }
    }

    private fun pruneBlockedStudioScreensFromBackStack(currentSettings: SettingsEntity) {
        if (!currentSettings.enableStudioFilter) return
        synchronized(screenStack) {
            if (screenStack.size <= 1) return
            val currentTop = screenStack.last()
            val blockedSceneIds = mutableSetOf<String>()
            val keptPrefix = mutableListOf<ScreenState>()
            for (i in 0 until screenStack.size - 1) {
                val entry = screenStack[i]
                val shouldRemove = when (entry) {
                    is ScreenState.StashSceneDetails -> {
                        val blocked = isSceneFromBlockedStudio(entry.scene, currentSettings)
                        if (blocked) blockedSceneIds.add(entry.scene.id)
                        blocked
                    }
                    is ScreenState.HomeStudio -> {
                        isStudioBlocked(entry.studioId, entry.studioName, currentSettings)
                    }
                    is ScreenState.SubStudios -> {
                        isStudioBlocked(entry.parentStudioId, entry.parentStudioName, currentSettings)
                    }
                    is ScreenState.Photoset -> {
                        entry.sceneId in blockedSceneIds ||
                            resolvedSceneMetadataMap[entry.sceneId]?.let { isSceneFromBlockedStudio(it, currentSettings) } == true
                    }
                    else -> false
                }
                if (!shouldRemove && (keptPrefix.isEmpty() || keptPrefix.last() != entry)) {
                    keptPrefix.add(entry)
                }
            }
            screenStack.clear()
            screenStack.addAll(keptPrefix)
            screenStack.add(currentTop)
        }
    }

    fun blockStudio(studioId: String?, studioName: String?) {
        val name = studioName?.trim() ?: return
        if (name.isBlank()) return
        val sId = studioId?.trim()?.takeIf { it.isNotBlank() }
        if (sId != null) {
            blockedStudioNameIdMap[name.lowercase()] = sId
        }
        val current = settings.value
        val updatedNames = (current.blockedStudioNames + name).distinctBy { it.lowercase() }
        val updatedIds = if (sId != null) (current.blockedStudioIds + sId).distinctBy { it.lowercase() } else current.blockedStudioIds
        val updatedSettings = current.copy(
            enableStudioFilter = true,
            blockedStudioNames = updatedNames,
            blockedStudioIds = updatedIds
        )
        updateSettings(updatedSettings)
    }

    fun unblockStudio(studioName: String) {
        val name = studioName.trim()
        val current = settings.value
        val updatedNames = current.blockedStudioNames.filterNot { it.equals(name, ignoreCase = true) }
        val allStudiosList = allStudios.value
        val unblockedIds = mutableSetOf<String>()
        blockedStudioNameIdMap.remove(name.lowercase())?.let { unblockedIds.add(it.lowercase()) }
        allStudiosList.filter { it.name.trim().equals(name, ignoreCase = true) }.forEach { studio ->
            unblockedIds.add(studio.id.lowercase())
            studio.stashDbId?.let { unblockedIds.add(it.lowercase()) }
        }
        val updatedIds = current.blockedStudioIds.filterNot { it.lowercase() in unblockedIds }
        val updatedSettings = current.copy(blockedStudioNames = updatedNames, blockedStudioIds = updatedIds)
        updateSettings(updatedSettings)
    }

    fun clearAllBlockedStudios() {
        val current = settings.value
        blockedStudioNameIdMap.clear()
        val updatedSettings = current.copy(blockedStudioNames = emptyList(), blockedStudioIds = emptyList())
        updateSettings(updatedSettings)
    }

    // Search and Sort
    val searchQuery = MutableStateFlow("")
    private val _isHomeSearchExpanded = MutableStateFlow(false)
    val isHomeSearchExpanded: StateFlow<Boolean> = _isHomeSearchExpanded.asStateFlow()

    fun setHomeSearchExpanded(expanded: Boolean) {
        _isHomeSearchExpanded.value = expanded
        if (!expanded) {
            if (searchQuery.value.isNotEmpty()) {
                searchQuery.value = ""
            }
            clearHomeSearchResults()
        }
    }

    fun collapseAndClearHomeSearch() {
        _isHomeSearchExpanded.value = false
        if (searchQuery.value.isNotEmpty()) {
            searchQuery.value = ""
        }
        clearHomeSearchResults()
    }
    val sortMode = MutableStateFlow(SortMode.CARD_NEWEST)
    val bookmarksSortMode = MutableStateFlow(SortMode.CARD_NEWEST)
    val savedSortOption = MutableStateFlow(com.example.ui.screens.SavedSortOption.RECENTLY_ADDED)
    val pawchiveSavedSortOption = MutableStateFlow(com.example.ui.screens.SavedSortOption.RECENTLY_ADDED)
    val kanimeSavedSortOption = MutableStateFlow(com.example.ui.screens.KanimeSavedSortOption.RECENTLY_SAVED)
    val manhwaSavedSortOption = MutableStateFlow(com.example.ui.screens.ManhwaSavedSortOption.RECENTLY_SAVED)
    val bookmarkedIds = MutableStateFlow<Set<String>>(emptySet())

    private fun loadBookmarkedIds() {
        try {
            val prefs = getApplication<Application>().getSharedPreferences("vault_bookmarks_prefs", Context.MODE_PRIVATE)
            val savedSet = prefs.getStringSet("bookmarked_scene_ids", emptySet()).orEmpty()
            if (savedSet.isNotEmpty()) {
                synchronized(bookmarksStateLock) {
                    bookmarkedIds.value = (bookmarkedIds.value + savedSet).toSet()
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("MainViewModel", "Error loading bookmarked IDs", e)
        } finally {
            bookmarksHydratedSignal.complete(Unit)
        }
    }

    private fun persistBookmarkedIdsSync(ids: Set<String>) {
        synchronized(bookmarksDiskLock) {
            try {
                val prefs = getApplication<Application>().getSharedPreferences("vault_bookmarks_prefs", Context.MODE_PRIVATE)
                prefs.edit().putStringSet("bookmarked_scene_ids", HashSet(ids)).commit()
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error saving bookmarked IDs", e)
            }
        }
    }

    private fun persistLatestBookmarkedIds() {
        viewModelScope.launch(Dispatchers.IO) {
            bookmarksHydratedSignal.await()
            synchronized(bookmarksDiskLock) {
                val latest = synchronized(bookmarksStateLock) { bookmarkedIds.value }
                persistBookmarkedIdsSync(latest)
            }
        }
    }

    fun toggleBookmark(id: String) {
        synchronized(bookmarksStateLock) {
            val curr = bookmarkedIds.value
            bookmarkedIds.value = if (curr.contains(id)) curr - id else curr + id
        }
        persistLatestBookmarkedIds()
        scheduleAutoCloudSync()
    }

    private fun removeBookmarks(ids: Collection<String>) {
        val normalizedTargets = ids.mapNotNull { it.trim().takeIf { clean -> clean.isNotEmpty() }?.lowercase() }.toSet()
        if (normalizedTargets.isEmpty()) return
        val changed = synchronized(bookmarksStateLock) {
            val curr = bookmarkedIds.value
            val updated = curr.filterNotTo(LinkedHashSet()) { existing ->
                existing.trim().lowercase() in normalizedTargets
            }
            if (updated.size != curr.size) {
                bookmarkedIds.value = updated
                true
            } else {
                false
            }
        }
        if (changed) {
            persistLatestBookmarkedIds()
            scheduleAutoCloudSync()
        }
    }

    private fun removeBookmark(id: String) {
        removeBookmarks(listOf(id))
    }

    private fun clearSessionSceneStreams(keys: Collection<String>) {
        val normalizedKeys = keys.mapNotNull { it.trim().takeIf { k -> k.isNotEmpty() }?.lowercase() }.toSet()
        if (normalizedKeys.isEmpty()) return
        _sessionSceneStreams.update { current ->
            if (current.isEmpty() || normalizedKeys.none { current.containsKey(it) }) {
                current
            } else {
                current.toMutableMap().apply {
                    normalizedKeys.forEach { remove(it) }
                }
            }
        }
    }

    // Data Flows
    val allLinks = repository.allLinks.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val allActors = repository.allActors.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val allStudios = repository.allStudios.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val settings: StateFlow<SettingsEntity> = repository.settings
        .map { it ?: SettingsEntity() }
        .onEach { emitted ->
            synchronized(settingsUpdateLock) {
                if (pendingSettingsWriteCount == 0) {
                    latestSettingsWriteCandidate = emitted
                }
            }
            persistStartupSettingsSnapshot(emitted)
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, loadCachedStartupSettingsSync())

    val allNotifications = combine(
        repository.allNotifications,
        settings
    ) { list, currentSettings ->
        if (currentSettings.hideStashCompilations) {
            list.filterNot { StashDbApiService.isStashDbCompilationTitleNotification(it) }
        } else {
            list
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val unreadNotificationsCount = allNotifications
        .map { list -> list.count { !it.isRead } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val allDownloads: StateFlow<List<com.example.data.local.entity.DownloadEntity>> =
        repository.allDownloads.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val activeDownloadsCount: StateFlow<Int> =
        repository.activeDownloadsCount.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    val downloadsBySceneId: StateFlow<Map<String, com.example.data.local.entity.DownloadEntity>> =
        allDownloads
            .map { list -> list.associateBy { it.sceneId } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val isInitialDataLoaded: StateFlow<Boolean> = repository.allLinks
        .take(1)
        .map { true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val actorSceneCounts: StateFlow<Map<String, Int>> = allLinks
        .map { links ->
            withContext(Dispatchers.Default) {
                links.flatMap { it.actorIds }.groupingBy { it }.eachCount()
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val studioSceneCounts: StateFlow<Map<String, Int>> = allLinks
        .map { links ->
            withContext(Dispatchers.Default) {
                links.flatMap { it.studioIds }.groupingBy { it }.eachCount()
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val isHomeCatalogMetadataHydrated: StateFlow<Boolean> = combine(
        repository.settings.take(1).map { true },
        repository.allActors.take(1).map { true },
        repository.allStudios.take(1).map { true },
        _isUiPrefsHydrated
    ) { settingsReady, actorsReady, studiosReady, prefsReady ->
        settingsReady && actorsReady && studiosReady && prefsReady
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    // Unified ActorStudio Directory active sub-tab state
    private val _actorStudioActiveTab = MutableStateFlow(ActorStudioTab.ACTORS)
    val actorStudioActiveTab: StateFlow<ActorStudioTab> = _actorStudioActiveTab.asStateFlow()

    fun setActorStudioActiveTab(tab: ActorStudioTab) {
        _actorStudioActiveTab.value = tab
    }

    // Management Sort States (persisted across navigation & synced with cloud backup)
    val actorManagementSort = MutableStateFlow(com.example.ui.screens.ManagementSortOption.NAME_AZ)
    val actorManagementJavOnly = MutableStateFlow(false)
    val studioManagementSort = MutableStateFlow(com.example.ui.screens.ManagementSortOption.NAME_AZ)

    val sortedActorsForManagement: StateFlow<List<ActorEntity>> = combine(
        allActors,
        actorManagementSort
    ) { actors, sortOption ->
        withContext(Dispatchers.Default) {
            when (sortOption) {
                com.example.ui.screens.ManagementSortOption.NAME_AZ ->
                    actors.sortedBy { com.example.ui.screens.resolveDirectoryActorDisplayName(it).lowercase() }
                com.example.ui.screens.ManagementSortOption.NAME_ZA ->
                    actors.sortedByDescending { com.example.ui.screens.resolveDirectoryActorDisplayName(it).lowercase() }
                com.example.ui.screens.ManagementSortOption.NEWEST -> actors.sortedByDescending { it.createdAt }
                com.example.ui.screens.ManagementSortOption.OLDEST -> actors.sortedBy { it.createdAt }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val javFilteredActorsForManagement: StateFlow<List<ActorEntity>> = combine(
        sortedActorsForManagement,
        actorManagementJavOnly
    ) { sorted, javOnly ->
        withContext(Dispatchers.Default) {
            if (javOnly) sorted.filter { it.isJavStash } else sorted
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sortedStudiosForManagement: StateFlow<List<StudioEntity>> = combine(
        allStudios,
        studioManagementSort
    ) { studios, sortOption ->
        withContext(Dispatchers.Default) {
            when (sortOption) {
                com.example.ui.screens.ManagementSortOption.NAME_AZ -> studios.sortedBy { it.name.lowercase() }
                com.example.ui.screens.ManagementSortOption.NAME_ZA -> studios.sortedByDescending { it.name.lowercase() }
                com.example.ui.screens.ManagementSortOption.NEWEST -> studios.sortedByDescending { it.createdAt }
                com.example.ui.screens.ManagementSortOption.OLDEST -> studios.sortedBy { it.createdAt }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val studioLogoConfigsMap: StateFlow<Map<String, com.example.data.local.entity.StudioLogoConfig>> = settings
        .map { it.studioLogoConfigsJson }
        .distinctUntilChanged()
        .map { json ->
            withContext(Dispatchers.Default) {
                com.example.data.local.entity.parseStudioLogoConfigs(json)
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val _studioLogosByName = MutableStateFlow(
        mapOf("sexmex" to com.example.network.SexMexScraper.SEXMEX_LOGO_URL)
    )
    val studioLogosByName: StateFlow<Map<String, String>> = _studioLogosByName.asStateFlow()

    fun setActorManagementSort(option: com.example.ui.screens.ManagementSortOption) {
        if (actorManagementSort.value == option) return
        actorManagementSort.value = option
    }

    fun setActorManagementJavOnly(enabled: Boolean) {
        if (actorManagementJavOnly.value == enabled) return
        actorManagementJavOnly.value = enabled
    }

    fun setStudioManagementSort(option: com.example.ui.screens.ManagementSortOption) {
        if (studioManagementSort.value == option) return
        studioManagementSort.value = option
    }

    private fun loadUiPreferencesFromDisk() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val prefs = getApplication<Application>().getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
            _hideJavCompilations.value = prefs.getBoolean("jav_hide_compilations", false)
            _hideJavVr.value = prefs.getBoolean("jav_hide_vr", false)

            prefs.getString("actor_mgmt_sort", null)?.let { raw ->
                runCatching { com.example.ui.screens.ManagementSortOption.valueOf(raw) }
                    .getOrNull()?.let { actorManagementSort.value = it }
            }
            actorManagementJavOnly.value = prefs.getBoolean("actor_mgmt_jav_only", false)
            prefs.getString("studio_mgmt_sort", null)?.let { raw ->
                runCatching { com.example.ui.screens.ManagementSortOption.valueOf(raw) }
                    .getOrNull()?.let { studioManagementSort.value = it }
            }
            prefs.getString("actor_scene_sort", null)?.let { raw ->
                _actorSceneSortMode.value = StashSceneSortMode.fromNameOrDefault(raw)
            }
            prefs.getString("studio_scene_sort", null)?.let { raw ->
                _studioSceneSortMode.value = StashSceneSortMode.fromNameOrDefault(raw)
            }
            prefs.getString("vault_sort_mode", null)?.let { raw ->
                runCatching { SortMode.valueOf(raw) }.getOrNull()?.let { sortMode.value = it }
            }
            prefs.getString("bookmarks_sort_mode", null)?.let { raw ->
                runCatching { SortMode.valueOf(raw) }.getOrNull()?.let { bookmarksSortMode.value = it }
            }
            prefs.getString("saved_sort_option", null)?.let { raw ->
                runCatching { com.example.ui.screens.SavedSortOption.valueOf(raw) }
                    .getOrNull()?.let { savedSortOption.value = it }
            }
            prefs.getString("pawchive_saved_sort_option", null)?.let { raw ->
                runCatching { com.example.ui.screens.SavedSortOption.valueOf(raw) }
                    .getOrNull()?.let { pawchiveSavedSortOption.value = it }
            }
            prefs.getString("kanime_saved_sort_option", null)?.let { raw ->
                runCatching { com.example.ui.screens.KanimeSavedSortOption.valueOf(raw) }
                    .getOrNull()?.let { kanimeSavedSortOption.value = it }
            }
            prefs.getString("manhwa_saved_sort_option", null)?.let { raw ->
                runCatching { com.example.ui.screens.ManhwaSavedSortOption.valueOf(raw) }
                    .getOrNull()?.let { manhwaSavedSortOption.value = it }
            }
            prefs.getString("per_entity_scene_sorts_json", null)?.takeIf { it.isNotBlank() }?.let { jsonStr ->
                val obj = JSONObject(jsonStr)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "")
                    if (k.isNotBlank() && v.isNotBlank()) {
                        perEntitySceneSortModes[k] = StashSceneSortMode.fromNameOrDefault(v)
                    }
                }
            }
            prefs.getString("per_pornhub_profile_sorts_json", null)?.takeIf { it.isNotBlank() }?.let { jsonStr ->
                val obj = JSONObject(jsonStr)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "")
                    if (k.isNotBlank() && v.isNotBlank()) {
                        perPornhubProfileSortModes[k] = PornhubProfileSort.fromNameOrDefault(v)
                    }
                }
            }
            prefs.getString("custom_pornhub_catalogues_json", null)?.takeIf { it.isNotBlank() }?.let { jsonStr ->
                val arr = JSONArray(jsonStr)
                val loadedList = mutableListOf<CustomPornhubCatalogue>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val modelName = obj.optString("modelName", "").trim()
                    if (modelName.isBlank()) continue
                    val profileUrl = obj.optString("profileUrl", "").trim()
                    val catId = obj.optString("id", "").trim()
                        .ifBlank { PornhubScraper.buildCustomCatalogueId(modelName, profileUrl) }
                    loadedList.add(
                        CustomPornhubCatalogue(
                            id = catId,
                            modelName = modelName,
                            profileUrl = profileUrl,
                            avatarUrl = obj.optString("avatarUrl", "").trim(),
                            badgeType = obj.optString("badgeType", "Pornstar").ifBlank { "Pornstar" },
                            addedAt = obj.optLong("addedAt", System.currentTimeMillis())
                        )
                    )
                }
                _customPornhubCatalogues.value = loadedList.distinctBy { it.id.lowercase() }
            }
            prefs.getString("per_xhamster_profile_sorts_json", null)?.takeIf { it.isNotBlank() }?.let { jsonStr ->
                val obj = JSONObject(jsonStr)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "")
                    if (k.isNotBlank() && v.isNotBlank()) {
                        perXhamsterProfileSortModes[k] = XhamsterProfileSort.fromNameOrDefault(v)
                    }
                }
            }
            prefs.getString("per_xhamster_profile_qualities_json", null)?.takeIf { it.isNotBlank() }?.let { jsonStr ->
                val obj = JSONObject(jsonStr)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "")
                    if (k.isNotBlank() && v.isNotBlank()) {
                        perXhamsterProfileQualityFilters[k] = XhamsterQualityFilter.fromNameOrDefault(v)
                    }
                }
            }
            prefs.getString("custom_xhamster_catalogues_json", null)?.takeIf { it.isNotBlank() }?.let { jsonStr ->
                val arr = JSONArray(jsonStr)
                val loadedList = mutableListOf<CustomXhamsterCatalogue>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val modelName = obj.optString("modelName", "").trim()
                    if (modelName.isBlank()) continue
                    val profileUrl = obj.optString("profileUrl", "").trim()
                    val catId = obj.optString("id", "").trim()
                        .ifBlank { XhamsterCatalogScraper.buildCustomCatalogueId(modelName, profileUrl) }
                    loadedList.add(
                        CustomXhamsterCatalogue(
                            id = catId,
                            modelName = modelName,
                            profileUrl = profileUrl,
                            avatarUrl = obj.optString("avatarUrl", "").trim(),
                            badgeType = obj.optString("badgeType", "Pornstar").ifBlank { "Pornstar" },
                            addedAt = obj.optLong("addedAt", System.currentTimeMillis())
                        )
                    )
                }
                _customXhamsterCatalogues.value = loadedList.distinctBy { it.id.lowercase() }
            }
            prefs.getString("deleted_catalog_ids_json", null)?.takeIf { it.isNotBlank() }?.let { jsonStr ->
                val arr = JSONArray(jsonStr)
                val deleted = LinkedHashSet<String>()
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i, "").trim()
                    if (id.isNotBlank()) deleted.add(id)
                }
                _deletedCatalogIds.value = deleted
            }
        } catch (e: Exception) {
            android.util.Log.e("MainViewModel", "Error loading UI preferences", e)
        } finally {
            _isUiPrefsHydrated.value = true
            uiPrefsHydratedSignal.complete(Unit)
        }
        }
    }

    private fun captureCurrentUiPreferences(): com.example.util.VaultUiPreferences {
        val perEntityStrings = perEntitySceneSortModes.entries
            .take(200)
            .associate { it.key to it.value.name }
        val perPhStrings = perPornhubProfileSortModes.entries
            .take(200)
            .associate { it.key to it.value.name }
        val perXhSortStrings = perXhamsterProfileSortModes.entries
            .take(200)
            .associate { it.key to it.value.name }
        val perXhQualityStrings = perXhamsterProfileQualityFilters.entries
            .take(200)
            .associate { it.key to it.value.name }
        return com.example.util.VaultUiPreferences(
            javHideCompilations = _hideJavCompilations.value,
            javHideVr = _hideJavVr.value,
            actorManagementSort = actorManagementSort.value.name,
            actorManagementJavOnly = actorManagementJavOnly.value,
            studioManagementSort = studioManagementSort.value.name,
            actorSceneSortMode = _actorSceneSortMode.value.name,
            studioSceneSortMode = _studioSceneSortMode.value.name,
            perEntitySceneSortModes = perEntityStrings,
            vaultSortMode = sortMode.value.name,
            bookmarksSortMode = bookmarksSortMode.value.name,
            savedCreatorsSortOption = savedSortOption.value.name,
            pawchiveSavedSortOption = pawchiveSavedSortOption.value.name,
            kanimeSavedSortOption = kanimeSavedSortOption.value.name,
            manhwaSavedSortOption = manhwaSavedSortOption.value.name,
            customPornhubCatalogues = _customPornhubCatalogues.value,
            customXhamsterCatalogues = _customXhamsterCatalogues.value,
            deletedCatalogIds = _deletedCatalogIds.value,
            perPornhubProfileSortModes = perPhStrings,
            perXhamsterProfileSortModes = perXhSortStrings,
            perXhamsterProfileQualityFilters = perXhQualityStrings
        )
    }

    private fun persistUiPreferencesToDiskSync() {
        try {
            val snap = captureCurrentUiPreferences()
            val prefs = getApplication<Application>().getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
            val perEntityJson = JSONObject()
            snap.perEntitySceneSortModes.forEach { (k, v) ->
                if (k.isNotBlank() && v.isNotBlank()) {
                    perEntityJson.put(k, v)
                }
            }
            val phCataloguesArr = JSONArray()
            snap.customPornhubCatalogues.forEach { cat ->
                phCataloguesArr.put(
                    JSONObject().apply {
                        put("id", cat.id)
                        put("modelName", cat.modelName)
                        put("profileUrl", cat.profileUrl)
                        put("avatarUrl", cat.avatarUrl)
                        put("badgeType", cat.badgeType)
                        put("addedAt", cat.addedAt)
                    }
                )
            }
            val phProfileSortsJson = JSONObject()
            perPornhubProfileSortModes.entries.take(200).forEach { (k, v) ->
                if (k.isNotBlank()) {
                    phProfileSortsJson.put(k, v.name)
                }
            }
            val xhCataloguesArr = JSONArray()
            snap.customXhamsterCatalogues.forEach { cat ->
                xhCataloguesArr.put(
                    JSONObject().apply {
                        put("id", cat.id)
                        put("modelName", cat.modelName)
                        put("profileUrl", cat.profileUrl)
                        put("avatarUrl", cat.avatarUrl)
                        put("badgeType", cat.badgeType)
                        put("addedAt", cat.addedAt)
                    }
                )
            }
            val xhProfileSortsJson = JSONObject()
            perXhamsterProfileSortModes.entries.take(200).forEach { (k, v) ->
                if (k.isNotBlank()) {
                    xhProfileSortsJson.put(k, v.name)
                }
            }
            val xhProfileQualitiesJson = JSONObject()
            perXhamsterProfileQualityFilters.entries.take(200).forEach { (k, v) ->
                if (k.isNotBlank()) {
                    xhProfileQualitiesJson.put(k, v.name)
                }
            }
            val deletedCatalogIdsArr = JSONArray()
            _deletedCatalogIds.value.forEach { id ->
                if (id.isNotBlank()) deletedCatalogIdsArr.put(id)
            }
            prefs.edit()
                .putBoolean("jav_hide_compilations", snap.javHideCompilations)
                .putBoolean("jav_hide_vr", snap.javHideVr)
                .putString("actor_mgmt_sort", snap.actorManagementSort)
                .putBoolean("actor_mgmt_jav_only", snap.actorManagementJavOnly)
                .putString("studio_mgmt_sort", snap.studioManagementSort)
                .putString("actor_scene_sort", snap.actorSceneSortMode)
                .putString("studio_scene_sort", snap.studioSceneSortMode)
                .putString("vault_sort_mode", snap.vaultSortMode)
                .putString("bookmarks_sort_mode", snap.bookmarksSortMode)
                .putString("saved_sort_option", snap.savedCreatorsSortOption)
                .putString("pawchive_saved_sort_option", snap.pawchiveSavedSortOption)
                .putString("kanime_saved_sort_option", snap.kanimeSavedSortOption)
                .putString("manhwa_saved_sort_option", snap.manhwaSavedSortOption)
                .putString("per_entity_scene_sorts_json", perEntityJson.toString())
                .putString("per_pornhub_profile_sorts_json", phProfileSortsJson.toString())
                .putString("custom_pornhub_catalogues_json", phCataloguesArr.toString())
                .putString("per_xhamster_profile_sorts_json", xhProfileSortsJson.toString())
                .putString("per_xhamster_profile_qualities_json", xhProfileQualitiesJson.toString())
                .putString("custom_xhamster_catalogues_json", xhCataloguesArr.toString())
                .putString("deleted_catalog_ids_json", deletedCatalogIdsArr.toString())
                .commit()
        } catch (e: Exception) {
            android.util.Log.e("MainViewModel", "Error persisting UI preferences", e)
        }
    }

    private fun persistUiPreferencesToDisk() {
        viewModelScope.launch(Dispatchers.IO) {
            persistUiPreferencesToDiskSync()
        }
    }

    private fun applyRestoredUiPreferences(
        uiPrefs: com.example.util.VaultUiPreferences,
        replaceAll: Boolean,
        commitSynchronously: Boolean = false
    ) {
        _hideJavCompilations.value = uiPrefs.javHideCompilations
        _hideJavVr.value = uiPrefs.javHideVr
        runCatching { com.example.ui.screens.ManagementSortOption.valueOf(uiPrefs.actorManagementSort) }
            .getOrNull()?.let { actorManagementSort.value = it }
        actorManagementJavOnly.value = uiPrefs.actorManagementJavOnly
        runCatching { com.example.ui.screens.ManagementSortOption.valueOf(uiPrefs.studioManagementSort) }
            .getOrNull()?.let { studioManagementSort.value = it }
        _actorSceneSortMode.value = StashSceneSortMode.fromNameOrDefault(uiPrefs.actorSceneSortMode)
        _studioSceneSortMode.value = StashSceneSortMode.fromNameOrDefault(uiPrefs.studioSceneSortMode)
        runCatching { SortMode.valueOf(uiPrefs.vaultSortMode) }
            .getOrNull()?.let { sortMode.value = it }
        runCatching { SortMode.valueOf(uiPrefs.bookmarksSortMode) }
            .getOrNull()?.let { bookmarksSortMode.value = it }
        runCatching { com.example.ui.screens.SavedSortOption.valueOf(uiPrefs.savedCreatorsSortOption) }
            .getOrNull()?.let { savedSortOption.value = it }
        runCatching { com.example.ui.screens.SavedSortOption.valueOf(uiPrefs.pawchiveSavedSortOption) }
            .getOrNull()?.let { pawchiveSavedSortOption.value = it }
        runCatching { com.example.ui.screens.KanimeSavedSortOption.valueOf(uiPrefs.kanimeSavedSortOption) }
            .getOrNull()?.let { kanimeSavedSortOption.value = it }
        runCatching { com.example.ui.screens.ManhwaSavedSortOption.valueOf(uiPrefs.manhwaSavedSortOption) }
            .getOrNull()?.let { manhwaSavedSortOption.value = it }
        if (replaceAll) {
            perEntitySceneSortModes.clear()
        }
        uiPrefs.perEntitySceneSortModes.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) {
                val parsed = StashSceneSortMode.fromNameOrDefault(v)
                perEntitySceneSortModes[k] = parsed
                actorScreenCache[k]?.let { cached ->
                    if (cached.sortMode != parsed) {
                        actorScreenCache.remove(k)
                    }
                }
                studioScreenCache[k]?.let { cached ->
                    if (cached.sortMode != parsed) {
                        studioScreenCache.remove(k)
                    }
                }
            }
        }
        val combinedCatalogues = if (replaceAll) {
            uiPrefs.customPornhubCatalogues
        } else {
            val map = LinkedHashMap<String, CustomPornhubCatalogue>()
            (_customPornhubCatalogues.value + uiPrefs.customPornhubCatalogues).forEach { cat ->
                val key = cat.id.trim().lowercase()
                if (key.isNotEmpty() && !map.containsKey(key)) {
                    map[key] = cat
                }
            }
            map.values.toList()
        }.distinctBy { it.id.lowercase() }
        _customPornhubCatalogues.value = combinedCatalogues

        val combinedXhCatalogues = if (replaceAll) {
            uiPrefs.customXhamsterCatalogues
        } else {
            val map = LinkedHashMap<String, CustomXhamsterCatalogue>()
            (_customXhamsterCatalogues.value + uiPrefs.customXhamsterCatalogues).forEach { cat ->
                val key = cat.id.trim().lowercase()
                if (key.isNotEmpty() && !map.containsKey(key)) {
                    map[key] = cat
                }
            }
            map.values.toList()
        }.distinctBy { it.id.lowercase() }
        _customXhamsterCatalogues.value = combinedXhCatalogues

        if (replaceAll) {
            _deletedCatalogIds.value = uiPrefs.deletedCatalogIds
            perPornhubProfileSortModes.clear()
            perXhamsterProfileSortModes.clear()
            perXhamsterProfileQualityFilters.clear()
        } else if (uiPrefs.deletedCatalogIds.isNotEmpty()) {
            _deletedCatalogIds.update { it + uiPrefs.deletedCatalogIds }
        }
        uiPrefs.perPornhubProfileSortModes.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) {
                perPornhubProfileSortModes[k] = PornhubProfileSort.fromNameOrDefault(v)
            }
        }
        uiPrefs.perXhamsterProfileSortModes.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) {
                perXhamsterProfileSortModes[k] = XhamsterProfileSort.fromNameOrDefault(v)
            }
        }
        uiPrefs.perXhamsterProfileQualityFilters.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) {
                perXhamsterProfileQualityFilters[k] = XhamsterQualityFilter.fromNameOrDefault(v)
            }
        }

        if (commitSynchronously) {
            persistUiPreferencesToDiskSync()
        } else {
            persistUiPreferencesToDisk()
        }
        combinedCatalogues.forEach { cat ->
            if (!_customPornhubCatalogScenes.value.containsKey(cat.id)) {
                loadScenesForCustomPornhubCatalogue(cat, forceRefresh = false)
            }
        }
        combinedXhCatalogues.forEach { cat ->
            if (!_customXhamsterCatalogScenes.value.containsKey(cat.id)) {
                loadScenesForCustomXhamsterCatalogue(cat, forceRefresh = false)
            }
        }
    }

    fun filterAndSortScenes(
        links: List<LinkEntity>,
        query: String,
        actors: List<ActorEntity>,
        studios: List<StudioEntity>,
        sort: SortMode
    ): List<LinkEntity> {
        val searchedLinks = if (query.isNotBlank()) {
            val q = query.trim().lowercase()
            val matchingActorIds = HashSet<String>(actors.size * 3)
            for (a in actors) {
                if (a.name.lowercase().contains(q)) {
                    matchingActorIds.add(a.id)
                    a.stashDbId?.let { matchingActorIds.add(it) }
                    matchingActorIds.add(a.name.lowercase())
                }
            }
            val matchingStudioIds = HashSet<String>(studios.size * 3)
            for (s in studios) {
                if (s.name.lowercase().contains(q)) {
                    matchingStudioIds.add(s.id)
                    s.stashDbId?.let { matchingStudioIds.add(it) }
                    matchingStudioIds.add(s.name.lowercase())
                }
            }
            links.filter { link ->
                link.title.lowercase().contains(q) ||
                link.actorIds.any { it in matchingActorIds || it.lowercase() in matchingActorIds } ||
                link.studioIds.any { it in matchingStudioIds || it.lowercase() in matchingStudioIds }
            }
        } else links

        return when (sort) {
            SortMode.CARD_NEWEST, SortMode.NEWEST -> searchedLinks.sortedByDescending { it.assignedDate ?: it.createdAt }
            SortMode.CARD_OLDEST, SortMode.OLDEST -> searchedLinks.sortedBy { it.assignedDate ?: it.createdAt }
            SortMode.RECENTLY_ADDED -> searchedLinks.sortedByDescending { it.createdAt }
            SortMode.OLDEST_ADDED -> searchedLinks.sortedBy { it.createdAt }
            SortMode.TITLE_AZ -> searchedLinks.sortedBy { it.title.lowercase() }
            SortMode.TITLE_ZA -> searchedLinks.sortedByDescending { it.title.lowercase() }
        }
    }

    fun buildActorLookupMaps(actors: List<ActorEntity>): Pair<Map<String, String>, Map<String, ActorEntity>> {
        val nameMap = HashMap<String, String>(actors.size * 6)
        val entityMap = HashMap<String, ActorEntity>(actors.size * 6)
        for (actor in actors) {
            val lowerName = actor.name.trim().lowercase()
            val cleanLower = com.example.data.util.ActorPhotoFraming.cleanActorNameForLookup(actor.name).lowercase()
            nameMap[actor.id] = actor.name
            nameMap[actor.name] = actor.name
            if (lowerName.isNotEmpty()) {
                nameMap.putIfAbsent(lowerName, actor.name)
                entityMap.putIfAbsent(lowerName, actor)
            }
            if (cleanLower.isNotEmpty()) {
                nameMap.putIfAbsent(cleanLower, actor.name)
                entityMap.putIfAbsent(cleanLower, actor)
            }
            entityMap[actor.id] = actor
            entityMap[actor.name] = actor
            if (!actor.stashDbId.isNullOrBlank()) {
                val stashId = actor.stashDbId.trim()
                val stashIdLower = stashId.lowercase()
                nameMap[stashId] = actor.name
                entityMap[stashId] = actor
                nameMap.putIfAbsent(stashIdLower, actor.name)
                entityMap.putIfAbsent(stashIdLower, actor)
            }
        }
        return nameMap to entityMap
    }

    fun buildStudioLookupMap(studios: List<StudioEntity>): Map<String, String> {
        val map = HashMap<String, String>(studios.size * 4)
        for (studio in studios) {
            map[studio.id] = studio.name
            map[studio.name] = studio.name
            map[studio.name.trim().lowercase()] = studio.name
            if (!studio.stashDbId.isNullOrBlank()) {
                map[studio.stashDbId] = studio.name
            }
        }
        return map
    }

    private fun linkToSavedStashScene(
        link: LinkEntity,
        actorsMap: Map<String, ActorEntity>,
        studiosMap: Map<String, StudioEntity>
    ): StashScene {
        val sceneId = link.stashDbId?.trim()?.takeIf { it.isNotEmpty() } ?: link.id.trim()
        val perfs = link.actorIds.mapNotNull { aId ->
            actorsMap[aId]?.let { actor ->
                StashPerformer(
                    id = actor.stashDbId ?: actor.id,
                    name = actor.name,
                    imageUrl = actor.imageUrl.ifBlank { null },
                    isJavStash = actor.isJavStash
                )
            }
        }
        val firstStudio = link.studioIds.firstNotNullOfOrNull { studiosMap[it] }
        val isPornhubLegacy = firstStudio == null && link.stashDbId?.startsWith("ph_", ignoreCase = true) == true
        val resolvedStudioId = firstStudio?.stashDbId ?: firstStudio?.id ?: if (isPornhubLegacy) "pornhub" else null
        val resolvedStudioName = firstStudio?.name ?: if (isPornhubLegacy) "PornHub" else null
        val dateStr = link.assignedDate?.let {
            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(it))
        }
        val directUrls = link.urlHD?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) }?.let { url ->
            listOf(com.example.network.StashSceneLink(url = url, type = if (isPornhubLegacy) "PornHub" else "Video"))
        } ?: emptyList()

        val baseScene = StashScene(
            id = sceneId,
            title = link.title,
            date = dateStr,
            studioId = resolvedStudioId,
            studioName = resolvedStudioName,
            studioLogo = firstStudio?.logoUrl ?: firstStudio?.imageUrl,
            coverUrl = link.coverImage.ifBlank { null },
            femalePerformers = perfs,
            allPerformers = perfs,
            sceneUrls = directUrls,
            isJavStash = !isPornhubLegacy && (
                firstStudio?.isJavStash == true ||
                    perfs.any { it.isJavStash } ||
                    link.aspectRatio.equals("JAV", ignoreCase = true)
                )
        )
        val isNonJav = StashDbApiService.isExplicitlyNonJavSource(baseScene)
        val strictJavCode = if (isNonJav) null else StashDbApiService.extractStrictJavCode(baseScene)
        val isJav = !isNonJav && (
            baseScene.isJavStash ||
                strictJavCode != null ||
                StashDbApiService.isKnownJavStudioName(resolvedStudioName)
            )
        val cleanPerformers = if (isJav) {
            perfs
        } else {
            perfs.map { if (it.isJavStash) it.copy(isJavStash = false) else it }
        }
        return baseScene.copy(
            code = if (isJav) (strictJavCode ?: baseScene.code) else baseScene.code,
            isJavStash = isJav,
            femalePerformers = cleanPerformers,
            allPerformers = cleanPerformers
        )
    }

    // CRUD operations
    fun saveLink(link: LinkEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            savedCatalogHydratedSignal.await()
            repository.insertLink(link)
            val actorsMap = repository.allActors.first().associateBy { it.id }
            val studiosMap = repository.allStudios.first().associateBy { it.id }
            val convertedScene = linkToSavedStashScene(link, actorsMap, studiosMap)
            val targetKeys = setOfNotNull(
                link.id.trim().lowercase().takeIf { it.isNotEmpty() },
                link.stashDbId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
                convertedScene.id.trim().lowercase().takeIf { it.isNotEmpty() }
            )
            targetKeys.forEach { preHydrationDeletedSavedSceneKeys.remove(it) }
            updateSavedCatalogScenesLocked { currentList ->
                val existingIdx = currentList.indexOfFirst { it.id.trim().lowercase() in targetKeys }
                if (existingIdx >= 0) {
                    currentList.toMutableList().apply {
                        val prev = this[existingIdx]
                        val merged = convertedScene.copy(
                            rawTitle = prev.rawTitle,
                            code = convertedScene.code ?: prev.code,
                            details = prev.details,
                            studioId = convertedScene.studioId ?: prev.studioId,
                            studioName = convertedScene.studioName ?: prev.studioName,
                            studioLogo = convertedScene.studioLogo ?: prev.studioLogo,
                            parentStudioId = prev.parentStudioId,
                            parentStudioName = prev.parentStudioName,
                            femalePerformers = convertedScene.femalePerformers.ifEmpty { prev.femalePerformers },
                            allPerformers = convertedScene.allPerformers.ifEmpty { prev.allPerformers },
                            durationSeconds = prev.durationSeconds,
                            director = prev.director,
                            studioUrl = prev.studioUrl,
                            sceneUrls = convertedScene.sceneUrls.ifEmpty { prev.sceneUrls },
                            tagNames = prev.tagNames,
                            isJavStash = convertedScene.isJavStash || (prev.isJavStash && !StashDbApiService.isExplicitlyNonJavSource(convertedScene))
                        )
                        this[existingIdx] = merged
                    }
                } else {
                    listOf(convertedScene) + currentList
                }.distinctBy { it.id.trim().lowercase() }
            }
            awaitAndPersistLatestSavedCatalogScenes()
            scheduleAutoCloudSync()
        }
    }

    fun deleteLink(id: String) {
        val trimmed = id.trim()
        val trimmedKey = trimmed.lowercase()
        if (trimmedKey.isNotEmpty()) {
            savingHomeSceneJobs.remove(trimmedKey)?.cancel()
            if (!savedCatalogHydratedSignal.isCompleted) {
                preHydrationDeletedSavedSceneKeys.add(trimmedKey)
            }
        }
        removeBookmark(trimmed)
        clearSessionSceneStreams(listOf(trimmed))
        var removedScenes: List<StashScene> = emptyList()
        updateSavedCatalogScenesLocked { current ->
            val partitioned = current.partition { it.id.trim().lowercase() == trimmedKey }
            removedScenes = partitioned.first
            partitioned.second
        }
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            removedScenes.forEach { target ->
                if (com.example.util.SexMexCoverCache.isSexMexScene(target)) {
                    com.example.util.SexMexCoverCache.evictCover(appCtx, target.id)
                }
                if (com.example.util.PornhubCoverCache.isPornhubScene(target)) {
                    com.example.util.PornhubCoverCache.evictCover(appCtx, target.id)
                }
            }
            if (trimmed.isNotEmpty()) {
                com.example.util.SexMexCoverCache.evictCover(appCtx, trimmed)
                com.example.util.PornhubCoverCache.evictCover(appCtx, trimmed)
            }
            val matchingLinks = repository.allLinks.first().filter {
                it.id.trim().equals(trimmed, ignoreCase = true) ||
                    (!it.stashDbId.isNullOrBlank() && it.stashDbId.trim().equals(trimmed, ignoreCase = true))
            }
            val extraKeys = HashSet<String>()
            if (matchingLinks.isEmpty()) {
                repository.deleteLinkById(id)
            } else {
                matchingLinks.forEach { link ->
                    repository.deleteLinkById(link.id)
                    extraKeys.add(link.id.trim())
                    link.stashDbId?.trim()?.takeIf { it.isNotEmpty() }?.let { stashId ->
                        extraKeys.add(stashId)
                        if (!savedCatalogHydratedSignal.isCompleted) {
                            preHydrationDeletedSavedSceneKeys.add(stashId.lowercase())
                        }
                        com.example.util.SexMexCoverCache.evictCover(appCtx, stashId)
                        com.example.util.PornhubCoverCache.evictCover(appCtx, stashId)
                    }
                }
            }
            if (extraKeys.isNotEmpty()) {
                val extraLower = extraKeys.map { it.lowercase() }.toSet()
                updateSavedCatalogScenesLocked { current ->
                    current.filterNot { it.id.trim().lowercase() in extraLower }
                }
                removeBookmarks(extraKeys)
                clearSessionSceneStreams(extraKeys)
            }
            awaitAndPersistLatestSavedCatalogScenes()
            scheduleAutoCloudSync()
        }
    }

    private fun findSavedLinkForScene(
        scene: StashScene,
        links: List<LinkEntity> = allLinks.value
    ): LinkEntity? = com.example.data.util.SceneSavePolicy.findMatchingSavedLink(scene, links)

    fun getEmbeddedStreamsForScene(
        scene: StashScene,
        links: List<LinkEntity> = allLinks.value,
        sessionMap: Map<String, EmbeddedSceneStreams> = _sessionSceneStreams.value
    ): EmbeddedSceneStreams {
        val sessionEntry = sessionMap[scene.id.trim().lowercase()]
        val dbLink = findSavedLinkForScene(scene, links)
        return EmbeddedSceneStreams(
            magnetHD = sessionEntry?.magnetHD?.takeIf { it.isNotBlank() } ?: dbLink?.magnet.orEmpty(),
            magnet4K = sessionEntry?.magnet4K?.takeIf { it.isNotBlank() } ?: dbLink?.magnet4K.orEmpty(),
            urlHD = sessionEntry?.urlHD?.takeIf { it.isNotBlank() } ?: dbLink?.urlHD.orEmpty(),
            url4K = sessionEntry?.url4K?.takeIf { it.isNotBlank() } ?: dbLink?.url4K.orEmpty(),
            magnetVR = sessionEntry?.magnetVR?.takeIf { it.isNotBlank() } ?: dbLink?.magnetVR.orEmpty(),
            urlVR = sessionEntry?.urlVR?.takeIf { it.isNotBlank() } ?: dbLink?.urlVR.orEmpty()
        )
    }

    fun attachStreamsForWatchOnly(
        scene: StashScene,
        streams: EmbeddedSceneStreams
    ) {
        val cleaned = EmbeddedSceneStreams(
            magnetHD = streams.magnetHD.trim(),
            magnet4K = streams.magnet4K.trim(),
            urlHD = streams.urlHD.trim(),
            url4K = streams.url4K.trim(),
            magnetVR = streams.magnetVR.trim(),
            urlVR = streams.urlVR.trim()
        )
        val sceneKey = scene.id.trim().lowercase()
        _sessionSceneStreams.update { current ->
            current.toMutableMap().apply {
                if (cleaned.hasAnyStream) {
                    put(sceneKey, cleaned)
                } else {
                    remove(sceneKey)
                }
            }
        }
        // If this scene already exists in the local database, also keep its saved stream links updated
        val existingLink = findSavedLinkForScene(scene)
        if (existingLink != null) {
            viewModelScope.launch(Dispatchers.IO) {
                repository.insertLink(
                    existingLink.copy(
                        magnet = cleaned.magnetHD.ifEmpty { null },
                        magnet4K = cleaned.magnet4K.ifEmpty { null },
                        urlHD = cleaned.urlHD.ifEmpty { null },
                        url4K = cleaned.url4K.ifEmpty { null },
                        magnetVR = cleaned.magnetVR.ifEmpty { null },
                        urlVR = cleaned.urlVR.ifEmpty { null }
                    )
                )
                scheduleAutoCloudSync()
            }
        }
    }

    fun saveSceneWithEmbeddedStreams(
        scene: StashScene,
        streams: EmbeddedSceneStreams
    ) {
        val cleaned = EmbeddedSceneStreams(
            magnetHD = streams.magnetHD.trim(),
            magnet4K = streams.magnet4K.trim(),
            urlHD = streams.urlHD.trim(),
            url4K = streams.url4K.trim(),
            magnetVR = streams.magnetVR.trim(),
            urlVR = streams.urlVR.trim()
        )
        val sceneKey = scene.id.trim().lowercase()
        _sessionSceneStreams.update { current ->
            current.toMutableMap().apply {
                if (cleaned.hasAnyStream) {
                    put(sceneKey, cleaned)
                } else {
                    remove(sceneKey)
                }
            }
        }

        val isNonJav = StashDbApiService.isExplicitlyNonJavSource(scene)
        val isJav = !isNonJav && StashDbApiService.isJavScene(scene)
        val normalizedScene = if (isJav) {
            scene.copy(
                isJavStash = true,
                code = scene.code?.takeIf { it.isNotBlank() } ?: StashDbApiService.extractStrictJavCode(scene)
            )
        } else if (scene.isJavStash || scene.femalePerformers.any { it.isJavStash } || scene.allPerformers.any { it.isJavStash }) {
            scene.copy(
                isJavStash = false,
                femalePerformers = scene.femalePerformers.map { if (it.isJavStash) it.copy(isJavStash = false) else it },
                allPerformers = scene.allPerformers.map { if (it.isJavStash) it.copy(isJavStash = false) else it }
            )
        } else {
            scene
        }
        preHydrationDeletedSavedSceneKeys.remove(sceneKey)
        updateSavedCatalogScenesLocked { currentSavedList ->
            (
                listOf(normalizedScene) +
                    currentSavedList.filterNot { it.id.trim().equals(scene.id.trim(), ignoreCase = true) }
                ).distinctBy { it.id.trim().lowercase() }
        }

        viewModelScope.launch(Dispatchers.IO) {
            awaitAndPersistLatestSavedCatalogScenes()
            val allExistingActors = repository.allActors.first()
            val allExistingStudios = repository.allStudios.first()
            val allExistingLinks = repository.allLinks.first()

            val existingLink = findSavedLinkForScene(normalizedScene, allExistingLinks)
            val actorIds = mutableListOf<String>()
            val performersSource = if (normalizedScene.femalePerformers.isNotEmpty()) normalizedScene.femalePerformers else normalizedScene.allPerformers
            for (perf in performersSource) {
                val pName = perf.name.trim()
                if (pName.isBlank()) continue
                val existingActor = allExistingActors.find {
                    (perf.id.isNotBlank() && it.stashDbId == perf.id) ||
                        it.name.trim().equals(pName, ignoreCase = true)
                }
                if (existingActor != null) {
                    actorIds.add(existingActor.id)
                }
            }

            // Link only studios that are already saved by the user; do not auto-save studios on scene save
            val studioIds = mutableListOf<String>()
            val rawSName = normalizedScene.studioName?.trim().orEmpty()
            if (rawSName.isNotBlank()) {
                val existingStudio = allExistingStudios.find {
                    (!normalizedScene.studioId.isNullOrBlank() && it.stashDbId == normalizedScene.studioId) ||
                        it.name.trim().equals(rawSName, ignoreCase = true)
                }
                if (existingStudio != null) {
                    studioIds.add(existingStudio.id)
                }
            }

            val assignedDate = StashDbApiService.parseDateToMillis(normalizedScene.date) ?: System.currentTimeMillis()
            val linkToSave = if (existingLink != null) {
                existingLink.copy(
                    aspectRatio = when {
                        isJav -> "JAV"
                        isNonJav && existingLink.aspectRatio.equals("JAV", ignoreCase = true) -> "16:9"
                        else -> existingLink.aspectRatio
                    },
                    magnet = cleaned.magnetHD.ifEmpty { existingLink.magnet },
                    magnet4K = cleaned.magnet4K.ifEmpty { existingLink.magnet4K },
                    urlHD = cleaned.urlHD.ifEmpty { existingLink.urlHD },
                    url4K = cleaned.url4K.ifEmpty { existingLink.url4K },
                    magnetVR = cleaned.magnetVR.ifEmpty { existingLink.magnetVR },
                    urlVR = cleaned.urlVR.ifEmpty { existingLink.urlVR }
                )
            } else {
                LinkEntity(
                    id = java.util.UUID.randomUUID().toString(),
                    stashDbId = normalizedScene.id,
                    title = normalizedScene.title,
                    coverImage = normalizedScene.coverUrl.orEmpty(),
                    aspectRatio = if (isJav) "JAV" else "16:9",
                    magnet = cleaned.magnetHD.ifEmpty { null },
                    magnet4K = cleaned.magnet4K.ifEmpty { null },
                    urlHD = cleaned.urlHD.ifEmpty { null },
                    url4K = cleaned.url4K.ifEmpty { null },
                    magnetVR = cleaned.magnetVR.ifEmpty { null },
                    urlVR = cleaned.urlVR.ifEmpty { null },
                    actorIds = actorIds.distinct(),
                    studioIds = studioIds.distinct(),
                    assignedDate = assignedDate
                )
            }
            repository.insertLink(linkToSave)
            scheduleAutoCloudSync()
        }
    }

    private fun scheduleOptimizeActorImage(actor: ActorEntity) {
        val clean = actor.imageUrl.trim().takeIf { it.isNotEmpty() } ?: return
        viewModelScope.launch(Dispatchers.IO) {
            com.example.util.ProfileImageOptimizer.ensureActorImageCached(
                context = getApplication(),
                rawUrl = clean,
                posX = actor.imagePositionX,
                posY = actor.imagePositionY,
                zoom = actor.imageZoom
            )
        }
    }

    private suspend fun cleanupUnusedActorFraming(oldActor: ActorEntity?) {
        if (oldActor == null) return
        val cleanOld = oldActor.imageUrl.trim().takeIf { it.isNotEmpty() } ?: return
        val stillUsed = runCatching {
            repository.allActors.first().any {
                com.example.data.util.ActorPhotoFraming.isSameFraming(it, oldActor)
            }
        }.getOrDefault(false)
        if (!stillUsed) {
            com.example.util.ProfileImageOptimizer.deleteCachedActorImage(
                context = getApplication(),
                rawUrl = cleanOld,
                posX = oldActor.imagePositionX,
                posY = oldActor.imagePositionY,
                zoom = oldActor.imageZoom
            )
        }
    }

    private fun scheduleWarmActorImages(actors: List<ActorEntity>) {
        if (actors.isEmpty()) return
        val framedActors = actors.asSequence()
            .filter {
                val u = it.imageUrl.trim()
                u.startsWith("http://", ignoreCase = true) || u.startsWith("https://", ignoreCase = true)
            }
            .distinctBy {
                com.example.data.util.ActorPhotoFraming.framingCacheSignature(
                    cleanUrl = it.imageUrl.trim(),
                    posX = it.imagePositionX,
                    posY = it.imagePositionY,
                    zoom = it.imageZoom
                )
            }
            .toList()
        if (framedActors.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val appCtx = getApplication<Application>()
            val activeKeys = actors.mapNotNull { actor ->
                com.example.util.ProfileImageOptimizer.actorFramingKey(
                    rawUrl = actor.imageUrl,
                    posX = actor.imagePositionX,
                    posY = actor.imagePositionY,
                    zoom = actor.imageZoom
                )
            }.toSet()
            com.example.util.ProfileImageOptimizer.pruneOrphanedActorCache(appCtx, activeKeys)
            for (actor in framedActors) {
                while (com.example.AppMemoryGuard.isMemoryConstrained.value) {
                    delay(1200L)
                }
                if (!com.example.util.ProfileImageOptimizer.hasCachedActorImage(
                        context = appCtx,
                        rawUrl = actor.imageUrl,
                        posX = actor.imagePositionX,
                        posY = actor.imagePositionY,
                        zoom = actor.imageZoom
                    )
                ) {
                    com.example.util.ProfileImageOptimizer.ensureActorImageCached(
                        context = appCtx,
                        rawUrl = actor.imageUrl,
                        posX = actor.imagePositionX,
                        posY = actor.imagePositionY,
                        zoom = actor.imageZoom
                    )
                    delay(40L)
                }
            }
        }
    }

    fun saveActor(actor: ActorEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            val previousActor = repository.allActors.first()
                .firstOrNull { it.id == actor.id }
            repository.insertActor(actor)
            if (previousActor != null && !com.example.data.util.ActorPhotoFraming.isSameFraming(previousActor, actor)) {
                cleanupUnusedActorFraming(previousActor)
            }
            scheduleOptimizeActorImage(actor)
            loadScenesForSavedActor(actor)
            scheduleAutoCloudSync()
        }
    }

    fun deleteActorWithCascade(actorId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val allKnownActors = repository.allActors.first()
                val targetActor = allKnownActors.firstOrNull { it.id == actorId }
                val remainingActors = allKnownActors.filterNot { it.id == actorId }
                val targetKeys = mutableSetOf(actorId.trim().lowercase())
                targetActor?.let {
                    targetKeys.add(it.id.trim().lowercase())
                    it.stashDbId?.trim()?.takeIf { sid -> sid.isNotEmpty() }?.let { sid ->
                        targetKeys.add(sid.lowercase())
                    }
                    targetKeys.add(it.name.trim().lowercase())
                    _rawSavedActorCatalogs.update { map -> map - it.name }
                    _savedActorCatalogs.update { map -> map - it.name }
                    val baselineKey = NotificationSyncEngine.actorBaselineKey(it)
                    repository.deleteBaselineByKey(baselineKey)
                    repository.deletePendingUpcomingBySourceKey(baselineKey)
                    if (!com.example.network.SexMexScraper.isSexMexActorId(it.stashDbId)) {
                        val nameKey = NotificationSyncEngine.actorBaselineKey(it.name)
                        repository.deleteBaselineByKey(nameKey)
                        repository.deletePendingUpcomingBySourceKey(nameKey)
                    }
                }

                savedCatalogHydratedSignal.await()
                val links = repository.allLinks.first()
                val currentSavedScenes = synchronized(savedCatalogStateLock) { _savedCatalogScenes.value }
                val savedByKey = currentSavedScenes.associateBy { it.id.trim().lowercase() }
                val deletedSceneKeys = mutableSetOf<String>()
                val linksToUpdate = mutableListOf<LinkEntity>()

                links.forEach { link ->
                    val linkSceneKey = (link.stashDbId?.trim()?.takeIf { it.isNotEmpty() } ?: link.id.trim()).lowercase()
                    val matchedSavedScene = savedByKey[linkSceneKey] ?: currentSavedScenes.firstOrNull {
                        com.example.data.util.SceneSavePolicy.doesLinkMatchCatalogScene(link, it)
                    }
                    val decision = com.example.data.util.SceneSavePolicy.evaluateActorCascadeForScene(
                        deletedActorKeysLower = targetKeys,
                        link = link,
                        savedScene = matchedSavedScene,
                        remainingSavedActors = remainingActors
                    )
                    if (decision.shouldDeleteScene) {
                        repository.deleteLinkById(link.id)
                        deletedSceneKeys.add(link.id.trim().lowercase())
                        link.stashDbId?.trim()?.takeIf { it.isNotEmpty() }?.let {
                            deletedSceneKeys.add(it.lowercase())
                        }
                        matchedSavedScene?.id?.trim()?.takeIf { it.isNotEmpty() }?.let {
                            deletedSceneKeys.add(it.lowercase())
                        }
                    } else if (decision.updatedLinkActorIds != link.actorIds) {
                        linksToUpdate.add(link.copy(actorIds = decision.updatedLinkActorIds))
                    }
                }
                if (linksToUpdate.isNotEmpty()) {
                    repository.insertLinks(linksToUpdate)
                }

                // Also evaluate Saved catalog scenes that may not have a corresponding Room LinkEntity
                val removedScenes = mutableListOf<StashScene>()
                var savedChanged = false
                updateSavedCatalogScenesLocked { current ->
                    val filtered = current.filterNot { saved ->
                        val sKey = saved.id.trim().lowercase()
                        val shouldDelete = if (sKey in deletedSceneKeys) {
                            true
                        } else {
                            val linkedRoom = links.firstOrNull {
                                com.example.data.util.SceneSavePolicy.doesLinkMatchCatalogScene(it, saved)
                            }
                            val decision = com.example.data.util.SceneSavePolicy.evaluateActorCascadeForScene(
                                deletedActorKeysLower = targetKeys,
                                link = linkedRoom,
                                savedScene = saved,
                                remainingSavedActors = remainingActors
                            )
                            decision.shouldDeleteScene
                        }
                        if (shouldDelete) {
                            removedScenes.add(saved)
                            deletedSceneKeys.add(sKey)
                        }
                        shouldDelete
                    }
                    savedChanged = filtered.size != current.size
                    filtered
                }
                if (removedScenes.isNotEmpty()) {
                    val appCtx = getApplication<Application>()
                    removedScenes.forEach { target ->
                        if (com.example.util.SexMexCoverCache.isSexMexScene(target)) {
                            com.example.util.SexMexCoverCache.evictCover(appCtx, target.id)
                        }
                        if (com.example.util.PornhubCoverCache.isPornhubScene(target)) {
                            com.example.util.PornhubCoverCache.evictCover(appCtx, target.id)
                        }
                    }
                }
                if (deletedSceneKeys.isNotEmpty()) {
                    removeBookmarks(deletedSceneKeys)
                    clearSessionSceneStreams(deletedSceneKeys)
                }
                if (savedChanged) {
                    awaitAndPersistLatestSavedCatalogScenes()
                }

                repository.deleteActorById(actorId)
                cleanupUnusedActorFraming(targetActor)
                if (targetActor != null && com.example.network.SexMexScraper.isSexMexActorId(targetActor.stashDbId)) {
                    NotificationSyncEngine.reconcileSexMexNotifications(getApplication(), repository)
                }
                scheduleAutoCloudSync()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                repository.deleteActorById(actorId)
            }
        }
    }

    fun saveStudio(studio: StudioEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.insertStudio(studio)
            syncStudioCircleBgToSettings(studio.name, studio.logoBgColor)
            reconcileUnreadSubStudioNotifications()
            loadScenesForSavedStudio(studio)
            scheduleAutoCloudSync()
        }
    }

    fun setStudioCircleBgColor(studioName: String, bgColorHex: String?) {
        val cleanName = studioName.trim()
        if (cleanName.isBlank()) return
        val normalizedHex = bgColorHex?.trim()?.takeIf { it.isNotEmpty() }
        viewModelScope.launch(Dispatchers.IO) {
            syncStudioCircleBgToSettings(cleanName, normalizedHex)
            val normKey = com.example.data.local.entity.normalizeStudioConfigKey(cleanName)
            val matchingStudios = repository.allStudios.first().filter {
                com.example.data.local.entity.normalizeStudioConfigKey(it.name) == normKey ||
                    it.name.trim().equals(cleanName, ignoreCase = true)
            }
            matchingStudios.forEach { saved ->
                if (saved.logoBgColor != normalizedHex) {
                    repository.insertStudio(saved.copy(logoBgColor = normalizedHex))
                }
            }
            scheduleAutoCloudSync()
        }
    }

    private suspend fun syncStudioCircleBgToSettings(studioName: String, bgColorHex: String?) {
        val studioKey = com.example.data.local.entity.normalizeStudioConfigKey(studioName)
        if (studioKey.isEmpty()) return
        val current = repository.getSettingsOnce() ?: settings.value
        val updatedMap = com.example.data.local.entity.parseStudioLogoConfigs(current.studioLogoConfigsJson).toMutableMap()
        val existing = updatedMap[studioKey] ?: com.example.data.local.entity.defaultStudioLogoConfigFor(studioKey)
        val next = existing.copy(circleBgColorHex = bgColorHex?.trim()?.takeIf { it.isNotEmpty() })
        if (next.isDefaultFor(studioKey)) {
            updatedMap.remove(studioKey)
        } else {
            updatedMap[studioKey] = next
        }
        val nextJson = com.example.data.local.entity.serializeStudioLogoConfigs(updatedMap)
        if (nextJson != current.studioLogoConfigsJson) {
            repository.updateSettings(current.copy(studioLogoConfigsJson = nextJson))
        }
    }

    fun deleteStudioWithCascade(studioId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val allKnownStudios = repository.allStudios.first()
                val targetStudio = allKnownStudios.firstOrNull { it.id == studioId }
                val targetKeys = mutableSetOf(studioId.trim().lowercase())
                targetStudio?.let {
                    targetKeys.add(it.id.trim().lowercase())
                    it.stashDbId?.trim()?.takeIf { sid -> sid.isNotEmpty() }?.let { sid ->
                        targetKeys.add(sid.lowercase())
                    }
                    targetKeys.add(it.name.trim().lowercase())
                    _rawSavedStudioCatalogs.update { map -> map - it.name }
                    _savedStudioCatalogs.update { map -> map - it.name }
                    val studioKey = NotificationSyncEngine.studioBaselineKey(it.name)
                    repository.deleteBaselineByKey(studioKey)
                    repository.deletePendingUpcomingBySourceKey(studioKey)
                }

                savedCatalogHydratedSignal.await()
                val links = repository.allLinks.first()
                val currentSavedScenes = synchronized(savedCatalogStateLock) { _savedCatalogScenes.value }
                val savedByKey = currentSavedScenes.associateBy { it.id.trim().lowercase() }
                val deletedSceneKeys = mutableSetOf<String>()

                links.forEach { link ->
                    val linkSceneKey = (link.stashDbId?.trim()?.takeIf { it.isNotEmpty() } ?: link.id.trim()).lowercase()
                    val matchedSaved = savedByKey[linkSceneKey] ?: currentSavedScenes.firstOrNull {
                        com.example.data.util.SceneSavePolicy.doesLinkMatchCatalogScene(link, it)
                    }
                    val linkStudioMatches = link.studioIds.any { it.trim().lowercase() in targetKeys }
                    val savedStudioMatches = matchedSaved != null &&
                        com.example.data.util.SceneSavePolicy.doesStudioMatchKeys(
                            studioId = matchedSaved.studioId,
                            studioName = matchedSaved.studioName,
                            targetKeysLower = targetKeys
                        )
                    if (linkStudioMatches || savedStudioMatches) {
                        repository.deleteLinkById(link.id)
                        deletedSceneKeys.add(link.id.trim().lowercase())
                        link.stashDbId?.trim()?.takeIf { it.isNotEmpty() }?.let { deletedSceneKeys.add(it.lowercase()) }
                        matchedSaved?.id?.trim()?.takeIf { it.isNotEmpty() }?.let { deletedSceneKeys.add(it.lowercase()) }
                    }
                }

                val removedScenes = mutableListOf<StashScene>()
                var savedChanged = false
                updateSavedCatalogScenesLocked { current ->
                    val filtered = current.filterNot { saved ->
                        val sKey = saved.id.trim().lowercase()
                        val shouldDelete = (sKey in deletedSceneKeys) ||
                            com.example.data.util.SceneSavePolicy.doesStudioMatchKeys(
                                studioId = saved.studioId,
                                studioName = saved.studioName,
                                targetKeysLower = targetKeys
                            )
                        if (shouldDelete) {
                            removedScenes.add(saved)
                            deletedSceneKeys.add(sKey)
                        }
                        shouldDelete
                    }
                    savedChanged = filtered.size != current.size
                    filtered
                }
                if (removedScenes.isNotEmpty()) {
                    val appCtx = getApplication<Application>()
                    removedScenes.forEach { target ->
                        if (com.example.util.SexMexCoverCache.isSexMexScene(target)) {
                            com.example.util.SexMexCoverCache.evictCover(appCtx, target.id)
                        }
                        if (com.example.util.PornhubCoverCache.isPornhubScene(target)) {
                            com.example.util.PornhubCoverCache.evictCover(appCtx, target.id)
                        }
                    }
                }
                if (deletedSceneKeys.isNotEmpty()) {
                    removeBookmarks(deletedSceneKeys)
                    clearSessionSceneStreams(deletedSceneKeys)
                }
                if (savedChanged) {
                    awaitAndPersistLatestSavedCatalogScenes()
                }

                repository.deleteStudioById(studioId)
                scheduleAutoCloudSync()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                repository.deleteStudioById(studioId)
            }
        }
    }

    private val settingsUpdateLock = Any()
    @Volatile
    private var latestSettingsWriteCandidate: SettingsEntity? = null
    private var pendingSettingsWriteCount: Int = 0
    private val settingsWriteGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    fun updateSettings(transform: (SettingsEntity) -> SettingsEntity) {
        val transition = synchronized(settingsUpdateLock) {
            val prev = latestSettingsWriteCandidate ?: settings.value
            val next = transform(prev)
            if (next == prev) return
            latestSettingsWriteCandidate = next
            pendingSettingsWriteCount++
            prev to next
        }
        commitSettingsUpdate(prev = transition.first, newSettings = transition.second)
    }

    fun updateSettings(newSettings: SettingsEntity) {
        val prev = synchronized(settingsUpdateLock) {
            val p = latestSettingsWriteCandidate ?: settings.value
            if (newSettings == p) return
            latestSettingsWriteCandidate = newSettings
            pendingSettingsWriteCount++
            p
        }
        commitSettingsUpdate(prev = prev, newSettings = newSettings)
    }

    private fun commitSettingsUpdate(prev: SettingsEntity, newSettings: SettingsEntity) {
        val writeGen = settingsWriteGeneration.incrementAndGet()
        if (prev.realDebridApiKey != newSettings.realDebridApiKey ||
            prev.torboxApiKey != newSettings.torboxApiKey ||
            prev.debridOrder != newSettings.debridOrder
        ) {
            com.example.network.debrid.DebridManager.clearAllCaches()
        }
        persistStartupSettingsSnapshot(newSettings)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (settingsWriteGeneration.get() == writeGen) {
                    repository.updateSettings(newSettings)
                }
            } finally {
                synchronized(settingsUpdateLock) {
                    pendingSettingsWriteCount = (pendingSettingsWriteCount - 1).coerceAtLeast(0)
                }
            }
        }
        scheduleAutoCloudSync()
        val reenabledCatalogs = (prev.disabledCatalogIds - newSettings.disabledCatalogIds.toSet()).toSet()
        if (reenabledCatalogs.isNotEmpty() && hasInitializedHomeCatalog.get()) {
            loadNewlyEnabledCatalogs(reenabledCatalogs, newSettings)
        }
        val studioFilterChanged = prev.enableStudioFilter != newSettings.enableStudioFilter ||
            prev.blockedStudioNames != newSettings.blockedStudioNames ||
            prev.blockedStudioIds != newSettings.blockedStudioIds
        val releaseFilterChanged = prev.hideUpcomingJavScenes != newSettings.hideUpcomingJavScenes
        val compilationFilterChanged = prev.hideStashCompilations != newSettings.hideStashCompilations
        if (prev.blockMalePerformers != newSettings.blockMalePerformers ||
            studioFilterChanged ||
            releaseFilterChanged ||
            compilationFilterChanged
        ) {
            refreshHomeCatalogFilter(newSettings)
            refreshHomeSearchFilter(newSettings)
            refreshActorScreenCaches(newSettings)
            refreshStudioScreenCaches(newSettings)
            if (studioFilterChanged && newSettings.enableStudioFilter) {
                pruneBlockedStudioScreensFromBackStack(newSettings)
            }
            lastCompletedHomeSearchSignature = ""
            if (prev.blockMalePerformers != newSettings.blockMalePerformers && !newSettings.blockMalePerformers) {
                val activeHomeQuery = _homeSearchExecutedQuery.value.trim()
                if (activeHomeQuery.isNotEmpty()) {
                    searchHomeStashDb(activeHomeQuery, forceRefresh = true)
                }
            }
        }
    }

    private var autoCloudSyncJob: Job? = null
    private val supabaseSyncMutex = Mutex()

    private fun supabasePrefs() =
        getApplication<Application>().getSharedPreferences("supabase_sync_prefs", Context.MODE_PRIVATE)

    private fun isDbEpochHydratedForUser(userId: String): Boolean {
        if (userId.isBlank()) return false
        val p = supabasePrefs()
        val hydratedUid = p.getString("sb_hydrated_user_id", "").orEmpty()
        val hydratedEpoch = p.getString("sb_hydrated_db_epoch", "").orEmpty()
        val currentEpoch = AppDatabase.getCurrentDbEpochId(getApplication())
        return hydratedUid == userId &&
            hydratedEpoch.isNotBlank() &&
            currentEpoch.isNotBlank() &&
            hydratedEpoch == currentEpoch
    }

    private fun markDbEpochHydratedForUser(
        editor: android.content.SharedPreferences.Editor,
        userId: String
    ): android.content.SharedPreferences.Editor {
        val currentEpoch = AppDatabase.getCurrentDbEpochId(getApplication())
        return editor
            .putString("sb_hydrated_user_id", userId)
            .putString("sb_hydrated_db_epoch", currentEpoch)
            .putBoolean("sb_sync_blocked", false)
    }

    private fun markLocalChangesPending(pending: Boolean) {
        try {
            supabasePrefs().edit().putBoolean("sb_has_pending_local_changes", pending).apply()
        } catch (_: Exception) {
        }
    }

    private suspend fun awaitAllLocalDataReady(): Boolean {
        val ready = withTimeoutOrNull(15_000L) {
            initialSeedReadySignal.await()
            savedCatalogHydratedSignal.await()
            historyHydratedSignal.await()
            onlyhavenCreatorsHydratedSignal.await()
            onlyhavenPostsHydratedSignal.await()
            pawchiveCreatorsHydratedSignal.await()
            pawchivePostsHydratedSignal.await()
            kanimeSavedHydratedSignal.await()
            manhwaSavedHydratedSignal.await()
            bookmarksHydratedSignal.await()
            uiPrefsHydratedSignal.await()
            true
        }
        return ready == true
    }

    private fun hydrateSupabaseSyncPrefsSynchronously(): Boolean {
        return try {
            val p = supabasePrefs()
            val projectUrl = p.getString("sb_project_url", com.example.network.SupabaseSyncService.DEFAULT_PROJECT_URL)
                ?.takeIf { it.isNotBlank() } ?: com.example.network.SupabaseSyncService.DEFAULT_PROJECT_URL
            val publishableKey = p.getString("sb_publishable_key", com.example.network.SupabaseSyncService.DEFAULT_PUBLISHABLE_KEY)
                ?.takeIf { it.isNotBlank() } ?: com.example.network.SupabaseSyncService.DEFAULT_PUBLISHABLE_KEY
            val accessToken = p.getString("sb_access_token", "").orEmpty()
            val refreshToken = p.getString("sb_refresh_token", "").orEmpty()
            val userId = p.getString("sb_user_id", "").orEmpty()
            val email = p.getString("sb_email", "").orEmpty()
            val username = p.getString("sb_username", "").orEmpty()
            val avatarUrl = p.getString("sb_avatar_url", "").orEmpty()
            val avatarPosX = p.getFloat("sb_avatar_pos_x", 50f).coerceIn(0f, 100f)
            val avatarPosY = p.getFloat("sb_avatar_pos_y", 50f).coerceIn(0f, 100f)
            val avatarZoom = p.getFloat("sb_avatar_zoom", 1.0f).coerceIn(1.0f, 3.0f)
            val backgroundUrl = p.getString("sb_background_url", "").orEmpty()
            val backgroundPosX = p.getFloat("sb_background_pos_x", 50f).coerceIn(0f, 100f)
            val backgroundPosY = p.getFloat("sb_background_pos_y", 50f).coerceIn(0f, 100f)
            val backgroundZoom = p.getFloat("sb_background_zoom", 1.0f).coerceIn(1.0f, 3.0f)
            val autoSync = p.getBoolean("sb_auto_sync", true)
            val lastSyncAt = p.getLong("sb_last_sync_at", 0L)
            val uploadedCompressed = p.getInt("sb_uploaded_compressed_bytes", 0)
            val cloudItemsCount = p.getInt("sb_cloud_items_count", 0)
            val syncBlocked = p.getBoolean("sb_sync_blocked", false)
            val awaitingConfirm = p.getBoolean("sb_awaiting_confirm", false)
            val pendingEmail = p.getString("sb_pending_email", "").orEmpty()
            val hasPendingPwd = p.getString("sb_pending_pwd", "").orEmpty().isNotBlank()

            val isAuth = (accessToken.isNotBlank() || refreshToken.isNotBlank()) && userId.isNotBlank()
            val isHydrated = isAuth && isDbEpochHydratedForUser(userId)
            val snapshots = VaultSnapshotStore.loadForUser(getApplication(), if (isAuth) userId else "")
            _supabaseSyncState.update {
                it.copy(
                    isAuthenticated = isAuth,
                    email = if (isAuth) email else "",
                    username = if (isAuth) username else "",
                    userId = if (isAuth) userId else "",
                    avatarUrl = if (isAuth) avatarUrl else "",
                    avatarPosX = if (isAuth) avatarPosX else 50f,
                    avatarPosY = if (isAuth) avatarPosY else 50f,
                    avatarZoom = if (isAuth) avatarZoom else 1.0f,
                    backgroundUrl = if (isAuth) backgroundUrl else "",
                    backgroundPosX = if (isAuth) backgroundPosX else 50f,
                    backgroundPosY = if (isAuth) backgroundPosY else 50f,
                    backgroundZoom = if (isAuth) backgroundZoom else 1.0f,
                    awaitingEmailConfirmation = !isAuth && awaitingConfirm,
                    pendingConfirmationEmail = if (!isAuth) pendingEmail else "",
                    hasPendingConfirmationPassword = !isAuth && awaitingConfirm && hasPendingPwd,
                    autoSyncEnabled = autoSync,
                    lastSyncAt = if (isAuth) lastSyncAt else 0L,
                    uploadedCompressedBytes = if (isAuth) uploadedCompressed else 0,
                    cloudItemsCount = if (isAuth) cloudItemsCount else 0,
                    isCloudHydrated = isHydrated,
                    isSyncBlockedByProtection = isAuth && (syncBlocked || !isHydrated),
                    availableSnapshots = snapshots,
                    projectUrl = projectUrl,
                    publishableKey = publishableKey
                )
            }
            isAuth
        } catch (_: Exception) {
            false
        }
    }

    private fun loadSupabaseSyncPrefs() {
        val isAuth = hydrateSupabaseSyncPrefsSynchronously()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val ready = awaitAllLocalDataReady()
                if (isAuth && ready) {
                    verifyCloudAndAutoRestoreIfNeeded(reason = "STARTUP")
                } else if (isAuth && !ready) {
                    _supabaseSyncState.update {
                        it.copy(
                            isCloudHydrated = false,
                            isSyncBlockedByProtection = true,
                            protectionBannerMessage = "Auto Sync paused while local vault finishes loading."
                        )
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun getValidSupabaseAccessToken(): String? {
        val p = supabasePrefs()
        val currentAccess = p.getString("sb_access_token", "").orEmpty()
        val currentRefresh = p.getString("sb_refresh_token", "").orEmpty()
        val expiresAt = p.getLong("sb_expires_at", 0L)
        val projectUrl = _supabaseSyncState.value.projectUrl
        val pubKey = _supabaseSyncState.value.publishableKey

        if (currentAccess.isBlank() && currentRefresh.isBlank()) return null
        val nowSec = System.currentTimeMillis() / 1000L
        val needsRefresh = currentAccess.isBlank() || (expiresAt in 1L..(nowSec + 90L))
        if (needsRefresh && currentRefresh.isNotBlank()) {
            val refreshed = com.example.network.SupabaseSyncService.refreshSession(
                projectUrl = projectUrl,
                apiKey = pubKey,
                refreshToken = currentRefresh
            )
            if (refreshed.isSuccess) {
                val s = refreshed.getOrThrow()
                saveSupabaseSessionToPrefs(s, preserveAvatarIfBlank = true)
                return s.accessToken
            }
        }
        return currentAccess.takeIf { it.isNotBlank() }
    }

    private fun saveSupabaseSessionToPrefs(
        session: com.example.network.SupabaseSession,
        preserveAvatarIfBlank: Boolean = false
    ) {
        val p = supabasePrefs()
        val nowSec = System.currentTimeMillis() / 1000L
        val exp = if (session.expiresAtEpochSec > 0L) session.expiresAtEpochSec else (nowSec + 3600L)
        val resolvedUserId = session.userId.ifBlank { p.getString("sb_user_id", "").orEmpty() }
        val resolvedEmail = session.email.ifBlank { p.getString("sb_email", "").orEmpty() }
        val resolvedRefresh = session.refreshToken.ifBlank { p.getString("sb_refresh_token", "").orEmpty() }
        p.edit()
            .putString("sb_access_token", session.accessToken)
            .putString("sb_refresh_token", resolvedRefresh)
            .putString("sb_user_id", resolvedUserId)
            .putString("sb_email", resolvedEmail)
            .apply {
                if (session.username.isNotBlank() || !preserveAvatarIfBlank) {
                    val resolvedUsername = session.username.ifBlank { p.getString("sb_username", "").orEmpty() }
                    putString("sb_username", resolvedUsername)
                }
                if (session.avatarUrl.isNotBlank() || !preserveAvatarIfBlank) {
                    putString("sb_avatar_url", session.avatarUrl)
                    putFloat("sb_avatar_pos_x", session.avatarPosX.coerceIn(0f, 100f))
                    putFloat("sb_avatar_pos_y", session.avatarPosY.coerceIn(0f, 100f))
                    putFloat("sb_avatar_zoom", session.avatarZoom.coerceIn(1.0f, 3.0f))
                }
                if (session.backgroundUrl.isNotBlank() || !preserveAvatarIfBlank) {
                    putString("sb_background_url", session.backgroundUrl)
                    putFloat("sb_background_pos_x", session.backgroundPosX.coerceIn(0f, 100f))
                    putFloat("sb_background_pos_y", session.backgroundPosY.coerceIn(0f, 100f))
                    putFloat("sb_background_zoom", session.backgroundZoom.coerceIn(1.0f, 3.0f))
                }
            }
            .putLong("sb_expires_at", exp)
            .putBoolean("sb_awaiting_confirm", false)
            .remove("sb_pending_pwd")
            .apply()
    }

    private suspend fun captureCurrentLocalDecodedData(): com.example.util.DecodedBackupData = withContext(Dispatchers.IO) {
        val links = repository.allLinks.first()
        val actors = repository.allActors.first()
        val studios = repository.allStudios.first()
        val bookmarks = bookmarkedIds.value
        val savedScenes = _savedCatalogScenes.value
        val watchedHistory = _historyScenes.value
        val savedCreators = _savedOnlyhavenCreators.value
        val savedPosts = _savedOnlyhavenPosts.value
        val savedPawchiveCreators = _savedPawchiveCreators.value
        val savedPawchivePosts = _savedPawchivePosts.value
        val savedKanimeItems = _savedKanimeItems.value
        val savedManhwaItems = _savedManhwaItems.value
        val currentSett = repository.settings.first() ?: settings.value
        com.example.util.DecodedBackupData(
            links = links,
            actors = actors,
            studios = studios,
            bookmarkedIds = bookmarks,
            savedCatalogScenes = savedScenes,
            historyScenes = watchedHistory,
            savedOnlyhavenCreators = savedCreators,
            savedOnlyhavenPosts = savedPosts,
            savedPawchiveCreators = savedPawchiveCreators,
            savedPawchivePosts = savedPawchivePosts,
            savedKanimeItems = savedKanimeItems,
            savedManhwaItems = savedManhwaItems,
            settings = currentSett,
            uiPrefs = captureCurrentUiPreferences()
        )
    }

    private suspend fun computeLocalRealUserItemsCount(): Int = withContext(Dispatchers.IO) {
        val links = repository.allLinks.first()
        val actors = repository.allActors.first()
        val studios = repository.allStudios.first()
        CloudSyncSafetyEngine.computeRealUserItemsCount(
            links = links,
            actors = actors,
            studios = studios,
            bookmarkedIds = bookmarkedIds.value,
            savedCatalogScenes = _savedCatalogScenes.value,
            historyScenes = _historyScenes.value,
            savedOnlyhavenCreators = _savedOnlyhavenCreators.value,
            savedOnlyhavenPosts = _savedOnlyhavenPosts.value,
            savedPawchiveCreators = _savedPawchiveCreators.value,
            savedPawchivePosts = _savedPawchivePosts.value,
            savedKanimeItems = _savedKanimeItems.value,
            customPornhubCataloguesCount = _customPornhubCatalogues.value.size,
            customXhamsterCataloguesCount = _customXhamsterCatalogues.value.size,
            savedManhwaItems = _savedManhwaItems.value
        )
    }

    private fun knownLocalSnapshotHashes(userId: String): Set<String> {
        return VaultSnapshotStore.loadForUser(getApplication(), userId)
            .mapNotNull { it.payloadHash.trim().takeIf(String::isNotEmpty) }
            .toSet()
    }

    private suspend fun saveLocalSafetySnapshot(
        reason: String,
        source: String = "LOCAL",
        encodedOverride: com.example.util.BackupEncodingResult? = null,
        createdAtMs: Long = System.currentTimeMillis()
    ) = withContext(Dispatchers.IO) {
        val encoded = encodedOverride ?: buildCompressedBackup()
        val uid = _supabaseSyncState.value.userId
        val updated = VaultSnapshotStore.saveSnapshot(
            context = getApplication(),
            userId = uid,
            reason = reason,
            source = source,
            payload = encoded.payload,
            payloadHash = encoded.payloadHash,
            compressedBytes = encoded.compressedBytes,
            itemsCount = encoded.totalItemsCount,
            linksCount = encoded.linksCount,
            actorsCount = encoded.actorsCount,
            studiosCount = encoded.studiosCount,
            savedScenesCount = encoded.savedScenesCount,
            historyCount = encoded.historyScenesCount,
            createdAtMs = createdAtMs
        )
        _supabaseSyncState.update { it.copy(availableSnapshots = updated) }
    }

    private suspend fun applyDecodedVaultData(
        merged: com.example.util.DecodedBackupData,
        replaceAll: Boolean
    ) = withContext(Dispatchers.IO) {
        isApplyingRemoteRestore = true
        try {
            // Execute all Room database mutations atomically in a single transaction
            repository.runInTransaction {
                if (replaceAll) {
                    repository.deleteAllLinks()
                    repository.deleteAllActors()
                    repository.deleteAllStudios()
                }
                if (merged.actors.isNotEmpty()) {
                    repository.insertActors(merged.actors)
                }
                if (merged.studios.isNotEmpty()) {
                    repository.insertStudios(merged.studios)
                }
                if (merged.links.isNotEmpty()) {
                    repository.insertLinks(merged.links)
                }
                merged.settings?.let { finalSett ->
                    val currentSett = repository.getSettingsOnce() ?: settings.value
                    val preservedSett = finalSett.copy(
                        id = 1,
                        isPasscodeEnabled = currentSett.isPasscodeEnabled,
                        passcodeHash = currentSett.passcodeHash,
                        realDebridApiKey = finalSett.realDebridApiKey.ifBlank { currentSett.realDebridApiKey },
                        torboxApiKey = finalSett.torboxApiKey.ifBlank { currentSett.torboxApiKey },
                        stashDbApiKey = finalSett.stashDbApiKey.ifBlank { currentSett.stashDbApiKey },
                        javstashApiKey = finalSett.javstashApiKey.ifBlank { currentSett.javstashApiKey },
                        geminiApiKey = finalSett.geminiApiKey.ifBlank { currentSett.geminiApiKey },
                        defaultKeysSeeded = true
                    )
                    repository.updateSettings(preservedSett)
                }
            }

            if (merged.actors.isNotEmpty()) {
                scheduleWarmActorImages(merged.actors)
            }

            // Persist all SharedPreferences-backed collections synchronously (commit) so crash/relaunch never loses restored data
            if (merged.bookmarkedIds.isNotEmpty() || replaceAll) {
                synchronized(bookmarksStateLock) {
                    bookmarkedIds.value = merged.bookmarkedIds
                }
                persistBookmarkedIdsSync(merged.bookmarkedIds)
            }
            if (merged.savedCatalogScenes.isNotEmpty() || replaceAll) {
                val sortedDistinct = merged.savedCatalogScenes.distinctBy { it.id.trim().lowercase() }
                attemptedSavedStashHydrationIds.clear()
                preHydrationDeletedSavedSceneKeys.clear()
                synchronized(savedCatalogStateLock) {
                    _savedCatalogScenes.value = sortedDistinct
                }
                persistSavedCatalogScenesSync(sortedDistinct)
                hydrateCompactSavedScenesIfNeeded()
            }
            if (merged.historyScenes.isNotEmpty() || replaceAll) {
                val distinctHistory = merged.historyScenes
                    .distinctBy { it.id.lowercase() }
                    .take(MAX_WATCH_HISTORY_SCENES)
                _historyScenes.value = distinctHistory
                persistHistoryScenesSync(distinctHistory)
            }
            if (merged.savedOnlyhavenCreators.isNotEmpty() || replaceAll) {
                val cleanOnlyhavenCreators = merged.savedOnlyhavenCreators
                    .filterNot { com.example.network.PawchiveScraper.isPawchiveCreator(it) }
                    .distinctBy { "${it.service.lowercase()}_${it.id.lowercase()}" }
                preHydrationRemovedOnlyhavenCreatorKeys.clear()
                synchronized(onlyhavenCreatorsLock) {
                    _savedOnlyhavenCreators.value = cleanOnlyhavenCreators
                    _savedCreatorKeys.value = cleanOnlyhavenCreators.map { "${it.service}_${it.id}" }.toSet()
                }
                persistSavedOnlyhavenCreatorsSync(cleanOnlyhavenCreators)
            }
            if (merged.savedOnlyhavenPosts.isNotEmpty() || replaceAll) {
                val cleanOnlyhavenPosts = merged.savedOnlyhavenPosts
                    .filterNot { com.example.network.PawchiveScraper.isPawchiveSavedPost(it) }
                    .distinctBy { post ->
                        val s = post.creatorService.lowercase()
                        val pid = post.mediaItem.postId.ifEmpty { post.mediaItem.id }.lowercase()
                        if (s.isNotEmpty()) "${s}_$pid" else pid.ifEmpty { post.id.lowercase() }
                    }
                preHydrationRemovedOnlyhavenPostKeys.clear()
                synchronized(onlyhavenPostsLock) {
                    _savedOnlyhavenPosts.value = cleanOnlyhavenPosts
                    _savedPostKeys.value = buildSavedPostKeys(cleanOnlyhavenPosts)
                }
                persistSavedOnlyhavenPostsSync(cleanOnlyhavenPosts)
            }
            val combinedPawchiveCreators = (merged.savedPawchiveCreators +
                merged.savedOnlyhavenCreators.filter { com.example.network.PawchiveScraper.isPawchiveCreator(it) })
                .distinctBy { "${it.service.lowercase()}_${it.id.lowercase()}" }
            if (combinedPawchiveCreators.isNotEmpty() || replaceAll) {
                preHydrationRemovedPawchiveCreatorKeys.clear()
                synchronized(pawchiveCreatorsLock) {
                    _savedPawchiveCreators.value = combinedPawchiveCreators
                    _savedPawchiveCreatorKeys.value = combinedPawchiveCreators.map { "${it.service}_${it.id}" }.toSet()
                }
                persistSavedPawchiveCreatorsSync(combinedPawchiveCreators)
            }
            val combinedPawchivePosts = (merged.savedPawchivePosts +
                merged.savedOnlyhavenPosts.filter { com.example.network.PawchiveScraper.isPawchiveSavedPost(it) })
                .distinctBy { post ->
                    val s = post.creatorService.lowercase()
                    val pid = post.mediaItem.postId.ifEmpty { post.mediaItem.id }.lowercase()
                    if (s.isNotEmpty()) "${s}_$pid" else pid.ifEmpty { post.id.lowercase() }
                }
            if (combinedPawchivePosts.isNotEmpty() || replaceAll) {
                preHydrationRemovedPawchivePostKeys.clear()
                synchronized(pawchivePostsLock) {
                    _savedPawchivePosts.value = combinedPawchivePosts
                    _savedPawchivePostKeys.value = buildSavedPostKeys(combinedPawchivePosts)
                }
                persistSavedPawchivePostsSync(combinedPawchivePosts)
            }
            if (merged.savedKanimeItems.isNotEmpty() || replaceAll) {
                val distinctKanime = merged.savedKanimeItems
                    .distinctBy { com.example.network.kstreamScraper.normalizeSeriesKey(it.id, it.title, it.episodeUrl) }
                preHydrationRemovedKanimeSavedKeys.clear()
                synchronized(kanimeSavedLock) {
                    _savedKanimeItems.value = distinctKanime
                    _savedKanimeKeys.value = distinctKanime.map {
                        com.example.network.kstreamScraper.normalizeSeriesKey(it.id, it.title, it.episodeUrl)
                    }.toSet()
                }
                persistKanimeSavedItemsSync(distinctKanime)
            }
            if (merged.savedManhwaItems.isNotEmpty() || replaceAll) {
                val distinctManhwa = merged.savedManhwaItems
                    .distinctBy { com.example.network.ManhwaReadScraper.normalizeSeriesKey(it.id, it.title, it.seriesUrl) }
                preHydrationRemovedManhwaSavedKeys.clear()
                synchronized(manhwaSavedLock) {
                    _savedManhwaItems.value = distinctManhwa
                    _savedManhwaKeys.value = distinctManhwa.map {
                        com.example.network.ManhwaReadScraper.normalizeSeriesKey(it.id, it.title, it.seriesUrl)
                    }.toSet()
                }
                persistManhwaSavedItemsSync(distinctManhwa)
            }
            merged.uiPrefs?.let { restoredUi ->
                applyRestoredUiPreferences(restoredUi, replaceAll = replaceAll, commitSynchronously = true)
            }
            if (merged.totalItemCount > 0) {
                getApplication<Application>()
                    .getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean("sample_dataset_seeded_once", true)
                    .commit()
            }
        } finally {
            isApplyingRemoteRestore = false
        }
    }

    private suspend fun smartMergeRemoteBackupIntoLocal(
        remoteData: com.example.util.DecodedBackupData,
        preferCloudSettingsWhenLocalUnchanged: Boolean,
        stripUntouchedSampleDataWhenRemoteHasRealData: Boolean = false
    ): com.example.data.util.MergedVaultResult = withContext(Dispatchers.IO) {
        val localData = captureCurrentLocalDecodedData()
        val mergeResult = CloudSyncSafetyEngine.smartMergeBackup(
            local = localData,
            remote = remoteData,
            preferCloudSettingsWhenLocalUnchanged = preferCloudSettingsWhenLocalUnchanged,
            maxHistoryCount = MAX_WATCH_HISTORY_SCENES,
            stripUntouchedSampleDataWhenRemoteHasRealData = stripUntouchedSampleDataWhenRemoteHasRealData
        )
        // When untouched sample rows are stripped during a fresh-install restore, atomically replace DB tables with the merged vault
        applyDecodedVaultData(
            merged = mergeResult.mergedData,
            replaceAll = stripUntouchedSampleDataWhenRemoteHasRealData
        )
        mergeResult
    }

    private suspend fun verifyCloudAndAutoRestoreIfNeeded(reason: String) {
        val localReady = awaitAllLocalDataReady()
        if (!localReady) {
            supabasePrefs().edit().putBoolean("sb_sync_blocked", true).commit()
            _supabaseSyncState.update {
                it.copy(
                    isCloudHydrated = false,
                    isSyncBlockedByProtection = true,
                    protectionBannerMessage = "Auto Sync paused: local storage did not finish loading in time."
                )
            }
            return
        }

        var shouldTriggerPendingUploadAfterUnlock = false
        supabaseSyncMutex.withLock {
            val state = _supabaseSyncState.value
            if (!state.isAuthenticated || state.userId.isBlank()) return@withLock

            var activeToken = getValidSupabaseAccessToken()
            if (activeToken.isNullOrBlank()) {
                _supabaseSyncState.update {
                    it.copy(
                        isCloudHydrated = false,
                        isSyncBlockedByProtection = true,
                        protectionBannerMessage = "Auto Sync paused: session needs refresh before syncing."
                    )
                }
                return@withLock
            }

            var activeUserId = state.userId
            var probeRes = com.example.network.SupabaseSyncService.probeCloudVaultMeta(
                projectUrl = state.projectUrl,
                apiKey = state.publishableKey,
                accessToken = activeToken,
                userId = activeUserId
            )
            if (probeRes is com.example.network.CloudVaultProbeResult.AuthExpired) {
                val refreshTok = supabasePrefs().getString("sb_refresh_token", "").orEmpty()
                if (refreshTok.isNotBlank()) {
                    val refreshed = com.example.network.SupabaseSyncService.refreshSession(
                        projectUrl = state.projectUrl,
                        apiKey = state.publishableKey,
                        refreshToken = refreshTok
                    )
                    if (refreshed.isSuccess) {
                        val newSession = refreshed.getOrThrow()
                        saveSupabaseSessionToPrefs(newSession, preserveAvatarIfBlank = true)
                        activeToken = newSession.accessToken
                        activeUserId = newSession.userId.ifBlank { activeUserId }
                        probeRes = com.example.network.SupabaseSyncService.probeCloudVaultMeta(
                            projectUrl = state.projectUrl,
                            apiKey = state.publishableKey,
                            accessToken = activeToken,
                            userId = activeUserId
                        )
                    }
                }
            }

            val profileRes = com.example.network.SupabaseSyncService.fetchUserProfile(
                projectUrl = state.projectUrl,
                apiKey = state.publishableKey,
                accessToken = activeToken
            )
            if (profileRes.isSuccess) {
                val cloudProfile = profileRes.getOrNull() ?: com.example.network.SupabaseUserProfile()
                val resolvedUsername = cloudProfile.username.ifBlank { _supabaseSyncState.value.username }
                val resolvedAvatarUrl = cloudProfile.avatarUrl.ifBlank { _supabaseSyncState.value.avatarUrl }
                val resolvedBgUrl = cloudProfile.backgroundUrl.ifBlank { _supabaseSyncState.value.backgroundUrl }
                supabasePrefs().edit()
                    .putString("sb_username", resolvedUsername)
                    .putString("sb_avatar_url", resolvedAvatarUrl)
                    .putFloat("sb_avatar_pos_x", cloudProfile.avatarPosX)
                    .putFloat("sb_avatar_pos_y", cloudProfile.avatarPosY)
                    .putFloat("sb_avatar_zoom", cloudProfile.avatarZoom)
                    .putString("sb_background_url", resolvedBgUrl)
                    .putFloat("sb_background_pos_x", cloudProfile.backgroundPosX)
                    .putFloat("sb_background_pos_y", cloudProfile.backgroundPosY)
                    .putFloat("sb_background_zoom", cloudProfile.backgroundZoom)
                    .apply()
                _supabaseSyncState.update {
                    it.copy(
                        username = resolvedUsername,
                        avatarUrl = resolvedAvatarUrl,
                        avatarPosX = cloudProfile.avatarPosX,
                        avatarPosY = cloudProfile.avatarPosY,
                        avatarZoom = cloudProfile.avatarZoom,
                        backgroundUrl = resolvedBgUrl,
                        backgroundPosX = cloudProfile.backgroundPosX,
                        backgroundPosY = cloudProfile.backgroundPosY,
                        backgroundZoom = cloudProfile.backgroundZoom
                    )
                }
            }

            // Refresh rolling cloud snapshots list (user_vault_history table first, legacy metadata fallback)
            val knownHashes = knownLocalSnapshotHashes(activeUserId)
            val cloudSnapshotsRes = com.example.network.SupabaseSyncService.fetchCloudSnapshots(
                projectUrl = state.projectUrl,
                apiKey = state.publishableKey,
                accessToken = activeToken,
                userId = activeUserId,
                knownLocalHashes = knownHashes
            )
            if (cloudSnapshotsRes.isSuccess) {
                val mergedSnapshots = VaultSnapshotStore.mergeRemoteSnapshots(
                    context = getApplication(),
                    userId = activeUserId,
                    remoteSnapshots = cloudSnapshotsRes.getOrDefault(emptyList())
                )
                _supabaseSyncState.update { it.copy(availableSnapshots = mergedSnapshots) }
            }

            // Strict probe evaluation: NEVER unlock Auto Sync on transient errors or expired auth!
            when (val probe = probeRes) {
                is com.example.network.CloudVaultProbeResult.AuthExpired -> {
                    supabasePrefs().edit().putBoolean("sb_sync_blocked", true).commit()
                    _supabaseSyncState.update {
                        it.copy(
                            isCloudHydrated = false,
                            isSyncBlockedByProtection = true,
                            protectionBannerMessage = "Auto Sync paused: ${probe.message}",
                            statusMessage = if (reason == "STARTUP") it.statusMessage else probe.message,
                            isError = reason != "STARTUP"
                        )
                    }
                    return@withLock
                }

                is com.example.network.CloudVaultProbeResult.TransientError -> {
                    supabasePrefs().edit().putBoolean("sb_sync_blocked", true).commit()
                    _supabaseSyncState.update {
                        it.copy(
                            isCloudHydrated = false,
                            isSyncBlockedByProtection = true,
                            protectionBannerMessage = "Auto Sync paused: could not verify cloud backup (${probe.message}).",
                            statusMessage = if (reason == "STARTUP") it.statusMessage else "Auto Sync paused to protect your cloud data: ${probe.message}",
                            isError = reason != "STARTUP"
                        )
                    }
                    return@withLock
                }

                is com.example.network.CloudVaultProbeResult.ConfirmedEmpty -> {
                    val prevKnownCloudItems = supabasePrefs().getInt("sb_cloud_items_count", 0)
                    val sameHydratedEpoch = isDbEpochHydratedForUser(activeUserId)
                    if (sameHydratedEpoch && prevKnownCloudItems > 0) {
                        supabasePrefs().edit().putBoolean("sb_sync_blocked", true).commit()
                        _supabaseSyncState.update {
                            it.copy(
                                isCloudHydrated = false,
                                isSyncBlockedByProtection = true,
                                protectionBannerMessage = "Cloud backup appears empty though $prevKnownCloudItems items were previously synced. Auto Sync is paused to protect your data.",
                                statusMessage = if (reason == "STARTUP") it.statusMessage else "Cloud backup appears empty; Auto Sync paused for safety.",
                                isError = reason != "STARTUP"
                            )
                        }
                        return@withLock
                    }

                    // Account genuinely has no backup uploaded yet -> safe to unlock Auto Sync for this DB epoch
                    markDbEpochHydratedForUser(supabasePrefs().edit(), activeUserId)
                        .putInt("sb_cloud_items_count", 0)
                        .remove("sb_uploaded_compressed_bytes")
                        .remove("sb_last_hash")
                        .remove("sb_last_sync_at")
                        .commit()
                    _supabaseSyncState.update {
                        it.copy(
                            uploadedCompressedBytes = 0,
                            cloudItemsCount = 0,
                            lastSyncAt = 0L,
                            isCloudHydrated = true,
                            isSyncBlockedByProtection = false,
                            protectionBannerMessage = null
                        )
                    }
                    val hasPending = supabasePrefs().getBoolean("sb_has_pending_local_changes", false)
                    if (hasPending && computeLocalRealUserItemsCount() > 0 && _supabaseSyncState.value.autoSyncEnabled) {
                        shouldTriggerPendingUploadAfterUnlock = true
                    }
                    return@withLock
                }

                is com.example.network.CloudVaultProbeResult.Found -> {
                    val meta = probe.meta
                    val syncedAt = if (meta.updatedAtEpochMs > 0L) meta.updatedAtEpochMs else _supabaseSyncState.value.lastSyncAt
                    supabasePrefs().edit()
                        .putInt("sb_uploaded_compressed_bytes", meta.compressedBytes)
                        .putInt("sb_cloud_items_count", meta.itemsCount)
                        .apply { if (syncedAt > 0L) putLong("sb_last_sync_at", syncedAt) }
                        .apply()
                    _supabaseSyncState.update {
                        it.copy(
                            uploadedCompressedBytes = meta.compressedBytes,
                            cloudItemsCount = meta.itemsCount,
                            lastSyncAt = syncedAt
                        )
                    }

                    val localEncoded = buildCompressedBackup()
                    val localRealItems = computeLocalRealUserItemsCount()
                    val isEpochHydrated = isDbEpochHydratedForUser(activeUserId)
                    val prevKnownHash = supabasePrefs().getString("sb_last_hash", "").orEmpty()

                    if (meta.payloadHash.isNotBlank() && meta.payloadHash == localEncoded.payloadHash) {
                        // Device matches cloud bit-for-bit -> unlock immediately
                        markDbEpochHydratedForUser(supabasePrefs().edit(), activeUserId)
                            .putString("sb_last_hash", meta.payloadHash)
                            .putBoolean("sb_has_pending_local_changes", false)
                            .commit()
                        _supabaseSyncState.update {
                            it.copy(
                                isCloudHydrated = true,
                                isSyncBlockedByProtection = false,
                                protectionBannerMessage = null
                            )
                        }
                        cleanupLegacyUserMetadataIfNeeded(state.projectUrl, state.publishableKey, activeToken, activeUserId)
                        return@withLock
                    }

                    val shouldAutoRestoreAndMerge = !isEpochHydrated ||
                        reason == "SIGN_IN" ||
                        reason == "SIGN_UP" ||
                        reason == "RETRY" ||
                        (prevKnownHash.isNotBlank() && meta.payloadHash.isNotBlank() && meta.payloadHash != prevKnownHash) ||
                        localRealItems == 0

                    if (!shouldAutoRestoreAndMerge) {
                        markDbEpochHydratedForUser(supabasePrefs().edit(), activeUserId).commit()
                        _supabaseSyncState.update {
                            it.copy(
                                isCloudHydrated = true,
                                isSyncBlockedByProtection = false,
                                protectionBannerMessage = null
                            )
                        }
                        if (supabasePrefs().getBoolean("sb_has_pending_local_changes", false) &&
                            _supabaseSyncState.value.autoSyncEnabled
                        ) {
                            shouldTriggerPendingUploadAfterUnlock = true
                        }
                        return@withLock
                    }

                    // Automatically restore & smart-merge cloud backup BEFORE allowing any Auto Sync upload!
                    _supabaseSyncState.update {
                        it.copy(
                            isRestoring = true,
                            statusMessage = "Restoring & merging your cloud backup...",
                            isError = false
                        )
                    }

                    if (localRealItems > 0) {
                        saveLocalSafetySnapshot(
                            reason = VaultSnapshotReason.BEFORE_RESTORE,
                            source = "LOCAL",
                            encodedOverride = localEncoded
                        )
                    }

                    val downloadRes = com.example.network.SupabaseSyncService.downloadVaultBackup(
                        projectUrl = state.projectUrl,
                        apiKey = state.publishableKey,
                        accessToken = activeToken,
                        userId = activeUserId,
                        knownLocalHashes = knownHashes
                    )

                    if (downloadRes.isFailure) {
                        val dlErr = downloadRes.exceptionOrNull()?.message ?: "Download failed"
                        supabasePrefs().edit().putBoolean("sb_sync_blocked", true).commit()
                        _supabaseSyncState.update {
                            it.copy(
                                isRestoring = false,
                                isCloudHydrated = false,
                                isSyncBlockedByProtection = true,
                                protectionBannerMessage = "Auto Sync paused until cloud restore succeeds.",
                                statusMessage = "Could not auto-restore cloud backup: $dlErr",
                                isError = true
                            )
                        }
                        return@withLock
                    }

                    val downloaded = downloadRes.getOrThrow()
                    val decodedRes = com.example.util.CloudBackupCodec.decode(downloaded.payload)
                    if (decodedRes.isFailure) {
                        supabasePrefs().edit().putBoolean("sb_sync_blocked", true).commit()
                        _supabaseSyncState.update {
                            it.copy(
                                isRestoring = false,
                                isCloudHydrated = false,
                                isSyncBlockedByProtection = true,
                                protectionBannerMessage = "Auto Sync paused: cloud backup format check failed.",
                                statusMessage = decodedRes.exceptionOrNull()?.message ?: "Invalid cloud backup format",
                                isError = true
                            )
                        }
                        return@withLock
                    }

                    val decodedCloud = decodedRes.getOrThrow()
                    if (downloaded.remoteSnapshots.isNotEmpty()) {
                        VaultSnapshotStore.mergeRemoteSnapshots(
                            context = getApplication(),
                            userId = activeUserId,
                            remoteSnapshots = downloaded.remoteSnapshots
                        )
                    }
                    VaultSnapshotStore.saveSnapshot(
                        context = getApplication(),
                        userId = activeUserId,
                        reason = VaultSnapshotReason.CLOUD_PREVIOUS,
                        source = "CLOUD",
                        payload = downloaded.payload,
                        payloadHash = downloaded.payloadHash,
                        compressedBytes = downloaded.compressedBytes,
                        itemsCount = decodedCloud.totalItemCount,
                        linksCount = decodedCloud.links.size,
                        actorsCount = decodedCloud.actors.size,
                        studiosCount = decodedCloud.studios.size,
                        savedScenesCount = decodedCloud.savedCatalogScenes.size,
                        historyCount = decodedCloud.historyScenes.size,
                        createdAtMs = downloaded.updatedAtEpochMs.takeIf { it > 0L } ?: System.currentTimeMillis()
                    )

                    val mergeRes = smartMergeRemoteBackupIntoLocal(
                        remoteData = decodedCloud,
                        preferCloudSettingsWhenLocalUnchanged = (localRealItems == 0),
                        stripUntouchedSampleDataWhenRemoteHasRealData = (localRealItems == 0)
                    )

                    // Unlock sync for this user & DB epoch now that cloud data is atomically persisted on disk
                    val now = System.currentTimeMillis()
                    var finalCloudHash = downloaded.payloadHash
                    var finalCloudBytes = downloaded.compressedBytes
                    var finalCloudCount = decodedCloud.totalItemCount.coerceAtLeast(meta.itemsCount)

                    // ONLY push unified merged backup if local device genuinely had unique real user items before sign-in
                    if (localRealItems > 0 && mergeRes.preservedLocalCount > 0) {
                        val mergedEncoded = buildCompressedBackup()
                        val mergedRealItems = computeLocalRealUserItemsCount()
                        if (mergedRealItems > 0 &&
                            mergedEncoded.payloadHash != downloaded.payloadHash &&
                            mergedEncoded.totalItemsCount >= finalCloudCount
                        ) {
                            val pushRes = com.example.network.SupabaseSyncService.uploadVaultBackup(
                                projectUrl = state.projectUrl,
                                apiKey = state.publishableKey,
                                accessToken = activeToken,
                                userId = activeUserId,
                                encoded = mergedEncoded,
                                forceUpload = false,
                                savePreviousSnapshot = true,
                                expectedPreviousHash = downloaded.payloadHash,
                                realUserItemsCount = mergedRealItems
                            )
                            if (pushRes.isSuccess) {
                                val upMeta = pushRes.getOrThrow()
                                finalCloudHash = upMeta.payloadHash
                                finalCloudBytes = upMeta.compressedBytes
                                finalCloudCount = upMeta.itemsCount
                            }
                        }
                    }

                    val updatedSnaps = VaultSnapshotStore.loadForUser(getApplication(), activeUserId)
                    markDbEpochHydratedForUser(supabasePrefs().edit(), activeUserId)
                        .putLong("sb_last_sync_at", now)
                        .putInt("sb_uploaded_compressed_bytes", finalCloudBytes)
                        .putInt("sb_cloud_items_count", finalCloudCount)
                        .putString("sb_last_hash", finalCloudHash)
                        .putBoolean("sb_has_pending_local_changes", false)
                        .commit()

                    _supabaseSyncState.update {
                        it.copy(
                            isRestoring = false,
                            lastSyncAt = now,
                            uploadedCompressedBytes = finalCloudBytes,
                            cloudItemsCount = finalCloudCount,
                            isCloudHydrated = true,
                            isSyncBlockedByProtection = false,
                            protectionBannerMessage = null,
                            pendingConflictPrompt = null,
                            availableSnapshots = updatedSnaps,
                            statusMessage = null,
                            isError = false
                        )
                    }

                    cleanupLegacyUserMetadataIfNeeded(state.projectUrl, state.publishableKey, activeToken, activeUserId)
                }
            }
        }

        if (shouldTriggerPendingUploadAfterUnlock) {
            scheduleAutoCloudSync(immediate = true)
        }
    }

    private suspend fun cleanupLegacyUserMetadataIfNeeded(
        projectUrl: String,
        apiKey: String,
        accessToken: String,
        userId: String
    ) {
        try {
            val cleanedRes = com.example.network.SupabaseSyncService.migrateAndCleanLegacyUserMetadataIfNeeded(
                projectUrl = projectUrl,
                apiKey = apiKey,
                accessToken = accessToken,
                userId = userId
            )
            if (cleanedRes.getOrNull() == true) {
                // Refresh JWT immediately so future Authorization headers drop any legacy bloated claims
                val refreshTok = supabasePrefs().getString("sb_refresh_token", "").orEmpty()
                if (refreshTok.isNotBlank()) {
                    val refreshed = com.example.network.SupabaseSyncService.refreshSession(
                        projectUrl = projectUrl,
                        apiKey = apiKey,
                        refreshToken = refreshTok
                    )
                    if (refreshed.isSuccess) {
                        saveSupabaseSessionToPrefs(refreshed.getOrThrow(), preserveAvatarIfBlank = true)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private suspend fun buildCompressedBackup(): com.example.util.BackupEncodingResult = withContext(Dispatchers.IO) {
        val links = repository.allLinks.first()
        val actors = repository.allActors.first()
        val studios = repository.allStudios.first()
        val bookmarks = bookmarkedIds.value
        val savedScenes = _savedCatalogScenes.value
        val watchedHistory = _historyScenes.value
        val savedCreators = _savedOnlyhavenCreators.value
        val savedPosts = _savedOnlyhavenPosts.value
        val savedPawchiveCreators = _savedPawchiveCreators.value
        val savedPawchivePosts = _savedPawchivePosts.value
        val savedKanimeItems = _savedKanimeItems.value
        val savedManhwaItems = _savedManhwaItems.value
        val currentSett = repository.settings.first() ?: settings.value

        com.example.util.CloudBackupCodec.encode(
            links = links,
            actors = actors,
            studios = studios,
            bookmarkedIds = bookmarks,
            savedCatalogScenes = savedScenes,
            settings = currentSett,
            compress = true,
            historyScenes = watchedHistory,
            savedOnlyhavenCreators = savedCreators,
            savedOnlyhavenPosts = savedPosts,
            savedPawchiveCreators = savedPawchiveCreators,
            savedPawchivePosts = savedPawchivePosts,
            savedKanimeItems = savedKanimeItems,
            uiPrefs = captureCurrentUiPreferences(),
            savedManhwaItems = savedManhwaItems
        )
    }

    fun refreshBackupSizeEstimate() {}

    private fun scheduleAutoCloudSync(immediate: Boolean = false) {
        if (isApplyingRemoteRestore) return
        val sbState = _supabaseSyncState.value
        if (sbState.isAuthenticated) {
            markLocalChangesPending(true)
        }
        val shouldSyncSb = sbState.isAuthenticated &&
            sbState.autoSyncEnabled &&
            sbState.isCloudHydrated &&
            !sbState.isSyncBlockedByProtection
        if (!shouldSyncSb) return

        autoCloudSyncJob?.cancel()
        autoCloudSyncJob = viewModelScope.launch(Dispatchers.IO) {
            delay(if (immediate) 250L else 2000L)
            if (isApplyingRemoteRestore) return@launch
            val latestSb = _supabaseSyncState.value
            if (latestSb.isAuthenticated &&
                latestSb.autoSyncEnabled &&
                latestSb.isCloudHydrated &&
                !latestSb.isSyncBlockedByProtection &&
                !latestSb.isRestoring &&
                !latestSb.isDeletingAccount
            ) {
                backupToSupabaseInternal(
                    silentOnSuccess = true,
                    forceUpload = false,
                    allowDestructiveOverwrite = false
                )
            }
        }
    }

    // =========================================================================
    // SUPABASE AUTHENTICATION (Email & Password + Email Confirmation) & SYNC
    // =========================================================================

    fun supabaseSignUp(rawUsername: String, rawEmail: String, rawPassword: String) {
        val cleanUsername = com.example.network.SupabaseSyncService.sanitizeUsername(rawUsername)
        val email = rawEmail.trim()
        val password = rawPassword
        if (cleanUsername == null) {
            _supabaseSyncState.update {
                it.copy(
                    statusMessage = "Username must be 3-24 characters (letters, numbers, '.', '_', '-').",
                    isError = true
                )
            }
            return
        }
        if (email.isBlank() || !email.contains("@")) {
            _supabaseSyncState.update {
                it.copy(statusMessage = "Please enter a valid email address.", isError = true)
            }
            return
        }
        if (password.length < 6) {
            _supabaseSyncState.update {
                it.copy(statusMessage = "Password must be at least 6 characters.", isError = true)
            }
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            val state = _supabaseSyncState.value
            _supabaseSyncState.update {
                it.copy(
                    isLoadingAuth = true,
                    statusMessage = "Creating account & sending confirmation email...",
                    isError = false
                )
            }
            val result = com.example.network.SupabaseSyncService.signUpWithEmail(
                projectUrl = state.projectUrl,
                apiKey = state.publishableKey,
                email = email,
                password = password,
                username = cleanUsername
            )
            if (result.isSuccess) {
                when (val authRes = result.getOrThrow()) {
                    is com.example.network.SupabaseAuthResult.ConfirmationRequired -> {
                        supabasePrefs().edit()
                            .putBoolean("sb_awaiting_confirm", true)
                            .putString("sb_pending_email", authRes.email.ifBlank { email })
                            .putString("sb_pending_pwd", password)
                            .apply()
                        _supabaseSyncState.update {
                            it.copy(
                                isLoadingAuth = false,
                                isAuthenticated = false,
                                awaitingEmailConfirmation = true,
                                pendingConfirmationEmail = authRes.email.ifBlank { email },
                                hasPendingConfirmationPassword = password.isNotBlank(),
                                statusMessage = null,
                                isError = false
                            )
                        }
                    }
                    is com.example.network.SupabaseAuthResult.Authenticated -> {
                        val session = authRes.session
                        autoCloudSyncJob?.cancel()
                        saveSupabaseSessionToPrefs(session)
                        // Keep uploads HARD-LOCKED until cloud verification confirms whether this account is empty
                        supabasePrefs().edit()
                            .remove("sb_hydrated_user_id")
                            .remove("sb_hydrated_db_epoch")
                            .putBoolean("sb_sync_blocked", true)
                            .commit()
                        _supabaseSyncState.update {
                            it.copy(
                                isLoadingAuth = false,
                                isAuthenticated = true,
                                email = session.email,
                                username = session.username.ifBlank { cleanUsername },
                                userId = session.userId,
                                avatarUrl = session.avatarUrl,
                                avatarPosX = session.avatarPosX,
                                avatarPosY = session.avatarPosY,
                                avatarZoom = session.avatarZoom,
                                backgroundUrl = session.backgroundUrl,
                                backgroundPosX = session.backgroundPosX,
                                backgroundPosY = session.backgroundPosY,
                                backgroundZoom = session.backgroundZoom,
                                awaitingEmailConfirmation = false,
                                pendingConfirmationEmail = "",
                                hasPendingConfirmationPassword = false,
                                isCloudHydrated = false,
                                isSyncBlockedByProtection = true,
                                protectionBannerMessage = "Verifying cloud backup before enabling Auto Sync...",
                                availableSnapshots = VaultSnapshotStore.loadForUser(getApplication(), session.userId),
                                statusMessage = null,
                                isError = false
                            )
                        }
                        verifyCloudAndAutoRestoreIfNeeded(reason = "SIGN_UP")
                        val latestState = _supabaseSyncState.value
                        if (latestState.isCloudHydrated &&
                            !latestState.isSyncBlockedByProtection &&
                            latestState.cloudItemsCount == 0 &&
                            computeLocalRealUserItemsCount() > 0
                        ) {
                            backupToSupabaseInternal(silentOnSuccess = false, forceUpload = false)
                        }
                    }
                }
            } else {
                val errMsg = result.exceptionOrNull()?.message ?: "Sign up failed"
                _supabaseSyncState.update {
                    it.copy(
                        isLoadingAuth = false,
                        statusMessage = errMsg,
                        isError = true
                    )
                }
            }
        }
    }

    fun supabaseSignIn(rawIdentifier: String, rawPassword: String) {
        val state = _supabaseSyncState.value
        val identifier = rawIdentifier.trim().ifBlank { state.pendingConfirmationEmail }
        val password = rawPassword.ifBlank { supabasePrefs().getString("sb_pending_pwd", "").orEmpty() }

        if (identifier.isBlank()) {
            _supabaseSyncState.update {
                it.copy(statusMessage = "Please enter your username or email address.", isError = true)
            }
            return
        }
        if (password.isBlank()) {
            _supabaseSyncState.update {
                it.copy(statusMessage = "Please enter your password above to sign in.", isError = true)
            }
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            _supabaseSyncState.update {
                it.copy(
                    isLoadingAuth = true,
                    statusMessage = null,
                    isError = false
                )
            }
            val result = com.example.network.SupabaseSyncService.signInWithIdentifier(
                projectUrl = state.projectUrl,
                apiKey = state.publishableKey,
                identifier = identifier,
                password = password
            )
            if (result.isSuccess) {
                when (val authRes = result.getOrThrow()) {
                    is com.example.network.SupabaseAuthResult.ConfirmationRequired -> {
                        val pendingEmail = authRes.email.ifBlank {
                            if (identifier.contains("@")) identifier else ""
                        }
                        supabasePrefs().edit()
                            .putBoolean("sb_awaiting_confirm", true)
                            .putString("sb_pending_email", pendingEmail)
                            .putString("sb_pending_pwd", password)
                            .apply()
                        _supabaseSyncState.update {
                            it.copy(
                                isLoadingAuth = false,
                                isAuthenticated = false,
                                awaitingEmailConfirmation = true,
                                pendingConfirmationEmail = pendingEmail,
                                hasPendingConfirmationPassword = password.isNotBlank(),
                                statusMessage = null,
                                isError = false
                            )
                        }
                    }
                    is com.example.network.SupabaseAuthResult.Authenticated -> {
                        applyAuthenticatedSupabaseSession(authRes.session)
                    }
                }
            } else {
                val errMsg = result.exceptionOrNull()?.message ?: "Sign in failed"
                val isUnconfirmed = errMsg.contains("Email not confirmed", ignoreCase = true) ||
                    errMsg.contains("email_not_confirmed", ignoreCase = true)
                if (isUnconfirmed && identifier.contains("@")) {
                    supabasePrefs().edit()
                        .putBoolean("sb_awaiting_confirm", true)
                        .putString("sb_pending_email", identifier)
                        .putString("sb_pending_pwd", password)
                        .apply()
                }
                _supabaseSyncState.update {
                    it.copy(
                        isLoadingAuth = false,
                        awaitingEmailConfirmation = isUnconfirmed || it.awaitingEmailConfirmation,
                        pendingConfirmationEmail = if (isUnconfirmed && identifier.contains("@")) identifier else it.pendingConfirmationEmail,
                        hasPendingConfirmationPassword = if (isUnconfirmed) password.isNotBlank() else it.hasPendingConfirmationPassword,
                        statusMessage = if (isUnconfirmed) null else errMsg,
                        isError = !isUnconfirmed
                    )
                }
            }
        }
    }

    private suspend fun applyAuthenticatedSupabaseSession(session: com.example.network.SupabaseSession) {
        autoCloudSyncJob?.cancel()
        val alreadyHydratedSameUser = isDbEpochHydratedForUser(session.userId)
        saveSupabaseSessionToPrefs(session)
        if (!alreadyHydratedSameUser) {
            supabasePrefs().edit()
                .remove("sb_hydrated_user_id")
                .remove("sb_hydrated_db_epoch")
                .putBoolean("sb_sync_blocked", true)
                .commit()
        }
        _supabaseSyncState.update {
            it.copy(
                isLoadingAuth = false,
                isAuthenticated = true,
                email = session.email,
                username = session.username,
                userId = session.userId,
                avatarUrl = session.avatarUrl,
                avatarPosX = session.avatarPosX,
                avatarPosY = session.avatarPosY,
                avatarZoom = session.avatarZoom,
                backgroundUrl = session.backgroundUrl,
                backgroundPosX = session.backgroundPosX,
                backgroundPosY = session.backgroundPosY,
                backgroundZoom = session.backgroundZoom,
                awaitingEmailConfirmation = false,
                pendingConfirmationEmail = "",
                hasPendingConfirmationPassword = false,
                isCloudHydrated = alreadyHydratedSameUser,
                isSyncBlockedByProtection = !alreadyHydratedSameUser,
                protectionBannerMessage = if (!alreadyHydratedSameUser) {
                    "Checking cloud backup before enabling Auto Sync..."
                } else null,
                availableSnapshots = VaultSnapshotStore.loadForUser(getApplication(), session.userId),
                statusMessage = null,
                isError = false
            )
        }
        verifyCloudAndAutoRestoreIfNeeded(reason = "SIGN_IN")
    }

    fun supabaseVerifyEmailOtp(rawEmail: String, rawOtp: String) {
        val state = _supabaseSyncState.value
        val email = rawEmail.trim().ifBlank { state.pendingConfirmationEmail }
        val otp = rawOtp.trim()
        if (email.isBlank() || !email.contains("@")) {
            _supabaseSyncState.update {
                it.copy(statusMessage = "Please enter a valid email address.", isError = true)
            }
            return
        }
        if (otp.length < 6) {
            _supabaseSyncState.update {
                it.copy(statusMessage = "Please enter the 6-digit verification code from your email.", isError = true)
            }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _supabaseSyncState.update {
                it.copy(
                    isLoadingAuth = true,
                    statusMessage = null,
                    isError = false
                )
            }
            val result = com.example.network.SupabaseSyncService.verifyEmailOtp(
                projectUrl = state.projectUrl,
                apiKey = state.publishableKey,
                email = email,
                otpToken = otp
            )
            if (result.isSuccess) {
                val session = result.getOrThrow()
                if (session.accessToken.isNotBlank()) {
                    applyAuthenticatedSupabaseSession(session)
                } else {
                    val savedPwd = supabasePrefs().getString("sb_pending_pwd", "").orEmpty()
                    if (savedPwd.isNotBlank()) {
                        val signInRes = com.example.network.SupabaseSyncService.signInWithEmail(
                            projectUrl = state.projectUrl,
                            apiKey = state.publishableKey,
                            email = email,
                            password = savedPwd
                        )
                        if (signInRes.isSuccess && signInRes.getOrThrow() is com.example.network.SupabaseAuthResult.Authenticated) {
                            val authSession = (signInRes.getOrThrow() as com.example.network.SupabaseAuthResult.Authenticated).session
                            applyAuthenticatedSupabaseSession(authSession)
                            return@launch
                        }
                    }
                    supabasePrefs().edit()
                        .putBoolean("sb_awaiting_confirm", false)
                        .remove("sb_pending_pwd")
                        .apply()
                    _supabaseSyncState.update {
                        it.copy(
                            isLoadingAuth = false,
                            awaitingEmailConfirmation = false,
                            hasPendingConfirmationPassword = false,
                            statusMessage = "Email verified! You can now sign in with your password.",
                            isError = false
                        )
                    }
                }
            } else {
                _supabaseSyncState.update {
                    it.copy(
                        isLoadingAuth = false,
                        statusMessage = result.exceptionOrNull()?.message ?: "Invalid or expired verification code",
                        isError = true
                    )
                }
            }
        }
    }

    fun supabaseResendConfirmation(rawEmail: String) {
        val state = _supabaseSyncState.value
        val email = rawEmail.trim().ifBlank { state.pendingConfirmationEmail }
        if (email.isBlank() || !email.contains("@")) {
            _supabaseSyncState.update {
                it.copy(statusMessage = "Enter a valid email address to resend confirmation.", isError = true)
            }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _supabaseSyncState.update {
                it.copy(
                    isLoadingAuth = true,
                    statusMessage = null,
                    isError = false
                )
            }
            val res = com.example.network.SupabaseSyncService.resendConfirmationEmail(
                projectUrl = state.projectUrl,
                apiKey = state.publishableKey,
                email = email
            )
            _supabaseSyncState.update {
                if (res.isSuccess) {
                    it.copy(
                        isLoadingAuth = false,
                        awaitingEmailConfirmation = true,
                        pendingConfirmationEmail = email,
                        statusMessage = "Confirmation email resent to $email! Check your inbox or spam folder.",
                        isError = false
                    )
                } else {
                    it.copy(
                        isLoadingAuth = false,
                        statusMessage = res.exceptionOrNull()?.message ?: "Failed to resend confirmation email",
                        isError = true
                    )
                }
            }
        }
    }

    fun supabaseDismissConfirmationBanner() {
        supabasePrefs().edit()
            .putBoolean("sb_awaiting_confirm", false)
            .remove("sb_pending_email")
            .remove("sb_pending_pwd")
            .apply()
        _supabaseSyncState.update {
            it.copy(
                awaitingEmailConfirmation = false,
                pendingConfirmationEmail = "",
                hasPendingConfirmationPassword = false,
                statusMessage = null,
                isError = false
            )
        }
    }

    fun clearSupabaseStatus() {
        _supabaseSyncState.update {
            it.copy(statusMessage = null, isError = false)
        }
    }

    fun setSupabaseAutoSync(enabled: Boolean) {
        supabasePrefs().edit().putBoolean("sb_auto_sync", enabled).apply()
        _supabaseSyncState.update { it.copy(autoSyncEnabled = enabled) }
        if (!enabled) {
            autoCloudSyncJob?.cancel()
        } else if (_supabaseSyncState.value.isAuthenticated) {
            val sb = _supabaseSyncState.value
            if (!sb.isCloudHydrated || sb.isSyncBlockedByProtection) {
                viewModelScope.launch(Dispatchers.IO) {
                    verifyCloudAndAutoRestoreIfNeeded(reason = "RETRY")
                }
            } else {
                scheduleAutoCloudSync(immediate = true)
            }
        }
    }

    fun updateSupabaseProfileMedia(
        rawAvatarUrl: String,
        avatarPosX: Float = 50f,
        avatarPosY: Float = 50f,
        avatarZoom: Float = 1.0f,
        rawBackgroundUrl: String,
        backgroundPosX: Float = 50f,
        backgroundPosY: Float = 50f,
        backgroundZoom: Float = 1.0f
    ) {
        val trimmedAvatar = rawAvatarUrl.trim()
        val trimmedBg = rawBackgroundUrl.trim()
        if (trimmedAvatar.isNotEmpty() && com.example.network.SupabaseSyncService.sanitizeAvatarUrl(trimmedAvatar) == null) {
            _supabaseSyncState.update {
                it.copy(
                    statusMessage = "Enter a valid HTTP/HTTPS Profile URL.",
                    isError = true
                )
            }
            return
        }
        if (trimmedBg.isNotEmpty() && com.example.network.SupabaseSyncService.sanitizeAvatarUrl(trimmedBg) == null) {
            _supabaseSyncState.update {
                it.copy(
                    statusMessage = "Enter a valid HTTP/HTTPS Background URL.",
                    isError = true
                )
            }
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            val state = _supabaseSyncState.value
            val accessToken = getValidSupabaseAccessToken()
            if (accessToken.isNullOrBlank() || state.userId.isBlank()) {
                _supabaseSyncState.update {
                    it.copy(
                        isAuthenticated = false,
                        isUpdatingAvatar = false,
                        statusMessage = "Please sign in to your account first.",
                        isError = true
                    )
                }
                return@launch
            }

            _supabaseSyncState.update {
                it.copy(
                    isUpdatingAvatar = true,
                    statusMessage = null,
                    isError = false
                )
            }

            var res = com.example.network.SupabaseSyncService.updateUserProfileMedia(
                projectUrl = state.projectUrl,
                apiKey = state.publishableKey,
                accessToken = accessToken,
                avatarUrl = trimmedAvatar,
                avatarPosX = avatarPosX,
                avatarPosY = avatarPosY,
                avatarZoom = avatarZoom,
                backgroundUrl = trimmedBg,
                backgroundPosX = backgroundPosX,
                backgroundPosY = backgroundPosY,
                backgroundZoom = backgroundZoom
            )

            if (res.isFailure) {
                val refreshTok = supabasePrefs().getString("sb_refresh_token", "").orEmpty()
                if (refreshTok.isNotBlank()) {
                    val refreshed = com.example.network.SupabaseSyncService.refreshSession(
                        projectUrl = state.projectUrl,
                        apiKey = state.publishableKey,
                        refreshToken = refreshTok
                    )
                    if (refreshed.isSuccess) {
                        val newSession = refreshed.getOrThrow()
                        saveSupabaseSessionToPrefs(newSession, preserveAvatarIfBlank = true)
                        res = com.example.network.SupabaseSyncService.updateUserProfileMedia(
                            projectUrl = state.projectUrl,
                            apiKey = state.publishableKey,
                            accessToken = newSession.accessToken,
                            avatarUrl = trimmedAvatar,
                            avatarPosX = avatarPosX,
                            avatarPosY = avatarPosY,
                            avatarZoom = avatarZoom,
                            backgroundUrl = trimmedBg,
                            backgroundPosX = backgroundPosX,
                            backgroundPosY = backgroundPosY,
                            backgroundZoom = backgroundZoom
                        )
                    }
                }
            }

            if (res.isSuccess) {
                val savedProfile = res.getOrDefault(
                    com.example.network.SupabaseUserProfile(
                        avatarUrl = trimmedAvatar,
                        avatarPosX = avatarPosX,
                        avatarPosY = avatarPosY,
                        avatarZoom = avatarZoom,
                        backgroundUrl = trimmedBg,
                        backgroundPosX = backgroundPosX,
                        backgroundPosY = backgroundPosY,
                        backgroundZoom = backgroundZoom
                    )
                )
                supabasePrefs().edit()
                    .putString("sb_avatar_url", savedProfile.avatarUrl)
                    .putFloat("sb_avatar_pos_x", savedProfile.avatarPosX)
                    .putFloat("sb_avatar_pos_y", savedProfile.avatarPosY)
                    .putFloat("sb_avatar_zoom", savedProfile.avatarZoom)
                    .putString("sb_background_url", savedProfile.backgroundUrl)
                    .putFloat("sb_background_pos_x", savedProfile.backgroundPosX)
                    .putFloat("sb_background_pos_y", savedProfile.backgroundPosY)
                    .putFloat("sb_background_zoom", savedProfile.backgroundZoom)
                    .apply()
                _supabaseSyncState.update {
                    it.copy(
                        isUpdatingAvatar = false,
                        avatarUrl = savedProfile.avatarUrl,
                        avatarPosX = savedProfile.avatarPosX,
                        avatarPosY = savedProfile.avatarPosY,
                        avatarZoom = savedProfile.avatarZoom,
                        backgroundUrl = savedProfile.backgroundUrl,
                        backgroundPosX = savedProfile.backgroundPosX,
                        backgroundPosY = savedProfile.backgroundPosY,
                        backgroundZoom = savedProfile.backgroundZoom,
                        statusMessage = null,
                        isError = false
                    )
                }
            } else {
                _supabaseSyncState.update {
                    it.copy(
                        isUpdatingAvatar = false,
                        statusMessage = res.exceptionOrNull()?.message ?: "Failed to update profile media",
                        isError = true
                    )
                }
            }
        }
    }

    fun updateSupabaseAvatarProfile(
        rawUrl: String,
        posX: Float = 50f,
        posY: Float = 50f,
        zoom: Float = 1.0f
    ) {
        val current = _supabaseSyncState.value
        updateSupabaseProfileMedia(
            rawAvatarUrl = rawUrl,
            avatarPosX = posX,
            avatarPosY = posY,
            avatarZoom = zoom,
            rawBackgroundUrl = current.backgroundUrl,
            backgroundPosX = current.backgroundPosX,
            backgroundPosY = current.backgroundPosY,
            backgroundZoom = current.backgroundZoom
        )
    }

    suspend fun verifySupabaseAccountPassword(password: String): Result<Unit> = withContext(Dispatchers.IO) {
        val state = _supabaseSyncState.value
        val res = com.example.network.SupabaseSyncService.verifyPasswordForSession(
            projectUrl = state.projectUrl,
            apiKey = state.publishableKey,
            email = state.email,
            password = password
        )
        if (res.isSuccess) {
            val verifiedSession = res.getOrThrow()
            saveSupabaseSessionToPrefs(verifiedSession, preserveAvatarIfBlank = true)
            Result.success(Unit)
        } else {
            Result.failure(res.exceptionOrNull() ?: IllegalArgumentException("Password verification failed"))
        }
    }

    private fun clearLocalSupabaseAuthSession(statusMessage: String) {
        supabasePrefs().edit()
            .remove("sb_access_token")
            .remove("sb_refresh_token")
            .remove("sb_user_id")
            .remove("sb_email")
            .remove("sb_username")
            .remove("sb_avatar_url")
            .remove("sb_avatar_pos_x")
            .remove("sb_avatar_pos_y")
            .remove("sb_avatar_zoom")
            .remove("sb_background_url")
            .remove("sb_background_pos_x")
            .remove("sb_background_pos_y")
            .remove("sb_background_zoom")
            .remove("sb_expires_at")
            .remove("sb_pending_pwd")
            .remove("sb_pending_email")
            .remove("sb_last_sync_at")
            .remove("sb_uploaded_compressed_bytes")
            .remove("sb_uploaded_raw_bytes")
            .remove("sb_last_hash")
            .remove("sb_cloud_items_count")
            .remove("sb_hydrated_user_id")
            .remove("sb_hydrated_db_epoch")
            .remove("sb_has_pending_local_changes")
            .remove("sb_sync_blocked")
            .remove("sb_storage_backend")
            .putBoolean("sb_awaiting_confirm", false)
            .commit()

        val localSnaps = VaultSnapshotStore.loadForUser(getApplication(), "")
        _supabaseSyncState.update {
            it.copy(
                isAuthenticated = false,
                email = "",
                username = "",
                userId = "",
                avatarUrl = "",
                avatarPosX = 50f,
                avatarPosY = 50f,
                avatarZoom = 1.0f,
                backgroundUrl = "",
                backgroundPosX = 50f,
                backgroundPosY = 50f,
                backgroundZoom = 1.0f,
                isUpdatingAvatar = false,
                isDeletingAccount = false,
                awaitingEmailConfirmation = false,
                pendingConfirmationEmail = "",
                hasPendingConfirmationPassword = false,
                lastSyncAt = 0L,
                uploadedCompressedBytes = 0,
                cloudItemsCount = 0,
                isCloudHydrated = false,
                isSyncBlockedByProtection = false,
                protectionBannerMessage = null,
                pendingConflictPrompt = null,
                availableSnapshots = localSnaps,
                statusMessage = statusMessage,
                isError = false
            )
        }
    }

    fun deleteSupabaseAccount(verifiedPassword: String) {
        autoCloudSyncJob?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            supabaseSyncMutex.withLock {
                val state = _supabaseSyncState.value
                _supabaseSyncState.update {
                    it.copy(
                        isDeletingAccount = true,
                        statusMessage = null,
                        isError = false
                    )
                }

                val verifyRes = com.example.network.SupabaseSyncService.verifyPasswordForSession(
                    projectUrl = state.projectUrl,
                    apiKey = state.publishableKey,
                    email = state.email,
                    password = verifiedPassword
                )
                if (verifyRes.isFailure) {
                    _supabaseSyncState.update {
                        it.copy(
                            isDeletingAccount = false,
                            statusMessage = verifyRes.exceptionOrNull()?.message ?: "Incorrect account password",
                            isError = true
                        )
                    }
                    return@withLock
                }

                val session = verifyRes.getOrThrow()
                val deleteRes = com.example.network.SupabaseSyncService.deleteOwnAccount(
                    projectUrl = state.projectUrl,
                    apiKey = state.publishableKey,
                    accessToken = session.accessToken
                )

                if (deleteRes.isSuccess) {
                    clearLocalSupabaseAuthSession("Your account has been permanently deleted.")
                } else {
                    _supabaseSyncState.update {
                        it.copy(
                            isDeletingAccount = false,
                            statusMessage = deleteRes.exceptionOrNull()?.message ?: "Failed to delete account",
                            isError = true
                        )
                    }
                }
            }
        }
    }

    fun supabaseSignOut() {
        autoCloudSyncJob?.cancel()
        val state = _supabaseSyncState.value
        val token = supabasePrefs().getString("sb_access_token", "").orEmpty()
        viewModelScope.launch(Dispatchers.IO) {
            if (token.isNotBlank()) {
                com.example.network.SupabaseSyncService.signOut(
                    projectUrl = state.projectUrl,
                    apiKey = state.publishableKey,
                    accessToken = token
                )
            }
            clearLocalSupabaseAuthSession("Signed out of Supabase.")
        }
    }

    fun requestManualSupabaseUpload() {
        syncToSupabaseNow(forceUpload = true, allowDestructiveOverwrite = false)
    }

    private fun syncToSupabaseNow(forceUpload: Boolean = true, allowDestructiveOverwrite: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            backupToSupabaseInternal(
                silentOnSuccess = false,
                forceUpload = forceUpload,
                allowDestructiveOverwrite = allowDestructiveOverwrite
            )
        }
    }

    fun dismissSupabaseConflictPrompt() {
        _supabaseSyncState.update { it.copy(pendingConflictPrompt = null) }
    }

    fun resolveSupabaseConflictRestore() {
        _supabaseSyncState.update { it.copy(pendingConflictPrompt = null) }
        restoreFromSupabaseNow()
    }

    fun resolveSupabaseConflictOverwrite() {
        _supabaseSyncState.update { it.copy(pendingConflictPrompt = null) }
        syncToSupabaseNow(forceUpload = true, allowDestructiveOverwrite = true)
    }

    fun resolveSupabaseConflictSmartMerge() {
        _supabaseSyncState.update { it.copy(pendingConflictPrompt = null) }
        viewModelScope.launch(Dispatchers.IO) {
            awaitAllLocalDataReady()
            supabaseSyncMutex.withLock {
                val state = _supabaseSyncState.value
                var activeToken = getValidSupabaseAccessToken()
                if (activeToken.isNullOrBlank() || state.userId.isBlank()) {
                    _supabaseSyncState.update {
                        it.copy(
                            isAuthenticated = false,
                            statusMessage = "Please sign in to your Supabase account first.",
                            isError = true
                        )
                    }
                    return@withLock
                }
                val activeUserId = state.userId
                _supabaseSyncState.update {
                    it.copy(
                        isSyncing = true,
                        isRestoring = true,
                        statusMessage = "Smart merging cloud and local data...",
                        isError = false
                    )
                }

                val knownHashes = knownLocalSnapshotHashes(activeUserId)
                var downloadRes = com.example.network.SupabaseSyncService.downloadVaultBackup(
                    projectUrl = state.projectUrl,
                    apiKey = state.publishableKey,
                    accessToken = activeToken,
                    userId = activeUserId,
                    knownLocalHashes = knownHashes
                )
                if (downloadRes.isFailure) {
                    val refreshTok = supabasePrefs().getString("sb_refresh_token", "").orEmpty()
                    if (refreshTok.isNotBlank()) {
                        val refreshed = com.example.network.SupabaseSyncService.refreshSession(
                            projectUrl = state.projectUrl,
                            apiKey = state.publishableKey,
                            refreshToken = refreshTok
                        )
                        if (refreshed.isSuccess) {
                            val newSession = refreshed.getOrThrow()
                            saveSupabaseSessionToPrefs(newSession, preserveAvatarIfBlank = true)
                            activeToken = newSession.accessToken
                            downloadRes = com.example.network.SupabaseSyncService.downloadVaultBackup(
                                projectUrl = state.projectUrl,
                                apiKey = state.publishableKey,
                                accessToken = activeToken,
                                userId = activeUserId,
                                knownLocalHashes = knownHashes
                            )
                        }
                    }
                }
                if (downloadRes.isFailure) {
                    _supabaseSyncState.update {
                        it.copy(
                            isSyncing = false,
                            isRestoring = false,
                            statusMessage = downloadRes.exceptionOrNull()?.message ?: "Failed to download cloud backup for merge",
                            isError = true
                        )
                    }
                    return@withLock
                }

                val downloaded = downloadRes.getOrThrow()
                val decodedRes = com.example.util.CloudBackupCodec.decode(downloaded.payload)
                if (decodedRes.isFailure) {
                    _supabaseSyncState.update {
                        it.copy(
                            isSyncing = false,
                            isRestoring = false,
                            statusMessage = decodedRes.exceptionOrNull()?.message ?: "Invalid cloud backup format",
                            isError = true
                        )
                    }
                    return@withLock
                }
                val decodedCloud = decodedRes.getOrThrow()
                val localRealItems = computeLocalRealUserItemsCount()
                if (localRealItems > 0) {
                    saveLocalSafetySnapshot(
                        reason = VaultSnapshotReason.BEFORE_SMART_MERGE,
                        source = "LOCAL"
                    )
                }
                if (downloaded.remoteSnapshots.isNotEmpty()) {
                    VaultSnapshotStore.mergeRemoteSnapshots(getApplication(), activeUserId, downloaded.remoteSnapshots)
                }
                VaultSnapshotStore.saveSnapshot(
                    context = getApplication(),
                    userId = activeUserId,
                    reason = VaultSnapshotReason.CLOUD_PREVIOUS,
                    source = "CLOUD",
                    payload = downloaded.payload,
                    payloadHash = downloaded.payloadHash,
                    compressedBytes = downloaded.compressedBytes,
                    itemsCount = decodedCloud.totalItemCount,
                    linksCount = decodedCloud.links.size,
                    actorsCount = decodedCloud.actors.size,
                    studiosCount = decodedCloud.studios.size,
                    savedScenesCount = decodedCloud.savedCatalogScenes.size,
                    historyCount = decodedCloud.historyScenes.size,
                    createdAtMs = downloaded.updatedAtEpochMs.takeIf { it > 0L } ?: System.currentTimeMillis()
                )

                val mergeOutcome = smartMergeRemoteBackupIntoLocal(
                    remoteData = decodedCloud,
                    preferCloudSettingsWhenLocalUnchanged = (localRealItems == 0),
                    stripUntouchedSampleDataWhenRemoteHasRealData = (localRealItems == 0)
                )
                val mergedEncoded = buildCompressedBackup()
                val mergedRealItems = computeLocalRealUserItemsCount()
                val uploadRes = com.example.network.SupabaseSyncService.uploadVaultBackup(
                    projectUrl = state.projectUrl,
                    apiKey = state.publishableKey,
                    accessToken = activeToken,
                    userId = activeUserId,
                    encoded = mergedEncoded,
                    forceUpload = true,
                    savePreviousSnapshot = true,
                    expectedPreviousHash = downloaded.payloadHash,
                    realUserItemsCount = mergedRealItems
                )
                if (uploadRes.isSuccess) {
                    val meta = uploadRes.getOrThrow()
                    val now = System.currentTimeMillis()
                    val updatedSnaps = VaultSnapshotStore.loadForUser(getApplication(), activeUserId)
                    markDbEpochHydratedForUser(supabasePrefs().edit(), activeUserId)
                        .putLong("sb_last_sync_at", now)
                        .putInt("sb_uploaded_compressed_bytes", meta.compressedBytes)
                        .putInt("sb_cloud_items_count", meta.itemsCount)
                        .putString("sb_last_hash", meta.payloadHash)
                        .putBoolean("sb_has_pending_local_changes", false)
                        .commit()

                    _supabaseSyncState.update {
                        it.copy(
                            isSyncing = false,
                            isRestoring = false,
                            lastSyncAt = now,
                            uploadedCompressedBytes = meta.compressedBytes,
                            cloudItemsCount = meta.itemsCount,
                            isCloudHydrated = true,
                            isSyncBlockedByProtection = false,
                            protectionBannerMessage = null,
                            pendingConflictPrompt = null,
                            availableSnapshots = updatedSnaps,
                            statusMessage = "Smart merged (+${mergeOutcome.addedFromRemoteCount} cloud, ${mergeOutcome.preservedLocalCount} local kept) & synced.",
                            isError = false
                        )
                    }
                } else {
                    _supabaseSyncState.update {
                        it.copy(
                            isSyncing = false,
                            isRestoring = false,
                            statusMessage = uploadRes.exceptionOrNull()?.message ?: "Merged locally, but cloud upload failed.",
                            isError = true
                        )
                    }
                }
            }
        }
    }

    fun retryCloudVerificationAndSync() {
        viewModelScope.launch(Dispatchers.IO) {
            _supabaseSyncState.update {
                it.copy(
                    statusMessage = "Verifying cloud backup...",
                    isError = false
                )
            }
            verifyCloudAndAutoRestoreIfNeeded(reason = "RETRY")
        }
    }

    fun createManualSnapshotNow() {
        viewModelScope.launch(Dispatchers.IO) {
            awaitAllLocalDataReady()
            saveLocalSafetySnapshot(reason = VaultSnapshotReason.MANUAL, source = "LOCAL")
            _supabaseSyncState.update {
                it.copy(
                    statusMessage = "Saved a manual restore snapshot on this device.",
                    isError = false
                )
            }
        }
    }

    fun restoreSnapshotById(snapshotId: String, smartMerge: Boolean = true) {
        viewModelScope.launch(Dispatchers.IO) {
            awaitAllLocalDataReady()
            supabaseSyncMutex.withLock {
                val entry = VaultSnapshotStore.getById(getApplication(), snapshotId)
                if (entry == null) {
                    _supabaseSyncState.update {
                        it.copy(statusMessage = "Selected snapshot could not be found.", isError = true)
                    }
                    return@withLock
                }
                val decodedRes = com.example.util.CloudBackupCodec.decode(entry.payload)
                if (decodedRes.isFailure) {
                    _supabaseSyncState.update {
                        it.copy(
                            statusMessage = decodedRes.exceptionOrNull()?.message ?: "Invalid snapshot data.",
                            isError = true
                        )
                    }
                    return@withLock
                }
                val decoded = decodedRes.getOrThrow()
                val localRealItems = computeLocalRealUserItemsCount()
                if (localRealItems > 0) {
                    saveLocalSafetySnapshot(
                        reason = VaultSnapshotReason.BEFORE_RESTORE,
                        source = "LOCAL"
                    )
                }

                _supabaseSyncState.update {
                    it.copy(
                        isRestoring = true,
                        statusMessage = if (smartMerge) "Smart merging snapshot..." else "Restoring snapshot...",
                        isError = false
                    )
                }

                if (smartMerge) {
                    val merged = smartMergeRemoteBackupIntoLocal(
                        remoteData = decoded,
                        preferCloudSettingsWhenLocalUnchanged = (localRealItems == 0)
                    )
                    _supabaseSyncState.update {
                        it.copy(
                            isRestoring = false,
                            pendingConflictPrompt = null,
                            statusMessage = "Smart merged snapshot (${decoded.totalItemCount} items; +${merged.addedFromRemoteCount} restored).",
                            isError = false
                        )
                    }
                } else {
                    applyDecodedVaultData(decoded, replaceAll = true)
                    _supabaseSyncState.update {
                        it.copy(
                            isRestoring = false,
                            pendingConflictPrompt = null,
                            statusMessage = "Restored exact snapshot (${decoded.totalItemCount} items).",
                            isError = false
                        )
                    }
                }
            }
        }
    }

    fun deleteSnapshotById(snapshotId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val uid = _supabaseSyncState.value.userId
            val remaining = VaultSnapshotStore.deleteById(
                context = getApplication(),
                snapshotId = snapshotId,
                userId = uid
            )
            _supabaseSyncState.update {
                it.copy(
                    availableSnapshots = remaining,
                    statusMessage = "Snapshot removed.",
                    isError = false
                )
            }
        }
    }

    private suspend fun backupToSupabaseInternal(
        silentOnSuccess: Boolean,
        forceUpload: Boolean,
        allowDestructiveOverwrite: Boolean = false
    ) {
        val localReady = awaitAllLocalDataReady()
        if (!localReady) {
            if (silentOnSuccess) {
                supabasePrefs().edit().putBoolean("sb_sync_blocked", true).commit()
                _supabaseSyncState.update {
                    it.copy(
                        isSyncing = false,
                        isCloudHydrated = false,
                        isSyncBlockedByProtection = true,
                        protectionBannerMessage = "Auto Sync paused: local storage did not finish loading in time."
                    )
                }
            } else {
                _supabaseSyncState.update {
                    it.copy(
                        isSyncing = false,
                        statusMessage = "Local vault is still loading. Please try again in a moment.",
                        isError = true
                    )
                }
            }
            return
        }

        supabaseSyncMutex.withLock {
            val state = _supabaseSyncState.value
            if (silentOnSuccess && (
                    !state.isAuthenticated ||
                        !state.autoSyncEnabled ||
                        state.isRestoring ||
                        state.isDeletingAccount ||
                        !state.isCloudHydrated ||
                        state.isSyncBlockedByProtection
                    )
            ) {
                return
            }

            var accessToken = getValidSupabaseAccessToken()
            if (accessToken.isNullOrBlank() || state.userId.isBlank()) {
                if (!silentOnSuccess) {
                    _supabaseSyncState.update {
                        it.copy(
                            isAuthenticated = false,
                            statusMessage = "Please sign in to your Supabase account first.",
                            isError = true
                        )
                    }
                }
                return
            }
            val activeUserId = state.userId

            _supabaseSyncState.update {
                it.copy(
                    isSyncing = true,
                    statusMessage = if (silentOnSuccess) it.statusMessage else null,
                    isError = false
                )
            }

            var encoded = buildCompressedBackup()
            var localRealItems = computeLocalRealUserItemsCount()
            val lastKnownCloudHash = supabasePrefs().getString("sb_last_hash", "").orEmpty()
            val lastKnownCloudItems = supabasePrefs().getInt("sb_cloud_items_count", 0)
            val isHydratedForUser = isDbEpochHydratedForUser(activeUserId) && _supabaseSyncState.value.isCloudHydrated

            if (silentOnSuccess &&
                isHydratedForUser &&
                !_supabaseSyncState.value.isSyncBlockedByProtection &&
                lastKnownCloudHash.isNotBlank() &&
                encoded.payloadHash == lastKnownCloudHash &&
                _supabaseSyncState.value.uploadedCompressedBytes > 0
            ) {
                markLocalChangesPending(false)
                _supabaseSyncState.update { it.copy(isSyncing = false) }
                return
            }

            // Always strictly probe live cloud state before allowing ANY write
            var probeRes = com.example.network.SupabaseSyncService.probeCloudVaultMeta(
                projectUrl = state.projectUrl,
                apiKey = state.publishableKey,
                accessToken = accessToken,
                userId = activeUserId
            )
            if (probeRes is com.example.network.CloudVaultProbeResult.AuthExpired) {
                val refreshTok = supabasePrefs().getString("sb_refresh_token", "").orEmpty()
                if (refreshTok.isNotBlank()) {
                    val refreshed = com.example.network.SupabaseSyncService.refreshSession(
                        projectUrl = state.projectUrl,
                        apiKey = state.publishableKey,
                        refreshToken = refreshTok
                    )
                    if (refreshed.isSuccess) {
                        val newSession = refreshed.getOrThrow()
                        saveSupabaseSessionToPrefs(newSession, preserveAvatarIfBlank = true)
                        accessToken = newSession.accessToken
                        probeRes = com.example.network.SupabaseSyncService.probeCloudVaultMeta(
                            projectUrl = state.projectUrl,
                            apiKey = state.publishableKey,
                            accessToken = accessToken,
                            userId = activeUserId
                        )
                    }
                }
            }

            val remoteMeta = (probeRes as? com.example.network.CloudVaultProbeResult.Found)?.meta
            val remoteFetchSucceeded = probeRes is com.example.network.CloudVaultProbeResult.Found ||
                probeRes is com.example.network.CloudVaultProbeResult.ConfirmedEmpty
            var expectedRemoteHash = remoteMeta?.payloadHash

            val decision = CloudSyncSafetyEngine.evaluateUploadSafety(
                isAutoSync = silentOnSuccess,
                allowDestructiveOverwrite = allowDestructiveOverwrite,
                isHydratedForUser = isHydratedForUser,
                localTotalItemsCount = encoded.totalItemsCount,
                localRealUserItemsCount = localRealItems,
                localPayloadHash = encoded.payloadHash,
                lastSyncedCloudHash = lastKnownCloudHash,
                lastKnownCloudItemsCount = lastKnownCloudItems,
                remoteMeta = remoteMeta,
                remoteFetchSucceeded = remoteFetchSucceeded,
                probeResult = probeRes
            )

            when (decision) {
                is CloudUploadSafetyDecision.SkipIdentical -> {
                    val syncedAt = remoteMeta?.updatedAtEpochMs?.takeIf { it > 0L } ?: System.currentTimeMillis()
                    val remoteItems = remoteMeta?.itemsCount ?: encoded.totalItemsCount
                    markDbEpochHydratedForUser(supabasePrefs().edit(), activeUserId)
                        .putInt("sb_cloud_items_count", remoteItems)
                        .putString("sb_last_hash", encoded.payloadHash)
                        .putBoolean("sb_has_pending_local_changes", false)
                        .commit()
                    _supabaseSyncState.update {
                        it.copy(
                            isSyncing = false,
                            lastSyncAt = syncedAt,
                            uploadedCompressedBytes = remoteMeta?.compressedBytes ?: encoded.compressedBytes,
                            cloudItemsCount = remoteItems,
                            isCloudHydrated = true,
                            isSyncBlockedByProtection = false,
                            protectionBannerMessage = null,
                            statusMessage = if (silentOnSuccess) it.statusMessage else "Cloud backup is already up to date.",
                            isError = false
                        )
                    }
                    return
                }

                is CloudUploadSafetyDecision.BlockSilentWipeRisk -> {
                    supabasePrefs().edit().putBoolean("sb_sync_blocked", true).commit()
                    _supabaseSyncState.update {
                        it.copy(
                            isSyncing = false,
                            cloudItemsCount = decision.remoteItemsCount.coerceAtLeast(it.cloudItemsCount),
                            isSyncBlockedByProtection = true,
                            protectionBannerMessage = decision.reason,
                            statusMessage = if (silentOnSuccess) it.statusMessage else decision.reason,
                            isError = !silentOnSuccess
                        )
                    }
                    return
                }

                is CloudUploadSafetyDecision.RequireUserConfirmation -> {
                    _supabaseSyncState.update {
                        it.copy(
                            isSyncing = false,
                            cloudItemsCount = decision.conflict.remoteItemsCount,
                            pendingConflictPrompt = decision.conflict
                        )
                    }
                    return
                }

                is CloudUploadSafetyDecision.PullMergeBeforeUpload -> {
                    val downloadRes = com.example.network.SupabaseSyncService.downloadVaultBackup(
                        projectUrl = state.projectUrl,
                        apiKey = state.publishableKey,
                        accessToken = accessToken,
                        userId = activeUserId,
                        knownLocalHashes = knownLocalSnapshotHashes(activeUserId)
                    )
                    val downloaded = downloadRes.getOrNull()
                    val decodedCloud = downloaded?.let { com.example.util.CloudBackupCodec.decode(it.payload).getOrNull() }
                    if (downloaded == null || decodedCloud == null) {
                        val pauseReason = "Auto Sync paused: could not download newer cloud changes before syncing."
                        supabasePrefs().edit().putBoolean("sb_sync_blocked", true).commit()
                        _supabaseSyncState.update {
                            it.copy(
                                isSyncing = false,
                                isSyncBlockedByProtection = true,
                                protectionBannerMessage = pauseReason
                            )
                        }
                        return
                    }
                    if (localRealItems > 0) {
                        saveLocalSafetySnapshot(
                            reason = VaultSnapshotReason.BEFORE_SMART_MERGE,
                            source = "LOCAL",
                            encodedOverride = encoded
                        )
                    }
                    if (downloaded.remoteSnapshots.isNotEmpty()) {
                        VaultSnapshotStore.mergeRemoteSnapshots(getApplication(), activeUserId, downloaded.remoteSnapshots)
                    }
                    VaultSnapshotStore.saveSnapshot(
                        context = getApplication(),
                        userId = activeUserId,
                        reason = VaultSnapshotReason.CLOUD_PREVIOUS,
                        source = "CLOUD",
                        payload = downloaded.payload,
                        payloadHash = downloaded.payloadHash,
                        compressedBytes = downloaded.compressedBytes,
                        itemsCount = decodedCloud.totalItemCount,
                        linksCount = decodedCloud.links.size,
                        actorsCount = decodedCloud.actors.size,
                        studiosCount = decodedCloud.studios.size,
                        savedScenesCount = decodedCloud.savedCatalogScenes.size,
                        historyCount = decodedCloud.historyScenes.size,
                        createdAtMs = downloaded.updatedAtEpochMs.takeIf { it > 0L } ?: System.currentTimeMillis()
                    )
                    smartMergeRemoteBackupIntoLocal(
                        remoteData = decodedCloud,
                        preferCloudSettingsWhenLocalUnchanged = (localRealItems == 0),
                        stripUntouchedSampleDataWhenRemoteHasRealData = (localRealItems == 0)
                    )
                    expectedRemoteHash = downloaded.payloadHash
                    encoded = buildCompressedBackup()
                    localRealItems = computeLocalRealUserItemsCount()
                }

                is CloudUploadSafetyDecision.AllowUpload -> Unit
            }

            if (localRealItems > 0) {
                saveLocalSafetySnapshot(
                    reason = VaultSnapshotReason.BEFORE_UPLOAD,
                    source = "LOCAL",
                    encodedOverride = encoded
                )
            }

            var uploadRes = com.example.network.SupabaseSyncService.uploadVaultBackup(
                projectUrl = state.projectUrl,
                apiKey = state.publishableKey,
                accessToken = accessToken,
                userId = activeUserId,
                encoded = encoded,
                forceUpload = forceUpload || allowDestructiveOverwrite,
                savePreviousSnapshot = true,
                expectedPreviousHash = expectedRemoteHash,
                realUserItemsCount = localRealItems
            )

            // If 401 token expired (not a conflict), attempt refresh once
            if (uploadRes.isFailure && uploadRes.exceptionOrNull() !is com.example.network.CloudConflictException) {
                val refreshTok = supabasePrefs().getString("sb_refresh_token", "").orEmpty()
                if (refreshTok.isNotBlank()) {
                    val refreshed = com.example.network.SupabaseSyncService.refreshSession(
                        projectUrl = state.projectUrl,
                        apiKey = state.publishableKey,
                        refreshToken = refreshTok
                    )
                    if (refreshed.isSuccess) {
                        val newSession = refreshed.getOrThrow()
                        saveSupabaseSessionToPrefs(newSession, preserveAvatarIfBlank = true)
                        uploadRes = com.example.network.SupabaseSyncService.uploadVaultBackup(
                            projectUrl = state.projectUrl,
                            apiKey = state.publishableKey,
                            accessToken = newSession.accessToken,
                            userId = newSession.userId.ifBlank { activeUserId },
                            encoded = encoded,
                            forceUpload = forceUpload || allowDestructiveOverwrite,
                            savePreviousSnapshot = true,
                            expectedPreviousHash = expectedRemoteHash,
                            realUserItemsCount = localRealItems
                        )
                    }
                }
            }

            if (uploadRes.isSuccess) {
                val meta = uploadRes.getOrThrow()
                val prevPayload = meta.previousRemotePayload
                if (!prevPayload.isNullOrBlank()) {
                    val decodedPrev = com.example.util.CloudBackupCodec.decode(prevPayload).getOrNull()
                    VaultSnapshotStore.saveSnapshot(
                        context = getApplication(),
                        userId = activeUserId,
                        reason = VaultSnapshotReason.CLOUD_PREVIOUS,
                        source = "CLOUD",
                        payload = prevPayload,
                        payloadHash = meta.previousRemoteHash,
                        compressedBytes = prevPayload.length,
                        itemsCount = decodedPrev?.totalItemCount ?: meta.previousRemoteItemsCount,
                        linksCount = decodedPrev?.links?.size ?: 0,
                        actorsCount = decodedPrev?.actors?.size ?: 0,
                        studiosCount = decodedPrev?.studios?.size ?: 0,
                        savedScenesCount = decodedPrev?.savedCatalogScenes?.size ?: 0,
                        historyCount = decodedPrev?.historyScenes?.size ?: 0,
                        createdAtMs = meta.previousRemoteUpdatedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
                    )
                }

                val now = System.currentTimeMillis()
                val updatedSnaps = VaultSnapshotStore.loadForUser(getApplication(), activeUserId)
                markDbEpochHydratedForUser(supabasePrefs().edit(), activeUserId)
                    .putLong("sb_last_sync_at", now)
                    .putInt("sb_uploaded_compressed_bytes", meta.compressedBytes)
                    .putInt("sb_cloud_items_count", meta.itemsCount)
                    .putString("sb_last_hash", meta.payloadHash)
                    .putBoolean("sb_has_pending_local_changes", false)
                    .commit()

                val sizeLabel = com.example.util.CloudBackupCodec.formatByteSize(meta.compressedBytes)
                _supabaseSyncState.update {
                    it.copy(
                        isSyncing = false,
                        lastSyncAt = now,
                        uploadedCompressedBytes = meta.compressedBytes,
                        cloudItemsCount = meta.itemsCount,
                        isCloudHydrated = true,
                        isSyncBlockedByProtection = false,
                        protectionBannerMessage = null,
                        pendingConflictPrompt = null,
                        availableSnapshots = updatedSnaps,
                        statusMessage = if (silentOnSuccess) it.statusMessage else "Uploaded ${meta.itemsCount} items ($sizeLabel)",
                        isError = false
                    )
                }
            } else {
                val err = uploadRes.exceptionOrNull()
                if (err is com.example.network.CloudConflictException) {
                    markLocalChangesPending(true)
                    _supabaseSyncState.update {
                        it.copy(
                            isSyncing = false,
                            isSyncBlockedByProtection = true,
                            protectionBannerMessage = "Cloud backup was updated from another device. Tap Retry to safely merge.",
                            statusMessage = if (silentOnSuccess) it.statusMessage else err.message,
                            isError = !silentOnSuccess
                        )
                    }
                } else {
                    _supabaseSyncState.update {
                        it.copy(
                            isSyncing = false,
                            statusMessage = if (silentOnSuccess) it.statusMessage else (err?.message ?: "Supabase upload failed"),
                            isError = if (silentOnSuccess) it.isError else true
                        )
                    }
                }
            }
        }
    }

    fun restoreFromSupabaseNow() {
        viewModelScope.launch(Dispatchers.IO) {
            awaitAllLocalDataReady()
            supabaseSyncMutex.withLock {
                val state = _supabaseSyncState.value
                val accessToken = getValidSupabaseAccessToken()
                if (accessToken.isNullOrBlank() || state.userId.isBlank()) {
                    _supabaseSyncState.update {
                        it.copy(
                            isAuthenticated = false,
                            statusMessage = "Please sign in to your Supabase account first.",
                            isError = true
                        )
                    }
                    return@withLock
                }
                val activeUserId = state.userId

                _supabaseSyncState.update {
                    it.copy(
                        isRestoring = true,
                        statusMessage = "Downloading backup from cloud...",
                        isError = false
                    )
                }

                val knownHashes = knownLocalSnapshotHashes(activeUserId)
                var downloadRes = com.example.network.SupabaseSyncService.downloadVaultBackup(
                    projectUrl = state.projectUrl,
                    apiKey = state.publishableKey,
                    accessToken = accessToken,
                    userId = activeUserId,
                    knownLocalHashes = knownHashes
                )

                if (downloadRes.isFailure) {
                    val refreshTok = supabasePrefs().getString("sb_refresh_token", "").orEmpty()
                    if (refreshTok.isNotBlank()) {
                        val refreshed = com.example.network.SupabaseSyncService.refreshSession(
                            projectUrl = state.projectUrl,
                            apiKey = state.publishableKey,
                            refreshToken = refreshTok
                        )
                        if (refreshed.isSuccess) {
                            val newSession = refreshed.getOrThrow()
                            saveSupabaseSessionToPrefs(newSession, preserveAvatarIfBlank = true)
                            downloadRes = com.example.network.SupabaseSyncService.downloadVaultBackup(
                                projectUrl = state.projectUrl,
                                apiKey = state.publishableKey,
                                accessToken = newSession.accessToken,
                                userId = newSession.userId.ifBlank { activeUserId },
                                knownLocalHashes = knownHashes
                            )
                        }
                    }
                }

                if (downloadRes.isFailure) {
                    _supabaseSyncState.update {
                        it.copy(
                            isRestoring = false,
                            statusMessage = downloadRes.exceptionOrNull()?.message ?: "Failed to download cloud backup",
                            isError = true
                        )
                    }
                    return@withLock
                }

                val downloaded = downloadRes.getOrThrow()
                val decodedRes = com.example.util.CloudBackupCodec.decode(downloaded.payload)
                if (decodedRes.isFailure) {
                    _supabaseSyncState.update {
                        it.copy(
                            isRestoring = false,
                            statusMessage = decodedRes.exceptionOrNull()?.message ?: "Invalid cloud backup format",
                            isError = true
                        )
                    }
                    return@withLock
                }

                val decodedCloud = decodedRes.getOrThrow()
                val localRealItems = computeLocalRealUserItemsCount()
                if (localRealItems > 0) {
                    saveLocalSafetySnapshot(
                        reason = VaultSnapshotReason.BEFORE_RESTORE,
                        source = "LOCAL"
                    )
                }
                if (downloaded.remoteSnapshots.isNotEmpty()) {
                    VaultSnapshotStore.mergeRemoteSnapshots(getApplication(), activeUserId, downloaded.remoteSnapshots)
                }
                VaultSnapshotStore.saveSnapshot(
                    context = getApplication(),
                    userId = activeUserId,
                    reason = VaultSnapshotReason.CLOUD_PREVIOUS,
                    source = "CLOUD",
                    payload = downloaded.payload,
                    payloadHash = downloaded.payloadHash,
                    compressedBytes = downloaded.compressedBytes,
                    itemsCount = decodedCloud.totalItemCount,
                    linksCount = decodedCloud.links.size,
                    actorsCount = decodedCloud.actors.size,
                    studiosCount = decodedCloud.studios.size,
                    savedScenesCount = decodedCloud.savedCatalogScenes.size,
                    historyCount = decodedCloud.historyScenes.size,
                    createdAtMs = downloaded.updatedAtEpochMs.takeIf { it > 0L } ?: System.currentTimeMillis()
                )

                val mergeRes = smartMergeRemoteBackupIntoLocal(
                    remoteData = decodedCloud,
                    preferCloudSettingsWhenLocalUnchanged = (localRealItems == 0),
                    stripUntouchedSampleDataWhenRemoteHasRealData = (localRealItems == 0)
                )

                val now = System.currentTimeMillis()
                val updatedSnaps = VaultSnapshotStore.loadForUser(getApplication(), activeUserId)
                markDbEpochHydratedForUser(supabasePrefs().edit(), activeUserId)
                    .putLong("sb_last_sync_at", now)
                    .putInt("sb_uploaded_compressed_bytes", downloaded.compressedBytes)
                    .putInt("sb_cloud_items_count", decodedCloud.totalItemCount.coerceAtLeast(downloaded.itemsCount))
                    .putString("sb_last_hash", downloaded.payloadHash)
                    .putBoolean("sb_has_pending_local_changes", false)
                    .commit()

                val sizeLabel = com.example.util.CloudBackupCodec.formatByteSize(downloaded.compressedBytes)
                _supabaseSyncState.update {
                    it.copy(
                        isRestoring = false,
                        lastSyncAt = now,
                        uploadedCompressedBytes = downloaded.compressedBytes,
                        cloudItemsCount = decodedCloud.totalItemCount.coerceAtLeast(downloaded.itemsCount),
                        isCloudHydrated = true,
                        isSyncBlockedByProtection = false,
                        protectionBannerMessage = null,
                        pendingConflictPrompt = null,
                        availableSnapshots = updatedSnaps,
                        statusMessage = "Restored & smart-merged ${decodedCloud.totalItemCount} cloud items ($sizeLabel, +${mergeRes.addedFromRemoteCount} added)",
                        isError = false
                    )
                }
            }
        }
    }

    // Ultra-compact URL-Only + GZIP level-9 backup export (valid JSON envelope: {"gv":4,"h":"...","gz":"..."})
    suspend fun exportDataJson(): String = withContext(Dispatchers.IO) {
        val result = buildCompressedBackup()
        result.payload
    }

    // Raw binary GZIP backup export (eliminates +33% Base64 encoding overhead for local export files)
    suspend fun exportDataBytes(): ByteArray = withContext(Dispatchers.IO) {
        val links = repository.allLinks.first()
        val actors = repository.allActors.first()
        val studios = repository.allStudios.first()
        val bookmarks = bookmarkedIds.value
        val savedScenes = _savedCatalogScenes.value
        val watchedHistory = _historyScenes.value
        val savedCreators = _savedOnlyhavenCreators.value
        val savedPosts = _savedOnlyhavenPosts.value
        val savedPawchiveCreators = _savedPawchiveCreators.value
        val savedPawchivePosts = _savedPawchivePosts.value
        val savedKanimeItems = _savedKanimeItems.value
        val savedManhwaItems = _savedManhwaItems.value
        val currentSett = repository.settings.first() ?: settings.value
        com.example.util.CloudBackupCodec.encodeToGzipBytes(
            links = links,
            actors = actors,
            studios = studios,
            bookmarkedIds = bookmarks,
            savedCatalogScenes = savedScenes,
            settings = currentSett,
            historyScenes = watchedHistory,
            savedOnlyhavenCreators = savedCreators,
            savedOnlyhavenPosts = savedPosts,
            savedPawchiveCreators = savedPawchiveCreators,
            savedPawchivePosts = savedPawchivePosts,
            savedKanimeItems = savedKanimeItems,
            uiPrefs = captureCurrentUiPreferences(),
            savedManhwaItems = savedManhwaItems
        ).gzipBytes
    }

    suspend fun importJsonData(
        jsonString: String,
        triggerAutoSync: Boolean = true
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val decodedResult = com.example.util.CloudBackupCodec.decode(jsonString)
            if (decodedResult.isFailure) {
                return@withContext Result.failure(
                    decodedResult.exceptionOrNull() ?: IllegalArgumentException("Invalid backup format")
                )
            }
            applyImportedDecodedData(decodedResult.getOrThrow(), triggerAutoSync = triggerAutoSync)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        }
    }

    suspend fun importBackupBytes(
        rawBytes: ByteArray,
        triggerAutoSync: Boolean = true
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val decodedResult = com.example.util.CloudBackupCodec.decodeBytes(rawBytes)
            if (decodedResult.isFailure) {
                return@withContext Result.failure(
                    decodedResult.exceptionOrNull() ?: IllegalArgumentException("Invalid or corrupted backup file")
                )
            }
            applyImportedDecodedData(decodedResult.getOrThrow(), triggerAutoSync = triggerAutoSync)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Result.failure(e)
        }
    }

    private suspend fun applyImportedDecodedData(
        data: com.example.util.DecodedBackupData,
        triggerAutoSync: Boolean
    ): Result<Int> {
        if (computeLocalRealUserItemsCount() > 0) {
            runCatching {
                saveLocalSafetySnapshot(
                    reason = VaultSnapshotReason.BEFORE_RESTORE,
                    source = "LOCAL"
                )
            }
        }
        smartMergeRemoteBackupIntoLocal(
            remoteData = data,
            preferCloudSettingsWhenLocalUnchanged = true,
            stripUntouchedSampleDataWhenRemoteHasRealData = false
        )
        if (triggerAutoSync) {
            scheduleAutoCloudSync()
        }
        return Result.success(data.totalItemCount)
    }

    private val sampleDatasetMutex = kotlinx.coroutines.sync.Mutex()
    private val _isProcessingSampleData = MutableStateFlow(false)
    val isProcessingSampleData: StateFlow<Boolean> = _isProcessingSampleData.asStateFlow()

    fun importSampleDataset(onDone: (Int) -> Unit) {
        if (_isProcessingSampleData.value) return
        viewModelScope.launch(Dispatchers.IO) {
            sampleDatasetMutex.withLock {
                _isProcessingSampleData.value = true
                try {
                    repository.runInTransaction {
                        repository.insertActors(com.example.data.util.SampleTestDataset.sampleActors)
                        repository.insertStudios(com.example.data.util.SampleTestDataset.sampleStudios)
                        repository.insertLinks(com.example.data.util.SampleTestDataset.sampleScenes)
                    }
                    scheduleAutoCloudSync()
                    val count = com.example.data.util.SampleTestDataset.sampleScenes.size
                    withContext(Dispatchers.Main) {
                        onDone(count)
                    }
                } finally {
                    _isProcessingSampleData.value = false
                }
            }
        }
    }

    fun clearSampleDataset(onDone: (Int) -> Unit) {
        if (_isProcessingSampleData.value) return
        viewModelScope.launch(Dispatchers.IO) {
            sampleDatasetMutex.withLock {
                _isProcessingSampleData.value = true
                try {
                    val sceneIds = com.example.data.util.SampleTestDataset.sampleSceneIds
                    var count = 0
                    repository.runInTransaction {
                        sceneIds.forEach { id ->
                            repository.deleteLinkById(id)
                            count++
                        }
                    }
                    var savedChanged = false
                    updateSavedCatalogScenesLocked { current ->
                        val cleaned = current.filterNot { it.id in sceneIds }
                        savedChanged = cleaned.size != current.size
                        cleaned
                    }
                    if (savedChanged) {
                        awaitAndPersistLatestSavedCatalogScenes()
                    }
                    getApplication<Application>()
                        .getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean("sample_dataset_seeded_once", true)
                        .commit()
                    scheduleAutoCloudSync()
                    withContext(Dispatchers.Main) {
                        onDone(count)
                    }
                } finally {
                    _isProcessingSampleData.value = false
                }
            }
        }
    }

    // Torrent Magnet Fetching
    private val _isFetchingMagnet = MutableStateFlow(false)
    val isFetchingMagnet: StateFlow<Boolean> = _isFetchingMagnet.asStateFlow()

    private var fetchMagnetJob: Job? = null

    fun cancelMagnetFetch() {
        fetchMagnetJob?.cancel()
        _isFetchingMagnet.value = false
    }

    private suspend fun fetchMagnetInternal(
        title: String,
        selectedActors: List<ActorEntity>,
        selectedStudios: List<StudioEntity>,
        assignedDate: Long?,
        urlHD: String = "",
        url4K: String = ""
    ): com.example.network.torrent.TorrentSearchResult? {
        val cleanTitle = com.example.network.torrent.QueryBuilder.cleanTitle(title)
        val javMatch = com.example.network.torrent.QueryBuilder.extractJavMatch(title)

        val directExtractCandidate = listOf(title, urlHD, url4K)
            .firstOrNull { it.contains("xxxclub.to/torrents/details/", ignoreCase = true) }

        if (directExtractCandidate == null &&
            selectedActors.isEmpty() &&
            selectedStudios.isEmpty() &&
            assignedDate == null &&
            cleanTitle.isBlank() &&
            javMatch == null
        ) return null

        // Step 1: Direct extract shortcut
        if (directExtractCandidate != null) {
            val directUrlMatch = XXXCLUB_DIRECT_URL_REGEX
                .find(directExtractCandidate)?.value ?: directExtractCandidate
            val directRes = com.example.network.torrent.TorrentScraper.directExtract(directUrlMatch, getApplication())
            if (directRes != null && directRes.hasResult) return directRes
        }

        // Step 2: JAV mode
        if (javMatch != null) {
            val sukebeiRes = com.example.network.torrent.TorrentScraper.searchSukebei(javMatch, getApplication())
            return if (sukebeiRes.hasResult) sukebeiRes else null
        }

        // Step 3: XXXClub smart search (western)
        val actorNames = selectedActors.map { it.name }
        val studioNames = selectedStudios.map { it.name }
        val dateStr = com.example.network.torrent.DatePatterns.formatDateStr(assignedDate)
        val datePatterns = com.example.network.torrent.DatePatterns.generatePatterns(
            dateStr = dateStr,
            targetDateMs = assignedDate
        )
        val queries = com.example.network.torrent.QueryBuilder.buildCascadeQueries(
            title = title,
            actors = actorNames,
            studios = studioNames,
            dateStr = dateStr,
            extraSearchText = "$urlHD $url4K".trim()
        )

        val searchRes = com.example.network.torrent.TorrentScraper.executeQueriesLoop(
            queries = queries,
            datePatterns = datePatterns,
            studios = studioNames,
            actors = actorNames,
            context = getApplication()
        )

        return if (searchRes != null && searchRes.hasResult) searchRes else null
    }

    fun fetchMagnet(
        title: String,
        selectedActors: List<ActorEntity>,
        selectedStudios: List<StudioEntity>,
        assignedDate: Long?,
        urlHD: String,
        url4K: String,
        onSuccess: (com.example.network.torrent.TorrentSearchResult) -> Unit,
        onNoResult: () -> Unit,
        onError: (String) -> Unit
    ) {
        fetchMagnetJob?.cancel()

        val cleanTitle = com.example.network.torrent.QueryBuilder.cleanTitle(title)
        val javMatch = com.example.network.torrent.QueryBuilder.extractJavMatch(title)
        val directExtractCandidate = listOf(title, urlHD, url4K)
            .firstOrNull { it.contains("xxxclub.to/torrents/details/", ignoreCase = true) }

        if (directExtractCandidate == null &&
            selectedActors.isEmpty() &&
            selectedStudios.isEmpty() &&
            assignedDate == null &&
            cleanTitle.isBlank() &&
            javMatch == null
        ) {
            onError("Please select a studio, actor, date, or enter a title to search")
            return
        }

        fetchMagnetJob = viewModelScope.launch(Dispatchers.IO) {
            _isFetchingMagnet.value = true
            try {
                val res = fetchMagnetInternal(
                    title = title,
                    selectedActors = selectedActors,
                    selectedStudios = selectedStudios,
                    assignedDate = assignedDate,
                    urlHD = urlHD,
                    url4K = url4K
                )
                withContext(Dispatchers.Main) {
                    if (res != null && res.hasResult) {
                        onSuccess(res)
                    } else {
                        onNoResult()
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                withContext(Dispatchers.Main) {
                    onError("Torrent search failed: ${e.message}")
                }
            } finally {
                _isFetchingMagnet.value = false
            }
        }
    }

    data class CapturedPornhubFormMetadata(
        val title: String?,
        val coverUrl: String?,
        val assignedDateMillis: Long?,
        val firstActorId: String?,
        val firstActorName: String?,
        val studioId: String?,
        val studioName: String = "PornHub"
    )

    fun capturePornhubSceneMetadata(
        url: String,
        onSuccess: (CapturedPornhubFormMetadata) -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val isXhamster = com.example.network.XhamsterScraper.isXhamsterUrl(url)
            val sourceLabel = if (isXhamster) "xHamster" else "PornHub"
            try {
                val meta = if (isXhamster) {
                    com.example.network.XhamsterScraper.extractMetadata(url)
                } else {
                    VideoResolvers.extractPornhubMetadata(url)
                }
                if (meta == null || (meta.title.isNullOrBlank() && meta.coverUrl.isNullOrBlank())) {
                    withContext(Dispatchers.Main) {
                        onError("Could not extract metadata from this $sourceLabel link.")
                    }
                    return@launch
                }

                val targetStudioName = meta.studioName.ifBlank { sourceLabel }
                val cleanPerformerName = meta.firstPerformerName?.trim()?.takeIf { it.isNotBlank() }

                // Link only studios/actors already saved by the user; never auto-insert on scene capture
                val currentStudios = repository.allStudios.first()
                val currentActors = repository.allActors.first()
                val resolvedLinks = com.example.data.util.SceneSavePolicy.resolveExistingActorAndStudioForCapture(
                    targetStudioName = targetStudioName,
                    firstPerformerName = cleanPerformerName,
                    existingStudios = currentStudios,
                    existingActors = currentActors
                )

                val result = CapturedPornhubFormMetadata(
                    title = meta.title,
                    coverUrl = meta.coverUrl,
                    assignedDateMillis = meta.uploadDateMillis,
                    firstActorId = resolvedLinks.existingActorId,
                    firstActorName = cleanPerformerName,
                    studioId = resolvedLinks.existingStudioId,
                    studioName = targetStudioName
                )
                withContext(Dispatchers.Main) {
                    onSuccess(result)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                withContext(Dispatchers.Main) {
                    onError("Failed to capture $sourceLabel metadata: ${e.message ?: "Network error"}")
                }
            }
        }
    }

    // Onlyhaven State & Pagination (Creators + Posts)
    private val _onlyhavenActiveTab = MutableStateFlow(0) // 0 = Creators, 1 = Posts
    val onlyhavenActiveTab: StateFlow<Int> = _onlyhavenActiveTab.asStateFlow()

    private val _onlyhavenCreators = MutableStateFlow<List<OnlyhavenCreator>>(emptyList())
    val onlyhavenCreators: StateFlow<List<OnlyhavenCreator>> = _onlyhavenCreators.asStateFlow()

    private val _onlyhavenSearchQuery = MutableStateFlow("")
    val onlyhavenSearchQuery: StateFlow<String> = _onlyhavenSearchQuery.asStateFlow()

    private val _isOnlyhavenLoading = MutableStateFlow(false)
    val isOnlyhavenLoading: StateFlow<Boolean> = _isOnlyhavenLoading.asStateFlow()

    private val _isOnlyhavenLoadingMore = MutableStateFlow(false)
    val isOnlyhavenLoadingMore: StateFlow<Boolean> = _isOnlyhavenLoadingMore.asStateFlow()

    private val _onlyhavenCanLoadMore = MutableStateFlow(true)
    val onlyhavenCanLoadMore: StateFlow<Boolean> = _onlyhavenCanLoadMore.asStateFlow()

    private val _onlyhavenCurrentPage = MutableStateFlow(1)
    val onlyhavenCurrentPage: StateFlow<Int> = _onlyhavenCurrentPage.asStateFlow()

    private val _onlyhavenErrorMessage = MutableStateFlow<String?>(null)
    val onlyhavenErrorMessage: StateFlow<String?> = _onlyhavenErrorMessage.asStateFlow()

    private val _onlyhavenSortMode = MutableStateFlow(OnlyhavenSortMode.POPULARITY)
    val onlyhavenSortMode: StateFlow<OnlyhavenSortMode> = _onlyhavenSortMode.asStateFlow()

    private val _onlyhavenCreatorServiceFilter = MutableStateFlow(OnlyhavenServiceFilter.ALL)
    val onlyhavenCreatorServiceFilter: StateFlow<OnlyhavenServiceFilter> = _onlyhavenCreatorServiceFilter.asStateFlow()

    private val _onlyhavenCreatorGenderFilter = MutableStateFlow(OnlyhavenGenderFilter.WOMAN)
    val onlyhavenCreatorGenderFilter: StateFlow<OnlyhavenGenderFilter> = _onlyhavenCreatorGenderFilter.asStateFlow()

    private val onlyhavenCreatorsGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private var onlyhavenSearchJob: Job? = null

    // Onlyhaven Posts Tab State & Pagination
    private val _onlyhavenPosts = MutableStateFlow<List<OnlyhavenGlobalPost>>(emptyList())
    val onlyhavenPosts: StateFlow<List<OnlyhavenGlobalPost>> = _onlyhavenPosts.asStateFlow()

    private val _onlyhavenPostSearchQuery = MutableStateFlow("")
    val onlyhavenPostSearchQuery: StateFlow<String> = _onlyhavenPostSearchQuery.asStateFlow()

    private val _isOnlyhavenPostsLoading = MutableStateFlow(false)
    val isOnlyhavenPostsLoading: StateFlow<Boolean> = _isOnlyhavenPostsLoading.asStateFlow()

    private val _isOnlyhavenPostsLoadingMore = MutableStateFlow(false)
    val isOnlyhavenPostsLoadingMore: StateFlow<Boolean> = _isOnlyhavenPostsLoadingMore.asStateFlow()

    private val _onlyhavenPostsCanLoadMore = MutableStateFlow(true)
    val onlyhavenPostsCanLoadMore: StateFlow<Boolean> = _onlyhavenPostsCanLoadMore.asStateFlow()

    private val _onlyhavenPostsCurrentPage = MutableStateFlow(1)
    val onlyhavenPostsCurrentPage: StateFlow<Int> = _onlyhavenPostsCurrentPage.asStateFlow()

    private val _onlyhavenPostsErrorMessage = MutableStateFlow<String?>(null)
    val onlyhavenPostsErrorMessage: StateFlow<String?> = _onlyhavenPostsErrorMessage.asStateFlow()

    private val _onlyhavenPostSortMode = MutableStateFlow(OnlyhavenCreatorPostSortMode.MOST_RECENT)
    val onlyhavenPostSortMode: StateFlow<OnlyhavenCreatorPostSortMode> = _onlyhavenPostSortMode.asStateFlow()

    private val _onlyhavenPostServiceFilter = MutableStateFlow(OnlyhavenServiceFilter.ALL)
    val onlyhavenPostServiceFilter: StateFlow<OnlyhavenServiceFilter> = _onlyhavenPostServiceFilter.asStateFlow()

    private val _onlyhavenPostGenderFilter = MutableStateFlow(OnlyhavenGenderFilter.WOMAN)
    val onlyhavenPostGenderFilter: StateFlow<OnlyhavenGenderFilter> = _onlyhavenPostGenderFilter.asStateFlow()

    private val _onlyhavenPostMediaFilter = MutableStateFlow(OnlyhavenPostMediaFilter.ALL)
    val onlyhavenPostMediaFilter: StateFlow<OnlyhavenPostMediaFilter> = _onlyhavenPostMediaFilter.asStateFlow()

    private val _onlyhavenPostGridColumns = MutableStateFlow(
        getApplication<Application>()
            .getSharedPreferences("onlyhaven_saved_posts_prefs", Context.MODE_PRIVATE)
            .getInt("onlyhaven_posts_grid_columns", 3)
            .coerceIn(2, 4)
    )
    val onlyhavenPostGridColumns: StateFlow<Int> = _onlyhavenPostGridColumns.asStateFlow()

    private val onlyhavenPostsGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private var onlyhavenPostsJob: Job? = null

    fun setOnlyhavenActiveTab(tab: Int) {
        val coerced = tab.coerceIn(0, 1)
        _onlyhavenActiveTab.value = coerced
        if (coerced == 1 && _onlyhavenPosts.value.isEmpty() && !_isOnlyhavenPostsLoading.value) {
            loadOnlyhavenPosts(page = 1, append = false)
        }
    }

    fun setOnlyhavenSortMode(sortMode: OnlyhavenSortMode) {
        if (_onlyhavenSortMode.value != sortMode) {
            _onlyhavenSortMode.value = sortMode
            _onlyhavenCreators.value = emptyList()
            loadOnlyhavenCreators(
                query = _onlyhavenSearchQuery.value,
                sort = sortMode.apiValue,
                service = _onlyhavenCreatorServiceFilter.value.apiValue,
                gender = _onlyhavenCreatorGenderFilter.value.apiValue,
                page = 1,
                append = false
            )
        }
    }

    fun setOnlyhavenCreatorServiceFilter(filter: OnlyhavenServiceFilter) {
        if (_onlyhavenCreatorServiceFilter.value != filter) {
            _onlyhavenCreatorServiceFilter.value = filter
            _onlyhavenCreators.value = emptyList()
            loadOnlyhavenCreators(
                query = _onlyhavenSearchQuery.value,
                sort = _onlyhavenSortMode.value.apiValue,
                service = filter.apiValue,
                gender = _onlyhavenCreatorGenderFilter.value.apiValue,
                page = 1,
                append = false
            )
        }
    }

    fun setOnlyhavenCreatorGenderFilter(filter: OnlyhavenGenderFilter) {
        if (_onlyhavenCreatorGenderFilter.value != filter) {
            _onlyhavenCreatorGenderFilter.value = filter
            _onlyhavenCreators.value = emptyList()
            loadOnlyhavenCreators(
                query = _onlyhavenSearchQuery.value,
                sort = _onlyhavenSortMode.value.apiValue,
                service = _onlyhavenCreatorServiceFilter.value.apiValue,
                gender = filter.apiValue,
                page = 1,
                append = false
            )
        }
    }

    fun resetOnlyhavenCreatorsFilters() {
        val changed = _onlyhavenSortMode.value != OnlyhavenSortMode.POPULARITY ||
            _onlyhavenCreatorServiceFilter.value != OnlyhavenServiceFilter.ALL ||
            _onlyhavenCreatorGenderFilter.value != OnlyhavenGenderFilter.WOMAN
        _onlyhavenSortMode.value = OnlyhavenSortMode.POPULARITY
        _onlyhavenCreatorServiceFilter.value = OnlyhavenServiceFilter.ALL
        _onlyhavenCreatorGenderFilter.value = OnlyhavenGenderFilter.WOMAN
        if (changed) {
            _onlyhavenCreators.value = emptyList()
            loadOnlyhavenCreators(page = 1, append = false)
        }
    }

    fun setOnlyhavenSearchQuery(query: String) {
        _onlyhavenSearchQuery.value = query
        loadOnlyhavenCreators(query = query, page = 1, append = false, isUserTyping = true)
    }

    fun loadOnlyhavenCreators(
        query: String = _onlyhavenSearchQuery.value,
        sort: String = _onlyhavenSortMode.value.apiValue,
        service: String = _onlyhavenCreatorServiceFilter.value.apiValue,
        gender: String = _onlyhavenCreatorGenderFilter.value.apiValue,
        page: Int = 1,
        append: Boolean = false,
        isUserTyping: Boolean = false
    ) {
        if (append && (_isOnlyhavenLoading.value || _isOnlyhavenLoadingMore.value || !_onlyhavenCanLoadMore.value || onlyhavenSearchJob?.isActive == true)) {
            return
        }
        val myGeneration = if (!append) {
            onlyhavenSearchJob?.cancel()
            _isOnlyhavenLoadingMore.value = false
            onlyhavenCreatorsGeneration.incrementAndGet()
        } else {
            _isOnlyhavenLoadingMore.value = true
            onlyhavenCreatorsGeneration.get()
        }
        val launchedJob = viewModelScope.launch(Dispatchers.IO) {
            val currentJob = kotlin.coroutines.coroutineContext[Job]
            if (isUserTyping && query.isNotBlank()) {
                delay(350L) // Debounce rapid keystrokes
            }
            if (myGeneration != onlyhavenCreatorsGeneration.get()) return@launch
            if (append) {
                _isOnlyhavenLoadingMore.value = true
            } else {
                _isOnlyhavenLoading.value = true
                _onlyhavenErrorMessage.value = null
            }

            try {
                val results = OnlyhavenScraper.getCreators(
                    page = page,
                    query = query,
                    sort = sort,
                    gender = gender,
                    service = service
                )
                if (myGeneration != onlyhavenCreatorsGeneration.get()) return@launch
                if (append) {
                    val existingIds = _onlyhavenCreators.value.map { "${it.service}_${it.id}" }.toSet()
                    val newUnique = results.filter { "${it.service}_${it.id}" !in existingIds }
                    _onlyhavenCreators.value = _onlyhavenCreators.value + newUnique
                    _onlyhavenCanLoadMore.value = newUnique.isNotEmpty()
                } else {
                    _onlyhavenCreators.value = results
                    _onlyhavenCanLoadMore.value = results.isNotEmpty()
                }
                _onlyhavenCurrentPage.value = page
                _onlyhavenErrorMessage.value = null
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (myGeneration != onlyhavenCreatorsGeneration.get()) return@launch
                android.util.Log.e("MainViewModel", "Error fetching Onlyhaven creators", e)
                if (!append) {
                    _onlyhavenErrorMessage.value = e.message ?: "Failed to connect to Onlyhaven"
                }
            } finally {
                if (myGeneration == onlyhavenCreatorsGeneration.get() && onlyhavenSearchJob === currentJob) {
                    _isOnlyhavenLoading.value = false
                    _isOnlyhavenLoadingMore.value = false
                }
            }
        }
        onlyhavenSearchJob = launchedJob
    }

    fun setOnlyhavenPostGridColumns(columns: Int) {
        val coerced = columns.coerceIn(2, 4)
        if (_onlyhavenPostGridColumns.value != coerced) {
            _onlyhavenPostGridColumns.value = coerced
            getApplication<Application>()
                .getSharedPreferences("onlyhaven_saved_posts_prefs", Context.MODE_PRIVATE)
                .edit()
                .putInt("onlyhaven_posts_grid_columns", coerced)
                .apply()
        }
    }

    fun setOnlyhavenPostSortMode(sortMode: OnlyhavenCreatorPostSortMode) {
        if (_onlyhavenPostSortMode.value != sortMode) {
            _onlyhavenPostSortMode.value = sortMode
            _onlyhavenPosts.value = emptyList()
            loadOnlyhavenPosts(page = 1, append = false)
        }
    }

    fun setOnlyhavenPostServiceFilter(filter: OnlyhavenServiceFilter) {
        if (_onlyhavenPostServiceFilter.value != filter) {
            _onlyhavenPostServiceFilter.value = filter
            _onlyhavenPosts.value = emptyList()
            loadOnlyhavenPosts(page = 1, append = false)
        }
    }

    fun setOnlyhavenPostGenderFilter(filter: OnlyhavenGenderFilter) {
        if (_onlyhavenPostGenderFilter.value != filter) {
            _onlyhavenPostGenderFilter.value = filter
            _onlyhavenPosts.value = emptyList()
            loadOnlyhavenPosts(page = 1, append = false)
        }
    }

    fun setOnlyhavenPostMediaFilter(filter: OnlyhavenPostMediaFilter) {
        if (_onlyhavenPostMediaFilter.value != filter) {
            _onlyhavenPostMediaFilter.value = filter
            _onlyhavenPosts.value = emptyList()
            loadOnlyhavenPosts(page = 1, append = false)
        }
    }

    fun resetOnlyhavenPostsFilters() {
        val changed = _onlyhavenPostSortMode.value != OnlyhavenCreatorPostSortMode.MOST_RECENT ||
            _onlyhavenPostServiceFilter.value != OnlyhavenServiceFilter.ALL ||
            _onlyhavenPostGenderFilter.value != OnlyhavenGenderFilter.WOMAN ||
            _onlyhavenPostMediaFilter.value != OnlyhavenPostMediaFilter.ALL
        _onlyhavenPostSortMode.value = OnlyhavenCreatorPostSortMode.MOST_RECENT
        _onlyhavenPostServiceFilter.value = OnlyhavenServiceFilter.ALL
        _onlyhavenPostGenderFilter.value = OnlyhavenGenderFilter.WOMAN
        _onlyhavenPostMediaFilter.value = OnlyhavenPostMediaFilter.ALL
        setOnlyhavenPostGridColumns(3)
        if (changed) {
            _onlyhavenPosts.value = emptyList()
            loadOnlyhavenPosts(page = 1, append = false)
        }
    }

    fun setOnlyhavenPostSearchQuery(query: String) {
        _onlyhavenPostSearchQuery.value = query
        loadOnlyhavenPosts(query = query, page = 1, append = false, isUserTyping = true)
    }

    fun loadOnlyhavenPosts(
        query: String = _onlyhavenPostSearchQuery.value,
        sort: String = _onlyhavenPostSortMode.value.apiValue,
        service: String = _onlyhavenPostServiceFilter.value.apiValue,
        gender: String = _onlyhavenPostGenderFilter.value.apiValue,
        media: String = _onlyhavenPostMediaFilter.value.apiValue,
        page: Int = 1,
        append: Boolean = false,
        isUserTyping: Boolean = false
    ) {
        if (append && (_isOnlyhavenPostsLoading.value || _isOnlyhavenPostsLoadingMore.value || !_onlyhavenPostsCanLoadMore.value || onlyhavenPostsJob?.isActive == true)) {
            return
        }
        val myGeneration = if (!append) {
            onlyhavenPostsJob?.cancel()
            _isOnlyhavenPostsLoadingMore.value = false
            onlyhavenPostsGeneration.incrementAndGet()
        } else {
            _isOnlyhavenPostsLoadingMore.value = true
            onlyhavenPostsGeneration.get()
        }
        val launchedJob = viewModelScope.launch(Dispatchers.IO) {
            val currentJob = kotlin.coroutines.coroutineContext[Job]
            if (isUserTyping && query.isNotBlank()) {
                delay(350L)
            }
            if (myGeneration != onlyhavenPostsGeneration.get()) return@launch
            if (append) {
                _isOnlyhavenPostsLoadingMore.value = true
            } else {
                _isOnlyhavenPostsLoading.value = true
                _onlyhavenPostsErrorMessage.value = null
            }

            try {
                val results = OnlyhavenScraper.getGlobalPosts(
                    page = page,
                    limit = 40,
                    query = query,
                    sort = sort,
                    service = service,
                    gender = gender,
                    media = media
                )
                if (myGeneration != onlyhavenPostsGeneration.get()) return@launch
                if (append) {
                    val existingKeys = _onlyhavenPosts.value.map { "${it.creatorService}_${it.postId}_${it.mediaItem.sha256}" }.toSet()
                    val newUnique = results.filter { "${it.creatorService}_${it.postId}_${it.mediaItem.sha256}" !in existingKeys }
                    _onlyhavenPosts.value = _onlyhavenPosts.value + newUnique
                    _onlyhavenPostsCanLoadMore.value = newUnique.isNotEmpty()
                } else {
                    _onlyhavenPosts.value = results
                    _onlyhavenPostsCanLoadMore.value = results.isNotEmpty()
                }
                _onlyhavenPostsCurrentPage.value = page
                _onlyhavenPostsErrorMessage.value = null
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (myGeneration != onlyhavenPostsGeneration.get()) return@launch
                android.util.Log.e("MainViewModel", "Error fetching Onlyhaven posts", e)
                if (!append) {
                    _onlyhavenPostsErrorMessage.value = e.message ?: "Failed to load Onlyhaven posts"
                }
            } finally {
                if (myGeneration == onlyhavenPostsGeneration.get() && onlyhavenPostsJob === currentJob) {
                    _isOnlyhavenPostsLoading.value = false
                    _isOnlyhavenPostsLoadingMore.value = false
                }
            }
        }
        onlyhavenPostsJob = launchedJob
    }

    data class OnlyhavenCreatorCacheEntry(
        val creator: OnlyhavenCreator,
        val mediaItems: List<OnlyhavenMediaItem>,
        val currentPage: Int = 1,
        val canLoadMore: Boolean = true
    )

    // Bounded LRU cache for Onlyhaven Creator Details so rotating or navigating back/forth is instant
    private val onlyhavenCreatorMediaCache = synchronizedLruMap<String, OnlyhavenCreatorCacheEntry>(MAX_ONLYHAVEN_CREATOR_CACHE)

    fun getCachedOnlyhavenCreatorDetails(creatorKey: String): OnlyhavenCreatorCacheEntry? {
        return onlyhavenCreatorMediaCache[creatorKey]
    }

    fun putCachedOnlyhavenCreatorDetails(
        creatorKey: String,
        creator: OnlyhavenCreator,
        mediaItems: List<OnlyhavenMediaItem>,
        currentPage: Int = 1,
        canLoadMore: Boolean = true
    ) {
        onlyhavenCreatorMediaCache[creatorKey] = OnlyhavenCreatorCacheEntry(
            creator = creator,
            mediaItems = mediaItems,
            currentPage = currentPage,
            canLoadMore = canLoadMore
        )
    }

    private fun JSONObject?.optCleanString(key: String, fallback: String = ""): String {
        if (this == null || !has(key) || isNull(key)) return fallback
        val value = optString(key, fallback)
        return if (value.equals("null", ignoreCase = true)) fallback else value
    }

    // Saved Onlyhaven & Pawchive Creators (Independent Stores + Automatic Startup Migration)

    private fun parseCreatorsJsonArray(jsonStr: String?): List<OnlyhavenCreator> {
        if (jsonStr.isNullOrBlank()) return emptyList()
        val jsonArray = JSONArray(jsonStr)
        val list = mutableListOf<OnlyhavenCreator>()
        for (i in 0 until jsonArray.length()) {
            val obj = jsonArray.optJSONObject(i) ?: continue
            list.add(
                OnlyhavenCreator(
                    id = obj.optCleanString("id"),
                    name = obj.optCleanString("name"),
                    displayName = obj.optCleanString("displayName"),
                    service = obj.optCleanString("service"),
                    profileUrl = obj.optCleanString("profileUrl"),
                    avatarUrl = obj.optCleanString("avatarUrl"),
                    headerUrl = obj.optCleanString("headerUrl"),
                    postCount = obj.optInt("postCount", 0),
                    videoCount = obj.optInt("videoCount", 0),
                    imageCount = obj.optInt("imageCount", 0),
                    favoritedCount = obj.optInt("favoritedCount", 0),
                    savedAt = obj.optLong("savedAt", System.currentTimeMillis() - i * 1000L)
                )
            )
        }
        return list
    }

    private fun serializeCreatorsJsonArray(list: List<OnlyhavenCreator>): String {
        val jsonArray = JSONArray()
        for (c in list) {
            val obj = JSONObject()
            obj.put("id", c.id)
            obj.put("name", c.name)
            obj.put("displayName", c.displayName)
            obj.put("service", c.service)
            obj.put("profileUrl", c.profileUrl)
            obj.put("avatarUrl", c.avatarUrl)
            obj.put("headerUrl", c.headerUrl)
            obj.put("postCount", c.postCount)
            obj.put("videoCount", c.videoCount)
            obj.put("imageCount", c.imageCount)
            obj.put("favoritedCount", c.favoritedCount)
            obj.put("savedAt", c.savedAt)
            jsonArray.put(obj)
        }
        return jsonArray.toString()
    }

    private fun creatorIdentityKey(creator: OnlyhavenCreator): String =
        "${creator.service.lowercase()}_${creator.id.lowercase()}"

    private fun loadSavedOnlyhavenCreators() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val app = getApplication<Application>()
                val ohPrefs = app.getSharedPreferences("onlyhaven_saved_creators_prefs", Context.MODE_PRIVATE)
                val pawPrefs = app.getSharedPreferences("pawchive_saved_creators_prefs", Context.MODE_PRIVATE)

                val rawOnlyhaven = parseCreatorsJsonArray(ohPrefs.getString("saved_creators_json", null))
                val rawPawchive = parseCreatorsJsonArray(pawPrefs.getString("saved_creators_json", null))

                val migratedToPawchive = rawOnlyhaven.filter { com.example.network.PawchiveScraper.isPawchiveCreator(it) }
                val diskOnlyhaven = rawOnlyhaven
                    .filterNot { com.example.network.PawchiveScraper.isPawchiveCreator(it) }
                    .distinctBy { creatorIdentityKey(it) }

                val diskPawchive = (rawPawchive + migratedToPawchive)
                    .distinctBy { creatorIdentityKey(it) }

                val mergedOnlyhaven = synchronized(onlyhavenCreatorsLock) {
                    val preAdded = _savedOnlyhavenCreators.value
                    val combined = (preAdded + diskOnlyhaven.filterNot {
                        creatorIdentityKey(it) in preHydrationRemovedOnlyhavenCreatorKeys
                    }).distinctBy { creatorIdentityKey(it) }
                    preHydrationRemovedOnlyhavenCreatorKeys.clear()
                    _savedOnlyhavenCreators.value = combined
                    _savedCreatorKeys.value = combined.map { "${it.service}_${it.id}" }.toSet()
                    combined
                }

                val mergedPawchive = synchronized(pawchiveCreatorsLock) {
                    val preAdded = _savedPawchiveCreators.value
                    val combined = (preAdded + diskPawchive.filterNot {
                        creatorIdentityKey(it) in preHydrationRemovedPawchiveCreatorKeys
                    }).distinctBy { creatorIdentityKey(it) }
                    preHydrationRemovedPawchiveCreatorKeys.clear()
                    _savedPawchiveCreators.value = combined
                    _savedPawchiveCreatorKeys.value = combined.map { "${it.service}_${it.id}" }.toSet()
                    combined
                }

                if (migratedToPawchive.isNotEmpty()) {
                    persistSavedOnlyhavenCreatorsSync(mergedOnlyhaven)
                    persistSavedPawchiveCreatorsSync(mergedPawchive)
                }
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error loading saved creators", e)
            } finally {
                onlyhavenCreatorsHydratedSignal.complete(Unit)
                pawchiveCreatorsHydratedSignal.complete(Unit)
            }
        }
    }

    private fun persistSavedOnlyhavenCreatorsSync(list: List<OnlyhavenCreator>) {
        synchronized(onlyhavenCreatorsDiskLock) {
            try {
                val prefs = getApplication<Application>().getSharedPreferences("onlyhaven_saved_creators_prefs", Context.MODE_PRIVATE)
                prefs.edit().putString("saved_creators_json", serializeCreatorsJsonArray(list)).commit()
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error saving creators", e)
            }
        }
    }

    private fun persistSavedOnlyhavenCreators() {
        viewModelScope.launch(Dispatchers.IO) {
            onlyhavenCreatorsHydratedSignal.await()
            synchronized(onlyhavenCreatorsDiskLock) {
                val latest = synchronized(onlyhavenCreatorsLock) { _savedOnlyhavenCreators.value }
                persistSavedOnlyhavenCreatorsSync(latest)
            }
        }
    }

    private fun persistSavedPawchiveCreatorsSync(list: List<OnlyhavenCreator>) {
        synchronized(pawchiveCreatorsDiskLock) {
            try {
                val prefs = getApplication<Application>().getSharedPreferences("pawchive_saved_creators_prefs", Context.MODE_PRIVATE)
                prefs.edit().putString("saved_creators_json", serializeCreatorsJsonArray(list)).commit()
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error saving Pawchive creators", e)
            }
        }
    }

    private fun persistSavedPawchiveCreators() {
        viewModelScope.launch(Dispatchers.IO) {
            pawchiveCreatorsHydratedSignal.await()
            synchronized(pawchiveCreatorsDiskLock) {
                val latest = synchronized(pawchiveCreatorsLock) { _savedPawchiveCreators.value }
                persistSavedPawchiveCreatorsSync(latest)
            }
        }
    }

    fun isCreatorSaved(creator: OnlyhavenCreator): Boolean {
        val key = "${creator.service}_${creator.id}"
        return if (com.example.network.PawchiveScraper.isPawchiveCreator(creator)) {
            _savedPawchiveCreatorKeys.value.contains(key) ||
                _savedPawchiveCreators.value.any {
                    it.id == creator.id && it.service.equals(creator.service, ignoreCase = true)
                }
        } else {
            _savedCreatorKeys.value.contains(key) ||
                _savedOnlyhavenCreators.value.any {
                    it.id == creator.id && it.service.equals(creator.service, ignoreCase = true)
                }
        }
    }

    fun toggleSavePawchiveCreator(creator: OnlyhavenCreator) {
        val key = "${creator.service}_${creator.id}"
        val idKey = creatorIdentityKey(creator)
        val addedEntry: OnlyhavenCreator? = synchronized(pawchiveCreatorsLock) {
            val current = _savedPawchiveCreators.value
            val exists = current.any {
                "${it.service}_${it.id}" == key ||
                    (it.id == creator.id && it.service.equals(creator.service, ignoreCase = true))
            }
            val added = if (!exists) creator.copy(savedAt = System.currentTimeMillis()) else null
            if (!pawchiveCreatorsHydratedSignal.isCompleted) {
                if (exists) {
                    preHydrationRemovedPawchiveCreatorKeys.add(idKey)
                } else {
                    preHydrationRemovedPawchiveCreatorKeys.remove(idKey)
                }
            }
            val updated = if (exists) {
                current.filterNot {
                    "${it.service}_${it.id}" == key ||
                        (it.id == creator.id && it.service.equals(creator.service, ignoreCase = true))
                }
            } else {
                listOf(added!!) + current
            }
            _savedPawchiveCreators.value = updated
            _savedPawchiveCreatorKeys.value = updated.map { "${it.service}_${it.id}" }.toSet()
            added
        }
        persistSavedPawchiveCreators()

        if (addedEntry != null) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    com.example.notifications.NotificationSyncEngine.syncSingleOnlyhavenCreator(
                        context = getApplication(),
                        creator = addedEntry
                    )
                }
            }
        }

        scheduleAutoCloudSync()
    }

    fun toggleSaveOnlyhavenCreator(creator: OnlyhavenCreator) {
        if (com.example.network.PawchiveScraper.isPawchiveCreator(creator)) {
            toggleSavePawchiveCreator(creator)
            return
        }
        val key = "${creator.service}_${creator.id}"
        val idKey = creatorIdentityKey(creator)
        val addedEntry: OnlyhavenCreator? = synchronized(onlyhavenCreatorsLock) {
            val current = _savedOnlyhavenCreators.value
            val exists = current.any {
                "${it.service}_${it.id}" == key ||
                    (it.id == creator.id && it.service.equals(creator.service, ignoreCase = true))
            }
            val added = if (!exists) creator.copy(savedAt = System.currentTimeMillis()) else null
            if (!onlyhavenCreatorsHydratedSignal.isCompleted) {
                if (exists) {
                    preHydrationRemovedOnlyhavenCreatorKeys.add(idKey)
                } else {
                    preHydrationRemovedOnlyhavenCreatorKeys.remove(idKey)
                }
            }
            val updated = if (exists) {
                current.filterNot {
                    "${it.service}_${it.id}" == key ||
                        (it.id == creator.id && it.service.equals(creator.service, ignoreCase = true))
                }
            } else {
                listOf(added!!) + current
            }
            _savedOnlyhavenCreators.value = updated
            _savedCreatorKeys.value = updated.map { "${it.service}_${it.id}" }.toSet()
            added
        }
        persistSavedOnlyhavenCreators()

        if (addedEntry != null) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    com.example.notifications.NotificationSyncEngine.syncSingleOnlyhavenCreator(
                        context = getApplication(),
                        creator = addedEntry
                    )
                }
            }
        }

        scheduleAutoCloudSync()
    }

    private fun buildSavedPostKeys(posts: List<OnlyhavenSavedPost>): Set<String> =
        posts.flatMap { post ->
            val s = post.creatorService
            val pid = post.mediaItem.postId.ifEmpty { post.mediaItem.id }
            val id = post.mediaItem.id
            listOfNotNull(
                if (s.isNotEmpty()) "${s}_$pid" else null,
                pid,
                id,
                if (s.isNotEmpty()) "${s}_$id" else null,
                post.id
            )
        }.toSet()

    private fun parseSavedPostsJsonArray(jsonStr: String?): List<OnlyhavenSavedPost> {
        if (jsonStr.isNullOrBlank()) return emptyList()
        val jsonArray = JSONArray(jsonStr)
        val list = mutableListOf<OnlyhavenSavedPost>()
        for (i in 0 until jsonArray.length()) {
            val obj = jsonArray.optJSONObject(i) ?: continue
            val mediaObj = obj.optJSONObject("mediaItem") ?: continue
            val mediaItem = jsonToMediaItem(mediaObj)
            list.add(
                OnlyhavenSavedPost(
                    id = obj.optCleanString("id", mediaItem.id).ifEmpty { mediaItem.id },
                    mediaItem = mediaItem,
                    creatorId = obj.optCleanString("creatorId"),
                    creatorName = obj.optCleanString("creatorName"),
                    creatorDisplayName = obj.optCleanString("creatorDisplayName"),
                    creatorService = obj.optCleanString("creatorService"),
                    creatorAvatarUrl = obj.optCleanString("creatorAvatarUrl"),
                    savedAt = obj.optLong("savedAt", System.currentTimeMillis())
                )
            )
        }
        return list
    }

    private fun serializeSavedPostsJsonArray(list: List<OnlyhavenSavedPost>): String {
        val jsonArray = JSONArray()
        for (p in list) {
            val obj = JSONObject()
            obj.put("id", p.id)
            obj.put("creatorId", p.creatorId)
            obj.put("creatorName", p.creatorName)
            obj.put("creatorDisplayName", p.creatorDisplayName)
            obj.put("creatorService", p.creatorService)
            obj.put("creatorAvatarUrl", p.creatorAvatarUrl)
            obj.put("savedAt", p.savedAt)
            obj.put("mediaItem", mediaItemToJson(p.mediaItem))
            jsonArray.put(obj)
        }
        return jsonArray.toString()
    }

    private fun savedPostIdentityKey(p: OnlyhavenSavedPost): String {
        val s = p.creatorService.lowercase()
        val pid = p.mediaItem.postId.ifEmpty { p.mediaItem.id }.lowercase()
        return if (s.isNotEmpty()) "${s}_$pid" else pid.ifEmpty { p.id.lowercase() }
    }

    private fun doesSavedPostMatch(entry: OnlyhavenSavedPost, targetKey: String, postId: String): Boolean {
        val s = entry.creatorService
        val pid = entry.mediaItem.postId.ifEmpty { entry.mediaItem.id }
        val k = if (s.isNotEmpty()) "${s}_$pid" else pid
        return k.equals(targetKey, ignoreCase = true) ||
            pid.equals(postId, ignoreCase = true) ||
            entry.id.equals(targetKey, ignoreCase = true) ||
            entry.id.equals(postId, ignoreCase = true)
    }

    private fun loadSavedOnlyhavenPosts() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val app = getApplication<Application>()
                val ohPrefs = app.getSharedPreferences("onlyhaven_saved_posts_prefs", Context.MODE_PRIVATE)
                val pawPrefs = app.getSharedPreferences("pawchive_saved_posts_prefs", Context.MODE_PRIVATE)

                val rawOnlyhaven = parseSavedPostsJsonArray(ohPrefs.getString("saved_posts_json", null))
                val rawPawchive = parseSavedPostsJsonArray(pawPrefs.getString("saved_posts_json", null))

                val migratedToPawchive = rawOnlyhaven.filter { com.example.network.PawchiveScraper.isPawchiveSavedPost(it) }
                val diskOnlyhaven = rawOnlyhaven
                    .filterNot { com.example.network.PawchiveScraper.isPawchiveSavedPost(it) }
                    .distinctBy { savedPostIdentityKey(it) }

                val diskPawchive = (rawPawchive + migratedToPawchive)
                    .distinctBy { savedPostIdentityKey(it) }

                val mergedOnlyhaven = synchronized(onlyhavenPostsLock) {
                    val preAdded = _savedOnlyhavenPosts.value
                    val combined = (preAdded + diskOnlyhaven.filterNot {
                        savedPostIdentityKey(it) in preHydrationRemovedOnlyhavenPostKeys
                    }).distinctBy { savedPostIdentityKey(it) }
                    preHydrationRemovedOnlyhavenPostKeys.clear()
                    _savedOnlyhavenPosts.value = combined
                    _savedPostKeys.value = buildSavedPostKeys(combined)
                    combined
                }

                val mergedPawchive = synchronized(pawchivePostsLock) {
                    val preAdded = _savedPawchivePosts.value
                    val combined = (preAdded + diskPawchive.filterNot {
                        savedPostIdentityKey(it) in preHydrationRemovedPawchivePostKeys
                    }).distinctBy { savedPostIdentityKey(it) }
                    preHydrationRemovedPawchivePostKeys.clear()
                    _savedPawchivePosts.value = combined
                    _savedPawchivePostKeys.value = buildSavedPostKeys(combined)
                    combined
                }

                if (migratedToPawchive.isNotEmpty()) {
                    persistSavedOnlyhavenPostsSync(mergedOnlyhaven)
                    persistSavedPawchivePostsSync(mergedPawchive)
                }
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error loading saved posts", e)
            } finally {
                onlyhavenPostsHydratedSignal.complete(Unit)
                pawchivePostsHydratedSignal.complete(Unit)
            }
        }
    }

    private fun persistSavedOnlyhavenPostsSync(list: List<OnlyhavenSavedPost>) {
        synchronized(onlyhavenPostsDiskLock) {
            try {
                val prefs = getApplication<Application>().getSharedPreferences("onlyhaven_saved_posts_prefs", Context.MODE_PRIVATE)
                prefs.edit().putString("saved_posts_json", serializeSavedPostsJsonArray(list)).commit()
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error saving posts", e)
            }
        }
    }

    private fun persistSavedOnlyhavenPosts() {
        viewModelScope.launch(Dispatchers.IO) {
            onlyhavenPostsHydratedSignal.await()
            synchronized(onlyhavenPostsDiskLock) {
                val latest = synchronized(onlyhavenPostsLock) { _savedOnlyhavenPosts.value }
                persistSavedOnlyhavenPostsSync(latest)
            }
        }
    }

    private fun persistSavedPawchivePostsSync(list: List<OnlyhavenSavedPost>) {
        synchronized(pawchivePostsDiskLock) {
            try {
                val prefs = getApplication<Application>().getSharedPreferences("pawchive_saved_posts_prefs", Context.MODE_PRIVATE)
                prefs.edit().putString("saved_posts_json", serializeSavedPostsJsonArray(list)).commit()
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error saving Pawchive posts", e)
            }
        }
    }

    private fun persistSavedPawchivePosts() {
        viewModelScope.launch(Dispatchers.IO) {
            pawchivePostsHydratedSignal.await()
            synchronized(pawchivePostsDiskLock) {
                val latest = synchronized(pawchivePostsLock) { _savedPawchivePosts.value }
                persistSavedPawchivePostsSync(latest)
            }
        }
    }

    fun toggleSavePawchivePost(mediaItem: OnlyhavenMediaItem, creator: OnlyhavenCreator? = null) {
        val service = creator?.service ?: ""
        val postId = mediaItem.postId.ifEmpty { mediaItem.id }
        val targetKey = if (service.isNotEmpty()) "${service}_$postId" else postId
        val identityKey = if (service.isNotEmpty()) "${service.lowercase()}_${postId.lowercase()}" else postId.lowercase()

        val removedEntries = synchronized(pawchivePostsLock) {
            val current = _savedPawchivePosts.value
            val matched = current.filter { doesSavedPostMatch(it, targetKey, postId) }
            val exists = matched.isNotEmpty()
            if (!pawchivePostsHydratedSignal.isCompleted) {
                if (exists) {
                    preHydrationRemovedPawchivePostKeys.add(identityKey)
                } else {
                    preHydrationRemovedPawchivePostKeys.remove(identityKey)
                }
            }
            val updated = if (exists) {
                current.filterNot { entry -> entry in matched }
            } else {
                val newEntry = OnlyhavenSavedPost(
                    id = targetKey,
                    mediaItem = mediaItem,
                    creatorId = creator?.id ?: "",
                    creatorName = creator?.name ?: "",
                    creatorDisplayName = creator?.displayName ?: creator?.name ?: "",
                    creatorService = creator?.service ?: "",
                    creatorAvatarUrl = creator?.avatarUrl ?: "",
                    savedAt = System.currentTimeMillis()
                )
                listOf(newEntry) + current
            }
            _savedPawchivePosts.value = updated
            _savedPawchivePostKeys.value = buildSavedPostKeys(updated)
            matched
        }
        persistSavedPawchivePosts()

        if (removedEntries.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                removedEntries.forEach { removed ->
                    com.example.network.PawchiveScraper.deletePersistedMediaForSavedPost(
                        context = getApplication(),
                        post = removed
                    )
                }
            }
        } else if (com.example.network.PawchiveScraper.isPawchiveMedia(mediaItem, service)) {
            val creatorId = creator?.id ?: ""
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    val persistedMedia = com.example.network.PawchiveScraper.persistTemporaryMediaForSavedPost(
                        context = getApplication(),
                        mediaItem = mediaItem,
                        service = service,
                        creatorId = creatorId
                    )
                    refreshSavedPawchivePostIfPresent(persistedMedia, creator)
                }
            }
        }

        scheduleAutoCloudSync()
    }

    fun toggleSaveOnlyhavenPost(mediaItem: OnlyhavenMediaItem, creator: OnlyhavenCreator? = null) {
        val service = creator?.service ?: ""
        if (com.example.network.PawchiveScraper.isPawchiveMedia(mediaItem, service)) {
            toggleSavePawchivePost(mediaItem, creator)
            return
        }
        val postId = mediaItem.postId.ifEmpty { mediaItem.id }
        val targetKey = if (service.isNotEmpty()) "${service}_$postId" else postId
        val identityKey = if (service.isNotEmpty()) "${service.lowercase()}_${postId.lowercase()}" else postId.lowercase()

        synchronized(onlyhavenPostsLock) {
            val current = _savedOnlyhavenPosts.value
            val exists = current.any { doesSavedPostMatch(it, targetKey, postId) }
            if (!onlyhavenPostsHydratedSignal.isCompleted) {
                if (exists) {
                    preHydrationRemovedOnlyhavenPostKeys.add(identityKey)
                } else {
                    preHydrationRemovedOnlyhavenPostKeys.remove(identityKey)
                }
            }
            val updated = if (exists) {
                current.filterNot { doesSavedPostMatch(it, targetKey, postId) }
            } else {
                val newEntry = OnlyhavenSavedPost(
                    id = targetKey,
                    mediaItem = mediaItem,
                    creatorId = creator?.id ?: "",
                    creatorName = creator?.name ?: "",
                    creatorDisplayName = creator?.displayName ?: creator?.name ?: "",
                    creatorService = creator?.service ?: "",
                    creatorAvatarUrl = creator?.avatarUrl ?: "",
                    savedAt = System.currentTimeMillis()
                )
                listOf(newEntry) + current
            }
            _savedOnlyhavenPosts.value = updated
            _savedPostKeys.value = buildSavedPostKeys(updated)
        }
        persistSavedOnlyhavenPosts()

        scheduleAutoCloudSync()
    }

    fun refreshSavedPawchivePostIfPresent(
        updatedMediaItem: OnlyhavenMediaItem,
        creator: OnlyhavenCreator? = null
    ) {
        val service = creator?.service ?: ""
        val postId = updatedMediaItem.postId.ifEmpty { updatedMediaItem.id }
        val targetKey = if (service.isNotEmpty()) "${service}_$postId" else postId
        val changed = synchronized(pawchivePostsLock) {
            val current = _savedPawchivePosts.value
            var anyUpdated = false
            val updatedList = current.map { entry ->
                if (doesSavedPostMatch(entry, targetKey, postId)) {
                    anyUpdated = true
                    entry.copy(mediaItem = updatedMediaItem)
                } else {
                    entry
                }
            }
            if (anyUpdated) {
                _savedPawchivePosts.value = updatedList
                _savedPawchivePostKeys.value = buildSavedPostKeys(updatedList)
            }
            anyUpdated
        }
        if (changed) {
            persistSavedPawchivePosts()
        }
    }

    fun refreshSavedOnlyhavenPostIfPresent(
        updatedMediaItem: OnlyhavenMediaItem,
        creator: OnlyhavenCreator? = null
    ) {
        val service = creator?.service ?: ""
        if (com.example.network.PawchiveScraper.isPawchiveMedia(updatedMediaItem, service)) {
            refreshSavedPawchivePostIfPresent(updatedMediaItem, creator)
            return
        }
        val postId = updatedMediaItem.postId.ifEmpty { updatedMediaItem.id }
        val targetKey = if (service.isNotEmpty()) "${service}_$postId" else postId
        val changed = synchronized(onlyhavenPostsLock) {
            val current = _savedOnlyhavenPosts.value
            var anyUpdated = false
            val updatedList = current.map { entry ->
                if (doesSavedPostMatch(entry, targetKey, postId)) {
                    anyUpdated = true
                    entry.copy(mediaItem = updatedMediaItem)
                } else {
                    entry
                }
            }
            if (anyUpdated) {
                _savedOnlyhavenPosts.value = updatedList
                _savedPostKeys.value = buildSavedPostKeys(updatedList)
            }
            anyUpdated
        }
        if (changed) {
            persistSavedOnlyhavenPosts()
        }
    }

    // Pawchive State & Pagination (Creators & Posts)
    private val _pawchiveActiveTab = MutableStateFlow(0) // 0 = Creators, 1 = Posts
    val pawchiveActiveTab: StateFlow<Int> = _pawchiveActiveTab.asStateFlow()

    private val _pawchiveCreators = MutableStateFlow<List<OnlyhavenCreator>>(emptyList())
    val pawchiveCreators: StateFlow<List<OnlyhavenCreator>> = _pawchiveCreators.asStateFlow()

    private val _pawchiveCreatorSearchQuery = MutableStateFlow("")
    val pawchiveCreatorSearchQuery: StateFlow<String> = _pawchiveCreatorSearchQuery.asStateFlow()

    private val _isPawchiveCreatorsLoading = MutableStateFlow(false)
    val isPawchiveCreatorsLoading: StateFlow<Boolean> = _isPawchiveCreatorsLoading.asStateFlow()

    private val _isPawchiveCreatorsLoadingMore = MutableStateFlow(false)
    val isPawchiveCreatorsLoadingMore: StateFlow<Boolean> = _isPawchiveCreatorsLoadingMore.asStateFlow()

    private val _pawchiveCreatorsCanLoadMore = MutableStateFlow(true)
    val pawchiveCreatorsCanLoadMore: StateFlow<Boolean> = _pawchiveCreatorsCanLoadMore.asStateFlow()

    private val _pawchiveCreatorsCurrentPage = MutableStateFlow(1)
    val pawchiveCreatorsCurrentPage: StateFlow<Int> = _pawchiveCreatorsCurrentPage.asStateFlow()

    private val _pawchiveCreatorsError = MutableStateFlow<String?>(null)
    val pawchiveCreatorsError: StateFlow<String?> = _pawchiveCreatorsError.asStateFlow()

    private val _pawchiveCreatorSortMode = MutableStateFlow(com.example.network.PawchiveCreatorSortMode.POPULARITY)
    val pawchiveCreatorSortMode: StateFlow<com.example.network.PawchiveCreatorSortMode> = _pawchiveCreatorSortMode.asStateFlow()

    private val _pawchiveCreatorServiceFilter = MutableStateFlow(com.example.network.PawchiveServiceFilter.ALL)
    val pawchiveCreatorServiceFilter: StateFlow<com.example.network.PawchiveServiceFilter> = _pawchiveCreatorServiceFilter.asStateFlow()

    private val _pawchivePosts = MutableStateFlow<List<com.example.network.PawchivePostEntry>>(emptyList())
    val pawchivePosts: StateFlow<List<com.example.network.PawchivePostEntry>> = _pawchivePosts.asStateFlow()

    private val _pawchivePostSearchQuery = MutableStateFlow("")
    val pawchivePostSearchQuery: StateFlow<String> = _pawchivePostSearchQuery.asStateFlow()

    private val _isPawchivePostsLoading = MutableStateFlow(false)
    val isPawchivePostsLoading: StateFlow<Boolean> = _isPawchivePostsLoading.asStateFlow()

    private val _isPawchivePostsLoadingMore = MutableStateFlow(false)
    val isPawchivePostsLoadingMore: StateFlow<Boolean> = _isPawchivePostsLoadingMore.asStateFlow()

    private val _pawchivePostsCanLoadMore = MutableStateFlow(true)
    val pawchivePostsCanLoadMore: StateFlow<Boolean> = _pawchivePostsCanLoadMore.asStateFlow()

    private val _pawchivePostsCurrentPage = MutableStateFlow(1)
    val pawchivePostsCurrentPage: StateFlow<Int> = _pawchivePostsCurrentPage.asStateFlow()

    private val _pawchivePostsError = MutableStateFlow<String?>(null)
    val pawchivePostsError: StateFlow<String?> = _pawchivePostsError.asStateFlow()

    private val _pawchivePostSortMode = MutableStateFlow(com.example.network.PawchivePostSortMode.RECENT)
    val pawchivePostSortMode: StateFlow<com.example.network.PawchivePostSortMode> = _pawchivePostSortMode.asStateFlow()

    private val _pawchivePostServiceFilter = MutableStateFlow(com.example.network.PawchiveServiceFilter.ALL)
    val pawchivePostServiceFilter: StateFlow<com.example.network.PawchiveServiceFilter> = _pawchivePostServiceFilter.asStateFlow()

    private val _pawchivePostGridColumns = MutableStateFlow(
        runCatching {
            getApplication<Application>()
                .getSharedPreferences("onlyhaven_saved_posts_prefs", Context.MODE_PRIVATE)
                .getInt("pawchive_post_grid_columns_v2", 3)
                .coerceIn(2, 4)
        }.getOrDefault(3)
    )
    val pawchivePostGridColumns: StateFlow<Int> = _pawchivePostGridColumns.asStateFlow()

    private val pawchiveCreatorsGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private val pawchivePostsGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private var pawchiveCreatorsJob: Job? = null
    private var pawchivePostsJob: Job? = null

    fun setPawchiveActiveTab(tab: Int) {
        _pawchiveActiveTab.value = tab.coerceIn(0, 1)
    }

    fun setPawchivePostGridColumns(columns: Int) {
        val coerced = columns.coerceIn(2, 4)
        if (_pawchivePostGridColumns.value != coerced) {
            _pawchivePostGridColumns.value = coerced
            runCatching {
                getApplication<Application>()
                    .getSharedPreferences("onlyhaven_saved_posts_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putInt("pawchive_post_grid_columns_v2", coerced)
                    .apply()
            }
        }
    }

    fun setPawchiveCreatorSortMode(sortMode: com.example.network.PawchiveCreatorSortMode) {
        if (_pawchiveCreatorSortMode.value != sortMode) {
            _pawchiveCreatorSortMode.value = sortMode
            _pawchiveCreators.value = emptyList()
            loadPawchiveCreators(page = 1, append = false)
        }
    }

    fun setPawchiveCreatorServiceFilter(filter: com.example.network.PawchiveServiceFilter) {
        if (_pawchiveCreatorServiceFilter.value != filter) {
            _pawchiveCreatorServiceFilter.value = filter
            _pawchiveCreators.value = emptyList()
            loadPawchiveCreators(page = 1, append = false)
        }
    }

    fun setPawchiveCreatorSearchQuery(query: String) {
        _pawchiveCreatorSearchQuery.value = query
        loadPawchiveCreators(query = query, page = 1, append = false, isUserTyping = true)
    }

    fun resetPawchiveCreatorFilters() {
        val changed = _pawchiveCreatorSortMode.value != com.example.network.PawchiveCreatorSortMode.POPULARITY ||
            _pawchiveCreatorServiceFilter.value != com.example.network.PawchiveServiceFilter.ALL
        _pawchiveCreatorSortMode.value = com.example.network.PawchiveCreatorSortMode.POPULARITY
        _pawchiveCreatorServiceFilter.value = com.example.network.PawchiveServiceFilter.ALL
        if (changed) {
            _pawchiveCreators.value = emptyList()
            loadPawchiveCreators(page = 1, append = false)
        }
    }

    fun loadPawchiveCreators(
        query: String = _pawchiveCreatorSearchQuery.value,
        sortMode: com.example.network.PawchiveCreatorSortMode = _pawchiveCreatorSortMode.value,
        serviceFilter: com.example.network.PawchiveServiceFilter = _pawchiveCreatorServiceFilter.value,
        page: Int = 1,
        append: Boolean = false,
        isUserTyping: Boolean = false
    ) {
        if (append && (_isPawchiveCreatorsLoading.value || _isPawchiveCreatorsLoadingMore.value || !_pawchiveCreatorsCanLoadMore.value || pawchiveCreatorsJob?.isActive == true)) {
            return
        }
        val myGeneration = if (!append) {
            pawchiveCreatorsJob?.cancel()
            _isPawchiveCreatorsLoadingMore.value = false
            pawchiveCreatorsGeneration.incrementAndGet()
        } else {
            _isPawchiveCreatorsLoadingMore.value = true
            pawchiveCreatorsGeneration.get()
        }
        val launchedJob = viewModelScope.launch(Dispatchers.IO) {
            val currentJob = kotlin.coroutines.coroutineContext[Job]
            if (isUserTyping && query.isNotBlank()) {
                delay(280L)
            }
            if (myGeneration != pawchiveCreatorsGeneration.get()) return@launch
            if (append) {
                _isPawchiveCreatorsLoadingMore.value = true
            } else {
                _isPawchiveCreatorsLoading.value = true
                _pawchiveCreatorsError.value = null
            }

            try {
                val (results, hasMore) = com.example.network.PawchiveScraper.getCreators(
                    page = page,
                    query = query,
                    sortMode = sortMode,
                    serviceFilter = serviceFilter
                )
                if (myGeneration != pawchiveCreatorsGeneration.get()) return@launch
                if (append) {
                    val existingIds = _pawchiveCreators.value.map { "${it.service}_${it.id}" }.toSet()
                    val newUnique = results.filter { "${it.service}_${it.id}" !in existingIds }
                    _pawchiveCreators.value = _pawchiveCreators.value + newUnique
                    _pawchiveCreatorsCanLoadMore.value = hasMore && newUnique.isNotEmpty()
                } else {
                    _pawchiveCreators.value = results
                    _pawchiveCreatorsCanLoadMore.value = hasMore
                }
                _pawchiveCreatorsCurrentPage.value = page
                _pawchiveCreatorsError.value = null
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (myGeneration != pawchiveCreatorsGeneration.get()) return@launch
                android.util.Log.e("MainViewModel", "Error fetching Pawchive creators", e)
                if (!append) {
                    _pawchiveCreatorsError.value = e.message ?: "Failed to connect to Pawchive"
                }
            } finally {
                if (myGeneration == pawchiveCreatorsGeneration.get() && pawchiveCreatorsJob === currentJob) {
                    _isPawchiveCreatorsLoading.value = false
                    _isPawchiveCreatorsLoadingMore.value = false
                }
            }
        }
        pawchiveCreatorsJob = launchedJob
    }

    fun setPawchivePostSortMode(sortMode: com.example.network.PawchivePostSortMode) {
        if (_pawchivePostSortMode.value != sortMode) {
            _pawchivePostSortMode.value = sortMode
            _pawchivePosts.value = emptyList()
            loadPawchivePosts(page = 1, append = false)
        }
    }

    fun setPawchivePostServiceFilter(filter: com.example.network.PawchiveServiceFilter) {
        if (_pawchivePostServiceFilter.value != filter) {
            _pawchivePostServiceFilter.value = filter
            _pawchivePosts.value = emptyList()
            loadPawchivePosts(page = 1, append = false)
        }
    }

    fun setPawchivePostSearchQuery(query: String) {
        _pawchivePostSearchQuery.value = query
        loadPawchivePosts(query = query, page = 1, append = false, isUserTyping = true)
    }

    fun resetPawchivePostFilters() {
        val changed = _pawchivePostSortMode.value != com.example.network.PawchivePostSortMode.RECENT ||
            _pawchivePostServiceFilter.value != com.example.network.PawchiveServiceFilter.ALL
        _pawchivePostSortMode.value = com.example.network.PawchivePostSortMode.RECENT
        _pawchivePostServiceFilter.value = com.example.network.PawchiveServiceFilter.ALL
        setPawchivePostGridColumns(3)
        if (changed) {
            _pawchivePosts.value = emptyList()
            loadPawchivePosts(page = 1, append = false)
        }
    }

    fun loadPawchivePosts(
        query: String = _pawchivePostSearchQuery.value,
        sortMode: com.example.network.PawchivePostSortMode = _pawchivePostSortMode.value,
        serviceFilter: com.example.network.PawchiveServiceFilter = _pawchivePostServiceFilter.value,
        page: Int = 1,
        append: Boolean = false,
        isUserTyping: Boolean = false
    ) {
        if (append && (_isPawchivePostsLoading.value || _isPawchivePostsLoadingMore.value || !_pawchivePostsCanLoadMore.value || pawchivePostsJob?.isActive == true)) {
            return
        }
        val myGeneration = if (!append) {
            pawchivePostsJob?.cancel()
            _isPawchivePostsLoadingMore.value = false
            pawchivePostsGeneration.incrementAndGet()
        } else {
            _isPawchivePostsLoadingMore.value = true
            pawchivePostsGeneration.get()
        }
        val launchedJob = viewModelScope.launch(Dispatchers.IO) {
            val currentJob = kotlin.coroutines.coroutineContext[Job]
            if (isUserTyping && query.isNotBlank()) {
                delay(320L)
            }
            if (myGeneration != pawchivePostsGeneration.get()) return@launch
            if (append) {
                _isPawchivePostsLoadingMore.value = true
            } else {
                _isPawchivePostsLoading.value = true
                _pawchivePostsError.value = null
            }

            try {
                val (results, hasMore) = com.example.network.PawchiveScraper.getPosts(
                    page = page,
                    query = query,
                    sortMode = sortMode,
                    serviceFilter = serviceFilter
                )
                if (myGeneration != pawchivePostsGeneration.get()) return@launch
                if (append) {
                    val existingIds = _pawchivePosts.value.map { "${it.service}_${it.postId}" }.toSet()
                    val newUnique = results.filter { "${it.service}_${it.postId}" !in existingIds }
                    _pawchivePosts.value = _pawchivePosts.value + newUnique
                    _pawchivePostsCanLoadMore.value = hasMore && newUnique.isNotEmpty()
                } else {
                    _pawchivePosts.value = results
                    _pawchivePostsCanLoadMore.value = hasMore
                }
                _pawchivePostsCurrentPage.value = page
                _pawchivePostsError.value = null
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (myGeneration != pawchivePostsGeneration.get()) return@launch
                android.util.Log.e("MainViewModel", "Error fetching Pawchive posts", e)
                if (!append) {
                    _pawchivePostsError.value = e.message ?: "Failed to load Pawchive posts"
                }
            } finally {
                if (myGeneration == pawchivePostsGeneration.get() && pawchivePostsJob === currentJob) {
                    _isPawchivePostsLoading.value = false
                    _isPawchivePostsLoadingMore.value = false
                }
            }
        }
        pawchivePostsJob = launchedJob
    }

    fun isPawchivePostSaved(mediaItem: OnlyhavenMediaItem, service: String = ""): Boolean {
        val postId = mediaItem.postId.ifEmpty { mediaItem.id }
        val key = if (service.isNotEmpty()) "${service}_$postId" else postId
        val idKey = if (service.isNotEmpty()) "${service}_${mediaItem.id}" else mediaItem.id
        return _savedPawchivePostKeys.value.contains(key) ||
                _savedPawchivePostKeys.value.contains(postId) ||
                _savedPawchivePostKeys.value.contains(idKey) ||
                _savedPawchivePostKeys.value.contains(mediaItem.id) ||
                _savedPawchivePosts.value.any {
                    val s = it.creatorService
                    val pid = it.mediaItem.postId.ifEmpty { it.mediaItem.id }
                    (if (s.isNotEmpty()) "${s}_$pid" else pid) == key || pid == postId || it.mediaItem.id == mediaItem.id || it.id == key
                }
    }

    fun isPostSaved(mediaItem: OnlyhavenMediaItem, service: String = ""): Boolean {
        if (com.example.network.PawchiveScraper.isPawchiveMedia(mediaItem, service)) {
            return isPawchivePostSaved(mediaItem, service)
        }
        val postId = mediaItem.postId.ifEmpty { mediaItem.id }
        val key = if (service.isNotEmpty()) "${service}_$postId" else postId
        val idKey = if (service.isNotEmpty()) "${service}_${mediaItem.id}" else mediaItem.id
        return _savedPostKeys.value.contains(key) ||
                _savedPostKeys.value.contains(postId) ||
                _savedPostKeys.value.contains(idKey) ||
                _savedPostKeys.value.contains(mediaItem.id) ||
                _savedOnlyhavenPosts.value.any {
                    val s = it.creatorService
                    val pid = it.mediaItem.postId.ifEmpty { it.mediaItem.id }
                    (if (s.isNotEmpty()) "${s}_$pid" else pid) == key || pid == postId || it.mediaItem.id == mediaItem.id || it.id == key
                }
    }

    private fun mediaItemToJson(item: OnlyhavenMediaItem): JSONObject {
        val obj = JSONObject()
        obj.put("id", item.id)
        obj.put("sha256", item.sha256)
        obj.put("kind", item.kind)
        obj.put("mimeType", item.mimeType)
        obj.put("originalFilename", item.originalFilename)
        obj.put("width", item.width)
        obj.put("height", item.height)
        if (item.durationMs != null) obj.put("durationMs", item.durationMs)
        obj.put("thumbnailUrl", item.thumbnailUrl)
        obj.put("originalUrl", item.originalUrl)
        if (item.postCaption != null) obj.put("postCaption", item.postCaption)
        obj.put("postId", item.postId)
        if (item.publishedAt > 0L) obj.put("publishedAt", item.publishedAt)
        if (item.postAttachments.isNotEmpty()) {
            val arr = JSONArray()
            for (att in item.postAttachments) {
                val attObj = JSONObject()
                attObj.put("id", att.id)
                attObj.put("sha256", att.sha256)
                attObj.put("kind", att.kind)
                attObj.put("mimeType", att.mimeType)
                attObj.put("originalFilename", att.originalFilename)
                attObj.put("width", att.width)
                attObj.put("height", att.height)
                if (att.durationMs != null) attObj.put("durationMs", att.durationMs)
                attObj.put("thumbnailUrl", att.thumbnailUrl)
                attObj.put("originalUrl", att.originalUrl)
                if (att.publishedAt > 0L) attObj.put("publishedAt", att.publishedAt)
                arr.put(attObj)
            }
            obj.put("postAttachments", arr)
        }
        return obj
    }

    private fun jsonToMediaItem(obj: JSONObject): OnlyhavenMediaItem {
        val parentPublishedAt = obj.optLong("publishedAt", 0L)
        val attList = mutableListOf<OnlyhavenMediaItem>()
        val arr = obj.optJSONArray("postAttachments")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                attList.add(
                    OnlyhavenMediaItem(
                        id = a.optCleanString("id"),
                        sha256 = a.optCleanString("sha256"),
                        kind = a.optCleanString("kind", "image").ifEmpty { "image" },
                        mimeType = a.optCleanString("mimeType", "image/jpeg").ifEmpty { "image/jpeg" },
                        originalFilename = a.optCleanString("originalFilename"),
                        width = a.optInt("width", 0),
                        height = a.optInt("height", 0),
                        durationMs = if (a.has("durationMs") && !a.isNull("durationMs")) a.optLong("durationMs") else null,
                        thumbnailUrl = a.optCleanString("thumbnailUrl"),
                        originalUrl = a.optCleanString("originalUrl").replace("e1.cum.st", "cdn.cum.st"),
                        publishedAt = a.optLong("publishedAt", 0L).takeIf { it > 0L } ?: parentPublishedAt
                    )
                )
            }
        }
        return OnlyhavenMediaItem(
            id = obj.optCleanString("id"),
            sha256 = obj.optCleanString("sha256"),
            kind = obj.optCleanString("kind", "image").ifEmpty { "image" },
            mimeType = obj.optCleanString("mimeType", "image/jpeg").ifEmpty { "image/jpeg" },
            originalFilename = obj.optCleanString("originalFilename"),
            width = obj.optInt("width", 0),
            height = obj.optInt("height", 0),
            durationMs = if (obj.has("durationMs") && !obj.isNull("durationMs")) obj.optLong("durationMs") else null,
            thumbnailUrl = obj.optCleanString("thumbnailUrl"),
            originalUrl = obj.optCleanString("originalUrl").replace("e1.cum.st", "cdn.cum.st"),
            postCaption = obj.optCleanString("postCaption").takeIf { it.isNotEmpty() },
            postId = obj.optCleanString("postId"),
            postAttachments = attList,
            publishedAt = parentPublishedAt
        )
    }

    // ==========================================
    // KANIME / HSTREAM STATE & ACTIONS
    // ==========================================
    data class KanimeCatalogFeedState(
        val items: List<com.example.network.KstreamMediaItem> = emptyList(),
        val isLoading: Boolean = false,
        val isLoadingMore: Boolean = false,
        val error: String? = null,
        val currentPage: Int = 1,
        val canLoadMore: Boolean = true
    )

    private val _kanimeCatalogStates = MutableStateFlow<Map<com.example.network.KanimeSortOrder, KanimeCatalogFeedState>>(emptyMap())
    val kanimeCatalogStates: StateFlow<Map<com.example.network.KanimeSortOrder, KanimeCatalogFeedState>> = _kanimeCatalogStates.asStateFlow()

    private val _kanimeFeed = MutableStateFlow<List<com.example.network.KstreamMediaItem>>(emptyList())
    val kanimeFeed: StateFlow<List<com.example.network.KstreamMediaItem>> = _kanimeFeed.asStateFlow()

    private val _kanimeSearchQuery = MutableStateFlow("")
    val kanimeSearchQuery: StateFlow<String> = _kanimeSearchQuery.asStateFlow()

    private val _isKanimeLoading = MutableStateFlow(false)
    val isKanimeLoading: StateFlow<Boolean> = _isKanimeLoading.asStateFlow()

    private val _isKanimeLoadingMore = MutableStateFlow(false)
    val isKanimeLoadingMore: StateFlow<Boolean> = _isKanimeLoadingMore.asStateFlow()

    private val _kanimeError = MutableStateFlow<String?>(null)
    val kanimeError: StateFlow<String?> = _kanimeError.asStateFlow()

    private val _kanimeCurrentPage = MutableStateFlow(1)

    private val _kanimeCanLoadMore = MutableStateFlow(true)
    val kanimeCanLoadMore: StateFlow<Boolean> = _kanimeCanLoadMore.asStateFlow()

    private val kanimeCatalogJobs = ConcurrentHashMap<com.example.network.KanimeSortOrder, Job>()
    private val kanimeCatalogLoadMoreJobs = ConcurrentHashMap<com.example.network.KanimeSortOrder, Job>()
    private var kanimeJob: Job? = null
    private var kanimeLoadMoreJob: Job? = null
    private var kanimeStreamJob: Job? = null

    private fun updateKanimeCatalogState(
        order: com.example.network.KanimeSortOrder,
        transform: (KanimeCatalogFeedState) -> KanimeCatalogFeedState
    ) {
        _kanimeCatalogStates.update { currentMap ->
            val current = currentMap[order] ?: KanimeCatalogFeedState()
            currentMap + (order to transform(current))
        }
    }

    fun loadAllKanimeCatalogs(forceRefresh: Boolean = false) {
        hasRequestedKanimeCatalogs.set(true)
        com.example.network.KanimeSortOrder.entries.forEach { order ->
            loadKanimeCatalog(order = order, forceRefresh = forceRefresh)
        }
    }

    fun loadKanimeCatalog(
        order: com.example.network.KanimeSortOrder,
        forceRefresh: Boolean = false
    ) {
        hasRequestedKanimeCatalogs.set(true)
        val current = _kanimeCatalogStates.value[order] ?: KanimeCatalogFeedState()
        if (!forceRefresh && (current.items.isNotEmpty() || current.isLoading)) return

        kanimeCatalogJobs[order]?.cancel()
        kanimeCatalogLoadMoreJobs[order]?.cancel()
        updateKanimeCatalogState(order) {
            it.copy(
                isLoading = true,
                isLoadingMore = false,
                error = null,
                currentPage = 1,
                canLoadMore = true
            )
        }

        kanimeCatalogJobs[order] = viewModelScope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                val items = com.example.network.kstreamScraper.getFeed(
                    page = 1,
                    query = "",
                    order = order.apiValue
                )
                val seenIds = mutableSetOf<String>()
                val seenKeys = mutableSetOf<String>()
                val deduped = items.filter { item ->
                    seenIds.add(item.id) && seenKeys.add(normalizeKanimeDedupeKey(item))
                }
                val emptyErrorMsg = if (deduped.isEmpty()) {
                    if (!isDeviceNetworkOnline()) "No internet connection" else "No content available"
                } else {
                    null
                }
                updateKanimeCatalogState(order) {
                    it.copy(
                        items = deduped,
                        isLoading = false,
                        error = emptyErrorMsg,
                        currentPage = 1,
                        canLoadMore = items.isNotEmpty()
                    )
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                val errMsg = if (!isDeviceNetworkOnline()) {
                    "No internet connection"
                } else {
                    e.message ?: "Failed to load ${order.displayName}"
                }
                updateKanimeCatalogState(order) {
                    it.copy(
                        isLoading = false,
                        error = errMsg
                    )
                }
            } finally {
                if (currentJob != null && kanimeCatalogJobs[order] === currentJob) {
                    kanimeCatalogJobs.remove(order)
                }
            }
        }.also { it.start() }
    }

    fun loadMoreKanimeCatalog(order: com.example.network.KanimeSortOrder) {
        val current = _kanimeCatalogStates.value[order] ?: return
        if (current.isLoading || current.isLoadingMore || !current.canLoadMore) return

        kanimeCatalogLoadMoreJobs[order]?.cancel()
        updateKanimeCatalogState(order) { it.copy(isLoadingMore = true) }

        kanimeCatalogLoadMoreJobs[order] = viewModelScope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                var candidatePage = current.currentPage + 1
                var attempts = 0
                val maxAttempts = 3

                while (attempts < maxAttempts) {
                    attempts++
                    val newItems = com.example.network.kstreamScraper.getFeed(
                        page = candidatePage,
                        query = "",
                        order = order.apiValue
                    )
                    if (newItems.isEmpty()) {
                        updateKanimeCatalogState(order) {
                            it.copy(canLoadMore = false, isLoadingMore = false)
                        }
                        return@launch
                    }

                    val latestItems = _kanimeCatalogStates.value[order]?.items.orEmpty()
                    val existingIds = latestItems.map { it.id }.toMutableSet()
                    val existingTitleKeys = latestItems.map { normalizeKanimeDedupeKey(it) }.toMutableSet()
                    val filtered = newItems.filter { item ->
                        existingIds.add(item.id) && existingTitleKeys.add(normalizeKanimeDedupeKey(item))
                    }

                    if (filtered.isNotEmpty()) {
                        updateKanimeCatalogState(order) { state ->
                            val ids = state.items.map { it.id }.toMutableSet()
                            val keys = state.items.map { normalizeKanimeDedupeKey(it) }.toMutableSet()
                            val uniqueToAppend = newItems.filter { item ->
                                ids.add(item.id) && keys.add(normalizeKanimeDedupeKey(item))
                            }
                            state.copy(
                                items = state.items + uniqueToAppend,
                                currentPage = candidatePage,
                                isLoadingMore = false,
                                canLoadMore = true
                            )
                        }
                        return@launch
                    } else {
                        updateKanimeCatalogState(order) { it.copy(currentPage = candidatePage) }
                        candidatePage++
                    }
                }
                updateKanimeCatalogState(order) { it.copy(isLoadingMore = false) }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.util.Log.e("MainViewModel", "Failed to load more Kanime (${order.displayName}): ${e.message}", e)
                updateKanimeCatalogState(order) { it.copy(isLoadingMore = false) }
            } finally {
                if (currentJob != null && kanimeCatalogLoadMoreJobs[order] === currentJob) {
                    kanimeCatalogLoadMoreJobs.remove(order)
                }
            }
        }.also { it.start() }
    }

    fun openKanimeCatalog(order: com.example.network.KanimeSortOrder) {
        loadKanimeCatalog(order = order, forceRefresh = false)
        navigateTo(ScreenState.KanimeCatalog(order))
    }

    fun setKanimeSearchQuery(query: String) {
        val clean = query.trim()
        if (_kanimeSearchQuery.value == clean) return
        _kanimeSearchQuery.value = clean
        if (clean.isEmpty()) {
            kanimeJob?.cancel()
            kanimeLoadMoreJob?.cancel()
            _kanimeFeed.value = emptyList()
            _isKanimeLoading.value = false
            _isKanimeLoadingMore.value = false
            _kanimeError.value = null
            _kanimeCurrentPage.value = 1
            _kanimeCanLoadMore.value = true
        } else {
            loadKanimeFeed(forceRefresh = true)
        }
    }

    fun loadKanimeFeed(forceRefresh: Boolean = false) {
        if (!forceRefresh && _kanimeFeed.value.isNotEmpty()) return

        kanimeJob?.cancel()
        kanimeLoadMoreJob?.cancel()
        _isKanimeLoading.value = true
        _kanimeError.value = null
        _kanimeCurrentPage.value = 1
        _kanimeCanLoadMore.value = true

        val order = com.example.network.KanimeSortOrder.RECENTLY_UPLOADED.apiValue
        val query = _kanimeSearchQuery.value

        kanimeJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val items = com.example.network.kstreamScraper.getFeed(
                    page = 1,
                    query = query,
                    order = order
                )
                val seenIds = mutableSetOf<String>()
                val seenKeys = mutableSetOf<String>()
                val deduped = items.filter { item ->
                    seenIds.add(item.id) && seenKeys.add(normalizeKanimeDedupeKey(item))
                }
                _kanimeFeed.value = deduped
                _kanimeCanLoadMore.value = items.isNotEmpty()
                if (deduped.isEmpty() && !isDeviceNetworkOnline()) {
                    _kanimeError.value = "No internet connection"
                }
                _isKanimeLoading.value = false
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _kanimeError.value = if (!isDeviceNetworkOnline()) {
                    "No internet connection"
                } else {
                    e.message ?: "Failed to load Kanime feed"
                }
                _isKanimeLoading.value = false
            }
        }
    }

    private fun normalizeKanimeDedupeKey(item: com.example.network.KstreamMediaItem): String {
        val cleanTitle = item.title
            .replace(KANIME_EP_DASH_REGEX, "")
            .replace(KANIME_EP_SPACE_REGEX, "")
            .lowercase()
            .replace(NON_ALNUM_RUN_REGEX, "")
        val epNum = com.example.network.kstreamScraper.extractEpNumber(item.episodeUrl)
        return "${cleanTitle}_ep_$epNum"
    }

    fun loadMoreKanime() {
        if (_isKanimeLoading.value || _isKanimeLoadingMore.value || !_kanimeCanLoadMore.value) return

        val order = com.example.network.KanimeSortOrder.RECENTLY_UPLOADED.apiValue
        val query = _kanimeSearchQuery.value
        _isKanimeLoadingMore.value = true

        kanimeLoadMoreJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                var candidatePage = _kanimeCurrentPage.value + 1
                var attempts = 0
                val maxAttempts = 3

                while (attempts < maxAttempts) {
                    attempts++
                    val newItems = com.example.network.kstreamScraper.getFeed(
                        page = candidatePage,
                        query = query,
                        order = order
                    )
                    if (newItems.isEmpty()) {
                        _kanimeCanLoadMore.value = false
                        break
                    }

                    val existingIds = _kanimeFeed.value.map { it.id }.toMutableSet()
                    val existingTitleKeys = _kanimeFeed.value.map { normalizeKanimeDedupeKey(it) }.toMutableSet()
                    val filtered = newItems.filter { item ->
                        existingIds.add(item.id) && existingTitleKeys.add(normalizeKanimeDedupeKey(item))
                    }

                    _kanimeCurrentPage.value = candidatePage
                    if (filtered.isNotEmpty()) {
                        _kanimeFeed.value = _kanimeFeed.value + filtered
                        break
                    } else {
                        candidatePage++
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.util.Log.e("MainViewModel", "Failed to load more Kanime: ${e.message}", e)
            } finally {
                _isKanimeLoadingMore.value = false
            }
        }
    }

    fun openKanimeItem(item: com.example.network.KstreamMediaItem) {
        resetScrollPosition("kanime_episodes_${item.id}")
        navigateTo(ScreenState.KanimeEpisodes(item))
    }

    // -------------------------------------------------------------------------
    // Kanime Saved (Cloud-synced to Supabase) & Kanime History (Local-only)
    // -------------------------------------------------------------------------

    private fun parseKanimeSavedJsonArray(rawJson: String?): List<KanimeSavedItem> {
        if (rawJson.isNullOrBlank()) return emptyList()
        val arr = JSONArray(rawJson)
        val result = ArrayList<KanimeSavedItem>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            val title = obj.optString("title", "").trim()
            val episodeUrl = obj.optString("episodeUrl", "").trim()
            if (id.isEmpty() && title.isEmpty() && episodeUrl.isEmpty()) continue
            result.add(
                KanimeSavedItem(
                    id = id.ifEmpty { episodeUrl },
                    title = title.ifEmpty { id },
                    posterUrl = obj.optString("posterUrl", "").trim(),
                    episodeUrl = episodeUrl,
                    savedAt = obj.optLong("savedAt", System.currentTimeMillis())
                )
            )
        }
        return result
    }

    private fun serializeKanimeSavedJsonArray(items: List<KanimeSavedItem>): String {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("posterUrl", item.posterUrl)
                    put("episodeUrl", item.episodeUrl)
                    put("savedAt", item.savedAt)
                }
            )
        }
        return arr.toString()
    }

    private fun loadSavedKanimeItems() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val prefs = getApplication<Application>().getSharedPreferences("kanime_saved_prefs", Context.MODE_PRIVATE)
                val diskList = parseKanimeSavedJsonArray(prefs.getString("saved_kanime_json", null))
                    .distinctBy { com.example.network.kstreamScraper.normalizeSeriesKey(it.id, it.title, it.episodeUrl) }
                synchronized(kanimeSavedLock) {
                    val preAdded = _savedKanimeItems.value
                    val combined = (preAdded + diskList.filterNot {
                        com.example.network.kstreamScraper.normalizeSeriesKey(it.id, it.title, it.episodeUrl) in preHydrationRemovedKanimeSavedKeys
                    }).distinctBy { com.example.network.kstreamScraper.normalizeSeriesKey(it.id, it.title, it.episodeUrl) }
                    preHydrationRemovedKanimeSavedKeys.clear()
                    _savedKanimeItems.value = combined
                    _savedKanimeKeys.value = combined.map {
                        com.example.network.kstreamScraper.normalizeSeriesKey(it.id, it.title, it.episodeUrl)
                    }.toSet()
                }
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error loading saved Kanime items", e)
            } finally {
                kanimeSavedHydratedSignal.complete(Unit)
            }
        }
    }

    private fun persistKanimeSavedItemsSync(list: List<KanimeSavedItem>) {
        synchronized(kanimeSavedDiskLock) {
            try {
                val prefs = getApplication<Application>().getSharedPreferences("kanime_saved_prefs", Context.MODE_PRIVATE)
                prefs.edit().putString("saved_kanime_json", serializeKanimeSavedJsonArray(list)).commit()
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error saving Kanime items", e)
            }
        }
    }

    private fun persistKanimeSavedItems() {
        viewModelScope.launch(Dispatchers.IO) {
            kanimeSavedHydratedSignal.await()
            val latest = synchronized(kanimeSavedLock) { _savedKanimeItems.value }
            persistKanimeSavedItemsSync(latest)
        }
    }

    fun isKanimeSaved(item: KstreamMediaItem): Boolean {
        val key = com.example.network.kstreamScraper.normalizeSeriesKey(item)
        return _savedKanimeKeys.value.contains(key) ||
            _savedKanimeItems.value.any {
                com.example.network.kstreamScraper.normalizeSeriesKey(it.id, it.title, it.episodeUrl) == key
            }
    }

    /**
     * Toggles saving a Kanime series in Saved. Returns true if the series is now saved, false if removed.
     * Cloud-synced to Supabase via scheduleAutoCloudSync().
     */
    fun toggleSaveKanime(item: KstreamMediaItem): Boolean {
        val key = com.example.network.kstreamScraper.normalizeSeriesKey(item)
        val cleanedTitle = com.example.network.kstreamScraper.cleanSeriesTitle(item.title).ifBlank { item.title }
        val nowSaved: Boolean = synchronized(kanimeSavedLock) {
            val current = _savedKanimeItems.value
            val exists = current.any {
                com.example.network.kstreamScraper.normalizeSeriesKey(it.id, it.title, it.episodeUrl) == key
            }
            if (!kanimeSavedHydratedSignal.isCompleted) {
                if (exists) {
                    preHydrationRemovedKanimeSavedKeys.add(key)
                } else {
                    preHydrationRemovedKanimeSavedKeys.remove(key)
                }
            }
            val updated = if (exists) {
                current.filterNot {
                    com.example.network.kstreamScraper.normalizeSeriesKey(it.id, it.title, it.episodeUrl) == key
                }
            } else {
                val newEntry = KanimeSavedItem(
                    id = item.id.trim().ifEmpty { key },
                    title = cleanedTitle,
                    posterUrl = item.posterUrl.trim(),
                    episodeUrl = item.episodeUrl.trim(),
                    savedAt = System.currentTimeMillis()
                )
                listOf(newEntry) + current
            }
            _savedKanimeItems.value = updated
            _savedKanimeKeys.value = updated.map {
                com.example.network.kstreamScraper.normalizeSeriesKey(it.id, it.title, it.episodeUrl)
            }.toSet()
            !exists
        }
        persistKanimeSavedItems()
        scheduleAutoCloudSync()
        return nowSaved
    }

    fun removeKanimeFromSaved(item: KstreamMediaItem) {
        val key = com.example.network.kstreamScraper.normalizeSeriesKey(item)
        val removed = synchronized(kanimeSavedLock) {
            val current = _savedKanimeItems.value
            val updated = current.filterNot {
                com.example.network.kstreamScraper.normalizeSeriesKey(it.id, it.title, it.episodeUrl) == key
            }
            if (!kanimeSavedHydratedSignal.isCompleted) {
                preHydrationRemovedKanimeSavedKeys.add(key)
            }
            if (updated.size != current.size) {
                _savedKanimeItems.value = updated
                _savedKanimeKeys.value = updated.map {
                    com.example.network.kstreamScraper.normalizeSeriesKey(it.id, it.title, it.episodeUrl)
                }.toSet()
                true
            } else {
                false
            }
        }
        if (removed) {
            persistKanimeSavedItems()
            scheduleAutoCloudSync()
        }
    }

    // =========================================================================
    // MANHWA (MANHWAREAD) CLIENT, SAVED (CLOUD-SYNCED) & CHAPTER DOWNLOADS
    // =========================================================================
    data class ManhwaCatalogFeedState(
        val items: List<com.example.network.ManhwaMediaItem> = emptyList(),
        val isLoading: Boolean = false,
        val isLoadingMore: Boolean = false,
        val error: String? = null,
        val currentPage: Int = 1,
        val canLoadMore: Boolean = true
    )

    private val _manhwaCatalogStates = MutableStateFlow<Map<com.example.network.ManhwaSortOrder, ManhwaCatalogFeedState>>(emptyMap())
    val manhwaCatalogStates: StateFlow<Map<com.example.network.ManhwaSortOrder, ManhwaCatalogFeedState>> = _manhwaCatalogStates.asStateFlow()

    private val _manhwaFeed = MutableStateFlow<List<com.example.network.ManhwaMediaItem>>(emptyList())
    val manhwaFeed: StateFlow<List<com.example.network.ManhwaMediaItem>> = _manhwaFeed.asStateFlow()

    private val _manhwaSearchQuery = MutableStateFlow("")
    val manhwaSearchQuery: StateFlow<String> = _manhwaSearchQuery.asStateFlow()

    private val _manhwaSelectedSortOrder = MutableStateFlow(com.example.network.ManhwaSortOrder.LATEST_RELEASE)
    val manhwaSelectedSortOrder: StateFlow<com.example.network.ManhwaSortOrder> = _manhwaSelectedSortOrder.asStateFlow()

    private val _manhwaSelectedStatus = MutableStateFlow(com.example.network.ManhwaStatusFilter.ALL)
    val manhwaSelectedStatus: StateFlow<com.example.network.ManhwaStatusFilter> = _manhwaSelectedStatus.asStateFlow()

    private val _manhwaSelectedGenreIds = MutableStateFlow<Set<String>>(emptySet())
    val manhwaSelectedGenreIds: StateFlow<Set<String>> = _manhwaSelectedGenreIds.asStateFlow()

    private val _isManhwaLoading = MutableStateFlow(false)
    val isManhwaLoading: StateFlow<Boolean> = _isManhwaLoading.asStateFlow()

    private val _isManhwaLoadingMore = MutableStateFlow(false)
    val isManhwaLoadingMore: StateFlow<Boolean> = _isManhwaLoadingMore.asStateFlow()

    private val _manhwaError = MutableStateFlow<String?>(null)
    val manhwaError: StateFlow<String?> = _manhwaError.asStateFlow()

    private val _manhwaCurrentPage = MutableStateFlow(1)

    private val _manhwaCanLoadMore = MutableStateFlow(true)
    val manhwaCanLoadMore: StateFlow<Boolean> = _manhwaCanLoadMore.asStateFlow()

    private val manhwaCatalogJobs = ConcurrentHashMap<com.example.network.ManhwaSortOrder, Job>()
    private val manhwaCatalogLoadMoreJobs = ConcurrentHashMap<com.example.network.ManhwaSortOrder, Job>()
    private var manhwaJob: Job? = null
    private var manhwaLoadMoreJob: Job? = null

    val manhwaDownloads: StateFlow<List<com.example.downloads.ManhwaChapterDownload>> =
        com.example.downloads.ManhwaDownloadManager.downloads
    val manhwaActiveDownloadCount: StateFlow<Int> =
        com.example.downloads.ManhwaDownloadManager.activeCount

    private fun normalizeManhwaDedupeKey(item: com.example.network.ManhwaMediaItem): String {
        return com.example.network.ManhwaReadScraper.normalizeSeriesKey(item)
    }

    private fun updateManhwaCatalogState(
        order: com.example.network.ManhwaSortOrder,
        transform: (ManhwaCatalogFeedState) -> ManhwaCatalogFeedState
    ) {
        _manhwaCatalogStates.update { currentMap ->
            val current = currentMap[order] ?: ManhwaCatalogFeedState()
            currentMap + (order to transform(current))
        }
    }

    fun loadManhwaClientHome(forceRefresh: Boolean = false) {
        hasRequestedManhwaCatalogs.set(true)
        loadManhwaBrowseFeed(forceRefresh = forceRefresh)
        // Spotlight shelf for Daily Top on https://manhwaread.com/
        loadManhwaCatalog(
            order = com.example.network.ManhwaSortOrder.DAILY_TOP,
            forceRefresh = forceRefresh
        )
    }

    fun loadAllManhwaCatalogs(forceRefresh: Boolean = false) {
        loadManhwaClientHome(forceRefresh = forceRefresh)
    }

    fun loadManhwaCatalog(
        order: com.example.network.ManhwaSortOrder,
        forceRefresh: Boolean = false
    ) {
        hasRequestedManhwaCatalogs.set(true)
        val current = _manhwaCatalogStates.value[order] ?: ManhwaCatalogFeedState()
        if (!forceRefresh && (current.items.isNotEmpty() || current.isLoading)) return

        manhwaCatalogJobs[order]?.cancel()
        manhwaCatalogLoadMoreJobs[order]?.cancel()
        updateManhwaCatalogState(order) {
            it.copy(
                isLoading = true,
                isLoadingMore = false,
                error = null,
                currentPage = 1,
                canLoadMore = true
            )
        }

        manhwaCatalogJobs[order] = viewModelScope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                val pageResult = com.example.network.ManhwaReadScraper.getFeedPage(
                    page = 1,
                    query = "",
                    order = order,
                    status = com.example.network.ManhwaStatusFilter.ALL,
                    genreIds = emptySet(),
                    forceRefresh = forceRefresh,
                    context = getApplication()
                )
                val seenKeys = mutableSetOf<String>()
                val deduped = pageResult.items.filter { item ->
                    seenKeys.add(normalizeManhwaDedupeKey(item))
                }
                val emptyErrorMsg = if (deduped.isEmpty()) {
                    if (!isDeviceNetworkOnline()) "No internet connection" else "No manhwa available"
                } else {
                    null
                }
                updateManhwaCatalogState(order) {
                    it.copy(
                        items = deduped,
                        isLoading = false,
                        error = emptyErrorMsg,
                        currentPage = 1,
                        canLoadMore = pageResult.hasNextPage && deduped.isNotEmpty()
                    )
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                val errMsg = if (!isDeviceNetworkOnline()) {
                    "No internet connection"
                } else {
                    e.message ?: "Failed to load ${order.displayName}"
                }
                updateManhwaCatalogState(order) {
                    it.copy(
                        isLoading = false,
                        error = errMsg
                    )
                }
            } finally {
                if (currentJob != null && manhwaCatalogJobs[order] === currentJob) {
                    manhwaCatalogJobs.remove(order)
                }
            }
        }.also { it.start() }
    }

    fun loadMoreManhwaCatalog(order: com.example.network.ManhwaSortOrder) {
        val current = _manhwaCatalogStates.value[order] ?: return
        if (current.isLoading || current.isLoadingMore || !current.canLoadMore) return

        manhwaCatalogLoadMoreJobs[order]?.cancel()
        updateManhwaCatalogState(order) { it.copy(isLoadingMore = true) }

        manhwaCatalogLoadMoreJobs[order] = viewModelScope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                var candidatePage = current.currentPage + 1
                var attempts = 0
                val maxAttempts = 3

                while (attempts < maxAttempts) {
                    attempts++
                    val pageResult = com.example.network.ManhwaReadScraper.getFeedPage(
                        page = candidatePage,
                        query = "",
                        order = order,
                        status = com.example.network.ManhwaStatusFilter.ALL,
                        genreIds = emptySet(),
                        context = getApplication()
                    )
                    if (pageResult.items.isEmpty()) {
                        updateManhwaCatalogState(order) {
                            it.copy(canLoadMore = false, isLoadingMore = false)
                        }
                        return@launch
                    }

                    val latestItems = _manhwaCatalogStates.value[order]?.items.orEmpty()
                    val existingKeys = latestItems.map { normalizeManhwaDedupeKey(it) }.toMutableSet()
                    val filtered = pageResult.items.filter { item ->
                        existingKeys.add(normalizeManhwaDedupeKey(item))
                    }

                    if (filtered.isNotEmpty()) {
                        updateManhwaCatalogState(order) { state ->
                            val keys = state.items.map { normalizeManhwaDedupeKey(it) }.toMutableSet()
                            val uniqueToAppend = pageResult.items.filter { item ->
                                keys.add(normalizeManhwaDedupeKey(item))
                            }
                            state.copy(
                                items = state.items + uniqueToAppend,
                                currentPage = candidatePage,
                                isLoadingMore = false,
                                canLoadMore = pageResult.hasNextPage
                            )
                        }
                        return@launch
                    } else if (!pageResult.hasNextPage) {
                        updateManhwaCatalogState(order) {
                            it.copy(currentPage = candidatePage, canLoadMore = false, isLoadingMore = false)
                        }
                        return@launch
                    } else {
                        updateManhwaCatalogState(order) { it.copy(currentPage = candidatePage) }
                        candidatePage++
                    }
                }
                updateManhwaCatalogState(order) { it.copy(isLoadingMore = false) }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.util.Log.e("MainViewModel", "Failed to load more Manhwa (${order.displayName}): ${e.message}", e)
                updateManhwaCatalogState(order) { it.copy(isLoadingMore = false) }
            } finally {
                if (currentJob != null && manhwaCatalogLoadMoreJobs[order] === currentJob) {
                    manhwaCatalogLoadMoreJobs.remove(order)
                }
            }
        }.also { it.start() }
    }

    fun openManhwaCatalog(order: com.example.network.ManhwaSortOrder) {
        loadManhwaCatalog(order = order, forceRefresh = false)
        navigateTo(ScreenState.ManhwaCatalog(order))
    }

    fun selectManhwaSortOrder(order: com.example.network.ManhwaSortOrder) {
        if (_manhwaSelectedSortOrder.value == order && _manhwaFeed.value.isNotEmpty()) return
        _manhwaSelectedSortOrder.value = order
        loadManhwaBrowseFeed(forceRefresh = true)
    }

    fun setManhwaBrowseFilters(
        order: com.example.network.ManhwaSortOrder = _manhwaSelectedSortOrder.value,
        status: com.example.network.ManhwaStatusFilter = _manhwaSelectedStatus.value,
        genreIds: Set<String> = _manhwaSelectedGenreIds.value
    ) {
        val cleanGenres = genreIds.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val changed = _manhwaSelectedSortOrder.value != order ||
            _manhwaSelectedStatus.value != status ||
            _manhwaSelectedGenreIds.value != cleanGenres
        _manhwaSelectedSortOrder.value = order
        _manhwaSelectedStatus.value = status
        _manhwaSelectedGenreIds.value = cleanGenres
        if (changed || _manhwaFeed.value.isEmpty()) {
            loadManhwaBrowseFeed(forceRefresh = true)
        }
    }

    fun resetManhwaFilters() {
        val hadFilters = _manhwaSelectedStatus.value != com.example.network.ManhwaStatusFilter.ALL ||
            _manhwaSelectedGenreIds.value.isNotEmpty() ||
            _manhwaSelectedSortOrder.value != com.example.network.ManhwaSortOrder.LATEST_RELEASE
        _manhwaSelectedSortOrder.value = com.example.network.ManhwaSortOrder.LATEST_RELEASE
        _manhwaSelectedStatus.value = com.example.network.ManhwaStatusFilter.ALL
        _manhwaSelectedGenreIds.value = emptySet()
        if (hadFilters || _manhwaFeed.value.isEmpty()) {
            loadManhwaBrowseFeed(forceRefresh = true)
        }
    }

    fun setManhwaSearchQuery(query: String) {
        val clean = query.trim()
        if (_manhwaSearchQuery.value == clean) return
        _manhwaSearchQuery.value = clean
        loadManhwaBrowseFeed(forceRefresh = true)
    }

    fun loadManhwaFeed(forceRefresh: Boolean = false) {
        loadManhwaBrowseFeed(forceRefresh = forceRefresh)
    }

    fun loadManhwaBrowseFeed(forceRefresh: Boolean = false) {
        hasRequestedManhwaCatalogs.set(true)
        if (!forceRefresh && _manhwaFeed.value.isNotEmpty()) return

        val query = _manhwaSearchQuery.value
        val order = _manhwaSelectedSortOrder.value
        val status = _manhwaSelectedStatus.value
        val genreIds = _manhwaSelectedGenreIds.value
        val isDefaultUnfilteredCatalog = query.isBlank() &&
            status == com.example.network.ManhwaStatusFilter.ALL &&
            genreIds.isEmpty()

        // Reuse already-loaded catalog cache immediately when switching back to an unfiltered catalog
        if (!forceRefresh && isDefaultUnfilteredCatalog) {
            val cachedCatalog = _manhwaCatalogStates.value[order]
            if (cachedCatalog != null && cachedCatalog.items.isNotEmpty()) {
                _manhwaFeed.value = cachedCatalog.items
                _manhwaCurrentPage.value = cachedCatalog.currentPage
                _manhwaCanLoadMore.value = cachedCatalog.canLoadMore
                _manhwaError.value = null
                _isManhwaLoading.value = false
                return
            }
        }

        manhwaJob?.cancel()
        manhwaLoadMoreJob?.cancel()
        _isManhwaLoading.value = true
        _isManhwaLoadingMore.value = false
        _manhwaError.value = null
        _manhwaCurrentPage.value = 1
        _manhwaCanLoadMore.value = true

        manhwaJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val pageResult = com.example.network.ManhwaReadScraper.getFeedPage(
                    page = 1,
                    query = query,
                    order = order,
                    status = status,
                    genreIds = genreIds,
                    forceRefresh = forceRefresh,
                    context = getApplication()
                )
                val seenKeys = mutableSetOf<String>()
                val deduped = pageResult.items.filter { item ->
                    seenKeys.add(normalizeManhwaDedupeKey(item))
                }
                _manhwaFeed.value = deduped
                _manhwaCanLoadMore.value = pageResult.hasNextPage && deduped.isNotEmpty()
                if (isDefaultUnfilteredCatalog && deduped.isNotEmpty()) {
                    updateManhwaCatalogState(order) {
                        it.copy(
                            items = deduped,
                            isLoading = false,
                            isLoadingMore = false,
                            error = null,
                            currentPage = 1,
                            canLoadMore = pageResult.hasNextPage
                        )
                    }
                }
                if (deduped.isEmpty()) {
                    if (!isDeviceNetworkOnline()) {
                        _manhwaError.value = "No internet connection"
                    } else if (isDefaultUnfilteredCatalog) {
                        _manhwaError.value = "No manhwa available"
                    }
                }
                _isManhwaLoading.value = false
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _manhwaError.value = if (!isDeviceNetworkOnline()) {
                    "No internet connection"
                } else {
                    e.message ?: "Failed to load ManhwaRead catalog"
                }
                _isManhwaLoading.value = false
            }
        }
    }

    fun loadMoreManhwa() {
        loadMoreManhwaBrowse()
    }

    fun loadMoreManhwaBrowse() {
        if (_isManhwaLoading.value || _isManhwaLoadingMore.value || !_manhwaCanLoadMore.value) return

        val query = _manhwaSearchQuery.value
        val order = _manhwaSelectedSortOrder.value
        val status = _manhwaSelectedStatus.value
        val genreIds = _manhwaSelectedGenreIds.value
        _isManhwaLoadingMore.value = true

        manhwaLoadMoreJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                var candidatePage = _manhwaCurrentPage.value + 1
                var attempts = 0
                val maxAttempts = 3

                while (attempts < maxAttempts) {
                    attempts++
                    val pageResult = com.example.network.ManhwaReadScraper.getFeedPage(
                        page = candidatePage,
                        query = query,
                        order = order,
                        status = status,
                        genreIds = genreIds,
                        context = getApplication()
                    )
                    if (pageResult.items.isEmpty()) {
                        _manhwaCanLoadMore.value = false
                        break
                    }

                    val existingKeys = _manhwaFeed.value.map { normalizeManhwaDedupeKey(it) }.toMutableSet()
                    val filtered = pageResult.items.filter { item ->
                        existingKeys.add(normalizeManhwaDedupeKey(item))
                    }

                    _manhwaCurrentPage.value = candidatePage
                    if (filtered.isNotEmpty()) {
                        _manhwaFeed.value = _manhwaFeed.value + filtered
                        _manhwaCanLoadMore.value = pageResult.hasNextPage
                        break
                    } else if (!pageResult.hasNextPage) {
                        _manhwaCanLoadMore.value = false
                        break
                    } else {
                        candidatePage++
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.util.Log.e("MainViewModel", "Failed to load more Manhwa: ${e.message}", e)
            } finally {
                _isManhwaLoadingMore.value = false
            }
        }
    }

    fun openManhwaSeries(item: com.example.network.ManhwaMediaItem) {
        resetScrollPosition("manhwa_series_${com.example.network.ManhwaReadScraper.normalizeSeriesKey(item)}")
        navigateTo(ScreenState.ManhwaSeries(item))
    }

    fun openManhwaReader(
        series: com.example.network.ManhwaMediaItem,
        chapter: com.example.network.ManhwaChapterItem,
        chapters: List<com.example.network.ManhwaChapterItem> = emptyList()
    ) {
        navigateTo(ScreenState.ManhwaReader(series = series, chapter = chapter, chapters = chapters))
    }

    fun downloadManhwaChapter(
        series: com.example.network.ManhwaMediaItem,
        chapter: com.example.network.ManhwaChapterItem
    ): com.example.downloads.ManhwaChapterDownload {
        return com.example.downloads.ManhwaDownloadManager.enqueueChapter(
            context = getApplication(),
            series = series,
            chapter = chapter
        )
    }

    fun downloadManhwaChapters(
        series: com.example.network.ManhwaMediaItem,
        chapters: List<com.example.network.ManhwaChapterItem>
    ): Int {
        return com.example.downloads.ManhwaDownloadManager.enqueueChapters(
            context = getApplication(),
            series = series,
            chapters = chapters
        )
    }

    fun pauseManhwaChapterDownload(downloadId: String) {
        com.example.downloads.ManhwaDownloadManager.pauseChapter(getApplication(), downloadId)
    }

    fun resumeManhwaChapterDownload(downloadId: String) {
        com.example.downloads.ManhwaDownloadManager.resumeOrRetryChapter(getApplication(), downloadId)
    }

    fun deleteManhwaChapterDownload(downloadId: String) {
        com.example.downloads.ManhwaDownloadManager.deleteChapter(getApplication(), downloadId)
    }

    fun deleteManhwaSeriesDownloads(seriesId: String) {
        com.example.downloads.ManhwaDownloadManager.deleteSeriesDownloads(getApplication(), seriesId)
    }

    fun clearCompletedManhwaDownloads() {
        com.example.downloads.ManhwaDownloadManager.clearCompleted(getApplication())
    }

    private fun parseManhwaSavedJsonArray(rawJson: String?): List<ManhwaSavedItem> {
        if (rawJson.isNullOrBlank()) return emptyList()
        val arr = JSONArray(rawJson)
        val result = ArrayList<ManhwaSavedItem>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            val title = obj.optString("title", "").trim()
            val seriesUrl = obj.optString("seriesUrl", "").trim()
            if (id.isEmpty() && title.isEmpty() && seriesUrl.isEmpty()) continue
            result.add(
                ManhwaSavedItem(
                    id = id.ifEmpty {
                        com.example.network.ManhwaReadScraper.normalizeSeriesKey(id, title, seriesUrl)
                    },
                    title = title.ifEmpty { id },
                    posterUrl = obj.optString("posterUrl", "").trim(),
                    seriesUrl = seriesUrl,
                    latestChapter = obj.optString("latestChapter", "").trim(),
                    rating = obj.optString("rating", "").trim(),
                    savedAt = obj.optLong("savedAt", System.currentTimeMillis())
                )
            )
        }
        return result
    }

    private fun serializeManhwaSavedJsonArray(items: List<ManhwaSavedItem>): String {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("posterUrl", item.posterUrl)
                    put("seriesUrl", item.seriesUrl)
                    put("latestChapter", item.latestChapter)
                    put("rating", item.rating)
                    put("savedAt", item.savedAt)
                }
            )
        }
        return arr.toString()
    }

    private fun loadSavedManhwaItems() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val prefs = getApplication<Application>().getSharedPreferences("manhwa_saved_prefs", Context.MODE_PRIVATE)
                val diskList = parseManhwaSavedJsonArray(prefs.getString("saved_manhwa_json", null))
                    .distinctBy { com.example.network.ManhwaReadScraper.normalizeSeriesKey(it.id, it.title, it.seriesUrl) }
                synchronized(manhwaSavedLock) {
                    val preAdded = _savedManhwaItems.value
                    val combined = (preAdded + diskList.filterNot {
                        com.example.network.ManhwaReadScraper.normalizeSeriesKey(it.id, it.title, it.seriesUrl) in preHydrationRemovedManhwaSavedKeys
                    }).distinctBy { com.example.network.ManhwaReadScraper.normalizeSeriesKey(it.id, it.title, it.seriesUrl) }
                    preHydrationRemovedManhwaSavedKeys.clear()
                    _savedManhwaItems.value = combined
                    _savedManhwaKeys.value = combined.map {
                        com.example.network.ManhwaReadScraper.normalizeSeriesKey(it.id, it.title, it.seriesUrl)
                    }.toSet()
                }
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error loading saved Manhwa items", e)
            } finally {
                manhwaSavedHydratedSignal.complete(Unit)
            }
        }
    }

    private fun persistManhwaSavedItemsSync(list: List<ManhwaSavedItem>) {
        synchronized(manhwaSavedDiskLock) {
            try {
                val prefs = getApplication<Application>().getSharedPreferences("manhwa_saved_prefs", Context.MODE_PRIVATE)
                prefs.edit().putString("saved_manhwa_json", serializeManhwaSavedJsonArray(list)).commit()
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error saving Manhwa items", e)
            }
        }
    }

    private fun persistManhwaSavedItems() {
        viewModelScope.launch(Dispatchers.IO) {
            manhwaSavedHydratedSignal.await()
            val latest = synchronized(manhwaSavedLock) { _savedManhwaItems.value }
            persistManhwaSavedItemsSync(latest)
        }
    }

    fun isManhwaSaved(item: ManhwaMediaItem): Boolean {
        val key = com.example.network.ManhwaReadScraper.normalizeSeriesKey(item)
        return _savedManhwaKeys.value.contains(key) ||
            _savedManhwaItems.value.any {
                com.example.network.ManhwaReadScraper.normalizeSeriesKey(it.id, it.title, it.seriesUrl) == key
            }
    }

    fun toggleSaveManhwa(item: ManhwaMediaItem): Boolean {
        val key = com.example.network.ManhwaReadScraper.normalizeSeriesKey(item)
        val nowSaved: Boolean = synchronized(manhwaSavedLock) {
            val current = _savedManhwaItems.value
            val exists = current.any {
                com.example.network.ManhwaReadScraper.normalizeSeriesKey(it.id, it.title, it.seriesUrl) == key
            }
            if (!manhwaSavedHydratedSignal.isCompleted) {
                if (exists) {
                    preHydrationRemovedManhwaSavedKeys.add(key)
                } else {
                    preHydrationRemovedManhwaSavedKeys.remove(key)
                }
            }
            val updated = if (exists) {
                current.filterNot {
                    com.example.network.ManhwaReadScraper.normalizeSeriesKey(it.id, it.title, it.seriesUrl) == key
                }
            } else {
                val newEntry = ManhwaSavedItem(
                    id = item.id.trim().ifEmpty { key },
                    title = item.title.trim().ifEmpty { key },
                    posterUrl = item.posterUrl.trim(),
                    seriesUrl = item.seriesUrl.trim(),
                    latestChapter = item.latestChapter.trim(),
                    rating = item.rating.trim(),
                    savedAt = System.currentTimeMillis()
                )
                listOf(newEntry) + current
            }
            _savedManhwaItems.value = updated
            _savedManhwaKeys.value = updated.map {
                com.example.network.ManhwaReadScraper.normalizeSeriesKey(it.id, it.title, it.seriesUrl)
            }.toSet()
            !exists
        }
        persistManhwaSavedItems()
        scheduleAutoCloudSync()
        return nowSaved
    }

    fun removeManhwaFromSaved(item: ManhwaMediaItem) {
        val key = com.example.network.ManhwaReadScraper.normalizeSeriesKey(item)
        val removed = synchronized(manhwaSavedLock) {
            val current = _savedManhwaItems.value
            val updated = current.filterNot {
                com.example.network.ManhwaReadScraper.normalizeSeriesKey(it.id, it.title, it.seriesUrl) == key
            }
            if (!manhwaSavedHydratedSignal.isCompleted) {
                preHydrationRemovedManhwaSavedKeys.add(key)
            }
            if (updated.size != current.size) {
                _savedManhwaItems.value = updated
                _savedManhwaKeys.value = updated.map {
                    com.example.network.ManhwaReadScraper.normalizeSeriesKey(it.id, it.title, it.seriesUrl)
                }.toSet()
                true
            } else {
                false
            }
        }
        if (removed) {
            persistManhwaSavedItems()
            scheduleAutoCloudSync()
        }
    }

    private fun parseKanimeHistoryJsonArray(rawJson: String?): List<KanimeHistoryItem> {
        if (rawJson.isNullOrBlank()) return emptyList()
        val arr = JSONArray(rawJson)
        val result = ArrayList<KanimeHistoryItem>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            val title = obj.optString("title", "").trim()
            val episodeUrl = obj.optString("episodeUrl", "").trim()
            if (id.isEmpty() && title.isEmpty() && episodeUrl.isEmpty()) continue
            result.add(
                KanimeHistoryItem(
                    id = id.ifEmpty { episodeUrl },
                    seriesId = obj.optString("seriesId", "").trim(),
                    title = title.ifEmpty { id },
                    seriesTitle = obj.optString("seriesTitle", "").trim(),
                    episodeNumber = obj.optInt("episodeNumber", 1).coerceAtLeast(1),
                    posterUrl = obj.optString("posterUrl", "").trim(),
                    episodeUrl = episodeUrl,
                    watchedAt = obj.optLong("watchedAt", System.currentTimeMillis())
                )
            )
        }
        return result
    }

    private fun serializeKanimeHistoryJsonArray(items: List<KanimeHistoryItem>): String {
        val arr = JSONArray()
        for (item in items.take(MAX_KANIME_HISTORY_ITEMS)) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("seriesId", item.seriesId)
                    put("title", item.title)
                    put("seriesTitle", item.seriesTitle)
                    put("episodeNumber", item.episodeNumber)
                    put("posterUrl", item.posterUrl)
                    put("episodeUrl", item.episodeUrl)
                    put("watchedAt", item.watchedAt)
                }
            )
        }
        return arr.toString()
    }

    private fun loadKanimeHistoryItems() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val prefs = getApplication<Application>().getSharedPreferences("kanime_history_prefs", Context.MODE_PRIVATE)
                val diskList = parseKanimeHistoryJsonArray(prefs.getString("kanime_history_json", null))
                    .distinctBy { it.id.lowercase() }
                    .take(MAX_KANIME_HISTORY_ITEMS)
                synchronized(kanimeHistoryLock) {
                    val preAdded = _kanimeHistoryItems.value
                    val combined = (preAdded + diskList.filterNot {
                        it.id.lowercase() in preHydrationRemovedKanimeHistoryIds
                    }).distinctBy { it.id.lowercase() }.take(MAX_KANIME_HISTORY_ITEMS)
                    preHydrationRemovedKanimeHistoryIds.clear()
                    _kanimeHistoryItems.value = combined
                }
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error loading Kanime history", e)
            } finally {
                kanimeHistoryHydratedSignal.complete(Unit)
            }
        }
    }

    private fun persistKanimeHistoryItemsSync(list: List<KanimeHistoryItem>) {
        synchronized(kanimeHistoryDiskLock) {
            try {
                val prefs = getApplication<Application>().getSharedPreferences("kanime_history_prefs", Context.MODE_PRIVATE)
                prefs.edit().putString("kanime_history_json", serializeKanimeHistoryJsonArray(list)).commit()
            } catch (e: Exception) {
                android.util.Log.e("MainViewModel", "Error saving Kanime history", e)
            }
        }
    }

    private fun persistKanimeHistoryItems() {
        viewModelScope.launch(Dispatchers.IO) {
            kanimeHistoryHydratedSignal.await()
            val latest = synchronized(kanimeHistoryLock) { _kanimeHistoryItems.value }
            persistKanimeHistoryItemsSync(latest)
        }
    }

    /**
     * Records a watched Kanime episode locally. Strictly device-local and NEVER triggers Supabase sync.
     */
    fun recordKanimeHistory(
        episode: com.example.network.KanimeEpisodeItem,
        resolvedTitle: String? = null,
        seriesItem: KstreamMediaItem? = null,
        resolvedPosterUrl: String? = null
    ) {
        val rawTitle = resolvedTitle?.takeIf { it.isNotBlank() } ?: episode.title
        val epUrl = episode.episodeUrl.trim()
        val sTitle = seriesItem?.title
            ?.let { com.example.network.kstreamScraper.cleanSeriesTitle(it) }
            ?.ifBlank { com.example.network.kstreamScraper.cleanSeriesTitle(rawTitle) }
            ?: com.example.network.kstreamScraper.cleanSeriesTitle(rawTitle).ifBlank { rawTitle }
        val seriesKey = com.example.network.kstreamScraper.normalizeSeriesKey(
            id = seriesItem?.id.orEmpty(),
            title = sTitle,
            episodeUrl = epUrl.ifEmpty { seriesItem?.episodeUrl.orEmpty() }
        )
        val epNum = episode.episodeNumber.coerceAtLeast(1)
        val entryId = com.example.network.kstreamScraper.buildHistoryEntryId(
            episodeUrl = epUrl,
            seriesKey = seriesKey,
            episodeNumber = epNum
        )
        val bestPoster = episode.posterUrl.trim()
            .ifEmpty { resolvedPosterUrl?.trim().orEmpty() }
            .ifEmpty { seriesItem?.posterUrl?.trim().orEmpty() }

        val entry = KanimeHistoryItem(
            id = entryId,
            seriesId = seriesItem?.id?.trim()?.ifEmpty { seriesKey } ?: seriesKey,
            title = rawTitle.ifBlank { "$sTitle - Episode $epNum" },
            seriesTitle = sTitle.ifBlank { rawTitle },
            episodeNumber = epNum,
            posterUrl = bestPoster,
            episodeUrl = epUrl.ifEmpty { seriesItem?.episodeUrl.orEmpty() },
            watchedAt = System.currentTimeMillis()
        )

        synchronized(kanimeHistoryLock) {
            if (!kanimeHistoryHydratedSignal.isCompleted) {
                preHydrationRemovedKanimeHistoryIds.remove(entry.id.lowercase())
            }
            val current = _kanimeHistoryItems.value
            val updated = (listOf(entry) + current.filterNot {
                it.id.equals(entry.id, ignoreCase = true)
            }).take(MAX_KANIME_HISTORY_ITEMS)
            _kanimeHistoryItems.value = updated
        }
        persistKanimeHistoryItems()
    }

    fun removeKanimeFromHistory(historyId: String) {
        val cleanId = historyId.trim()
        if (cleanId.isEmpty()) return
        val removed = synchronized(kanimeHistoryLock) {
            val current = _kanimeHistoryItems.value
            val updated = current.filterNot { it.id.equals(cleanId, ignoreCase = true) }
            if (!kanimeHistoryHydratedSignal.isCompleted) {
                preHydrationRemovedKanimeHistoryIds.add(cleanId.lowercase())
            }
            if (updated.size != current.size) {
                _kanimeHistoryItems.value = updated
                true
            } else {
                false
            }
        }
        if (removed) {
            persistKanimeHistoryItems()
        }
    }

    fun clearKanimeHistory() {
        synchronized(kanimeHistoryLock) {
            if (!kanimeHistoryHydratedSignal.isCompleted) {
                _kanimeHistoryItems.value.forEach {
                    preHydrationRemovedKanimeHistoryIds.add(it.id.lowercase())
                }
            }
            _kanimeHistoryItems.value = emptyList()
        }
        viewModelScope.launch(Dispatchers.IO) {
            kanimeHistoryHydratedSignal.await()
            persistKanimeHistoryItemsSync(emptyList())
        }
    }

    fun cancelVideoResolution() {
        resolveVideoJob?.cancel()
        resolveVideoJob = null
        kanimeStreamJob?.cancel()
        kanimeStreamJob = null
        _resolvingCardId.value = null
        _resolvingVideoStatus.value = null
        _videoResolutionError.value = null
    }

    fun playKanimeEpisode(
        episode: com.example.network.KanimeEpisodeItem,
        cardId: String? = null,
        seriesItem: com.example.network.KstreamMediaItem? = null,
        resolvedPosterUrl: String? = null
    ) {
        resolveVideoJob?.cancel()
        resolveVideoJob = null
        kanimeStreamJob?.cancel()
        kanimeStreamJob = null
        // If another inline video was playing, close it cleanly before resolving this episode
        val currentInline = _activeInlineVideo.value
        if (currentInline != null && currentInline.cardId != cardId) {
            closeInlineVideo(currentInline.cardId)
        }
        _videoResolutionError.value = null
        _resolvingCardId.value = cardId
        _resolvingVideoStatus.value = "Resolving stream for ${episode.title}..."
        kanimeStreamJob = viewModelScope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                val resolved = com.example.network.kstreamScraper.resolveStream(episode.episodeUrl)
                ensureActive()
                if (resolved != null && resolved.qualities.isNotEmpty()) {
                    val streamTitle = if (resolved.title.isNotBlank()) resolved.title else episode.title
                    val cleanEpisodeQualities = normalizeAndSortQualities(resolved.qualities)
                    withContext(Dispatchers.Main) {
                        ensureActive()
                        val player = sharedPlayerManager.getPlayer()
                        com.example.ui.components.PlayerSessionTracker.clearSession(player)
                        player.playWhenReady = true
                    }
                    val primaryReferer = cleanEpisodeQualities.firstOrNull { it.isDefault }?.headers?.get("Referer")
                        ?: cleanEpisodeQualities.firstOrNull()?.headers?.get("Referer")
                        ?: resolved.qualities.firstOrNull()?.headers?.get("Referer")
                        ?: "https://hstream.moe/"
                    val streamHeaders = mapOf(
                        "Referer" to primaryReferer,
                        "User-Agent" to com.example.ui.components.PlayerFactory.DEFAULT_UA
                    )
                    if (cardId != null) {
                        _activeInlineVideo.value = ActiveInlineVideoPlayback(
                            cardId = cardId,
                            title = streamTitle,
                            qualities = cleanEpisodeQualities,
                            subtitles = resolved.subtitles,
                            headers = streamHeaders,
                            initialPositionMs = 0L
                        )
                    } else {
                        _activeInlineVideo.value = null
                        lastInlineCardId = null
                        _activeVideo.value = ActiveVideoPlayback(
                            title = streamTitle,
                            qualities = cleanEpisodeQualities,
                            subtitles = resolved.subtitles,
                            headers = streamHeaders,
                            startInLandscape = true
                        )
                    }
                    recordKanimeHistory(
                        episode = episode,
                        resolvedTitle = streamTitle,
                        seriesItem = seriesItem,
                        resolvedPosterUrl = resolvedPosterUrl
                    )
                    if (currentJob != null && kanimeStreamJob === currentJob) {
                        _resolvingCardId.value = null
                    }
                } else if (currentJob != null && kanimeStreamJob === currentJob) {
                    _videoResolutionError.value = "Failed to extract video stream from episode."
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) {
                    if (currentJob != null && kanimeStreamJob === currentJob) {
                        _resolvingCardId.value = null
                    }
                    throw e
                }
                if (currentJob != null && kanimeStreamJob === currentJob) {
                    _videoResolutionError.value = e.message ?: "Failed to extract video stream."
                }
            } finally {
                if (currentJob != null && kanimeStreamJob === currentJob) {
                    _resolvingVideoStatus.value = null
                    kanimeStreamJob = null
                }
            }
        }.also { it.start() }
    }

    private fun normalizeAndSortQualities(rawQualities: List<StreamQuality>): List<StreamQuality> {
        if (rawQualities.isEmpty()) return emptyList()

        val mapped = rawQualities.mapNotNull { q ->
            val tierLabel = com.example.ui.components.resolveAllowedQualityLabel(q.quality, q.url)
            if (tierLabel != null) {
                q.copy(quality = tierLabel)
            } else {
                null
            }
        }

        val candidates = if (mapped.isNotEmpty()) {
            mapped
        } else {
            val bestFallback = rawQualities.firstOrNull { it.isDefault } ?: rawQualities.first()
            listOf(bestFallback.copy(quality = "720p", isDefault = true))
        }

        val deduplicated = candidates
            .groupBy { it.quality }
            .map { (tierLabel, group) ->
                val hasDefault = group.any { it.isDefault }
                val primary = group.firstOrNull { it.isDefault }
                    ?: group.firstOrNull { it.format.equals("MP4", ignoreCase = true) && it.url.contains("phncdn.com", ignoreCase = true) }
                    ?: group.firstOrNull { it.format.equals("HLS", ignoreCase = true) }
                    ?: group.first()
                val extraFallbacks = (primary.fallbackCandidates + group.filter { it.url != primary.url })
                    .distinctBy { it.url }
                primary.copy(
                    quality = tierLabel,
                    isDefault = hasDefault,
                    fallbackCandidates = extraFallbacks
                )
            }
            .sortedByDescending { q ->
                when (q.quality) {
                    "VR 360" -> 2880
                    "2160p" -> 2160
                    "1440p" -> 1440
                    "1080p 48fps" -> 1085
                    "1080p" -> 1080
                    "720p" -> 720
                    else -> 0
                }
            }

        return if (deduplicated.any { it.isDefault }) {
            deduplicated
        } else {
            val targetDefaultIdx = deduplicated.indexOfFirst { !it.quality.contains("vr", ignoreCase = true) }
                .let { if (it != -1) it else 0 }
            deduplicated.mapIndexed { index, item ->
                if (index == targetDefaultIdx) item.copy(isDefault = true) else item
            }
        }
    }

    // ==========================================
    // CUSTOM PORNHUB CATALOGUE METADATA CACHE & VAULT SAVE HELPERS
    // ==========================================
    private val pornhubSceneMetaCache = synchronizedLruMap<String, com.example.network.PornhubSceneMetadata>(MAX_PORNHUB_META_CACHE)
    private val savingPornhubItemKeys = ConcurrentHashMap.newKeySet<String>()

    private fun applyCachedPornhubEnrichment(item: PornhubVideoItem): PornhubVideoItem {
        val cached = pornhubSceneMetaCache[item.id.lowercase()] ?: return item
        val mergedChips = buildList<PornhubPerformerChip> {
            cached.performerChips.forEach { chip ->
                if (none { it.name.equals(chip.name, ignoreCase = true) }) {
                    add(chip)
                }
            }
            item.performers.forEach { chip ->
                if (none { it.name.equals(chip.name, ignoreCase = true) }) {
                    add(chip)
                }
            }
        }
        val primaryChip = mergedChips.firstOrNull()
        val resolvedMillis = cached.uploadDateMillis ?: item.uploadDateMillis
        val resolvedDateStr = PornhubScraper.formatMillisToCardDate(resolvedMillis)
            .ifBlank { item.formattedDate }
            .ifBlank { PornhubScraper.formatRawPornhubDate(item.uploadDateText).second }

        return item.copy(
            uploaderName = primaryChip?.name
                ?: cached.firstPerformerName?.takeIf { it.isNotBlank() }
                ?: item.uploaderName,
            uploaderUrl = primaryChip?.profileUrl ?: item.uploaderUrl,
            performers = mergedChips,
            uploadDateMillis = resolvedMillis,
            formattedDate = resolvedDateStr,
            studioName = "PornHub",
            previewVideoUrl = item.previewVideoUrl?.takeIf { it.isNotBlank() } ?: cached.previewVideoUrl,
            isMetadataEnriched = true
        )
    }

    private fun putPornhubSceneMeta(key: String, meta: com.example.network.PornhubSceneMetadata) {
        pornhubSceneMetaCache[key] = meta
    }

    private fun savePornhubItemToVault(
        item: PornhubVideoItem,
        onResult: (Boolean, String) -> Unit
    ) {
        val itemKey = item.id.lowercase()
        val sceneId = if (item.id.startsWith("ph_", ignoreCase = true)) item.id else "ph_${item.id}"
        if (!savingPornhubItemKeys.add(itemKey)) return
        markHomeSceneSaving(sceneId, true)

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val richMeta = pornhubSceneMetaCache[itemKey] ?: try {
                    VideoResolvers.extractPornhubMetadata(item.videoUrl)?.also { fetched ->
                        putPornhubSceneMeta(itemKey, fetched)
                    }
                } catch (_: Exception) {
                    null
                }

                val finalTitle = richMeta?.title?.takeIf { it.isNotBlank() } ?: item.title
                val finalCover = richMeta?.coverUrl?.takeIf { it.isNotBlank() } ?: item.coverUrl
                val finalDateMillis = richMeta?.uploadDateMillis
                    ?: VideoResolvers.parsePornhubDateToMillis(item.uploadDateText)
                    ?: System.currentTimeMillis()

                val extractedPerformers: List<Pair<String, String?>> = when {
                    !richMeta?.performers.isNullOrEmpty() -> richMeta!!.performers
                    !richMeta?.firstPerformerName.isNullOrBlank() -> listOf(
                        richMeta!!.firstPerformerName!! to richMeta.firstPerformerAvatarUrl
                    )
                    item.uploaderName.isNotBlank() && !item.uploaderName.equals("PornHub", ignoreCase = true) -> listOf(
                        item.uploaderName.trim() to null
                    )
                    else -> emptyList()
                }

                // 1. Link "PornHub" Studio only if already saved by the user; do not auto-save studios on scene save
                val currentStudios = repository.allStudios.first()
                val existingStudio = currentStudios.firstOrNull {
                    it.name.trim().equals("PornHub", ignoreCase = true)
                }
                val studioIds = if (existingStudio != null) listOf(existingStudio.id) else emptyList()

                // 2. Link only performers that are already saved by the user; do not auto-save performers on scene save
                val actorIds = mutableListOf<String>()
                if (extractedPerformers.isNotEmpty()) {
                    val currentActors = repository.allActors.first()
                    for ((perfNameRaw, _) in extractedPerformers) {
                        val perfName = perfNameRaw.trim()
                        if (perfName.isBlank()) continue
                        val existingActor = currentActors.firstOrNull {
                            it.name.trim().equals(perfName, ignoreCase = true)
                        }
                        if (existingActor != null && existingActor.id !in actorIds) {
                            actorIds.add(existingActor.id)
                        }
                    }
                }

                // 3. Insert or update LinkEntity in Vault & sync StashScene metadata in Saved without inserting studio/actors
                val stashTag = "ph_${item.id}"
                val existingLinks = repository.allLinks.first()
                val existingLink = existingLinks.firstOrNull {
                    it.stashDbId.equals(stashTag, ignoreCase = true) ||
                        it.urlHD?.contains(item.id, ignoreCase = true) == true
                }

                val backupCovers = listOfNotNull(
                    item.fallbackCoverUrl,
                    item.coverUrl.takeIf { it != finalCover },
                    richMeta?.coverUrl?.takeIf { it != finalCover }
                ).filter { it.isNotBlank() }.distinct()

                val linkToSave = if (existingLink != null) {
                    existingLink.copy(
                        title = finalTitle,
                        coverImage = finalCover.ifBlank { existingLink.coverImage },
                        galleryUrls = (backupCovers + existingLink.galleryUrls).distinct(),
                        urlHD = item.videoUrl,
                        actorIds = (actorIds + existingLink.actorIds).distinct(),
                        studioIds = (studioIds + existingLink.studioIds).distinct(),
                        assignedDate = existingLink.assignedDate ?: finalDateMillis
                    )
                } else {
                    LinkEntity(
                        id = UUID.randomUUID().toString(),
                        stashDbId = stashTag,
                        title = finalTitle,
                        coverImage = finalCover,
                        galleryUrls = backupCovers,
                        urlHD = item.videoUrl,
                        actorIds = actorIds,
                        studioIds = studioIds,
                        assignedDate = finalDateMillis
                    )
                }

                repository.insertLink(linkToSave)

                val customPhCatalogues = _customPornhubCatalogues.value
                fun resolvePhCatalogueAvatar(name: String, explicitAvatar: String?, profileUrl: String?): String? {
                    val direct = explicitAvatar?.trim()?.takeIf { it.isNotBlank() && !isStashDbOrJavStashAvatarUrl(it) }
                    if (direct != null) return direct
                    val fromChips = item.performers.firstOrNull {
                        it.name.equals(name, ignoreCase = true) && !it.avatarUrl.isNullOrBlank()
                    }?.avatarUrl?.trim()?.takeIf { it.isNotBlank() && !isStashDbOrJavStashAvatarUrl(it) }
                    if (fromChips != null) return fromChips
                    return customPhCatalogues.firstOrNull { cat ->
                        (!profileUrl.isNullOrBlank() && cat.profileUrl.equals(profileUrl, ignoreCase = true)) ||
                            cat.modelName.equals(name, ignoreCase = true)
                    }?.avatarUrl?.trim()?.takeIf { it.isNotBlank() && !isStashDbOrJavStashAvatarUrl(it) }
                }

                val savedPerformers = extractedPerformers.mapNotNull { (perfNameRaw, perfAvatar) ->
                    val perfName = perfNameRaw.trim()
                    if (perfName.isBlank()) return@mapNotNull null
                    val matchedChip = item.performers.firstOrNull { it.name.equals(perfName, ignoreCase = true) }
                    val profileUrl = matchedChip?.profileUrl?.takeIf { it.isNotBlank() }
                        ?: item.uploaderUrl?.takeIf {
                            it.isNotBlank() && perfName.equals(item.uploaderName.trim(), ignoreCase = true)
                        }
                    val resolvedAvatar = resolvePhCatalogueAvatar(perfName, perfAvatar, profileUrl)
                    StashPerformer(
                        id = profileUrl?.let { PornhubScraper.buildActorProfilePerformerId(it) }
                            ?: "ph_perf_${perfName.lowercase().replace(NON_ALNUM_REGEX, "_")}",
                        name = perfName,
                        imageUrl = resolvedAvatar
                    )
                }
                val dateIso = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                    .format(java.util.Date(finalDateMillis))
                val savedPhScene = StashScene(
                    id = stashTag,
                    title = finalTitle,
                    date = dateIso,
                    studioId = "pornhub",
                    studioName = "PornHub",
                    coverUrl = finalCover.ifBlank { null },
                    fallbackCoverUrl = item.fallbackCoverUrl?.takeIf { it.isNotBlank() && it != finalCover },
                    femalePerformers = savedPerformers,
                    allPerformers = savedPerformers,
                    durationSeconds = StashDbApiService.parseDurationToSeconds(item.duration),
                    studioUrl = item.uploaderUrl?.takeIf { it.isNotBlank() },
                    sceneUrls = listOf(com.example.network.StashSceneLink(url = item.videoUrl, type = "PornHub")),
                    isJavStash = false
                )
                preHydrationDeletedSavedSceneKeys.remove(stashTag.lowercase())
                updateSavedCatalogScenesLocked { currentSaved ->
                    (
                        listOf(savedPhScene) +
                            currentSaved.filterNot { it.id.equals(stashTag, ignoreCase = true) }
                        ).distinctBy { it.id.trim().lowercase() }
                }
                val coverToCache = finalCover.trim()
                if (coverToCache.startsWith("http", ignoreCase = true)) {
                    com.example.util.PornhubCoverCache.cacheCoverFromUrl(
                        context = getApplication(),
                        sceneId = stashTag,
                        coverUrl = coverToCache
                    )
                }
                awaitAndPersistLatestSavedCatalogScenes()
                scheduleAutoCloudSync()

                withContext(Dispatchers.Main) {
                    onResult(true, "Saved to Vault: $finalTitle")
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                withContext(Dispatchers.Main) {
                    onResult(false, "Failed to save scene: ${e.message ?: "Error"}")
                }
            } finally {
                savingPornhubItemKeys.remove(itemKey)
                markHomeSceneSaving(sceneId, false)
            }
        }
    }

    // =========================================================================
    // Home Catalog State & Actions (StashDB Trending, JAVStash Trending, SexMex Latest, Custom Catalogues)
    // =========================================================================

    private val _rawHomeStashScenes = MutableStateFlow<List<StashScene>>(emptyList())
    private val _homeStashTrendingScenes = MutableStateFlow<List<StashScene>>(emptyList())
    val homeStashTrendingScenes: StateFlow<List<StashScene>> = _homeStashTrendingScenes.asStateFlow()

    private val _isHomeStashLoading = MutableStateFlow(false)
    val isHomeStashLoading: StateFlow<Boolean> = _isHomeStashLoading.asStateFlow()

    private val _isHomeStashLoadingMore = MutableStateFlow(false)
    val isHomeStashLoadingMore: StateFlow<Boolean> = _isHomeStashLoadingMore.asStateFlow()

    private val _homeStashCanLoadMore = MutableStateFlow(false)
    val homeStashCanLoadMore: StateFlow<Boolean> = _homeStashCanLoadMore.asStateFlow()

    private val _homeStashError = MutableStateFlow<String?>(null)
    val homeStashError: StateFlow<String?> = _homeStashError.asStateFlow()

    private var homeStashCurrentPage = 1
    private var homeStashTotalCount = 0
    private var homeStashJob: Job? = null
    private var homeStashLoadMoreJob: Job? = null

    private val _rawHomeJavStashScenes = MutableStateFlow<List<StashScene>>(emptyList())
    private val _homeJavStashTrendingScenes = MutableStateFlow<List<StashScene>>(emptyList())
    val homeJavStashTrendingScenes: StateFlow<List<StashScene>> = _homeJavStashTrendingScenes.asStateFlow()

    private val _isHomeJavStashLoading = MutableStateFlow(false)
    val isHomeJavStashLoading: StateFlow<Boolean> = _isHomeJavStashLoading.asStateFlow()

    private val _isHomeJavStashLoadingMore = MutableStateFlow(false)
    val isHomeJavStashLoadingMore: StateFlow<Boolean> = _isHomeJavStashLoadingMore.asStateFlow()

    private val _homeJavStashCanLoadMore = MutableStateFlow(false)
    val homeJavStashCanLoadMore: StateFlow<Boolean> = _homeJavStashCanLoadMore.asStateFlow()

    private val _homeJavStashError = MutableStateFlow<String?>(null)
    val homeJavStashError: StateFlow<String?> = _homeJavStashError.asStateFlow()

    private var homeJavStashCurrentPage = 1
    private var homeJavStashTotalCount = 0
    private var homeJavStashJob: Job? = null
    private var homeJavStashLoadMoreJob: Job? = null

    private val _rawHomeSexMexScenes = MutableStateFlow<List<StashScene>>(emptyList())
    private val _homeSexMexLatestScenes = MutableStateFlow<List<StashScene>>(emptyList())
    val homeSexMexLatestScenes: StateFlow<List<StashScene>> = _homeSexMexLatestScenes.asStateFlow()

    private val _isHomeSexMexLoading = MutableStateFlow(false)
    val isHomeSexMexLoading: StateFlow<Boolean> = _isHomeSexMexLoading.asStateFlow()

    private val _isHomeSexMexLoadingMore = MutableStateFlow(false)
    val isHomeSexMexLoadingMore: StateFlow<Boolean> = _isHomeSexMexLoadingMore.asStateFlow()

    private val _homeSexMexCanLoadMore = MutableStateFlow(false)
    val homeSexMexCanLoadMore: StateFlow<Boolean> = _homeSexMexCanLoadMore.asStateFlow()

    private val _homeSexMexError = MutableStateFlow<String?>(null)
    val homeSexMexError: StateFlow<String?> = _homeSexMexError.asStateFlow()

    private var homeSexMexNextPageUrl: String? = null
    private var homeSexMexJob: Job? = null
    private var homeSexMexLoadMoreJob: Job? = null

    // SexMex Catalog inline search state
    private val _sexMexSearchQuery = MutableStateFlow("")
    val sexMexSearchQuery: StateFlow<String> = _sexMexSearchQuery.asStateFlow()

    private val _isSexMexSearchExpanded = MutableStateFlow(false)
    val isSexMexSearchExpanded: StateFlow<Boolean> = _isSexMexSearchExpanded.asStateFlow()

    private val _sexMexSearchExecutedQuery = MutableStateFlow("")
    val sexMexSearchExecutedQuery: StateFlow<String> = _sexMexSearchExecutedQuery.asStateFlow()

    private val _sexMexSearchActors = MutableStateFlow<List<StashPerformer>>(emptyList())
    val sexMexSearchActors: StateFlow<List<StashPerformer>> = _sexMexSearchActors.asStateFlow()

    private val _rawSexMexSearchScenes = MutableStateFlow<List<StashScene>>(emptyList())
    private val _sexMexSearchScenes = MutableStateFlow<List<StashScene>>(emptyList())
    val sexMexSearchScenes: StateFlow<List<StashScene>> = _sexMexSearchScenes.asStateFlow()

    private val _isSexMexSearching = MutableStateFlow(false)
    val isSexMexSearching: StateFlow<Boolean> = _isSexMexSearching.asStateFlow()

    private val _isSexMexSearchLoadingMore = MutableStateFlow(false)
    val isSexMexSearchLoadingMore: StateFlow<Boolean> = _isSexMexSearchLoadingMore.asStateFlow()

    private val _sexMexSearchCanLoadMore = MutableStateFlow(false)
    val sexMexSearchCanLoadMore: StateFlow<Boolean> = _sexMexSearchCanLoadMore.asStateFlow()

    private val _sexMexSearchError = MutableStateFlow<String?>(null)
    val sexMexSearchError: StateFlow<String?> = _sexMexSearchError.asStateFlow()

    private var sexMexSearchNextPageUrl: String? = null
    private var sexMexSearchJob: Job? = null
    private var sexMexSearchLoadMoreJob: Job? = null
    private var sexMexSearchDebounceJob: Job? = null

    private val _homePornhubItemsMap = synchronizedLruMap<String, PornhubVideoItem>(MAX_HOME_PORNHUB_ITEMS)

    private val _customPornhubCatalogues = MutableStateFlow<List<CustomPornhubCatalogue>>(emptyList())
    val customPornhubCatalogues: StateFlow<List<CustomPornhubCatalogue>> = _customPornhubCatalogues.asStateFlow()

    private val _rawCustomPornhubCatalogScenes = MutableStateFlow<Map<String, List<StashScene>>>(emptyMap())
    private val _customPornhubCatalogScenes = MutableStateFlow<Map<String, List<StashScene>>>(emptyMap())
    val customPornhubCatalogScenes: StateFlow<Map<String, List<StashScene>>> = _customPornhubCatalogScenes.asStateFlow()

    private val _customPornhubCatalogErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val customPornhubCatalogErrors: StateFlow<Map<String, String>> = _customPornhubCatalogErrors.asStateFlow()

    private val _phPerformerSearchQuery = MutableStateFlow("")
    val phPerformerSearchQuery: StateFlow<String> = _phPerformerSearchQuery.asStateFlow()

    private val _phPerformerSearchResults = MutableStateFlow<List<PornhubPerformerSearchResult>>(emptyList())
    val phPerformerSearchResults: StateFlow<List<PornhubPerformerSearchResult>> = _phPerformerSearchResults.asStateFlow()

    private val _isPhPerformerSearching = MutableStateFlow(false)
    val isPhPerformerSearching: StateFlow<Boolean> = _isPhPerformerSearching.asStateFlow()

    private val _phPerformerSearchError = MutableStateFlow<String?>(null)
    val phPerformerSearchError: StateFlow<String?> = _phPerformerSearchError.asStateFlow()

    private val _phPerformerSearchIsNetworkError = MutableStateFlow(false)
    val phPerformerSearchIsNetworkError: StateFlow<Boolean> = _phPerformerSearchIsNetworkError.asStateFlow()

    private var phPerformerSearchJob: Job? = null
    private val customPornhubJobs = ConcurrentHashMap<String, Job>()

    fun updatePornhubPerformerSearchQuery(query: String, immediate: Boolean = false) {
        _phPerformerSearchQuery.value = query
        phPerformerSearchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            _phPerformerSearchResults.value = emptyList()
            _isPhPerformerSearching.value = false
            _phPerformerSearchError.value = null
            _phPerformerSearchIsNetworkError.value = false
            return
        }
        _isPhPerformerSearching.value = true
        _phPerformerSearchError.value = null
        _phPerformerSearchIsNetworkError.value = false
        phPerformerSearchJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!immediate) delay(220L)
                val outcome = PornhubScraper.searchPerformersWithStatus(trimmed)
                if (phPerformerSearchJob == coroutineContext[Job]) {
                    _phPerformerSearchResults.value = outcome.results
                    _phPerformerSearchError.value = outcome.errorMessage
                    _phPerformerSearchIsNetworkError.value = outcome.isNetworkOrBlockedError
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (phPerformerSearchJob == coroutineContext[Job]) {
                    _phPerformerSearchError.value = e.message ?: "Failed to search Pornhub performers"
                    _phPerformerSearchIsNetworkError.value = true
                }
            } finally {
                if (phPerformerSearchJob == coroutineContext[Job]) {
                    _isPhPerformerSearching.value = false
                }
            }
        }
    }

    fun retryPornhubPerformerSearch() {
        val current = _phPerformerSearchQuery.value.trim()
        if (current.length >= 2) {
            updatePornhubPerformerSearchQuery(current, immediate = true)
        }
    }

    fun resetPornhubPerformerSearch() {
        phPerformerSearchJob?.cancel()
        _phPerformerSearchQuery.value = ""
        _phPerformerSearchResults.value = emptyList()
        _isPhPerformerSearching.value = false
        _phPerformerSearchError.value = null
        _phPerformerSearchIsNetworkError.value = false
    }

    fun addCustomPornhubCatalogue(performer: PornhubPerformerSearchResult): CustomPornhubCatalogue {
        val catId = PornhubScraper.buildCustomCatalogueId(performer.name, performer.profileUrl)
        val newEntry = CustomPornhubCatalogue(
            id = catId,
            modelName = performer.name.trim(),
            profileUrl = performer.profileUrl.trim(),
            avatarUrl = performer.avatarUrl.trim(),
            badgeType = performer.badgeType.ifBlank { "Pornstar" },
            addedAt = System.currentTimeMillis()
        )
        val existingList = _customPornhubCatalogues.value
        val existingIdx = existingList.indexOfFirst { it.id.equals(catId, ignoreCase = true) }
        val updatedList = if (existingIdx >= 0) {
            existingList.toMutableList().apply {
                val cur = this[existingIdx]
                this[existingIdx] = cur.copy(
                    profileUrl = newEntry.profileUrl.ifBlank { cur.profileUrl },
                    avatarUrl = newEntry.avatarUrl.ifBlank { cur.avatarUrl },
                    badgeType = newEntry.badgeType.ifBlank { cur.badgeType }
                )
            }
        } else {
            existingList + newEntry
        }
        _customPornhubCatalogues.value = updatedList
        persistUiPreferencesToDisk()

        viewModelScope.launch(Dispatchers.IO) {
            val currentSett = repository.settings.first() ?: settings.value
            val updatedOrder = if (currentSett.catalogOrder.contains(catId)) {
                currentSett.catalogOrder
            } else {
                currentSett.catalogOrder + catId
            }
            val updatedDisabled = currentSett.disabledCatalogIds.filterNot { it == catId }
            val nextSettings = currentSett.copy(
                catalogOrder = updatedOrder,
                disabledCatalogIds = updatedDisabled
            )
            repository.updateSettings(nextSettings)
            scheduleAutoCloudSync()
        }
        loadScenesForCustomPornhubCatalogue(newEntry, forceRefresh = true)
        return newEntry
    }

    fun deleteCustomPornhubCatalogue(catalogueId: String) {
        customPornhubJobs.remove(catalogueId)?.cancel()
        _customPornhubCatalogues.value = _customPornhubCatalogues.value.filterNot {
            it.id.equals(catalogueId, ignoreCase = true)
        }
        _rawCustomPornhubCatalogScenes.update { it - catalogueId }
        _customPornhubCatalogScenes.value = _customPornhubCatalogScenes.value - catalogueId
        _customPornhubCatalogErrors.value = _customPornhubCatalogErrors.value - catalogueId
        _loadingCatalogIds.update { it - catalogueId }
        NotificationSyncMetadata.removeDeletedCatalogueNotificationSelection(getApplication(), catalogueId)
        persistUiPreferencesToDisk()

        viewModelScope.launch(Dispatchers.IO) {
            val currentSett = repository.settings.first() ?: settings.value
            val nextSettings = currentSett.copy(
                catalogOrder = currentSett.catalogOrder.filterNot { it.equals(catalogueId, ignoreCase = true) },
                disabledCatalogIds = currentSett.disabledCatalogIds.filterNot { it.equals(catalogueId, ignoreCase = true) }
            )
            repository.updateSettings(nextSettings)
            val baselineKey = NotificationSyncEngine.catalogueBaselineKey(catalogueId)
            runCatching { repository.deleteBaselineByKey(baselineKey) }
            runCatching { repository.deletePendingUpcomingBySourceKey(baselineKey) }
            scheduleAutoCloudSync()
        }
    }

    fun findMatchingCustomPornhubCatalogue(
        profileUrl: String?,
        profileName: String
    ): CustomPornhubCatalogue? {
        val targetKey = PornhubScraper.buildProfileSortPreferenceKey(profileUrl, profileName)
        val cleanName = profileName.trim()
        return _customPornhubCatalogues.value.firstOrNull { cat ->
            PornhubScraper.buildProfileSortPreferenceKey(cat.profileUrl, cat.modelName) == targetKey ||
                (cleanName.isNotBlank() && cat.modelName.equals(cleanName, ignoreCase = true))
        }
    }

    fun toggleCustomPornhubCatalogueForPerformer(
        name: String,
        profileUrl: String,
        avatarUrl: String = "",
        badgeType: String = "Pornstar"
    ): Boolean {
        val existing = findMatchingCustomPornhubCatalogue(profileUrl, name)
        return if (existing != null) {
            deleteCustomPornhubCatalogue(existing.id)
            false
        } else {
            val resolvedUrl = profileUrl.trim().ifBlank {
                PornhubScraper.buildSlugProfileUrl(name, "/pornstar/")
            }
            addCustomPornhubCatalogue(
                PornhubPerformerSearchResult(
                    name = name.trim().ifBlank { "Model" },
                    profileUrl = resolvedUrl,
                    avatarUrl = avatarUrl.trim(),
                    badgeType = badgeType.ifBlank { "Pornstar" }
                )
            )
            true
        }
    }

    fun loadScenesForCustomPornhubCatalogue(
        catalogue: CustomPornhubCatalogue,
        forceRefresh: Boolean = false
    ) {
        if (!forceRefresh && _rawCustomPornhubCatalogScenes.value[catalogue.id].orEmpty().isNotEmpty()) {
            return
        }
        val existingJob = customPornhubJobs[catalogue.id]
        if (!forceRefresh && existingJob?.isActive == true) {
            return
        }
        if (forceRefresh) {
            existingJob?.cancel()
        }
        val job = viewModelScope.launch(Dispatchers.IO) {
            fetchAndSyncCustomPornhubCatalogueInternal(catalogue)
        }
        customPornhubJobs[catalogue.id] = job
    }

    private suspend fun fetchAndSyncCustomPornhubCatalogueInternal(catalogue: CustomPornhubCatalogue) {
        _loadingCatalogIds.update { it + catalogue.id }
        _customPornhubCatalogErrors.update { it - catalogue.id }
        try {
            // Home PornHub carousel is permanently locked to Latest (MOST_RECENT)
            val pageData = PornhubScraper.fetchProfileVideos(
                profileName = catalogue.modelName,
                profileUrl = catalogue.profileUrl,
                sort = PornhubProfileSort.MOST_RECENT,
                page = 1
            )
            val mapped = pageData.items
                .map { mapPornhubItemToStashScene(it) }
                .distinctBy { it.id }
            _rawCustomPornhubCatalogScenes.update { it + (catalogue.id to mapped) }
            val filtered = applyHomeFeedFiltersAndOrder(mapped, settings.value, isLatestSorted = true)
            _customPornhubCatalogScenes.update { it + (catalogue.id to filtered) }
            if (mapped.isEmpty()) {
                _customPornhubCatalogErrors.update {
                    it + (catalogue.id to "No videos found for ${catalogue.modelName}")
                }
            }
            // Update avatar if missing and profile details returned a richer avatar
            val fetchedAvatar = pageData.profileDetails?.avatarUrl?.trim().orEmpty()
            if (catalogue.avatarUrl.isBlank() && fetchedAvatar.isNotBlank()) {
                _customPornhubCatalogues.update { list ->
                    list.map {
                        if (it.id == catalogue.id && it.avatarUrl.isBlank()) {
                            it.copy(avatarUrl = fetchedAvatar)
                        } else it
                    }
                }
                persistUiPreferencesToDisk()
            }
            if (pageData.items.isNotEmpty()) {
                val resolvedCatalogue = if (catalogue.avatarUrl.isBlank() && fetchedAvatar.isNotBlank()) {
                    catalogue.copy(avatarUrl = fetchedAvatar)
                } else {
                    catalogue
                }
                runCatching {
                    NotificationSyncEngine.syncCustomPornhubCatalogue(
                        context = getApplication(),
                        catalogue = resolvedCatalogue,
                        fetchedItemsOverride = pageData.items
                    )
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            _customPornhubCatalogErrors.update {
                it + (catalogue.id to (e.message ?: "Failed to load ${catalogue.modelName}"))
            }
        } finally {
            _loadingCatalogIds.update { it - catalogue.id }
        }
    }

    fun openCustomPornhubCatalogue(catalogue: CustomPornhubCatalogue) {
        val cleanName = catalogue.modelName.trim().ifBlank { "Model" }
        val performerId = PornhubScraper.buildActorProfilePerformerId(catalogue.profileUrl)
        val performer = StashPerformer(
            id = performerId,
            name = cleanName,
            gender = "FEMALE",
            imageUrl = catalogue.avatarUrl.trim().takeIf { it.isNotEmpty() },
            isJavStash = false
        )
        val homeSort = PornhubProfileSort.MOST_RECENT
        val existingScenes = _customPornhubCatalogScenes.value[catalogue.id].orEmpty()
        if (existingScenes.isNotEmpty()) {
            val profileKey = PornhubScraper.buildProfileSortPreferenceKey(catalogue.profileUrl, cleanName)
            val cacheKey = "${profileKey}_${homeSort.name}"
            if (getPornhubPerformerCache(cacheKey)?.scenes.isNullOrEmpty()) {
                putPornhubPerformerCache(
                    cacheKey,
                    PornhubPerformerCacheEntry(
                        resolvedProfileUrl = catalogue.profileUrl.trim(),
                        scenes = existingScenes,
                        currentPage = 1,
                        canLoadMore = existingScenes.size >= 12,
                        sort = homeSort
                    )
                )
            }
        }
        openPornhubPerformer(performer)
    }

    fun openPornhubPerformer(performer: StashPerformer) {
        val cleanName = performer.name.trim().ifBlank { "Model" }
        val extractedUrl = PornhubScraper.extractActorProfileUrl(performer.id)
            ?: PornhubScraper.buildSlugProfileUrl(cleanName, "/pornstar/")
        val normalizedPerformer = performer.copy(
            id = PornhubScraper.buildActorProfilePerformerId(extractedUrl),
            name = cleanName,
            gender = performer.gender ?: "FEMALE",
            isJavStash = false
        )
        navigateTo(ScreenState.PornhubPerformer(normalizedPerformer))
    }

    // --- Custom xHamster Catalogues & Live Performer/Creator/Channel Search ---
    private val _homeXhamsterItemsMap = synchronizedLruMap<String, XhamsterVideoItem>(MAX_HOME_PORNHUB_ITEMS)

    private val _customXhamsterCatalogues = MutableStateFlow<List<CustomXhamsterCatalogue>>(emptyList())
    val customXhamsterCatalogues: StateFlow<List<CustomXhamsterCatalogue>> = _customXhamsterCatalogues.asStateFlow()

    private val _rawCustomXhamsterCatalogScenes = MutableStateFlow<Map<String, List<StashScene>>>(emptyMap())
    private val _customXhamsterCatalogScenes = MutableStateFlow<Map<String, List<StashScene>>>(emptyMap())
    val customXhamsterCatalogScenes: StateFlow<Map<String, List<StashScene>>> = _customXhamsterCatalogScenes.asStateFlow()

    private val _customXhamsterCatalogErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val customXhamsterCatalogErrors: StateFlow<Map<String, String>> = _customXhamsterCatalogErrors.asStateFlow()

    private val _xhPerformerSearchQuery = MutableStateFlow("")
    val xhPerformerSearchQuery: StateFlow<String> = _xhPerformerSearchQuery.asStateFlow()

    private val _xhPerformerSearchResults = MutableStateFlow<List<XhamsterPerformerSearchResult>>(emptyList())
    val xhPerformerSearchResults: StateFlow<List<XhamsterPerformerSearchResult>> = _xhPerformerSearchResults.asStateFlow()

    private val _isXhPerformerSearching = MutableStateFlow(false)
    val isXhPerformerSearching: StateFlow<Boolean> = _isXhPerformerSearching.asStateFlow()

    private val _xhPerformerSearchError = MutableStateFlow<String?>(null)
    val xhPerformerSearchError: StateFlow<String?> = _xhPerformerSearchError.asStateFlow()

    private val _xhPerformerSearchIsNetworkError = MutableStateFlow(false)
    val xhPerformerSearchIsNetworkError: StateFlow<Boolean> = _xhPerformerSearchIsNetworkError.asStateFlow()

    private var xhPerformerSearchJob: Job? = null
    private val customXhamsterJobs = ConcurrentHashMap<String, Job>()

    fun updateXhamsterPerformerSearchQuery(query: String, immediate: Boolean = false) {
        _xhPerformerSearchQuery.value = query
        xhPerformerSearchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            _xhPerformerSearchResults.value = emptyList()
            _isXhPerformerSearching.value = false
            _xhPerformerSearchError.value = null
            _xhPerformerSearchIsNetworkError.value = false
            return
        }
        _isXhPerformerSearching.value = true
        _xhPerformerSearchError.value = null
        _xhPerformerSearchIsNetworkError.value = false
        xhPerformerSearchJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!immediate) delay(220L)
                val outcome = XhamsterCatalogScraper.searchPerformersWithStatus(trimmed)
                if (xhPerformerSearchJob == coroutineContext[Job]) {
                    _xhPerformerSearchResults.value = outcome.results
                    _xhPerformerSearchError.value = outcome.errorMessage
                    _xhPerformerSearchIsNetworkError.value = outcome.isNetworkOrBlockedError
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (xhPerformerSearchJob == coroutineContext[Job]) {
                    _xhPerformerSearchError.value = e.message ?: "Failed to search xHamster profiles"
                    _xhPerformerSearchIsNetworkError.value = true
                }
            } finally {
                if (xhPerformerSearchJob == coroutineContext[Job]) {
                    _isXhPerformerSearching.value = false
                }
            }
        }
    }

    fun retryXhamsterPerformerSearch() {
        val current = _xhPerformerSearchQuery.value.trim()
        if (current.length >= 2) {
            updateXhamsterPerformerSearchQuery(current, immediate = true)
        }
    }

    fun resetXhamsterPerformerSearch() {
        xhPerformerSearchJob?.cancel()
        _xhPerformerSearchQuery.value = ""
        _xhPerformerSearchResults.value = emptyList()
        _isXhPerformerSearching.value = false
        _xhPerformerSearchError.value = null
        _xhPerformerSearchIsNetworkError.value = false
    }

    fun addCustomXhamsterCatalogue(performer: XhamsterPerformerSearchResult): CustomXhamsterCatalogue {
        val canonicalUrl = XhamsterCatalogScraper.normalizeProfileBaseUrl(performer.profileUrl)
            ?: performer.profileUrl.trim()
        val catId = XhamsterCatalogScraper.buildCustomCatalogueId(performer.name, canonicalUrl)
        val newEntry = CustomXhamsterCatalogue(
            id = catId,
            modelName = performer.name.trim(),
            profileUrl = canonicalUrl,
            avatarUrl = performer.avatarUrl.trim(),
            badgeType = performer.badgeType.ifBlank { XhamsterCatalogScraper.inferBadgeLabel(canonicalUrl) },
            addedAt = System.currentTimeMillis()
        )
        val existingList = _customXhamsterCatalogues.value
        val existingIdx = existingList.indexOfFirst { it.id.equals(catId, ignoreCase = true) }
        val updatedList = if (existingIdx >= 0) {
            existingList.toMutableList().apply {
                val cur = this[existingIdx]
                this[existingIdx] = cur.copy(
                    profileUrl = newEntry.profileUrl.ifBlank { cur.profileUrl },
                    avatarUrl = newEntry.avatarUrl.ifBlank { cur.avatarUrl },
                    badgeType = newEntry.badgeType.ifBlank { cur.badgeType }
                )
            }
        } else {
            existingList + newEntry
        }
        _customXhamsterCatalogues.value = updatedList
        persistUiPreferencesToDisk()

        viewModelScope.launch(Dispatchers.IO) {
            val currentSett = repository.settings.first() ?: settings.value
            val updatedOrder = if (currentSett.catalogOrder.contains(catId)) {
                currentSett.catalogOrder
            } else {
                currentSett.catalogOrder + catId
            }
            val updatedDisabled = currentSett.disabledCatalogIds.filterNot { it == catId }
            val nextSettings = currentSett.copy(
                catalogOrder = updatedOrder,
                disabledCatalogIds = updatedDisabled
            )
            repository.updateSettings(nextSettings)
            scheduleAutoCloudSync()
        }
        loadScenesForCustomXhamsterCatalogue(newEntry, forceRefresh = true)
        return newEntry
    }

    fun deleteCustomXhamsterCatalogue(catalogueId: String) {
        customXhamsterJobs.remove(catalogueId)?.cancel()
        _customXhamsterCatalogues.value = _customXhamsterCatalogues.value.filterNot {
            it.id.equals(catalogueId, ignoreCase = true)
        }
        _rawCustomXhamsterCatalogScenes.update { it - catalogueId }
        _customXhamsterCatalogScenes.value = _customXhamsterCatalogScenes.value - catalogueId
        _customXhamsterCatalogErrors.value = _customXhamsterCatalogErrors.value - catalogueId
        _loadingCatalogIds.update { it - catalogueId }
        NotificationSyncMetadata.removeDeletedCatalogueNotificationSelection(getApplication(), catalogueId)
        persistUiPreferencesToDisk()

        viewModelScope.launch(Dispatchers.IO) {
            val currentSett = repository.settings.first() ?: settings.value
            val nextSettings = currentSett.copy(
                catalogOrder = currentSett.catalogOrder.filterNot { it.equals(catalogueId, ignoreCase = true) },
                disabledCatalogIds = currentSett.disabledCatalogIds.filterNot { it.equals(catalogueId, ignoreCase = true) }
            )
            repository.updateSettings(nextSettings)
            val baselineKey = NotificationSyncEngine.catalogueBaselineKey(catalogueId)
            runCatching { repository.deleteBaselineByKey(baselineKey) }
            runCatching { repository.deletePendingUpcomingBySourceKey(baselineKey) }
            scheduleAutoCloudSync()
        }
    }

    private val _deletedCatalogIds = MutableStateFlow<Set<String>>(emptySet())
    val deletedCatalogIds: StateFlow<Set<String>> = _deletedCatalogIds.asStateFlow()

    /**
     * Permanently deletes ANY catalogue (custom Pornhub/xHamster, built-in, actor, or studio)
     * from Catalogues Management and Home without auto-restoring it on app restart.
     */
    fun deleteManagedCatalogue(catalogId: String) {
        val cleanId = catalogId.trim()
        if (cleanId.isEmpty()) return
        when {
            cleanId.startsWith(XhamsterCatalogScraper.CUSTOM_CATALOGUE_ID_PREFIX) -> {
                deleteCustomXhamsterCatalogue(cleanId)
            }
            cleanId.startsWith(PornhubScraper.CUSTOM_CATALOGUE_ID_PREFIX) -> {
                deleteCustomPornhubCatalogue(cleanId)
            }
            else -> {
                _deletedCatalogIds.update { it + cleanId }
                _loadingCatalogIds.update { it - cleanId }
                NotificationSyncMetadata.removeDeletedCatalogueNotificationSelection(getApplication(), cleanId)
                persistUiPreferencesToDisk()

                viewModelScope.launch(Dispatchers.IO) {
                    val currentSett = repository.settings.first() ?: settings.value
                    val updatedDisabled = (currentSett.disabledCatalogIds + cleanId).distinct()
                    val updatedOrder = currentSett.catalogOrder.filterNot { it.equals(cleanId, ignoreCase = true) }
                    repository.updateSettings(
                        currentSett.copy(
                            catalogOrder = updatedOrder,
                            disabledCatalogIds = updatedDisabled
                        )
                    )
                    if (cleanId.equals(NotificationSyncEngine.SEXMEX_CATALOG_ID, ignoreCase = true)) {
                        val baselineKey = NotificationSyncEngine.catalogueBaselineKey(cleanId)
                        runCatching { repository.deleteBaselineByKey(baselineKey) }
                        runCatching { repository.deletePendingUpcomingBySourceKey(baselineKey) }
                    }
                    scheduleAutoCloudSync()
                }
            }
        }
    }

    fun findMatchingCustomXhamsterCatalogue(
        profileUrl: String?,
        profileName: String
    ): CustomXhamsterCatalogue? {
        val targetKey = XhamsterCatalogScraper.buildProfilePreferenceKey(profileUrl, profileName)
        val cleanName = profileName.trim()
        return _customXhamsterCatalogues.value.firstOrNull { cat ->
            XhamsterCatalogScraper.buildProfilePreferenceKey(cat.profileUrl, cat.modelName) == targetKey ||
                (cleanName.isNotBlank() && cat.modelName.equals(cleanName, ignoreCase = true))
        }
    }

    fun toggleCustomXhamsterCatalogueForPerformer(
        name: String,
        profileUrl: String,
        avatarUrl: String = "",
        badgeType: String = "Pornstar"
    ): Boolean {
        val existing = findMatchingCustomXhamsterCatalogue(profileUrl, name)
        return if (existing != null) {
            deleteCustomXhamsterCatalogue(existing.id)
            false
        } else {
            val resolvedUrl = XhamsterCatalogScraper.normalizeProfileBaseUrl(profileUrl)
                ?: XhamsterCatalogScraper.buildSlugProfileUrl(name, "pornstars")
            addCustomXhamsterCatalogue(
                XhamsterPerformerSearchResult(
                    name = name.trim().ifBlank { "Profile" },
                    profileUrl = resolvedUrl,
                    avatarUrl = avatarUrl.trim(),
                    badgeType = badgeType.ifBlank { XhamsterCatalogScraper.inferBadgeLabel(resolvedUrl) }
                )
            )
            true
        }
    }

    fun loadScenesForCustomXhamsterCatalogue(
        catalogue: CustomXhamsterCatalogue,
        forceRefresh: Boolean = false
    ) {
        if (!forceRefresh && _rawCustomXhamsterCatalogScenes.value[catalogue.id].orEmpty().isNotEmpty()) {
            return
        }
        val existingJob = customXhamsterJobs[catalogue.id]
        if (!forceRefresh && existingJob?.isActive == true) {
            return
        }
        if (forceRefresh) {
            existingJob?.cancel()
        }
        val job = viewModelScope.launch(Dispatchers.IO) {
            fetchAndSyncCustomXhamsterCatalogueInternal(catalogue)
        }
        customXhamsterJobs[catalogue.id] = job
    }

    private suspend fun fetchAndSyncCustomXhamsterCatalogueInternal(catalogue: CustomXhamsterCatalogue) {
        _loadingCatalogIds.update { it + catalogue.id }
        _customXhamsterCatalogErrors.update { it - catalogue.id }
        try {
            // Home xHamster carousel is permanently locked to Latest (NEWEST, ALL)
            val pageData = XhamsterCatalogScraper.fetchProfileVideos(
                profileName = catalogue.modelName,
                profileUrl = catalogue.profileUrl,
                sort = XhamsterProfileSort.NEWEST,
                quality = XhamsterQualityFilter.ALL,
                page = 1
            )
            val mapped = pageData.items
                .map { mapXhamsterItemToStashScene(it) }
                .distinctBy { it.id }
            _rawCustomXhamsterCatalogScenes.update { it + (catalogue.id to mapped) }
            val filtered = applyHomeFeedFiltersAndOrder(mapped, settings.value, isLatestSorted = true)
            _customXhamsterCatalogScenes.update { it + (catalogue.id to filtered) }
            if (mapped.isEmpty()) {
                _customXhamsterCatalogErrors.update {
                    it + (catalogue.id to "No videos found for ${catalogue.modelName}")
                }
            }
            val fetchedAvatar = pageData.profileDetails?.avatarUrl?.trim().orEmpty()
            if (catalogue.avatarUrl.isBlank() && fetchedAvatar.isNotBlank()) {
                _customXhamsterCatalogues.update { list ->
                    list.map {
                        if (it.id == catalogue.id && it.avatarUrl.isBlank()) {
                            it.copy(avatarUrl = fetchedAvatar)
                        } else it
                    }
                }
                persistUiPreferencesToDisk()
            }
            if (pageData.items.isNotEmpty()) {
                val resolvedCatalogue = if (catalogue.avatarUrl.isBlank() && fetchedAvatar.isNotBlank()) {
                    catalogue.copy(avatarUrl = fetchedAvatar)
                } else {
                    catalogue
                }
                runCatching {
                    NotificationSyncEngine.syncCustomXhamsterCatalogue(
                        context = getApplication(),
                        catalogue = resolvedCatalogue,
                        fetchedItemsOverride = pageData.items
                    )
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            _customXhamsterCatalogErrors.update {
                it + (catalogue.id to (e.message ?: "Failed to load ${catalogue.modelName}"))
            }
        } finally {
            _loadingCatalogIds.update { it - catalogue.id }
        }
    }

    fun openCustomXhamsterCatalogue(catalogue: CustomXhamsterCatalogue) {
        val cleanName = catalogue.modelName.trim().ifBlank { "Profile" }
        val performerId = XhamsterCatalogScraper.buildActorProfilePerformerId(catalogue.profileUrl)
        val performer = StashPerformer(
            id = performerId,
            name = cleanName,
            gender = "FEMALE",
            imageUrl = catalogue.avatarUrl.trim().takeIf { it.isNotEmpty() },
            isJavStash = false
        )
        val homeSort = XhamsterProfileSort.NEWEST
        val homeQuality = XhamsterQualityFilter.ALL
        val existingScenes = _customXhamsterCatalogScenes.value[catalogue.id].orEmpty()
        if (existingScenes.isNotEmpty()) {
            val profileKey = XhamsterCatalogScraper.buildProfilePreferenceKey(catalogue.profileUrl, cleanName)
            val cacheKey = "${profileKey}_${homeSort.name}_${homeQuality.name}"
            if (getXhamsterPerformerCache(cacheKey)?.scenes.isNullOrEmpty()) {
                putXhamsterPerformerCache(
                    cacheKey,
                    XhamsterPerformerCacheEntry(
                        resolvedProfileUrl = catalogue.profileUrl.trim(),
                        scenes = existingScenes,
                        currentPage = 1,
                        canLoadMore = existingScenes.size >= 12,
                        sort = homeSort,
                        quality = homeQuality
                    )
                )
            }
        }
        openXhamsterPerformer(performer)
    }

    fun openXhamsterPerformer(performer: StashPerformer) {
        val cleanName = performer.name.trim().ifBlank { "Profile" }
        val extractedUrl = XhamsterCatalogScraper.extractActorProfileUrl(performer.id)
            ?: XhamsterCatalogScraper.buildSlugProfileUrl(cleanName, "pornstars")
        val normalizedPerformer = performer.copy(
            id = XhamsterCatalogScraper.buildActorProfilePerformerId(extractedUrl),
            name = cleanName,
            gender = performer.gender ?: "FEMALE",
            isJavStash = false
        )
        navigateTo(ScreenState.XhamsterPerformer(normalizedPerformer))
    }

    internal fun mapXhamsterItemToStashScene(item: XhamsterVideoItem): StashScene {
        val customXhCats = _customXhamsterCatalogues.value
        fun resolveXhAvatar(name: String, rawAvatar: String?, profileUrl: String?): String? {
            // Prioritize verified custom catalogue avatar (same source used by XhamsterPerformerScreen)
            val fromCatalog = customXhCats.firstOrNull { cat ->
                (!profileUrl.isNullOrBlank() && cat.profileUrl.equals(profileUrl, ignoreCase = true)) ||
                    cat.modelName.equals(name, ignoreCase = true)
            }?.avatarUrl?.trim()?.takeIf {
                it.isNotBlank() &&
                    !isStashDbOrJavStashAvatarUrl(it) &&
                    !it.equals(item.coverUrl.trim(), ignoreCase = true) &&
                    !it.equals(item.fallbackCoverUrl?.trim().orEmpty(), ignoreCase = true)
            }
            if (fromCatalog != null) return fromCatalog

            val direct = rawAvatar?.trim()?.takeIf {
                it.isNotBlank() &&
                    !isStashDbOrJavStashAvatarUrl(it) &&
                    !it.equals(item.coverUrl.trim(), ignoreCase = true) &&
                    !it.equals(item.fallbackCoverUrl?.trim().orEmpty(), ignoreCase = true)
            }
            return direct
        }
        val chipPerformers = item.performers
            .filter { it.name.isNotBlank() && !it.name.equals("xHamster", ignoreCase = true) }
            .map { chip ->
                StashPerformer(
                    id = chip.profileUrl?.takeIf { it.isNotBlank() }?.let {
                        XhamsterCatalogScraper.buildActorProfilePerformerId(it)
                    } ?: "xh_performer_${chip.name.lowercase()}",
                    name = chip.name,
                    gender = "FEMALE",
                    imageUrl = resolveXhAvatar(chip.name, chip.avatarUrl, chip.profileUrl)
                )
            }
        val performers = if (chipPerformers.isNotEmpty()) {
            chipPerformers
        } else if (item.uploaderName.isNotBlank() && !item.uploaderName.equals("xHamster", ignoreCase = true)) {
            listOf(
                StashPerformer(
                    id = item.uploaderUrl?.takeIf { it.isNotBlank() }?.let {
                        XhamsterCatalogScraper.buildActorProfilePerformerId(it)
                    } ?: "xh_performer_${item.uploaderName.lowercase()}",
                    name = item.uploaderName,
                    gender = "FEMALE",
                    imageUrl = resolveXhAvatar(item.uploaderName, null, item.uploaderUrl)
                )
            )
        } else {
            emptyList()
        }
        val dateLabel = when {
            item.formattedDate.isNotBlank() -> item.formattedDate
            item.duration.isNotBlank() -> item.duration
            else -> null
        }
        val sceneId = if (item.id.startsWith("xh_", ignoreCase = true)) item.id else "xh_${item.id}"
        _homeXhamsterItemsMap[sceneId] = item
        StudioTrailerExtractor.seedTrailerCacheIfPresent(
            sceneId = sceneId,
            previewUrl = item.previewVideoUrl,
            pageUrl = item.videoUrl
        )
        return StashScene(
            id = sceneId,
            title = item.title,
            date = dateLabel,
            coverUrl = item.coverUrl,
            fallbackCoverUrl = item.fallbackCoverUrl?.takeIf { it.isNotBlank() && it != item.coverUrl },
            studioId = "xhamster",
            studioName = "xHamster",
            studioLogo = XhamsterCatalogScraper.XHAMSTER_LOGO_URL,
            femalePerformers = performers,
            allPerformers = performers,
            durationSeconds = item.durationSeconds ?: XhamsterCatalogScraper.parseDurationToSeconds(item.duration),
            studioUrl = item.uploaderUrl?.takeIf { it.isNotBlank() } ?: item.videoUrl,
            sceneUrls = listOf(com.example.network.StashSceneLink(url = item.videoUrl, type = "xHamster")),
            previewVideoUrl = item.previewVideoUrl
        )
    }

    private val savingXhamsterItemKeys = ConcurrentHashMap.newKeySet<String>()

    private fun saveXhamsterItemToVault(
        item: XhamsterVideoItem,
        onResult: (Boolean, String) -> Unit
    ) {
        val stashTag = if (item.id.startsWith("xh_", ignoreCase = true)) item.id else "xh_${item.id}"
        val itemKey = stashTag.lowercase()
        if (!savingXhamsterItemKeys.add(itemKey)) return
        markHomeSceneSaving(stashTag, true)

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val finalTitle = item.title.ifBlank { "xHamster Video" }
                val finalCover = item.coverUrl
                val finalDateMillis = item.uploadDateMillis ?: System.currentTimeMillis()

                val currentStudios = repository.allStudios.first()
                val existingStudio = currentStudios.firstOrNull {
                    it.name.trim().equals("xHamster", ignoreCase = true)
                }
                val studioIds = if (existingStudio != null) listOf(existingStudio.id) else emptyList()

                val actorIds = mutableListOf<String>()
                if (item.performers.isNotEmpty()) {
                    val currentActors = repository.allActors.first()
                    for (chip in item.performers) {
                        val perfName = chip.name.trim()
                        if (perfName.isBlank()) continue
                        val existingActor = currentActors.firstOrNull {
                            it.name.trim().equals(perfName, ignoreCase = true)
                        }
                        if (existingActor != null && existingActor.id !in actorIds) {
                            actorIds.add(existingActor.id)
                        }
                    }
                }

                val stashTag = if (item.id.startsWith("xh_", ignoreCase = true)) item.id else "xh_${item.id}"
                val existingLinks = repository.allLinks.first()
                val existingLink = existingLinks.firstOrNull {
                    it.stashDbId.equals(stashTag, ignoreCase = true) ||
                        it.urlHD.equals(item.videoUrl, ignoreCase = true)
                }

                val backupCovers = listOfNotNull(
                    item.fallbackCoverUrl,
                    item.coverUrl.takeIf { it != finalCover }
                ).filter { it.isNotBlank() }.distinct()

                val linkToSave = if (existingLink != null) {
                    existingLink.copy(
                        title = finalTitle,
                        coverImage = finalCover.ifBlank { existingLink.coverImage },
                        galleryUrls = (backupCovers + existingLink.galleryUrls).distinct(),
                        urlHD = item.videoUrl,
                        actorIds = (actorIds + existingLink.actorIds).distinct(),
                        studioIds = (studioIds + existingLink.studioIds).distinct(),
                        assignedDate = existingLink.assignedDate ?: finalDateMillis
                    )
                } else {
                    LinkEntity(
                        id = UUID.randomUUID().toString(),
                        stashDbId = stashTag,
                        title = finalTitle,
                        coverImage = finalCover,
                        galleryUrls = backupCovers,
                        aspectRatio = "16:9",
                        urlHD = item.videoUrl,
                        actorIds = actorIds.distinct(),
                        studioIds = studioIds.distinct(),
                        assignedDate = finalDateMillis
                    )
                }

                repository.insertLink(linkToSave)
                val savedXhScene = mapXhamsterItemToStashScene(item).copy(
                    id = stashTag,
                    title = finalTitle,
                    coverUrl = finalCover.ifBlank { null }
                )
                preHydrationDeletedSavedSceneKeys.remove(stashTag.lowercase())
                updateSavedCatalogScenesLocked { currentSaved ->
                    (
                        listOf(savedXhScene) +
                            currentSaved.filterNot { it.id.equals(stashTag, ignoreCase = true) }
                        ).distinctBy { it.id.trim().lowercase() }
                }
                awaitAndPersistLatestSavedCatalogScenes()
                scheduleAutoCloudSync()
                withContext(Dispatchers.Main) {
                    onResult(true, "Saved: $finalTitle")
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                withContext(Dispatchers.Main) {
                    onResult(false, e.localizedMessage ?: "Failed to save xHamster video")
                }
            } finally {
                savingXhamsterItemKeys.remove(itemKey)
                markHomeSceneSaving(stashTag, false)
            }
        }
    }

    private val hasInitializedHomeCatalog = java.util.concurrent.atomic.AtomicBoolean(false)
    private val homeCatalogStartupMutex = Mutex()
    @Volatile
    private var startupSavedSyncJob: Job? = null

    internal fun mapPornhubItemToStashScene(item: PornhubVideoItem): StashScene {
        val enriched = applyCachedPornhubEnrichment(item)
        val customPhCats = _customPornhubCatalogues.value
        fun resolvePhAvatar(name: String, rawAvatar: String?, profileUrl: String?): String? {
            val direct = rawAvatar?.trim()?.takeIf { it.isNotBlank() && !isStashDbOrJavStashAvatarUrl(it) }
            if (direct != null) return direct
            return customPhCats.firstOrNull { cat ->
                (!profileUrl.isNullOrBlank() && cat.profileUrl.equals(profileUrl, ignoreCase = true)) ||
                    cat.modelName.equals(name, ignoreCase = true)
            }?.avatarUrl?.trim()?.takeIf { it.isNotBlank() && !isStashDbOrJavStashAvatarUrl(it) }
        }
        val chipPerformers = enriched.performers
            .filter { it.name.isNotBlank() && !it.name.equals("PornHub", ignoreCase = true) }
            .map { chip ->
                StashPerformer(
                    id = chip.profileUrl?.takeIf { it.isNotBlank() }?.let {
                        PornhubScraper.buildActorProfilePerformerId(it)
                    } ?: "ph_performer_${chip.name.lowercase()}",
                    name = chip.name,
                    gender = "FEMALE",
                    imageUrl = resolvePhAvatar(chip.name, chip.avatarUrl, chip.profileUrl)
                )
            }
        val performers = if (chipPerformers.isNotEmpty()) {
            chipPerformers
        } else if (enriched.uploaderName.isNotBlank() && !enriched.uploaderName.equals("PornHub", ignoreCase = true)) {
            listOf(
                StashPerformer(
                    id = enriched.uploaderUrl?.takeIf { it.isNotBlank() }?.let {
                        PornhubScraper.buildActorProfilePerformerId(it)
                    } ?: "ph_performer_${enriched.uploaderName.lowercase()}",
                    name = enriched.uploaderName,
                    gender = "FEMALE",
                    imageUrl = resolvePhAvatar(enriched.uploaderName, null, enriched.uploaderUrl)
                )
            )
        } else {
            emptyList()
        }
        val formattedDateStr = enriched.formattedDate.ifBlank {
            PornhubScraper.formatRawPornhubDate(enriched.uploadDateText).second
        }
        val dateLabel = when {
            formattedDateStr.isNotBlank() -> formattedDateStr
            enriched.duration.isNotBlank() -> enriched.duration
            else -> null
        }
        val sceneId = if (enriched.id.startsWith("ph_", ignoreCase = true)) enriched.id else "ph_${enriched.id}"
        _homePornhubItemsMap[sceneId] = enriched
        StudioTrailerExtractor.seedTrailerCacheIfPresent(
            sceneId = sceneId,
            previewUrl = enriched.previewVideoUrl,
            pageUrl = enriched.videoUrl
        )
        val parsedDur = enriched.duration.split(":").mapNotNull { it.trim().toIntOrNull() }.let { parts ->
            when (parts.size) {
                2 -> parts[0] * 60 + parts[1]
                3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
                else -> null
            }
        }
        val upgradedCover = PornhubScraper.upgradeThumbnailToHighRes(enriched.coverUrl).ifBlank { enriched.coverUrl }
        val fallbackCover = enriched.fallbackCoverUrl?.takeIf { it.isNotBlank() && it != upgradedCover }
            ?: enriched.coverUrl.takeIf { it.isNotBlank() && it != upgradedCover }
        return StashScene(
            id = sceneId,
            title = enriched.title,
            date = dateLabel,
            coverUrl = upgradedCover,
            fallbackCoverUrl = fallbackCover,
            studioId = "pornhub",
            studioName = "PornHub",
            studioLogo = PornhubScraper.PORNHUB_LANDSCAPE_LOGO_URL,
            femalePerformers = performers,
            allPerformers = performers,
            durationSeconds = parsedDur,
            studioUrl = enriched.uploaderUrl?.takeIf { it.isNotBlank() } ?: enriched.videoUrl,
            sceneUrls = listOf(com.example.network.StashSceneLink(url = enriched.videoUrl, type = "PornHub")),
            previewVideoUrl = enriched.previewVideoUrl
        )
    }

    // Home StashDB + JAVStash.org Unified Search States ("Search for performer or scene...")
    private val homeSearchScenesPerPage = 40

    private val _isHomeSearchLoading = MutableStateFlow(false)
    val isHomeSearchLoading: StateFlow<Boolean> = _isHomeSearchLoading.asStateFlow()

    private val _homeSearchExecutedQuery = MutableStateFlow("")
    val homeSearchExecutedQuery: StateFlow<String> = _homeSearchExecutedQuery.asStateFlow()

    private val _rawHomeSearchActors = MutableStateFlow<List<StashPerformer>>(emptyList())
    private val _homeSearchActors = MutableStateFlow<List<StashPerformer>>(emptyList())
    val homeSearchActors: StateFlow<List<StashPerformer>> = _homeSearchActors.asStateFlow()

    private val _rawHomeSearchJavActors = MutableStateFlow<List<StashPerformer>>(emptyList())
    private val _homeSearchJavActors = MutableStateFlow<List<StashPerformer>>(emptyList())
    val homeSearchJavActors: StateFlow<List<StashPerformer>> = _homeSearchJavActors.asStateFlow()

    private val _rawHomeSearchStudios = MutableStateFlow<List<StashStudio>>(emptyList())
    private val _homeSearchStudios = MutableStateFlow<List<StashStudio>>(emptyList())
    val homeSearchStudios: StateFlow<List<StashStudio>> = _homeSearchStudios.asStateFlow()

    private val _rawHomeSearchJavStudios = MutableStateFlow<List<StashStudio>>(emptyList())
    private val _homeSearchJavStudios = MutableStateFlow<List<StashStudio>>(emptyList())
    val homeSearchJavStudios: StateFlow<List<StashStudio>> = _homeSearchJavStudios.asStateFlow()

    private val _rawHomeSearchScenes = MutableStateFlow<List<StashScene>>(emptyList())
    private val _homeSearchScenes = MutableStateFlow<List<StashScene>>(emptyList())
    val homeSearchScenes: StateFlow<List<StashScene>> = _homeSearchScenes.asStateFlow()

    private val _rawHomeSearchJavScenes = MutableStateFlow<List<StashScene>>(emptyList())
    private val _homeSearchJavScenes = MutableStateFlow<List<StashScene>>(emptyList())
    val homeSearchJavScenes: StateFlow<List<StashScene>> = _homeSearchJavScenes.asStateFlow()

    private val _homeSearchLocalScenes = MutableStateFlow<List<StashScene>>(emptyList())
    val homeSearchLocalScenes: StateFlow<List<StashScene>> = _homeSearchLocalScenes.asStateFlow()

    private val _homeSearchScenesTotalCount = MutableStateFlow(0)
    val homeSearchScenesTotalCount: StateFlow<Int> = _homeSearchScenesTotalCount.asStateFlow()

    private val _homeSearchJavScenesTotalCount = MutableStateFlow(0)
    val homeSearchJavScenesTotalCount: StateFlow<Int> = _homeSearchJavScenesTotalCount.asStateFlow()

    private val _homeSearchError = MutableStateFlow<String?>(null)
    val homeSearchError: StateFlow<String?> = _homeSearchError.asStateFlow()

    private val _homeSearchStashError = MutableStateFlow<String?>(null)
    val homeSearchStashError: StateFlow<String?> = _homeSearchStashError.asStateFlow()

    private val _homeSearchJavError = MutableStateFlow<String?>(null)
    val homeSearchJavError: StateFlow<String?> = _homeSearchJavError.asStateFlow()

    private val _isHomeSearchScenesLoadingMore = MutableStateFlow(false)
    val isHomeSearchScenesLoadingMore: StateFlow<Boolean> = _isHomeSearchScenesLoadingMore.asStateFlow()

    private val _homeSearchScenesCanLoadMore = MutableStateFlow(false)
    val homeSearchScenesCanLoadMore: StateFlow<Boolean> = _homeSearchScenesCanLoadMore.asStateFlow()

    private val _isHomeSearchJavScenesLoadingMore = MutableStateFlow(false)
    val isHomeSearchJavScenesLoadingMore: StateFlow<Boolean> = _isHomeSearchJavScenesLoadingMore.asStateFlow()

    private val _homeSearchJavScenesCanLoadMore = MutableStateFlow(false)
    val homeSearchJavScenesCanLoadMore: StateFlow<Boolean> = _homeSearchJavScenesCanLoadMore.asStateFlow()

    private var rawHomeSearchScenesServerCount = 0
    private var rawHomeSearchJavScenesServerCount = 0
    private var homeSearchScenePage = 1
    private var homeSearchJavScenePage = 1
    private var homeSearchStashLoadMoreJob: Job? = null
    private var homeSearchJavLoadMoreJob: Job? = null

    private var homeSearchJob: Job? = null
    private var lastStartedHomeSearchSignature: String = ""
    private var lastCompletedHomeSearchSignature: String = ""
    private var lastExecutedHomeSearchNormalizedQuery: String = ""

    private fun buildHomeSearchSignature(
        query: String,
        currentSettings: SettingsEntity = settings.value,
        hideCompilations: Boolean = _hideJavCompilations.value,
        hideVr: Boolean = _hideJavVr.value
    ): String {
        val disabledCatalogs = currentSettings.disabledCatalogIds
            .filter { it == "STASHDB_TRENDING" || it == "JAVSTASH_TRENDING" }
            .sorted()
            .joinToString(",")
        val blockedNames = currentSettings.blockedStudioNames.map { it.trim().lowercase() }.sorted().joinToString(",")
        val blockedIds = currentSettings.blockedStudioIds.map { it.trim() }.sorted().joinToString(",")
        return listOf(
            query.trim().lowercase(),
            currentSettings.blockMalePerformers.toString(),
            currentSettings.enableStudioFilter.toString(),
            blockedNames,
            blockedIds,
            disabledCatalogs,
            currentSettings.stashDbApiKey.hashCode().toString(),
            currentSettings.javstashApiKey.hashCode().toString(),
            hideCompilations.toString(),
            hideVr.toString(),
            currentSettings.hideUpcomingJavScenes.toString(),
            currentSettings.hideStashCompilations.toString()
        ).joinToString("|")
    }

    private fun computeEffectiveSearchScenesCount(
        serverCount: Int,
        rawLoadedCount: Int,
        filteredLoadedCount: Int,
        canLoadMore: Boolean
    ): Int {
        if (!canLoadMore) return filteredLoadedCount
        val droppedByLocalFilters = (rawLoadedCount - filteredLoadedCount).coerceAtLeast(0)
        val baseTotal = maxOf(serverCount, rawLoadedCount)
        return (baseTotal - droppedByLocalFilters).coerceAtLeast(filteredLoadedCount)
    }

    private fun applyHomeSearchSceneFilters(
        rawScenes: List<StashScene>,
        isJav: Boolean,
        currentSettings: SettingsEntity = settings.value,
        hideCompilations: Boolean = _hideJavCompilations.value,
        hideVr: Boolean = _hideJavVr.value,
        isExplicitJavCodeQuery: Boolean = StashDbApiService.detectJavSearchCode(
            _homeSearchExecutedQuery.value.trim().ifBlank { searchQuery.value.trim() }
        ) != null
    ): List<StashScene> {
        val filtered = applySceneFilters(rawScenes, currentSettings)
        // When user explicitly searches by a JAV code (including VR, compilation, or upcoming codes),
        // never hide or reorder exact matching code results.
        if (isExplicitJavCodeQuery) return filtered

        val javFiltered = if (isJav && (hideCompilations || hideVr)) {
            filtered.filterNot { scene ->
                (hideCompilations && StashDbApiService.isCompilationScene(scene)) ||
                    (hideVr && StashDbApiService.isVrScene(scene))
            }
        } else {
            filtered
        }

        val todayKey = com.example.data.util.SceneReleasePolicy.currentLocalDateKey()
        val upcomingFiltered = if (currentSettings.hideUpcomingJavScenes) {
            javFiltered.filterNot { com.example.data.util.SceneReleasePolicy.isUpcomingScene(it, todayKey) }
        } else {
            javFiltered
        }
        return com.example.data.util.SceneReleasePolicy.demoteUpcomingAfterReleased(upcomingFiltered, todayKey)
    }

    internal data class HomeSearchRouting(
        val isJavCodeQuery: Boolean,
        val isStashEnabled: Boolean,
        val isJavEnabled: Boolean,
        val includeStashStudios: Boolean,
        val includeJavActors: Boolean,
        val includeJavStudios: Boolean
    )

    internal fun resolveHomeSearchRouting(
        query: String,
        currentSettings: SettingsEntity = settings.value
    ): HomeSearchRouting {
        val isJavCodeQuery = StashDbApiService.detectJavSearchCode(query.trim()) != null
        val isStashEnabled = !isJavCodeQuery && !currentSettings.disabledCatalogIds.contains("STASHDB_TRENDING")
        val isJavEnabled = isJavCodeQuery || !currentSettings.disabledCatalogIds.contains("JAVSTASH_TRENDING")
        val includeJavActors = isJavEnabled && !isJavCodeQuery
        val includeJavStudios = isJavEnabled && !isJavCodeQuery
        return HomeSearchRouting(
            isJavCodeQuery = isJavCodeQuery,
            isStashEnabled = isStashEnabled,
            isJavEnabled = isJavEnabled,
            includeStashStudios = isStashEnabled,
            includeJavActors = includeJavActors,
            includeJavStudios = includeJavStudios
        )
    }

    private fun isSearchStudioAllowed(studio: StashStudio, currentSettings: SettingsEntity): Boolean {
        if (isStudioBlocked(studio.id, studio.name, currentSettings)) return false
        val parentName = studio.parentName?.trim()
        if (!parentName.isNullOrBlank() && isStudioBlocked(null, parentName, currentSettings)) return false
        return true
    }

    private fun sortAndFilterHomeSearchStudios(
        rawStudios: List<StashStudio>,
        query: String,
        currentSettings: SettingsEntity = settings.value
    ): List<StashStudio> {
        return rawStudios
            .filter { isSearchStudioAllowed(it, currentSettings) }
            .sortedWith(
                compareByDescending<StashStudio> { scoreSearchMatch(it.name, emptyList(), query) }
                    .thenByDescending { if (!it.logoUrl.isNullOrBlank()) 1 else 0 }
                    .thenBy { it.name.lowercase() }
            )
    }

    private fun refreshHomeSearchFilter(
        currentSettings: SettingsEntity = settings.value,
        hideCompilations: Boolean = _hideJavCompilations.value,
        hideVr: Boolean = _hideJavVr.value
    ) {
        val activeQuery = _homeSearchExecutedQuery.value.trim().ifBlank { searchQuery.value.trim() }
        val routing = resolveHomeSearchRouting(activeQuery, currentSettings)
        val isJavCodeQuery = routing.isJavCodeQuery
        val isStashEnabled = routing.isStashEnabled
        val isJavEnabled = routing.isJavEnabled
        _homeSearchLocalScenes.value = if (activeQuery.isNotEmpty()) {
            computeLocalHomeSearchScenes(activeQuery, currentSettings, isJavCodeQuery)
        } else {
            emptyList()
        }

        if (!isStashEnabled) {
            _homeSearchActors.value = emptyList()
            _homeSearchStudios.value = emptyList()
            _homeSearchScenes.value = emptyList()
            _homeSearchScenesTotalCount.value = 0
            _homeSearchScenesCanLoadMore.value = false
            _homeSearchStashError.value = null
        } else {
            val rawActors = _rawHomeSearchActors.value.ifEmpty { _homeSearchActors.value }
            if (rawActors.isNotEmpty() || _homeSearchActors.value.isNotEmpty()) {
                _homeSearchActors.value = rawActors.filter {
                    StashDbApiService.isPerformerAllowed(it, currentSettings.blockMalePerformers)
                }
            }
            val rawStudios = _rawHomeSearchStudios.value.ifEmpty { _homeSearchStudios.value }
            if (rawStudios.isNotEmpty() || _homeSearchStudios.value.isNotEmpty()) {
                _homeSearchStudios.value = sortAndFilterHomeSearchStudios(
                    rawStudios = rawStudios,
                    query = activeQuery,
                    currentSettings = currentSettings
                )
            }
            if (_rawHomeSearchScenes.value.isNotEmpty() || _homeSearchScenes.value.isNotEmpty()) {
                val filtered = applyHomeSearchSceneFilters(
                    rawScenes = _rawHomeSearchScenes.value,
                    isJav = false,
                    currentSettings = currentSettings,
                    hideCompilations = hideCompilations,
                    hideVr = hideVr,
                    isExplicitJavCodeQuery = false
                )
                _homeSearchScenes.value = filtered
                _homeSearchScenesTotalCount.value = computeEffectiveSearchScenesCount(
                    serverCount = rawHomeSearchScenesServerCount,
                    rawLoadedCount = _rawHomeSearchScenes.value.size,
                    filteredLoadedCount = filtered.size,
                    canLoadMore = _homeSearchScenesCanLoadMore.value
                )
            }
        }

        if (!isJavEnabled) {
            _homeSearchJavActors.value = emptyList()
            _homeSearchJavStudios.value = emptyList()
            _homeSearchJavScenes.value = emptyList()
            _homeSearchJavScenesTotalCount.value = 0
            _homeSearchJavScenesCanLoadMore.value = false
            _homeSearchJavError.value = null
        } else {
            if (isJavCodeQuery) {
                _homeSearchJavActors.value = emptyList()
                _homeSearchJavStudios.value = emptyList()
            } else {
                val rawJavActors = _rawHomeSearchJavActors.value.ifEmpty { _homeSearchJavActors.value }
                if (rawJavActors.isNotEmpty() || _homeSearchJavActors.value.isNotEmpty()) {
                    _homeSearchJavActors.value = rawJavActors.filter {
                        StashDbApiService.isPerformerAllowed(it, currentSettings.blockMalePerformers)
                    }
                }
                val rawJavStudios = _rawHomeSearchJavStudios.value.ifEmpty { _homeSearchJavStudios.value }
                if (rawJavStudios.isNotEmpty() || _homeSearchJavStudios.value.isNotEmpty()) {
                    _homeSearchJavStudios.value = sortAndFilterHomeSearchStudios(
                        rawStudios = rawJavStudios,
                        query = activeQuery,
                        currentSettings = currentSettings
                    )
                }
            }
            if (_rawHomeSearchJavScenes.value.isNotEmpty() || _homeSearchJavScenes.value.isNotEmpty()) {
                val filtered = applyHomeSearchSceneFilters(
                    rawScenes = _rawHomeSearchJavScenes.value,
                    isJav = true,
                    currentSettings = currentSettings,
                    hideCompilations = hideCompilations,
                    hideVr = hideVr,
                    isExplicitJavCodeQuery = isJavCodeQuery
                )
                _homeSearchJavScenes.value = filtered
                _homeSearchJavScenesTotalCount.value = computeEffectiveSearchScenesCount(
                    serverCount = rawHomeSearchJavScenesServerCount,
                    rawLoadedCount = _rawHomeSearchJavScenes.value.size,
                    filteredLoadedCount = filtered.size,
                    canLoadMore = _homeSearchJavScenesCanLoadMore.value
                )
            }
        }
    }

    fun searchHomeStashDb(query: String, forceRefresh: Boolean = false) {
        val q = query.trim()
        if (q.isEmpty()) {
            clearHomeSearchResults()
            return
        }

        val currentSettings = settings.value
        val hideCompilations = _hideJavCompilations.value
        val hideVr = _hideJavVr.value
        val javCodeSpec = StashDbApiService.detectJavSearchCode(q)
        val isJavCodeQuery = javCodeSpec != null
        val normalizedQueryKey = (javCodeSpec?.canonicalCode ?: q).lowercase()
        val requestSignature = buildHomeSearchSignature(normalizedQueryKey, currentSettings, hideCompilations, hideVr)

        // Prevent duplicate/self-cancelling launches from debounce + IME submit or returning with identical settings
        if (!forceRefresh) {
            if (_isHomeSearchLoading.value && requestSignature == lastStartedHomeSearchSignature) {
                _homeSearchExecutedQuery.value = q
                return
            }
            if (!_isHomeSearchLoading.value && requestSignature == lastCompletedHomeSearchSignature) {
                _homeSearchExecutedQuery.value = q
                return
            }
        }

        // Route explicit JAV code queries exclusively to JAVStash scenes (even if JAVStash catalog is hidden on Home),
        // while general queries search enabled StashDB and JAVStash catalogs (actors + scenes).
        val routing = resolveHomeSearchRouting(q, currentSettings)
        val isStashEnabled = routing.isStashEnabled
        val isJavEnabled = routing.isJavEnabled
        val localMatches = computeLocalHomeSearchScenes(q, currentSettings, isJavCodeQuery)
        _homeSearchLocalScenes.value = localMatches

        if (!isStashEnabled && !isJavEnabled && localMatches.isEmpty()) {
            homeSearchJob?.cancel()
            lastStartedHomeSearchSignature = requestSignature
            lastCompletedHomeSearchSignature = requestSignature
            lastExecutedHomeSearchNormalizedQuery = normalizedQueryKey
            _homeSearchExecutedQuery.value = q
            _isHomeSearchLoading.value = false
            _homeSearchActors.value = emptyList()
            _homeSearchJavActors.value = emptyList()
            _rawHomeSearchStudios.value = emptyList()
            _homeSearchStudios.value = emptyList()
            _rawHomeSearchJavStudios.value = emptyList()
            _homeSearchJavStudios.value = emptyList()
            _rawHomeSearchScenes.value = emptyList()
            _homeSearchScenes.value = emptyList()
            _homeSearchScenesTotalCount.value = 0
            rawHomeSearchScenesServerCount = 0
            _rawHomeSearchJavScenes.value = emptyList()
            _homeSearchJavScenes.value = emptyList()
            _homeSearchJavScenesTotalCount.value = 0
            rawHomeSearchJavScenesServerCount = 0
            _homeSearchStashError.value = null
            _homeSearchJavError.value = null
            _homeSearchError.value = "Both StashDB and JAVStash catalogs are disabled in Catalogues Management (or paste a JAV code to search JAVStash)"
            return
        }

        homeSearchJob?.cancel()
        homeSearchStashLoadMoreJob?.cancel()
        homeSearchJavLoadMoreJob?.cancel()
        _isHomeSearchScenesLoadingMore.value = false
        _isHomeSearchJavScenesLoadingMore.value = false
        lastStartedHomeSearchSignature = requestSignature
        val isNewNormalizedQuery = !normalizedQueryKey.equals(lastExecutedHomeSearchNormalizedQuery, ignoreCase = true)
        lastExecutedHomeSearchNormalizedQuery = normalizedQueryKey
        _homeSearchExecutedQuery.value = q

        homeSearchJob = viewModelScope.launch(Dispatchers.IO) {
            _isHomeSearchLoading.value = true
            _homeSearchError.value = null
            _homeSearchStashError.value = null
            _homeSearchJavError.value = null
            val stashApiKey = currentSettings.stashDbApiKey.ifBlank { com.example.data.TestDefaults.STASHDB_KEY }
            val javApiKey = currentSettings.javstashApiKey.ifBlank { com.example.data.TestDefaults.JAVSTASH_KEY }

            try {
                // Reset scroll and clear old rows immediately when transitioning to a genuinely different query
                if (isNewNormalizedQuery || forceRefresh) {
                    _rawHomeSearchActors.value = emptyList()
                    _homeSearchActors.value = emptyList()
                    _rawHomeSearchJavActors.value = emptyList()
                    _homeSearchJavActors.value = emptyList()
                    _rawHomeSearchStudios.value = emptyList()
                    _homeSearchStudios.value = emptyList()
                    _rawHomeSearchJavStudios.value = emptyList()
                    _homeSearchJavStudios.value = emptyList()
                    _rawHomeSearchScenes.value = emptyList()
                    _homeSearchScenes.value = emptyList()
                    _homeSearchScenesTotalCount.value = 0
                    rawHomeSearchScenesServerCount = 0
                    _rawHomeSearchJavScenes.value = emptyList()
                    _homeSearchJavScenes.value = emptyList()
                    _homeSearchJavScenesTotalCount.value = 0
                    rawHomeSearchJavScenesServerCount = 0
                    homeSearchScenePage = 1
                    homeSearchJavScenePage = 1
                    _homeSearchScenesCanLoadMore.value = false
                    _homeSearchJavScenesCanLoadMore.value = false
                    resetScrollPosition("home_search_vertical")
                    resetScrollPosition("home_search_row_actor")
                    resetScrollPosition("home_search_row_jav_actor")
                    resetScrollPosition("home_search_row_studio")
                    resetScrollPosition("home_search_row_jav_studio")
                    resetScrollPosition("home_search_row_scene")
                    resetScrollPosition("home_search_row_jav_scene")
                    resetScrollPosition("home_search_row_local_scene")
                } else {
                    if (!isStashEnabled) {
                        _rawHomeSearchActors.value = emptyList()
                        _homeSearchActors.value = emptyList()
                        _rawHomeSearchStudios.value = emptyList()
                        _homeSearchStudios.value = emptyList()
                        _rawHomeSearchScenes.value = emptyList()
                        _homeSearchScenes.value = emptyList()
                        _homeSearchScenesTotalCount.value = 0
                        rawHomeSearchScenesServerCount = 0
                        _homeSearchScenesCanLoadMore.value = false
                    }
                    if (!isJavEnabled) {
                        _rawHomeSearchJavActors.value = emptyList()
                        _homeSearchJavActors.value = emptyList()
                        _rawHomeSearchJavStudios.value = emptyList()
                        _homeSearchJavStudios.value = emptyList()
                        _rawHomeSearchJavScenes.value = emptyList()
                        _homeSearchJavScenes.value = emptyList()
                        _homeSearchJavScenesTotalCount.value = 0
                        rawHomeSearchJavScenesServerCount = 0
                        _homeSearchJavScenesCanLoadMore.value = false
                    }
                }

                data class ProviderSearchStatus(
                    val hadAnySuccess: Boolean,
                    val errorMessage: String?
                )

                suspend fun runProviderSearch(
                    isJav: Boolean,
                    includeActors: Boolean,
                    includeStudios: Boolean,
                    apiKey: String,
                    rawActorsTarget: MutableStateFlow<List<StashPerformer>>,
                    actorsTarget: MutableStateFlow<List<StashPerformer>>,
                    rawStudiosTarget: MutableStateFlow<List<StashStudio>>,
                    studiosTarget: MutableStateFlow<List<StashStudio>>,
                    rawScenesTarget: MutableStateFlow<List<StashScene>>,
                    scenesTarget: MutableStateFlow<List<StashScene>>,
                    scenesCountTarget: MutableStateFlow<Int>,
                    canLoadMoreTarget: MutableStateFlow<Boolean>,
                    errorTarget: MutableStateFlow<String?>
                ): ProviderSearchStatus = coroutineScope {
                    val statusLock = Any()
                    var anySuccess = false
                    val errors = mutableListOf<String>()

                    // 1. Direct Scene search matching StashDB / JAVStash searchScenes engine & exact count
                    val scenesJob = launch {
                        val res = StashDbApiService.queryScenesByTerm(
                            query = q,
                            apiKey = apiKey,
                            page = 1,
                            perPage = homeSearchScenesPerPage,
                            blockMalePerformers = currentSettings.blockMalePerformers,
                            isJavStash = isJav,
                            lightweight = true
                        )
                        val queryResult = res.getOrNull()
                        val fetched = queryResult?.scenes.orEmpty()
                        val serverCount = queryResult?.count ?: 0
                        val hasMorePages = fetched.isNotEmpty() && if (serverCount > 0) {
                            homeSearchScenesPerPage < serverCount
                        } else {
                            fetched.size >= homeSearchScenesPerPage
                        }
                        if (isJav) {
                            homeSearchJavScenePage = 1
                            rawHomeSearchJavScenesServerCount = serverCount
                        } else {
                            homeSearchScenePage = 1
                            rawHomeSearchScenesServerCount = serverCount
                        }
                        canLoadMoreTarget.value = hasMorePages

                        synchronized(statusLock) {
                            if (res.isSuccess) anySuccess = true else res.exceptionOrNull()?.message?.let { errors.add(it) }
                        }

                        rawScenesTarget.value = fetched
                        val latestSettings = settings.value
                        val filtered = applyHomeSearchSceneFilters(
                            rawScenes = fetched,
                            isJav = isJav,
                            currentSettings = latestSettings,
                            hideCompilations = _hideJavCompilations.value,
                            hideVr = _hideJavVr.value,
                            isExplicitJavCodeQuery = isJavCodeQuery
                        )
                        scenesTarget.value = filtered
                        scenesCountTarget.value = computeEffectiveSearchScenesCount(
                            serverCount = serverCount,
                            rawLoadedCount = fetched.size,
                            filteredLoadedCount = filtered.size,
                            canLoadMore = hasMorePages
                        )
                    }

                    // 2. Direct Performer search (skipped for explicit JAV scene code lookups)
                    val actorsJob = if (includeActors) {
                        launch {
                            val res = StashDbApiService.searchPerformers(
                                query = q,
                                apiKey = apiKey,
                                blockMalePerformers = currentSettings.blockMalePerformers,
                                isJavStash = isJav
                            )
                            synchronized(statusLock) {
                                if (res.isSuccess) anySuccess = true else res.exceptionOrNull()?.message?.let { errors.add(it) }
                            }
                            val rawActors = res.getOrDefault(emptyList())
                            val sortedActors = rawActors
                                .filter { StashDbApiService.isPerformerAllowed(it, settings.value.blockMalePerformers) }
                                .sortedWith(
                                    compareByDescending<StashPerformer> { scoreSearchMatch(it.name, it.aliases, q) }
                                        .thenByDescending { if (!it.imageUrl.isNullOrBlank()) 1 else 0 }
                                        .thenBy { it.name.lowercase() }
                                )
                            rawActorsTarget.value = sortedActors
                            actorsTarget.value = sortedActors
                        }
                    } else {
                        rawActorsTarget.value = emptyList()
                        actorsTarget.value = emptyList()
                        null
                    }

                    // 3. Direct Studio search (skipped for explicit JAV scene code lookups)
                    val studiosJob = if (includeStudios) {
                        launch {
                            val res = StashDbApiService.searchStudios(
                                query = q,
                                apiKey = apiKey,
                                isJavStash = isJav
                            )
                            synchronized(statusLock) {
                                if (res.isSuccess) anySuccess = true else res.exceptionOrNull()?.message?.let { errors.add(it) }
                            }
                            val rawStudios = res.getOrDefault(emptyList())
                            rawStudiosTarget.value = rawStudios
                            studiosTarget.value = sortAndFilterHomeSearchStudios(
                                rawStudios = rawStudios,
                                query = q,
                                currentSettings = settings.value
                            )
                        }
                    } else {
                        rawStudiosTarget.value = emptyList()
                        studiosTarget.value = emptyList()
                        null
                    }

                    scenesJob.join()
                    actorsJob?.join()
                    studiosJob?.join()

                    val finalError = synchronized(statusLock) {
                        if (!anySuccess && errors.isNotEmpty()) {
                            errors.first()
                        } else {
                            null
                        }
                    }
                    errorTarget.value = finalError
                    ProviderSearchStatus(
                        hadAnySuccess = anySuccess,
                        errorMessage = finalError
                    )
                }

                var stashStatus: ProviderSearchStatus? = null
                var javStatus: ProviderSearchStatus? = null

                coroutineScope {
                    val stashDeferred = if (isStashEnabled) {
                        async {
                            runProviderSearch(
                                isJav = false,
                                includeActors = true,
                                includeStudios = routing.includeStashStudios,
                                apiKey = stashApiKey,
                                rawActorsTarget = _rawHomeSearchActors,
                                actorsTarget = _homeSearchActors,
                                rawStudiosTarget = _rawHomeSearchStudios,
                                studiosTarget = _homeSearchStudios,
                                rawScenesTarget = _rawHomeSearchScenes,
                                scenesTarget = _homeSearchScenes,
                                scenesCountTarget = _homeSearchScenesTotalCount,
                                canLoadMoreTarget = _homeSearchScenesCanLoadMore,
                                errorTarget = _homeSearchStashError
                            )
                        }
                    } else null

                    val javDeferred = if (isJavEnabled) {
                        async {
                            runProviderSearch(
                                isJav = true,
                                includeActors = routing.includeJavActors,
                                includeStudios = routing.includeJavStudios,
                                apiKey = javApiKey,
                                rawActorsTarget = _rawHomeSearchJavActors,
                                actorsTarget = _homeSearchJavActors,
                                rawStudiosTarget = _rawHomeSearchJavStudios,
                                studiosTarget = _homeSearchJavStudios,
                                rawScenesTarget = _rawHomeSearchJavScenes,
                                scenesTarget = _homeSearchJavScenes,
                                scenesCountTarget = _homeSearchJavScenesTotalCount,
                                canLoadMoreTarget = _homeSearchJavScenesCanLoadMore,
                                errorTarget = _homeSearchJavError
                            )
                        }
                    } else null

                    stashStatus = stashDeferred?.await()
                    javDeferred?.await()?.let { javStatus = it }
                }

                val enabledStatuses = listOfNotNull(stashStatus, javStatus)
                val allEnabledFailed = enabledStatuses.isNotEmpty() &&
                    enabledStatuses.none { it.hadAnySuccess } &&
                    _homeSearchLocalScenes.value.isEmpty()
                if (allEnabledFailed) {
                    _homeSearchError.value = enabledStatuses.firstNotNullOfOrNull { it.errorMessage }
                        ?: "Network request failed. Check your connection or API keys."
                    // Do not mark a full failure as completed so returning retries automatically
                    lastCompletedHomeSearchSignature = ""
                } else {
                    lastCompletedHomeSearchSignature = requestSignature
                }
                _isHomeSearchLoading.value = false
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                lastCompletedHomeSearchSignature = ""
                _homeSearchError.value = e.message ?: "Failed to perform search"
                _isHomeSearchLoading.value = false
            }
        }
    }

    private fun computeLocalHomeSearchScenes(
        query: String,
        currentSettings: SettingsEntity = settings.value,
        isJavCodeQuery: Boolean = StashDbApiService.detectJavSearchCode(query.trim()) != null
    ): List<StashScene> {
        val q = query.trim()
        if (q.isEmpty() || isJavCodeQuery) return emptyList()
        val deleted = _deletedCatalogIds.value
        val candidates = buildList {
            if (isCatalogActive("SEXMEX_LATEST", currentSettings, deleted)) {
                addAll(_homeSexMexLatestScenes.value)
            }
            _customPornhubCatalogues.value.forEach { cat ->
                if (isCatalogActive(cat.id, currentSettings, deleted)) {
                    addAll(_customPornhubCatalogScenes.value[cat.id].orEmpty())
                }
            }
            _customXhamsterCatalogues.value.forEach { cat ->
                if (isCatalogActive(cat.id, currentSettings, deleted)) {
                    addAll(_customXhamsterCatalogScenes.value[cat.id].orEmpty())
                }
            }
            addAll(_savedCatalogScenes.value)
        }
        if (candidates.isEmpty()) return emptyList()
        val matching = candidates.filter { scene ->
            scene.title.contains(q, ignoreCase = true) ||
                scene.studioName?.contains(q, ignoreCase = true) == true ||
                scene.code?.contains(q, ignoreCase = true) == true ||
                scene.femalePerformers.any { it.name.contains(q, ignoreCase = true) }
        }
        return applySceneFilters(matching, currentSettings)
            .distinctBy { it.id }
            .take(40)
    }

    fun loadMoreHomeSearchScenes(isJav: Boolean) {
        val q = _homeSearchExecutedQuery.value.trim().ifBlank { searchQuery.value.trim() }
        if (q.isEmpty() || _isHomeSearchLoading.value) return
        val loadingMoreFlow = if (isJav) _isHomeSearchJavScenesLoadingMore else _isHomeSearchScenesLoadingMore
        val canLoadMoreFlow = if (isJav) _homeSearchJavScenesCanLoadMore else _homeSearchScenesCanLoadMore
        if (loadingMoreFlow.value || !canLoadMoreFlow.value) return

        val currentSettings = settings.value
        val apiKey = if (isJav) {
            currentSettings.javstashApiKey.ifBlank { com.example.data.TestDefaults.JAVSTASH_KEY }
        } else {
            currentSettings.stashDbApiKey.ifBlank { com.example.data.TestDefaults.STASHDB_KEY }
        }
        if (apiKey.isBlank()) {
            canLoadMoreFlow.value = false
            return
        }

        loadingMoreFlow.value = true
        val nextPage = if (isJav) homeSearchJavScenePage + 1 else homeSearchScenePage + 1
        val job = viewModelScope.launch(Dispatchers.IO) {
            try {
                val res = StashDbApiService.queryScenesByTerm(
                    query = q,
                    apiKey = apiKey,
                    page = nextPage,
                    perPage = homeSearchScenesPerPage,
                    blockMalePerformers = settings.value.blockMalePerformers,
                    isJavStash = isJav,
                    lightweight = true
                )
                res.onSuccess { queryResult ->
                    val fetched = queryResult.scenes
                    val serverCount = maxOf(
                        queryResult.count,
                        if (isJav) rawHomeSearchJavScenesServerCount else rawHomeSearchScenesServerCount
                    )
                    if (isJav) {
                        homeSearchJavScenePage = nextPage
                        rawHomeSearchJavScenesServerCount = serverCount
                    } else {
                        homeSearchScenePage = nextPage
                        rawHomeSearchScenesServerCount = serverCount
                    }
                    val rawTarget = if (isJav) _rawHomeSearchJavScenes else _rawHomeSearchScenes
                    val filteredTarget = if (isJav) _homeSearchJavScenes else _homeSearchScenes
                    val totalCountTarget = if (isJav) _homeSearchJavScenesTotalCount else _homeSearchScenesTotalCount
                    val mergedRaw = (rawTarget.value + fetched).distinctBy { it.id }
                    rawTarget.value = mergedRaw
                    val filtered = applyHomeSearchSceneFilters(
                        rawScenes = mergedRaw,
                        isJav = isJav,
                        currentSettings = settings.value,
                        hideCompilations = _hideJavCompilations.value,
                        hideVr = _hideJavVr.value
                    )
                    filteredTarget.value = filtered
                    val hasMore = fetched.isNotEmpty() && if (serverCount > 0) {
                        nextPage * homeSearchScenesPerPage < serverCount
                    } else {
                        fetched.size >= homeSearchScenesPerPage
                    }
                    canLoadMoreFlow.value = hasMore
                    totalCountTarget.value = computeEffectiveSearchScenesCount(
                        serverCount = serverCount,
                        rawLoadedCount = mergedRaw.size,
                        filteredLoadedCount = filtered.size,
                        canLoadMore = hasMore
                    )
                }.onFailure {
                    canLoadMoreFlow.value = false
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            } finally {
                loadingMoreFlow.value = false
            }
        }
        if (isJav) {
            homeSearchJavLoadMoreJob = job
        } else {
            homeSearchStashLoadMoreJob = job
        }
    }

    fun clearHomeSearchResults() {
        homeSearchJob?.cancel()
        homeSearchStashLoadMoreJob?.cancel()
        homeSearchJavLoadMoreJob?.cancel()
        lastStartedHomeSearchSignature = ""
        lastCompletedHomeSearchSignature = ""
        lastExecutedHomeSearchNormalizedQuery = ""
        homeSearchScenePage = 1
        homeSearchJavScenePage = 1
        rawHomeSearchScenesServerCount = 0
        rawHomeSearchJavScenesServerCount = 0
        _homeSearchExecutedQuery.value = ""
        _isHomeSearchLoading.value = false
        _isHomeSearchScenesLoadingMore.value = false
        _isHomeSearchJavScenesLoadingMore.value = false
        _homeSearchScenesCanLoadMore.value = false
        _homeSearchJavScenesCanLoadMore.value = false
        _rawHomeSearchActors.value = emptyList()
        _homeSearchActors.value = emptyList()
        _rawHomeSearchJavActors.value = emptyList()
        _homeSearchJavActors.value = emptyList()
        _rawHomeSearchStudios.value = emptyList()
        _homeSearchStudios.value = emptyList()
        _rawHomeSearchJavStudios.value = emptyList()
        _homeSearchJavStudios.value = emptyList()
        _rawHomeSearchScenes.value = emptyList()
        _homeSearchScenes.value = emptyList()
        _homeSearchScenesTotalCount.value = 0
        _rawHomeSearchJavScenes.value = emptyList()
        _homeSearchJavScenes.value = emptyList()
        _homeSearchJavScenesTotalCount.value = 0
        _homeSearchLocalScenes.value = emptyList()
        _homeSearchError.value = null
        _homeSearchStashError.value = null
        _homeSearchJavError.value = null
    }

    // Dynamic Saved Home Catalogs for Actors and Studios (raw cache preserves upcoming scenes when toggling Hide Upcoming)
    private val _rawSavedActorCatalogs = MutableStateFlow<Map<String, List<StashScene>>>(emptyMap())
    private val _savedActorCatalogs = MutableStateFlow<Map<String, List<StashScene>>>(emptyMap())
    val savedActorCatalogs: StateFlow<Map<String, List<StashScene>>> = _savedActorCatalogs.asStateFlow()

    private val _rawSavedStudioCatalogs = MutableStateFlow<Map<String, List<StashScene>>>(emptyMap())
    private val _savedStudioCatalogs = MutableStateFlow<Map<String, List<StashScene>>>(emptyMap())
    val savedStudioCatalogs: StateFlow<Map<String, List<StashScene>>> = _savedStudioCatalogs.asStateFlow()

    private val _savedCatalogErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val savedCatalogErrors: StateFlow<Map<String, String>> = _savedCatalogErrors.asStateFlow()

    private fun refreshHomeCatalogFilter(currentSettings: SettingsEntity = settings.value) {
        if (_rawHomeStashScenes.value.isNotEmpty()) {
            _homeStashTrendingScenes.value = applyHomeFeedFiltersAndOrder(
                _rawHomeStashScenes.value,
                currentSettings,
                isLatestSorted = false
            )
        }
        if (_rawHomeJavStashScenes.value.isNotEmpty()) {
            _homeJavStashTrendingScenes.value = applyHomeFeedFiltersAndOrder(
                _rawHomeJavStashScenes.value,
                currentSettings,
                isLatestSorted = false
            )
        }
        if (_rawHomeSexMexScenes.value.isNotEmpty()) {
            _homeSexMexLatestScenes.value = applyHomeFeedFiltersAndOrder(
                _rawHomeSexMexScenes.value,
                currentSettings,
                isLatestSorted = false
            )
        }
        val actorSource = _rawSavedActorCatalogs.value.ifEmpty { _savedActorCatalogs.value }
        if (actorSource.isNotEmpty()) {
            _savedActorCatalogs.value = actorSource.mapValues { (_, list) ->
                applyHomeFeedFiltersAndOrder(list, currentSettings, isLatestSorted = true)
            }
        }
        val studioSource = _rawSavedStudioCatalogs.value.ifEmpty { _savedStudioCatalogs.value }
        if (studioSource.isNotEmpty()) {
            _savedStudioCatalogs.value = studioSource.mapValues { (_, list) ->
                applyHomeFeedFiltersAndOrder(list, currentSettings, isLatestSorted = true)
            }
        }
        val customPhSource = _rawCustomPornhubCatalogScenes.value.ifEmpty { _customPornhubCatalogScenes.value }
        if (customPhSource.isNotEmpty()) {
            _customPornhubCatalogScenes.value = customPhSource.mapValues { (_, list) ->
                applyHomeFeedFiltersAndOrder(list, currentSettings, isLatestSorted = true)
            }
        }
        val customXhSource = _rawCustomXhamsterCatalogScenes.value.ifEmpty { _customXhamsterCatalogScenes.value }
        if (customXhSource.isNotEmpty()) {
            _customXhamsterCatalogScenes.value = customXhSource.mapValues { (_, list) ->
                applyHomeFeedFiltersAndOrder(list, currentSettings, isLatestSorted = true)
            }
        }
        updateSavedCatalogScenesLocked { currentSaved ->
            if (currentSaved.isEmpty()) currentSaved
            else currentSaved.map { scene ->
                StashDbApiService.applyBlockMalePerformersToScene(scene, currentSettings.blockMalePerformers)
            }
        }
        if (_historyScenes.value.isNotEmpty()) {
            _historyScenes.value = _historyScenes.value.map { scene ->
                StashDbApiService.applyBlockMalePerformersToScene(scene, currentSettings.blockMalePerformers)
            }
        }
    }

    private val _loadingCatalogIds = MutableStateFlow<Set<String>>(emptySet())
    val loadingCatalogIds: StateFlow<Set<String>> = _loadingCatalogIds.asStateFlow()

    private val _isCheckingNotifications = MutableStateFlow(false)
    val isCheckingNotifications: StateFlow<Boolean> = _isCheckingNotifications.asStateFlow()


    val backgroundSyncState: StateFlow<BackgroundSyncState> = NotificationSyncMetadata.state

    private val _isAppInForeground = MutableStateFlow(true)

    fun setAppInForeground(inForeground: Boolean) {
        _isAppInForeground.value = inForeground
        if (inForeground) {
            suppressNextBackgroundLockCount = 0
        }
    }

    fun setSmartPowerGuardEnabled(enabled: Boolean) {
        NotificationSyncMetadata.setSmartPowerGuardEnabled(getApplication(), enabled)
    }

    fun setSexMexNotificationsEnabled(enabled: Boolean) {
        val app = getApplication<Application>()
        NotificationSyncMetadata.setSexMexNotificationsEnabled(app, enabled)
        if (enabled) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    val cached = _rawHomeSexMexScenes.value.takeIf { it.isNotEmpty() }
                    NotificationSyncEngine.syncBuiltInSexMexCatalogue(
                        context = app,
                        fetchedScenesOverride = cached
                    )
                }
            }
        }
    }

    fun setPornhubNotificationsEnabled(enabled: Boolean) {
        val app = getApplication<Application>()
        NotificationSyncMetadata.setPornhubNotificationsEnabled(app, enabled)
        if (enabled) {
            val deleted = _deletedCatalogIds.value
            val targets = _customPornhubCatalogues.value.filter {
                NotificationSyncMetadata.isPornhubCatalogueNotificationEnabled(app, it.id, deleted)
            }
            if (targets.isNotEmpty()) {
                viewModelScope.launch(Dispatchers.IO) {
                    targets.forEach { cat ->
                        runCatching {
                            NotificationSyncEngine.syncCustomPornhubCatalogue(
                                context = app,
                                catalogue = cat
                            )
                        }
                    }
                }
            }
        }
    }

    fun setPornhubCatalogueNotificationEnabled(catalogueId: String, enabled: Boolean) {
        val app = getApplication<Application>()
        NotificationSyncMetadata.setPornhubCatalogueNotificationEnabled(app, catalogueId, enabled)
        if (enabled && NotificationSyncMetadata.state.value.pornhubNotificationsEnabled) {
            val target = _customPornhubCatalogues.value.firstOrNull {
                it.id.equals(catalogueId, ignoreCase = true)
            }
            if (target != null) {
                viewModelScope.launch(Dispatchers.IO) {
                    runCatching {
                        NotificationSyncEngine.syncCustomPornhubCatalogue(
                            context = app,
                            catalogue = target
                        )
                    }
                }
            }
        }
    }

    fun setXhamsterNotificationsEnabled(enabled: Boolean) {
        val app = getApplication<Application>()
        NotificationSyncMetadata.setXhamsterNotificationsEnabled(app, enabled)
        if (enabled) {
            val deleted = _deletedCatalogIds.value
            val targets = _customXhamsterCatalogues.value.filter {
                NotificationSyncMetadata.isXhamsterCatalogueNotificationEnabled(app, it.id, deleted)
            }
            if (targets.isNotEmpty()) {
                viewModelScope.launch(Dispatchers.IO) {
                    targets.forEach { cat ->
                        runCatching {
                            NotificationSyncEngine.syncCustomXhamsterCatalogue(
                                context = app,
                                catalogue = cat
                            )
                        }
                    }
                }
            }
        }
    }

    fun setXhamsterCatalogueNotificationEnabled(catalogueId: String, enabled: Boolean) {
        val app = getApplication<Application>()
        NotificationSyncMetadata.setXhamsterCatalogueNotificationEnabled(app, catalogueId, enabled)
        if (enabled && NotificationSyncMetadata.state.value.xhamsterNotificationsEnabled) {
            val target = _customXhamsterCatalogues.value.firstOrNull {
                it.id.equals(catalogueId, ignoreCase = true)
            }
            if (target != null) {
                viewModelScope.launch(Dispatchers.IO) {
                    runCatching {
                        NotificationSyncEngine.syncCustomXhamsterCatalogue(
                            context = app,
                            catalogue = target
                        )
                    }
                }
            }
        }
    }

    fun setOnlyhavenNotificationsEnabled(enabled: Boolean) {
        val app = getApplication<Application>()
        NotificationSyncMetadata.setOnlyhavenNotificationsEnabled(app, enabled)
        if (enabled) {
            val creators = (_savedOnlyhavenCreators.value + _savedPawchiveCreators.value).distinctBy {
                "${it.service.lowercase()}_${it.id.lowercase()}"
            }
            if (creators.isNotEmpty()) {
                viewModelScope.launch(Dispatchers.IO) {
                    creators.forEach { creator ->
                        if (!NotificationSyncMetadata.isOnlyhavenNotificationEnabled(app)) return@launch
                        runCatching {
                            NotificationSyncEngine.syncSingleOnlyhavenCreator(
                                context = app,
                                creator = creator
                            )
                        }
                    }
                }
            }
        }
    }

    fun isBatteryOptimizationIgnored(): Boolean =
        NotificationSyncMetadata.isBatteryOptimizationIgnored(getApplication())

    fun openBatteryOptimizationSettings() {
        NotificationSyncMetadata.openBatteryOptimizationSettings(getApplication())
    }

    fun toggleSaveActor(performer: StashPerformer) {
        if (com.example.network.SexMexScraper.isSexMexActorId(performer.id)) {
            toggleSaveSexMexActor(performer)
            return
        }
        val cleanName = com.example.ui.screens.cleanPerformerName(performer.name).ifBlank { performer.name.trim() }
        viewModelScope.launch(Dispatchers.IO) {
            val existing = repository.allActors.first()
                .filterNot { com.example.network.SexMexScraper.isSexMexActorId(it.stashDbId) }
                .find {
                    it.isJavStash == performer.isJavStash && (
                        it.name.trim().equals(cleanName, ignoreCase = true) ||
                            (!performer.id.startsWith("sexmex:", ignoreCase = true) && !it.stashDbId.isNullOrBlank() && it.stashDbId == performer.id)
                        )
                }
            if (existing != null) {
                repository.deleteActorById(existing.id)
                cleanupUnusedActorFraming(existing)
                setOf(
                    NotificationSyncEngine.actorBaselineKey(existing),
                    NotificationSyncEngine.actorBaselineKey(cleanName)
                ).forEach { key ->
                    repository.deleteBaselineByKey(key)
                    repository.deletePendingUpcomingBySourceKey(key)
                }
                _rawSavedActorCatalogs.update { it - existing.name - cleanName }
                _savedActorCatalogs.update { it - existing.name - cleanName }
                _savedCatalogErrors.update { it - "ACTOR:${existing.name}" - "ACTOR:$cleanName" }
            } else {
                val newActor = ActorEntity(
                    id = UUID.randomUUID().toString(),
                    stashDbId = performer.id.takeIf { !it.startsWith("sexmex:", ignoreCase = true) && !it.startsWith("http", ignoreCase = true) },
                    name = cleanName,
                    imageUrl = performer.imageUrl.orEmpty(),
                    originalImageUrl = performer.imageUrl,
                    isJavStash = performer.isJavStash
                )
                repository.insertActor(newActor)
                scheduleOptimizeActorImage(newActor)
                loadScenesForSavedActor(newActor)
            }
            scheduleAutoCloudSync()
        }
    }

    fun toggleSaveSexMexActor(
        performer: StashPerformer,
        resolvedModelUrl: String? = null
    ) {
        val strippedName = com.example.network.SexMexScraper.stripSexMexCatalogSuffix(performer.name)
        val cleanName = com.example.network.SexMexScraper.normalizePerformerName(strippedName)
            .ifBlank { com.example.ui.screens.cleanPerformerName(strippedName) }
            .ifBlank { strippedName.trim() }
        if (cleanName.isBlank()) return

        val storedCatalogName = com.example.network.SexMexScraper.formatSexMexActorCatalogName(cleanName)
        val sexMexActorId = com.example.network.SexMexScraper.buildSexMexActorId(
            rawPerformerId = resolvedModelUrl?.takeIf { it.isNotBlank() } ?: performer.id,
            cleanName = cleanName
        )

        viewModelScope.launch(Dispatchers.IO) {
            val existing = com.example.data.util.ActorPhotoFraming.findMatchingSexMexActor(
                actors = repository.allActors.first(),
                rawPerformerId = resolvedModelUrl?.takeIf { it.isNotBlank() } ?: performer.id,
                name = cleanName
            )
            if (existing != null) {
                repository.deleteActorById(existing.id)
                cleanupUnusedActorFraming(existing)
                val baselineKey = NotificationSyncEngine.actorBaselineKey(existing)
                repository.deleteBaselineByKey(baselineKey)
                repository.deletePendingUpcomingBySourceKey(baselineKey)
                _rawSavedActorCatalogs.update { it - existing.name - storedCatalogName }
                _savedActorCatalogs.update { it - existing.name - storedCatalogName }
                _savedCatalogErrors.update { it - "ACTOR:${existing.name}" - "ACTOR:$storedCatalogName" }
                NotificationSyncEngine.reconcileSexMexNotifications(getApplication(), repository)
            } else {
                val cleanImage = performer.imageUrl?.trim()
                    ?.takeIf { it.isNotEmpty() && !it.contains("sexmex", ignoreCase = true) }
                    .orEmpty()
                val resolvedAvatar = if (cleanImage.isNotBlank()) {
                    cleanImage
                } else {
                    val apiKey = settings.value.stashDbApiKey.ifBlank { com.example.data.TestDefaults.STASHDB_KEY }
                    StashDbApiService.resolvePerformerAvatarFromStashDb(
                        performerName = cleanName,
                        apiKey = apiKey,
                        isJavStash = false
                    ).orEmpty().trim()
                }
                val newActor = ActorEntity(
                    id = UUID.randomUUID().toString(),
                    stashDbId = sexMexActorId,
                    name = storedCatalogName,
                    imageUrl = resolvedAvatar,
                    originalImageUrl = resolvedAvatar.takeIf { it.isNotEmpty() },
                    isJavStash = false
                )
                repository.insertActor(newActor)
                if (resolvedAvatar.isNotBlank()) {
                    scheduleOptimizeActorImage(newActor)
                }
                loadScenesForSavedActor(newActor)
                NotificationSyncEngine.reconcileSexMexNotifications(getApplication(), repository)
            }
            scheduleAutoCloudSync()
        }
    }

    fun toggleSaveStudio(studioId: String?, studioName: String, studioLogo: String? = null, isJavStash: Boolean = false) {
        val cleanName = studioName.trim()
        if (cleanName.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val existing = repository.allStudios.first().find {
                it.isJavStash == isJavStash && (
                    it.name.trim().equals(cleanName, ignoreCase = true) ||
                        (!studioId.isNullOrBlank() && !it.stashDbId.isNullOrBlank() && it.stashDbId == studioId)
                    )
            }
            if (existing != null) {
                repository.deleteStudioById(existing.id)
                setOf(
                    NotificationSyncEngine.studioBaselineKey(existing.name),
                    NotificationSyncEngine.studioBaselineKey(cleanName)
                ).forEach { key ->
                    repository.deleteBaselineByKey(key)
                    repository.deletePendingUpcomingBySourceKey(key)
                }
                _rawSavedStudioCatalogs.update { it - existing.name - cleanName }
                _savedStudioCatalogs.update { it - existing.name - cleanName }
                _savedCatalogErrors.update { it - "STUDIO:${existing.name}" - "STUDIO:$cleanName" }
            } else {
                val currentSettingsSnapshot = repository.getSettingsOnce() ?: settings.value
                val globalConfigHex = com.example.data.local.entity
                    .parseStudioLogoConfigs(currentSettingsSnapshot.studioLogoConfigsJson)[
                    com.example.data.local.entity.normalizeStudioConfigKey(cleanName)
                ]?.circleBgColorHex
                val effectiveStudioLogo = studioLogo?.trim()?.takeIf { it.isNotEmpty() }
                    ?: if (cleanName.equals("SexMex", ignoreCase = true)) {
                        com.example.network.SexMexScraper.SEXMEX_LOGO_URL
                    } else {
                        null
                    }
                val newStudio = StudioEntity(
                    id = UUID.randomUUID().toString(),
                    stashDbId = studioId?.takeIf { !it.equals("sexmex", ignoreCase = true) && !it.startsWith("http", ignoreCase = true) },
                    name = cleanName,
                    imageUrl = effectiveStudioLogo,
                    logoUrl = effectiveStudioLogo,
                    logoBgColor = globalConfigHex,
                    isJavStash = isJavStash
                )
                repository.insertStudio(newStudio)
                reconcileUnreadSubStudioNotifications()
                loadScenesForSavedStudio(newStudio)
            }
            scheduleAutoCloudSync()
        }
    }

    private val catalogSyncSemaphore = kotlinx.coroutines.sync.Semaphore(3)

    private suspend fun fetchAndSyncSavedActorInternal(actor: ActorEntity): Int {
        val errorKey = "ACTOR:${actor.name}"
        _loadingCatalogIds.update { it + actor.name }
        _savedCatalogErrors.update { it - errorKey }
        return try {
            catalogSyncSemaphore.acquire()
            val (delta, fetched) = try {
                NotificationSyncEngine.syncSingleActor(getApplication(), actor)
            } finally {
                catalogSyncSemaphore.release()
            }
            if (fetched.isNotEmpty()) {
                val filtered = applyHomeFeedFiltersAndOrder(fetched, settings.value, isLatestSorted = true)
                _rawSavedActorCatalogs.update { it + (actor.name to fetched) }
                _savedActorCatalogs.update { it + (actor.name to filtered) }
                _savedCatalogErrors.update { it - errorKey }
            } else if (delta < 0) {
                _savedCatalogErrors.update { it + (errorKey to "Failed to load ${actor.name}") }
            }
            maxOf(0, delta)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            _savedCatalogErrors.update { it + (errorKey to (e.message ?: "Failed to load ${actor.name}")) }
            0
        } finally {
            _loadingCatalogIds.update { it - actor.name }
        }
    }

    private suspend fun fetchAndSyncSavedStudioInternal(studio: StudioEntity): Int {
        val errorKey = "STUDIO:${studio.name}"
        _loadingCatalogIds.update { it + studio.name }
        _savedCatalogErrors.update { it - errorKey }
        return try {
            catalogSyncSemaphore.acquire()
            val (delta, fetched) = try {
                NotificationSyncEngine.syncSingleStudio(getApplication(), studio)
            } finally {
                catalogSyncSemaphore.release()
            }
            if (fetched.isNotEmpty()) {
                val filtered = applyHomeFeedFiltersAndOrder(fetched, settings.value, isLatestSorted = true)
                _rawSavedStudioCatalogs.update { it + (studio.name to fetched) }
                _savedStudioCatalogs.update { it + (studio.name to filtered) }
                _savedCatalogErrors.update { it - errorKey }
            } else if (delta < 0) {
                _savedCatalogErrors.update { it + (errorKey to "Failed to load ${studio.name}") }
            }
            maxOf(0, delta)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            _savedCatalogErrors.update { it + (errorKey to (e.message ?: "Failed to load ${studio.name}")) }
            0
        } finally {
            _loadingCatalogIds.update { it - studio.name }
        }
    }

    private fun loadScenesForSavedActor(actor: ActorEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            fetchAndSyncSavedActorInternal(actor)
        }
    }

    private fun loadScenesForSavedStudio(studio: StudioEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            fetchAndSyncSavedStudioInternal(studio)
        }
    }

    fun retrySavedActorCatalog(actor: ActorEntity) {
        if (_loadingCatalogIds.value.contains(actor.name)) return
        loadScenesForSavedActor(actor)
    }

    fun retrySavedStudioCatalog(studio: StudioEntity) {
        if (_loadingCatalogIds.value.contains(studio.name)) return
        loadScenesForSavedStudio(studio)
    }

    private var homeNetworkCallback: ConnectivityManager.NetworkCallback? = null
    private var homeNetworkRecoveryJob: Job? = null
    private var kanimeNetworkRecoveryJob: Job? = null
    private var manhwaNetworkRecoveryJob: Job? = null
    private val wasNetworkUnavailableForHome = java.util.concurrent.atomic.AtomicBoolean(false)
    private val hasRequestedKanimeCatalogs = java.util.concurrent.atomic.AtomicBoolean(false)
    private val hasRequestedManhwaCatalogs = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun isDeviceNetworkOnline(): Boolean {
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        return isNetworkValidatedOnline(cm)
    }

    private fun isNetworkValidatedOnline(cm: ConnectivityManager): Boolean {
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun isCatalogActive(
        catalogId: String,
        currentSettings: SettingsEntity = settings.value,
        deletedIds: Set<String> = _deletedCatalogIds.value
    ): Boolean {
        return !currentSettings.disabledCatalogIds.contains(catalogId) && !deletedIds.contains(catalogId)
    }

    private fun hasAnyEmptyOrFailedHomeCatalog(): Boolean {
        val currentSettings = settings.value
        val deleted = _deletedCatalogIds.value
        if (isCatalogActive("STASHDB_TRENDING", currentSettings, deleted) && _rawHomeStashScenes.value.isEmpty() && !_isHomeStashLoading.value) {
            return true
        }
        if (isCatalogActive("JAVSTASH_TRENDING", currentSettings, deleted) && _rawHomeJavStashScenes.value.isEmpty() && !_isHomeJavStashLoading.value) {
            return true
        }
        if (isCatalogActive("SEXMEX_LATEST", currentSettings, deleted) && _rawHomeSexMexScenes.value.isEmpty() && !_isHomeSexMexLoading.value) {
            return true
        }
        if (_customPornhubCatalogues.value.any { cat ->
                isCatalogActive(cat.id, currentSettings, deleted) &&
                    _customPornhubCatalogScenes.value[cat.id].isNullOrEmpty() &&
                    !_loadingCatalogIds.value.contains(cat.id)
            }
        ) {
            return true
        }
        if (_customXhamsterCatalogues.value.any { cat ->
                isCatalogActive(cat.id, currentSettings, deleted) &&
                    _customXhamsterCatalogScenes.value[cat.id].isNullOrEmpty() &&
                    !_loadingCatalogIds.value.contains(cat.id)
            }
        ) {
            return true
        }
        return _homeStashError.value != null ||
            _homeJavStashError.value != null ||
            _homeSexMexError.value != null ||
            _savedCatalogErrors.value.isNotEmpty() ||
            _customPornhubCatalogErrors.value.isNotEmpty() ||
            _customXhamsterCatalogErrors.value.isNotEmpty()
    }

    private fun hasAnyEmptyOrFailedKanimeCatalog(): Boolean {
        val states = _kanimeCatalogStates.value
        val hasFailedCatalog = com.example.network.KanimeSortOrder.entries.any { order ->
            val state = states[order]
            state != null && !state.isLoading && state.items.isEmpty()
        }
        val hasFailedSearch = _kanimeSearchQuery.value.isNotBlank() &&
            !_isKanimeLoading.value &&
            _kanimeFeed.value.isEmpty() &&
            _kanimeError.value != null
        return hasFailedCatalog || hasFailedSearch
    }

    private fun retryFailedKanimeCatalogs() {
        val states = _kanimeCatalogStates.value
        com.example.network.KanimeSortOrder.entries.forEach { order ->
            val state = states[order]
            if (state != null && !state.isLoading && state.items.isEmpty()) {
                loadKanimeCatalog(order = order, forceRefresh = true)
            }
        }
        if (_kanimeSearchQuery.value.isNotBlank() &&
            !_isKanimeLoading.value &&
            _kanimeFeed.value.isEmpty() &&
            _kanimeError.value != null
        ) {
            loadKanimeFeed(forceRefresh = true)
        }
    }

    private fun scheduleKanimeRecoveryOnReconnect() {
        kanimeNetworkRecoveryJob?.cancel()
        kanimeNetworkRecoveryJob = viewModelScope.launch(Dispatchers.IO) {
            delay(850L)
            retryFailedKanimeCatalogs()
        }
    }

    private fun hasAnyEmptyOrFailedManhwaCatalog(): Boolean {
        val states = _manhwaCatalogStates.value
        val hasFailedCatalog = com.example.network.ManhwaSortOrder.entries.any { order ->
            val state = states[order]
            state != null && !state.isLoading && state.items.isEmpty()
        }
        val hasFailedBrowse = !_isManhwaLoading.value &&
            _manhwaFeed.value.isEmpty() &&
            _manhwaError.value != null
        return hasFailedCatalog || hasFailedBrowse
    }

    private fun retryFailedManhwaCatalogs() {
        val states = _manhwaCatalogStates.value
        com.example.network.ManhwaSortOrder.entries.forEach { order ->
            val state = states[order]
            if (state != null && !state.isLoading && state.items.isEmpty()) {
                loadManhwaCatalog(order = order, forceRefresh = true)
            }
        }
        if (!_isManhwaLoading.value &&
            _manhwaFeed.value.isEmpty() &&
            _manhwaError.value != null
        ) {
            loadManhwaBrowseFeed(forceRefresh = true)
        }
    }

    private fun scheduleManhwaRecoveryOnReconnect() {
        manhwaNetworkRecoveryJob?.cancel()
        manhwaNetworkRecoveryJob = viewModelScope.launch(Dispatchers.IO) {
            delay(850L)
            retryFailedManhwaCatalogs()
        }
    }

    private fun scheduleHomeCatalogRecoveryOnReconnect() {
        homeNetworkRecoveryJob?.cancel()
        homeNetworkRecoveryJob = viewModelScope.launch(Dispatchers.IO) {
            delay(850L)
            retryFailedHomeCatalogs()
        }
    }

    private fun startHomeNetworkRecoveryObserver() {
        if (homeNetworkCallback != null) return
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        wasNetworkUnavailableForHome.set(!isNetworkValidatedOnline(cm))

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val caps = runCatching { cm.getNetworkCapabilities(network) }.getOrNull()
                val validated = caps != null &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (validated && wasNetworkUnavailableForHome.compareAndSet(true, false)) {
                    if (hasAnyEmptyOrFailedHomeCatalog()) {
                        scheduleHomeCatalogRecoveryOnReconnect()
                    }
                    if (hasRequestedKanimeCatalogs.get() && hasAnyEmptyOrFailedKanimeCatalog()) {
                        scheduleKanimeRecoveryOnReconnect()
                    }
                    if (hasRequestedManhwaCatalogs.get() && hasAnyEmptyOrFailedManhwaCatalog()) {
                        scheduleManhwaRecoveryOnReconnect()
                    }
                }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                val validated = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (validated) {
                    if (wasNetworkUnavailableForHome.compareAndSet(true, false)) {
                        if (hasInitializedHomeCatalog.get() && hasAnyEmptyOrFailedHomeCatalog()) {
                            scheduleHomeCatalogRecoveryOnReconnect()
                        }
                        if (hasRequestedKanimeCatalogs.get() && hasAnyEmptyOrFailedKanimeCatalog()) {
                            scheduleKanimeRecoveryOnReconnect()
                        }
                        if (hasRequestedManhwaCatalogs.get() && hasAnyEmptyOrFailedManhwaCatalog()) {
                            scheduleManhwaRecoveryOnReconnect()
                        }
                    }
                } else {
                    wasNetworkUnavailableForHome.set(true)
                }
            }

            override fun onLost(network: Network) {
                if (!isNetworkValidatedOnline(cm)) {
                    wasNetworkUnavailableForHome.set(true)
                }
            }

            override fun onUnavailable() {
                wasNetworkUnavailableForHome.set(true)
            }
        }

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        runCatching {
            cm.registerNetworkCallback(request, callback)
            homeNetworkCallback = callback
        }
    }

    private fun stopHomeNetworkRecoveryObserver() {
        homeNetworkRecoveryJob?.cancel()
        homeNetworkRecoveryJob = null
        kanimeNetworkRecoveryJob?.cancel()
        kanimeNetworkRecoveryJob = null
        manhwaNetworkRecoveryJob?.cancel()
        manhwaNetworkRecoveryJob = null
        val cb = homeNetworkCallback ?: return
        homeNetworkCallback = null
        runCatching {
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.unregisterNetworkCallback(cb)
        }
    }

    fun retryFailedHomeCatalogs() {
        viewModelScope.launch(Dispatchers.IO) {
            val currentSettings = repository.settings.first() ?: settings.value
            val deleted = _deletedCatalogIds.value

            if (isCatalogActive("STASHDB_TRENDING", currentSettings, deleted) &&
                _rawHomeStashScenes.value.isEmpty() &&
                !_isHomeStashLoading.value
            ) {
                refreshHomeStashSection(force = true)
            }
            if (isCatalogActive("JAVSTASH_TRENDING", currentSettings, deleted) &&
                _rawHomeJavStashScenes.value.isEmpty() &&
                !_isHomeJavStashLoading.value
            ) {
                refreshHomeJavStashSection(force = true)
            }
            if (isCatalogActive("SEXMEX_LATEST", currentSettings, deleted) &&
                _rawHomeSexMexScenes.value.isEmpty() &&
                !_isHomeSexMexLoading.value
            ) {
                refreshHomeSexMexSection(force = true)
            }

            val actors = repository.allActors.first()
            actors.forEach { actor ->
                if (isCatalogActive("ACTOR:${actor.name}", currentSettings, deleted) &&
                    _savedActorCatalogs.value[actor.name].isNullOrEmpty() &&
                    !_loadingCatalogIds.value.contains(actor.name)
                ) {
                    launch { fetchAndSyncSavedActorInternal(actor) }
                }
            }

            val studios = repository.allStudios.first()
            studios.forEach { studio ->
                if (isCatalogActive("STUDIO:${studio.name}", currentSettings, deleted) &&
                    _savedStudioCatalogs.value[studio.name].isNullOrEmpty() &&
                    !_loadingCatalogIds.value.contains(studio.name)
                ) {
                    launch { fetchAndSyncSavedStudioInternal(studio) }
                }
            }

            _customPornhubCatalogues.value.forEach { phCat ->
                if (isCatalogActive(phCat.id, currentSettings, deleted) &&
                    _customPornhubCatalogScenes.value[phCat.id].isNullOrEmpty() &&
                    !_loadingCatalogIds.value.contains(phCat.id)
                ) {
                    launch {
                        catalogSyncSemaphore.withPermit {
                            fetchAndSyncCustomPornhubCatalogueInternal(phCat)
                        }
                    }
                }
            }

            _customXhamsterCatalogues.value.forEach { xhCat ->
                if (isCatalogActive(xhCat.id, currentSettings, deleted) &&
                    _customXhamsterCatalogScenes.value[xhCat.id].isNullOrEmpty() &&
                    !_loadingCatalogIds.value.contains(xhCat.id)
                ) {
                    launch {
                        catalogSyncSemaphore.withPermit {
                            fetchAndSyncCustomXhamsterCatalogueInternal(xhCat)
                        }
                    }
                }
            }
        }
    }

    private fun loadNewlyEnabledCatalogs(
        reenabledIds: Set<String>,
        currentSettings: SettingsEntity
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            uiPrefsHydratedSignal.await()
            val deleted = _deletedCatalogIds.value
            if ("STASHDB_TRENDING" in reenabledIds &&
                isCatalogActive("STASHDB_TRENDING", currentSettings, deleted) &&
                _rawHomeStashScenes.value.isEmpty() &&
                !_isHomeStashLoading.value
            ) {
                refreshHomeStashSection(force = true)
            }
            if ("JAVSTASH_TRENDING" in reenabledIds &&
                isCatalogActive("JAVSTASH_TRENDING", currentSettings, deleted) &&
                _rawHomeJavStashScenes.value.isEmpty() &&
                !_isHomeJavStashLoading.value
            ) {
                refreshHomeJavStashSection(force = true)
            }
            if ("SEXMEX_LATEST" in reenabledIds &&
                isCatalogActive("SEXMEX_LATEST", currentSettings, deleted) &&
                _rawHomeSexMexScenes.value.isEmpty() &&
                !_isHomeSexMexLoading.value
            ) {
                refreshHomeSexMexSection(force = true)
            }
            val actors = repository.allActors.first()
            actors.forEach { actor ->
                val catId = "ACTOR:${actor.name}"
                if (catId in reenabledIds &&
                    isCatalogActive(catId, currentSettings, deleted) &&
                    _rawSavedActorCatalogs.value[actor.name].isNullOrEmpty() &&
                    !_loadingCatalogIds.value.contains(actor.name)
                ) {
                    loadScenesForSavedActor(actor)
                }
            }
            val studios = repository.allStudios.first()
            studios.forEach { studio ->
                val catId = "STUDIO:${studio.name}"
                if (catId in reenabledIds &&
                    isCatalogActive(catId, currentSettings, deleted) &&
                    _rawSavedStudioCatalogs.value[studio.name].isNullOrEmpty() &&
                    !_loadingCatalogIds.value.contains(studio.name)
                ) {
                    loadScenesForSavedStudio(studio)
                }
            }
            _customPornhubCatalogues.value.forEach { phCat ->
                if (phCat.id in reenabledIds &&
                    isCatalogActive(phCat.id, currentSettings, deleted) &&
                    _rawCustomPornhubCatalogScenes.value[phCat.id].isNullOrEmpty()
                ) {
                    loadScenesForCustomPornhubCatalogue(phCat, forceRefresh = false)
                }
            }
            _customXhamsterCatalogues.value.forEach { xhCat ->
                if (xhCat.id in reenabledIds &&
                    isCatalogActive(xhCat.id, currentSettings, deleted) &&
                    _rawCustomXhamsterCatalogScenes.value[xhCat.id].isNullOrEmpty()
                ) {
                    loadScenesForCustomXhamsterCatalogue(xhCat, forceRefresh = false)
                }
            }
        }
    }

    fun syncSavedCatalogsOnStartup(forceCheckAll: Boolean = false) {
        if (!forceCheckAll && startupSavedSyncJob?.isActive == true) {
            return
        }
        if (forceCheckAll) {
            startupSavedSyncJob?.cancel()
        }
        startupSavedSyncJob = viewModelScope.launch(Dispatchers.IO) {
            NotificationSyncEngine.deduplicateExistingNotificationsIfNeeded(getApplication(), repository)
            uiPrefsHydratedSignal.await()
            val currentSettings = repository.settings.first() ?: settings.value
            val actors = repository.allActors.first()
            val studios = repository.allStudios.first()
            val app = getApplication<Application>()
            val deleted = _deletedCatalogIds.value
            val hasMonitored = actors.isNotEmpty() ||
                studios.isNotEmpty() ||
                (NotificationSyncMetadata.isOnlyhavenNotificationEnabled(app) && (_savedOnlyhavenCreators.value.isNotEmpty() || _savedPawchiveCreators.value.isNotEmpty())) ||
                _customPornhubCatalogues.value.any {
                    NotificationSyncMetadata.isPornhubCatalogueNotificationEnabled(app, it.id, deleted)
                } ||
                _customXhamsterCatalogues.value.any {
                    NotificationSyncMetadata.isXhamsterCatalogueNotificationEnabled(app, it.id, deleted)
                } ||
                NotificationSyncMetadata.isSexMexNotificationEnabled(app, deleted)

            if (hasMonitored) {
                NotificationSyncEngine.markRecentSyncActivity()
            }

            val actorsToSync = actors.filter { actor ->
                isCatalogActive("ACTOR:${actor.name}", currentSettings, deleted) &&
                    (forceCheckAll || !_savedActorCatalogs.value.containsKey(actor.name))
            }
            val studiosToSync = studios.filter { studio ->
                isCatalogActive("STUDIO:${studio.name}", currentSettings, deleted) &&
                    (forceCheckAll || !_savedStudioCatalogs.value.containsKey(studio.name))
            }
            val phToSync = _customPornhubCatalogues.value.filter { phCat ->
                isCatalogActive(phCat.id, currentSettings, deleted) &&
                    (forceCheckAll || !_rawCustomPornhubCatalogScenes.value.containsKey(phCat.id))
            }
            val xhToSync = _customXhamsterCatalogues.value.filter { xhCat ->
                isCatalogActive(xhCat.id, currentSettings, deleted) &&
                    (forceCheckAll || !_rawCustomXhamsterCatalogScenes.value.containsKey(xhCat.id))
            }

            // Pre-mark all queued catalogs as loading before spawning jobs so Home shows skeletons immediately
            val preLoadingIds = buildSet {
                actorsToSync.forEach { add(it.name) }
                studiosToSync.forEach { add(it.name) }
                phToSync.forEach { add(it.id) }
                xhToSync.forEach { add(it.id) }
            }
            if (preLoadingIds.isNotEmpty()) {
                _loadingCatalogIds.update { it + preLoadingIds }
            }

            val totalStartupNew = java.util.concurrent.atomic.AtomicInteger(0)
            // Bound concurrent startup catalog scrapes to 3 to prevent CPU/network/RAM spikes (AUD-006)
            val syncPermits = kotlinx.coroutines.sync.Semaphore(3)

            // Launch independent custom PornHub & xHamster catalogues in parallel with actors (actor-first still preserved before studios)
            val independentJobs = buildList {
                phToSync.forEach { phCat ->
                    add(launch {
                        syncPermits.withPermit {
                            fetchAndSyncCustomPornhubCatalogueInternal(phCat)
                        }
                    })
                }
                xhToSync.forEach { xhCat ->
                    add(launch {
                        syncPermits.withPermit {
                            fetchAndSyncCustomXhamsterCatalogueInternal(xhCat)
                        }
                    })
                }
            }

            // Phase 1 (Actor-First): sync active saved actors before studios so shared scenes belong to the actress
            val actorJobs = actorsToSync.map { actor ->
                launch {
                    syncPermits.withPermit {
                        totalStartupNew.addAndGet(fetchAndSyncSavedActorInternal(actor))
                    }
                }
            }
            actorJobs.forEach { it.join() }

            // Phase 2: sync active saved studios
            val studioJobs = studiosToSync.map { studio ->
                launch {
                    syncPermits.withPermit {
                        totalStartupNew.addAndGet(fetchAndSyncSavedStudioInternal(studio))
                    }
                }
            }
            studioJobs.forEach { it.join() }
            independentJobs.forEach { it.join() }

            _hasStartedInitialSavedCatalogsSync.value = true
            if (hasMonitored) {
                val now = System.currentTimeMillis()
                NotificationSyncEngine.markRecentSyncActivity(now)
                NotificationSyncMetadata.recordSyncCompleted(
                    context = getApplication(),
                    source = "STARTUP",
                    newCount = totalStartupNew.get(),
                    success = true,
                    timestampMs = now
                )
            }
        }
    }

    fun checkNewScenesForNotifications(onComplete: ((Int) -> Unit)? = null) {
        if (_isCheckingNotifications.value) return
        val isManualTrigger = onComplete != null
        viewModelScope.launch(Dispatchers.IO) {
            _isCheckingNotifications.value = true
            var totalNewFound = 0
            try {
                val result = NotificationSyncEngine.runFullSync(
                    context = getApplication(),
                    triggerSource = if (isManualTrigger) "MANUAL" else "FOREGROUND",
                    force = isManualTrigger,
                    onSourceStarted = { name -> _loadingCatalogIds.update { it + name } },
                    onSourceFinished = { name -> _loadingCatalogIds.update { it - name } }
                )
                totalNewFound = result.newNotificationsCount
                val latestSettings = settings.value
                if (result.actorCatalogUpdates.isNotEmpty()) {
                    _rawSavedActorCatalogs.update { it + result.actorCatalogUpdates }
                    val filteredActors = result.actorCatalogUpdates.mapValues { (_, list) ->
                        applyHomeFeedFiltersAndOrder(list, latestSettings, isLatestSorted = true)
                    }
                    _savedActorCatalogs.update { it + filteredActors }
                }
                if (result.studioCatalogUpdates.isNotEmpty()) {
                    _rawSavedStudioCatalogs.update { it + result.studioCatalogUpdates }
                    val filteredStudios = result.studioCatalogUpdates.mapValues { (_, list) ->
                        applyHomeFeedFiltersAndOrder(list, latestSettings, isLatestSorted = true)
                    }
                    _savedStudioCatalogs.update { it + filteredStudios }
                }
                if (result.sexMexCatalogScenes.isNotEmpty()) {
                    val distinctSexMex = result.sexMexCatalogScenes.distinctBy { it.id }
                    _rawHomeSexMexScenes.value = distinctSexMex
                    _homeSexMexLatestScenes.value = applyHomeFeedFiltersAndOrder(
                        distinctSexMex,
                        latestSettings,
                        isLatestSorted = false
                    )
                    _homeSexMexError.value = null
                }
                if (result.pornhubCatalogUpdates.isNotEmpty()) {
                    _customPornhubCatalogScenes.update { it + result.pornhubCatalogUpdates }
                    _customPornhubCatalogErrors.update { it - result.pornhubCatalogUpdates.keys }
                }
                if (result.xhamsterCatalogUpdates.isNotEmpty()) {
                    _customXhamsterCatalogScenes.update { it + result.xhamsterCatalogUpdates }
                    _customXhamsterCatalogErrors.update { it - result.xhamsterCatalogUpdates.keys }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            } finally {
                _isCheckingNotifications.value = false
                if (onComplete != null) {
                    withContext(Dispatchers.Main) {
                        onComplete(totalNewFound)
                    }
                }
            }
        }
    }

    private fun startPeriodicNotificationMonitor() {
        NotificationSyncMetadata.initialize(getApplication())
        NotificationSyncScheduler.ensurePeriodicSyncScheduled(getApplication())

        viewModelScope.launch(Dispatchers.IO) {
            com.example.data.util.SceneNotificationHelper.ensureChannelCreated(getApplication())
            // Await initial startup catalog sync completion; avoid firing a redundant duplicate sync 8s later
            _hasStartedInitialSavedCatalogsSync.first { it }
            while (true) {
                // Pause foreground timer cleanly when backgrounded so WorkManager owns background delivery
                kotlinx.coroutines.delay(30 * 60 * 1000L)
                _isAppInForeground.first { it }
                val blockReason = NotificationSyncMetadata.getPowerOrDataSaverBlockReason(getApplication())
                if (blockReason == null) {
                    checkNewScenesForNotifications()
                } else {
                    NotificationSyncMetadata.recordSyncPaused(getApplication(), "FOREGROUND", blockReason)
                }
            }
        }
    }

    fun markNotificationAsRead(notificationId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.markNotificationAsRead(notificationId)
            com.example.data.util.SceneNotificationHelper.cancelSystemNotification(getApplication(), notificationId)
        }
    }

    fun markSceneNotificationsAsRead(sceneId: String) {
        val cleanId = sceneId.trim()
        if (cleanId.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val matchingIds = repository.getNotificationIdsForScene(cleanId)
            repository.markSceneNotificationsAsRead(cleanId)
            if (matchingIds.isNotEmpty()) {
                com.example.data.util.SceneNotificationHelper.cancelSystemNotifications(getApplication(), matchingIds)
            }
        }
    }

    fun markAllNotificationsAsRead() {
        viewModelScope.launch(Dispatchers.IO) {
            repository.markAllNotificationsAsRead()
            com.example.data.util.SceneNotificationHelper.cancelAllSystemNotifications(getApplication())
        }
    }

    fun deleteNotification(notificationId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteNotificationById(notificationId)
            com.example.data.util.SceneNotificationHelper.cancelSystemNotification(getApplication(), notificationId)
        }
    }

    fun clearAllNotifications() {
        viewModelScope.launch(Dispatchers.IO) {
            repository.clearAllNotifications()
            com.example.data.util.SceneNotificationHelper.cancelAllSystemNotifications(getApplication())
        }
    }

    fun backfillNotificationSourceImage(
        notification: NotificationEntity,
        resolvedImageUrl: String,
        matchedActor: ActorEntity? = null,
        matchedStudio: StudioEntity? = null
    ) {
        val cleanUrl = resolvedImageUrl.trim()
        if (cleanUrl.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val isCatalogueActorBackfill = matchedActor != null &&
                notification.sourceType.equals("CATALOGUE", ignoreCase = true)
            if (notification.sourceImageUrl != cleanUrl && !isCatalogueActorBackfill) {
                repository.updateNotificationSourceImageUrl(notification.id, cleanUrl)
            }
            if (matchedActor != null && matchedActor.imageUrl.isBlank()) {
                val updatedActor = matchedActor.copy(imageUrl = cleanUrl)
                repository.insertActor(updatedActor)
                scheduleOptimizeActorImage(updatedActor)
            }
            if (matchedStudio != null && matchedStudio.logoUrl.isNullOrBlank()) {
                repository.insertStudio(
                    matchedStudio.copy(
                        logoUrl = cleanUrl,
                        imageUrl = matchedStudio.imageUrl ?: cleanUrl
                    )
                )
            }
        }
    }

    fun reconcileUnreadSubStudioNotifications() {
        viewModelScope.launch(Dispatchers.IO) {
            NotificationSyncEngine.deduplicateExistingNotificationsIfNeeded(getApplication(), repository)
        }
    }

    private fun navigateForNotificationOnMain(notification: NotificationEntity) {
        if (notification.sourceType.equals("ONLYHAVEN_CREATOR", ignoreCase = true)) {
            val creator = com.example.data.local.entity.deserializeOnlyhavenCreatorFromNotification(notification)
            if (creator != null) {
                val latestSaved = (_savedOnlyhavenCreators.value + _savedPawchiveCreators.value).firstOrNull {
                    it.id.equals(creator.id, ignoreCase = true) &&
                        it.service.equals(creator.service, ignoreCase = true)
                } ?: creator
                navigateTo(ScreenState.OnlyhavenCreatorDetails(latestSaved))
                return
            }
        }
        val scene = deserializeStashSceneFromNotification(notification)
        navigateTo(ScreenState.StashSceneDetails(scene))
    }

    fun openNotificationScene(notification: NotificationEntity) {
        markNotificationAsRead(notification.id)
        navigateForNotificationOnMain(notification)
    }

    fun handleNotificationIntent(
        notificationId: String?,
        sceneId: String?,
        openInbox: Boolean = false
    ) {
        if (openInbox) {
            prepareExternalNavigation()
            navigateTo(ScreenState.Notifications)
            return
        }
        if (notificationId.isNullOrBlank() && sceneId.isNullOrBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val matched = notificationId?.takeIf { it.isNotBlank() }?.let { repository.getNotificationById(it) }
                ?: sceneId?.takeIf { it.isNotBlank() }?.let { repository.getNotificationBySceneId(it) }
            if (matched != null) {
                repository.markNotificationAsRead(matched.id)
                com.example.data.util.SceneNotificationHelper.cancelSystemNotification(getApplication(), matched.id)
                withContext(Dispatchers.Main) {
                    prepareExternalNavigation()
                    navigateForNotificationOnMain(matched)
                }
            } else {
                if (!notificationId.isNullOrBlank()) {
                    com.example.data.util.SceneNotificationHelper.cancelSystemNotification(getApplication(), notificationId)
                }
                withContext(Dispatchers.Main) {
                    prepareExternalNavigation()
                    navigateTo(ScreenState.Notifications)
                }
            }
        }
    }

    private val _isSendingTestNotification = MutableStateFlow(false)
    val isSendingTestNotification: StateFlow<Boolean> = _isSendingTestNotification.asStateFlow()

    fun sendRandomTestNotification(onComplete: (NotificationEntity?) -> Unit = {}) {
        if (_isSendingTestNotification.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isSendingTestNotification.value = true
            var createdEntity: NotificationEntity? = null
            try {
                val actors = repository.allActors.first()
                val studios = repository.allStudios.first()
                val existingNotifiedSceneIds = repository.allNotifications.first().map { it.sceneId }.toHashSet()

                data class CandidateItem(
                    val scene: StashScene,
                    val sourceType: String,
                    val sourceId: String,
                    val sourceName: String,
                    val sourceImageUrl: String
                )

                val candidates = mutableListOf<CandidateItem>()

                // 1. Collect from saved Actor catalogs
                for ((actorName, scenes) in _savedActorCatalogs.value) {
                    val actorEntity = actors.firstOrNull { it.name.equals(actorName, ignoreCase = true) }
                    for (s in scenes) {
                        candidates.add(
                            CandidateItem(
                                scene = s,
                                sourceType = "ACTOR",
                                sourceId = actorEntity?.stashDbId ?: actorEntity?.id ?: actorName,
                                sourceName = actorName,
                                sourceImageUrl = actorEntity?.imageUrl.orEmpty()
                            )
                        )
                    }
                }

                // 2. Collect from saved Studio catalogs
                for ((studioName, scenes) in _savedStudioCatalogs.value) {
                    val studioEntity = studios.firstOrNull { it.name.equals(studioName, ignoreCase = true) }
                    for (s in scenes) {
                        candidates.add(
                            CandidateItem(
                                scene = s,
                                sourceType = "STUDIO",
                                sourceId = studioEntity?.stashDbId ?: studioEntity?.id ?: studioName,
                                sourceName = studioName,
                                sourceImageUrl = (studioEntity?.logoUrl ?: studioEntity?.imageUrl).orEmpty()
                            )
                        )
                    }
                }

                // 3. Collect from Home StashDB / JAVStash feeds
                val homePool = (_rawHomeStashScenes.value + _rawHomeJavStashScenes.value).distinctBy { it.id }
                val blockMales = settings.value.blockMalePerformers
                for (rawScene in homePool) {
                    val s = StashDbApiService.applyBlockMalePerformersToScene(rawScene, blockMales)
                    val perf = s.femalePerformers.firstOrNull()
                        ?: if (!blockMales) s.allPerformers.firstOrNull() else null
                    if (perf != null && kotlin.random.Random.nextBoolean()) {
                        candidates.add(
                            CandidateItem(
                                scene = s,
                                sourceType = "ACTOR",
                                sourceId = perf.id,
                                sourceName = perf.name,
                                sourceImageUrl = perf.imageUrl.orEmpty()
                            )
                        )
                    } else {
                        val stName = s.studioName?.takeIf { it.isNotBlank() } ?: perf?.name ?: "StashDB"
                        val isStudio = !s.studioName.isNullOrBlank()
                        candidates.add(
                            CandidateItem(
                                scene = s,
                                sourceType = if (isStudio) "STUDIO" else "ACTOR",
                                sourceId = (if (isStudio) s.studioId else perf?.id) ?: s.id,
                                sourceName = stName,
                                sourceImageUrl = (if (isStudio) s.studioLogo else perf?.imageUrl).orEmpty()
                            )
                        )
                    }
                }

                // 4. If no scenes are cached in memory yet, fetch a fresh page from StashDB
                if (candidates.isEmpty()) {
                    val apiKey = settings.value.stashDbApiKey.ifBlank { com.example.data.TestDefaults.STASHDB_KEY }
                    val randomPage = (1..5).random()
                    val fetched = StashDbApiService.queryTrendingScenes(
                        apiKey = apiKey,
                        page = randomPage,
                        perPage = 20,
                        blockMalePerformers = blockMales,
                        isJavStash = false
                    ).getOrNull()?.scenes.orEmpty()

                    for (s in fetched) {
                        val perf = s.femalePerformers.firstOrNull()
                            ?: if (!blockMales) s.allPerformers.firstOrNull() else null
                        val useActor = perf != null && (s.studioName.isNullOrBlank() || kotlin.random.Random.nextBoolean())
                        candidates.add(
                            CandidateItem(
                                scene = s,
                                sourceType = if (useActor) "ACTOR" else "STUDIO",
                                sourceId = (if (useActor) perf?.id else s.studioId) ?: s.id,
                                sourceName = (if (useActor) perf?.name else s.studioName) ?: "StashDB",
                                sourceImageUrl = (if (useActor) perf?.imageUrl else s.studioLogo).orEmpty()
                            )
                        )
                    }
                }

                val eligibleCandidates = if (settings.value.hideStashCompilations) {
                    candidates.filterNot { StashDbApiService.isStashDbCompilationTitleScene(it.scene) }
                } else {
                    candidates
                }
                if (eligibleCandidates.isNotEmpty()) {
                    val unnotifiedPool = eligibleCandidates.filter { it.scene.id !in existingNotifiedSceneIds }
                    val chosen = (if (unnotifiedPool.isNotEmpty()) unnotifiedPool else eligibleCandidates).random()
                    val scene = chosen.scene
                    val matchedActor = if (chosen.sourceType == "ACTOR") {
                        com.example.data.util.ActorPhotoFraming.findMatchingSavedActor(
                            actors = actors,
                            id = chosen.sourceId,
                            name = chosen.sourceName
                        )
                    } else null
                    val matchedStudio = if (chosen.sourceType == "STUDIO") {
                        studios.firstOrNull {
                            it.id == chosen.sourceId ||
                                it.stashDbId == chosen.sourceId ||
                                it.name.equals(chosen.sourceName, ignoreCase = true)
                        }
                    } else null

                    val lookupApiKey = if (scene.isJavStash) {
                        settings.value.javstashApiKey.ifBlank { com.example.data.TestDefaults.JAVSTASH_KEY }
                    } else {
                        settings.value.stashDbApiKey.ifBlank { com.example.data.TestDefaults.STASHDB_KEY }
                    }

                    val resolvedSourceImageUrl = when {
                        chosen.sourceType == "ACTOR" -> {
                            matchedActor?.imageUrl?.takeIf { it.isNotBlank() }
                                ?: chosen.sourceImageUrl.takeIf { it.isNotBlank() }
                                ?: (scene.allPerformers + scene.femalePerformers).firstOrNull {
                                    it.id == chosen.sourceId || it.name.equals(chosen.sourceName, ignoreCase = true)
                                }?.imageUrl?.takeIf { it.isNotBlank() }
                                ?: StashDbApiService.resolvePerformerAvatarFromStashDb(
                                    performerName = chosen.sourceName,
                                    apiKey = lookupApiKey,
                                    isJavStash = scene.isJavStash
                                ).orEmpty()
                        }
                        else -> {
                            matchedStudio?.logoUrl?.takeIf { it.isNotBlank() }
                                ?: matchedStudio?.imageUrl?.takeIf { it.isNotBlank() }
                                ?: chosen.sourceImageUrl.takeIf { it.isNotBlank() }
                                ?: scene.studioLogo?.takeIf { it.isNotBlank() }
                                ?: StashDbApiService.getCachedStudioLogo(chosen.sourceName)
                                ?: StashDbApiService.resolveStudioLogoFromStashDb(
                                    studioName = chosen.sourceName,
                                    apiKey = lookupApiKey,
                                    isJavStash = scene.isJavStash
                                ).orEmpty()
                        }
                    }

                    val notificationId = "TEST_${System.currentTimeMillis()}_${scene.id.trim()}"
                    val entity = NotificationEntity(
                        id = notificationId,
                        sceneId = scene.id.trim(),
                        sceneTitle = scene.title.ifBlank { scene.code ?: "New Scene" },
                        sceneCode = scene.code,
                        sceneCoverUrl = scene.coverUrl.orEmpty(),
                        sceneDate = scene.date,
                        studioId = scene.studioId,
                        studioName = scene.studioName ?: if (chosen.sourceType == "STUDIO") chosen.sourceName else null,
                        studioLogo = scene.studioLogo ?: if (chosen.sourceType == "STUDIO") resolvedSourceImageUrl.ifBlank { null } else null,
                        durationSeconds = scene.durationSeconds,
                        sourceType = chosen.sourceType,
                        sourceId = chosen.sourceId,
                        sourceName = chosen.sourceName,
                        sourceImageUrl = resolvedSourceImageUrl,
                        isJavStash = scene.isJavStash,
                        isRead = false,
                        createdAt = System.currentTimeMillis(),
                        sceneJson = serializeStashSceneForNotification(scene)
                    )
                    repository.insertNotification(entity)
                    runCatching { repository.pruneOldNotifications(NotificationSyncEngine.MAX_STORED_NOTIFICATIONS) }
                    val hidePreview = settings.value.blurCovers || settings.value.betaTestPrivacy
                    val redactLockScreen = settings.value.betaTestPrivacy || settings.value.isPasscodeEnabled
                    com.example.data.util.SceneNotificationHelper.postNewSceneSystemNotification(
                        context = getApplication(),
                        notification = entity,
                        hidePreviewImage = hidePreview,
                        redactLockScreen = redactLockScreen,
                        actorPositionX = matchedActor?.imagePositionX ?: 50f,
                        actorPositionY = matchedActor?.imagePositionY ?: 0f,
                        actorZoom = matchedActor?.imageZoom ?: 1.0f,
                        studioBgColorHex = matchedStudio?.logoBgColor
                    )
                    createdEntity = entity
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
            } finally {
                _isSendingTestNotification.value = false
                withContext(Dispatchers.Main) {
                    onComplete(createdEntity)
                }
            }
        }
    }

    fun loadHomeCatalogIfNeeded(forceRefresh: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            homeCatalogStartupMutex.withLock {
                initialSeedReadySignal.await()
                uiPrefsHydratedSignal.await()
                val currentSettings = repository.settings.first() ?: settings.value
                val deleted = _deletedCatalogIds.value
                val firstInit = hasInitializedHomeCatalog.compareAndSet(false, true)
                val shouldForce = forceRefresh || firstInit

                if (isCatalogActive("STASHDB_TRENDING", currentSettings, deleted) &&
                    (shouldForce || (_rawHomeStashScenes.value.isEmpty() && !_isHomeStashLoading.value))
                ) {
                    refreshHomeStashSection(force = true)
                }
                if (isCatalogActive("JAVSTASH_TRENDING", currentSettings, deleted) &&
                    (shouldForce || (_rawHomeJavStashScenes.value.isEmpty() && !_isHomeJavStashLoading.value))
                ) {
                    refreshHomeJavStashSection(force = true)
                }
                if (isCatalogActive("SEXMEX_LATEST", currentSettings, deleted) &&
                    (shouldForce || (_rawHomeSexMexScenes.value.isEmpty() && !_isHomeSexMexLoading.value))
                ) {
                    refreshHomeSexMexSection(force = true)
                }
                syncSavedCatalogsOnStartup(forceCheckAll = forceRefresh)
            }
        }
    }

    fun refreshHomeStashSection(force: Boolean = true) {
        if (!force && (_isHomeStashLoading.value || _rawHomeStashScenes.value.isNotEmpty())) return
        homeStashJob?.cancel()
        homeStashLoadMoreJob?.cancel()
        _isHomeStashLoadingMore.value = false
        _isHomeStashLoading.value = true
        _homeStashError.value = null
        homeStashCurrentPage = 1

        homeStashJob = viewModelScope.launch(Dispatchers.IO) {
            val currentSettings = settings.value
            val apiKey = currentSettings.stashDbApiKey.ifBlank { com.example.data.TestDefaults.STASHDB_KEY }
            if (apiKey.isBlank()) {
                _rawHomeStashScenes.value = emptyList()
                _homeStashTrendingScenes.value = emptyList()
                _homeStashCanLoadMore.value = false
                _homeStashError.value = "Set your StashDB API Key in Settings → Integrations"
                _isHomeStashLoading.value = false
                return@launch
            }

            val res = StashDbApiService.queryTrendingScenes(
                apiKey = apiKey,
                page = 1,
                perPage = 24,
                blockMalePerformers = currentSettings.blockMalePerformers,
                isJavStash = false
            )
            res.onSuccess { queryResult ->
                homeStashCurrentPage = 1
                homeStashTotalCount = queryResult.count
                val distinct = queryResult.scenes.distinctBy { it.id }
                _rawHomeStashScenes.value = distinct
                _homeStashTrendingScenes.value = applyHomeFeedFiltersAndOrder(distinct, settings.value, isLatestSorted = false)
                _homeStashCanLoadMore.value = distinct.isNotEmpty() && (homeStashCurrentPage * 24 < homeStashTotalCount)
                _homeStashError.value = null
                _isHomeStashLoading.value = false
            }.onFailure { err ->
                _rawHomeStashScenes.value = emptyList()
                _homeStashTrendingScenes.value = emptyList()
                _homeStashCanLoadMore.value = false
                _homeStashError.value = err.message ?: "Failed to load StashDB trending scenes"
                _isHomeStashLoading.value = false
            }
        }
    }

    fun loadMoreHomeStashTrending() {
        if (_isHomeStashLoading.value || _isHomeStashLoadingMore.value || !_homeStashCanLoadMore.value) return
        val apiKey = settings.value.stashDbApiKey.ifBlank { com.example.data.TestDefaults.STASHDB_KEY }
        if (apiKey.isBlank()) return

        _isHomeStashLoadingMore.value = true
        val nextPage = homeStashCurrentPage + 1
        homeStashLoadMoreJob = viewModelScope.launch(Dispatchers.IO) {
            val res = StashDbApiService.queryTrendingScenes(
                apiKey = apiKey,
                page = nextPage,
                perPage = 24,
                blockMalePerformers = settings.value.blockMalePerformers,
                isJavStash = false
            )
            res.onSuccess { queryResult ->
                homeStashCurrentPage = nextPage
                homeStashTotalCount = queryResult.count
                val mergedRaw = (_rawHomeStashScenes.value + queryResult.scenes).distinctBy { it.id }
                _rawHomeStashScenes.value = mergedRaw
                _homeStashTrendingScenes.value = applyHomeFeedFiltersAndOrder(mergedRaw, settings.value, isLatestSorted = false)
                _homeStashCanLoadMore.value = queryResult.scenes.isNotEmpty() && (homeStashCurrentPage * 24 < homeStashTotalCount)
                _isHomeStashLoadingMore.value = false
            }.onFailure {
                _isHomeStashLoadingMore.value = false
            }
        }
    }

    fun refreshHomeJavStashSection(force: Boolean = true) {
        if (!force && (_isHomeJavStashLoading.value || _rawHomeJavStashScenes.value.isNotEmpty())) return
        homeJavStashJob?.cancel()
        homeJavStashLoadMoreJob?.cancel()
        _isHomeJavStashLoadingMore.value = false
        _isHomeJavStashLoading.value = true
        _homeJavStashError.value = null
        homeJavStashCurrentPage = 1

        homeJavStashJob = viewModelScope.launch(Dispatchers.IO) {
            val currentSettings = settings.value
            val apiKey = currentSettings.javstashApiKey.ifBlank { com.example.data.TestDefaults.JAVSTASH_KEY }
            if (apiKey.isBlank()) {
                _rawHomeJavStashScenes.value = emptyList()
                _homeJavStashTrendingScenes.value = emptyList()
                _homeJavStashCanLoadMore.value = false
                _homeJavStashError.value = "Set your JAVStash.org API Key in Settings → Integrations"
                _isHomeJavStashLoading.value = false
                return@launch
            }

            val res = StashDbApiService.queryTrendingScenes(
                apiKey = apiKey,
                page = 1,
                perPage = 24,
                blockMalePerformers = currentSettings.blockMalePerformers,
                isJavStash = true
            )
            res.onSuccess { queryResult ->
                homeJavStashCurrentPage = 1
                homeJavStashTotalCount = queryResult.count
                val distinct = queryResult.scenes.distinctBy { it.id }
                _rawHomeJavStashScenes.value = distinct
                _homeJavStashTrendingScenes.value = applyHomeFeedFiltersAndOrder(distinct, settings.value, isLatestSorted = false)
                _homeJavStashCanLoadMore.value = distinct.isNotEmpty() && (homeJavStashCurrentPage * 24 < homeJavStashTotalCount)
                _homeJavStashError.value = null
                _isHomeJavStashLoading.value = false
            }.onFailure { err ->
                _rawHomeJavStashScenes.value = emptyList()
                _homeJavStashTrendingScenes.value = emptyList()
                _homeJavStashCanLoadMore.value = false
                _homeJavStashError.value = err.message ?: "Failed to load JAVStash.org trending scenes"
                _isHomeJavStashLoading.value = false
            }
        }
    }

    fun loadMoreHomeJavStashTrending() {
        if (_isHomeJavStashLoading.value || _isHomeJavStashLoadingMore.value || !_homeJavStashCanLoadMore.value) return
        val apiKey = settings.value.javstashApiKey.ifBlank { com.example.data.TestDefaults.JAVSTASH_KEY }
        if (apiKey.isBlank()) return

        _isHomeJavStashLoadingMore.value = true
        val nextPage = homeJavStashCurrentPage + 1
        homeJavStashLoadMoreJob = viewModelScope.launch(Dispatchers.IO) {
            val res = StashDbApiService.queryTrendingScenes(
                apiKey = apiKey,
                page = nextPage,
                perPage = 24,
                blockMalePerformers = settings.value.blockMalePerformers,
                isJavStash = true
            )
            res.onSuccess { queryResult ->
                homeJavStashCurrentPage = nextPage
                homeJavStashTotalCount = queryResult.count
                val mergedRaw = (_rawHomeJavStashScenes.value + queryResult.scenes).distinctBy { it.id }
                _rawHomeJavStashScenes.value = mergedRaw
                _homeJavStashTrendingScenes.value = applyHomeFeedFiltersAndOrder(mergedRaw, settings.value, isLatestSorted = false)
                _homeJavStashCanLoadMore.value = queryResult.scenes.isNotEmpty() && (homeJavStashCurrentPage * 24 < homeJavStashTotalCount)
                _isHomeJavStashLoadingMore.value = false
            }.onFailure {
                _isHomeJavStashLoadingMore.value = false
            }
        }
    }

    fun refreshHomeSexMexSection(force: Boolean = true) {
        if (!force && (_isHomeSexMexLoading.value || _rawHomeSexMexScenes.value.isNotEmpty())) return
        homeSexMexJob?.cancel()
        homeSexMexLoadMoreJob?.cancel()
        _isHomeSexMexLoadingMore.value = false
        _isHomeSexMexLoading.value = true
        _homeSexMexError.value = null
        homeSexMexNextPageUrl = null

        homeSexMexJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val pageResult = com.example.network.SexMexScraper.getSexMexScenesWithPagination()
                val distinct = pageResult.scenes.distinctBy { it.id }
                homeSexMexNextPageUrl = pageResult.nextPageUrl
                _rawHomeSexMexScenes.value = distinct
                _homeSexMexLatestScenes.value = applyHomeFeedFiltersAndOrder(distinct, settings.value, isLatestSorted = false)
                _homeSexMexCanLoadMore.value = distinct.isNotEmpty() && !pageResult.nextPageUrl.isNullOrBlank()
                _homeSexMexError.value = if (distinct.isEmpty()) "No SexMex scenes found" else null
                _isHomeSexMexLoading.value = false

                // Resolve performer avatars exclusively from StashDB in background
                if (distinct.isNotEmpty()) {
                    val apiKey = settings.value.stashDbApiKey.ifBlank { com.example.data.TestDefaults.STASHDB_KEY }
                    val enriched = StashDbApiService.enrichScenesPerformersFromStashDb(distinct, apiKey)
                    if (enriched != distinct) {
                        _rawHomeSexMexScenes.value = enriched
                        _homeSexMexLatestScenes.value = applyHomeFeedFiltersAndOrder(enriched, settings.value, isLatestSorted = false)
                    }
                    runCatching {
                        NotificationSyncEngine.syncBuiltInSexMexCatalogue(
                            context = getApplication(),
                            fetchedScenesOverride = enriched
                        )
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _rawHomeSexMexScenes.value = emptyList()
                _homeSexMexLatestScenes.value = emptyList()
                _homeSexMexCanLoadMore.value = false
                _homeSexMexError.value = e.message ?: "Failed to load SexMex latest scenes"
                _isHomeSexMexLoading.value = false
            }
        }
    }

    fun loadMoreHomeSexMexLatest() {
        val nextUrl = homeSexMexNextPageUrl
        if (_isHomeSexMexLoading.value || _isHomeSexMexLoadingMore.value || !_homeSexMexCanLoadMore.value || nextUrl.isNullOrBlank()) return

        _isHomeSexMexLoadingMore.value = true
        homeSexMexLoadMoreJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val pageResult = com.example.network.SexMexScraper.scrapeSexMexPageWithPagination(nextUrl)
                homeSexMexNextPageUrl = pageResult.nextPageUrl
                val mergedRaw = (_rawHomeSexMexScenes.value + pageResult.scenes).distinctBy { it.id }
                _rawHomeSexMexScenes.value = mergedRaw
                _homeSexMexLatestScenes.value = applyHomeFeedFiltersAndOrder(mergedRaw, settings.value, isLatestSorted = false)
                _homeSexMexCanLoadMore.value = pageResult.scenes.isNotEmpty() && !pageResult.nextPageUrl.isNullOrBlank()
                _isHomeSexMexLoadingMore.value = false

                if (pageResult.scenes.isNotEmpty()) {
                    val apiKey = settings.value.stashDbApiKey.ifBlank { com.example.data.TestDefaults.STASHDB_KEY }
                    val enrichedNew = StashDbApiService.enrichScenesPerformersFromStashDb(pageResult.scenes, apiKey)
                    if (enrichedNew != pageResult.scenes) {
                        val enrichedById = enrichedNew.associateBy { it.id }
                        val updatedAll = _rawHomeSexMexScenes.value.map { enrichedById[it.id] ?: it }
                        _rawHomeSexMexScenes.value = updatedAll
                        _homeSexMexLatestScenes.value = applyHomeFeedFiltersAndOrder(updatedAll, settings.value, isLatestSorted = false)
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _isHomeSexMexLoadingMore.value = false
            }
        }
    }

    fun setSexMexSearchExpanded(expanded: Boolean) {
        _isSexMexSearchExpanded.value = expanded
        if (!expanded) {
            clearSexMexSearch(collapseBar = false)
        }
    }

    fun updateSexMexSearchQuery(query: String) {
        _sexMexSearchQuery.value = query
        sexMexSearchDebounceJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            sexMexSearchJob?.cancel()
            sexMexSearchLoadMoreJob?.cancel()
            _sexMexSearchExecutedQuery.value = ""
            _sexMexSearchActors.value = emptyList()
            _rawSexMexSearchScenes.value = emptyList()
            _sexMexSearchScenes.value = emptyList()
            _sexMexSearchCanLoadMore.value = false
            _isSexMexSearching.value = false
            _isSexMexSearchLoadingMore.value = false
            _sexMexSearchError.value = null
            sexMexSearchNextPageUrl = null
            return
        }
        sexMexSearchDebounceJob = viewModelScope.launch {
            delay(380L)
            searchSexMexCatalog(trimmed, forceRefresh = false)
        }
    }

    fun searchSexMexCatalog(query: String = _sexMexSearchQuery.value, forceRefresh: Boolean = false) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return
        if (!forceRefresh &&
            _sexMexSearchExecutedQuery.value.equals(trimmed, ignoreCase = true) &&
            (_isSexMexSearching.value || _sexMexSearchActors.value.isNotEmpty() || _sexMexSearchScenes.value.isNotEmpty())
        ) {
            return
        }

        sexMexSearchDebounceJob?.cancel()
        sexMexSearchJob?.cancel()
        sexMexSearchLoadMoreJob?.cancel()
        _isSexMexSearchLoadingMore.value = false
        _isSexMexSearching.value = true
        _sexMexSearchError.value = null
        _sexMexSearchExecutedQuery.value = trimmed
        sexMexSearchNextPageUrl = null

        resetScrollPosition("sexmex_search_grid")
        resetScrollPosition("sexmex_search_actors_row")

        sexMexSearchJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val result = com.example.network.SexMexScraper.searchSexMexActorsAndScenes(trimmed)
                if (!_sexMexSearchExecutedQuery.value.equals(trimmed, ignoreCase = true)) return@launch

                val distinctScenes = result.scenes.distinctBy { it.id }

                // Merge matching performers already discovered in loaded SexMex scenes if missing
                val localMatchedActors = _rawHomeSexMexScenes.value
                    .flatMap { it.femalePerformers }
                    .filter { perf ->
                        perf.name.contains(trimmed, ignoreCase = true)
                    }
                    .distinctBy { com.example.network.SexMexScraper.normalizePerformerName(it.name).lowercase() }

                val mergedActorsMap = LinkedHashMap<String, StashPerformer>()
                result.actors.forEach { actor ->
                    val key = com.example.network.SexMexScraper.normalizePerformerName(actor.name)
                        .ifBlank { actor.name.trim() }
                        .lowercase()
                    if (key.isNotEmpty() && !mergedActorsMap.containsKey(key)) {
                        mergedActorsMap[key] = actor
                    }
                }
                localMatchedActors.forEach { actor ->
                    val key = com.example.network.SexMexScraper.normalizePerformerName(actor.name)
                        .ifBlank { actor.name.trim() }
                        .lowercase()
                    if (key.isNotEmpty() && !mergedActorsMap.containsKey(key)) {
                        mergedActorsMap[key] = actor
                    }
                }
                val mergedActors = mergedActorsMap.values.toList()

                sexMexSearchNextPageUrl = result.nextPageUrl
                _sexMexSearchActors.value = mergedActors
                _rawSexMexSearchScenes.value = distinctScenes
                _sexMexSearchScenes.value = applyHomeFeedFiltersAndOrder(distinctScenes, settings.value, isLatestSorted = false)
                _sexMexSearchCanLoadMore.value = distinctScenes.isNotEmpty() && !result.nextPageUrl.isNullOrBlank()
                _sexMexSearchError.value = null
                _isSexMexSearching.value = false

                // Background StashDB avatar enrichment for both actors strip and scene cards
                val apiKey = settings.value.stashDbApiKey.ifBlank { com.example.data.TestDefaults.STASHDB_KEY }
                coroutineScope {
                    val actorsEnrichJob = async {
                        if (mergedActors.isEmpty()) return@async emptyList<StashPerformer>()
                        mergedActors.map { actor ->
                            async {
                                if (!actor.imageUrl.isNullOrBlank() && actor.imageUrl.contains("stashdb.org", ignoreCase = true)) {
                                    actor
                                } else {
                                    val resolved = runCatching {
                                        StashDbApiService.resolvePerformerAvatarFromStashDb(actor.name, apiKey)
                                    }.getOrNull()
                                    if (!resolved.isNullOrBlank()) actor.copy(imageUrl = resolved) else actor
                                }
                            }
                        }.map { it.await() }
                    }
                    val scenesEnrichJob = async {
                        if (distinctScenes.isEmpty()) return@async emptyList<StashScene>()
                        runCatching {
                            StashDbApiService.enrichScenesPerformersFromStashDb(distinctScenes, apiKey)
                        }.getOrDefault(distinctScenes)
                    }

                    val enrichedActors = actorsEnrichJob.await()
                    val enrichedScenes = scenesEnrichJob.await()
                    if (!_sexMexSearchExecutedQuery.value.equals(trimmed, ignoreCase = true)) return@coroutineScope

                    if (enrichedActors.isNotEmpty()) {
                        _sexMexSearchActors.value = enrichedActors
                    }
                    if (enrichedScenes.isNotEmpty()) {
                        val enrichedById = enrichedScenes.associateBy { it.id }
                        val updatedAll = _rawSexMexSearchScenes.value.map { enrichedById[it.id] ?: it }
                        _rawSexMexSearchScenes.value = updatedAll
                        _sexMexSearchScenes.value = applyHomeFeedFiltersAndOrder(updatedAll, settings.value, isLatestSorted = false)
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (!_sexMexSearchExecutedQuery.value.equals(trimmed, ignoreCase = true)) return@launch
                _sexMexSearchActors.value = emptyList()
                _rawSexMexSearchScenes.value = emptyList()
                _sexMexSearchScenes.value = emptyList()
                _sexMexSearchCanLoadMore.value = false
                _sexMexSearchError.value = e.message ?: "Failed to search SexMex catalog"
                _isSexMexSearching.value = false
            }
        }
    }

    fun loadMoreSexMexSearchScenes() {
        val nextUrl = sexMexSearchNextPageUrl
        val activeQuery = _sexMexSearchExecutedQuery.value
        if (activeQuery.length < 2 ||
            _isSexMexSearching.value ||
            _isSexMexSearchLoadingMore.value ||
            !_sexMexSearchCanLoadMore.value ||
            nextUrl.isNullOrBlank()
        ) {
            return
        }

        _isSexMexSearchLoadingMore.value = true
        sexMexSearchLoadMoreJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val pageResult = com.example.network.SexMexScraper.scrapeSexMexPageWithPagination(nextUrl)
                if (!_sexMexSearchExecutedQuery.value.equals(activeQuery, ignoreCase = true)) return@launch

                sexMexSearchNextPageUrl = pageResult.nextPageUrl
                val mergedRaw = (_rawSexMexSearchScenes.value + pageResult.scenes).distinctBy { it.id }
                _rawSexMexSearchScenes.value = mergedRaw
                _sexMexSearchScenes.value = applyHomeFeedFiltersAndOrder(mergedRaw, settings.value, isLatestSorted = false)
                _sexMexSearchCanLoadMore.value = pageResult.scenes.isNotEmpty() && !pageResult.nextPageUrl.isNullOrBlank()
                _isSexMexSearchLoadingMore.value = false

                if (pageResult.scenes.isNotEmpty()) {
                    val apiKey = settings.value.stashDbApiKey.ifBlank { com.example.data.TestDefaults.STASHDB_KEY }
                    val enrichedNew = StashDbApiService.enrichScenesPerformersFromStashDb(pageResult.scenes, apiKey)
                    if (!_sexMexSearchExecutedQuery.value.equals(activeQuery, ignoreCase = true)) return@launch
                    val enrichedById = enrichedNew.associateBy { it.id }
                    val updatedAll = _rawSexMexSearchScenes.value.map { enrichedById[it.id] ?: it }
                    _rawSexMexSearchScenes.value = updatedAll
                    _sexMexSearchScenes.value = applyHomeFeedFiltersAndOrder(updatedAll, settings.value, isLatestSorted = false)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _isSexMexSearchLoadingMore.value = false
            }
        }
    }

    fun clearSexMexSearch(collapseBar: Boolean = true) {
        sexMexSearchDebounceJob?.cancel()
        sexMexSearchJob?.cancel()
        sexMexSearchLoadMoreJob?.cancel()
        _sexMexSearchQuery.value = ""
        if (collapseBar) {
            _isSexMexSearchExpanded.value = false
        }
        _sexMexSearchExecutedQuery.value = ""
        _sexMexSearchActors.value = emptyList()
        _rawSexMexSearchScenes.value = emptyList()
        _sexMexSearchScenes.value = emptyList()
        _isSexMexSearching.value = false
        _isSexMexSearchLoadingMore.value = false
        _sexMexSearchCanLoadMore.value = false
        _sexMexSearchError.value = null
        sexMexSearchNextPageUrl = null
        resetScrollPosition("sexmex_search_grid")
        resetScrollPosition("sexmex_search_actors_row")
    }

    private val _savingHomeSceneIds = MutableStateFlow<Set<String>>(emptySet())
    val savingHomeSceneIds: StateFlow<Set<String>> = _savingHomeSceneIds.asStateFlow()

    private fun markHomeSceneSaving(sceneId: String, saving: Boolean) {
        if (sceneId.isBlank()) return
        _savingHomeSceneIds.update { if (saving) it + sceneId else it - sceneId }
    }

    fun playHomeCatalogScene(scene: StashScene, cardId: String? = null) {
        recordWatchedScene(scene)
        val phItem = _homePornhubItemsMap[scene.id]
        if (phItem != null) {
            playVideo(
                rawUrl = phItem.videoUrl,
                title = phItem.title,
                cardId = cardId,
                startInLandscape = cardId == null
            )
            return
        }
        if (scene.id.startsWith("ph_", ignoreCase = true) ||
            scene.studioId.equals("pornhub", ignoreCase = true) ||
            scene.studioName.equals("PornHub", ignoreCase = true)
        ) {
            val phDirectUrl = scene.sceneUrls.firstOrNull {
                it.url.contains("pornhub.com/view_video", ignoreCase = true) ||
                    it.url.contains("pornhub.com/embed", ignoreCase = true)
            }?.url
                ?: scene.studioUrl?.takeIf {
                    it.contains("pornhub.com/view_video", ignoreCase = true) ||
                        it.contains("pornhub.com/embed", ignoreCase = true)
                }
                ?: com.example.data.util.SceneSavePolicy.extractPornhubViewKey(scene.id)?.let {
                    "https://www.pornhub.com/view_video.php?viewkey=$it"
                }
                ?: scene.sceneUrls.firstOrNull { it.url.contains("pornhub.com", ignoreCase = true) }?.url
            if (!phDirectUrl.isNullOrBlank()) {
                playVideo(
                    rawUrl = phDirectUrl,
                    title = scene.title,
                    cardId = cardId,
                    startInLandscape = cardId == null
                )
                return
            }
        }
        val xhItem = _homeXhamsterItemsMap[scene.id]
        if (xhItem != null) {
            playVideo(
                rawUrl = xhItem.videoUrl,
                title = xhItem.title,
                cardId = cardId,
                startInLandscape = cardId == null
            )
            return
        }
        if (scene.id.startsWith("xh_", ignoreCase = true) ||
            scene.studioId.equals("xhamster", ignoreCase = true) ||
            scene.studioName.equals("xHamster", ignoreCase = true)
        ) {
            val xhDirectUrl = scene.sceneUrls.firstOrNull {
                XhamsterScraper.isXhamsterUrl(it.url) && it.url.contains("/videos/", ignoreCase = true)
            }?.url
                ?: scene.sceneUrls.firstOrNull { XhamsterScraper.isXhamsterUrl(it.url) }?.url
                ?: scene.studioUrl?.takeIf {
                    XhamsterScraper.isXhamsterUrl(it) && it.contains("/videos/", ignoreCase = true)
                }
            if (!xhDirectUrl.isNullOrBlank()) {
                playVideo(
                    rawUrl = xhDirectUrl,
                    title = scene.title,
                    cardId = cardId,
                    startInLandscape = cardId == null
                )
                return
            }
        }

        // 1. First check if the scene has embedded or saved stream links (from Scene Details + Bottom Sheet or Add Scene)
        val embeddedStreams = getEmbeddedStreamsForScene(scene)
        val existingLink = findSavedLinkForScene(scene)
        val hdEmbeddedTarget = embeddedStreams.urlHD.takeIf { it.isNotBlank() }
            ?: embeddedStreams.magnetHD.takeIf { it.isNotBlank() }
            ?: existingLink?.torrentUrlHD?.takeIf { it.isNotBlank() }
        val fourKEmbeddedTarget = embeddedStreams.url4K.takeIf { it.isNotBlank() }
            ?: embeddedStreams.magnet4K.takeIf { it.isNotBlank() }
            ?: existingLink?.torrentUrl4K?.takeIf { it.isNotBlank() }
        val vrEmbeddedTarget = embeddedStreams.urlVR.takeIf { it.isNotBlank() }
            ?: embeddedStreams.magnetVR.takeIf { it.isNotBlank() }
            ?: existingLink?.urlVR?.takeIf { it.isNotBlank() }
            ?: existingLink?.magnetVR?.takeIf { it.isNotBlank() }
            ?: existingLink?.torrentUrlVR?.takeIf { it.isNotBlank() }
        val directOrEmbeddedTarget = hdEmbeddedTarget ?: fourKEmbeddedTarget ?: vrEmbeddedTarget

        val sceneJavCode = scene.code?.trim()?.takeIf { it.isNotEmpty() }
            ?: StashDbApiService.extractJavCode(scene.code, scene.title)
            ?: com.example.network.SubtitleCatScraper.extractFirstJavCode(scene.code, scene.title)

        if (!directOrEmbeddedTarget.isNullOrBlank()) {
            val linkWithStreams = (existingLink ?: LinkEntity(
                id = scene.id,
                stashDbId = scene.id,
                title = scene.title,
                coverImage = scene.coverUrl.orEmpty()
            )).copy(
                urlHD = embeddedStreams.urlHD.ifBlank { existingLink?.urlHD },
                url4K = embeddedStreams.url4K.ifBlank { existingLink?.url4K },
                urlVR = embeddedStreams.urlVR.ifBlank { existingLink?.urlVR },
                magnet = embeddedStreams.magnetHD.ifBlank { existingLink?.magnet },
                magnet4K = embeddedStreams.magnet4K.ifBlank { existingLink?.magnet4K },
                magnetVR = embeddedStreams.magnetVR.ifBlank { existingLink?.magnetVR }
            )
            playVideo(
                rawUrl = directOrEmbeddedTarget,
                title = scene.title,
                cardId = cardId,
                startInLandscape = cardId == null,
                scene = linkWithStreams,
                javCodeHint = sceneJavCode
            )
            return
        }

        // 2. Otherwise, for StashDB / JAVStash / SexMex catalog scenes, resolve torrent magnet in background and play
        resolveVideoJob?.cancel()
        resolveVideoJob = null
        kanimeStreamJob?.cancel()
        kanimeStreamJob = null
        _videoResolutionError.value = null
        _resolvingCardId.value = cardId
        _resolvingVideoStatus.value = "Searching torrent for ${scene.title}..."

        resolveVideoJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val performersSource = if (scene.femalePerformers.isNotEmpty()) {
                    scene.femalePerformers
                } else {
                    scene.allPerformers
                }
                val actorEntities = performersSource.mapNotNull { perf ->
                    val pName = perf.name.trim()
                    if (pName.isBlank()) null
                    else ActorEntity(id = perf.id, name = pName, imageUrl = perf.imageUrl.orEmpty())
                }
                val studioEntities = if (!scene.studioName.isNullOrBlank()) {
                    listOf(StudioEntity(id = scene.studioId ?: "studio", name = scene.studioName))
                } else emptyList()
                val parsedDate = StashDbApiService.parseDateToMillis(scene.date)
                val effectiveCode = scene.code?.trim()?.takeIf { it.isNotEmpty() }
                    ?: StashDbApiService.extractJavCode(null, scene.title)
                val searchTitle = if (!effectiveCode.isNullOrBlank() && !scene.title.contains(effectiveCode, ignoreCase = true)) {
                    "$effectiveCode ${scene.title}".trim()
                } else {
                    scene.title
                }

                val torrentResult = fetchMagnetInternal(
                    title = searchTitle,
                    selectedActors = actorEntities,
                    selectedStudios = studioEntities,
                    assignedDate = parsedDate,
                    urlHD = scene.coverUrl.orEmpty(),
                    url4K = ""
                )

                val hdTarget = torrentResult?.magnet1080p?.takeIf { it.isNotBlank() }
                    ?: torrentResult?.url1080p?.takeIf { it.isNotBlank() }
                val fourKTarget = torrentResult?.magnet2160p?.takeIf { it.isNotBlank() }
                    ?: torrentResult?.url2160p?.takeIf { it.isNotBlank() }

                // Prioritize 1080p automatically as default playback stream, while keeping 4K (2160p) captured in sceneLink
                val streamTarget = hdTarget ?: fourKTarget

                val sceneLinkWithBothQualities = LinkEntity(
                    id = scene.id,
                    stashDbId = scene.id,
                    title = scene.title,
                    coverImage = scene.coverUrl.orEmpty(),
                    magnet = torrentResult?.magnet1080p,
                    magnet4K = torrentResult?.magnet2160p,
                    torrentUrlHD = torrentResult?.url1080p,
                    torrentUrl4K = torrentResult?.url2160p,
                    torrentSiteName = torrentResult?.sourceSite
                )

                withContext(Dispatchers.Main) {
                    if (!streamTarget.isNullOrBlank()) {
                        playVideo(
                            rawUrl = streamTarget,
                            title = scene.title,
                            cardId = cardId,
                            startInLandscape = cardId == null,
                            scene = sceneLinkWithBothQualities,
                            javCodeHint = effectiveCode ?: sceneJavCode
                        )
                    } else {
                        _resolvingVideoStatus.value = null
                        _videoResolutionError.value = if (com.example.data.util.SceneReleasePolicy.isUpcomingScene(scene)) {
                            val releaseLabel = com.example.data.util.SceneReleasePolicy.formatReleaseDateLabel(scene.date)
                            if (releaseLabel.isNotBlank()) {
                                "No streamable torrent found yet — \"${scene.title}\" is scheduled for release on $releaseLabel."
                            } else {
                                "No streamable torrent found yet — \"${scene.title}\" has not been released yet."
                            }
                        } else {
                            "No streamable torrent magnet found for \"${scene.title}\"."
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                withContext(Dispatchers.Main) {
                    _resolvingVideoStatus.value = null
                    _videoResolutionError.value = e.message ?: "Failed to resolve stream for scene."
                }
            }
        }
    }

    private fun parseStashPerformersJsonArray(perfsArr: JSONArray?, defaultIsJav: Boolean): List<StashPerformer> {
        if (perfsArr == null) return emptyList()
        val list = mutableListOf<StashPerformer>()
        for (j in 0 until perfsArr.length()) {
            val pObj = perfsArr.optJSONObject(j) ?: continue
            val pName = pObj.optString("name").trim()
            if (pName.isNotEmpty()) {
                val rawGender = if (pObj.isNull("gender")) "" else pObj.optString("gender", "").trim()
                val normalizedGender = rawGender.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
                list.add(
                    StashPerformer(
                        id = pObj.optString("id"),
                        name = pName,
                        gender = normalizedGender,
                        imageUrl = pObj.optString("imageUrl").takeIf { it.isNotBlank() },
                        isJavStash = pObj.optBoolean("isJavStash", defaultIsJav)
                    )
                )
            }
        }
        return list
    }

    private fun stashPerformersToJsonArray(list: List<StashPerformer>): JSONArray {
        val jArr = JSONArray()
        for (p in list) {
            jArr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("gender", p.gender ?: "")
                    put("imageUrl", p.imageUrl ?: "")
                    put("isJavStash", p.isJavStash)
                }
            )
        }
        return jArr
    }

    private fun jsonToStashScene(obj: JSONObject, normalizeJavMetadata: Boolean): StashScene? {
        val id = obj.optString("id").trim()
        val title = obj.optString("title").trim()
        if (id.isEmpty() || title.isEmpty()) return null
        val isJavScene = obj.optBoolean("isJavStash", false)
        val femalePerfs = parseStashPerformersJsonArray(obj.optJSONArray("femalePerformers"), isJavScene)
        val allPerfsParsed = parseStashPerformersJsonArray(obj.optJSONArray("allPerformers"), isJavScene)
        val masterPerfs = allPerfsParsed.ifEmpty { femalePerfs }

        val parsedSceneUrls = mutableListOf<com.example.network.StashSceneLink>()
        val sceneUrlsArr = obj.optJSONArray("sceneUrls")
        if (sceneUrlsArr != null) {
            for (uIdx in 0 until sceneUrlsArr.length()) {
                val uObj = sceneUrlsArr.optJSONObject(uIdx) ?: continue
                val uUrl = uObj.optString("url").trim()
                if (uUrl.isNotEmpty()) {
                    parsedSceneUrls.add(
                        com.example.network.StashSceneLink(
                            url = uUrl,
                            type = uObj.optString("type").trim().ifEmpty { "Video" }
                        )
                    )
                }
            }
        } else {
            val legacyVideoUrl = obj.optString("videoUrl").trim()
            if (legacyVideoUrl.isNotEmpty()) {
                parsedSceneUrls.add(com.example.network.StashSceneLink(url = legacyVideoUrl, type = "Video"))
            }
        }

        val parsedTagNames = mutableListOf<String>()
        val tagsArr = obj.optJSONArray("tagNames")
        if (tagsArr != null) {
            for (tIdx in 0 until tagsArr.length()) {
                val tagVal = tagsArr.optString(tIdx).trim()
                if (tagVal.isNotEmpty()) parsedTagNames.add(tagVal)
            }
        }

        val prelim = StashScene(
            id = id,
            title = title,
            rawTitle = obj.optString("rawTitle").takeIf { it.isNotBlank() },
            code = obj.optString("code").takeIf { it.isNotBlank() },
            details = if (obj.isNull("details")) null else obj.optString("details").trim().takeIf {
                it.isNotEmpty() && !it.equals("null", ignoreCase = true)
            },
            date = obj.optString("date").takeIf { it.isNotBlank() },
            studioId = obj.optString("studioId").takeIf { it.isNotBlank() },
            studioName = obj.optString("studioName").takeIf { it.isNotBlank() },
            studioLogo = obj.optString("studioLogo").takeIf { it.isNotBlank() },
            parentStudioId = obj.optString("parentStudioId").takeIf { it.isNotBlank() },
            parentStudioName = obj.optString("parentStudioName").takeIf { it.isNotBlank() },
            coverUrl = obj.optString("coverUrl").takeIf { it.isNotBlank() },
            fallbackCoverUrl = obj.optString("fallbackCoverUrl").takeIf { it.isNotBlank() },
            femalePerformers = femalePerfs,
            allPerformers = masterPerfs,
            durationSeconds = obj.optInt("durationSeconds", -1).takeIf { it > 0 },
            director = obj.optString("director").takeIf { it.isNotBlank() },
            studioUrl = obj.optString("studioUrl").takeIf { it.isNotBlank() },
            sceneUrls = parsedSceneUrls,
            tagNames = parsedTagNames,
            isJavStash = isJavScene
        )

        val isNonJav = StashDbApiService.isExplicitlyNonJavSource(prelim)
        val rawScene = if (isNonJav) {
            prelim.copy(
                isJavStash = false,
                femalePerformers = prelim.femalePerformers.map { if (it.isJavStash) it.copy(isJavStash = false) else it },
                allPerformers = prelim.allPerformers.map { if (it.isJavStash) it.copy(isJavStash = false) else it }
            )
        } else if (normalizeJavMetadata) {
            val strictJavCode = StashDbApiService.extractStrictJavCode(prelim)
            val resolvedIsJav = prelim.isJavStash ||
                strictJavCode != null ||
                StashDbApiService.hasExplicitJavSignal(prelim)
            if (resolvedIsJav) {
                prelim.copy(
                    code = prelim.code ?: strictJavCode,
                    isJavStash = true
                )
            } else if (prelim.femalePerformers.any { it.isJavStash } || prelim.allPerformers.any { it.isJavStash }) {
                prelim.copy(
                    isJavStash = false,
                    femalePerformers = prelim.femalePerformers.map { if (it.isJavStash) it.copy(isJavStash = false) else it },
                    allPerformers = prelim.allPerformers.map { if (it.isJavStash) it.copy(isJavStash = false) else it }
                )
            } else {
                prelim
            }
        } else {
            prelim
        }
        return StashDbApiService.applyBlockMalePerformersToScene(rawScene, settings.value.blockMalePerformers)
    }

    private fun stashSceneToJson(scene: StashScene): JSONObject = JSONObject().apply {
        put("id", scene.id)
        put("title", scene.title)
        put("rawTitle", scene.rawTitle ?: "")
        put("code", scene.code ?: "")
        put("details", scene.details ?: "")
        put("date", scene.date ?: "")
        put("studioId", scene.studioId ?: "")
        put("studioName", scene.studioName ?: "")
        put("studioLogo", scene.studioLogo ?: "")
        put("parentStudioId", scene.parentStudioId ?: "")
        put("parentStudioName", scene.parentStudioName ?: "")
        put("coverUrl", scene.coverUrl ?: "")
        put("fallbackCoverUrl", scene.fallbackCoverUrl ?: "")
        put("durationSeconds", scene.durationSeconds ?: -1)
        put("director", scene.director ?: "")
        put("studioUrl", scene.studioUrl ?: "")
        put("isJavStash", scene.isJavStash)
        val urlsArr = JSONArray()
        for (linkItem in scene.sceneUrls) {
            if (linkItem.url.isNotBlank()) {
                urlsArr.put(
                    JSONObject().apply {
                        put("url", linkItem.url)
                        put("type", linkItem.type)
                    }
                )
            }
        }
        put("sceneUrls", urlsArr)
        val tagsArr = JSONArray()
        for (tag in scene.tagNames) {
            if (tag.isNotBlank()) tagsArr.put(tag)
        }
        put("tagNames", tagsArr)
        put("femalePerformers", stashPerformersToJsonArray(scene.femalePerformers))
        val masterAll = scene.allPerformers.ifEmpty { scene.femalePerformers }
        put("allPerformers", stashPerformersToJsonArray(masterAll))
    }

    private inline fun updateSavedCatalogScenesLocked(
        transform: (List<StashScene>) -> List<StashScene>
    ): List<StashScene> = synchronized(savedCatalogStateLock) {
        val updated = transform(_savedCatalogScenes.value)
        _savedCatalogScenes.value = updated
        updated
    }

    private suspend fun awaitAndPersistLatestSavedCatalogScenes() {
        savedCatalogHydratedSignal.await()
        synchronized(savedCatalogDiskLock) {
            val latest = synchronized(savedCatalogStateLock) { _savedCatalogScenes.value }
            persistSavedCatalogScenesSync(latest)
        }
    }

    private fun loadSavedCatalogScenes() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Wait for initial sample seeding so we reliably know what is sample vs user data
                initialSeedReadySignal.await()
                val sampleSceneIds = com.example.data.util.SampleTestDataset.sampleSceneIds

                val prefs = getApplication<Application>().getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
                val rawJson = prefs.getString("saved_catalog_scenes_v1", null)
                val loaded = mutableListOf<StashScene>()
                if (!rawJson.isNullOrBlank()) {
                    val arr = JSONArray(rawJson)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        jsonToStashScene(obj, normalizeJavMetadata = true)?.let { scene ->
                            if (scene.id !in sampleSceneIds) {
                                loaded.add(scene)
                            }
                        }
                    }
                }

                // Also migrate & synchronize real user saved links (never copy untouched SampleTestDataset demo scenes into savedCatalogScenes!)
                val existingLinks = repository.allLinks.first()
                val existingActors = repository.allActors.first().associateBy { it.id }
                val existingStudios = repository.allStudios.first().associateBy { it.id }
                val loadedById = loaded.associateBy { it.id.lowercase() }.toMutableMap()
                val orderedResult = loaded.toMutableList()

                val linksToHealAspectRatio = mutableListOf<LinkEntity>()
                for (link in existingLinks.sortedByDescending { it.createdAt }) {
                    if (link.id in sampleSceneIds) continue
                    val sId = link.stashDbId?.trim()?.takeIf { it.isNotEmpty() } ?: link.id.trim()
                    if (sId.isEmpty() || sId in sampleSceneIds) continue
                    val key = sId.lowercase()
                    val converted = linkToSavedStashScene(link, existingActors, existingStudios)
                    val existingScene = loadedById[key]
                    if (existingScene == null) {
                        orderedResult.add(converted)
                        loadedById[key] = converted
                        if (link.aspectRatio.equals("JAV", ignoreCase = true) && StashDbApiService.isExplicitlyNonJavSource(converted)) {
                            linksToHealAspectRatio.add(link.copy(aspectRatio = "16:9"))
                        }
                    } else if (link.stashDbId.isNullOrBlank()) {
                        // Keep manual Add Scene items synchronized with their latest edited LinkEntity fields
                        val idx = orderedResult.indexOfFirst { it.id.equals(sId, ignoreCase = true) }
                        if (idx >= 0) {
                            val mergedManual = converted.copy(
                                rawTitle = existingScene.rawTitle,
                                code = converted.code ?: existingScene.code,
                                details = existingScene.details,
                                durationSeconds = existingScene.durationSeconds,
                                director = existingScene.director,
                                studioUrl = existingScene.studioUrl,
                                sceneUrls = converted.sceneUrls.ifEmpty { existingScene.sceneUrls },
                                tagNames = existingScene.tagNames
                            )
                            orderedResult[idx] = mergedManual
                            loadedById[key] = mergedManual
                        }
                    } else {
                        // Enrich existing catalog scene while healing misclassified non-JAV StashDB scenes
                        val idx = orderedResult.indexOfFirst { it.id.equals(sId, ignoreCase = true) }
                        if (idx >= 0) {
                            val mergedBase = existingScene.copy(
                                date = existingScene.date ?: converted.date,
                                sceneUrls = existingScene.sceneUrls.ifEmpty { converted.sceneUrls }
                            )
                            val isNonJavMerged = StashDbApiService.isExplicitlyNonJavSource(mergedBase)
                            val enriched = if (isNonJavMerged) {
                                mergedBase.copy(
                                    isJavStash = false,
                                    femalePerformers = mergedBase.femalePerformers.map { if (it.isJavStash) it.copy(isJavStash = false) else it },
                                    allPerformers = mergedBase.allPerformers.map { if (it.isJavStash) it.copy(isJavStash = false) else it }
                                )
                            } else {
                                mergedBase.copy(
                                    isJavStash = existingScene.isJavStash || converted.isJavStash,
                                    code = existingScene.code ?: converted.code
                                )
                            }
                            if (isNonJavMerged && link.aspectRatio.equals("JAV", ignoreCase = true)) {
                                linksToHealAspectRatio.add(link.copy(aspectRatio = "16:9"))
                            }
                            orderedResult[idx] = enriched
                            loadedById[key] = enriched
                        }
                    }
                }
                if (linksToHealAspectRatio.isNotEmpty()) {
                    linksToHealAspectRatio.forEach { healed -> repository.insertLink(healed) }
                }

                val blockMales = settings.value.blockMalePerformers
                val finalSaved = synchronized(savedCatalogStateLock) {
                    val preHydrationInMemory = _savedCatalogScenes.value
                    val filteredDisk = orderedResult.filterNot {
                        it.id.trim().lowercase() in preHydrationDeletedSavedSceneKeys
                    }
                    preHydrationDeletedSavedSceneKeys.clear()
                    val merged = (preHydrationInMemory + filteredDisk)
                        .distinctBy { it.id.trim().lowercase() }
                        .map { StashDbApiService.applyBlockMalePerformersToScene(it, blockMales) }
                    _savedCatalogScenes.value = merged
                    merged
                }
                persistSavedCatalogScenesSync(finalSaved)
            } catch (_: Exception) {
            } finally {
                savedCatalogHydratedSignal.complete(Unit)
            }
        }
    }

    private fun persistSavedCatalogScenesSync(scenes: List<StashScene>) {
        synchronized(savedCatalogDiskLock) {
            try {
                val arr = JSONArray()
                for (scene in scenes) {
                    arr.put(stashSceneToJson(scene))
                }
                val prefs = getApplication<Application>().getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
                prefs.edit().putString("saved_catalog_scenes_v1", arr.toString()).commit()
            } catch (_: Exception) {
            }
        }
    }

    private val sexMexCoverRefreshCooldowns = synchronizedLruMap<String, Long>(256)
    private val sexMexCoverRefreshSemaphore = kotlinx.coroutines.sync.Semaphore(2)
    private val savedHydrationInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun propagateRefreshedSceneCoverToHome(
        target: StashScene,
        freshCover: String,
        fallbackCover: String? = null
    ) {
        fun List<StashScene>.patchSceneCovers(): Pair<List<StashScene>, Boolean> {
            var changed = false
            val mapped = map { existing ->
                if (com.example.data.util.SceneSavePolicy.doesCatalogSceneMatchTarget(existing, target) &&
                    (existing.coverUrl != freshCover || (fallbackCover != null && existing.fallbackCoverUrl != fallbackCover))
                ) {
                    changed = true
                    existing.copy(
                        coverUrl = freshCover,
                        fallbackCoverUrl = fallbackCover ?: existing.fallbackCoverUrl
                    )
                } else existing
            }
            return mapped to changed
        }

        _rawHomeSexMexScenes.value.patchSceneCovers().let { (updated, changed) ->
            if (changed) _rawHomeSexMexScenes.value = updated
        }
        _homeSexMexLatestScenes.value.patchSceneCovers().let { (updated, changed) ->
            if (changed) _homeSexMexLatestScenes.value = updated
        }
        _rawSavedActorCatalogs.update { map ->
            map.mapValues { (_, list) -> list.patchSceneCovers().first }
        }
        _savedActorCatalogs.update { map ->
            map.mapValues { (_, list) -> list.patchSceneCovers().first }
        }
        _rawSavedStudioCatalogs.update { map ->
            map.mapValues { (_, list) -> list.patchSceneCovers().first }
        }
        _savedStudioCatalogs.update { map ->
            map.mapValues { (_, list) -> list.patchSceneCovers().first }
        }
        _rawCustomPornhubCatalogScenes.update { map ->
            map.mapValues { (_, list) -> list.patchSceneCovers().first }
        }
        _customPornhubCatalogScenes.update { map ->
            map.mapValues { (_, list) -> list.patchSceneCovers().first }
        }
        _rawHomeSearchScenes.value.patchSceneCovers().let { (updated, changed) ->
            if (changed) _rawHomeSearchScenes.value = updated
        }
        _homeSearchScenes.value.patchSceneCovers().let { (updated, changed) ->
            if (changed) _homeSearchScenes.value = updated
        }
        _homeSearchLocalScenes.value.patchSceneCovers().let { (updated, changed) ->
            if (changed) _homeSearchLocalScenes.value = updated
        }
    }

    /**
     * Refreshes an expired or missing SexMex cover URL on-demand with concurrency limiting
     * and per-scene cooldown, persists the compressed thumbnail to local [SexMexCoverCache],
     * and updates Home, Search, Saved, History, and Vault state.
     */
    fun requestSexMexCoverRefresh(scene: StashScene) {
        if (!com.example.util.SexMexCoverCache.isSexMexScene(scene)) return
        val pageUrl = com.example.util.SexMexCoverCache.resolveScenePageUrl(scene) ?: return
        val cooldownKey = pageUrl.lowercase(Locale.US)
        val now = System.currentTimeMillis()
        val lastAttempt = sexMexCoverRefreshCooldowns[cooldownKey] ?: 0L
        if (now - lastAttempt < 10L * 60_000L) return
        sexMexCoverRefreshCooldowns[cooldownKey] = now

        viewModelScope.launch(Dispatchers.IO) {
            sexMexCoverRefreshSemaphore.acquire()
            try {
                val freshCover = com.example.network.SexMexScraper.fetchFreshCoverUrl(pageUrl)
                    ?.trim()
                    ?.takeIf { it.startsWith("http", ignoreCase = true) }
                    ?: return@launch

                com.example.util.SexMexCoverCache.cacheCoverFromUrl(
                    context = getApplication(),
                    sceneId = scene.id,
                    coverUrl = freshCover,
                    forceOverwrite = true
                )

                propagateRefreshedSceneCoverToHome(scene, freshCover)

                var savedChanged = false
                updateSavedCatalogScenesLocked { currentSaved ->
                    currentSaved.map { existing ->
                        if (com.example.data.util.SceneSavePolicy.doesCatalogSceneMatchTarget(existing, scene)) {
                            if (existing.coverUrl != freshCover) {
                                savedChanged = true
                                existing.copy(coverUrl = freshCover)
                            } else existing
                        } else existing
                    }
                }
                if (savedChanged) {
                    awaitAndPersistLatestSavedCatalogScenes()
                }

                val currentHistory = _historyScenes.value
                var historyChanged = false
                val updatedHistory = currentHistory.map { existing ->
                    if (com.example.data.util.SceneSavePolicy.doesCatalogSceneMatchTarget(existing, scene)) {
                        if (existing.coverUrl != freshCover) {
                            historyChanged = true
                            existing.copy(coverUrl = freshCover)
                        } else existing
                    } else existing
                }
                if (historyChanged) {
                    _historyScenes.value = updatedHistory
                    persistHistoryScenes(updatedHistory)
                }

                val allExistingLinks = repository.allLinks.first()
                for (link in allExistingLinks) {
                    if (com.example.data.util.SceneSavePolicy.doesLinkMatchCatalogScene(link, scene) &&
                        link.coverImage != freshCover
                    ) {
                        repository.insertLink(link.copy(coverImage = freshCover))
                    }
                }
            } catch (_: Exception) {
            } finally {
                sexMexCoverRefreshSemaphore.release()
            }
        }
    }

    private val pornhubCoverRefreshCooldowns = synchronizedLruMap<String, Long>(256)
    private val pornhubCoverRefreshSemaphore = kotlinx.coroutines.sync.Semaphore(2)

    /**
     * Refreshes an expired or missing Pornhub cover URL on-demand with concurrency limiting
     * and per-scene cooldown, persists the compressed thumbnail to local [PornhubCoverCache],
     * and updates Home, Search, Saved, History, and Vault state.
     */
    fun requestPornhubCoverRefresh(scene: StashScene) {
        if (!com.example.util.PornhubCoverCache.isPornhubScene(scene)) return
        val pageUrl = com.example.util.PornhubCoverCache.resolveVideoPageUrl(scene) ?: return
        val cooldownKey = pageUrl.lowercase(Locale.US)
        val now = System.currentTimeMillis()
        val lastAttempt = pornhubCoverRefreshCooldowns[cooldownKey] ?: 0L
        if (now - lastAttempt < 10L * 60_000L) return
        pornhubCoverRefreshCooldowns[cooldownKey] = now

        viewModelScope.launch(Dispatchers.IO) {
            pornhubCoverRefreshSemaphore.acquire()
            try {
                val freshCovers = com.example.network.PornhubScraper.fetchFreshCoverUrls(pageUrl) ?: return@launch
                val freshCover = freshCovers.first.trim().takeIf { it.startsWith("http", ignoreCase = true) } ?: return@launch
                val fallbackCover = freshCovers.second?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) && it != freshCover }

                com.example.util.PornhubCoverCache.cacheCoverFromUrl(
                    context = getApplication(),
                    sceneId = scene.id,
                    coverUrl = freshCover,
                    forceOverwrite = true
                )

                propagateRefreshedSceneCoverToHome(scene, freshCover, fallbackCover)

                var savedChanged = false
                updateSavedCatalogScenesLocked { currentSaved ->
                    currentSaved.map { existing ->
                        if (com.example.data.util.SceneSavePolicy.doesCatalogSceneMatchTarget(existing, scene)) {
                            if (existing.coverUrl != freshCover || existing.fallbackCoverUrl != fallbackCover) {
                                savedChanged = true
                                existing.copy(
                                    coverUrl = freshCover,
                                    fallbackCoverUrl = fallbackCover ?: existing.fallbackCoverUrl
                                )
                            } else existing
                        } else existing
                    }
                }
                if (savedChanged) {
                    awaitAndPersistLatestSavedCatalogScenes()
                }

                val currentHistory = _historyScenes.value
                var historyChanged = false
                val updatedHistory = currentHistory.map { existing ->
                    if (com.example.data.util.SceneSavePolicy.doesCatalogSceneMatchTarget(existing, scene)) {
                        if (existing.coverUrl != freshCover || existing.fallbackCoverUrl != fallbackCover) {
                            historyChanged = true
                            existing.copy(
                                coverUrl = freshCover,
                                fallbackCoverUrl = fallbackCover ?: existing.fallbackCoverUrl
                            )
                        } else existing
                    } else existing
                }
                if (historyChanged) {
                    _historyScenes.value = updatedHistory
                    persistHistoryScenes(updatedHistory)
                }

                val allExistingLinks = repository.allLinks.first()
                for (link in allExistingLinks) {
                    if (com.example.data.util.SceneSavePolicy.doesLinkMatchCatalogScene(link, scene) &&
                        link.coverImage != freshCover
                    ) {
                        val updatedGallery = (listOfNotNull(fallbackCover) + link.galleryUrls).distinct()
                        repository.insertLink(link.copy(coverImage = freshCover, galleryUrls = updatedGallery))
                    }
                }
            } catch (_: Exception) {
            } finally {
                pornhubCoverRefreshSemaphore.release()
            }
        }
    }

    /**
     * Hydrates compact cloud-restored saved scenes in the background:
     * 1. Batch-hydrates StashDB/JAVStash stubs missing covers or studio metadata in 1 GraphQL call per endpoint.
     * 2. Caches local thumbnails for saved SexMex scenes and refreshes any missing SexMex covers.
     */
    fun hydrateCompactSavedScenesIfNeeded() {
        if (!savedHydrationInFlight.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                savedCatalogHydratedSignal.await()
                val appCtx = getApplication<Application>()
                val currentSaved = synchronized(savedCatalogStateLock) { _savedCatalogScenes.value }
                if (currentSaved.isEmpty()) return@launch

                val currentSettings = settings.value
                val stashIdsToHydrate = mutableListOf<String>()
                val javIdsToHydrate = mutableListOf<String>()
                val sexMexToCache = mutableListOf<StashScene>()
                val sexMexMissingCover = mutableListOf<StashScene>()
                val pornhubToCache = mutableListOf<StashScene>()
                val pornhubMissingCover = mutableListOf<StashScene>()

                for (scene in currentSaved) {
                    val idTrim = scene.id.trim()
                    if (idTrim.isEmpty()) continue
                    if (com.example.util.SexMexCoverCache.isSexMexScene(scene)) {
                        val cover = scene.coverUrl?.trim().orEmpty()
                        if (cover.isEmpty()) {
                            sexMexMissingCover.add(scene)
                        } else if (com.example.util.SexMexCoverCache.getCachedCoverFile(appCtx, scene.id) == null) {
                            sexMexToCache.add(scene)
                        }
                        continue
                    }
                    if (com.example.util.PornhubCoverCache.isPornhubScene(scene)) {
                        val cover = scene.coverUrl?.trim().orEmpty()
                        if (cover.isEmpty()) {
                            pornhubMissingCover.add(scene)
                        } else if (com.example.util.PornhubCoverCache.getCachedCoverFile(appCtx, scene.id) == null) {
                            pornhubToCache.add(scene)
                        }
                        continue
                    }

                    val idKey = idTrim.lowercase(Locale.US)
                    val isUuid = idTrim.length == 36 && idTrim.count { it == '-' } == 4
                    val needsStashHydration = isUuid &&
                        idKey !in attemptedSavedStashHydrationIds && (
                        scene.coverUrl.isNullOrBlank() ||
                            scene.studioName.isNullOrBlank() ||
                            (scene.allPerformers.isEmpty() && scene.femalePerformers.isEmpty())
                        )
                    if (needsStashHydration) {
                        if (scene.isJavStash) {
                            if (javIdsToHydrate.size < 40) javIdsToHydrate.add(idTrim)
                        } else {
                            if (stashIdsToHydrate.size < 40) stashIdsToHydrate.add(idTrim)
                        }
                    }
                }

                val hydratedById = HashMap<String, StashScene>()
                val stashKey = currentSettings.stashDbApiKey.trim()
                if (stashIdsToHydrate.isNotEmpty() && stashKey.isNotEmpty()) {
                    stashIdsToHydrate.forEach { attemptedSavedStashHydrationIds.add(it.lowercase(Locale.US)) }
                    stashIdsToHydrate.chunked(20).forEach { chunk ->
                        StashDbApiService.fetchScenesByIdsBatch(
                            ids = chunk,
                            apiKey = stashKey,
                            isJavStash = false,
                            blockMalePerformers = currentSettings.blockMalePerformers
                        ).getOrNull()?.forEach { hydrated ->
                            hydratedById[hydrated.id.trim().lowercase(Locale.US)] = hydrated
                        }
                    }
                }

                val javKey = currentSettings.javstashApiKey.trim().ifBlank { com.example.data.TestDefaults.JAVSTASH_KEY }
                if (javIdsToHydrate.isNotEmpty() && javKey.isNotEmpty()) {
                    javIdsToHydrate.forEach { attemptedSavedStashHydrationIds.add(it.lowercase(Locale.US)) }
                    javIdsToHydrate.chunked(20).forEach { chunk ->
                        StashDbApiService.fetchScenesByIdsBatch(
                            ids = chunk,
                            apiKey = javKey,
                            isJavStash = true,
                            blockMalePerformers = currentSettings.blockMalePerformers
                        ).getOrNull()?.forEach { hydrated ->
                            hydratedById[hydrated.id.trim().lowercase(Locale.US)] = hydrated
                        }
                    }
                }

                if (hydratedById.isNotEmpty()) {
                    var changed = false
                    updateSavedCatalogScenesLocked { current ->
                        current.map { existing ->
                            val match = hydratedById[existing.id.trim().lowercase(Locale.US)]
                            if (match != null) {
                                changed = true
                                match.copy(
                                    isJavStash = existing.isJavStash || match.isJavStash,
                                    code = match.code?.takeIf { it.isNotBlank() } ?: existing.code,
                                    date = match.date?.takeIf { it.isNotBlank() } ?: existing.date
                                )
                            } else existing
                        }
                    }
                    if (changed) {
                        awaitAndPersistLatestSavedCatalogScenes()
                    }
                }

                // Warm local disk cache for SexMex scenes that currently have a live cover URL
                for (smScene in sexMexToCache.take(16)) {
                    val url = smScene.coverUrl?.trim().orEmpty()
                    if (url.startsWith("http", ignoreCase = true)) {
                        com.example.util.SexMexCoverCache.cacheCoverFromUrl(
                            context = appCtx,
                            sceneId = smScene.id,
                            coverUrl = url
                        )
                    }
                }

                // Refresh up to 12 SexMex scenes restored without a remote cover URL
                for (missing in sexMexMissingCover.take(12)) {
                    requestSexMexCoverRefresh(missing)
                }

                // Warm local disk cache for Pornhub scenes that currently have a live cover URL
                for (phScene in pornhubToCache.take(16)) {
                    val url = phScene.coverUrl?.trim().orEmpty()
                    if (url.startsWith("http", ignoreCase = true)) {
                        com.example.util.PornhubCoverCache.cacheCoverFromUrl(
                            context = appCtx,
                            sceneId = phScene.id,
                            coverUrl = url
                        )
                    }
                }

                // Refresh up to 12 Pornhub scenes restored without a remote cover URL
                for (missing in pornhubMissingCover.take(12)) {
                    requestPornhubCoverRefresh(missing)
                }
            } catch (_: Exception) {
            } finally {
                savedHydrationInFlight.set(false)
            }
        }
    }

    private fun persistSavedCatalogScenes(scenes: List<StashScene>) {
        persistSavedCatalogScenesSync(scenes)
    }

    private fun loadHistoryScenes() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val prefs = getApplication<Application>().getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
                val rawJson = prefs.getString("watch_history_scenes_v1", null)
                val loaded = mutableListOf<StashScene>()
                if (!rawJson.isNullOrBlank()) {
                    val arr = JSONArray(rawJson)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        jsonToStashScene(obj, normalizeJavMetadata = false)?.let { loaded.add(it) }
                    }
                }
                _historyScenes.value = loaded.distinctBy { it.id.lowercase() }.take(MAX_WATCH_HISTORY_SCENES)
                hydrateHistoryScenesIfNeeded()
            } catch (_: Exception) {
            } finally {
                historyHydratedSignal.complete(Unit)
            }
        }
    }

    private val historyHydrationInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Hydrates watch history scenes in the background:
     * Caches local thumbnails for SexMex & Pornhub scenes and refreshes any expired or missing covers.
     */
    fun hydrateHistoryScenesIfNeeded() {
        if (!historyHydrationInFlight.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val appCtx = getApplication<Application>()
                val history = _historyScenes.value
                if (history.isEmpty()) return@launch

                for (scene in history.take(30)) {
                    if (com.example.util.SexMexCoverCache.isSexMexScene(scene)) {
                        val cover = scene.coverUrl?.trim().orEmpty()
                        if (cover.isEmpty()) {
                            requestSexMexCoverRefresh(scene)
                        } else if (com.example.util.SexMexCoverCache.getCachedCoverFile(appCtx, scene.id) == null) {
                            com.example.util.SexMexCoverCache.cacheCoverFromUrl(appCtx, scene.id, cover)
                        }
                    } else if (com.example.util.PornhubCoverCache.isPornhubScene(scene)) {
                        val cover = scene.coverUrl?.trim().orEmpty()
                        if (cover.isEmpty()) {
                            requestPornhubCoverRefresh(scene)
                        } else if (com.example.util.PornhubCoverCache.getCachedCoverFile(appCtx, scene.id) == null) {
                            com.example.util.PornhubCoverCache.cacheCoverFromUrl(appCtx, scene.id, cover)
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                historyHydrationInFlight.set(false)
            }
        }
    }

    private fun persistHistoryScenesSync(scenes: List<StashScene>) {
        try {
            val arr = JSONArray()
            for (scene in scenes.take(MAX_WATCH_HISTORY_SCENES)) {
                arr.put(stashSceneToJson(scene))
            }
            val prefs = getApplication<Application>().getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
            prefs.edit().putString("watch_history_scenes_v1", arr.toString()).commit()
        } catch (_: Exception) {
        }
    }

    private fun persistHistoryScenes(scenes: List<StashScene>) {
        try {
            val arr = JSONArray()
            for (scene in scenes.take(MAX_WATCH_HISTORY_SCENES)) {
                arr.put(stashSceneToJson(scene))
            }
            val prefs = getApplication<Application>().getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
            prefs.edit().putString("watch_history_scenes_v1", arr.toString()).apply()
        } catch (_: Exception) {
        }
    }

    fun recordWatchedScene(scene: StashScene) {
        val cleanId = scene.id.trim()
        val cleanTitle = scene.title.trim()
        if (cleanId.isEmpty() || cleanTitle.isEmpty()) return

        val filteredScene = StashDbApiService.applyBlockMalePerformersToScene(
            scene,
            settings.value.blockMalePerformers
        )
        val current = _historyScenes.value
        val updated = (listOf(filteredScene) + current.filterNot {
            com.example.data.util.SceneSavePolicy.doesCatalogSceneMatchTarget(it, filteredScene)
        }).distinctBy { it.id.lowercase() }.take(MAX_WATCH_HISTORY_SCENES)

        _historyScenes.value = updated
        viewModelScope.launch(Dispatchers.IO) {
            persistHistoryScenes(updated)
            val appCtx = getApplication<Application>()
            val coverToCache = filteredScene.coverUrl?.trim().orEmpty()
            if (coverToCache.startsWith("http", ignoreCase = true)) {
                if (com.example.util.SexMexCoverCache.isSexMexScene(filteredScene)) {
                    com.example.util.SexMexCoverCache.cacheCoverFromUrl(
                        context = appCtx,
                        sceneId = filteredScene.id,
                        coverUrl = coverToCache
                    )
                } else if (com.example.util.PornhubCoverCache.isPornhubScene(filteredScene)) {
                    com.example.util.PornhubCoverCache.cacheCoverFromUrl(
                        context = appCtx,
                        sceneId = filteredScene.id,
                        coverUrl = coverToCache
                    )
                }
            }
            scheduleAutoCloudSync()
        }
    }

    fun removeSceneFromHistory(sceneId: String) {
        val cleanId = sceneId.trim()
        if (cleanId.isEmpty()) return
        val current = _historyScenes.value
        val updated = current.filterNot { it.id.equals(cleanId, ignoreCase = true) }
        if (updated.size == current.size) return
        _historyScenes.value = updated
        viewModelScope.launch(Dispatchers.IO) {
            persistHistoryScenes(updated)
            scheduleAutoCloudSync()
        }
    }

    fun clearWatchHistory() {
        _historyScenes.value = emptyList()
        viewModelScope.launch(Dispatchers.IO) {
            persistHistoryScenes(emptyList())
            scheduleAutoCloudSync()
        }
    }

    private val savingHomeSceneJobs = ConcurrentHashMap<String, Job>()

    fun quickSaveHomeCatalogScene(
        scene: StashScene,
        onResult: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val sId = scene.id.trim()
        val sIdKey = sId.lowercase()
        val isNonJavQuickSave = StashDbApiService.isExplicitlyNonJavSource(scene)
        val isJavQuickSave = !isNonJavQuickSave && StashDbApiService.isJavScene(scene)
        val normalizedScene = if (isJavQuickSave) {
            scene.copy(
                isJavStash = true,
                code = scene.code?.takeIf { it.isNotBlank() } ?: StashDbApiService.extractStrictJavCode(scene)
            )
        } else if (scene.isJavStash || scene.femalePerformers.any { it.isJavStash } || scene.allPerformers.any { it.isJavStash }) {
            scene.copy(
                isJavStash = false,
                femalePerformers = scene.femalePerformers.map { if (it.isJavStash) it.copy(isJavStash = false) else it },
                allPerformers = scene.allPerformers.map { if (it.isJavStash) it.copy(isJavStash = false) else it }
            )
        } else {
            scene
        }

        val wasRemoved = synchronized(savedCatalogStateLock) {
            val currentSavedList = _savedCatalogScenes.value
            val alreadyInSaved = com.example.data.util.SceneSavePolicy.isSceneSaved(
                scene = scene,
                savedCatalogScenes = currentSavedList,
                links = allLinks.value
            )
            if (alreadyInSaved) {
                savingHomeSceneJobs.remove(sIdKey)?.cancel()
                if (!savedCatalogHydratedSignal.isCompleted && sIdKey.isNotEmpty()) {
                    preHydrationDeletedSavedSceneKeys.add(sIdKey)
                }
                _savedCatalogScenes.value = currentSavedList.filterNot {
                    com.example.data.util.SceneSavePolicy.doesCatalogSceneMatchTarget(it, scene)
                }
                true
            } else {
                if (sIdKey.isNotEmpty()) {
                    preHydrationDeletedSavedSceneKeys.remove(sIdKey)
                }
                _savedCatalogScenes.value = (
                    listOf(normalizedScene) +
                        currentSavedList.filterNot { it.id.trim().equals(sId, ignoreCase = true) }
                    ).distinctBy { it.id.trim().lowercase() }
                false
            }
        }

        if (wasRemoved) {
            if (sId.isNotEmpty()) {
                removeBookmark(sId)
            }
            viewModelScope.launch(Dispatchers.IO) {
                val appCtx = getApplication<Application>()
                if (com.example.util.SexMexCoverCache.isSexMexScene(scene)) {
                    com.example.util.SexMexCoverCache.evictCover(appCtx, scene.id)
                }
                if (com.example.util.PornhubCoverCache.isPornhubScene(scene)) {
                    com.example.util.PornhubCoverCache.evictCover(appCtx, scene.id)
                }
                awaitAndPersistLatestSavedCatalogScenes()
                val allExistingLinks = repository.allLinks.first()
                val matchingLinks = allExistingLinks.filter {
                    com.example.data.util.SceneSavePolicy.doesLinkMatchCatalogScene(it, scene)
                }
                val cleanupKeys = HashSet<String>()
                for (matchingLink in matchingLinks) {
                    repository.deleteLinkById(matchingLink.id)
                    cleanupKeys.add(matchingLink.id)
                    matchingLink.stashDbId?.trim()?.takeIf { it.isNotEmpty() }?.let { cleanupKeys.add(it) }
                }
                if (cleanupKeys.isNotEmpty()) {
                    removeBookmarks(cleanupKeys)
                }
                scheduleAutoCloudSync()
                withContext(Dispatchers.Main) {
                    onResult(true, "Removed from Saved: ${scene.title}")
                }
            }
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            if (com.example.util.SexMexCoverCache.isSexMexScene(normalizedScene)) {
                val coverToCache = normalizedScene.coverUrl?.trim().orEmpty()
                if (coverToCache.startsWith("http", ignoreCase = true)) {
                    com.example.util.SexMexCoverCache.cacheCoverFromUrl(
                        context = getApplication(),
                        sceneId = normalizedScene.id,
                        coverUrl = coverToCache
                    )
                }
            } else if (com.example.util.PornhubCoverCache.isPornhubScene(normalizedScene)) {
                val coverToCache = normalizedScene.coverUrl?.trim().orEmpty()
                if (coverToCache.startsWith("http", ignoreCase = true)) {
                    com.example.util.PornhubCoverCache.cacheCoverFromUrl(
                        context = getApplication(),
                        sceneId = normalizedScene.id,
                        coverUrl = coverToCache
                    )
                }
            }
            awaitAndPersistLatestSavedCatalogScenes()
            scheduleAutoCloudSync()
        }

        val phItem = _homePornhubItemsMap[scene.id]
        if (phItem != null) {
            savePornhubItemToVault(phItem) { ok, msg ->
                onResult(ok, msg)
            }
            return
        }

        val xhItem = _homeXhamsterItemsMap[scene.id]
        if (xhItem != null) {
            saveXhamsterItemToVault(xhItem) { ok, msg ->
                onResult(ok, msg)
            }
            return
        }

        savingHomeSceneJobs.remove(sIdKey)?.cancel()
        markHomeSceneSaving(normalizedScene.id, true)
        val saveJob = viewModelScope.launch(Dispatchers.IO) {
            var roomPersisted = false
            try {
                val allExistingActors = repository.allActors.first()
                val allExistingStudios = repository.allStudios.first()
                val allExistingLinks = repository.allLinks.first()

                val actorEntitiesForSearch = mutableListOf<ActorEntity>()
                val actorIds = mutableListOf<String>()

                for (perf in normalizedScene.femalePerformers) {
                    val rawPName = perf.name.trim()
                    if (rawPName.isBlank()) continue
                    val pName = if (!rawPName.contains(" ") || rawPName == rawPName.uppercase()) {
                        com.example.network.SexMexScraper.normalizePerformerName(rawPName).ifBlank { rawPName }
                    } else {
                        rawPName
                    }
                    val validPerformerStashId = perf.id.takeIf {
                        !it.startsWith("sexmex:", ignoreCase = true) && !it.startsWith("http", ignoreCase = true)
                    }
                    val collapsedTarget = pName.lowercase().replace(NON_ALNUM_REGEX, "")
                    val existing = allExistingActors.find {
                        (validPerformerStashId != null && it.stashDbId == validPerformerStashId) ||
                            it.name.trim().equals(pName, ignoreCase = true) ||
                            (collapsedTarget.length >= 4 && it.name.lowercase().replace(NON_ALNUM_REGEX, "") == collapsedTarget)
                    }
                    if (existing != null) {
                        actorIds.add(existing.id)
                        actorEntitiesForSearch.add(existing)
                    } else {
                        // Transient in-memory actor only for torrent matching; performers are saved exclusively via heart action
                        actorEntitiesForSearch.add(
                            ActorEntity(
                                id = "",
                                stashDbId = validPerformerStashId,
                                name = pName,
                                imageUrl = perf.imageUrl ?: "",
                                originalImageUrl = perf.imageUrl,
                                isJavStash = perf.isJavStash || normalizedScene.isJavStash
                            )
                        )
                    }
                }

                val studioEntitiesForSearch = mutableListOf<StudioEntity>()
                val studioIds = mutableListOf<String>()

                if (!normalizedScene.studioName.isNullOrBlank()) {
                    val sName = normalizedScene.studioName.trim()
                    val validStudioStashId = normalizedScene.studioId?.takeIf {
                        !it.equals("sexmex", ignoreCase = true) && !it.startsWith("http", ignoreCase = true)
                    }
                    val existingStudio = allExistingStudios.find {
                        (validStudioStashId != null && it.stashDbId == validStudioStashId) ||
                            it.name.trim().equals(sName, ignoreCase = true)
                    }
                    if (existingStudio != null) {
                        studioIds.add(existingStudio.id)
                        studioEntitiesForSearch.add(existingStudio)
                    } else {
                        // Transient in-memory studio only for torrent matching; studios are never auto-saved on scene save
                        studioEntitiesForSearch.add(
                            StudioEntity(
                                id = "",
                                stashDbId = validStudioStashId,
                                name = normalizedScene.studioName,
                                logoUrl = normalizedScene.studioLogo,
                                imageUrl = normalizedScene.studioLogo,
                                isJavStash = normalizedScene.isJavStash
                            )
                        )
                    }
                }

                val parsedDate = StashDbApiService.parseDateToMillis(normalizedScene.date)
                val existingLink = com.example.data.util.SceneSavePolicy.findMatchingSavedLink(normalizedScene, allExistingLinks)

                // Durable base LinkEntity insert BEFORE torrent resolution so navigation/app-kill never loses the saved scene
                val initialLink = if (existingLink != null) {
                    existingLink.copy(
                        stashDbId = normalizedScene.id,
                        title = normalizedScene.title,
                        coverImage = if (existingLink.coverImage.isBlank()) (normalizedScene.coverUrl ?: "") else existingLink.coverImage,
                        aspectRatio = when {
                            normalizedScene.isJavStash -> "JAV"
                            isNonJavQuickSave && existingLink.aspectRatio.equals("JAV", ignoreCase = true) -> "16:9"
                            else -> existingLink.aspectRatio
                        },
                        actorIds = (actorIds + existingLink.actorIds).distinct(),
                        studioIds = (studioIds + existingLink.studioIds).distinct(),
                        assignedDate = existingLink.assignedDate ?: parsedDate
                    )
                } else {
                    LinkEntity(
                        id = UUID.randomUUID().toString(),
                        stashDbId = normalizedScene.id,
                        title = normalizedScene.title,
                        coverImage = normalizedScene.coverUrl ?: "",
                        aspectRatio = if (normalizedScene.isJavStash) "JAV" else "16:9",
                        actorIds = actorIds.distinct(),
                        studioIds = studioIds.distinct(),
                        assignedDate = parsedDate
                    )
                }
                repository.insertLink(initialLink)
                roomPersisted = true
                scheduleAutoCloudSync()

                val torrentResult = try {
                    fetchMagnetInternal(
                        title = normalizedScene.title,
                        selectedActors = actorEntitiesForSearch,
                        selectedStudios = studioEntitiesForSearch,
                        assignedDate = parsedDate,
                        urlHD = normalizedScene.coverUrl ?: "",
                        url4K = ""
                    )
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    null
                }

                if (torrentResult != null && (
                        !torrentResult.magnet1080p.isNullOrBlank() ||
                            !torrentResult.magnet2160p.isNullOrBlank() ||
                            !torrentResult.url1080p.isNullOrBlank() ||
                            !torrentResult.url2160p.isNullOrBlank()
                    )
                ) {
                    val enrichedLink = initialLink.copy(
                        magnet = torrentResult.magnet1080p ?: initialLink.magnet,
                        magnet4K = torrentResult.magnet2160p ?: initialLink.magnet4K,
                        torrentUrlHD = torrentResult.url1080p ?: initialLink.torrentUrlHD,
                        torrentUrl4K = torrentResult.url2160p ?: initialLink.torrentUrl4K,
                        torrentSiteName = torrentResult.sourceSite ?: initialLink.torrentSiteName
                    )
                    repository.insertLink(enrichedLink)
                    scheduleAutoCloudSync()
                }

                withContext(Dispatchers.Main) {
                    onResult(true, "Saved: ${scene.title}")
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (!roomPersisted) {
                    updateSavedCatalogScenesLocked { current ->
                        current.filterNot {
                            com.example.data.util.SceneSavePolicy.doesCatalogSceneMatchTarget(it, normalizedScene)
                        }
                    }
                    runCatching { awaitAndPersistLatestSavedCatalogScenes() }
                }
                withContext(Dispatchers.Main) {
                    onResult(false, e.message ?: "Failed to save scene: ${scene.title}")
                }
            } finally {
                savingHomeSceneJobs.remove(sIdKey)
                markHomeSceneSaving(normalizedScene.id, false)
            }
        }
        savingHomeSceneJobs[sIdKey] = saveJob
    }

    fun openHomeCatalogActor(scene: StashScene, performer: StashPerformer? = scene.femalePerformers.firstOrNull()) {
        val phItem = _homePornhubItemsMap[scene.id]
        val isPornhubScene = phItem != null ||
            scene.studioId.equals("pornhub", ignoreCase = true) ||
            scene.studioName.equals("PornHub", ignoreCase = true) ||
            PornhubScraper.extractActorProfileUrl(performer?.id) != null
        if (isPornhubScene) {
            val targetName = performer?.name?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals("PornHub", ignoreCase = true) }
                ?: phItem?.performers?.firstOrNull { !it.name.equals("PornHub", ignoreCase = true) }?.name
                ?: phItem?.uploaderName?.takeIf { it.isNotBlank() && !it.equals("PornHub", ignoreCase = true) }
                ?: scene.femalePerformers.firstOrNull()?.name?.trim()?.takeIf { it.isNotBlank() }
                ?: "Model"
            val targetUrl = PornhubScraper.extractActorProfileUrl(performer?.id)
                ?: phItem?.performers?.firstOrNull { it.name.equals(targetName, ignoreCase = true) }?.profileUrl
                ?: phItem?.uploaderUrl?.takeIf { it.contains("pornhub.com/", ignoreCase = true) }
                ?: PornhubScraper.buildSlugProfileUrl(targetName, "/pornstar/")
            val targetAvatar = performer?.imageUrl?.takeIf { it.isNotBlank() }
                ?: phItem?.performers?.firstOrNull { it.name.equals(targetName, ignoreCase = true) }?.avatarUrl
            openPornhubPerformer(
                StashPerformer(
                    id = PornhubScraper.buildActorProfilePerformerId(targetUrl),
                    name = targetName,
                    gender = "FEMALE",
                    imageUrl = targetAvatar,
                    isJavStash = false
                )
            )
            return
        }
        val xhItem = _homeXhamsterItemsMap[scene.id]
        val isXhamsterScene = xhItem != null ||
            scene.studioId.equals("xhamster", ignoreCase = true) ||
            scene.studioName.equals("xHamster", ignoreCase = true) ||
            XhamsterCatalogScraper.extractActorProfileUrl(performer?.id) != null
        if (isXhamsterScene) {
            val targetName = performer?.name?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals("xHamster", ignoreCase = true) }
                ?: xhItem?.performers?.firstOrNull { !it.name.equals("xHamster", ignoreCase = true) }?.name
                ?: xhItem?.uploaderName?.takeIf { it.isNotBlank() && !it.equals("xHamster", ignoreCase = true) }
                ?: scene.femalePerformers.firstOrNull()?.name?.trim()?.takeIf { it.isNotBlank() }
                ?: "Profile"
            val targetUrl = XhamsterCatalogScraper.extractActorProfileUrl(performer?.id)
                ?: xhItem?.performers?.firstOrNull { it.name.equals(targetName, ignoreCase = true) }?.profileUrl
                ?: xhItem?.uploaderUrl?.takeIf { XhamsterCatalogScraper.isAllowedProfileUrl(it) }
                ?: XhamsterCatalogScraper.buildSlugProfileUrl(targetName, "pornstars")
            val targetAvatar = performer?.imageUrl?.takeIf { it.isNotBlank() }
                ?: xhItem?.performers?.firstOrNull { it.name.equals(targetName, ignoreCase = true) }?.avatarUrl
            openXhamsterPerformer(
                StashPerformer(
                    id = XhamsterCatalogScraper.buildActorProfilePerformerId(targetUrl),
                    name = targetName,
                    gender = "FEMALE",
                    imageUrl = targetAvatar,
                    isJavStash = false
                )
            )
            return
        }
        val fallbackPerf = scene.femalePerformers.firstOrNull()
            ?: if (!settings.value.blockMalePerformers) scene.allPerformers.firstOrNull() else null
        val targetPerf = performer ?: fallbackPerf ?: return

        // Route SexMex performers directly to SexMexPerformerScreen (SexMex source)
        val isSexMex = targetPerf.id.startsWith("sexmex:", ignoreCase = true) ||
            targetPerf.id.startsWith("http", ignoreCase = true) ||
            scene.studioId.equals("sexmex", ignoreCase = true) ||
            scene.studioName.equals("SexMex", ignoreCase = true)

        if (isSexMex) {
            openSexMexPerformer(targetPerf)
            return
        }

        val forceStashDbRoute = StashDbApiService.isExplicitlyNonJavSource(scene) ||
            targetPerf.imageUrl?.contains("stashdb.org", ignoreCase = true) == true ||
            (!targetPerf.isJavStash && StashDbApiService.hasStashDbAssetOrigin(scene))
        val targetIsJavStash = if (forceStashDbRoute) false else (targetPerf.isJavStash || scene.isJavStash)
        navigateTo(ScreenState.HomeActor(targetPerf.copy(isJavStash = targetIsJavStash)))
    }

    fun openSexMexPerformer(performer: StashPerformer) {
        val cleanName = com.example.network.SexMexScraper
            .normalizePerformerName(performer.name)
            .ifBlank { performer.name.trim() }
        if (cleanName.isBlank()) return
        navigateTo(
            ScreenState.SexMexPerformer(
                performer = performer.copy(
                    name = cleanName,
                    isJavStash = false
                )
            )
        )
    }

    fun openHomeCatalogStudio(scene: StashScene) {
        if (_homePornhubItemsMap.containsKey(scene.id) || scene.studioId.equals("pornhub", ignoreCase = true)) {
            openHomeCatalogActor(scene)
            return
        }
        if (_homeXhamsterItemsMap.containsKey(scene.id) || scene.studioId.equals("xhamster", ignoreCase = true)) {
            openHomeCatalogActor(scene)
            return
        }
        // Exclude SexMex studio: direct to SexMex catalog feed
        if (scene.studioId.equals("sexmex", ignoreCase = true) || scene.studioName.equals("SexMex", ignoreCase = true)) {
            openSexMexFromHome()
            return
        }
        val sName = scene.studioName?.trim().orEmpty()
        if (sName.isNotEmpty() || !scene.studioId.isNullOrBlank()) {
            val forceStashDbRoute = StashDbApiService.isExplicitlyNonJavSource(scene) ||
                StashDbApiService.hasStashDbAssetOrigin(scene)
            val targetIsJavStash = if (forceStashDbRoute) false else scene.isJavStash
            navigateTo(
                ScreenState.HomeStudio(
                    studioId = scene.studioId,
                    studioName = sName.ifBlank { "Studio" },
                    isJavStash = targetIsJavStash
                )
            )
        }
    }

    private fun openSexMexFromHome() {
        navigateTo(ScreenState.CatalogFeed(CatalogFeedType.SEXMEX))
    }

    init {
        val weakVm = java.lang.ref.WeakReference(this)
        com.example.util.CentralCacheRegistry.register { keepRatio ->
            weakVm.get()?.trimProfileScreenCaches(keepRatio)
        }
        loadUiPreferencesFromDisk()
        seedInitialDataIfEmpty()
        loadBookmarkedIds()
        loadSavedCatalogScenes()
        loadHistoryScenes()
        loadSavedOnlyhavenCreators()
        loadSavedOnlyhavenPosts()
        loadSavedKanimeItems()
        loadKanimeHistoryItems()
        loadSavedManhwaItems()
        loadSupabaseSyncPrefs()
        startPeriodicNotificationMonitor()
        startHomeNetworkRecoveryObserver()
        viewModelScope.launch {
            combine(
                combine(
                    actorManagementSort,
                    studioManagementSort,
                    sortMode,
                    bookmarksSortMode,
                    savedSortOption
                ) { aSort, sSort, vSort, bSort, scSort ->
                    "$aSort|$sSort|$vSort|$bSort|$scSort"
                },
                combine(
                    actorManagementJavOnly,
                    pawchiveSavedSortOption,
                    kanimeSavedSortOption,
                    manhwaSavedSortOption
                ) { aJavOnly, pwSort, kSort, mSort ->
                    "$aJavOnly|$pwSort|$kSort|$mSort"
                }
            ) { base, extra ->
                "$base|$extra"
            }.drop(1).distinctUntilChanged().collect {
                if (!isApplyingRemoteRestore) {
                    persistUiPreferencesToDisk()
                    scheduleAutoCloudSync()
                }
            }
        }
        // Monitor settings to lock app on startup if passcode protection is active and reactively apply catalog/search filters only when filter-relevant fields change
        viewModelScope.launch {
            var lastFilterSettings: SettingsEntity? = null
            settings.collect { currentSettings ->
                if (currentSettings.isPasscodeEnabled && currentSettings.passcodeHash.isNotBlank()) {
                    if (!_hasUnlockedThisSession) {
                        _isAppLocked.value = true
                    }
                } else if (!currentSettings.isPasscodeEnabled) {
                    _isAppLocked.value = false
                }
                val prev = lastFilterSettings
                val filterSettingsChanged = prev == null ||
                    prev.blockMalePerformers != currentSettings.blockMalePerformers ||
                    prev.enableStudioFilter != currentSettings.enableStudioFilter ||
                    prev.blockedStudioNames != currentSettings.blockedStudioNames ||
                    prev.blockedStudioIds != currentSettings.blockedStudioIds ||
                    prev.hideUpcomingJavScenes != currentSettings.hideUpcomingJavScenes ||
                    prev.hideStashCompilations != currentSettings.hideStashCompilations ||
                    prev.disabledCatalogIds != currentSettings.disabledCatalogIds
                if (filterSettingsChanged) {
                    lastFilterSettings = currentSettings
                    refreshHomeCatalogFilter(currentSettings)
                    refreshHomeSearchFilter(currentSettings)
                    refreshActorScreenCaches(currentSettings)
                    refreshStudioScreenCaches(currentSettings)
                }
            }
        }
        viewModelScope.launch(Dispatchers.Default) {
            combine(
                allStudios,
                homeStashTrendingScenes,
                homeJavStashTrendingScenes,
                homeSexMexLatestScenes,
                savedStudioCatalogs,
                savedActorCatalogs
            ) { arr ->
                @Suppress("UNCHECKED_CAST")
                val studios = arr[0] as List<StudioEntity>
                @Suppress("UNCHECKED_CAST")
                val stashScenes = arr[1] as List<StashScene>
                @Suppress("UNCHECKED_CAST")
                val javScenes = arr[2] as List<StashScene>
                @Suppress("UNCHECKED_CAST")
                val sexMexScenes = arr[3] as List<StashScene>
                @Suppress("UNCHECKED_CAST")
                val studioCatalogs = arr[4] as Map<String, List<StashScene>>
                @Suppress("UNCHECKED_CAST")
                val actorCatalogs = arr[5] as Map<String, List<StashScene>>

                @Suppress("ArrayInDataClass")
                arr
            }.conflate().collect { arr ->
                delay(120L)
                @Suppress("UNCHECKED_CAST")
                val studios = arr[0] as List<StudioEntity>
                @Suppress("UNCHECKED_CAST")
                val stashScenes = arr[1] as List<StashScene>
                @Suppress("UNCHECKED_CAST")
                val javScenes = arr[2] as List<StashScene>
                @Suppress("UNCHECKED_CAST")
                val sexMexScenes = arr[3] as List<StashScene>
                @Suppress("UNCHECKED_CAST")
                val studioCatalogs = arr[4] as Map<String, List<StashScene>>
                @Suppress("UNCHECKED_CAST")
                val actorCatalogs = arr[5] as Map<String, List<StashScene>>

                val currentMap = _studioLogosByName.value
                var updatedMap: MutableMap<String, String>? = null
                for (studio in studios) {
                    val key = com.example.data.local.entity.normalizeStudioConfigKey(studio.name)
                    val logo = (studio.logoUrl ?: studio.imageUrl)?.trim().orEmpty()
                    if (key.isNotEmpty() && logo.isNotEmpty() && currentMap[key] != logo) {
                        val target = updatedMap ?: currentMap.toMutableMap().also { updatedMap = it }
                        target[key] = logo
                    }
                }
                fun scanScenes(scenes: List<StashScene>) {
                    for (scene in scenes) {
                        val key = com.example.data.local.entity.normalizeStudioConfigKey(scene.studioName.orEmpty())
                        val logo = scene.studioLogo?.trim().orEmpty()
                        if (key.isNotEmpty() && logo.isNotEmpty()) {
                            val active = updatedMap ?: currentMap
                            if (!active.containsKey(key)) {
                                val target = updatedMap ?: currentMap.toMutableMap().also { updatedMap = it }
                                target[key] = logo
                            }
                        }
                    }
                }
                scanScenes(stashScenes)
                scanScenes(javScenes)
                scanScenes(sexMexScenes)
                studioCatalogs.values.forEach(::scanScenes)
                actorCatalogs.values.forEach(::scanScenes)
                if (updatedMap != null) {
                    _studioLogosByName.value = updatedMap!!
                }
            }
        }
    }

    // ==================== Sequential Scene Downloads Manager ====================

    enum class EnqueueDownloadOutcome {
        QUEUED,
        ALREADY_IN_QUEUE,
        ALREADY_COMPLETED,
        REQUEUED
    }

    enum class DownloadCacheStatus {
        CHECKING,
        CACHED,
        UNCACHED,
        HOSTER_READY,
        HOSTER_ALBUM,
        HOSTER_OFFLINE,
        DIRECT,
        UNKNOWN
    }

    data class DownloadAlbumClip(
        val clipId: String,
        val index: Int,
        val title: String,
        val durableUri: String,
        val sizeBytes: Long? = null,
        val hosterName: String,
        val compositeSceneId: String,
        val existingStatus: String? = null
    )

    data class DownloadQualityOption(
        val id: String,
        val qualityKey: String,
        val displayTitle: String,
        val sourceLabel: String,
        val durableUri: String,
        val sourceType: String,
        val isMagnet: Boolean,
        val cacheStatus: DownloadCacheStatus,
        val cachedProviderName: String? = null,
        val estimatedSizeBytes: Long? = null,
        val hosterName: String? = null,
        val filenameHint: String? = null,
        val albumTitle: String? = null,
        val albumClips: List<DownloadAlbumClip> = emptyList()
    ) {
        val isAlbum: Boolean get() = albumClips.size > 1
    }

    sealed class DownloadPreparationState {
        object Idle : DownloadPreparationState()
        data class ExtractingSources(
            val sceneId: String,
            val statusText: String = "Inspecting stream sources & magnets..."
        ) : DownloadPreparationState()
        data class Ready(
            val sceneId: String,
            val options: List<DownloadQualityOption>,
            val isCheckingCache: Boolean,
            val hasDebridConfigured: Boolean,
            val accountWarning: String? = null,
            val isCheckingHosters: Boolean = false
        ) : DownloadPreparationState()
        data class Error(
            val sceneId: String,
            val message: String
        ) : DownloadPreparationState()
    }

    private val _downloadPreparationState = MutableStateFlow<DownloadPreparationState>(DownloadPreparationState.Idle)
    val downloadPreparationState: StateFlow<DownloadPreparationState> = _downloadPreparationState.asStateFlow()

    private var downloadPreparationJob: Job? = null
    private val downloadQueueWriteMutex = Mutex()

    fun cancelDownloadPreparation() {
        downloadPreparationJob?.cancel()
        downloadPreparationJob = null
        _downloadPreparationState.value = DownloadPreparationState.Idle
    }

    /**
     * Upfront preparation flow triggered when tapping Download in Scene Details or Saved:
     * 1. Collects attached Stream Links (Pixeldrain, Bunkr, Gofile, Filester, CyberFile, Tube sites, Direct)
     *    and magnets/torrents across HD, 4K, and VR slots.
     * 2. Runs lightweight metadata/source checks ONLY (Debrid cache status + hoster reachability/album clip listing)
     *    WITHOUT minting or caching any temporary signed CDN download link.
     * 3. Publishes results live for the unified Quality & Album Clip Picker Bottom Sheet.
     */
    fun prepareSceneDownloadOptions(scene: StashScene) {
        downloadPreparationJob?.cancel()
        _downloadPreparationState.value = DownloadPreparationState.ExtractingSources(
            sceneId = scene.id,
            statusText = "Inspecting stream sources & magnets..."
        )

        downloadPreparationJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val collected = mutableListOf<DownloadQualityOption>()
                val seenKeys = HashSet<String>()

                suspend fun addOptionIfNew(
                    qualityKey: String,
                    displayTitle: String,
                    sourceLabel: String,
                    rawUri: String?
                ) {
                    val trimmed = rawUri?.trim().orEmpty()
                    if (trimmed.isEmpty()) return

                    var effectiveUri = trimmed
                    // Resolve xxxclub.to details pages to real magnet URIs upfront so Debrid cache check works
                    if (effectiveUri.contains("xxxclub.to/torrents/details/", ignoreCase = true) &&
                        com.example.network.torrent.MagnetParser.parseHash(effectiveUri) == null
                    ) {
                        val directRes = runCatching {
                            com.example.network.torrent.TorrentScraper.directExtract(effectiveUri, getApplication())
                        }.getOrNull()
                        val resolvedMag = when (qualityKey.uppercase(java.util.Locale.US)) {
                            "4K", "2160P" -> directRes?.magnet2160p ?: directRes?.magnet1080p ?: directRes?.magnetVR
                            "VR" -> directRes?.magnetVR ?: directRes?.magnet2160p ?: directRes?.magnet1080p
                            else -> directRes?.magnet1080p ?: directRes?.magnet2160p ?: directRes?.magnetVR
                        }
                        if (!resolvedMag.isNullOrBlank()) {
                            effectiveUri = resolvedMag.trim()
                        }
                    }

                    val hash = com.example.network.torrent.MagnetParser.parseHash(effectiveUri)?.lowercase()
                    val isMagnet = hash != null
                    val dedupKey = "${qualityKey.uppercase(java.util.Locale.US)}|${hash ?: effectiveUri.lowercase()}"
                    if (!seenKeys.add(dedupKey)) return

                    val detectedHoster = if (isMagnet) {
                        null
                    } else {
                        com.example.network.HosterSourceInspector.detectHoster(effectiveUri)
                    }
                    val hosterDisplay = detectedHoster?.displayName
                    val isSupportedHoster = detectedHoster != null &&
                        detectedHoster != com.example.network.HosterSourceInspector.SupportedHoster.DIRECT

                    val refinedSourceLabel = if (!isMagnet && isSupportedHoster && !sourceLabel.contains(hosterDisplay.orEmpty(), ignoreCase = true)) {
                        "$hosterDisplay • $sourceLabel"
                    } else {
                        sourceLabel
                    }

                    val sourceType = when {
                        isMagnet -> com.example.data.local.entity.DownloadSourceType.DEBRID_MAGNET
                        isSupportedHoster -> com.example.data.local.entity.DownloadSourceType.HOSTER_URL
                        else -> com.example.data.local.entity.DownloadSourceType.DIRECT_URL
                    }

                    collected.add(
                        DownloadQualityOption(
                            id = "${qualityKey.lowercase(java.util.Locale.US)}_${collected.size}",
                            qualityKey = qualityKey,
                            displayTitle = displayTitle,
                            sourceLabel = refinedSourceLabel,
                            durableUri = effectiveUri,
                            sourceType = sourceType,
                            isMagnet = isMagnet,
                            cacheStatus = DownloadCacheStatus.CHECKING,
                            hosterName = hosterDisplay
                        )
                    )
                }

                // 1. Check direct PornHub / xHamster catalog sources
                var isDirectCatalogSite = false
                val phItem = _homePornhubItemsMap[scene.id]
                val phDirectUrl = phItem?.videoUrl?.takeIf { it.isNotBlank() }
                    ?: if (scene.id.startsWith("ph_", ignoreCase = true) ||
                        scene.studioId.equals("pornhub", ignoreCase = true) ||
                        scene.studioName.equals("PornHub", ignoreCase = true)
                    ) {
                        scene.sceneUrls.firstOrNull {
                            it.url.contains("pornhub.com/view_video", ignoreCase = true) ||
                                it.url.contains("pornhub.com/embed", ignoreCase = true)
                        }?.url
                            ?: scene.studioUrl?.takeIf {
                                it.contains("pornhub.com/view_video", ignoreCase = true) ||
                                    it.contains("pornhub.com/embed", ignoreCase = true)
                            }
                            ?: com.example.data.util.SceneSavePolicy.extractPornhubViewKey(scene.id)?.let {
                                "https://www.pornhub.com/view_video.php?viewkey=$it"
                            }
                            ?: scene.sceneUrls.firstOrNull { it.url.contains("pornhub.com", ignoreCase = true) }?.url
                    } else null
                if (!phDirectUrl.isNullOrBlank()) {
                    isDirectCatalogSite = true
                    addOptionIfNew("HD", "Best Available (HD)", "PornHub Stream", phDirectUrl)
                }

                val xhItem = _homeXhamsterItemsMap[scene.id]
                val xhDirectUrl = xhItem?.videoUrl?.takeIf { it.isNotBlank() }
                    ?: if (scene.id.startsWith("xh_", ignoreCase = true) ||
                        scene.studioId.equals("xhamster", ignoreCase = true) ||
                        scene.studioName.equals("xHamster", ignoreCase = true)
                    ) {
                        scene.sceneUrls.firstOrNull {
                            XhamsterScraper.isXhamsterUrl(it.url) && it.url.contains("/videos/", ignoreCase = true)
                        }?.url
                            ?: scene.sceneUrls.firstOrNull { XhamsterScraper.isXhamsterUrl(it.url) }?.url
                            ?: scene.studioUrl?.takeIf {
                                XhamsterScraper.isXhamsterUrl(it) && it.contains("/videos/", ignoreCase = true)
                            }
                    } else null
                if (!xhDirectUrl.isNullOrBlank()) {
                    isDirectCatalogSite = true
                    addOptionIfNew("HD", "Best Available (HD)", "xHamster Stream", xhDirectUrl)
                }

                // 2. Collect embedded & saved stream links (HD, 4K, VR — Pixeldrain, Bunkr, Gofile, CyberFile, Filester, Magnets, etc.)
                val embeddedStreams = getEmbeddedStreamsForScene(scene)
                val existingLink = findSavedLinkForScene(scene)
                val isManualSavedScene = existingLink != null && existingLink.stashDbId.isNullOrBlank()

                addOptionIfNew("1080p", "Full HD (1080p)", "Attached Stream", embeddedStreams.urlHD.ifBlank { existingLink?.urlHD.orEmpty() })
                addOptionIfNew("1080p", "Full HD (1080p)", "Saved Magnet", embeddedStreams.magnetHD.ifBlank { existingLink?.magnet.orEmpty() })
                addOptionIfNew("1080p", "Full HD (1080p)", "Saved Torrent", existingLink?.torrentUrlHD)

                addOptionIfNew("4K", "Ultra HD (4K)", "Attached Stream", embeddedStreams.url4K.ifBlank { existingLink?.url4K.orEmpty() })
                addOptionIfNew("4K", "Ultra HD (4K)", "Saved Magnet", embeddedStreams.magnet4K.ifBlank { existingLink?.magnet4K.orEmpty() })
                addOptionIfNew("4K", "Ultra HD (4K)", "Saved Torrent", existingLink?.torrentUrl4K)

                addOptionIfNew("VR", "VR Edition", "Attached VR Stream", embeddedStreams.urlVR.ifBlank { existingLink?.urlVR.orEmpty() })
                addOptionIfNew("VR", "VR Edition", "Saved VR Magnet", embeddedStreams.magnetVR.ifBlank { existingLink?.magnetVR.orEmpty() })
                addOptionIfNew("VR", "VR Edition", "Saved VR Torrent", existingLink?.torrentUrlVR)

                // Also surface any supported hoster URLs stored in scene.sceneUrls (e.g., Pixeldrain/Bunkr/Gofile/Filester/CyberFile)
                scene.sceneUrls.forEach { urlEntry ->
                    if (com.example.network.HosterSourceInspector.isSupportedStreamHoster(urlEntry.url)) {
                        addOptionIfNew("HD", "Stream Source", "Scene Link", urlEntry.url)
                    }
                }

                // 3. Run torrent magnet scraper for StashDB / JAVStash / SexMex scenes to discover additional qualities
                // Skip heavy torrent scraping if this is a manually created scene that already has attached stream links/magnets
                val hasHdMagnet = collected.any { it.qualityKey == "1080p" && it.isMagnet }
                val has4kMagnet = collected.any { it.qualityKey == "4K" && it.isMagnet }
                val shouldRunTorrentScraper = !isDirectCatalogSite &&
                    !(isManualSavedScene && collected.isNotEmpty()) &&
                    (!hasHdMagnet || !has4kMagnet)

                if (shouldRunTorrentScraper) {
                    _downloadPreparationState.value = DownloadPreparationState.ExtractingSources(
                        sceneId = scene.id,
                        statusText = "Searching torrent magnets & qualities..."
                    )

                    val performersSource = if (scene.femalePerformers.isNotEmpty()) {
                        scene.femalePerformers
                    } else {
                        scene.allPerformers
                    }
                    val actorEntities = performersSource.mapNotNull { perf ->
                        val pName = perf.name.trim()
                        if (pName.isBlank()) null
                        else ActorEntity(id = perf.id, name = pName, imageUrl = perf.imageUrl.orEmpty())
                    }
                    val effectiveStudioName = scene.studioName?.trim()?.takeIf { it.isNotEmpty() }
                        ?: scene.parentStudioName?.trim()?.takeIf { it.isNotEmpty() }
                    val studioEntities = if (!effectiveStudioName.isNullOrBlank()) {
                        listOf(StudioEntity(id = scene.studioId ?: "studio", name = effectiveStudioName))
                    } else emptyList()
                    val parsedDate = StashDbApiService.parseDateToMillis(scene.date)
                    val effectiveCode = scene.code?.trim()?.takeIf { it.isNotEmpty() }
                        ?: StashDbApiService.extractJavCode(null, scene.title)
                    val searchTitle = if (!effectiveCode.isNullOrBlank() && !scene.title.contains(effectiveCode, ignoreCase = true)) {
                        "$effectiveCode ${scene.title}".trim()
                    } else {
                        scene.title
                    }

                    val torrentResult = fetchMagnetInternal(
                        title = searchTitle,
                        selectedActors = actorEntities,
                        selectedStudios = studioEntities,
                        assignedDate = parsedDate,
                        urlHD = scene.coverUrl.orEmpty(),
                        url4K = ""
                    )

                    if (torrentResult != null && torrentResult.hasResult) {
                        val siteLabel = torrentResult.sourceSite.ifBlank { "Torrent" }
                        addOptionIfNew(
                            qualityKey = "1080p",
                            displayTitle = "Full HD (1080p)",
                            sourceLabel = "Magnet • $siteLabel",
                            rawUri = torrentResult.magnet1080p?.takeIf { it.isNotBlank() } ?: torrentResult.url1080p
                        )
                        addOptionIfNew(
                            qualityKey = "4K",
                            displayTitle = "Ultra HD (4K)",
                            sourceLabel = "Magnet • $siteLabel",
                            rawUri = torrentResult.magnet2160p?.takeIf { it.isNotBlank() } ?: torrentResult.url2160p
                        )
                        addOptionIfNew(
                            qualityKey = "VR",
                            displayTitle = "VR Edition",
                            sourceLabel = "VR Magnet • $siteLabel",
                            rawUri = torrentResult.magnetVR?.takeIf { it.isNotBlank() } ?: torrentResult.urlVR
                        )
                    }
                }

                if (collected.isEmpty()) {
                    _downloadPreparationState.value = DownloadPreparationState.Error(
                        sceneId = scene.id,
                        message = "No downloadable stream links (Pixeldrain, Bunkr, Gofile, etc.) or torrent magnets were found for this scene. Attach a link to download it."
                    )
                    return@launch
                }

                // Sort options: attached stream hosters & 1080p -> 4K -> VR -> HD
                val qualityRank = mapOf("1080p" to 0, "4K" to 1, "VR" to 2, "HD" to 3)
                val orderedOptions = collected.sortedWith(
                    compareBy<DownloadQualityOption> { if (it.isMagnet) 1 else 0 }
                        .thenBy { qualityRank[it.qualityKey] ?: 9 }
                )

                val currentSettings = settings.value
                val tbKey = currentSettings.torboxApiKey.trim()
                val rdKey = currentSettings.realDebridApiKey.trim()
                val hasDebrid = tbKey.isNotEmpty() || rdKey.isNotEmpty()
                val magnetOptions = orderedOptions.filter { it.isMagnet }
                val hosterOptions = orderedOptions.filter { !it.isMagnet }

                val initialOptions = orderedOptions.map { opt ->
                    when {
                        opt.isMagnet && !hasDebrid -> opt.copy(cacheStatus = DownloadCacheStatus.UNKNOWN)
                        else -> opt
                    }
                }

                _downloadPreparationState.value = DownloadPreparationState.Ready(
                    sceneId = scene.id,
                    options = initialOptions,
                    isCheckingCache = hasDebrid && magnetOptions.isNotEmpty(),
                    hasDebridConfigured = hasDebrid,
                    isCheckingHosters = hosterOptions.isNotEmpty()
                )

                // 4. Run lightweight Hoster Probe + Debrid Cache Probe concurrently (NEVER extracts temporary CDN download URLs!)
                kotlinx.coroutines.coroutineScope {
                    val hosterJob = if (hosterOptions.isNotEmpty()) {
                        launch(Dispatchers.IO) {
                            hosterOptions.map { opt ->
                                async(Dispatchers.IO) {
                                    val inspected = com.example.network.HosterSourceInspector.inspectSource(opt.durableUri)
                                    val albumClips = if (inspected.clips.size > 1) {
                                        inspected.clips.map { clip ->
                                            val compositeId = com.example.network.HosterSourceInspector.buildCompositeClipSceneId(
                                                parentSceneId = scene.id,
                                                durableClipUri = clip.durableUri
                                            )
                                            val existingClipDl = repository.getDownloadBySceneId(compositeId)
                                            val liveStatus = existingClipDl?.let { dl ->
                                                when {
                                                    dl.status == com.example.data.local.entity.DownloadStatus.COMPLETED &&
                                                        dl.localFilePath.isNotBlank() &&
                                                        java.io.File(dl.localFilePath).exists() ->
                                                        com.example.data.local.entity.DownloadStatus.COMPLETED
                                                    com.example.data.local.entity.DownloadStatus.isPendingOrActive(dl.status) ->
                                                        dl.status
                                                    else -> null
                                                }
                                            }
                                            DownloadAlbumClip(
                                                clipId = compositeId,
                                                index = clip.index,
                                                title = clip.title,
                                                durableUri = clip.durableUri,
                                                sizeBytes = clip.sizeBytes,
                                                hosterName = clip.hosterName,
                                                compositeSceneId = compositeId,
                                                existingStatus = liveStatus
                                            )
                                        }
                                    } else {
                                        emptyList()
                                    }

                                    val resolvedStatus = when {
                                        albumClips.size > 1 -> DownloadCacheStatus.HOSTER_ALBUM
                                        !inspected.isOnline -> DownloadCacheStatus.HOSTER_OFFLINE
                                        inspected.hoster == com.example.network.HosterSourceInspector.SupportedHoster.DIRECT ->
                                            DownloadCacheStatus.DIRECT
                                        else -> DownloadCacheStatus.HOSTER_READY
                                    }

                                    _downloadPreparationState.update { current ->
                                        if (current !is DownloadPreparationState.Ready || current.sceneId != scene.id) {
                                            current
                                        } else {
                                            current.copy(
                                                options = current.options.map { existing ->
                                                    if (existing.id == opt.id) {
                                                        val updatedDisplayTitle = when {
                                                            albumClips.size > 1 -> inspected.albumTitle?.takeIf { it.isNotBlank() }
                                                                ?: "${inspected.hoster.displayName} Album"
                                                            !inspected.filenameHint.isNullOrBlank() &&
                                                                existing.displayTitle == "Stream Source" -> inspected.filenameHint
                                                            else -> existing.displayTitle
                                                        }
                                                        existing.copy(
                                                            displayTitle = updatedDisplayTitle,
                                                            durableUri = inspected.canonicalDurableUri,
                                                            cacheStatus = resolvedStatus,
                                                            hosterName = inspected.hoster.displayName,
                                                            filenameHint = inspected.filenameHint,
                                                            estimatedSizeBytes = inspected.estimatedSizeBytes ?: existing.estimatedSizeBytes,
                                                            albumTitle = inspected.albumTitle,
                                                            albumClips = albumClips
                                                        )
                                                    } else existing
                                                }
                                            )
                                        }
                                    }
                                }
                            }.awaitAll()

                            _downloadPreparationState.update { current ->
                                if (current !is DownloadPreparationState.Ready || current.sceneId != scene.id) {
                                    current
                                } else {
                                    current.copy(isCheckingHosters = false)
                                }
                            }
                        }
                    } else null

                    val debridJob = if (hasDebrid && magnetOptions.isNotEmpty()) {
                        launch(Dispatchers.IO) {
                            val orderEnum = when (currentSettings.debridOrder) {
                                "REAL_DEBRID_FIRST" -> com.example.network.debrid.DebridOrder.REAL_DEBRID_FIRST
                                "TORBOX_FIRST" -> com.example.network.debrid.DebridOrder.TORBOX_FIRST
                                else -> com.example.network.debrid.DebridOrder.AUTO
                            }

                            val magnetsMap = magnetOptions.associate { it.id to it.durableUri }
                            com.example.network.debrid.DebridCacheProber.probeBatch(
                                magnetsById = magnetsMap,
                                torboxApiKey = tbKey,
                                realDebridApiKey = rdKey,
                                debridOrder = orderEnum,
                                onAccountWarning = { warning ->
                                    _downloadPreparationState.update { current ->
                                        if (current !is DownloadPreparationState.Ready || current.sceneId != scene.id) {
                                            current
                                        } else {
                                            current.copy(accountWarning = warning)
                                        }
                                    }
                                },
                                onSingleResult = { optId, outcome ->
                                    _downloadPreparationState.update { current ->
                                        if (current !is DownloadPreparationState.Ready || current.sceneId != scene.id) {
                                            current
                                        } else {
                                            val newStatus = when (outcome.isCached) {
                                                true -> DownloadCacheStatus.CACHED
                                                false -> DownloadCacheStatus.UNCACHED
                                                null -> DownloadCacheStatus.UNKNOWN
                                            }
                                            current.copy(
                                                options = current.options.map { opt ->
                                                    if (opt.id == optId) {
                                                        opt.copy(
                                                            cacheStatus = newStatus,
                                                            cachedProviderName = outcome.providerName,
                                                            estimatedSizeBytes = outcome.estimatedSizeBytes ?: opt.estimatedSizeBytes
                                                        )
                                                    } else opt
                                                }
                                            )
                                        }
                                    }
                                }
                            )

                            _downloadPreparationState.update { current ->
                                if (current !is DownloadPreparationState.Ready || current.sceneId != scene.id) {
                                    current
                                } else {
                                    current.copy(
                                        isCheckingCache = false,
                                        options = current.options.map { opt ->
                                            if (opt.isMagnet && opt.cacheStatus == DownloadCacheStatus.CHECKING) {
                                                opt.copy(cacheStatus = DownloadCacheStatus.UNKNOWN)
                                            } else opt
                                        }
                                    )
                                }
                            }
                        }
                    } else null

                    hosterJob?.join()
                    debridJob?.join()
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _downloadPreparationState.value = DownloadPreparationState.Error(
                    sceneId = scene.id,
                    message = t.message?.takeIf { it.isNotBlank() } ?: "Failed to prepare download sources."
                )
            }
        }
    }

    /**
     * Enqueues the user-confirmed quality/hoster option from the Download Picker Bottom Sheet.
     * Stores ONLY the durable magnet/hoster URL — temporary signed CDN links are extracted Just-In-Time
     * inside SequentialDownloadService when this item reaches the front of the FIFO queue.
     */
    fun enqueuePreparedDownload(
        scene: StashScene,
        selectedOption: DownloadQualityOption,
        allOptions: List<DownloadQualityOption> = emptyList(),
        onResult: ((EnqueueDownloadOutcome) -> Unit)? = null
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val outcome: EnqueueDownloadOutcome = downloadQueueWriteMutex.withLock {
                val existing = repository.getDownloadBySceneId(scene.id)
                val backupUri = allOptions
                    .firstOrNull { !it.isAlbum && it.id != selectedOption.id && it.durableUri != selectedOption.durableUri }
                    ?.durableUri
                    .orEmpty()

                val resolvedBadgeLabel = if (!selectedOption.isMagnet && !selectedOption.hosterName.isNullOrBlank()) {
                    val h = selectedOption.hosterName
                    if (selectedOption.qualityKey.equals("HD", ignoreCase = true) || h.equals("Direct", ignoreCase = true)) {
                        h
                    } else {
                        "$h • ${selectedOption.qualityKey}"
                    }
                } else {
                    selectedOption.qualityKey
                }

                if (existing != null) {
                    when {
                        existing.status == com.example.data.local.entity.DownloadStatus.COMPLETED &&
                            existing.localFilePath.isNotBlank() &&
                            java.io.File(existing.localFilePath).exists() -> {
                            return@withLock EnqueueDownloadOutcome.ALREADY_COMPLETED
                        }

                        com.example.data.local.entity.DownloadStatus.isPendingOrActive(existing.status) -> {
                            com.example.downloads.DownloadQueueController.startDownloadService(getApplication())
                            return@withLock EnqueueDownloadOutcome.ALREADY_IN_QUEUE
                        }

                        else -> {
                            // Replace paused/failed/missing-completed row cleanly with the newly selected quality & durable URI
                            val sourceChanged = !existing.durableSourceUri.equals(selectedOption.durableUri, ignoreCase = true)
                            val hasResumablePart = !sourceChanged &&
                                existing.tempFilePath.isNotBlank() &&
                                java.io.File(existing.tempFilePath).let { it.exists() && it.length() > 0L }
                            if (sourceChanged || !hasResumablePart) {
                                com.example.downloads.DownloadStorage.deleteFilesForPaths(
                                    localFilePath = existing.localFilePath,
                                    tempFilePath = if (sourceChanged) existing.tempFilePath else ""
                                )
                            } else if (existing.localFilePath.isNotBlank()) {
                                com.example.downloads.DownloadStorage.deleteFilesForPaths(
                                    localFilePath = existing.localFilePath,
                                    tempFilePath = null
                                )
                            }
                            com.example.downloads.DownloadNotificationHelper.cancelCompletedNotification(getApplication(), existing.id)
                            com.example.downloads.DownloadDurationCache.remove(getApplication(), existing.id)

                            val now = System.currentTimeMillis()
                            val nextOrder = (repository.getMaxDownloadQueueOrder() ?: (now - 1L)) + 1L
                            val updated = existing.copy(
                                sourceType = selectedOption.sourceType,
                                durableSourceUri = selectedOption.durableUri,
                                backupSourceUri = backupUri,
                                preferredQuality = selectedOption.qualityKey,
                                resolvedQualityLabel = resolvedBadgeLabel,
                                status = com.example.data.local.entity.DownloadStatus.QUEUED,
                                statusDetail = if (selectedOption.cacheStatus == DownloadCacheStatus.UNCACHED) {
                                    "Queued (Uncached • Cloud)..."
                                } else {
                                    "Waiting in queue..."
                                },
                                downloadedBytes = if (hasResumablePart) existing.downloadedBytes else 0L,
                                totalBytes = if (hasResumablePart) {
                                    existing.totalBytes
                                } else {
                                    selectedOption.estimatedSizeBytes ?: 0L
                                },
                                progressPercent = if (hasResumablePart) existing.progressPercent else 0,
                                speedBytesPerSec = 0L,
                                tempFilePath = if (hasResumablePart) existing.tempFilePath else "",
                                localFilePath = "",
                                errorMessage = null,
                                queueOrder = nextOrder,
                                updatedAt = now
                            )
                            repository.upsertDownload(updated)
                            com.example.downloads.DownloadQueueController.startDownloadService(getApplication())
                            return@withLock EnqueueDownloadOutcome.REQUEUED
                        }
                    }
                }

                val isNonJav = StashDbApiService.isExplicitlyNonJavSource(scene)
                val isJav = !isNonJav && StashDbApiService.isJavScene(scene)
                val javCode = scene.code?.trim()?.takeIf { it.isNotEmpty() }
                    ?: if (isJav) StashDbApiService.extractStrictJavCode(scene)
                        ?: StashDbApiService.extractJavCode(scene.code, scene.title) else null

                val performersSummary = (scene.femalePerformers.ifEmpty { scene.allPerformers })
                    .map { it.name.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .joinToString(", ")

                val now = System.currentTimeMillis()
                val nextOrder = (repository.getMaxDownloadQueueOrder() ?: (now - 1L)) + 1L

                val entity = com.example.data.local.entity.DownloadEntity(
                    sceneId = scene.id,
                    title = scene.title.ifBlank { javCode ?: "Untitled Scene" },
                    javCode = javCode,
                    studioName = scene.studioName?.trim()?.takeIf { it.isNotEmpty() }
                        ?: scene.parentStudioName?.trim()?.takeIf { it.isNotEmpty() },
                    performersSummary = performersSummary,
                    coverUrl = scene.coverUrl.orEmpty(),
                    fallbackCoverUrl = scene.fallbackCoverUrl.orEmpty(),
                    isJavStash = !isNonJav && scene.isJavStash,
                    durationSeconds = scene.durationSeconds,
                    releaseDate = scene.date,
                    sceneJson = com.example.data.local.entity.serializeStashSceneForNotification(scene),
                    sourceType = selectedOption.sourceType,
                    durableSourceUri = selectedOption.durableUri,
                    backupSourceUri = backupUri,
                    preferredQuality = selectedOption.qualityKey,
                    resolvedQualityLabel = resolvedBadgeLabel,
                    status = com.example.data.local.entity.DownloadStatus.QUEUED,
                    statusDetail = if (selectedOption.cacheStatus == DownloadCacheStatus.UNCACHED) {
                        "Queued (Uncached • Cloud)..."
                    } else {
                        "Waiting in queue..."
                    },
                    totalBytes = selectedOption.estimatedSizeBytes ?: 0L,
                    queueOrder = nextOrder,
                    createdAt = now,
                    updatedAt = now
                )

                repository.upsertDownload(entity)
                com.example.downloads.DownloadQueueController.startDownloadService(getApplication())
                EnqueueDownloadOutcome.QUEUED
            }
            withContext(Dispatchers.Main) { onResult?.invoke(outcome) }
        }
    }

    /**
     * Enqueues multiple user-selected clips from a Pixeldrain list, Bunkr album, or Gofile folder
     * into the strict FIFO sequential download queue. Each clip stores ONLY its durable URI and
     * receives its own composite sceneId so clips download strictly one-by-one without colliding.
     */
    fun enqueueAlbumClipsDownload(
        scene: StashScene,
        parentOption: DownloadQualityOption,
        selectedClips: List<DownloadAlbumClip>,
        onResult: ((queuedCount: Int, skippedCount: Int) -> Unit)? = null
    ) {
        if (selectedClips.isEmpty()) {
            onResult?.invoke(0, 0)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val (queuedCount, skippedCount) = downloadQueueWriteMutex.withLock {
                val orderedClips = selectedClips.sortedBy { it.index }
                val isNonJav = StashDbApiService.isExplicitlyNonJavSource(scene)
                val isJav = !isNonJav && StashDbApiService.isJavScene(scene)
                val javCode = scene.code?.trim()?.takeIf { it.isNotEmpty() }
                    ?: if (isJav) StashDbApiService.extractStrictJavCode(scene)
                        ?: StashDbApiService.extractJavCode(scene.code, scene.title) else null
                val performersSummary = (scene.femalePerformers.ifEmpty { scene.allPerformers })
                    .map { it.name.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .joinToString(", ")
                val serializedScene = com.example.data.local.entity.serializeStashSceneForNotification(scene)
                val baseSceneTitle = scene.title.ifBlank { javCode ?: parentOption.albumTitle ?: "Album" }
                val resolvedStudio = scene.studioName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: scene.parentStudioName?.trim()?.takeIf { it.isNotEmpty() }

                val now = System.currentTimeMillis()
                var nextOrder = (repository.getMaxDownloadQueueOrder() ?: (now - 1L)) + 1L
                var queued = 0
                var skipped = 0

                for (clip in orderedClips) {
                    val existing = repository.getDownloadBySceneId(clip.compositeSceneId)
                    if (existing != null) {
                        val alreadyDone = existing.status == com.example.data.local.entity.DownloadStatus.COMPLETED &&
                            existing.localFilePath.isNotBlank() &&
                            java.io.File(existing.localFilePath).exists()
                        if (alreadyDone || com.example.data.local.entity.DownloadStatus.isPendingOrActive(existing.status)) {
                            skipped++
                            continue
                        }
                        val sourceChanged = !existing.durableSourceUri.equals(clip.durableUri, ignoreCase = true)
                        val hasResumablePart = !sourceChanged &&
                            existing.tempFilePath.isNotBlank() &&
                            java.io.File(existing.tempFilePath).let { it.exists() && it.length() > 0L }
                        if (sourceChanged || !hasResumablePart) {
                            com.example.downloads.DownloadStorage.deleteFilesForPaths(
                                localFilePath = existing.localFilePath,
                                tempFilePath = if (sourceChanged) existing.tempFilePath else ""
                            )
                        } else if (existing.localFilePath.isNotBlank()) {
                            com.example.downloads.DownloadStorage.deleteFilesForPaths(
                                localFilePath = existing.localFilePath,
                                tempFilePath = null
                            )
                        }
                        com.example.downloads.DownloadNotificationHelper.cancelCompletedNotification(getApplication(), existing.id)
                        com.example.downloads.DownloadDurationCache.remove(getApplication(), existing.id)

                        // Re-queue previously failed/paused/missing-completed clip cleanly
                        val updated = existing.copy(
                            sourceType = com.example.data.local.entity.DownloadSourceType.HOSTER_URL,
                            durableSourceUri = clip.durableUri,
                            preferredQuality = parentOption.qualityKey,
                            resolvedQualityLabel = "${clip.hosterName} • #${clip.index}",
                            status = com.example.data.local.entity.DownloadStatus.QUEUED,
                            statusDetail = "Waiting in queue...",
                            downloadedBytes = if (hasResumablePart) existing.downloadedBytes else 0L,
                            totalBytes = if (hasResumablePart) {
                                existing.totalBytes
                            } else {
                                clip.sizeBytes ?: 0L
                            },
                            progressPercent = if (hasResumablePart) existing.progressPercent else 0,
                            speedBytesPerSec = 0L,
                            tempFilePath = if (hasResumablePart) existing.tempFilePath else "",
                            localFilePath = "",
                            errorMessage = null,
                            queueOrder = nextOrder++,
                            updatedAt = System.currentTimeMillis()
                        )
                        repository.upsertDownload(updated)
                        queued++
                        continue
                    }

                    val cleanClipTitle = clip.title
                        .replace(Regex("(?i)\\.(mp4|m4v|mkv|webm|mov|avi|ts)$"), "")
                        .trim()
                    val itemDisplayTitle = if (cleanClipTitle.isNotEmpty() && !cleanClipTitle.equals(baseSceneTitle, ignoreCase = true)) {
                        "$baseSceneTitle • $cleanClipTitle"
                    } else {
                        "$baseSceneTitle • Part ${clip.index}"
                    }

                    val entity = com.example.data.local.entity.DownloadEntity(
                        sceneId = clip.compositeSceneId,
                        title = itemDisplayTitle,
                        javCode = javCode,
                        studioName = resolvedStudio,
                        performersSummary = performersSummary,
                        coverUrl = scene.coverUrl.orEmpty(),
                        fallbackCoverUrl = scene.fallbackCoverUrl.orEmpty(),
                        isJavStash = scene.isJavStash,
                        durationSeconds = scene.durationSeconds,
                        releaseDate = scene.date,
                        sceneJson = serializedScene,
                        sourceType = com.example.data.local.entity.DownloadSourceType.HOSTER_URL,
                        durableSourceUri = clip.durableUri,
                        backupSourceUri = "",
                        preferredQuality = parentOption.qualityKey,
                        resolvedQualityLabel = "${clip.hosterName} • #${clip.index}",
                        status = com.example.data.local.entity.DownloadStatus.QUEUED,
                        statusDetail = "Waiting in queue...",
                        totalBytes = clip.sizeBytes ?: 0L,
                        queueOrder = nextOrder++,
                        createdAt = now + queued,
                        updatedAt = now + queued
                    )
                    repository.upsertDownload(entity)
                    queued++
                }

                if (queued > 0) {
                    com.example.downloads.DownloadQueueController.startDownloadService(getApplication())
                }
                queued to skipped
            }

            withContext(Dispatchers.Main) {
                onResult?.invoke(queuedCount, skippedCount)
            }
        }
    }

    fun pauseDownload(downloadId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateDownloadStatus(
                id = downloadId,
                status = com.example.data.local.entity.DownloadStatus.PAUSED,
                statusDetail = "Paused"
            )
            com.example.downloads.DownloadQueueController.abortActiveDownloadIfMatching(downloadId)
        }
    }

    fun resumeDownload(downloadId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            downloadQueueWriteMutex.withLock {
                val existing = repository.getDownloadById(downloadId) ?: return@withLock
                val hasResumablePart = existing.tempFilePath.isNotBlank() &&
                    java.io.File(existing.tempFilePath).let { it.exists() && it.length() > 0L }
                val minOrder = repository.getMinQueuedDownloadOrder()
                val targetOrder = if (minOrder != null) minOrder - 1L else System.currentTimeMillis()
                repository.requeueDownload(
                    id = downloadId,
                    queueOrder = targetOrder,
                    resetProgress = !hasResumablePart
                )
                com.example.downloads.DownloadQueueController.enqueueWorkerIfNeeded(getApplication())
            }
        }
    }

    fun retryDownload(downloadId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            downloadQueueWriteMutex.withLock {
                val existing = repository.getDownloadById(downloadId) ?: return@withLock
                if (existing.durableSourceUri.isNotBlank()) {
                    com.example.network.debrid.DebridManager.invalidateCache(existing.durableSourceUri)
                }
                if (existing.backupSourceUri.isNotBlank()) {
                    com.example.network.debrid.DebridManager.invalidateCache(existing.backupSourceUri)
                }
                com.example.downloads.DownloadNotificationHelper.cancelCompletedNotification(getApplication(), downloadId)
                com.example.downloads.DownloadDurationCache.remove(getApplication(), downloadId)
                val hasResumablePart = existing.tempFilePath.isNotBlank() &&
                    java.io.File(existing.tempFilePath).let { it.exists() && it.length() > 0L }
                val nextOrder = (repository.getMaxDownloadQueueOrder() ?: System.currentTimeMillis()) + 1L
                repository.requeueDownload(
                    id = downloadId,
                    queueOrder = nextOrder,
                    resetProgress = !hasResumablePart
                )
                com.example.downloads.DownloadQueueController.enqueueWorkerIfNeeded(getApplication())
            }
        }
    }

    fun moveDownloadToTop(downloadId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            downloadQueueWriteMutex.withLock {
                val existing = repository.getDownloadById(downloadId) ?: return@withLock
                val hasResumablePart = existing.tempFilePath.isNotBlank() &&
                    java.io.File(existing.tempFilePath).let { it.exists() && it.length() > 0L }
                val minOrder = repository.getMinQueuedDownloadOrder() ?: System.currentTimeMillis()
                repository.requeueDownload(
                    id = downloadId,
                    queueOrder = minOrder - 1L,
                    resetProgress = !hasResumablePart
                )
                com.example.downloads.DownloadQueueController.enqueueWorkerIfNeeded(getApplication())
            }
        }
    }

    fun pauseAllDownloads() {
        viewModelScope.launch(Dispatchers.IO) {
            repository.pauseAllActiveDownloads()
            com.example.downloads.DownloadQueueController.abortAllActiveDownloads()
        }
    }

    fun resumeAllDownloads() {
        viewModelScope.launch(Dispatchers.IO) {
            downloadQueueWriteMutex.withLock {
                repository.resumeAllPausedDownloads()
                com.example.downloads.DownloadQueueController.enqueueWorkerIfNeeded(getApplication())
            }
        }
    }

    fun deleteDownload(downloadId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            com.example.downloads.DownloadQueueController.abortActiveDownloadIfMatching(downloadId)
            val existing = downloadQueueWriteMutex.withLock {
                val found = repository.getDownloadById(downloadId)
                repository.deleteDownloadById(downloadId)
                found
            }
            com.example.downloads.DownloadNotificationHelper.cancelCompletedNotification(getApplication(), downloadId)
            com.example.downloads.DownloadDurationCache.remove(getApplication(), downloadId)
            if (existing != null) {
                com.example.downloads.DownloadStorage.deleteFilesForPaths(
                    localFilePath = existing.localFilePath,
                    tempFilePath = existing.tempFilePath
                )
            }
        }
    }

    fun clearCompletedDownloads() {
        viewModelScope.launch(Dispatchers.IO) {
            val completed = downloadQueueWriteMutex.withLock {
                val list = repository.getCompletedDownloadsOnce()
                repository.deleteAllCompletedDownloads()
                list
            }
            val ids = completed.map { it.id }
            com.example.downloads.DownloadDurationCache.removeAll(getApplication(), ids)
            completed.forEach { item ->
                com.example.downloads.DownloadNotificationHelper.cancelCompletedNotification(getApplication(), item.id)
                com.example.downloads.DownloadStorage.deleteFilesForPaths(
                    localFilePath = item.localFilePath,
                    tempFilePath = item.tempFilePath
                )
            }
        }
    }

    fun playDownloadedScene(
        download: com.example.data.local.entity.DownloadEntity,
        onFileMissing: (() -> Unit)? = null
    ) {
        val file = java.io.File(download.localFilePath)
        if (download.localFilePath.isBlank() || !file.exists() || file.length() <= 0L) {
            onFileMissing?.invoke()
            return
        }
        val displayTitle = if (download.isJavStash) {
            download.javCode?.takeIf { it.isNotBlank() } ?: download.title
        } else {
            download.title
        }.ifBlank { "Offline Scene" }

        val localUri = android.net.Uri.fromFile(file).toString()
        val qualityLabel = download.resolvedQualityLabel.ifBlank { "Offline" }
        val formatHint = when (file.extension.lowercase(Locale.US)) {
            "mkv" -> "MKV"
            "webm" -> "WEBM"
            "mov" -> "MOV"
            "ts", "m2ts" -> "TS"
            else -> "MP4"
        }
        resolveVideoJob?.cancel()
        resolveVideoJob = null
        kanimeStreamJob?.cancel()
        kanimeStreamJob = null
        lastInlineCardId = null
        _videoResolutionError.value = null
        _resolvingCardId.value = null
        _resolvingVideoStatus.value = null
        _activeInlineVideo.value = null
        _activeVideo.value = ActiveVideoPlayback(
            title = displayTitle,
            qualities = listOf(
                StreamQuality(
                    quality = "$qualityLabel • Offline",
                    url = localUri,
                    format = formatHint,
                    isDefault = true
                )
            ),
            subtitles = emptyList(),
            headers = emptyMap(),
            initialPositionMs = 0L,
            startInLandscape = true,
            startInVrMode = false
        )
    }

    fun openDownloadedSceneDetails(download: com.example.data.local.entity.DownloadEntity) {
        val scene = download.toStashScene()
        navigateTo(ScreenState.StashSceneDetails(scene))
    }

    fun setHideHomeCatalogSortLabels(hide: Boolean) {
        updateSettings { current ->
            if (current.hideHomeCatalogSortLabels == hide) current else current.copy(hideHomeCatalogSortLabels = hide)
        }
    }

    fun updateCustomCatalogName(catalogId: String, customName: String?) {
        val cleanId = catalogId.trim()
        if (cleanId.isEmpty()) return
        updateSettings { current ->
            val updated = com.example.data.local.entity.parseCustomCatalogNames(current.customCatalogNamesJson)
                .toMutableMap()
            val trimmed = customName?.trim().orEmpty()
            if (trimmed.isEmpty()) {
                updated.remove(cleanId)
            } else {
                updated[cleanId] = trimmed
            }
            val nextJson = com.example.data.local.entity.serializeCustomCatalogNames(updated)
            if (nextJson == current.customCatalogNamesJson) current else current.copy(customCatalogNamesJson = nextJson)
        }
    }

    fun playLocalVideoUri(
        uri: android.net.Uri,
        displayTitle: String? = null,
        mimeType: String? = null
    ) {
        val appContext = getApplication<Application>()
        var resolvedName = displayTitle?.trim().orEmpty()
        var resolvedMime = mimeType?.trim().orEmpty()

        if (resolvedName.isEmpty() || resolvedMime.isEmpty()) {
            runCatching {
                appContext.contentResolver.query(
                    uri,
                    arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val queried = cursor.getString(idx)?.trim().orEmpty()
                            if (resolvedName.isEmpty() && queried.isNotEmpty()) {
                                resolvedName = queried
                            }
                        }
                    }
                }
                if (resolvedMime.isEmpty()) {
                    resolvedMime = appContext.contentResolver.getType(uri).orEmpty()
                }
            }
        }

        val cleanTitle = resolvedName
            .substringAfterLast('/')
            .substringBeforeLast('.', missingDelimiterValue = resolvedName.substringAfterLast('/'))
            .trim()
            .ifBlank { "Local Video" }

        val lowerName = (resolvedName.ifBlank { uri.lastPathSegment.orEmpty() }).lowercase()
        val lowerMime = resolvedMime.lowercase()
        val formatLabel = when {
            lowerName.endsWith(".mkv") || lowerMime.contains("matroska") -> "MKV"
            lowerName.endsWith(".webm") || lowerMime.contains("webm") -> "WEBM"
            lowerName.endsWith(".ts") || lowerName.endsWith(".m2ts") || lowerMime.contains("mp2t") -> "TS"
            lowerName.endsWith(".m3u8") || lowerMime.contains("mpegurl") -> "HLS"
            lowerName.endsWith(".mov") || lowerMime.contains("quicktime") -> "MOV"
            else -> "MP4"
        }

        resolveVideoJob?.cancel()
        resolveVideoJob = null
        kanimeStreamJob?.cancel()
        kanimeStreamJob = null
        lastInlineCardId = null
        _videoResolutionError.value = null
        _resolvingCardId.value = null
        _resolvingVideoStatus.value = null
        _activeInlineVideo.value = null
        _activeVideo.value = ActiveVideoPlayback(
            title = cleanTitle,
            qualities = listOf(
                StreamQuality(
                    quality = "Local • $formatLabel",
                    url = uri.toString(),
                    format = formatLabel,
                    isDefault = true
                )
            ),
            subtitles = emptyList(),
            headers = emptyMap(),
            initialPositionMs = 0L,
            startInLandscape = true,
            startInVrMode = false
        )
    }

    fun playExternalStreamUrl(rawUrl: String, customTitle: String? = null): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return "Please enter a stream URL"
        val parsedUri = runCatching { android.net.Uri.parse(trimmed) }.getOrNull()
        val scheme = parsedUri?.scheme?.lowercase().orEmpty()
        val host = parsedUri?.host?.trim().orEmpty()
        if ((scheme != "http" && scheme != "https") || host.isEmpty()) {
            return "Enter a valid http:// or https:// stream URL"
        }

        val lowerPath = trimmed.substringBefore('?').substringBefore('#').lowercase()
        val formatLabel = when {
            lowerPath.endsWith(".m3u8") || trimmed.contains(".m3u8", ignoreCase = true) -> "HLS"
            lowerPath.endsWith(".mpd") || trimmed.contains(".mpd", ignoreCase = true) -> "DASH"
            lowerPath.endsWith(".mkv") -> "MKV"
            lowerPath.endsWith(".webm") -> "WEBM"
            lowerPath.endsWith(".ts") || lowerPath.endsWith(".m2ts") -> "TS"
            else -> "MP4"
        }

        val derivedTitle = customTitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: parsedUri?.lastPathSegment
                ?.substringBeforeLast('.')
                ?.replace('_', ' ')
                ?.replace('-', ' ')
                ?.trim()
                ?.takeIf { it.length >= 2 }
            ?: host

        resolveVideoJob?.cancel()
        resolveVideoJob = null
        kanimeStreamJob?.cancel()
        kanimeStreamJob = null
        lastInlineCardId = null
        _videoResolutionError.value = null
        _resolvingCardId.value = null
        _resolvingVideoStatus.value = null
        _activeInlineVideo.value = null
        _activeVideo.value = ActiveVideoPlayback(
            title = derivedTitle,
            qualities = listOf(
                StreamQuality(
                    quality = "Stream • $formatLabel",
                    url = trimmed,
                    format = formatLabel,
                    isDefault = true
                )
            ),
            subtitles = emptyList(),
            headers = emptyMap(),
            initialPositionMs = 0L,
            startInLandscape = true,
            startInVrMode = false
        )
        return null
    }
}
