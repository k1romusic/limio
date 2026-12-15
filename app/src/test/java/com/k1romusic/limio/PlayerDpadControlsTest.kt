package com.k1romusic.limio

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyPress
import androidx.test.core.app.ApplicationProvider
import com.k1romusic.limio.data.AggregatedSources
import com.k1romusic.limio.model.CastMember
import com.k1romusic.limio.model.EpisodeItem
import com.k1romusic.limio.model.MediaCard
import com.k1romusic.limio.model.MediaDetails
import com.k1romusic.limio.model.MotionMode
import com.k1romusic.limio.model.OnlineStreamOption
import com.k1romusic.limio.model.PlaybackRequest
import com.k1romusic.limio.model.SeasonSummary
import com.k1romusic.limio.model.SkipSegment
import com.k1romusic.limio.model.SubtitleTrackOption
import com.k1romusic.limio.model.TorrentReleaseOption
import com.k1romusic.limio.player.LimioPlayerScreen
import com.k1romusic.limio.ui.DarkLiquidGlass
import com.k1romusic.limio.ui.DetailsScreen
import com.k1romusic.limio.ui.LightLiquidGlass
import com.k1romusic.limio.ui.LimioBrowseRoot
import com.k1romusic.limio.ui.LimioViewModel
import com.k1romusic.limio.ui.LocalGlassPalette
import com.k1romusic.limio.ui.ScreenRoute
import com.k1romusic.limio.util.MemcSupportKind
import com.k1romusic.limio.util.TvCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class PlayerDpadControlsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val screenshotDir: File? = System.getProperty("limio.test.screenshots")?.takeIf { it.isNotBlank() }?.let(::File)

    private fun sendRemoteKey(rule: ComposeContentTestRule, keyCode: Int, advanceMs: Long = 160L) {
        val now = android.os.SystemClock.uptimeMillis()
        rule.onRoot().performKeyPress(
            KeyEvent(AndroidKeyEvent(now, now, AndroidKeyEvent.ACTION_DOWN, keyCode, 0))
        )
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeBy(30L)
        rule.onRoot().performKeyPress(
            KeyEvent(AndroidKeyEvent(now, now + 25, AndroidKeyEvent.ACTION_UP, keyCode, 0))
        )
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeBy(advanceMs)
    }

    private fun captureRootPng(activity: Activity?, fileName: String) {
        val dir = screenshotDir ?: return
        if (activity == null || !dir.exists()) return
        runCatching {
            val view = activity.window.decorView
            if (view.width > 0 && view.height > 0) {
                val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                view.draw(canvas)
                FileOutputStream(File(dir, fileName)).use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 92, out)
                }
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun fullPlayerDpadRemoteWalkthroughAllButtons() {
        composeRule.mainClock.autoAdvance = false

        var savedStudio = ""
        var switchedToEpisode = -1
        var cycledMemcCount = 0
        var activityRef: Activity? = null

        val episodes = listOf(
            EpisodeItem(1, 1, "Первая серия", "", "", "2026-01-01", 48, 8.4, true),
            EpisodeItem(1, 2, "Вторая серия", "", "", "2026-01-08", 50, 8.6, true),
            EpisodeItem(1, 3, "Третья серия", "", "", "2026-01-15", 52, 8.8, true)
        )

        val altStreams = listOf(
            OnlineStreamOption(
                id = "s0",
                providerName = "Основной кинозал",
                studioName = "Дубляж",
                qualityLabel = "Full HD 1080p",
                audioFormatLabel = "Чистый звук · Без рекламы",
                streamUrl = "https://example.invalid/stream.mpd",
                preferredAudioIndex = 0,
                allVoicesInStream = listOf("Дубляж", "Red Head Sound")
            ),
            OnlineStreamOption(
                id = "s1",
                providerName = "Основной кинозал",
                studioName = "Red Head Sound",
                qualityLabel = "Full HD 1080p",
                audioFormatLabel = "Чистый звук · Без рекламы",
                streamUrl = "https://example.invalid/stream_rhs.mpd",
                preferredAudioIndex = 1,
                allVoicesInStream = listOf("Дубляж", "Red Head Sound")
            ),
            OnlineStreamOption(
                id = "s2",
                providerName = "Дополнительный зал",
                studioName = "Озвучка (ранний релиз)",
                qualityLabel = "Full HD 1080p",
                audioFormatLabel = "Чистый звук",
                streamUrl = "https://example.invalid/stream_ads.m3u8",
                hasAdsWarning = true,
                warningLabel = "Возможна реклама"
            )
        )

        val req = PlaybackRequest(
            mediaKey = "tv:95396",
            mediaId = 95396,
            mediaType = "tv",
            title = "Разделение",
            subtitle = "Сезон 1 · Серия 2 — Вторая серия",
            originalTitle = "Severance",
            posterUrl = "",
            backdropUrl = "",
            year = "2025",
            rating = 8.6,
            imdbId = "",
            seasonNumber = 1,
            episodeNumber = 2,
            episodeTitle = "Вторая серия",
            seasonEpisodes = episodes,
            streamUrl = "",
            startPositionMs = 20_000L,
            selectedStudio = "Дубляж",
            selectedAudioFormat = "Чистый звук",
            knownStreamVoices = listOf("Дубляж", "Red Head Sound"),
            externalSubtitles = listOf(SubtitleTrackOption("Русские субтитры", "https://example.invalid/ru.vtt", "ru")),
            embeddedSkips = listOf(SkipSegment("intro", 10_000L, 85_000L)),
            alternativeStreams = altStreams
        )

        val flagshipTvCaps = TvCapabilities(
            deviceModel = "Haier MatrixTV AEL",
            socPlatform = "mt5889",
            isTvDevice = true,
            displayWidth = 3840,
            displayHeight = 2160,
            maxRefreshRateHz = 60f,
            supportedRefreshRatesHz = listOf(60),
            supports120Hz = false,
            supportsSeamless24pOrAfr = false,
            supportsDolbyVision = true,
            supportsHdr10Plus = false,
            supportsHdr10 = true,
            supportsHlg = true,
            supportsWideColorGamut = true,
            maxLuminanceNits = 500,
            memcSupport = MemcSupportKind.BUILTIN_TV_CHIP,
            tvSystemMemcLevel = 2,
            hasAiUpscaler = true,
            hwAv1 = true,
            hwHevc10Bit = true,
            hwVp9Hdr = true,
            hwDolbyVisionDecoder = true,
            supportsDolbyAtmos = true,
            supportsDolbyDigitalPlus = true,
            supportsDts = false,
            hasSpatializer = true,
            hasHdmiAudioSink = false
        )

        composeRule.setContent {
            activityRef = androidx.compose.ui.platform.LocalContext.current as? Activity
            LimioPlayerScreen(
                request = req,
                motionMode = MotionMode.MEMC_AUTO,
                tvCapabilities = flagshipTvCaps,
                onCycleMotionMode = { cycledMemcCount++ },
                onSaveProgress = { _, _, studio, _ -> savedStudio = studio },
                onSwitchEpisode = { ep, _ -> switchedToEpisode = ep.episodeNumber },
                onClose = {}
            )
        }
        composeRule.mainClock.advanceTimeBy(250L)
        Thread.sleep(120L)
        composeRule.mainClock.advanceTimeBy(250L)

        // 1. At launch, player opens cleanly without cluttering bottom menu; Skip Intro prompt & Apple loader are active,
        // and pressing DPAD_UP opens the full player menu ("Сезон 1 · Серия 2 — Вторая серия" + bottom controls)!
        composeRule.onNodeWithText("Пропустить заставку · OK").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Сезон 1 · Серия 2 — Вторая серия").fetchSemanticsNodes().isEmpty())
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_UP)
        composeRule.onNodeWithText("Разделение").assertIsDisplayed()
        composeRule.onNodeWithText("Сезон 1 · Серия 2 — Вторая серия").assertIsDisplayed()

        // 2. Play/Pause via D-Pad OK (23) -> Pause & Resume + Hardware MEDIA_PLAY_PAUSE (85)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithText("Разделение").assertIsDisplayed()
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)

        // 3. Test Rewind (1 left from Play/Pause) & Previous Episode (2 left from Play/Pause)!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_LEFT) // FastRewind
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_LEFT) // SkipPrevious
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, switchedToEpisode)

        // 4. Move right: SkipPrevious -> FastRewind -> PlayPause -> FastForward -> SkipNext!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT) // FastRewind
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT) // PlayPause
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT) // FastForward
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT) // SkipNext
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(3, switchedToEpisode)

        // 5. Move 1 right from SkipNext -> MusicNote (Audio / Voiceover) -> press OK!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithText("Озвучка и звук").assertIsDisplayed()
        composeRule.onNodeWithText("Red Head Sound").assertIsDisplayed()
        captureRootPng(activityRef, "limio_v16_player_audio.png")

        // Select "Red Head Sound" via DPAD_DOWN + OK!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_DOWN)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("Red Head Sound", savedStudio)

        // 6. Focus restored onto MusicNote -> 1 right = Subtitles -> press OK!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithText("Субтитры").assertIsDisplayed()
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)

        // 7. Focus restored onto Subtitles -> 1 right = Quality ("HD") -> press OK!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithText("Качество видео").assertIsDisplayed()
        captureRootPng(activityRef, "limio_v16_player_quality.png")
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)

        // 8. Focus restored onto Quality -> 1 right = dedicated MEMC button -> press OK!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithText("Уплавнялка ТВ (MEMC)").assertIsDisplayed()
        composeRule.onNodeWithText("MEMC: Макс").assertIsDisplayed()
        captureRootPng(activityRef, "limio_v161_player_memc.png")
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_DOWN)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, cycledMemcCount)

        // 9. Focus restored onto MEMC -> 1 right = Aspect ("Экран") -> select "Заполнить"!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithText("Экран").assertIsDisplayed()
        composeRule.onNodeWithText("Заполнить").assertIsDisplayed()
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_DOWN)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)

        // 10. Focus restored onto Aspect -> 1 right = MoreVert ("Меню") -> test Speed, MEMC, Files List!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithText("Меню").assertIsDisplayed()
        composeRule.onNodeWithText("Уплавнялка ТВ (MEMC)").assertIsDisplayed()
        composeRule.onNodeWithText("Список файлов").assertIsDisplayed()
        captureRootPng(activityRef, "limio_v16_player_menu.png")

        // Navigate down twice inside "Меню": Скорость (0) -> Таймер сна (1) -> Уплавнялка ТВ (MEMC) (2) -> press OK!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_DOWN)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_DOWN)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(2, cycledMemcCount)

        // Navigate down twice more: Качество видео (3) -> Список файлов (4) -> press OK!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_DOWN)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_DOWN)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithText("Список файлов").assertIsDisplayed()
        composeRule.onNodeWithText("1. Первая серия").assertIsDisplayed()
        composeRule.onNodeWithText("3. Третья серия").assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun fullAppCurtainDetailsAndTorrentsRemoteWalkthrough() {
        composeRule.mainClock.autoAdvance = false

        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = LimioViewModel(app)
        var activityRef: Activity? = null

        // Seed rich deterministic Details + 4K HDR / SDR / 1080p Torrents into ViewModel state
        // so we test 100% of Curtain, Details 4-button card, Torrent filters, and Torrent->Player launch!
        val sampleDetails = MediaDetails(
            id = 95396,
            mediaType = "tv",
            title = "Разделение",
            originalTitle = "Severance",
            year = "2025",
            releaseDate = "2025-01-17",
            rating = 8.7,
            runtimeText = "50 мин",
            countries = "США",
            genres = listOf("Фантастика", "Триллер", "Драма"),
            tagline = "",
            overview = "Руководство компании разделяет воспоминания сотрудников о работе и личной жизни.",
            posterUrl = "",
            backdropUrl = "",
            imdbId = "tt11280740",
            statusText = "Идёт показ",
            seasons = listOf(
                SeasonSummary(1, "Сезон 1", 9, "2022-02-18", ""),
                SeasonSummary(2, "Сезон 2", 10, "2025-01-17", "")
            ),
            franchiseTitle = "",
            franchiseParts = emptyList(),
            cast = listOf(CastMember(1, "Адам Скотт", "Марк Скаут", "")),
            similar = listOf(MediaCard(2, "tv", "Укрытие", "Silo", "", "", "2024", 8.2, "2024", ""))
        )

        val sampleEpisodes = listOf(
            EpisodeItem(1, 1, "Хорошие новости об аде", "", "", "2022-02-18", 55, 8.5, true),
            EpisodeItem(1, 2, "Половина петли", "", "", "2022-02-18", 49, 8.7, true)
        )

        val sampleTorrents = listOf(
            TorrentReleaseOption(
                id = "rutracker_0",
                title = "Разделение / Severance [S01] WEB-DL 2160p Dolby Vision HDR",
                tracker = "RuTracker",
                magnet = "magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                sizeLabel = "42.4 ГБ",
                sizeBytes = 42_400_000_000L,
                seeds = 172,
                peers = 19,
                qualityInt = 2160,
                videoType = "dolbyvision",
                videoBadge = "Ультра 4K HDR",
                audioFormatBadge = "Объёмный звук Dolby Atmos",
                studios = listOf("Дубляж", "Red Head Sound", "LostFilm"),
                seasons = listOf(1)
            ),
            TorrentReleaseOption(
                id = "rutor_1",
                title = "Разделение / Severance [S01] WEB-DL 2160p SDR",
                tracker = "Rutor",
                magnet = "magnet:?xt=urn:btih:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                sizeLabel = "38.1 ГБ",
                sizeBytes = 38_100_000_000L,
                seeds = 70,
                peers = 8,
                qualityInt = 2160,
                videoType = "sdr",
                videoBadge = "Ультра 4K",
                audioFormatBadge = "Объёмный звук 5.1",
                studios = listOf("Дубляж", "TVShows"),
                seasons = listOf(1)
            ),
            TorrentReleaseOption(
                id = "kinozal_2",
                title = "Разделение / Severance [S01] WEB-DL 1080p",
                tracker = "Kinozal",
                magnet = "magnet:?xt=urn:btih:cccccccccccccccccccccccccccccccccccccccc",
                sizeLabel = "16.8 ГБ",
                sizeBytes = 16_800_000_000L,
                seeds = 95,
                peers = 12,
                qualityInt = 1080,
                videoType = "sdr",
                videoBadge = "Full HD 1080p",
                audioFormatBadge = "Чистый звук",
                studios = listOf("Red Head Sound", "Кубик в Кубе"),
                seasons = listOf(1)
            )
        )

        // Inject state via reflection into ViewModel so we don't depend on external network latency
        fun setVmState(fieldName: String, value: Any?) {
            val f = LimioViewModel::class.java.getDeclaredField(fieldName)
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            (f.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<Any?>).value = value
        }

        // Cancel background initial network fetch & inject deterministic catalog rows cleanly on UI thread
        composeRule.setContent {
            activityRef = androidx.compose.ui.platform.LocalContext.current as? Activity
            val isDark by vm.storage.isDarkTheme.collectAsState()
            val motionMode by vm.storage.motionMode.collectAsState()
            val palette = if (isDark) DarkLiquidGlass else LightLiquidGlass
            CompositionLocalProvider(LocalGlassPalette provides palette) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    val route by vm.currentRoute.collectAsState()
                    when (val r = route) {
                        ScreenRoute.Browse -> LimioBrowseRoot(vm = vm)
                        is ScreenRoute.Details -> DetailsScreen(vm = vm)
                        is ScreenRoute.Player -> LimioPlayerScreen(
                            request = r.request,
                            motionMode = motionMode,
                            onCycleMotionMode = { vm.storage.cycleMotionMode() },
                            onSaveProgress = { _, _, _, _ -> },
                            onSwitchEpisode = { _, _ -> },
                            onClose = { vm.navigateBack() }
                        )
                        is ScreenRoute.Person -> {}
                    }
                }
            }
        }
        composeRule.runOnIdle {
            val cacheField = LimioViewModel::class.java.getDeclaredField("sectionRowsCache")
            cacheField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val cache = cacheField.get(vm) as HashMap<com.k1romusic.limio.model.NavSection, List<com.k1romusic.limio.model.CatalogRow>>
            cache[com.k1romusic.limio.model.NavSection.SERIES] = listOf(
                com.k1romusic.limio.model.CatalogRow(
                    id = "popular",
                    title = "Популярное сейчас",
                    items = listOf(
                        MediaCard(95396, "tv", "Разделение", "Severance", "", "https://example.invalid/bg.jpg", "2025", 8.7, "2025", "Описание")
                    )
                )
            )
            vm.selectSection(com.k1romusic.limio.model.NavSection.SERIES)
            setVmState("_isLoadingSection", false)
            setVmState(
                "_tvCapabilities",
                TvCapabilities(
                    deviceModel = "Smart 4K TV",
                    socPlatform = "mt5889",
                    isTvDevice = true,
                    displayWidth = 3840,
                    displayHeight = 2160,
                    maxRefreshRateHz = 120f,
                    supportedRefreshRatesHz = listOf(24, 50, 60, 120),
                    supports120Hz = true,
                    supportsSeamless24pOrAfr = true,
                    supportsDolbyVision = true,
                    supportsHdr10Plus = true,
                    supportsHdr10 = true,
                    supportsHlg = true,
                    supportsWideColorGamut = true,
                    maxLuminanceNits = 1000,
                    memcSupport = MemcSupportKind.BUILTIN_TV_CHIP,
                    tvSystemMemcLevel = 2,
                    hasAiUpscaler = true,
                    hwAv1 = true,
                    hwHevc10Bit = true,
                    hwVp9Hdr = true,
                    hwDolbyVisionDecoder = true,
                    supportsDolbyAtmos = true,
                    supportsDolbyDigitalPlus = true,
                    supportsDts = true,
                    hasSpatializer = true,
                    hasHdmiAudioSink = true
                )
            )
        }
        composeRule.mainClock.advanceTimeBy(500L)

        // 1. Browse screen: capture Winter Snowflakes & Autumn Leaves, test Sliding Glass Curtain!
        composeRule.onNodeWithText("Популярное сейчас").assertIsDisplayed()
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_LEFT, advanceMs = 350L)
        composeRule.onNodeWithText("LIMIO").assertIsDisplayed()
        composeRule.onNodeWithText("Фильмы").assertIsDisplayed()
        captureRootPng(activityRef, "limio_v161_snowflakes.png")

        // Cycle atmosphere WINTER -> COSMOS -> AUTUMN to capture curved Autumn Leaves too!
        composeRule.runOnIdle {
            vm.storage.cycleAtmosphere() // COSMOS
            vm.storage.cycleAtmosphere() // AUTUMN
        }
        composeRule.mainClock.advanceTimeBy(300L)
        captureRootPng(activityRef, "limio_v161_autumn_leaves.png")
        composeRule.runOnIdle {
            vm.storage.cycleAtmosphere() // NONE
            vm.storage.cycleAtmosphere() // back to WINTER
        }

        // Press DPAD_RIGHT -> Curtain slides smoothly off-screen!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, advanceMs = 350L)

        // 2. Navigate to Details screen with 5 buttons ("▶ Смотреть · С1 Е1", "🎙 Озвучка", "⚡ Торренты", "🎬 Трейлер", "☆ В Избранное")
        composeRule.runOnIdle {
            setVmState("_currentRoute", ScreenRoute.Details("tv", 95396))
            setVmState("_isLoadingDetails", false)
            setVmState("_activeDetails", sampleDetails)
            setVmState("_isLoadingEpisodes", false)
            setVmState("_seasonEpisodes", sampleEpisodes)
        }
        composeRule.mainClock.advanceTimeBy(350L)

        composeRule.onNodeWithText("▶ Смотреть · С1 Е1").assertIsDisplayed()
        composeRule.onNodeWithText("🎙 Озвучка").assertIsDisplayed()
        composeRule.onNodeWithText("⚡ Торренты").assertIsDisplayed()
        composeRule.onNodeWithText("🎬 Трейлер").assertIsDisplayed()
        composeRule.onNodeWithText("☆ В Избранное").assertIsDisplayed()
        val titleYOnWatchBtn = composeRule.onNodeWithText("Разделение").fetchSemanticsNode().positionInRoot.y
        captureRootPng(activityRef, "limio_v16_details.png")

        // 3. Move right from "Смотреть" -> "🎙 Озвучка" -> "⚡ Торренты" -> "🎬 Трейлер" -> "☆ В Избранное" and assert 0.0px vertical shift!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT) // 🎙 Озвучка
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT) // ⚡ Торренты
        val titleYOnTorrentsBtn = composeRule.onNodeWithText("Разделение").fetchSemanticsNode().positionInRoot.y
        assertEquals(titleYOnWatchBtn, titleYOnTorrentsBtn, 0.01f)

        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT) // 🎬 Трейлер
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT) // ☆ В Избранное
        val titleYOnFavBtn = composeRule.onNodeWithText("Разделение").fetchSemanticsNode().positionInRoot.y
        assertEquals(titleYOnWatchBtn, titleYOnFavBtn, 0.01f)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        composeRule.onNodeWithText("★ В Избранном").assertIsDisplayed()

        // 4. Move left twice -> "⚡ Торренты" -> open Torrent Picker!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_LEFT) // 🎬 Трейлер
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_LEFT) // ⚡ Торренты
        composeRule.runOnIdle {
            setVmState("_sourcePickerInitialTab", 1)
            setVmState("_sourceSheetTarget", 1 to 1)
            setVmState("_isLoadingTorrents", false)
            setVmState("_isLoadingOnlineSources", false)
            setVmState("_isLoadingSources", false)
            setVmState("_sources", AggregatedSources(emptyList(), sampleTorrents))
        }
        composeRule.mainClock.advanceTimeBy(300L)

        // Verify compact Torrent Picker: title line + studio filter row ("Все озвучки") + releases (NO "Ваш ТВ:" or redundant tab/filter rows!)
        composeRule.onNodeWithText("Разделение · Сезон 1, Серия 1").assertIsDisplayed()
        composeRule.onNodeWithText("Все озвучки").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Ваш ТВ:", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Качество: Все").fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithText("▲ 172 · Мгновенный старт").assertIsDisplayed()
        captureRootPng(activityRef, "limio_v16_torrents.png")

        // Focus auto-landed on first 4K Dolby Vision torrent row -> press OK to open the immediate Series Episode Picker,
        // verify "Выберите серию для запуска · Сезон 1" appears, navigate down to Episode 2 and back up to Episode 1, then press OK to start torrent playback!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 250L)
        composeRule.onNodeWithText("Выберите серию для запуска · Сезон 1").assertIsDisplayed()
        composeRule.onNodeWithText("1 серия — Хорошие новости об аде").assertIsDisplayed()
        composeRule.onNodeWithText("2 серия — Половина петли").assertIsDisplayed()
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_DOWN, advanceMs = 120L)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_UP, advanceMs = 120L)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 300L)
        assertTrue(vm.currentRoute.value is ScreenRoute.Player)
        val playerReq = (vm.currentRoute.value as ScreenRoute.Player).request
        assertEquals("magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", playerReq.magnetUri)
        assertEquals(1, playerReq.episodeNumber)
        captureRootPng(activityRef, "limio_v16_torrent_prebuffer.png")
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_UP)
        assertTrue(composeRule.onAllNodesWithText("Разделение").fetchSemanticsNodes().isNotEmpty())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun quickSeekTapsAndHoldAccelerationWithoutOpeningMenu() {
        composeRule.mainClock.autoAdvance = false

        var activityRef: Activity? = null
        val req = PlaybackRequest(
            mediaKey = "movie:550",
            mediaId = 550,
            mediaType = "movie",
            title = "Бойцовский клуб",
            subtitle = "1999 · Full HD",
            originalTitle = "Fight Club",
            posterUrl = "",
            backdropUrl = "",
            year = "1999",
            rating = 8.8,
            imdbId = "",
            seasonNumber = 0,
            episodeNumber = 0,
            episodeTitle = "",
            seasonEpisodes = emptyList(),
            streamUrl = "",
            startPositionMs = 120_000L, // 02:00
            selectedStudio = "Дубляж",
            selectedAudioFormat = "5.1"
        )

        composeRule.setContent {
            activityRef = androidx.compose.ui.platform.LocalContext.current as? Activity
            LimioPlayerScreen(
                request = req,
                motionMode = MotionMode.MEMC_AUTO,
                onCycleMotionMode = {},
                onSaveProgress = { _, _, _, _ -> },
                onSwitchEpisode = { _, _ -> },
                onClose = {}
            )
        }
        composeRule.mainClock.advanceTimeBy(250L)

        // 1. Single press DPAD_RIGHT -> "+15 сек" arrow badge appears, full bottom menu stays CLOSED!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, advanceMs = 100L)
        composeRule.onNodeWithText("+15 сек").assertIsDisplayed()
        composeRule.onNodeWithText("02:15").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("1999 · Full HD").fetchSemanticsNodes().isEmpty())

        // 2. Second quick press DPAD_RIGHT -> accumulates to "+30 сек" ("02:30") without opening menu!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, advanceMs = 100L)
        composeRule.onNodeWithText("+30 сек").assertIsDisplayed()
        composeRule.onNodeWithText("02:30").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("1999 · Full HD").fetchSemanticsNodes().isEmpty())

        // 3. Single press DPAD_LEFT -> steps back by 15s to "+15 сек" ("02:15")!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_LEFT, advanceMs = 100L)
        composeRule.onNodeWithText("+15 сек").assertIsDisplayed()

        // Let coalesced seek commit and pill auto-hide cleanly
        composeRule.mainClock.advanceTimeBy(1_500L)
        assertTrue(composeRule.onAllNodesWithText("+15 сек").fetchSemanticsNodes().isEmpty())

        // 4. Simulate holding DPAD_RIGHT: starts at 2x and accelerates to 4x after 1.6s of holding!
        val baseDownTime = 10_000L
        composeRule.onRoot().performKeyPress(
            KeyEvent(AndroidKeyEvent(baseDownTime, baseDownTime, AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, 0))
        )
        composeRule.mainClock.advanceTimeBy(80L)

        // Hold at +500ms -> 2x badge!
        composeRule.onRoot().performKeyPress(
            KeyEvent(AndroidKeyEvent(baseDownTime, baseDownTime + 500L, AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, 1))
        )
        composeRule.mainClock.advanceTimeBy(80L)
        composeRule.onNodeWithText("2x").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("1999 · Full HD").fetchSemanticsNodes().isEmpty())

        // Continue holding up to +2,300ms (> 1.6s since hold started at +500ms) -> accelerates to 4x badge!
        var t = baseDownTime + 700L
        var rep = 2
        while (t <= baseDownTime + 2_300L) {
            composeRule.onRoot().performKeyPress(
                KeyEvent(AndroidKeyEvent(baseDownTime, t, AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, rep))
            )
            composeRule.mainClock.advanceTimeBy(60L)
            t += 200L
            rep++
        }
        composeRule.onNodeWithText("4x").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("1999 · Full HD").fetchSemanticsNodes().isEmpty())

        // Release hold (ACTION_UP) -> commits seek cleanly, still NO bottom menu!
        composeRule.onRoot().performKeyPress(
            KeyEvent(AndroidKeyEvent(baseDownTime, baseDownTime + 2_400L, AndroidKeyEvent.ACTION_UP, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, 0))
        )
        composeRule.mainClock.advanceTimeBy(100L)
        assertTrue(composeRule.onAllNodesWithText("1999 · Full HD").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun appleStartupLoadingScreenRendersCleanly() {
        composeRule.mainClock.autoAdvance = false
        var activityRef: Activity? = null
        composeRule.setContent {
            activityRef = androidx.compose.ui.platform.LocalContext.current as? Activity
            CompositionLocalProvider(LocalGlassPalette provides DarkLiquidGlass) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    com.k1romusic.limio.ui.LimioCinemaLoadingStage(
                        statusText = "Подключаем кинозал и 4K витрину…",
                        subHint = "КИНО · СЕРИАЛЫ · 4K HDR"
                    )
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(220L)
        composeRule.onNodeWithText("LIMIO").assertIsDisplayed()
        composeRule.onNodeWithText("Подключаем кинозал и 4K витрину…").assertIsDisplayed()
        captureRootPng(activityRef, "limio_v173_startup_loading.png")
    }

    @Test
    fun otaManifestParsingAndUpdateModalDpadTest() {
        composeRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val mgr = com.k1romusic.limio.update.LimioUpdateManager(app)

        // 1. Verify HTTPS enforcement & manifest parsing
        val insecure = mgr.parseVersionManifest("""{"versionCode":99,"versionName":"9.9.9","apkUrl":"http://evil.example/a.apk"}""")
        assertEquals(null, insecure)

        val valid = mgr.parseVersionManifest(
            """{
                "versionCode": 25,
                "versionName": "1.9.0",
                "apkUrl": "https://github.com/k1romusic/limio-updates/releases/download/v1.9.0/LIMIO_v1.9.0.apk",
                "sha256": "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                "apkSizeBytes": 35800000,
                "changelog": ["Автообновление по воздуху с пульта", "Динамическое обновление зеркал без переустановки"]
            }"""
        )
        assertTrue(valid != null && valid.versionCode == 25 && valid.changelog.size == 2)

        // 2. Verify Remote Mirror Config parser
        val cfgOk = com.k1romusic.limio.update.LimioRemoteConfig.applyJson(
            """{"catalogMirrors":["https://mirror1.example/3/"],"torrentIndexers":["https://idx.example/api"]}"""
        )
        assertTrue(cfgOk)
        assertEquals(listOf("https://mirror1.example/3"), com.k1romusic.limio.update.LimioRemoteConfig.catalogMirrors)
        com.k1romusic.limio.update.LimioRemoteConfig.applyJson("""{}""")

        // 3. Verify Apple Liquid Glass Update Modal renders and auto-focuses "Обновить сейчас" for TV D-Pad!
        var installClicked = 0
        var dismissClicked = 0
        var activityRef: Activity? = null
        composeRule.setContent {
            activityRef = androidx.compose.ui.platform.LocalContext.current as? Activity
            CompositionLocalProvider(LocalGlassPalette provides DarkLiquidGlass) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    com.k1romusic.limio.ui.LimioUpdatePromptOverlay(
                        updateState = com.k1romusic.limio.update.UpdateUiState(availableRelease = valid),
                        onInstallNow = { installClicked++ },
                        onDismiss = { dismissClicked++ }
                    )
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(220L)
        composeRule.onNodeWithText("Доступно обновление LIMIO v1.9.0").assertIsDisplayed()
        composeRule.onNodeWithText("Обновить сейчас").assertIsDisplayed()
        captureRootPng(activityRef, "limio_v180_ota_modal.png")

        // Pressing OK immediately triggers install because "Обновить сейчас" is auto-focused!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, installClicked)

        // Moving right -> "Позже" -> OK triggers dismiss!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, dismissClicked)
    }

    @OptIn(ExperimentalTestApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Test
    fun homeToSeriesAndAllTabsFocusNeverDropsTest() {
        composeRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = LimioViewModel(app)

        fun setVmState(fieldName: String, value: Any?) {
            val f = LimioViewModel::class.java.getDeclaredField(fieldName)
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            (f.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<Any?>).value = value
        }

        fun cancelVmJob(fieldName: String) {
            val f = LimioViewModel::class.java.getDeclaredField(fieldName)
            f.isAccessible = true
            (f.get(vm) as? kotlinx.coroutines.Job)?.cancel()
        }

        fun makeCards(prefix: String, baseId: Int, mediaType: String, count: Int = 10): List<MediaCard> =
            (1..count).map { idx ->
                MediaCard(
                    id = baseId + idx,
                    mediaType = mediaType,
                    title = "$prefix $idx",
                    originalTitle = "$prefix Orig $idx",
                    posterUrl = "",
                    backdropUrl = if (idx == 1) "https://example.invalid/bg_$idx.jpg" else "",
                    year = "2025",
                    rating = 8.0 + (idx % 10) * 0.1,
                    releaseDate = "2025-01-01",
                    overview = "Описание $prefix $idx"
                )
            }

        val homeRows = listOf(
            com.k1romusic.limio.model.CatalogRow("trending_all", "Сейчас смотрят", makeCards("Хит", 1000, "movie")),
            com.k1romusic.limio.model.CatalogRow("popular_tv", "Популярные сериалы", makeCards("ТопСериал", 2000, "tv")),
            com.k1romusic.limio.model.CatalogRow("popular_movies", "Главные фильмы", makeCards("Фильм", 3000, "movie")),
            com.k1romusic.limio.model.CatalogRow("new_episodes", "Новые серии этой недели", makeCards("Новинка", 4000, "tv")),
            com.k1romusic.limio.model.CatalogRow("top_rated", "Золотой фонд кино", makeCards("Классика", 5000, "movie"))
        )

        val seriesRows = listOf(
            com.k1romusic.limio.model.CatalogRow("tv_trend", "Главные сериалы недели", makeCards("СериалНедели", 11000, "tv")),
            com.k1romusic.limio.model.CatalogRow("tv_air", "Выходят новые серии", makeCards("ЭфирСериал", 12000, "tv")),
            com.k1romusic.limio.model.CatalogRow("tv_top", "Высший рейтинг зрителей", makeCards("ТопРейтинг", 13000, "tv")),
            com.k1romusic.limio.model.CatalogRow("tv_crime", "Детективы и криминал", makeCards("Детектив", 14000, "tv")),
            com.k1romusic.limio.model.CatalogRow("tv_scifi", "Фантастика и антиутопии", makeCards("Фантастика", 15000, "tv"))
        )

        composeRule.setContent {
            val browseHolder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
            CompositionLocalProvider(
                LocalGlassPalette provides DarkLiquidGlass,
                androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides com.k1romusic.limio.ui.CalmTvBringIntoViewSpec
            ) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    val route by vm.currentRoute.collectAsState()
                    when (route) {
                        ScreenRoute.Browse -> browseHolder.SaveableStateProvider("limio_browse") {
                            LimioBrowseRoot(vm = vm)
                        }
                        is ScreenRoute.Details -> DetailsScreen(vm = vm)
                        else -> {}
                    }
                }
            }
        }

        composeRule.runOnIdle {
            cancelVmJob("sectionLoadJob")
            cancelVmJob("prefetchJob")
            val cacheField = LimioViewModel::class.java.getDeclaredField("sectionRowsCache")
            cacheField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val cache = cacheField.get(vm) as HashMap<com.k1romusic.limio.model.NavSection, List<com.k1romusic.limio.model.CatalogRow>>
            cache[com.k1romusic.limio.model.NavSection.HOME] = homeRows
            vm.selectSection(com.k1romusic.limio.model.NavSection.HOME)
            setVmState("_rows", homeRows)
            setVmState("_isLoadingSection", false)
        }
        composeRule.mainClock.advanceTimeBy(400L)

        fun focusedLabels(): List<String> =
            composeRule.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().map { node ->
                node.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }
                    ?.joinToString(" ") { it.text } ?: "<empty:${node.boundsInRoot}>"
            }

        // 1. User scrolls down 5 shelves on Главная (HOME) and right 7 cards, then opens sidebar menu
        repeat(5) { sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_DOWN, advanceMs = 350L) }
        repeat(7) { sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, advanceMs = 250L) }
        assertTrue("Expected movie card focused on HOME, got ${focusedLabels()}", focusedLabels().single().contains("Классика 8"))

        repeat(9) { sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_LEFT, advanceMs = 200L) }
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.onNodeWithText("Сериалы").assertIsDisplayed()

        // 2. Select "Сериалы" (in streamlined 7-tab sidebar: Главная[1] -> Фильмы[2] -> Сериалы[3] = 2 steps DOWN)
        repeat(2) { sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_DOWN, advanceMs = 140L) }
        assertEquals(listOf("Сериалы"), focusedLabels())
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 40L)
        composeRule.runOnIdle {
            cancelVmJob("sectionLoadJob")
            setVmState("_rows", emptyList<com.k1romusic.limio.model.CatalogRow>())
            setVmState("_isLoadingSection", true)
        }
        composeRule.mainClock.advanceTimeBy(350L)

        // While loading, pressing DPAD_LEFT still opens curtain and DPAD_RIGHT closes it cleanly!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_LEFT, advanceMs = 260L)
        assertEquals(listOf("Сериалы"), focusedLabels())
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, advanceMs = 260L)

        // Now deliver "Сериалы" rows
        composeRule.runOnIdle {
            val cacheField = LimioViewModel::class.java.getDeclaredField("sectionRowsCache")
            cacheField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val cache = cacheField.get(vm) as HashMap<com.k1romusic.limio.model.NavSection, List<com.k1romusic.limio.model.CatalogRow>>
            cache[com.k1romusic.limio.model.NavSection.SERIES] = seriesRows
            setVmState("_rows", seriesRows)
            setVmState("_isLoadingSection", false)
        }
        composeRule.mainClock.advanceTimeBy(400L)

        // Verify focus automatically landed on "СериалНедели 1" (NOT trapped on an outer Box)!
        assertTrue(
            "Expected focus on СериалНедели 1 after loading SERIES, got ${focusedLabels()}",
            focusedLabels().single().contains("СериалНедели 1")
        )

        // Move Right -> "СериалНедели 2", Down -> "ЭфирСериал 1/2", press OK -> opens Details!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, advanceMs = 250L)
        assertTrue(focusedLabels().single().contains("СериалНедели 2"))
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_DOWN, advanceMs = 300L)
        assertTrue(focusedLabels().single().contains("ЭфирСериал"))
        val expectedSeriesCardTitle = focusedLabels().single()
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 250L)
        assertTrue(vm.currentRoute.value is ScreenRoute.Details)

        // 3. Navigate BACK from Details -> exact card focus & scroll on "Сериалы" restored!
        composeRule.runOnIdle { vm.navigateBack() }
        composeRule.mainClock.advanceTimeBy(350L)
        assertEquals(listOf(expectedSeriesCardTitle), focusedLabels())

        // Scroll deep (down 3 more rows & right 6 cards so Row 0 Card 0 is completely uncomposed):
        // First verify opening Details on deep horizontal card ("Фантастика 8") and pressing BACK restores "Фантастика 8"!
        repeat(3) { sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_DOWN, advanceMs = 350L) }
        repeat(6) { sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, advanceMs = 250L) }
        val deepSeriesFocus = focusedLabels().single()
        assertTrue("Expected deep card on Фантастика row, got $deepSeriesFocus", deepSeriesFocus.contains("Фантастика"))
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 250L)
        assertTrue(vm.currentRoute.value is ScreenRoute.Details)
        composeRule.runOnIdle { vm.navigateBack() }
        composeRule.mainClock.advanceTimeBy(350L)
        assertEquals(listOf(deepSeriesFocus), focusedLabels())

        // Now step left to leftmost card of deep Row 4 ("Фантастика 1"), open curtain, move up/down, close curtain with DPAD_RIGHT!
        repeat(7) { sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_LEFT, advanceMs = 180L) }
        val edgeDeepCardFocus = focusedLabels().single()
        assertTrue("Expected Фантастика 1 at left edge, got $edgeDeepCardFocus", edgeDeepCardFocus.contains("Фантастика 1"))
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_LEFT, advanceMs = 280L) // Opens Curtain from deep Row 4!
        assertEquals(listOf("Сериалы"), focusedLabels())
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_UP, advanceMs = 140L)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_DOWN, advanceMs = 140L)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, advanceMs = 320L)
        assertEquals(listOf(edgeDeepCardFocus), focusedLabels())

        // 4. Populate Watch History & Favorites, switch to "Моё" (LIBRARY) -> focus lands on Watch History card!
        composeRule.runOnIdle {
            vm.storage.upsertWatchHistory(
                com.k1romusic.limio.model.WatchHistoryEntry(
                    mediaKey = "tv:77701",
                    id = 77701,
                    mediaType = "tv",
                    title = "Продолжаемый Сериал",
                    originalTitle = "Resume Show",
                    posterUrl = "",
                    backdropUrl = "",
                    year = "2025",
                    rating = 8.9,
                    positionMs = 600_000L,
                    durationMs = 2_400_000L,
                    seasonNumber = 1,
                    episodeNumber = 3,
                    episodeTitle = "Серия 3",
                    preferredStudio = "Дубляж",
                    preferredAudioFormat = "5.1",
                    lastKnownSeason = 1,
                    lastKnownEpisode = 3,
                    hasNewEpisode = false,
                    updatedAt = System.currentTimeMillis()
                )
            )
            vm.selectSection(com.k1romusic.limio.model.NavSection.LIBRARY)
        }
        composeRule.mainClock.advanceTimeBy(350L)
        assertTrue(
            "Expected focus on Watch History card in Моё, got ${focusedLabels()}",
            focusedLabels().single().contains("Продолжаемый Сериал")
        )

        // 5. Switch to "ТВ-каналы" (LIVE_TV) with async channel load -> focus lands on first channel!
        composeRule.runOnIdle {
            vm.selectSection(com.k1romusic.limio.model.NavSection.LIVE_TV)
            cancelVmJob("tvLoadJob")
            setVmState("_tvChannels", emptyList<com.k1romusic.limio.model.TvChannel>())
            setVmState("_isLoadingTv", true)
        }
        composeRule.mainClock.advanceTimeBy(250L)
        composeRule.runOnIdle {
            setVmState(
                "_tvChannels",
                listOf(
                    com.k1romusic.limio.model.TvChannel("ch1", "Первый Киноканал", "Кино", "", listOf("https://example.invalid/1.m3u8")),
                    com.k1romusic.limio.model.TvChannel("ch2", "Второй Сериальный", "Сериалы", "", listOf("https://example.invalid/2.m3u8"))
                )
            )
            setVmState("_isLoadingTv", false)
        }
        composeRule.mainClock.advanceTimeBy(350L)
        assertTrue(
            "Expected focus on first TV channel after async load, got ${focusedLabels()}",
            focusedLabels().single().contains("Первый Киноканал")
        )
    }

    @OptIn(ExperimentalTestApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Test
    fun headerScrollBackFiltersGenresAndDoramasDpadTest() {
        composeRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = LimioViewModel(app)

        fun setVmState(fieldName: String, value: Any?) {
            val f = LimioViewModel::class.java.getDeclaredField(fieldName)
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            (f.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<Any?>).value = value
        }

        fun cancelVmJob(fieldName: String) {
            val f = LimioViewModel::class.java.getDeclaredField(fieldName)
            f.isAccessible = true
            (f.get(vm) as? kotlinx.coroutines.Job)?.cancel()
        }

        fun makeCards(prefix: String, baseId: Int, mediaType: String, count: Int = 12): List<MediaCard> =
            (1..count).map { idx ->
                MediaCard(
                    id = baseId + idx,
                    mediaType = mediaType,
                    title = "$prefix $idx",
                    originalTitle = "$prefix Orig $idx",
                    posterUrl = "",
                    backdropUrl = "",
                    year = "2025",
                    rating = 8.2,
                    releaseDate = "2025-02-01",
                    overview = "Описание $prefix $idx"
                )
            }

        val seriesRows = listOf(
            com.k1romusic.limio.model.CatalogRow("tv_trend", "Главные сериалы недели", makeCards("ТопСериал", 21000, "tv")),
            com.k1romusic.limio.model.CatalogRow("tv_air", "Выходят новые серии", makeCards("СвежаяСерия", 22000, "tv")),
            com.k1romusic.limio.model.CatalogRow("tv_ru_pop", "Популярные российские сериалы", makeCards("ХитРФ", 23000, "tv")),
            com.k1romusic.limio.model.CatalogRow("tv_ru_new", "Новые российские сериалы", makeCards("НовинкаРФ", 24000, "tv")),
            com.k1romusic.limio.model.CatalogRow("tv_foreign_pop", "Популярные зарубежные сериалы", makeCards("ХитМира", 25000, "tv")),
            com.k1romusic.limio.model.CatalogRow("tv_foreign_new", "Новые зарубежные сериалы", makeCards("НовинкаМира", 26000, "tv"))
        )

        val showRows = listOf(
            com.k1romusic.limio.model.CatalogRow("show_1", "Реалити и популярные ТВ-шоу", makeCards("ШоуПроект", 31000, "tv")),
            com.k1romusic.limio.model.CatalogRow("show_2", "Ток-шоу, интервью и вечерние шоу", makeCards("ТокШоу", 32000, "tv")),
            com.k1romusic.limio.model.CatalogRow("show_3", "Русскоязычные шоу и проекты", makeCards("РусШоу", 33000, "tv")),
            com.k1romusic.limio.model.CatalogRow("show_4", "Документальные сериалы и расследования", makeCards("ДокСериал", 34000, "tv"))
        )

        val doramaRows = listOf(
            com.k1romusic.limio.model.CatalogRow("dor_pop_all", "Главные дорамы сейчас", makeCards("ДорамаХит", 41000, "tv")),
            com.k1romusic.limio.model.CatalogRow("dor_new_all", "Новые дорамы и свежие серии", makeCards("ДорамаНовинка", 42000, "tv")),
            com.k1romusic.limio.model.CatalogRow("dor_kr_pop", "Популярные корейские дорамы (K-Drama)", makeCards("КореяХит", 43000, "tv"))
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalGlassPalette provides DarkLiquidGlass,
                androidx.compose.foundation.gestures.LocalBringIntoViewSpec provides com.k1romusic.limio.ui.CalmTvBringIntoViewSpec
            ) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    LimioBrowseRoot(vm = vm)
                }
            }
        }

        composeRule.runOnIdle {
            cancelVmJob("sectionLoadJob")
            val cacheField = LimioViewModel::class.java.getDeclaredField("sectionRowsCache")
            cacheField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val cache = cacheField.get(vm) as HashMap<com.k1romusic.limio.model.NavSection, List<com.k1romusic.limio.model.CatalogRow>>
            cache[com.k1romusic.limio.model.NavSection.SERIES] = seriesRows
            cache[com.k1romusic.limio.model.NavSection.SHOWS] = showRows
            cache[com.k1romusic.limio.model.NavSection.DORAMAS] = doramaRows

            val fltField = LimioViewModel::class.java.getDeclaredField("filteredCatalogCache")
            fltField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val fltCache = fltField.get(vm) as HashMap<String, List<MediaCard>>
            fltCache["SERIES|ru_popular||"] = makeCards("РусСериалСетка", 51000, "tv", count = 18)

            vm.selectSection(com.k1romusic.limio.model.NavSection.SERIES)
            setVmState("_isLoadingSection", false)
        }
        composeRule.mainClock.advanceTimeBy(400L)

        // 1. Verify "Сериалы" header & filter chips (Preset + Genre + Year) are displayed at top on launch
        composeRule.onNodeWithText("Сериалы").assertIsDisplayed()
        composeRule.onNodeWithText("Российские новинки").assertIsDisplayed()
        composeRule.onNodeWithText("Все жанры").assertIsDisplayed()
        composeRule.onNodeWithText("Все годы").assertIsDisplayed()

        // Scroll down 4 shelves so header leaves viewport, then scroll back UP to Row 0 -> header MUST come back 100%!
        repeat(4) { sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_DOWN, advanceMs = 300L) }
        assertTrue(composeRule.onAllNodesWithText("Российские новинки").fetchSemanticsNodes().isEmpty())

        repeat(4) { sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_UP, advanceMs = 300L) }
        composeRule.mainClock.advanceTimeBy(450L)
        composeRule.onNodeWithText("Сериалы").assertIsDisplayed()
        composeRule.onNodeWithText("Российские новинки").assertIsDisplayed()
        val seriesHeaderY = composeRule.onNodeWithText("Сериалы").fetchSemanticsNode().positionInRoot.y
        assertTrue("Expected Сериалы header fully visible at top (y >= 0), got y=$seriesHeaderY", seriesHeaderY >= 0f)

        // 2. Select "Российские хиты" preset -> verify filtered grid displays!
        composeRule.runOnIdle { vm.selectCatalogPreset("ru_popular") }
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.onNodeWithText("Российские хиты (18)").assertIsDisplayed()
        composeRule.onNodeWithText("РусСериалСетка 1").assertIsDisplayed()
        composeRule.runOnIdle { vm.resetCatalogFilters() }
        composeRule.mainClock.advanceTimeBy(250L)

        // 3. Verify streamlined 8-tab Zona-style sidebar navigation (incl. dedicated "Дорамы"):
        // navigate DOWN to bottom footer row ("Выйти из приложения") and climb smoothly back UP to "Сериалы"!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_LEFT, advanceMs = 300L)
        val sidebarEntries = com.k1romusic.limio.model.NavSection.sidebarEntries
        assertEquals(8, sidebarEntries.size)
        assertTrue(sidebarEntries.contains(com.k1romusic.limio.model.NavSection.DORAMAS))
        val seriesIdx = sidebarEntries.indexOf(com.k1romusic.limio.model.NavSection.SERIES)
        val showMemc = vm.tvCapabilities.value.showMemcControls
        val totalRows = sidebarEntries.size + (if (showMemc) 4 else 3)
        // Currently focused on SERIES (index 3). Press DOWN enough times to reach bottom footer row ("Выйти из приложения")
        repeat(totalRows - 1 - seriesIdx) { sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_DOWN, advanceMs = 100L) }
        // Climb back UP to SERIES and confirm
        repeat(totalRows - 1 - seriesIdx) { sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_UP, advanceMs = 100L) }
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 350L)
        assertEquals(com.k1romusic.limio.model.NavSection.SERIES, vm.activeSection.value)

        // 6. Regression check: LIVE_TV category chips ("Все" / "Музыка" / "Развлекательные") -> DOWN enters channels!
        composeRule.runOnIdle {
            setVmState(
                "_tvChannels",
                listOf(
                    com.k1romusic.limio.model.TvChannel(
                        id = "ch1",
                        name = "Первый тестовый",
                        category = "Развлекательные",
                        logoUrl = "",
                        streamUrls = listOf("https://test.example/ch1.m3u8")
                    ),
                    com.k1romusic.limio.model.TvChannel(
                        id = "ch2",
                        name = "Музыка ТВ HD",
                        category = "Музыка",
                        logoUrl = "",
                        streamUrls = listOf("https://test.example/ch2.m3u8")
                    )
                )
            )
            setVmState("_isLoadingTv", false)
            vm.selectSection(com.k1romusic.limio.model.NavSection.LIVE_TV)
            cancelVmJob("tvLoadJob")
            setVmState("_isLoadingTv", false)
        }
        composeRule.mainClock.advanceTimeBy(350L)
        composeRule.onNodeWithText("Музыка ТВ HD").assertIsDisplayed()
        // Move UP to category bar ("Все"), move RIGHT twice to "Музыка", press OK to filter, then DOWN onto channel & OK!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_UP, advanceMs = 150L)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, advanceMs = 120L)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, advanceMs = 120L)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 200L)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_DOWN, advanceMs = 200L)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 250L)
        assertTrue(
            "Expected DPAD_DOWN from Live TV category chip + OK to launch channel playback",
            vm.currentRoute.value is com.k1romusic.limio.ui.ScreenRoute.Player
        )

        // 7. Regression check: External 1080p SDR TV Box (HDMI_BOX_TO_TV) displays honest "MEMC · не поддерживается"
        // in the SlidingGlassCurtain instead of misleading active MEMC toggles!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_BACK, advanceMs = 250L)
        composeRule.runOnIdle {
            setVmState(
                "_tvCapabilities",
                vm.tvCapabilities.value.copy(
                    deviceModel = "W2 slimBOXtv",
                    displayWidth = 1920,
                    displayHeight = 1080,
                    supportsDolbyVision = false,
                    supportsHdr10Plus = false,
                    supportsHdr10 = false,
                    supportsHlg = false,
                    memcSupport = MemcSupportKind.HDMI_BOX_TO_TV,
                    tvSystemMemcLevel = -1
                )
            )
            vm.selectSection(com.k1romusic.limio.model.NavSection.MOVIES)
            setVmState("_isLoadingSection", false)
        }
        composeRule.mainClock.advanceTimeBy(300L)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_LEFT, advanceMs = 300L)
        composeRule.onNodeWithText("MEMC · не поддерживается").assertIsDisplayed()
    }

    @Test
    fun autoAdvancesNextEpisodeOnOkPressAndCountdown() {
        composeRule.mainClock.autoAdvance = false

        val ep1 = EpisodeItem(1, 1, "Первая серия", "", "", "2025-01-10", 50, 8.6, true)
        val ep2 = EpisodeItem(1, 2, "Вторая серия", "", "", "2025-01-17", 52, 8.9, true)
        val ep3 = EpisodeItem(1, 3, "Третья серия", "", "", "2025-01-24", 49, 9.1, true)
        val episodes = listOf(ep1, ep2, ep3)

        val activeEpState = androidx.compose.runtime.mutableIntStateOf(1)
        var switchedHistory = emptyList<Int>()

        composeRule.setContent {
            val activeEp = activeEpState.intValue
            val req = PlaybackRequest(
                mediaKey = "tv:95396",
                mediaId = 95396,
                mediaType = "tv",
                title = "Разделение",
                subtitle = "Сезон 1 · Серия $activeEp",
                originalTitle = "Severance",
                posterUrl = "",
                backdropUrl = "",
                year = "2025",
                rating = 8.9,
                imdbId = "",
                seasonNumber = 1,
                episodeNumber = activeEp,
                episodeTitle = episodes.first { it.episodeNumber == activeEp }.name,
                seasonEpisodes = episodes,
                streamUrl = "",
                // Start inside end-credits outro window so Next Episode prompt & auto-countdown engage immediately
                startPositionMs = 2_710_000L,
                selectedStudio = "Red Head Sound",
                selectedAudioFormat = "5.1",
                embeddedSkips = listOf(SkipSegment("outro", 2_700_000L, 2_820_000L))
            )
            LimioPlayerScreen(
                request = req,
                motionMode = MotionMode.MEMC_AUTO,
                onCycleMotionMode = {},
                onSaveProgress = { _, _, _, _ -> },
                onSwitchEpisode = { next, _ ->
                    switchedHistory = switchedHistory + next.episodeNumber
                    activeEpState.intValue = next.episodeNumber
                },
                onClose = {}
            )
        }

        composeRule.mainClock.advanceTimeBy(300L)
        // 1. Prompt appears with countdown ("Следующая серия (8) · OK") -> pressing OK switches immediately to Episode 2!
        composeRule.onNodeWithText("Следующая серия (8) · OK").assertIsDisplayed()
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 300L)
        assertEquals(2, activeEpState.intValue)
        assertEquals(listOf(2), switchedHistory)

        // 2. On Episode 2, don't press any remote button -> wait out the 8-second countdown and verify auto-advance to Episode 3!
        composeRule.onNodeWithText("Следующая серия (8) · OK").assertIsDisplayed()
        repeat(9) {
            composeRule.mainClock.advanceTimeBy(1_050L)
        }
        assertEquals(3, activeEpState.intValue)
        assertEquals(listOf(2, 3), switchedHistory)
    }

    @Test
    fun autoPlaysImmediatelyAcrossSeriesVoiceSwitchTrailerAndLiveTv() {
        composeRule.mainClock.autoAdvance = false

        val seriesReq = PlaybackRequest(
            mediaKey = "tv:95396",
            mediaId = 95396,
            mediaType = "tv",
            title = "Разделение",
            subtitle = "Сезон 1 · Серия 1 — Первая серия",
            originalTitle = "Severance",
            posterUrl = "",
            backdropUrl = "",
            year = "2025",
            rating = 8.8,
            imdbId = "",
            seasonNumber = 1,
            episodeNumber = 1,
            episodeTitle = "Первая серия",
            // Non-blank streamUrl triggers synchronous exoPlayer.setMediaItem() + exoPlayer.prepare() on mount!
            streamUrl = "https://127.0.0.1:65530/test_series_s1e1.m3u8",
            selectedStudio = "Red Head Sound",
            selectedAudioFormat = "5.1"
        )

        val trailerReq = PlaybackRequest(
            mediaKey = "movie:78",
            mediaId = 78,
            mediaType = "movie",
            title = "Бегущий по лезвию",
            subtitle = "Трейлер · Русский трейлер",
            originalTitle = "Blade Runner",
            posterUrl = "",
            backdropUrl = "",
            year = "1982",
            rating = 8.1,
            imdbId = "",
            streamUrl = "https://127.0.0.1:65530/test_trailer_1080p.m3u8",
            isTrailer = true,
            selectedStudio = "Русский трейлер"
        )

        val liveTvReq = PlaybackRequest(
            mediaKey = "tv_live:kino_tv",
            mediaId = 0,
            mediaType = "live",
            title = "Кино ТВ HD",
            subtitle = "Сейчас в эфире: Премьера",
            originalTitle = "",
            posterUrl = "",
            backdropUrl = "",
            year = "",
            rating = 0.0,
            imdbId = "",
            streamUrl = "https://127.0.0.1:65530/test_live_channel.m3u8",
            isLiveTv = true
        )

        val currentReqState = androidx.compose.runtime.mutableStateOf(seriesReq)

        composeRule.setContent {
            LimioPlayerScreen(
                request = currentReqState.value,
                motionMode = MotionMode.MEMC_AUTO,
                onCycleMotionMode = {},
                onSaveProgress = { _, _, _, _ -> },
                onSwitchEpisode = { _, _ -> },
                onClose = {}
            )
        }

        // 1. Series / Voice-Picker launch with non-blank streamUrl: prepare() MUST keep autoplay ON ("Пауза" active, NOT "Воспроизвести")!
        composeRule.mainClock.advanceTimeBy(350L)
        Thread.sleep(80L)
        composeRule.mainClock.advanceTimeBy(250L)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_UP, advanceMs = 200L)
        composeRule.onNodeWithContentDescription("Пауза").assertIsDisplayed()

        // 2. Manual user pause flips button to "Воспроизвести", and pressing OK again resumes ("Пауза")
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 200L)
        composeRule.onNodeWithContentDescription("Воспроизвести").assertIsDisplayed()
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 200L)
        composeRule.onNodeWithContentDescription("Пауза").assertIsDisplayed()

        // 3. Switching to Trailer tab request auto-plays immediately even if previous session was paused
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 150L) // pause first
        composeRule.onNodeWithContentDescription("Воспроизвести").assertIsDisplayed()
        composeRule.runOnIdle { currentReqState.value = trailerReq }
        composeRule.mainClock.advanceTimeBy(350L)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_UP, advanceMs = 200L)
        composeRule.onNodeWithContentDescription("Пауза").assertIsDisplayed()

        // 4. Switching to Live TV channel request auto-plays immediately
        composeRule.runOnIdle { currentReqState.value = liveTvReq }
        composeRule.mainClock.advanceTimeBy(350L)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_UP, advanceMs = 200L)
        composeRule.onNodeWithContentDescription("Пауза").assertIsDisplayed()
    }

    @Test
    fun torrentTabShowsDedicatedLoadingWindowUntilTorrentsArriveEvenAfterOnlineFinishes() {
        composeRule.mainClock.autoAdvance = false

        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = LimioViewModel(app)

        fun setVmField(fieldName: String, value: Any?) {
            val f = LimioViewModel::class.java.getDeclaredField(fieldName)
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val flow = f.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<Any?>
            flow.value = value
        }

        val details = MediaDetails(
            id = 78,
            mediaType = "movie",
            title = "Бегущий по лезвию",
            originalTitle = "Blade Runner",
            year = "1982",
            releaseDate = "1982-06-25",
            rating = 8.1,
            runtimeText = "1 ч 57 мин",
            countries = "США",
            genres = listOf("Фантастика"),
            tagline = "",
            overview = "",
            posterUrl = "",
            backdropUrl = "",
            imdbId = "tt0083658",
            statusText = "Вышел",
            seasons = emptyList(),
            franchiseTitle = "",
            franchiseParts = emptyList(),
            cast = emptyList(),
            similar = emptyList()
        )

        val readyOnline = listOf(
            OnlineStreamOption(
                id = "on_1",
                providerName = "Основной кинозал",
                studioName = "Дубляж",
                qualityLabel = "Full HD 1080p",
                audioFormatLabel = "5.1",
                streamUrl = "https://127.0.0.1:65530/movie.m3u8"
            )
        )

        val arrivedTorrents = listOf(
            TorrentReleaseOption(
                id = "aa11",
                title = "Бегущий по лезвию / Blade Runner (1982) BDRip 1080p | Дубляж",
                tracker = "RuTracker",
                magnet = "magnet:?xt=urn:btih:aa11111111111111111111111111111111111111",
                sizeLabel = "10.7 ГБ",
                sizeBytes = 11_500_000_000L,
                seeds = 84,
                peers = 5,
                qualityInt = 1080,
                videoType = "sdr",
                videoBadge = "Full HD 1080p",
                audioFormatBadge = "Чистый звук 5.1",
                studios = listOf("Дубляж"),
                seasons = emptyList()
            )
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassPalette provides DarkLiquidGlass) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    DetailsScreen(vm = vm)
                }
            }
        }

        // Simulate exact race: Online streams already arrived (isLoadingOnlineSources = false),
        // while Torrents are STILL loading from RuTracker/Rutor/Kinozal (isLoadingTorrents = true)!
        composeRule.runOnIdle {
            setVmField("_activeDetails", details)
            setVmField("_isLoadingDetails", false)
            setVmField("_sourcePickerInitialTab", 1)
            setVmField("_sourceSheetTarget", 0 to 0)
            setVmField("_sources", AggregatedSources(onlineStreams = readyOnline, torrents = emptyList()))
            setVmField("_isLoadingOnlineSources", false)
            setVmField("_isLoadingTorrents", true)
            setVmField("_isLoadingSources", true)
        }
        composeRule.mainClock.advanceTimeBy(250L)

        // 1. Must display dedicated loading card — NEVER an empty screen or "не найдено"!
        composeRule.onNodeWithText("Загружаем торрент-раздачи…").assertIsDisplayed()
        assertTrue(
            composeRule.onAllNodesWithText("По выбранной озвучке подходящих раздач не найдено.")
                .fetchSemanticsNodes()
                .isEmpty()
        )

        // 2. Now torrents finish arriving -> loader disappears and releases appear immediately!
        composeRule.runOnIdle {
            setVmField("_sources", AggregatedSources(onlineStreams = readyOnline, torrents = arrivedTorrents))
            setVmField("_isLoadingTorrents", false)
            setVmField("_isLoadingSources", false)
        }
        composeRule.mainClock.advanceTimeBy(250L)

        assertTrue(
            composeRule.onAllNodesWithText("Загружаем торрент-раздачи…")
                .fetchSemanticsNodes()
                .isEmpty()
        )
        composeRule.onNodeWithText("▲ 84 · Мгновенный старт").assertIsDisplayed()
    }

    @Test
    fun offlineNoticeAutoFocusesTorrentsButtonAndCanOpenTorrentsOrCloseViaDpad() {
        composeRule.mainClock.autoAdvance = false

        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = LimioViewModel(app)

        fun setVmField(fieldName: String, value: Any?) {
            val f = LimioViewModel::class.java.getDeclaredField(fieldName)
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val flow = f.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<Any?>
            flow.value = value
        }

        val details = MediaDetails(
            id = 9901,
            mediaType = "tv",
            title = "Тестовый сериал",
            originalTitle = "Test Series",
            year = "2026",
            releaseDate = "2026-01-10",
            rating = 8.4,
            runtimeText = "45 мин",
            countries = "США",
            genres = listOf("Драма"),
            tagline = "",
            overview = "Описание сериала.",
            posterUrl = "",
            backdropUrl = "",
            imdbId = "tt9901001",
            statusText = "В эфире",
            seasons = emptyList(),
            franchiseTitle = "",
            franchiseParts = emptyList(),
            cast = emptyList(),
            similar = emptyList()
        )
        val ep1 = EpisodeItem(
            seasonNumber = 1,
            episodeNumber = 1,
            name = "Первая серия",
            overview = "",
            stillUrl = "",
            airDate = "2026-01-10",
            runtimeMinutes = 45,
            rating = 8.4,
            isReleased = true
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassPalette provides DarkLiquidGlass) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    DetailsScreen(vm = vm)
                }
            }
        }

        composeRule.runOnIdle {
            setVmField("_activeDetails", details)
            setVmField("_isLoadingDetails", false)
            setVmField("_seasonEpisodes", listOf(ep1))
            setVmField("_quickStartTarget", 1 to 1)
            setVmField("_quickStartNotice", "Серия 1 (Сезон 1) не найдена в онлайне — можно посмотреть на торрентах.")
        }
        composeRule.mainClock.advanceTimeBy(200L)

        // Both buttons must be visible, and D-Pad OK must immediately trigger "⚡ Перейти в торренты"
        composeRule.onNodeWithText("⚡ Перейти в торренты").assertIsDisplayed()
        composeRule.onNodeWithText("✕ Закрыть").assertIsDisplayed()

        // Press D-Pad Right -> focus moves to "✕ Закрыть" -> OK dismisses the notice!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, advanceMs = 120L)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 150L)
        assertTrue(vm.quickStartNotice.value.isEmpty())
        assertTrue(vm.sourceSheetTarget.value == null)

        // Show notice again -> immediate D-Pad OK opens Torrents picker directly!
        composeRule.runOnIdle {
            setVmField("_quickStartTarget", 1 to 1)
            setVmField("_quickStartNotice", "Серия 1 (Сезон 1) не найдена в онлайне — можно посмотреть на торрентах.")
        }
        composeRule.mainClock.advanceTimeBy(200L)
        composeRule.onNodeWithText("⚡ Перейти в торренты").assertIsDisplayed()
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 200L)

        assertTrue(vm.quickStartNotice.value.isEmpty())
        assertEquals(1 to 1, vm.sourceSheetTarget.value)
        assertEquals(1, vm.sourcePickerInitialTab.value)
    }

    @Test
    fun canRemoveSingleAndAllWatchedItemsViaLongPressMenuAndDetailsButton() {
        composeRule.mainClock.autoAdvance = false

        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = LimioViewModel(app)
        vm.storage.clearWatchHistory()

        fun setVmField(fieldName: String, value: Any?) {
            val f = LimioViewModel::class.java.getDeclaredField(fieldName)
            f.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val flow = f.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<Any?>
            flow.value = value
        }

        // Seed 3 watched series (older -> newer so Тринити sits first)
        vm.storage.upsertWatchHistory(
            com.k1romusic.limio.model.WatchHistoryEntry(
                mediaKey = "tv:300",
                id = 300,
                mediaType = "tv",
                title = "Укрытие",
                originalTitle = "Silo",
                posterUrl = "",
                backdropUrl = "",
                year = "2024",
                rating = 8.2,
                positionMs = 120_000L,
                durationMs = 2_800_000L,
                seasonNumber = 1,
                episodeNumber = 1,
                episodeTitle = "Серия 1",
                preferredStudio = "Дубляж",
                preferredAudioFormat = "5.1",
                lastKnownSeason = 1,
                lastKnownEpisode = 1,
                hasNewEpisode = false,
                updatedAt = 1_000L
            )
        )
        vm.storage.upsertWatchHistory(
            com.k1romusic.limio.model.WatchHistoryEntry(
                mediaKey = "tv:200",
                id = 200,
                mediaType = "tv",
                title = "Разделение",
                originalTitle = "Severance",
                posterUrl = "",
                backdropUrl = "",
                year = "2025",
                rating = 8.7,
                positionMs = 340_000L,
                durationMs = 3_000_000L,
                seasonNumber = 1,
                episodeNumber = 2,
                episodeTitle = "Серия 2",
                preferredStudio = "Red Head Sound",
                preferredAudioFormat = "5.1",
                lastKnownSeason = 1,
                lastKnownEpisode = 2,
                hasNewEpisode = false,
                updatedAt = 2_000L
            )
        )
        vm.storage.upsertWatchHistory(
            com.k1romusic.limio.model.WatchHistoryEntry(
                mediaKey = "tv:100",
                id = 100,
                mediaType = "tv",
                title = "Тринити",
                originalTitle = "Trinity",
                posterUrl = "",
                backdropUrl = "",
                year = "2026",
                rating = 8.4,
                positionMs = 45_000L,
                durationMs = 2_600_000L,
                seasonNumber = 1,
                episodeNumber = 1,
                episodeTitle = "Серия 1",
                preferredStudio = "Дубляж",
                preferredAudioFormat = "5.1",
                lastKnownSeason = 1,
                lastKnownEpisode = 1,
                hasNewEpisode = false,
                updatedAt = 3_000L
            )
        )
        assertEquals(3, vm.storage.history.value.size)

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassPalette provides DarkLiquidGlass) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    val route by vm.currentRoute.collectAsState()
                    when (route) {
                        ScreenRoute.Browse -> LimioBrowseRoot(vm = vm)
                        is ScreenRoute.Details -> DetailsScreen(vm = vm)
                        else -> {}
                    }
                }
            }
        }

        composeRule.runOnIdle {
            val cacheField = LimioViewModel::class.java.getDeclaredField("sectionRowsCache")
            cacheField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val cache = cacheField.get(vm) as HashMap<com.k1romusic.limio.model.NavSection, List<com.k1romusic.limio.model.CatalogRow>>
            cache[com.k1romusic.limio.model.NavSection.HOME] = listOf(
                com.k1romusic.limio.model.CatalogRow(
                    id = "popular",
                    title = "Сейчас смотрят",
                    items = listOf(MediaCard(500, "movie", "Фильм дня", "", "", "", "2026", 8.0, "2026", ""))
                )
            )
            vm.selectSection(com.k1romusic.limio.model.NavSection.HOME)
            setVmField("_rows", cache[com.k1romusic.limio.model.NavSection.HOME])
            setVmField("_isLoadingSection", false)
        }
        composeRule.mainClock.advanceTimeBy(350L)

        // 1. On HOME (no hero backdrop in stub -> focus lands right on Card #1 "Тринити" of "Продолжить просмотр")
        composeRule.onNodeWithText("Продолжить просмотр").assertIsDisplayed()
        composeRule.onNodeWithText("Удерж. OK · Удалить").assertIsDisplayed()

        // Simulate holding OK (KEYCODE_DPAD_CENTER) >= 520ms on the remote, then releasing OK!
        val now = android.os.SystemClock.uptimeMillis()
        composeRule.onRoot().performKeyPress(
            KeyEvent(AndroidKeyEvent(now, now, AndroidKeyEvent.ACTION_DOWN, AndroidKeyEvent.KEYCODE_DPAD_CENTER, 0))
        )
        composeRule.mainClock.advanceTimeBy(540L)
        // Modal MUST be open now, AND releasing OK must NOT accidentally click the focused modal button!
        composeRule.onNodeWithText("🗑 Удалить из просмотренного").assertIsDisplayed()
        composeRule.onRoot().performKeyPress(
            KeyEvent(AndroidKeyEvent(now, now + 540L, AndroidKeyEvent.ACTION_UP, AndroidKeyEvent.KEYCODE_DPAD_CENTER, 0))
        )
        composeRule.mainClock.advanceTimeBy(150L)
        assertEquals(3, vm.storage.history.value.size)

        // Now press OK once to confirm deletion of "Тринити"!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 250L)
        assertEquals(2, vm.storage.history.value.size)
        assertEquals(listOf("tv:200", "tv:300"), vm.storage.history.value.map { it.mediaKey })

        // 2. Test removing via "✕ Убрать из истории" button inside DetailsScreen for "Разделение" ("tv:200")
        composeRule.runOnIdle {
            setVmField(
                "_activeDetails",
                MediaDetails(
                    id = 200,
                    mediaType = "tv",
                    title = "Разделение",
                    originalTitle = "Severance",
                    year = "2025",
                    releaseDate = "2025-01-17",
                    rating = 8.7,
                    runtimeText = "50 мин",
                    countries = "США",
                    genres = listOf("Драма"),
                    tagline = "",
                    overview = "",
                    posterUrl = "",
                    backdropUrl = "",
                    imdbId = "tt11280740",
                    statusText = "Вышел",
                    seasons = listOf(SeasonSummary(1, "Сезон 1", 9, "2022", "")),
                    franchiseTitle = "",
                    franchiseParts = emptyList(),
                    cast = emptyList(),
                    similar = emptyList()
                )
            )
            setVmField("_isLoadingDetails", false)
            setVmField("_currentRoute", ScreenRoute.Details("tv", 200))
        }
        composeRule.mainClock.advanceTimeBy(250L)
        // Move right across hero LazyRow buttons: Продолжить (0) -> Озвучка (1) -> Торренты (2) -> Трейлер (3) -> В Избранное (4) -> Убрать из истории (5) -> OK!
        repeat(5) { sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, advanceMs = 150L) }
        composeRule.onNodeWithText("✕ Убрать из истории").assertIsDisplayed()
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 250L)
        assertEquals(1, vm.storage.history.value.size)
        assertEquals("tv:300", vm.storage.history.value.first().mediaKey)

        // 3. Test bulk clear in "Моё" (LIBRARY) -> "🧹 Очистить весь список" / "✕ Очистить историю"
        composeRule.runOnIdle {
            vm.selectSection(com.k1romusic.limio.model.NavSection.LIBRARY)
        }
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.onNodeWithText("✕ Очистить историю").assertIsDisplayed()
        // Press MENU key on focused history card "Укрытие" -> opens HistoryItemActionOverlay -> press OK on "🗑 Удалить из просмотренного"!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_MENU, advanceMs = 200L)
        composeRule.onNodeWithText("🗑 Удалить из просмотренного").assertIsDisplayed()
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 250L)
        assertEquals(0, vm.storage.history.value.size)
        composeRule.onNodeWithText("История пока пуста — включите любой фильм или сериал, и он сохранится здесь.").assertIsDisplayed()
    }

    @Test
    fun exitConfirmationDialogBackFlowTest() {
        composeRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = LimioViewModel(app)
        var exited = false
        var actRef: androidx.activity.ComponentActivity? = null

        composeRule.setContent {
            actRef = androidx.compose.ui.platform.LocalContext.current as? androidx.activity.ComponentActivity
            CompositionLocalProvider(
                LocalGlassPalette provides DarkLiquidGlass,
                com.k1romusic.limio.ui.LocalFluidMotion provides false
            ) {
                LimioBrowseRoot(
                    vm = vm,
                    onExitApp = { exited = true }
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(300L)
        val act = actRef!!

        // 1. From non-HOME section (MOVIES), Back returns to HOME first without showing exit modal
        composeRule.runOnIdle { vm.selectSection(com.k1romusic.limio.model.NavSection.MOVIES) }
        composeRule.mainClock.advanceTimeBy(200L)
        composeRule.runOnIdle { act.onBackPressedDispatcher.onBackPressed() }
        composeRule.mainClock.advanceTimeBy(200L)
        assertEquals(com.k1romusic.limio.model.NavSection.HOME, vm.activeSection.value)
        org.junit.Assert.assertFalse(exited)

        // 2. From HOME, Back opens Wink-style ExitAppConfirmOverlay
        composeRule.runOnIdle { act.onBackPressedDispatcher.onBackPressed() }
        composeRule.mainClock.advanceTimeBy(250L)
        val expectedTitle = if (BuildConfig.IS_LITE_EDITION) "Закрыть LIMIO Lite?" else "Закрыть LIMIO?"
        composeRule.onNodeWithText(expectedTitle).assertIsDisplayed()
        composeRule.onNodeWithText("Вы действительно хотите выйти и закрыть приложение?").assertIsDisplayed()
        composeRule.onNodeWithText("Закрыть").assertIsDisplayed()
        composeRule.onNodeWithText("Отмена").assertIsDisplayed()

        // 3. Second Back dismisses dialog without exiting
        composeRule.runOnIdle { act.onBackPressedDispatcher.onBackPressed() }
        composeRule.mainClock.advanceTimeBy(200L)
        org.junit.Assert.assertFalse(exited)

        // 4. Open dialog again -> press OK on focused "Закрыть" -> calls onExitApp()
        composeRule.runOnIdle { act.onBackPressedDispatcher.onBackPressed() }
        composeRule.mainClock.advanceTimeBy(250L)
        composeRule.onNodeWithText(expectedTitle).assertIsDisplayed()
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 200L)
        assertTrue("Pressing OK on focused 'Закрыть' must exit app!", exited)
    }

    @Test
    fun strictNoveltiesRejectOldYearsAndAllowActiveNewSeasonsTest() {
        val repo = com.k1romusic.limio.data.CatalogRepository()
        val dec2026 = java.time.LocalDate.of(2026, 12, 11)
        assertEquals(java.time.LocalDate.of(2026, 1, 1), repo.noveltyWindowStart(dec2026))

        // Movies: 2025 must NEVER survive strict 2026 novelty filtering
        val rawMovies = listOf(
            MediaCard(id = 1, mediaType = "movie", title = "Старый хит", year = "2025"),
            MediaCard(id = 2, mediaType = "movie", title = "Новинка 2026", year = "2026"),
            MediaCard(id = 3, mediaType = "movie", title = "Классика", year = "2019")
        )
        val filteredMovies = repo.filterStrictNoveltyMovies(rawMovies, minYear = 2026, maxYear = 2026)
        assertEquals(listOf(2), filteredMovies.map { it.id })

        // Series: brand-new 2026 premiere + returning 2024 hit with active 2026 new season (tagged "НОВЫЙ СЕЗОН"),
        // while stale 2025 shows that are NOT airing in 2026 are rejected!
        val premiered2026 = listOf(
            MediaCard(id = 10, mediaType = "tv", title = "Новый русский сериал", year = "2026"),
            MediaCard(id = 11, mediaType = "tv", title = "Старый 2025 сериал", year = "2025")
        )
        val airingNow = listOf(
            MediaCard(id = 12, mediaType = "tv", title = "Хит со 2 сезоном", year = "2024")
        )
        val merged = repo.mergeStrictNoveltySeries(premiered2026, airingNow, minYear = 2026, maxYear = 2026)
        assertEquals(listOf(10, 12), merged.map { it.id })
        assertEquals("НОВИНКА", merged[0].badge)
        assertEquals("НОВЫЙ СЕЗОН", merged[1].badge)
    }

    @Test
    fun iptvMultiMirrorMergeFiltersJunkAndPrioritizesFederalChannelsTest() {
        val repo = com.k1romusic.limio.data.IptvRepository()
        val m3u1 = """
            #EXTM3U
            #EXTINF:-1 group-title="🔺 INFO 🔺",Обновление: 11.12.2026
            http://194.26.229.213/zastavka/index.m3u8
            #EXTINF:-1 group-title="Региональные",Деревня ТВ
            https://example.com/village.m3u8
            #EXTINF:-1 group-title="Основные" tvg-id="pervy" tvg-logo="https://logo/1tv.png",Первый
            https://zabava-htlive.cdn.ngenix.net/hls/CH_1TVSD/variant.m3u8
            #EXTINF:-1 group-title="Основные" tvg-id="pervy-pl2",Первый +2
            https://zabava-htlive.cdn.ngenix.net/hls/CH_1TVSD_2/variant.m3u8
            #EXTINF:-1 group-title="Музыка",Broken Channel [Geo-blocked]
            https://example.com/blocked.m3u8
            #EXTINF:-1 group-title="Кино и сериалы",Кинопремьера HD
            #EXTVLCOPT:http-user-agent=ExoPlayer2/2.37
            #EXTVLCOPT:http-referrer=https://ref.example/
            https://cdn.example.com/kino.m3u8
        """.trimIndent()
        val m3u2 = """
            #EXTM3U
            #EXTINF:-1 group-title="General",Channel One (1080p)
            https://backup.example.com/1tv.m3u8
            #EXTINF:-1 group-title="General",Russia-1 HD
            https://stream.smotrim.ru/hls2/russia_hd/playlist_6.m3u8
        """.trimIndent()

        val channels = repo.parseAndMergePlaylists(listOf(m3u1, m3u2))
        assertEquals(listOf("Первый канал", "Россия 1", "Кинопремьера"), channels.map { it.name })
        assertEquals(2, channels[0].streamUrls.size)
        assertEquals("HlsWinkPlayer", channels[0].streamHeaders[channels[0].streamUrls[0]]?.get("User-Agent"))
        assertEquals("ExoPlayer2/2.37", channels[2].streamHeaders[channels[2].streamUrls[0]]?.get("User-Agent"))
        assertEquals("https://ref.example/", channels[2].streamHeaders[channels[2].streamUrls[0]]?.get("Referer"))
    }

    @Test
    fun playerKinopoiskBottomEpisodePickerSwitchesSeasonAndEpisodeViaDpad() {
        composeRule.mainClock.autoAdvance = false

        var switchedSeason = -1
        var switchedEpisode = -1

        val s1Eps = listOf(
            EpisodeItem(1, 1, "Пилот", "", "", "2026-01-01", 45, 8.2, true),
            EpisodeItem(1, 2, "Второй шаг", "", "", "2026-01-08", 46, 8.5, true),
            EpisodeItem(1, 3, "Поворот", "", "", "2026-01-15", 47, 8.7, true)
        )
        val s2Eps = listOf(
            EpisodeItem(2, 1, "Новый сезон", "", "", "2026-06-01", 48, 8.8, true),
            EpisodeItem(2, 2, "Развязка", "", "", "2026-06-08", 50, 9.0, true)
        )
        val seasons = listOf(
            SeasonSummary(1, "Сезон 1", 3, "2026-01-01", ""),
            SeasonSummary(2, "Сезон 2", 2, "2026-06-01", "")
        )

        val req = PlaybackRequest(
            mediaKey = "tv:777",
            mediaId = 777,
            mediaType = "tv",
            title = "Мотай",
            subtitle = "Сезон 1 · Серия 1 — Пилот",
            originalTitle = "Motay",
            posterUrl = "",
            backdropUrl = "",
            year = "2026",
            rating = 8.4,
            imdbId = "",
            seasonNumber = 1,
            episodeNumber = 1,
            episodeTitle = "Пилот",
            seasons = seasons,
            seasonEpisodes = s1Eps,
            streamUrl = "",
            selectedStudio = "Оригинал"
        )

        composeRule.setContent {
            LimioPlayerScreen(
                request = req,
                motionMode = MotionMode.MEMC_AUTO,
                onCycleMotionMode = {},
                onSaveProgress = { _, _, _, _ -> },
                onSwitchEpisode = { ep, _ ->
                    switchedSeason = ep.seasonNumber
                    switchedEpisode = ep.episodeNumber
                },
                onLoadSeasonEpisodes = { sNum -> if (sNum == 2) s2Eps else s1Eps },
                onClose = {}
            )
        }
        composeRule.mainClock.advanceTimeBy(300L)

        // Open player bottom OSD -> Kinopoisk bottom tab "Сезоны и серии · С1 Е1 из 3" is visible right away!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_UP, advanceMs = 200L)
        composeRule.onNodeWithText("Сезоны и серии · С1 Е1 из 3").assertIsDisplayed()

        // Press DPAD_DOWN from Play/Pause to focus bottom tab, then OK to open the Kinopoisk episode carousel!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_DOWN, advanceMs = 180L)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 250L)

        // Season pills and episode cards are now rendered right at the bottom of the player!
        composeRule.onNodeWithText("Сезон 1").assertIsDisplayed()
        composeRule.onNodeWithText("Сезон 2").assertIsDisplayed()
        composeRule.onNodeWithText("Пилот").assertIsDisplayed()
        composeRule.onNodeWithText("Второй шаг").assertIsDisplayed()

        // Move right to Episode 2 ("Второй шаг") and press OK -> switches immediately!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, advanceMs = 150L)
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 250L)
        assertEquals(1, switchedSeason)
        assertEquals(2, switchedEpisode)
    }

    @Test
    fun searchPaneHasNoCustomOnScreenKeyboardButton() {
        composeRule.mainClock.autoAdvance = false
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = LimioViewModel(app, androidx.lifecycle.SavedStateHandle())
        vm.selectSection(com.k1romusic.limio.model.NavSection.SEARCH)

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassPalette provides DarkLiquidGlass) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    LimioBrowseRoot(vm = vm, onExitApp = {})
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(400L)

        // System search input & voice button exist; custom in-app ЙЦУКЕН toggle button is completely removed!
        composeRule.onNodeWithContentDescription("Голосовой поиск").assertIsDisplayed()
        assertTrue(
            composeRule.onAllNodesWithText("Пробел").fetchSemanticsNodes().isEmpty()
        )
        assertTrue(
            composeRule.onAllNodesWithText("Найти").fetchSemanticsNodes().isEmpty()
        )
    }

    @Test
    fun posterFocusBorderRendersAndMovesInLiteModeTest() {
        composeRule.mainClock.autoAdvance = false
        val cards = listOf(
            MediaCard(id = 101, mediaType = "movie", title = "Фильм Первый", year = "2026", posterUrl = ""),
            MediaCard(id = 102, mediaType = "movie", title = "Фильм Второй", year = "2026", posterUrl = ""),
            MediaCard(id = 103, mediaType = "movie", title = "Фильм Третий", year = "2026", posterUrl = "")
        )
        val firstRequester = androidx.compose.ui.focus.FocusRequester()
        var rootViewRef: android.view.View? = null

        composeRule.setContent {
            rootViewRef = androidx.compose.ui.platform.LocalView.current
            CompositionLocalProvider(
                LocalGlassPalette provides DarkLiquidGlass,
                com.k1romusic.limio.ui.LocalFluidMotion provides false
            ) {
                androidx.compose.foundation.layout.Row(
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .background(DarkLiquidGlass.stageBgColor)
                        .padding(16.dp)
                ) {
                    cards.forEachIndexed { idx, card ->
                        com.k1romusic.limio.ui.PosterMediaCard(
                            card = card,
                            modifier = if (idx == 0) Modifier.focusRequester(firstRequester) else Modifier,
                            onClick = {}
                        )
                    }
                }
            }
        }

        composeRule.runOnIdle { firstRequester.requestFocus() }
        composeRule.mainClock.advanceTimeBy(120L)
        composeRule.waitForIdle()

        fun cardHasWhiteTopBorder(title: String): Boolean {
            val view = rootViewRef!!
            val bmp = android.graphics.Bitmap.createBitmap(
                view.width.coerceAtLeast(1),
                view.height.coerceAtLeast(1),
                android.graphics.Bitmap.Config.ARGB_8888
            )
            view.draw(android.graphics.Canvas(bmp))
            val bounds = composeRule.onNodeWithText(title, useUnmergedTree = true).fetchSemanticsNode().let {
                // Find the PosterMediaCard root (parent Column with merged Button semantics)
                composeRule.onNode(
                    androidx.compose.ui.test.hasText(title) and androidx.compose.ui.test.hasClickAction()
                ).fetchSemanticsNode().boundsInRoot
            }
            val cx = ((bounds.left + bounds.right) * 0.5f).toInt().coerceIn(0, bmp.width - 1)
            val topStart = bounds.top.toInt().coerceIn(0, bmp.height - 1)
            val topEnd = (topStart + 12).coerceAtMost(bmp.height - 1)
            var brightWhitePixels = 0
            for (y in topStart..topEnd) {
                val px = bmp.getPixel(cx, y)
                val r = android.graphics.Color.red(px)
                val g = android.graphics.Color.green(px)
                val b = android.graphics.Color.blue(px)
                if (r >= 240 && g >= 240 && b >= 240) {
                    brightWhitePixels++
                }
            }
            bmp.recycle()
            return brightWhitePixels >= 2
        }

        // 1. Card 1 focused in Lite mode -> crisp white border MUST render on Card 1, NOT on Card 2/3!
        assertTrue("Expected white focus border on Card 1 in Lite mode", cardHasWhiteTopBorder("Фильм Первый"))
        assertTrue("Unfocused Card 2 must NOT have white focus border", !cardHasWhiteTopBorder("Фильм Второй"))

        // 2. Press DPAD_RIGHT -> border MUST move cleanly to Card 2 and clear from Card 1!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, advanceMs = 120L)
        assertTrue("Card 1 border must clear after moving right", !cardHasWhiteTopBorder("Фильм Первый"))
        assertTrue("Expected white focus border on Card 2 in Lite mode", cardHasWhiteTopBorder("Фильм Второй"))

        // 3. Press DPAD_RIGHT -> border MUST move cleanly to Card 3 and clear from Card 2!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_RIGHT, advanceMs = 120L)
        assertTrue("Card 2 border must clear after moving right", !cardHasWhiteTopBorder("Фильм Второй"))
        assertTrue("Expected white focus border on Card 3 in Lite mode", cardHasWhiteTopBorder("Фильм Третий"))
    }
}
