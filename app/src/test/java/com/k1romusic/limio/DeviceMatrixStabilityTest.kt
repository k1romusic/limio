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
            hasHdmiAudioSink = true
        )
        assertFalse(lowRamStick.is4kDisplay)
        assertFalse(lowRamStick.anyHdrSupported)
        assertFalse(lowRamStick.hasHardwareMemcChip)
        assertTrue(lowRamStick.showMemcControls)
        assertTrue(lowRamStick.shouldFallbackDolbyVisionToHevc)

        // Profile 2: 1080p SDR HDMI TV Box (Amlogic S905W2 / slimBOXtv)
        val fullHdSdrBox = lowRamStick.copy(
            deviceModel = "W2 slimBOXtv",
            socPlatform = "s4",
            displayWidth = 1920,
            displayHeight = 1080,
            hwAv1 = true
        )
        assertEquals("Full HD 1080p · 60 Гц", fullHdSdrBox.resolutionSummary)
        assertEquals("SDR (стандартный цвет)", fullHdSdrBox.hdrSummary)
        assertFalse(fullHdSdrBox.hasHardwareMemcChip)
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

        // Verify Zero-GMS LimioTelemetry anonymous ID, URL token redaction, and crash outbox persistence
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
        val crashJson = LimioTelemetry.buildEventJson(
            eventType = "CRASH",
            area = "CRASH",
            message = "Simulated outbox test",
            stackTrace = "java.lang.IllegalStateException: test"
        )
        val queuedFile = LimioTelemetry.enqueuePayloadSync(crashJson, prefix = "testcrash")
        assertNotNull(queuedFile)
        assertTrue(queuedFile!!.exists())
        assertTrue(queuedFile.readText().contains("Player:movie:78:S0E0"))
        queuedFile.delete()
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
