package com.k1romusic.limio.player

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.view.KeyEvent as AndroidKeyEvent
import android.view.Surface
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MotionPhotosAuto
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.k1romusic.limio.BuildConfig
import com.k1romusic.limio.data.SkipIntroRepository
import com.k1romusic.limio.data.VoiceNormalizer
import com.k1romusic.limio.model.EpisodeItem
import com.k1romusic.limio.model.EpisodeSkipSegments
import com.k1romusic.limio.model.MotionMode
import com.k1romusic.limio.model.OnlineStreamOption
import com.k1romusic.limio.model.PlaybackRequest
import com.k1romusic.limio.model.SeasonSummary
import com.k1romusic.limio.model.TorrentVideoFile
import com.k1romusic.limio.network.LimioNetwork
import com.k1romusic.limio.ui.LimioAppleProgressPill
import com.k1romusic.limio.ui.LimioBrandEmblem
import com.k1romusic.limio.ui.LimioRemoteImage
import com.k1romusic.limio.ui.rememberFluidFocusScale
import com.k1romusic.limio.ui.tvClickable
import com.k1romusic.limio.util.LimioLogger
import com.k1romusic.limio.util.LimioTelemetry
import com.k1romusic.limio.util.MemcSupportKind
import com.k1romusic.limio.util.TvCapabilities
import com.k1romusic.limio.util.TvCapabilitiesDetector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

private data class AudioTrackChoice(
    val groupIndex: Int,
    val trackIndex: Int,
    val studioTitle: String,
    val formatDetail: String,
    val isSelected: Boolean
)

private data class VideoTrackChoice(
    val groupIndex: Int, // -1 means Auto (Adaptive Maximum)
    val trackIndex: Int,
    val label: String,
    val detail: String,
    val isSelected: Boolean
)

private data class SubtitleChoice(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val isSelected: Boolean
)

private data class ActiveSkipPrompt(
    val label: String,
    val targetMs: Long,
    val switchToNextEpisode: Boolean = false
)

@OptIn(UnstableApi::class)
private enum class ScreenScaleMode(
    val resizeMode: Int,
    val title: String,
    val subtitle: String
) {
    FIT(
        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT,
        title = "Весь кадр",
        subtitle = "Кадр целиком, возможны чёрные полосы"
    ),
    ZOOM(
        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
        title = "Заполнить",
        subtitle = "Убирает чёрные полосы, края слегка обрезаются"
    ),
    FILL(
        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL,
        title = "Растянуть",
        subtitle = "На весь экран без обрезки"
    )
}

private enum class SleepTimerChoice(val minutes: Int, val label: String) {
    OFF(0, "Выключен"),
    MIN_15(15, "Через 15 мин"),
    MIN_30(30, "Через 30 мин"),
    MIN_45(45, "Через 45 мин"),
    MIN_60(60, "Через 60 мин"),
    MIN_90(90, "Через 90 мин"),
    END_OF_FILE(-1, "В конце серии / фильма")
}

private enum class PlayerSheet {
    NONE,
    AUDIO,
    SUBTITLES,
    QUALITY,
    MEMC,
    ASPECT,
    MORE_MENU,
    SPEED,
    SLEEP_TIMER,
    FILES_LIST,
    VIDEO_INFO
}

private val PLAYBACK_SPEEDS = listOf(
    0.5f to "0.5x",
    0.75f to "0.75x",
    1.0f to "1.0x (Обычная)",
    1.25f to "1.25x",
    1.5f to "1.5x",
    1.75f to "1.75x",
    2.0f to "2.0x"
)

@OptIn(UnstableApi::class)
@Composable
fun LimioPlayerScreen(
    request: PlaybackRequest,
    motionMode: MotionMode,
    tvCapabilities: TvCapabilities? = null,
    onCycleMotionMode: () -> Unit,
    onSelectMotionMode: ((MotionMode) -> Unit)? = null,
    onOpenMediaDetails: (() -> Unit)? = null,
    onSaveProgress: (positionMs: Long, durationMs: Long, chosenStudio: String, chosenAudioFormat: String) -> Unit,
    onSwitchEpisode: (EpisodeItem, String) -> Unit,
    onLoadSeasonEpisodes: (suspend (Int) -> List<EpisodeItem>)? = null,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val tvCaps = remember(tvCapabilities, context, activity) {
        tvCapabilities ?: TvCapabilitiesDetector.detect(context, activity)
    }

    val episodeSessionKey = remember(
        request.mediaKey,
        request.seasonNumber,
        request.episodeNumber,
        request.magnetUri,
        request.isLiveTv,
        request.isTrailer
    ) {
        "${request.mediaKey}|S${request.seasonNumber}E${request.episodeNumber}|${request.magnetUri}|${request.isLiveTv}|${request.isTrailer}"
    }

    var activeStreamUrl by remember(episodeSessionKey) { mutableStateOf(request.streamUrl) }
    var lastAdoptedRequestStreamUrl by remember(episodeSessionKey) { mutableStateOf(request.streamUrl) }
    var activeFallbackUrl by remember(episodeSessionKey) { mutableStateOf(request.fallbackUrl) }
    var activeDashUrl by remember(episodeSessionKey) { mutableStateOf(request.dashUrl) }
    var activeHeaders by remember(episodeSessionKey) { mutableStateOf(request.headers) }
    var activeExternalSubs by remember(episodeSessionKey) { mutableStateOf(request.externalSubtitles) }
    var activeKnownVoices by remember(episodeSessionKey) { mutableStateOf(request.knownStreamVoices) }
    var preferredAudioIdx by remember(episodeSessionKey) { mutableIntStateOf(request.preferredAudioTrackIndex) }
    var triedFallbackUrl by remember(episodeSessionKey) { mutableStateOf(false) }
    val failedStreamUrls = remember(episodeSessionKey) { HashSet<String>() }
    var activeMagnetUri by remember(episodeSessionKey) { mutableStateOf(request.magnetUri) }
    val failedMagnetUris = remember(episodeSessionKey) { HashSet<String>() }
    var preferEmbeddedTorrent by remember(episodeSessionKey) { mutableStateOf(false) }
    var torrentAttemptNonce by remember(episodeSessionKey) { mutableIntStateOf(0) }
    var torrentAutoFailoverCount by remember(episodeSessionKey) { mutableIntStateOf(0) }
    var hasPreparedEpisodeStream by remember(episodeSessionKey) { mutableStateOf(false) }
    var hasTriggeredEpisodeSwitch by remember(episodeSessionKey) { mutableStateOf(false) }
    var hasClosedPlayer by remember(episodeSessionKey) { mutableStateOf(false) }
    val closePlayerOnce: () -> Unit = {
        if (!hasClosedPlayer) {
            hasClosedPlayer = true
            onClose()
        }
    }
    var nextEpCountdownSec by remember(episodeSessionKey) { mutableIntStateOf(0) }
    var autoNextDismissed by remember(episodeSessionKey) { mutableStateOf(false) }
    var torrentStatus by remember(episodeSessionKey) {
        mutableStateOf(
            if (request.magnetUri.isNotBlank() && request.streamUrl.isBlank()) {
                TorrentStreamStatus(stageText = "Подготовка…")
            } else null
        )
    }
    var playerError by remember(episodeSessionKey) { mutableStateOf(request.initialError) }
    var sendingPlayerLog by remember(episodeSessionKey) { mutableStateOf(false) }
    var sentPlayerTicket by remember(episodeSessionKey) { mutableStateOf("") }
    var playerLogError by remember(episodeSessionKey) { mutableStateOf("") }

    var controlsVisible by remember(episodeSessionKey) { mutableStateOf(false) }
    var userExplicitlyOpenedOsd by remember(episodeSessionKey) { mutableStateOf(false) }
    var lastInteractionTick by remember { mutableIntStateOf(0) }
    var activeSheet by remember(episodeSessionKey) { mutableStateOf(PlayerSheet.NONE) }
    var sheetOpenedFrom by remember(episodeSessionKey) { mutableStateOf(PlayerSheet.NONE) }
    var bottomEpisodesExpanded by remember(episodeSessionKey) { mutableStateOf(false) }
    val resolvedPickerSeasonDefault = if (request.mediaType == "tv" || request.episodeNumber > 0 || request.seasons.any { it.seasonNumber == 0 }) {
        request.seasonNumber.coerceAtLeast(0)
    } else {
        request.seasonNumber.coerceAtLeast(1)
    }
    var pickerSeasonNumber by remember(episodeSessionKey) { mutableIntStateOf(resolvedPickerSeasonDefault) }
    var pickerEpisodes by remember(episodeSessionKey, request.seasonEpisodes) { mutableStateOf(request.seasonEpisodes) }
    var isLoadingPickerSeason by remember(episodeSessionKey) { mutableStateOf(false) }

    // HUD-less Quick Seek (+15s / -15s additive taps & 2x -> 4x -> 8x -> 16x hold acceleration)
    var quickSeekVisible by remember(episodeSessionKey, activeStreamUrl) { mutableStateOf(false) }
    var quickSeekDirection by remember(episodeSessionKey, activeStreamUrl) { mutableIntStateOf(1) } // -1 = Rewind, +1 = FastForward
    var quickSeekBasePosMs by remember(episodeSessionKey, activeStreamUrl) { mutableLongStateOf(0L) }
    var quickSeekDeltaMs by remember(episodeSessionKey, activeStreamUrl) { mutableLongStateOf(0L) }
    var quickSeekTargetPosMs by remember(episodeSessionKey, activeStreamUrl) { mutableLongStateOf(0L) }
    var quickSeekSpeedMultiplier by remember(episodeSessionKey, activeStreamUrl) { mutableIntStateOf(1) } // 1, 2, 4, 8, 16
    var isHoldingQuickSeek by remember(episodeSessionKey, activeStreamUrl) { mutableStateOf(false) }
    var quickSeekHoldStartMs by remember(episodeSessionKey, activeStreamUrl) { mutableLongStateOf(0L) }
    var quickSeekLastRepeatMs by remember(episodeSessionKey, activeStreamUrl) { mutableLongStateOf(0L) }
    var quickSeekLastPreviewMs by remember(episodeSessionKey, activeStreamUrl) { mutableLongStateOf(0L) }
    var quickSeekTick by remember(episodeSessionKey, activeStreamUrl) { mutableIntStateOf(0) }

    var wantsToPlay by remember(episodeSessionKey) { mutableStateOf(true) }
    var userPausedManually by remember(episodeSessionKey) { mutableStateOf(false) }
    var isActuallyPlaying by remember(episodeSessionKey) { mutableStateOf(false) }
    var isBuffering by remember(episodeSessionKey) { mutableStateOf(true) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var scaleMode by remember { mutableStateOf(ScreenScaleMode.FIT) }

    var sleepChoice by remember { mutableStateOf(SleepTimerChoice.OFF) }
    var sleepDeadlineEpochMs by remember { mutableLongStateOf(0L) }
    var sleepRemainingMin by remember { mutableIntStateOf(0) }
    var sleepTriggeredBanner by remember(episodeSessionKey) { mutableStateOf(false) }

    var currentPosMs by remember(episodeSessionKey) { mutableLongStateOf(request.startPositionMs) }
    var bufferedPosMs by remember(episodeSessionKey) { mutableLongStateOf(0L) }
    var durationMs by remember(episodeSessionKey) { mutableLongStateOf(0L) }
    var videoWidth by remember(episodeSessionKey) { mutableIntStateOf(0) }
    var videoHeight by remember(episodeSessionKey) { mutableIntStateOf(0) }
    var videoFrameRate by remember(episodeSessionKey) { mutableFloatStateOf(23.976f) }
    var videoCodecName by remember(episodeSessionKey) { mutableStateOf("") }
    var videoBitrateMbps by remember(episodeSessionKey) { mutableFloatStateOf(0f) }
    var audioCodecSummary by remember(episodeSessionKey) { mutableStateOf("") }
    var hasRenderedFirstFrame by remember(episodeSessionKey) { mutableStateOf(false) }
    var ignoreInitialStartPosition by remember(episodeSessionKey) { mutableStateOf(false) }
    var videoSurfaceRef by remember { mutableStateOf<SurfaceView?>(null) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

    var chosenStudio by remember(episodeSessionKey) { mutableStateOf(request.selectedStudio) }
    var chosenAudioFormat by remember(episodeSessionKey) { mutableStateOf(request.selectedAudioFormat) }

    var skipSegments by remember(episodeSessionKey) {
        mutableStateOf(SkipIntroRepository.fromEmbedded(request.embeddedSkips))
    }
    var lastAutoSkippedAdStart by remember(episodeSessionKey) { mutableLongStateOf(-1L) }

    // Adopt async ViewModel stream updates within the same episodeSessionKey:
    // 1) Next-episode async online resolver (initial request.streamUrl == "" -> resolved URL)
    // 2) Live TV parallel mirror health probe (initial dead/rtk_block mirror #1 -> promoted live mirror!)
    LaunchedEffect(episodeSessionKey, request.streamUrl, request.initialError) {
        val incomingUrl = request.streamUrl
        val isPromotedFromViewModel = incomingUrl.isNotBlank() &&
            incomingUrl != lastAdoptedRequestStreamUrl &&
            incomingUrl !in failedStreamUrls &&
            (activeStreamUrl.isBlank() ||
                (activeStreamUrl == lastAdoptedRequestStreamUrl && !hasRenderedFirstFrame && !isActuallyPlaying))
        if (incomingUrl.isNotBlank() && (activeStreamUrl.isBlank() || isPromotedFromViewModel)) {
            lastAdoptedRequestStreamUrl = incomingUrl
            activeHeaders = request.headers
            activeFallbackUrl = request.fallbackUrl
            activeDashUrl = request.dashUrl
            activeExternalSubs = request.externalSubtitles
            activeKnownVoices = request.knownStreamVoices
            preferredAudioIdx = request.preferredAudioTrackIndex
            if (request.selectedStudio.isNotBlank()) chosenStudio = request.selectedStudio
            if (request.selectedAudioFormat.isNotBlank()) chosenAudioFormat = request.selectedAudioFormat
            playerError = ""
            activeStreamUrl = incomingUrl
        } else if (request.initialError.isNotBlank() && activeStreamUrl.isBlank()) {
            playerError = request.initialError
        }
    }

    val rootFocus = remember { FocusRequester() }
    val playPauseFocus = remember { FocusRequester() }
    val audioBtnFocus = remember { FocusRequester() }
    val subtitlesBtnFocus = remember { FocusRequester() }
    val qualityBtnFocus = remember { FocusRequester() }
    val memcBtnFocus = remember { FocusRequester() }
    val aspectBtnFocus = remember { FocusRequester() }
    val moreBtnFocus = remember { FocusRequester() }
    val episodesTabFocus = remember { FocusRequester() }
    val skipPromptFocus = remember { FocusRequester() }

    LaunchedEffect(bottomEpisodesExpanded, pickerSeasonNumber, request.seasonNumber, request.seasonEpisodes) {
        if (!bottomEpisodesExpanded) return@LaunchedEffect
        val isSeriesContent = request.mediaType == "tv" || request.seasonNumber > 0 || request.seasons.isNotEmpty()
        if (!isSeriesContent) {
            isLoadingPickerSeason = false
            return@LaunchedEffect
        }
        if (pickerSeasonNumber == request.seasonNumber && request.seasonEpisodes.isNotEmpty()) {
            pickerEpisodes = request.seasonEpisodes
            isLoadingPickerSeason = false
        } else if (onLoadSeasonEpisodes != null) {
            isLoadingPickerSeason = true
            pickerEpisodes = emptyList()
            val loaded = try {
                onLoadSeasonEpisodes(pickerSeasonNumber)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                emptyList()
            }
            pickerEpisodes = loaded
            isLoadingPickerSeason = false
        }
    }

    val shouldKeepScreenOn = wantsToPlay && !sleepTriggeredBanner && playerError.isBlank()
    LaunchedEffect(shouldKeepScreenOn) {
        if (shouldKeepScreenOn) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    DisposableEffect(tvCaps.anyHdrSupported, tvCaps.supportsWideColorGamut) {
        val prevBg = activity?.window?.decorView?.background
        val prevColorMode = runCatching { activity?.window?.colorMode }.getOrNull()
        if (shouldKeepScreenOn) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        activity?.window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.BLACK))
        runCatching {
            activity?.window?.colorMode = when {
                tvCaps.anyHdrSupported -> ActivityInfo.COLOR_MODE_HDR
                tvCaps.supportsWideColorGamut -> ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
                else -> ActivityInfo.COLOR_MODE_DEFAULT
            }
        }
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (prevColorMode != null) {
                runCatching { activity?.window?.colorMode = prevColorMode }
            }
            if (prevBg != null) {
                runCatching { activity.window.setBackgroundDrawable(prevBg) }
            }
            TvCapabilitiesDetector.ensureFluidUiDisplayMode(activity)
            LimioTorrentStreamer.stopStream()
        }
    }

    LaunchedEffect(episodeSessionKey, request.imdbId, request.embeddedSkips) {
        if (!request.isLiveTv && !request.isTrailer) {
            val fast = SkipIntroRepository.fromEmbedded(request.embeddedSkips)
            skipSegments = fast
            if (request.imdbId.startsWith("tt") && (fast.intro == null || fast.outro == null)) {
                skipSegments = SkipIntroRepository.resolveSegments(
                    imdbId = request.imdbId,
                    isSeries = request.mediaType == "tv" || request.seasonNumber > 0,
                    seasonNumber = request.seasonNumber,
                    episodeNumber = request.episodeNumber,
                    embeddedSkips = request.embeddedSkips
                )
            }
        }
    }

    LaunchedEffect(activeMagnetUri, request.seasonNumber, request.episodeNumber, preferEmbeddedTorrent, torrentAttemptNonce) {
        if (activeMagnetUri.isBlank()) {
            LimioTorrentStreamer.stopStream()
        } else if (activeStreamUrl.isBlank()) {
            playerError = ""
            torrentStatus = TorrentStreamStatus(
                stageText = if (preferEmbeddedTorrent) "Запуск встроенного движка…" else "Подготовка раздачи…"
            )
            var lastReportedErr = ""
            val outcome = LimioTorrentStreamer.startStreamOutcome(
                context = context,
                magnetUri = activeMagnetUri,
                title = request.title,
                targetSeason = request.seasonNumber,
                targetEpisode = request.episodeNumber,
                preferEmbedded = preferEmbeddedTorrent,
                onStatus = { st ->
                    torrentStatus = st
                    if (st.error.isNotBlank()) lastReportedErr = st.error
                }
            )
            val localUrl = outcome.streamUrl
            val finalErr = outcome.errorMessage.ifBlank { lastReportedErr }
            if (!localUrl.isNullOrBlank()) {
                activeStreamUrl = localUrl
            } else {
                val isEpisodeMissingError = outcome.isEpisodeMissing ||
                    finalErr.contains("серии ${request.episodeNumber} в ней нет", ignoreCase = true)
                failedMagnetUris.add(activeMagnetUri)
                val backupTorrent = if (!isEpisodeMissingError && torrentAutoFailoverCount < 2) {
                    request.alternativeTorrents.firstOrNull { cand ->
                        cand.magnet.isNotBlank() && cand.magnet !in failedMagnetUris
                    }
                } else null

                if (backupTorrent != null) {
                    torrentAutoFailoverCount++
                    LimioLogger.warn(
                        "STREAMER",
                        "Auto-failover to backup torrent #$torrentAutoFailoverCount (${backupTorrent.tracker} · seeds=${backupTorrent.seeds})"
                    )
                    torrentStatus = TorrentStreamStatus(
                        stageText = "Переключаемся на резервную раздачу (${backupTorrent.tracker} · ▲ ${backupTorrent.seeds})…"
                    )
                    activeMagnetUri = backupTorrent.magnet
                } else if (finalErr.isNotBlank()) {
                    playerError = finalErr
                } else {
                    playerError = "Раздача не отвечает. Выберите другую раздачу во вкладке «Торренты» или онлайн-просмотр."
                }
            }
        }
    }

    // Automatically fall back Dolby Vision -> HEVC HDR10/SDR EITHER when user selected "MEMC: Макс"
    // OR automatically whenever the connected TV does NOT support Dolby Vision (e.g. Samsung HDR10+ or SDR TVs)!
    val forceHdr10ForMemc = (motionMode == MotionMode.MEMC_STANDARD) || tvCaps.shouldFallbackDolbyVisionToHevc

    val httpFactory = remember {
        DefaultHttpDataSource.Factory()
            .setUserAgent(null)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(18_000)
            .setReadTimeoutMs(30_000)
    }

    val exoPlayer = remember(forceHdr10ForMemc) {
        httpFactory.setDefaultRequestProperties(mergeDefaultHttpHeaders(activeHeaders))

        // Each ExoPlayer instance MUST own its exclusive DefaultTrackSelector so releasing an older
        // player never clears bandwidthMeter on a shared TrackSelector (ERROR_CODE_FAILED_RUNTIME_CHECK)!
        val trackSelector = DefaultTrackSelector(context).apply {
            val builder = buildUponParameters()
                .setTunnelingEnabled(false)
                .setPreferredAudioLanguage("ru")
            if (!tvCaps.is4kDisplay && tvCaps.displayWidth > 0 && tvCaps.displayHeight > 0) {
                builder.setMaxVideoSize(tvCaps.displayWidth, tvCaps.displayHeight)
            }
            if (tvCaps.supportsDolbyAtmos || tvCaps.supportsDolbyDigitalPlus || tvCaps.supportsDts) {
                builder.setPreferredAudioMimeTypes(
                    MimeTypes.AUDIO_E_AC3_JOC,
                    MimeTypes.AUDIO_TRUEHD,
                    MimeTypes.AUDIO_DTS_HD,
                    MimeTypes.AUDIO_E_AC3,
                    MimeTypes.AUDIO_AC3,
                    MimeTypes.AUDIO_DTS
                )
            }
            parameters = builder.build()
        }

        val codecSelector = if (forceHdr10ForMemc) {
            // In "MEMC: Макс" mode, decode hybrid Dolby Vision streams via hardware HEVC Main10 HDR10
            // so TVs whose Dolby Vision picture preset locks out MJC/MEMC keep full 60fps smoothing + HDR10!
            MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
                if (mimeType.equals(MimeTypes.VIDEO_DOLBY_VISION, ignoreCase = true)) {
                    MediaCodecSelector.DEFAULT.getDecoderInfos(
                        MimeTypes.VIDEO_H265,
                        requiresSecureDecoder,
                        requiresTunnelingDecoder
                    )
                } else {
                    MediaCodecSelector.DEFAULT.getDecoderInfos(
                        mimeType,
                        requiresSecureDecoder,
                        requiresTunnelingDecoder
                    )
                }
            }
        } else {
            MediaCodecSelector.DEFAULT
        }

        val renderersFactory = DefaultRenderersFactory(context)
            .setMediaCodecSelector(codecSelector)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)

        val bandwidthMeter = DefaultBandwidthMeter.Builder(context)
            .setInitialBitrateEstimate(if (BuildConfig.IS_LITE_EDITION) 10_000_000L else 28_000_000L)
            .build()

        val am = context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val isLite = BuildConfig.IS_LITE_EDITION
        val isLowRamBox = isLite || am?.isLowRamDevice == true || (am?.memoryClass ?: 256) <= 128
        val targetBufferBytes = when {
            isLite -> 14 * 1024 * 1024
            isLowRamBox -> 24 * 1024 * 1024
            else -> 48 * 1024 * 1024
        }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                when {
                    isLite -> 8_000
                    isLowRamBox -> 10_000
                    else -> 14_000
                },
                when {
                    isLite -> 18_000
                    isLowRamBox -> 24_000
                    else -> 40_000
                },
                1_500,
                if (isLite) 2_500 else 3_000
            )
            .setBackBuffer(if (isLite) 2_000 else 0, false)
            .setTargetBufferBytes(targetBufferBytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val movieAudioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val loadErrorPolicy = object : DefaultLoadErrorHandlingPolicy(6) {
            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                val uriStr = loadErrorInfo.loadEventInfo.uri.toString()
                val isLocalTorrent = uriStr.startsWith("http://127.0.0.1:") || uriStr.startsWith("http://localhost:")
                if (isLocalTorrent && loadErrorInfo.errorCount <= 6) {
                    return (600L * loadErrorInfo.errorCount).coerceAtMost(3_500L)
                }
                return super.getRetryDelayMsFor(loadErrorInfo)
            }
        }

        ExoPlayer.Builder(context, renderersFactory)
            .setTrackSelector(trackSelector)
            .setBandwidthMeter(bandwidthMeter)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(httpFactory)
                    .setLoadErrorHandlingPolicy(loadErrorPolicy)
            )
            .setLoadControl(loadControl)
            .setAudioAttributes(movieAudioAttrs, true)
            .build()
            .apply {
                playWhenReady = !userPausedManually && !sleepTriggeredBanner
            }
    }

    // Release ExoPlayer STRICTLY ONLY when the ExoPlayer instance itself leaves composition (never on episode switch!),
    // declared right after exoPlayer so LIFO teardown saves progress & removes listeners BEFORE exoPlayer.release().
    DisposableEffect(exoPlayer) {
        onDispose {
            exoPlayer.release()
        }
    }

    var manualQualityOverride by remember(episodeSessionKey, activeStreamUrl, exoPlayer) { mutableStateOf(false) }
    var audioChoices by remember(episodeSessionKey, activeStreamUrl, exoPlayer) { mutableStateOf<List<AudioTrackChoice>>(emptyList()) }
    var videoChoices by remember(episodeSessionKey, activeStreamUrl, exoPlayer) { mutableStateOf<List<VideoTrackChoice>>(emptyList()) }
    var subtitleChoices by remember(episodeSessionKey, activeStreamUrl, exoPlayer) { mutableStateOf<List<SubtitleChoice>>(emptyList()) }
    var appliedInitialAudioPref by remember(episodeSessionKey, activeStreamUrl, exoPlayer) { mutableStateOf(false) }

    LaunchedEffect(controlsVisible, exoPlayer) {
        if (!controlsVisible) {
            bottomEpisodesExpanded = false
        } else if (hasPreparedEpisodeStream && exoPlayer.playbackState != Player.STATE_IDLE) {
            currentPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            bufferedPosMs = exoPlayer.bufferedPosition.coerceAtLeast(currentPosMs)
        }
    }

    LaunchedEffect(motionMode, videoFrameRate, videoSurfaceRef, exoPlayer) {
        applyTvMotionPipeline(
            activity = activity,
            player = exoPlayer,
            surfaceView = videoSurfaceRef,
            mode = motionMode,
            videoFps = videoFrameRate
        )
    }

    LaunchedEffect(playbackSpeed, exoPlayer) {
        exoPlayer.setPlaybackSpeed(playbackSpeed)
    }

    val prevReleasedEpisode = remember(request.seasonEpisodes, request.episodeNumber) {
        request.seasonEpisodes.lastOrNull { it.episodeNumber < request.episodeNumber && it.isReleased }
    }
    val nextReleasedEpisode = remember(request.seasonEpisodes, request.episodeNumber) {
        request.seasonEpisodes
            .filter { it.episodeNumber > request.episodeNumber && it.isReleased }
            .minByOrNull { it.episodeNumber }
    }

    val cancelPendingQuickSeek: () -> Unit = {
        isHoldingQuickSeek = false
        quickSeekVisible = false
        quickSeekDeltaMs = 0L
        quickSeekSpeedMultiplier = 1
    }

    val switchToNextEpisodeOnce: () -> Boolean = {
        val nextEp = nextReleasedEpisode
        if (nextEp != null && !hasTriggeredEpisodeSwitch) {
            hasTriggeredEpisodeSwitch = true
            cancelPendingQuickSeek()
            sleepTriggeredBanner = false
            if (hasPreparedEpisodeStream && !request.isLiveTv && currentPosMs > 2_000L) {
                onSaveProgress(currentPosMs, durationMs, chosenStudio, chosenAudioFormat)
            }
            onSwitchEpisode(nextEp, chosenStudio)
            true
        } else {
            false
        }
    }

    val latestRequest by rememberUpdatedState(request)
    val latestMotionMode by rememberUpdatedState(motionMode)
    val latestOnSaveProgress by rememberUpdatedState(onSaveProgress)
    val latestSwitchToNextEpisodeOnce by rememberUpdatedState(switchToNextEpisodeOnce)
    val latestClosePlayerOnce by rememberUpdatedState(closePlayerOnce)
    val latestEpisodeSessionKey by rememberUpdatedState(episodeSessionKey)

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var stoppedInBackground by remember(episodeSessionKey, exoPlayer) { mutableStateOf(false) }
    var backgroundResumePosMs by remember(episodeSessionKey, exoPlayer) { mutableLongStateOf(0L) }
    var awaitingSurfaceResume by remember(episodeSessionKey, exoPlayer) { mutableStateOf(false) }
    val lastVideoFrameRealtimeMs = remember(episodeSessionKey, exoPlayer) { AtomicLong(0L) }

    DisposableEffect(lifecycleOwner, exoPlayer, episodeSessionKey) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                    val stopPos = exoPlayer.currentPosition.coerceAtLeast(currentPosMs)
                    userPausedManually = true
                    wantsToPlay = false
                    controlsVisible = true
                    exoPlayer.playWhenReady = false
                    exoPlayer.pause()
                    playerViewRef?.onPause()
                    if (hasPreparedEpisodeStream && !latestRequest.isLiveTv && stopPos > 2_000L) {
                        latestOnSaveProgress(stopPos, exoPlayer.duration.coerceAtLeast(durationMs), chosenStudio, chosenAudioFormat)
                    }
                    // Release hardware MediaCodec cleanly before Android destroys SurfaceView's Surface in background,
                    // preventing black screen + audio-only playback when returning from the app switcher / tray!
                    if (hasPreparedEpisodeStream && activeStreamUrl.isNotBlank() && exoPlayer.playbackState != Player.STATE_IDLE) {
                        backgroundResumePosMs = stopPos
                        stoppedInBackground = true
                        awaitingSurfaceResume = false
                        exoPlayer.stop()
                        LimioLogger.info("PLAYER", "Backgrounded (ON_STOP) -> released codec cleanly at ${stopPos}ms")
                    }
                }
                androidx.lifecycle.Lifecycle.Event.ON_START -> {
                    playerViewRef?.onResume()
                    if (stoppedInBackground && hasPreparedEpisodeStream && activeStreamUrl.isNotBlank() && playerError.isBlank()) {
                        awaitingSurfaceResume = true
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Re-prepare MediaCodec directly onto the freshly created Surface #2 after returning from background/tray
    LaunchedEffect(awaitingSurfaceResume, exoPlayer, videoSurfaceRef, episodeSessionKey) {
        if (!awaitingSurfaceResume) return@LaunchedEffect
        var waitedMs = 0
        while (waitedMs < 450 && videoSurfaceRef?.holder?.surface?.isValid != true) {
            delay(25L)
            waitedMs += 25
        }
        if (!stoppedInBackground || !lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            awaitingSurfaceResume = false
            return@LaunchedEffect
        }
        stoppedInBackground = false
        awaitingSurfaceResume = false
        hasRenderedFirstFrame = false
        playerViewRef?.let { pv ->
            if (pv.player !== exoPlayer) pv.player = exoPlayer
        }
        videoSurfaceRef?.let { sv ->
            if (sv.holder.surface?.isValid == true) {
                exoPlayer.setVideoSurfaceView(sv)
            }
        }
        applySurfaceFrameRateForMemc(videoSurfaceRef, latestMotionMode, videoFrameRate)
        val shouldPlayNow = wantsToPlay && !userPausedManually && !sleepTriggeredBanner
        val resumePos = backgroundResumePosMs.coerceAtLeast(currentPosMs)
        exoPlayer.playWhenReady = shouldPlayNow
        if (!latestRequest.isLiveTv && resumePos > 0L) {
            exoPlayer.seekTo(resumePos)
        }
        exoPlayer.prepare()
        if (shouldPlayNow) {
            exoPlayer.play()
        }
        LimioLogger.info(
            "PLAYER",
            "Foregrounded (ON_START) -> re-prepared codec on fresh Surface at ${resumePos}ms (play=$shouldPlayNow, surfaceWait=${waitedMs}ms)"
        )
    }

    val applyNon4kVideoCap: (androidx.media3.common.TrackSelectionParameters.Builder) -> Unit = { builder ->
        if (!tvCaps.is4kDisplay && tvCaps.displayWidth > 0 && tvCaps.displayHeight > 0) {
            builder.setMaxVideoSize(tvCaps.displayWidth, tvCaps.displayHeight)
        }
    }

    LaunchedEffect(episodeSessionKey, activeStreamUrl, activeHeaders, activeExternalSubs, exoPlayer) {
        if (activeStreamUrl.isBlank()) {
            if (!hasPreparedEpisodeStream && exoPlayer.mediaItemCount > 0) {
                exoPlayer.stop()
                exoPlayer.clearMediaItems()
            }
            return@LaunchedEffect
        }
        httpFactory.setDefaultRequestProperties(mergeDefaultHttpHeaders(activeHeaders))
        playerError = ""
        val isInitialEpisodeLoad = !hasPreparedEpisodeStream
        val baseStartPosMs = if (ignoreInitialStartPosition) 0L else request.startPositionMs
        val resumeAt = if (isInitialEpisodeLoad) {
            maxOf(baseStartPosMs, currentPosMs)
        } else {
            currentPosMs
        }
        val isLifecycleStarted = lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        if (!isLifecycleStarted) {
            userPausedManually = true
        }
        val shouldAutoPlay = isLifecycleStarted && !userPausedManually && !sleepTriggeredBanner
        wantsToPlay = shouldAutoPlay
        hasPreparedEpisodeStream = true
        stoppedInBackground = false
        awaitingSurfaceResume = false

        // Always clear per-stream TrackSelectionOverrides on new stream/failover/exoPlayer recreation
        manualQualityOverride = false
        appliedInitialAudioPref = false
        val resetBuilder = exoPlayer.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .clearVideoSizeConstraints()
        applyNon4kVideoCap(resetBuilder)
        exoPlayer.trackSelectionParameters = resetBuilder.build()

        val itemBuilder = MediaItem.Builder().setUri(activeStreamUrl)
        if (activeExternalSubs.isNotEmpty()) {
            val subConfigs = activeExternalSubs.map { sub ->
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                    .setMimeType(detectExternalSubtitleMimeType(sub.url))
                    .setLanguage(sub.language)
                    .setLabel(sub.label)
                    .build()
            }
            itemBuilder.setSubtitleConfigurations(subConfigs)
        }

        val initialPosMs = if (resumeAt > 3_000L && !request.isLiveTv) resumeAt else 0L
        LimioLogger.info("PLAYER", "Opening stream (${request.title} S${request.seasonNumber}E${request.episodeNumber} | studio=$chosenStudio | autoPlay=$shouldAutoPlay): ${activeStreamUrl.take(96)}")
        // Set playWhenReady BEFORE setMediaItem/prepare so synchronous onPlaybackStateChanged(STATE_BUFFERING)
        // inside prepare() never observes a stale playWhenReady=false and cancels autoplay!
        exoPlayer.playWhenReady = shouldAutoPlay
        exoPlayer.setMediaItem(itemBuilder.build(), initialPosMs)
        exoPlayer.prepare()
        if (shouldAutoPlay) {
            exoPlayer.playWhenReady = true
            exoPlayer.play()
        }
    }

    val togglePlayPause: () -> Unit = {
        lastInteractionTick++
        if (exoPlayer.playbackState == Player.STATE_ENDED) {
            sleepTriggeredBanner = false
            userPausedManually = false
            wantsToPlay = true
            exoPlayer.seekTo(0L)
            exoPlayer.playWhenReady = true
            exoPlayer.play()
            LimioLogger.info("PLAYER_UI", "Restarted ended stream via Play/Pause")
        } else {
            val nextPlay = !wantsToPlay
            if (nextPlay) {
                sleepTriggeredBanner = false
            }
            userPausedManually = !nextPlay
            wantsToPlay = nextPlay
            if (nextPlay && stoppedInBackground && activeStreamUrl.isNotBlank()) {
                // Returning from tray: wait for fresh Surface re-bind coroutine to prepare with playWhenReady=true
                awaitingSurfaceResume = true
            } else {
                exoPlayer.playWhenReady = nextPlay
                if (nextPlay) {
                    if (exoPlayer.playbackState == Player.STATE_IDLE && activeStreamUrl.isNotBlank()) {
                        exoPlayer.prepare()
                    }
                    exoPlayer.play()
                } else {
                    exoPlayer.pause()
                }
            }
            LimioLogger.info("PLAYER_UI", "Toggled Play/Pause -> playWhenReady=$nextPlay (state=${exoPlayer.playbackState})")
        }
    }

    DisposableEffect(exoPlayer, episodeSessionKey) {
        val sessionEpisodeKey = episodeSessionKey
        val sessionIsLiveTv = request.isLiveTv
        val sessionSaveProgress = onSaveProgress
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                // Keep wantsToPlay decoupled from transient buffering so the Play/Pause button NEVER flip-flops!
                isActuallyPlaying = playing
                if (playing) {
                    lastVideoFrameRealtimeMs.set(android.os.SystemClock.elapsedRealtime())
                    sleepTriggeredBanner = false
                    if (!userPausedManually) {
                        wantsToPlay = true
                    }
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) {
                    if (exoPlayer.playbackState != Player.STATE_ENDED || !hasPreparedEpisodeStream) {
                        wantsToPlay = true
                    }
                } else if (
                    userPausedManually ||
                    sleepTriggeredBanner ||
                    reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY ||
                    reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS
                ) {
                    if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY ||
                        reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS
                    ) {
                        userPausedManually = true
                        controlsVisible = true
                    }
                    wantsToPlay = false
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY && hasPreparedEpisodeStream && !userPausedManually && !sleepTriggeredBanner) {
                    wantsToPlay = true
                    if (!exoPlayer.playWhenReady) {
                        exoPlayer.playWhenReady = true
                        exoPlayer.play()
                    }
                }
                if (playbackState == Player.STATE_ENDED && !latestRequest.isLiveTv && hasPreparedEpisodeStream) {
                    val dur = exoPlayer.duration.coerceAtLeast(durationMs)
                    latestOnSaveProgress(dur, dur, chosenStudio, chosenAudioFormat)
                    if (sleepChoice == SleepTimerChoice.END_OF_FILE) {
                        userPausedManually = true
                        wantsToPlay = false
                        sleepChoice = SleepTimerChoice.OFF
                        sleepTriggeredBanner = true
                        controlsVisible = true
                        return
                    }
                    if (!latestSwitchToNextEpisodeOnce()) {
                        wantsToPlay = false
                        latestClosePlayerOnce()
                    }
                }
            }

            override fun onRenderedFirstFrame() {
                hasRenderedFirstFrame = true
                lastVideoFrameRealtimeMs.set(android.os.SystemClock.elapsedRealtime())
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                videoWidth = videoSize.width
                videoHeight = videoSize.height
                val vf = exoPlayer.videoFormat
                val formatRate = vf?.frameRate ?: -1f
                if (formatRate > 20f) videoFrameRate = formatRate
                videoCodecName = prettyVideoCodec(vf?.sampleMimeType.orEmpty())
                val rawBitrate = vf?.bitrate ?: 0
                if (rawBitrate > 0) {
                    videoBitrateMbps = rawBitrate / 1_000_000f
                }
                LimioLogger.info(
                    "VIDEO",
                    "Video ready: ${videoSize.width}x${videoSize.height} @ ${if (formatRate > 0) formatRate else "auto"} fps | motion=${latestMotionMode.id}"
                )
            }

            override fun onTracksChanged(tracks: Tracks) {
                val parsedAudio = extractAudioChoices(tracks, activeKnownVoices)
                audioChoices = parsedAudio
                videoChoices = extractVideoChoices(tracks, manualQualityOverride)
                subtitleChoices = extractSubtitleChoices(tracks)

                val af = exoPlayer.audioFormat
                audioCodecSummary = formatAudioTechSummary(af)

                if (!appliedInitialAudioPref && parsedAudio.size > 1) {
                    val byStudio = if (chosenStudio.isNotBlank()) {
                        parsedAudio.firstOrNull {
                            VoiceNormalizer.studioMatchesPreference(it.studioTitle, chosenStudio)
                        }
                    } else null
                    val byIndex = if (preferredAudioIdx in parsedAudio.indices) {
                        parsedAudio[preferredAudioIdx]
                    } else null

                    val target = byStudio ?: byIndex
                    if (target != null) {
                        appliedInitialAudioPref = true
                        selectAudioTrack(exoPlayer, tracks, target.groupIndex, target.trackIndex)
                        chosenStudio = target.studioTitle
                        chosenAudioFormat = target.formatDetail
                    } else {
                        appliedInitialAudioPref = true
                    }
                } else {
                    parsedAudio.firstOrNull { it.isSelected }?.let { sel ->
                        if (chosenStudio.isBlank()) chosenStudio = sel.studioTitle
                        chosenAudioFormat = sel.formatDetail
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val failedUrl = activeStreamUrl
                if (failedUrl.isNotBlank()) {
                    failedStreamUrls.add(failedUrl)
                }
                LimioLogger.error(
                    "PLAYER_ERR",
                    "Playback error (${error.errorCodeName}) on ${failedUrl.take(96)}",
                    error
                )
                val backup = activeFallbackUrl.ifBlank {
                    if (activeDashUrl.isNotBlank() && failedUrl != activeDashUrl) activeDashUrl else ""
                }
                if (!triedFallbackUrl && backup.isNotBlank() && backup != failedUrl && backup !in failedStreamUrls) {
                    triedFallbackUrl = true
                    val matchingAlt = latestRequest.alternativeStreams.firstOrNull { it.streamUrl == backup }
                    if (matchingAlt != null && (matchingAlt.headers.isNotEmpty() || latestRequest.isLiveTv)) {
                        activeHeaders = matchingAlt.headers
                    }
                    LimioLogger.info("PLAYER", "Silently switching to backup stream URL")
                    activeStreamUrl = backup
                    return
                }

                // Multi-mirror automatic failover across alternative online balancers / backup IPTV streams!
                val nextAlt = latestRequest.alternativeStreams
                    .filter { it.streamUrl.isNotBlank() && it.streamUrl !in failedStreamUrls && it.streamUrl != failedUrl }
                    .sortedWith(
                        compareByDescending<OnlineStreamOption> {
                            chosenStudio.isNotBlank() && VoiceNormalizer.studioMatchesPreference(it.studioName, chosenStudio)
                        }.thenBy {
                            if (it.hasAdsWarning) 1 else 0
                        }
                    )
                    .firstOrNull()

                if (nextAlt != null) {
                    LimioLogger.info(
                        "PLAYER",
                        "Auto-failover to working mirror (${nextAlt.providerName} · ${nextAlt.studioName}): ${nextAlt.streamUrl.take(96)}"
                    )
                    currentPosMs = exoPlayer.currentPosition.coerceAtLeast(currentPosMs)
                    if (nextAlt.studioName.isNotBlank()) chosenStudio = nextAlt.studioName
                    if (nextAlt.audioFormatLabel.isNotBlank()) chosenAudioFormat = nextAlt.audioFormatLabel
                    preferredAudioIdx = nextAlt.preferredAudioIndex
                    activeKnownVoices = nextAlt.allVoicesInStream
                    appliedInitialAudioPref = false
                    triedFallbackUrl = false
                    activeDashUrl = nextAlt.dashUrl
                    activeFallbackUrl = nextAlt.fallbackUrl
                    activeExternalSubs = nextAlt.subtitles
                    activeHeaders = nextAlt.headers
                    activeStreamUrl = nextAlt.streamUrl
                } else if (activeMagnetUri.isNotBlank() && !hasRenderedFirstFrame) {
                    // Torrent contour failover:
                    // 1) If local TorrServe (127.0.0.1:8090) failed before first frame, bypass it to embedded libtorrent4j.
                    // 2) Otherwise try next healthy backup torrent from the same movie/season!
                    val isTorrServeFailure = failedUrl.startsWith("http://127.0.0.1:8090/")
                    if (isTorrServeFailure && !preferEmbeddedTorrent) {
                        LimioLogger.warn("PLAYER", "Local TorrServe stream failed before first frame -> falling back to embedded engine")
                        LimioTorrentStreamer.stopStream()
                        preferEmbeddedTorrent = true
                        activeStreamUrl = ""
                        hasPreparedEpisodeStream = false
                        torrentAttemptNonce++
                        return
                    }
                    failedMagnetUris.add(activeMagnetUri)
                    val backupTorrent = if (torrentAutoFailoverCount < 2) {
                        latestRequest.alternativeTorrents.firstOrNull { cand ->
                            cand.magnet.isNotBlank() && cand.magnet !in failedMagnetUris
                        }
                    } else null
                    if (backupTorrent != null) {
                        torrentAutoFailoverCount++
                        LimioLogger.warn(
                            "PLAYER",
                            "Torrent playback error before first frame -> switching to backup torrent (${backupTorrent.tracker} · seeds=${backupTorrent.seeds})"
                        )
                        LimioTorrentStreamer.stopStream()
                        activeStreamUrl = ""
                        hasPreparedEpisodeStream = false
                        activeMagnetUri = backupTorrent.magnet
                        torrentAttemptNonce++
                    } else {
                        playerError = "Торрент-раздача оборвалась или не отдаёт данные. Повторите запуск или выберите другую раздачу."
                        controlsVisible = true
                    }
                } else {
                    playerError = if (activeMagnetUri.isNotBlank()) {
                        "Торрент-поток прервался (мало активных сидов). Нажмите «Повторить» или выберите соседнюю раздачу."
                    } else {
                        "Не удалось воспроизвести поток. Выберите другую дорожку кнопкой с нотой."
                    }
                    controlsVisible = true
                }
            }
        }
        // Real-time PTS cadence detector for MKV torrents & streams where container Format.frameRate == -1:
        // Measures frame intervals on decoder thread and signals exact film cadence (23.976/24/25/29.97 fps)
        // to SurfaceFlinger so MediaTek/Haier hardware MJC (MEMC) engages immediately!
        var prevPtsUs = -1L
        val deltas = LongArray(16)
        var deltaCount = 0
        var cadenceLocked = false
        val frameListener = VideoFrameMetadataListener { presentationTimeUs, _, format, _ ->
            lastVideoFrameRealtimeMs.set(android.os.SystemClock.elapsedRealtime())
            if (cadenceLocked) return@VideoFrameMetadataListener
            val fmtFps = format.frameRate
            if (fmtFps in 20f..125f) {
                cadenceLocked = true
                activity?.runOnUiThread {
                    if (abs(videoFrameRate - fmtFps) > 0.05f) videoFrameRate = fmtFps
                    applySurfaceFrameRateForMemc(videoSurfaceRef, latestMotionMode, fmtFps)
                }
                return@VideoFrameMetadataListener
            }
            if (prevPtsUs >= 0L) {
                val d = presentationTimeUs - prevPtsUs
                if (d in 14_000L..50_000L) {
                    deltas[deltaCount % deltas.size] = d
                    deltaCount++
                    if (deltaCount >= 16) {
                        val sorted = deltas.sortedArray()
                        val medianUs = sorted[sorted.size / 2]
                        val rawFps = 1_000_000f / medianUs.toFloat()
                        val snappedFps = when {
                            abs(rawFps - 23.976f) < 0.22f -> 23.976f
                            abs(rawFps - 24.0f) < 0.22f -> 24.0f
                            abs(rawFps - 25.0f) < 0.25f -> 25.0f
                            abs(rawFps - 29.97f) < 0.25f -> 29.97f
                            abs(rawFps - 30.0f) < 0.25f -> 30.0f
                            abs(rawFps - 50.0f) < 0.4f -> 50.0f
                            abs(rawFps - 59.94f) < 0.4f -> 59.94f
                            abs(rawFps - 60.0f) < 0.4f -> 60.0f
                            else -> rawFps
                        }
                        cadenceLocked = true
                        LimioLogger.info("MEMC", "Measured live stream cadence: ${snappedFps} fps (median=${medianUs}us)")
                        activity?.runOnUiThread {
                            videoFrameRate = snappedFps
                            applySurfaceFrameRateForMemc(videoSurfaceRef, latestMotionMode, snappedFps)
                        }
                    }
                }
            }
            prevPtsUs = presentationTimeUs
        }

        exoPlayer.setVideoFrameMetadataListener(frameListener)
        exoPlayer.addListener(listener)
        onDispose {
            val isSameEpisode = latestEpisodeSessionKey == sessionEpisodeKey
            val targetIsLive = if (isSameEpisode) latestRequest.isLiveTv else sessionIsLiveTv
            val saveFn = if (isSameEpisode) latestOnSaveProgress else sessionSaveProgress
            if (hasPreparedEpisodeStream && !targetIsLive && exoPlayer.currentPosition > 2_000L) {
                currentPosMs = exoPlayer.currentPosition
                saveFn(exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L), chosenStudio, chosenAudioFormat)
            }
            exoPlayer.clearVideoFrameMetadataListener(frameListener)
            exoPlayer.removeListener(listener)
        }
    }

    LaunchedEffect(exoPlayer, episodeSessionKey, skipSegments, sleepChoice, sleepDeadlineEpochMs, nextReleasedEpisode) {
        var tick = 0
        var tailStallTicks = 0
        var playingAnchorPosMs = -1L
        var lastFreezeRecoveryRealtimeMs = 0L
        var consecutiveFreezeRecoveries = 0
        while (true) {
            if (hasPreparedEpisodeStream && activeStreamUrl.isNotBlank() && exoPlayer.playbackState != Player.STATE_IDLE) {
                val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                val bufPos = exoPlayer.bufferedPosition.coerceAtLeast(pos)
                val dur = exoPlayer.duration.coerceAtLeast(0L)
                if (dur != durationMs) durationMs = dur
                // Avoid triggering root Compose recompositions 2.5x/sec during hidden-OSD fullscreen movie playback!
                val shouldPublishPos = controlsVisible || quickSeekVisible || abs(pos - currentPosMs) >= 1_000L
                if (shouldPublishPos) {
                    currentPosMs = pos
                    bufferedPosMs = bufPos
                }

                // Auto-recovery watchdog when hardware MediaCodec video freezes while audio keeps playing
                val nowRealtimeMs = android.os.SystemClock.elapsedRealtime()
                val activelyPlayingVideo = exoPlayer.isPlaying &&
                    exoPlayer.playbackState == Player.STATE_READY &&
                    hasRenderedFirstFrame &&
                    exoPlayer.videoFormat != null &&
                    !isBuffering &&
                    !quickSeekVisible &&
                    !stoppedInBackground
                if (activelyPlayingVideo) {
                    if (playingAnchorPosMs < 0L || pos < playingAnchorPosMs) {
                        playingAnchorPosMs = pos
                    }
                    val lastFrameMs = lastVideoFrameRealtimeMs.get()
                    if (shouldTriggerVideoFreezeRecovery(
                            isActivelyPlayingVideo = true,
                            currentPosMs = pos,
                            playingAnchorPosMs = playingAnchorPosMs,
                            lastVideoFrameRealtimeMs = lastFrameMs,
                            nowRealtimeMs = nowRealtimeMs,
                            lastRecoveryRealtimeMs = lastFreezeRecoveryRealtimeMs
                        )
                    ) {
                        val staleMs = (nowRealtimeMs - lastFrameMs).coerceAtLeast(0L)
                        consecutiveFreezeRecoveries = if (nowRealtimeMs - lastFreezeRecoveryRealtimeMs <= 25_000L) {
                            consecutiveFreezeRecoveries + 1
                        } else {
                            1
                        }
                        lastFreezeRecoveryRealtimeMs = nowRealtimeMs
                        lastVideoFrameRealtimeMs.set(nowRealtimeMs)
                        playingAnchorPosMs = pos
                        if (consecutiveFreezeRecoveries <= 1) {
                            LimioLogger.warn(
                                "VIDEO",
                                "Video freeze while audio playing (no frame for ${staleMs}ms at ${pos}ms) -> flushing decoder & surface"
                            )
                            videoSurfaceRef?.let { sv ->
                                if (sv.holder.surface?.isValid == true) {
                                    exoPlayer.setVideoSurfaceView(sv)
                                }
                            }
                            if (!latestRequest.isLiveTv) {
                                exoPlayer.seekTo(pos)
                            } else {
                                exoPlayer.seekToDefaultPosition()
                            }
                        } else {
                            LimioLogger.warn(
                                "VIDEO",
                                "Repeated video freeze #$consecutiveFreezeRecoveries (no frame for ${staleMs}ms at ${pos}ms) -> resetting MediaCodec"
                            )
                            hasRenderedFirstFrame = false
                            exoPlayer.stop()
                            videoSurfaceRef?.let { sv ->
                                if (sv.holder.surface?.isValid == true) {
                                    exoPlayer.setVideoSurfaceView(sv)
                                }
                            }
                            exoPlayer.playWhenReady = true
                            if (!latestRequest.isLiveTv && pos > 0L) {
                                exoPlayer.seekTo(pos)
                            }
                            exoPlayer.prepare()
                            exoPlayer.play()
                        }
                    } else if (nowRealtimeMs - lastFrameMs < 1_000L && nowRealtimeMs - lastFreezeRecoveryRealtimeMs > 25_000L) {
                        consecutiveFreezeRecoveries = 0
                    }
                } else {
                    playingAnchorPosMs = -1L
                }

                // Guard against HLS/DASH tail-segment buffering hangs in the final 1.2s of an episode
                if (!latestRequest.isLiveTv && !latestRequest.isTrailer &&
                    durationMs >= 60_000L &&
                    pos >= (durationMs - 1_200L) &&
                    sleepChoice != SleepTimerChoice.END_OF_FILE &&
                    !sleepTriggeredBanner &&
                    !userPausedManually
                ) {
                    if (exoPlayer.playbackState == Player.STATE_ENDED) {
                        if (!latestSwitchToNextEpisodeOnce() && !hasTriggeredEpisodeSwitch) {
                            latestClosePlayerOnce()
                        }
                    } else if (isBuffering && nextReleasedEpisode != null) {
                        tailStallTicks++
                        if (tailStallTicks >= 3) {
                            latestSwitchToNextEpisodeOnce()
                        }
                    } else {
                        tailStallTicks = 0
                    }
                } else {
                    tailStallTicks = 0
                }
            }
            val pos = currentPosMs

            if (sleepChoice.minutes > 0 && sleepDeadlineEpochMs > 0L) {
                val leftMs = sleepDeadlineEpochMs - System.currentTimeMillis()
                if (leftMs <= 0L) {
                    userPausedManually = true
                    exoPlayer.playWhenReady = false
                    exoPlayer.pause()
                    wantsToPlay = false
                    sleepChoice = SleepTimerChoice.OFF
                    sleepDeadlineEpochMs = 0L
                    sleepRemainingMin = 0
                    sleepTriggeredBanner = true
                    controlsVisible = true
                } else {
                    sleepRemainingMin = ((leftMs + 59_999L) / 60_000L).toInt()
                }
            }

            if (hasPreparedEpisodeStream && activeStreamUrl.isNotBlank()) {
                val hitAd = skipSegments.adRanges.firstOrNull { pos in it.startMs..(it.endMs - 1_200L) }
                if (hitAd != null && lastAutoSkippedAdStart != hitAd.startMs) {
                    lastAutoSkippedAdStart = hitAd.startMs
                    exoPlayer.seekTo(hitAd.endMs)
                }
            }

            tick++
            if (tick % 16 == 0 && hasPreparedEpisodeStream && activeStreamUrl.isNotBlank() && !latestRequest.isLiveTv && pos > 3_000L) {
                latestOnSaveProgress(pos, durationMs, chosenStudio, chosenAudioFormat)
            }
            delay(400)
        }
    }

    val inEndCreditsWindow by remember(episodeSessionKey, nextReleasedEpisode, request.isLiveTv, request.isTrailer) {
        derivedStateOf {
            if (request.isLiveTv || request.isTrailer || nextReleasedEpisode == null) {
                false
            } else {
                val outro = skipSegments.outro
                (outro != null && currentPosMs >= outro.startMs) ||
                    (outro == null && durationMs >= 180_000L && currentPosMs >= (durationMs - 20_000L))
            }
        }
    }

    LaunchedEffect(episodeSessionKey, inEndCreditsWindow, autoNextDismissed, sleepChoice) {
        if (inEndCreditsWindow && !autoNextDismissed && nextReleasedEpisode != null && sleepChoice != SleepTimerChoice.END_OF_FILE) {
            var rem = 8
            nextEpCountdownSec = rem
            while (rem > 0) {
                delay(1_000L)
                if (!inEndCreditsWindow || autoNextDismissed || hasTriggeredEpisodeSwitch) {
                    nextEpCountdownSec = 0
                    return@LaunchedEffect
                }
                if (wantsToPlay) {
                    rem--
                    nextEpCountdownSec = rem
                }
            }
            if (inEndCreditsWindow && !autoNextDismissed && wantsToPlay) {
                switchToNextEpisodeOnce()
            }
        } else {
            nextEpCountdownSec = 0
        }
    }

    val activeSkipPrompt: ActiveSkipPrompt? by remember(
        episodeSessionKey,
        nextReleasedEpisode,
        request.isLiveTv,
        request.isTrailer
    ) {
        derivedStateOf {
            if (request.isLiveTv || request.isTrailer) return@derivedStateOf null
            val intro = skipSegments.intro
            val recap = skipSegments.recap
            val outro = skipSegments.outro

            when {
                recap != null && currentPosMs in recap.startMs..(recap.endMs - 1_500L) ->
                    ActiveSkipPrompt(label = "Пропустить повтор · OK", targetMs = recap.endMs)
                intro != null && currentPosMs in intro.startMs..(intro.endMs - 1_500L) ->
                    ActiveSkipPrompt(label = "Пропустить заставку · OK", targetMs = intro.endMs)
                inEndCreditsWindow && nextReleasedEpisode != null -> {
                    val label = if (!autoNextDismissed && nextEpCountdownSec > 0) {
                        "Следующая серия ($nextEpCountdownSec) · OK"
                    } else {
                        "Следующая серия · OK"
                    }
                    ActiveSkipPrompt(label = label, targetMs = outro?.endMs ?: durationMs, switchToNextEpisode = true)
                }
                else -> null
            }
        }
    }

    val triggerActiveSkipPrompt: () -> Boolean = {
        val prompt = activeSkipPrompt
        if (prompt != null) {
            if (prompt.switchToNextEpisode && nextReleasedEpisode != null) {
                switchToNextEpisodeOnce()
            } else {
                exoPlayer.seekTo(prompt.targetMs)
                currentPosMs = prompt.targetMs
                controlsVisible = false
            }
            true
        } else {
            false
        }
    }

    val commitPendingQuickSeekImmediately: () -> Unit = {
        if (quickSeekVisible && !request.isLiveTv) {
            isHoldingQuickSeek = false
            if (abs(exoPlayer.currentPosition - quickSeekTargetPosMs) > 200L) {
                exoPlayer.seekTo(quickSeekTargetPosMs)
            }
            currentPosMs = quickSeekTargetPosMs
            quickSeekVisible = false
            quickSeekDeltaMs = 0L
            quickSeekSpeedMultiplier = 1
        }
    }

    val handleQuickSeekKeyEvent: (AndroidKeyEvent, Int) -> Boolean = { native, dir ->
        if (request.isLiveTv) {
            true
        } else {
            val evTime = if (native.eventTime > 0L) native.eventTime else android.os.SystemClock.uptimeMillis()
            val maxSeekPos = if (durationMs > 2_000L) durationMs - 2_000L else Long.MAX_VALUE
            when (native.action) {
                AndroidKeyEvent.ACTION_DOWN -> {
                    if (native.repeatCount <= 0) {
                        // Single or additive multi-tap (+15s -> +30s -> +45s ...) without opening bottom menu
                        val base = if (quickSeekVisible) {
                            quickSeekBasePosMs
                        } else {
                            currentPosMs.coerceAtLeast(exoPlayer.currentPosition.coerceAtLeast(0L))
                        }
                        val nextDelta = (if (quickSeekVisible) quickSeekDeltaMs else 0L) + (15_000L * dir)
                        val clampedTarget = (base + nextDelta).coerceIn(0L, maxSeekPos)
                        quickSeekBasePosMs = base
                        quickSeekTargetPosMs = clampedTarget
                        quickSeekDeltaMs = clampedTarget - base
                        quickSeekDirection = dir
                        quickSeekSpeedMultiplier = 1
                        isHoldingQuickSeek = false
                        quickSeekVisible = true
                        quickSeekTick++
                    } else {
                        // Button held down: progressive acceleration 2x -> 4x -> 8x -> 16x
                        if (!isHoldingQuickSeek) {
                            isHoldingQuickSeek = true
                            quickSeekHoldStartMs = evTime
                            quickSeekLastRepeatMs = evTime - 80L
                            if (!quickSeekVisible) {
                                val base = currentPosMs.coerceAtLeast(exoPlayer.currentPosition.coerceAtLeast(0L))
                                quickSeekBasePosMs = base
                                quickSeekDeltaMs = 0L
                                quickSeekTargetPosMs = base
                                quickSeekVisible = true
                            }
                        }
                        val heldMs = (evTime - quickSeekHoldStartMs).coerceAtLeast(0L)
                        val mult = when {
                            heldMs >= 5_500L -> 16
                            heldMs >= 3_400L -> 8
                            heldMs >= 1_600L -> 4
                            else -> 2
                        }
                        val dtMs = (evTime - quickSeekLastRepeatMs).coerceIn(35L, 260L)
                        quickSeekLastRepeatMs = evTime
                        val stepDelta = ((dtMs * mult * 15_000L) / 1_000L) * dir
                        val nextDelta = quickSeekDeltaMs + stepDelta
                        val clampedTarget = (quickSeekBasePosMs + nextDelta).coerceIn(0L, maxSeekPos)
                        quickSeekTargetPosMs = clampedTarget
                        quickSeekDeltaMs = clampedTarget - quickSeekBasePosMs
                        quickSeekDirection = dir
                        quickSeekSpeedMultiplier = mult
                        quickSeekVisible = true
                        quickSeekTick++

                        // Lightweight live frame scrub preview on online streams while holding
                        if (request.magnetUri.isBlank() && evTime - quickSeekLastPreviewMs >= 850L) {
                            quickSeekLastPreviewMs = evTime
                            exoPlayer.seekTo(clampedTarget)
                            currentPosMs = clampedTarget
                        }
                    }
                    true
                }
                AndroidKeyEvent.ACTION_UP -> {
                    if (isHoldingQuickSeek) {
                        isHoldingQuickSeek = false
                        exoPlayer.seekTo(quickSeekTargetPosMs)
                        currentPosMs = quickSeekTargetPosMs
                        LimioLogger.info(
                            "SEEK",
                            "Committed hold seek (${quickSeekSpeedMultiplier}x) -> pos=${quickSeekTargetPosMs}ms (delta=${quickSeekDeltaMs}ms)"
                        )
                        quickSeekTick++
                    }
                    true
                }
                else -> true
            }
        }
    }

    // Coalesce multi-taps (260ms) into a single clean decoder seek, guard dropped IR ACTION_UPs, and auto-fade pill
    LaunchedEffect(episodeSessionKey, activeStreamUrl, quickSeekVisible, isHoldingQuickSeek, quickSeekTick) {
        if (!quickSeekVisible) return@LaunchedEffect
        if (isHoldingQuickSeek) {
            // Watchdog in case an IR/CEC remote drops ACTION_UP after a hold
            delay(380L)
            isHoldingQuickSeek = false
            if (!request.isLiveTv) {
                exoPlayer.seekTo(quickSeekTargetPosMs)
                currentPosMs = quickSeekTargetPosMs
            }
            delay(950L)
            quickSeekVisible = false
            quickSeekDeltaMs = 0L
            quickSeekSpeedMultiplier = 1
        } else {
            delay(260L)
            if (!request.isLiveTv && abs(exoPlayer.currentPosition - quickSeekTargetPosMs) > 200L) {
                exoPlayer.seekTo(quickSeekTargetPosMs)
                currentPosMs = quickSeekTargetPosMs
                LimioLogger.info("SEEK", "Committed quick seek -> pos=${quickSeekTargetPosMs}ms (delta=${quickSeekDeltaMs}ms)")
            }
            delay(950L)
            quickSeekVisible = false
            quickSeekDeltaMs = 0L
            quickSeekSpeedMultiplier = 1
        }
    }

    if (controlsVisible && wantsToPlay && isActuallyPlaying && !isBuffering && activeSheet == PlayerSheet.NONE && !bottomEpisodesExpanded && playerError.isBlank()) {
        OsdAutoHideEffect(
            userExplicitlyOpenedOsd = userExplicitlyOpenedOsd,
            lastInteractionTick = lastInteractionTick,
            onHide = { controlsVisible = false }
        )
    }

    // Focus management when opening/closing OSD or sheets (NEVER triggered by skip-intro arrival while OSD is open!)
    LaunchedEffect(controlsVisible, activeSheet, bottomEpisodesExpanded, playerError.isNotBlank()) {
        if (playerError.isNotBlank()) return@LaunchedEffect
        if (activeSheet != PlayerSheet.NONE || bottomEpisodesExpanded) return@LaunchedEffect
        withFrameNanos { }
        if (controlsVisible) {
            val restoreTarget = when (sheetOpenedFrom) {
                PlayerSheet.AUDIO -> audioBtnFocus
                PlayerSheet.SUBTITLES -> subtitlesBtnFocus
                PlayerSheet.QUALITY -> qualityBtnFocus
                PlayerSheet.MEMC -> memcBtnFocus
                PlayerSheet.ASPECT -> aspectBtnFocus
                PlayerSheet.MORE_MENU -> moreBtnFocus
                else -> playPauseFocus
            }
            sheetOpenedFrom = PlayerSheet.NONE
            runCatching { restoreTarget.requestFocus() }.onFailure {
                runCatching { playPauseFocus.requestFocus() }
            }
        } else if (activeSkipPrompt != null) {
            runCatching { skipPromptFocus.requestFocus() }
        } else {
            runCatching { rootFocus.requestFocus() }
        }
    }

    LaunchedEffect(activeSkipPrompt != null, activeSkipPrompt?.switchToNextEpisode, controlsVisible, activeSheet, playerError.isNotBlank()) {
        if (playerError.isNotBlank()) return@LaunchedEffect
        if (!controlsVisible && activeSheet == PlayerSheet.NONE) {
            withFrameNanos { }
            if (activeSkipPrompt != null) {
                runCatching { skipPromptFocus.requestFocus() }
                delay(45L)
                if (!controlsVisible && activeSheet == PlayerSheet.NONE) {
                    runCatching { skipPromptFocus.requestFocus() }
                }
            } else {
                runCatching { rootFocus.requestFocus() }
            }
        }
    }

    BackHandler {
        when {
            activeSheet == PlayerSheet.SPEED ||
                activeSheet == PlayerSheet.SLEEP_TIMER ||
                activeSheet == PlayerSheet.FILES_LIST ||
                activeSheet == PlayerSheet.VIDEO_INFO -> activeSheet = PlayerSheet.MORE_MENU
            activeSheet != PlayerSheet.NONE -> {
                activeSheet = PlayerSheet.NONE
                lastInteractionTick++
            }
            bottomEpisodesExpanded -> {
                bottomEpisodesExpanded = false
                lastInteractionTick++
            }
            controlsVisible && wantsToPlay && playerError.isBlank() -> controlsVisible = false
            else -> {
                if (hasPreparedEpisodeStream && !request.isLiveTv && currentPosMs > 2_000L) {
                    onSaveProgress(currentPosMs, durationMs, chosenStudio, chosenAudioFormat)
                }
                closePlayerOnce()
            }
        }
    }

    // IMPORTANT: Once video renders, keep root Box transparent (Window decorView is already Black!)
    // so when OSD fades out after 5s, ZERO Compose UI layers sit on Client Target above SurfaceView,
    // allowing MediaTek/Haier HWC to run pure hardware SidebandStream + MJC (MEMC) + AISR!
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(if (hasRenderedFirstFrame) Modifier else Modifier.background(Color.Black))
            .onKeyEvent { event ->
                val native = event.nativeKeyEvent
                if (controlsVisible) lastInteractionTick++

                if (playerError.isNotBlank()) {
                    if (native.keyCode == AndroidKeyEvent.KEYCODE_MEDIA_NEXT) {
                        if (native.action == AndroidKeyEvent.ACTION_UP && native.repeatCount == 0) {
                            switchToNextEpisodeOnce()
                        }
                        return@onKeyEvent true
                    }
                    if (native.keyCode == AndroidKeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                        if (native.action == AndroidKeyEvent.ACTION_UP && native.repeatCount == 0) {
                            prevReleasedEpisode?.let { prev ->
                                cancelPendingQuickSeek()
                                sleepTriggeredBanner = false
                                if (hasPreparedEpisodeStream && !request.isLiveTv && currentPosMs > 2_000L) {
                                    onSaveProgress(currentPosMs, durationMs, chosenStudio, chosenAudioFormat)
                                }
                                onSwitchEpisode(prev, chosenStudio)
                            }
                        }
                        return@onKeyEvent true
                    }
                    return@onKeyEvent false
                }

                // Hardware media Play/Pause button on TV remote works anytime!
                if (native.keyCode == AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
                    native.keyCode == AndroidKeyEvent.KEYCODE_MEDIA_PLAY ||
                    native.keyCode == AndroidKeyEvent.KEYCODE_MEDIA_PAUSE
                ) {
                    if (native.action == AndroidKeyEvent.ACTION_UP) {
                        commitPendingQuickSeekImmediately()
                        togglePlayPause()
                        userExplicitlyOpenedOsd = true
                        controlsVisible = true
                    }
                    return@onKeyEvent true
                }

                // Dedicated hardware Next/Previous Episode & Menu/Info keys on TV Box / AirMouse remotes
                if (native.keyCode == AndroidKeyEvent.KEYCODE_MEDIA_NEXT) {
                    if (native.action == AndroidKeyEvent.ACTION_UP && native.repeatCount == 0) {
                        switchToNextEpisodeOnce()
                    }
                    return@onKeyEvent true
                }
                if (native.keyCode == AndroidKeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                    if (native.action == AndroidKeyEvent.ACTION_UP && native.repeatCount == 0) {
                        prevReleasedEpisode?.let { prev ->
                            cancelPendingQuickSeek()
                            sleepTriggeredBanner = false
                            if (hasPreparedEpisodeStream && !request.isLiveTv && currentPosMs > 2_000L) {
                                onSaveProgress(currentPosMs, durationMs, chosenStudio, chosenAudioFormat)
                            }
                            onSwitchEpisode(prev, chosenStudio)
                        }
                    }
                    return@onKeyEvent true
                }
                if (native.keyCode == AndroidKeyEvent.KEYCODE_MENU || native.keyCode == AndroidKeyEvent.KEYCODE_INFO) {
                    if (native.action == AndroidKeyEvent.ACTION_UP && native.repeatCount == 0) {
                        commitPendingQuickSeekImmediately()
                        userExplicitlyOpenedOsd = true
                        controlsVisible = !controlsVisible
                    }
                    return@onKeyEvent true
                }

                // Dedicated hardware Rewind / Fast-Forward media keys ALWAYS use HUD-less Quick Seek!
                if (native.keyCode == AndroidKeyEvent.KEYCODE_MEDIA_REWIND) {
                    if (controlsVisible && activeSheet == PlayerSheet.NONE) controlsVisible = false
                    return@onKeyEvent handleQuickSeekKeyEvent(native, -1)
                }
                if (native.keyCode == AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                    if (controlsVisible && activeSheet == PlayerSheet.NONE) controlsVisible = false
                    return@onKeyEvent handleQuickSeekKeyEvent(native, +1)
                }

                if (!controlsVisible && activeSheet == PlayerSheet.NONE) {
                    when (native.keyCode) {
                        AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
                            handleQuickSeekKeyEvent(native, -1)
                        }
                        AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                            handleQuickSeekKeyEvent(native, +1)
                        }
                        AndroidKeyEvent.KEYCODE_DPAD_UP,
                        AndroidKeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (native.action == AndroidKeyEvent.ACTION_UP) {
                                commitPendingQuickSeekImmediately()
                                userExplicitlyOpenedOsd = true
                                controlsVisible = true
                            }
                            true
                        }
                        AndroidKeyEvent.KEYCODE_DPAD_CENTER,
                        AndroidKeyEvent.KEYCODE_ENTER,
                        AndroidKeyEvent.KEYCODE_NUMPAD_ENTER,
                        AndroidKeyEvent.KEYCODE_BUTTON_A -> {
                            if (activeSkipPrompt != null) {
                                // Fallback guarantee: if root Box holds focus instead of SkipOverlayButton,
                                // pressing OK still triggers Skip Intro / Next Episode 100% of the time!
                                if (native.action == AndroidKeyEvent.ACTION_UP && native.repeatCount == 0) {
                                    commitPendingQuickSeekImmediately()
                                    triggerActiveSkipPrompt()
                                }
                                true
                            } else {
                                if (native.action == AndroidKeyEvent.ACTION_UP) {
                                    commitPendingQuickSeekImmediately()
                                    userExplicitlyOpenedOsd = true
                                    controlsVisible = true
                                }
                                true
                            }
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
            .pointerInput(activeSheet, playerError.isNotBlank()) {
                detectTapGestures {
                    if (playerError.isNotBlank()) return@detectTapGestures
                    if (activeSheet != PlayerSheet.NONE) {
                        activeSheet = PlayerSheet.NONE
                    } else {
                        controlsVisible = !controlsVisible
                    }
                    lastInteractionTick++
                }
            }
            .focusRequester(rootFocus)
            .focusProperties { canFocus = activeSheet == PlayerSheet.NONE && !controlsVisible && playerError.isBlank() }
            .focusable()
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    player = exoPlayer
                    resizeMode = scaleMode.resizeMode
                    keepScreenOn = shouldKeepScreenOn
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    playerViewRef = this
                    (videoSurfaceView as? SurfaceView)?.let { sv ->
                        sv.setZOrderMediaOverlay(false)
                        videoSurfaceRef = sv
                    }
                }
            },
            update = { view ->
                if (playerViewRef !== view) playerViewRef = view
                if (view.player !== exoPlayer) {
                    view.player = exoPlayer
                }
                if (view.resizeMode != scaleMode.resizeMode) {
                    view.resizeMode = scaleMode.resizeMode
                }
                if (view.keepScreenOn != shouldKeepScreenOn) {
                    view.keepScreenOn = shouldKeepScreenOn
                }
                (view.videoSurfaceView as? SurfaceView)?.let { sv ->
                    if (videoSurfaceRef !== sv) {
                        sv.setZOrderMediaOverlay(false)
                        videoSurfaceRef = sv
                    }
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Pure black Compose shutter ABOVE SurfaceView until MediaCodec renders frame #1:
        // prevents Amlogic/MediaTek YUV limited-range Y=16 dark-grey SurfaceView flash before video begins,
        // and leaves composition completely once hasRenderedFirstFrame == true (preserving zero-overlay HWC Sideband!).
        if (!hasRenderedFirstFrame && playerError.isBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            )
        }

        val showLoader = (activeStreamUrl.isBlank() || isBuffering || (!hasRenderedFirstFrame && wantsToPlay)) && playerError.isBlank()
        if (showLoader) {
            val tStat = torrentStatus
            if (tStat != null && request.magnetUri.isNotBlank() && (!hasRenderedFirstFrame || activeStreamUrl.isBlank())) {
                Surface(
                    color = Color(0xE80D131F),
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, Color(0x3DFFFFFF)),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .width(348.dp)
                            .padding(horizontal = 28.dp, vertical = 22.dp)
                    ) {
                        LimioBrandEmblem(size = 44.dp, withTitaniumTile = true)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = request.title,
                            color = Color.White,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(12.dp))
                        LimioAppleProgressPill(width = 160.dp)
                        Spacer(Modifier.height(11.dp))
                        Text(
                            text = tStat.stageText.ifBlank { "Буферизация 4K потока…" },
                            color = Color(0xFFCBD5E1),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        val liveStats = buildList {
                            if (tStat.seeds > 0) add("▲ ${tStat.seeds} сидов")
                            if (tStat.speedKbps >= 1024) {
                                add(String.format(Locale.US, "%.1f МБ/с", tStat.speedKbps / 1024f))
                            } else if (tStat.speedKbps > 0) {
                                add("${tStat.speedKbps} КБ/с")
                            }
                        }.joinToString(" · ")
                        if (liveStats.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = liveStats,
                                color = Color(0xFF4ADE80),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            } else if (!hasRenderedFirstFrame && !controlsVisible) {
                // Sleek Apple-style initial stream connection window before first video frame arrives
                Surface(
                    color = Color(0xE80D131F),
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, Color(0x3DFFFFFF)),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .width(340.dp)
                            .padding(horizontal = 26.dp, vertical = 22.dp)
                    ) {
                        LimioBrandEmblem(size = 44.dp, withTitaniumTile = true)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = request.title,
                            color = Color.White,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (chosenStudio.isNotBlank() && !request.isTrailer) {
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = chosenStudio,
                                color = Color(0xFF7DD3FC),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        LimioAppleProgressPill(width = 156.dp)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = if (request.isTrailer) "Загружаем трейлер 1080p…" else "Подключаем видеопоток…",
                            color = Color(0xFFCBD5E1),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            } else if (isBuffering) {
                // Mid-playback rebuffer: sleek LIMIO Liquid Glass pill showing live load status instead of a generic ring
                val (rebufferTitle, rebufferStats) = buildMidPlaybackBufferLabels(
                    isTorrent = activeMagnetUri.isNotBlank(),
                    torrentStatus = tStat
                )
                Surface(
                    color = Color(0xDC0D131F),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 14.dp)
                    ) {
                        LimioAppleProgressPill(width = 132.dp)
                        Spacer(Modifier.height(9.dp))
                        Text(
                            text = rebufferTitle,
                            color = Color(0xFFE2E8F0),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                        if (rebufferStats.isNotBlank()) {
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = rebufferStats,
                                color = Color(0xFF4ADE80),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        if (sleepTriggeredBanner) {
            Surface(
                color = Color(0xCC0B101B),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 28.dp)
            ) {
                Text(
                    text = "Таймер сна: пауза",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
                )
            }
        }

        if (playerError.isNotBlank()) {
            val errorBackBtnFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                if (controlsVisible) controlsVisible = false
                if (activeSheet != PlayerSheet.NONE) activeSheet = PlayerSheet.NONE
                if (bottomEpisodesExpanded) bottomEpisodesExpanded = false
                withFrameNanos { }
                runCatching { errorBackBtnFocus.requestFocus() }
            }
            LaunchedEffect(playerError) {
                playerLogError = ""
            }
            Surface(
                color = Color(0xEE101726),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, Color(0x55FFFFFF)),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(32.dp)
                    .focusGroup()
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp)
                ) {
                    Text(
                        text = playerError,
                        color = Color.White,
                        fontSize = 15.sp
                    )
                    Spacer(Modifier.height(14.dp))
                    if (activeMagnetUri.isNotBlank()) {
                        SheetOptionRow(
                            primary = "↻ Повторить запуск торрента",
                            secondary = "Переподключиться к раздающим через встроенный движок",
                            selected = true,
                            modifier = Modifier.focusRequester(errorBackBtnFocus),
                            onClick = {
                                playerError = ""
                                preferEmbeddedTorrent = true
                                activeStreamUrl = ""
                                hasPreparedEpisodeStream = false
                                torrentAttemptNonce++
                            }
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    SheetOptionRow(
                        primary = "← Вернуться к карточке и раздачам",
                        secondary = "Выбрать другую озвучку или полную торрент-раздачу",
                        selected = activeMagnetUri.isBlank(),
                        modifier = if (activeMagnetUri.isBlank()) Modifier.focusRequester(errorBackBtnFocus) else Modifier,
                        onClick = closePlayerOnce
                    )
                    Spacer(Modifier.height(8.dp))
                    SheetOptionRow(
                        primary = when {
                            sentPlayerTicket.isNotBlank() -> "✓ Лог #$sentPlayerTicket отправлен!"
                            sendingPlayerLog -> "⏳ Отправляем лог…"
                            playerLogError.isNotBlank() -> "⚠ $playerLogError (нажмите для повтора)"
                            else -> "📨 Отправить лог о сбое"
                        },
                        secondary = when {
                            sentPlayerTicket.isNotBlank() -> "Номер обращения сохранён у разработчика"
                            playerLogError.isNotBlank() -> "Локальный журнал сохранён — проверьте интернет и попробуйте снова"
                            else -> "Отправит технический журнал без фото и описания"
                        },
                        selected = sentPlayerTicket.isNotBlank(),
                        onClick = {
                            if (!sendingPlayerLog && sentPlayerTicket.isBlank()) {
                                sendingPlayerLog = true
                                playerLogError = ""
                                val mediaLabel = "${request.title} S${request.seasonNumber}E${request.episodeNumber} · ${chosenStudio.ifBlank { "default" }}"
                                LimioTelemetry.sendUserLogOnDemand(
                                    sourcePlace = "Ошибка потока в плеере",
                                    lastMedia = mediaLabel
                                ) { ok, code ->
                                    sendingPlayerLog = false
                                    if (ok && code.isNotBlank()) {
                                        sentPlayerTicket = code
                                        playerLogError = ""
                                    } else {
                                        sentPlayerTicket = ""
                                        playerLogError = "Не удалось отправить лог"
                                    }
                                }
                            }
                        }
                    )
                }
            }
        }

        // HUD-LESS QUICK SEEK PILL (Left/Right arrow indicator + 2x/4x/8x/16x hold badge WITHOUT opening bottom panel!)
        AnimatedVisibility(
            visible = quickSeekVisible && !controlsVisible && activeSheet == PlayerSheet.NONE && playerError.isBlank(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(if (quickSeekDirection < 0) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 56.dp)
        ) {
            QuickSeekHudOverlay(
                direction = quickSeekDirection,
                deltaMs = quickSeekDeltaMs,
                targetPosMs = quickSeekTargetPosMs,
                durationMs = durationMs,
                speedMultiplier = quickSeekSpeedMultiplier
            )
        }

        AnimatedVisibility(
            visible = activeSkipPrompt != null && activeSheet == PlayerSheet.NONE && !bottomEpisodesExpanded && playerError.isBlank(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 44.dp, bottom = if (controlsVisible) 176.dp else 36.dp)
        ) {
            val prompt = activeSkipPrompt
            if (prompt != null) {
                SkipOverlayButton(
                    text = prompt.label,
                    modifier = if (!controlsVisible) Modifier.focusRequester(skipPromptFocus) else Modifier,
                    onClick = { triggerActiveSkipPrompt() }
                )
            }
        }

        // MINIMALIST PURE-ICON PLAYER OVERLAY (hidden cleanly while a side sheet or error overlay is open so focus stays 100% inside it)
        AnimatedVisibility(
            visible = controlsVisible && activeSheet == PlayerSheet.NONE && playerError.isBlank(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .focusProperties { canFocus = controlsVisible && activeSheet == PlayerSheet.NONE && playerError.isBlank() }
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xCC000000),
                                Color(0x00000000),
                                Color(0x00000000),
                                Color(0xE0000000)
                            )
                        )
                    )
                    .padding(horizontal = 44.dp, vertical = 28.dp)
            ) {
                // TOP CORNERS: Left = Title & Episode | Right = Remaining time ("ещё 38 мин")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopStart),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = request.title,
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (request.subtitle.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = request.subtitle,
                                color = Color.White.copy(alpha = 0.68f),
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        if (!request.isLiveTv && durationMs > 0L) {
                            val remMs = ((durationMs - currentPosMs).coerceAtLeast(0L) / playbackSpeed).toLong()
                            Text(
                                text = "ещё ${formatRemainingHuman(remMs)}",
                                color = Color.White.copy(alpha = 0.90f),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        val subStatus = buildList {
                            if (chosenStudio.isNotBlank() && !request.isTrailer) add(chosenStudio)
                            if (videoHeight > 0) add("${videoHeight}p")
                            if (tvCaps.hasHardwareMemcChip && motionMode != MotionMode.CINEMA_24P) add(motionMode.shortBadge)
                            if (playbackSpeed != 1.0f) add("${playbackSpeed}x")
                            if (sleepChoice == SleepTimerChoice.END_OF_FILE) add("Сон: в конце")
                            else if (sleepChoice.minutes > 0 && sleepRemainingMin > 0) add("Сон: $sleepRemainingMin мин")
                        }.joinToString(" · ")
                        if (subStatus.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = subStatus,
                                color = Color.White.copy(alpha = 0.55f),
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                // BOTTOM BAR: Minimal Timeline + Single Row of Pure Circular Vector Icons + Kinopoisk-style Bottom Episodes Strip
                val torFilesForStrip = torrentStatus?.files.orEmpty()
                val hasBottomEpisodeStrip = !request.isLiveTv && !request.isTrailer &&
                    (request.seasonEpisodes.isNotEmpty() || request.seasons.isNotEmpty() || (request.magnetUri.isNotBlank() && torFilesForStrip.size > 1))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                ) {
                    if (bottomEpisodesExpanded && hasBottomEpisodeStrip) {
                        KinopoiskPlayerEpisodeStrip(
                            seasons = request.seasons,
                            selectedSeason = pickerSeasonNumber,
                            activeSeason = request.seasonNumber,
                            activeEpisode = request.episodeNumber,
                            episodes = pickerEpisodes,
                            isLoadingSeason = isLoadingPickerSeason,
                            torrentFiles = if (pickerEpisodes.isEmpty() && request.magnetUri.isNotBlank()) torFilesForStrip else emptyList(),
                            activeStreamUrl = activeStreamUrl,
                            onSelectSeason = { newSeason ->
                                lastInteractionTick++
                                if (newSeason != pickerSeasonNumber) {
                                    isLoadingPickerSeason = (newSeason != request.seasonNumber || request.seasonEpisodes.isEmpty())
                                    if (isLoadingPickerSeason) pickerEpisodes = emptyList()
                                    pickerSeasonNumber = newSeason
                                }
                            },
                            onSelectEpisode = { ep ->
                                lastInteractionTick++
                                bottomEpisodesExpanded = false
                                cancelPendingQuickSeek()
                                sleepTriggeredBanner = false
                                if (ep.seasonNumber != request.seasonNumber || ep.episodeNumber != request.episodeNumber) {
                                    if (hasPreparedEpisodeStream && !request.isLiveTv && currentPosMs > 2_000L) {
                                        onSaveProgress(currentPosMs, durationMs, chosenStudio, chosenAudioFormat)
                                    }
                                    onSwitchEpisode(ep, chosenStudio)
                                } else {
                                    controlsVisible = false
                                }
                            },
                            onSelectTorrentFile = { tf ->
                                lastInteractionTick++
                                bottomEpisodesExpanded = false
                                cancelPendingQuickSeek()
                                sleepTriggeredBanner = false
                                userPausedManually = false
                                wantsToPlay = true
                                currentPosMs = 0L
                                val sameStream = tf.streamUrl == activeStreamUrl
                                LimioTorrentStreamer.switchEmbeddedFilePriority(tf.fileIndex)
                                if (sameStream) {
                                    exoPlayer.seekTo(0L)
                                    exoPlayer.playWhenReady = true
                                    exoPlayer.play()
                                } else {
                                    ignoreInitialStartPosition = true
                                    hasRenderedFirstFrame = false
                                    appliedInitialAudioPref = false
                                    manualQualityOverride = false
                                    hasPreparedEpisodeStream = false
                                    activeStreamUrl = tf.streamUrl
                                }
                                controlsVisible = false
                            },
                            onCollapse = {
                                lastInteractionTick++
                                bottomEpisodesExpanded = false
                            }
                        )
                    } else {
                        if (!request.isLiveTv) {
                            MinimalSeekTimeline(
                                currentPosMs = currentPosMs,
                                bufferedPosMs = bufferedPosMs,
                                durationMs = durationMs,
                                onSeekDelta = { deltaMs ->
                                    lastInteractionTick++
                                    val upper = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                                    val target = (exoPlayer.currentPosition + deltaMs).coerceIn(0L, upper)
                                    exoPlayer.seekTo(target)
                                    currentPosMs = target
                                }
                            )
                            Spacer(Modifier.height(10.dp))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // LEFT / TRANSPORT ICONS: [ ⏮ ] [ ⏪ ] [ ▶/⏸ ] [ ⏩ ] [ ⏭ ]
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (request.seasonEpisodes.size > 1) {
                                    CircleIconButton(
                                        icon = Icons.Rounded.SkipPrevious,
                                        enabled = prevReleasedEpisode != null,
                                        onClick = {
                                            prevReleasedEpisode?.let { prev ->
                                                cancelPendingQuickSeek()
                                                sleepTriggeredBanner = false
                                                if (hasPreparedEpisodeStream && !request.isLiveTv && currentPosMs > 2_000L) {
                                                    onSaveProgress(currentPosMs, durationMs, chosenStudio, chosenAudioFormat)
                                                }
                                                onSwitchEpisode(prev, chosenStudio)
                                            }
                                        }
                                    )
                                }

                                if (!request.isLiveTv) {
                                    CircleIconButton(
                                        icon = Icons.Rounded.FastRewind,
                                        onClick = {
                                            lastInteractionTick++
                                            val nextPos = (exoPlayer.currentPosition - 15_000L).coerceAtLeast(0L)
                                            exoPlayer.seekTo(nextPos)
                                            currentPosMs = nextPos
                                        }
                                    )
                                }

                                CircleIconButton(
                                    icon = if (wantsToPlay) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (wantsToPlay) "Пауза" else "Воспроизвести",
                                    size = 54.dp,
                                    iconSize = 28.dp,
                                    prominent = true,
                                    modifier = Modifier.focusRequester(playPauseFocus),
                                    onClick = togglePlayPause
                                )

                                if (!request.isLiveTv) {
                                    CircleIconButton(
                                        icon = Icons.Rounded.FastForward,
                                        onClick = {
                                            lastInteractionTick++
                                            val upper = if (durationMs > 2_000L) durationMs - 2_000L else Long.MAX_VALUE
                                            val nextPos = (exoPlayer.currentPosition + 15_000L).coerceAtMost(upper)
                                            exoPlayer.seekTo(nextPos)
                                            currentPosMs = nextPos
                                        }
                                    )
                                }

                                if (request.seasonEpisodes.size > 1) {
                                    CircleIconButton(
                                        icon = Icons.Rounded.SkipNext,
                                        enabled = nextReleasedEpisode != null,
                                        onClick = { switchToNextEpisodeOnce() }
                                    )
                                }
                            }

                            // RIGHT / FUNCTION ICONS: [ 🎵 Audio ] [ 💬 Subtitles ] [ HD Quality ] [ ⛶ Screen ] [ ⋮ Menu ]
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (request.isTrailer && onOpenMediaDetails != null) {
                                    CircleIconButton(
                                        icon = Icons.Rounded.Movie,
                                        activeDot = true,
                                        onClick = onOpenMediaDetails
                                    )
                                }

                                if (!request.isTrailer) {
                                    CircleIconButton(
                                        icon = Icons.Rounded.MusicNote,
                                        modifier = Modifier.focusRequester(audioBtnFocus),
                                        onClick = {
                                            lastInteractionTick++
                                            sheetOpenedFrom = PlayerSheet.AUDIO
                                            activeSheet = PlayerSheet.AUDIO
                                            LimioLogger.info("PLAYER_UI", "Opened sheet=AUDIO (muxed=${audioChoices.size}, alt=${request.alternativeStreams.size})")
                                        }
                                    )
                                }

                                CircleIconButton(
                                    icon = Icons.Rounded.Subtitles,
                                    activeDot = subtitleChoices.any { it.groupIndex >= 0 && it.isSelected },
                                    modifier = Modifier.focusRequester(subtitlesBtnFocus),
                                    onClick = {
                                        lastInteractionTick++
                                        sheetOpenedFrom = PlayerSheet.SUBTITLES
                                        activeSheet = PlayerSheet.SUBTITLES
                                        LimioLogger.info("PLAYER_UI", "Opened sheet=SUBTITLES (count=${subtitleChoices.size})")
                                    }
                                )

                                CircleIconButton(
                                    icon = Icons.Rounded.HighQuality,
                                    activeDot = manualQualityOverride,
                                    modifier = Modifier.focusRequester(qualityBtnFocus),
                                    onClick = {
                                        lastInteractionTick++
                                        sheetOpenedFrom = PlayerSheet.QUALITY
                                        activeSheet = PlayerSheet.QUALITY
                                        LimioLogger.info("PLAYER_UI", "Opened sheet=QUALITY (count=${videoChoices.size})")
                                    }
                                )

                                if (tvCaps.hasHardwareMemcChip) {
                                    CircleIconButton(
                                        icon = Icons.Rounded.MotionPhotosAuto,
                                        activeDot = motionMode != MotionMode.CINEMA_24P,
                                        modifier = Modifier.focusRequester(memcBtnFocus),
                                        onClick = {
                                            lastInteractionTick++
                                            sheetOpenedFrom = PlayerSheet.MEMC
                                            activeSheet = PlayerSheet.MEMC
                                            LimioLogger.info("PLAYER_UI", "Opened sheet=MEMC (current=${motionMode.id})")
                                        }
                                    )
                                }

                                CircleIconButton(
                                    icon = Icons.Rounded.AspectRatio,
                                    activeDot = scaleMode != ScreenScaleMode.FIT,
                                    modifier = Modifier.focusRequester(aspectBtnFocus),
                                    onClick = {
                                        lastInteractionTick++
                                        sheetOpenedFrom = PlayerSheet.ASPECT
                                        activeSheet = PlayerSheet.ASPECT
                                        LimioLogger.info("PLAYER_UI", "Opened sheet=ASPECT")
                                    }
                                )

                                CircleIconButton(
                                    icon = Icons.Rounded.MoreVert,
                                    activeDot = playbackSpeed != 1.0f || sleepChoice != SleepTimerChoice.OFF,
                                    modifier = Modifier.focusRequester(moreBtnFocus),
                                    onClick = {
                                        lastInteractionTick++
                                        sheetOpenedFrom = PlayerSheet.MORE_MENU
                                        activeSheet = PlayerSheet.MORE_MENU
                                        LimioLogger.info("PLAYER_UI", "Opened sheet=MORE_MENU")
                                    }
                                )
                            }
                        }

                        // Kinopoisk-style direct bottom tab for immediate Season & Episode switching (D-Pad DOWN or OK!)
                        if (hasBottomEpisodeStrip) {
                            Spacer(Modifier.height(10.dp))
                            val epSummary = when {
                                request.seasonEpisodes.isNotEmpty() -> {
                                    val sPart = if (request.seasons.size > 1) "Сезоны и серии" else "Выбор серии"
                                    val sShort = if (request.seasonNumber == 0) "Спецвыпуски" else "С${request.seasonNumber}"
                                    "$sPart · $sShort Е${request.episodeNumber} из ${request.seasonEpisodes.size}"
                                }
                                torFilesForStrip.size > 1 -> "Выбор серии / файла · ${torFilesForStrip.size} файлов"
                                else -> {
                                    val sLabel = if (request.seasonNumber == 0) "Спецвыпуски" else "Сезон ${request.seasonNumber}"
                                    "Сезоны и серии · $sLabel"
                                }
                            }
                            PlayerBottomEpisodesTabBar(
                                label = epSummary,
                                modifier = Modifier.focusRequester(episodesTabFocus),
                                onExpand = {
                                    lastInteractionTick++
                                    pickerSeasonNumber = resolvedPickerSeasonDefault
                                    bottomEpisodesExpanded = true
                                }
                            )
                        }
                    }
                }
            }
        }

        // INLINE LIQUID GLASS SIDE SHEET (zero separate OS Dialog window -> instant focus, zero SurfaceView blink!)
        if (activeSheet != PlayerSheet.NONE) {
            val sheetFocus = remember(activeSheet) { FocusRequester() }
            LaunchedEffect(activeSheet) {
                withFrameNanos { }
                runCatching { sheetFocus.requestFocus() }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x88000000))
                    .pointerInput(activeSheet) {
                        detectTapGestures { activeSheet = PlayerSheet.NONE }
                    },
                contentAlignment = Alignment.CenterEnd
            ) {
                Box(
                    modifier = Modifier
                        .padding(end = 36.dp, top = 28.dp, bottom = 28.dp)
                        .width(428.dp)
                        .heightIn(max = 500.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xF5121824), RoundedCornerShape(20.dp))
                        .border(1.dp, Color(0x2EFFFFFF), RoundedCornerShape(20.dp))
                        .pointerInput(Unit) { detectTapGestures { } }
                ) {
                    Column(
                        modifier = Modifier
                            .focusGroup()
                            .padding(horizontal = 20.dp, vertical = 18.dp)
                    ) {
                        val sheetTitle = when (activeSheet) {
                            PlayerSheet.AUDIO -> "Озвучка и звук"
                            PlayerSheet.SUBTITLES -> "Субтитры"
                            PlayerSheet.QUALITY -> "Качество видео"
                            PlayerSheet.MEMC -> "Уплавнялка ТВ (MEMC)"
                            PlayerSheet.ASPECT -> "Экран"
                            PlayerSheet.MORE_MENU -> "Меню"
                            PlayerSheet.SPEED -> "Скорость воспроизведения"
                            PlayerSheet.SLEEP_TIMER -> "Таймер сна"
                            PlayerSheet.FILES_LIST -> "Список файлов"
                            PlayerSheet.VIDEO_INFO -> "Информация о видео"
                            PlayerSheet.NONE -> ""
                        }

                        Text(
                            text = sheetTitle,
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = Color(0x1FFFFFFF))
                        Spacer(Modifier.height(8.dp))

                        val scrollState = rememberScrollState()
                        when (activeSheet) {
                            PlayerSheet.MORE_MENU -> {
                                val speedVal = if (playbackSpeed == 1.0f) "1.0x" else "${playbackSpeed}x"
                                val sleepVal = when {
                                    sleepChoice == SleepTimerChoice.END_OF_FILE -> "В конце файла"
                                    sleepChoice.minutes > 0 && sleepRemainingMin > 0 -> "Через $sleepRemainingMin мин"
                                    else -> "Выкл"
                                }
                                val memcVal = when (motionMode) {
                                    MotionMode.MEMC_AUTO -> "Вкл (Авто)"
                                    MotionMode.MEMC_STANDARD -> "Макс (HDR10)"
                                    MotionMode.CINEMA_24P -> "Выкл (24 к/с)"
                                }
                                val torrentFiles = torrentStatus?.files.orEmpty()
                                val hasFileList = request.seasonEpisodes.isNotEmpty() || torrentFiles.size > 1
                                val filesSubtitle = when {
                                    request.seasonEpisodes.size > 1 ->
                                        "Серия ${request.episodeNumber} из ${request.seasonEpisodes.count { it.isReleased }}"
                                    torrentFiles.size > 1 ->
                                        "Файлов: ${torrentFiles.size}"
                                    else -> "Текущий файл"
                                }

                                Column(
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.verticalScroll(scrollState)
                                ) {
                                    SheetMenuRow(
                                        title = "Скорость воспроизведения",
                                        value = speedVal,
                                        modifier = Modifier.focusRequester(sheetFocus),
                                        onClick = { activeSheet = PlayerSheet.SPEED }
                                    )
                                    SheetMenuRow(
                                        title = "Таймер сна",
                                        value = sleepVal,
                                        onClick = { activeSheet = PlayerSheet.SLEEP_TIMER }
                                    )
                                    if (tvCaps.showMemcControls) {
                                        SheetMenuRow(
                                            title = "Уплавнялка ТВ (MEMC)",
                                            value = if (tvCaps.hasHardwareMemcChip) memcVal else "Не поддерживается",
                                            onClick = {
                                                if (tvCaps.hasHardwareMemcChip) {
                                                    onCycleMotionMode()
                                                }
                                            }
                                        )
                                    }
                                    SheetMenuRow(
                                        title = "Качество видео",
                                        value = if (videoHeight > 0) "${videoHeight}p" else "Авто",
                                        onClick = { activeSheet = PlayerSheet.QUALITY }
                                    )
                                    if (hasFileList) {
                                        SheetMenuRow(
                                            title = "Список файлов",
                                            value = filesSubtitle,
                                            onClick = { activeSheet = PlayerSheet.FILES_LIST }
                                        )
                                    }
                                    SheetMenuRow(
                                        title = "Начать сначала",
                                        value = "",
                                        onClick = {
                                            cancelPendingQuickSeek()
                                            sleepTriggeredBanner = false
                                            userPausedManually = false
                                            wantsToPlay = true
                                            exoPlayer.seekTo(0L)
                                            exoPlayer.playWhenReady = true
                                            exoPlayer.play()
                                            currentPosMs = 0L
                                            activeSheet = PlayerSheet.NONE
                                            controlsVisible = false
                                        }
                                    )
                                    if (activeStreamUrl.isNotBlank()) {
                                        SheetMenuRow(
                                            title = "Внешний плеер",
                                            value = "",
                                            onClick = {
                                                activeSheet = PlayerSheet.NONE
                                                runCatching {
                                                    userPausedManually = true
                                                    exoPlayer.playWhenReady = false
                                                    exoPlayer.pause()
                                                    wantsToPlay = false
                                                    controlsVisible = true
                                                    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                                                        setDataAndType(Uri.parse(activeStreamUrl), "video/*")
                                                        putExtra("title", request.title)
                                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    }
                                                    context.startActivity(Intent.createChooser(viewIntent, "Открыть видео в плеере"))
                                                }
                                            }
                                        )
                                    }
                                    SheetMenuRow(
                                        title = "Информация о видео и ТВ",
                                        value = "",
                                        onClick = { activeSheet = PlayerSheet.VIDEO_INFO }
                                    )
                                    SheetMenuRow(
                                        title = "Отправить лог о проблеме",
                                        value = when {
                                            sentPlayerTicket.isNotBlank() -> "✓ #$sentPlayerTicket"
                                            sendingPlayerLog -> "Отправка…"
                                            playerLogError.isNotBlank() -> playerLogError
                                            else -> ""
                                        },
                                        onClick = {
                                            if (!sendingPlayerLog && sentPlayerTicket.isBlank()) {
                                                sendingPlayerLog = true
                                                playerLogError = ""
                                                val mediaLabel = "${request.title} S${request.seasonNumber}E${request.episodeNumber} · ${chosenStudio.ifBlank { "default" }}"
                                                LimioTelemetry.sendUserLogOnDemand(
                                                    sourcePlace = "Меню плеера",
                                                    lastMedia = mediaLabel
                                                ) { ok, code ->
                                                    sendingPlayerLog = false
                                                    if (ok && code.isNotBlank()) {
                                                        sentPlayerTicket = code
                                                        playerLogError = ""
                                                    } else {
                                                        sentPlayerTicket = ""
                                                        playerLogError = "Ошибка сети"
                                                    }
                                                }
                                            }
                                        }
                                    )
                                }
                            }

                            PlayerSheet.AUDIO -> {
                                val muxedTracks = audioChoices.filterNot { it.studioTitle.contains("Скрытая") }
                                    .ifEmpty { audioChoices }
                                val extraStreams: List<OnlineStreamOption> = request.alternativeStreams
                                    .distinctBy { "${it.studioName}|${it.streamUrl}|${it.preferredAudioIndex}" }
                                    .filter { alt ->
                                        if (muxedTracks.isEmpty()) {
                                            true
                                        } else {
                                            alt.streamUrl != activeStreamUrl &&
                                                muxedTracks.none {
                                                    !isGenericAudioTrackTitle(it.studioTitle) &&
                                                        !isGenericAudioTrackTitle(alt.studioName) &&
                                                        VoiceNormalizer.studioMatchesPreference(it.studioTitle, alt.studioName)
                                                }
                                        }
                                    }

                                Column(
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.verticalScroll(scrollState)
                                ) {
                                    if (muxedTracks.isEmpty() && extraStreams.isEmpty()) {
                                        SheetOptionRow(
                                            primary = chosenStudio.ifBlank { "Основная русская дорожка" },
                                            secondary = audioCodecSummary.ifBlank { "Единственная дорожка в этом потоке" },
                                            selected = true,
                                            modifier = Modifier.focusRequester(sheetFocus),
                                            onClick = { activeSheet = PlayerSheet.NONE }
                                        )
                                    } else {
                                        val selectedMuxIdx = muxedTracks.indexOfFirst { it.isSelected }
                                        muxedTracks.forEachIndexed { idx, choice ->
                                            val giveFocus = if (selectedMuxIdx >= 0) idx == selectedMuxIdx else idx == 0
                                            SheetOptionRow(
                                                primary = choice.studioTitle,
                                                secondary = choice.formatDetail,
                                                selected = choice.isSelected,
                                                modifier = if (giveFocus) Modifier.focusRequester(sheetFocus) else Modifier,
                                                onClick = {
                                                    selectAudioTrack(exoPlayer, exoPlayer.currentTracks, choice.groupIndex, choice.trackIndex)
                                                    chosenStudio = choice.studioTitle
                                                    chosenAudioFormat = choice.formatDetail
                                                    audioChoices = extractAudioChoices(exoPlayer.currentTracks, activeKnownVoices)
                                                    if (!sleepTriggeredBanner) {
                                                        userPausedManually = false
                                                        wantsToPlay = true
                                                        exoPlayer.playWhenReady = true
                                                        exoPlayer.play()
                                                    }
                                                    onSaveProgress(currentPosMs, durationMs, chosenStudio, chosenAudioFormat)
                                                    LimioLogger.info("PLAYER_UI", "Switched muxed studio -> ${choice.studioTitle}")
                                                    activeSheet = PlayerSheet.NONE
                                                }
                                            )
                                        }

                                        extraStreams.forEachIndexed { idx, alt ->
                                            val isCurAlt = muxedTracks.isEmpty() &&
                                                alt.streamUrl == activeStreamUrl &&
                                                VoiceNormalizer.studioMatchesPreference(alt.studioName, chosenStudio)
                                            val giveFocus = muxedTracks.isEmpty() &&
                                                (isCurAlt || (idx == 0 && extraStreams.none {
                                                    it.streamUrl == activeStreamUrl && VoiceNormalizer.studioMatchesPreference(it.studioName, chosenStudio)
                                                }))
                                            val secText = buildList {
                                                add(alt.qualityLabel)
                                                if (alt.warningLabel.isNotBlank()) add("⚠ ${alt.warningLabel}")
                                                else add(alt.audioFormatLabel)
                                            }.joinToString(" · ")

                                            SheetOptionRow(
                                                primary = alt.studioName,
                                                secondary = secText,
                                                selected = isCurAlt,
                                                modifier = if (giveFocus) Modifier.focusRequester(sheetFocus) else Modifier,
                                                onClick = {
                                                    currentPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                                                    chosenStudio = alt.studioName
                                                    chosenAudioFormat = alt.audioFormatLabel
                                                    preferredAudioIdx = alt.preferredAudioIndex
                                                    activeKnownVoices = alt.allVoicesInStream
                                                    appliedInitialAudioPref = false
                                                    triedFallbackUrl = false
                                                    activeDashUrl = alt.dashUrl
                                                    activeFallbackUrl = alt.fallbackUrl
                                                    if (!sleepTriggeredBanner) {
                                                        userPausedManually = false
                                                        wantsToPlay = true
                                                    }
                                                    activeExternalSubs = alt.subtitles
                                                    activeHeaders = alt.headers
                                                    if (alt.streamUrl == activeStreamUrl && exoPlayer.currentTracks.groups.isNotEmpty()) {
                                                        val parsed = extractAudioChoices(exoPlayer.currentTracks, alt.allVoicesInStream)
                                                        val match = parsed.getOrNull(alt.preferredAudioIndex)
                                                            ?: parsed.firstOrNull { VoiceNormalizer.studioMatchesPreference(it.studioTitle, alt.studioName) }
                                                        if (match != null) {
                                                            selectAudioTrack(exoPlayer, exoPlayer.currentTracks, match.groupIndex, match.trackIndex)
                                                        }
                                                        if (!sleepTriggeredBanner) {
                                                            exoPlayer.playWhenReady = true
                                                            exoPlayer.play()
                                                        }
                                                    } else {
                                                        activeStreamUrl = alt.streamUrl
                                                    }
                                                    onSaveProgress(currentPosMs, durationMs, chosenStudio, chosenAudioFormat)
                                                    LimioLogger.info("PLAYER_UI", "Switched alternative studio -> ${alt.studioName}")
                                                    activeSheet = PlayerSheet.NONE
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            PlayerSheet.SUBTITLES -> {
                                val list = subtitleChoices.ifEmpty {
                                    listOf(SubtitleChoice(-1, -1, "Выкл", true))
                                }
                                val selIdx = list.indexOfFirst { it.isSelected }.coerceAtLeast(0)
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.verticalScroll(scrollState)
                                ) {
                                    list.forEachIndexed { idx, sub ->
                                        SheetOptionRow(
                                            primary = sub.label,
                                            secondary = if (list.size == 1) "В этом релизе нет отдельных субтитров" else "",
                                            selected = sub.isSelected,
                                            modifier = if (idx == selIdx) Modifier.focusRequester(sheetFocus) else Modifier,
                                            onClick = {
                                                selectSubtitleTrack(exoPlayer, exoPlayer.currentTracks, sub.groupIndex, sub.trackIndex)
                                                subtitleChoices = extractSubtitleChoices(exoPlayer.currentTracks)
                                                LimioLogger.info("PLAYER_UI", "Selected subtitle -> ${sub.label}")
                                                activeSheet = PlayerSheet.NONE
                                            }
                                        )
                                    }
                                }
                            }

                            PlayerSheet.QUALITY -> {
                                val list = videoChoices.ifEmpty {
                                    listOf(
                                        VideoTrackChoice(
                                            groupIndex = -1,
                                            trackIndex = -1,
                                            label = if (videoHeight > 0) "Авто (${videoHeight}p)" else "Авто (Максимум)",
                                            detail = if (videoWidth > 0 && videoHeight > 0) "${videoWidth}×${videoHeight} · Прямой поток" else "Адаптивно по сети",
                                            isSelected = true
                                        )
                                    )
                                }
                                val altQualityStreams = if (videoChoices.size <= 2 && request.magnetUri.isBlank() && !request.isLiveTv && !request.isTrailer) {
                                    request.alternativeStreams
                                        .filter { it.streamUrl.isNotBlank() && it.streamUrl != activeStreamUrl }
                                        .distinctBy { "${it.qualityLabel}|${it.providerName}|${it.studioName}" }
                                        .take(6)
                                } else emptyList()
                                val selIdx = list.indexOfFirst { it.isSelected }.coerceAtLeast(0)
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.verticalScroll(scrollState)
                                ) {
                                    list.forEachIndexed { idx, q ->
                                        SheetOptionRow(
                                            primary = q.label,
                                            secondary = q.detail,
                                            selected = q.isSelected,
                                            modifier = if (idx == selIdx) Modifier.focusRequester(sheetFocus) else Modifier,
                                            onClick = {
                                                if (q.groupIndex < 0) {
                                                    manualQualityOverride = false
                                                    val autoBuilder = exoPlayer.trackSelectionParameters.buildUpon()
                                                        .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                                                        .clearVideoSizeConstraints()
                                                    applyNon4kVideoCap(autoBuilder)
                                                    exoPlayer.trackSelectionParameters = autoBuilder.build()
                                                } else {
                                                    manualQualityOverride = true
                                                    selectVideoTrack(exoPlayer, exoPlayer.currentTracks, q.groupIndex, q.trackIndex)
                                                }
                                                videoChoices = extractVideoChoices(exoPlayer.currentTracks, manualQualityOverride)
                                                LimioLogger.info("PLAYER_UI", "Selected video quality -> ${q.label}")
                                                activeSheet = PlayerSheet.NONE
                                            }
                                        )
                                    }

                                    if (altQualityStreams.isNotEmpty()) {
                                        Spacer(Modifier.height(6.dp))
                                        HorizontalDivider(color = Color(0x1FFFFFFF))
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = "Другие источники и качество",
                                            color = Color.White.copy(alpha = 0.58f),
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                        )
                                        altQualityStreams.forEach { alt ->
                                            SheetOptionRow(
                                                primary = "${alt.qualityLabel} · ${alt.studioName}",
                                                secondary = "${alt.providerName} · ${alt.audioFormatLabel}",
                                                selected = false,
                                                onClick = {
                                                    currentPosMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                                                    chosenStudio = alt.studioName
                                                    chosenAudioFormat = alt.audioFormatLabel
                                                    preferredAudioIdx = alt.preferredAudioIndex
                                                    activeKnownVoices = alt.allVoicesInStream
                                                    appliedInitialAudioPref = false
                                                    triedFallbackUrl = false
                                                    manualQualityOverride = false
                                                    activeDashUrl = alt.dashUrl
                                                    activeFallbackUrl = alt.fallbackUrl
                                                    activeExternalSubs = alt.subtitles
                                                    activeHeaders = alt.headers
                                                    if (!sleepTriggeredBanner) {
                                                        userPausedManually = false
                                                        wantsToPlay = true
                                                    }
                                                    activeStreamUrl = alt.streamUrl
                                                    onSaveProgress(currentPosMs, durationMs, chosenStudio, chosenAudioFormat)
                                                    LimioLogger.info("PLAYER_UI", "Switched alternative quality stream -> ${alt.qualityLabel} (${alt.studioName})")
                                                    activeSheet = PlayerSheet.NONE
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            PlayerSheet.MEMC -> {
                                val modes = MotionMode.entries
                                val selIdx = modes.indexOf(motionMode).coerceAtLeast(0)
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.verticalScroll(scrollState)
                                ) {
                                    Text(
                                        text = tvCaps.memcSummary,
                                        color = if (tvCaps.tvSystemMemcLevel == 0) Color(0xFFFBBF24) else Color(0xFF7DD3FC),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(bottom = 4.dp)
                                    )
                                    modes.forEachIndexed { idx, m ->
                                        SheetOptionRow(
                                            primary = m.shortBadge,
                                            secondary = m.playerDescription,
                                            selected = m == motionMode,
                                            modifier = if (idx == selIdx) Modifier.focusRequester(sheetFocus) else Modifier,
                                            onClick = {
                                                currentPosMs = exoPlayer.currentPosition.coerceAtLeast(currentPosMs)
                                                if (onSelectMotionMode != null) {
                                                    onSelectMotionMode(m)
                                                } else if (m != motionMode) {
                                                    onCycleMotionMode()
                                                }
                                                LimioLogger.info("PLAYER_UI", "Selected MEMC mode -> ${m.id}")
                                                activeSheet = PlayerSheet.NONE
                                            }
                                        )
                                    }
                                }
                            }

                            PlayerSheet.ASPECT -> {
                                val modes = ScreenScaleMode.entries
                                val selIdx = modes.indexOf(scaleMode).coerceAtLeast(0)
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.verticalScroll(scrollState)
                                ) {
                                    modes.forEachIndexed { idx, m ->
                                        SheetOptionRow(
                                            primary = m.title,
                                            secondary = m.subtitle,
                                            selected = m == scaleMode,
                                            modifier = if (idx == selIdx) Modifier.focusRequester(sheetFocus) else Modifier,
                                            onClick = {
                                                scaleMode = m
                                                activeSheet = PlayerSheet.NONE
                                            }
                                        )
                                    }
                                }
                            }

                            PlayerSheet.SPEED -> {
                                val selIdx = PLAYBACK_SPEEDS.indexOfFirst { it.first == playbackSpeed }.coerceAtLeast(2)
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.verticalScroll(scrollState)
                                ) {
                                    PLAYBACK_SPEEDS.forEachIndexed { idx, (spd, label) ->
                                        SheetOptionRow(
                                            primary = label,
                                            secondary = "",
                                            selected = playbackSpeed == spd,
                                            modifier = if (idx == selIdx) Modifier.focusRequester(sheetFocus) else Modifier,
                                            onClick = {
                                                playbackSpeed = spd
                                                activeSheet = PlayerSheet.NONE
                                            }
                                        )
                                    }
                                }
                            }

                            PlayerSheet.SLEEP_TIMER -> {
                                val choices = SleepTimerChoice.entries
                                val selIdx = choices.indexOf(sleepChoice).coerceAtLeast(0)
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.verticalScroll(scrollState)
                                ) {
                                    choices.forEachIndexed { idx, c ->
                                        SheetOptionRow(
                                            primary = c.label,
                                            secondary = "",
                                            selected = c == sleepChoice,
                                            modifier = if (idx == selIdx) Modifier.focusRequester(sheetFocus) else Modifier,
                                            onClick = {
                                                sleepChoice = c
                                                sleepTriggeredBanner = false
                                                if (c.minutes > 0) {
                                                    sleepDeadlineEpochMs = System.currentTimeMillis() + c.minutes * 60_000L
                                                    sleepRemainingMin = c.minutes
                                                } else {
                                                    sleepDeadlineEpochMs = 0L
                                                    sleepRemainingMin = 0
                                                }
                                                activeSheet = PlayerSheet.NONE
                                            }
                                        )
                                    }
                                }
                            }

                            PlayerSheet.FILES_LIST -> {
                                val relEps = request.seasonEpisodes.filter { it.isReleased }.ifEmpty { request.seasonEpisodes }
                                val torFiles = torrentStatus?.files.orEmpty()
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.verticalScroll(scrollState)
                                ) {
                                    if (relEps.isNotEmpty()) {
                                        val selEpIdx = relEps.indexOfFirst {
                                            it.episodeNumber == request.episodeNumber && it.seasonNumber == request.seasonNumber
                                        }.coerceAtLeast(0)
                                        relEps.forEachIndexed { idx, ep ->
                                            val isCurrentEp = ep.episodeNumber == request.episodeNumber && ep.seasonNumber == request.seasonNumber
                                            SheetOptionRow(
                                                primary = "${ep.episodeNumber}. ${ep.name}",
                                                secondary = ep.airDate,
                                                selected = isCurrentEp,
                                                modifier = if (idx == selEpIdx) Modifier.focusRequester(sheetFocus) else Modifier,
                                                onClick = {
                                                    activeSheet = PlayerSheet.NONE
                                                    if (!isCurrentEp) {
                                                        cancelPendingQuickSeek()
                                                        sleepTriggeredBanner = false
                                                        if (hasPreparedEpisodeStream && !request.isLiveTv && currentPosMs > 2_000L) {
                                                            onSaveProgress(currentPosMs, durationMs, chosenStudio, chosenAudioFormat)
                                                        }
                                                        onSwitchEpisode(ep, chosenStudio)
                                                    }
                                                }
                                            )
                                        }
                                    } else if (torFiles.isNotEmpty()) {
                                        val selFileIdx = torFiles.indexOfFirst { it.streamUrl == activeStreamUrl }.coerceAtLeast(0)
                                        torFiles.forEachIndexed { idx, tf ->
                                            SheetOptionRow(
                                                primary = tf.displayTitle,
                                                secondary = if (tf.fileName.isNotBlank()) "${tf.fileName} · ${tf.sizeLabel}" else tf.sizeLabel,
                                                selected = tf.streamUrl == activeStreamUrl,
                                                modifier = if (idx == selFileIdx) Modifier.focusRequester(sheetFocus) else Modifier,
                                                onClick = {
                                                    activeSheet = PlayerSheet.NONE
                                                    cancelPendingQuickSeek()
                                                    sleepTriggeredBanner = false
                                                    userPausedManually = false
                                                    wantsToPlay = true
                                                    currentPosMs = 0L
                                                    val sameStream = tf.streamUrl == activeStreamUrl
                                                    LimioTorrentStreamer.switchEmbeddedFilePriority(tf.fileIndex)
                                                    if (sameStream) {
                                                        exoPlayer.seekTo(0L)
                                                        exoPlayer.playWhenReady = true
                                                        exoPlayer.play()
                                                    } else {
                                                        ignoreInitialStartPosition = true
                                                        hasRenderedFirstFrame = false
                                                        appliedInitialAudioPref = false
                                                        manualQualityOverride = false
                                                        hasPreparedEpisodeStream = false
                                                        activeStreamUrl = tf.streamUrl
                                                    }
                                                }
                                            )
                                        }
                                    } else {
                                        SheetOptionRow(
                                            primary = "← Закрыть список",
                                            secondary = "",
                                            selected = false,
                                            modifier = Modifier.focusRequester(sheetFocus),
                                            onClick = { activeSheet = PlayerSheet.NONE }
                                        )
                                    }
                                }
                            }

                            PlayerSheet.VIDEO_INFO -> {
                                val bufferAheadSec = ((bufferedPosMs - currentPosMs).coerceAtLeast(0L) / 1000L)
                                val displayHz = runCatching {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) activity?.display?.mode?.refreshRate
                                    else @Suppress("DEPRECATION") activity?.windowManager?.defaultDisplay?.refreshRate
                                }.getOrNull() ?: 60f

                                val resLine = buildList {
                                    if (videoWidth > 0 && videoHeight > 0) add("${videoWidth}×${videoHeight}")
                                    if (videoCodecName.isNotBlank()) add(videoCodecName)
                                    if (videoFrameRate > 0f) add(String.format(Locale.US, "%.3f к/с", videoFrameRate))
                                    if (videoBitrateMbps > 0.1f) add(String.format(Locale.US, "%.1f Мбит/с", videoBitrateMbps))
                                }.joinToString(" · ").ifBlank { "Определяется…" }

                                val audLine = listOfNotNull(
                                    chosenStudio.takeIf { it.isNotBlank() },
                                    audioCodecSummary.takeIf { it.isNotBlank() }
                                ).joinToString(" · ").ifBlank { "Стерео" }

                                Column(
                                    verticalArrangement = Arrangement.spacedBy(9.dp),
                                    modifier = Modifier.verticalScroll(scrollState)
                                ) {
                                    VideoInfoItem("Видеопоток", resLine)
                                    VideoInfoItem("Звук и буфер", "$audLine · запас $bufferAheadSec сек")
                                    VideoInfoItem(
                                        "Экран и HDR вашего ТВ",
                                        "${tvCaps.resolutionSummary} · ${tvCaps.hdrSummary}"
                                    )
                                    VideoInfoItem(
                                        "Плавность и чип ТВ",
                                        String.format(Locale.US, "%.0f Гц · %s", displayHz, tvCaps.memcSummary)
                                    )
                                    VideoInfoItem(
                                        "Аппаратные декодеры ТВ",
                                        "${tvCaps.codecsSummary} · ${tvCaps.audioSummary}"
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    SheetOptionRow(
                                        primary = "Закрыть",
                                        secondary = "",
                                        selected = false,
                                        modifier = Modifier.focusRequester(sheetFocus),
                                        onClick = { activeSheet = PlayerSheet.NONE }
                                    )
                                }
                            }

                            PlayerSheet.NONE -> Unit
                        }
                    }
                }
            }
        }
    }
}

/**
 * Kinopoisk-style bottom tab pill right beneath the player controls row.
 * Pressing OK (or D-Pad DOWN while focused on it) immediately opens the bottom episode & season strip!
 */
@Composable
private fun PlayerBottomEpisodesTabBar(
    label: String,
    modifier: Modifier = Modifier,
    onExpand: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val scaleState = rememberFluidFocusScale(focused, focusedScale = 1.03f)
    val shape = RoundedCornerShape(14.dp)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start
    ) {
        Box(
            modifier = modifier
                .graphicsLayer {
                    val s = scaleState.value
                    scaleX = s
                    scaleY = s
                }
                .clip(shape)
                .background(if (focused) Color.White else Color(0x28FFFFFF), shape)
                .border(
                    width = if (focused) 2.dp else 1.dp,
                    color = if (focused) Color.White else Color(0x3DFFFFFF),
                    shape = shape
                )
                .onFocusChanged { focused = it.isFocused }
                .onKeyEvent { ev ->
                    if (ev.nativeKeyEvent.action == AndroidKeyEvent.ACTION_DOWN &&
                        ev.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_DOWN &&
                        ev.nativeKeyEvent.repeatCount == 0
                    ) {
                        onExpand()
                        true
                    } else {
                        false
                    }
                }
                .tvClickable(onExpand)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ViewList,
                    contentDescription = null,
                    tint = if (focused) Color(0xFF0B0F17) else Color(0xFF7DD3FC),
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = label,
                    color = if (focused) Color(0xFF0B0F17) else Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = if (focused) Color(0xFF0B0F17) else Color.White.copy(alpha = 0.78f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * Kinopoisk-style bottom Season & Episode drawer inside the player:
 * Keeps the video visible above while presenting season tabs and a horizontal 16:9 episode strip at the bottom.
 */
@Composable
private fun KinopoiskPlayerEpisodeStrip(
    seasons: List<SeasonSummary>,
    selectedSeason: Int,
    activeSeason: Int,
    activeEpisode: Int,
    episodes: List<EpisodeItem>,
    isLoadingSeason: Boolean,
    torrentFiles: List<TorrentVideoFile>,
    activeStreamUrl: String,
    onSelectSeason: (Int) -> Unit,
    onSelectEpisode: (EpisodeItem) -> Unit,
    onSelectTorrentFile: (TorrentVideoFile) -> Unit,
    onCollapse: () -> Unit
) {
    val epRowState = rememberLazyListState()
    val activeCardFocus = remember { FocusRequester() }
    val collapseBtnFocus = remember { FocusRequester() }

    val targetEpIdx = remember(episodes, selectedSeason, activeSeason, activeEpisode) {
        if (selectedSeason == activeSeason) {
            episodes.indexOfFirst { it.episodeNumber == activeEpisode }.coerceAtLeast(0)
        } else 0
    }
    val targetFileIdx = remember(torrentFiles, activeStreamUrl) {
        torrentFiles.indexOfFirst { it.streamUrl == activeStreamUrl }.coerceAtLeast(0)
    }

    LaunchedEffect(selectedSeason, episodes.size, torrentFiles.size, isLoadingSeason) {
        if (isLoadingSeason) return@LaunchedEffect
        val scrollTarget = if (episodes.isNotEmpty()) targetEpIdx else targetFileIdx
        try {
            epRowState.scrollToItem((scrollTarget - 1).coerceAtLeast(0))
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
        withFrameNanos { }
        val focusedOk = if (episodes.isNotEmpty() || torrentFiles.isNotEmpty()) {
            runCatching { activeCardFocus.requestFocus() }.isSuccess
        } else false
        if (!focusedOk) {
            runCatching { collapseBtnFocus.requestFocus() }
        }
    }

    val panelShape = RoundedCornerShape(20.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(panelShape)
            .background(Color(0xEB0B101B), panelShape)
            .border(1.dp, Color(0x33FFFFFF), panelShape)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (seasons.size > 1) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(end = 12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(seasons, key = { "pl_s_${it.seasonNumber}" }) { s ->
                        PlayerSeasonPill(
                            text = if (s.seasonNumber == 0) "Спецвыпуски" else "Сезон ${s.seasonNumber}",
                            selected = s.seasonNumber == selectedSeason,
                            onClick = { onSelectSeason(s.seasonNumber) }
                        )
                    }
                }
            } else {
                val heading = if (episodes.isNotEmpty()) {
                    val sLabel = if (selectedSeason == 0) "Спецвыпуски" else "Сезон $selectedSeason"
                    "$sLabel · Выбор серии (${episodes.size})"
                } else {
                    "Файлы раздачи (${torrentFiles.size})"
                }
                Text(
                    text = heading,
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
            }

            PlayerSeasonPill(
                text = "К плееру",
                selected = false,
                trailingIcon = Icons.Rounded.KeyboardArrowUp,
                modifier = Modifier.focusRequester(collapseBtnFocus),
                onClick = onCollapse
            )
        }

        Spacer(Modifier.height(10.dp))

        when {
            isLoadingSeason -> {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(144.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            color = Color(0xFF7DD3FC),
                            strokeWidth = 2.4.dp,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = if (selectedSeason == 0) "Загружаем спецвыпуски…" else "Загружаем серии сезона $selectedSeason…",
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 13.sp
                        )
                    }
                }
            }
            episodes.isNotEmpty() -> {
                LazyRow(
                    state = epRowState,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    itemsIndexed(
                        items = episodes,
                        key = { _, ep -> "pl_ep_${ep.seasonNumber}_${ep.episodeNumber}" }
                    ) { idx, ep ->
                        val isCurrent = ep.seasonNumber == activeSeason && ep.episodeNumber == activeEpisode
                        PlayerBottomEpisodeCard(
                            badgeText = if (ep.isReleased) "${ep.episodeNumber} серия" else "АНОНС · ${ep.episodeNumber} сер.",
                            title = ep.name,
                            subtitle = listOfNotNull(
                                ep.runtimeMinutes.takeIf { it > 0 }?.let { "$it мин" },
                                ep.airDate.takeIf { it.isNotBlank() }
                            ).joinToString(" · "),
                            stillUrl = ep.stillUrl,
                            isCurrent = isCurrent,
                            modifier = if (idx == targetEpIdx) Modifier.focusRequester(activeCardFocus) else Modifier,
                            onClick = { onSelectEpisode(ep) }
                        )
                    }
                }
            }
            torrentFiles.isNotEmpty() -> {
                LazyRow(
                    state = epRowState,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    itemsIndexed(
                        items = torrentFiles,
                        key = { _, tf -> "pl_tf_${tf.fileIndex}" }
                    ) { idx, tf ->
                        val isCurrent = tf.streamUrl == activeStreamUrl
                        PlayerBottomEpisodeCard(
                            badgeText = "Файл ${idx + 1}",
                            title = tf.displayTitle,
                            subtitle = tf.sizeLabel,
                            stillUrl = "",
                            isCurrent = isCurrent,
                            modifier = if (idx == targetFileIdx) Modifier.focusRequester(activeCardFocus) else Modifier,
                            onClick = { onSelectTorrentFile(tf) }
                        )
                    }
                }
            }
            else -> {
                Text(
                    text = if (selectedSeason == 0) "Список спецвыпусков пока недоступен." else "Список серий для сезона $selectedSeason пока недоступен.",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 22.dp)
                )
            }
        }
    }
}

@Composable
private fun PlayerSeasonPill(
    text: String,
    selected: Boolean,
    trailingIcon: ImageVector? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val bg = when {
        focused -> Color.White
        selected -> Color(0x3838BDF8)
        else -> Color(0x1FFFFFFF)
    }
    val fg = when {
        focused -> Color(0xFF0B0F17)
        selected -> Color(0xFF7DD3FC)
        else -> Color.White
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg, shape)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = when {
                    focused -> Color.White
                    selected -> Color(0x8838BDF8)
                    else -> Color(0x2BFFFFFF)
                },
                shape = shape
            )
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = text,
                color = fg,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            if (trailingIcon != null) {
                Icon(
                    imageVector = trailingIcon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun PlayerBottomEpisodeCard(
    badgeText: String,
    title: String,
    subtitle: String,
    stillUrl: String,
    isCurrent: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val scaleState = rememberFluidFocusScale(focused, focusedScale = 1.04f)
    val shape = RoundedCornerShape(14.dp)

    Surface(
        color = if (focused) Color.White else Color(0xFF151E2E),
        shape = shape,
        border = BorderStroke(
            width = if (focused) 2.2.dp else if (isCurrent) 1.5.dp else 1.dp,
            color = when {
                focused -> Color.White
                isCurrent -> Color(0xFF38BDF8)
                else -> Color(0x2BFFFFFF)
            }
        ),
        modifier = modifier
            .width(204.dp)
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .background(Color(0xFF1B2538))
            ) {
                if (stillUrl.isNotBlank()) {
                    LimioRemoteImage(
                        url = stillUrl,
                        contentDescription = title,
                        contentScale = ContentScale.Crop,
                        maxPixelDim = 500,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color(0x22000000), Color(0x99090D16))
                            )
                        )
                )
                Surface(
                    color = Color(0xCC090D16),
                    shape = RoundedCornerShape(7.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                ) {
                    Text(
                        text = badgeText,
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                if (isCurrent) {
                    Surface(
                        color = Color(0xE60284C7),
                        shape = RoundedCornerShape(7.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                    ) {
                        Text(
                            text = "СЕЙЧАС",
                            color = Color.White,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text(
                    text = title,
                    color = if (focused) Color(0xFF0B0F17) else Color.White,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        color = if (focused) Color(0xFF475569) else Color.White.copy(alpha = 0.6f),
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Pure circular vector icon button using single-FocusTarget tvClickable (100% responsive to TV D-Pad OK!).
 */
@Composable
private fun CircleIconButton(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    size: Dp = 44.dp,
    iconSize: Dp = 22.dp,
    prominent: Boolean = false,
    enabled: Boolean = true,
    activeDot: Boolean = false,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }

    val bg = when {
        !enabled -> Color(0x14FFFFFF)
        focused -> Color.White
        prominent -> Color(0x33FFFFFF)
        else -> Color(0x1FFFFFFF)
    }
    val tint = when {
        !enabled -> Color.White.copy(alpha = 0.28f)
        focused -> Color(0xFF0B0F17)
        else -> Color.White
    }

    val scaleState = rememberFluidFocusScale(focused, focusedScale = 1.08f)
    Box(contentAlignment = Alignment.Center) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .size(size)
                .graphicsLayer {
                    val s = scaleState.value
                    scaleX = s
                    scaleY = s
                    shape = CircleShape
                    clip = true
                }
                .background(bg, CircleShape)
                .border(
                    width = if (focused) 2.dp else 1.dp,
                    color = if (focused) Color.White else Color(0x28FFFFFF),
                    shape = CircleShape
                )
                .onFocusChanged { focused = it.isFocused }
                .then(if (enabled) Modifier.tvClickable(onClick) else Modifier)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(iconSize)
            )
        }

        if (activeDot && !focused) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(2.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF38BDF8))
            )
        }
    }
}

@Composable
private fun MinimalSeekTimeline(
    currentPosMs: Long,
    bufferedPosMs: Long,
    durationMs: Long,
    onSeekDelta: (Long) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val playedFrac = if (durationMs > 0L) (currentPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val bufferedFrac = if (durationMs > 0L) (bufferedPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { ev ->
                if (ev.nativeKeyEvent.action != AndroidKeyEvent.ACTION_DOWN) return@onKeyEvent false
                val rep = ev.nativeKeyEvent.repeatCount
                val step = when {
                    rep >= 18 -> 120_000L
                    rep >= 8 -> 60_000L
                    rep >= 2 -> 30_000L
                    else -> 15_000L
                }
                when (ev.nativeKeyEvent.keyCode) {
                    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
                        onSeekDelta(-step)
                        true
                    }
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                        onSeekDelta(step)
                        true
                    }
                    else -> false
                }
            }
            .focusable()
            .padding(vertical = 4.dp)
    ) {
        Text(
            text = formatTimeMs(currentPosMs),
            color = if (focused) Color.White else Color.White.copy(alpha = 0.78f),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
        )

        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(14.dp)
        ) {
            val trackH = if (focused) 5.5.dp.toPx() else 3.5.dp.toPx()
            val yTop = (size.height - trackH) / 2f
            val corner = CornerRadius(trackH / 2f, trackH / 2f)

            drawRoundRect(
                color = Color(0x33FFFFFF),
                topLeft = Offset(0f, yTop),
                size = Size(size.width, trackH),
                cornerRadius = corner
            )
            if (bufferedFrac > 0f) {
                drawRoundRect(
                    color = Color(0x4DFFFFFF),
                    topLeft = Offset(0f, yTop),
                    size = Size(size.width * bufferedFrac, trackH),
                    cornerRadius = corner
                )
            }
            drawRoundRect(
                color = if (focused) Color.White else Color(0xFF38BDF8),
                topLeft = Offset(0f, yTop),
                size = Size((size.width * playedFrac).coerceAtLeast(trackH), trackH),
                cornerRadius = corner
            )
            val thumbR = if (focused) 6.5.dp.toPx() else 4.5.dp.toPx()
            val cx = (size.width * playedFrac).coerceIn(thumbR, (size.width - thumbR).coerceAtLeast(thumbR))
            drawCircle(
                color = Color.White,
                radius = thumbR,
                center = Offset(cx, size.height / 2f)
            )
        }

        Text(
            text = if (durationMs > 0L) formatTimeMs(durationMs) else "--:--",
            color = if (focused) Color.White else Color.White.copy(alpha = 0.78f),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
        )
    }
}

@Composable
private fun QuickSeekHudOverlay(
    direction: Int,
    deltaMs: Long,
    targetPosMs: Long,
    durationMs: Long,
    speedMultiplier: Int
) {
    val isForward = direction >= 0
    val arrowIcon = if (isForward) Icons.Rounded.FastForward else Icons.Rounded.FastRewind
    val arrowTint = if (speedMultiplier > 1) Color(0xFF7DD3FC) else Color.White
    val deltaLabel = formatQuickSeekDelta(deltaMs, isForward)
    val timeLabel = if (durationMs > 0L) {
        "${formatTimeMs(targetPosMs)} / ${formatTimeMs(durationMs)}"
    } else {
        formatTimeMs(targetPosMs)
    }
    val progressFrac = if (durationMs > 0L) {
        (targetPosMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0xD90B101B), RoundedCornerShape(22.dp))
            .border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(22.dp))
            .padding(horizontal = 20.dp, vertical = 13.dp)
    ) {
        Column(
            horizontalAlignment = if (isForward) Alignment.End else Alignment.Start
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!isForward) {
                    QuickSeekArrowsBadge(
                        icon = arrowIcon,
                        tint = arrowTint,
                        speedMultiplier = speedMultiplier,
                        isForward = false
                    )
                }

                Column(
                    horizontalAlignment = if (isForward) Alignment.End else Alignment.Start
                ) {
                    Text(
                        text = deltaLabel,
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
                    )
                    Text(
                        text = timeLabel,
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
                    )
                }

                if (isForward) {
                    QuickSeekArrowsBadge(
                        icon = arrowIcon,
                        tint = arrowTint,
                        speedMultiplier = speedMultiplier,
                        isForward = true
                    )
                }
            }

            if (durationMs > 0L) {
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .width(156.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0x33FFFFFF))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progressFrac)
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(0xFF38BDF8))
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickSeekArrowsBadge(
    icon: ImageVector,
    tint: Color,
    speedMultiplier: Int,
    isForward: Boolean
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (isForward && speedMultiplier > 1) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0x2E38BDF8), RoundedCornerShape(8.dp))
                    .border(1.dp, Color(0x667DD3FC), RoundedCornerShape(8.dp))
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "${speedMultiplier}x",
                    color = Color(0xFFBAE6FD),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(26.dp)
            )
            if (speedMultiplier >= 4) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint.copy(alpha = 0.78f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        if (!isForward && speedMultiplier > 1) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0x2E38BDF8), RoundedCornerShape(8.dp))
                    .border(1.dp, Color(0x667DD3FC), RoundedCornerShape(8.dp))
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "${speedMultiplier}x",
                    color = Color(0xFFBAE6FD),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

private fun formatQuickSeekDelta(deltaMs: Long, defaultForward: Boolean): String {
    val sign = when {
        deltaMs > 0L -> "+"
        deltaMs < 0L -> "−"
        defaultForward -> "+"
        else -> "−"
    }
    val absSec = (abs(deltaMs) / 1000L).coerceAtLeast(1L)
    return if (absSec < 60L) {
        "$sign$absSec сек"
    } else {
        val m = absSec / 60L
        val s = absSec % 60L
        if (s == 0L) "$sign$m мин" else String.format(Locale.US, "%s%d:%02d", sign, m, s)
    }
}

@Composable
private fun SkipOverlayButton(
    text: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (focused) Color.White else Color(0xD9141C2B), shape)
            .border(1.dp, if (focused) Color.White else Color(0x4DFFFFFF), shape)
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick)
    ) {
        Text(
            text = text,
            color = if (focused) Color(0xFF0B0F17) else Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
        )
    }
}

@Composable
private fun SheetMenuRow(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (focused) Color.White else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                color = if (focused) Color(0xFF0B0F17) else Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
            if (value.isNotBlank()) {
                Text(
                    text = value,
                    color = if (focused) Color(0xFF334155) else Color(0xFF7DD3FC),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun SheetOptionRow(
    primary: String,
    secondary: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val rowBg = when {
        focused -> Color.White
        selected -> Color(0x2638BDF8)
        else -> Color.Transparent
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(rowBg, shape)
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = primary,
                    color = if (focused) Color(0xFF0B0F17) else Color.White,
                    fontSize = 14.sp,
                    fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (secondary.isNotBlank()) {
                    Text(
                        text = secondary,
                        color = if (focused) Color(0xFF475569) else Color.White.copy(alpha = 0.55f),
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (selected) {
                Text(
                    text = "✓",
                    color = if (focused) Color(0xFF0284C7) else Color(0xFF7DD3FC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun VideoInfoItem(label: String, value: String) {
    Column {
        Text(text = label, color = Color.White.copy(alpha = 0.50f), fontSize = 11.5.sp)
        Text(text = value, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
    }
}

private fun prettyVideoCodec(mime: String): String {
    val m = mime.lowercase(Locale.ROOT)
    return when {
        m.contains("av01") -> "AV1"
        m.contains("hevc") || m.contains("hvc") -> "HEVC (H.265)"
        m.contains("vp9") || m.contains("vp09") -> "VP9"
        m.contains("avc") -> "H.264 (AVC)"
        m.contains("dolby-vision") -> "Dolby Vision"
        else -> mime.substringAfter('/').uppercase(Locale.ROOT)
    }
}

@OptIn(UnstableApi::class)
private fun formatAudioTechSummary(fmt: Format?): String {
    if (fmt == null) return ""
    val mime = fmt.sampleMimeType.orEmpty().lowercase(Locale.ROOT)
    val codec = when {
        mime.contains("eac3-joc") -> "Dolby Atmos"
        mime.contains("eac3") -> "E-AC3"
        mime.contains("ac3") -> "AC3"
        mime.contains("dts") -> "DTS"
        mime.contains("flac") -> "FLAC"
        mime.contains("opus") -> "Opus"
        mime.contains("mp4a") || mime.contains("aac") -> "AAC"
        else -> ""
    }
    val ch = when (fmt.channelCount) {
        8 -> "7.1"
        6 -> "5.1"
        2 -> "Стерео"
        1 -> "Моно"
        else -> if (fmt.channelCount > 0) "${fmt.channelCount} кан." else ""
    }
    return listOf(codec, ch).filter { it.isNotBlank() }.joinToString(" · ")
}

private fun formatRemainingHuman(ms: Long): String {
    val totalMin = ((ms + 30_000L) / 60_000L).coerceAtLeast(1L)
    val h = totalMin / 60L
    val m = totalMin % 60L
    return if (h > 0L) "${h} ч ${m} мин" else "${m} мин"
}

@OptIn(UnstableApi::class)
private fun extractAudioChoices(tracks: Tracks, knownVoices: List<String>): List<AudioTrackChoice> {
    val out = mutableListOf<AudioTrackChoice>()
    var sequentialAudioIdx = 0
    for ((gIdx, group) in tracks.groups.withIndex()) {
        if (group.type != C.TRACK_TYPE_AUDIO) continue
        for (tIdx in 0 until group.length) {
            val fmt = group.getTrackFormat(tIdx)
            // Extract exact voice index from DASH lang ("ru0", "ru1") or representation id ("0", "1") if present!
            val langIdx = fmt.language?.let { Regex("(\\d+)$").find(it)?.groupValues?.get(1)?.toIntOrNull() }
            val repIdx = fmt.id?.toIntOrNull()
            val voiceIdx = when {
                langIdx != null && langIdx in knownVoices.indices -> langIdx
                repIdx != null && repIdx in knownVoices.indices -> repIdx
                else -> sequentialAudioIdx
            }
            val mappedVoice = knownVoices.getOrNull(voiceIdx)
            val fmtLabel = fmt.label
            val fmtLang = fmt.language
            val rawLabel = when {
                !mappedVoice.isNullOrBlank() -> mappedVoice
                !fmtLabel.isNullOrBlank() -> VoiceNormalizer.normalizeStudioName(fmtLabel)
                !fmtLang.isNullOrBlank() -> languageDisplayName(fmtLang)
                else -> "Дорожка ${sequentialAudioIdx + 1}"
            }
            val warn = VoiceNormalizer.detectContentWarning(rawLabel)
            val soundDesc = if (warn.isNotEmpty()) {
                "${formatAudioTechSummary(fmt).ifBlank { "Стерео" }} · ⚠ $warn"
            } else {
                formatAudioTechSummary(fmt).ifBlank { "Стерео" }
            }
            out.add(
                AudioTrackChoice(
                    groupIndex = gIdx,
                    trackIndex = tIdx,
                    studioTitle = rawLabel,
                    formatDetail = soundDesc,
                    isSelected = group.isTrackSelected(tIdx)
                )
            )
            sequentialAudioIdx++
        }
    }
    return out
}

private fun languageDisplayName(code: String): String {
    return when (code.lowercase(Locale.ROOT).take(2)) {
        "ru" -> "Русская дорожка"
        "en" -> "Оригинал (English)"
        "uk" -> "Украинская дорожка"
        "ja" -> "Японский оригинал"
        else -> code.uppercase(Locale.ROOT)
    }
}

@OptIn(UnstableApi::class)
private fun extractVideoChoices(tracks: Tracks, manualOverrideActive: Boolean): List<VideoTrackChoice> {
    data class RawRep(val gIdx: Int, val tIdx: Int, val nominalP: Int, val width: Int, val height: Int, val bitrate: Int, val selected: Boolean)
    val reps = mutableListOf<RawRep>()
    for ((gIdx, group) in tracks.groups.withIndex()) {
        if (group.type != C.TRACK_TYPE_VIDEO) continue
        for (tIdx in 0 until group.length) {
            val fmt = group.getTrackFormat(tIdx)
            val nominalP = when {
                fmt.width >= 3200 || fmt.height >= 2000 -> 2160
                fmt.width >= 1800 || fmt.height >= 1000 -> 1080
                fmt.width >= 1200 || fmt.height >= 700 -> 720
                fmt.width >= 800 || fmt.height >= 450 -> 480
                fmt.height > 0 -> fmt.height
                else -> 0
            }
            if (nominalP > 0) {
                reps.add(RawRep(gIdx, tIdx, nominalP, fmt.width, fmt.height, fmt.bitrate, group.isTrackSelected(tIdx)))
            }
        }
    }
    if (reps.isEmpty()) return emptyList()

    val sorted = reps.sortedWith(compareByDescending<RawRep> { it.nominalP }.thenByDescending { it.bitrate })
        .distinctBy { it.nominalP }

    val list = mutableListOf(
        VideoTrackChoice(
            groupIndex = -1,
            trackIndex = -1,
            label = "Авто (Максимум)",
            detail = "Адаптивно по сети",
            isSelected = !manualOverrideActive
        )
    )
    for (r in sorted) {
        val label = when {
            r.nominalP >= 2160 -> "4K (${r.nominalP}p)"
            r.nominalP >= 1080 -> "1080p Full HD"
            r.nominalP >= 720 -> "720p HD"
            else -> "${r.nominalP}p"
        }
        val mbps = if (r.bitrate > 0) String.format(Locale.US, "%.1f Мбит/с", r.bitrate / 1_000_000f) else "${r.width}×${r.height}"
        list.add(
            VideoTrackChoice(
                groupIndex = r.gIdx,
                trackIndex = r.tIdx,
                label = label,
                detail = mbps,
                isSelected = manualOverrideActive && r.selected
            )
        )
    }
    return list
}

@OptIn(UnstableApi::class)
private fun extractSubtitleChoices(tracks: Tracks): List<SubtitleChoice> {
    val anySubSelected = tracks.groups.any { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
    val out = mutableListOf(
        SubtitleChoice(groupIndex = -1, trackIndex = -1, label = "Выкл", isSelected = !anySubSelected)
    )
    for ((gIdx, group) in tracks.groups.withIndex()) {
        if (group.type != C.TRACK_TYPE_TEXT) continue
        for (tIdx in 0 until group.length) {
            val fmt = group.getTrackFormat(tIdx)
            val title = fmt.label?.takeIf { it.isNotBlank() }
                ?: fmt.language?.let { languageDisplayName(it) }
                ?: "Дорожка ${out.size}"
            out.add(SubtitleChoice(gIdx, tIdx, title, group.isTrackSelected(tIdx)))
        }
    }
    return out
}

@OptIn(UnstableApi::class)
internal fun detectExternalSubtitleMimeType(url: String): String {
    val cleanPath = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
    return when {
        cleanPath.endsWith(".srt") -> MimeTypes.APPLICATION_SUBRIP
        cleanPath.endsWith(".ass") || cleanPath.endsWith(".ssa") -> MimeTypes.TEXT_SSA
        cleanPath.endsWith(".ttml") || cleanPath.endsWith(".dfxp") || cleanPath.endsWith(".xml") -> MimeTypes.APPLICATION_TTML
        else -> MimeTypes.TEXT_VTT
    }
}

private fun selectAudioTrack(player: ExoPlayer, tracks: Tracks, groupIdx: Int, trackIdx: Int) {
    if (groupIdx !in tracks.groups.indices) return
    val mediaGroup = tracks.groups[groupIdx].mediaTrackGroup
    player.trackSelectionParameters = player.trackSelectionParameters
        .buildUpon()
        .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
        .addOverride(TrackSelectionOverride(mediaGroup, listOf(trackIdx)))
        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
        .build()
}

@OptIn(UnstableApi::class)
private fun selectVideoTrack(player: ExoPlayer, tracks: Tracks, groupIdx: Int, trackIdx: Int) {
    if (groupIdx !in tracks.groups.indices) return
    val mediaGroup = tracks.groups[groupIdx].mediaTrackGroup
    player.trackSelectionParameters = player.trackSelectionParameters
        .buildUpon()
        .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        .addOverride(TrackSelectionOverride(mediaGroup, listOf(trackIdx)))
        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
        .build()
}

@OptIn(UnstableApi::class)
private fun selectSubtitleTrack(player: ExoPlayer, tracks: Tracks, groupIdx: Int, trackIdx: Int) {
    if (groupIdx < 0) {
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        return
    }
    if (groupIdx !in tracks.groups.indices) return
    val mediaGroup = tracks.groups[groupIdx].mediaTrackGroup
    player.trackSelectionParameters = player.trackSelectionParameters
        .buildUpon()
        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        .addOverride(TrackSelectionOverride(mediaGroup, listOf(trackIdx)))
        .build()
}

@OptIn(UnstableApi::class)
private fun applySurfaceFrameRateForMemc(
    surfaceView: SurfaceView?,
    mode: MotionMode,
    videoFps: Float
) {
    if (surfaceView == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    val surface = surfaceView.holder.surface ?: return
    if (!surface.isValid) return
    val effectiveFps = if (videoFps in 20f..125f) videoFps else 23.976f

    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val changeStrategy = if (mode == MotionMode.CINEMA_24P) {
                Surface.CHANGE_FRAME_RATE_ALWAYS
            } else {
                // Keep panel at 60/120Hz while reporting exact FIXED_SOURCE film cadence (23.976 fps)
                // to SurfaceFlinger so MediaTek/Haier hardware MJC (MEMC) activates 24->60 interpolation!
                Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
            }
            surface.setFrameRate(
                effectiveFps,
                Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                changeStrategy
            )
        } else {
            surface.setFrameRate(
                effectiveFps,
                Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE
            )
        }
    }
}

@OptIn(UnstableApi::class)
private fun applyTvMotionPipeline(
    activity: Activity?,
    player: ExoPlayer,
    surfaceView: SurfaceView?,
    mode: MotionMode,
    videoFps: Float
) {
    runCatching {
        // Always enable SEAMLESS frame-rate signaling so ExoPlayer's FixedFrameRateEstimator
        // runs and reports exact source cadence to SurfaceFlinger without black-screen drops!
        player.videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
        applySurfaceFrameRateForMemc(surfaceView, mode, videoFps)

        if (activity == null) return

        // Explicitly disable ALLM / Minimal Post Processing so TV hardware PQ + MJC (MEMC) stays ON!
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val winParams = activity.window.attributes
            if (winParams.preferMinimalPostProcessing) {
                winParams.preferMinimalPostProcessing = false
                activity.window.attributes = winParams
            }
        }

        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay
        } ?: return

        val currentMode = display.mode
        val sameResModes = display.supportedModes.filter {
            it.physicalWidth == currentMode.physicalWidth && it.physicalHeight == currentMode.physicalHeight
        }
        if (sameResModes.isEmpty()) return

        if (mode == MotionMode.CINEMA_24P && videoFps > 20f) {
            val targetMode = sameResModes.minByOrNull { m ->
                val ratio = m.refreshRate / videoFps
                val nearestMultiple = kotlin.math.round(ratio).coerceAtLeast(1f)
                abs(m.refreshRate - videoFps * nearestMultiple)
            }
            if (targetMode != null && targetMode.modeId != currentMode.modeId) {
                val params = activity.window.attributes
                params.preferredDisplayModeId = targetMode.modeId
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    params.preferMinimalPostProcessing = false
                }
                activity.window.attributes = params
                LimioLogger.info(
                    "MEMC",
                    "Switched TV display mode to ${targetMode.physicalWidth}x${targetMode.physicalHeight}@${targetMode.refreshRate}Hz | cadence=${videoFps}fps | ${mode.id}"
                )
            }
        } else if (activity.window.attributes.preferredDisplayModeId != 0) {
            val params = activity.window.attributes
            params.preferredDisplayModeId = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                params.preferMinimalPostProcessing = false
            }
            activity.window.attributes = params
            LimioLogger.info("MEMC", "Restored TV system default display mode | cadence=${videoFps}fps | ${mode.id}")
        } else {
            LimioLogger.info(
                "MEMC",
                "Active TV display mode ${currentMode.physicalWidth}x${currentMode.physicalHeight}@${currentMode.refreshRate}Hz | cadence=${videoFps}fps | ${mode.id}"
            )
        }
    }.onFailure { err ->
        LimioLogger.warn("MEMC", "Motion pipeline adjustment warning: ${err.message}")
    }
}

private fun formatTimeMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

internal fun mergeDefaultHttpHeaders(
    activeHeaders: Map<String, String>,
    defaultUserAgent: String = LimioNetwork.USER_AGENT
): Map<String, String> {
    return if (activeHeaders.keys.any { it.equals("User-Agent", ignoreCase = true) }) {
        activeHeaders
    } else {
        mapOf("User-Agent" to defaultUserAgent) + activeHeaders
    }
}

internal fun isGenericAudioTrackTitle(title: String): Boolean {
    val t = title.trim()
    return t.isBlank() ||
        t == "Русская дорожка" ||
        t == "Украинская дорожка" ||
        t == "Оригинал (English)" ||
        t == "Японский оригинал" ||
        t == "Основная русская дорожка" ||
        t.startsWith("Дорожка ", ignoreCase = true) ||
        Regex("^[A-Za-z]{2,3}$").matches(t)
}

internal fun shouldTriggerVideoFreezeRecovery(
    isActivelyPlayingVideo: Boolean,
    currentPosMs: Long,
    playingAnchorPosMs: Long,
    lastVideoFrameRealtimeMs: Long,
    nowRealtimeMs: Long,
    lastRecoveryRealtimeMs: Long,
    minAudioAdvanceMs: Long = 1_500L,
    maxNoFrameMs: Long = 2_600L,
    cooldownMs: Long = 8_000L
): Boolean {
    if (!isActivelyPlayingVideo) return false
    if (playingAnchorPosMs < 0L || lastVideoFrameRealtimeMs <= 0L) return false
    if (currentPosMs - playingAnchorPosMs < minAudioAdvanceMs) return false
    if (nowRealtimeMs - lastVideoFrameRealtimeMs < maxNoFrameMs) return false
    if (lastRecoveryRealtimeMs > 0L && (nowRealtimeMs - lastRecoveryRealtimeMs) < cooldownMs) return false
    return true
}

internal fun buildMidPlaybackBufferLabels(
    isTorrent: Boolean,
    torrentStatus: TorrentStreamStatus?
): Pair<String, String> {
    if (isTorrent && torrentStatus != null) {
        val stats = buildList {
            if (torrentStatus.seeds > 0) add("▲ ${torrentStatus.seeds} сидов")
            if (torrentStatus.speedKbps >= 1024) {
                add(String.format(Locale.US, "%.1f МБ/с", torrentStatus.speedKbps / 1024f))
            } else if (torrentStatus.speedKbps > 0) {
                add("${torrentStatus.speedKbps} КБ/с")
            }
        }.joinToString(" · ")
        val title = torrentStatus.stageText
            .takeIf { it.isNotBlank() && it != "Воспроизведение" && it != "Готово" && it.length <= 36 }
            ?: "Подгрузка торрента…"
        return title to stats
    }
    return "Подгрузка потока…" to ""
}

@Composable
private fun OsdAutoHideEffect(
    userExplicitlyOpenedOsd: Boolean,
    lastInteractionTick: Int,
    onHide: () -> Unit
) {
    LaunchedEffect(userExplicitlyOpenedOsd, lastInteractionTick) {
        delay(if (userExplicitlyOpenedOsd) 4_500L else 2_800L)
        onHide()
    }
}
