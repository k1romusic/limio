package com.k1romusic.limio.data

import com.k1romusic.limio.model.MediaDetails
import com.k1romusic.limio.model.OnlineStreamOption
import com.k1romusic.limio.model.SkipSegment
import com.k1romusic.limio.model.SubtitleTrackOption
import com.k1romusic.limio.model.TorrentReleaseOption
import com.k1romusic.limio.network.LimioNetwork
import com.k1romusic.limio.update.LimioRemoteConfig
import com.k1romusic.limio.util.LimioLogger
import com.k1romusic.limio.util.optCleanString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Collections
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
            "ts", "t", "key", "secret", "ip", "uid", "rnd", "_"
        )
        private val SESSION_TOKEN_SEGMENT_REGEX = Regex("""/(s|sec|dl)/[A-Za-z0-9._-]{18,}/""")
        private val EXPLICIT_URL_EPISODE_REGEX = Regex(
            """(?:^|[/._-])s0*(\d{1,2})[._-]*e0*(\d{1,3})(?=[/._-]|$)|(?:^|[/._-])0*(\d{1,2})x0*(\d{1,3})(?=[/._-]|$)""",
            RegexOption.IGNORE_CASE
        )
        private val ASPECT_RATIO_PAIRS = setOf(16 to 9, 4 to 3, 21 to 9, 16 to 10)
        private val ANIME_MATCH_STOPWORDS = setOf(
            "the", "and", "for", "with", "from", "that", "this", "into",
            "про", "для", "или", "без", "под", "над", "при", "как", "что", "это", "все", "его"
        )

        /**
         * Produces a canonical media-file identity key that strips ephemeral CDN signatures and per-request
         * `/s/<session_token>/` segments while preserving semantic episode parameters (`episode=`, `id=`, `file=`).
         * Used to detect pirate balancer placeholder clones where Episode 9 points to Episode 1 or 8's exact video file!
         */
        internal fun streamIdentityKey(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            if (trimmed.isBlank() ||
                trimmed.equals("null", ignoreCase = true) ||
                (!trimmed.startsWith("http://", ignoreCase = true) &&
                    !trimmed.startsWith("https://", ignoreCase = true) &&
                    !trimmed.startsWith("/"))
            ) {
                return ""
            }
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

        internal fun hasExplicitEpisodeTag(rawUrl: String): Boolean {
            if (rawUrl.isBlank()) return false
            val cleanPath = rawUrl.substringBefore('?').substringBefore('#')
            for (match in EXPLICIT_URL_EPISODE_REGEX.findAll(cleanPath)) {
                val sFromX = match.groupValues[3].toIntOrNull()
                val eFromX = match.groupValues[4].toIntOrNull()
                if (sFromX != null && eFromX != null && (sFromX to eFromX) in ASPECT_RATIO_PAIRS) {
                    continue
                }
                return true
            }
            return false
        }

        internal fun hasExplicitSeasonZeroTag(rawUrl: String): Boolean {
            if (rawUrl.isBlank()) return false
            val cleanPath = rawUrl.substringBefore('?').substringBefore('#')
            for (match in EXPLICIT_URL_EPISODE_REGEX.findAll(cleanPath)) {
                val sFromSe = match.groupValues[1].toIntOrNull()
                val sFromX = match.groupValues[3].toIntOrNull()
                val eFromX = match.groupValues[4].toIntOrNull()
                if (sFromX != null && eFromX != null && (sFromX to eFromX) in ASPECT_RATIO_PAIRS) {
                    continue
                }
                val urlSeason: Int? = sFromSe ?: sFromX
                if (urlSeason == 0) return true
            }
            return false
        }

        /**
         * Returns true if the stream URL path explicitly encodes a different episode number (e.g. `s02e01.mp4`)
         * than [targetEpisode] (e.g. `9`), catching sub-balancers that ignore `&episode=9` and return Episode 1!
         */
        internal fun urlContradictsTargetEpisode(rawUrl: String, targetEpisode: Int, targetSeason: Int = -1): Boolean {
            if (targetEpisode <= 0 || rawUrl.isBlank()) return false
            val cleanPath = rawUrl.substringBefore('?').substringBefore('#')
            for (match in EXPLICIT_URL_EPISODE_REGEX.findAll(cleanPath)) {
                val sFromSe = match.groupValues[1].toIntOrNull()
                val eFromSe = match.groupValues[2].toIntOrNull()
                val sFromX = match.groupValues[3].toIntOrNull()
                val eFromX = match.groupValues[4].toIntOrNull()
                if (sFromX != null && eFromX != null && (sFromX to eFromX) in ASPECT_RATIO_PAIRS) {
                    continue
                }
                val urlSeason: Int? = sFromSe ?: sFromX
                val urlEp = eFromSe ?: eFromX ?: continue
                if (urlEp > 0 && urlEp != targetEpisode) return true
                if (targetSeason >= 0 && urlSeason != null && urlSeason != targetSeason) return true
            }
            return false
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

        // Collect streams incrementally into a synchronized list so a slow/dead mirror NEVER
        // causes withTimeoutOrNull to discard streams already returned by fast balancers!
        val collected = Collections.synchronizedList(mutableListOf<OnlineStreamOption>())
        withTimeoutOrNull(6_000L) {
            val jobs = buildList {
                if (details.imdbId.isNotBlank()) {
                    add(launch {
                        val res = withTimeoutOrNull(4_800L) {
                            fetchMultiAudioEmbedStreams(details, seasonNumber, episodeNumber)
                        }.orEmpty()
                        if (res.isNotEmpty()) collected.addAll(res)
                    })
                }
                add(launch {
                    val res = fetchBwaLiteStreams(details, seasonNumber, episodeNumber)
                    if (res.isNotEmpty()) collected.addAll(res)
                })
                if (details.genres.any { it.contains("Мульт", ignoreCase = true) || it.contains("Аниме", ignoreCase = true) }) {
                    add(launch {
                        val res = withTimeoutOrNull(4_000L) {
                            fetchAniLibertyStreams(details, seasonNumber, episodeNumber)
                        }.orEmpty()
                        if (res.isNotEmpty()) collected.addAll(res)
                    })
                }
            }
            jobs.forEach { it.join() }
        }

        val combined = synchronized(collected) { collected.toList() }
            .sortedByDescending { onlineQualityScore(it.qualityLabel) }

        // Deduplicate identical studio names from same provider while keeping highest quality per (provider, studio)
        val seenStudioProvider = HashSet<String>()
        val deduped = combined.filter { opt ->
            val key = "${opt.providerName}_${opt.studioName}"
            seenStudioProvider.add(key)
        }.distinctBy { it.id }

        if (deduped.isNotEmpty()) {
            val cacheKey = "${details.mediaKey}|S${seasonNumber}E${episodeNumber}"
            synchronized(onlineEpisodeCache) {
                if (onlineEpisodeCache.size >= 30 && !onlineEpisodeCache.containsKey(cacheKey)) {
                    onlineEpisodeCache.keys.firstOrNull()?.let { onlineEpisodeCache.remove(it) }
                }
                onlineEpisodeCache[cacheKey] = System.currentTimeMillis() to deduped
            }
        }

        sortOnlineStreams(deduped, preferredStudio)
    }

    internal fun onlineQualityScore(qualityLabel: String): Int {
        val lower = qualityLabel.lowercase(Locale.ROOT)
        return when {
            lower.contains("4k") || lower.contains("2160") || lower.contains("uhd") -> 2160
            lower.contains("1080") || lower.contains("full hd") -> 1080
            lower.contains("720") || lower.contains("hd") -> 720
            lower.contains("480") -> 480
            lower.contains("360") -> 360
            else -> 600
        }
    }

    internal fun sortOnlineStreams(
        streams: List<OnlineStreamOption>,
        preferredStudio: String
    ): List<OnlineStreamOption> = streams.sortedWith(
        compareBy<OnlineStreamOption> {
            // Clean ad-free versions ALWAYS go first; ad-warned versions stay available at the bottom!
            if (it.hasAdsWarning) 1 else 0
        }.thenByDescending {
            VoiceNormalizer.studioMatchesPreference(it.studioName, preferredStudio)
        }.thenByDescending {
            onlineQualityScore(it.qualityLabel)
        }.thenByDescending {
            // Prefer multi-audio DASH/HLS studio streams so switching voiceovers inside the player is instant (0 ms)
            if (it.allVoicesInStream.size > 1 || it.dashUrl.isNotBlank()) 1 else 0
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
     * Queries embed mirrors concurrently with cancellable OkHttp calls so one stalled mirror never blocks the backup!
     */
    private suspend fun fetchMultiAudioEmbedStreams(
        details: MediaDetails,
        seasonNumber: Int,
        episodeNumber: Int
    ): List<OnlineStreamOption> = coroutineScope {
        val imdb = details.imdbId.trim()
        if (imdb.isEmpty()) return@coroutineScope emptyList()

        val embedMirrors = (LimioRemoteConfig.embedMirrors + EMBED_MIRRORS).distinct()
        val winner = CompletableDeferred<List<OnlineStreamOption>>()
        val remaining = java.util.concurrent.atomic.AtomicInteger(embedMirrors.size)
        val mirrorJobs = embedMirrors.map { mirror ->
            launch {
                val parsed = try {
                    val url = "$mirror/embed/imdb/$imdb"
                    val html = LimioNetwork.getStringCancellable(
                        url,
                        mapOf("Referer" to "$mirror/")
                    )
                    if (!html.isNullOrBlank()) {
                        parseMakePlayerHtml(
                            html = html,
                            origin = mirror,
                            isSeries = details.isSeries,
                            targetSeason = if (details.isSeries) seasonNumber.coerceAtLeast(0) else 1,
                            targetEpisode = episodeNumber.coerceAtLeast(1)
                        )
                    } else emptyList()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    emptyList()
                }
                if (parsed.isNotEmpty()) {
                    LimioLogger.info("SOURCES", "Resolved ${parsed.size} clean studio voices via $mirror for $imdb")
                    winner.complete(parsed)
                } else if (remaining.decrementAndGet() == 0) {
                    winner.complete(emptyList())
                }
            }
        }
        val result = withTimeoutOrNull(4_400L) { winner.await() }.orEmpty()
        // Immediately cancel any slower backup mirror sockets once the winning mirror returned!
        mirrorJobs.forEach { it.cancel() }
        result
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
        val clean = url.replace("\\/", "/").trim()
        if (!clean.startsWith("http://", ignoreCase = true) && !clean.startsWith("https://", ignoreCase = true)) {
            return ""
        }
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
            val seasonsMatch = Regex("""["']?seasons["']?\s*:\s*\[""").find(html)
            if (seasonsMatch != null) {
                val bracketStart = seasonsMatch.range.last
                val seasonsJsonStr = extractBalancedJson(html, bracketStart, '[', ']')
                if (!seasonsJsonStr.isNullOrBlank()) {
                    val seasonsArr = runCatching { JSONArray(seasonsJsonStr) }.getOrNull()
                    if (seasonsArr != null) {
                        var chosenEpObj: JSONObject? = null
                        val earlierEpisodeKeys = HashSet<String>()
                        for (i in 0 until seasonsArr.length()) {
                            val sObj = seasonsArr.optJSONObject(i) ?: continue
                            val sNum = sObj.optCleanString("season").let { s ->
                                s.toIntOrNull() ?: Regex("""(\d+)""").find(s)?.groupValues?.get(1)?.toIntOrNull()
                            } ?: sObj.optInt("season", -1)
                            if (sNum == targetSeason) {
                                val eps = sObj.optJSONArray("episodes") ?: continue
                                for (j in 0 until eps.length()) {
                                    val ep = eps.optJSONObject(j) ?: continue
                                    val epNum = ep.optCleanString("episode").let { e ->
                                        e.toIntOrNull() ?: Regex("""(\d+)""").find(e)?.groupValues?.get(1)?.toIntOrNull()
                                    } ?: ep.optInt("episode", -1)
                                    if (epNum == targetEpisode) {
                                        chosenEpObj = ep
                                    } else if (epNum in 1 until targetEpisode) {
                                        streamIdentityKey(ep.optCleanString("hls")).takeIf { it.isNotBlank() }?.let(earlierEpisodeKeys::add)
                                        streamIdentityKey(ep.optCleanString("dash")).takeIf { it.isNotBlank() }?.let(earlierEpisodeKeys::add)
                                    }
                                }
                            }
                        }
                        if (chosenEpObj != null) {
                            val candHlsKey = streamIdentityKey(chosenEpObj.optCleanString("hls"))
                            val candDashKey = streamIdentityKey(chosenEpObj.optCleanString("dash"))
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
                        val rawName = namesArr.optCleanString(i)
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
        val signedHls = signStreamUrl(node.optCleanString("hls"), sigToken)
        val signedDash = signStreamUrl(node.optCleanString("dash"), sigToken)
        if (signedHls.isBlank() && signedDash.isBlank()) return emptyList()

        val audioObj = node.optJSONObject("audio")
        val namesArr = audioObj?.optJSONArray("names")
        val indexedVoices = mutableListOf<Triple<Int, String, String>>()
        val allSlotLabels = mutableListOf<String>()
        if (namesArr != null) {
            for (i in 0 until namesArr.length()) {
                val raw = namesArr.optCleanString(i)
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
            val rawUrl = cc.optCleanString("url")
            val rawName = cc.optCleanString("name")
            if (rawUrl.isBlank() || rawName.contains("Укр", ignoreCase = true)) continue
            val cleanLabel = when {
                rawName.contains("форс", ignoreCase = true) -> "Русские надписи"
                rawName.contains("Рус", ignoreCase = true) -> "Русские субтитры"
                rawName.contains("Eng", ignoreCase = true) -> "Английские субтитры"
                else -> rawName.substringBefore(" - ").trim()
            }
            val lang = if (rawName.contains("Eng", ignoreCase = true)) "en" else "ru"
            val signedSubUrl = signStreamUrl(rawUrl, sigToken)
            if (signedSubUrl.isNotBlank()) {
                subtitles.add(SubtitleTrackOption(label = cleanLabel, url = signedSubUrl, language = lang))
            }
        }
        return subtitles
    }

    private fun parseCollapsSections(sectionsArr: JSONArray?): List<SkipSegment> {
        if (sectionsArr == null || sectionsArr.length() == 0) return emptyList()
        val list = mutableListOf<SkipSegment>()
        for (i in 0 until sectionsArr.length()) {
            val s = sectionsArr.optJSONObject(i) ?: continue
            val rawType = s.optCleanString("type").ifBlank { s.optCleanString("name") }.lowercase(Locale.ROOT)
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
     * Secondary UHD/1080p online stream contour (supports Russian TNT/Premier/START & foreign series via BWA/Lampac protocol).
     * Uses cancellable HTTP calls and incremental result collection so slow balancers never discard fast ones,
     * and handles both direct `streams` JSON and 2-step Lampac `type: season/episode` + `method: play/call/link` responses.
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
        val tmdbPart = if (details.id > 0) "&id=${details.id}&tmdb_id=${details.id}" else ""
        val eventsUrl =
            "$bwaHost/lite/events?imdb_id=${details.imdbId}$tmdbPart&title=$titleEnc&original_title=$origEnc&year=${details.year}&serial=$serialFlag"
        val rawEvents = withTimeoutOrNull(2_600L) {
            LimioNetwork.getStringCancellable(eventsUrl)
        } ?: return@coroutineScope emptyList()
        val arr = runCatching { JSONArray(rawEvents) }.getOrNull() ?: return@coroutineScope emptyList()

        val excludedBalancers = setOf("uakino", "anilibria", "animevost", "animedia")
        val targetSeason = if (details.isSeries) seasonNumber.coerceAtLeast(0) else 1
        val targetEp = episodeNumber.coerceAtLeast(1)
        val candidateBalancers = mutableListOf<Triple<String, String, Boolean>>()
        for (i in 0 until arr.length()) {
            val b = arr.optJSONObject(i) ?: continue
            val balPath = b.optCleanString("url")
            val balName = b.optCleanString("name", "Резервный поток").ifBlank { "Резервный поток" }
            val isUhd = b.optBoolean("uhd", false)
            if (balPath.isBlank()) continue
            val lowPath = balPath.lowercase(Locale.ROOT)
            if (excludedBalancers.any { lowPath.contains(it) }) continue
            // Kinogo single-step endpoint ignores season/episode on multi-season series and repeats Ep 1
            if (details.isSeries && lowPath.contains("kinogo")) continue
            candidateBalancers.add(Triple(balPath, balName, isUhd))
            if (candidateBalancers.size >= 8) break
        }

        val collected = Collections.synchronizedList(mutableListOf<OnlineStreamOption>())
        withTimeoutOrNull(4_800L) {
            val balJobs = candidateBalancers.map { (balPath, balName, isUhd) ->
                launch {
                    try {
                        withTimeoutOrNull(3_800L) {
                            val fullBase = if (balPath.startsWith("http")) balPath else "$bwaHost$balPath"
                            val sep = if (fullBase.contains("?")) "&" else "?"
                            val queryUrl = buildString {
                                append("${fullBase}${sep}imdb_id=${details.imdbId}$tmdbPart&title=$titleEnc&original_title=$origEnc&year=${details.year}&serial=$serialFlag&rjson=true")
                                if (details.isSeries) {
                                    append("&season=$targetSeason&episode=$targetEp&s=$targetSeason&e=$targetEp")
                                }
                            }
                            val body = LimioNetwork.getStringCancellable(queryUrl) ?: return@withTimeoutOrNull
                            var parsed = parseBwaBalancerResponse(body, balName, isUhd, details.isSeries, targetEp, targetSeason)
                            // Support 2-step Lampac JSON responses (type: "season" -> season link, or type: "episode" -> method: "call"/"link")
                            if (parsed.isEmpty() && details.isSeries) {
                                val followStep1 = extractLampacFollowUrl(body, bwaHost, targetSeason, targetEp)
                                if (followStep1 != null) {
                                    val body2 = LimioNetwork.getStringCancellable(followStep1)
                                    if (!body2.isNullOrBlank()) {
                                        parsed = parseBwaBalancerResponse(body2, balName, isUhd, true, targetEp, targetSeason)
                                        if (parsed.isEmpty()) {
                                            val followStep2 = extractLampacFollowUrl(body2, bwaHost, targetSeason, targetEp)
                                            if (followStep2 != null && followStep2 != followStep1) {
                                                val body3 = LimioNetwork.getStringCancellable(followStep2)
                                                if (!body3.isNullOrBlank()) {
                                                    parsed = parseBwaBalancerResponse(body3, balName, isUhd, true, targetEp, targetSeason)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (parsed.isNotEmpty()) {
                                collected.addAll(parsed)
                            }
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        LimioLogger.warn("AGGREGATOR", "Balancer $balName failed: ${t.message}")
                    }
                }
            }
            balJobs.forEach { it.join() }
        }

        synchronized(collected) { collected.toList() }.distinctBy { it.streamUrl }
    }

    private fun normalizeLampacUrl(rawUrl: String, bwaHost: String): String {
        val clean = rawUrl.replace("\\/", "/").trim()
        if (clean.isBlank()) return ""
        val abs = if (clean.startsWith("http")) clean else "$bwaHost${if (clean.startsWith("/")) "" else "/"}$clean"
        return if (abs.contains("rjson=")) abs else "$abs${if (abs.contains("?")) "&" else "?"}rjson=true"
    }

    private fun extractNumericField(obj: JSONObject, vararg keys: String, allowZero: Boolean = false): Int {
        for (k in keys) {
            if (!obj.has(k)) continue
            val raw = obj.optCleanString(k)
            val parsed = raw.toIntOrNull()
                ?: Regex("""(\d{1,3})""").find(raw)?.groupValues?.get(1)?.toIntOrNull()
                ?: obj.optInt(k, -1)
            if (parsed > 0 || (allowZero && parsed == 0)) return parsed
        }
        return -1
    }

    private fun extractEpisodeFromItem(item: JSONObject): Int {
        val direct = extractNumericField(item, "e", "episode", "ep")
        if (direct > 0) return direct
        val title = item.optCleanString("title").ifBlank { item.optCleanString("name") }
        val epMatch = Regex("""(?:серия|episode|эпизод|ep\.?)\s*0?(\d{1,3})|\b0?(\d{1,3})\s*(?:серия|эпизод)|\bs0?\d{1,2}e0?(\d{1,3})\b""", RegexOption.IGNORE_CASE).find(title)
        return epMatch?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }?.toIntOrNull() ?: -1
    }

    private fun extractSeasonFromItem(item: JSONObject, allowTitleSpecialKeyword: Boolean = true): Int {
        val direct = extractNumericField(item, "s", "season", allowZero = true)
        if (direct >= 0) return direct
        val title = item.optCleanString("title").ifBlank { item.optCleanString("name") }
        val sMatch = Regex("""(?:сезон|season)\s*0*(\d{1,2})|(?<![\p{L}\p{N}])0*(\d{1,2})\s*сезон""", RegexOption.IGNORE_CASE).find(title)
        val fromText = sMatch?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }?.toIntOrNull()
        if (fromText != null) return fromText
        if (Regex("""(?<![\p{L}\p{N}])s00(?:[._\s/\-\]]|e\d)|\[s00\]|(?<![\p{L}\p{N}])00x\d""", RegexOption.IGNORE_CASE).containsMatchIn(title)) {
            return 0
        }
        if (allowTitleSpecialKeyword &&
            Regex("""(?<![\p{L}\p{N}])(?:specials|спецвыпуск[а-я]*|спешл[а-я]*|спэшл[а-я]*|ova|oad)(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE).containsMatchIn(title)
        ) {
            return 0
        }
        return -1
    }

    /**
     * Extracts a follow-up Lampac API URL when a series balancer returns a 2-step `type: "season"`
     * or `type: "episode"` (with `method: "call"` / `"link"`) response instead of direct stream URLs.
     */
    internal fun extractLampacFollowUrl(
        body: String,
        bwaHost: String,
        targetSeason: Int,
        targetEpisode: Int
    ): String? {
        val trimmed = body.trim()
        if (!trimmed.startsWith("{")) return null
        val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
        val type = obj.optCleanString("type").lowercase(Locale.ROOT)
        val dataArr = obj.optJSONArray("data") ?: return null
        if (dataArr.length() == 0) return null

        if (type == "season") {
            for (i in 0 until dataArr.length()) {
                val item = dataArr.optJSONObject(i) ?: continue
                val sNum = extractSeasonFromItem(item)
                val url = item.optCleanString("url").replace("\\/", "/").trim()
                if (sNum == targetSeason && url.isNotBlank()) {
                    return normalizeLampacUrl(url, bwaHost)
                }
            }
            return null
        }

        if (type == "episode" || type == "serial") {
            val topSeason = extractSeasonFromItem(obj)
            for (i in 0 until dataArr.length()) {
                val item = dataArr.optJSONObject(i) ?: continue
                val epNum = extractEpisodeFromItem(item)
                val sNum = extractSeasonFromItem(item, allowTitleSpecialKeyword = topSeason <= 0)
                val effectiveSeason = if (sNum >= 0) sNum else topSeason
                if (epNum != targetEpisode) continue
                if (targetSeason == 0) {
                    if (effectiveSeason != 0) continue
                } else if (targetSeason > 0) {
                    if (effectiveSeason >= 0 && effectiveSeason != targetSeason) continue
                }
                val method = item.optCleanString("method").lowercase(Locale.ROOT)
                val url = item.optCleanString("url").replace("\\/", "/").trim()
                val looksDirectMedia = url.contains(".m3u8", ignoreCase = true) ||
                    url.contains(".mp4", ignoreCase = true) ||
                    url.contains(".mpd", ignoreCase = true)
                if ((method == "call" || method == "link" || (!looksDirectMedia && url.isNotBlank())) && url.isNotBlank()) {
                    return normalizeLampacUrl(url, bwaHost)
                }
            }
        }
        return null
    }

    internal fun parseBwaBalancerResponse(
        body: String,
        balName: String,
        isUhd: Boolean,
        isSeries: Boolean,
        targetEpisode: Int,
        targetSeason: Int = -1
    ): List<OnlineStreamOption> {
        val trimmed = body.trim()
        val out = mutableListOf<OnlineStreamOption>()
        if (trimmed.startsWith("{")) {
            val obj = runCatching { JSONObject(trimmed) }.getOrNull()
            if (obj != null) {
                if (obj.has("error")) return emptyList()
                val topSeason = extractSeasonFromItem(obj)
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
                        val streamUrl = st.optCleanString("url").replace("\\/", "/").trim()
                        if (!streamUrl.startsWith("http")) continue
                        val itemSeason = extractSeasonFromItem(st, allowTitleSpecialKeyword = topSeason <= 0)
                        val effectiveStreamSeason = if (itemSeason >= 0) itemSeason else topSeason
                        if (isSeries && urlContradictsTargetEpisode(streamUrl, targetEpisode, targetSeason)) continue
                        if (isSeries && targetSeason == 0 && effectiveStreamSeason != 0 && !hasExplicitSeasonZeroTag(streamUrl)) continue
                        if (isSeries && targetSeason > 0 && effectiveStreamSeason >= 0 && effectiveStreamSeason != targetSeason) continue
                        val rawQuality = st.optCleanString("quality")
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
                        val rawVoice = st.optCleanString("voice")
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

                // Lampac single-item `call` result: {"method": "play", "url": "...", "quality": {"1080p": "...", ...}}
                if (obj.optCleanString("method").equals("play", ignoreCase = true) &&
                    (obj.has("url") || obj.has("quality"))
                ) {
                    if (isSeries) {
                        val epNum = extractEpisodeFromItem(obj)
                        val sNum = extractSeasonFromItem(obj)
                        if (epNum > 0 && epNum != targetEpisode) return emptyList()
                        if (targetSeason == 0) {
                            val directPlayUrl = obj.optCleanString("url").replace("\\/", "/").trim()
                            val qPlayObj = obj.optJSONObject("quality")
                            val anySeasonZeroUrl = hasExplicitSeasonZeroTag(directPlayUrl) || (qPlayObj != null && run {
                                val keys = qPlayObj.keys()
                                var found = false
                                while (keys.hasNext()) {
                                    if (hasExplicitSeasonZeroTag(qPlayObj.optCleanString(keys.next()).replace("\\/", "/").trim())) {
                                        found = true
                                        break
                                    }
                                }
                                found
                            })
                            if (sNum > 0 || (sNum != 0 && !anySeasonZeroUrl)) return emptyList()
                        } else if (targetSeason > 0 && sNum >= 0 && sNum != targetSeason) {
                            return emptyList()
                        }
                    }
                    val activeVoice = obj.optCleanString("translate").ifBlank { obj.optCleanString("voice") }
                    val parsedSingle = extractLampacPlayItem(obj, balName, isUhd, isSeries, targetEpisode, targetSeason, activeVoice)
                    if (parsedSingle != null) return listOf(parsedSingle)
                    return emptyList()
                }

                // Lampac `rjson=true` structured container: {"type": "episode"|"movie"|"season", "voice": [...], "data": [...]}
                val lampacType = obj.optCleanString("type").lowercase(Locale.ROOT)
                val dataArr = obj.optJSONArray("data")
                if (dataArr != null) {
                    if (lampacType == "season") return emptyList()
                    var activeVoice = ""
                    val voiceArr = obj.optJSONArray("voice")
                    if (voiceArr != null) {
                        for (vIdx in 0 until voiceArr.length()) {
                            val vObj = voiceArr.optJSONObject(vIdx) ?: continue
                            if (vObj.optBoolean("active", false)) {
                                activeVoice = vObj.optCleanString("name").ifBlank { vObj.optCleanString("title") }
                                break
                            }
                        }
                    }
                    // Collect canonical keys of earlier episodes (1..targetEpisode-1) to reject cloned placeholders!
                    val earlierEpisodeKeys = HashSet<String>()
                    val isEpisodeList = isSeries || lampacType == "episode" || lampacType == "serial"
                    if (isEpisodeList && targetEpisode > 1) {
                        for (i in 0 until dataArr.length()) {
                            val item = dataArr.optJSONObject(i) ?: continue
                            val epNum = extractEpisodeFromItem(item)
                            val sNum = extractSeasonFromItem(item, allowTitleSpecialKeyword = topSeason <= 0)
                            val effectiveSeason = if (sNum >= 0) sNum else topSeason
                            val seasonCompatible = if (targetSeason == 0) {
                                effectiveSeason == 0
                            } else {
                                targetSeason < 0 || effectiveSeason < 0 || effectiveSeason == targetSeason
                            }
                            if (epNum in 1 until targetEpisode && seasonCompatible) {
                                val u = item.optCleanString("url").replace("\\/", "/").trim()
                                streamIdentityKey(u).takeIf { it.isNotBlank() }?.let(earlierEpisodeKeys::add)
                                val qObj = item.optJSONObject("quality")
                                if (qObj != null) {
                                    val qKeys = qObj.keys()
                                    while (qKeys.hasNext()) {
                                        val qUrl = qObj.optCleanString(qKeys.next()).replace("\\/", "/").trim()
                                        streamIdentityKey(qUrl).takeIf { it.isNotBlank() }?.let(earlierEpisodeKeys::add)
                                    }
                                }
                            }
                        }
                    }
                    val bestByVoice = LinkedHashMap<String, Pair<Int, OnlineStreamOption>>()
                    for (i in 0 until dataArr.length()) {
                        val item = dataArr.optJSONObject(i) ?: continue
                        if (isEpisodeList) {
                            val epNum = extractEpisodeFromItem(item)
                            val sNum = extractSeasonFromItem(item, allowTitleSpecialKeyword = topSeason <= 0)
                            val effectiveSeason = if (sNum >= 0) sNum else topSeason
                            if (epNum <= 0 || epNum != targetEpisode) continue
                            if (targetSeason == 0) {
                                if (effectiveSeason != 0) continue
                            } else if (targetSeason > 0) {
                                if (effectiveSeason >= 0 && effectiveSeason != targetSeason) continue
                            }
                        }
                        val opt = extractLampacPlayItem(item, balName, isUhd, isSeries, targetEpisode, targetSeason, activeVoice) ?: continue
                        val candKey = streamIdentityKey(opt.streamUrl)
                        if (isEpisodeList && candKey.isNotBlank() && candKey in earlierEpisodeKeys) {
                            LimioLogger.warn("AGGREGATOR", "Rejected cloned Lampac placeholder for S${targetSeason}E${targetEpisode} ($balName)")
                            continue
                        }
                        val qNum = onlineQualityScore(opt.qualityLabel)
                        val prev = bestByVoice[opt.studioName]
                        if (prev == null || qNum > prev.first) {
                            bestByVoice[opt.studioName] = qNum to opt
                        }
                    }
                    // NEVER fall through to blind regex on structured Lampac JSON (would mistakenly grab Ep 1!)
                    return bestByVoice.values.map { it.second }
                }
                if (isSeries && ((targetSeason > 0 && topSeason >= 0 && topSeason != targetSeason) || (targetSeason == 0 && topSeason > 0))) {
                    return emptyList()
                }
            }
        }

        val hlsMatches = Regex("""https?://[^\s"'<>\\]+(?:\.m3u8|\.mp4)[^\s"'<>\\]*""").findAll(body)
            .map { it.value.replace("\\/", "/") }
            .filter { url ->
                if (!isSeries) {
                    true
                } else if (targetEpisode > 1 || targetSeason == 0 || targetSeason > 1) {
                    hasExplicitEpisodeTag(url) &&
                        !urlContradictsTargetEpisode(url, targetEpisode, targetSeason)
                } else {
                    !urlContradictsTargetEpisode(url, targetEpisode, targetSeason)
                }
            }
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

    private fun extractLampacPlayItem(
        item: JSONObject,
        balName: String,
        isUhd: Boolean,
        isSeries: Boolean,
        targetEpisode: Int,
        targetSeason: Int,
        fallbackVoice: String
    ): OnlineStreamOption? {
        val method = item.optCleanString("method").lowercase(Locale.ROOT)
        if (method == "call" || method == "link") return null

        var bestUrl = ""
        var bestQNum = 0
        val qObj = item.optJSONObject("quality")
        if (qObj != null) {
            val keys = qObj.keys()
            while (keys.hasNext()) {
                val qKey = keys.next()
                val candUrl = qObj.optCleanString(qKey).replace("\\/", "/").trim()
                if (!candUrl.startsWith("http")) continue
                if (isSeries && urlContradictsTargetEpisode(candUrl, targetEpisode, targetSeason)) continue
                val qNum = Regex("""(\d{3,4})""").find(qKey)?.groupValues?.get(1)?.toIntOrNull()
                    ?: when {
                        candUrl.contains("2160") || isUhd -> 2160
                        candUrl.contains("1080") -> 1080
                        candUrl.contains("720") -> 720
                        else -> 720
                    }
                if (qNum > bestQNum || bestUrl.isBlank()) {
                    bestQNum = qNum
                    bestUrl = candUrl
                }
            }
        }
        if (bestUrl.isBlank()) {
            val directUrl = item.optCleanString("url").replace("\\/", "/").trim()
            val looksMedia = directUrl.startsWith("http") && (
                method == "play" ||
                    directUrl.contains(".m3u8", ignoreCase = true) ||
                    directUrl.contains(".mp4", ignoreCase = true) ||
                    directUrl.contains(".mpd", ignoreCase = true)
                )
            if (looksMedia && !(isSeries && urlContradictsTargetEpisode(directUrl, targetEpisode, targetSeason))) {
                bestUrl = directUrl
                val maxQ = item.optCleanString("maxquality")
                bestQNum = Regex("""(\d{3,4})""").find(maxQ)?.groupValues?.get(1)?.toIntOrNull()
                    ?: when {
                        bestUrl.contains("2160") || isUhd -> 2160
                        bestUrl.contains("1080") -> 1080
                        bestUrl.contains("720") -> 720
                        else -> 720
                    }
            }
        }
        if (bestUrl.isBlank()) return null

        val rawVoice = item.optCleanString("translate")
            .ifBlank { item.optCleanString("voice") }
            .ifBlank { fallbackVoice }
        val cleanVoice = when {
            rawVoice.isBlank() || rawVoice.equals("оригинальный", ignoreCase = true) || rawVoice.equals("оригинал", ignoreCase = true) ->
                "Оригинал / Русская дорожка ($balName)"
            VoiceNormalizer.isJunkVoiceTrack(rawVoice) -> return null
            else -> "${VoiceNormalizer.normalizeStudioName(rawVoice)} ($balName)"
        }
        val qLabel = when {
            bestQNum >= 2000 -> "Ультра 4K"
            bestQNum >= 1000 -> "Full HD 1080p"
            bestQNum >= 700 -> "HD 720p"
            bestQNum > 0 -> "SD ${bestQNum}p"
            else -> "Высокое HD"
        }
        val warn = VoiceNormalizer.detectContentWarning("$balName $rawVoice $bestUrl")
        return OnlineStreamOption(
            id = "bwa_${balName}_${cleanVoice.hashCode()}_$bestQNum",
            providerName = balName,
            studioName = cleanVoice,
            qualityLabel = qLabel,
            audioFormatLabel = if (bestQNum >= 1080) "Чистый звук · Full HD" else "Чистый стереозвук",
            streamUrl = bestUrl,
            hasAdsWarning = warn.isNotEmpty(),
            warningLabel = warn
        )
    }

    /**
     * Direct AniLiberty 1080p ad-free HLS streams + exact opening/ending timestamps for Anime!
     */
    internal fun selectAniLibertyReleaseId(
        arr: JSONArray,
        details: MediaDetails,
        seasonNumber: Int
    ): Int {
        if (arr.length() == 0) return 0
        val rawWords = listOf(details.title, details.originalTitle)
            .flatMap { it.lowercase(Locale.ROOT).split(Regex("""[^\p{L}\p{N}]+""")) }
            .filter { it.length >= 3 }
            .distinct()
        val significantWords = rawWords
            .filterNot { it in ANIME_MATCH_STOPWORDS }
            .ifEmpty { rawWords }
        if (significantWords.isEmpty()) return 0

        val specialsMarkerRegex = Regex(
            """(?<![\p{L}\p{N}])(?:ova|oad|ona|specials|special(?=[._\s-]*#?\d)|спецвыпуск[а-я]*|спешл[а-я]*|спэшл[а-я]*)(?![\p{L}\p{N}])""",
            RegexOption.IGNORE_CASE
        )
        val seriesTitleHasSpecialMarker = specialsMarkerRegex.containsMatchIn(details.title) ||
            specialsMarkerRegex.containsMatchIn(details.originalTitle)
        val seasonRegex = if (details.isSeries && seasonNumber > 1) {
            Regex(
                """(?:сезон|season|тв|tv|part|часть)\s*[-:]?\s*0?$seasonNumber\b|\b0?$seasonNumber\s*(?:сезон|season)\b|(?:^|\s)$seasonNumber$""",
                RegexOption.IGNORE_CASE
            )
        } else {
            null
        }
        val laterSeasonRegex = if (details.isSeries && seasonNumber == 1) {
            Regex(
                """(?:сезон|season|тв|tv|part|часть)\s*[-:]?\s*(?:0?[2-9]|[1-9]\d)\b|\b(?:0?[2-9]|[1-9]\d)\s*(?:сезон|season)\b""",
                RegexOption.IGNORE_CASE
            )
        } else {
            null
        }

        val limit = minOf(arr.length(), 8)
        for (i in 0 until limit) {
            val item = arr.optJSONObject(i) ?: continue
            val releaseId = item.optInt("id", 0)
            if (releaseId <= 0) continue
            val nameObj = item.optJSONObject("name")
            val candidates = listOf(
                nameObj?.optCleanString("main").orEmpty(),
                nameObj?.optCleanString("english").orEmpty(),
                item.optCleanString("alias"),
                item.optCleanString("title")
            ).filter { it.isNotBlank() }
            if (candidates.isEmpty()) continue

            val candidateText = candidates.joinToString(" ").lowercase(Locale.ROOT)
            val candidateWords = candidateText.split(Regex("""[^\p{L}\p{N}]+"""))
                .filter { it.isNotBlank() }
                .toSet()
            val titleMatched = significantWords.any { w ->
                w in candidateWords || (w.length >= 5 && candidateText.contains(w))
            }
            if (!titleMatched) continue

            if (details.isSeries && seasonNumber == 0) {
                if (candidates.none { specialsMarkerRegex.containsMatchIn(it) }) continue
            } else if (details.isSeries && seasonNumber > 0 && !seriesTitleHasSpecialMarker) {
                if (candidates.any { specialsMarkerRegex.containsMatchIn(it) }) continue
            }
            if (seasonRegex != null && candidates.none { seasonRegex.containsMatchIn(it) }) {
                continue
            }
            if (laterSeasonRegex != null && candidates.any { laterSeasonRegex.containsMatchIn(it) }) {
                continue
            }
            return releaseId
        }
        return 0
    }

    private suspend fun fetchAniLibertyStreams(
        details: MediaDetails,
        seasonNumber: Int,
        episodeNumber: Int
    ): List<OnlineStreamOption> {
        val searchTitle = details.title.ifBlank { details.originalTitle }.trim()
        if (searchTitle.isBlank()) return emptyList()
        val q = URLEncoder.encode(searchTitle, "UTF-8")
        val raw = LimioNetwork.getStringCancellable("https://aniliberty.top/api/v1/app/search/releases?query=$q")
            ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val releaseId = selectAniLibertyReleaseId(arr, details, seasonNumber)
        if (releaseId <= 0) return emptyList()

        val relRaw = LimioNetwork.getStringCancellable("https://aniliberty.top/api/v1/anime/releases/$releaseId")
            ?: return emptyList()
        val relObj = runCatching { JSONObject(relRaw) }.getOrNull() ?: return emptyList()
        val eps = relObj.optJSONArray("episodes") ?: return emptyList()
        val targetEp = episodeNumber.coerceAtLeast(1)
        for (i in 0 until eps.length()) {
            val ep = eps.optJSONObject(i) ?: continue
            val ord = ep.optDouble("ordinal", (i + 1).toDouble()).toInt()
            if (ord == targetEp || (!details.isSeries && i == 0)) {
                val hls1080 = ep.optCleanString("hls_1080")
                    .takeIf { it.startsWith("http") }
                    .orEmpty()
                val hls720 = ep.optCleanString("hls_720")
                    .takeIf { it.startsWith("http") }
                    .orEmpty()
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

        val candidates = byHash.values.distinctBy { it.id }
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

    internal suspend fun querySingleIndexer(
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
        val raw = LimioNetwork.getStringCancellable(url) ?: return emptyList()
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
        val specialsTitleRegex = Regex(
            """(?:(?<![\p{L}\p{N}])s00(?:[._\s/\-\]]|e\d)|\[s00\]|(?<![\p{L}\p{N}])00x\d|(?<![\p{L}\p{N}])season[._\s-]*0+(?!\d)|(?<![\p{L}\p{N}])сезон[._\s-]*0+(?!\d)|(?<![\p{L}\p{N}])(?:specials|special(?=[._\s-]*#?\d)|спецвыпуск[а-я]*|спешл[а-я]*|спэшл[а-я]*|ova|oad|ona)(?![\p{L}\p{N}]))""",
            RegexOption.IGNORE_CASE
        )
        val dedicatedBonusOnlyRegex = Regex(
            """(?:(?<![\p{L}\p{N}])s00(?:[._\s/\-\]]|e\d)|\[s00\]|(?<![\p{L}\p{N}])00x\d|(?<![\p{L}\p{N}])season[._\s-]*0+(?!\d)|(?<![\p{L}\p{N}])сезон[._\s-]*0+(?!\d)|(?<![\p{L}\p{N}])(?:specials|special(?=[._\s-]*#?\d)|спецвыпуск[а-я]*|спешл[а-я]*|спэшл[а-я]*|ova|oad)(?![\p{L}\p{N}]))""",
            RegexOption.IGNORE_CASE
        )
        val seriesTitleHasSpecialMarker = dedicatedBonusOnlyRegex.containsMatchIn(details.title) ||
            dedicatedBonusOnlyRegex.containsMatchIn(details.originalTitle)
        val out = mutableListOf<TorrentReleaseOption>()

        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val trackerName = o.optCleanString("tracker").lowercase(Locale.ROOT)
            if (trackerName in EXCLUDED_UKR_TRACKERS) continue

            val magnet = o.optCleanString("magnet")
            if (!magnet.startsWith("magnet:?")) continue

            val rawTitle = o.optCleanString("title")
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
                    val sn = sArr.optInt(j, -1)
                    if (sn >= 0) seasons.add(sn)
                }
            }
            if (details.isSeries && seasonNumber == 0) {
                val hasSpecialsMarker = seasons.contains(0) || specialsTitleRegex.containsMatchIn(rawTitle)
                val isSingleRegularSeasonOnly = seasons.size == 1 && seasons.first() > 0
                val hasExplicitSingleSeasonTitle = seasons.isEmpty() &&
                    Regex("""(?:сезон|season|\bs)\s*0*[1-9]\d*(?!\s*[-–—]\s*\d)""", RegexOption.IGNORE_CASE).containsMatchIn(rawTitle)
                if (!hasSpecialsMarker && (isSingleRegularSeasonOnly || hasExplicitSingleSeasonTitle)) {
                    continue
                }
            } else if (details.isSeries && seasonNumber > 0 && seasons.isNotEmpty() && !seasons.contains(seasonNumber)) {
                val rangeMatch = Regex("""(?:сезон|season|s)\s*0?(\d+)\s*[-–]\s*0?(\d+)""", RegexOption.IGNORE_CASE).find(rawTitle)
                val inRange = if (rangeMatch != null) {
                    val a = rangeMatch.groupValues[1].toIntOrNull() ?: 0
                    val b = rangeMatch.groupValues[2].toIntOrNull() ?: 0
                    seasonNumber in a..b
                } else false
                if (!inRange) continue
            } else if (details.isSeries && seasonNumber > 0 && seasons.isEmpty() && !seriesTitleHasSpecialMarker && dedicatedBonusOnlyRegex.containsMatchIn(rawTitle)) {
                val rangeMatch = Regex("""(?:сезон|season|s)\s*0?(\d+)\s*[-–]\s*0?(\d+)""", RegexOption.IGNORE_CASE).find(rawTitle)
                val inRange = if (rangeMatch != null) {
                    val a = rangeMatch.groupValues[1].toIntOrNull() ?: 0
                    val b = rangeMatch.groupValues[2].toIntOrNull() ?: 0
                    seasonNumber in a..b
                } else false
                val explicitRegSeason = Regex(
                    """(?:(?:сезон|season|\bs)\s*0*${seasonNumber}(?!\d)|(?<![\p{L}\p{N}])0*${seasonNumber}(?:-?й)?\s*(?:сезон|season)\b)(?!\s*(?:ova|oad|specials|special(?=[._\s-]*#?\d)|спецвыпуск|спешл|спэшл))""",
                    RegexOption.IGNORE_CASE
                ).containsMatchIn(rawTitle)
                if (!inRange && !explicitRegSeason) continue
            }

            val rawVoices = mutableListOf<String>()
            val vArr = o.optJSONArray("voices")
            if (vArr != null) {
                for (j in 0 until vArr.length()) {
                    val v = vArr.optCleanString(j)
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
            val rawVType = o.optCleanString("videotype", "sdr").ifBlank { "sdr" }.lowercase(Locale.ROOT)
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
            val sizeLabel = formatBytesHuman(sizeBytes, o.optCleanString("sizeName"))
            val seeds = o.optInt("sid", 0)
            val peers = o.optInt("pir", 0)
            if (seeds <= 0) continue

            out.add(
                TorrentReleaseOption(
                    id = extractInfoHashKey(magnet).ifBlank { "${trackerName}_${rawTitle.hashCode().toUInt().toString(16)}_$i" },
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
