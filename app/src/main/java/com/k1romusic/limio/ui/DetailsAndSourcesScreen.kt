package com.k1romusic.limio.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.k1romusic.limio.data.AggregatedSources
import com.k1romusic.limio.data.VoiceNormalizer
import com.k1romusic.limio.model.EpisodeItem
import com.k1romusic.limio.model.MediaCard
import com.k1romusic.limio.model.MediaDetails
import com.k1romusic.limio.model.OnlineStreamOption
import com.k1romusic.limio.model.PersonDetails
import com.k1romusic.limio.model.TorrentReleaseOption
import com.k1romusic.limio.model.TrailerItem
import com.k1romusic.limio.util.TvCapabilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DetailsScreen(vm: LimioViewModel) {
    val palette = LocalGlassPalette.current
    val details by vm.activeDetails.collectAsStateWithLifecycle()
    val isLoading by vm.isLoadingDetails.collectAsStateWithLifecycle()
    val selectedSeason by vm.selectedSeason.collectAsStateWithLifecycle()
    val episodes by vm.seasonEpisodes.collectAsStateWithLifecycle()
    val isLoadingEpisodes by vm.isLoadingEpisodes.collectAsStateWithLifecycle()
    val sourceTarget by vm.sourceSheetTarget.collectAsStateWithLifecycle()
    val sourceInitialTab by vm.sourcePickerInitialTab.collectAsStateWithLifecycle()
    val sources by vm.sources.collectAsStateWithLifecycle()
    val isLoadingSources by vm.isLoadingSources.collectAsStateWithLifecycle()
    val isLoadingTorrents by vm.isLoadingTorrents.collectAsStateWithLifecycle()
    val isLoadingOnlineSources by vm.isLoadingOnlineSources.collectAsStateWithLifecycle()
    val isLoadingTrailers by vm.isLoadingTrailers.collectAsStateWithLifecycle()
    val isQuickStarting by vm.isQuickStarting.collectAsStateWithLifecycle()
    val quickStartNotice by vm.quickStartNotice.collectAsStateWithLifecycle()
    val quickStartTarget by vm.quickStartTarget.collectAsStateWithLifecycle()
    val trailers by vm.trailers.collectAsStateWithLifecycle()
    val isLaunchingTrailer by vm.isLaunchingTrailer.collectAsStateWithLifecycle()
    val history by vm.storage.history.collectAsStateWithLifecycle()
    val favorites by vm.storage.favorites.collectAsStateWithLifecycle()
    val tvCaps by vm.tvCapabilities.collectAsStateWithLifecycle()

    val detailsCacheWindow = remember { LazyLayoutCacheWindow(aheadFraction = 0.85f, behindFraction = 0.45f) }
    val listState = rememberLazyListState(cacheWindow = detailsCacheWindow)
    val primaryBtnFocus = remember { FocusRequester() }
    val onlineBtnFocus = remember { FocusRequester() }
    val torrentBtnFocus = remember { FocusRequester() }
    var openedPickerSource by remember { mutableIntStateOf(0) } // 0 = none, 1 = torrents, 2 = online
    var heroHasFocus by remember { mutableStateOf(true) }
    var heroChildFocusTick by remember { mutableIntStateOf(0) }

    if (details == null) {
        if (isLoading) {
            LimioCinemaLoadingStage(statusText = "Открываем карточку и список озвучек…")
        } else {
            val errorBackFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                runCatching { errorBackFocus.requestFocus() }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.stageBgColor),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Не удалось загрузить карточку", color = palette.textPrimary, fontSize = 18.sp)
                    Spacer(Modifier.height(14.dp))
                    LimioActionButton(
                        text = "← Назад",
                        primary = true,
                        modifier = Modifier.focusRequester(errorBackFocus),
                        onClick = { vm.navigateBack() }
                    )
                }
            }
        }
        return
    }

    val det = details ?: return
    val savedEntry = history.firstOrNull { it.mediaKey == det.mediaKey }
    val isFav = favorites.any { it.mediaKey == det.mediaKey }

    // Strict scroll-top lock: the top of the poster & series title NEVER get cropped or pushed off-screen!
    LaunchedEffect(det.mediaKey) {
        listState.scrollToItem(0, 0)
        delay(80)
        runCatching { primaryBtnFocus.requestFocus() }
        listState.scrollToItem(0, 0)
    }

    LaunchedEffect(heroHasFocus, heroChildFocusTick, isLoadingEpisodes, episodes.size) {
        if (heroHasFocus && (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0)) {
            listState.animateScrollToItem(0, 0)
        }
    }

    CompositionLocalProvider(LocalBringIntoViewSpec provides CalmTvBringIntoViewSpec) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.stageBgColor)
    ) {
        // Full-bleed atmospheric backdrop with smooth Liquid Glass vignette
        if (det.backdropUrl.isNotBlank()) {
            LimioRemoteImage(
                url = det.backdropUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                maxPixelDim = 1280,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp)
                    .background(Brush.horizontalGradient(colors = palette.heroScrimH))
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp)
                    .background(Brush.verticalGradient(colors = palette.heroScrimV))
            )
        }

        val uniqueCast = remember(det.cast) {
            det.cast.filter { it.id > 0 && it.name.isNotBlank() }.distinctBy { it.id }
        }

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = 42.dp, end = 42.dp, top = 0.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier
                .fillMaxSize()
                .focusProperties { canFocus = sourceTarget == null && !isQuickStarting && !isLaunchingTrailer }
        ) {
            // Compact, uncropped Hero Card (top=0 scrollOffset lock -> ZERO vertical shift between buttons!)
            item(key = "details_hero", contentType = "details_hero") {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 28.dp)
                        .onFocusChanged {
                            heroHasFocus = it.hasFocus
                            if (it.hasFocus) heroChildFocusTick++
                        }
                ) {
                    Surface(
                        color = palette.cardPlaceholder,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, palette.glassSubtleBorder),
                        modifier = Modifier
                            .width(120.dp)
                            .aspectRatio(2f / 3f)
                    ) {
                        if (det.posterUrl.isNotBlank()) {
                            LimioRemoteImage(
                                url = det.posterUrl,
                                contentDescription = det.title,
                                contentScale = ContentScale.Crop,
                                maxPixelDim = 760,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = det.title,
                            color = palette.textPrimary,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (det.originalTitle.isNotBlank() && !det.originalTitle.equals(det.title, ignoreCase = true)) {
                            Text(
                                text = det.originalTitle,
                                color = palette.textSecondary,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.height(4.dp))

                        val metaBadges = buildList {
                            if (det.rating > 0.1) add(String.format(Locale.US, "★ %.1f", det.rating))
                            if (det.year.isNotBlank()) add(det.year)
                            if (det.runtimeText.isNotBlank()) add(det.runtimeText)
                            if (det.countries.isNotBlank()) add(det.countries)
                            if (det.statusText.isNotBlank()) add(det.statusText)
                        }
                        Text(
                            text = metaBadges.joinToString("  ·  "),
                            color = palette.accentSky,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        if (det.genres.isNotEmpty()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = det.genres.joinToString(" · "),
                                color = palette.textSecondary,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (det.overview.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = det.overview,
                                color = palette.textPrimary.copy(alpha = 0.88f),
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(Modifier.height(12.dp))

                        // Clean 5-button action bar: Смотреть/Продолжить · Озвучка · Торренты · Трейлер · В Избранное
                        LazyRow(
                            contentPadding = PaddingValues(vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            item(key = "hero_watch") {
                                if (savedEntry != null) {
                                    val resumeLabel = if (isQuickStarting) {
                                        "⏳ Запускаем..."
                                    } else {
                                        buildString {
                                            append("▶ Продолжить")
                                            if (det.isSeries && savedEntry.episodeNumber > 0) {
                                                val sShort = if (savedEntry.seasonNumber == 0) "Спецвыпуски" else "С${savedEntry.seasonNumber}"
                                                append(" · $sShort Е${savedEntry.episodeNumber}")
                                            }
                                            val mins = savedEntry.positionMs / 60_000L
                                            if (mins > 0) append(" (${mins} мин)")
                                        }
                                    }
                                    LimioActionButton(
                                        text = resumeLabel,
                                        primary = true,
                                        modifier = Modifier.focusRequester(primaryBtnFocus),
                                        onClick = {
                                            val s = if (det.isSeries) savedEntry.seasonNumber.coerceAtLeast(0) else 0
                                            val e = if (det.isSeries) savedEntry.episodeNumber.coerceAtLeast(1) else 0
                                            vm.playQuickBest(det, s, e, savedEntry.positionMs)
                                        }
                                    )
                                } else {
                                    val watchText = when {
                                        isQuickStarting -> "⏳ Запускаем..."
                                        det.isSeries -> if (selectedSeason == 0) "▶ Смотреть · Спецвыпуски Е1" else "▶ Смотреть · С$selectedSeason Е1"
                                        else -> "▶ Смотреть"
                                    }
                                    LimioActionButton(
                                        text = watchText,
                                        primary = true,
                                        modifier = Modifier.focusRequester(primaryBtnFocus),
                                        onClick = {
                                            if (det.isSeries) {
                                                val firstReleased = episodes.firstOrNull { it.isReleased }?.episodeNumber ?: 1
                                                vm.playQuickBest(det, selectedSeason, firstReleased, 0L)
                                            } else {
                                                vm.playQuickBest(det, 0, 0, 0L)
                                            }
                                        }
                                    )
                                }
                            }

                            item(key = "hero_voices") {
                                LimioActionButton(
                                    text = "🎙 Озвучка",
                                    modifier = Modifier
                                        .focusRequester(onlineBtnFocus)
                                        .onFocusChanged { if (it.isFocused) heroChildFocusTick++ },
                                    onClick = {
                                        openedPickerSource = 2
                                        if (det.isSeries) {
                                            val s = savedEntry?.seasonNumber?.takeIf { it == selectedSeason } ?: selectedSeason
                                            val e = savedEntry?.episodeNumber?.takeIf { savedEntry.seasonNumber == s }
                                                ?: episodes.firstOrNull { it.isReleased }?.episodeNumber
                                                ?: 1
                                            vm.openOnlinePicker(s, e)
                                        } else {
                                            vm.openOnlinePicker(0, 0)
                                        }
                                    }
                                )
                            }

                            item(key = "hero_torrents") {
                                LimioActionButton(
                                    text = "⚡ Торренты",
                                    modifier = Modifier
                                        .focusRequester(torrentBtnFocus)
                                        .onFocusChanged { if (it.isFocused) heroChildFocusTick++ },
                                    onClick = {
                                        openedPickerSource = 1
                                        if (det.isSeries) {
                                            val s = savedEntry?.seasonNumber?.takeIf { it == selectedSeason } ?: selectedSeason
                                            val e = savedEntry?.episodeNumber?.takeIf { savedEntry.seasonNumber == s }
                                                ?: episodes.firstOrNull { it.isReleased }?.episodeNumber
                                                ?: 1
                                            vm.openTorrentPicker(s, e)
                                        } else {
                                            vm.openTorrentPicker(0, 0)
                                        }
                                    }
                                )
                            }

                            item(key = "hero_trailer") {
                                LimioActionButton(
                                    text = if (isLaunchingTrailer) "⏳ Трейлер..." else "🎬 Трейлер",
                                    onClick = { vm.playBestTrailerForDetails(det) }
                                )
                            }

                            item(key = "hero_fav") {
                                LimioActionButton(
                                    text = if (isFav) "★ В Избранном" else "☆ В Избранное",
                                    selected = isFav,
                                    onClick = {
                                        vm.storage.toggleFavorite(
                                            MediaCard(
                                                id = det.id,
                                                mediaType = det.mediaType,
                                                title = det.title,
                                                originalTitle = det.originalTitle,
                                                posterUrl = det.posterUrl,
                                                backdropUrl = det.backdropUrl,
                                                year = det.year,
                                                rating = det.rating,
                                                releaseDate = det.releaseDate,
                                                overview = det.overview
                                            )
                                        )
                                    }
                                )
                            }

                            if (savedEntry != null) {
                                item(key = "hero_remove_history") {
                                    LimioActionButton(
                                        text = "✕ Убрать из истории",
                                        onClick = {
                                            vm.storage.removeHistoryEntry(det.mediaKey)
                                            runCatching { primaryBtnFocus.requestFocus() }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // ALL Seasons 1..N + Episode Strip (clicking any episode immediately plays it online!)
            if (det.isSeries && det.seasons.isNotEmpty()) {
                item(key = "details_seasons", contentType = "details_seasons") {
                    Column {
                        val regSeasonCount = det.seasons.count { it.seasonNumber > 0 }
                        Text(
                            text = if (regSeasonCount > 0) "Все сезоны и серии ($regSeasonCount сез.)" else "Спецвыпуски и серии",
                            color = palette.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(10.dp))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(
                                items = det.seasons,
                                key = { "season_${it.seasonNumber}" },
                                contentType = { "season_chip" }
                            ) { s ->
                                val yearSuffix = s.airDate.take(4).let { if (it.isNotBlank()) " ($it)" else "" }
                                LimioActionButton(
                                    text = "${s.name}$yearSuffix · ${s.episodeCount} сер.",
                                    selected = s.seasonNumber == selectedSeason,
                                    onClick = { vm.selectSeason(det.id, s.seasonNumber) }
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))

                        if (isLoadingEpisodes) {
                            CircularProgressIndicator(color = palette.accentSky, modifier = Modifier.size(26.dp))
                        } else {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                items(
                                    items = episodes,
                                    key = { "${it.seasonNumber}_${it.episodeNumber}" },
                                    contentType = { "episode_card" }
                                ) { ep ->
                                    EpisodeCardItem(
                                        episode = ep,
                                        isLastWatched = savedEntry?.seasonNumber == ep.seasonNumber &&
                                            savedEntry.episodeNumber == ep.episodeNumber,
                                        onClick = {
                                            // Always attempt playback when the user explicitly clicks an episode card
                                            // (Russian Premier/TNT series frequently drop online before TMDB's TV air_date!).
                                            // Strict episode guards in SourceAggregator guarantee zero Ep-1 fallback if truly unreleased.
                                            val epResume = if (savedEntry != null &&
                                                savedEntry.seasonNumber == ep.seasonNumber &&
                                                savedEntry.episodeNumber == ep.episodeNumber
                                            ) savedEntry.positionMs else 0L
                                            vm.playQuickBest(det, ep.seasonNumber, ep.episodeNumber, epResume)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Chronological Franchise / Collection Parts
            if (det.franchiseParts.size > 1) {
                item(key = "details_franchise", contentType = "details_poster_shelf") {
                    Column {
                        Text(
                            text = det.franchiseTitle.ifBlank { "Все части по порядку" },
                            color = palette.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(10.dp))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(
                                items = det.franchiseParts,
                                key = { it.mediaKey },
                                contentType = { "poster_card" }
                            ) { part ->
                                PosterMediaCard(
                                    card = if (part.id == det.id) part.copy(badge = "ТЕКУЩИЙ") else part,
                                    onClick = {
                                        if (part.id != det.id) {
                                            vm.openDetails(part.mediaType, part.id, part)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Clickable Actors -> Full Filmography
            if (uniqueCast.isNotEmpty()) {
                item(key = "details_cast", contentType = "details_cast_shelf") {
                    Column {
                        Text(
                            text = "Актёры и создатели",
                            color = palette.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(10.dp))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(
                                items = uniqueCast,
                                key = { it.id },
                                contentType = { "actor_chip" }
                            ) { actor ->
                                ActorChipCard(
                                    actor = actor,
                                    onClick = { vm.openPerson(actor.id) }
                                )
                            }
                        }
                    }
                }
            }

            // Similar Movies & Series
            if (det.similar.isNotEmpty()) {
                item(key = "details_similar", contentType = "details_poster_shelf") {
                    Column {
                        Text(
                            text = if (det.isSeries) "Похожие сериалы" else "Похожие фильмы",
                            color = palette.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(10.dp))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(
                                items = det.similar,
                                key = { it.mediaKey },
                                contentType = { "poster_card" }
                            ) { sim ->
                                PosterMediaCard(
                                    card = sim,
                                    onClick = { vm.openDetails(sim.mediaType, sim.id, sim) }
                                )
                            }
                        }
                    }
                }
            }
        }
        // Instant Apple Liquid Glass Launch Modal when user presses Смотреть / Продолжить / Episode / Трейлер!
        BackHandler(enabled = (isQuickStarting || isLaunchingTrailer) && sourceTarget == null) {
            vm.cancelPendingLaunch()
        }
        if ((isQuickStarting || isLaunchingTrailer) && sourceTarget == null) {
            val statusCaption = when {
                isLaunchingTrailer -> "Запускаем трейлер Full HD…"
                quickStartNotice.isNotBlank() -> quickStartNotice
                else -> "Подбираем лучший поток и озвучку…"
            }
            val subInfo = buildList {
                if (det.year.isNotBlank()) add(det.year)
                if (det.isSeries) {
                    val targetPair = quickStartTarget
                    if (targetPair != null && targetPair.first >= 0 && targetPair.second > 0) {
                        val sLabel = if (targetPair.first == 0) "Спецвыпуски" else "Сезон ${targetPair.first}"
                        add("$sLabel · Серия ${targetPair.second}")
                    } else {
                        add(if (selectedSeason == 0) "Спецвыпуски" else "Сезон $selectedSeason")
                    }
                }
            }.joinToString(" · ")
            LimioGlassLaunchOverlay(
                title = det.title,
                statusText = statusCaption,
                subDetail = subInfo
            )
        }

        // Always-visible floating bottom notice when an episode/movie has no online stream yet (visible even when scrolled to Episodes!)
        if (quickStartNotice.isNotBlank() && !isQuickStarting && !isLaunchingTrailer && sourceTarget == null) {
            var bannerFocused by remember { mutableStateOf(false) }
            LaunchedEffect(quickStartNotice, bannerFocused) {
                if (!bannerFocused) {
                    delay(9_000L)
                    vm.clearQuickStartNotice()
                }
            }
            val bannerShape = RoundedCornerShape(18.dp)
            Surface(
                color = palette.glassModalFill.copy(alpha = 0.96f),
                shape = bannerShape,
                border = BorderStroke(1.dp, palette.accentSky.copy(alpha = 0.55f)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 42.dp, vertical = 22.dp)
                    .onFocusChanged { bannerFocused = it.hasFocus }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = quickStartNotice,
                        color = palette.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (quickStartTarget != null) {
                        LimioActionButton(
                            text = "⚡ Торренты",
                            primary = true,
                            onClick = {
                                val targetPair = quickStartTarget
                                val s = if (det.isSeries) (targetPair?.first?.takeIf { it >= 0 } ?: selectedSeason) else 0
                                val e = if (det.isSeries) (targetPair?.second?.takeIf { it > 0 } ?: 1) else 0
                                openedPickerSource = 1
                                vm.clearQuickStartNotice()
                                if (det.isSeries && s != selectedSeason) vm.selectSeason(det.id, s)
                                vm.openTorrentPicker(s, e)
                            }
                        )
                    }
                }
            }
        }

        // INLINE FOCUS-LOCKED TORRENT & VOICE PICKER OVERLAY (zero OS Dialog flicker, 100% deterministic TV D-Pad!)
        val sourceTargetSnap = sourceTarget
        if (sourceTargetSnap != null) {
            val (targetS, targetE) = sourceTargetSnap
            val resumeMs = if (savedEntry != null &&
                savedEntry.seasonNumber == targetS &&
                savedEntry.episodeNumber == targetE
            ) savedEntry.positionMs else 0L

            val closeOverlay = {
                vm.closeSourcePicker()
            }

            BackHandler(onBack = closeOverlay)

            val matchingSeasonEps = if (det.isSeries) episodes.filter { it.seasonNumber == targetS } else episodes
            val pickerEpisodes = matchingSeasonEps.filter { it.isReleased }.ifEmpty { matchingSeasonEps }

            SourceAndVoicePickerOverlay(
                details = det,
                initialTab = sourceInitialTab,
                seasonNumber = targetS,
                episodeNumber = targetE,
                episodes = pickerEpisodes,
                onChangeEpisode = { epNum -> vm.updateSourcePickerEpisode(epNum) },
                preferredStudio = vm.storage.getPreferredStudio(det.mediaKey),
                tvCaps = tvCaps,
                sources = sources,
                trailers = trailers,
                isLoading = isLoadingSources,
                isLoadingTorrents = isLoadingTorrents,
                isLoadingOnline = isLoadingOnlineSources,
                isLoadingTrailers = isLoadingTrailers,
                onSelectOnline = { opt ->
                    vm.playOnlineStream(det, opt, targetS, targetE, resumeMs)
                },
                onSelectTorrent = { tor, chosenEp ->
                    val epResume = if (savedEntry != null &&
                        savedEntry.seasonNumber == targetS &&
                        savedEntry.episodeNumber == chosenEp
                    ) savedEntry.positionMs else 0L
                    vm.playTorrentRelease(det, tor, targetS, chosenEp, epResume)
                },
                onSelectTrailer = { tr ->
                    vm.playSpecificTrailer(det, tr)
                },
                onClose = closeOverlay
            )
        }

        LaunchedEffect(sourceTarget) {
            if (sourceTarget == null && openedPickerSource != 0) {
                val restoreId = openedPickerSource
                openedPickerSource = 0
                withFrameNanos { }
                runCatching {
                    if (restoreId == 2) onlineBtnFocus.requestFocus() else torrentBtnFocus.requestFocus()
                }
            }
        }

        val launchOverlayActive = isQuickStarting || isLaunchingTrailer
        var wasLaunchOverlayOpen by remember { mutableStateOf(false) }
        LaunchedEffect(launchOverlayActive, sourceTarget) {
            if (launchOverlayActive && sourceTarget == null) {
                wasLaunchOverlayOpen = true
            } else if (!launchOverlayActive && wasLaunchOverlayOpen) {
                wasLaunchOverlayOpen = false
                if (sourceTarget == null) {
                    withFrameNanos { }
                    runCatching { primaryBtnFocus.requestFocus() }
                }
            }
        }
    }
    }
}

@Composable
private fun EpisodeCardItem(
    episode: EpisodeItem,
    isLastWatched: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    var focused by remember { mutableStateOf(false) }
    val scaleState = rememberFluidFocusScale(focused, focusedScale = 1.034f)
    val shape = RoundedCornerShape(16.dp)

    // Static modifier chain (ZERO conditional `.then(if (!focused) ...)` above `.tvClickable` so focus never drops!)
    Surface(
        color = if (focused) palette.focusFill else Color.Transparent,
        shape = shape,
        border = BorderStroke(
            width = if (focused) 2.dp else 1.dp,
            color = when {
                focused -> palette.focusBorder
                isLastWatched -> palette.accentSky
                else -> palette.glassSubtleBorder
            }
        ),
        modifier = Modifier
            .width(232.dp)
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .background(palette.glassCardFill, shape)
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(122.dp)
                    .background(palette.cardPlaceholder)
            ) {
                if (episode.stillUrl.isNotBlank()) {
                    LimioRemoteImage(
                        url = episode.stillUrl,
                        contentDescription = episode.name,
                        contentScale = ContentScale.Crop,
                        maxPixelDim = 500,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Surface(
                    color = if (episode.isReleased) Color(0xBF090D16) else Color(0xD90284C7),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(7.dp)
                ) {
                    Text(
                        text = if (episode.isReleased) "${episode.episodeNumber} серия" else "АНОНС · ${episode.airDate}",
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
                if (isLastWatched) {
                    Surface(
                        color = Color(0xD90284C7),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(7.dp)
                    ) {
                        Text(
                            text = "ОСТАНОВИЛИСЬ ЗДЕСЬ",
                            color = Color.White,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Column(modifier = Modifier.padding(11.dp)) {
                Text(
                    text = episode.name,
                    color = if (focused) palette.focusText else palette.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = listOfNotNull(
                    episode.airDate.takeIf { it.isNotBlank() },
                    episode.runtimeMinutes.takeIf { it > 0 }?.let { "$it мин" }
                ).joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        color = if (focused) palette.focusText.copy(alpha = 0.7f) else palette.textMuted,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SourceAndVoicePickerOverlay(
    details: MediaDetails,
    initialTab: Int,
    seasonNumber: Int,
    episodeNumber: Int,
    episodes: List<EpisodeItem>,
    onChangeEpisode: (Int) -> Unit,
    preferredStudio: String,
    tvCaps: TvCapabilities,
    sources: AggregatedSources?,
    trailers: List<TrailerItem>,
    isLoading: Boolean,
    isLoadingTorrents: Boolean = false,
    isLoadingOnline: Boolean = false,
    isLoadingTrailers: Boolean = false,
    onSelectOnline: (OnlineStreamOption) -> Unit,
    onSelectTorrent: (TorrentReleaseOption, Int) -> Unit,
    onSelectTrailer: (TrailerItem) -> Unit,
    onClose: () -> Unit
) {
    val palette = LocalGlassPalette.current
    var activeTab by remember(initialTab) { mutableIntStateOf(initialTab) } // 1 = Торренты, 0 = Онлайн, 2 = Трейлеры
    var pendingSeriesTorrent by remember { mutableStateOf<TorrentReleaseOption?>(null) }
    var hadOpenedEpisodePicker by remember { mutableStateOf(false) }
    var selectedStudioFilter by remember { mutableStateOf("Все озвучки") }
    // Always show ALL available qualities by default on every TV (4K, Full HD, HD, budget TVs & boxes),
    // and use smart sorting below so 1080p/720p SDR sits at the top on Full HD TVs while 4K sits at the top on 4K TVs!
    var qualityCapFilter by remember { mutableIntStateOf(0) }
    var dynamicRangeFilter by remember { mutableStateOf("AUTO_TV") } // "AUTO_TV", "SDR", "HDR", "ANY"
    var unlimitedNetworkMode by remember { mutableStateOf(false) }

    val torrentTabFocus = remember { FocusRequester() }
    val onlineTabFocus = remember { FocusRequester() }
    val firstRowFocus = remember { FocusRequester() }
    var autoFocusedListOnce by remember { mutableStateOf(false) }
    var focusFirstRowTick by remember { mutableIntStateOf(0) }

    val onlineList = sources?.onlineStreams.orEmpty()
    val torrentList = sources?.torrents.orEmpty()
    val waitingForTorrents = isLoadingTorrents && torrentList.isEmpty()
    val waitingForOnline = isLoadingOnline && onlineList.isEmpty()
    val waitingForTrailers = isLoadingTrailers && trailers.isEmpty()

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching {
            if (activeTab == 1) torrentTabFocus.requestFocus() else onlineTabFocus.requestFocus()
        }
    }

    LaunchedEffect(isLoading, isLoadingTorrents, isLoadingOnline, onlineList.size, torrentList.size, activeTab) {
        if (!autoFocusedListOnce) {
            val activeHasRows = (activeTab == 1 && torrentList.isNotEmpty()) || (activeTab == 0 && onlineList.isNotEmpty())
            if (activeHasRows) {
                autoFocusedListOnce = true
                delay(60)
                runCatching { firstRowFocus.requestFocus() }
            }
        }
    }

    LaunchedEffect(focusFirstRowTick) {
        if (focusFirstRowTick > 0) {
            withFrameNanos { }
            runCatching { firstRowFocus.requestFocus() }
                .onFailure { runCatching { torrentTabFocus.requestFocus() } }
        }
    }

    val allStudios = remember(onlineList, torrentList) {
        val set = linkedSetOf("Все озвучки")
        torrentList.flatMap { it.studios }.forEach { if (it.isNotBlank()) set.add(it) }
        onlineList.forEach { if (it.studioName.isNotBlank()) set.add(it.studioName) }
        set.take(14).toList()
    }

    val filteredOnline = remember(onlineList, selectedStudioFilter, qualityCapFilter) {
        val byStudio = if (selectedStudioFilter == "Все озвучки") onlineList
        else onlineList.filter { VoiceNormalizer.studioMatchesPreference(it.studioName, selectedStudioFilter) }
        if (qualityCapFilter == 0) {
            byStudio
        } else {
            val byQ = byStudio.filter { opt ->
                val qLow = opt.qualityLabel.lowercase(Locale.ROOT)
                when (qualityCapFilter) {
                    2160 -> qLow.contains("4k") || qLow.contains("2160") || qLow.contains("uhd")
                    1080 -> qLow.contains("1080") || qLow.contains("full hd")
                    720 -> qLow.contains("720") || (qLow.contains("hd") && !qLow.contains("full hd") && !qLow.contains("1080") && !qLow.contains("4k"))
                    else -> true
                }
            }
            byQ
        }
    }

    val filteredTorrents = remember(
        torrentList,
        selectedStudioFilter,
        qualityCapFilter,
        dynamicRangeFilter,
        unlimitedNetworkMode,
        tvCaps,
        episodes.size,
        details.isSeries,
        preferredStudio
    ) {
        fun matchesRange(t: TorrentReleaseOption): Boolean = when (dynamicRangeFilter) {
            "AUTO_TV" -> when {
                tvCaps.supportsDolbyVision -> true
                // On non-DV TVs (both HDR10 and regular SDR Full HD TVs), only skip pure single-layer Dolby Vision
                // (which renders purple/green without DV hardware); keep ALL SDR and HDR10 releases!
                else -> t.videoType != "dolbyvision" || HDR_TAG_REGEX.containsMatchIn(t.title)
            }
            "SDR" -> t.videoType == "sdr"
            "HDR" -> t.videoType == "hdr" || t.videoType == "dolbyvision"
            else -> true
        }

        val base = torrentList.filter { t ->
            val studioOk = selectedStudioFilter == "Все озвучки" ||
                t.studios.any { VoiceNormalizer.studioMatchesPreference(it, selectedStudioFilter) }
            val qualityOk = when (qualityCapFilter) {
                2160 -> t.qualityInt >= 2000
                1080 -> t.qualityInt in 1000..1999
                720 -> t.qualityInt in 600..999
                else -> true
            }
            val rangeOk = matchesRange(t)
            val netOk = if (unlimitedNetworkMode) {
                true
            } else {
                val maxComfortBytes = if (details.isSeries) 160L * 1024 * 1024 * 1024 else 65L * 1024 * 1024 * 1024
                t.seeds >= 1 && (t.sizeBytes <= 0L || t.sizeBytes <= maxComfortBytes)
            }
            studioOk && qualityOk && rangeOk && netOk
        }

        val hasExplicitQualityOrColorFilter = qualityCapFilter != 0 ||
            dynamicRangeFilter == "SDR" ||
            dynamicRangeFilter == "HDR"
        val candidatePool = if (base.isEmpty() && !hasExplicitQualityOrColorFilter && (!unlimitedNetworkMode || dynamicRangeFilter == "AUTO_TV")) {
            torrentList.filter { t ->
                selectedStudioFilter == "Все озвучки" ||
                    t.studios.any { VoiceNormalizer.studioMatchesPreference(it, selectedStudioFilter) }
            }
        } else {
            base
        }

        // On Full HD / HD / SDR TVs (when user hasn't forced 4K filter), prioritize complete, well-seeded
        // 1080p/720p SDR releases at the top so 1-seed partial "[+9 серия]" uploads never bury full 200-seed packs!
        val totalReleasedCount = episodes.size
        if (!tvCaps.is4kDisplay && qualityCapFilter == 0) {
            candidatePool.sortedWith(
                compareBy<TorrentReleaseOption> { if (it.hasAdsWarning) 1 else 0 }
                    .thenBy { item ->
                        val cap = extractPartialTorrentMaxEpisode(item.title, totalReleasedCount)
                        if (details.isSeries && cap != null && cap < totalReleasedCount) 1 else 0
                    }
                    .thenByDescending { item ->
                        preferredStudio.isNotBlank() && item.studios.any { VoiceNormalizer.studioMatchesPreference(it, preferredStudio) }
                    }
                    .thenByDescending { if (it.seeds >= 5) 1 else 0 }
                    .thenBy { item ->
                        if (!tvCaps.anyHdrSupported && item.videoType != "sdr") 1 else 0
                    }
                    .thenBy { item ->
                        when {
                            item.qualityInt in 1000..1999 -> 0 // 1080p first on Full HD TV!
                            item.qualityInt in 600..999 -> 1   // 720p / BDRip / HDRip / WEB-DL second
                            item.qualityInt < 600 -> 2         // SD / DVDRip third
                            else -> 3                          // Heavy 4K still available right below
                        }
                    }
                    .thenByDescending { it.seeds }
            )
        } else if (details.isSeries && totalReleasedCount > 1) {
            candidatePool.sortedWith(
                compareBy<TorrentReleaseOption> { if (it.hasAdsWarning) 1 else 0 }
                    .thenBy { item ->
                        val cap = extractPartialTorrentMaxEpisode(item.title, totalReleasedCount)
                        if (cap != null && cap < totalReleasedCount) 1 else 0
                    }
                    .thenByDescending { if (it.seeds >= 5) 1 else 0 }
                    .thenByDescending { it.qualityInt }
                    .thenByDescending { it.seeds }
            )
        } else {
            candidatePool
        }
    }

    LaunchedEffect(pendingSeriesTorrent) {
        if (pendingSeriesTorrent == null && hadOpenedEpisodePicker) {
            hadOpenedEpisodePicker = false
            withFrameNanos { }
            runCatching { firstRowFocus.requestFocus() }
        }
    }

    BackHandler(enabled = pendingSeriesTorrent != null) {
        pendingSeriesTorrent = null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.glassScrim)
            .pointerInput(Unit) { detectTapGestures { onClose() } },
        contentAlignment = Alignment.Center
    ) {
        val modalShape = RoundedCornerShape(24.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth(0.90f)
                .fillMaxHeight(0.88f)
                .clip(modalShape)
                .background(palette.glassModalFill, modalShape)
                .border(1.dp, palette.accentSky.copy(alpha = 0.45f), modalShape)
                .pointerInput(Unit) { detectTapGestures { } }
        ) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 26.dp, vertical = 20.dp)
                    .focusProperties { canFocus = pendingSeriesTorrent == null }
                    .focusGroup()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        val headerSub = if (details.isSeries && seasonNumber >= 0 && episodeNumber > 0) {
                            val sLabel = if (seasonNumber == 0) "Спецвыпуски" else "Сезон $seasonNumber"
                            "${details.title} · $sLabel, Серия $episodeNumber"
                        } else {
                            "${details.title} (${details.year})"
                        }
                        Text(
                            text = headerSub,
                            color = palette.textPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val tvBadgesLine = tvCaps.featureBadges.joinToString(" · ")
                        val prefInfo = if (preferredStudio.isNotBlank()) {
                            "Ваш ТВ: $tvBadgesLine   ·   Любимая озвучка: $preferredStudio"
                        } else {
                            "Ваш ТВ: $tvBadgesLine   ·   Автоподбор лучших раздач под ваш экран"
                        }
                        Text(
                            text = prefInfo,
                            color = palette.accentSky,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    LimioActionButton(text = "✕ Закрыть", onClick = onClose)
                }

                Spacer(Modifier.height(12.dp))

                // Top contour tabs + quick filter toggles (Quality, SDR/HDR, Smart/Unlimited speed)
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item(key = "tab_torrents") {
                        val torrentTabCount = if (waitingForTorrents) "…" else filteredTorrents.size.toString()
                        LimioActionButton(
                            text = "⚡ Торренты ($torrentTabCount)",
                            primary = activeTab == 1,
                            selected = activeTab == 1,
                            modifier = Modifier.focusRequester(torrentTabFocus),
                            onClick = { activeTab = 1 }
                        )
                    }
                    item(key = "tab_online") {
                        val onlineTabCount = if (waitingForOnline) "…" else filteredOnline.size.toString()
                        LimioActionButton(
                            text = "☁ Онлайн ($onlineTabCount)",
                            primary = activeTab == 0,
                            selected = activeTab == 0,
                            modifier = Modifier.focusRequester(onlineTabFocus),
                            onClick = { activeTab = 0 }
                        )
                    }
                    if (trailers.isNotEmpty()) {
                        item(key = "tab_trailers") {
                            LimioActionButton(
                                text = "🎬 Трейлеры (${trailers.size})",
                                primary = activeTab == 2,
                                selected = activeTab == 2,
                                onClick = { activeTab = 2 }
                            )
                        }
                    }

                    if (activeTab == 0 || activeTab == 1) {
                        item(key = "filter_quality") {
                            val qLabel = when (qualityCapFilter) {
                                2160 -> "Качество: 4K UHD"
                                1080 -> "Качество: 1080p"
                                720 -> "Качество: 720p"
                                else -> "Качество: Все"
                            }
                            LimioActionButton(
                                text = qLabel,
                                selected = qualityCapFilter != 0,
                                onClick = {
                                    qualityCapFilter = when (qualityCapFilter) {
                                        0 -> 2160
                                        2160 -> 1080
                                        1080 -> 720
                                        else -> 0
                                    }
                                }
                            )
                        }
                    }

                    if (activeTab == 1) {
                        item(key = "filter_hdr") {
                            val drLabel = when (dynamicRangeFilter) {
                                "AUTO_TV" -> when {
                                    tvCaps.supportsDolbyVision -> "Цвет: Авто (DV + HDR)"
                                    tvCaps.anyHdrSupported -> "Цвет: Авто (HDR10)"
                                    else -> "Цвет: Авто (SDR)"
                                }
                                "SDR" -> "Цвет: SDR"
                                "HDR" -> "Цвет: HDR / DV"
                                else -> "Цвет: Все"
                            }
                            LimioActionButton(
                                text = drLabel,
                                selected = dynamicRangeFilter != "AUTO_TV",
                                onClick = {
                                    dynamicRangeFilter = when (dynamicRangeFilter) {
                                        "AUTO_TV" -> "SDR"
                                        "SDR" -> "HDR"
                                        "HDR" -> "ANY"
                                        else -> "AUTO_TV"
                                    }
                                }
                            )
                        }
                        item(key = "filter_network") {
                            LimioActionButton(
                                text = if (unlimitedNetworkMode) "Сеть: Все раздачи" else "Сеть: Быстрые",
                                selected = unlimitedNetworkMode,
                                onClick = { unlimitedNetworkMode = !unlimitedNetworkMode }
                            )
                        }
                    }
                }

                // Episode quick-selector row for TV Series inside BOTH Online Voiceover & Torrent pickers!
                if ((activeTab == 0 || activeTab == 1) && details.isSeries && episodes.size > 1) {
                    Spacer(Modifier.height(8.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(episodes, key = { "ep_pick_${it.episodeNumber}" }) { ep ->
                            LimioActionButton(
                                text = "${ep.episodeNumber} серия",
                                selected = ep.episodeNumber == episodeNumber,
                                onClick = { onChangeEpisode(ep.episodeNumber) }
                            )
                        }
                    }
                }

                if (activeTab != 2 && allStudios.size > 2) {
                    Spacer(Modifier.height(8.dp))
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(
                            items = allStudios,
                            key = { studio -> "studio_$studio" },
                            contentType = { "studio_filter_chip" }
                        ) { studio ->
                            LimioActionButton(
                                text = studio,
                                selected = selectedStudioFilter == studio,
                                onClick = { selectedStudioFilter = studio }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                val activeTabLoadingTitle = when {
                    activeTab == 1 && waitingForTorrents -> "Загружаем торрент-раздачи…"
                    activeTab == 0 && waitingForOnline -> "Подключаем онлайн-озвучки Full HD…"
                    activeTab == 2 && waitingForTrailers -> "Загружаем русские трейлеры…"
                    else -> ""
                }
                val activeTabLoadingSub = when (activeTab) {
                    1 -> "Ищем релизы 4K HDR и Full HD 1080p со всеми русскими озвучками"
                    0 -> "Подбираем чистые потоки без рекламы с лучшим звуком"
                    else -> "Проверяем официальные трейлеры в высоком качестве"
                }

                if (activeTabLoadingTitle.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        val loaderCardShape = RoundedCornerShape(22.dp)
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .width(420.dp)
                                .clip(loaderCardShape)
                                .liquidGlassPanel(loaderCardShape, palette)
                                .border(1.dp, palette.accentSky.copy(alpha = 0.35f), loaderCardShape)
                                .padding(horizontal = 28.dp, vertical = 24.dp)
                        ) {
                            LimioBrandEmblem(size = 44.dp, withTitaniumTile = true)
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = activeTabLoadingTitle,
                                color = palette.textPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(12.dp))
                            LimioAppleProgressPill(width = 168.dp)
                            Spacer(Modifier.height(11.dp))
                            Text(
                                text = activeTabLoadingSub,
                                color = palette.textSecondary,
                                fontSize = 12.5.sp
                            )
                        }
                    }
                } else {
                    val pickerCacheWindow = remember { LazyLayoutCacheWindow(aheadFraction = 0.85f, behindFraction = 0.45f) }
                    val pickerListState = rememberLazyListState(cacheWindow = pickerCacheWindow)
                    CompositionLocalProvider(LocalBringIntoViewSpec provides SmoothVerticalCatalogBringIntoViewSpec) {
                    LazyColumn(
                        state = pickerListState,
                        contentPadding = PaddingValues(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        if (activeTab == 0) {
                            if (filteredOnline.isEmpty()) {
                                item(key = "empty_online") {
                                    Text(
                                        text = if (onlineList.isEmpty()) {
                                            "Онлайн-потоки пока не найдены. Переключитесь на «⚡ Торренты» выше."
                                        } else {
                                            "Для выбранного фильтра переключитесь на «⚡ Торренты» выше или выберите «Все озвучки»."
                                        },
                                        color = palette.textSecondary,
                                        fontSize = 14.sp,
                                        modifier = Modifier.padding(vertical = 20.dp)
                                    )
                                }
                            } else {
                                itemsIndexed(
                                    items = filteredOnline,
                                    key = { _, it -> it.id },
                                    contentType = { _, _ -> "online_row" }
                                ) { index, stream ->
                                    OnlineStreamRowItem(
                                        option = stream,
                                        isPreferred = VoiceNormalizer.studioMatchesPreference(stream.studioName, preferredStudio),
                                        modifier = if (index == 0) Modifier.focusRequester(firstRowFocus) else Modifier,
                                        onClick = { onSelectOnline(stream) }
                                    )
                                }
                            }
                        } else if (activeTab == 1) {
                            if (filteredTorrents.isEmpty()) {
                                item(key = "empty_torrents") {
                                    Column(modifier = Modifier.padding(vertical = 18.dp)) {
                                        Text(
                                            text = if (torrentList.isEmpty()) {
                                                "Торрент-раздачи для этого материала пока не найдены."
                                            } else {
                                                "По выбранным фильтрам подходящих раздач не найдено."
                                            },
                                            color = palette.textSecondary,
                                            fontSize = 14.sp
                                        )
                                        if (torrentList.isNotEmpty() &&
                                            (qualityCapFilter != 0 || dynamicRangeFilter != "ANY" || selectedStudioFilter != "Все озвучки" || !unlimitedNetworkMode)
                                        ) {
                                            Spacer(Modifier.height(10.dp))
                                            LimioActionButton(
                                                text = "Показать все раздачи (${torrentList.size})",
                                                primary = true,
                                                onClick = {
                                                    qualityCapFilter = 0
                                                    dynamicRangeFilter = "ANY"
                                                    selectedStudioFilter = "Все озвучки"
                                                    unlimitedNetworkMode = true
                                                    focusFirstRowTick++
                                                }
                                            )
                                        }
                                    }
                                }
                            } else {
                                itemsIndexed(
                                    items = filteredTorrents,
                                    key = { _, it -> it.id },
                                    contentType = { _, _ -> "torrent_row" }
                                ) { index, tor ->
                                    val partialCap = if (details.isSeries && episodes.size > 1) {
                                        extractPartialTorrentMaxEpisode(tor.title, episodes.size)
                                    } else null
                                    val displayTor = if (partialCap != null && partialCap < episodes.size && tor.warningLabel.isBlank()) {
                                        tor.copy(warningLabel = "Только 1–$partialCap сер.")
                                    } else {
                                        tor
                                    }
                                    TorrentRowItem(
                                        torrent = displayTor,
                                        isPreferred = tor.studios.any { VoiceNormalizer.studioMatchesPreference(it, preferredStudio) },
                                        modifier = if (index == 0) Modifier.focusRequester(firstRowFocus) else Modifier,
                                        onClick = {
                                            if (details.isSeries && episodes.size > 1) {
                                                hadOpenedEpisodePicker = true
                                                pendingSeriesTorrent = tor
                                            } else {
                                                onSelectTorrent(tor, episodeNumber)
                                            }
                                        }
                                    )
                                }
                            }
                        } else {
                            if (trailers.isEmpty()) {
                                item(key = "empty_trailers") {
                                    Text(
                                        text = "Для этого проекта русских трейлеров пока не найдено.",
                                        color = palette.textSecondary,
                                        fontSize = 14.sp,
                                        modifier = Modifier.padding(vertical = 20.dp)
                                    )
                                }
                            } else {
                                itemsIndexed(
                                    items = trailers,
                                    key = { _, it -> it.videoId },
                                    contentType = { _, _ -> "online_row" }
                                ) { index, tr ->
                                    OnlineStreamRowItem(
                                        option = OnlineStreamOption(
                                            id = tr.videoId,
                                            providerName = tr.channelName.ifBlank { "Русский трейлер" },
                                            studioName = tr.title,
                                            qualityLabel = tr.durationText.ifBlank { "HD" },
                                            audioFormatLabel = "Официальный видеоролик",
                                            streamUrl = ""
                                        ),
                                        isPreferred = index == 0,
                                        leadingPrefix = "🎬 ",
                                        modifier = if (index == 0) Modifier.focusRequester(firstRowFocus) else Modifier,
                                        onClick = { onSelectTrailer(tr) }
                                    )
                                }
                            }
                        }
                    }
                    }
                }
            }
        }

        // IMMEDIATE EPISODE SELECTOR STEP WHEN LAUNCHING A SERIES TORRENT PACK!
        val pendingSeriesTorrentSnap = pendingSeriesTorrent
        if (pendingSeriesTorrentSnap != null) {
            val chosenTor = pendingSeriesTorrentSnap
            val partialCap = remember(chosenTor.title, episodes.size) {
                extractPartialTorrentMaxEpisode(chosenTor.title, episodes.size)
            }
            val targetEpFocus = remember { FocusRequester() }
            val epListState = rememberLazyListState()
            val selEpIndex = remember(episodes, episodeNumber) {
                episodes.indexOfFirst { it.episodeNumber == episodeNumber }.coerceAtLeast(0)
            }

            LaunchedEffect(chosenTor.id) {
                if (selEpIndex > 2) {
                    try {
                        epListState.scrollToItem((selEpIndex - 1).coerceAtLeast(0))
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                    }
                }
                withFrameNanos { }
                runCatching { targetEpFocus.requestFocus() }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xD9050811))
                    .pointerInput(Unit) { detectTapGestures { pendingSeriesTorrent = null } },
                contentAlignment = Alignment.Center
            ) {
                val epModalShape = RoundedCornerShape(24.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth(0.76f)
                        .fillMaxHeight(0.82f)
                        .clip(epModalShape)
                        .background(palette.glassModalFill, epModalShape)
                        .border(1.dp, palette.accentSky.copy(alpha = 0.5f), epModalShape)
                        .pointerInput(Unit) { detectTapGestures { } }
                        .padding(horizontal = 26.dp, vertical = 20.dp)
                ) {
                    val pickSeasonTitle = if (seasonNumber == 0) "Спецвыпуски" else "Сезон $seasonNumber"
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Выберите серию для запуска · $pickSeasonTitle",
                                color = palette.textPrimary,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${chosenTor.videoBadge}  ·  ${chosenTor.sizeLabel}  ·  ▲ ${chosenTor.seeds} сидов  ·  ${chosenTor.title}",
                                color = palette.accentSky,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        LimioActionButton(
                            text = "← Назад к раздачам",
                            onClick = { pendingSeriesTorrent = null }
                        )
                    }

                    if (partialCap != null && partialCap < episodes.size) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "⚠ В этой раздаче залиты только серии 1–$partialCap из ${episodes.size}. Для более поздних серий выберите полную раздачу.",
                            color = Color(0xFFFBBF24),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    LazyColumn(
                        state = epListState,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        itemsIndexed(
                            items = episodes,
                            key = { _, ep -> "tor_ep_${ep.seasonNumber}_${ep.episodeNumber}" },
                            contentType = { _, _ -> "online_row" }
                        ) { idx, ep ->
                            val outOfPack = partialCap != null && ep.episodeNumber > partialCap
                            val epTitleText = buildString {
                                append("${ep.episodeNumber} серия")
                                val cleanName = ep.name.trim()
                                if (cleanName.isNotBlank() &&
                                    !cleanName.equals("Эпизод ${ep.episodeNumber}", ignoreCase = true) &&
                                    !cleanName.equals("Серия ${ep.episodeNumber}", ignoreCase = true)
                                ) {
                                    append(" — $cleanName")
                                }
                            }
                            val subMeta = buildList {
                                if (ep.airDate.isNotBlank()) add(ep.airDate)
                                if (ep.runtimeMinutes > 0) add("${ep.runtimeMinutes} мин")
                                if (outOfPack) add("⚠ нет в этой раздаче (только 1–$partialCap)")
                            }.joinToString("  ·  ")

                            OnlineStreamRowItem(
                                option = OnlineStreamOption(
                                    id = "pick_ep_${ep.episodeNumber}",
                                    providerName = subMeta.ifBlank { pickSeasonTitle },
                                    studioName = epTitleText,
                                    qualityLabel = if (outOfPack) "Нет в паке" else "▶ Запустить",
                                    audioFormatLabel = if (ep.episodeNumber == episodeNumber) "Выбранная серия" else pickSeasonTitle,
                                    streamUrl = "",
                                    warningLabel = if (outOfPack) "1–$partialCap сер." else ""
                                ),
                                isPreferred = ep.episodeNumber == episodeNumber,
                                leadingPrefix = "",
                                modifier = if (idx == selEpIndex) Modifier.focusRequester(targetEpFocus) else Modifier,
                                onClick = {
                                    pendingSeriesTorrent = null
                                    onSelectTorrent(chosenTor, ep.episodeNumber)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

private val HDR_TAG_REGEX = Regex("""\bHDR(?:10\+?)?\b""", RegexOption.IGNORE_CASE)
private val PLUS_EP_CAP_REGEX = Regex("""\[\+\s*(\d{1,3})\s*сер""", RegexOption.IGNORE_CASE)
private val RANGE_OF_TOTAL_EP_REGEX = Regex(
    """(?:0?\d+x|\b)0?1\s*[-–—]\s*0?(\d{1,3})\s*(?:сер[а-я.]*\s*)?из\s*(\d{1,3})\b""",
    RegexOption.IGNORE_CASE
)

internal fun extractPartialTorrentMaxEpisode(rawTitle: String, totalReleasedInSeason: Int): Int? {
    if (rawTitle.isBlank()) return null
    val plusMatch = PLUS_EP_CAP_REGEX.find(rawTitle)
    if (plusMatch != null) {
        val cap = plusMatch.groupValues[1].toIntOrNull()
        if (cap != null && cap > 0 && (totalReleasedInSeason <= 0 || cap < totalReleasedInSeason)) {
            return cap
        }
    }
    val rangeOfTotal = RANGE_OF_TOTAL_EP_REGEX.find(rawTitle)
    if (rangeOfTotal != null) {
        val endEp = rangeOfTotal.groupValues[1].toIntOrNull()
        val totalEp = rangeOfTotal.groupValues[2].toIntOrNull()
        if (endEp != null && totalEp != null && endEp in 1 until totalEp) {
            return endEp
        }
    }
    return null
}

private val SourceRowShape = RoundedCornerShape(14.dp)
private val SourceBadgeShape = RoundedCornerShape(8.dp)

/**
 * Honest bitrate-and-seed-aware speed indicator for torrent releases:
 * Prevents sluggish 60-80 GB BDRemuxes with 20 stale indexer seeds from being mislabeled "Мгновенный старт",
 * while well-seeded streams (e.g. 10 GB / 30+ seeds or 42 GB / 60+ seeds) keep instant-start classification.
 */
internal fun classifyTorrentSpeed(torrent: TorrentReleaseOption): Pair<String, Boolean> {
    val seeds = torrent.seeds
    val sizeGb = if (torrent.sizeBytes > 0L) torrent.sizeBytes / (1024.0 * 1024.0 * 1024.0) else 0.0
    return when {
        (seeds >= 25 && sizeGb <= 26.0) || (seeds >= 55 && sizeGb <= 52.0) || seeds >= 90 ->
            "▲ $seeds · Мгновенный старт" to true
        (seeds >= 10 && sizeGb <= 36.0) || seeds >= 25 ->
            "▲ $seeds · Хорошая скорость" to true
        seeds >= 8 && sizeGb > 36.0 ->
            "▲ $seeds · Тяжёлый файл · быстрый Wi-Fi" to false
        else ->
            "▲ $seeds · Мало раздающих" to false
    }
}

@Composable
private fun OnlineStreamRowItem(
    option: OnlineStreamOption,
    isPreferred: Boolean,
    leadingPrefix: String = "🎙 ",
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    var focused by remember { mutableStateOf(false) }
    val scaleState = rememberFluidFocusScale(focused, focusedScale = 1.015f)
    val shape = SourceRowShape

    Surface(
        color = when {
            focused -> palette.focusFill
            isPreferred -> palette.accentFill
            else -> Color.Transparent
        },
        shape = shape,
        border = BorderStroke(
            width = if (focused) 2.dp else 1.dp,
            color = if (focused) palette.focusBorder
            else if (isPreferred) palette.accentSky
            else palette.glassSubtleBorder
        ),
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .background(palette.glassCardFill, shape)
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "$leadingPrefix${option.studioName}",
                        color = if (focused) palette.focusText else palette.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (option.warningLabel.isNotBlank()) {
                        WarningPillBadge(text = option.warningLabel, parentFocused = focused)
                    }
                }
                Text(
                    text = "${option.audioFormatLabel}  ·  ${option.providerName}",
                    color = if (focused) palette.focusText.copy(alpha = 0.75f) else palette.textSecondary,
                    fontSize = 12.sp
                )
            }
            Surface(
                color = if (focused) palette.focusText.copy(alpha = 0.12f) else palette.accentFill,
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = option.qualityLabel,
                    color = if (focused) palette.focusText else palette.accentSky,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun TorrentRowItem(
    torrent: TorrentReleaseOption,
    isPreferred: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    var focused by remember { mutableStateOf(false) }
    val scaleState = rememberFluidFocusScale(focused, focusedScale = 1.015f)
    val shape = SourceRowShape

    Surface(
        color = when {
            focused -> palette.focusFill
            isPreferred -> palette.accentFill
            else -> Color.Transparent
        },
        shape = shape,
        border = BorderStroke(
            width = if (focused) 2.dp else 1.dp,
            color = if (focused) palette.focusBorder
            else if (isPreferred) palette.accentSky
            else palette.glassSubtleBorder
        ),
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .background(palette.glassCardFill, shape)
            .onFocusChanged { focused = it.isFocused }
            .tvClickable(onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                val studiosLabel = if (torrent.studios.isNotEmpty()) {
                    "🎙 " + torrent.studios.joinToString(", ")
                } else {
                    "🎙 Дубляж / Оригинальная озвучка"
                }
                Text(
                    text = studiosLabel,
                    color = if (focused) palette.focusText else palette.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val sizeInfo = torrent.sizeLabel.takeIf { it.isNotBlank() }?.let { "   ·   $it" }.orEmpty()
                    val trackerInfo = torrent.tracker.takeIf { it.isNotBlank() }?.let { "   ·   $it" }.orEmpty()
                    Text(
                        text = "🔊 ${torrent.audioFormatBadge}$sizeInfo$trackerInfo",
                        color = if (focused) palette.focusText.copy(alpha = 0.8f) else palette.accentSky,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (torrent.warningLabel.isNotBlank()) {
                        WarningPillBadge(text = torrent.warningLabel, parentFocused = focused)
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End) {
                Surface(
                    color = if (focused) palette.focusText.copy(alpha = 0.12f) else palette.accentFill,
                    shape = SourceBadgeShape
                ) {
                    Text(
                        text = torrent.videoBadge,
                        color = if (focused) palette.focusText else palette.accentSky,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
                Spacer(Modifier.height(5.dp))
                val (speedText, isFastGreen) = remember(torrent.seeds, torrent.sizeBytes) {
                    classifyTorrentSpeed(torrent)
                }
                Text(
                    text = speedText,
                    color = if (focused) palette.focusText else if (isFastGreen) palette.seedGreen else palette.textSecondary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun WarningPillBadge(
    text: String,
    parentFocused: Boolean
) {
    Surface(
        color = if (parentFocused) Color(0x26DC2626) else Color(0x29FB7185),
        shape = RoundedCornerShape(7.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (parentFocused) Color(0x99DC2626) else Color(0x77FB7185)
        )
    ) {
        Text(
            text = "⚠ $text",
            color = if (parentFocused) Color(0xFFB91C1C) else Color(0xFFFDA4AF),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
fun PersonFilmographyScreen(
    person: PersonDetails?,
    isLoading: Boolean,
    onSelectMedia: (MediaCard) -> Unit,
    onBack: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val initialFocus = remember { FocusRequester() }
    val backBtnFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var topFocused by remember { mutableStateOf(false) }
    var topFocusTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(topFocused, topFocusTick) {
        if (topFocused) {
            withFrameNanos { }
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                listState.animateScrollToItem(0, 0)
            }
        }
    }

    LaunchedEffect(isLoading, person?.id, person?.credits?.size) {
        if (person != null) {
            for (attempt in 0 until 8) {
                withFrameNanos { }
                val ok = if (person.credits.isNotEmpty()) {
                    runCatching { initialFocus.requestFocus() }.isSuccess
                } else {
                    runCatching { backBtnFocus.requestFocus() }.isSuccess
                }
                if (ok) break
                delay(30)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.stageBg)
            .padding(horizontal = 36.dp, vertical = 24.dp)
    ) {
        if (person == null) {
            if (isLoading) {
                CircularProgressIndicator(
                    color = palette.accentSky,
                    modifier = Modifier.align(Alignment.Center)
                )
            } else {
                LaunchedEffect(Unit) {
                    withFrameNanos { }
                    runCatching { backBtnFocus.requestFocus() }
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Text("Не удалось загрузить фильмографию", color = palette.textPrimary, fontSize = 18.sp)
                    Spacer(Modifier.height(14.dp))
                    LimioActionButton(
                        text = "← Назад",
                        primary = true,
                        modifier = Modifier.focusRequester(backBtnFocus),
                        onClick = onBack
                    )
                }
            }
            return
        }

        val movies = person.credits.filter { it.mediaType == "movie" }
        val series = person.credits.filter { it.mediaType == "tv" }

        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(22.dp)) {
            item(key = "person_header") {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.onFocusChanged {
                        if (it.hasFocus) {
                            topFocused = true
                            topFocusTick++
                        }
                    }
                ) {
                    Box(
                        modifier = Modifier
                            .size(104.dp)
                            .clip(CircleShape)
                            .background(palette.cardPlaceholder)
                            .border(1.dp, palette.glassSubtleBorder, CircleShape)
                    ) {
                        if (person.photoUrl.isNotBlank()) {
                            LimioRemoteImage(
                                url = person.photoUrl,
                                contentDescription = person.name,
                                contentScale = ContentScale.Crop,
                                maxPixelDim = 520,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = person.name,
                            color = palette.textPrimary,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        val sub = listOfNotNull(
                            person.birthYear.takeIf { it.isNotBlank() }?.let { "Род. $it" },
                            "${person.credits.size} проектов в каталоге"
                        ).joinToString(" · ")
                        Text(text = sub, color = palette.accentSky, fontSize = 13.sp)
                        if (person.biography.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = person.biography,
                                color = palette.textSecondary,
                                fontSize = 12.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    LimioActionButton(
                        text = "← Назад",
                        primary = true,
                        modifier = Modifier.focusRequester(backBtnFocus),
                        onClick = onBack
                    )
                }
            }

            if (isLoading && series.isEmpty() && movies.isEmpty()) {
                item(key = "person_loading") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(top = 8.dp)
                    ) {
                        CircularProgressIndicator(color = palette.accentSky, modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Text("Загружаем фильмографию…", color = palette.textSecondary, fontSize = 13.5.sp)
                    }
                }
            }

            if (series.isNotEmpty()) {
                item(key = "person_series", contentType = "person_shelf") {
                    Column {
                        Text(
                            text = "Сериалы и ТВ-проекты (${series.size})",
                            color = palette.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(10.dp))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            itemsIndexed(
                                items = series,
                                key = { _, it -> it.mediaKey },
                                contentType = { _, _ -> "poster_card" }
                            ) { idx, card ->
                                PosterMediaCard(
                                    card = card,
                                    modifier = if (idx == 0) Modifier.focusRequester(initialFocus) else Modifier,
                                    onClick = { onSelectMedia(card) }
                                )
                            }
                        }
                    }
                }
            }

            if (movies.isNotEmpty()) {
                item(key = "person_movies", contentType = "person_shelf") {
                    Column {
                        Text(
                            text = "Фильмы с участием (${movies.size})",
                            color = palette.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(10.dp))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            itemsIndexed(
                                items = movies,
                                key = { _, it -> it.mediaKey },
                                contentType = { _, _ -> "poster_card" }
                            ) { idx, card ->
                                PosterMediaCard(
                                    card = card,
                                    modifier = if (series.isEmpty() && idx == 0) Modifier.focusRequester(initialFocus) else Modifier,
                                    onClick = { onSelectMedia(card) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
