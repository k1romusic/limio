package com.k1romusic.limio.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.k1romusic.limio.BuildConfig
import com.k1romusic.limio.data.AggregatedSources
import com.k1romusic.limio.data.CatalogRepository
import com.k1romusic.limio.data.IptvRepository
import com.k1romusic.limio.data.LimioStorage
import com.k1romusic.limio.data.SourceAggregator
import com.k1romusic.limio.data.TrailerRepository
import com.k1romusic.limio.update.LimioRemoteConfig
import com.k1romusic.limio.update.LimioUpdateManager
import com.k1romusic.limio.model.CatalogRow
import com.k1romusic.limio.model.CastMember
import com.k1romusic.limio.model.EpisodeItem
import com.k1romusic.limio.model.MediaCard
import com.k1romusic.limio.model.MediaDetails
import com.k1romusic.limio.model.NavSection
import com.k1romusic.limio.model.OnlineStreamOption
import com.k1romusic.limio.model.PersonDetails
import com.k1romusic.limio.model.PlaybackRequest
import com.k1romusic.limio.model.SeasonSummary
import com.k1romusic.limio.model.TorrentReleaseOption
import com.k1romusic.limio.model.TrailerItem
import com.k1romusic.limio.model.TvChannel
import com.k1romusic.limio.model.WatchHistoryEntry
import com.k1romusic.limio.util.LimioLogger
import com.k1romusic.limio.util.LimioTelemetry
import com.k1romusic.limio.util.TvCapabilities
import com.k1romusic.limio.util.TvCapabilitiesDetector
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

sealed interface ScreenRoute {
    data object Browse : ScreenRoute
    data class Details(val mediaType: String, val mediaId: Int) : ScreenRoute
    data class Person(val personId: Int) : ScreenRoute
    data class Player(val request: PlaybackRequest) : ScreenRoute
}

class LimioViewModel(
    app: Application,
    private val savedStateHandle: SavedStateHandle
) : AndroidViewModel(app) {

    constructor(app: Application) : this(app, SavedStateHandle())

    companion object {
        private const val KEY_SAVED_SECTION = "limio_active_section"
        private const val KEY_SAVED_ROUTE_KIND = "limio_route_kind"
        private const val KEY_SAVED_MEDIA_TYPE = "limio_route_media_type"
        private const val KEY_SAVED_ENTITY_ID = "limio_route_entity_id"
    }

    val storage = LimioStorage(app.applicationContext, loadAsync = true)
    val updateManager = LimioUpdateManager(app.applicationContext)
    private val _tvCapabilities = MutableStateFlow(TvCapabilitiesDetector.detect(app.applicationContext))
    val tvCapabilities: StateFlow<TvCapabilities> = _tvCapabilities.asStateFlow()

    fun refreshTvCapabilities(activity: Activity) {
        val detected = TvCapabilitiesDetector.detect(activity, activity)
        _tvCapabilities.value = detected
        LimioTelemetry.updateTvHardwareContext(detected)
    }
    private val catalogRepo = CatalogRepository()
    private val sourceAggregator = SourceAggregator()
    private val trailerRepo = TrailerRepository()
    private val iptvRepo = IptvRepository()

    private val backStack = ArrayDeque<ScreenRoute>()

    private val _currentRoute = MutableStateFlow<ScreenRoute>(ScreenRoute.Browse)
    val currentRoute: StateFlow<ScreenRoute> = _currentRoute.asStateFlow()

    private val _activeSection = MutableStateFlow(NavSection.HOME)
    val activeSection: StateFlow<NavSection> = _activeSection.asStateFlow()

    private val sectionRowsCache = HashMap<NavSection, List<CatalogRow>>()
    private val filteredCatalogCache = HashMap<String, List<MediaCard>>()
    private val sectionFilterState = HashMap<NavSection, Triple<String, String, String>>()
    private val lastFocusedBrowseKeys = HashMap<NavSection, String>()
    private val shelfScrollOffsets = HashMap<String, Pair<Int, Int>>()
    private var sectionLoadJob: Job? = null
    private var filteredLoadJob: Job? = null
    private var tvLoadJob: Job? = null
    private var prefetchJob: Job? = null
    private var focusPrefetchJob: Job? = null
    private var detailsLoadJob: Job? = null
    private var seasonLoadJob: Job? = null
    private var trailersLoadJob: Job? = null
    private var personLoadJob: Job? = null
    private var quickStartJob: Job? = null
    private var trailerLaunchJob: Job? = null
    private var episodeSwitchJob: Job? = null
    private var nextEpisodePrefetchJob: Job? = null
    private var tvProbeJob: Job? = null
    private var sourceTorrentsJob: Job? = null
    private var sourceOnlineJob: Job? = null
    private var detailsTorrentsWarmJob: Job? = null
    private val focusKeyEntityRegex = Regex("""(?:^|_)(movie|tv):(\d+)$""")

    private val _rows = MutableStateFlow<List<CatalogRow>>(emptyList())
    val rows: StateFlow<List<CatalogRow>> = _rows.asStateFlow()

    private val _isLoadingSection = MutableStateFlow(false)
    val isLoadingSection: StateFlow<Boolean> = _isLoadingSection.asStateFlow()

    private val _catalogPresetId = MutableStateFlow("all")
    val catalogPresetId: StateFlow<String> = _catalogPresetId.asStateFlow()

    private val _catalogGenreId = MutableStateFlow("")
    val catalogGenreId: StateFlow<String> = _catalogGenreId.asStateFlow()

    private val _catalogYearId = MutableStateFlow("")
    val catalogYearId: StateFlow<String> = _catalogYearId.asStateFlow()

    private val _filteredCatalogCards = MutableStateFlow<List<MediaCard>>(emptyList())
    val filteredCatalogCards: StateFlow<List<MediaCard>> = _filteredCatalogCards.asStateFlow()

    private val _isLoadingFilteredCatalog = MutableStateFlow(false)
    val isLoadingFilteredCatalog: StateFlow<Boolean> = _isLoadingFilteredCatalog.asStateFlow()

    // Search state (supports both text/voice query AND Zona/Kinopoisk-style Type + Genre + Year filters)
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchMediaType = MutableStateFlow("")
    val searchMediaType: StateFlow<String> = _searchMediaType.asStateFlow()

    private val _searchGenreId = MutableStateFlow("")
    val searchGenreId: StateFlow<String> = _searchGenreId.asStateFlow()

    private val _searchYearId = MutableStateFlow("")
    val searchYearId: StateFlow<String> = _searchYearId.asStateFlow()

    private val _searchResults = MutableStateFlow<List<MediaCard>>(emptyList())
    val searchResults: StateFlow<List<MediaCard>> = _searchResults.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()
    private var searchJob: Job? = null

    // Live TV state
    private val _tvChannels = MutableStateFlow<List<TvChannel>>(emptyList())
    val tvChannels: StateFlow<List<TvChannel>> = _tvChannels.asStateFlow()

    private val _isLoadingTv = MutableStateFlow(false)
    val isLoadingTv: StateFlow<Boolean> = _isLoadingTv.asStateFlow()

    // Details & Seasons & Sources state
    private val _activeDetails = MutableStateFlow<MediaDetails?>(null)
    val activeDetails: StateFlow<MediaDetails?> = _activeDetails.asStateFlow()

    private val _isLoadingDetails = MutableStateFlow(false)
    val isLoadingDetails: StateFlow<Boolean> = _isLoadingDetails.asStateFlow()

    private val _selectedSeason = MutableStateFlow(1)
    val selectedSeason: StateFlow<Int> = _selectedSeason.asStateFlow()

    private val _seasonEpisodes = MutableStateFlow<List<EpisodeItem>>(emptyList())
    val seasonEpisodes: StateFlow<List<EpisodeItem>> = _seasonEpisodes.asStateFlow()

    private val _isLoadingEpisodes = MutableStateFlow(false)
    val isLoadingEpisodes: StateFlow<Boolean> = _isLoadingEpisodes.asStateFlow()

    private val _sourceSheetTarget = MutableStateFlow<Pair<Int, Int>?>(null) // (season, episode) or (0,0) for movie
    val sourceSheetTarget: StateFlow<Pair<Int, Int>?> = _sourceSheetTarget.asStateFlow()

    private val _sourcePickerInitialTab = MutableStateFlow(1) // 1 = Torrents (default when clicking ⚡ Торренты), 0 = Online
    val sourcePickerInitialTab: StateFlow<Int> = _sourcePickerInitialTab.asStateFlow()

    private val _sources = MutableStateFlow<AggregatedSources?>(null)
    val sources: StateFlow<AggregatedSources?> = _sources.asStateFlow()

    private val _isLoadingSources = MutableStateFlow(false)
    val isLoadingSources: StateFlow<Boolean> = _isLoadingSources.asStateFlow()

    private val _isLoadingTorrents = MutableStateFlow(false)
    val isLoadingTorrents: StateFlow<Boolean> = _isLoadingTorrents.asStateFlow()

    private val _isLoadingOnlineSources = MutableStateFlow(false)
    val isLoadingOnlineSources: StateFlow<Boolean> = _isLoadingOnlineSources.asStateFlow()

    private val _isQuickStarting = MutableStateFlow(false)
    val isQuickStarting: StateFlow<Boolean> = _isQuickStarting.asStateFlow()

    private val _quickStartNotice = MutableStateFlow("")
    val quickStartNotice: StateFlow<String> = _quickStartNotice.asStateFlow()

    private val _quickStartTarget = MutableStateFlow<Pair<Int, Int>?>(null)
    val quickStartTarget: StateFlow<Pair<Int, Int>?> = _quickStartTarget.asStateFlow()

    private val _trailers = MutableStateFlow<List<TrailerItem>>(emptyList())
    val trailers: StateFlow<List<TrailerItem>> = _trailers.asStateFlow()

    private val _isLoadingTrailers = MutableStateFlow(false)
    val isLoadingTrailers: StateFlow<Boolean> = _isLoadingTrailers.asStateFlow()

    private val _isLaunchingTrailer = MutableStateFlow(false)
    val isLaunchingTrailer: StateFlow<Boolean> = _isLaunchingTrailer.asStateFlow()

    // Person filmography state
    private val _personDetails = MutableStateFlow<PersonDetails?>(null)
    val personDetails: StateFlow<PersonDetails?> = _personDetails.asStateFlow()

    private val _isLoadingPerson = MutableStateFlow(false)
    val isLoadingPerson: StateFlow<Boolean> = _isLoadingPerson.asStateFlow()

    private val createdAtMs: Long = System.currentTimeMillis()

    init {
        LimioTelemetry.updateTvHardwareContext(_tvCapabilities.value)
        LimioRemoteConfig.initFromCache(app.applicationContext)
        val restoredSectionName = savedStateHandle.get<String>(KEY_SAVED_SECTION)
        val restoredRouteKind = savedStateHandle.get<String>(KEY_SAVED_ROUTE_KIND)
        val restoredType = savedStateHandle.get<String>(KEY_SAVED_MEDIA_TYPE).orEmpty().ifBlank { "movie" }
        val restoredId = savedStateHandle.get<Int>(KEY_SAVED_ENTITY_ID) ?: 0

        val initialSection = restoredSectionName?.let { name ->
            NavSection.entries.firstOrNull { it.name == name }
        } ?: NavSection.HOME
        selectSection(initialSection)

        if (restoredRouteKind == "details" && restoredId > 0) {
            openDetails(restoredType, restoredId)
        } else if (restoredRouteKind == "person" && restoredId > 0) {
            openPerson(restoredId)
        }

        checkNewEpisodesForWatchedSeries()
        viewModelScope.launch {
            // Defer non-critical config & OTA checks past initial cold catalog render & wait for scroll idle
            delay(4_500L)
            awaitScrollIdle(cooldownMs = 900L, maxWaitMs = 10_000L)
            LimioRemoteConfig.refreshAsync(app.applicationContext)
            awaitScrollIdle(cooldownMs = 900L, maxWaitMs = 6_000L)
            if (updateManager.shouldAutoCheckOnResume()) {
                updateManager.checkForUpdates(silent = true, autoInstall = false)
            }
        }
    }

    private suspend fun awaitScrollIdle(cooldownMs: Long = 900L, maxWaitMs: Long = 10_000L) {
        val start = System.currentTimeMillis()
        while (LimioImageCache.isRecentlyScrolling(cooldownMs) &&
            (System.currentTimeMillis() - start) < maxWaitMs
        ) {
            delay(200L)
        }
    }

    fun checkUpdatesManually() {
        viewModelScope.launch {
            updateManager.checkForUpdates(silent = false)
            updateManager.reopenPromptIfAvailable()
        }
    }

    fun checkUpdatesOnResumeIfStale(nowMs: Long = System.currentTimeMillis()) {
        // Never fire OTA network requests on the initial cold-start onResume() (~20ms after onCreate);
        // init{} already schedules the deferred startup check once the catalog & scroll settle!
        if (nowMs - createdAtMs < 5_000L) return
        if (updateManager.shouldAutoCheckOnResume(nowMs)) {
            viewModelScope.launch {
                awaitScrollIdle(cooldownMs = 900L, maxWaitMs = 6_000L)
                updateManager.checkForUpdates(silent = true, autoInstall = false)
            }
        }
    }

    fun startOtaInstall(context: Context) {
        viewModelScope.launch {
            updateManager.downloadAndInstallUpdate(context)
        }
    }

    fun onActivityResumed(activity: Activity) {
        viewModelScope.launch {
            updateManager.resumePendingInstallIfPermitted(activity)
        }
    }

    fun rememberBrowseFocusKey(section: NavSection, itemKey: String) {
        if (itemKey.isNotBlank()) {
            lastFocusedBrowseKeys[section] = itemKey
            val m = focusKeyEntityRegex.find(itemKey)
            if (m != null) {
                val mType = m.groupValues[1]
                val mId = m.groupValues[2].toIntOrNull() ?: 0
                if (mId > 0 && catalogRepo.getCachedDetails(mType, mId) == null) {
                    focusPrefetchJob?.cancel()
                    focusPrefetchJob = viewModelScope.launch {
                        delay(700L)
                        val det = catalogRepo.getMediaDetails(mType, mId)
                        if (det != null && det.isSeries && det.seasons.isNotEmpty()) {
                            val saved = storage.getHistoryEntry(det.mediaKey)
                            val sNum = when {
                                saved != null && det.seasons.any { it.seasonNumber == saved.seasonNumber } -> saved.seasonNumber
                                det.seasons.any { it.seasonNumber == 1 } -> 1
                                else -> det.seasons.first().seasonNumber
                            }
                            catalogRepo.getSeasonEpisodes(det.id, sNum)
                        }
                    }
                }
            }
        }
    }

    fun getRememberedBrowseFocusKey(section: NavSection): String =
        lastFocusedBrowseKeys[section].orEmpty()

    fun saveShelfScroll(section: NavSection, rowId: String, firstIndex: Int, scrollOffset: Int) {
        shelfScrollOffsets["${section.name}|$rowId"] = firstIndex to scrollOffset
    }

    fun getShelfScroll(section: NavSection, rowId: String): Pair<Int, Int> =
        shelfScrollOffsets["${section.name}|$rowId"] ?: (0 to 0)

    fun reloadCurrentSection() {
        val sec = _activeSection.value
        if (sec == NavSection.LIVE_TV) {
            reloadLiveTvChannels()
            return
        }
        if (sec.supportsCatalogFilters && (_catalogPresetId.value != "all" || _catalogGenreId.value.isNotBlank() || _catalogYearId.value.isNotBlank())) {
            val cacheKey = "${sec.name}|${_catalogPresetId.value}|${_catalogGenreId.value}|${_catalogYearId.value}"
            filteredCatalogCache.remove(cacheKey)
            refreshFilteredCatalogIfNeeded(sec)
            return
        }
        sectionRowsCache.remove(sec)
        loadCatalogSection(sec)
    }

    fun selectCatalogPreset(presetId: String) {
        val sec = _activeSection.value
        if (!sec.supportsCatalogFilters) return
        if (_catalogPresetId.value == presetId) return
        _catalogPresetId.value = presetId
        // If switching to a current-year novelty preset, clear any older year chip to prevent empty contradictions
        if (com.k1romusic.limio.model.CatalogFilterCatalog.isNoveltyPreset(sec, presetId)) {
            _catalogYearId.value = ""
        }
        sectionFilterState[sec] = Triple(presetId, _catalogGenreId.value, _catalogYearId.value)
        refreshFilteredCatalogIfNeeded(sec)
    }

    fun selectCatalogGenre(genreId: String) {
        val sec = _activeSection.value
        if (!sec.supportsCatalogFilters) return
        if (_catalogGenreId.value == genreId) return
        _catalogGenreId.value = genreId
        sectionFilterState[sec] = Triple(_catalogPresetId.value, genreId, _catalogYearId.value)
        refreshFilteredCatalogIfNeeded(sec)
    }

    fun selectCatalogYear(yearId: String) {
        val sec = _activeSection.value
        if (!sec.supportsCatalogFilters) return
        if (_catalogYearId.value == yearId) return
        _catalogYearId.value = yearId
        val curYearStr = com.k1romusic.limio.model.CatalogFilterCatalog.currentYear().toString()
        // If user picks an older year while on a novelty preset, switch preset smoothly to matching non-novelty scope
        if (yearId.isNotBlank() && yearId != curYearStr &&
            com.k1romusic.limio.model.CatalogFilterCatalog.isNoveltyPreset(sec, _catalogPresetId.value)
        ) {
            _catalogPresetId.value = when (_catalogPresetId.value) {
                "ru_new" -> "ru_popular"
                "foreign_new" -> if (sec == NavSection.SERIES) "foreign_popular" else "popular"
                "anim_new" -> "anim_movies"
                "kr_new" -> "kr"
                "new_doramas" -> "popular"
                else -> if (sec == NavSection.MOVIES || sec == NavSection.DORAMAS) "popular" else "all"
            }
        }
        sectionFilterState[sec] = Triple(_catalogPresetId.value, _catalogGenreId.value, yearId)
        refreshFilteredCatalogIfNeeded(sec)
    }

    fun openCatalogList(
        section: NavSection,
        presetId: String = "all",
        genreId: String = "",
        yearId: String = ""
    ) {
        if (_activeSection.value != section || _currentRoute.value != ScreenRoute.Browse) {
            selectSection(section)
        }
        if (!section.supportsCatalogFilters) return
        _catalogPresetId.value = presetId
        _catalogGenreId.value = genreId
        _catalogYearId.value = yearId
        sectionFilterState[section] = Triple(presetId, genreId, yearId)
        lastFocusedBrowseKeys.remove(section)
        refreshFilteredCatalogIfNeeded(section)
    }

    fun resetCatalogFilters() {
        val sec = _activeSection.value
        _catalogPresetId.value = "all"
        _catalogGenreId.value = ""
        _catalogYearId.value = ""
        sectionFilterState[sec] = Triple("all", "", "")
        refreshFilteredCatalogIfNeeded(sec)
    }

    private fun refreshFilteredCatalogIfNeeded(section: NavSection) {
        val preset = _catalogPresetId.value
        val genre = _catalogGenreId.value
        val year = _catalogYearId.value
        if (!section.supportsCatalogFilters || (preset == "all" && genre.isBlank() && year.isBlank())) {
            filteredLoadJob?.cancel()
            _isLoadingFilteredCatalog.value = false
            _filteredCatalogCards.value = emptyList()
            if (_rows.value.isEmpty() && !_isLoadingSection.value) {
                val cached = sectionRowsCache[section]
                if (!cached.isNullOrEmpty()) {
                    _rows.value = cached
                } else {
                    loadCatalogSection(section)
                }
            }
            return
        }

        val cacheKey = "${section.name}|$preset|$genre|$year"
        val cached = filteredCatalogCache[cacheKey]
        if (!cached.isNullOrEmpty()) {
            filteredLoadJob?.cancel()
            _filteredCatalogCards.value = cached
            _isLoadingFilteredCatalog.value = false
            return
        }

        filteredLoadJob?.cancel()
        _filteredCatalogCards.value = emptyList()
        _isLoadingFilteredCatalog.value = true
        filteredLoadJob = viewModelScope.launch {
            val loaded = catalogRepo.loadFilteredCatalogCards(section, preset, genre, year)
            if (loaded.isNotEmpty()) {
                filteredCatalogCache[cacheKey] = loaded
            }
            if (_activeSection.value == section &&
                _catalogPresetId.value == preset &&
                _catalogGenreId.value == genre &&
                _catalogYearId.value == year
            ) {
                _filteredCatalogCards.value = loaded
                _isLoadingFilteredCatalog.value = false
            }
        }
    }

    fun reloadLiveTvChannels() {
        tvLoadJob?.cancel()
        tvLoadJob = viewModelScope.launch {
            _isLoadingTv.value = true
            // Stage 1: render M3U channels immediately (<0.5s) without waiting on multi-megabyte XMLTV EPG!
            val fastList = iptvRepo.loadChannelsFastOnly(forceRefresh = true)
            if (fastList.isNotEmpty()) {
                _tvChannels.value = fastList
                _isLoadingTv.value = false
                // Stage 2: enrich with current & next TV guide programs seamlessly in the background
                val enriched = iptvRepo.enrichWithEpg(fastList)
                if (enriched.isNotEmpty()) {
                    _tvChannels.value = enriched
                }
            } else {
                _tvChannels.value = emptyList()
                _isLoadingTv.value = false
            }
        }
    }

    fun selectSection(section: NavSection) {
        cancelPendingLaunch()
        val isSameOnBrowse = (_activeSection.value == section && _currentRoute.value == ScreenRoute.Browse)
        _activeSection.value = section
        savedStateHandle[KEY_SAVED_SECTION] = section.name
        backStack.clear()
        updateCurrentRoute(ScreenRoute.Browse)

        if (isSameOnBrowse) {
            when (section) {
                NavSection.SEARCH, NavSection.LIBRARY -> return
                NavSection.LIVE_TV -> {
                    if (_tvChannels.value.isNotEmpty() || (_isLoadingTv.value && tvLoadJob?.isActive == true)) return
                }
                else -> {
                    if (_rows.value.isNotEmpty() ||
                        (_isLoadingSection.value && sectionLoadJob?.isActive == true && sectionRowsCache[section].isNullOrEmpty())
                    ) return
                }
            }
        } else {
            // Fresh tab switch from sidebar starts cleanly at the top-left of the chosen section
            lastFocusedBrowseKeys.remove(section)
            shelfScrollOffsets.keys.removeAll { it.startsWith("${section.name}|") }
            sectionFilterState[section] = Triple("all", "", "")
            _catalogPresetId.value = "all"
            _catalogGenreId.value = ""
            _catalogYearId.value = ""
            filteredLoadJob?.cancel()
            _isLoadingFilteredCatalog.value = false
            _filteredCatalogCards.value = emptyList()
        }

        sectionLoadJob?.cancel()

        if (section == NavSection.LIVE_TV) {
            _isLoadingSection.value = false
            if (_tvChannels.value.isEmpty() && !_isLoadingTv.value) {
                reloadLiveTvChannels()
            }
            return
        }

        if (section == NavSection.SEARCH || section == NavSection.LIBRARY) {
            _isLoadingSection.value = false
            return
        }

        val cached = sectionRowsCache[section]
        if (!cached.isNullOrEmpty()) {
            _rows.value = cached
            _isLoadingSection.value = false
            return
        }

        loadCatalogSection(section)
    }

    private fun loadCatalogSection(section: NavSection) {
        sectionLoadJob?.cancel()
        _rows.value = emptyList()
        _isLoadingSection.value = true
        sectionLoadJob = viewModelScope.launch {
            // Stage 1: render the top 3 above-the-fold shelves as soon as they arrive (~200 ms)
            val topRows = catalogRepo.loadSectionRows(section, maxRows = 3)
            if (topRows.isNotEmpty() && _activeSection.value == section) {
                _rows.value = topRows
                _isLoadingSection.value = false
            }
            if (section == NavSection.HOME && topRows.isNotEmpty()) {
                startBackgroundTabPrefetch()
            }

            // Stage 2: fill remaining shelves seamlessly using cached top-3 responses
            val fullLoaded = catalogRepo.loadSectionRows(section)
            val finalRows = fullLoaded.ifEmpty { topRows }
            if (finalRows.isNotEmpty()) {
                sectionRowsCache[section] = finalRows
            }
            if (_activeSection.value == section) {
                val unchanged = topRows.isNotEmpty() &&
                    finalRows.size == topRows.size &&
                    finalRows.indices.all { i -> finalRows[i].id == topRows[i].id && finalRows[i].items.size == topRows[i].items.size }
                if (!unchanged) {
                    _rows.value = finalRows
                }
                _isLoadingSection.value = false
            }
        }
    }

    private fun startBackgroundTabPrefetch() {
        // In Lite 2 GB edition, load catalog tabs strictly on demand to keep heap & network usage minimal
        if (BuildConfig.IS_LITE_EDITION || prefetchJob != null) return
        prefetchJob = viewModelScope.launch {
            // Wait 6.5s + scroll idle so initial shelves & visible posters settle with ZERO CPU/GC contention!
            delay(6_500L)
            val orderedSections = listOf(
                NavSection.MOVIES,
                NavSection.SERIES,
                NavSection.DORAMAS,
                NavSection.ANIMATION
            )
            // Gentle 2-at-a-time prefetch that pauses immediately whenever the user scrolls!
            for (sec in orderedSections) {
                awaitScrollIdle(cooldownMs = 1_200L, maxWaitMs = 20_000L)
                if (sectionRowsCache[sec].isNullOrEmpty() && _activeSection.value != sec) {
                    val rows = catalogRepo.loadSectionRows(
                        section = sec,
                        maxConcurrency = 2,
                        shouldYield = { LimioImageCache.isRecentlyScrolling(1_000L) }
                    )
                    if (rows.isNotEmpty() && sectionRowsCache[sec].isNullOrEmpty()) {
                        sectionRowsCache[sec] = rows
                    }
                    delay(480L)
                }
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        triggerSearch(debounceMs = 300L)
    }

    fun updateSearchMediaType(mediaType: String) {
        if (_searchMediaType.value == mediaType) return
        _searchMediaType.value = mediaType
        triggerSearch(debounceMs = 60L)
    }

    fun updateSearchGenre(genreId: String) {
        if (_searchGenreId.value == genreId) return
        _searchGenreId.value = genreId
        triggerSearch(debounceMs = 60L)
    }

    fun updateSearchYear(yearId: String) {
        if (_searchYearId.value == yearId) return
        _searchYearId.value = yearId
        triggerSearch(debounceMs = 60L)
    }

    fun resetSearchFilters() {
        _searchMediaType.value = ""
        _searchGenreId.value = ""
        _searchYearId.value = ""
        triggerSearch(debounceMs = 0L)
    }

    private fun triggerSearch(debounceMs: Long) {
        searchJob?.cancel()
        val q = _searchQuery.value.trim()
        val mType = _searchMediaType.value
        val genre = _searchGenreId.value
        val year = _searchYearId.value
        val hasFilters = mType.isNotBlank() || genre.isNotBlank() || year.isNotBlank()
        if (q.length < 2 && !hasFilters) {
            _searchResults.value = emptyList()
            _isSearching.value = false
            return
        }
        searchJob = viewModelScope.launch {
            _isSearching.value = true
            if (debounceMs > 0L) delay(debounceMs)
            val found = catalogRepo.searchWithFilters(
                query = q,
                mediaTypeFilter = mType,
                genreId = genre,
                yearId = year
            )
            if (_searchQuery.value.trim() == q &&
                _searchMediaType.value == mType &&
                _searchGenreId.value == genre &&
                _searchYearId.value == year
            ) {
                _searchResults.value = found
                _isSearching.value = false
            }
        }
    }

    fun openDetails(mediaType: String, mediaId: Int, previewCard: MediaCard? = null) {
        cancelPendingLaunch()
        loadDetailsInternal(mediaType, mediaId, previewCard)
        pushRoute(ScreenRoute.Details(mediaType, mediaId))
    }

    private fun findPreviewDetailsInMemory(
        mediaType: String,
        mediaId: Int,
        hintCard: MediaCard? = null
    ): MediaDetails? {
        catalogRepo.getCachedDetails(mediaType, mediaId)?.let { return it }

        val targetKey = "$mediaType:$mediaId"
        val prevDet = _activeDetails.value
        val card: MediaCard? = hintCard
            ?: _rows.value.asSequence().flatMap { it.items.asSequence() }.firstOrNull { it.mediaKey == targetKey }
            ?: _filteredCatalogCards.value.firstOrNull { it.mediaKey == targetKey }
            ?: _searchResults.value.firstOrNull { it.mediaKey == targetKey }
            ?: storage.favorites.value.firstOrNull { it.mediaKey == targetKey }
            ?: prevDet?.similar?.firstOrNull { it.mediaKey == targetKey }
            ?: prevDet?.franchiseParts?.firstOrNull { it.mediaKey == targetKey }
            ?: sectionRowsCache.values.asSequence().flatten().flatMap { it.items.asSequence() }.firstOrNull { it.mediaKey == targetKey }

        val savedHist = storage.getHistoryEntry(targetKey)
        val sNum = savedHist?.takeIf { it.episodeNumber > 0 }?.seasonNumber?.coerceAtLeast(0) ?: 1
        val sName = if (sNum == 0) "Спецвыпуски" else "Сезон $sNum"
        val epCnt = (savedHist?.episodeNumber ?: 1).coerceAtLeast(1)

        if (card != null) {
            val isTv = mediaType == "tv"
            return MediaDetails(
                id = card.id,
                mediaType = mediaType,
                title = card.title,
                originalTitle = card.originalTitle,
                year = card.year,
                releaseDate = card.releaseDate,
                rating = card.rating,
                runtimeText = "",
                countries = "",
                genres = emptyList(),
                tagline = "",
                overview = card.overview,
                posterUrl = card.posterUrl,
                backdropUrl = card.backdropUrl,
                imdbId = "",
                statusText = "",
                seasons = if (isTv) listOf(SeasonSummary(sNum, sName, epCnt, card.releaseDate, card.posterUrl)) else emptyList(),
                franchiseTitle = "",
                franchiseParts = emptyList(),
                cast = emptyList(),
                similar = emptyList()
            )
        }

        if (savedHist != null) {
            val isTv = mediaType == "tv"
            return MediaDetails(
                id = savedHist.id,
                mediaType = mediaType,
                title = savedHist.title,
                originalTitle = savedHist.originalTitle,
                year = savedHist.year,
                releaseDate = savedHist.year,
                rating = savedHist.rating,
                runtimeText = "",
                countries = "",
                genres = emptyList(),
                tagline = "",
                overview = "",
                posterUrl = savedHist.posterUrl,
                backdropUrl = savedHist.backdropUrl,
                imdbId = "",
                statusText = "",
                seasons = if (isTv) listOf(SeasonSummary(sNum, sName, epCnt, "", savedHist.posterUrl)) else emptyList(),
                franchiseTitle = "",
                franchiseParts = emptyList(),
                cast = emptyList(),
                similar = emptyList()
            )
        }
        return null
    }

    private fun loadDetailsInternal(mediaType: String, mediaId: Int, hintCard: MediaCard? = null) {
        detailsLoadJob?.cancel()
        seasonLoadJob?.cancel()
        trailersLoadJob?.cancel()
        cancelPendingLaunch()
        _isLoadingTrailers.value = false
        _sourceSheetTarget.value = null
        _sources.value = null
        _trailers.value = emptyList()
        _quickStartNotice.value = ""
        _quickStartTarget.value = null

        val targetMediaKey = "$mediaType:$mediaId"
        val cachedFull = catalogRepo.getCachedDetails(mediaType, mediaId)
        if (cachedFull != null) {
            _activeDetails.value = cachedFull
            _isLoadingDetails.value = false
            val initialSeason = if (cachedFull.isSeries && cachedFull.seasons.isNotEmpty()) {
                val saved = storage.getHistoryEntry(cachedFull.mediaKey)
                val chosen = when {
                    saved != null && cachedFull.seasons.any { it.seasonNumber == saved.seasonNumber } -> saved.seasonNumber
                    cachedFull.seasons.any { it.seasonNumber == 1 } -> 1
                    else -> cachedFull.seasons.first().seasonNumber
                }
                selectSeason(cachedFull.id, chosen)
                chosen
            } else {
                _selectedSeason.value = 1
                _seasonEpisodes.value = emptyList()
                _isLoadingEpisodes.value = false
                prewarmDetailsTorrentsQuietly(cachedFull, 0)
                1
            }
            loadTrailersForDetails(cachedFull, targetMediaKey, initialSeason)
            return
        }

        // Instant optimistic shell: opens Details window in 0 ms with ZERO blocking progress-bar screen!
        val optimistic = findPreviewDetailsInMemory(mediaType, mediaId, hintCard)
        _activeDetails.value = optimistic
        val initialPreviewSeason = if (mediaType == "tv") {
            storage.getHistoryEntry(targetMediaKey)?.takeIf { it.episodeNumber > 0 }?.seasonNumber?.coerceAtLeast(0) ?: 1
        } else 1
        _selectedSeason.value = initialPreviewSeason
        _seasonEpisodes.value = if (mediaType == "tv") {
            catalogRepo.getCachedSeasonEpisodes(mediaId, initialPreviewSeason).orEmpty()
        } else emptyList()

        detailsLoadJob = viewModelScope.launch {
            val thisDetailsJob = coroutineContext[Job]
            _isLoadingDetails.value = (optimistic == null)
            val det = catalogRepo.getMediaDetails(mediaType, mediaId)
            if (detailsLoadJob !== thisDetailsJob) return@launch
            if (det != null) {
                _activeDetails.value = det
            }
            _isLoadingDetails.value = false

            val initialSeason = if (det != null && det.isSeries && det.seasons.isNotEmpty()) {
                val saved = storage.getHistoryEntry(det.mediaKey)
                when {
                    saved != null && det.seasons.any { it.seasonNumber == saved.seasonNumber } -> saved.seasonNumber
                    det.seasons.any { it.seasonNumber == 1 } -> 1
                    else -> det.seasons.first().seasonNumber
                }
            } else {
                initialPreviewSeason
            }

            val finalDet = det ?: optimistic
            if (finalDet != null) {
                loadTrailersForDetails(finalDet, targetMediaKey, initialSeason)
            }

            if (det != null && det.isSeries && det.seasons.isNotEmpty()) {
                selectSeason(det.id, initialSeason)
            } else if (finalDet != null && !finalDet.isSeries) {
                _selectedSeason.value = 1
                prewarmDetailsTorrentsQuietly(finalDet, 0)
            }
        }
    }

    private fun loadTrailersForDetails(
        details: MediaDetails,
        targetMediaKey: String,
        seasonNumber: Int
    ) {
        trailersLoadJob?.cancel()
        trailersLoadJob = viewModelScope.launch {
            val thisJob = coroutineContext[Job]
            _isLoadingTrailers.value = true
            try {
                val loaded = trailerRepo.loadTrailers(
                    mediaKey = details.mediaKey,
                    title = details.title,
                    originalTitle = details.originalTitle,
                    year = details.year,
                    isSeries = details.isSeries,
                    seasonNumber = seasonNumber.coerceAtLeast(1)
                )
                if (_activeDetails.value?.mediaKey == targetMediaKey && trailersLoadJob === thisJob) {
                    _trailers.value = loaded
                }
            } finally {
                if (trailersLoadJob === thisJob) {
                    _isLoadingTrailers.value = false
                }
            }
        }
    }

    private fun prewarmDetailsTorrentsQuietly(details: MediaDetails, seasonNumber: Int) {
        val prefStudio = storage.getPreferredStudio(details.mediaKey)
        if (!sourceAggregator.getCachedTorrents(details, seasonNumber, prefStudio).isNullOrEmpty()) return
        detailsTorrentsWarmJob?.cancel()
        detailsTorrentsWarmJob = viewModelScope.launch {
            delay(420L)
            if (_activeDetails.value?.mediaKey != details.mediaKey) return@launch
            sourceAggregator.loadTorrentsOnly(details, seasonNumber, prefStudio)
        }
    }

    fun selectSeason(tvId: Int, seasonNum: Int) {
        _selectedSeason.value = seasonNum
        _activeDetails.value?.takeIf { it.id == tvId }?.let { det ->
            prewarmDetailsTorrentsQuietly(det, seasonNum)
        }
        val cachedEps = catalogRepo.getCachedSeasonEpisodes(tvId, seasonNum)
        if (!cachedEps.isNullOrEmpty()) {
            seasonLoadJob?.cancel()
            _seasonEpisodes.value = cachedEps
            _isLoadingEpisodes.value = false
            return
        }
        seasonLoadJob?.cancel()
        _seasonEpisodes.value = emptyList()
        seasonLoadJob = viewModelScope.launch {
            val thisJob = coroutineContext[Job]
            _isLoadingEpisodes.value = true
            try {
                val loaded = catalogRepo.getSeasonEpisodes(tvId, seasonNum)
                if (_activeDetails.value?.id == tvId && _selectedSeason.value == seasonNum && seasonLoadJob === thisJob) {
                    _seasonEpisodes.value = loaded
                }
            } finally {
                if (seasonLoadJob === thisJob) {
                    _isLoadingEpisodes.value = false
                }
            }
        }
    }

    fun clearQuickStartNotice() {
        _quickStartNotice.value = ""
        _quickStartTarget.value = null
    }

    suspend fun loadSeasonEpisodesForPlayer(tvId: Int, seasonNum: Int): List<EpisodeItem> {
        if (tvId <= 0 || seasonNum < 0) return emptyList()
        val cached = catalogRepo.getCachedSeasonEpisodes(tvId, seasonNum)
        if (!cached.isNullOrEmpty()) return cached
        return catalogRepo.getSeasonEpisodes(tvId, seasonNum)
    }

    fun openOnlinePicker(seasonNumber: Int, episodeNumber: Int) {
        _quickStartNotice.value = ""
        _sourcePickerInitialTab.value = 0
        openSourcePicker(seasonNumber, episodeNumber, defaultTab = 0)
    }

    fun openTorrentPicker(seasonNumber: Int, episodeNumber: Int) {
        _quickStartNotice.value = ""
        _sourcePickerInitialTab.value = 1
        openSourcePicker(seasonNumber, episodeNumber, defaultTab = 1)
    }

    fun openSourcePicker(seasonNumber: Int, episodeNumber: Int, defaultTab: Int = 1) {
        cancelPendingLaunch()
        val initialDet = _activeDetails.value ?: return
        if (initialDet.isSeries && initialDet.id > 0 && seasonNumber >= 0 && _selectedSeason.value != seasonNumber) {
            selectSeason(initialDet.id, seasonNumber)
        }
        val prefStudio = storage.getPreferredStudio(initialDet.mediaKey)
        val cachedOnline = sourceAggregator.getCachedOnlineStreams(initialDet, seasonNumber, episodeNumber, prefStudio).orEmpty()
        val cachedTorrents = sourceAggregator.getCachedTorrents(initialDet, seasonNumber, prefStudio).orEmpty()

        _sourcePickerInitialTab.value = defaultTab
        _sourceSheetTarget.value = seasonNumber to episodeNumber
        _sources.value = AggregatedSources(cachedOnline, cachedTorrents)

        val needTorrents = cachedTorrents.isEmpty()
        val needOnline = cachedOnline.isEmpty()
        _isLoadingTorrents.value = needTorrents
        _isLoadingOnlineSources.value = needOnline
        _isLoadingSources.value = needTorrents || needOnline

        sourceTorrentsJob?.cancel()
        sourceOnlineJob?.cancel()

        if (needTorrents) {
            sourceTorrentsJob = viewModelScope.launch {
                val thisJob = coroutineContext[Job]
                try {
                    if (detailsLoadJob?.isActive == true) {
                        withTimeoutOrNull(2_600L) { detailsLoadJob?.join() }
                    }
                    val det = _activeDetails.value ?: initialDet
                    val torr = sourceAggregator.loadTorrentsOnly(det, seasonNumber, prefStudio)
                    if (sourceTorrentsJob === thisJob) {
                        val cur = _sources.value ?: AggregatedSources(emptyList(), emptyList())
                        _sources.value = cur.copy(torrents = torr)
                    }
                } finally {
                    if (sourceTorrentsJob === thisJob) {
                        _isLoadingTorrents.value = false
                        _isLoadingSources.value = _isLoadingOnlineSources.value
                    }
                }
            }
        }

        if (needOnline) {
            sourceOnlineJob = viewModelScope.launch {
                val thisJob = coroutineContext[Job]
                try {
                    if (detailsLoadJob?.isActive == true) {
                        withTimeoutOrNull(2_600L) { detailsLoadJob?.join() }
                    }
                    val det = _activeDetails.value ?: initialDet
                    val online = sourceAggregator.loadOnlineOnly(det, seasonNumber, episodeNumber, prefStudio)
                    if (sourceOnlineJob === thisJob) {
                        val cur = _sources.value ?: AggregatedSources(emptyList(), emptyList())
                        _sources.value = cur.copy(onlineStreams = online)
                    }
                } finally {
                    if (sourceOnlineJob === thisJob) {
                        _isLoadingOnlineSources.value = false
                        _isLoadingSources.value = _isLoadingTorrents.value
                    }
                }
            }
        }
    }

    fun updateSourcePickerEpisode(episodeNumber: Int) {
        val curTarget = _sourceSheetTarget.value ?: return
        val seasonNum = curTarget.first
        _sourceSheetTarget.value = seasonNum to episodeNumber
        val det = _activeDetails.value ?: return
        val prefStudio = storage.getPreferredStudio(det.mediaKey)
        val cachedOnline = sourceAggregator.getCachedOnlineStreams(det, seasonNum, episodeNumber, prefStudio)
        if (!cachedOnline.isNullOrEmpty()) {
            sourceOnlineJob?.cancel()
            sourceOnlineJob = null
            val cur = _sources.value ?: AggregatedSources(emptyList(), emptyList())
            _sources.value = cur.copy(onlineStreams = cachedOnline)
            _isLoadingOnlineSources.value = false
            _isLoadingSources.value = _isLoadingTorrents.value
            return
        }
        sourceOnlineJob?.cancel()
        // Clear previous episode's online streams immediately so Ep 1 can NEVER be shown/launched under Ep N!
        val curBefore = _sources.value ?: AggregatedSources(emptyList(), emptyList())
        _sources.value = curBefore.copy(onlineStreams = emptyList())
        _isLoadingOnlineSources.value = true
        _isLoadingSources.value = true
        sourceOnlineJob = viewModelScope.launch {
            val thisJob = coroutineContext[Job]
            try {
                val online = sourceAggregator.loadOnlineOnly(det, seasonNum, episodeNumber, prefStudio)
                if (sourceOnlineJob === thisJob) {
                    val cur = _sources.value ?: AggregatedSources(emptyList(), emptyList())
                    _sources.value = cur.copy(onlineStreams = online)
                }
            } finally {
                if (sourceOnlineJob === thisJob) {
                    _isLoadingOnlineSources.value = false
                    _isLoadingSources.value = _isLoadingTorrents.value
                }
            }
        }
    }

    private fun clearAndCancelSourcePickerJobs() {
        sourceTorrentsJob?.cancel()
        sourceTorrentsJob = null
        sourceOnlineJob?.cancel()
        sourceOnlineJob = null
        _isLoadingTorrents.value = false
        _isLoadingOnlineSources.value = false
        _isLoadingSources.value = false
        _sourceSheetTarget.value = null
    }

    fun closeSourcePicker() {
        if (_isLaunchingTrailer.value) {
            cancelPendingLaunch()
        }
        clearAndCancelSourcePickerJobs()
    }

    fun cancelPendingLaunch() {
        quickStartJob?.cancel()
        quickStartJob = null
        trailerLaunchJob?.cancel()
        trailerLaunchJob = null
        _isQuickStarting.value = false
        _isLaunchingTrailer.value = false
        _quickStartTarget.value = null
    }

    fun playSpecificTrailer(details: MediaDetails, trailer: TrailerItem) {
        if (_isLaunchingTrailer.value) return
        val startedFromSheet = _sourceSheetTarget.value != null
        trailerLaunchJob?.cancel()
        trailerLaunchJob = viewModelScope.launch {
            val thisJob = coroutineContext[Job]
            _isLaunchingTrailer.value = true
            try {
                val m3u8 = trailerRepo.resolveStreamUrl(trailer.videoId)
                currentCoroutineContext().ensureActive()
                val curRoute = _currentRoute.value
                val sheetOk = if (startedFromSheet) _sourceSheetTarget.value != null else _sourceSheetTarget.value == null
                if (trailerLaunchJob !== thisJob ||
                    !sheetOk ||
                    curRoute !is ScreenRoute.Details ||
                    curRoute.mediaId != details.id ||
                    curRoute.mediaType != details.mediaType
                ) {
                    return@launch
                }
                if (!m3u8.isNullOrBlank()) {
                    clearAndCancelSourcePickerJobs()
                    pushRoute(
                        ScreenRoute.Player(
                            PlaybackRequest(
                                mediaKey = details.mediaKey,
                                mediaId = details.id,
                                mediaType = details.mediaType,
                                title = details.title,
                                subtitle = "Трейлер · ${trailer.title}",
                                originalTitle = details.originalTitle,
                                posterUrl = details.posterUrl,
                                backdropUrl = details.backdropUrl,
                                year = details.year,
                                rating = details.rating,
                                imdbId = details.imdbId,
                                streamUrl = m3u8,
                                isTrailer = true,
                                selectedStudio = "Русский трейлер",
                                headers = mapOf("Referer" to "https://rutube.ru/")
                            )
                        )
                    )
                } else {
                    _quickStartNotice.value = "Не удалось открыть выбранный трейлер — попробуйте соседний ролик."
                }
            } finally {
                if (trailerLaunchJob === thisJob) {
                    _isLaunchingTrailer.value = false
                }
            }
        }
    }

    fun playBestTrailerForDetails(details: MediaDetails) {
        if (_isLaunchingTrailer.value) return
        trailerLaunchJob?.cancel()
        trailerLaunchJob = viewModelScope.launch {
            val thisJob = coroutineContext[Job]
            _isLaunchingTrailer.value = true
            try {
                val list = _trailers.value.ifEmpty {
                    trailerRepo.loadTrailers(
                        mediaKey = details.mediaKey,
                        title = details.title,
                        originalTitle = details.originalTitle,
                        year = details.year,
                        isSeries = details.isSeries,
                        seasonNumber = _selectedSeason.value
                    ).also { loaded ->
                        if (_activeDetails.value?.mediaKey == details.mediaKey) {
                            _trailers.value = loaded
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                val curBeforeResolve = _currentRoute.value
                if (trailerLaunchJob !== thisJob ||
                    _sourceSheetTarget.value != null ||
                    curBeforeResolve !is ScreenRoute.Details ||
                    curBeforeResolve.mediaId != details.id ||
                    curBeforeResolve.mediaType != details.mediaType
                ) {
                    return@launch
                }
                val first = list.firstOrNull()
                if (first == null) {
                    _quickStartNotice.value = "Для этого релиза русский трейлер пока не найден."
                    return@launch
                }
                val m3u8 = trailerRepo.resolveStreamUrl(first.videoId)
                currentCoroutineContext().ensureActive()
                val curRoute = _currentRoute.value
                if (trailerLaunchJob !== thisJob ||
                    _sourceSheetTarget.value != null ||
                    curRoute !is ScreenRoute.Details ||
                    curRoute.mediaId != details.id ||
                    curRoute.mediaType != details.mediaType
                ) {
                    return@launch
                }
                if (m3u8.isNullOrBlank()) {
                    _quickStartNotice.value = "Сервер трейлеров сейчас недоступен — попробуйте чуть позже."
                    return@launch
                }
                _sourceSheetTarget.value = null
                pushRoute(
                    ScreenRoute.Player(
                        PlaybackRequest(
                            mediaKey = details.mediaKey,
                            mediaId = details.id,
                            mediaType = details.mediaType,
                            title = details.title,
                            subtitle = "Трейлер · ${first.title}",
                            originalTitle = details.originalTitle,
                            posterUrl = details.posterUrl,
                            backdropUrl = details.backdropUrl,
                            year = details.year,
                            rating = details.rating,
                            imdbId = details.imdbId,
                            streamUrl = m3u8,
                            isTrailer = true,
                            selectedStudio = "Русский трейлер",
                            headers = mapOf("Referer" to "https://rutube.ru/")
                        )
                    )
                )
            } finally {
                if (trailerLaunchJob === thisJob) {
                    _isLaunchingTrailer.value = false
                }
            }
        }
    }

    fun playBestTrailerForCard(card: MediaCard) {
        if (_isLaunchingTrailer.value) return
        trailerLaunchJob?.cancel()
        trailerLaunchJob = viewModelScope.launch {
            val thisJob = coroutineContext[Job]
            _isLaunchingTrailer.value = true
            try {
                val list = trailerRepo.loadTrailers(
                    mediaKey = card.mediaKey,
                    title = card.title,
                    originalTitle = card.originalTitle,
                    year = card.year,
                    isSeries = card.mediaType == "tv",
                    seasonNumber = 1
                )
                currentCoroutineContext().ensureActive()
                val first = list.firstOrNull()
                val m3u8 = if (first != null) trailerRepo.resolveStreamUrl(first.videoId) else null
                currentCoroutineContext().ensureActive()
                if (trailerLaunchJob !== thisJob || _currentRoute.value !is ScreenRoute.Browse) {
                    return@launch
                }
                if (!m3u8.isNullOrBlank() && first != null) {
                    pushRoute(
                        ScreenRoute.Player(
                            PlaybackRequest(
                                mediaKey = card.mediaKey,
                                mediaId = card.id,
                                mediaType = card.mediaType,
                                title = card.title,
                                subtitle = "Трейлер · ${first.title}",
                                originalTitle = card.originalTitle,
                                posterUrl = card.posterUrl,
                                backdropUrl = card.backdropUrl,
                                year = card.year,
                                rating = card.rating,
                                imdbId = "",
                                streamUrl = m3u8,
                                isTrailer = true,
                                selectedStudio = "Русский трейлер",
                                headers = mapOf("Referer" to "https://rutube.ru/")
                            )
                        )
                    )
                } else {
                    // Fallback: open movie/series card if no standalone trailer found
                    openDetails(card.mediaType, card.id)
                }
            } finally {
                if (trailerLaunchJob === thisJob) {
                    _isLaunchingTrailer.value = false
                }
            }
        }
    }

    fun openDetailsFromTrailer(req: PlaybackRequest) {
        if (req.mediaId <= 0) return
        // Pop Player route if already coming from Details of the same movie; otherwise open Details without stranding Player on backStack!
        val prev = backStack.lastOrNull()
        if (prev is ScreenRoute.Details && prev.mediaId == req.mediaId && prev.mediaType == req.mediaType) {
            navigateBack()
        } else {
            cancelPendingLaunch()
            if (backStack.isEmpty()) {
                backStack.addLast(ScreenRoute.Browse)
            }
            loadDetailsInternal(req.mediaType, req.mediaId)
            updateCurrentRoute(ScreenRoute.Details(req.mediaType, req.mediaId))
        }
    }

    /**
     * Direct online-only playback: picks remembered studio (or best clean Russian dub in Full HD)
     * and opens the built-in player immediately without intermediate popups or torrents.
     */
    fun playQuickBest(
        details: MediaDetails,
        seasonNumber: Int,
        episodeNumber: Int,
        resumeMs: Long = 0L
    ) {
        if (_isQuickStarting.value) return
        quickStartJob?.cancel()
        quickStartJob = viewModelScope.launch {
            val thisJob = coroutineContext[Job]
            _isQuickStarting.value = true
            _quickStartNotice.value = ""
            _quickStartTarget.value = seasonNumber to episodeNumber
            try {
                if (details.imdbId.isBlank() && detailsLoadJob?.isActive == true) {
                    withTimeoutOrNull(2_400L) { detailsLoadJob?.join() }
                }
                currentCoroutineContext().ensureActive()
                val resolvedDetails = _activeDetails.value?.takeIf { it.mediaKey == details.mediaKey } ?: details
                val prefStudio = storage.getPreferredStudio(resolvedDetails.mediaKey)
                val online = sourceAggregator.loadOnlineOnly(resolvedDetails, seasonNumber, episodeNumber, prefStudio)
                currentCoroutineContext().ensureActive()
                val curRoute = _currentRoute.value
                if (quickStartJob !== thisJob ||
                    _sourceSheetTarget.value != null ||
                    curRoute !is ScreenRoute.Details ||
                    curRoute.mediaId != resolvedDetails.id ||
                    curRoute.mediaType != resolvedDetails.mediaType
                ) {
                    return@launch
                }
                if (online.isNotEmpty()) {
                    playOnlineStream(resolvedDetails, online.first(), seasonNumber, episodeNumber, resumeMs, allOnline = online)
                    return@launch
                }
                LimioLogger.warn("QUICK_PLAY", "No online streams yet for ${resolvedDetails.mediaKey} S${seasonNumber}E${episodeNumber}")
                val sLabel = if (seasonNumber == 0) "Спецвыпуски" else "Сезон $seasonNumber"
                _quickStartNotice.value = if (resolvedDetails.isSeries && episodeNumber > 0) {
                    "Серия $episodeNumber ($sLabel) пока не найдена в онлайн-озвучках — откройте «⚡ Торренты» или «🎙 Озвучка»."
                } else {
                    "Онлайн-поток для этого релиза пока не найден — проверьте «⚡ Торренты»."
                }
            } finally {
                if (quickStartJob === thisJob) {
                    _isQuickStarting.value = false
                }
            }
        }
    }

    fun openPerson(personId: Int) {
        cancelPendingLaunch()
        pushRoute(ScreenRoute.Person(personId))
        loadPersonInternal(personId)
    }

    private fun loadPersonInternal(personId: Int) {
        personLoadJob?.cancel()
        val cached = catalogRepo.getCachedPerson(personId)
        val castHint = _activeDetails.value?.cast?.firstOrNull { it.id == personId }
        _personDetails.value = cached ?: castHint?.let {
            PersonDetails(
                id = it.id,
                name = it.name,
                biography = "",
                photoUrl = it.photoUrl,
                knownFor = it.role,
                birthYear = "",
                credits = emptyList()
            )
        }
        if (cached != null) {
            _isLoadingPerson.value = false
            return
        }
        personLoadJob = viewModelScope.launch {
            val thisJob = coroutineContext[Job]
            _isLoadingPerson.value = true
            try {
                val loaded = catalogRepo.getPersonDetails(personId)
                if (loaded != null &&
                    (_currentRoute.value as? ScreenRoute.Person)?.personId == personId &&
                    personLoadJob === thisJob
                ) {
                    _personDetails.value = loaded
                }
            } finally {
                if (personLoadJob === thisJob) {
                    _isLoadingPerson.value = false
                }
            }
        }
    }

    fun playOnlineStream(
        details: MediaDetails,
        option: OnlineStreamOption,
        seasonNumber: Int,
        episodeNumber: Int,
        resumeMs: Long = 0L,
        allOnline: List<OnlineStreamOption> = emptyList()
    ) {
        val seasonEps = if (details.isSeries) {
            _seasonEpisodes.value.takeIf { it.isNotEmpty() && it.first().seasonNumber == seasonNumber }
                ?: catalogRepo.getCachedSeasonEpisodes(details.id, seasonNumber).orEmpty()
        } else emptyList()
        val epObj = seasonEps.firstOrNull { it.episodeNumber == episodeNumber }
        val sLabel = if (seasonNumber == 0) "Спецвыпуски" else "Сезон $seasonNumber"
        val subtitle = if (details.isSeries && seasonNumber >= 0 && episodeNumber > 0) {
            "$sLabel · Серия $episodeNumber" +
                (epObj?.name?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: "")
        } else {
            details.year
        }
        storage.savePreferredStudio(details.mediaKey, option.studioName)
        val availableAlternatives = allOnline.ifEmpty { _sources.value?.onlineStreams.orEmpty() }
        cancelPendingLaunch()
        clearAndCancelSourcePickerJobs()
        _quickStartNotice.value = ""

        val req = PlaybackRequest(
            mediaKey = details.mediaKey,
            mediaId = details.id,
            mediaType = details.mediaType,
            title = details.title,
            subtitle = subtitle,
            originalTitle = details.originalTitle,
            posterUrl = details.posterUrl,
            backdropUrl = details.backdropUrl,
            year = details.year,
            rating = details.rating,
            imdbId = details.imdbId,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            episodeTitle = epObj?.name.orEmpty(),
            seasons = if (details.isSeries) details.seasons.filter { it.seasonNumber >= 0 } else emptyList(),
            seasonEpisodes = seasonEps,
            streamUrl = option.streamUrl,
            dashUrl = option.dashUrl,
            fallbackUrl = option.fallbackUrl,
            startPositionMs = resumeMs,
            selectedStudio = option.studioName,
            selectedAudioFormat = option.audioFormatLabel,
            preferredAudioTrackIndex = option.preferredAudioIndex,
            knownStreamVoices = option.allVoicesInStream,
            externalSubtitles = option.subtitles,
            embeddedSkips = option.embeddedSkips,
            alternativeStreams = availableAlternatives,
            headers = option.headers,
            lastKnownSeason = details.seasons.maxOfOrNull { it.seasonNumber } ?: seasonNumber,
            lastKnownEpisode = seasonEps.count { it.isReleased }
        )
        pushRoute(ScreenRoute.Player(req))
        ensurePlayerEpisodesAndPrefetchNext(details, seasonNumber, episodeNumber, option.studioName, isOnline = true)
    }

    fun playTorrentRelease(
        details: MediaDetails,
        torrent: TorrentReleaseOption,
        seasonNumber: Int,
        episodeNumber: Int,
        resumeMs: Long = 0L
    ) {
        cancelPendingLaunch()
        val seasonEps = if (details.isSeries) {
            _seasonEpisodes.value.takeIf { it.isNotEmpty() && it.first().seasonNumber == seasonNumber }
                ?: catalogRepo.getCachedSeasonEpisodes(details.id, seasonNumber).orEmpty()
        } else emptyList()
        val epObj = seasonEps.firstOrNull { it.episodeNumber == episodeNumber }
        val sLabel = if (seasonNumber == 0) "Спецвыпуски" else "Сезон $seasonNumber"
        val subtitle = if (details.isSeries && seasonNumber >= 0 && episodeNumber > 0) {
            "$sLabel · Серия $episodeNumber · ${torrent.videoBadge}"
        } else {
            "${details.year} · ${torrent.videoBadge}"
        }
        val primaryStudio = torrent.studios.firstOrNull().orEmpty()
        if (primaryStudio.isNotBlank()) {
            storage.savePreferredStudio(details.mediaKey, primaryStudio)
        }
        val releasedCount = seasonEps.count { it.isReleased }
        val backupTorrents = _sources.value?.torrents.orEmpty()
            .filter { cand ->
                cand.id != torrent.id &&
                    cand.magnet.isNotBlank() &&
                    cand.magnet != torrent.magnet &&
                    !cand.hasAdsWarning &&
                    cand.seeds >= 5 &&
                    (!details.isSeries || episodeNumber <= 1 || run {
                        val cap = extractPartialTorrentMaxEpisode(cand.title, releasedCount)
                        cap == null || cap >= episodeNumber
                    })
            }
            .sortedWith(
                compareByDescending<TorrentReleaseOption> { cand ->
                    primaryStudio.isNotBlank() && cand.studios.any {
                        com.k1romusic.limio.data.VoiceNormalizer.studioMatchesPreference(it, primaryStudio)
                    }
                }.thenByDescending { cand ->
                    sourceAggregator.isHealthyStreamingTorrent(cand)
                }.thenByDescending { it.seeds }
            )
            .take(4)
        clearAndCancelSourcePickerJobs()
        _quickStartNotice.value = ""

        val req = PlaybackRequest(
            mediaKey = details.mediaKey,
            mediaId = details.id,
            mediaType = details.mediaType,
            title = details.title,
            subtitle = subtitle,
            originalTitle = details.originalTitle,
            posterUrl = details.posterUrl,
            backdropUrl = details.backdropUrl,
            year = details.year,
            rating = details.rating,
            imdbId = details.imdbId,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            episodeTitle = epObj?.name.orEmpty(),
            seasons = if (details.isSeries) details.seasons.filter { it.seasonNumber >= 0 } else emptyList(),
            seasonEpisodes = seasonEps,
            magnetUri = torrent.magnet,
            alternativeTorrents = backupTorrents,
            startPositionMs = resumeMs,
            selectedStudio = primaryStudio,
            selectedAudioFormat = torrent.audioFormatBadge,
            knownStreamVoices = torrent.studios,
            lastKnownSeason = details.seasons.maxOfOrNull { it.seasonNumber } ?: seasonNumber,
            lastKnownEpisode = seasonEps.count { it.isReleased }
        )
        pushRoute(ScreenRoute.Player(req))
        ensurePlayerEpisodesAndPrefetchNext(details, seasonNumber, episodeNumber, primaryStudio, isOnline = false)
    }

    private fun ensurePlayerEpisodesAndPrefetchNext(
        details: MediaDetails,
        seasonNumber: Int,
        episodeNumber: Int,
        preferredStudio: String,
        isOnline: Boolean
    ) {
        if (!details.isSeries || seasonNumber < 0) return
        nextEpisodePrefetchJob?.cancel()
        nextEpisodePrefetchJob = viewModelScope.launch {
            val thisJob = coroutineContext[Job]
            var eps = _seasonEpisodes.value.takeIf {
                it.isNotEmpty() && it.first().seasonNumber == seasonNumber
            } ?: catalogRepo.getCachedSeasonEpisodes(details.id, seasonNumber).orEmpty()

            if (eps.isEmpty() && details.id > 0) {
                eps = catalogRepo.getSeasonEpisodes(details.id, seasonNumber)
                if (nextEpisodePrefetchJob !== thisJob) return@launch
                if (eps.isNotEmpty() && _selectedSeason.value == seasonNumber && _activeDetails.value?.id == details.id) {
                    _seasonEpisodes.value = eps
                }
            }

            val fullDetailsForSeasons = catalogRepo.getCachedDetails(details.mediaType, details.id)
                ?: if (details.id > 0 && details.imdbId.isBlank()) {
                    catalogRepo.getMediaDetails(details.mediaType, details.id) ?: details
                } else {
                    details
                }
            if (nextEpisodePrefetchJob !== thisJob) return@launch

            val curPlayer = (_currentRoute.value as? ScreenRoute.Player)?.request
            val resolvedSeasons = fullDetailsForSeasons.seasons.filter { it.seasonNumber >= 0 }
            val shouldUpgradeSeasons = curPlayer != null && resolvedSeasons.isNotEmpty() && (
                curPlayer.seasons.isEmpty() ||
                    resolvedSeasons.size > curPlayer.seasons.size ||
                    resolvedSeasons.sumOf { it.episodeCount } > curPlayer.seasons.sumOf { it.episodeCount }
                )
            val shouldUpgradeEpisodes = curPlayer != null && curPlayer.seasonEpisodes.isEmpty() && eps.isNotEmpty()
            val shouldUpgradeImdb = curPlayer != null && curPlayer.imdbId.isBlank() && fullDetailsForSeasons.imdbId.isNotBlank()
            if (nextEpisodePrefetchJob === thisJob &&
                curPlayer != null &&
                curPlayer.mediaKey == details.mediaKey &&
                curPlayer.seasonNumber == seasonNumber &&
                curPlayer.episodeNumber == episodeNumber &&
                (shouldUpgradeEpisodes || shouldUpgradeSeasons || shouldUpgradeImdb)
            ) {
                val epObj = eps.firstOrNull { it.episodeNumber == curPlayer.episodeNumber }
                _currentRoute.value = ScreenRoute.Player(
                    curPlayer.copy(
                        imdbId = curPlayer.imdbId.ifBlank { fullDetailsForSeasons.imdbId },
                        episodeTitle = curPlayer.episodeTitle.ifBlank { epObj?.name.orEmpty() },
                        seasons = if (shouldUpgradeSeasons) resolvedSeasons else curPlayer.seasons,
                        seasonEpisodes = curPlayer.seasonEpisodes.ifEmpty { eps },
                        lastKnownSeason = (resolvedSeasons.maxOfOrNull { it.seasonNumber } ?: curPlayer.lastKnownSeason).coerceAtLeast(curPlayer.lastKnownSeason),
                        lastKnownEpisode = eps.count { it.isReleased }.coerceAtLeast(curPlayer.lastKnownEpisode)
                    )
                )
            }

            if (isOnline) {
                // Wait 5s so initial video playback buffers at maximum speed, then warm the next episode stream!
                delay(5_000L)
                if (nextEpisodePrefetchJob !== thisJob) return@launch
                if ((_currentRoute.value as? ScreenRoute.Player)?.request?.mediaKey != details.mediaKey) return@launch
                val nextInSeason = eps.firstOrNull { it.episodeNumber == episodeNumber + 1 && it.isReleased }
                if (nextInSeason != null) {
                    val fullDet = catalogRepo.getCachedDetails(details.mediaType, details.id) ?: fullDetailsForSeasons
                    sourceAggregator.loadOnlineOnly(fullDet, nextInSeason.seasonNumber, nextInSeason.episodeNumber, preferredStudio)
                }
            }
        }
    }

    fun playExternalMagnet(magnetUri: String) {
        cancelPendingLaunch()
        clearAndCancelSourcePickerJobs()
        val req = PlaybackRequest(
            mediaKey = "magnet:${magnetUri.hashCode()}",
            mediaId = 0,
            mediaType = "movie",
            title = "Внешнее видео",
            subtitle = "Воспроизведение в высоком качестве",
            originalTitle = "",
            posterUrl = "",
            backdropUrl = "",
            year = "",
            rating = 0.0,
            imdbId = "",
            magnetUri = magnetUri
        )
        pushRoute(ScreenRoute.Player(req))
    }

    fun playTvChannel(channel: TvChannel) {
        if (channel.streamUrls.isEmpty()) return
        cancelPendingLaunch()
        tvProbeJob?.cancel()
        tvProbeJob = null
        // 1) Open Player immediately (0 ms UI latency) with all mirrors & per-stream headers ready for ExoPlayer failover
        val initialReq = buildTvPlaybackRequest(channel, channel.streamUrls) ?: return
        pushRoute(ScreenRoute.Player(initialReq))

        // 2) Parallel health probe: if mirror #1 is dead/geo-blocked (e.g. rtk_block), proactively promote the
        //    first verified live mirror before ExoPlayer wastes time timing out!
        if (channel.streamUrls.size > 1) {
            val expectedKey = initialReq.mediaKey
            tvProbeJob = viewModelScope.launch {
                val thisJob = coroutineContext[Job]
                val ordered = iptvRepo.resolveOrderedStreams(channel)
                val bestUrl = ordered.firstOrNull().orEmpty()
                if (tvProbeJob === thisJob && bestUrl.isNotBlank() && bestUrl != initialReq.streamUrl) {
                    val curPlayer = _currentRoute.value as? ScreenRoute.Player
                    if (curPlayer != null && curPlayer.request.mediaKey == expectedKey) {
                        val updatedReq = buildTvPlaybackRequest(channel, ordered) ?: return@launch
                        updateCurrentRoute(ScreenRoute.Player(updatedReq))
                    }
                }
            }
        }
    }

    private fun buildTvPlaybackRequest(channel: TvChannel, orderedUrls: List<String>): PlaybackRequest? {
        val url = orderedUrls.firstOrNull() ?: return null
        val backupChannelStreams = orderedUrls.mapIndexed { idx, sUrl ->
            OnlineStreamOption(
                id = "live_${channel.id}_$idx",
                providerName = channel.category,
                studioName = if (idx == 0) "Основной эфир" else "Резервный эфир #${idx + 1}",
                qualityLabel = "Прямой эфир",
                audioFormatLabel = channel.name,
                streamUrl = sUrl,
                headers = channel.streamHeaders[sUrl].orEmpty()
            )
        }
        return PlaybackRequest(
            mediaKey = "tv_live:${channel.id}",
            mediaId = 0,
            mediaType = "live",
            title = channel.name,
            subtitle = channel.currentProgram?.title?.let { "Сейчас в эфире: $it" } ?: channel.category,
            originalTitle = "",
            posterUrl = channel.logoUrl,
            backdropUrl = "",
            year = "",
            rating = 0.0,
            imdbId = "",
            streamUrl = url,
            fallbackUrl = "",
            alternativeStreams = backupChannelStreams,
            headers = channel.streamHeaders[url].orEmpty(),
            isLiveTv = true
        )
    }

    /**
     * Switches to another episode right from inside the player while keeping the user's chosen studio!
     */
    fun switchEpisodeInPlayer(nextEpisode: EpisodeItem, preferredStudio: String) {
        val currentReq = (_currentRoute.value as? ScreenRoute.Player)?.request ?: return
        cancelActivePlayerJobs()
        val det = _activeDetails.value
        val studioPref = preferredStudio.ifBlank { currentReq.selectedStudio }
        if (studioPref.isNotBlank()) {
            storage.savePreferredStudio(currentReq.mediaKey, studioPref)
        }
        val sLabel = if (nextEpisode.seasonNumber == 0) "Спецвыпуски" else "Сезон ${nextEpisode.seasonNumber}"
        val nextSubtitle = "$sLabel · Серия ${nextEpisode.episodeNumber}" +
            (nextEpisode.name.takeIf { it.isNotBlank() }?.let { " — $it" } ?: "")

        val nextSeasonEpisodes = if (nextEpisode.seasonNumber == currentReq.seasonNumber && currentReq.seasonEpisodes.isNotEmpty()) {
            currentReq.seasonEpisodes
        } else {
            catalogRepo.getCachedSeasonEpisodes(currentReq.mediaId, nextEpisode.seasonNumber).orEmpty()
        }

        // If watching a multi-episode season torrent pack and staying in the same season, reuse the same magnet!
        if (currentReq.magnetUri.isNotBlank() && nextEpisode.seasonNumber == currentReq.seasonNumber) {
            val nextReq = currentReq.copy(
                seasonNumber = nextEpisode.seasonNumber,
                episodeNumber = nextEpisode.episodeNumber,
                episodeTitle = nextEpisode.name,
                subtitle = nextSubtitle,
                seasonEpisodes = nextSeasonEpisodes.ifEmpty { currentReq.seasonEpisodes },
                streamUrl = "",
                startPositionMs = 0L,
                selectedStudio = studioPref,
                initialError = ""
            )
            _currentRoute.value = ScreenRoute.Player(nextReq)
            if (nextReq.seasons.size <= 1 || nextReq.imdbId.isBlank() || nextReq.seasonEpisodes.isEmpty()) {
                val seedDet = det?.takeIf { it.id == nextReq.mediaId && it.mediaType == nextReq.mediaType }
                    ?: catalogRepo.getCachedDetails(nextReq.mediaType, nextReq.mediaId)
                if (seedDet != null) {
                    ensurePlayerEpisodesAndPrefetchNext(seedDet, nextEpisode.seasonNumber, nextEpisode.episodeNumber, studioPref, isOnline = false)
                }
            }
            return
        }

        // Fast path: if the next episode stream was already pre-fetched into memory cache, switch in 0 ms!
        val prevStreamKey = if (nextEpisode.episodeNumber != currentReq.episodeNumber || nextEpisode.seasonNumber != currentReq.seasonNumber) {
            SourceAggregator.streamIdentityKey(currentReq.streamUrl)
        } else ""
        val cachedDet = det?.takeIf { it.id == currentReq.mediaId && it.mediaType == currentReq.mediaType && it.imdbId.isNotBlank() }
            ?: catalogRepo.getCachedDetails(currentReq.mediaType, currentReq.mediaId)
        val prewarmedStreams = if (cachedDet != null) {
            sourceAggregator.getCachedOnlineStreams(cachedDet, nextEpisode.seasonNumber, nextEpisode.episodeNumber, studioPref)
                ?.filterNot { prevStreamKey.isNotBlank() && SourceAggregator.streamIdentityKey(it.streamUrl) == prevStreamKey }
        } else null
        val prewarmedBest = prewarmedStreams?.firstOrNull()
        if (cachedDet != null && prewarmedBest != null) {
            val fastNextReq = currentReq.copy(
                seasonNumber = nextEpisode.seasonNumber,
                episodeNumber = nextEpisode.episodeNumber,
                episodeTitle = nextEpisode.name,
                subtitle = nextSubtitle,
                seasonEpisodes = nextSeasonEpisodes,
                magnetUri = "",
                streamUrl = prewarmedBest.streamUrl,
                dashUrl = prewarmedBest.dashUrl,
                fallbackUrl = prewarmedBest.fallbackUrl,
                startPositionMs = 0L,
                selectedStudio = prewarmedBest.studioName,
                selectedAudioFormat = prewarmedBest.audioFormatLabel,
                preferredAudioTrackIndex = prewarmedBest.preferredAudioIndex,
                knownStreamVoices = prewarmedBest.allVoicesInStream,
                externalSubtitles = prewarmedBest.subtitles,
                embeddedSkips = prewarmedBest.embeddedSkips,
                alternativeStreams = prewarmedStreams,
                headers = prewarmedBest.headers,
                initialError = ""
            )
            _currentRoute.value = ScreenRoute.Player(fastNextReq)
            ensurePlayerEpisodesAndPrefetchNext(cachedDet, nextEpisode.seasonNumber, nextEpisode.episodeNumber, prewarmedBest.studioName, isOnline = true)
            return
        }

        // Immediate transition shell: stop the finished episode right away and display clean next-episode connection overlay
        val loadingNextReq = currentReq.copy(
            seasonNumber = nextEpisode.seasonNumber,
            episodeNumber = nextEpisode.episodeNumber,
            episodeTitle = nextEpisode.name,
            subtitle = nextSubtitle,
            seasonEpisodes = nextSeasonEpisodes,
            magnetUri = "",
            streamUrl = "",
            dashUrl = "",
            fallbackUrl = "",
            startPositionMs = 0L,
            selectedStudio = studioPref,
            externalSubtitles = emptyList(),
            embeddedSkips = emptyList(),
            alternativeStreams = emptyList(),
            initialError = ""
        )
        _currentRoute.value = ScreenRoute.Player(loadingNextReq)

        episodeSwitchJob?.cancel()
        episodeSwitchJob = viewModelScope.launch {
            val thisJob = coroutineContext[Job]
            val detResolved = cachedDet
                ?: if (currentReq.mediaId > 0) catalogRepo.getMediaDetails(currentReq.mediaType, currentReq.mediaId) else null
            if (episodeSwitchJob !== thisJob) return@launch
            if (detResolved != null) {
                val rawStreams = sourceAggregator.loadOnlineOnly(
                    details = detResolved,
                    seasonNumber = nextEpisode.seasonNumber,
                    episodeNumber = nextEpisode.episodeNumber,
                    preferredStudio = studioPref
                )
                val streams = if (prevStreamKey.isNotBlank()) {
                    rawStreams.filterNot { SourceAggregator.streamIdentityKey(it.streamUrl) == prevStreamKey }
                } else rawStreams
                val best = streams.firstOrNull()
                val activePlayerReq = (_currentRoute.value as? ScreenRoute.Player)?.request
                val stillWaitingForThisEpisode = episodeSwitchJob === thisJob &&
                    activePlayerReq != null &&
                    activePlayerReq.mediaKey == currentReq.mediaKey &&
                    activePlayerReq.seasonNumber == nextEpisode.seasonNumber &&
                    activePlayerReq.episodeNumber == nextEpisode.episodeNumber &&
                    activePlayerReq.streamUrl.isBlank() &&
                    activePlayerReq.magnetUri.isBlank() &&
                    activePlayerReq.initialError.isBlank()
                if (best != null) {
                    if (activePlayerReq != null && stillWaitingForThisEpisode) {
                        val resolvedReq = activePlayerReq.copy(
                            streamUrl = best.streamUrl,
                            dashUrl = best.dashUrl,
                            fallbackUrl = best.fallbackUrl,
                            startPositionMs = 0L,
                            selectedStudio = best.studioName,
                            selectedAudioFormat = best.audioFormatLabel,
                            preferredAudioTrackIndex = best.preferredAudioIndex,
                            knownStreamVoices = best.allVoicesInStream,
                            externalSubtitles = best.subtitles,
                            embeddedSkips = best.embeddedSkips,
                            alternativeStreams = streams,
                            headers = best.headers,
                            initialError = ""
                        )
                        _currentRoute.value = ScreenRoute.Player(resolvedReq)
                        ensurePlayerEpisodesAndPrefetchNext(detResolved, nextEpisode.seasonNumber, nextEpisode.episodeNumber, best.studioName, isOnline = true)
                    }
                } else {
                    LimioLogger.warn("NEXT_EP", "No unique online streams returned for ${detResolved.mediaKey} S${nextEpisode.seasonNumber}E${nextEpisode.episodeNumber}")
                    if (activePlayerReq != null && stillWaitingForThisEpisode) {
                        _currentRoute.value = ScreenRoute.Player(
                            activePlayerReq.copy(
                                initialError = "Серия ${nextEpisode.episodeNumber} ещё не загружена в онлайн-озвучках. Проверьте полные раздачи во вкладке «⚡ Торренты»."
                            )
                        )
                    }
                }
            } else {
                val activePlayerReq = (_currentRoute.value as? ScreenRoute.Player)?.request
                val stillWaitingForThisEpisode = episodeSwitchJob === thisJob &&
                    activePlayerReq != null &&
                    activePlayerReq.mediaKey == currentReq.mediaKey &&
                    activePlayerReq.seasonNumber == nextEpisode.seasonNumber &&
                    activePlayerReq.episodeNumber == nextEpisode.episodeNumber &&
                    activePlayerReq.streamUrl.isBlank() &&
                    activePlayerReq.magnetUri.isBlank() &&
                    activePlayerReq.initialError.isBlank()
                if (activePlayerReq != null && stillWaitingForThisEpisode) {
                    _currentRoute.value = ScreenRoute.Player(
                        activePlayerReq.copy(
                            initialError = "Не удалось загрузить данные сериала для серии ${nextEpisode.episodeNumber}. Проверьте подключение к сети."
                        )
                    )
                }
            }
        }
    }

    fun savePlaybackProgress(
        req: PlaybackRequest,
        positionMs: Long,
        durationMs: Long,
        chosenStudio: String,
        chosenAudioFormat: String
    ) {
        if (req.isLiveTv || req.isTrailer || req.mediaId <= 0) return
        val existing = storage.getHistoryEntry(req.mediaKey)
        val resolvedDurationMs = when {
            durationMs > 0L -> durationMs
            existing != null && existing.seasonNumber == req.seasonNumber && existing.episodeNumber == req.episodeNumber ->
                existing.durationMs.coerceAtLeast(0L)
            else -> 0L
        }
        storage.upsertWatchHistory(
            WatchHistoryEntry(
                mediaKey = req.mediaKey,
                id = req.mediaId,
                mediaType = req.mediaType,
                title = req.title,
                originalTitle = req.originalTitle,
                posterUrl = req.posterUrl,
                backdropUrl = req.backdropUrl,
                year = req.year,
                rating = req.rating,
                positionMs = positionMs,
                durationMs = resolvedDurationMs,
                seasonNumber = req.seasonNumber,
                episodeNumber = req.episodeNumber,
                episodeTitle = req.episodeTitle,
                preferredStudio = chosenStudio.ifBlank { req.selectedStudio },
                preferredAudioFormat = chosenAudioFormat.ifBlank { req.selectedAudioFormat },
                lastKnownSeason = req.lastKnownSeason,
                lastKnownEpisode = req.lastKnownEpisode,
                hasNewEpisode = false,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    fun navigateBack(): Boolean {
        if (_currentRoute.value !is ScreenRoute.Player) {
            if (_isQuickStarting.value || _isLaunchingTrailer.value) {
                cancelPendingLaunch()
                return true
            }
            if (_sourceSheetTarget.value != null) {
                closeSourcePicker()
                return true
            }
        } else {
            cancelPendingLaunch()
            clearAndCancelSourcePickerJobs()
        }
        val prev = backStack.removeLastOrNull()
        if (prev == null) {
            if (_currentRoute.value !is ScreenRoute.Browse) {
                personLoadJob?.cancel()
                _isLoadingPerson.value = false
                updateCurrentRoute(ScreenRoute.Browse)
                return true
            }
            return false
        }
        if (prev !is ScreenRoute.Person) {
            personLoadJob?.cancel()
            _isLoadingPerson.value = false
        }
        updateCurrentRoute(prev)
        if (prev is ScreenRoute.Details) {
            if (_activeDetails.value?.id != prev.mediaId || _activeDetails.value?.mediaType != prev.mediaType) {
                loadDetailsInternal(prev.mediaType, prev.mediaId)
            }
        } else if (prev is ScreenRoute.Person && _personDetails.value?.id != prev.personId) {
            loadPersonInternal(prev.personId)
        }
        return true
    }

    private fun cancelActivePlayerJobs() {
        episodeSwitchJob?.cancel()
        episodeSwitchJob = null
        nextEpisodePrefetchJob?.cancel()
        nextEpisodePrefetchJob = null
        tvProbeJob?.cancel()
        tvProbeJob = null
    }

    private fun pushRoute(next: ScreenRoute) {
        val cur = _currentRoute.value
        if (cur == next) return
        if (next is ScreenRoute.Player) {
            cancelPendingLaunch()
            clearAndCancelSourcePickerJobs()
        }
        if (cur is ScreenRoute.Player || next is ScreenRoute.Player) {
            cancelActivePlayerJobs()
        }
        if (cur is ScreenRoute.Player) {
            if (backStack.isEmpty() && next !is ScreenRoute.Browse) {
                backStack.addLast(ScreenRoute.Browse)
            }
            updateCurrentRoute(next)
            return
        }
        while (backStack.size >= 24) {
            backStack.removeFirst()
        }
        backStack.addLast(cur)
        updateCurrentRoute(next)
    }

    private fun updateCurrentRoute(next: ScreenRoute) {
        if (next !is ScreenRoute.Player) {
            cancelActivePlayerJobs()
        }
        _currentRoute.value = next
        when (next) {
            ScreenRoute.Browse -> {
                savedStateHandle[KEY_SAVED_ROUTE_KIND] = "browse"
                savedStateHandle[KEY_SAVED_ENTITY_ID] = 0
            }
            is ScreenRoute.Details -> {
                savedStateHandle[KEY_SAVED_ROUTE_KIND] = "details"
                savedStateHandle[KEY_SAVED_MEDIA_TYPE] = next.mediaType
                savedStateHandle[KEY_SAVED_ENTITY_ID] = next.mediaId
            }
            is ScreenRoute.Person -> {
                savedStateHandle[KEY_SAVED_ROUTE_KIND] = "person"
                savedStateHandle[KEY_SAVED_ENTITY_ID] = next.personId
            }
            is ScreenRoute.Player -> {
                // On process death during video playback, restore cleanly to the parent Details/Browse screen
            }
        }
    }

    private fun checkNewEpisodesForWatchedSeries() {
        viewModelScope.launch {
            // Defer non-urgent episode checks past the startup window & pause whenever the user is scrolling
            delay(12_000L)
            val watchedTv = storage.history.value.filter { it.mediaType == "tv" }.take(12)
            for (item in watchedTv) {
                awaitScrollIdle(cooldownMs = 1_000L, maxWaitMs = 15_000L)
                val latest = catalogRepo.checkLatestAiredEpisode(item.id) ?: continue
                storage.markNewEpisodeAvailable(item.mediaKey, latest.first, latest.second)
                delay(260L)
            }
        }
    }
}
