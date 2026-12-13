package com.k1romusic.limio

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.k1romusic.limio.player.LimioPlayerScreen
import com.k1romusic.limio.ui.CalmTvBringIntoViewSpec
import com.k1romusic.limio.ui.DarkLiquidGlass
import com.k1romusic.limio.ui.DetailsScreen
import com.k1romusic.limio.ui.LightLiquidGlass
import com.k1romusic.limio.ui.LimioBrowseRoot
import com.k1romusic.limio.ui.LimioImageCache
import com.k1romusic.limio.ui.LimioViewModel
import com.k1romusic.limio.ui.LocalFluidMotion
import com.k1romusic.limio.ui.LocalGlassPalette
import com.k1romusic.limio.ui.PersonFilmographyScreen
import com.k1romusic.limio.ui.ScreenRoute
import com.k1romusic.limio.util.TvCapabilitiesDetector

class MainActivity : ComponentActivity() {

    private val vm: LimioViewModel by viewModels()

    @OptIn(ExperimentalFoundationApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableImmersiveCinemaWindow()
        vm.refreshTvCapabilities(this)
        TvCapabilitiesDetector.ensureFluidUiDisplayMode(this)
        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }

        setContent {
            val isDark by vm.storage.isDarkTheme.collectAsStateWithLifecycle()
            val motionMode by vm.storage.motionMode.collectAsStateWithLifecycle()
            val tvCaps by vm.tvCapabilities.collectAsStateWithLifecycle()
            val palette = if (isDark) DarkLiquidGlass else LightLiquidGlass

            val scheme = if (isDark) {
                darkColorScheme(
                    primary = palette.accentSky,
                    onPrimary = palette.focusText,
                    onBackground = palette.textPrimary,
                    onSurface = palette.textPrimary
                )
            } else {
                lightColorScheme(
                    primary = palette.accentSky,
                    onPrimary = palette.focusText,
                    onBackground = palette.textPrimary,
                    onSurface = palette.textPrimary
                )
            }

            CompositionLocalProvider(
                LocalGlassPalette provides palette,
                LocalFluidMotion provides tvCaps.supportsFluidAnimations,
                LocalBringIntoViewSpec provides CalmTvBringIntoViewSpec
            ) {
                MaterialTheme(colorScheme = scheme) {
                    val route by vm.currentRoute.collectAsStateWithLifecycle()
                    LaunchedEffect(route) {
                        if (route is ScreenRoute.Player) {
                            if (BuildConfig.IS_LITE_EDITION) {
                                // Free 100% of catalog poster bitmaps right before ExoPlayer/libtorrent4j starts on 2 GB boxes
                                LimioImageCache.trimMemory(aggressive = true)
                            }
                        } else {
                            TvCapabilitiesDetector.ensureFluidUiDisplayMode(this@MainActivity)
                        }
                        val crumb = when (val cr = route) {
                            ScreenRoute.Browse -> "Browse:${vm.activeSection.value.name}"
                            is ScreenRoute.Details -> "Details:${cr.mediaType}:${cr.mediaId}"
                            is ScreenRoute.Person -> "Person:${cr.personId}"
                            is ScreenRoute.Player -> "Player:${cr.request.mediaKey}:S${cr.request.seasonNumber}E${cr.request.episodeNumber}"
                        }
                        com.k1romusic.limio.util.LimioLogger.setScreenBreadcrumb(crumb)
                    }
                    val browseStateHolder = rememberSaveableStateHolder()

                    BackHandler(enabled = route !is ScreenRoute.Browse) {
                        vm.navigateBack()
                    }

                    when (val r = route) {
                        ScreenRoute.Browse -> {
                            browseStateHolder.SaveableStateProvider("limio_browse") {
                                LimioBrowseRoot(
                                    vm = vm,
                                    onExitApp = {
                                        com.k1romusic.limio.player.LimioTorrentStreamer.stopStream()
                                        finish()
                                    }
                                )
                            }
                        }

                        is ScreenRoute.Details -> {
                            DetailsScreen(vm = vm)
                        }

                        is ScreenRoute.Person -> {
                            val person by vm.personDetails.collectAsStateWithLifecycle()
                            val loadingPerson by vm.isLoadingPerson.collectAsStateWithLifecycle()
                            PersonFilmographyScreen(
                                person = person,
                                isLoading = loadingPerson,
                                onSelectMedia = { card -> vm.openDetails(card.mediaType, card.id, card) },
                                onBack = { vm.navigateBack() }
                            )
                        }

                        is ScreenRoute.Player -> {
                            LimioPlayerScreen(
                                request = r.request,
                                motionMode = motionMode,
                                tvCapabilities = tvCaps,
                                onCycleMotionMode = { vm.storage.cycleMotionMode() },
                                onSelectMotionMode = { mode -> vm.storage.setMotionMode(mode) },
                                onOpenMediaDetails = if (r.request.isTrailer && r.request.mediaId > 0) {
                                    { vm.openDetailsFromTrailer(r.request) }
                                } else null,
                                onSaveProgress = { pos, dur, studio, fmt ->
                                    vm.savePlaybackProgress(r.request, pos, dur, studio, fmt)
                                },
                                onSwitchEpisode = { nextEp, studio ->
                                    vm.switchEpisodeInPlayer(nextEp, studio)
                                },
                                onLoadSeasonEpisodes = if (r.request.mediaType == "tv" || r.request.seasonNumber > 0 || r.request.seasons.isNotEmpty()) {
                                    { seasonNum -> vm.loadSeasonEpisodesForPlayer(r.request.mediaId, seasonNum) }
                                } else null,
                                onClose = {
                                    vm.navigateBack()
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        com.k1romusic.limio.util.LimioLogger.setForegroundState(true)
        runCatching {
            val nm = getSystemService(android.content.Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
            nm?.cancel(com.k1romusic.limio.update.LimioUpdateManager.OTA_RELAUNCH_NOTIFICATION_ID)
        }
        if (vm.currentRoute.value !is ScreenRoute.Player) {
            TvCapabilitiesDetector.ensureFluidUiDisplayMode(this)
            vm.checkUpdatesOnResumeIfStale()
        }
        vm.onActivityResumed(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private var backKeyDownTracking = false

    override fun onPause() {
        backKeyDownTracking = false
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            backKeyDownTracking = false
        } else {
            enableImmersiveCinemaWindow()
        }
    }

    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        // 1) Compose 1.7+ maps KEYCODE_BACK / KEYCODE_ESCAPE to FocusDirection.Exit inside Modifier.focusGroup(),
        //    silently consuming Back before ComponentActivity.onBackPressed() can invoke BackHandler.
        // 2) Air-mice (G10S/G20S / SG Control Mic) and USB keyboards also send KEYCODE_ESCAPE for Back.
        // Note: Soft keyboard (IME) intercepts KEYCODE_BACK earlier in ViewPreImeInputStage, so IME closing still works.
        if (event.keyCode == android.view.KeyEvent.KEYCODE_BACK ||
            event.keyCode == android.view.KeyEvent.KEYCODE_ESCAPE
        ) {
            when (event.action) {
                android.view.KeyEvent.ACTION_DOWN -> {
                    if (event.repeatCount == 0) {
                        backKeyDownTracking = true
                    }
                    return true
                }
                android.view.KeyEvent.ACTION_UP -> {
                    val shouldFire = backKeyDownTracking && !event.isCanceled
                    backKeyDownTracking = false
                    if (shouldFire) {
                        onBackPressedDispatcher.onBackPressed()
                    }
                    return true
                }
                else -> return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun enableImmersiveCinemaWindow() {
        runCatching {
            if (!BuildConfig.IS_LITE_EDITION) {
                // Force full 32-bit RGBA_8888 UI surface on Standard edition for banding-free 4K gradients
                window.setFormat(android.graphics.PixelFormat.RGBA_8888)
            }
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowInsetsControllerCompat(window, window.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val dataStr = intent?.dataString.orEmpty()
        if (dataStr.startsWith("magnet:?", ignoreCase = true)) {
            intent?.data = null
            vm.playExternalMagnet(dataStr)
        }
    }
}
