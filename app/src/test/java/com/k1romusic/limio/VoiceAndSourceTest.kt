package com.k1romusic.limio

import com.k1romusic.limio.data.SourceAggregator
import com.k1romusic.limio.data.VoiceNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceAndSourceTest {

    @Test
    fun normalizesVoiceoverStudiosAndFriendlyBadges() {
        val studios = VoiceNormalizer.extractStudiosFromRelease(
            rawVoices = listOf("RHS", "delete"),
            releaseTitle = "Разделение / Severance [S02] (2025) WEB-DL 2160p Dolby Vision E-AC-3 5.1 | RedHeadSound, Кубик в Кубе, LostFilm"
        )
        assertTrue(studios.contains("Red Head Sound"))
        assertTrue(studios.contains("Кубик в Кубе"))
        assertTrue(studios.contains("LostFilm"))
        assertFalse(studios.any { it.equals("delete", ignoreCase = true) })

        val audioBadge = VoiceNormalizer.extractAudioFormatBadge(
            "Severance 2160p Dolby Atmos E-AC-3 5.1 768 kbps"
        )
        assertEquals("Объёмный звук Dolby Atmos", audioBadge)

        val videoBadge = VoiceNormalizer.extractVideoBadge(
            qualityInt = 2160,
            videoType = "dolbyvision",
            releaseTitle = "Severance 2025 2160p WEB-DL Dolby Vision HDR"
        )
        assertEquals("Ультра 4K HDR", videoBadge)

        assertEquals("Запись из зала · Возможна реклама", VoiceNormalizer.detectContentWarning("Movie 2026 CAMRip 1XBET Звук с TS"))
        assertEquals("Возможна реклама", VoiceNormalizer.detectContentWarning("Dragon Money Studio"))
        assertEquals("", VoiceNormalizer.detectContentWarning("Movie 2026 WEB-DL 2160p Дубляж Без рекламы"))
    }

    @Test
    fun parsesSignedFullHdStreamsAndSkipSections() {
        val sampleHtml = """
            <script>
            var lol = ', ab8470b3="decoy000"';
            var lok = 1, ab8470b3= "1fbb40b8";
            makePlayer({
                poster: 'x',
                playlist: {
                    seasons: [{"season":2,"blocked":false,"episodes":[{"episode":"1","id":826472,"dash":"https://cdn.example.com/1.mpd?t=1","hls":"https://cdn.example.com/master.m3u8?t=1","audio":{"names":["HDRezka Studio","Red Head Sound","delete","Кубик в Кубе"],"order":[0,1,2,3]},"sections":[{"type":"screen","start":12,"end":88},{"type":"ads","start":600,"end":625}]}]}]
                }
            });
            function add(o,k){o[k]+='&'+ab8470b3;}
            </script>
        """.trimIndent()

        val agg = SourceAggregator()
        val streams = agg.parseMakePlayerHtml(
            html = sampleHtml,
            origin = "https://api.kinogram.best",
            isSeries = true,
            targetSeason = 2,
            targetEpisode = 1
        )
        // "delete" track is filtered out while keeping exact underlying audio track indices!
        assertEquals(3, streams.size)
        assertEquals("HDRezka Studio", streams[0].studioName)
        assertEquals(0, streams[0].preferredAudioIndex)
        assertEquals("Red Head Sound", streams[1].studioName)
        assertEquals(1, streams[1].preferredAudioIndex)
        assertEquals("Кубик в Кубе", streams[2].studioName)
        assertEquals(3, streams[2].preferredAudioIndex)

        // Primary stream is signed Full HD DASH (.mpd), fallback is signed HLS (.m3u8)
        assertEquals("https://cdn.example.com/1.mpd?t=1&1fbb40b8", streams[0].streamUrl)
        assertEquals("https://cdn.example.com/master.m3u8?t=1&1fbb40b8", streams[0].fallbackUrl)

        // Embedded intro & ad segments are extracted + polite warning label attached
        assertEquals(2, streams[0].embeddedSkips.size)
        assertEquals("intro", streams[0].embeddedSkips[0].kind)
        assertEquals(12_000L, streams[0].embeddedSkips[0].startMs)
        assertEquals(88_000L, streams[0].embeddedSkips[0].endMs)
        assertEquals("ads", streams[0].embeddedSkips[1].kind)
        assertTrue(streams[0].hasAdsWarning)
        assertTrue(streams[0].warningLabel.contains("Возможна реклама"))
    }

    @Test
    fun parsesMovieSubtitlesAndVoicesWithSignature() {
        val movieHtml = """
            <script>
            var lok = 1, sig99 = "tok777";
            makePlayer({
                dash: "https://cdn.example.com/movie.mpd?x=1",
                hls: "https://cdn.example.com/movie.m3u8?x=1",
                audio: {"names": ["Дубляж", "Red Head Sound"]},
                cc: [{"url": "https://cdn.example.com/ru_forced.vtt?x=1", "name": "Русские форс. - Studio"}, {"url": "https://cdn.example.com/ru_full.vtt?x=1", "name": "Русские - Full"}],
                sections: [{"type": "titer", "start": 5400, "end": 5700}]
            });
            function sign(o,k){o[k]+='&'+sig99;}
            </script>
        """.trimIndent()

        val agg = SourceAggregator()
        val streams = agg.parseMakePlayerHtml(
            html = movieHtml,
            origin = "https://api.kinogram.best",
            isSeries = false,
            targetSeason = 1,
            targetEpisode = 1
        )
        assertEquals(2, streams.size)
        assertEquals("Дубляж", streams[0].studioName)
        assertEquals("Red Head Sound", streams[1].studioName)
        assertEquals(2, streams[0].subtitles.size)
        assertEquals("Русские надписи", streams[0].subtitles[0].label)
        assertEquals("https://cdn.example.com/ru_forced.vtt?x=1&tok777", streams[0].subtitles[0].url)
        assertEquals("Русские субтитры", streams[0].subtitles[1].label)
        assertEquals(1, streams[0].embeddedSkips.size)
        assertEquals("outro", streams[0].embeddedSkips[0].kind)
    }

    @Test
    fun parsesExactRussianTorrentsWithHdrAndEpisodeSelection() {
        val sampleIndexerJson = """
            [
              {"tracker":"mazepa","title":"Поділ / Severance (Сезон 2) (2025) WEB-DL 2160p HDR Ukr/Eng","magnet":"magnet:?xt=urn:btih:1111111111111111111111111111111111111111","size":40000000000,"sizeName":"38 GB","sid":25,"pir":2,"quality":2160,"videotype":"hdr","seasons":[2],"voices":[]},
              {"tracker":"rutracker","title":"Разделение / Severance / Сезон: 2 / Серии: 1-10 из 10 [2025, WEB-DL 2160p Dolby Vision HDR] Dolby Atmos","magnet":"magnet:?xt=urn:btih:2222222222222222222222222222222222222222","size":84000000000,"sizeName":"78.2 GB","sid":142,"pir":18,"quality":2160,"videotype":"hdr","seasons":[2],"voices":["Дубляж","Red Head Sound","HDRezka"]},
              {"tracker":"rutor","title":"Разделение / Severance [S02] (2025) WEB-DL 1080p | LostFilm, Кубик в Кубе","magnet":"magnet:?xt=urn:btih:3333333333333333333333333333333333333333","size":22000000000,"sizeName":"20.5 GB","sid":64,"pir":5,"quality":1080,"videotype":"sdr","seasons":[2],"voices":["LostFilm","Кубик в Кубе"]},
              {"tracker":"kinozal","title":"Разделение / Severance [S02] (2025) HDRip-AVC | Дубляж","magnet":"magnet:?xt=urn:btih:4444444444444444444444444444444444444444","size":4500000000,"sizeName":"4.2 GB","sid":38,"pir":4,"quality":0,"videotype":"sdr","seasons":[2],"voices":["Дубляж"]}
            ]
        """.trimIndent()

        val details = com.k1romusic.limio.model.MediaDetails(
            id = 95396,
            mediaType = "tv",
            title = "Разделение",
            originalTitle = "Severance",
            year = "2022",
            releaseDate = "2022-02-17",
            rating = 8.4,
            runtimeText = "50 мин",
            countries = "США",
            genres = listOf("Фантастика", "Триллер"),
            tagline = "",
            overview = "",
            posterUrl = "",
            backdropUrl = "",
            imdbId = "tt11280740",
            statusText = "",
            seasons = emptyList(),
            franchiseTitle = "",
            franchiseParts = emptyList(),
            cast = emptyList(),
            similar = emptyList()
        )

        val agg = SourceAggregator()
        val parsed = agg.parseTorrentIndexerJson(sampleIndexerJson, details, seasonNumber = 2)
        // Ukrainian-only mazepa tracker excluded; Russian 4K DV/HDR, 1080p SDR, and HDRip SDR releases all retained!
        assertEquals(3, parsed.size)
        assertEquals("RuTracker", parsed[0].tracker)
        assertEquals("dolbyvision", parsed[0].videoType)
        assertTrue(parsed[0].studios.contains("Red Head Sound"))
        assertEquals("Rutor", parsed[1].tracker)
        assertEquals("sdr", parsed[1].videoType)
        // HDRip MUST never be misclassified as HDR ("hdr") — it is a standard SDR rip!
        assertEquals("Kinozal", parsed[2].tracker)
        assertEquals("sdr", parsed[2].videoType)
        assertEquals(720, parsed[2].qualityInt)

        // Verify episode selector inside multi-episode torrent pack
        val packFiles = listOf(
            Triple(1, "Severance.S02/Severance.S02E01.2160p.mkv", 8_000_000_000L),
            Triple(2, "Severance.S02/Severance.S02E02.2160p.mkv", 8_100_000_000L),
            Triple(3, "Severance.S02/Severance.S02E03.2160p.mkv", 8_200_000_000L)
        )
        assertEquals(3, com.k1romusic.limio.player.LimioTorrentStreamer.selectBestCandidateId(packFiles, 2, 3))
    }

    @Test
    fun adaptsCapabilitiesAcrossDolbyVisionSamsungHdr10AndMobileDevices() {
        val dvSmartTv = com.k1romusic.limio.util.TvCapabilities(
            deviceModel = "Flagship OLED 4K",
            socPlatform = "mt9653",
            isTvDevice = true,
            displayWidth = 3840,
            displayHeight = 2160,
            maxRefreshRateHz = 120f,
            supportedRefreshRatesHz = listOf(24, 60, 120),
            supports120Hz = true,
            supportsSeamless24pOrAfr = true,
            supportsDolbyVision = true,
            supportsHdr10Plus = true,
            supportsHdr10 = true,
            supportsHlg = true,
            supportsWideColorGamut = true,
            maxLuminanceNits = 1000,
            memcSupport = com.k1romusic.limio.util.MemcSupportKind.BUILTIN_TV_CHIP,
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
        assertTrue(dvSmartTv.is4kDisplay)
        assertTrue(dvSmartTv.supports120Hz)
        assertTrue(dvSmartTv.showMemcControls)
        assertFalse(dvSmartTv.shouldFallbackDolbyVisionToHevc)
        assertTrue(dvSmartTv.hdrSummary.contains("Dolby Vision"))
        assertTrue(dvSmartTv.memcSummary.contains("MEMC"))

        // Samsung QLED (HDR10+ supported, Dolby Vision NOT supported -> must auto-fallback DV to HEVC HDR10!)
        val samsungHdr10PlusTv = dvSmartTv.copy(
            deviceModel = "Samsung QN90",
            supportsDolbyVision = false,
            memcSupport = com.k1romusic.limio.util.MemcSupportKind.HDMI_BOX_TO_TV,
            tvSystemMemcLevel = -1
        )
        assertTrue(samsungHdr10PlusTv.anyHdrSupported)
        assertTrue(samsungHdr10PlusTv.shouldFallbackDolbyVisionToHevc)
        assertTrue(samsungHdr10PlusTv.showMemcControls)
        assertFalse(samsungHdr10PlusTv.hasHardwareMemcChip)
        assertTrue(samsungHdr10PlusTv.memcSummary.contains("Не поддерживается"))

        // Mobile / Tablet -> hides TV MEMC clutter
        val tablet = dvSmartTv.copy(
            deviceModel = "Pixel Tablet",
            isTvDevice = false,
            displayWidth = 2560,
            displayHeight = 1600,
            supportsDolbyVision = false,
            supportsHdr10Plus = false,
            supportsHdr10 = false,
            supportsHlg = false,
            memcSupport = com.k1romusic.limio.util.MemcSupportKind.NONE_MOBILE
        )
        assertFalse(tablet.showMemcControls)
        assertFalse(tablet.anyHdrSupported)
        assertTrue(tablet.shouldFallbackDolbyVisionToHevc)
    }

    @Test
    fun parsesLampacSeriesJsonAndRanksOnlineQualitiesCorrectly() {
        val agg = SourceAggregator()

        // 1. Lampac `type: "episode"` response with multiple episodes & quality map: must pick EXACT targetEpisode only!
        val lampacEpisodesJson = """
            {
              "type": "episode",
              "voice": [
                {"name": "Red Head Sound", "active": true},
                {"name": "LostFilm", "active": false}
              ],
              "data": [
                {"method": "play", "s": 1, "e": 1, "title": "1 серия", "quality": {"720p": "https://cdn.example/s01e01_720.m3u8", "1080p": "https://cdn.example/s01e01_1080.m3u8"}},
                {"method": "play", "s": 1, "e": 4, "title": "4 серия", "quality": {"720p": "https://cdn.example/s01e04_720.m3u8", "1080p": "https://cdn.example/s01e04_1080.m3u8"}}
              ]
            }
        """.trimIndent()
        val ep4 = agg.parseBwaBalancerResponse(lampacEpisodesJson, "Rezka", isUhd = false, isSeries = true, targetEpisode = 4, targetSeason = 1)
        assertEquals(1, ep4.size)
        assertEquals("Full HD 1080p", ep4.first().qualityLabel)
        assertTrue(ep4.first().streamUrl.contains("s01e04_1080"))
        assertTrue(ep4.first().studioName.contains("Red Head Sound"))

        // Missing episode 9 must NEVER fall back to episode 1 via regex!
        val ep9 = agg.parseBwaBalancerResponse(lampacEpisodesJson, "Rezka", isUhd = false, isSeries = true, targetEpisode = 9, targetSeason = 1)
        assertTrue(ep9.isEmpty())

        // Cloned Lampac placeholder where Ep 5 points to Ep 1's stream URL must be rejected!
        val clonedLampacJson = """
            {
              "type": "episode",
              "data": [
                {"method": "play", "s": 1, "e": 1, "url": "https://cdn.example/s/aaaaaaaaaaaaaaaaaaaa/video_16x9.m3u8?token=111"},
                {"method": "play", "s": 1, "e": 5, "url": "https://cdn.example/s/bbbbbbbbbbbbbbbbbbbb/video_16x9.m3u8?token=222"}
              ]
            }
        """.trimIndent()
        assertTrue(agg.parseBwaBalancerResponse(clonedLampacJson, "Rezka", isUhd = false, isSeries = true, targetEpisode = 5, targetSeason = 1).isEmpty())
        assertFalse(SourceAggregator.urlContradictsTargetEpisode("https://cdn.example/video_16x9_1080p.m3u8", targetEpisode = 2, targetSeason = 1))
        assertTrue(SourceAggregator.urlContradictsTargetEpisode("https://cdn.example/show_s01e02.mp4", targetEpisode = 2, targetSeason = 2))

        // 2. Lampac 2-step `type: "season"` and `method: "call"` follow-up extraction
        val lampacSeasonJson = """
            {
              "type": "season",
              "data": [
                {"method": "link", "s": 1, "name": "1 сезон", "url": "/lite/rezka?s=1&id=123"},
                {"method": "link", "s": 2, "name": "2 сезон", "url": "/lite/rezka?s=2&id=123"}
              ]
            }
        """.trimIndent()
        val followS2 = agg.extractLampacFollowUrl(lampacSeasonJson, "https://api.bwa.ad", targetSeason = 2, targetEpisode = 3)
        assertEquals("https://api.bwa.ad/lite/rezka?s=2&id=123&rjson=true", followS2)
        assertTrue(agg.parseBwaBalancerResponse(lampacSeasonJson, "Rezka", isUhd = false, isSeries = true, targetEpisode = 3, targetSeason = 2).isEmpty())

        // 3. Online stream sorting: clean 4K > 1080p > 720p, and remembered studio always wins
        val unsorted = listOf(
            com.k1romusic.limio.model.OnlineStreamOption("a", "B1", "Дубляж", "HD 720p", "Стерео", "https://ex/720.m3u8"),
            com.k1romusic.limio.model.OnlineStreamOption("b", "B2", "LostFilm", "Ультра 4K", "5.1", "https://ex/4k.m3u8"),
            com.k1romusic.limio.model.OnlineStreamOption("c", "B3", "Дубляж", "Full HD 1080p", "5.1", "https://ex/1080.mpd", dashUrl = "https://ex/1080.mpd")
        )
        val autoSorted = agg.sortOnlineStreams(unsorted, preferredStudio = "")
        assertEquals("Ультра 4K", autoSorted[0].qualityLabel)
        assertEquals("Full HD 1080p", autoSorted[1].qualityLabel)
        assertEquals("HD 720p", autoSorted[2].qualityLabel)

        val prefSorted = agg.sortOnlineStreams(unsorted, preferredStudio = "Дубляж")
        assertEquals("Full HD 1080p", prefSorted[0].qualityLabel)
        assertEquals("Дубляж", prefSorted[0].studioName)
    }
}
