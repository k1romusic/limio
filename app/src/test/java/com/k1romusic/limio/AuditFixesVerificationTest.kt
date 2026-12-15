package com.k1romusic.limio

import android.app.Application
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.media3.common.MimeTypes
import androidx.test.core.app.ApplicationProvider
import com.k1romusic.limio.data.CatalogRepository
import com.k1romusic.limio.data.IptvRepository
import com.k1romusic.limio.data.LimioStorage
import com.k1romusic.limio.data.SourceAggregator
import com.k1romusic.limio.model.MediaCard
import com.k1romusic.limio.model.MediaDetails
import com.k1romusic.limio.model.OnlineStreamOption
import com.k1romusic.limio.model.PersonDetails
import com.k1romusic.limio.model.PlaybackRequest
import com.k1romusic.limio.model.TorrentReleaseOption
import com.k1romusic.limio.model.WatchHistoryEntry
import com.k1romusic.limio.network.LimioNetwork
import com.k1romusic.limio.player.LimioTorrentStreamer
import com.k1romusic.limio.player.TorrentStartOutcome
import com.k1romusic.limio.player.TorrentStreamStatus
import com.k1romusic.limio.player.buildMidPlaybackBufferLabels
import com.k1romusic.limio.player.detectExternalSubtitleMimeType
import com.k1romusic.limio.player.isGenericAudioTrackTitle
import com.k1romusic.limio.player.mergeDefaultHttpHeaders
import com.k1romusic.limio.player.shouldTriggerVideoFreezeRecovery
import com.k1romusic.limio.ui.LimioViewModel
import com.k1romusic.limio.ui.ScreenRoute
import com.k1romusic.limio.update.LimioRemoteConfig
import com.k1romusic.limio.update.LimioUpdateManager
import com.k1romusic.limio.update.LimioUpdateReceiver
import com.k1romusic.limio.update.RemoteReleaseInfo
import com.k1romusic.limio.util.LimioLogger
import com.k1romusic.limio.util.LimioTelemetry
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
class AuditFixesVerificationTest {

    @Test
    fun otaManifestRequiresValid64HexSha256AndHttps() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val mgr = LimioUpdateManager(app)

        // Missing sha256 -> rejected (fail-closed)
        assertNull(
            mgr.parseVersionManifest(
                """{"versionCode":99,"versionName":"2.1.0","apkUrl":"https://example.com/app.apk"}"""
            )
        )
        // Truncated / non-hex sha256 -> rejected
        assertNull(
            mgr.parseVersionManifest(
                """{"versionCode":99,"versionName":"2.1.0","apkUrl":"https://example.com/app.apk","sha256":"deadbeef"}"""
            )
        )
        // Cleartext HTTP URL -> rejected even with valid sha256
        assertNull(
            mgr.parseVersionManifest(
                """{"versionCode":99,"versionName":"2.1.0","apkUrl":"http://example.com/app.apk","sha256":"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"}"""
            )
        )
        // Valid HTTPS + 64-hex SHA-256 -> accepted
        val ok = mgr.parseVersionManifest(
            """{"versionCode":99,"versionName":"2.1.0","apkUrl":"https://example.com/app.apk","sha256":"E3B0C44298FC1C149AFBF4C8996FB92427AE41E4649B934CA495991B7852B855"}"""
        )
        assertNotNull(ok)
        assertEquals(99, ok?.versionCode)
    }

    @Test
    fun otaAbortedByUserDoesNotRelaunchLegacyInstaller() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val mgr = LimioUpdateManager(app)
        val receiver = LimioUpdateReceiver()

        val abortIntent = Intent(LimioUpdateManager.ACTION_OTA_INSTALL_STATUS).apply {
            putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_ABORTED)
            putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, "User cancelled")
        }
        receiver.onReceive(app, abortIntent)

        assertFalse(mgr.state.value.isInstallingSession)
        assertEquals("Установка обновления отменена", mgr.state.value.errorText)
    }

    @Test
    fun telemetrySanitizesUrlsAndMagnetsInLogsAndCrashBreadcrumbs() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        LimioLogger.init(app)
        LimioTelemetry.init(app)
        LimioLogger.clearLogs()

        val secretToken = "SUPER_SECRET_STREAM_TOKEN_9911"
        val secretInfoHash = "8f4e2a1b9c0d3e5f7a1b2c3d4e5f6a7b8c9d0e1f"
        LimioLogger.warn(
            "TEST",
            "Stream failed (https://cdn.balancer.example/s/sess/master.m3u8?sig=$secretToken) and magnet:?xt=urn:btih:$secretInfoHash&dn=PrivateMovie"
        )
        LimioLogger.writeLastCrashBreadcrumb(
            "Crash opening magnet:?xt=urn:btih:$secretInfoHash",
            IllegalStateException("Failed URL https://stream.example/ep1.mp4?token=$secretToken")
        )

        val bundle = LimioTelemetry.buildLogBundleJson(sourcePlace = "unit_test")
        val fullLog = bundle.optString("fullLog")
        val crashReport = bundle.optString("crashReport")

        assertFalse("Stream token leaked in fullLog: $fullLog", fullLog.contains(secretToken))
        assertFalse("Magnet hash leaked in fullLog: $fullLog", fullLog.contains(secretInfoHash))
        assertFalse("Stream token leaked in crashReport: $crashReport", crashReport.contains(secretToken))
        assertFalse("Magnet hash leaked in crashReport: $crashReport", crashReport.contains(secretInfoHash))
        assertTrue(fullLog.contains("magnet:?xt=urn:btih:[redacted]"))
        assertTrue(crashReport.contains("magnet:?xt=urn:btih:[redacted]"))
    }

    @Test
    fun torrentStreamerBoundedHttpLineCapsOversizedInput() {
        val normalReq = "GET /file/0/tok123/stream.mkv HTTP/1.1\r\nRange: bytes=0-1023\r\n\r\n"
        val input = ByteArrayInputStream(normalReq.toByteArray(Charsets.ISO_8859_1))
        assertEquals("GET /file/0/tok123/stream.mkv HTTP/1.1", LimioTorrentStreamer.readBoundedHttpLine(input, 2048))
        assertEquals("Range: bytes=0-1023", LimioTorrentStreamer.readBoundedHttpLine(input, 2048))
        assertEquals("", LimioTorrentStreamer.readBoundedHttpLine(input, 2048))

        // Oversized newline-less payload must stop strictly at maxBytes
        val oversized = ByteArray(32_768) { 'A'.code.toByte() }
        val capped = LimioTorrentStreamer.readBoundedHttpLine(ByteArrayInputStream(oversized), maxBytes = 512)
        assertNotNull(capped)
        assertEquals(512, capped?.length)
    }

    @Test
    fun externalSubtitleMimeTypeDetectsSrtAssTtmlAndVtt() {
        assertEquals(MimeTypes.APPLICATION_SUBRIP, detectExternalSubtitleMimeType("https://cdn.example/subs/ru.srt?sig=abc"))
        assertEquals(MimeTypes.TEXT_SSA, detectExternalSubtitleMimeType("https://cdn.example/subs/forced.ASS#track1"))
        assertEquals(MimeTypes.TEXT_SSA, detectExternalSubtitleMimeType("https://cdn.example/subs/sign.ssa"))
        assertEquals(MimeTypes.APPLICATION_TTML, detectExternalSubtitleMimeType("https://cdn.example/subs/cc.ttml"))
        assertEquals(MimeTypes.TEXT_VTT, detectExternalSubtitleMimeType("https://cdn.example/subs/ru.vtt?token=xyz"))
    }

    @Test
    fun remoteConfigValidatesBwaBaseUrlScheme() {
        assertTrue(LimioRemoteConfig.applyJson("""{"bwaBaseUrl":"javascript:alert(1)"}"""))
        assertEquals("", LimioRemoteConfig.bwaBaseUrl)

        assertTrue(LimioRemoteConfig.applyJson("""{"bwaBaseUrl":"https://mirror.example.org/"}"""))
        assertEquals("https://mirror.example.org", LimioRemoteConfig.bwaBaseUrl)
    }

    @Test
    fun iptvEpgGzipWrapperPreservesPlainXmlWithoutEatingLeadingBytes() {
        val sampleXml = """<?xml version="1.0" encoding="UTF-8"?><tv><programme channel="1tv"/></tv>"""

        // 1) Plain XML (e.g. already gunzipped by OkHttp on EPG_LITE) must preserve leading "<?xml"
        val plainRead = IptvRepository.wrapGzipIfMagicPresent(
            ByteArrayInputStream(sampleXml.toByteArray(Charsets.UTF_8))
        ).bufferedReader(Charsets.UTF_8).readText()
        assertEquals(sampleXml, plainRead)

        // 2) Actual GZIP payload (.xml.gz) must decompress identically
        val gzBytes = ByteArrayOutputStream().use { bos ->
            GZIPOutputStream(bos).use { gz ->
                gz.write(sampleXml.toByteArray(Charsets.UTF_8))
            }
            bos.toByteArray()
        }
        val gzRead = IptvRepository.wrapGzipIfMagicPresent(
            ByteArrayInputStream(gzBytes)
        ).bufferedReader(Charsets.UTF_8).readText()
        assertEquals(sampleXml, gzRead)
    }

    @Test
    fun catalogParseSingleCardHandlesNullAndShortReleaseDatesSafely() {
        val repo = CatalogRepository()

        val nullReleaseJson = JSONObject(
            """{"id":101,"title":"Future Movie","original_title":null,"poster_path":"/p.jpg","release_date":null,"overview":null}"""
        )
        val nullCard = repo.parseSingleCard(nullReleaseJson, mediaType = "movie", defaultBadge = "", today = "2026-12-12")
        assertNotNull(nullCard)
        assertEquals("", nullCard?.year)
        assertEquals("", nullCard?.releaseDate)
        assertEquals("", nullCard?.originalTitle)
        assertEquals("", nullCard?.overview)
        assertEquals("", nullCard?.badge)

        val literalNullJson = JSONObject(
            """{"id":102,"title":"Literal Null","poster_path":"/p2.jpg","release_date":"null"}"""
        )
        val literalNullCard = repo.parseSingleCard(literalNullJson, mediaType = "movie", defaultBadge = "", today = "2026-12-12")
        assertNotNull(literalNullCard)
        assertEquals("", literalNullCard?.year)
        assertEquals("", literalNullCard?.releaseDate)
        assertEquals("", literalNullCard?.badge)

        val shortYearJson = JSONObject(
            """{"id":103,"title":"Year Only Future","poster_path":"/p3.jpg","release_date":"2027"}"""
        )
        val shortYearCard = repo.parseSingleCard(shortYearJson, mediaType = "movie", defaultBadge = "", today = "2026-12-12")
        assertNotNull(shortYearCard)
        assertEquals("2027", shortYearCard?.year)
        assertEquals("2027", shortYearCard?.releaseDate)
        assertEquals("СКОРО · 2027", shortYearCard?.badge)

        val fullFutureJson = JSONObject(
            """{"id":104,"title":"Full Date Future","poster_path":"/p4.jpg","release_date":"2027-05-18"}"""
        )
        val fullFutureCard = repo.parseSingleCard(fullFutureJson, mediaType = "movie", defaultBadge = "", today = "2026-12-12")
        assertNotNull(fullFutureCard)
        assertEquals("2027", fullFutureCard?.year)
        assertEquals("СКОРО · 05.18", fullFutureCard?.badge)
    }

    @Test
    fun sourceAggregatorRejectsWrongSeasonAndUnstructuredSeriesFallbacks() {
        val agg = SourceAggregator()

        val wrongSeasonStreamsJson = """
            {"streams":[{"url":"https://cdn.example/show/s01e05.mp4","quality":"1080p","voice":"Дубляж"}]}
        """.trimIndent()
        assertTrue(
            agg.parseBwaBalancerResponse(
                body = wrongSeasonStreamsJson,
                balName = "Rezka",
                isUhd = false,
                isSeries = true,
                targetEpisode = 5,
                targetSeason = 2
            ).isEmpty()
        )

        val mixedSeasonStreamsJson = """
            {
              "streams":[
                {"url":"https://cdn.example/show/s01e05.mp4","quality":"1080p","voice":"Дубляж"},
                {"url":"https://cdn.example/show/s02e05.mp4","quality":"1080p","voice":"Дубляж"}
              ]
            }
        """.trimIndent()
        val matchedStreams = agg.parseBwaBalancerResponse(
            body = mixedSeasonStreamsJson,
            balName = "Rezka",
            isUhd = false,
            isSeries = true,
            targetEpisode = 5,
            targetSeason = 2
        )
        assertEquals(1, matchedStreams.size)
        assertTrue(matchedStreams.first().streamUrl.contains("s02e05.mp4"))

        val unstructuredHtml = """<script>var file = "https://cdn.example/video/master.m3u8";</script>"""
        assertTrue(
            agg.parseBwaBalancerResponse(
                body = unstructuredHtml,
                balName = "Fallback",
                isUhd = false,
                isSeries = true,
                targetEpisode = 4,
                targetSeason = 1
            ).isEmpty()
        )

        val matchedFallbackHtml = """<script>var file = "https://cdn.example/show/s01e04/master.m3u8";</script>"""
        val fallbackRes = agg.parseBwaBalancerResponse(
            body = matchedFallbackHtml,
            balName = "Fallback",
            isUhd = false,
            isSeries = true,
            targetEpisode = 4,
            targetSeason = 1
        )
        assertEquals(1, fallbackRes.size)
        assertTrue(fallbackRes.first().streamUrl.contains("s01e04"))

        val animeSearchArr = JSONArray(
            """
            [
              {"id": 10, "name": {"main": "Атака титанов", "english": "Attack on Titan"}, "alias": "shingeki-no-kyojin"},
              {"id": 20, "name": {"main": "Атака титанов 2", "english": "Attack on Titan Season 2"}, "alias": "shingeki-no-kyojin-season-2"}
            ]
            """.trimIndent()
        )
        val westernCartoon = MediaDetails(
            id = 1,
            mediaType = "movie",
            title = "Гадкий я 4",
            originalTitle = "Despicable Me 4",
            year = "2024",
            releaseDate = "2024-07-03",
            rating = 7.5,
            runtimeText = "",
            countries = "",
            genres = listOf("Мультфильм"),
            tagline = "",
            overview = "",
            posterUrl = "",
            backdropUrl = "",
            imdbId = "",
            statusText = "",
            seasons = emptyList(),
            franchiseTitle = "",
            franchiseParts = emptyList(),
            cast = emptyList(),
            similar = emptyList()
        )
        assertEquals(0, agg.selectAniLibertyReleaseId(animeSearchArr, westernCartoon, seasonNumber = 1))

        val animeSeries = westernCartoon.copy(
            id = 2,
            mediaType = "tv",
            title = "Атака титанов",
            originalTitle = "Attack on Titan",
            genres = listOf("Аниме", "Мультфильм")
        )
        assertEquals(20, agg.selectAniLibertyReleaseId(animeSearchArr, animeSeries, seasonNumber = 2))
        val season1OnlyArr = JSONArray(
            """[{"id": 10, "name": {"main": "Атака титанов", "english": "Attack on Titan"}, "alias": "shingeki-no-kyojin"}]"""
        )
        assertEquals(0, agg.selectAniLibertyReleaseId(season1OnlyArr, animeSeries, seasonNumber = 2))
    }

    @Test
    fun viewModelNavigateBackCancelsActiveLaunchWithoutPoppingRoute() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = LimioViewModel(app)
        vm.openDetails("movie", 555)
        assertEquals(ScreenRoute.Details("movie", 555), vm.currentRoute.value)

        val quickJobField = LimioViewModel::class.java.getDeclaredField("quickStartJob").apply { isAccessible = true }
        val isQuickField = LimioViewModel::class.java.getDeclaredField("_isQuickStarting").apply { isAccessible = true }
        val trailerJobField = LimioViewModel::class.java.getDeclaredField("trailerLaunchJob").apply { isAccessible = true }
        val isTrailerField = LimioViewModel::class.java.getDeclaredField("_isLaunchingTrailer").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val quickState = isQuickField.get(vm) as MutableStateFlow<Boolean>
        val activeQuickJob = Job()
        quickJobField.set(vm, activeQuickJob)
        quickState.value = true

        assertTrue(vm.navigateBack())
        assertFalse(vm.isQuickStarting.value)
        assertTrue(activeQuickJob.isCancelled)
        assertEquals(ScreenRoute.Details("movie", 555), vm.currentRoute.value)

        @Suppress("UNCHECKED_CAST")
        val trailerState = isTrailerField.get(vm) as MutableStateFlow<Boolean>
        val activeTrailerJob = Job()
        trailerJobField.set(vm, activeTrailerJob)
        trailerState.value = true

        assertTrue(vm.navigateBack())
        assertFalse(vm.isLaunchingTrailer.value)
        assertTrue(activeTrailerJob.isCancelled)
        assertEquals(ScreenRoute.Details("movie", 555), vm.currentRoute.value)

        assertTrue(vm.navigateBack())
        assertEquals(ScreenRoute.Browse, vm.currentRoute.value)
    }

    @Test
    fun aniLibertyReleaseMatcherIsolatesSeason1FromSeason2PlusAndRejectsWesternTitles() {
        val agg = SourceAggregator()
        val animeSeries = MediaDetails(
            id = 1429,
            mediaType = "tv",
            title = "Атака титанов",
            originalTitle = "Attack on Titan",
            year = "2013",
            releaseDate = "2013-04-07",
            rating = 8.7,
            runtimeText = "",
            countries = "",
            genres = listOf("Аниме", "Мультфильм"),
            tagline = "",
            overview = "",
            posterUrl = "",
            backdropUrl = "",
            imdbId = "",
            statusText = "",
            seasons = emptyList(),
            franchiseTitle = "",
            franchiseParts = emptyList(),
            cast = emptyList(),
            similar = emptyList()
        )

        // When AniLiberty ranks Season 2 ("ТВ-2") ahead of Season 1, seasonNumber=1 MUST skip ТВ-2 and pick Season 1!
        val season2RankedFirst = JSONArray(
            """
            [
              {"id": 202, "name": {"main": "Атака титанов ТВ-2", "english": "Attack on Titan 2nd Season"}, "alias": "shingeki-no-kyojin-tv-2"},
              {"id": 101, "name": {"main": "Атака титанов", "english": "Attack on Titan"}, "alias": "shingeki-no-kyojin"}
            ]
            """.trimIndent()
        )
        assertEquals(101, agg.selectAniLibertyReleaseId(season2RankedFirst, animeSeries, seasonNumber = 1))
        assertEquals(202, agg.selectAniLibertyReleaseId(season2RankedFirst, animeSeries, seasonNumber = 2))

        // When only "2 сезон" / "ТВ-2" exists in search results, seasonNumber=1 MUST return 0 (never fall back to Season 2!)
        val onlySeason2Arr = JSONArray(
            """
            [
              {"id": 303, "name": {"main": "Атака титанов (2 сезон)", "english": "Attack on Titan Season 2"}, "alias": "shingeki-no-kyojin-2"}
            ]
            """.trimIndent()
        )
        assertEquals(0, agg.selectAniLibertyReleaseId(onlySeason2Arr, animeSeries, seasonNumber = 1))
        assertEquals(303, agg.selectAniLibertyReleaseId(onlySeason2Arr, animeSeries, seasonNumber = 2))

        // Unrelated Western animated title must be rejected cleanly
        val westernCartoon = animeSeries.copy(
            id = 519182,
            mediaType = "movie",
            title = "Гадкий я 4",
            originalTitle = "Despicable Me 4",
            genres = listOf("Мультфильм")
        )
        assertEquals(0, agg.selectAniLibertyReleaseId(season2RankedFirst, westernCartoon, seasonNumber = 1))
    }

    @Test
    fun updateManagerBuildsCleanStandardAndLiteFallbackUrls() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val mgr = LimioUpdateManager(app)
        val sha = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

        val stdRel = RemoteReleaseInfo(
            versionCode = 48,
            versionName = "2.0.11",
            apkUrl = "https://31-187-64-184.sslip.io:8443/limio/LIMIO_v2.0.11.apk",
            sha256 = sha,
            apkSizeBytes = 36_000_000L,
            changelog = emptyList()
        )
        val stdUrls = mgr.buildCandidateApkUrls(stdRel, isLiteEdition = false)
        assertEquals(
            listOf(
                "https://31-187-64-184.sslip.io:8443/limio/LIMIO_v2.0.11.apk",
                "https://raw.githubusercontent.com/k1romusic/limio-updates/main/LIMIO_v2.0.11.apk",
                "https://github.com/k1romusic/limio-updates/releases/download/v2.0.11/LIMIO_v2.0.11.apk"
            ),
            stdUrls
        )

        val liteRel = RemoteReleaseInfo(
            versionCode = 48,
            versionName = "2.0.11-lite",
            apkUrl = "https://31-187-64-184.sslip.io:8443/limio/LIMIO_Lite_v2.0.11.apk",
            sha256 = sha,
            apkSizeBytes = 24_000_000L,
            changelog = emptyList()
        )
        val liteUrls = mgr.buildCandidateApkUrls(liteRel, isLiteEdition = true)
        assertEquals(
            listOf(
                "https://31-187-64-184.sslip.io:8443/limio/LIMIO_Lite_v2.0.11.apk",
                "https://raw.githubusercontent.com/k1romusic/limio-updates/main/LIMIO_Lite_v2.0.11.apk",
                "https://github.com/k1romusic/limio-updates/releases/download/v2.0.11/LIMIO_Lite_v2.0.11.apk"
            ),
            liteUrls
        )
    }

    @Test
    fun networkClientReturnsNullSafelyOnMalformedUrlsAndInvalidHeaders() {
        assertNull(LimioNetwork.getString("http://"))
        assertNull(LimioNetwork.getString("http://bad host/x"))
        assertNull(LimioNetwork.getString("https://example.invalid/test", mapOf("X-Bad" to "bad\nheader")))

        assertNull(LimioNetwork.postJsonString("http://", "{}"))
        assertNull(LimioNetwork.postJsonString("http://bad host/x", "{}"))
        assertNull(LimioNetwork.postJsonString("https://example.invalid/test", "{}", mapOf("X-Bad" to "bad\nheader")))

        assertNull(LimioNetwork.getBytes("http://"))
        assertNull(LimioNetwork.getBytes("http://bad host/x"))
        assertNull(LimioNetwork.getBytes("https://example.invalid/test", mapOf("X-Bad" to "bad\nheader")))

        runBlocking {
            assertNull(LimioNetwork.getStringCancellable("http://"))
            assertNull(LimioNetwork.getStringCancellable("http://bad host/x"))
            assertNull(LimioNetwork.getStringCancellable("https://example.invalid/test", mapOf("X-Bad" to "bad\nheader")))
        }
    }

    @Test
    fun sourceAggregatorRejectsUntaggedUnstructuredHtmlOnLaterSeasons() {
        val agg = SourceAggregator()
        val untaggedHtml = """<script>var stream = "https://cdn.example/video/master.m3u8";</script>"""
        assertTrue(
            agg.parseBwaBalancerResponse(
                body = untaggedHtml,
                balName = "Fallback",
                isUhd = false,
                isSeries = true,
                targetEpisode = 1,
                targetSeason = 2
            ).isEmpty()
        )

        val taggedSeason2Html = """<script>var stream = "https://cdn.example/show/s02e01/master.m3u8";</script>"""
        val accepted = agg.parseBwaBalancerResponse(
            body = taggedSeason2Html,
            balName = "Fallback",
            isUhd = false,
            isSeries = true,
            targetEpisode = 1,
            targetSeason = 2
        )
        assertEquals(1, accepted.size)
        assertTrue(accepted.first().streamUrl.contains("s02e01/master.m3u8"))
    }

    @Test
    fun viewModelBackStackRestoresPreviousPersonDetailsWithoutStaleActorData() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = LimioViewModel(app)

        val repoField = LimioViewModel::class.java.getDeclaredField("catalogRepo").apply { isAccessible = true }
        val repo = repoField.get(vm) as CatalogRepository

        val personCacheField = CatalogRepository::class.java.getDeclaredField("personCache").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val personCache = personCacheField.get(repo) as MutableMap<Int, PersonDetails>
        personCache[1] = PersonDetails(
            id = 1,
            name = "Actor One",
            biography = "Bio 1",
            photoUrl = "",
            knownFor = "Acting",
            birthYear = "1980",
            credits = emptyList()
        )
        personCache[2] = PersonDetails(
            id = 2,
            name = "Actor Two",
            biography = "Bio 2",
            photoUrl = "",
            knownFor = "Acting",
            birthYear = "1985",
            credits = emptyList()
        )

        val detailsCacheField = CatalogRepository::class.java.getDeclaredField("detailsCache").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val detailsCache = detailsCacheField.get(repo) as MutableMap<String, MediaDetails>
        detailsCache["movie:777"] = MediaDetails(
            id = 777,
            mediaType = "movie",
            title = "Cached Movie",
            originalTitle = "Cached Movie",
            year = "2025",
            releaseDate = "2025-01-01",
            rating = 8.0,
            runtimeText = "120 мин",
            countries = "США",
            genres = listOf("Драма"),
            tagline = "",
            overview = "",
            posterUrl = "",
            backdropUrl = "",
            imdbId = "tt0000777",
            statusText = "Вышел",
            seasons = emptyList(),
            franchiseTitle = "",
            franchiseParts = emptyList(),
            cast = emptyList(),
            similar = emptyList()
        )

        vm.openPerson(1)
        assertEquals(ScreenRoute.Person(1), vm.currentRoute.value)
        assertEquals(1, vm.personDetails.value?.id)
        assertEquals("Actor One", vm.personDetails.value?.name)

        vm.openDetails("movie", 777)
        assertEquals(ScreenRoute.Details("movie", 777), vm.currentRoute.value)

        vm.openPerson(2)
        assertEquals(ScreenRoute.Person(2), vm.currentRoute.value)
        assertEquals(2, vm.personDetails.value?.id)
        assertEquals("Actor Two", vm.personDetails.value?.name)

        assertTrue(vm.navigateBack())
        assertEquals(ScreenRoute.Details("movie", 777), vm.currentRoute.value)

        assertTrue(vm.navigateBack())
        assertEquals(ScreenRoute.Person(1), vm.currentRoute.value)
        assertEquals(1, vm.personDetails.value?.id)
        assertEquals("Actor One", vm.personDetails.value?.name)
    }

    @Test
    fun torrentStartOutcomePreservesEpisodeMissingAndErrorMessageSynchronously() {
        val outcome = TorrentStartOutcome(
            streamUrl = null,
            errorMessage = "В выбранной раздаче только 8 сер. — серии 10 в ней нет.",
            isEpisodeMissing = true
        )
        assertNull(outcome.streamUrl)
        assertTrue(outcome.isEpisodeMissing)
        assertEquals("В выбранной раздаче только 8 сер. — серии 10 в ней нет.", outcome.errorMessage)

        val ready = TorrentStartOutcome(streamUrl = "http://127.0.0.1:8090/stream/ep10.mkv")
        assertEquals("http://127.0.0.1:8090/stream/ep10.mkv", ready.streamUrl)
        assertFalse(ready.isEpisodeMissing)
        assertEquals("", ready.errorMessage)
    }

    @Test
    fun sourceAggregatorIgnoresAspectRatioTokensWhenCheckingUnstructuredSeriesTags() {
        assertFalse(SourceAggregator.hasExplicitEpisodeTag("https://cdn.example/video/16x9/master.m3u8"))
        assertFalse(SourceAggregator.hasExplicitEpisodeTag("https://cdn.example/4x3/index.m3u8?sig=abc"))
        assertTrue(SourceAggregator.hasExplicitEpisodeTag("https://cdn.example/s02e01/16x9/master.m3u8"))

        val agg = SourceAggregator()
        val aspectRatioHtml = """
            <script>
            var a = "https://cdn.example/video/16x9/master.m3u8";
            var b = "https://cdn.example/4x3/index.m3u8";
            </script>
        """.trimIndent()

        assertTrue(
            agg.parseBwaBalancerResponse(
                body = aspectRatioHtml,
                balName = "Fallback",
                isUhd = false,
                isSeries = true,
                targetEpisode = 2,
                targetSeason = 1
            ).isEmpty()
        )
        assertTrue(
            agg.parseBwaBalancerResponse(
                body = aspectRatioHtml,
                balName = "Fallback",
                isUhd = false,
                isSeries = true,
                targetEpisode = 1,
                targetSeason = 2
            ).isEmpty()
        )

        val validS2E1WithAspectHtml = """
            <script>
            var a = "https://cdn.example/video/16x9/master.m3u8";
            var b = "https://cdn.example/s02e01/16x9/master.m3u8";
            </script>
        """.trimIndent()
        val accepted = agg.parseBwaBalancerResponse(
            body = validS2E1WithAspectHtml,
            balName = "Fallback",
            isUhd = false,
            isSeries = true,
            targetEpisode = 1,
            targetSeason = 2
        )
        assertEquals(1, accepted.size)
        assertTrue(accepted.first().streamUrl.contains("s02e01/16x9/master.m3u8"))
    }

    @Test
    fun viewModelCancelsActiveEpisodeSwitchAndPrefetchJobsOnNavigateBackAndNewPlayback() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = LimioViewModel(app)

        val repoField = LimioViewModel::class.java.getDeclaredField("catalogRepo").apply { isAccessible = true }
        val repo = repoField.get(vm) as CatalogRepository
        val detailsCacheField = CatalogRepository::class.java.getDeclaredField("detailsCache").apply { isAccessible = true }
        val seriesDetails = MediaDetails(
            id = 600,
            mediaType = "tv",
            title = "Test Series",
            originalTitle = "Test Series",
            year = "2025",
            releaseDate = "2025-01-01",
            rating = 8.2,
            runtimeText = "45 мин",
            countries = "США",
            genres = listOf("Драма"),
            tagline = "",
            overview = "",
            posterUrl = "",
            backdropUrl = "",
            imdbId = "tt0000600",
            statusText = "Выходит",
            seasons = emptyList(),
            franchiseTitle = "",
            franchiseParts = emptyList(),
            cast = emptyList(),
            similar = emptyList()
        )
        @Suppress("UNCHECKED_CAST")
        (detailsCacheField.get(repo) as MutableMap<String, MediaDetails>)["tv:600"] = seriesDetails

        val epSwitchField = LimioViewModel::class.java.getDeclaredField("episodeSwitchJob").apply { isAccessible = true }
        val epPrefetchField = LimioViewModel::class.java.getDeclaredField("nextEpisodePrefetchJob").apply { isAccessible = true }

        vm.openDetails("tv", 600)
        val onlineOpt = OnlineStreamOption(
            id = "opt1",
            providerName = "Rezka",
            studioName = "Дубляж",
            qualityLabel = "Full HD 1080p",
            audioFormatLabel = "Чистый звук",
            streamUrl = "https://cdn.example/s01e01.m3u8"
        )
        vm.playOnlineStream(seriesDetails, onlineOpt, seasonNumber = 1, episodeNumber = 1)
        assertTrue(vm.currentRoute.value is ScreenRoute.Player)

        val job1Switch = Job()
        val job1Prefetch = Job()
        epSwitchField.set(vm, job1Switch)
        epPrefetchField.set(vm, job1Prefetch)

        assertTrue(vm.navigateBack())
        assertEquals(ScreenRoute.Details("tv", 600), vm.currentRoute.value)
        assertTrue(job1Switch.isCancelled)
        assertTrue(job1Prefetch.isCancelled)
        assertNull(epSwitchField.get(vm))
        assertNull(epPrefetchField.get(vm))

        vm.playOnlineStream(seriesDetails, onlineOpt, seasonNumber = 1, episodeNumber = 1)
        assertTrue(vm.currentRoute.value is ScreenRoute.Player)

        val job2Switch = Job()
        val job2Prefetch = Job()
        epSwitchField.set(vm, job2Switch)
        epPrefetchField.set(vm, job2Prefetch)

        val tor = TorrentReleaseOption(
            id = "t1",
            title = "Test Series S01 1080p",
            tracker = "RuTracker",
            magnet = "magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            sizeLabel = "10 ГБ",
            sizeBytes = 10_000_000_000L,
            seeds = 50,
            peers = 5,
            qualityInt = 1080,
            videoType = "sdr",
            videoBadge = "Full HD 1080p",
            audioFormatBadge = "5.1",
            studios = listOf("Дубляж"),
            seasons = listOf(1)
        )
        vm.playTorrentRelease(seriesDetails, tor, seasonNumber = 1, episodeNumber = 2)
        assertTrue(job2Switch.isCancelled)
        assertTrue(job2Prefetch.isCancelled)
        val playerRoute = vm.currentRoute.value as ScreenRoute.Player
        assertEquals("magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", playerRoute.request.magnetUri)
        assertEquals(2, playerRoute.request.episodeNumber)
    }

    @Test
    fun torrentCandidateSelectionIsolatesEnglishSeasonsAndIgnoresResolutions() {
        val season1Pack = listOf(
            Triple(101, "Show/Season 1/Episode 01.mkv", 1_500_000_000L),
            Triple(102, "Show/Season 1/Episode 02.mkv", 1_500_000_000L),
            Triple(103, "Show/Season 1/Episode 03.mkv", 1_500_000_000L)
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(season1Pack, targetSeason = 2, targetEpisode = 3)
        )

        val singleFileS1 = listOf(Triple(1, "Show.S01E01.mkv", 1_800_000_000L))
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(singleFileS1, targetSeason = 2, targetEpisode = 1)
        )

        val singleFileS2WithResolutions = listOf(
            Triple(7, "Show.S02E01.1920x1080.16x9.mkv", 2_000_000_000L)
        )
        assertEquals(
            7,
            LimioTorrentStreamer.selectBestCandidateId(singleFileS2WithResolutions, targetSeason = 2, targetEpisode = 1)
        )

        val season2MultiWith1080 = listOf(
            Triple(201, "Show/Season 2/Episode 01.1920x1080.mkv", 1_600_000_000L),
            Triple(202, "Show/Season 2/Episode 02.1920x1080.mkv", 1_600_000_000L),
            Triple(203, "Show/Season 2/Episode 03.1920x1080.mkv", 1_600_000_000L)
        )
        assertEquals(
            203,
            LimioTorrentStreamer.selectBestCandidateId(season2MultiWith1080, targetSeason = 2, targetEpisode = 3)
        )
    }

    @Test
    fun otaReceiverFailsClosedOnTerminalErrorsAndUntrustedConfirmIntent() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val mgr = LimioUpdateManager(app)
        val receiver = LimioUpdateReceiver()

        val fakeApk = File(app.cacheDir, "fake_update.apk").apply { writeText("apk") }
        try {
            val apkField = LimioUpdateManager::class.java.getDeclaredField("downloadedApkFile").apply { isAccessible = true }
            apkField.set(mgr, fakeApk)
            val stateField = LimioUpdateManager::class.java.getDeclaredField("_state").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val stateFlow = stateField.get(mgr) as MutableStateFlow<com.k1romusic.limio.update.UpdateUiState>
            val shadowApp = Shadows.shadowOf(app)

            // 1. STATUS_FAILURE_STORAGE must fail closed without firing ACTION_VIEW
            stateFlow.value = stateFlow.value.copy(isInstallingSession = true, errorText = "")
            while (shadowApp.nextStartedActivity != null) {}
            receiver.onReceive(
                app,
                Intent(LimioUpdateManager.ACTION_OTA_INSTALL_STATUS).apply {
                    putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_STORAGE)
                    putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, "Insufficient storage")
                }
            )
            assertFalse(mgr.state.value.isInstallingSession)
            assertTrue(mgr.state.value.errorText.contains("Insufficient storage"))
            assertNull(shadowApp.nextStartedActivity)

            // 2. STATUS_FAILURE_CONFLICT must fail closed without firing ACTION_VIEW
            stateFlow.value = stateFlow.value.copy(isInstallingSession = true, errorText = "")
            while (shadowApp.nextStartedActivity != null) {}
            receiver.onReceive(
                app,
                Intent(LimioUpdateManager.ACTION_OTA_INSTALL_STATUS).apply {
                    putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_CONFLICT)
                    putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, "Signature conflict")
                }
            )
            assertFalse(mgr.state.value.isInstallingSession)
            assertTrue(mgr.state.value.errorText.contains("Signature conflict"))
            assertNull(shadowApp.nextStartedActivity)

            // 3. STATUS_PENDING_USER_ACTION with missing confirmIntent must fail closed
            stateFlow.value = stateFlow.value.copy(isInstallingSession = true, errorText = "")
            while (shadowApp.nextStartedActivity != null) {}
            receiver.onReceive(
                app,
                Intent(LimioUpdateManager.ACTION_OTA_INSTALL_STATUS).apply {
                    putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
                }
            )
            assertFalse(mgr.state.value.isInstallingSession)
            assertTrue(mgr.state.value.errorText.contains("Missing confirmation intent"))
            assertNull(shadowApp.nextStartedActivity)

            // 4. STATUS_PENDING_USER_ACTION with untrusted/non-system confirmIntent must fail closed
            stateFlow.value = stateFlow.value.copy(isInstallingSession = true, errorText = "")
            while (shadowApp.nextStartedActivity != null) {}
            val untrustedConfirm = Intent("android.intent.action.VIEW").setClassName(
                "com.untrusted.installer",
                "com.untrusted.installer.FakeConfirmActivity"
            )
            receiver.onReceive(
                app,
                Intent(LimioUpdateManager.ACTION_OTA_INSTALL_STATUS).apply {
                    putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
                    putExtra(Intent.EXTRA_INTENT, untrustedConfirm)
                }
            )
            assertFalse(mgr.state.value.isInstallingSession)
            assertTrue(mgr.state.value.errorText.contains("Rejected non-system confirmation activity"))
            assertNull(shadowApp.nextStartedActivity)
        } finally {
            fakeApk.delete()
        }
    }

    @Test
    fun makePlayerJsonNullDashDoesNotPoisonEpisodeCloneDetectionOrStreams() {
        val agg = SourceAggregator()
        assertEquals("", SourceAggregator.streamIdentityKey("null"))
        assertEquals("", SourceAggregator.streamIdentityKey("NULL"))

        val html = """
            <script>
            var lok = 1, tok = "sig123";
            o[k]+='&'+tok;
            var cfg = {
              "seasons": [
                {
                  "season": 1,
                  "episodes": [
                    {
                      "episode": 1,
                      "hls": "https://cdn.example/ep1/index.m3u8",
                      "dash": null
                    },
                    {
                      "episode": 2,
                      "hls": "https://cdn.example/ep2/index.m3u8",
                      "dash": null,
                      "audio": { "names": ["Дубляж", null] },
                      "cc": [
                        { "url": null, "name": "Русские" },
                        { "url": "https://cdn.example/sub_ru.vtt", "name": "Русские" }
                      ]
                    }
                  ]
                }
              ]
            };
            </script>
        """.trimIndent()

        val streams = agg.parseMakePlayerHtml(
            html = html,
            origin = "https://embed.example",
            isSeries = true,
            targetSeason = 1,
            targetEpisode = 2
        )

        assertEquals(1, streams.size)
        val first = streams.first()
        assertEquals("https://cdn.example/ep2/index.m3u8?sig123", first.streamUrl)
        assertEquals("", first.dashUrl)
        assertEquals("", first.fallbackUrl)
        assertFalse(first.streamUrl.contains("null", ignoreCase = true))
        assertEquals(1, first.subtitles.size)
        assertEquals("https://cdn.example/sub_ru.vtt?sig123", first.subtitles.first().url)
    }

    @Test
    fun torrentNaturalSortAndUnpaddedEpisodeMatchingPickExactEpisode2In10EpisodePacks() {
        assertTrue(LimioTorrentStreamer.comparePathsNaturally("Episode 2.mkv", "Episode 10.mkv") < 0)
        assertTrue(LimioTorrentStreamer.comparePathsNaturally("2 серия.mkv", "10 серия.mkv") < 0)
        assertTrue(LimioTorrentStreamer.comparePathsNaturally("Show 2/2.mkv", "Show 2/10.mkv") < 0)

        val enPack = (1..10).map { ep -> Triple(ep, "Show/Season 2/Episode $ep.mkv", 1_000_000_000L) }
        assertEquals(2, LimioTorrentStreamer.selectBestCandidateId(enPack, targetSeason = 2, targetEpisode = 2))

        val ruPack = (1..10).map { ep -> Triple(ep, "Show/2 сезон/$ep серия.mkv", 1_000_000_000L) }
        assertEquals(2, LimioTorrentStreamer.selectBestCandidateId(ruPack, targetSeason = 2, targetEpisode = 2))

        val numOnlyPack = (1..10).map { ep -> Triple(ep, "Show 2/$ep.mkv", 1_000_000_000L) }
        assertEquals(2, LimioTorrentStreamer.selectBestCandidateId(numOnlyPack, targetSeason = 2, targetEpisode = 2))

        // Unpadded positional fallback with lexicographical hazard (1, 10, 2, ...) and sequel digit "Show 2"
        val shuffledUnpadded = listOf(1, 10, 2, 3, 4, 5, 6, 7, 8, 9).map { ep ->
            Triple(ep, "Show 2 - $ep.mkv", 1_000_000_000L)
        }
        assertEquals(2, LimioTorrentStreamer.selectBestCandidateId(shuffledUnpadded, targetSeason = 2, targetEpisode = 2))
    }

    @Test
    fun torrentCandidateSelectionEnforcesEpisodeOnSeason0SpecialsAndKeepsMovies() {
        val specialEp1 = listOf(Triple(1, "Show.S00E01.Special.mkv", 1_500_000_000L))
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(specialEp1, targetSeason = 0, targetEpisode = 2)
        )

        val specialEp2 = listOf(Triple(1, "Show.S00E02.Special.mkv", 1_500_000_000L))
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(specialEp2, targetSeason = 0, targetEpisode = 2)
        )

        val singleMovie = listOf(Triple(1, "Movie.2025.1080p.mkv", 8_000_000_000L))
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(singleMovie, targetSeason = 0, targetEpisode = 0)
        )
    }

    @Test
    fun torrentCandidateSelectionSupportsUnderscoreDelimitersAndMultiFileSpecials() {
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show.S01E02_1080p.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 2
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Series_01x02_RUS.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 2
            )
        )

        val underscorePackFromEp2 = listOf(
            Triple(20, "Show.S01E02_1080p.mkv", 1_400_000_000L),
            Triple(30, "Show.S01E03_1080p.mkv", 1_450_000_000L),
            Triple(40, "Show.S01E04_1080p.mkv", 1_500_000_000L)
        )
        assertEquals(
            20,
            LimioTorrentStreamer.selectBestCandidateId(underscorePackFromEp2, targetSeason = 1, targetEpisode = 2)
        )
        assertEquals(
            30,
            LimioTorrentStreamer.selectBestCandidateId(underscorePackFromEp2, targetSeason = 1, targetEpisode = 3)
        )

        val multiFileWithSpecials = listOf(
            Triple(101, "Season 1/Show.S01E01.mkv", 1_200_000_000L),
            Triple(102, "Season 1/Show.S01E02.mkv", 1_200_000_000L),
            Triple(201, "Specials/Show.S00E01.mkv", 800_000_000L),
            Triple(202, "Specials/Show.S00E02.mkv", 820_000_000L)
        )
        assertEquals(
            202,
            LimioTorrentStreamer.selectBestCandidateId(multiFileWithSpecials, targetSeason = 0, targetEpisode = 2)
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(multiFileWithSpecials, targetSeason = 0, targetEpisode = 3)
        )
    }

    @Test
    fun torrentCandidateSelectionRejectsGappedExplicitPacksAndNonSpecialSeason0() {
        val packMissingEp1 = listOf(
            Triple(2, "Show.S01E02.mkv", 1_400_000_000L),
            Triple(3, "Show.S01E03.mkv", 1_450_000_000L)
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(packMissingEp1, targetSeason = 1, targetEpisode = 1)
        )

        val gappedPackMissingEp2 = listOf(
            Triple(1, "Show.S01E01.mkv", 1_400_000_000L),
            Triple(3, "Show.S01E03.mkv", 1_450_000_000L)
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(gappedPackMissingEp2, targetSeason = 1, targetEpisode = 2)
        )

        val season1PackOnly = listOf(
            Triple(1, "Show.S01E01.mkv", 1_400_000_000L),
            Triple(2, "Show.S01E02.mkv", 1_450_000_000L)
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(season1PackOnly, targetSeason = 0, targetEpisode = 2)
        )
    }

    @Test
    fun parseHttpByteRangeHandlesFullPartialSuffixAndUnsatisfiableRanges() {
        val total = 1_000L
        assertEquals(
            LimioTorrentStreamer.HttpByteRange.Full(0L, 999L),
            LimioTorrentStreamer.parseHttpByteRange("", total)
        )
        assertEquals(
            LimioTorrentStreamer.HttpByteRange.Partial(100L, 499L),
            LimioTorrentStreamer.parseHttpByteRange("bytes=100-499", total)
        )
        assertEquals(
            LimioTorrentStreamer.HttpByteRange.Partial(100L, 999L),
            LimioTorrentStreamer.parseHttpByteRange("bytes=100-", total)
        )
        assertEquals(
            LimioTorrentStreamer.HttpByteRange.Partial(500L, 999L),
            LimioTorrentStreamer.parseHttpByteRange("bytes=-500", total)
        )
        assertEquals(
            LimioTorrentStreamer.HttpByteRange.Partial(0L, 999L),
            LimioTorrentStreamer.parseHttpByteRange("bytes=-999999", total)
        )
        assertEquals(
            LimioTorrentStreamer.HttpByteRange.Unsatisfiable,
            LimioTorrentStreamer.parseHttpByteRange("bytes=5000-6000", total)
        )
        assertEquals(
            LimioTorrentStreamer.HttpByteRange.Unsatisfiable,
            LimioTorrentStreamer.parseHttpByteRange("bytes=600-500", total)
        )
        assertEquals(
            LimioTorrentStreamer.HttpByteRange.Unsatisfiable,
            LimioTorrentStreamer.parseHttpByteRange("bytes=-0", total)
        )
        assertEquals(
            LimioTorrentStreamer.HttpByteRange.Unsatisfiable,
            LimioTorrentStreamer.parseHttpByteRange("bytes=abc", total)
        )
    }

    @Test
    fun mergeDefaultHttpHeadersPreservesCustomUaAndIdentifiesGenericAudioTracks() {
        val winkHeaders = mapOf("User-Agent" to "HlsWinkPlayer", "Referer" to "https://wink.ru")
        assertEquals(winkHeaders, mergeDefaultHttpHeaders(winkHeaders, defaultUserAgent = "LimioUA"))

        val lowerHeaders = mapOf("user-agent" to "VLC/3.0")
        val mergedLower = mergeDefaultHttpHeaders(lowerHeaders, defaultUserAgent = "LimioUA")
        assertEquals(1, mergedLower.size)
        assertEquals("VLC/3.0", mergedLower["user-agent"])

        val noUa = mapOf("Referer" to "https://cdn.example/")
        val mergedDefault = mergeDefaultHttpHeaders(noUa, defaultUserAgent = "LimioUA")
        assertEquals("LimioUA", mergedDefault["User-Agent"])
        assertEquals("https://cdn.example/", mergedDefault["Referer"])

        assertTrue(isGenericAudioTrackTitle(""))
        assertTrue(isGenericAudioTrackTitle("Русская дорожка"))
        assertTrue(isGenericAudioTrackTitle("Дорожка 2"))
        assertTrue(isGenericAudioTrackTitle("rus"))
        assertTrue(isGenericAudioTrackTitle("EN"))
        assertTrue(isGenericAudioTrackTitle("Основная русская дорожка"))
        assertFalse(isGenericAudioTrackTitle("Red Head Sound"))
        assertFalse(isGenericAudioTrackTitle("LostFilm"))
    }

    @Test
    fun storageResilientParsingSkipsNullAndMalformedHistoryAndFavoriteEntries() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val storeDir = File(app.filesDir, "limio_store").apply { mkdirs() }
        val histFile = File(storeDir, "watch_history.json")
        val favFile = File(storeDir, "favorites.json")
        try {
            histFile.writeText(
                """
                [
                  null,
                  "corrupt_string",
                  {"mediaKey": "", "id": 1, "title": "EmptyKey"},
                  {"mediaKey": "null", "id": 2, "title": "NullStringKey"},
                  {"mediaKey": "movie:99", "id": 0, "title": "ZeroId"},
                  {"mediaKey": "tv:501", "id": 501, "mediaType": "tv", "title": "Valid Show", "seasonNumber": 2, "episodeNumber": 4}
                ]
                """.trimIndent()
            )
            favFile.writeText(
                """
                [
                  null,
                  12345,
                  {"id": -1, "title": "Negative"},
                  {"id": 0, "title": "Zero"},
                  {"id": 777, "mediaType": "movie", "title": "Valid Movie"}
                ]
                """.trimIndent()
            )

            val storage = LimioStorage(app)
            assertEquals(1, storage.history.value.size)
            assertEquals("tv:501", storage.history.value.first().mediaKey)
            assertEquals(4, storage.history.value.first().episodeNumber)

            assertEquals(1, storage.favorites.value.size)
            assertEquals(777, storage.favorites.value.first().id)
            assertEquals("Valid Movie", storage.favorites.value.first().title)
        } finally {
            histFile.delete()
            favFile.delete()
        }
    }

    @Test
    fun torrentCandidateSelectionHandles3DigitZeroPaddedEpisodes() {
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show.S01E009.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 9
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show_01x009_1080p.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 9
            )
        )
        val pack = listOf(
            Triple(8, "Show/Season 1/Show.S01E008.mkv", 1_000_000_000L),
            Triple(9, "Show/Season 1/Show.S01E009.mkv", 1_000_000_000L),
            Triple(10, "Show/Season 1/Show.S01E010.mkv", 1_000_000_000L)
        )
        assertEquals(
            9,
            LimioTorrentStreamer.selectBestCandidateId(pack, targetSeason = 1, targetEpisode = 9)
        )
    }

    @Test
    fun torrentCandidateSelectionSingleFileEnforcesEp1AndRussianSuffixes() {
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show.S01E05.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 1
            )
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show.S00E02.Special.mkv", 1_500_000_000L)),
                targetSeason = 0,
                targetEpisode = 1
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show.S01E01.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 1
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Pilot.1080p.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 1
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show - 2 серия.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 2
            )
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show - 2 серия.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 1
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show.02-я.серия.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 2
            )
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show.02-я.серия.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 1
            )
        )
    }

    @Test
    fun standaloneEpisodeTagAndThreeDigitZeroPaddedAffixesMatchSymmetrically() {
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Series.E05.1080p.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 1
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Series.E05.1080p.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 5
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Series_E_05.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 5
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Series-E-05.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 5
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Series.E.05.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 5
            )
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(
                    Triple(5, "Series.E05.mkv", 1_500_000_000L),
                    Triple(6, "Series.E06.mkv", 1_500_000_000L)
                ),
                targetSeason = 1,
                targetEpisode = 1
            )
        )
        // Bare 3-digit zero-padded affixes match targetEpisode = 9 cleanly
        assertEquals(
            9,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(
                    Triple(5, "Anime_005_1080p.mkv", 1_000_000_000L),
                    Triple(9, "Anime_009_1080p.mkv", 1_000_000_000L)
                ),
                targetSeason = 1,
                targetEpisode = 9
            )
        )
        // Space after standalone E (e.g. "Wall-E 2") must NOT trigger episode-tag rejection
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(
                    Triple(1, "Wall-E 2 - Part A.mkv", 1_000_000_000L),
                    Triple(2, "Wall-E 2 - Part B.mkv", 1_000_000_000L)
                ),
                targetSeason = 1,
                targetEpisode = 1
            )
        )
    }

    @Test
    fun storageOptCleanStringStripsJsonNullsAndLoadAsyncMergesPreLoadMutations() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val storeDir = File(app.filesDir, "limio_store").apply { mkdirs() }
        val histFile = File(storeDir, "watch_history.json")
        val favFile = File(storeDir, "favorites.json")
        val studioFile = File(storeDir, "studio_prefs.json")
        val uiFile = File(storeDir, "ui_prefs.json")
        try {
            // 1. Verify optCleanString converts JSON null and literal "null" to "" across all stores
            histFile.writeText(
                """
                [
                  {
                    "mediaKey": "tv:100",
                    "id": 100,
                    "mediaType": "tv",
                    "title": "Existing Show",
                    "originalTitle": null,
                    "preferredStudio": "null",
                    "preferredAudioFormat": null,
                    "episodeTitle": "null",
                    "updatedAt": 1000
                  }
                ]
                """.trimIndent()
            )
            favFile.writeText(
                """
                [
                  {
                    "id": 200,
                    "mediaType": "movie",
                    "title": "Existing Movie",
                    "originalTitle": "null",
                    "overview": null,
                    "year": "null"
                  }
                ]
                """.trimIndent()
            )
            studioFile.writeText(
                """
                {
                  "null": "ShouldIgnoreKey",
                  "tv:10": null,
                  "tv:20": "null",
                  "tv:100": "HDRezka"
                }
                """.trimIndent()
            )

            val syncStorage = LimioStorage(app)
            assertEquals(1, syncStorage.history.value.size)
            val loadedHist = syncStorage.history.value.first()
            assertEquals("", loadedHist.originalTitle)
            assertEquals("", loadedHist.preferredStudio)
            assertEquals("", loadedHist.preferredAudioFormat)
            assertEquals("", loadedHist.episodeTitle)

            assertEquals(1, syncStorage.favorites.value.size)
            val loadedFav = syncStorage.favorites.value.first()
            assertEquals("", loadedFav.originalTitle)
            assertEquals("", loadedFav.overview)
            assertEquals("", loadedFav.year)

            assertEquals("", syncStorage.getPreferredStudio("tv:10"))
            assertEquals("", syncStorage.getPreferredStudio("tv:20"))
            assertEquals("", syncStorage.getPreferredStudio("null"))
            assertEquals("HDRezka", syncStorage.getPreferredStudio("tv:100"))

            // 2. Verify loadAsync = true initializes without blocking and merges early mutations with disk
            val asyncStorage = LimioStorage(app, loadAsync = true)
            asyncStorage.upsertWatchHistory(
                WatchHistoryEntry(
                    mediaKey = "tv:300",
                    id = 300,
                    mediaType = "tv",
                    title = "Early Mutated Show",
                    originalTitle = "Early Mutated Show",
                    posterUrl = "",
                    backdropUrl = "",
                    year = "2026",
                    rating = 8.1,
                    positionMs = 12_000L,
                    durationMs = 45_000L,
                    seasonNumber = 1,
                    episodeNumber = 2,
                    episodeTitle = "Ep 2",
                    preferredStudio = "ColdFilm",
                    preferredAudioFormat = "",
                    lastKnownSeason = 1,
                    lastKnownEpisode = 2,
                    hasNewEpisode = false,
                    updatedAt = 2000L
                )
            )
            asyncStorage.toggleFavorite(
                MediaCard(
                    id = 400,
                    mediaType = "movie",
                    title = "Early Mutated Movie"
                )
            )
            asyncStorage.savePreferredStudio("tv:400", "LostFilm")
            asyncStorage.awaitPendingIo()

            assertEquals(listOf("tv:300", "tv:100"), asyncStorage.history.value.map { it.mediaKey })
            assertEquals(listOf(400, 200), asyncStorage.favorites.value.map { it.id })
            assertEquals("HDRezka", asyncStorage.getPreferredStudio("tv:100"))
            assertEquals("ColdFilm", asyncStorage.getPreferredStudio("tv:300"))
            assertEquals("LostFilm", asyncStorage.getPreferredStudio("tv:400"))

            // Confirm persisted snapshot on disk also contains both disk and early-mutated entries
            val reloadStorage = LimioStorage(app)
            assertEquals(listOf("tv:300", "tv:100"), reloadStorage.history.value.map { it.mediaKey })
            assertEquals(listOf(400, 200), reloadStorage.favorites.value.map { it.id })
            assertEquals("LostFilm", reloadStorage.getPreferredStudio("tv:400"))
        } finally {
            histFile.delete()
            favFile.delete()
            studioFile.delete()
            uiFile.delete()
        }
    }

    @Test
    fun savePlaybackProgressPreservesDurationForSameEpisodeAndResetsOnNewEpisode() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val storeDir = File(app.filesDir, "limio_store")
        val histFile = File(storeDir, "watch_history.json")
        val studioFile = File(storeDir, "studio_prefs.json")
        try {
            val vm = LimioViewModel(app)
            vm.storage.awaitPendingIo()

            val ep1Req = PlaybackRequest(
                mediaKey = "tv:910",
                mediaId = 910,
                mediaType = "tv",
                title = "Duration Test Series",
                subtitle = "1 сезон · 1 серия",
                originalTitle = "Duration Test Series",
                posterUrl = "",
                backdropUrl = "",
                year = "2026",
                rating = 8.4,
                imdbId = "",
                seasonNumber = 1,
                episodeNumber = 1,
                episodeTitle = "Pilot"
            )
            vm.savePlaybackProgress(ep1Req, positionMs = 100_000L, durationMs = 2_400_000L, chosenStudio = "HDRezka", chosenAudioFormat = "AAC")
            // Saving progress before ExoPlayer reports durationMs (> 0) for same episode preserves 2_400_000L
            vm.savePlaybackProgress(ep1Req, positionMs = 150_000L, durationMs = 0L, chosenStudio = "HDRezka", chosenAudioFormat = "AAC")
            val ep1Saved = vm.storage.getHistoryEntry("tv:910")
            assertNotNull(ep1Saved)
            assertEquals(150_000L, ep1Saved?.positionMs)
            assertEquals(2_400_000L, ep1Saved?.durationMs)

            // Switching to Episode 2 before duration is known must NOT inherit Episode 1 duration
            val ep2Req = ep1Req.copy(
                subtitle = "1 сезон · 2 серия",
                episodeNumber = 2,
                episodeTitle = "Episode 2"
            )
            vm.savePlaybackProgress(ep2Req, positionMs = 12_000L, durationMs = 0L, chosenStudio = "HDRezka", chosenAudioFormat = "AAC")
            val ep2Saved = vm.storage.getHistoryEntry("tv:910")
            assertNotNull(ep2Saved)
            assertEquals(2, ep2Saved?.episodeNumber)
            assertEquals(0L, ep2Saved?.durationMs)
            vm.storage.awaitPendingIo()
        } finally {
            histFile.delete()
            studioFile.delete()
        }
    }

    @Test
    fun otaSilentUpToDateClearsStaleOfflineErrorAndStatusNotice() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val mgr = LimioUpdateManager(app)

        mgr.applyNetworkCheckFailure(emitUiFeedback = true)
        assertTrue(mgr.state.value.errorText.isNotBlank())
        assertTrue(mgr.state.value.statusNotice.isNotBlank())

        // Subsequent silent check confirms app is up to date -> stale offline error/notice cleared cleanly
        mgr.applyUpToDateResult(currentName = "2.0.14") { false }
        assertEquals("", mgr.state.value.errorText)
        assertEquals("", mgr.state.value.statusNotice)
        assertFalse(mgr.state.value.isChecking)
        assertNull(mgr.state.value.availableRelease)

        // Manual check shows fresh up-to-date notice while keeping errorText empty
        mgr.applyNetworkCheckFailure(emitUiFeedback = true)
        mgr.applyUpToDateResult(currentName = "2.0.14") { true }
        assertEquals("", mgr.state.value.errorText)
        assertEquals("У вас самая свежая версия LIMIO v2.0.14", mgr.state.value.statusNotice)
    }

    @Test
    fun trailerToDetailsNavigationNeverStrandsPlayerOnBackStack() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pushRouteMethod = LimioViewModel::class.java
            .getDeclaredMethod("pushRoute", ScreenRoute::class.java)
            .apply { isAccessible = true }
        val backStackField = LimioViewModel::class.java
            .getDeclaredField("backStack")
            .apply { isAccessible = true }

        val trailerReq = PlaybackRequest(
            mediaKey = "movie:777",
            mediaId = 777,
            mediaType = "movie",
            title = "Trailer Movie",
            subtitle = "Трейлер",
            originalTitle = "Trailer Movie",
            posterUrl = "",
            backdropUrl = "",
            year = "2026",
            rating = 8.0,
            imdbId = "",
            isTrailer = true,
            streamUrl = "https://cdn.example/trailer.m3u8"
        )

        // Case 1: Browse -> Player(trailer) -> openDetailsFromTrailer -> Details -> Back -> Browse
        val vmFromBrowse = LimioViewModel(app)
        pushRouteMethod.invoke(vmFromBrowse, ScreenRoute.Player(trailerReq))
        assertTrue(vmFromBrowse.currentRoute.value is ScreenRoute.Player)

        vmFromBrowse.openDetailsFromTrailer(trailerReq)
        assertEquals(ScreenRoute.Details("movie", 777), vmFromBrowse.currentRoute.value)
        @Suppress("UNCHECKED_CAST")
        val stack1 = backStackField.get(vmFromBrowse) as ArrayDeque<ScreenRoute>
        assertTrue(stack1.none { it is ScreenRoute.Player })
        assertTrue(vmFromBrowse.navigateBack())
        assertEquals(ScreenRoute.Browse, vmFromBrowse.currentRoute.value)
        assertFalse(vmFromBrowse.navigateBack())

        // Case 2: Browse -> Details -> Player(trailer) -> openDetailsFromTrailer -> Details -> Back -> Browse
        val vmFromDetails = LimioViewModel(app)
        vmFromDetails.openDetails("movie", 777)
        pushRouteMethod.invoke(vmFromDetails, ScreenRoute.Player(trailerReq))
        vmFromDetails.openDetailsFromTrailer(trailerReq)
        assertEquals(ScreenRoute.Details("movie", 777), vmFromDetails.currentRoute.value)
        @Suppress("UNCHECKED_CAST")
        val stack2 = backStackField.get(vmFromDetails) as ArrayDeque<ScreenRoute>
        assertTrue(stack2.none { it is ScreenRoute.Player })
        assertTrue(vmFromDetails.navigateBack())
        assertEquals(ScreenRoute.Browse, vmFromDetails.currentRoute.value)

        // Case 3: pushRoute transitioning from Player -> Person never puts Player onto backStack;
        // empty-stack navigateBack on non-Browse recovers cleanly to Browse
        pushRouteMethod.invoke(vmFromDetails, ScreenRoute.Player(trailerReq))
        pushRouteMethod.invoke(vmFromDetails, ScreenRoute.Person(42))
        assertEquals(ScreenRoute.Person(42), vmFromDetails.currentRoute.value)
        assertTrue(stack2.none { it is ScreenRoute.Player })

        stack2.clear()
        assertTrue(vmFromDetails.navigateBack())
        assertEquals(ScreenRoute.Browse, vmFromDetails.currentRoute.value)
        assertFalse(vmFromDetails.navigateBack())
    }

    @Test
    fun parseVersionManifestRejectsNullVersionNameAndSanitizesChangelog() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val mgr = LimioUpdateManager(app)
        val validSha = "a".repeat(64)

        assertNull(
            mgr.parseVersionManifest(
                """{"versionCode": 999, "versionName": null, "apkUrl": "https://cdn.example/app.apk", "sha256": "$validSha"}"""
            )
        )
        assertNull(
            mgr.parseVersionManifest(
                """{"versionCode": 999, "versionName": "null", "apkUrl": "https://cdn.example/app.apk", "sha256": "$validSha"}"""
            )
        )
        assertNull(
            mgr.parseVersionManifest(
                """{"versionCode": 999, "versionName": "2.0.15", "apkUrl": "null", "sha256": "$validSha"}"""
            )
        )
        assertNull(
            mgr.parseVersionManifest(
                """{"versionCode": 999, "versionName": "2.0.15", "apkUrl": "https://cdn.example/app.apk", "sha256": null}"""
            )
        )

        val parsed = mgr.parseVersionManifest(
            """
            {
              "versionCode": 999,
              "versionName": "2.0.15",
              "apkUrl": "https://cdn.example/app.apk",
              "sha256": "$validSha",
              "changelog": ["Исправлен плеер", null, "null", "   ", "Ускорен запуск"]
            }
            """.trimIndent()
        )
        assertNotNull(parsed)
        assertEquals(listOf("Исправлен плеер", "Ускорен запуск"), parsed?.changelog)
    }

    @Test
    fun threeDigitNxNnnWrongSeasonIsRejectedAndSingleFileRespectsSeasonLock() {
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show.02x009.1080p.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 9
            )
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show.02x105.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 105
            )
        )
        assertEquals(
            2,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(
                    Triple(1, "Show.02x009.mkv", 1_500_000_000L),
                    Triple(2, "Show.01x009.mkv", 1_500_000_000L)
                ),
                targetSeason = 1,
                targetEpisode = 9
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show.01x009.1080p.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 9
            )
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show.S02E05.1080p.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 5
            )
        )
    }

    @Test
    fun catalogRepositoryDeduplicatesCastMembersAndMediaCards() {
        val repo = CatalogRepository()
        val castArr = JSONArray().apply {
            put(JSONObject().put("id", 0).put("name", "Invalid Zero"))
            put(JSONObject().put("id", -5).put("name", "Invalid Negative"))
            put(JSONObject().put("id", 9).put("name", "null"))
            put(JSONObject().put("id", 10).put("name", "Dual Actor").put("character", "Hero"))
            put(JSONObject().put("id", 10).put("name", "Dual Actor").put("character", "Villain"))
            for (i in 101..122) {
                put(JSONObject().put("id", i).put("name", "Actor $i").put("character", "Role $i"))
            }
        }
        val cast = repo.parseCastMembers(castArr)
        assertEquals(20, cast.size)
        assertEquals(20, cast.map { it.id }.distinct().size)
        assertTrue(cast.none { it.id <= 0 || it.name.isBlank() })
        assertEquals(10, cast.first().id)
        assertEquals("Hero", cast.first().role)
        assertEquals(119, cast.last().id)

        val cardsArr = JSONArray().apply {
            put(JSONObject().put("id", 50).put("media_type", "movie").put("title", "First Title").put("poster_path", "/p1.jpg"))
            put(JSONObject().put("id", 50).put("media_type", "movie").put("title", "Duplicate Movie").put("poster_path", "/p2.jpg"))
            put(JSONObject().put("id", 50).put("media_type", "tv").put("name", "Same Id Different Type").put("poster_path", "/p3.jpg"))
        }
        val cards = repo.parseMediaCards(cardsArr, fallbackType = "movie", defaultBadge = "")
        assertEquals(listOf("movie:50", "tv:50"), cards.map { it.mediaKey })
        assertEquals("First Title", cards.first().title)
    }

    @Test
    fun storageDeduplicatesDuplicateMediaKeysInHistoryAndFavorites() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val storeDir = File(app.filesDir, "limio_store").apply { mkdirs() }
        val histFile = File(storeDir, "watch_history.json")
        val favFile = File(storeDir, "favorites.json")
        try {
            histFile.writeText(
                """
                [
                  {"mediaKey": "tv:700", "id": 700, "mediaType": "tv", "title": "Show One First", "updatedAt": 2000},
                  {"mediaKey": "tv:700", "id": 700, "mediaType": "tv", "title": "Show One Duplicate", "updatedAt": 1000},
                  {"mediaKey": "movie:800", "id": 800, "mediaType": "movie", "title": "Movie Two", "updatedAt": 1500}
                ]
                """.trimIndent()
            )
            favFile.writeText(
                """
                [
                  {"id": 900, "mediaType": "movie", "title": "Fav First"},
                  {"id": 900, "mediaType": "movie", "title": "Fav Duplicate"}
                ]
                """.trimIndent()
            )

            val storage = LimioStorage(app, loadAsync = false)
            assertEquals(listOf("tv:700", "movie:800"), storage.history.value.map { it.mediaKey })
            assertEquals("Show One First", storage.history.value.first().title)
            assertEquals(listOf("movie:900"), storage.favorites.value.map { it.mediaKey })
            assertEquals("Fav First", storage.favorites.value.first().title)
        } finally {
            histFile.delete()
            favFile.delete()
        }
    }

    @Test
    fun selectBestCandidateIdRejectsTenBitOfTenAndConflictingEpisodeTitleNumbers() {
        val ongoingPartialPack = (1..8).map { ep ->
            Triple(
                ep,
                "Show.S01.[01-08 of 10]/Show.S01E${String.format("%02d", ep)}.2160p.10-bit.HDR.mkv",
                1_500_000_000L
            )
        }
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                ongoingPartialPack,
                targetSeason = 1,
                targetEpisode = 10
            )
        )

        val untaggedAnime8 = (1..8).map { ep ->
            Triple(
                ep,
                "[SubsPlease] Show - ${String.format("%02d", ep)} (1080p) [10-bit].mkv",
                900_000_000L
            )
        }
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                untaggedAnime8,
                targetSeason = 1,
                targetEpisode = 10
            )
        )
        val untaggedAnime10 = untaggedAnime8 + Triple(10, "[SubsPlease] Show - 10 (1080p) [10-bit].mkv", 900_000_000L)
        assertEquals(
            10,
            LimioTorrentStreamer.selectBestCandidateId(
                untaggedAnime10,
                targetSeason = 1,
                targetEpisode = 10
            )
        )

        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show.S01E01.Episode.10.Years.Later.mkv", 1_500_000_000L)),
                targetSeason = 1,
                targetEpisode = 10
            )
        )
        assertEquals(
            10,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(
                    Triple(1, "Show.Season.1/Episode.01.mkv", 1_000_000_000L),
                    Triple(10, "Show.Season.1/Episode.10.mkv", 1_000_000_000L)
                ),
                targetSeason = 1,
                targetEpisode = 10
            )
        )
    }

    @Test
    fun selectBestCandidateIdSanitizesRangeNoiseInUntaggedStemsAndBlocksMixedBonus() {
        val untaggedRangePack = (1..8).map { ep ->
            Triple(
                ep,
                "Anime - ${String.format("%02d", ep)} [01-08 of 10] [1080p].mkv",
                950_000_000L
            )
        }
        assertEquals(
            8,
            LimioTorrentStreamer.selectBestCandidateId(
                untaggedRangePack,
                targetSeason = 1,
                targetEpisode = 8
            )
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                untaggedRangePack,
                targetSeason = 1,
                targetEpisode = 10
            )
        )

        val ofTenPack = (1..8).map { ep ->
            Triple(
                ep,
                "Show ${String.format("%02d", ep)} of 10.mkv",
                900_000_000L
            )
        }
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                ofTenPack,
                targetSeason = 1,
                targetEpisode = 1
            )
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                ofTenPack,
                targetSeason = 1,
                targetEpisode = 10
            )
        )

        val mixedWithBonus = (1..8).map { ep ->
            Triple(ep, "Show.S01E${String.format("%02d", ep)}.mkv", 1_200_000_000L)
        } + Triple(99, "Extras/Bonus 10.mkv", 400_000_000L)
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                mixedWithBonus,
                targetSeason = 1,
                targetEpisode = 10
            )
        )
    }

    @Test
    fun limioNetworkRequireHttpsRejectsPlaintextHttpUpfront() = runBlocking {
        assertNull(LimioNetwork.getStringCancellable("http://example.com/version.json", requireHttps = true))
        assertNull(LimioNetwork.postJsonString("http://example.com/log", "{}", requireHttps = true))
    }

    @Test
    fun seasonZeroSpecialsIsolatesParseMakePlayerHtmlAgainstSeason1And2() {
        val agg = SourceAggregator()
        val htmlWithoutS0 = """
            <script>
            var cfg = {
              "seasons": [
                { "season": 1, "episodes": [{ "episode": 1, "hls": "https://cdn.example/s1e1.m3u8" }] },
                { "season": 2, "episodes": [{ "episode": 1, "hls": "https://cdn.example/s2e1.m3u8" }] }
              ]
            };
            </script>
        """.trimIndent()
        assertTrue(
            agg.parseMakePlayerHtml(
                html = htmlWithoutS0,
                origin = "https://embed.example",
                isSeries = true,
                targetSeason = 0,
                targetEpisode = 1
            ).isEmpty()
        )

        val htmlWithS0 = """
            <script>
            var cfg = {
              "seasons": [
                { "season": 0, "episodes": [{ "episode": 1, "hls": "https://cdn.example/s0e1.m3u8", "audio": { "names": ["Дубляж"] } }] },
                { "season": 1, "episodes": [{ "episode": 1, "hls": "https://cdn.example/s1e1.m3u8", "audio": { "names": ["Дубляж"] } }] }
              ]
            };
            </script>
        """.trimIndent()
        val s0Streams = agg.parseMakePlayerHtml(
            html = htmlWithS0,
            origin = "https://embed.example",
            isSeries = true,
            targetSeason = 0,
            targetEpisode = 1
        )
        assertEquals(1, s0Streams.size)
        assertEquals("https://cdn.example/s0e1.m3u8", s0Streams.first().streamUrl)
    }

    @Test
    fun seasonZeroSpecialsIsolatesBwaLampacAndUrlContradicts() {
        assertTrue(SourceAggregator.urlContradictsTargetEpisode("https://cdn.example/show/s01e01.mp4", 1, 0))
        assertFalse(SourceAggregator.urlContradictsTargetEpisode("https://cdn.example/show/s00e01.mp4", 1, 0))

        val agg = SourceAggregator()
        val s1DataJson = """{"type": "episode", "data": [{"episode": 1, "season": 1, "method": "play", "url": "https://cdn.example/s01e01.mp4", "translate": "LostFilm"}]}"""
        assertTrue(
            agg.parseBwaBalancerResponse(
                body = s1DataJson,
                balName = "BWA",
                isUhd = false,
                isSeries = true,
                targetEpisode = 1,
                targetSeason = 0
            ).isEmpty()
        )

        val untaggedStreamsJson = """{"streams": [{"url": "https://cdn.example/ep1.m3u8", "quality": "1080p", "voice": "LostFilm"}]}"""
        assertTrue(
            agg.parseBwaBalancerResponse(
                body = untaggedStreamsJson,
                balName = "BWA",
                isUhd = false,
                isSeries = true,
                targetEpisode = 1,
                targetSeason = 0
            ).isEmpty()
        )

        val explicitS0StreamsJson = """{"streams": [{"url": "https://cdn.example/s00e01.m3u8", "quality": "1080p", "voice": "LostFilm"}]}"""
        val s0FromStreams = agg.parseBwaBalancerResponse(
            body = explicitS0StreamsJson,
            balName = "BWA",
            isUhd = false,
            isSeries = true,
            targetEpisode = 1,
            targetSeason = 0
        )
        assertEquals(1, s0FromStreams.size)
        assertEquals("https://cdn.example/s00e01.m3u8", s0FromStreams.first().streamUrl)

        val explicitS0DataJson = """{"type": "episode", "data": [{"episode": 1, "season": 0, "method": "play", "url": "https://cdn.example/s00e01_data.m3u8", "translate": "LostFilm"}]}"""
        val s0FromData = agg.parseBwaBalancerResponse(
            body = explicitS0DataJson,
            balName = "BWA",
            isUhd = false,
            isSeries = true,
            targetEpisode = 1,
            targetSeason = 0
        )
        assertEquals(1, s0FromData.size)
        assertEquals("https://cdn.example/s00e01_data.m3u8", s0FromData.first().streamUrl)

        // Lampac follow-up URLs reject Season 1 and untagged episodes for targetSeason = 0, accepting Season 0
        assertNull(agg.extractLampacFollowUrl("""{"type": "season", "data": [{"season": 1, "url": "/lite/s1"}]}""", "https://bwa.example", 0, 1))
        assertNull(agg.extractLampacFollowUrl("""{"type": "episode", "data": [{"episode": 1, "method": "call", "url": "/lite/e1"}]}""", "https://bwa.example", 0, 1))
        assertTrue(
            agg.extractLampacFollowUrl("""{"type": "season", "data": [{"season": 0, "url": "/lite/s0"}]}""", "https://bwa.example", 0, 1)
                ?.contains("/lite/s0") == true
        )
        assertTrue(
            agg.extractLampacFollowUrl("""{"type": "episode", "data": [{"episode": 1, "season": 0, "method": "call", "url": "/lite/s0e1"}]}""", "https://bwa.example", 0, 1)
                ?.contains("/lite/s0e1") == true
        )
    }

    @Test
    fun aniLibertyReleaseMatcherIsolatesSeasonZeroSpecials() {
        val agg = SourceAggregator()
        val animeSeries = MediaDetails(
            id = 1429,
            mediaType = "tv",
            title = "Атака титанов",
            originalTitle = "Attack on Titan",
            year = "2013",
            releaseDate = "2013-04-07",
            rating = 8.7,
            runtimeText = "24 мин",
            countries = "Япония",
            genres = listOf("Аниме"),
            tagline = "",
            overview = "",
            posterUrl = "",
            backdropUrl = "",
            imdbId = "",
            statusText = "",
            seasons = emptyList(),
            franchiseTitle = "",
            franchiseParts = emptyList(),
            cast = emptyList(),
            similar = emptyList()
        )
        val s1Only = JSONArray().apply {
            put(JSONObject().put("id", 101).put("name", JSONObject().put("main", "Атака титанов").put("english", "Attack on Titan")))
        }
        assertEquals(0, agg.selectAniLibertyReleaseId(s1Only, animeSeries, seasonNumber = 0))

        val mixed = JSONArray().apply {
            put(JSONObject().put("id", 101).put("name", JSONObject().put("main", "Атака титанов").put("english", "Attack on Titan")))
            put(JSONObject().put("id", 202).put("name", JSONObject().put("main", "Атака титанов: Спецвыпуски").put("english", "Attack on Titan OVA")))
        }
        assertEquals(202, agg.selectAniLibertyReleaseId(mixed, animeSeries, seasonNumber = 0))

        // 1. Season 0 matches "Season 2 OVA" cleanly (not rejected by laterSeasonRegex)
        val s2OvaOnly = JSONArray().apply {
            put(JSONObject().put("id", 303).put("name", JSONObject().put("main", "Атака титанов 2 сезон Спецвыпуски").put("english", "Attack on Titan Season 2 OVA")))
        }
        assertEquals(303, agg.selectAniLibertyReleaseId(s2OvaOnly, animeSeries, seasonNumber = 0))

        // 2. OVAs/Specials ranked first must NOT hijack regular Season 1 or Season 2 selection
        val ovaRankedFirst = JSONArray().apply {
            put(JSONObject().put("id", 301).put("name", JSONObject().put("main", "Атака титанов OVA").put("english", "Attack on Titan OVA")))
            put(JSONObject().put("id", 302).put("name", JSONObject().put("main", "Атака титанов 2 сезон OVA").put("english", "Attack on Titan Season 2 OVA")))
            put(JSONObject().put("id", 101).put("name", JSONObject().put("main", "Атака титанов").put("english", "Attack on Titan")))
            put(JSONObject().put("id", 202).put("name", JSONObject().put("main", "Атака титанов 2 сезон").put("english", "Attack on Titan Season 2")))
        }
        assertEquals(101, agg.selectAniLibertyReleaseId(ovaRankedFirst, animeSeries, seasonNumber = 1))
        assertEquals(202, agg.selectAniLibertyReleaseId(ovaRankedFirst, animeSeries, seasonNumber = 2))
    }

    @Test
    fun selectBestCandidateIdHandlesUnpaddedGappedAndContiguousThroughNumberedPacks() {
        val gapped = listOf(
            Triple(2, "Show 2 - 2 (1080p).mkv", 1_000_000_000L),
            Triple(4, "Show 2 - 4 (1080p).mkv", 1_000_000_000L)
        )
        assertEquals(
            2,
            LimioTorrentStreamer.selectBestCandidateId(gapped, targetSeason = 1, targetEpisode = 2)
        )
        assertEquals(
            4,
            LimioTorrentStreamer.selectBestCandidateId(gapped, targetSeason = 1, targetEpisode = 4)
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(gapped, targetSeason = 1, targetEpisode = 1)
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(gapped, targetSeason = 1, targetEpisode = 3)
        )

        val contiguousSeason2 = (21..24).map { num ->
            Triple(num, "Season 2/$num.mkv", 1_000_000_000L)
        }
        assertEquals(
            21,
            LimioTorrentStreamer.selectBestCandidateId(contiguousSeason2, targetSeason = 2, targetEpisode = 1)
        )
    }

    @Test
    fun parseTorrentIndexerJsonIsolatesSeasonZeroSpecialsFromRegularSingleSeasonPacks() {
        val agg = SourceAggregator()
        val series = MediaDetails(
            id = 550,
            mediaType = "tv",
            title = "Тестовый сериал",
            originalTitle = "Test Series",
            year = "2024",
            releaseDate = "2024-01-01",
            rating = 8.1,
            runtimeText = "45 мин",
            countries = "США",
            genres = listOf("Драма"),
            tagline = "",
            overview = "",
            posterUrl = "",
            backdropUrl = "",
            imdbId = "",
            statusText = "",
            seasons = emptyList(),
            franchiseTitle = "",
            franchiseParts = emptyList(),
            cast = emptyList(),
            similar = emptyList()
        )
        val rawJson = JSONArray().apply {
            put(
                JSONObject()
                    .put("tracker", "rutor")
                    .put("magnet", "magnet:?xt=urn:btih:1111111111111111111111111111111111111111")
                    .put("title", "Тестовый сериал / Сезон 1 [1080p]")
                    .put("seasons", JSONArray(listOf(1)))
                    .put("sid", 25)
                    .put("pir", 4)
            )
            put(
                JSONObject()
                    .put("tracker", "rutor")
                    .put("magnet", "magnet:?xt=urn:btih:2222222222222222222222222222222222222222")
                    .put("title", "Тестовый сериал / Сезон 2 [1080p]")
                    .put("seasons", JSONArray())
                    .put("sid", 18)
                    .put("pir", 2)
            )
            put(
                JSONObject()
                    .put("tracker", "rutor")
                    .put("magnet", "magnet:?xt=urn:btih:3333333333333333333333333333333333333333")
                    .put("title", "Тестовый сериал / Specials [1080p]")
                    .put("seasons", JSONArray(listOf(0)))
                    .put("sid", 15)
                    .put("pir", 3)
            )
            put(
                JSONObject()
                    .put("tracker", "rutracker")
                    .put("magnet", "magnet:?xt=urn:btih:4444444444444444444444444444444444444444")
                    .put("title", "Тестовый сериал / OVA / Спецвыпуск [1080p]")
                    .put("seasons", JSONArray(listOf(1)))
                    .put("sid", 12)
                    .put("pir", 1)
            )
        }.toString()

        val specialsTorrents = agg.parseTorrentIndexerJson(rawJson, series, seasonNumber = 0)
        assertEquals(2, specialsTorrents.size)
        assertTrue(specialsTorrents.any { it.title.contains("Specials") })
        assertTrue(specialsTorrents.any { it.title.contains("Спецвыпуск") })
        assertTrue(specialsTorrents.none { it.title.contains("Сезон 1") || it.title.contains("Сезон 2") })
    }

    @Test
    fun limioLoggerStoresInAppPrivateFilesDirAndRedactsSecretsOnDisk() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        LimioLogger.init(app)
        try {
            val logPath = LimioLogger.getLogPath()
            assertTrue(logPath.isNotBlank())
            val appFilesCanonical = app.filesDir.canonicalPath
            assertTrue(File(logPath).canonicalPath.startsWith(appFilesCanonical))
            val extDir = app.getExternalFilesDir(null)
            if (extDir != null && extDir.canonicalPath != appFilesCanonical) {
                assertFalse(File(logPath).canonicalPath.startsWith(extDir.canonicalPath))
            }

            LimioLogger.warn(
                "TEST_REDACT",
                "Failed https://api.example/3/movie/1?api_key=SECRET_TMDB_KEY_999&token=SECRET_TOKEN_1234 " +
                    "stream https://cdn.example/s/abcdef1234567890/stream " +
                    "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
                RuntimeException("Nested error https://cdn.example/token/LongSecretPathToken999?sig=LEAKED")
            )
            LimioLogger.writeLastCrashBreadcrumb(
                "Crash at https://host.example/play?token=HEADER_SECRET_XYZ",
                IllegalStateException("Fail magnet:?xt=urn:btih:deadbeefdeadbeefdeadbeefdeadbeefdeadbeef")
            )

            val tail = LimioLogger.getRecentLogTail(maxLines = 40, maxBytes = 16_384)
            val diskLogText = File(logPath).readText()
            for (rawText in listOf(tail, diskLogText)) {
                assertFalse(rawText.contains("SECRET_TMDB_KEY_999"))
                assertFalse(rawText.contains("SECRET_TOKEN_1234"))
                assertFalse(rawText.contains("abcdef1234567890"))
                assertFalse(rawText.contains("0123456789abcdef"))
                assertFalse(rawText.contains("LongSecretPathToken999"))
                assertFalse(rawText.contains("LEAKED"))
                assertTrue(rawText.contains("[redacted]"))
            }

            val crashReport = LimioLogger.getLastCrashReport()
            assertFalse(crashReport.contains("HEADER_SECRET_XYZ"))
            assertFalse(crashReport.contains("deadbeefdeadbeef"))
            assertTrue(crashReport.contains("magnet:?xt=urn:btih:[redacted]"))
        } finally {
            LimioLogger.clearLogs()
        }
    }

    @Test
    fun selectBestCandidateIdSpecialsMatchesCyrillicSpecialsAndOna() {
        assertEquals(
            2,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(
                    Triple(1, "Спешлы/01 серия.mkv", 1_000_000_000L),
                    Triple(2, "Спешлы/02 серия.mkv", 1_000_000_000L)
                ),
                targetSeason = 0,
                targetEpisode = 2
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "ONA/Episode 01.mkv", 1_000_000_000L)),
                targetSeason = 0,
                targetEpisode = 1
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Спэшл/Episode 01.mkv", 1_000_000_000L)),
                targetSeason = 0,
                targetEpisode = 1
            )
        )
    }

    @Test
    fun openDetailsWithoutCachedDetailsPreservesSeasonZeroSpecialsFromHistory() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val storeDir = File(app.filesDir, "limio_store")
        val histFile = File(storeDir, "watch_history.json")
        val studioFile = File(storeDir, "studio_prefs.json")
        try {
            val vm = LimioViewModel(app)
            vm.storage.awaitPendingIo()
            vm.storage.upsertWatchHistory(
                WatchHistoryEntry(
                    mediaKey = "tv:888",
                    id = 888,
                    mediaType = "tv",
                    title = "Specials Preview Show",
                    originalTitle = "Specials Preview Show",
                    posterUrl = "",
                    backdropUrl = "",
                    year = "2025",
                    rating = 8.3,
                    positionMs = 45_000L,
                    durationMs = 1_500_000L,
                    seasonNumber = 0,
                    episodeNumber = 2,
                    episodeTitle = "OVA 2",
                    preferredStudio = "AniLibria",
                    preferredAudioFormat = "",
                    lastKnownSeason = 1,
                    lastKnownEpisode = 2,
                    hasNewEpisode = false,
                    updatedAt = 5_000L
                )
            )
            vm.openDetails("tv", 888)
            assertEquals(0, vm.selectedSeason.value)
            val preview = vm.activeDetails.value
            assertNotNull(preview)
            assertEquals(1, preview?.seasons?.size)
            assertEquals(0, preview?.seasons?.firstOrNull()?.seasonNumber)
            assertEquals("Спецвыпуски", preview?.seasons?.firstOrNull()?.name)
            vm.storage.awaitPendingIo()
        } finally {
            histFile.delete()
            studioFile.delete()
        }
    }

    @Test
    fun selectBestCandidateIdSupportsSeasonZeroWithParentSeasonLabelAndUnitExclusions() {
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Attack on Titan - Season 2 OVA 01 [1080p].mkv", 1_000_000_000L)),
                targetSeason = 0,
                targetEpisode = 1
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Attack on Titan - Season 2 OVA 02 [1080p].mkv", 1_000_000_000L)),
                targetSeason = 0,
                targetEpisode = 2
            )
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Attack on Titan - Season 2 OVA 02 [1080p].mkv", 1_000_000_000L)),
                targetSeason = 0,
                targetEpisode = 1
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show/Season 2/S00E01.mkv", 1_000_000_000L)),
                targetSeason = 0,
                targetEpisode = 1
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Attack on Titan - Season 2 OVA 720p.mkv", 1_000_000_000L)),
                targetSeason = 0,
                targetEpisode = 1
            )
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show (Season 1 + Specials)/Season 2/Episode 01.mkv", 1_000_000_000L)),
                targetSeason = 0,
                targetEpisode = 1
            )
        )

        val multiPack = listOf(
            Triple(1, "Attack on Titan - Season 2 OVA 01 [1080p].mkv", 1_000_000_000L),
            Triple(2, "Attack on Titan - Season 2 OVA 02 [1080p].mkv", 1_000_000_000L)
        )
        assertEquals(1, LimioTorrentStreamer.selectBestCandidateId(multiPack, targetSeason = 0, targetEpisode = 1))
        assertEquals(2, LimioTorrentStreamer.selectBestCandidateId(multiPack, targetSeason = 0, targetEpisode = 2))
        assertEquals(-2, LimioTorrentStreamer.selectBestCandidateId(multiPack, targetSeason = 0, targetEpisode = 3))
    }

    @Test
    fun telemetryAndLoggerSanitizeMalformedUserInfoAndPipeHeaderUrls() {
        val pipeUrl = "https://user:secretPass@cdn.example/s/secretToken123456/stream|User-Agent=VLC?sig=abc"
        val malformedUrl = "https://user:secretPass@my_cdn.example/token/LongSecretToken98765/{q}?api_key=123"

        for (raw in listOf(pipeUrl, malformedUrl)) {
            val sanitized = LimioTelemetry.sanitizeUrlForTelemetry(raw)
            val redacted = LimioLogger.redactSensitiveText("Request failed: $raw")
            for (out in listOf(sanitized, redacted)) {
                assertFalse("Expected user:secretPass removed from: $out", out.contains("user:secretPass"))
                assertFalse("Expected secretPass removed from: $out", out.contains("secretPass"))
                assertFalse("Expected secretToken123456 removed from: $out", out.contains("secretToken123456"))
                assertFalse("Expected LongSecretToken98765 removed from: $out", out.contains("LongSecretToken98765"))
                assertFalse("Expected User-Agent=VLC removed from: $out", out.contains("User-Agent=VLC"))
                assertFalse("Expected sig=abc removed from: $out", out.contains("sig=abc"))
                assertFalse("Expected api_key=123 removed from: $out", out.contains("api_key=123"))
                assertTrue("Expected [redacted] in: $out", out.contains("[redacted]"))
            }
        }
    }

    @Test
    fun selectBestCandidateIdIsolatesMultiFileSpecialsParentFolderFromSeasonZero() {
        val s1AndS2Only = listOf(
            Triple(1, "Show (Season 1 + Specials)/Season 1/Episode 01.mkv", 1_000_000_000L),
            Triple(2, "Show (Season 1 + Specials)/Season 2/Episode 01.mkv", 1_000_000_000L)
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(s1AndS2Only, targetSeason = 0, targetEpisode = 1)
        )

        val withSpecialsFolder = s1AndS2Only + Triple(
            3,
            "Show (Season 1 + Specials)/Specials/Episode 01.mkv",
            800_000_000L
        )
        assertEquals(
            3,
            LimioTorrentStreamer.selectBestCandidateId(withSpecialsFolder, targetSeason = 0, targetEpisode = 1)
        )
    }

    @Test
    fun selectBestCandidateIdExcludesOvaFromRegularSeasonWhileKeepingTitleWords() {
        val season2WithOva = listOf(
            Triple(10, "Show/Season 2/OVA 01.mkv", 1_000_000_000L),
            Triple(11, "Show/Season 2/01.mkv", 900_000_000L)
        )
        assertEquals(
            11,
            LimioTorrentStreamer.selectBestCandidateId(season2WithOva, targetSeason = 2, targetEpisode = 1)
        )
        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(10, "Show/Season 2/OVA 01.mkv", 1_000_000_000L)),
                targetSeason = 2,
                targetEpisode = 1
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Special Ops Lioness - Season 2/Special Ops Lioness - 01.mkv", 1_200_000_000L)),
                targetSeason = 2,
                targetEpisode = 1
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Pluto [ONA]/01.mkv", 1_200_000_000L)),
                targetSeason = 1,
                targetEpisode = 1
            )
        )
    }

    @Test
    fun bwaAndLampacParsersEnforceTopLevelContainerSeason() {
        val agg = SourceAggregator()
        for (wrongTopSeason in listOf(0, 1)) {
            val followJson = """{"type":"episode","season":$wrongTopSeason,"data":[{"episode":1,"method":"call","url":"/lite/e1"}]}"""
            assertNull(
                agg.extractLampacFollowUrl(followJson, "https://bwa.example", targetSeason = 2, targetEpisode = 1)
            )

            val streamsJson = """{"season":$wrongTopSeason,"streams":[{"url":"https://cdn.example/s${wrongTopSeason}_e1.m3u8","quality":"1080p","voice":"LostFilm"}]}"""
            assertTrue(
                agg.parseBwaBalancerResponse(
                    streamsJson,
                    balName = "Filmix",
                    isUhd = false,
                    isSeries = true,
                    targetEpisode = 1,
                    targetSeason = 2
                ).isEmpty()
            )

            val dataJson = """{"type":"episode","season":$wrongTopSeason,"data":[{"episode":1,"url":"https://cdn.example/e1.m3u8","translate":"LostFilm"}]}"""
            assertTrue(
                agg.parseBwaBalancerResponse(
                    dataJson,
                    balName = "RezKa",
                    isUhd = false,
                    isSeries = true,
                    targetEpisode = 1,
                    targetSeason = 2
                ).isEmpty()
            )

            val fallbackContainerJson = """{"season":$wrongTopSeason,"fallback":"https://cdn.example/s${wrongTopSeason}_ep1.m3u8"}"""
            assertTrue(
                agg.parseBwaBalancerResponse(
                    fallbackContainerJson,
                    balName = "Collaps",
                    isUhd = false,
                    isSeries = true,
                    targetEpisode = 1,
                    targetSeason = 2
                ).isEmpty()
            )
        }
    }

    @Test
    fun parseHttpByteRangeHandlesMixedCaseBytesPrefix() {
        assertEquals(
            LimioTorrentStreamer.HttpByteRange.Partial(0L, 1023L),
            LimioTorrentStreamer.parseHttpByteRange("Bytes=0-1023", 10_000L)
        )
        assertEquals(
            LimioTorrentStreamer.HttpByteRange.Partial(100L, 499L),
            LimioTorrentStreamer.parseHttpByteRange("BYTES=100-499", 1_000L)
        )
    }

    @Test
    fun sourceAggregatorAvoidsSingularSpecialWordFalsePositivesForSeasonZero() {
        val agg = SourceAggregator()

        val epJson = """{"type":"episode","season":1,"data":[{"method":"play","episode":4,"title":"Something Special","url":"https://cdn.example/ep4.m3u8"}]}"""
        val s1Res = agg.parseBwaBalancerResponse(
            epJson,
            balName = "RezKa",
            isUhd = false,
            isSeries = true,
            targetEpisode = 4,
            targetSeason = 1
        )
        assertEquals(1, s1Res.size)
        assertEquals("https://cdn.example/ep4.m3u8", s1Res.first().streamUrl)
        assertTrue(
            agg.parseBwaBalancerResponse(
                epJson,
                balName = "RezKa",
                isUhd = false,
                isSeries = true,
                targetEpisode = 4,
                targetSeason = 0
            ).isEmpty()
        )

        val lionessJson = """{"title":"Special Ops: Lioness","streams":[{"url":"https://cdn.example/s01e01.m3u8","quality":"1080p"}]}"""
        val lionessS1 = agg.parseBwaBalancerResponse(
            lionessJson,
            balName = "Filmix",
            isUhd = false,
            isSeries = true,
            targetEpisode = 1,
            targetSeason = 1
        )
        assertEquals(1, lionessS1.size)
        assertEquals("https://cdn.example/s01e01.m3u8", lionessS1.first().streamUrl)
        assertTrue(
            agg.parseBwaBalancerResponse(
                lionessJson,
                balName = "Filmix",
                isUhd = false,
                isSeries = true,
                targetEpisode = 1,
                targetSeason = 0
            ).isEmpty()
        )

        val seasonFollowJson = """{"type":"season","data":[{"title":"Specials","url":"/lite/rezka?s=0"},{"title":"Сезон 1","url":"/lite/rezka?s=1"}]}"""
        assertEquals(
            "https://bwa.example/lite/rezka?s=0&rjson=true",
            agg.extractLampacFollowUrl(seasonFollowJson, "https://bwa.example", targetSeason = 0, targetEpisode = 1)
        )
    }

    @Test
    fun switchEpisodeInPlayerCancelsStalePrefetchAndPreservesEpisodeTwoOverStubUpgrade() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val storeDir = File(app.filesDir, "limio_store")
        val studioFile = File(storeDir, "studio_prefs.json")
        try {
            val vm = LimioViewModel(app)
            val repoField = LimioViewModel::class.java.getDeclaredField("catalogRepo").apply { isAccessible = true }
            val repo = repoField.get(vm) as CatalogRepository
            val endpointCacheField = CatalogRepository::class.java.getDeclaredField("endpointCache").apply { isAccessible = true }
            val episodesCacheField = CatalogRepository::class.java.getDeclaredField("episodesCache").apply { isAccessible = true }
            val activeDetailsField = LimioViewModel::class.java.getDeclaredField("_activeDetails").apply { isAccessible = true }

            val stubDetails = MediaDetails(
                id = 910,
                mediaType = "tv",
                title = "Async Switch Series",
                originalTitle = "Async Switch Series",
                year = "2025",
                releaseDate = "2025-01-01",
                rating = 8.4,
                runtimeText = "45 мин",
                countries = "США",
                genres = listOf("Драма"),
                tagline = "",
                overview = "",
                posterUrl = "",
                backdropUrl = "",
                imdbId = "",
                statusText = "Выходит",
                seasons = listOf(com.k1romusic.limio.model.SeasonSummary(1, "Сезон 1", 2, "2025-01-01", "")),
                franchiseTitle = "",
                franchiseParts = emptyList(),
                cast = emptyList(),
                similar = emptyList()
            )
            val ep1 = com.k1romusic.limio.model.EpisodeItem(1, 1, "Pilot", "", "", "2025-01-01", 45, 8.0, true)
            val ep2 = com.k1romusic.limio.model.EpisodeItem(1, 2, "Second Hour", "", "", "2025-01-08", 45, 8.2, true)
            val tmdbPayload = JSONObject(
                """{"id":910,"name":"Async Switch Series","original_name":"Async Switch Series","first_air_date":"2025-01-01","vote_average":8.4,"external_ids":{"imdb_id":"tt0000910"},"seasons":[{"season_number":1,"episode_count":10,"air_date":"2025-01-01"},{"season_number":2,"episode_count":10,"air_date":"2026-01-01"}]}"""
            )
            @Suppress("UNCHECKED_CAST")
            (endpointCacheField.get(repo) as MutableMap<String, Pair<Long, JSONObject>>)["/tv/910?append_to_response=credits,recommendations,similar,external_ids"] =
                System.currentTimeMillis() to tmdbPayload
            @Suppress("UNCHECKED_CAST")
            (episodesCacheField.get(repo) as MutableMap<String, List<com.k1romusic.limio.model.EpisodeItem>>)["910:1"] = listOf(ep1, ep2)
            @Suppress("UNCHECKED_CAST")
            (activeDetailsField.get(vm) as MutableStateFlow<MediaDetails?>).value = stubDetails

            val torrent = TorrentReleaseOption(
                id = "t910",
                title = "Async.Switch.Series.S01.1080p",
                tracker = "RuTracker",
                magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
                sizeLabel = "8 GB",
                sizeBytes = 8_000_000_000L,
                seeds = 50,
                peers = 5,
                qualityInt = 1080,
                videoType = "sdr",
                videoBadge = "1080p SDR",
                audioFormatBadge = "5.1",
                studios = listOf("LostFilm"),
                seasons = listOf(1)
            )

            vm.playTorrentRelease(stubDetails, torrent, seasonNumber = 1, episodeNumber = 1)
            val epPrefetchField = LimioViewModel::class.java.getDeclaredField("nextEpisodePrefetchJob").apply { isAccessible = true }
            val ep1PrefetchJob = epPrefetchField.get(vm) as? Job

            vm.switchEpisodeInPlayer(ep2, "LostFilm")
            assertTrue(
                "Expected Ep 1 prefetch job to be created and cancelled on episode switch",
                ep1PrefetchJob?.isCancelled == true
            )

            Thread.sleep(150)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            Thread.sleep(50)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()

            val currentPlayer = vm.currentRoute.value as? ScreenRoute.Player
            assertNotNull(currentPlayer)
            assertEquals(1, currentPlayer?.request?.seasonNumber)
            assertEquals(2, currentPlayer?.request?.episodeNumber)
            assertEquals("tt0000910", currentPlayer?.request?.imdbId)
            assertEquals(2, currentPlayer?.request?.seasons?.size)
            vm.storage.awaitPendingIo()
        } finally {
            studioFile.delete()
        }
    }

    @Test
    fun catalogRepositoryLocalizesSeasonZeroSpecialsAndEnglishEpisodePlaceholders() = runBlocking {
        val repo = CatalogRepository()
        val endpointCacheField = CatalogRepository::class.java.getDeclaredField("endpointCache").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val endpointCache = endpointCacheField.get(repo) as MutableMap<String, Pair<Long, JSONObject>>
        val now = System.currentTimeMillis()
        endpointCache["/tv/912?append_to_response=credits,recommendations,similar,external_ids"] = now to JSONObject(
            """
            {
              "id": 912,
              "name": "Specials Show",
              "original_name": "Specials Show",
              "first_air_date": "2024-05-01",
              "vote_average": 8.1,
              "seasons": [
                {"season_number": 0, "name": "Specials", "episode_count": 2, "air_date": "2024-06-01"},
                {"season_number": 1, "name": "Season 1", "episode_count": 8, "air_date": "2024-05-01"}
              ]
            }
            """.trimIndent()
        )
        endpointCache["/tv/912/season/0"] = now to JSONObject(
            """
            {
              "episodes": [
                {"episode_number": 1, "name": "Бонусный выпуск", "air_date": "2024-06-01"},
                {"episode_number": 2, "name": "Episode 2", "air_date": "2024-06-08"}
              ]
            }
            """.trimIndent()
        )

        val details = repo.getMediaDetails("tv", 912)
        assertNotNull(details)
        val seasonZero = details?.seasons?.firstOrNull { it.seasonNumber == 0 }
        assertNotNull(seasonZero)
        assertEquals("Спецвыпуски", seasonZero?.name)
        val seasonOne = details?.seasons?.firstOrNull { it.seasonNumber == 1 }
        assertEquals("Сезон 1", seasonOne?.name)

        val eps = repo.getSeasonEpisodes(912, 0)
        assertEquals(2, eps.size)
        assertEquals("Бонусный выпуск", eps[0].name)
        assertEquals("Серия 2", eps[1].name)
    }

    @Test
    fun specialTitleWordDoesNotTriggerSeasonZeroWhileNumberedSpecialAndSpecialsMatch() {
        val agg = SourceAggregator()
        val seriesDetails = MediaDetails(
            id = 920,
            mediaType = "tv",
            title = "Спецназ: Львица",
            originalTitle = "Special Ops: Lioness",
            year = "2023",
            releaseDate = "2023-07-23",
            rating = 7.8,
            runtimeText = "45 мин",
            countries = "США",
            genres = listOf("Боевик"),
            tagline = "",
            overview = "",
            posterUrl = "",
            backdropUrl = "",
            imdbId = "tt13111078",
            statusText = "Выходит",
            seasons = emptyList(),
            franchiseTitle = "",
            franchiseParts = emptyList(),
            cast = emptyList(),
            similar = emptyList()
        )
        val indexerJson = """
            [
              {
                "tracker": "RuTracker",
                "magnet": "magnet:?xt=urn:btih:1111111111111111111111111111111111111111",
                "title": "Special Ops: Lioness / Season 1 [1080p]",
                "seasons": [1],
                "quality": 1080,
                "sizeName": "12 GB",
                "sid": 40,
                "pir": 5
              },
              {
                "tracker": "RuTracker",
                "magnet": "magnet:?xt=urn:btih:2222222222222222222222222222222222222222",
                "title": "Special Ops: Lioness / Specials [1080p]",
                "seasons": [0],
                "quality": 1080,
                "sizeName": "2 GB",
                "sid": 20,
                "pir": 2
              },
              {
                "tracker": "RuTracker",
                "magnet": "magnet:?xt=urn:btih:3333333333333333333333333333333333333333",
                "title": "Show - Special 01 [1080p]",
                "seasons": [],
                "quality": 1080,
                "sizeName": "1 GB",
                "sid": 15,
                "pir": 1
              }
            ]
        """.trimIndent()
        val parsedSeason0 = agg.parseTorrentIndexerJson(indexerJson, seriesDetails, seasonNumber = 0)
        assertEquals(2, parsedSeason0.size)
        assertTrue(parsedSeason0.none { it.title.contains("Season 1") })
        assertTrue(parsedSeason0.any { it.title.contains("Specials") })
        assertTrue(parsedSeason0.any { it.title.contains("Special 01") })

        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Special.Ops.Lioness.01.mkv", 1_000_000_000L)),
                targetSeason = 0,
                targetEpisode = 1
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Special.Ops.Lioness.01.mkv", 1_000_000_000L)),
                targetSeason = 1,
                targetEpisode = 1
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Show - Special 01.mkv", 1_000_000_000L)),
                targetSeason = 0,
                targetEpisode = 1
            )
        )
    }

    @Test
    fun openTorrentPickerSyncsSelectedSeasonWhenOpeningAcrossSeasons() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val storeDir = File(app.filesDir, "limio_store")
        val studioFile = File(storeDir, "studio_prefs.json")
        try {
            val vm = LimioViewModel(app)
            val repoField = LimioViewModel::class.java.getDeclaredField("catalogRepo").apply { isAccessible = true }
            val repo = repoField.get(vm) as CatalogRepository
            val episodesCacheField = CatalogRepository::class.java.getDeclaredField("episodesCache").apply { isAccessible = true }
            val activeDetailsField = LimioViewModel::class.java.getDeclaredField("_activeDetails").apply { isAccessible = true }
            val detailsWarmField = LimioViewModel::class.java.getDeclaredField("detailsTorrentsWarmJob").apply { isAccessible = true }

            val tvId = 925
            val det = MediaDetails(
                id = tvId,
                mediaType = "tv",
                title = "Season Sync Show",
                originalTitle = "Season Sync Show",
                year = "2025",
                releaseDate = "2025-01-01",
                rating = 8.0,
                runtimeText = "45 мин",
                countries = "США",
                genres = listOf("Драма"),
                tagline = "",
                overview = "",
                posterUrl = "",
                backdropUrl = "",
                imdbId = "tt0000925",
                statusText = "Выходит",
                seasons = listOf(
                    com.k1romusic.limio.model.SeasonSummary(1, "Сезон 1", 3, "2025-01-01", ""),
                    com.k1romusic.limio.model.SeasonSummary(2, "Сезон 2", 3, "2026-01-01", "")
                ),
                franchiseTitle = "",
                franchiseParts = emptyList(),
                cast = emptyList(),
                similar = emptyList()
            )
            val s1Eps = listOf(
                com.k1romusic.limio.model.EpisodeItem(1, 1, "Серия 1", "", "", "2025-01-01", 45, 8.0, true),
                com.k1romusic.limio.model.EpisodeItem(1, 2, "Серия 2", "", "", "2025-01-08", 45, 8.0, true),
                com.k1romusic.limio.model.EpisodeItem(1, 3, "Серия 3", "", "", "2025-01-15", 45, 8.0, true)
            )
            val s2Eps = listOf(
                com.k1romusic.limio.model.EpisodeItem(2, 1, "Серия 1", "", "", "2026-01-01", 45, 8.0, true)
            )
            @Suppress("UNCHECKED_CAST")
            val epsCache = episodesCacheField.get(repo) as MutableMap<String, List<com.k1romusic.limio.model.EpisodeItem>>
            epsCache["$tvId:1"] = s1Eps
            epsCache["$tvId:2"] = s2Eps
            @Suppress("UNCHECKED_CAST")
            (activeDetailsField.get(vm) as MutableStateFlow<MediaDetails?>).value = det

            vm.selectSeason(tvId, 2)
            assertEquals(2, vm.selectedSeason.value)

            vm.openTorrentPicker(seasonNumber = 1, episodeNumber = 3)
            assertEquals(1, vm.selectedSeason.value)
            assertEquals(1 to 3, vm.sourceSheetTarget.value)
            assertEquals(3, vm.seasonEpisodes.value.size)
            assertEquals(1, vm.seasonEpisodes.value.firstOrNull()?.seasonNumber)

            vm.closeSourcePicker()
            (detailsWarmField.get(vm) as? Job)?.cancel()
            vm.storage.awaitPendingIo()
        } finally {
            studioFile.delete()
        }
    }

    @Test
    fun playExternalMagnetClearsSourcePickerAndNavigateBackExitsPlayerInOneStep() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val storeDir = File(app.filesDir, "limio_store")
        val studioFile = File(storeDir, "studio_prefs.json")
        try {
            val vm = LimioViewModel(app)
            val repoField = LimioViewModel::class.java.getDeclaredField("catalogRepo").apply { isAccessible = true }
            val repo = repoField.get(vm) as CatalogRepository
            val detailsCacheField = CatalogRepository::class.java.getDeclaredField("detailsCache").apply { isAccessible = true }
            val episodesCacheField = CatalogRepository::class.java.getDeclaredField("episodesCache").apply { isAccessible = true }
            val detailsWarmField = LimioViewModel::class.java.getDeclaredField("detailsTorrentsWarmJob").apply { isAccessible = true }

            val det = MediaDetails(
                id = 930,
                mediaType = "tv",
                title = "Back Navigation Test",
                originalTitle = "Back Navigation Test",
                year = "2025",
                releaseDate = "2025-01-01",
                rating = 8.1,
                runtimeText = "45 мин",
                countries = "США",
                genres = listOf("Драма"),
                tagline = "",
                overview = "",
                posterUrl = "",
                backdropUrl = "",
                imdbId = "tt0000930",
                statusText = "Выходит",
                seasons = listOf(com.k1romusic.limio.model.SeasonSummary(1, "Сезон 1", 2, "2025-01-01", "")),
                franchiseTitle = "",
                franchiseParts = emptyList(),
                cast = emptyList(),
                similar = emptyList()
            )
            @Suppress("UNCHECKED_CAST")
            (detailsCacheField.get(repo) as MutableMap<String, MediaDetails>)["tv:930"] = det
            @Suppress("UNCHECKED_CAST")
            (episodesCacheField.get(repo) as MutableMap<String, List<com.k1romusic.limio.model.EpisodeItem>>)["930:1"] = listOf(
                com.k1romusic.limio.model.EpisodeItem(1, 1, "Серия 1", "", "", "2025-01-01", 45, 8.0, true)
            )

            vm.openDetails("tv", 930)
            assertEquals(ScreenRoute.Details("tv", 930), vm.currentRoute.value)

            vm.openTorrentPicker(1, 1)
            assertNotNull(vm.sourceSheetTarget.value)

            vm.playExternalMagnet("magnet:?xt=urn:btih:1234567890abcdef1234567890abcdef12345678")
            assertNull(vm.sourceSheetTarget.value)
            assertTrue(vm.currentRoute.value is ScreenRoute.Player)

            assertTrue(vm.navigateBack())
            assertEquals(ScreenRoute.Details("tv", 930), vm.currentRoute.value)

            (detailsWarmField.get(vm) as? Job)?.cancel()
            vm.storage.awaitPendingIo()
        } finally {
            studioFile.delete()
        }
    }

    @Test
    fun regularSeasonExcludesUntaggedSpecialsAndOvaWhileKeepingExplicitSeasonPlusOva() {
        val agg = SourceAggregator()
        val seriesDetails = MediaDetails(
            id = 935,
            mediaType = "tv",
            title = "Regular Season Show",
            originalTitle = "Regular Season Show",
            year = "2024",
            releaseDate = "2024-01-01",
            rating = 8.2,
            runtimeText = "24 мин",
            countries = "Япония",
            genres = listOf("Аниме"),
            tagline = "",
            overview = "",
            posterUrl = "",
            backdropUrl = "",
            imdbId = "tt0000935",
            statusText = "Выходит",
            seasons = emptyList(),
            franchiseTitle = "",
            franchiseParts = emptyList(),
            cast = emptyList(),
            similar = emptyList()
        )
        val indexerJson = """
            [
              {
                "tracker": "RuTracker",
                "magnet": "magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                "title": "Show [OVA / Specials] [1080p]",
                "seasons": [],
                "quality": 1080,
                "sizeName": "2 GB",
                "sid": 30,
                "pir": 3
              },
              {
                "tracker": "RuTracker",
                "magnet": "magnet:?xt=urn:btih:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                "title": "Show / Season 1 OVA [1080p]",
                "seasons": [],
                "quality": 1080,
                "sizeName": "1.5 GB",
                "sid": 25,
                "pir": 2
              },
              {
                "tracker": "RuTracker",
                "magnet": "magnet:?xt=urn:btih:cccccccccccccccccccccccccccccccccccccccc",
                "title": "Show / Сезон 1 + OVA [1080p]",
                "seasons": [],
                "quality": 1080,
                "sizeName": "14 GB",
                "sid": 80,
                "pir": 9
              }
            ]
        """.trimIndent()

        val parsedSeason1 = agg.parseTorrentIndexerJson(indexerJson, seriesDetails, seasonNumber = 1)
        assertEquals(1, parsedSeason1.size)
        assertEquals("Show / Сезон 1 + OVA [1080p]", parsedSeason1.first().title)

        assertEquals(
            -2,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(
                    Triple(1, "Show/Specials/01.mkv", 1_000_000_000L),
                    Triple(2, "Show/Specials/02.mkv", 1_000_000_000L)
                ),
                targetSeason = 1,
                targetEpisode = 1
            )
        )
        assertEquals(
            1,
            LimioTorrentStreamer.selectBestCandidateId(
                listOf(Triple(1, "Special Ops Lioness - Season 2/Special Ops Lioness - 01.mkv", 1_200_000_000L)),
                targetSeason = 2,
                targetEpisode = 1
            )
        )
    }

    @Test
    fun `video freeze watchdog triggers only when audio advances without video frames and respects cooldown`() {
        // Normal playback: video frame rendered 400ms ago -> must NOT trigger
        assertFalse(
            shouldTriggerVideoFreezeRecovery(
                isActivelyPlayingVideo = true,
                currentPosMs = 25_000L,
                playingAnchorPosMs = 20_000L,
                lastVideoFrameRealtimeMs = 10_000L,
                nowRealtimeMs = 10_400L,
                lastRecoveryRealtimeMs = 0L
            )
        )
        // Paused or buffering -> must NOT trigger even if last frame was long ago
        assertFalse(
            shouldTriggerVideoFreezeRecovery(
                isActivelyPlayingVideo = false,
                currentPosMs = 25_000L,
                playingAnchorPosMs = 20_000L,
                lastVideoFrameRealtimeMs = 10_000L,
                nowRealtimeMs = 15_000L,
                lastRecoveryRealtimeMs = 0L
            )
        )
        // Audio has not advanced enough (< 1.5s) -> must NOT trigger
        assertFalse(
            shouldTriggerVideoFreezeRecovery(
                isActivelyPlayingVideo = true,
                currentPosMs = 21_000L,
                playingAnchorPosMs = 20_000L,
                lastVideoFrameRealtimeMs = 10_000L,
                nowRealtimeMs = 13_000L,
                lastRecoveryRealtimeMs = 0L
            )
        )
        // Audio advanced 3s while NO video frame rendered for 2.8s -> MUST trigger recovery
        assertTrue(
            shouldTriggerVideoFreezeRecovery(
                isActivelyPlayingVideo = true,
                currentPosMs = 23_000L,
                playingAnchorPosMs = 20_000L,
                lastVideoFrameRealtimeMs = 10_000L,
                nowRealtimeMs = 12_800L,
                lastRecoveryRealtimeMs = 0L
            )
        )
        // Same freeze inside 8s cooldown window -> must NOT loop
        assertFalse(
            shouldTriggerVideoFreezeRecovery(
                isActivelyPlayingVideo = true,
                currentPosMs = 26_000L,
                playingAnchorPosMs = 23_000L,
                lastVideoFrameRealtimeMs = 12_800L,
                nowRealtimeMs = 16_000L,
                lastRecoveryRealtimeMs = 12_800L
            )
        )
        // After cooldown expires -> may trigger again
        assertTrue(
            shouldTriggerVideoFreezeRecovery(
                isActivelyPlayingVideo = true,
                currentPosMs = 31_000L,
                playingAnchorPosMs = 28_000L,
                lastVideoFrameRealtimeMs = 17_000L,
                nowRealtimeMs = 21_000L,
                lastRecoveryRealtimeMs = 12_800L
            )
        )
    }

    @Test
    fun `mid playback rebuffer pill shows live torrent stats or online stream status`() {
        val (torTitle, torStats) = buildMidPlaybackBufferLabels(
            isTorrent = true,
            torrentStatus = TorrentStreamStatus(
                stageText = "Буферизация 4K потока…",
                seeds = 18,
                speedKbps = 5_120
            )
        )
        assertEquals("Буферизация 4K потока…", torTitle)
        assertEquals("▲ 18 сидов · 5.0 МБ/с", torStats)

        val (playingFallbackTitle, playingFallbackStats) = buildMidPlaybackBufferLabels(
            isTorrent = true,
            torrentStatus = TorrentStreamStatus(
                stageText = "Воспроизведение",
                seeds = 12,
                speedKbps = 2_560
            )
        )
        assertEquals("Подгрузка торрента…", playingFallbackTitle)
        assertEquals("▲ 12 сидов · 2.5 МБ/с", playingFallbackStats)

        val (onlineTitle, onlineStats) = buildMidPlaybackBufferLabels(
            isTorrent = false,
            torrentStatus = null
        )
        assertEquals("Подгрузка потока…", onlineTitle)
        assertEquals("", onlineStats)
    }
}
