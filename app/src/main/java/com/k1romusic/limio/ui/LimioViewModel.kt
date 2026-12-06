package com.k1romusic.limio.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.k1romusic.limio.data.AggregatedSources
import com.k1romusic.limio.data.CatalogRepository
import com.k1romusic.limio.data.IptvRepository
import com.k1romusic.limio.data.LimioStorage
import com.k1romusic.limio.data.SourceAggregator
import com.k1romusic.limio.data.TrailerRepository
import com.k1romusic.limio.update.LimioRemoteConfig
import com.k1romusic.limio.update.LimioUpdateManager
import com.k1romusic.limio.model.CatalogRow
import com.k1romusic.limio.model.EpisodeItem
import com.k1romusic.limio.model.MediaCard
import com.k1romusic.limio.model.MediaDetails
import com.k1romusic.limio.model.NavSection
import com.k1romusic.limio.model.OnlineStreamOption
import com.k1romusic.limio.model.PersonDetails
import com.k1romusic.limio.model.PlaybackRequest
import com.k1romusic.limio.model.TorrentReleaseOption
import com.k1romusic.limio.model.TrailerItem
import com.k1romusic.limio.model.TvChannel
import com.k1romusic.limio.model.WatchHistoryEntry
import com.k1romusic.limio.util.LimioLogger
import com.k1romusic.limio.util.TvCapabilities
import com.k1romusic.limio.util.TvCapabilitiesDetector
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface ScreenRoute {
    data object Browse : ScreenRoute
    data class Details(val mediaType: String, val mediaId: Int) : ScreenRoute
    data class Person(val personId: Int) : ScreenRoute
    data class Player(val request: PlaybackRequest) : ScreenRoute
}

class LimioViewModel(app: Application) : AndroidViewModel(app) {

    val storage = LimioStorage(app.applicationContext)
    val updateManager = LimioUpdateManager(app.applicationContext)
    private val _tvCapabilities = MutableStateFlow(TvCapabilitiesDetector.detect(app.applicationContext))
    val tvCapabilities: StateFlow<TvCapabilities> = _tvCapabilities.asStateFlow()

    fun refreshTvCapabilities(activity: Activity) {
        _tvCapabilities.value = TvCapabilitiesDetector.detect(activity, activity)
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

    private val _rows = MutableStateFlow<List<CatalogRow>>(emptyList())
    val rows: StateFlow<List<CatalogRow>> = _rows.asStateFlow()

    private val _isLoadingSection = MutableStateFlow(false)
    val isLoadingSection: StateFlow<Boolean> = _isLoadingSection.asStateFlow()

    // Search state
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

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

    private val _isQuickStarting = MutableStateFlow(false)
    val isQuickStarting: StateFlow<Boolean> = _isQuickStarting.asStateFlow()

    private val _quickStartNotice = MutableStateFlow("")
    val quickStartNotice: StateFlow<String> = _quickStartNotice.asStateFlow()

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

    init {
        LimioRemoteConfig.initFromCache(app.applicationContext)
        selectSection(NavSection.HOME)
        checkNewEpisodesForWatchedSeries()
        viewModelScope.launch {
            LimioRemoteConfig.refreshAsync(app.applicationContext)
            updateManager.checkForUpdates(silent = true)
        }
    }

    fun checkUpdatesManually() {
        viewModelScope.launch {
            updateManager.checkForUpdates(silent = false)
            updateManager.reopenPromptIfAvailable()
        }
    }

    fun startOtaInstall(context: Context) {
        viewModelScope.launch {
            updateManager.downloadAndInstallUpdate(context)
        }
    }

    fun selectSection(section: NavSection) {
        _activeSection.value = section
        backStack.clear()
        _currentRoute.value = ScreenRoute.Browse

        if (section == NavSection.LIVE_TV) {
            if (_tvChannels.value.isEmpty()) {
                viewModelScope.launch {
                    _isLoadingTv.value = true
                    _tvChannels.value = iptvRepo.loadChannelsWithEpg()
                    _isLoadingTv.value = false
                }
            }
            return
        }

        if (section == NavSection.SEARCH || section == NavSection.LIBRARY) return

        val cached = sectionRowsCache[section]
        if (!cached.isNullOrEmpty()) {
            _rows.value = cached
            return
        }

        viewModelScope.launch {
            _isLoadingSection.value = true
            val loaded = catalogRepo.loadSectionRows(section)
            if (loaded.isNotEmpty()) {
                sectionRowsCache[section] = loaded
            }
            if (_activeSection.value == section) {
                _rows.value = loaded
            }
            _isLoadingSection.value = false
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
        searchJob?.cancel()
        if (query.trim().length < 2) {
            _searchResults.value = emptyList()
            _isSearching.value = false
            return
        }
        searchJob = viewModelScope.launch {
            _isSearching.value = true
            delay(320)
            _searchResults.value = catalogRepo.searchMulti(query)
            _isSearching.value = false
        }
    }

    fun openDetails(mediaType: String, mediaId: Int) {
        pushRoute(ScreenRoute.Details(mediaType, mediaId))
        loadDetailsInternal(mediaType, mediaId)
    }

    private fun loadDetailsInternal(mediaType: String, mediaId: Int) {
        _sourceSheetTarget.value = null
        _sources.value = null
        _activeDetails.value = null
        _seasonEpisodes.value = emptyList()
        _trailers.value = emptyList()
        _quickStartNotice.value = ""

        viewModelScope.launch {
            _isLoadingDetails.value = true
            val det = catalogRepo.getMediaDetails(mediaType, mediaId)
            _activeDetails.value = det
            _isLoadingDetails.value = false

            if (det != null) {
                launch {
                    _isLoadingTrailers.value = true
                    _trailers.value = trailerRepo.loadTrailers(
                        mediaKey = det.mediaKey,
                        title = det.title,
                        originalTitle = det.originalTitle,
                        year = det.year,
                        isSeries = det.isSeries,
                        seasonNumber = 1
                    )
                    _isLoadingTrailers.value = false
                }
            }

            if (det != null && det.isSeries && det.seasons.isNotEmpty()) {
                val saved = storage.getHistoryEntry(det.mediaKey)
                val initialSeason = when {
                    saved != null && det.seasons.any { it.seasonNumber == saved.seasonNumber } -> saved.seasonNumber
                    det.seasons.any { it.seasonNumber == 1 } -> 1
                    else -> det.seasons.first().seasonNumber
                }
                selectSeason(det.id, initialSeason)
            }
        }
    }

    fun selectSeason(tvId: Int, seasonNum: Int) {
        _selectedSeason.value = seasonNum
        viewModelScope.launch {
            _isLoadingEpisodes.value = true
            _seasonEpisodes.value = catalogRepo.getSeasonEpisodes(tvId, seasonNum)
            _isLoadingEpisodes.value = false
        }
    }

    fun openTorrentPicker(seasonNumber: Int, episodeNumber: Int) {
        _sourcePickerInitialTab.value = 1
        openSourcePicker(seasonNumber, episodeNumber, defaultTab = 1)
    }

    fun openSourcePicker(seasonNumber: Int, episodeNumber: Int, defaultTab: Int = 1) {
        val det = _activeDetails.value ?: return
        _sourcePickerInitialTab.value = defaultTab
        _sourceSheetTarget.value = seasonNumber to episodeNumber
        _sources.value = AggregatedSources(emptyList(), emptyList())
        _isLoadingSources.value = true
        val prefStudio = storage.getPreferredStudio(det.mediaKey)

        // Stream results independently; unlock spinner as soon as active contour arrives!
        var onlineFinished = false
        var torrentFinished = false
        viewModelScope.launch {
            val torr = sourceAggregator.loadTorrentsOnly(det, seasonNumber, prefStudio)
            val cur = _sources.value ?: AggregatedSources(emptyList(), emptyList())
            _sources.value = cur.copy(torrents = torr)
            torrentFinished = true
            if (torr.isNotEmpty() || onlineFinished) _isLoadingSources.value = false
        }
        viewModelScope.launch {
            val online = sourceAggregator.loadOnlineOnly(det, seasonNumber, episodeNumber, prefStudio)
            val cur = _sources.value ?: AggregatedSources(emptyList(), emptyList())
            _sources.value = cur.copy(onlineStreams = online)
            onlineFinished = true
            if (online.isNotEmpty() || torrentFinished) _isLoadingSources.value = false
        }
    }

    fun updateSourcePickerEpisode(episodeNumber: Int) {
        val curTarget = _sourceSheetTarget.value ?: return
        _sourceSheetTarget.value = curTarget.first to episodeNumber
    }

    fun closeSourcePicker() {
        _sourceSheetTarget.value = null
    }

    fun playSpecificTrailer(details: MediaDetails, trailer: TrailerItem) {
        if (_isLaunchingTrailer.value) return
        viewModelScope.launch {
            _isLaunchingTrailer.value = true
            try {
                val m3u8 = trailerRepo.resolveStreamUrl(trailer.videoId)
                if (!m3u8.isNullOrBlank()) {
                    _sourceSheetTarget.value = null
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
                }
            } finally {
                _isLaunchingTrailer.value = false
            }
        }
    }

    fun playBestTrailerForDetails(details: MediaDetails) {
        if (_isLaunchingTrailer.value) return
        viewModelScope.launch {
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
                    ).also { _trailers.value = it }
                }
                val first = list.firstOrNull() ?: return@launch
                val m3u8 = trailerRepo.resolveStreamUrl(first.videoId) ?: return@launch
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
                _isLaunchingTrailer.value = false
            }
        }
    }

    fun playBestTrailerForCard(card: MediaCard) {
        if (_isLaunchingTrailer.value) return
        viewModelScope.launch {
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
                val first = list.firstOrNull()
                val m3u8 = if (first != null) trailerRepo.resolveStreamUrl(first.videoId) else null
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
                _isLaunchingTrailer.value = false
            }
        }
    }

    fun openDetailsFromTrailer(req: PlaybackRequest) {
        if (req.mediaId <= 0) return
        // Pop Player route if already coming from Details of the same movie, otherwise open Details!
        val prev = backStack.lastOrNull()
        if (prev is ScreenRoute.Details && prev.mediaId == req.mediaId && prev.mediaType == req.mediaType) {
            navigateBack()
        } else {
            backStack.removeLastOrNull()
            openDetails(req.mediaType, req.mediaId)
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
        viewModelScope.launch {
            _isQuickStarting.value = true
            _quickStartNotice.value = ""
            try {
                val prefStudio = storage.getPreferredStudio(details.mediaKey)
                val online = sourceAggregator.loadOnlineOnly(details, seasonNumber, episodeNumber, prefStudio)
                if (online.isNotEmpty()) {
                    playOnlineStream(details, online.first(), seasonNumber, episodeNumber, resumeMs, allOnline = online)
                    return@launch
                }
                LimioLogger.warn("QUICK_PLAY", "No online streams yet for ${details.mediaKey} S${seasonNumber}E${episodeNumber}")
                _quickStartNotice.value = "Онлайн-озвучка для этого релиза ещё не вышла."
            } finally {
                _isQuickStarting.value = false
            }
        }
    }

    fun openPerson(personId: Int) {
        pushRoute(ScreenRoute.Person(personId))
        _personDetails.value = null
        viewModelScope.launch {
            _isLoadingPerson.value = true
            _personDetails.value = catalogRepo.getPersonDetails(personId)
            _isLoadingPerson.value = false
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
        val epObj = _seasonEpisodes.value.firstOrNull { it.episodeNumber == episodeNumber }
        val subtitle = if (details.isSeries && seasonNumber > 0) {
            "Сезон $seasonNumber · Серия $episodeNumber" +
                (epObj?.name?.takeIf { it.isNotBlank() }?.let { " — $it" } ?: "")
        } else {
            details.year
        }
        storage.savePreferredStudio(details.mediaKey, option.studioName)
        val availableAlternatives = allOnline.ifEmpty { _sources.value?.onlineStreams.orEmpty() }
        _sourceSheetTarget.value = null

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
            seasonEpisodes = if (details.isSeries) _seasonEpisodes.value else emptyList(),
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
            lastKnownEpisode = _seasonEpisodes.value.count { it.isReleased }
        )
        pushRoute(ScreenRoute.Player(req))
    }

    fun playTorrentRelease(
        details: MediaDetails,
        torrent: TorrentReleaseOption,
        seasonNumber: Int,
        episodeNumber: Int,
        resumeMs: Long = 0L
    ) {
        val epObj = _seasonEpisodes.value.firstOrNull { it.episodeNumber == episodeNumber }
        val subtitle = if (details.isSeries && seasonNumber > 0) {
            "Сезон $seasonNumber · Серия $episodeNumber · ${torrent.videoBadge}"
        } else {
            "${details.year} · ${torrent.videoBadge}"
        }
        val primaryStudio = torrent.studios.firstOrNull().orEmpty()
        if (primaryStudio.isNotBlank()) {
            storage.savePreferredStudio(details.mediaKey, primaryStudio)
        }
        _sourceSheetTarget.value = null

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
            seasonEpisodes = if (details.isSeries) _seasonEpisodes.value else emptyList(),
            magnetUri = torrent.magnet,
            startPositionMs = resumeMs,
            selectedStudio = primaryStudio,
            selectedAudioFormat = torrent.audioFormatBadge,
            knownStreamVoices = torrent.studios,
            lastKnownSeason = details.seasons.maxOfOrNull { it.seasonNumber } ?: seasonNumber,
            lastKnownEpisode = _seasonEpisodes.value.count { it.isReleased }
        )
        pushRoute(ScreenRoute.Player(req))
    }

    fun playExternalMagnet(magnetUri: String) {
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
        val url = channel.streamUrls.firstOrNull() ?: return
        val req = PlaybackRequest(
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
            isLiveTv = true
        )
        pushRoute(ScreenRoute.Player(req))
    }

    /**
     * Switches to another episode right from inside the player while keeping the user's chosen studio!
     */
    fun switchEpisodeInPlayer(nextEpisode: EpisodeItem, preferredStudio: String) {
        val currentReq = (_currentRoute.value as? ScreenRoute.Player)?.request ?: return
        val det = _activeDetails.value
        if (preferredStudio.isNotBlank()) {
            storage.savePreferredStudio(currentReq.mediaKey, preferredStudio)
        }

        // If watching a multi-episode season torrent pack, reuse the same magnet for the next episode!
        if (currentReq.magnetUri.isNotBlank()) {
            val nextReq = currentReq.copy(
                seasonNumber = nextEpisode.seasonNumber,
                episodeNumber = nextEpisode.episodeNumber,
                episodeTitle = nextEpisode.name,
                subtitle = "Сезон ${nextEpisode.seasonNumber} · Серия ${nextEpisode.episodeNumber} — ${nextEpisode.name}",
                streamUrl = "",
                startPositionMs = 0L,
                selectedStudio = preferredStudio
            )
            _currentRoute.value = ScreenRoute.Player(nextReq)
            return
        }

        viewModelScope.launch {
            val detResolved = det?.takeIf { it.id == currentReq.mediaId && it.mediaType == currentReq.mediaType }
                ?: if (currentReq.mediaId > 0) catalogRepo.getMediaDetails(currentReq.mediaType, currentReq.mediaId) else null
            if (detResolved != null) {
                val streams = sourceAggregator.loadOnlineOnly(
                    details = detResolved,
                    seasonNumber = nextEpisode.seasonNumber,
                    episodeNumber = nextEpisode.episodeNumber,
                    preferredStudio = preferredStudio
                )
                val best = streams.firstOrNull()
                if (best != null) {
                    val nextReq = currentReq.copy(
                        seasonNumber = nextEpisode.seasonNumber,
                        episodeNumber = nextEpisode.episodeNumber,
                        episodeTitle = nextEpisode.name,
                        subtitle = "Сезон ${nextEpisode.seasonNumber} · Серия ${nextEpisode.episodeNumber} — ${nextEpisode.name}",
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
                        headers = best.headers
                    )
                    _currentRoute.value = ScreenRoute.Player(nextReq)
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
                durationMs = durationMs,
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
        if (_sourceSheetTarget.value != null) {
            _sourceSheetTarget.value = null
            return true
        }
        val prev = backStack.removeLastOrNull() ?: return false
        _currentRoute.value = prev
        if (prev is ScreenRoute.Details) {
            if (_activeDetails.value?.id != prev.mediaId || _activeDetails.value?.mediaType != prev.mediaType) {
                loadDetailsInternal(prev.mediaType, prev.mediaId)
            }
        }
        return true
    }

    private fun pushRoute(next: ScreenRoute) {
        val cur = _currentRoute.value
        if (cur != next) {
            backStack.addLast(cur)
            _currentRoute.value = next
        }
    }

    private fun checkNewEpisodesForWatchedSeries() {
        viewModelScope.launch {
            val watchedTv = storage.history.value.filter { it.mediaType == "tv" }.take(12)
            for (item in watchedTv) {
                val latest = catalogRepo.checkLatestAiredEpisode(item.id) ?: continue
                storage.markNewEpisodeAvailable(item.mediaKey, latest.first, latest.second)
            }
        }
    }
}
