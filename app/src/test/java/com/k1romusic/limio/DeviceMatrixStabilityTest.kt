package com.k1romusic.limio

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.k1romusic.limio.data.SourceAggregator
import com.k1romusic.limio.model.MediaDetails
import com.k1romusic.limio.ui.LimioImageCache
import com.k1romusic.limio.update.LimioUpdateManager
import com.k1romusic.limio.util.LimioLogger
import com.k1romusic.limio.util.LimioTelemetry
import com.k1romusic.limio.util.MemcSupportKind
import com.k1romusic.limio.util.TvCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Multi-Device Manufacturer Stability Matrix:
 * Verifies LIMIO behavior across 4 real-world device classes:
 * 1) 1 GB Low-RAM 720p TV Stick
 * 2) Full HD 1080p SDR External HDMI TV Box (e.g. Amlogic S905W2 slimBOXtv 32-bit)
 * 3) Flagship 4K 120Hz Dolby Vision Smart TV with built-in MEMC chip
 * 4) Smartphone / Tablet Touch Mode
 * Plus verifies Crash Breadcrumb recovery and OTA infinite-loop protection.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceMatrixStabilityTest {

    @Test
    fun matrixCoversLowRamStickFullHdBox4kDolbyVisionTvAndMobile() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        LimioImageCache.configureForDevice(app)
        LimioImageCache.trimMemory(aggressive = false)
        LimioImageCache.trimMemory(aggressive = true)

        // Profile 1: 1 GB Low-RAM 720p TV Stick (SDR, no hardware MEMC chip)
        val lowRamStick = TvCapabilities(
            deviceModel = "TV Stick HD",
            socPlatform = "h313",
            isTvDevice = true,
            displayWidth = 1280,
            displayHeight = 720,
            maxRefreshRateHz = 60f,
            supportedRefreshRatesHz = listOf(50, 60),
            supports120Hz = false,
            supportsSeamless24pOrAfr = false,
            supportsDolbyVision = false,
            supportsHdr10Plus = false,
            supportsHdr10 = false,
            supportsHlg = false,
            supportsWideColorGamut = false,
            maxLuminanceNits = 250,
            memcSupport = MemcSupportKind.HDMI_BOX_TO_TV,
            tvSystemMemcLevel = -1,
            hasAiUpscaler = false,
            hwAv1 = false,
            hwHevc10Bit = true,
            hwVp9Hdr = false,
            hwDolbyVisionDecoder = false,
            supportsDolbyAtmos = false,
            supportsDolbyDigitalPlus = false,
            supportsDts = false,
            hasSpatializer = false,
            hasHdmiAudioSink = true,
            isLowRamDevice = true,
            totalRamMb = 1024
        )
        assertFalse(lowRamStick.is4kDisplay)
        assertFalse(lowRamStick.anyHdrSupported)
        assertFalse(lowRamStick.hasHardwareMemcChip)
        assertFalse("1GB low-RAM stick must use ultra-light non-spring UI tier!", lowRamStick.supportsFluidAnimations)
        assertTrue(lowRamStick.showMemcControls)
        assertTrue(lowRamStick.shouldFallbackDolbyVisionToHevc)

        // Profile 2: 1080p SDR HDMI TV Box (Amlogic S905W2 / slimBOXtv 4GB)
        val fullHdSdrBox = lowRamStick.copy(
            deviceModel = "W2 slimBOXtv",
            socPlatform = "s4",
            displayWidth = 1920,
            displayHeight = 1080,
            hwAv1 = true,
            isLowRamDevice = false,
            totalRamMb = 4096
        )
        assertEquals("Full HD 1080p · 60 Гц", fullHdSdrBox.resolutionSummary)
        assertEquals("SDR (стандартный цвет)", fullHdSdrBox.hdrSummary)
        assertFalse(fullHdSdrBox.hasHardwareMemcChip)
        assertTrue("4GB box must get 60Hz fluid GPU animations!", fullHdSdrBox.supportsFluidAnimations)
        assertTrue(fullHdSdrBox.memcSummary.contains("Не поддерживается"))

        // Profile 3: 4K 120Hz Dolby Vision Smart TV with built-in MEMC chip
        val flagship4kTv = fullHdSdrBox.copy(
            deviceModel = "Haier MatrixTV 4K",
            socPlatform = "mt9653",
            displayWidth = 3840,
            displayHeight = 2160,
            maxRefreshRateHz = 120f,
            supportedRefreshRatesHz = listOf(24, 50, 60, 120),
            supports120Hz = true,
            supportsDolbyVision = true,
            supportsHdr10 = true,
            memcSupport = MemcSupportKind.BUILTIN_TV_CHIP,
            tvSystemMemcLevel = 2
        )
        assertTrue(flagship4kTv.is4kDisplay)
        assertTrue(flagship4kTv.hasHardwareMemcChip)
        assertTrue("Flagship 4K 120Hz Smart TV (4-core Pentonic) must get full 60/120Hz fluid GPU motion!", flagship4kTv.supportsFluidAnimations)
        assertFalse(flagship4kTv.shouldFallbackDolbyVisionToHevc)

        // Profile 4: Mobile Smartphone / Tablet (hides TV MEMC row completely)
        val smartphone = fullHdSdrBox.copy(
            deviceModel = "Android Phone",
            isTvDevice = false,
            displayWidth = 1080,
            displayHeight = 2400,
            memcSupport = MemcSupportKind.NONE_MOBILE
        )
        assertFalse(smartphone.showMemcControls)
        assertFalse(smartphone.hasHardwareMemcChip)
    }

    @Test
    fun crashBreadcrumbPersistsHardwareAndScreenContextWithoutGms() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        LimioLogger.init(app)
        LimioLogger.clearLogs()
        LimioLogger.setScreenBreadcrumb("Player:tv:95396:S1E2")
        LimioLogger.writeLastCrashBreadcrumb(
            "Uncaught exception on thread=main | screen=Player:tv:95396:S1E2 | availRam=1840MB",
            IllegalStateException("Simulated test codec failure")
        )

        val report = LimioLogger.getLastCrashReport()
        assertTrue(report.contains("Player:tv:95396:S1E2"))
        assertTrue(report.contains("Simulated test codec failure"))

        // Clear logs wipes crash breadcrumb cleanly
        LimioLogger.clearLogs()
        assertEquals("", LimioLogger.getLastCrashReport())

        // Verify On-Demand LimioTelemetry anonymous ID, URL token redaction, and user log bundle creation (zero background calls)
        LimioTelemetry.init(app)
        assertTrue(LimioTelemetry.getAnonymousDeviceId().startsWith("tv-"))
        val sanitizedStream = LimioTelemetry.sanitizeUrlForTelemetry(
            "https://cdnr.interkh.com/12_26/01/12/OIRSUGFR/1295772.mpd?fckz2=secret_token&ha=999"
        )
        assertEquals("https://cdnr.interkh.com/...mpd", sanitizedStream)
        assertFalse(sanitizedStream.contains("secret_token"))
        assertEquals(
            "magnet:?xt=urn:btih:[redacted]",
            LimioTelemetry.sanitizeUrlForTelemetry("magnet:?xt=urn:btih:aa11111111111111111111111111111111111111")
        )

        LimioLogger.setScreenBreadcrumb("Player:movie:78:S0E0")
        val bundleJson = LimioTelemetry.buildLogBundleJson(
            sourcePlace = "Меню плеера",
            lastMedia = "Бегущий по лезвию · Дубляж"
        )
        assertEquals("USER_REPORT", bundleJson.getString("eventType"))
        assertEquals("Меню плеера", bundleJson.getString("sourcePlace"))
        assertEquals("Player:movie:78:S0E0", bundleJson.getString("screen"))
    }

    @Test
    fun bladeRunnerMixedTorrentsPreserveAllHdripBdrip1080pAnd4kForBudgetTvs() {
        val details = MediaDetailsStub.bladeRunner()
        val rawIndexerJson = """
            [
              {"tracker":"rutracker","title":"Бегущий по лезвию / Blade Runner (1982) UHD BDRemux 2160p Dolby Vision","magnet":"magnet:?xt=urn:btih:aa11111111111111111111111111111111111111","size":68000000000,"sizeName":"63.3 GB","sid":45,"pir":3,"quality":2160,"videotype":"dolbyvision","voices":["Дубляж"]},
              {"tracker":"rutor","title":"Бегущий по лезвию / Blade Runner (1982) BDRip 1080p | Дубляж, Гаврилов","magnet":"magnet:?xt=urn:btih:bb22222222222222222222222222222222222222","size":11500000000,"sizeName":"10.7 GB","sid":82,"pir":6,"quality":1080,"videotype":"sdr","voices":["Дубляж"]},
              {"tracker":"kinozal","title":"Бегущий по лезвию / Blade Runner (1982) HDRip-AVC | Дубляж","magnet":"magnet:?xt=urn:btih:cc33333333333333333333333333333333333333","size":2200000000,"sizeName":"2.05 GB","sid":19,"pir":1,"quality":0,"videotype":"sdr","voices":["Дубляж"]},
              {"tracker":"nnmclub","title":"Бегущий по лезвию / Blade Runner (1982) BDRip 720p","magnet":"magnet:?xt=urn:btih:dd44444444444444444444444444444444444444","size":4600000000,"sizeName":"4.28 GB","sid":2,"pir":0,"quality":720,"videotype":"sdr","voices":["Дубляж"]}
            ]
        """.trimIndent()

        val parsed = SourceAggregator().parseTorrentIndexerJson(rawIndexerJson, details, seasonNumber = 0)
        assertEquals(4, parsed.size)
        val hdrip = parsed.first { it.tracker == "Kinozal" }
        assertEquals("sdr", hdrip.videoType)
        assertEquals(720, hdrip.qualityInt)

        // Verify installed version helper returns valid live PackageManager code (anti-OTA-loop)
        val app = ApplicationProvider.getApplicationContext<Application>()
        val verCode = LimioUpdateManager.installedVersionCode(app)
        assertNotNull(verCode)

        // Verify 0ms direct in-memory sslip.io IPv4 resolution (bypasses router DNS-rebinding filters while preserving TLS SNI!)
        val sslip = com.k1romusic.limio.network.LimioNetwork.resolveDirectSslipIpv4("31-187-64-184.sslip.io")
        assertNotNull(sslip)
        assertEquals("31.187.64.184", sslip!!.hostAddress)
        assertEquals("31-187-64-184.sslip.io", sslip.hostName)
        assertEquals(null, com.k1romusic.limio.network.LimioNetwork.resolveDirectSslipIpv4("999-1-1-1.sslip.io"))
        assertEquals(null, com.k1romusic.limio.network.LimioNetwork.resolveDirectSslipIpv4("raw.githubusercontent.com"))

        // Verify onResume auto-check readiness & manifest ordering (raw port-443 ahead of releases/latest)
        val mgr = LimioUpdateManager(app)
        assertTrue(mgr.shouldAutoCheckOnResume(nowMs = 120_000L))
        assertTrue(LimioUpdateManager.VERSION_MANIFEST_URLS[1].contains("raw.githubusercontent.com"))

        // Verify ViewModel cold-start onResume() guard skips immediate startup OTA storm (< 5s after VM creation)
        val freshVm = com.k1romusic.limio.ui.LimioViewModel(app)
        freshVm.checkUpdatesOnResumeIfStale(nowMs = System.currentTimeMillis())
        assertFalse("Cold-start onResume must not trigger immediate OTA UI state mutation!", freshVm.updateManager.state.value.isChecking)
    }

    @Test
    fun seriesNeverFallsBackToEpisodeOneWhenLaterEpisodeIsNotUploadedYet() {
        val agg = SourceAggregator()
        val seriesHtmlOnly8Episodes = """
            <script>
            makePlayer({
                seasons: [
                    {
                        season: 2,
                        episodes: [
                            { episode: "1", hls: "https://cdn.example/s02e01.m3u8", audio: { names: ["Дубляж"] } },
                            { episode: "8", hls: "https://cdn.example/s02e08.m3u8", audio: { names: ["Дубляж"] } }
                        ]
                    }
                ]
            });
            </script>
        """.trimIndent()

        // Episode 8 exists -> returns S2E8 stream
        val ep8 = agg.parseMakePlayerHtml(seriesHtmlOnly8Episodes, "https://api.kinogram.best", isSeries = true, targetSeason = 2, targetEpisode = 8)
        assertEquals(1, ep8.size)
        assertTrue(ep8.first().streamUrl.contains("s02e08.m3u8"))

        // Episode 9 is NOT uploaded in balancer yet -> MUST return emptyList() instead of replaying Episode 1!
        val ep9 = agg.parseMakePlayerHtml(seriesHtmlOnly8Episodes, "https://api.kinogram.best", isSeries = true, targetSeason = 2, targetEpisode = 9)
        assertTrue("Missing episode must NEVER replay Episode 1!", ep9.isEmpty())

        // BWA balancer JSON with explicit episodes [1..8] also rejects out-of-range Episode 12 and picks 1080p for Episode 8
        val bwaJson = """
            {"episodes":[1,2,3,4,5,6,7,8],"streams":[
              {"kind":"hls","quality":"720p","url":"https://bwa.example/ep8_720.m3u8","voice":"оригинальный"},
              {"kind":"hls","quality":"1080p","url":"https://bwa.example/ep8_1080.m3u8","voice":"оригинальный"}
            ]}
        """.trimIndent()
        val bwaEp8 = agg.parseBwaBalancerResponse(bwaJson, "VeoVeo", isUhd = false, isSeries = true, targetEpisode = 8)
        assertEquals(1, bwaEp8.size)
        assertEquals("Full HD 1080p", bwaEp8.first().qualityLabel)
        assertTrue(bwaEp8.first().streamUrl.contains("ep8_1080.m3u8"))

        val bwaEp12 = agg.parseBwaBalancerResponse(bwaJson, "VeoVeo", isUhd = false, isSeries = true, targetEpisode = 12)
        assertTrue(bwaEp12.isEmpty())

        // Torrent episode matcher: handles Russian "2 сезон" + TNT through-numbered files (21..36) AND rejects out-of-range episodes (-2)
        val multiSeasonCandidates = listOf(
            Triple(0, "Нейровася/1 сезон/09. Нейровася.mkv", 500_000_000L),
            Triple(1, "Нейровася/1 сезон/10. Нейровася.mkv", 510_000_000L),
            Triple(2, "Нейровася/2 сезон/21.НейроВася.s02.E01.(2026).ts", 1_100_000_000L),
            Triple(3, "Нейровася/2 сезон/29.НейроВася.s02.E09.(2026).ts", 1_150_000_000L)
        )
        assertEquals(
            3,
            com.k1romusic.limio.player.LimioTorrentStreamer.selectBestCandidateId(multiSeasonCandidates, targetSeason = 2, targetEpisode = 9)
        )

        // Incomplete 8-episode torrent pack: requesting Episode 10 MUST return -2 instead of replaying largest file!
        val partial8Pack = (1..8).map { ep ->
            Triple(ep, "Нейровася (2 сезон)/Нейровася.S02E0$ep.1080p.mkv", 900_000_000L + ep * 10_000_000L)
        }
        assertEquals(
            8,
            com.k1romusic.limio.player.LimioTorrentStreamer.selectBestCandidateId(partial8Pack, targetSeason = 2, targetEpisode = 8)
        )
        assertEquals(
            -2,
            com.k1romusic.limio.player.LimioTorrentStreamer.selectBestCandidateId(partial8Pack, targetSeason = 2, targetEpisode = 10)
        )

        // Partial title parser flags "[+9 серия]" and "(1-8 серии из 16)", while leaving "(1-16 из 16)" as complete (null)
        assertEquals(9, com.k1romusic.limio.ui.extractPartialTorrentMaxEpisode("Нейровася (2 сезон) [+9 серия] [Оригинал] [1080p]", 16))
        assertEquals(6, com.k1romusic.limio.ui.extractPartialTorrentMaxEpisode("Нейровася (2 сезон: 1-6 серии из 16) / 2026 / HDTV", 16))
        assertEquals(null, com.k1romusic.limio.ui.extractPartialTorrentMaxEpisode("Нейровася 2 сезон (1-16 из 16) (2026) WEB-DL", 16))

        // Cloned placeholder URLs inside online balancer JSON (where Episode 9 copies Episode 8's file with a fresh token) MUST be rejected!
        val clonedPlaceholderHtml = """
            <script>
            makePlayer({
                seasons: [
                    {
                        season: 2,
                        episodes: [
                            { episode: "1", hls: "https://cdn.example/vod/s02e01/master.m3u8?sig=aaa", audio: { names: ["Дубляж"] } },
                            { episode: "8", hls: "https://cdn.example/vod/s02e08/master.m3u8?sig=bbb", audio: { names: ["Дубляж"] } },
                            { episode: "9", hls: "https://cdn.example/vod/s02e08/master.m3u8?sig=ccc", audio: { names: ["Дубляж"] } }
                        ]
                    }
                ]
            });
            </script>
        """.trimIndent()
        val clonedEp9 = agg.parseMakePlayerHtml(clonedPlaceholderHtml, "https://api.kinogram.best", isSeries = true, targetSeason = 2, targetEpisode = 9)
        assertTrue("Cloned placeholder URL duplicating Episode 8 must be rejected!", clonedEp9.isEmpty())

        // Filmix-style dynamic per-request /s/<session_token>/ URLs pointing to the same underlying MP4 share the exact same streamIdentityKey
        val filmixEp8Key = SourceAggregator.streamIdentityKey("https://nl101.cdnsqu.com/s/FHf829aBcDeFgHiJkLmNoPqR12345/uploads/2026/neiro_hash_480.mp4")
        val filmixEp9CloneKey = SourceAggregator.streamIdentityKey("https://nl101.cdnsqu.com/s/Zz9981xYzAbCdEfGhIjKlMnOp67890/uploads/2026/neiro_hash_480.mp4")
        val filmixRealEp9Key = SourceAggregator.streamIdentityKey("https://nl101.cdnsqu.com/s/Zz9981xYzAbCdEfGhIjKlMnOp67890/uploads/2026/neiro_ep9_480.mp4")
        assertEquals(filmixEp8Key, filmixEp9CloneKey)
        assertTrue(filmixEp8Key != filmixRealEp9Key)

        // BWA sub-balancer returning explicit s02e01 filename when targetEpisode=9 MUST be filtered out
        val bwaWrongFileJson = """
            {"streams":[
              {"kind":"mp4","quality":"1080p","url":"https://bwa.example/neirovasya_s02e01_1080.mp4","voice":"Дубляж"},
              {"kind":"mp4","quality":"1080p","url":"https://bwa.example/neirovasya_s02e09_1080.mp4","voice":"VeoVeo"}
            ]}
        """.trimIndent()
        val bwaFiltered = agg.parseBwaBalancerResponse(bwaWrongFileJson, "VeoVeo", isUhd = false, isSeries = true, targetEpisode = 9)
        assertEquals(1, bwaFiltered.size)
        assertTrue(bwaFiltered.first().streamUrl.contains("s02e09"))
    }

    @Test
    fun processDeathSavedStateAsyncLoggerAndMultiMirrorFailoverIntegrity() {
        val app = ApplicationProvider.getApplicationContext<Application>()

        // 1. Async LimioLogger queue flushes cleanly on demand without blocking UI callers
        LimioLogger.init(app)
        LimioLogger.clearLogs()
        LimioLogger.info("PERF_AUDIT", "Async ring-buffer write check #1")
        LimioLogger.warn("PERF_AUDIT", "Async ring-buffer write check #2")
        val tail = LimioLogger.getRecentLogTail(maxLines = 10)
        assertTrue(tail.contains("Async ring-buffer write check #1"))
        assertTrue(tail.contains("Async ring-buffer write check #2"))

        // 2. SavedStateHandle survives Android TV background process death (restores activeSection & Details route)
        val savedHandle = androidx.lifecycle.SavedStateHandle()
        val vm1 = com.k1romusic.limio.ui.LimioViewModel(app, savedHandle)
        vm1.selectSection(com.k1romusic.limio.model.NavSection.MOVIES)
        vm1.openDetails("movie", 78)
        assertEquals("MOVIES", savedHandle.get<String>("limio_active_section"))
        assertEquals("details", savedHandle.get<String>("limio_route_kind"))
        assertEquals(78, savedHandle.get<Int>("limio_route_entity_id"))

        val vmRestored = com.k1romusic.limio.ui.LimioViewModel(app, savedHandle)
        assertEquals(com.k1romusic.limio.model.NavSection.MOVIES, vmRestored.activeSection.value)
        val restoredRoute = vmRestored.currentRoute.value
        assertTrue(restoredRoute is com.k1romusic.limio.ui.ScreenRoute.Details)
        assertEquals(78, (restoredRoute as com.k1romusic.limio.ui.ScreenRoute.Details).mediaId)

        // 3. Live TV multi-mirror channel playback keeps per-mirror headers intact inside alternativeStreams
        //    with empty fallbackUrl so failover switches cleanly with each mirror's own HTTP headers.
        vmRestored.playTvChannel(
            com.k1romusic.limio.model.TvChannel(
                id = "kino_hd",
                name = "Кино Премьера HD",
                category = "Кино и Сериалы",
                logoUrl = "",
                streamUrls = listOf(
                    "https://mirror1.example/live.m3u8",
                    "https://mirror2.example/live_backup.m3u8",
                    "https://mirror3.example/live_reserve.m3u8"
                )
            )
        )
        val playerRoute = vmRestored.currentRoute.value as com.k1romusic.limio.ui.ScreenRoute.Player
        assertEquals("https://mirror1.example/live.m3u8", playerRoute.request.streamUrl)
        assertEquals("", playerRoute.request.fallbackUrl)
        assertEquals(3, playerRoute.request.alternativeStreams.size)
        assertEquals("https://mirror2.example/live_backup.m3u8", playerRoute.request.alternativeStreams[1].streamUrl)
        assertEquals("https://mirror3.example/live_reserve.m3u8", playerRoute.request.alternativeStreams[2].streamUrl)
    }

    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Test
    fun torrentEngineReliabilityHonestSpeedAndSilkyVerticalScrollSpec() {
        // 1. Embedded libtorrent streaming tuning (4 GB TV vs 1 GB low-RAM stick)
        val tvCfg = com.k1romusic.limio.player.LimioTorrentStreamer.computeStreamingEngineConfig(
            isLowRam = false,
            isLiteEdition = false
        )
        assertTrue(tvCfg.announceToAllTrackers)
        assertTrue(tvCfg.announceToAllTiers)
        assertFalse("DHT must run in parallel with trackers, never fallback-only!", tvCfg.useDhtAsFallback)
        assertFalse("strict_end_game_mode must be false so stalled streaming pieces double-request!", tvCfg.strictEndGameMode)
        assertTrue(tvCfg.usePosixDiskIo)
        assertTrue(tvCfg.enableUpnp)
        assertTrue(tvCfg.enableNatPmp)
        assertTrue(tvCfg.dhtBootstrapNodes.contains("router.bittorrent.com:6881"))
        assertEquals(130, tvCfg.connectionsLimit)

        val stickCfg = com.k1romusic.limio.player.LimioTorrentStreamer.computeStreamingEngineConfig(
            isLowRam = true,
            isLiteEdition = false
        )
        assertEquals(55, stickCfg.connectionsLimit)
        assertTrue(stickCfg.usePosixDiskIo)

        // 2. Non-resetting piece deadline cadence: set once on cycle 0, NOT every 80ms, refresh at ~4s (cycle 50)
        assertTrue(com.k1romusic.limio.player.LimioTorrentStreamer.shouldRefreshStalledDeadline(0))
        assertFalse(com.k1romusic.limio.player.LimioTorrentStreamer.shouldRefreshStalledDeadline(1))
        assertFalse(com.k1romusic.limio.player.LimioTorrentStreamer.shouldRefreshStalledDeadline(25))
        assertTrue(com.k1romusic.limio.player.LimioTorrentStreamer.shouldRefreshStalledDeadline(50))

        // 3. Globally reachable public UDP trackers lead EXTRA_TRACKERS ahead of ISP-blocked bt.t-ru.org
        assertTrue(com.k1romusic.limio.player.LimioTorrentStreamer.EXTRA_TRACKERS.first().startsWith("udp://tracker.opentrackr.org"))
        val enriched = com.k1romusic.limio.player.LimioTorrentStreamer.enrichMagnetWithTrackers(
            "magnet:?xt=urn:btih:aa11111111111111111111111111111111111111"
        )
        assertTrue(enriched.contains("tracker.opentrackr.org"))
        assertTrue(enriched.contains("retracker.local"))

        // 4. Multi-indexer tracker merge + healthy-swarm ranking (fast 15GB 4K WEB-DL beats sluggish 72GB 18-seed Remux!)
        val agg = SourceAggregator()
        val merged = agg.mergeMagnetTrackers(
            "magnet:?xt=urn:btih:aa11111111111111111111111111111111111111&tr=udp%3A%2F%2Fa.example%3A80",
            "magnet:?xt=urn:btih:aa11111111111111111111111111111111111111&tr=udp%3A%2F%2Fa.example%3A80&tr=udp%3A%2F%2Fb.example%3A1337"
        )
        assertTrue(merged.contains("b.example"))

        val heavySluggishRemux = com.k1romusic.limio.model.TorrentReleaseOption(
            id = "heavy_remux",
            title = "Фильм (2025) UHD BDRemux 2160p HDR",
            tracker = "RuTracker",
            magnet = "magnet:?xt=urn:btih:1111111111111111111111111111111111111111",
            sizeLabel = "72.0 ГБ",
            sizeBytes = 72L * 1024 * 1024 * 1024,
            seeds = 18,
            peers = 4,
            qualityInt = 2160,
            videoType = "hdr",
            videoBadge = "Ультра 4K HDR",
            audioFormatBadge = "Dolby Atmos",
            studios = listOf("Дубляж"),
            seasons = emptyList()
        )
        val fastWebDl4k = com.k1romusic.limio.model.TorrentReleaseOption(
            id = "fast_webdl",
            title = "Фильм (2025) WEB-DL 2160p HDR",
            tracker = "Rutor",
            magnet = "magnet:?xt=urn:btih:2222222222222222222222222222222222222222",
            sizeLabel = "15.4 ГБ",
            sizeBytes = 15_400_000_000L,
            seeds = 140,
            peers = 22,
            qualityInt = 2160,
            videoType = "hdr",
            videoBadge = "Ультра 4K HDR",
            audioFormatBadge = "5.1",
            studios = listOf("Дубляж"),
            seasons = emptyList()
        )
        val ranked = agg.sortTorrentReleases(listOf(heavySluggishRemux, fastWebDl4k), preferredStudio = "Дубляж")
        assertEquals("fast_webdl", ranked.first().id)

        // 5. Honest speed badge classification (no false "Мгновенный старт" on 72 GB / 18-seed remux!)
        val (remuxBadge, remuxGreen) = com.k1romusic.limio.ui.classifyTorrentSpeed(heavySluggishRemux)
        assertFalse("72 GB / 18-seed remux must NOT claim Мгновенный старт!", remuxBadge.contains("Мгновенный старт"))
        assertTrue(remuxBadge.contains("Тяжёлый файл"))
        assertFalse(remuxGreen)

        val (fastBadge, fastGreen) = com.k1romusic.limio.ui.classifyTorrentSpeed(fastWebDl4k)
        assertEquals("▲ 140 · Мгновенный старт", fastBadge)
        assertTrue(fastGreen)

        // 6. Google TV continuous linear-pivot vertical scroll spec invariants (1080p & 4K physical pixel viewports)
        // Mathematically proves ZERO mid-flight step discontinuities across every single pixel from +900 to -500!
        val spec = com.k1romusic.limio.ui.SmoothVerticalCatalogBringIntoViewSpec
        val pivot1080 = 1080f * 0.40f // 432.0px (~216dp)
        var prevDist = spec.calculateScrollDistance(offset = 900f, size = 512f, containerSize = 1080f)
        for (px in 899 downTo -500) {
            val d = spec.calculateScrollDistance(offset = px.toFloat(), size = 512f, containerSize = 1080f)
            val jump = kotlin.math.abs(d - prevDist)
            assertTrue("Brick-wall discontinuity detected at offset=$px: prev=$prevDist, cur=$d, jump=$jump", jump <= 2.6f)
            prevDist = d
        }
        // Horizontal move on an anchored shelf returns exact 0f (zero vertical twitch!)
        assertEquals(0f, spec.calculateScrollDistance(offset = pivot1080, size = 512f, containerSize = 1080f), 0.01f)
        // Moving DOWN to Row 1 glides smoothly by exact (offset - pivot) on both 1080p and 4K viewports
        assertEquals(912f - pivot1080, spec.calculateScrollDistance(offset = 912f, size = 512f, containerSize = 1080f), 0.5f)
        assertEquals(1824f - (2160f * 0.40f), spec.calculateScrollDistance(offset = 1824f, size = 1024f, containerSize = 2160f), 0.5f)
        // Moving UP to an upper shelf glides smoothly by exact (offset - pivot)
        assertEquals(-184f - pivot1080, spec.calculateScrollDistance(offset = -184f, size = 512f, containerSize = 1080f), 0.5f)

        // 7. ViewModel populates healthy alternativeTorrents for auto-failover while excluding partial series packs
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = com.k1romusic.limio.ui.LimioViewModel(app)
        val sourcesField = com.k1romusic.limio.ui.LimioViewModel::class.java.getDeclaredField("_sources")
        sourcesField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (sourcesField.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<com.k1romusic.limio.data.AggregatedSources?>).value =
            com.k1romusic.limio.data.AggregatedSources(
                onlineStreams = emptyList(),
                torrents = listOf(heavySluggishRemux, fastWebDl4k)
            )
        vm.playTorrentRelease(MediaDetailsStub.bladeRunner(), heavySluggishRemux, seasonNumber = 0, episodeNumber = 0)
        val torRoute = vm.currentRoute.value as com.k1romusic.limio.ui.ScreenRoute.Player
        assertEquals(1, torRoute.request.alternativeTorrents.size)
        assertEquals("fast_webdl", torRoute.request.alternativeTorrents.first().id)
    }

    @Test
    fun liteEditionEnforces2GbProfileAndIsolatedOta() {
        val liteCfg = com.k1romusic.limio.player.LimioTorrentStreamer.computeStreamingEngineConfig(
            isLowRam = false,
            isLiteEdition = true
        )
        assertEquals(40, liteCfg.connectionsLimit)
        assertEquals(180, liteCfg.maxOutRequestQueue)
        assertEquals(2, liteCfg.aioThreads)
        assertTrue(liteCfg.usePosixDiskIo)

        val stdCfg = com.k1romusic.limio.player.LimioTorrentStreamer.computeStreamingEngineConfig(
            isLowRam = false,
            isLiteEdition = false
        )
        assertEquals(130, stdCfg.connectionsLimit)
        assertEquals(500, stdCfg.maxOutRequestQueue)

        val manifests = LimioUpdateManager.VERSION_MANIFEST_URLS
        if (BuildConfig.IS_LITE_EDITION) {
            assertTrue(manifests.all { it.endsWith("/version_lite.json") })
            assertEquals("com.k1romusic.limio.lite.OTA_INSTALL_STATUS", LimioUpdateManager.ACTION_OTA_INSTALL_STATUS)
            val app = ApplicationProvider.getApplicationContext<Application>()
            // Lite decodes w342 posters at crisp 1:1 (420 * 1.35 = 567 >= 513px) while keeping RGB_565 compactness
            assertEquals(420, LimioImageCache.effectiveMaxPixelDim(app, 760))
            assertTrue(LimioImageCache.effectiveMaxPixelDim(app, 960) <= 640)
            assertEquals(10, LimioImageCache.recommendedPrefetchCardBudget(isBackdrop = false))
            assertEquals(4, LimioImageCache.recommendedPrefetchCardBudget(isBackdrop = true))
        } else {
            assertTrue(manifests.all { it.endsWith("/version.json") })
            val app = ApplicationProvider.getApplicationContext<Application>()
            // Standard edition must NEVER silently downscale posters or backdrops on 1080p-UI 4K TVs!
            assertEquals(760, LimioImageCache.effectiveMaxPixelDim(app, 760))
            assertEquals(1280, LimioImageCache.effectiveMaxPixelDim(app, 1280))
            // Background prefetch budget stays strictly bounded so it never evicts visible top shelves!
            val posterBudget = LimioImageCache.recommendedPrefetchCardBudget(isBackdrop = false)
            assertTrue("Standard prefetch budget must be in 8..24, was $posterBudget", posterBudget in 8..24)
        }
    }
}

private object MediaDetailsStub {
    fun bladeRunner() = MediaDetails(
        id = 78,
        mediaType = "movie",
        title = "Бегущий по лезвию",
        originalTitle = "Blade Runner",
        year = "1982",
        releaseDate = "1982-06-25",
        rating = 8.1,
        runtimeText = "1 ч 57 мин",
        countries = "США",
        genres = listOf("Фантастика", "Триллер"),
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
}
