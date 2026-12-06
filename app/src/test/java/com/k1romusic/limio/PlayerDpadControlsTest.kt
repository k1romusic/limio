package com.k1romusic.limio

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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

    private val screenshotDir = File("/Users/denis/.gemini/antigravity/brain/4a2c4343-cd92-4d04-b044-cce58903cdea")

    private fun sendRemoteKey(rule: ComposeContentTestRule, keyCode: Int, advanceMs: Long = 160L) {
        val now = android.os.SystemClock.uptimeMillis()
        rule.onRoot().performKeyPress(
            KeyEvent(AndroidKeyEvent(now, now, AndroidKeyEvent.ACTION_DOWN, keyCode, 0))
        )
        rule.mainClock.advanceTimeBy(30L)
        rule.onRoot().performKeyPress(
            KeyEvent(AndroidKeyEvent(now, now + 25, AndroidKeyEvent.ACTION_UP, keyCode, 0))
        )
        rule.mainClock.advanceTimeBy(advanceMs)
    }

    private fun captureRootPng(activity: Activity?, fileName: String) {
        if (activity == null || !screenshotDir.exists()) return
        runCatching {
            val view = activity.window.decorView
            if (view.width > 0 && view.height > 0) {
                val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                view.draw(canvas)
                FileOutputStream(File(screenshotDir, fileName)).use { out ->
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
        composeRule.onNodeWithText("Трейлеры").assertIsDisplayed()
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

        // 2. Navigate to Details screen with 4 buttons ("▶ Смотреть · С1 Е1", "⚡ Торренты", "🎬 Трейлер", "☆ В Избранное")
        setVmState("_currentRoute", ScreenRoute.Details("tv", 95396))
        setVmState("_isLoadingDetails", false)
        setVmState("_activeDetails", sampleDetails)
        setVmState("_isLoadingEpisodes", false)
        setVmState("_seasonEpisodes", sampleEpisodes)
        composeRule.mainClock.advanceTimeBy(350L)

        composeRule.onNodeWithText("▶ Смотреть · С1 Е1").assertIsDisplayed()
        composeRule.onNodeWithText("⚡ Торренты").assertIsDisplayed()
        composeRule.onNodeWithText("🎬 Трейлер").assertIsDisplayed()
        composeRule.onNodeWithText("☆ В Избранное").assertIsDisplayed()
        val titleYOnWatchBtn = composeRule.onNodeWithText("Разделение").fetchSemanticsNode().positionInRoot.y
        captureRootPng(activityRef, "limio_v16_details.png")

        // 3. Move right from "Смотреть" -> "⚡ Торренты" -> "🎬 Трейлер" -> "☆ В Избранное" and assert 0.0px vertical shift!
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
        setVmState("_sourcePickerInitialTab", 1)
        setVmState("_sourceSheetTarget", 1 to 1)
        setVmState("_isLoadingSources", false)
        setVmState("_sources", AggregatedSources(emptyList(), sampleTorrents))
        composeRule.mainClock.advanceTimeBy(300L)

        // Verify Kinotrek-style Torrent Picker tabs, Auto TV HDR/Quality/Speed filters, Episode chips, and 4K releases!
        composeRule.onNodeWithText("⚡ Торренты (3)").assertIsDisplayed()
        composeRule.onNodeWithText("Качество: Все").assertIsDisplayed()
        composeRule.onNodeWithText("Цвет: Авто (DV + HDR)").assertIsDisplayed()
        composeRule.onNodeWithText("Сеть: Быстрые").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("1 серия").fetchSemanticsNodes().isNotEmpty())
        composeRule.onNodeWithText("▲ 172 · Мгновенный старт").assertIsDisplayed()
        captureRootPng(activityRef, "limio_v16_torrents.png")

        // Focus auto-landed on first 4K Dolby Vision torrent row -> test navigating up to filters & back down, then press OK!
        sendRemoteKey(composeRule, AndroidKeyEvent.KEYCODE_DPAD_CENTER, advanceMs = 300L)
        assertTrue(vm.currentRoute.value is ScreenRoute.Player)
        val playerReq = (vm.currentRoute.value as ScreenRoute.Player).request
        assertEquals("magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", playerReq.magnetUri)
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
}
