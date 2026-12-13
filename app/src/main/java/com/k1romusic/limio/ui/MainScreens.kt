package com.k1romusic.limio.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.KeyEvent as AndroidKeyEvent
import android.view.inputmethod.InputMethodManager
import androidx.core.content.ContextCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.TheaterComedy
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.k1romusic.limio.BuildConfig
import com.k1romusic.limio.model.AtmosphereTheme
import com.k1romusic.limio.model.CatalogFilterCatalog
import com.k1romusic.limio.model.MediaCard
import com.k1romusic.limio.model.MotionMode
import com.k1romusic.limio.model.NavSection
import com.k1romusic.limio.model.TvChannel
import com.k1romusic.limio.update.UpdateUiState
import com.k1romusic.limio.util.LimioLogger
import com.k1romusic.limio.util.LimioTelemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LimioBrowseRoot(
    vm: LimioViewModel,
    onExitApp: (() -> Unit)? = null
) {
    val activeSection by vm.activeSection.collectAsStateWithLifecycle()
    val rows by vm.rows.collectAsStateWithLifecycle()
    val isLoadingSection by vm.isLoadingSection.collectAsStateWithLifecycle()
    val catalogPresetId by vm.catalogPresetId.collectAsStateWithLifecycle()
    val catalogGenreId by vm.catalogGenreId.collectAsStateWithLifecycle()
    val catalogYearId by vm.catalogYearId.collectAsStateWithLifecycle()
    val filteredCatalogCards by vm.filteredCatalogCards.collectAsStateWithLifecycle()
    val isLoadingFilteredCatalog by vm.isLoadingFilteredCatalog.collectAsStateWithLifecycle()
    val tvChannels by vm.tvChannels.collectAsStateWithLifecycle()
    val isLoadingTv by vm.isLoadingTv.collectAsStateWithLifecycle()
    val isSearching by vm.isSearching.collectAsStateWithLifecycle()
    val searchResults by vm.searchResults.collectAsStateWithLifecycle()
    val history by vm.storage.history.collectAsStateWithLifecycle()
    val favorites by vm.storage.favorites.collectAsStateWithLifecycle()
    val isDark by vm.storage.isDarkTheme.collectAsStateWithLifecycle()
    val atmosphereTheme by vm.storage.atmosphereTheme.collectAsStateWithLifecycle()
    val motionMode by vm.storage.motionMode.collectAsStateWithLifecycle()
    val tvCaps by vm.tvCapabilities.collectAsStateWithLifecycle()
    val updateState by vm.updateManager.state.collectAsStateWithLifecycle()
    val palette = LocalGlassPalette.current
    val fluidMotion = LocalFluidMotion.current
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current

    var curtainOpen by rememberSaveable { mutableStateOf(false) }
    var lastCurtainClosedAtMs by remember { mutableStateOf(0L) }
    LaunchedEffect(curtainOpen) {
        if (!curtainOpen) {
            lastCurtainClosedAtMs = System.currentTimeMillis()
        }
    }
    val curtainProgressState = animateFloatAsState(
        targetValue = if (curtainOpen) 1f else 0f,
        animationSpec = if (fluidMotion) {
            spring(dampingRatio = 0.88f, stiffness = 460f)
        } else {
            tween(durationMillis = 140, easing = FastOutSlowInEasing)
        },
        label = "curtainSlide"
    )
    val showCurtainScrim by remember {
        derivedStateOf { curtainOpen || curtainProgressState.value > 0.01f }
    }

    val sectionEnterAnim = remember { Animatable(1f) }
    var prevRenderedSection by remember { mutableStateOf(activeSection) }
    LaunchedEffect(activeSection, fluidMotion) {
        if (prevRenderedSection != activeSection) {
            prevRenderedSection = activeSection
            if (fluidMotion) {
                sectionEnterAnim.snapTo(0.28f)
                sectionEnterAnim.animateTo(1f, tween(durationMillis = 180, easing = FastOutSlowInEasing))
            } else {
                sectionEnterAnim.snapTo(1f)
            }
        }
    }
    var stageChildHasFocus by remember(activeSection) { mutableStateOf(false) }
    var focusRetryTick by remember { mutableIntStateOf(0) }
    var historyActionTarget by remember { mutableStateOf<com.k1romusic.limio.model.WatchHistoryEntry?>(null) }
    var confirmClearAllHistory by remember { mutableStateOf(false) }
    var confirmExitApp by remember { mutableStateOf(false) }
    val resumeStageFocus = remember { FocusRequester() }
    val stageFallbackFocus = remember { FocusRequester() }
    val emptyStageFocus = remember { FocusRequester() }
    val showUpdateModal = updateState.shouldShowPromptModal
    val anyModalOpen = showUpdateModal || historyActionTarget != null || confirmClearAllHistory || confirmExitApp
    var searchVoiceOverlayOpen by remember { mutableStateOf(false) }
    val curtainBlocked = anyModalOpen || searchVoiceOverlayOpen

    LaunchedEffect(activeSection) {
        if (activeSection != NavSection.SEARCH) searchVoiceOverlayOpen = false
    }

    LaunchedEffect(curtainBlocked) {
        if (curtainBlocked && curtainOpen) curtainOpen = false
    }

    // Unified single BackHandler on Browse (zero multi-BackHandler ordering/R8 edge cases):
    // 1) Close open modal -> 2) Close curtain -> 3) Reset active catalog filter -> 4) Return to HOME -> 5) Prompt exit confirmation
    BackHandler(enabled = true) {
        LimioLogger.info(
            "NAV_BACK",
            "Browse Back pressed: exit=$confirmExitApp, hist=${historyActionTarget != null}, clear=$confirmClearAllHistory, upd=$showUpdateModal, curtain=$curtainOpen, sec=$activeSection, preset=$catalogPresetId, genre=$catalogGenreId, year=$catalogYearId"
        )
        when {
            showUpdateModal -> {
                val rel = updateState.availableRelease
                if (!updateState.isDownloading && !updateState.isInstallingSession && rel?.mandatory != true) {
                    vm.updateManager.dismissPromptForSession()
                }
            }
            confirmExitApp -> {
                confirmExitApp = false
                stageChildHasFocus = false
                focusRetryTick++
            }
            historyActionTarget != null || confirmClearAllHistory -> {
                historyActionTarget = null
                confirmClearAllHistory = false
                stageChildHasFocus = false
                focusRetryTick++
            }
            curtainOpen -> {
                curtainOpen = false
            }
            activeSection.supportsCatalogFilters &&
                (catalogPresetId != "all" || catalogGenreId.isNotBlank() || catalogYearId.isNotBlank()) -> {
                vm.resetCatalogFilters()
                stageChildHasFocus = false
                focusRetryTick++
            }
            activeSection != NavSection.HOME -> {
                vm.selectSection(NavSection.HOME)
                stageChildHasFocus = false
                focusRetryTick++
            }
            else -> {
                confirmExitApp = true
            }
        }
    }

    val contentSignature by remember {
        derivedStateOf {
            when (activeSection) {
                NavSection.SEARCH -> "SEARCH|$isSearching|${searchResults.size}"
                NavSection.LIVE_TV -> "LIVE_TV|$isLoadingTv|${tvChannels.size}"
                NavSection.LIBRARY -> "LIBRARY|${history.size}|${favorites.size}"
                else -> {
                    val firstRowId = rows.firstOrNull()?.id.orEmpty()
                    "${activeSection.name}|$isLoadingSection|$firstRowId|${rows.size}|$catalogPresetId|$catalogGenreId|$catalogYearId|$isLoadingFilteredCatalog|${filteredCatalogCards.size}|${history.size}"
                }
            }
        }
    }

    LaunchedEffect(curtainOpen, anyModalOpen, contentSignature, stageChildHasFocus, focusRetryTick) {
        if (curtainOpen || anyModalOpen || stageChildHasFocus) return@LaunchedEffect

        for (attempt in 0 until 14) {
            withFrameNanos { }
            if (curtainOpen || anyModalOpen || stageChildHasFocus) return@LaunchedEffect

            runCatching { resumeStageFocus.requestFocus() }
            if (stageChildHasFocus) return@LaunchedEffect

            runCatching { stageFallbackFocus.requestFocus() }
            if (stageChildHasFocus) return@LaunchedEffect

            if (attempt == 1) {
                // Temporarily park on 1.dp leaf sibling ONLY while content is loading/attaching so DPAD_LEFT still opens curtain.
                // Because emptyStageFocus is NOT inside Content Stage, stageChildHasFocus stays false until a real card is focused!
                runCatching { emptyStageFocus.requestFocus() }
            }
            delay(if (attempt < 4) 24L else 55L)
        }

        if (!stageChildHasFocus && !curtainOpen && !anyModalOpen) {
            runCatching { emptyStageFocus.requestFocus() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.stageBgColor)
    ) {
        // 1.dp leaf fallback focus node (sibling, NEVER an ancestor of Content Stage — never traps 2D D-Pad focus!)
        Box(
            modifier = Modifier
                .size(1.dp)
                .focusProperties { canFocus = !curtainOpen && !anyModalOpen && !stageChildHasFocus }
                .onPreviewKeyEvent { ev ->
                    if (!curtainOpen && !anyModalOpen &&
                        ev.nativeKeyEvent.action == AndroidKeyEvent.ACTION_DOWN
                    ) {
                        when (ev.nativeKeyEvent.keyCode) {
                            AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
                                if (!curtainBlocked) {
                                    curtainOpen = true
                                }
                                true
                            }
                            AndroidKeyEvent.KEYCODE_DPAD_RIGHT,
                            AndroidKeyEvent.KEYCODE_DPAD_DOWN,
                            AndroidKeyEvent.KEYCODE_DPAD_UP,
                            AndroidKeyEvent.KEYCODE_DPAD_CENTER,
                            AndroidKeyEvent.KEYCODE_ENTER,
                            AndroidKeyEvent.KEYCODE_NUMPAD_ENTER -> {
                                runCatching { resumeStageFocus.requestFocus() }
                                if (!stageChildHasFocus) {
                                    runCatching { stageFallbackFocus.requestFocus() }
                                }
                                if (!stageChildHasFocus) {
                                    focusManager.moveFocus(FocusDirection.Down) ||
                                        focusManager.moveFocus(FocusDirection.Right) ||
                                        focusManager.moveFocus(FocusDirection.Next)
                                }
                                if (!stageChildHasFocus) {
                                    focusRetryTick++
                                }
                                true
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                }
                .focusRequester(emptyStageFocus)
                .focusable()
        )

        // Full-width Content Stage (zero collapsed sidebar — 100% screen space, NO ancestor .focusable()!)
        // Pressing DPAD_LEFT when already at the leftmost item smoothly slides out the Glass Curtain!
        Box(
            modifier = Modifier
                .fillMaxSize()
                .focusProperties { canFocus = !curtainOpen && !anyModalOpen }
                .focusGroup()
                .onPreviewKeyEvent { ev ->
                    if (!curtainOpen && !anyModalOpen &&
                        ev.nativeKeyEvent.action == AndroidKeyEvent.ACTION_DOWN
                    ) {
                        when (ev.nativeKeyEvent.keyCode) {
                            AndroidKeyEvent.KEYCODE_DPAD_UP,
                            AndroidKeyEvent.KEYCODE_DPAD_DOWN,
                            AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                                // Frame-0 cooldown: pauses background bitmap decoders & ambient sprites BEFORE frame 1 renders!
                                LimioImageCache.notifyScrollActivity()
                                false
                            }
                            AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
                                LimioImageCache.notifyScrollActivity()
                                val moved = focusManager.moveFocus(FocusDirection.Left)
                                if (!moved && !curtainBlocked) {
                                    curtainOpen = true
                                }
                                true
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                }
        ) {
            key(activeSection) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = sectionEnterAnim.value
                            if (p < 0.999f) {
                                alpha = p
                                translationY = (1f - p) * 10.dp.toPx()
                            } else {
                                alpha = 1f
                                translationY = 0f
                            }
                        }
                        .onFocusChanged { stageChildHasFocus = it.hasFocus }
                ) {
                    when (activeSection) {
                        NavSection.SEARCH -> SearchPane(
                            vm = vm,
                            stageFallbackFocus = stageFallbackFocus,
                            resumeStageFocus = resumeStageFocus,
                            curtainOpen = curtainOpen,
                            anyModalOpen = anyModalOpen,
                            onVoiceListeningChanged = { searchVoiceOverlayOpen = it }
                        )
                        NavSection.LIVE_TV -> LiveTvPane(
                            vm = vm,
                            stageFallbackFocus = stageFallbackFocus,
                            resumeStageFocus = resumeStageFocus,
                            curtainOpen = curtainOpen,
                            needsFallbackAnchor = !stageChildHasFocus
                        )
                        NavSection.LIBRARY -> LibraryPane(
                            vm = vm,
                            stageFallbackFocus = stageFallbackFocus,
                            resumeStageFocus = resumeStageFocus,
                            curtainOpen = curtainOpen,
                            needsFallbackAnchor = !stageChildHasFocus,
                            onManageHistoryEntry = { historyActionTarget = it },
                            onRequestClearAllHistory = { confirmClearAllHistory = true }
                        )
                        else -> CatalogShelvesPane(
                            vm = vm,
                            section = activeSection,
                            stageFallbackFocus = stageFallbackFocus,
                            resumeStageFocus = resumeStageFocus,
                            curtainOpen = curtainOpen,
                            needsFallbackAnchor = !stageChildHasFocus,
                            onManageHistoryEntry = { historyActionTarget = it }
                        )
                    }
                }
            }
        }

        // Continuous 60 FPS GPU-sprite Seasonal/Ambient Atmosphere (zero recompositions, never freezes on scroll!)
        AmbientAtmosphereOverlay(
            theme = atmosphereTheme
        )

        // Draw-phase backdrop scrim (0 offscreen alpha layers, 0 recompositions during fade!)
        if (showCurtainScrim) {
            val scrimColor = palette.glassScrim
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val p = curtainProgressState.value.coerceIn(0f, 1f)
                        if (p > 0.002f) {
                            drawRect(color = scrimColor.copy(alpha = scrimColor.alpha * p))
                        }
                    }
                    .then(
                        if (curtainOpen) {
                            Modifier.pointerInput(Unit) { detectTapGestures { curtainOpen = false } }
                        } else Modifier
                    )
            )
        }

        // Air-Mouse / USB Mouse left-edge hover trigger: sliding cursor to the left edge reveals the Curtain!
        // Non-focusable (zero D-Pad interference), accepts any pointer/HID air-mouse hover, and respects a short close cooldown.
        if (!curtainOpen && !curtainBlocked) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(28.dp)
                    .fillMaxHeight()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Enter || event.type == PointerEventType.Move) {
                                    val sinceClose = System.currentTimeMillis() - lastCurtainClosedAtMs
                                    if (sinceClose >= 450L && event.changes.any {
                                            it.type == PointerType.Mouse ||
                                                it.type == PointerType.Unknown ||
                                                it.pressed ||
                                                event.type == PointerEventType.Enter
                                        }
                                    ) {
                                        curtainOpen = true
                                    }
                                }
                            }
                        }
                    }
            )
        }

        // Pre-mounted GPU Sliding Liquid Glass Curtain (0 ms mount latency, pure RenderNode translationX at 60/120 FPS!)
        SlidingGlassCurtain(
            isOpen = curtainOpen && !curtainBlocked,
            curtainProgress = curtainProgressState,
            activeSection = activeSection,
            isDark = isDark,
            atmosphereTheme = atmosphereTheme,
            motionMode = motionMode,
            showMemcToggle = tvCaps.showMemcControls,
            hasHardwareMemcChip = tvCaps.hasHardwareMemcChip,
            onSelect = { sec ->
                curtainOpen = false
                vm.selectSection(sec)
            },
            onCycleMotion = {
                if (tvCaps.hasHardwareMemcChip) {
                    vm.storage.cycleMotionMode()
                }
            },
            onToggleTheme = { vm.storage.toggleTheme() },
            onCycleAtmosphere = { vm.storage.cycleAtmosphere() },
            onRequestExit = {
                curtainOpen = false
                confirmExitApp = true
            },
            onCloseCurtain = { curtainOpen = false }
        )

        val historyActionTargetSnap = historyActionTarget
        if (historyActionTargetSnap != null) {
            val target = historyActionTargetSnap
            HistoryItemActionOverlay(
                entry = target,
                totalHistoryCount = history.size,
                canFocus = !showUpdateModal,
                onRemoveSingle = {
                    val keyPrefix = if (activeSection == NavSection.LIBRARY) "lib_hist_" else "hist_"
                    val curIdx = history.indexOfFirst { it.mediaKey == target.mediaKey }
                    val remaining = history.filterNot { it.mediaKey == target.mediaKey }
                    val neighbor = if (remaining.isNotEmpty() && curIdx >= 0) {
                        remaining[curIdx.coerceAtMost(remaining.lastIndex)]
                    } else null
                    if (neighbor != null) {
                        vm.rememberBrowseFocusKey(activeSection, "$keyPrefix${neighbor.mediaKey}")
                    }
                    vm.storage.removeHistoryEntry(target.mediaKey)
                    historyActionTarget = null
                    stageChildHasFocus = false
                    focusRetryTick++
                },
                onOpenDetails = {
                    historyActionTarget = null
                    vm.openDetails(target.mediaType, target.id)
                },
                onClearAll = {
                    vm.storage.clearWatchHistory()
                    historyActionTarget = null
                    stageChildHasFocus = false
                    focusRetryTick++
                },
                onDismiss = {
                    historyActionTarget = null
                    stageChildHasFocus = false
                    focusRetryTick++
                }
            )
        }

        if (confirmClearAllHistory) {
            ClearWatchHistoryConfirmOverlay(
                totalCount = history.size,
                canFocus = !showUpdateModal,
                onConfirmClear = {
                    vm.storage.clearWatchHistory()
                    confirmClearAllHistory = false
                    stageChildHasFocus = false
                    focusRetryTick++
                },
                onDismiss = {
                    confirmClearAllHistory = false
                    stageChildHasFocus = false
                    focusRetryTick++
                }
            )
        }

        if (confirmExitApp) {
            ExitAppConfirmOverlay(
                isLiteEdition = BuildConfig.IS_LITE_EDITION,
                canFocus = !showUpdateModal,
                onConfirmExit = {
                    confirmExitApp = false
                    if (onExitApp != null) {
                        onExitApp()
                    } else {
                        com.k1romusic.limio.player.LimioTorrentStreamer.stopStream()
                        (context as? android.app.Activity)?.finish()
                    }
                },
                onDismiss = {
                    confirmExitApp = false
                    stageChildHasFocus = false
                    focusRetryTick++
                }
            )
        }

        // Apple Liquid Glass Over-The-Air Update Modal (pops up automatically when a new version is published on GitHub!)
        if (showUpdateModal) {
            LimioUpdatePromptOverlay(
                updateState = updateState,
                onInstallNow = { vm.startOtaInstall(context) },
                onDismiss = { vm.updateManager.dismissPromptForSession() },
                onSkipVersion = { vm.updateManager.skipCurrentReleaseVersion() }
            )
        }
    }
}

@Composable
private fun HistoryItemActionOverlay(
    entry: com.k1romusic.limio.model.WatchHistoryEntry,
    totalHistoryCount: Int,
    canFocus: Boolean = true,
    onRemoveSingle: () -> Unit,
    onOpenDetails: () -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val primaryFocus = remember { FocusRequester() }

    LaunchedEffect(entry.mediaKey, canFocus) {
        if (canFocus) {
            withFrameNanos { }
            runCatching { primaryFocus.requestFocus() }
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(palette.glassScrim)
            .focusProperties { this.canFocus = canFocus }
            .focusGroup()
            .pointerInput(Unit) { detectTapGestures { onDismiss() } }
    ) {
        val modalShape = RoundedCornerShape(24.dp)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .width(420.dp)
                .clip(modalShape)
                .background(palette.glassModalFill, modalShape)
                .border(1.dp, palette.accentSky.copy(alpha = 0.45f), modalShape)
                .focusGroup()
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(horizontal = 26.dp, vertical = 22.dp)
        ) {
            Text(
                text = entry.title,
                color = palette.textPrimary,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val subInfo = buildList {
                if (entry.mediaType == "tv" && entry.episodeNumber > 0) {
                    val sText = if (entry.seasonNumber == 0) "Спецвыпуски" else "Сезон ${entry.seasonNumber}"
                    add("$sText · Серия ${entry.episodeNumber}")
                } else if (entry.year.isNotBlank()) {
                    add(entry.year)
                }
                if (entry.preferredStudio.isNotBlank()) add(entry.preferredStudio)
            }.joinToString(" · ")
            if (subInfo.isNotBlank()) {
                Text(
                    text = subInfo,
                    color = palette.accentSky,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(4.dp))
            LimioActionButton(
                text = "🗑 Удалить из просмотренного",
                primary = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(primaryFocus),
                onClick = onRemoveSingle
            )
            LimioActionButton(
                text = "🎬 Открыть карточку",
                modifier = Modifier.fillMaxWidth(),
                onClick = onOpenDetails
            )
            if (totalHistoryCount > 1) {
                LimioActionButton(
                    text = "🧹 Очистить весь список ($totalHistoryCount)",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onClearAll
                )
            }
            LimioActionButton(
                text = "Отмена",
                modifier = Modifier.fillMaxWidth(),
                onClick = onDismiss
            )
        }
    }
}

@Composable
private fun ExitAppConfirmOverlay(
    isLiteEdition: Boolean,
    canFocus: Boolean = true,
    onConfirmExit: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val exitFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val appTitle = if (isLiteEdition) "LIMIO Lite" else "LIMIO"

    LaunchedEffect(canFocus) {
        if (canFocus) {
            withFrameNanos { }
            runCatching { exitFocus.requestFocus() }
        }
    }

    // Full-screen Wink-style cinema confirmation screen so accidental Back presses are impossible to miss
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(palette.stageBgColor.copy(alpha = 0.94f))
            .focusProperties { this.canFocus = canFocus }
            .focusGroup()
            .pointerInput(Unit) { detectTapGestures { onDismiss() } }
    ) {
        val modalShape = RoundedCornerShape(28.dp)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .width(580.dp)
                .clip(modalShape)
                .background(palette.glassModalFill, modalShape)
                .border(1.dp, palette.accentSky.copy(alpha = 0.40f), modalShape)
                .focusGroup()
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(horizontal = 36.dp, vertical = 32.dp)
        ) {
            LimioBrandEmblem(size = 54.dp, withTitaniumTile = true)
            Spacer(Modifier.height(2.dp))
            Text(
                text = "Закрыть $appTitle?",
                color = palette.textPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Text(
                text = "Вы действительно хотите выйти и закрыть приложение?",
                color = palette.textPrimary.copy(alpha = 0.90f),
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center
            )
            Text(
                text = "Чтобы вернуться в приложение, нажмите «Отмена» или кнопку «Назад» на пульте.",
                color = palette.textSecondary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                LimioActionButton(
                    text = "Закрыть",
                    primary = true,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(exitFocus)
                        .focusProperties {
                            right = cancelFocus
                            down = cancelFocus
                            left = exitFocus
                            up = exitFocus
                        },
                    onClick = onConfirmExit
                )
                LimioActionButton(
                    text = "Отмена",
                    primary = false,
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(cancelFocus)
                        .focusProperties {
                            left = exitFocus
                            up = exitFocus
                            right = cancelFocus
                            down = cancelFocus
                        },
                    onClick = onDismiss
                )
            }
        }
    }
}

@Composable
private fun ClearWatchHistoryConfirmOverlay(
    totalCount: Int,
    canFocus: Boolean = true,
    onConfirmClear: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val confirmFocus = remember { FocusRequester() }

    LaunchedEffect(canFocus) {
        if (canFocus) {
            withFrameNanos { }
            runCatching { confirmFocus.requestFocus() }
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(palette.glassScrim)
            .focusProperties { this.canFocus = canFocus }
            .focusGroup()
            .pointerInput(Unit) { detectTapGestures { onDismiss() } }
    ) {
        val modalShape = RoundedCornerShape(24.dp)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .width(410.dp)
                .clip(modalShape)
                .background(palette.glassModalFill, modalShape)
                .border(1.dp, palette.accentSky.copy(alpha = 0.45f), modalShape)
                .focusGroup()
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(horizontal = 26.dp, vertical = 22.dp)
        ) {
            Text(
                text = "Очистить просмотренное?",
                color = palette.textPrimary,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Все позиции ($totalCount) будут убраны из полки «Продолжить просмотр». Избранное сохранится.",
                color = palette.textSecondary,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(4.dp))
            LimioActionButton(
                text = "🧹 Да, очистить список",
                primary = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(confirmFocus),
                onClick = onConfirmClear
            )
            LimioActionButton(
                text = "Отмена",
                modifier = Modifier.fillMaxWidth(),
                onClick = onDismiss
            )
        }
    }
}

@Composable
fun LimioUpdatePromptOverlay(
    updateState: UpdateUiState,
    onInstallNow: () -> Unit,
    onDismiss: () -> Unit,
    onSkipVersion: (() -> Unit)? = null
) {
    val rel = updateState.availableRelease ?: return
    val context = LocalContext.current
    val currentVerName = remember(context) { com.k1romusic.limio.update.LimioUpdateManager.installedVersionName(context) }
    val primaryFocus = remember { FocusRequester() }
    val progressFocus = remember { FocusRequester() }

    LaunchedEffect(rel.versionCode, updateState.isDownloading, updateState.isInstallingSession, updateState.awaitingInstallPermission) {
        withFrameNanos { }
        if (updateState.isDownloading || updateState.isInstallingSession) {
            runCatching { progressFocus.requestFocus() }
        } else {
            runCatching { primaryFocus.requestFocus() }
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xAD06090F))
            .focusGroup()
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .width(440.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0xF5192334), Color(0xF70E141E))
                    ),
                    RoundedCornerShape(26.dp)
                )
                .border(
                    1.dp,
                    Brush.verticalGradient(
                        colors = listOf(Color(0x55FFFFFF), Color(0x1EFFFFFF))
                    ),
                    RoundedCornerShape(26.dp)
                )
                .focusGroup()
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(horizontal = 30.dp, vertical = 26.dp)
        ) {
            LimioBrandEmblem(size = 48.dp, withTitaniumTile = true)
            Spacer(Modifier.height(14.dp))
            Text(
                text = if (updateState.isDownloading || updateState.isInstallingSession) {
                    "Автообновление LIMIO до v${rel.versionName}"
                } else {
                    "Доступно обновление LIMIO v${rel.versionName}"
                },
                color = Color(0xFFF8FAFC),
                fontSize = 18.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Установлена версия v$currentVerName",
                color = Color(0xFF7DD3FC),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )

            if (rel.changelog.isNotEmpty() && !updateState.isDownloading && !updateState.isInstallingSession) {
                Spacer(Modifier.height(14.dp))
                Column(
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0x33000000), RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 11.dp)
                ) {
                    rel.changelog.take(4).forEach { note ->
                        Text(
                            text = "• $note",
                            color = Color(0xFFE2E8F0),
                            fontSize = 12.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (updateState.isInstallingSession || updateState.isDownloading) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(progressFocus)
                        .focusable()
                ) {
                    if (updateState.isInstallingSession) {
                        Spacer(Modifier.height(18.dp))
                        LimioAppleProgressPill(width = 180.dp)
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = "Устанавливаем обновление v${rel.versionName}…",
                            color = Color(0xFFBAE6FD),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    } else {
                        Spacer(Modifier.height(18.dp))
                        val pct = (updateState.downloadProgress * 100f).toInt().coerceIn(1, 100)
                        LinearProgressIndicator(
                            progress = { updateState.downloadProgress.coerceIn(0.02f, 1f) },
                            color = Color(0xFF38BDF8),
                            trackColor = Color(0x33FFFFFF),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = String.format(
                                Locale.US,
                                "Скачивание обновления… %d%% (%.1f / %.1f МБ)",
                                pct,
                                updateState.downloadedMb,
                                updateState.totalMb
                            ),
                            color = Color(0xFFCBD5E1),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            } else {
                if (updateState.awaitingInstallPermission) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = updateState.statusNotice,
                        color = Color(0xFFBAE6FD),
                        fontSize = 12.5.sp
                    )
                }
                if (updateState.errorText.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = updateState.errorText,
                        color = Color(0xFFFCA5A5),
                        fontSize = 12.5.sp
                    )
                }

                Spacer(Modifier.height(18.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LimioActionButton(
                        text = if (updateState.awaitingInstallPermission) "Продолжить установку" else "Обновить сейчас",
                        primary = true,
                        modifier = Modifier.focusRequester(primaryFocus),
                        onClick = onInstallNow
                    )
                    if (!rel.mandatory) {
                        LimioActionButton(
                            text = "Позже",
                            onClick = onDismiss
                        )
                        if (onSkipVersion != null) {
                            LimioActionButton(
                                text = "Пропустить",
                                onClick = onSkipVersion
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SlidingGlassCurtain(
    isOpen: Boolean,
    curtainProgress: State<Float>,
    activeSection: NavSection,
    isDark: Boolean,
    atmosphereTheme: AtmosphereTheme,
    motionMode: MotionMode,
    showMemcToggle: Boolean,
    hasHardwareMemcChip: Boolean = true,
    onSelect: (NavSection) -> Unit,
    onCycleMotion: () -> Unit,
    onToggleTheme: () -> Unit,
    onCycleAtmosphere: () -> Unit,
    onRequestExit: () -> Unit,
    onCloseCurtain: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val shape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)
    val navEntries = remember { NavSection.sidebarEntries }
    val footerCount = if (showMemcToggle) 4 else 3
    val totalRows = navEntries.size + footerCount
    val rowRequesters = remember(totalRows) { List(totalRows) { FocusRequester() } }
    val drawerScrollState = rememberScrollState()
    val activeNavIdx = navEntries.indexOf(activeSection).coerceAtLeast(0)
    val minMenuHeight = (LocalConfiguration.current.screenHeightDp.dp - 84.dp).coerceAtLeast(240.dp)

    fun rowFocusModifier(idx: Int): Modifier = Modifier
        .focusRequester(rowRequesters[idx])
        .focusProperties {
            canFocus = isOpen
            if (idx > 0) up = rowRequesters[idx - 1]
            if (idx < totalRows - 1) down = rowRequesters[idx + 1]
        }
        .onPreviewKeyEvent { ev ->
            if (ev.nativeKeyEvent.action != AndroidKeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
            when (ev.nativeKeyEvent.keyCode) {
                AndroidKeyEvent.KEYCODE_DPAD_UP -> {
                    if (idx > 0) {
                        runCatching { rowRequesters[idx - 1].requestFocus() }
                    }
                    true
                }
                AndroidKeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (idx < totalRows - 1) {
                        runCatching { rowRequesters[idx + 1].requestFocus() }
                    }
                    true
                }
                else -> false
            }
        }

    LaunchedEffect(isOpen) {
        if (isOpen) {
            withFrameNanos { }
            if (isOpen) {
                runCatching { rowRequesters[activeNavIdx].requestFocus() }
            }
        }
    }

    Column(
        modifier = Modifier
            .width(256.dp)
            .fillMaxHeight()
            .padding(vertical = 6.dp)
            .graphicsLayer {
                val p = curtainProgress.value.coerceIn(0f, 1f)
                translationX = -size.width * (1f - p)
                alpha = if (p <= 0.002f) 0f else 1f
            }
            .focusProperties { canFocus = isOpen }
            .focusGroup()
            .then(if (!isOpen) Modifier.clearAndSetSemantics {} else Modifier)
            .clip(shape)
            .background(palette.drawerBgExpanded, shape)
            .border(1.dp, palette.glassBorderBrush, shape)
            .onPreviewKeyEvent { ev ->
                if (ev.nativeKeyEvent.action == AndroidKeyEvent.ACTION_DOWN &&
                    ev.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_RIGHT
                ) {
                    onCloseCurtain()
                    true
                } else {
                    false
                }
            }
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        // Fixed-height Brand Header with Apple Titanium [L▸] Emblem (never changes height — zero vertical bounce!)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
        ) {
            LimioBrandEmblem(size = 32.dp, withTitaniumTile = true)
            Column(modifier = Modifier.padding(start = 10.dp)) {
                Text(
                    text = "LIMIO",
                    color = palette.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 2.2.sp,
                    maxLines = 1
                )
                Text(
                    text = if (BuildConfig.IS_LITE_EDITION) "LITE · K1RO MUSIC" else "by K1RO MUSIC",
                    color = palette.accentSky,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }

        Column(
            verticalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(top = 4.dp)
                .verticalScroll(drawerScrollState)
                .heightIn(min = minMenuHeight)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                navEntries.forEachIndexed { idx, sec ->
                    val isCurrent = sec == activeSection
                    DrawerNavRow(
                        title = sec.title,
                        icon = iconForSection(sec),
                        isSelected = isCurrent,
                        modifier = rowFocusModifier(idx),
                        onClick = { onSelect(sec) }
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                var footerIdx = navEntries.size
                if (showMemcToggle) {
                    val memcIdx = footerIdx++
                    DrawerNavRow(
                        title = if (hasHardwareMemcChip) motionMode.shortBadge else "MEMC · не поддерживается",
                        icon = Icons.Rounded.Speed,
                        isSelected = hasHardwareMemcChip && motionMode != MotionMode.CINEMA_24P,
                        modifier = rowFocusModifier(memcIdx),
                        onClick = onCycleMotion
                    )
                }
                val themeIdx = footerIdx++
                DrawerNavRow(
                    title = if (isDark) "Тёмная тема" else "Светлая тема",
                    icon = if (isDark) Icons.Rounded.DarkMode else Icons.Rounded.LightMode,
                    isSelected = false,
                    modifier = rowFocusModifier(themeIdx),
                    onClick = onToggleTheme
                )
                val atmoIdx = footerIdx++
                DrawerNavRow(
                    title = atmosphereTheme.menuLabel,
                    icon = Icons.Rounded.AcUnit,
                    isSelected = atmosphereTheme != AtmosphereTheme.NONE,
                    modifier = rowFocusModifier(atmoIdx),
                    onClick = onCycleAtmosphere
                )
                val exitIdx = footerIdx
                DrawerNavRow(
                    title = "Выйти из приложения",
                    icon = Icons.Rounded.PowerSettingsNew,
                    isSelected = false,
                    modifier = rowFocusModifier(exitIdx),
                    onClick = onRequestExit
                )
            }
        }
    }
}

@Composable
private fun DrawerNavRow(
    title: String,
    icon: ImageVector,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    var focused by remember { mutableStateOf(false) }
    val scaleState = rememberFluidFocusScale(focused, focusedScale = 1.024f)

    val bg = when {
        focused -> palette.focusFill
        isSelected -> palette.accentFill
        else -> Color.Transparent
    }
    val fg = when {
        focused -> palette.focusText
        isSelected -> palette.accentSky
        else -> palette.textSecondary
    }
    val borderColor = when {
        focused -> palette.focusBorder
        isSelected -> palette.accentSky.copy(alpha = 0.45f)
        else -> Color.Transparent
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
                translationX = (s - 1f) * 90.dp.toPx()
            }
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick)
            .drawBehind {
                val cr = CornerRadius(11.dp.toPx(), 11.dp.toPx())
                if (bg.alpha > 0f) {
                    drawRoundRect(color = bg, cornerRadius = cr)
                }
                if (borderColor.alpha > 0f) {
                    val strokePx = if (focused) 1.5.dp.toPx() else 1.dp.toPx()
                    drawRoundRect(color = borderColor, cornerRadius = cr, style = Stroke(width = strokePx))
                }
            }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = fg,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = title,
                color = fg,
                fontSize = 12.2.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun iconForSection(section: NavSection): ImageVector = when (section) {
    NavSection.SEARCH -> Icons.Rounded.Search
    NavSection.HOME -> Icons.Rounded.Home
    NavSection.TRAILERS -> Icons.Rounded.PlayCircle
    NavSection.ANNOUNCEMENTS -> Icons.Rounded.NotificationsActive
    NavSection.MOVIES -> Icons.Rounded.Movie
    NavSection.SERIES -> Icons.Rounded.Tv
    NavSection.DORAMAS -> Icons.Rounded.Favorite
    NavSection.SHOWS -> Icons.Rounded.TheaterComedy
    NavSection.ANIMATION -> Icons.Rounded.AutoAwesome
    NavSection.LIVE_TV -> Icons.Rounded.LiveTv
    NavSection.LIBRARY -> Icons.Rounded.Bookmark
}

@Composable
private fun CatalogFilterChip(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    var focused by remember { mutableStateOf(false) }
    val scaleState = rememberFluidFocusScale(focused, focusedScale = 1.035f)

    val bg = when {
        focused -> palette.focusFill
        selected -> palette.accentFill
        else -> if (palette.isDark) Color(0x16FFFFFF) else Color(0xCCFFFFFF)
    }
    val fg = when {
        focused -> palette.focusText
        selected -> palette.accentSky
        else -> palette.textSecondary
    }
    val borderCol = when {
        focused -> palette.focusBorder
        selected -> palette.accentSky.copy(alpha = 0.72f)
        else -> palette.glassSubtleBorder
    }

    Surface(
        color = bg,
        shape = RoundedCornerShape(11.dp),
        border = BorderStroke(if (focused) 1.8.dp else 1.dp, borderCol),
        modifier = modifier
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick)
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 11.8.sp,
            fontWeight = if (focused || selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.5.dp)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CatalogShelvesPane(
    vm: LimioViewModel,
    section: NavSection,
    stageFallbackFocus: FocusRequester,
    resumeStageFocus: FocusRequester,
    curtainOpen: Boolean = false,
    needsFallbackAnchor: Boolean = true,
    onManageHistoryEntry: (com.k1romusic.limio.model.WatchHistoryEntry) -> Unit
) {
    val palette = LocalGlassPalette.current
    val context = LocalContext.current
    val rows by vm.rows.collectAsStateWithLifecycle()
    val isLoading by vm.isLoadingSection.collectAsStateWithLifecycle()
    val selectedPresetId by vm.catalogPresetId.collectAsStateWithLifecycle()
    val selectedGenreId by vm.catalogGenreId.collectAsStateWithLifecycle()
    val selectedYearId by vm.catalogYearId.collectAsStateWithLifecycle()
    val filteredCards by vm.filteredCatalogCards.collectAsStateWithLifecycle()
    val isLoadingFiltered by vm.isLoadingFilteredCatalog.collectAsStateWithLifecycle()
    val history by vm.storage.history.collectAsStateWithLifecycle()
    // Compose 1.9.5 Bidirectional Cache Window: keeps 1 full shelf ahead & 1 full shelf behind pre-composed
    // (balanced 0.60/0.50 ratio avoids bursting 14 cards in a single frame while eliminating up/down re-composition!)
    val verticalCacheWindow = remember { LazyLayoutCacheWindow(aheadFraction = 0.60f, behindFraction = 0.50f) }
    val columnState = rememberLazyListState(cacheWindow = verticalCacheWindow)
    val historyRowState = rememberLazyListState()
    // Track scroll & curtain flags lock-free outside Composition so starting/stopping a scroll
    // causes ZERO full-screen CatalogShelvesPane recompositions!
    val scrollActiveRef = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val curtainOpenRef = remember { java.util.concurrent.atomic.AtomicBoolean(curtainOpen) }
    SideEffect {
        curtainOpenRef.set(curtainOpen)
    }
    var rememberedKey by remember(section) {
        mutableStateOf(vm.getRememberedBrowseFocusKey(section))
    }

    LaunchedEffect(columnState, historyRowState) {
        snapshotFlow {
            columnState.isScrollInProgress || historyRowState.isScrollInProgress
        }.collectLatest { scrolling ->
            scrollActiveRef.set(scrolling)
            if (scrolling) {
                // Keep scroll cooldown fresh across continuous touch/mouse-wheel flings as well as D-Pad glides
                while (true) {
                    LimioImageCache.notifyScrollActivity()
                    delay(240L)
                }
            }
        }
    }

    // Background poster pre-warmer for BOTH shelves AND filtered movie grids: starts only after initial
    // visible cards finish, skips already-cached RAM hits so the budget pre-warms upcoming off-screen cards,
    // stays strictly within <=42% of RAM cache budget (ZERO top-shelf eviction!), and yields during scrolls!
    LaunchedEffect(rows, filteredCards, section) {
        if (rows.isEmpty() && filteredCards.isEmpty()) return@LaunchedEffect
        delay(1_200L)
        val isTrailerTab = section == NavSection.TRAILERS
        if (BuildConfig.IS_LITE_EDITION && isTrailerTab) return@LaunchedEffect
        val totalBudget = LimioImageCache.recommendedPrefetchCardBudget(isBackdrop = isTrailerTab)
        val targetDim = LimioImageCache.effectiveMaxPixelDim(context, 760)
        val maxShelves = if (BuildConfig.IS_LITE_EDITION) 3 else 5
        val maxPerShelf = if (BuildConfig.IS_LITE_EDITION) 5 else 6
        val seenUrls = HashSet<String>(totalBudget * 2)
        val urlsToPrewarm = buildList(totalBudget) {
            if (filteredCards.isNotEmpty()) {
                for (card in filteredCards) {
                    if (size >= totalBudget) break
                    val u = card.posterUrl
                    if (u.isNotBlank() && seenUrls.add(u) && LimioImageCache.getFromMemory(u, targetDim) == null) {
                        add(u)
                    }
                }
            } else {
                for (shelf in rows.take(maxShelves)) {
                    for (card in shelf.items.take(maxPerShelf)) {
                        if (size >= totalBudget) break
                        val u = if (isTrailerTab) card.backdropUrl.ifBlank { card.posterUrl } else card.posterUrl
                        if (u.isNotBlank() && seenUrls.add(u) && LimioImageCache.getFromMemory(u, targetDim) == null) {
                            add(u)
                        }
                    }
                    if (size >= totalBudget) break
                }
            }
        }
        if (urlsToPrewarm.isNotEmpty()) {
            LimioImageCache.prefetchUrls(
                context = context,
                urls = urlsToPrewarm,
                requestedMaxDim = 760,
                shouldPause = { scrollActiveRef.get() || curtainOpenRef.get() }
            )
        }
    }

    // Sync rememberedKey ONLY after the sidebar curtain finishes sliding open (never on every D-Pad card move!)
    LaunchedEffect(curtainOpen, section) {
        if (curtainOpen) {
            delay(200L)
            val latest = vm.getRememberedBrowseFocusKey(section)
            if (latest.isNotBlank() && latest != rememberedKey) {
                rememberedKey = latest
            }
        }
    }

    // Safety-net top header reveal ONLY after BringIntoView finishes if header remained partially off-top
    // (never cancels or competes with an active SmoothVerticalCatalogBringIntoViewSpec spring glide!)
    var topRegionFocused by remember(section) { mutableStateOf(false) }
    var topRegionFocusTick by remember(section) { mutableIntStateOf(0) }

    LaunchedEffect(topRegionFocused, topRegionFocusTick) {
        if (topRegionFocused) {
            delay(140L)
            var waits = 0
            while (topRegionFocused && columnState.isScrollInProgress && waits < 8) {
                delay(40L)
                waits++
            }
            if (topRegionFocused && !columnState.isScrollInProgress) {
                val firstIdx = columnState.firstVisibleItemIndex
                val firstOff = columnState.firstVisibleItemScrollOffset
                if (firstIdx == 0 && firstOff > 0) {
                    columnState.animateScrollBy(-firstOff.toFloat(), SilkyTvScrollAnimationSpec)
                } else if (firstIdx > 0) {
                    columnState.animateScrollToItem(0, 0)
                }
            }
        }
    }

    val recordFocus: (String, Boolean) -> Unit = remember(vm, section, columnState) {
        { itemKey, isTopRegion ->
            vm.rememberBrowseFocusKey(section, itemKey)
            val becameTop = isTopRegion && !topRegionFocused
            if (topRegionFocused != isTopRegion) {
                topRegionFocused = isTopRegion
            }
            if (becameTop && (columnState.firstVisibleItemIndex != 0 || columnState.firstVisibleItemScrollOffset != 0)) {
                topRegionFocusTick++
            }
        }
    }
    val openCardAction: (MediaCard) -> Unit = remember(vm, section) {
        { card ->
            if (section == NavSection.TRAILERS) {
                vm.playBestTrailerForCard(card)
            } else {
                vm.openDetails(card.mediaType, card.id, card)
            }
        }
    }

    val supportsFilters = section.supportsCatalogFilters
    val isFilteredMode = supportsFilters &&
        (selectedPresetId != "all" || selectedGenreId.isNotBlank() || selectedYearId.isNotBlank())
    val presets = remember(section) { CatalogFilterCatalog.presetsFor(section) }
    val genres = remember(section) { CatalogFilterCatalog.genresFor(section) }
    val years = remember { CatalogFilterCatalog.years() }
    val genrePreviewTiles = remember(section) {
        if (section == NavSection.HOME) {
            CatalogFilterCatalog.genrePreviewTilesFor(NavSection.MOVIES).take(6) +
                CatalogFilterCatalog.genrePreviewTilesFor(NavSection.SERIES).filter { it.id in setOf("g_tv_detective", "g_tv_crime", "g_tv_doramas") }
        } else {
            CatalogFilterCatalog.genrePreviewTilesFor(section)
        }
    }

    if (!isFilteredMode && isLoading && rows.isEmpty()) {
        val loadingMsg = if (section == NavSection.HOME) {
            "Подключаем кинозал и 4K витрину…"
        } else {
            "Загружаем раздел «${section.title}»…"
        }
        LimioCinemaLoadingStage(
            statusText = loadingMsg,
            subHint = "КИНО · СЕРИАЛЫ · 4K HDR"
        )
        return
    }

    if (!isFilteredMode && !isLoading && rows.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 40.dp, vertical = 26.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "Не удалось загрузить раздел «${section.title}»",
                    color = palette.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Проверьте подключение к интернету или нажмите кнопку ниже для повторной загрузки.",
                    color = palette.textSecondary,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(16.dp))
                LimioActionButton(
                    text = "Обновить раздел",
                    primary = true,
                    modifier = Modifier.focusRequester(stageFallbackFocus),
                    onClick = { vm.reloadCurrentSection() }
                )
            }
        }
        return
    }

    val heroCard = if (section == NavSection.HOME || section == NavSection.ANNOUNCEMENTS || section == NavSection.TRAILERS) {
        rows.firstOrNull()?.items?.firstOrNull { it.backdropUrl.isNotBlank() }
    } else null

    val historyItems = if (!isFilteredMode && section == NavSection.HOME) history.take(15) else emptyList()
    val hasHistoryRow = historyItems.isNotEmpty()
    val firstCatalogRowLazyIndex = 1 + (if (hasHistoryRow) 1 else 0)
    // Freeze firstVisibleItemIndex reads whenever a card already owns focus (`!needsFallbackAnchor`) ->
    // ZERO mid-scroll recompositions and ZERO FocusRequester modifier-chain mutations during D-Pad glides!
    val topVisLazyIdx by remember(needsFallbackAnchor) {
        derivedStateOf { if (needsFallbackAnchor) columnState.firstVisibleItemIndex else -1 }
    }
    val screenWidthDp = LocalConfiguration.current.screenWidthDp.dp

    run {
        val innerWidth = (screenWidthDp - 80.dp).coerceAtLeast(300.dp)
        val gridCols = ((innerWidth + 14.dp) / 148.dp).toInt().coerceIn(2, 6)
        val gridCardWidth = (innerWidth - 14.dp * (gridCols - 1)) / gridCols
        val filteredChunks = remember(filteredCards, gridCols) {
            if (filteredCards.isEmpty()) emptyList() else filteredCards.chunked(gridCols)
        }

        val heroIsFallback = needsFallbackAnchor && !isFilteredMode && heroCard != null && topVisLazyIdx == 0
        val historyIsFallback = needsFallbackAnchor && !isFilteredMode && !heroIsFallback && hasHistoryRow && topVisLazyIdx in 0..1
        val fallbackCatalogRowIndex = if (needsFallbackAnchor && !isFilteredMode && !heroIsFallback && !historyIsFallback && rows.isNotEmpty()) {
            (topVisLazyIdx.coerceAtLeast(0) - firstCatalogRowLazyIndex).coerceIn(0, rows.lastIndex)
        } else -1

        val filterChipIsFallback = needsFallbackAnchor && isFilteredMode && filteredChunks.isEmpty()
        val fallbackFilteredChunkIndex = if (needsFallbackAnchor && isFilteredMode && filteredChunks.isNotEmpty()) {
            // Item 0 = header+filters, Item 1 = filter summary title, Items 2..N = grid rows
            (topVisLazyIdx.coerceAtLeast(0) - 2).coerceIn(0, filteredChunks.lastIndex)
        } else -1

        CompositionLocalProvider(LocalBringIntoViewSpec provides SmoothVerticalCatalogBringIntoViewSpec) {
        LazyColumn(
            state = columnState,
            contentPadding = PaddingValues(start = 40.dp, end = 40.dp, top = 16.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            if (heroCard != null) {
                item(key = "hero_banner", contentType = "hero_banner") {
                    val heroFocusKey = "hero_${heroCard.mediaKey}"
                    val btnMod = Modifier
                        .then(if (rememberedKey == heroFocusKey) Modifier.focusRequester(resumeStageFocus) else Modifier)
                        .then(if (heroIsFallback) Modifier.focusRequester(stageFallbackFocus) else Modifier)
                        .onFocusChanged { if (it.isFocused) recordFocus(heroFocusKey, true) }

                    FeaturedSpotlightBanner(
                        card = heroCard,
                        sectionSubtitle = section.subtitle,
                        actionLabel = if (section == NavSection.TRAILERS) "🎬 Смотреть трейлер" else "▶ Смотреть",
                        buttonModifier = btnMod,
                        onOpen = { openCardAction(heroCard) }
                    )
                }
            } else {
                item(key = "section_header", contentType = "section_header") {
                    Column {
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = section.title,
                                color = palette.textPrimary,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1
                            )
                            Text(
                                text = section.subtitle,
                                color = palette.textSecondary,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(bottom = 2.dp)
                            )
                        }

                        if (supportsFilters) {
                            Spacer(Modifier.height(5.dp))
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 1.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(
                                    items = presets,
                                    key = { "preset_${it.id}" },
                                    contentType = { "filter_chip" }
                                ) { preset ->
                                    val chipKey = "chip_preset_${preset.id}"
                                    val isSel = selectedPresetId == preset.id
                                    CatalogFilterChip(
                                        text = preset.label,
                                        selected = isSel,
                                        modifier = Modifier
                                            .then(if (rememberedKey == chipKey) Modifier.focusRequester(resumeStageFocus) else Modifier)
                                            .then(if (filterChipIsFallback && isSel) Modifier.focusRequester(stageFallbackFocus) else Modifier)
                                            .onFocusChanged {
                                                if (it.isFocused) recordFocus(chipKey, true)
                                            },
                                        onClick = { vm.selectCatalogPreset(preset.id) }
                                    )
                                }
                            }

                            Spacer(Modifier.height(3.dp))
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 1.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(
                                    items = genres,
                                    key = { "genre_${it.id.ifEmpty { "all" }}" },
                                    contentType = { "filter_chip" }
                                ) { genre ->
                                    val chipKey = "chip_genre_${genre.id.ifEmpty { "all" }}"
                                    val isSel = selectedGenreId == genre.id
                                    CatalogFilterChip(
                                        text = genre.label,
                                        selected = isSel,
                                        modifier = Modifier
                                            .then(if (rememberedKey == chipKey) Modifier.focusRequester(resumeStageFocus) else Modifier)
                                            .onFocusChanged {
                                                if (it.isFocused) recordFocus(chipKey, true)
                                            },
                                        onClick = { vm.selectCatalogGenre(genre.id) }
                                    )
                                }
                            }

                            Spacer(Modifier.height(3.dp))
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 1.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(
                                    items = years,
                                    key = { "year_${it.id.ifEmpty { "all" }}" },
                                    contentType = { "filter_chip" }
                                ) { yearOpt ->
                                    val chipKey = "chip_year_${yearOpt.id.ifEmpty { "all" }}"
                                    val isSel = selectedYearId == yearOpt.id
                                    CatalogFilterChip(
                                        text = yearOpt.label,
                                        selected = isSel,
                                        modifier = Modifier
                                            .then(if (rememberedKey == chipKey) Modifier.focusRequester(resumeStageFocus) else Modifier)
                                            .onFocusChanged {
                                                if (it.isFocused) recordFocus(chipKey, true)
                                            },
                                        onClick = { vm.selectCatalogYear(yearOpt.id) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (isFilteredMode) {
                val activePresetLabel = presets.firstOrNull { it.id == selectedPresetId }?.label.orEmpty()
                val activeGenreLabel = genres.firstOrNull { it.id == selectedGenreId }?.label.orEmpty()
                val activeYearLabel = years.firstOrNull { it.id == selectedYearId }?.label.orEmpty()
                val summaryTitle = buildList {
                    if (selectedPresetId != "all" && activePresetLabel.isNotBlank()) add(activePresetLabel)
                    if (selectedGenreId.isNotBlank() && activeGenreLabel.isNotBlank()) add(activeGenreLabel)
                    if (selectedYearId.isNotBlank() && activeYearLabel.isNotBlank()) add(activeYearLabel)
                }.joinToString("  ·  ").ifBlank { section.title }

                item(key = "filtered_summary_bar", contentType = "filtered_summary") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (filteredCards.isNotEmpty()) "$summaryTitle (${filteredCards.size})" else summaryTitle,
                            color = palette.accentSky,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                        CatalogFilterChip(
                            text = "✕ Сбросить фильтры",
                            selected = false,
                            modifier = Modifier
                                .then(if (rememberedKey == "chip_reset_filters") Modifier.focusRequester(resumeStageFocus) else Modifier)
                                .onFocusChanged {
                                    if (it.isFocused) recordFocus("chip_reset_filters", true)
                                },
                            onClick = { vm.resetCatalogFilters() }
                        )
                    }
                }

                if (isLoadingFiltered && filteredChunks.isEmpty()) {
                    item(key = "filtered_loading", contentType = "filtered_status") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(220.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                LimioAppleProgressPill(width = 160.dp)
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    text = "Подбираем: $summaryTitle…",
                                    color = palette.textSecondary,
                                    fontSize = 13.5.sp
                                )
                            }
                        }
                    }
                } else if (!isLoadingFiltered && filteredChunks.isEmpty()) {
                    item(key = "filtered_empty", contentType = "filtered_status") {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 32.dp)
                        ) {
                            Text(
                                text = "По выбранным фильтрам ничего не найдено",
                                color = palette.textPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(12.dp))
                            LimioActionButton(
                                text = "Показать все подборки",
                                primary = true,
                                onClick = { vm.resetCatalogFilters() }
                            )
                        }
                    }
                } else {
                    itemsIndexed(
                        items = filteredChunks,
                        key = { rIdx, chunk -> "fgrid_${rIdx}_${chunk.first().mediaKey}" },
                        contentType = { _, _ -> "filtered_grid_row" }
                    ) { chunkIdx, rowCards ->
                        val isTopGridRow = chunkIdx == 0
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            rowCards.forEachIndexed { colIdx, card ->
                                val itemKey = "flt_${card.mediaKey}"
                                val isFallbackCard = chunkIdx == fallbackFilteredChunkIndex && colIdx == 0
                                val clickCb = remember(card.mediaKey, openCardAction) { { openCardAction(card) } }
                                PosterMediaCard(
                                    card = card,
                                    width = gridCardWidth,
                                    modifier = Modifier
                                        .then(if (rememberedKey == itemKey) Modifier.focusRequester(resumeStageFocus) else Modifier)
                                        .then(if (isFallbackCard) Modifier.focusRequester(stageFallbackFocus) else Modifier)
                                        .onFocusChanged {
                                            if (it.isFocused) {
                                                recordFocus(itemKey, isTopGridRow)
                                            }
                                        },
                                    onClick = clickCb
                                )
                            }
                        }
                    }
                }
            } else {
                if (hasHistoryRow) {
                    item(key = "continue_watching_row", contentType = "history_shelf") {
                        val fallbackHistIdx = if (historyIsFallback) {
                            historyRowState.firstVisibleItemIndex.coerceIn(0, historyItems.lastIndex)
                        } else -1
                        val isTopWhenNoHero = heroCard == null
                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = "Продолжить просмотр",
                                    color = palette.accentSky,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "· удерживайте OK на карточке, чтобы удалить",
                                    color = palette.textMuted,
                                    fontSize = 12.sp
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            LazyRow(
                                state = historyRowState,
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                itemsIndexed(
                                    items = historyItems,
                                    key = { _, it -> it.mediaKey },
                                    contentType = { _, _ -> "continue_card" }
                                ) { idx, entry ->
                                    val itemKey = "hist_${entry.mediaKey}"
                                    val cardMod = Modifier
                                        .then(if (rememberedKey == itemKey) Modifier.focusRequester(resumeStageFocus) else Modifier)
                                        .then(if (historyIsFallback && idx == fallbackHistIdx) Modifier.focusRequester(stageFallbackFocus) else Modifier)
                                        .onFocusChanged {
                                            if (it.isFocused) {
                                                recordFocus(itemKey, isTopWhenNoHero)
                                            }
                                        }

                                    ContinueWatchingCard(
                                        entry = entry,
                                        modifier = cardMod,
                                        onLongClick = { onManageHistoryEntry(entry) },
                                        onClick = { vm.openDetails(entry.mediaType, entry.id) }
                                    )
                                }
                            }
                        }
                    }
                }

                itemsIndexed(
                    items = rows,
                    key = { _, row -> row.id },
                    contentType = { _, _ -> if (section == NavSection.TRAILERS) "trailer_shelf" else "poster_shelf" }
                ) { rowIndex, row ->
                    val isFallbackRow = needsFallbackAnchor && rowIndex == fallbackCatalogRowIndex && row.items.isNotEmpty()
                    val rowRevealsPageHeader = heroCard == null && !hasHistoryRow && rowIndex == 0
                    val savedScroll = remember(section, row.id) { vm.getShelfScroll(section, row.id) }
                    val onSaveShelfScroll: (Int, Int) -> Unit = remember(vm, section, row.id) {
                        { idx, off -> vm.saveShelfScroll(section, row.id, idx, off) }
                    }

                    CatalogShelfRow(
                        row = row,
                        sectionName = section.name,
                        isTrailers = section == NavSection.TRAILERS,
                        savedFirstIndex = savedScroll.first,
                        savedScrollOffset = savedScroll.second,
                        rememberedKey = rememberedKey,
                        isFallbackRow = isFallbackRow,
                        rowRevealsPageHeader = rowRevealsPageHeader,
                        resumeStageFocus = resumeStageFocus,
                        stageFallbackFocus = stageFallbackFocus,
                        onSaveScroll = onSaveShelfScroll,
                        onRecordFocus = recordFocus,
                        onOpenCard = openCardAction,
                        onOpenAll = row.openSection?.let { targetSec ->
                            {
                                vm.openCatalogList(
                                    section = targetSec,
                                    presetId = row.openPresetId,
                                    genreId = row.openGenreId
                                )
                            }
                        }
                    )
                }

                // Kinopoisk-style visual Genre Preview Cards at the bottom of Home / Movies / Series / Animation
                if (genrePreviewTiles.isNotEmpty() && rows.isNotEmpty()) {
                    item(key = "genre_preview_shelf_${section.name}", contentType = "genre_preview_shelf") {
                        val shelfTitle = when (section) {
                            NavSection.MOVIES -> "Фильмы по жанрам"
                            NavSection.SERIES -> "Сериалы по жанрам"
                            NavSection.DORAMAS -> "Дорамы по странам и жанрам"
                            NavSection.ANIMATION -> "Категории анимации"
                            else -> "Выбрать по жанру"
                        }
                        val allLoadedCards = remember(rows) { rows.flatMap { it.items } }
                        GenrePreviewShelf(
                            title = shelfTitle,
                            tiles = genrePreviewTiles,
                            backdropCandidates = allLoadedCards,
                            rememberedKey = rememberedKey,
                            resumeStageFocus = resumeStageFocus,
                            onRecordFocus = recordFocus,
                            onSelectTile = { tile ->
                                val targetSection = when {
                                    section != NavSection.HOME -> section
                                    tile.id == "g_tv_doramas" -> NavSection.DORAMAS
                                    tile.id.startsWith("g_tv_") -> NavSection.SERIES
                                    else -> NavSection.MOVIES
                                }
                                val targetPreset = if (tile.id == "g_tv_doramas" && targetSection == NavSection.DORAMAS) {
                                    "all"
                                } else tile.presetId
                                vm.openCatalogList(
                                    section = targetSection,
                                    presetId = targetPreset,
                                    genreId = tile.genreId
                                )
                            }
                        )
                    }
                }
            }
        }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GenrePreviewShelf(
    title: String,
    tiles: List<com.k1romusic.limio.model.GenrePreviewTile>,
    backdropCandidates: List<MediaCard>,
    rememberedKey: String,
    resumeStageFocus: FocusRequester,
    onRecordFocus: (String, Boolean) -> Unit,
    onSelectTile: (com.k1romusic.limio.model.GenrePreviewTile) -> Unit
) {
    val palette = LocalGlassPalette.current
    val tileBackdrops = remember(tiles, backdropCandidates) {
        val usedUrls = HashSet<String>()
        tiles.associate { tile ->
            val wantedInt = tile.genreId.toIntOrNull()
            val matched = backdropCandidates.firstOrNull { card ->
                card.backdropUrl.isNotBlank() &&
                    !usedUrls.contains(card.backdropUrl) &&
                    (wantedInt == null || card.genreIds.contains(wantedInt))
            } ?: backdropCandidates.firstOrNull { card ->
                card.backdropUrl.isNotBlank() && !usedUrls.contains(card.backdropUrl)
            }
            val url = matched?.backdropUrl.orEmpty()
            if (url.isNotBlank()) usedUrls.add(url)
            tile.id to url
        }
    }

    Column {
        Text(
            text = title,
            color = palette.textPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(8.dp))
        CompositionLocalProvider(LocalBringIntoViewSpec provides CalmTvBringIntoViewSpec) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.focusRestorer()
            ) {
                items(
                    items = tiles,
                    key = { it.id },
                    contentType = { "genre_preview_card" }
                ) { tile ->
                    val itemKey = "gtile_${tile.id}"
                    GenrePreviewCard(
                        tile = tile,
                        backdropUrl = tileBackdrops[tile.id].orEmpty(),
                        modifier = Modifier
                            .then(if (rememberedKey == itemKey) Modifier.focusRequester(resumeStageFocus) else Modifier)
                            .onFocusChanged { if (it.isFocused) onRecordFocus(itemKey, false) },
                        onClick = { onSelectTile(tile) }
                    )
                }
            }
        }
    }
}

@Composable
private fun GenrePreviewCard(
    tile: com.k1romusic.limio.model.GenrePreviewTile,
    backdropUrl: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    var focused by remember { mutableStateOf(false) }
    val scaleState = rememberFluidFocusScale(focused, focusedScale = 1.045f)
    val shape = RoundedCornerShape(16.dp)
    val accent = Color(tile.accentHex)

    Box(
        modifier = modifier
            .width(204.dp)
            .height(110.dp)
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(accent.copy(alpha = 0.92f), Color(0xFF0A0E17))
                )
            )
            .border(
                width = if (focused) 2.2.dp else 1.dp,
                color = if (focused) palette.focusBorder else palette.glassSubtleBorder,
                shape = shape
            )
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick)
    ) {
        if (backdropUrl.isNotBlank()) {
            LimioRemoteImage(
                url = backdropUrl,
                contentDescription = tile.label,
                contentScale = ContentScale.Crop,
                maxPixelDim = 640,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = if (focused) 0.62f else 0.48f }
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            accent.copy(alpha = 0.28f),
                            Color(0xDD060910)
                        )
                    )
                )
        )
        Column(
            verticalArrangement = Arrangement.Bottom,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Text(
                text = tile.label,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = tile.subtitle,
                color = if (focused) palette.accentSky else Color(0xCCCBD5E1),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CatalogShelfRow(
    row: com.k1romusic.limio.model.CatalogRow,
    sectionName: String,
    isTrailers: Boolean,
    savedFirstIndex: Int,
    savedScrollOffset: Int,
    rememberedKey: String,
    isFallbackRow: Boolean,
    rowRevealsPageHeader: Boolean,
    resumeStageFocus: FocusRequester,
    stageFallbackFocus: FocusRequester,
    onSaveScroll: (Int, Int) -> Unit,
    onRecordFocus: (String, Boolean) -> Unit,
    onOpenCard: (MediaCard) -> Unit,
    onOpenAll: (() -> Unit)? = null
) {
    val palette = LocalGlassPalette.current
    val rowState = rememberSaveable(sectionName, row.id, saver = LazyListState.Saver) {
        LazyListState(savedFirstIndex, savedScrollOffset)
    }
    DisposableEffect(sectionName, row.id, rowState) {
        onDispose {
            onSaveScroll(rowState.firstVisibleItemIndex, rowState.firstVisibleItemScrollOffset)
        }
    }
    val fallbackCardIdx = if (isFallbackRow) {
        rowState.firstVisibleItemIndex.coerceIn(0, (row.items.size - 1).coerceAtLeast(0))
    } else -1

    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = row.title,
                color = palette.textPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (onOpenAll != null) {
                val allBtnKey = "openall_${row.id}"
                CatalogFilterChip(
                    text = "Все →",
                    selected = false,
                    modifier = Modifier
                        .then(if (rememberedKey == allBtnKey) Modifier.focusRequester(resumeStageFocus) else Modifier)
                        .onFocusChanged { if (it.isFocused) onRecordFocus(allBtnKey, rowRevealsPageHeader) },
                    onClick = onOpenAll
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        CompositionLocalProvider(LocalBringIntoViewSpec provides CalmTvBringIntoViewSpec) {
            LazyRow(
                state = rowState,
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.focusRestorer()
            ) {
                itemsIndexed(
                    items = row.items,
                    key = { _, it -> "${row.id}_${it.mediaKey}" },
                    contentType = { _, _ -> if (isTrailers) "widescreen_trailer_card" else "poster_card" }
                ) { cardIdx, card ->
                    val itemKey = "${row.id}_${card.mediaKey}"
                    val onClickCard = remember(card.mediaKey, onOpenCard) { { onOpenCard(card) } }
                    val anchorMod = Modifier
                        .then(if (rememberedKey == itemKey) Modifier.focusRequester(resumeStageFocus) else Modifier)
                        .then(if (isFallbackRow && cardIdx == fallbackCardIdx) Modifier.focusRequester(stageFallbackFocus) else Modifier)
                        .onFocusChanged {
                            if (it.isFocused) {
                                onRecordFocus(itemKey, rowRevealsPageHeader)
                            }
                        }

                    if (isTrailers) {
                        WidescreenTrailerMediaCard(
                            card = card,
                            modifier = anchorMod,
                            onClick = onClickCard
                        )
                    } else {
                        PosterMediaCard(
                            card = card,
                            modifier = anchorMod,
                            onClick = onClickCard
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FeaturedSpotlightBanner(
    card: MediaCard,
    sectionSubtitle: String,
    actionLabel: String = "▶ Смотреть",
    buttonModifier: Modifier = Modifier,
    onOpen: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val shape = RoundedCornerShape(22.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(218.dp)
            .clip(shape)
            .border(1.dp, palette.glassBorderBrush, shape)
    ) {
        LimioRemoteImage(
            url = card.backdropUrl,
            contentDescription = card.title,
            contentScale = ContentScale.Crop,
            maxPixelDim = 1280,
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.horizontalGradient(colors = palette.heroScrimH))
        )
        Column(
            verticalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(0.72f)
                .padding(horizontal = 24.dp, vertical = 20.dp)
        ) {
            Text(
                text = sectionSubtitle.uppercase(Locale.ROOT),
                color = palette.accentSky,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp
            )
            Column {
                Text(
                    text = card.title,
                    color = palette.textPrimary,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (card.overview.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = card.overview,
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(12.dp))
                LimioActionButton(
                    text = actionLabel,
                    primary = true,
                    modifier = buttonModifier,
                    onClick = onOpen
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SearchPane(
    vm: LimioViewModel,
    stageFallbackFocus: FocusRequester,
    resumeStageFocus: FocusRequester,
    curtainOpen: Boolean = false,
    anyModalOpen: Boolean = false,
    onVoiceListeningChanged: (Boolean) -> Unit = {}
) {
    val palette = LocalGlassPalette.current
    val context = LocalContext.current
    val view = LocalView.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val query by vm.searchQuery.collectAsStateWithLifecycle()
    val searchMediaType by vm.searchMediaType.collectAsStateWithLifecycle()
    val searchGenreId by vm.searchGenreId.collectAsStateWithLifecycle()
    val searchYearId by vm.searchYearId.collectAsStateWithLifecycle()
    val results by vm.searchResults.collectAsStateWithLifecycle()
    val isSearching by vm.isSearching.collectAsStateWithLifecycle()
    val mediaTypes = remember { CatalogFilterCatalog.searchMediaTypes() }
    val searchGenres = remember { CatalogFilterCatalog.searchGenres() }
    val searchYears = remember { CatalogFilterCatalog.years() }
    val hasSearchFilters = searchMediaType.isNotBlank() || searchGenreId.isNotBlank() || searchYearId.isNotBlank()
    var voiceStatusHint by remember { mutableStateOf("") }
    var isVoiceListening by remember { mutableStateOf(false) }
    var liveVoicePartial by remember { mutableStateOf("") }
    var speechRecognizerRef by remember { mutableStateOf<SpeechRecognizer?>(null) }
    val searchInteractionSource = remember { MutableInteractionSource() }

    val gridCacheWindow = remember { LazyLayoutCacheWindow(aheadFraction = 0.85f, behindFraction = 0.5f) }
    val gridState = rememberLazyGridState(cacheWindow = gridCacheWindow)
    val searchFieldFocus = remember { FocusRequester() }
    val firstSearchResultFocus = remember { FocusRequester() }
    val micBtnFocus = remember { FocusRequester() }
    val voiceStopFocus = remember { FocusRequester() }
    var hadVoiceOverlayFocus by remember { mutableStateOf(false) }

    fun showSystemKeyboard() {
        runCatching { searchFieldFocus.requestFocus() }
        keyboardController?.show()
        runCatching {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    LaunchedEffect(searchInteractionSource) {
        searchInteractionSource.interactions.collect { interaction ->
            if (interaction is PressInteraction.Release) {
                showSystemKeyboard()
            }
        }
    }
    var rememberedKey by remember {
        mutableStateOf(vm.getRememberedBrowseFocusKey(NavSection.SEARCH))
    }

    LaunchedEffect(curtainOpen) {
        if (curtainOpen) {
            delay(200L)
            val latest = vm.getRememberedBrowseFocusKey(NavSection.SEARCH)
            if (latest.isNotBlank() && latest != rememberedKey) {
                rememberedKey = latest
            }
        }
    }

    fun recordFocus(itemKey: String) {
        // Update ViewModel directly (ZERO full-grid recomposition on every D-Pad move!)
        vm.rememberBrowseFocusKey(NavSection.SEARCH, itemKey)
    }

    fun stopInlineVoice() {
        runCatching { speechRecognizerRef?.stopListening() }
        runCatching { speechRecognizerRef?.cancel() }
        runCatching { speechRecognizerRef?.destroy() }
        speechRecognizerRef = null
        isVoiceListening = false
        liveVoicePartial = ""
    }

    val searchLifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(searchLifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                stopInlineVoice()
            }
        }
        searchLifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            searchLifecycleOwner.lifecycle.removeObserver(obs)
            stopInlineVoice()
            onVoiceListeningChanged(false)
        }
    }

    LaunchedEffect(anyModalOpen, curtainOpen) {
        if ((anyModalOpen || curtainOpen) && isVoiceListening) {
            stopInlineVoice()
        }
    }

    BackHandler(enabled = isVoiceListening && !anyModalOpen && !curtainOpen) {
        stopInlineVoice()
    }

    val voiceFallbackLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                .orEmpty()
            if (spoken.isNotBlank()) {
                voiceStatusHint = ""
                vm.updateSearchQuery(spoken)
            }
        }
    }

    fun launchSystemVoiceFallback() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Произнесите название фильма или сериала")
        }
        runCatching {
            voiceFallbackLauncher.launch(intent)
        }.onFailure {
            voiceStatusHint = "Голосовой сервис Google недоступен на этом устройстве — используйте клавиатуру."
        }
    }

    LaunchedEffect(isVoiceListening) {
        onVoiceListeningChanged(isVoiceListening)
        if (isVoiceListening) {
            hadVoiceOverlayFocus = true
            withFrameNanos { }
            runCatching { voiceStopFocus.requestFocus() }
        } else if (hadVoiceOverlayFocus) {
            hadVoiceOverlayFocus = false
            withFrameNanos { }
            runCatching { micBtnFocus.requestFocus() }
        }
    }

    fun startInlineVoiceRecognition() {
        val wasListening = isVoiceListening
        if (wasListening || speechRecognizerRef != null) {
            stopInlineVoice()
            if (wasListening) return
        }
        voiceStatusHint = ""
        keyboardController?.hide()

        val canUseInline = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)
        if (!canUseInline) {
            launchSystemVoiceFallback()
            return
        }

        val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
        if (sr == null) {
            launchSystemVoiceFallback()
            return
        }
        speechRecognizerRef = sr
        isVoiceListening = true
        liveVoicePartial = ""

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (speechRecognizerRef !== sr) return
                isVoiceListening = true
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                if (speechRecognizerRef !== sr) return
                stopInlineVoice()
                if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    voiceStatusHint = "Не расслышал — нажмите на микрофон и повторите."
                } else {
                    launchSystemVoiceFallback()
                }
            }
            override fun onResults(resultsBundle: Bundle?) {
                if (speechRecognizerRef !== sr) return
                val spoken = resultsBundle
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                stopInlineVoice()
                if (spoken.isNotBlank()) {
                    voiceStatusHint = ""
                    vm.updateSearchQuery(spoken)
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                if (speechRecognizerRef !== sr) return
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                if (partial.isNotBlank()) {
                    liveVoicePartial = partial
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val listenIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching {
            sr.startListening(listenIntent)
        }.onFailure {
            stopInlineVoice()
            launchSystemVoiceFallback()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startInlineVoiceRecognition()
        } else {
            launchSystemVoiceFallback()
        }
    }

    fun onMicPressed() {
        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (hasPerm) {
            startInlineVoiceRecognition()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .focusProperties { canFocus = !isVoiceListening }
                .padding(start = 40.dp, end = 40.dp, top = 20.dp, bottom = 20.dp)
        ) {
            // Zona-style clean top Search Bar: [ 🎤 ]  [ 🔍 Поиск... ✕ ] (always opens Android system keyboard on click/OK!)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                // Circular Zona-style Mic button — click and speak immediately!
                var micFocused by remember { mutableStateOf(false) }
                val micScale = rememberFluidFocusScale(micFocused, focusedScale = 1.08f)
                Surface(
                    color = when {
                        isVoiceListening -> Color(0xFFEF4444)
                        micFocused -> palette.focusFill
                        else -> Color(0xFF0284C7)
                    },
                    shape = CircleShape,
                    border = BorderStroke(
                        width = if (micFocused || isVoiceListening) 2.2.dp else 1.dp,
                        color = if (micFocused) palette.focusBorder else palette.accentSky.copy(alpha = 0.7f)
                    ),
                    modifier = Modifier
                        .size(50.dp)
                        .graphicsLayer {
                            val s = micScale.value
                            scaleX = s
                            scaleY = s
                        }
                        .then(if (rememberedKey == "search_voice") Modifier.focusRequester(resumeStageFocus) else Modifier)
                        .focusRequester(stageFallbackFocus)
                        .focusRequester(micBtnFocus)
                        .onFocusChanged {
                            micFocused = it.isFocused
                            if (it.isFocused) recordFocus("search_voice")
                        }
                        .tvClickable(onClick = { onMicPressed() })
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = "Голосовой поиск",
                            tint = if (micFocused && !isVoiceListening) palette.focusText else Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                // Rounded Pill Search Input — always opens native Android system keyboard on click/OK/Enter!
                var searchFieldSelfFocused by remember { mutableStateOf(false) }
                OutlinedTextField(
                    value = query,
                    onValueChange = { vm.updateSearchQuery(it) },
                    interactionSource = searchInteractionSource,
                    placeholder = {
                        Text(
                            text = "Поиск фильма, сериала или актёра…",
                            color = palette.textMuted
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = palette.textSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    trailingIcon = if (query.isNotBlank()) {
                        {
                            Surface(
                                color = Color.Transparent,
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(34.dp)
                                    .tvClickable(onClick = { vm.updateSearchQuery("") })
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Очистить",
                                        tint = palette.textSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    } else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            keyboardController?.hide()
                            if (results.isNotEmpty()) {
                                runCatching { firstSearchResultFocus.requestFocus() }
                            }
                        }
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary,
                        focusedBorderColor = palette.accentSky,
                        unfocusedBorderColor = palette.glassSubtleBorder,
                        cursorColor = palette.accentSky,
                        focusedContainerColor = palette.cardPlaceholder.copy(alpha = 0.78f),
                        unfocusedContainerColor = palette.cardPlaceholder.copy(alpha = 0.52f)
                    ),
                    shape = RoundedCornerShape(26.dp),
                    modifier = Modifier
                        .weight(1f)
                        .then(if (rememberedKey == "search_input") Modifier.focusRequester(resumeStageFocus) else Modifier)
                        .focusRequester(searchFieldFocus)
                        .onFocusChanged {
                            searchFieldSelfFocused = it.isFocused
                            if (it.isFocused) recordFocus("search_input")
                        }
                        .onPreviewKeyEvent { ev ->
                            val code = ev.nativeKeyEvent.keyCode
                            val isConfirmKey = code == AndroidKeyEvent.KEYCODE_DPAD_CENTER ||
                                code == AndroidKeyEvent.KEYCODE_ENTER ||
                                code == AndroidKeyEvent.KEYCODE_NUMPAD_ENTER ||
                                code == AndroidKeyEvent.KEYCODE_BUTTON_A
                            if (searchFieldSelfFocused && isConfirmKey && ev.nativeKeyEvent.repeatCount == 0) {
                                if (ev.nativeKeyEvent.action == AndroidKeyEvent.ACTION_UP) {
                                    showSystemKeyboard()
                                }
                                // Consume ENTER/NUMPAD_ENTER/BUTTON_A so Compose doesn't prematurely submit search instead of opening IME;
                                // let DPAD_CENTER fall through after triggering showSystemKeyboard so native IME connection opens immediately.
                                code != AndroidKeyEvent.KEYCODE_DPAD_CENTER
                            } else {
                                false
                            }
                        }
                )
            }

            if (voiceStatusHint.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(text = voiceStatusHint, color = palette.accentSky, fontSize = 12.sp)
            }

            // Zona / Kinopoisk-style Search Filters: Type + Year + Genre (works both standalone and with query!)
            Spacer(Modifier.height(10.dp))
            LazyRow(
                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 1.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(
                    items = mediaTypes,
                    key = { "stype_${it.id.ifEmpty { "all" }}" },
                    contentType = { "search_filter_chip" }
                ) { typeOpt ->
                    val chipKey = "s_type_${typeOpt.id.ifEmpty { "all" }}"
                    CatalogFilterChip(
                        text = typeOpt.label,
                        selected = searchMediaType == typeOpt.id,
                        modifier = Modifier
                            .then(if (rememberedKey == chipKey) Modifier.focusRequester(resumeStageFocus) else Modifier)
                            .onFocusChanged { if (it.isFocused) recordFocus(chipKey) },
                        onClick = { vm.updateSearchMediaType(typeOpt.id) }
                    )
                }
                items(
                    items = searchYears,
                    key = { "syear_${it.id.ifEmpty { "all" }}" },
                    contentType = { "search_filter_chip" }
                ) { yearOpt ->
                    val chipKey = "s_year_${yearOpt.id.ifEmpty { "all" }}"
                    CatalogFilterChip(
                        text = yearOpt.label,
                        selected = searchYearId == yearOpt.id,
                        modifier = Modifier
                            .then(if (rememberedKey == chipKey) Modifier.focusRequester(resumeStageFocus) else Modifier)
                            .onFocusChanged { if (it.isFocused) recordFocus(chipKey) },
                        onClick = { vm.updateSearchYear(yearOpt.id) }
                    )
                }
                if (hasSearchFilters) {
                    item(key = "sfilter_reset", contentType = "search_filter_chip") {
                        CatalogFilterChip(
                            text = "✕ Сбросить",
                            selected = false,
                            onClick = { vm.resetSearchFilters() }
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            LazyRow(
                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 1.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(
                    items = searchGenres,
                    key = { "sgenre_${it.id.ifEmpty { "all" }}" },
                    contentType = { "search_filter_chip" }
                ) { genreOpt ->
                    val chipKey = "s_genre_${genreOpt.id.ifEmpty { "all" }}"
                    CatalogFilterChip(
                        text = genreOpt.label,
                        selected = searchGenreId == genreOpt.id,
                        modifier = Modifier
                            .then(if (rememberedKey == chipKey) Modifier.focusRequester(resumeStageFocus) else Modifier)
                            .onPreviewKeyEvent { ev ->
                                if (ev.nativeKeyEvent.action == AndroidKeyEvent.ACTION_DOWN &&
                                    ev.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_DOWN &&
                                    results.isNotEmpty() && !isSearching
                                ) {
                                    runCatching { firstSearchResultFocus.requestFocus() }
                                    true
                                } else false
                            }
                            .onFocusChanged { if (it.isFocused) recordFocus(chipKey) },
                        onClick = { vm.updateSearchGenre(genreOpt.id) }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            if (isSearching) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = palette.accentSky)
                }
            } else if (results.isNotEmpty()) {
                CompositionLocalProvider(LocalBringIntoViewSpec provides SmoothVerticalCatalogBringIntoViewSpec) {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Adaptive(minSize = 144.dp),
                        contentPadding = PaddingValues(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        gridItemsIndexed(
                            items = results,
                            key = { _, it -> it.mediaKey },
                            contentType = { _, _ -> "poster_card" }
                        ) { idx, card ->
                            val itemKey = "sr_${card.mediaKey}"
                            PosterMediaCard(
                                card = card,
                                modifier = Modifier
                                    .then(if (idx == 0) Modifier.focusRequester(firstSearchResultFocus) else Modifier)
                                    .then(if (rememberedKey == itemKey) Modifier.focusRequester(resumeStageFocus) else Modifier)
                                    .onFocusChanged { if (it.isFocused) recordFocus(itemKey) },
                                onClick = { vm.openDetails(card.mediaType, card.id, card) }
                            )
                        }
                    }
                }
            } else if (query.trim().length >= 2 || hasSearchFilters) {
                Text(
                    text = if (query.trim().length >= 2) {
                        "Ничего не найдено по запросу «$query» с выбранными фильтрами."
                    } else {
                        "По выбранным фильтрам ничего не найдено — попробуйте изменить год или жанр."
                    },
                    color = palette.textSecondary,
                    fontSize = 15.sp
                )
            } else {
                Text(
                    text = "Нажмите на микрофон слева и говорите, откройте строку поиска или выберите жанр и год выше.",
                    color = palette.textMuted,
                    fontSize = 14.sp
                )
            }
        }

        // Zona-style centered floating Blue Microphone overlay while inline speech recognition is active!
        if (isVoiceListening) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xB804070E))
                    .pointerInput(Unit) { detectTapGestures { stopInlineVoice() } }
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.focusGroup()
                ) {
                    var stopFocused by remember { mutableStateOf(false) }
                    Surface(
                        color = if (stopFocused) Color(0xFF0EA5E9) else Color(0xFF0284C7),
                        shape = CircleShape,
                        border = BorderStroke(
                            width = if (stopFocused) 4.dp else 2.5.dp,
                            color = if (stopFocused) palette.focusBorder else palette.accentSky.copy(alpha = 0.65f)
                        ),
                        modifier = Modifier
                            .size(92.dp)
                            .focusProperties {
                                left = voiceStopFocus
                                right = voiceStopFocus
                                up = voiceStopFocus
                                down = voiceStopFocus
                            }
                            .focusRequester(voiceStopFocus)
                            .onFocusChanged { stopFocused = it.isFocused }
                            .tvClickable(onClick = { stopInlineVoice() })
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                            Icon(
                                imageVector = Icons.Rounded.Mic,
                                contentDescription = "Слушаю",
                                tint = Color.White,
                                modifier = Modifier.size(44.dp)
                            )
                        }
                    }
                    Text(
                        text = if (liveVoicePartial.isNotBlank()) "«$liveVoicePartial»" else "Говорите… назовите фильм или сериал",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "Нажмите OK или «Назад», чтобы остановить",
                        color = Color(0xB3CBD5E1),
                        fontSize = 12.5.sp
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LiveTvPane(
    vm: LimioViewModel,
    stageFallbackFocus: FocusRequester,
    resumeStageFocus: FocusRequester,
    curtainOpen: Boolean = false,
    needsFallbackAnchor: Boolean = true
) {
    val palette = LocalGlassPalette.current
    val channels by vm.tvChannels.collectAsStateWithLifecycle()
    val isLoading by vm.isLoadingTv.collectAsStateWithLifecycle()
    var selectedCategory by remember { mutableStateOf("Все") }
    val tvCacheWindow = remember { LazyLayoutCacheWindow(aheadFraction = 0.85f, behindFraction = 0.45f) }
    val listState = rememberLazyListState(cacheWindow = tvCacheWindow)
    val scope = rememberCoroutineScope()
    val activeCategoryFocus = remember { FocusRequester() }
    val firstChannelFocus = remember { FocusRequester() }
    var topChipsFocused by remember { mutableStateOf(false) }
    var topChipsTick by remember { mutableIntStateOf(0) }
    var rememberedKey by remember {
        mutableStateOf(vm.getRememberedBrowseFocusKey(NavSection.LIVE_TV))
    }

    LaunchedEffect(curtainOpen) {
        if (curtainOpen) {
            delay(200L)
            val latest = vm.getRememberedBrowseFocusKey(NavSection.LIVE_TV)
            if (latest.isNotBlank() && latest != rememberedKey) {
                rememberedKey = latest
            }
        }
    }

    LaunchedEffect(topChipsFocused, topChipsTick) {
        if (topChipsFocused) {
            withFrameNanos { }
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                listState.animateScrollToItem(0, 0)
            }
        }
    }

    fun recordFocus(itemKey: String, isTopChip: Boolean = false) {
        // Update ViewModel map directly (ZERO full channel-list recomposition on every UP/DOWN step!)
        vm.rememberBrowseFocusKey(NavSection.LIVE_TV, itemKey)
        if (topChipsFocused != isTopChip) {
            topChipsFocused = isTopChip
        }
        if (isTopChip) topChipsTick++
    }

    val categories = remember(channels) {
        listOf("Все") + channels.map { it.category }.distinct()
    }
    LaunchedEffect(categories) {
        if (selectedCategory !in categories) selectedCategory = "Все"
    }
    val effectiveCategory = if (selectedCategory in categories) selectedCategory else "Все"
    val filtered = remember(channels, effectiveCategory) {
        if (effectiveCategory == "Все") channels
        else channels.filter { it.category == effectiveCategory }
    }

    if (isLoading && channels.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 40.dp, vertical = 26.dp),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = palette.accentSky)
        }
        return
    }

    if (!isLoading && filtered.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 40.dp, end = 40.dp, top = 26.dp, bottom = 24.dp)
        ) {
            Text(
                text = "ТВ-каналы · Прямой эфир и телепрограмма",
                color = palette.textPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Список каналов сейчас недоступен",
                        color = palette.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(12.dp))
                    LimioActionButton(
                        text = "Обновить список каналов",
                        primary = true,
                        modifier = Modifier.focusRequester(stageFallbackFocus),
                        onClick = { vm.reloadLiveTvChannels() }
                    )
                }
            }
        }
        return
    }

    // Item 0 in LazyColumn is tv_header; items 1..N are filtered channels (read firstVisibleItemIndex ONLY when unfocused!)
    val fallbackChannelIdx by remember(needsFallbackAnchor, filtered.size) {
        derivedStateOf {
            if (needsFallbackAnchor && filtered.isNotEmpty()) {
                (listState.firstVisibleItemIndex - 1).coerceIn(0, filtered.lastIndex)
            } else 0
        }
    }

    CompositionLocalProvider(LocalBringIntoViewSpec provides SmoothVerticalCatalogBringIntoViewSpec) {
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = 40.dp, end = 40.dp, top = 26.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "tv_header", contentType = "tv_header") {
            Column {
                Text(
                    text = "ТВ-каналы · Прямой эфир и телепрограмма",
                    color = palette.textPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                if (categories.size > 1) {
                    Spacer(Modifier.height(12.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(
                            items = categories,
                            key = { it },
                            contentType = { "tv_category_chip" }
                        ) { cat ->
                            val catKey = "cat_$cat"
                            val isSelectedCat = selectedCategory == cat
                            LimioActionButton(
                                text = cat,
                                selected = isSelectedCat,
                                modifier = Modifier
                                    .then(if (isSelectedCat) Modifier.focusRequester(activeCategoryFocus) else Modifier)
                                    .then(if (rememberedKey == catKey) Modifier.focusRequester(resumeStageFocus) else Modifier)
                                    .onFocusChanged { if (it.isFocused) recordFocus(catKey, isTopChip = true) }
                                    .onPreviewKeyEvent { ev ->
                                        if (ev.nativeKeyEvent.action == AndroidKeyEvent.ACTION_DOWN &&
                                            ev.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_DOWN &&
                                            filtered.isNotEmpty()
                                        ) {
                                            scope.launch {
                                                if (listState.firstVisibleItemIndex > 1) {
                                                    listState.scrollToItem(0, 0)
                                                    withFrameNanos { }
                                                }
                                                runCatching { firstChannelFocus.requestFocus() }
                                            }
                                            true
                                        } else {
                                            false
                                        }
                                    },
                                onClick = { selectedCategory = cat }
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }

        itemsIndexed(
            items = filtered,
            key = { _, it -> it.id },
            contentType = { _, _ -> "tv_channel_row" }
        ) { idx, ch ->
            val chKey = "ch_${ch.id}"
            TvChannelRow(
                channel = ch,
                modifier = Modifier
                    .then(if (idx == 0) Modifier.focusRequester(firstChannelFocus) else Modifier)
                    .then(if (needsFallbackAnchor && idx == fallbackChannelIdx) Modifier.focusRequester(stageFallbackFocus) else Modifier)
                    .then(if (rememberedKey == chKey) Modifier.focusRequester(resumeStageFocus) else Modifier)
                    .onFocusChanged { if (it.isFocused) recordFocus(chKey, isTopChip = false) }
                    .onPreviewKeyEvent { ev ->
                        if (idx == 0 &&
                            categories.size > 1 &&
                            ev.nativeKeyEvent.action == AndroidKeyEvent.ACTION_DOWN &&
                            ev.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_UP
                        ) {
                            scope.launch {
                                listState.animateScrollToItem(0, 0)
                                withFrameNanos { }
                                runCatching { activeCategoryFocus.requestFocus() }
                            }
                            true
                        } else {
                            false
                        }
                    },
                onClick = { vm.playTvChannel(ch) }
            )
        }
    }
    }
}

private val TvRowShape = RoundedCornerShape(16.dp)
private val TvLogoShape = RoundedCornerShape(8.dp)
private val TvTimeFormatter = ThreadLocal.withInitial { SimpleDateFormat("HH:mm", Locale.getDefault()) }

@Composable
private fun TvChannelRow(
    channel: TvChannel,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    var focused by remember { mutableStateOf(false) }
    val scaleState = rememberFluidFocusScale(focused, focusedScale = 1.018f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
                shape = TvRowShape
                clip = true
            }
            .drawBehind {
                val cr = CornerRadius(16.dp.toPx(), 16.dp.toPx())
                if (focused) {
                    drawRoundRect(color = palette.focusFill, cornerRadius = cr)
                    drawRoundRect(color = palette.focusBorder, cornerRadius = cr, style = Stroke(width = 2.dp.toPx()))
                } else {
                    drawRoundRect(brush = palette.glassCardFill, cornerRadius = cr)
                    drawRoundRect(brush = palette.glassBorderBrush, cornerRadius = cr, style = Stroke(width = 1.dp.toPx()))
                }
            }
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            if (channel.logoUrl.isNotBlank()) {
                LimioRemoteImage(
                    url = channel.logoUrl,
                    contentDescription = channel.name,
                    contentScale = ContentScale.Fit,
                    maxPixelDim = 160,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(TvLogoShape)
                )
                Spacer(Modifier.width(14.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = channel.name,
                        color = if (focused) palette.focusText else palette.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = channel.category,
                        color = if (focused) palette.focusText.copy(alpha = 0.7f) else palette.accentSky,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                val cur = channel.currentProgram
                if (cur != null) {
                    val range = remember(cur.startEpochMs, cur.stopEpochMs) {
                        val fmt = TvTimeFormatter.get() ?: SimpleDateFormat("HH:mm", Locale.getDefault())
                        "${fmt.format(Date(cur.startEpochMs))}–${fmt.format(Date(cur.stopEpochMs))}"
                    }
                    Text(
                        text = "Сейчас ($range): ${cur.title}",
                        color = if (focused) palette.focusText.copy(alpha = 0.8f) else palette.textSecondary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val now = System.currentTimeMillis()
                    val total = (cur.stopEpochMs - cur.startEpochMs).coerceAtLeast(1L)
                    val prog = ((now - cur.startEpochMs).toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    Spacer(Modifier.height(5.dp))
                    LinearProgressIndicator(
                        progress = { prog },
                        color = if (focused) palette.focusText else palette.accentSky,
                        trackColor = if (focused) palette.focusText.copy(alpha = 0.2f) else palette.glassSubtleBorder,
                        modifier = Modifier
                            .fillMaxWidth(0.6f)
                            .height(3.dp)
                    )
                } else {
                    Text(
                        text = "Прямой эфир · Нажмите OK для просмотра",
                        color = if (focused) palette.focusText.copy(alpha = 0.7f) else palette.textMuted,
                        fontSize = 12.sp
                    )
                }
            }
            Text(
                text = "▶ ЭФИР",
                color = if (focused) palette.focusText else palette.accentSky,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryPane(
    vm: LimioViewModel,
    stageFallbackFocus: FocusRequester,
    resumeStageFocus: FocusRequester,
    curtainOpen: Boolean = false,
    needsFallbackAnchor: Boolean = true,
    onManageHistoryEntry: (com.k1romusic.limio.model.WatchHistoryEntry) -> Unit,
    onRequestClearAllHistory: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val history by vm.storage.history.collectAsStateWithLifecycle()
    val favorites by vm.storage.favorites.collectAsStateWithLifecycle()
    val tvCaps by vm.tvCapabilities.collectAsStateWithLifecycle()
    val updateState by vm.updateManager.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val libCacheWindow = remember { LazyLayoutCacheWindow(aheadFraction = 0.85f, behindFraction = 0.45f) }
    val columnState = rememberLazyListState(cacheWindow = libCacheWindow)
    val historyRowState = rememberLazyListState()
    val favRowState = rememberLazyListState()
    val anyLibScrolling by remember {
        derivedStateOf {
            columnState.isScrollInProgress || historyRowState.isScrollInProgress || favRowState.isScrollInProgress
        }
    }
    var rememberedKey by remember {
        mutableStateOf(vm.getRememberedBrowseFocusKey(NavSection.LIBRARY))
    }
    var topRegionFocused by remember { mutableStateOf(false) }
    var topRegionFocusTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(anyLibScrolling) {
        if (anyLibScrolling) {
            LimioImageCache.notifyScrollActivity()
        }
    }

    LaunchedEffect(curtainOpen) {
        if (curtainOpen) {
            delay(200L)
            val latest = vm.getRememberedBrowseFocusKey(NavSection.LIBRARY)
            if (latest.isNotBlank() && latest != rememberedKey) {
                rememberedKey = latest
            }
        }
    }

    LaunchedEffect(topRegionFocused, topRegionFocusTick) {
        if (topRegionFocused && (columnState.firstVisibleItemIndex != 0 || columnState.firstVisibleItemScrollOffset != 0)) {
            columnState.animateScrollToItem(0, 0)
        }
    }

    fun recordFocus(itemKey: String, isTopRegion: Boolean) {
        vm.rememberBrowseFocusKey(NavSection.LIBRARY, itemKey)
        val becameTop = isTopRegion && !topRegionFocused
        if (topRegionFocused != isTopRegion) {
            topRegionFocused = isTopRegion
        }
        if (becameTop && (columnState.firstVisibleItemIndex != 0 || columnState.firstVisibleItemScrollOffset != 0)) {
            topRegionFocusTick++
        }
    }

    val topVis by remember(needsFallbackAnchor) {
        derivedStateOf { if (needsFallbackAnchor) columnState.firstVisibleItemIndex else -1 }
    }
    val historyIsFallback = needsFallbackAnchor && history.isNotEmpty() && topVis <= 1
    val favoritesIsFallback = needsFallbackAnchor && !historyIsFallback && favorites.isNotEmpty() && topVis <= 2
    val updateBtnIsFallback = needsFallbackAnchor && !historyIsFallback && !favoritesIsFallback && topVis <= 4
    val clearLogsIsFallback = needsFallbackAnchor && !historyIsFallback && !favoritesIsFallback && !updateBtnIsFallback

    CompositionLocalProvider(LocalBringIntoViewSpec provides SmoothVerticalCatalogBringIntoViewSpec) {
    LazyColumn(
        state = columnState,
        contentPadding = PaddingValues(start = 40.dp, end = 40.dp, top = 26.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(26.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item(key = "lib_header", contentType = "lib_header") {
            Column {
                Text(
                    text = "Моё · История просмотров и Избранное",
                    color = palette.textPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = "Сохранённая позиция, сезон, серия и выбранная вами студия озвучки",
                    color = palette.textSecondary,
                    fontSize = 13.sp
                )
            }
        }

        item(key = "lib_history", contentType = "lib_history") {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Последнее, что вы смотрели (${history.size})",
                            color = palette.accentSky,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (history.isNotEmpty()) {
                            Text(
                                text = "· удерж. OK — удалить карточку",
                                color = palette.textMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                    if (history.isNotEmpty()) {
                        LimioActionButton(
                            text = "✕ Очистить историю",
                            onClick = onRequestClearAllHistory
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (history.isEmpty()) {
                    Text(
                        text = "История пока пуста — включите любой фильм или сериал, и он сохранится здесь.",
                        color = palette.textMuted,
                        fontSize = 14.sp
                    )
                } else {
                    val fallbackHistIdx = if (historyIsFallback) {
                        historyRowState.firstVisibleItemIndex.coerceIn(0, history.lastIndex)
                    } else -1
                    LazyRow(
                        state = historyRowState,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        itemsIndexed(
                            items = history,
                            key = { _, it -> it.mediaKey },
                            contentType = { _, _ -> "continue_card" }
                        ) { idx, entry ->
                            val itemKey = "lib_hist_${entry.mediaKey}"
                            ContinueWatchingCard(
                                entry = entry,
                                modifier = Modifier
                                    .then(if (rememberedKey == itemKey) Modifier.focusRequester(resumeStageFocus) else Modifier)
                                    .then(if (historyIsFallback && idx == fallbackHistIdx) Modifier.focusRequester(stageFallbackFocus) else Modifier)
                                    .onFocusChanged { if (it.isFocused) recordFocus(itemKey, isTopRegion = true) },
                                onLongClick = { onManageHistoryEntry(entry) },
                                onClick = { vm.openDetails(entry.mediaType, entry.id) }
                            )
                        }
                    }
                }
            }
        }

        item(key = "lib_favorites", contentType = "lib_favorites") {
            Column {
                Text(
                    text = "Избранное (${favorites.size})",
                    color = palette.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(10.dp))
                if (favorites.isEmpty()) {
                    Text(
                        text = "Добавляйте любимые фильмы и сериалы кнопкой «В Избранное» внутри карточки.",
                        color = palette.textMuted,
                        fontSize = 14.sp
                    )
                } else {
                    val fallbackFavIdx = if (favoritesIsFallback) {
                        favRowState.firstVisibleItemIndex.coerceIn(0, favorites.lastIndex)
                    } else -1
                    LazyRow(
                        state = favRowState,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        itemsIndexed(
                            items = favorites,
                            key = { _, it -> it.mediaKey },
                            contentType = { _, _ -> "poster_card" }
                        ) { idx, card ->
                            val itemKey = "lib_fav_${card.mediaKey}"
                            PosterMediaCard(
                                card = card,
                                modifier = Modifier
                                    .then(if (rememberedKey == itemKey) Modifier.focusRequester(resumeStageFocus) else Modifier)
                                    .then(if (favoritesIsFallback && idx == fallbackFavIdx) Modifier.focusRequester(stageFallbackFocus) else Modifier)
                                    .onFocusChanged {
                                        if (it.isFocused) recordFocus(itemKey, isTopRegion = history.isEmpty())
                                    },
                                onClick = { vm.openDetails(card.mediaType, card.id, card) }
                            )
                        }
                    }
                }
            }
        }

        item(key = "lib_updates", contentType = "lib_panel") {
            val shape = RoundedCornerShape(16.dp)
            val availRel = updateState.availableRelease
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassPanel(shape, palette)
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    val installedVersionName = remember(context) {
                        com.k1romusic.limio.update.LimioUpdateManager.installedVersionName(context)
                    }
                    Text(
                        text = "Версия приложения · LIMIO v$installedVersionName",
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val updSubtitle = when {
                        updateState.isChecking -> "Проверяем наличие обновлений на сервере…"
                        availRel != null ->
                            "Доступна новая версия v${availRel.versionName} — нажмите для обновления"
                        updateState.statusNotice.isNotBlank() -> updateState.statusNotice
                        else -> "Автоматическая проверка обновлений и зеркал при каждом запуске"
                    }
                    Text(
                        text = updSubtitle,
                        color = if (availRel != null) palette.accentSky else palette.textSecondary,
                        fontSize = 12.sp
                    )
                }
                Spacer(Modifier.width(12.dp))
                LimioActionButton(
                    text = if (availRel != null) {
                        "Обновить до v${availRel.versionName}"
                    } else {
                        "Проверить обновления"
                    },
                    primary = availRel != null,
                    modifier = Modifier
                        .then(if (rememberedKey == "lib_btn_update") Modifier.focusRequester(resumeStageFocus) else Modifier)
                        .then(if (updateBtnIsFallback) Modifier.focusRequester(stageFallbackFocus) else Modifier)
                        .onFocusChanged {
                            if (it.isFocused) {
                                recordFocus("lib_btn_update", isTopRegion = history.isEmpty() && favorites.isEmpty())
                            }
                        },
                    onClick = {
                        if (updateState.availableRelease != null) {
                            vm.startOtaInstall(context)
                        } else {
                            vm.checkUpdatesManually()
                        }
                    }
                )
            }
        }

        item(key = "lib_hw_passport", contentType = "lib_panel") {
            val shape = RoundedCornerShape(16.dp)
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassPanel(shape, palette)
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                Text(
                    text = "Паспорт возможностей устройства · ${tvCaps.deviceModel}",
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Экран: ${tvCaps.resolutionSummary}   ·   HDR: ${tvCaps.hdrSummary}",
                    color = palette.accentSky,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Плавность: ${tvCaps.memcSummary}   ·   Кодеки: ${tvCaps.codecsSummary}   ·   Звук: ${tvCaps.audioSummary}",
                    color = palette.textSecondary,
                    fontSize = 12.sp
                )
            }
        }

        item(key = "lib_diagnostics", contentType = "lib_panel") {
            var logSizeKb by remember { mutableLongStateOf(0L) }
            var reportBtnStatus by remember { mutableStateOf("") }
            var sendingReport by remember { mutableStateOf(false) }
            val diagScope = rememberCoroutineScope()
            LaunchedEffect(sendingReport) {
                logSizeKb = withContext(Dispatchers.IO) { LimioLogger.getLogSizeKb() }
            }
            val shape = RoundedCornerShape(16.dp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassPanel(shape, palette)
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Журнал диагностики (помощь и исправление ошибок)",
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (reportBtnStatus.isNotBlank()) {
                            reportBtnStatus
                        } else {
                            "Если что-то сработало не так — нажмите «Отправить лог», приложение ничего не шлёт само в фоне (${logSizeKb} КБ · ID: ${LimioTelemetry.getAnonymousDeviceId()})."
                        },
                        color = if (reportBtnStatus.startsWith("✓")) palette.accentSky else palette.textSecondary,
                        fontSize = 12.sp
                    )
                }
                Spacer(Modifier.width(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LimioActionButton(
                        text = if (sendingReport) "⏳ Отправка…" else "📨 Отправить лог",
                        primary = true,
                        onClick = {
                            if (!sendingReport) {
                                sendingReport = true
                                LimioTelemetry.sendUserLogOnDemand(
                                    sourcePlace = "Раздел «Моё»"
                                ) { ok, ticketCode ->
                                    sendingReport = false
                                    reportBtnStatus = if (ok) {
                                        "✓ Лог #$ticketCode отправлен! Фотографировать экран не нужно."
                                    } else {
                                        "Не удалось отправить лог — проверьте подключение к интернету."
                                    }
                                }
                            }
                        }
                    )
                    LimioActionButton(
                        text = "Очистить журнал",
                        modifier = Modifier
                            .then(if (rememberedKey == "lib_btn_clear_logs") Modifier.focusRequester(resumeStageFocus) else Modifier)
                            .then(if (clearLogsIsFallback) Modifier.focusRequester(stageFallbackFocus) else Modifier)
                            .onFocusChanged { if (it.isFocused) recordFocus("lib_btn_clear_logs", isTopRegion = false) },
                        onClick = {
                            reportBtnStatus = ""
                            diagScope.launch {
                                logSizeKb = withContext(Dispatchers.IO) {
                                    LimioLogger.clearLogs()
                                    LimioLogger.getLogSizeKb()
                                }
                            }
                        }
                    )
                }
            }
        }
    }
    }
}
