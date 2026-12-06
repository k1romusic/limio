package com.k1romusic.limio.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayCircle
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.k1romusic.limio.BuildConfig
import com.k1romusic.limio.model.AtmosphereTheme
import com.k1romusic.limio.model.MediaCard
import com.k1romusic.limio.model.MotionMode
import com.k1romusic.limio.model.NavSection
import com.k1romusic.limio.model.TvChannel
import com.k1romusic.limio.update.UpdateUiState
import com.k1romusic.limio.util.LimioLogger
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LimioBrowseRoot(vm: LimioViewModel) {
    val activeSection by vm.activeSection.collectAsState()
    val isDark by vm.storage.isDarkTheme.collectAsState()
    val atmosphereTheme by vm.storage.atmosphereTheme.collectAsState()
    val motionMode by vm.storage.motionMode.collectAsState()
    val tvCaps by vm.tvCapabilities.collectAsState()
    val updateState by vm.updateManager.state.collectAsState()
    val palette = LocalGlassPalette.current
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current

    var curtainOpen by rememberSaveable { mutableStateOf(false) }
    var stageHasFocus by remember { mutableStateOf(false) }
    val stageFallbackFocus = remember { FocusRequester() }
    val emptyStageFocus = remember { FocusRequester() }
    val showUpdateModal = updateState.shouldShowPromptModal

    BackHandler(enabled = showUpdateModal && !updateState.isDownloading) {
        vm.updateManager.dismissPromptForSession()
    }

    BackHandler(enabled = curtainOpen && !showUpdateModal) {
        curtainOpen = false
    }

    LaunchedEffect(curtainOpen, showUpdateModal, stageHasFocus) {
        if (!curtainOpen && !showUpdateModal && !stageHasFocus) {
            delay(90)
            if (!stageHasFocus) {
                runCatching { stageFallbackFocus.requestFocus() }.onFailure {
                    runCatching { emptyStageFocus.requestFocus() }
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.stageBg)
    ) {
        // Full-width Content Stage (zero collapsed sidebar — 100% screen space!)
        // Pressing DPAD_LEFT when already at the leftmost item smoothly slides out the Glass Curtain!
        Box(
            modifier = Modifier
                .fillMaxSize()
                .focusProperties { canFocus = !curtainOpen && !showUpdateModal }
                .onFocusChanged { stageHasFocus = it.hasFocus }
                .onPreviewKeyEvent { ev ->
                    if (!curtainOpen && !showUpdateModal &&
                        ev.nativeKeyEvent.action == AndroidKeyEvent.ACTION_DOWN &&
                        ev.nativeKeyEvent.keyCode == AndroidKeyEvent.KEYCODE_DPAD_LEFT
                    ) {
                        val moved = focusManager.moveFocus(FocusDirection.Left)
                        if (!moved) {
                            curtainOpen = true
                        }
                        true
                    } else {
                        false
                    }
                }
                .focusRequester(emptyStageFocus)
                .focusable()
        ) {
            when (activeSection) {
                NavSection.SEARCH -> SearchPane(vm, stageFallbackFocus)
                NavSection.LIVE_TV -> LiveTvPane(vm, stageFallbackFocus)
                NavSection.LIBRARY -> LibraryPane(vm, stageFallbackFocus)
                else -> CatalogShelvesPane(vm, activeSection, stageFallbackFocus)
            }
        }

        // Subtle 60 fps Seasonal/Ambient Atmosphere
        AmbientAtmosphereOverlay(theme = atmosphereTheme)

        // Dim backdrop scrim when Curtain is open
        AnimatedVisibility(
            visible = curtainOpen,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(180))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.glassScrim)
                    .pointerInput(Unit) { detectTapGestures { curtainOpen = false } }
            )
        }

        // Off-screen Sliding Liquid Glass Curtain (slides smoothly from left edge, zero vertical jump!)
        AnimatedVisibility(
            visible = curtainOpen,
            enter = slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it } + fadeIn(tween(160)),
            exit = slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) { -it } + fadeOut(tween(140))
        ) {
            SlidingGlassCurtain(
                activeSection = activeSection,
                isDark = isDark,
                atmosphereTheme = atmosphereTheme,
                motionMode = motionMode,
                showMemcToggle = tvCaps.showMemcControls,
                onSelect = { sec ->
                    vm.selectSection(sec)
                    curtainOpen = false
                },
                onCycleMotion = { vm.storage.cycleMotionMode() },
                onToggleTheme = { vm.storage.toggleTheme() },
                onCycleAtmosphere = { vm.storage.cycleAtmosphere() },
                onCloseCurtain = { curtainOpen = false }
            )
        }

        // Apple Liquid Glass Over-The-Air Update Modal (pops up automatically when a new version is published on GitHub!)
        if (showUpdateModal) {
            LimioUpdatePromptOverlay(
                updateState = updateState,
                onInstallNow = { vm.startOtaInstall(context) },
                onDismiss = { vm.updateManager.dismissPromptForSession() }
            )
        }
    }
}

@Composable
fun LimioUpdatePromptOverlay(
    updateState: UpdateUiState,
    onInstallNow: () -> Unit,
    onDismiss: () -> Unit
) {
    val rel = updateState.availableRelease ?: return
    val primaryFocus = remember { FocusRequester() }

    LaunchedEffect(rel.versionCode, updateState.isDownloading, updateState.awaitingInstallPermission) {
        withFrameNanos { }
        if (!updateState.isDownloading) {
            runCatching { primaryFocus.requestFocus() }
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xAD06090F))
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
                .padding(horizontal = 30.dp, vertical = 26.dp)
        ) {
            LimioBrandEmblem(size = 48.dp, withTitaniumTile = true)
            Spacer(Modifier.height(14.dp))
            Text(
                text = "Доступно обновление LIMIO v${rel.versionName}",
                color = Color(0xFFF8FAFC),
                fontSize = 18.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Установлена версия v${BuildConfig.VERSION_NAME}",
                color = Color(0xFF7DD3FC),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )

            if (rel.changelog.isNotEmpty() && !updateState.isDownloading) {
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

            if (updateState.isDownloading) {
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
                    }
                }
            }
        }
    }
}

@Composable
private fun SlidingGlassCurtain(
    activeSection: NavSection,
    isDark: Boolean,
    atmosphereTheme: AtmosphereTheme,
    motionMode: MotionMode,
    showMemcToggle: Boolean,
    onSelect: (NavSection) -> Unit,
    onCycleMotion: () -> Unit,
    onToggleTheme: () -> Unit,
    onCycleAtmosphere: () -> Unit,
    onCloseCurtain: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val shape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)
    val activeFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        delay(55)
        runCatching { activeFocus.requestFocus() }
    }

    Column(
        verticalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .width(256.dp)
            .fillMaxHeight()
            .padding(vertical = 6.dp)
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
                    text = "by K1RO MUSIC",
                    color = palette.accentSky,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(1.dp),
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 4.dp)
                .verticalScroll(rememberScrollState())
        ) {
            for (sec in NavSection.entries) {
                val isCurrent = sec == activeSection
                DrawerNavRow(
                    title = sec.title,
                    icon = iconForSection(sec),
                    isSelected = isCurrent,
                    modifier = if (isCurrent) Modifier.focusRequester(activeFocus) else Modifier,
                    onClick = { onSelect(sec) }
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (showMemcToggle) {
                DrawerNavRow(
                    title = motionMode.shortBadge,
                    icon = Icons.Rounded.Speed,
                    isSelected = motionMode != MotionMode.CINEMA_24P,
                    onClick = onCycleMotion
                )
            }
            DrawerNavRow(
                title = if (isDark) "Тёмная тема" else "Светлая тема",
                icon = if (isDark) Icons.Rounded.DarkMode else Icons.Rounded.LightMode,
                isSelected = false,
                onClick = onToggleTheme
            )
            DrawerNavRow(
                title = atmosphereTheme.menuLabel,
                icon = Icons.Rounded.AcUnit,
                isSelected = atmosphereTheme != AtmosphereTheme.NONE,
                onClick = onCycleAtmosphere
            )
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

    val shape = RoundedCornerShape(11.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg, shape)
            .then(
                if (focused) Modifier.border(1.5.dp, palette.focusBorder, shape)
                else if (isSelected) Modifier.border(1.dp, palette.accentSky.copy(alpha = 0.45f), shape)
                else Modifier
            )
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick)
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
                fontWeight = if (focused || isSelected) FontWeight.Bold else FontWeight.Medium,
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
    NavSection.SHOWS -> Icons.Rounded.TheaterComedy
    NavSection.ANIMATION -> Icons.Rounded.AutoAwesome
    NavSection.LIVE_TV -> Icons.Rounded.LiveTv
    NavSection.LIBRARY -> Icons.Rounded.Bookmark
}

@Composable
private fun CatalogShelvesPane(
    vm: LimioViewModel,
    section: NavSection,
    stageFallbackFocus: FocusRequester
) {
    val palette = LocalGlassPalette.current
    val rows by vm.rows.collectAsState()
    val isLoading by vm.isLoadingSection.collectAsState()
    val history by vm.storage.history.collectAsState()

    if (isLoading && rows.isEmpty()) {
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

    val heroCard = if (section == NavSection.HOME || section == NavSection.ANNOUNCEMENTS || section == NavSection.TRAILERS) {
        rows.firstOrNull()?.items?.firstOrNull { it.backdropUrl.isNotBlank() }
    } else null

    LaunchedEffect(rows.firstOrNull()?.id, section) {
        delay(100)
        runCatching { stageFallbackFocus.requestFocus() }
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 40.dp, end = 40.dp, top = 26.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        if (heroCard != null) {
            item {
                FeaturedSpotlightBanner(
                    card = heroCard,
                    sectionSubtitle = section.subtitle,
                    actionLabel = if (section == NavSection.TRAILERS) "🎬 Смотреть трейлер" else "▶ Смотреть",
                    buttonFocusRequester = stageFallbackFocus,
                    onOpen = {
                        if (section == NavSection.TRAILERS) {
                            vm.playBestTrailerForCard(heroCard)
                        } else {
                            vm.openDetails(heroCard.mediaType, heroCard.id)
                        }
                    }
                )
            }
        } else {
            item {
                Column {
                    Text(
                        text = section.title,
                        color = palette.textPrimary,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = section.subtitle,
                        color = palette.textSecondary,
                        fontSize = 13.sp
                    )
                }
            }
        }

        if (section == NavSection.HOME && history.isNotEmpty()) {
            item {
                Column {
                    Text(
                        text = "Продолжить просмотр",
                        color = palette.accentSky,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(10.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(history.take(15), key = { it.mediaKey }) { entry ->
                            ContinueWatchingCard(
                                entry = entry,
                                onClick = { vm.openDetails(entry.mediaType, entry.id) }
                            )
                        }
                    }
                }
            }
        }

        items(rows, key = { it.id }) { row ->
            val isFirstRowWithoutHero = heroCard == null && row.id == rows.firstOrNull()?.id
            Column {
                Text(
                    text = row.title,
                    color = palette.textPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(10.dp))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(row.items, key = { "${row.id}_${it.mediaKey}" }) { card ->
                        val isAnchor = isFirstRowWithoutHero && card.mediaKey == row.items.firstOrNull()?.mediaKey
                        val anchorMod = if (isAnchor) Modifier.focusRequester(stageFallbackFocus) else Modifier
                        if (section == NavSection.TRAILERS) {
                            WidescreenTrailerMediaCard(
                                card = card,
                                modifier = anchorMod,
                                onClick = { vm.playBestTrailerForCard(card) }
                            )
                        } else {
                            PosterMediaCard(
                                card = card,
                                modifier = anchorMod,
                                onClick = { vm.openDetails(card.mediaType, card.id) }
                            )
                        }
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
    buttonFocusRequester: FocusRequester? = null,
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
                    modifier = if (buttonFocusRequester != null) {
                        Modifier.focusRequester(buttonFocusRequester)
                    } else Modifier,
                    onClick = onOpen
                )
            }
        }
    }
}

@Composable
private fun SearchPane(vm: LimioViewModel, stageFallbackFocus: FocusRequester) {
    val palette = LocalGlassPalette.current
    val query by vm.searchQuery.collectAsState()
    val results by vm.searchResults.collectAsState()
    val isSearching by vm.isSearching.collectAsState()
    var voiceStatusHint by remember { mutableStateOf("") }

    val voiceLauncher = rememberLauncherForActivityResult(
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

    val quickRusAlphabet = remember {
        listOf(
            "А","Б","В","Г","Д","Е","Ж","З","И","К","Л","М","Н","О","П","Р",
            "С","Т","У","Ф","Х","Ц","Ч","Ш","Щ","Э","Ю","Я","Пробел","⌫"
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 40.dp, end = 40.dp, top = 26.dp, bottom = 24.dp)
    ) {
        Text(
            text = "Поиск кино, сериалов, шоу и актёров",
            color = palette.textPrimary,
            fontSize = 23.sp,
            fontWeight = FontWeight.ExtraBold
        )
        Spacer(Modifier.height(12.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { vm.updateSearchQuery(it) },
                placeholder = { Text("Название фильма, сериала или актёр...", color = palette.textMuted) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary,
                    focusedBorderColor = palette.accentSky,
                    unfocusedBorderColor = palette.glassSubtleBorder,
                    cursorColor = palette.accentSky,
                    focusedContainerColor = palette.cardPlaceholder.copy(alpha = 0.7f),
                    unfocusedContainerColor = palette.cardPlaceholder.copy(alpha = 0.5f)
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f)
            )

            LimioActionButton(
                text = "🎤 Голос",
                primary = true,
                modifier = Modifier.focusRequester(stageFallbackFocus),
                onClick = {
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Произнесите название фильма или сериала")
                    }
                    runCatching {
                        voiceLauncher.launch(intent)
                    }.onFailure {
                        voiceStatusHint = "На этом устройстве нет голосового сервиса Google — используйте экранные буквы ниже или микрофон на клавиатуре пульта."
                    }
                }
            )
            if (query.isNotBlank()) {
                LimioActionButton(
                    text = "Очистить",
                    onClick = { vm.updateSearchQuery("") }
                )
            }
        }

        if (voiceStatusHint.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(text = voiceStatusHint, color = palette.accentSky, fontSize = 12.sp)
        }

        // Quick remote-friendly Russian letter strip so typing with TV remote takes seconds even without keyboard!
        Spacer(Modifier.height(10.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(quickRusAlphabet) { key ->
                LimioActionButton(
                    text = key,
                    onClick = {
                        when (key) {
                            "Пробел" -> vm.updateSearchQuery("$query ")
                            "⌫" -> if (query.isNotEmpty()) vm.updateSearchQuery(query.dropLast(1))
                            else -> vm.updateSearchQuery(query + key.lowercase(Locale.ROOT))
                        }
                    }
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        if (isSearching) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = palette.accentSky)
            }
        } else if (results.isNotEmpty()) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 144.dp),
                contentPadding = PaddingValues(4.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(results, key = { it.mediaKey }) { card ->
                    PosterMediaCard(
                        card = card,
                        onClick = { vm.openDetails(card.mediaType, card.id) }
                    )
                }
            }
        } else if (query.trim().length >= 2) {
            Text(
                text = "Ничего не найдено по запросу «$query».",
                color = palette.textSecondary,
                fontSize = 15.sp
            )
        }
    }
}

@Composable
private fun LiveTvPane(vm: LimioViewModel, stageFallbackFocus: FocusRequester) {
    val palette = LocalGlassPalette.current
    val channels by vm.tvChannels.collectAsState()
    val isLoading by vm.isLoadingTv.collectAsState()
    var selectedCategory by remember { mutableStateOf("Все") }

    val categories = remember(channels) {
        listOf("Все") + channels.map { it.category }.distinct()
    }
    val filtered = remember(channels, selectedCategory) {
        if (selectedCategory == "Все") channels
        else channels.filter { it.category == selectedCategory }
    }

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
        Spacer(Modifier.height(12.dp))

        if (categories.size > 1) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(categories) { cat ->
                    LimioActionButton(
                        text = cat,
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat }
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
        }

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = palette.accentSky)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(filtered, key = { it.id }) { ch ->
                    val isFirst = ch.id == filtered.firstOrNull()?.id
                    TvChannelRow(
                        channel = ch,
                        modifier = if (isFirst) Modifier.focusRequester(stageFallbackFocus) else Modifier,
                        onClick = { vm.playTvChannel(ch) }
                    )
                }
            }
        }
    }
}

@Composable
private fun TvChannelRow(
    channel: TvChannel,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    var focused by remember { mutableStateOf(false) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val shape = RoundedCornerShape(16.dp)

    Surface(
        color = if (focused) palette.focusFill else Color.Transparent,
        shape = shape,
        border = BorderStroke(
            width = if (focused) 2.dp else 1.dp,
            color = if (focused) palette.focusBorder else palette.glassSubtleBorder
        ),
        modifier = modifier
            .fillMaxWidth()
            .then(if (!focused) Modifier.liquidGlassPanel(shape, palette) else Modifier)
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
                        .clip(RoundedCornerShape(8.dp))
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
                    val range = "${timeFmt.format(Date(cur.startEpochMs))}–${timeFmt.format(Date(cur.stopEpochMs))}"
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

@Composable
private fun LibraryPane(vm: LimioViewModel, stageFallbackFocus: FocusRequester) {
    val palette = LocalGlassPalette.current
    val history by vm.storage.history.collectAsState()
    val favorites by vm.storage.favorites.collectAsState()
    val tvCaps by vm.tvCapabilities.collectAsState()
    val updateState by vm.updateManager.state.collectAsState()
    val context = LocalContext.current

    LazyColumn(
        contentPadding = PaddingValues(start = 40.dp, end = 40.dp, top = 26.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(26.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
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

        item {
            Column {
                Text(
                    text = "Последнее, что вы смотрели (${history.size})",
                    color = palette.accentSky,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(10.dp))
                if (history.isEmpty()) {
                    Text(
                        text = "История пока пуста — включите любой фильм или сериал, и он сохранится здесь.",
                        color = palette.textMuted,
                        fontSize = 14.sp
                    )
                } else {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(history, key = { it.mediaKey }) { entry ->
                            ContinueWatchingCard(
                                entry = entry,
                                onClick = { vm.openDetails(entry.mediaType, entry.id) }
                            )
                        }
                    }
                }
            }
        }

        item {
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
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(favorites, key = { it.mediaKey }) { card ->
                            PosterMediaCard(
                                card = card,
                                onClick = { vm.openDetails(card.mediaType, card.id) }
                            )
                        }
                    }
                }
            }
        }

        item {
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
                        text = "Версия приложения · LIMIO v${BuildConfig.VERSION_NAME}",
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val updSubtitle = when {
                        updateState.isChecking -> "Проверяем наличие обновлений на сервере…"
                        updateState.availableRelease != null ->
                            "Доступна новая версия v${updateState.availableRelease!!.versionName} — нажмите для обновления"
                        updateState.statusNotice.isNotBlank() -> updateState.statusNotice
                        else -> "Автоматическая проверка обновлений и зеркал при каждом запуске"
                    }
                    Text(
                        text = updSubtitle,
                        color = if (updateState.availableRelease != null) palette.accentSky else palette.textSecondary,
                        fontSize = 12.sp
                    )
                }
                Spacer(Modifier.width(12.dp))
                LimioActionButton(
                    text = if (updateState.availableRelease != null) {
                        "Обновить до v${updateState.availableRelease!!.versionName}"
                    } else {
                        "Проверить обновления"
                    },
                    primary = updateState.availableRelease != null,
                    modifier = if (history.isEmpty() && favorites.isEmpty()) Modifier.focusRequester(stageFallbackFocus) else Modifier,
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

        item {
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

        item {
            var logSizeKb by remember { mutableStateOf(LimioLogger.getLogSizeKb()) }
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
                        text = "Журнал диагностики приложения",
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Все технические отчёты тихо сохраняются в файл (${logSizeKb} КБ) и не отвлекают от просмотра.",
                        color = palette.textSecondary,
                        fontSize = 12.sp
                    )
                }
                Spacer(Modifier.width(12.dp))
                LimioActionButton(
                    text = "Очистить журнал",
                    onClick = {
                        LimioLogger.clearLogs()
                        logSizeKb = LimioLogger.getLogSizeKb()
                    }
                )
            }
        }
    }
}
