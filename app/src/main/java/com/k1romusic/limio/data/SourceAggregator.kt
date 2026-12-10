package com.k1romusic.limio.data

import com.k1romusic.limio.model.MediaDetails
import com.k1romusic.limio.model.OnlineStreamOption
import com.k1romusic.limio.model.SkipSegment
import com.k1romusic.limio.model.SubtitleTrackOption
import com.k1romusic.limio.model.TorrentReleaseOption
import com.k1romusic.limio.network.LimioNetwork
import com.k1romusic.limio.update.LimioRemoteConfig
import com.k1romusic.limio.util.LimioLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

data class AggregatedSources(
    val onlineStreams: List<OnlineStreamOption>,
    val torrents: List<TorrentReleaseOption>
)

/**
 * Resolves clean, ad-free, maximum-quality voiceover streams (1080p Full HD DASH/HLS + 4K Ultra HD)
 * in parallel, signs CDN URLs automatically, and extracts embedded intro/credits skip markers.
 */
class SourceAggregator {

    companion object {
        private val EMBED_MIRRORS = listOf(
            "https://api.kinogram.best",
            "https://api.nextembed.ws"
        )
        private val TORRENT_INDEXERS = listOf(
            "http://crab.rip/api/v1.0/torrents",
            "https://jr.maxvol.pro/api/v1.0/torrents",
            "http://jacred.freebie.tom.ru/api/v1.0/torrents"
        )
        private val EXCLUDED_UKR_TRACKERS = setOf("mazepa", "toloka", "hurtom")
        private const val ONLINE_CACHE_TTL_MS = 5 * 60 * 1000L
        private const val TORRENT_CACHE_TTL_MS = 5 * 60 * 1000L

        private val EPHEMERAL_QUERY_KEYS = setOf(
            "token", "sig", "signature", "hash", "md5", "expires", "exp",
            "ts", "t", "key", "secret", "ip", "uid", " rnd", "_"
        )
        private val SESSION_TOKEN_SEGMENT_REGEX = Regex("""/(s|sec|dl)/[A-Za-z0-9._-]{18,}/""")
        private val EXPLICIT_URL_EPISODE_REGEX = Regex(
            """(?:^|[/._-])s0?\d{1,2}[._-]*e0*(\d{1,3})(?=[/._-]|$)|(?:^|[/._-])\d{1,2}x0*(\d{1,3})(?=[/._-]|$)""",
            RegexOption.IGNORE_CASE
        )

        /**
         * Produces a canonical media-file identity key that strips ephemeral CDN signatures and per-request
         * `/s/<session_token>/` segments while preserving semantic episode parameters (`episode=`, `id=`, `file=`).
         * Used to detect pirate balancer placeholder clones where Episode 9 points to Episode 1 or 8's exact video file!
         */
        internal fun streamIdentityKey(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            if (trimmed.isBlank()) return ""
            val withoutFrag = trimmed.substringBefore('#')
            val basePart = withoutFrag.substringBefore('?')
                .replace(SESSION_TOKEN_SEGMENT_REGEX, "/$1/_/")
                .trimEnd('/')
                .lowercase(Locale.ROOT)
            val queryPart = withoutFrag.substringAfter('?', "")
            if (queryPart.isBlank()) return basePart
            val keptParams = queryPart.split('&')
                .mapNotNull { kv ->
                    if (kv.isBlank()) return@mapNotNull null
                    val k = kv.substringBefore('=').trim().lowercase(Locale.ROOT)
                    if (k.isBlank() || k in EPHEMERAL_QUERY_KEYS) null else kv.lowercase(Locale.ROOT)
                }
                .sorted()
            return if (keptParams.isEmpty()) basePart else "$basePart?${keptParams.joinToString("&")}"
        }

        /**
         * Returns true if the stream URL path explicitly encodes a different episode number (e.g. `s02e01.mp4`)
         * than [targetEpisode] (e.g. `9`), catching sub-balancers that ignore `&episode=9` and return Episode 1!
         */
        internal fun urlContradictsTargetEpisode(rawUrl: String, targetEpisode: Int): Boolean {
            if (targetEpisode <= 0 || rawUrl.isBlank()) return false
            val cleanPath = rawUrl.substringBefore('?').substringBefore('#')
            val match = EXPLICIT_URL_EPISODE_REGEX.find(cleanPath) ?: return false
            val urlEp = match.groupValues[1].toIntOrNull() ?: match.groupValues[2].toIntOrNull() ?: return false
            return urlEp > 0 && urlEp != targetEpisode
        }
    }

    private val onlineEpisodeCache = LinkedHashMap<String, Pair<Long, List<OnlineStreamOption>>>(24, 0.75f, true)
    private val torrentSeasonCache = LinkedHashMap<String, Pair<Long, List<TorrentReleaseOption>>>(16, 0.75f, true)

    fun getCachedTorrents(
        details: MediaDetails,
        seasonNumber: Int,
        preferredStudio: String
    ): List<TorrentReleaseOption>? {
        val key = "${details.mediaKey}|S$seasonNumber"
        val now = System.currentTimeMillis()
        val raw = synchronized(torrentSeasonCache) {
            val hit = torrentSeasonCache[key]
            if (hit != null && (now - hit.first) < TORRENT_CACHE_TTL_MS) hit.second else null
        } ?: return null
        return sortTorrentReleases(raw, preferredStudio)
    }

    fun getCachedOnlineStreams(
        details: MediaDetails,
        seasonNumber: Int,
        episodeNumber: Int,
        preferredStudio: String
    ): List<OnlineStreamOption>? {
        val key = "${details.mediaKey}|S${seasonNumber}E${episodeNumber}"
        val now = System.currentTimeMillis()
        val raw = synchronized(onlineEpisodeCache) {
            val hit = onlineEpisodeCache[key]
            if (hit != null && (now - hit.first) < ONLINE_CACHE_TTL_MS) hit.second else null
        } ?: return null
        return sortOnlineStreams(raw, preferredStudio)
    }

    suspend fun loadSources(
        details: MediaDetails,
        seasonNumber: Int,
        episodeNumber: Int,
        preferredStudio: String
    ): AggregatedSources = withContext(Dispatchers.IO) {
        coroutineScope {
            val onlineJob = async {
                resolveAllOnlineStreams(details, seasonNumber, episodeNumber, preferredStudio)
            }
            val torrentJob = async {
                resolveAllTorrents(details, seasonNumber, preferredStudio)
            }
            AggregatedSources(
                onlineStreams = onlineJob.await(),
                torrents = torrentJob.await()
            )
        }
    }

    suspend fun loadOnlineOnly(
        details: MediaDetails,
        seasonNumber: Int,
        episodeNumber: Int,
        preferredStudio: String
    ): List<OnlineStreamOption> = withContext(Dispatchers.IO) {
        resolveAllOnlineStreams(details, seasonNumber, episodeNumber, preferredStudio)
    }

    suspend fun loadTorrentsOnly(
        details: MediaDetails,
        seasonNumber: Int,
        preferredStudio: String
    ): List<TorrentReleaseOption> = withContext(Dispatchers.IO) {
        resolveAllTorrents(details, seasonNumber, preferredStudio)
    }

    private suspend fun resolveAllOnlineStreams(
        details: MediaDetails,
        seasonNumber: Int,
        episodeNumber: Int,
        preferredStudio: String
    ): List<OnlineStreamOption> = coroutineScope {
        getCachedOnlineStreams(details, seasonNumber, episodeNumber, preferredStudio)
            ?.takeIf { it.isNotEmpty() }
            ?.let { return@coroutineScope it }

        val jobs = buildList {
            if (details.imdbId.isNotBlank()) {
                add(async { withTimeoutOrNull(4_500L) { fetchMultiAudioEmbedStreams(details, seasonNumber, episodeNumber) }.orEmpty() })
            }
            add(async { withTimeoutOrNull(3_800L) { fetchBwaLiteStreams(details, seasonNumber, episodeNumber) }.orEmpty() })
            if (details.genres.any { it.contains("Мульт", ignoreCase = true) || it.contains("Аниме", ignoreCase = true) }) {
                add(async { withTimeoutOrNull(3_800L) { fetchAniLibertyStreams(details, episodeNumber) }.orEmpty() })
            }
        }

        val combined = jobs.awaitAll().flatten()

        // Deduplicate identical studio names from same provider while prioritizing clean Russian dubs
        val seenStudioProvider = HashSet<String>()
        val deduped = combined.filter { opt ->
            val key = "${opt.providerName}_${opt.studioName}"
            seenStudioProvider.add(key)
        }

        if (deduped.isNotEmpty()) {
            val cacheKey = "${details.mediaKey}|S${seasonNumber}E${episodeNumber}"
            synchronized(onlineEpisodeCache) {
                if (onlineEpisodeCache.size >= 30) {
                    onlineEpisodeCache.keys.firstOrNull()?.let { onlineEpisodeCache.remove(it) }
                }
                onlineEpisodeCache[cacheKey] = System.currentTimeMillis() to deduped
            }
        }

        sortOnlineStreams(deduped, preferredStudio)
    }

    private fun sortOnlineStreams(
        streams: List<OnlineStreamOption>,
        preferredStudio: String
    ): List<OnlineStreamOption> = streams.sortedWith(
        compareBy<OnlineStreamOption> {
            // Clean ad-free versions ALWAYS go first; ad-warned versions stay available at the bottom!
            if (it.hasAdsWarning) 1 else 0
        }.thenByDescending {
            VoiceNormalizer.studioMatchesPreference(it.studioName, preferredStudio)
        }.thenByDescending {
            it.qualityLabel.contains("4K") || it.qualityLabel.contains("1080p")
        }.thenBy {
            studioPriorityRank(it.studioName)
        }
    )

    private fun studioPriorityRank(studioName: String): Int {
        val lower = studioName.lowercase(Locale.ROOT)
        return when {
            lower == "дубляж" -> 0
            lower.contains("red head") -> 1
            lower.contains("кинопоиск") || lower.contains("амедиа") -> 2
            lower.contains("hdrezka studio") -> 3
            lower.contains("кубик") -> 4
            lower.contains("lostfilm") || lower.contains("tvshows") -> 5
            lower.contains("украин") -> 20
            lower.contains("оригинал") -> 15
            else -> 8
        }
    }

    /**
     * Primary ad-free multi-audio Full HD DASH/HLS resolver.
     * Signs dynamic CDN token and prioritizes 1920p VP9 + 48kHz Opus DASH stream with HLS fallback.
     */
    private fun fetchMultiAudioEmbedStreams(
        details: MediaDetails,
        seasonNumber: Int,
        episodeNumber: Int
    ): List<OnlineStreamOption> {
        val imdb = details.imdbId.trim()
        if (imdb.isEmpty()) return emptyList()

        val embedMirrors = (LimioRemoteConfig.embedMirrors + EMBED_MIRRORS).distinct()
        for (mirror in embedMirrors) {
            val url = "$mirror/embed/imdb/$imdb"
            val html = LimioNetwork.getString(
                url,
                mapOf("Referer" to "$mirror/")
            ) ?: continue

            val parsed = parseMakePlayerHtml(
                html = html,
                origin = mirror,
                isSeries = details.isSeries,
                targetSeason = seasonNumber.coerceAtLeast(1),
                targetEpisode = episodeNumber.coerceAtLeast(1)
            )
            if (parsed.isNotEmpty()) {
                LimioLogger.info("SOURCES", "Resolved ${parsed.size} clean studio voices via $mirror for $imdb")
                return parsed
            }
        }
        return emptyList()
    }

    internal fun extractDynamicSignatureToken(html: String): String {
        // Matches: o[k]+='&'+<varName> followed by var lok = 1, <varName> = "<token>"
        val varMatch = Regex("""o\[k\]\s*\+=\s*['"]&['"]\s*\+\s*([a-zA-Z0-9_]+)""").find(html)
        val varName = varMatch?.groupValues?.get(1).orEmpty()
        if (varName.isNotBlank()) {
            val lokMatch = Regex("""var\s+lok\s*=\s*\d+\s*,\s*${Regex.escape(varName)}\s*=\s*["']([^"']+)["']""").find(html)
            if (lokMatch != null) return lokMatch.groupValues[1]

            // Secondary match outside decoy string
            val allAssigns = Regex("""(?<![a-zA-Z0-9_,'"])${Regex.escape(varName)}\s*=\s*["']([^"']+)["']\s*;""")
                .findAll(html)
                .map { it.groupValues[1] }
                .toList()
            if (allAssigns.isNotEmpty()) return allAssigns.last()
        }
        return ""
    }

    private fun signStreamUrl(url: String, token: String): String {
        if (url.isBlank()) return ""
        val clean = url.replace("\\/", "/")
        if (token.isBlank() || clean.endsWith("&$token") || clean.contains("&$token&")) return clean
        val sep = if (clean.contains("?")) "&" else "?"
        return "$clean$sep$token"
    }

    internal fun parseMakePlayerHtml(
        html: String,
        origin: String,
        isSeries: Boolean,
        targetSeason: Int,
        targetEpisode: Int
    ): List<OnlineStreamOption> {
        val headers = mapOf(
            "Origin" to origin,
            "Referer" to "$origin/"
        )
        val sigToken = extractDynamicSignatureToken(html)

        if (isSeries) {
            val seasonsIdx = html.indexOf("seasons:")
            if (seasonsIdx != -1) {
                val bracketStart = html.indexOf('[', seasonsIdx)
                val seasonsJsonStr = extractBalancedJson(html, bracketStart, '[', ']')
                if (!seasonsJsonStr.isNullOrBlank()) {
                    val seasonsArr = runCatching { JSONArray(seasonsJsonStr) }.getOrNull()
                    if (seasonsArr != null) {
                        var chosenEpObj: JSONObject? = null
                        val earlierEpisodeKeys = HashSet<String>()
                        for (i in 0 until seasonsArr.length()) {
                            val sObj = seasonsArr.optJSONObject(i) ?: continue
                            if (sObj.optInt("season", -1) == targetSeason) {
                                val eps = sObj.optJSONArray("episodes") ?: continue
                                for (j in 0 until eps.length()) {
                                    val ep = eps.optJSONObject(j) ?: continue
                                    val epNum = ep.optString("episode").toIntOrNull() ?: ep.optInt("episode", -1)
                                    if (epNum == targetEpisode) {
                                        chosenEpObj = ep
                                    } else if (epNum in 1 until targetEpisode) {
                                        streamIdentityKey(ep.optString("hls")).takeIf { it.isNotBlank() }?.let(earlierEpisodeKeys::add)
                                        streamIdentityKey(ep.optString("dash")).takeIf { it.isNotBlank() }?.let(earlierEpisodeKeys::add)
                                    }
                                }
                            }
                        }
                        if (chosenEpObj != null) {
                            val candHlsKey = streamIdentityKey(chosenEpObj.optString("hls"))
                            val candDashKey = streamIdentityKey(chosenEpObj.optString("dash"))
                            val isClonedPlaceholder =
                                (candHlsKey.isNotBlank() && candHlsKey in earlierEpisodeKeys) ||
                                (candDashKey.isNotBlank() && candDashKey in earlierEpisodeKeys)
                            if (isClonedPlaceholder) {
                                LimioLogger.warn("AGGREGATOR", "Rejected cloned placeholder stream for S${targetSeason}E${targetEpisode}")
                                return emptyList()
                            }
                            return buildStreamsFromVideoNode(chosenEpObj, headers, sigToken, "S${targetSeason}E${targetEpisode}")
                        }
                    }
                }
            }
            // Series requested, but targetSeason/targetEpisode is not uploaded to this balancer yet:
            // NEVER fall through to single-movie regex (which would mistakenly grab S1E1 / S2E1 over and over)!
            return emptyList()
        }

        // Movie (or single-stream fallback)
        val hlsMatch = Regex(""""?hls"?\s*:\s*["'](https?://[^"']+)["']""").find(html)
        val dashMatch = Regex(""""?dash"?\s*:\s*["'](https?://[^"']+)["']""").find(html)
        val signedHls = signStreamUrl(hlsMatch?.groupValues?.get(1).orEmpty(), sigToken)
        val signedDash = signStreamUrl(dashMatch?.groupValues?.get(1).orEmpty(), sigToken)
        if (signedHls.isBlank() && signedDash.isBlank()) return emptyList()

        val audioKeyIdx = html.indexOf("audio:").takeIf { it != -1 } ?: html.indexOf("\"audio\":")
        val indexedVoices = mutableListOf<Triple<Int, String, String>>()
        val allSlotLabels = mutableListOf<String>()
        if (audioKeyIdx != -1) {
            val braceStart = html.indexOf('{', audioKeyIdx)
            val audioJson = extractBalancedJson(html, braceStart, '{', '}')
            if (!audioJson.isNullOrBlank()) {
                val aObj = runCatching { JSONObject(audioJson) }.getOrNull()
                val namesArr = aObj?.optJSONArray("names")
                if (namesArr != null) {
                    for (i in 0 until namesArr.length()) {
                        val rawName = namesArr.optString(i)
                        val normalized = if (VoiceNormalizer.isJunkVoiceTrack(rawName)) "" else VoiceNormalizer.normalizeStudioName(rawName)
                        val warn = VoiceNormalizer.detectContentWarning(rawName)
                        allSlotLabels.add(normalized.ifBlank { "Скрытая дорожка" })
                        if (normalized.isNotBlank() && normalized != "Украинская дорожка") {
                            indexedVoices.add(Triple(i, normalized, warn))
                        }
                    }
                }
            }
        }

        if (indexedVoices.isEmpty()) {
            indexedVoices.add(Triple(0, "Дубляж", ""))
            if (allSlotLabels.isEmpty()) allSlotLabels.add("Дубляж")
        }

        // Extract movie subtitles (cc: [...]) and embedded skip sections (sections: [...])
        val movieSubtitles = run {
            val ccIdx = html.indexOf("cc:").takeIf { it != -1 } ?: html.indexOf("\"cc\":")
            if (ccIdx != -1) {
                val brStart = html.indexOf('[', ccIdx)
                val ccJson = if (brStart != -1 && brStart - ccIdx < 24) extractBalancedJson(html, brStart, '[', ']') else null
                parseSubtitlesJsonArray(ccJson?.let { runCatching { JSONArray(it) }.getOrNull() }, sigToken)
            } else emptyList()
        }
        val movieSkips = run {
            val secIdx = html.indexOf("sections:").takeIf { it != -1 } ?: html.indexOf("\"sections\":")
            if (secIdx != -1) {
                val brStart = html.indexOf('[', secIdx)
                val secJson = if (brStart != -1 && brStart - secIdx < 32) extractBalancedJson(html, brStart, '[', ']') else null
                parseCollapsSections(secJson?.let { runCatching { JSONArray(it) }.getOrNull() })
            } else emptyList()
        }
        val hasEmbeddedAdSection = movieSkips.any { it.kind == "ads" }

        val primaryUrl = signedDash.ifBlank { signedHls }
        val fallbackUrl = if (signedDash.isNotBlank() && signedHls.isNotBlank()) signedHls else ""

        return indexedVoices.map { (trackIdx, studio, warn) ->
            val effectiveWarn = when {
                warn.isNotEmpty() -> warn
                hasEmbeddedAdSection -> "Возможна реклама (автопропуск)"
                else -> ""
            }
            OnlineStreamOption(
                id = "embed_movie_$trackIdx",
                providerName = "Основной кинозал",
                studioName = studio,
                qualityLabel = "Full HD 1080p",
                audioFormatLabel = if (effectiveWarn.isEmpty()) "Чистый звук · Без рекламы" else "Чистый звук",
                streamUrl = primaryUrl,
                dashUrl = signedDash,
                fallbackUrl = fallbackUrl,
                preferredAudioIndex = trackIdx,
                allVoicesInStream = allSlotLabels,
                subtitles = movieSubtitles.distinctBy { it.label },
                embeddedSkips = movieSkips,
                headers = headers,
                hasAdsWarning = effectiveWarn.isNotEmpty(),
                warningLabel = effectiveWarn
            )
        }
    }

    private fun buildStreamsFromVideoNode(
        node: JSONObject,
        headers: Map<String, String>,
        sigToken: String,
        tag: String
    ): List<OnlineStreamOption> {
        val signedHls = signStreamUrl(node.optString("hls"), sigToken)
        val signedDash = signStreamUrl(node.optString("dash"), sigToken)
        if (signedHls.isBlank() && signedDash.isBlank()) return emptyList()

        val audioObj = node.optJSONObject("audio")
        val namesArr = audioObj?.optJSONArray("names")
        val indexedVoices = mutableListOf<Triple<Int, String, String>>()
        val allSlotLabels = mutableListOf<String>()
        if (namesArr != null) {
            for (i in 0 until namesArr.length()) {
                val raw = namesArr.optString(i)
                val normalized = if (VoiceNormalizer.isJunkVoiceTrack(raw)) "" else VoiceNormalizer.normalizeStudioName(raw)
                val warn = VoiceNormalizer.detectContentWarning(raw)
                allSlotLabels.add(normalized.ifBlank { "Скрытая дорожка" })
                if (normalized.isNotBlank() && normalized != "Украинская дорожка") {
                    indexedVoices.add(Triple(i, normalized, warn))
                }
            }
        }
        if (indexedVoices.isEmpty()) {
            indexedVoices.add(Triple(0, "Русская озвучка", ""))
            if (allSlotLabels.isEmpty()) allSlotLabels.add("Русская озвучка")
        }

        // Parse subtitles (Russian forced & full subtitles)
        val subtitles = parseSubtitlesJsonArray(node.optJSONArray("cc"), sigToken)

        // Parse embedded sections (intro, recap, credits, or baked-in ads to auto-skip!)
        val skips = parseCollapsSections(node.optJSONArray("sections"))
        val hasEmbeddedAdSection = skips.any { it.kind == "ads" }

        val primaryUrl = signedDash.ifBlank { signedHls }
        val fallbackUrl = if (signedDash.isNotBlank() && signedHls.isNotBlank()) signedHls else ""

        return indexedVoices.map { (trackIdx, studio, warn) ->
            val effectiveWarn = when {
                warn.isNotEmpty() -> warn
                hasEmbeddedAdSection -> "Возможна реклама (автопропуск)"
                else -> ""
            }
            OnlineStreamOption(
                id = "embed_${tag}_$trackIdx",
                providerName = "Основной кинозал",
                studioName = studio,
                qualityLabel = "Full HD 1080p",
                audioFormatLabel = if (effectiveWarn.isEmpty()) "Чистый звук · Без рекламы" else "Чистый звук",
                streamUrl = primaryUrl,
                dashUrl = signedDash,
                fallbackUrl = fallbackUrl,
                preferredAudioIndex = trackIdx,
                allVoicesInStream = allSlotLabels,
                subtitles = subtitles.distinctBy { it.label },
                embeddedSkips = skips,
                headers = headers,
                hasAdsWarning = effectiveWarn.isNotEmpty(),
                warningLabel = effectiveWarn
            )
        }
    }

    private fun parseSubtitlesJsonArray(ccArr: JSONArray?, sigToken: String): List<SubtitleTrackOption> {
        if (ccArr == null || ccArr.length() == 0) return emptyList()
        val subtitles = mutableListOf<SubtitleTrackOption>()
        for (i in 0 until ccArr.length()) {
            val cc = ccArr.optJSONObject(i) ?: continue
            val rawUrl = cc.optString("url")
            val rawName = cc.optString("name")
            if (rawUrl.isBlank() || rawName.contains("Укр", ignoreCase = true)) continue
            val cleanLabel = when {
                rawName.contains("форс", ignoreCase = true) -> "Русские надписи"
                rawName.contains("Рус", ignoreCase = true) -> "Русские субтитры"
                rawName.contains("Eng", ignoreCase = true) -> "Английские субтитры"
                else -> rawName.substringBefore(" - ").trim()
            }
            val lang = if (rawName.contains("Eng", ignoreCase = true)) "en" else "ru"
            subtitles.add(SubtitleTrackOption(label = cleanLabel, url = signStreamUrl(rawUrl, sigToken), language = lang))
        }
        return subtitles
    }

    private fun parseCollapsSections(sectionsArr: JSONArray?): List<SkipSegment> {
        if (sectionsArr == null || sectionsArr.length() == 0) return emptyList()
        val list = mutableListOf<SkipSegment>()
        for (i in 0 until sectionsArr.length()) {
            val s = sectionsArr.optJSONObject(i) ?: continue
            val rawType = s.optString("type", s.optString("name", "")).lowercase(Locale.ROOT)
            val kind = when {
                rawType.contains("screen") || rawType.contains("intro") -> "intro"
                rawType.contains("repeat") || rawType.contains("recap") -> "recap"
                rawType.contains("titer") || rawType.contains("outro") || rawType.contains("credit") -> "outro"
                rawType.contains("ads") || rawType.contains("adv") -> "ads"
                else -> continue
            }
            val startSec = s.optDouble("start", s.optDouble("from", -1.0))
            val endSec = s.optDouble("end", s.optDouble("to", -1.0))
            if (startSec >= 0.0 && endSec > startSec + 2.0) {
                list.add(SkipSegment(kind = kind, startMs = (startSec * 1000).toLong(), endMs = (endSec * 1000).toLong()))
            }
        }
        return list
    }

    /**
     * Secondary UHD/1080p online stream contour (supports Russian TNT/Premier/START series via BWA protocol).
     * Uses exact `&serial=1&season=S&episode=E` parameters and filters out stuck default-episode responses.
     */
    private suspend fun fetchBwaLiteStreams(
        details: MediaDetails,
        seasonNumber: Int,
        episodeNumber: Int
    ): List<OnlineStreamOption> = coroutineScope {
        val titleEnc = URLEncoder.encode(details.title, "UTF-8")
        val origEnc = URLEncoder.encode(details.originalTitle.ifBlank { details.title }, "UTF-8")
        val serialFlag = if (details.isSeries) 1 else 0
        val bwaHost = LimioRemoteConfig.bwaBaseUrl.ifBlank { "https://api.bwa.ad" }
        val eventsUrl =
            "$bwaHost/lite/events?imdb_id=${details.imdbId}&title=$titleEnc&original_title=$origEnc&year=${details.year}&serial=$serialFlag"
        val rawEvents = LimioNetwork.getString(eventsUrl) ?: return@coroutineScope emptyList()
        val arr = runCatching { JSONArray(rawEvents) }.getOrNull() ?: return@coroutineScope emptyList()

        val excludedBalancers = setOf("uakino", "anilibria", "animevost", "animedia")
        val targetEp = episodeNumber.coerceAtLeast(1)
        val candidateBalancers = mutableListOf<Triple<String, String, Boolean>>()
        for (i in 0 until arr.length()) {
            val b = arr.optJSONObject(i) ?: continue
            val balPath = b.optString("url")
            val balName = b.optString("name", "Резервный поток")
            val isUhd = b.optBoolean("uhd", false)
            if (balPath.isBlank()) continue
            val lowPath = balPath.lowercase(Locale.ROOT)
            if (excludedBalancers.any { lowPath.contains(it) }) continue
            // Kinogo single-step endpoint ignores season/episode on multi-season series and repeats Ep 1
            if (details.isSeries && lowPath.contains("kinogo")) continue
            candidateBalancers.add(Triple(balPath, balName, isUhd))
            if (candidateBalancers.size >= 7) break
        }

        val perBalancerLists = candidateBalancers.map { (balPath, balName, isUhd) ->
            async {
                withTimeoutOrNull(3_400L) {
                    val fullBase = if (balPath.startsWith("http")) balPath else "$bwaHost$balPath"
                    val sep = if (fullBase.contains("?")) "&" else "?"
                    val queryUrl = buildString {
                        append("${fullBase}${sep}imdb_id=${details.imdbId}&title=$titleEnc&original_title=$origEnc&year=${details.year}&serial=$serialFlag&rjson=true")
                        if (details.isSeries && seasonNumber > 0) {
                            append("&season=$seasonNumber&episode=$targetEp&s=$seasonNumber&e=$targetEp")
                        }
                    }
                    val body = LimioNetwork.getString(queryUrl) ?: return@withTimeoutOrNull emptyList()
                    parseBwaBalancerResponse(body, balName, isUhd, details.isSeries, targetEp)
                }.orEmpty()
            }
        }.awaitAll()

        perBalancerLists.flatten().distinctBy { it.streamUrl }
    }

    internal fun parseBwaBalancerResponse(
        body: String,
        balName: String,
        isUhd: Boolean,
        isSeries: Boolean,
        targetEpisode: Int
    ): List<OnlineStreamOption> {
        val trimmed = body.trim()
        val out = mutableListOf<OnlineStreamOption>()
        if (trimmed.startsWith("{")) {
            val obj = runCatching { JSONObject(trimmed) }.getOrNull()
            if (obj != null) {
                if (obj.has("error")) return emptyList()
                // If balancer explicitly lists available episodes in this season, verify targetEpisode exists!
                val epsArr = obj.optJSONArray("episodes")
                if (isSeries && epsArr != null && epsArr.length() > 0) {
                    var foundEp = false
                    for (i in 0 until epsArr.length()) {
                        val epVal = epsArr.optInt(i, -1)
                        val epObjVal = epsArr.optJSONObject(i)?.optInt("episode", -1) ?: -1
                        if (epVal == targetEpisode || epObjVal == targetEpisode) {
                            foundEp = true
                            break
                        }
                    }
                    if (!foundEp) return emptyList()
                }

                val streamsArr = obj.optJSONArray("streams")
                if (streamsArr != null) {
                    if (streamsArr.length() == 0) return emptyList()
                    // Group by voice and pick highest quality per voice
                    val bestByVoice = LinkedHashMap<String, Pair<Int, OnlineStreamOption>>()
                    for (i in 0 until streamsArr.length()) {
                        val st = streamsArr.optJSONObject(i) ?: continue
                        val streamUrl = st.optString("url").replace("\\/", "/").trim()
                        if (!streamUrl.startsWith("http")) continue
                        if (isSeries && urlContradictsTargetEpisode(streamUrl, targetEpisode)) continue
                        val rawQuality = st.optString("quality", "")
                        val qNum = Regex("""(\d{3,4})""").find(rawQuality)?.groupValues?.get(1)?.toIntOrNull()
                            ?: when {
                                streamUrl.contains("2160") || isUhd -> 2160
                                streamUrl.contains("1080") -> 1080
                                streamUrl.contains("720") -> 720
                                else -> 720
                            }
                        val qLabel = when {
                            qNum >= 2000 -> "Ультра 4K"
                            qNum >= 1000 -> "Full HD 1080p"
                            qNum >= 700 -> "HD 720p"
                            else -> "SD ${qNum}p"
                        }
                        val rawVoice = st.optString("voice", "").takeIf { it != "null" }.orEmpty()
                        val cleanVoice = when {
                            rawVoice.isBlank() || rawVoice.equals("оригинальный", ignoreCase = true) || rawVoice.equals("оригинал", ignoreCase = true) ->
                                "Оригинал / Русская дорожка ($balName)"
                            VoiceNormalizer.isJunkVoiceTrack(rawVoice) -> continue
                            else -> "${VoiceNormalizer.normalizeStudioName(rawVoice)} ($balName)"
                        }
                        val warn = VoiceNormalizer.detectContentWarning("$balName $rawVoice $streamUrl")
                        val opt = OnlineStreamOption(
                            id = "bwa_${balName}_${cleanVoice.hashCode()}_$qNum",
                            providerName = balName,
                            studioName = cleanVoice,
                            qualityLabel = qLabel,
                            audioFormatLabel = if (qNum >= 1080) "Чистый звук · Full HD" else "Чистый стереозвук",
                            streamUrl = streamUrl,
                            hasAdsWarning = warn.isNotEmpty(),
                            warningLabel = warn
                        )
                        val prev = bestByVoice[cleanVoice]
                        if (prev == null || qNum > prev.first) {
                            bestByVoice[cleanVoice] = qNum to opt
                        }
                    }
                    return bestByVoice.values.map { it.second }
                }
            }
        }

        val hlsMatches = Regex("""https?://[^\s"'<>\\]+(?:\.m3u8|\.mp4)[^\s"'<>\\]*""").findAll(body)
            .map { it.value.replace("\\/", "/") }
            .distinct()
            .take(2)
            .toList()
        for ((idx, streamUrl) in hlsMatches.withIndex()) {
            val warn = VoiceNormalizer.detectContentWarning("$balName $streamUrl")
            val qLabel = when {
                streamUrl.contains("2160") || isUhd -> "Ультра 4K"
                streamUrl.contains("1080") -> "Full HD 1080p"
                else -> "Высокое HD"
            }
            out.add(
                OnlineStreamOption(
                    id = "bwa_${balName}_$idx",
                    providerName = balName,
                    studioName = "Русская дорожка ($balName)",
                    qualityLabel = qLabel,
                    audioFormatLabel = if (isUhd) "Объёмный звук" else "Чистый стереозвук",
                    streamUrl = streamUrl,
                    hasAdsWarning = warn.isNotEmpty(),
                    warningLabel = warn
                )
            )
        }
        return out
    }

    /**
     * Direct AniLiberty 1080p ad-free HLS streams + exact opening/ending timestamps for Anime!
     */
    private fun fetchAniLibertyStreams(
        details: MediaDetails,
        episodeNumber: Int
    ): List<OnlineStreamOption> {
        val q = URLEncoder.encode(details.title, "UTF-8")
        val raw = LimioNetwork.getString("https://aniliberty.top/api/v1/app/search/releases?query=$q")
            ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        if (arr.length() == 0) return emptyList()
        val releaseId = arr.optJSONObject(0)?.optInt("id", 0) ?: 0
        if (releaseId <= 0) return emptyList()

        val relRaw = LimioNetwork.getString("https://aniliberty.top/api/v1/anime/releases/$releaseId")
            ?: return emptyList()
        val relObj = runCatching { JSONObject(relRaw) }.getOrNull() ?: return emptyList()
        val eps = relObj.optJSONArray("episodes") ?: return emptyList()
        val targetEp = episodeNumber.coerceAtLeast(1)
        for (i in 0 until eps.length()) {
            val ep = eps.optJSONObject(i) ?: continue
            val ord = ep.optDouble("ordinal", (i + 1).toDouble()).toInt()
            if (ord == targetEp || (!details.isSeries && i == 0)) {
                val hls1080 = ep.optString("hls_1080")
                val hls720 = ep.optString("hls_720")
                val best = hls1080.ifBlank { hls720 }
                if (best.isNotBlank()) {
                    val skips = mutableListOf<SkipSegment>()
                    ep.optJSONObject("opening")?.let { op ->
                        val st = op.optLong("start", -1L)
                        val en = op.optLong("stop", -1L)
                        if (st >= 0 && en > st + 3) skips.add(SkipSegment("intro", st * 1000L, en * 1000L))
                    }
                    ep.optJSONObject("ending")?.let { ed ->
                        val st = ed.optLong("start", -1L)
                        val en = ed.optLong("stop", -1L)
                        if (st >= 0 && en > st + 3) skips.add(SkipSegment("outro", st * 1000L, en * 1000L))
                    }
                    return listOf(
                        OnlineStreamOption(
                            id = "aniliberty_${releaseId}_$ord",
                            providerName = "Аниме-зал",
                            studioName = "AniLibria",
                            qualityLabel = if (hls1080.isNotBlank()) "Full HD 1080p" else "HD 720p",
                            audioFormatLabel = "Студийный звук · Без рекламы",
                            streamUrl = best,
                            fallbackUrl = if (hls1080.isNotBlank()) hls720 else "",
                            embeddedSkips = skips
                        )
                    )
                }
            }
        }
        return emptyList()
    }

    /**
     * Parallel 4K HDR / SDR / 1080p master release search with exact title+altname matching,
     * infoHash deduplication, Ukrainian-only tracker exclusion, and smart studio/seed ranking.
     */
    private suspend fun resolveAllTorrents(
        details: MediaDetails,
        seasonNumber: Int,
        preferredStudio: String
    ): List<TorrentReleaseOption> = coroutineScope {
        getCachedTorrents(details, seasonNumber, preferredStudio)
            ?.takeIf { it.isNotEmpty() }
            ?.let { return@coroutineScope it }

        val primaryTitle = details.title.ifBlank { details.originalTitle }
        val altTitle = details.originalTitle.takeIf {
            it.isNotBlank() && !it.equals(primaryTitle, ignoreCase = true)
        }.orEmpty()

        val activeIndexers = (LimioRemoteConfig.torrentIndexers + TORRENT_INDEXERS).distinct()
        val exactJobs = activeIndexers.map { baseUrl ->
            async {
                withTimeoutOrNull(4_200L) {
                    querySingleIndexer(baseUrl, primaryTitle, altTitle, exact = true, details = details, seasonNumber = seasonNumber)
                }.orEmpty()
            }
        }
        var all = exactJobs.awaitAll().flatten()

        // Fallback to non-exact search with strict word check only if exact search returned nothing
        if (all.isEmpty() && primaryTitle.isNotBlank()) {
            val broadJobs = activeIndexers.take(2).map { baseUrl ->
                async {
                    withTimeoutOrNull(3_400L) {
                        querySingleIndexer(baseUrl, primaryTitle, altTitle, exact = false, details = details, seasonNumber = seasonNumber)
                    }.orEmpty()
                }
            }
            all = broadJobs.awaitAll().flatten()
        }

        val byHash = LinkedHashMap<String, TorrentReleaseOption>()
        for (item in all) {
            val hashKey = extractInfoHashKey(item.magnet).ifBlank { item.title }
            val existing = byHash[hashKey]
            if (existing == null) {
                byHash[hashKey] = item
            } else {
                val mergedMagnet = mergeMagnetTrackers(existing.magnet, item.magnet)
                val keepNew = item.seeds > existing.seeds || item.studios.size > existing.studios.size
                val base = if (keepNew) item else existing
                val combinedStudios = (base.studios + (if (keepNew) existing.studios else item.studios)).distinct()
                byHash[hashKey] = base.copy(
                    magnet = mergedMagnet,
                    studios = combinedStudios,
                    seeds = maxOf(existing.seeds, item.seeds),
                    peers = maxOf(existing.peers, item.peers)
                )
            }
        }

        val candidates = byHash.values.toList()
        if (candidates.isNotEmpty()) {
            val cacheKey = "${details.mediaKey}|S$seasonNumber"
            synchronized(torrentSeasonCache) {
                if (torrentSeasonCache.size >= 12 && !torrentSeasonCache.containsKey(cacheKey)) {
                    torrentSeasonCache.keys.firstOrNull()?.let { torrentSeasonCache.remove(it) }
                }
                torrentSeasonCache[cacheKey] = System.currentTimeMillis() to candidates
            }
        }

        sortTorrentReleases(candidates, preferredStudio)
    }

    internal fun sortTorrentReleases(
        candidates: List<TorrentReleaseOption>,
        preferredStudio: String
    ): List<TorrentReleaseOption> = candidates.sortedWith(
        // Clean studio releases ALWAYS rank first; within each quality tier, healthy fast-starting
        // swarms outrank sluggish 60+ GB low-seed remuxes that frequently stall or fail to buffer!
        compareBy<TorrentReleaseOption> { item ->
            if (item.hasAdsWarning) 1 else 0
        }.thenByDescending { item ->
            preferredStudio.isNotBlank() && item.studios.any { VoiceNormalizer.studioMatchesPreference(it, preferredStudio) }
        }.thenByDescending { item ->
            isHealthyStreamingTorrent(item)
        }.thenByDescending { item ->
            if (item.seeds >= 5) 1 else 0
        }.thenByDescending { item ->
            item.qualityInt
        }.thenByDescending { item ->
            item.seeds
        }
    ).take(65)

    internal fun isHealthyStreamingTorrent(item: TorrentReleaseOption): Boolean {
        if (item.seeds < 12) return false
        val sizeGb = if (item.sizeBytes > 0L) item.sizeBytes / (1024.0 * 1024.0 * 1024.0) else 0.0
        return when {
            sizeGb <= 28.0 -> item.seeds >= 12
            sizeGb <= 48.0 -> item.seeds >= 28
            else -> item.seeds >= 55
        }
    }

    internal fun mergeMagnetTrackers(primaryMagnet: String, secondaryMagnet: String): String {
        if (secondaryMagnet.isBlank() || secondaryMagnet == primaryMagnet) return primaryMagnet
        val trRegex = Regex("""[&?]tr=([^&]+)""", RegexOption.IGNORE_CASE)
        val sb = StringBuilder(primaryMagnet.trim())
        for (m in trRegex.findAll(secondaryMagnet)) {
            val encodedTr = m.groupValues[1]
            if (encodedTr.isNotBlank() && !sb.contains(encodedTr, ignoreCase = true)) {
                sb.append("&tr=").append(encodedTr)
            }
        }
        return sb.toString()
    }

    internal fun querySingleIndexer(
        baseUrl: String,
        primaryQuery: String,
        altQuery: String,
        exact: Boolean,
        details: MediaDetails,
        seasonNumber: Int
    ): List<TorrentReleaseOption> {
        if (primaryQuery.isBlank()) return emptyList()
        val encPrimary = URLEncoder.encode(primaryQuery, "UTF-8")
        val url = buildString {
            append("$baseUrl?search=$encPrimary")
            if (altQuery.isNotBlank()) {
                append("&altname=${URLEncoder.encode(altQuery, "UTF-8")}")
            }
            append("&exact=$exact")
        }
        val raw = LimioNetwork.getString(url) ?: return emptyList()
        return parseTorrentIndexerJson(raw, details, seasonNumber, strictTitleCheck = !exact)
    }

    internal fun parseTorrentIndexerJson(
        raw: String,
        details: MediaDetails,
        seasonNumber: Int,
        strictTitleCheck: Boolean = false
    ): List<TorrentReleaseOption> {
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()

        val expectedYear = details.year.toIntOrNull()
        val out = mutableListOf<TorrentReleaseOption>()

        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val trackerName = o.optString("tracker", "").lowercase(Locale.ROOT)
            if (trackerName in EXCLUDED_UKR_TRACKERS) continue

            val magnet = o.optString("magnet")
            if (!magnet.startsWith("magnet:?")) continue

            val rawTitle = o.optString("title")
            // Skip Ukrainian-only releases that have no Russian audio
            if (Regex("""\bUkr(?:/Eng)?\b""", RegexOption.IGNORE_CASE).containsMatchIn(rawTitle) &&
                !Regex("""\b(?:Rus|Рус|Дубляж)\b""", RegexOption.IGNORE_CASE).containsMatchIn(rawTitle)
            ) {
                continue
            }

            if (strictTitleCheck) {
                val tLow = rawTitle.lowercase(Locale.ROOT)
                val matchRu = details.title.isNotBlank() && tLow.contains(details.title.lowercase(Locale.ROOT))
                val matchOrig = details.originalTitle.isNotBlank() &&
                    Regex("""\b${Regex.escape(details.originalTitle)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(rawTitle)
                if (!matchRu && !matchOrig) continue
            }

            val relYear = o.optInt("relased", 0)
            if (!details.isSeries && expectedYear != null && relYear > 1900 && kotlin.math.abs(relYear - expectedYear) > 2) {
                continue
            }

            val seasons = mutableListOf<Int>()
            val sArr = o.optJSONArray("seasons")
            if (sArr != null) {
                for (j in 0 until sArr.length()) {
                    val sn = sArr.optInt(j, 0)
                    if (sn > 0) seasons.add(sn)
                }
            }
            if (details.isSeries && seasonNumber > 0 && seasons.isNotEmpty() && !seasons.contains(seasonNumber)) {
                val rangeMatch = Regex("""(?:сезон|season|s)\s*0?(\d+)\s*[-–]\s*0?(\d+)""", RegexOption.IGNORE_CASE).find(rawTitle)
                val inRange = if (rangeMatch != null) {
                    val a = rangeMatch.groupValues[1].toIntOrNull() ?: 0
                    val b = rangeMatch.groupValues[2].toIntOrNull() ?: 0
                    seasonNumber in a..b
                } else false
                if (!inRange) continue
            }

            val rawVoices = mutableListOf<String>()
            val vArr = o.optJSONArray("voices")
            if (vArr != null) {
                for (j in 0 until vArr.length()) {
                    val v = vArr.optString(j)
                    if (v.isNotBlank()) rawVoices.add(v)
                }
            }

            val warnLabel = VoiceNormalizer.detectContentWarning(rawTitle, rawVoices)
            val studios = VoiceNormalizer.extractStudiosFromRelease(rawVoices, rawTitle)
            val rawQ = o.optInt("quality", 0)
            val qInt = when {
                rawQ >= 2000 || Regex("""\b(?:2160p|4K|UHD)\b""", RegexOption.IGNORE_CASE).containsMatchIn(rawTitle) -> 2160
                rawQ in 1000..1999 || Regex("""\b(?:1080[pi]|BDRemux)\b""", RegexOption.IGNORE_CASE).containsMatchIn(rawTitle) -> 1080
                rawQ in 600..999 || Regex("""\b(?:720p|BDRip|HDRip|WEB-DLRip|WEBRip)\b""", RegexOption.IGNORE_CASE).containsMatchIn(rawTitle) -> maxOf(rawQ, 720)
                rawQ > 0 -> rawQ
                else -> 1080
            }
            val rawVType = o.optString("videotype", "sdr").lowercase(Locale.ROOT)
            val isExplicitDv = rawVType.contains("dolby") || rawVType == "dv" ||
                rawTitle.contains("Dolby Vision", ignoreCase = true) ||
                Regex("""\b(?:DoVi|DV)\b""", RegexOption.IGNORE_CASE).containsMatchIn(rawTitle)
            val isExplicitHdr = Regex("""\bHDR(?:10\+?)?\b|\bHLG\b""", RegexOption.IGNORE_CASE).containsMatchIn(rawVType) ||
                Regex("""\bHDR(?:10\+?)?\b|\bHLG\b""", RegexOption.IGNORE_CASE).containsMatchIn(rawTitle)
            val normalizedVType = when {
                isExplicitDv -> "dolbyvision"
                isExplicitHdr -> "hdr"
                else -> "sdr"
            }
            val sizeBytes = o.optDouble("size", 0.0).toLong()
            val sizeLabel = formatBytesHuman(sizeBytes, o.optString("sizeName"))
            val seeds = o.optInt("sid", 0)
            val peers = o.optInt("pir", 0)
            if (seeds <= 0) continue

            out.add(
                TorrentReleaseOption(
                    id = extractInfoHashKey(magnet).ifBlank { "${trackerName}_$i" },
                    title = rawTitle,
                    tracker = trackerPrettyName(trackerName),
                    magnet = magnet,
                    sizeLabel = sizeLabel,
                    sizeBytes = sizeBytes,
                    seeds = seeds,
                    peers = peers,
                    qualityInt = qInt,
                    videoType = normalizedVType,
                    videoBadge = VoiceNormalizer.extractVideoBadge(qInt, normalizedVType, rawTitle),
                    audioFormatBadge = VoiceNormalizer.extractAudioFormatBadge(rawTitle),
                    studios = studios,
                    seasons = seasons,
                    hasAdsWarning = warnLabel.isNotEmpty(),
                    warningLabel = warnLabel
                )
            )
        }
        return out
    }

    private fun trackerPrettyName(raw: String): String = when (raw.lowercase(Locale.ROOT)) {
        "rutracker" -> "RuTracker"
        "rutor" -> "Rutor"
        "kinozal" -> "Kinozal"
        "nnmclub" -> "NNM-Club"
        "selezen" -> "Selezen"
        "megapeer" -> "MegaPeer"
        "bitru" -> "BitRu"
        "underverse" -> "Underverse"
        else -> raw.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
    }

    private fun extractInfoHashKey(magnet: String): String {
        val m = Regex("btih:([a-zA-Z0-9]{32,40})", RegexOption.IGNORE_CASE).find(magnet)
        return m?.groupValues?.get(1)?.lowercase(Locale.ROOT).orEmpty()
    }

    private fun formatBytesHuman(bytes: Long, fallback: String): String {
        if (bytes <= 0L) return fallback.replace("GB", "ГБ").replace("MB", "МБ")
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 1.0) String.format(Locale.US, "%.1f ГБ", gb)
        else String.format(Locale.US, "%.0f МБ", bytes / (1024.0 * 1024.0))
    }

    private fun extractBalancedJson(text: String, openIdx: Int, openChar: Char, closeChar: Char): String? {
        if (openIdx < 0 || openIdx >= text.length || text[openIdx] != openChar) return null
        var depth = 0
        var inString = false
        var stringQuote = '"'
        var escaped = false
        for (i in openIdx until text.length) {
            val ch = text[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == stringQuote) {
                    inString = false
                }
            } else {
                when (ch) {
                    '"', '\'' -> {
                        inString = true
                        stringQuote = ch
                    }
                    openChar -> depth++
                    closeChar -> {
                        depth--
                        if (depth == 0) {
                            return text.substring(openIdx, i + 1)
                        }
                    }
                }
            }
        }
        return null
    }
}
