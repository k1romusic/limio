package com.k1romusic.limio.data

import com.k1romusic.limio.model.TvChannel
import com.k1romusic.limio.model.TvProgramItem
import com.k1romusic.limio.network.LimioNetwork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.BufferedInputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/**
 * Multi-Mirror Russian IPTV & Streaming XMLTV EPG Repository:
 * - Aggregates actively maintained Russian playlists (ngrch + zabava-ef + iptv-org)
 * - Strips dead/geo-blocked/info/time-shift spam and pools backup mirrors per canonical Russian channel
 * - Parses #EXTVLCOPT User-Agent & Referer headers per stream URL
 * - Fast parallel pre-play health probe promotes the first live working mirror before playback
 */
class IptvRepository {

    companion object {
        private val PLAYLIST_URLS = listOf(
            "https://ngrch.github.io/iptv/ru.m3u",
            "https://raw.githubusercontent.com/CrocoUser/zabava-project/main/zabava-ef.m3u",
            "https://iptv-org.github.io/iptv/countries/ru.m3u"
        )
        private val EPG_URLS = listOf(
            "https://iptvx.one/EPG_LITE",
            "https://epg.pw/xmltv/epg_RU.xml.gz"
        )
        private val TVG_LOGO_REGEX = Regex("""tvg-logo="([^"]*)"""")
        private val TVG_ID_REGEX = Regex("""tvg-id="([^"]*)"""")
        private val GROUP_TITLE_REGEX = Regex("""group-title="([^"]*)"""")
        private val RES_TAG_REGEX = Regex("""\s*\(\d+p\)""", RegexOption.IGNORE_CASE)
        private val BRACKET_TAG_REGEX = Regex("""\s*\[[^\]]*]""")
        private val TIMESHIFT_REGEX = Regex("""(?:\s*\(?[+\-]\d+\)?|\s+МСК[+\-]\d+)$""", RegexOption.IGNORE_CASE)
        private val HD_SUFFIX_REGEX = Regex("""\s+(?:HD|SD|FHD|4K|UHD)$""", RegexOption.IGNORE_CASE)

        // Official Russian 1st & 2nd multiplex priority order so main federal channels always sit at the top
        private val FEDERAL_PRIORITY = listOf(
            "первый канал",
            "россия 1",
            "матч тв",
            "нтв",
            "пятый канал",
            "россия к",
            "россия 24",
            "карусель",
            "отр",
            "тв центр",
            "рен тв",
            "спас",
            "стс",
            "домашний",
            "тв-3",
            "пятница!",
            "звезда",
            "мир",
            "тнт",
            "муз-тв",
            "2x2",
            "стс love",
            "че!",
            "ю",
            "суббота!",
            "солнце",
            "тнт4"
        )

        private val CANONICAL_ALIASES = mapOf(
            "первый" to "Первый канал",
            "первый канал" to "Первый канал",
            "channel one" to "Первый канал",
            "1 канал" to "Первый канал",
            "россия 1" to "Россия 1",
            "россия-1" to "Россия 1",
            "russia-1" to "Россия 1",
            "russia 1" to "Россия 1",
            "матч!" to "Матч ТВ",
            "матч тв" to "Матч ТВ",
            "match tv" to "Матч ТВ",
            "нтв" to "НТВ",
            "ntv" to "НТВ",
            "пятый канал" to "Пятый канал",
            "5 канал" to "Пятый канал",
            "россия к" to "Россия К",
            "россия-к" to "Россия К",
            "россия культура" to "Россия К",
            "культура" to "Россия К",
            "россия 24" to "Россия 24",
            "россия-24" to "Россия 24",
            "russia 24" to "Россия 24",
            "карусель" to "Карусель",
            "отр" to "ОТР",
            "твц" to "ТВ Центр",
            "тв центр" to "ТВ Центр",
            "рен тв" to "РЕН ТВ",
            "рен" to "РЕН ТВ",
            "ren tv" to "РЕН ТВ",
            "спас" to "Спас",
            "стс" to "СТС",
            "sts" to "СТС",
            "домашний" to "Домашний",
            "тв-3" to "ТВ-3",
            "тв3" to "ТВ-3",
            "tv-3" to "ТВ-3",
            "пятница" to "Пятница!",
            "пятница!" to "Пятница!",
            "звезда" to "Звезда",
            "мир" to "МИР",
            "тнт" to "ТНТ",
            "tnt" to "ТНТ",
            "муз-тв" to "МУЗ-ТВ",
            "муз тв" to "МУЗ-ТВ",
            "2х2" to "2x2",
            "2x2" to "2x2",
            "стс kids" to "СТС Kids",
            "стс love" to "СТС Love",
            "че" to "Че!",
            "че!" to "Че!",
            "суббота" to "Суббота!",
            "суббота!" to "Суббота!",
            "тнт4" to "ТНТ4",
            "тнт 4" to "ТНТ4"
        )

        internal fun wrapGzipIfMagicPresent(rawStream: InputStream): InputStream {
            val buffered = BufferedInputStream(rawStream, 16 * 1024)
            buffered.mark(4)
            val b0 = buffered.read()
            val b1 = buffered.read()
            buffered.reset()
            return if (b0 == 0x1f && b1 == 0x8b) {
                GZIPInputStream(buffered, 16 * 1024)
            } else {
                buffered
            }
        }
    }

    @Volatile
    private var cachedChannels: List<TvChannel>? = null

    private val probeClient by lazy {
        LimioNetwork.streamHttpClient.newBuilder()
            .connectTimeout(2_000, TimeUnit.MILLISECONDS)
            .readTimeout(2_200, TimeUnit.MILLISECONDS)
            .followRedirects(true)
            .build()
    }

    suspend fun loadChannelsFastOnly(forceRefresh: Boolean = false): List<TvChannel> = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            cachedChannels?.let { return@withContext it }
        }
        val rawPlaylists = coroutineScope {
            PLAYLIST_URLS.map { url ->
                async {
                    withTimeoutOrNull(6_500L) { LimioNetwork.getStringCancellable(url) }.orEmpty()
                }
            }.awaitAll().filter { it.isNotBlank() }
        }
        val parsed = if (rawPlaylists.isNotEmpty()) parseAndMergePlaylists(rawPlaylists) else emptyList()
        if (parsed.isNotEmpty()) {
            cachedChannels = parsed
        }
        parsed
    }

    suspend fun enrichWithEpg(baseChannels: List<TvChannel>): List<TvChannel> = withContext(Dispatchers.IO) {
        if (baseChannels.isEmpty()) return@withContext emptyList()
        val wantedIds = baseChannels.mapNotNull { it.epgId.takeIf { id -> id.isNotBlank() } }.toSet()
        if (wantedIds.isEmpty()) return@withContext baseChannels
        val epgMap = fetchCurrentAndNextEpg(wantedIds)
        if (epgMap.isEmpty()) return@withContext baseChannels
        val enriched = baseChannels.map { ch ->
            val pair = epgMap[ch.epgId]
            if (pair != null) ch.copy(currentProgram = pair.first, nextProgram = pair.second) else ch
        }
        cachedChannels = enriched
        enriched
    }

    suspend fun loadChannelsWithEpg(forceRefresh: Boolean = false): List<TvChannel> = withContext(Dispatchers.IO) {
        val base = loadChannelsFastOnly(forceRefresh)
        if (base.isEmpty()) return@withContext emptyList()
        enrichWithEpg(base)
    }

    /**
     * Quickly probes up to 4 mirror streams in parallel (2.2s budget) so playback starts on a
     * verified live mirror rather than stalling on a dead or geo-blocked stub stream.
     */
    suspend fun resolveOrderedStreams(channel: TvChannel): List<String> = withContext(Dispatchers.IO) {
        val urls = channel.streamUrls
        if (urls.size <= 1) return@withContext urls
        val candidates = urls.take(4)
        val probeResults = coroutineScope {
            candidates.mapIndexed { idx, url ->
                async {
                    val startNs = System.nanoTime()
                    val ok = probeStreamAlive(url, channel.streamHeaders[url].orEmpty())
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                    Triple(url, ok, if (ok) elapsedMs + idx * 40L else Long.MAX_VALUE)
                }
            }.awaitAll()
        }
        val healthy = probeResults.filter { it.second }.sortedBy { it.third }.map { it.first }
        val rest = urls.filterNot { it in healthy }
        (healthy + rest).distinct()
    }

    private suspend fun probeStreamAlive(url: String, headers: Map<String, String>): Boolean {
        return try {
            currentCoroutineContext().ensureActive()
            val reqBuilder = Request.Builder().url(url).get()
            headers.forEach { (k, v) -> reqBuilder.header(k, v) }
            if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                reqBuilder.header("User-Agent", defaultUserAgentFor(url))
            }
            LimioNetwork.executeStreamingCancellable(probeClient, reqBuilder.build()) { resp ->
                if (!resp.isSuccessful) return@executeStreamingCancellable false
                val finalUrl = resp.request.url.toString().lowercase(Locale.ROOT)
                if (finalUrl.contains("rtk_block") || finalUrl.contains("zastavka") || finalUrl.contains("/block")) {
                    return@executeStreamingCancellable false
                }
                val contentType = resp.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
                if (contentType.contains("text/html")) return@executeStreamingCancellable false
                val body = resp.body ?: return@executeStreamingCancellable false
                val buf = ByteArray(512)
                val read = body.byteStream().read(buf)
                if (read <= 0) return@executeStreamingCancellable false
                val head = String(buf, 0, read, Charsets.UTF_8)
                val isHls = head.contains("#EXTM3U")
                val isBinaryVideo = contentType.contains("mpegurl") ||
                    contentType.contains("video/") ||
                    contentType.contains("mp2t") ||
                    contentType.contains("octet-stream")
                val isBlockStub = head.contains("rtk_block", ignoreCase = true)
                (isHls || isBinaryVideo) && !isBlockStub
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        }
    }

    internal fun parseAndMergePlaylists(rawPlaylists: List<String>): List<TvChannel> {
        val grouped = LinkedHashMap<String, MutableChannelBuilder>()
        for (m3u in rawPlaylists) {
            parseSingleM3uInto(m3u, grouped)
        }
        return grouped.values
            .map { it.build() }
            .filter { it.streamUrls.isNotEmpty() }
            .sortedWith(
                compareBy<TvChannel> { ch ->
                    val idx = FEDERAL_PRIORITY.indexOf(ch.name.lowercase(Locale.ROOT))
                    if (idx >= 0) idx else 1_000
                }.thenBy { ch ->
                    when (ch.category) {
                        "Основные" -> 0
                        "Кино и Сериалы" -> 1
                        "Развлекательные" -> 2
                        "Спорт" -> 3
                        "Детские" -> 4
                        "Познавательные" -> 5
                        "Новости" -> 6
                        "Музыка" -> 7
                        else -> 8
                    }
                }.thenByDescending { it.streamUrls.size }
                    .thenBy { it.name.lowercase(Locale.ROOT) }
            )
            .take(150)
    }

    private class MutableChannelBuilder(
        val id: String,
        var name: String,
        var category: String,
        var logoUrl: String,
        var epgId: String
    ) {
        val streamUrls = ArrayList<String>()
        val streamHeaders = LinkedHashMap<String, Map<String, String>>()

        fun addStream(url: String, headers: Map<String, String>) {
            if (url !in streamUrls && streamUrls.size < 6) {
                streamUrls.add(url)
                if (headers.isNotEmpty()) {
                    streamHeaders[url] = headers
                }
            }
        }

        fun build() = TvChannel(
            id = id,
            name = name,
            category = category,
            logoUrl = logoUrl,
            streamUrls = streamUrls.toList(),
            epgId = epgId,
            streamHeaders = streamHeaders.toMap()
        )
    }

    private fun parseSingleM3uInto(m3u: String, grouped: LinkedHashMap<String, MutableChannelBuilder>) {
        var pendingName = ""
        var pendingLogo = ""
        var pendingGroup = "Основные"
        var pendingTvgId = ""
        var pendingSkip = false
        var pendingUa = ""
        var pendingReferer = ""

        for (rawLine in m3u.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                pendingUa = ""
                pendingReferer = ""
                val rawGroup = GROUP_TITLE_REGEX.find(line)?.groupValues?.get(1).orEmpty()
                val rawTitle = line.substringAfterLast(',').trim()
                val lowerRawTitle = rawTitle.lowercase(Locale.ROOT)
                val lowerRawGroup = rawGroup.lowercase(Locale.ROOT)

                // Drop geo-blocked, offline/non-24/7, promo/info stubs, regional town spam, religious spam, and +1..+9 time-shifts
                pendingSkip = lowerRawTitle.contains("[geo-blocked]") ||
                    lowerRawTitle.contains("[not 24/7]") ||
                    lowerRawTitle.contains("инфоканал") ||
                    lowerRawTitle.contains("обновление:") ||
                    lowerRawTitle.contains("android tv") ||
                    lowerRawTitle.contains("посмотри!!!") ||
                    lowerRawGroup.contains("info") ||
                    lowerRawGroup.contains("test") ||
                    lowerRawGroup.contains("региональ") ||
                    lowerRawGroup.contains("религиоз") ||
                    lowerRawGroup.contains("religious") ||
                    lowerRawGroup.contains("shop") ||
                    TIMESHIFT_REGEX.containsMatchIn(rawTitle)

                if (pendingSkip) {
                    pendingName = ""
                    continue
                }

                pendingLogo = TVG_LOGO_REGEX.find(line)?.groupValues?.get(1).orEmpty()
                pendingTvgId = TVG_ID_REGEX.find(line)?.groupValues?.get(1).orEmpty()
                pendingGroup = translateCategory(rawGroup)
                val cleaned = rawTitle
                    .replace(RES_TAG_REGEX, "")
                    .replace(BRACKET_TAG_REGEX, "")
                    .replace(HD_SUFFIX_REGEX, "")
                    .trim()
                pendingName = canonicalizeChannelName(cleaned)
            } else if (line.startsWith("#EXTVLCOPT:", ignoreCase = true)) {
                val opt = line.substringAfter(':', "").trim()
                when {
                    opt.startsWith("http-user-agent=", ignoreCase = true) ->
                        pendingUa = opt.substringAfter('=').trim()
                    opt.startsWith("http-referrer=", ignoreCase = true) ||
                        opt.startsWith("http-referer=", ignoreCase = true) ->
                        pendingReferer = opt.substringAfter('=').trim()
                }
            } else if (!line.startsWith("#") && (line.startsWith("http://") || line.startsWith("https://"))) {
                if (!pendingSkip && pendingName.isNotBlank()) {
                    val lowerUrl = line.lowercase(Locale.ROOT)
                    if (!lowerUrl.contains("infokanal") && !lowerUrl.contains("zastavka") && !lowerUrl.contains("/intro/")) {
                        val key = pendingName.lowercase(Locale.ROOT)
                        val headers = buildMap {
                            val ua = pendingUa.ifBlank { defaultUserAgentFor(line) }
                            if (ua.isNotBlank()) put("User-Agent", ua)
                            if (pendingReferer.isNotBlank()) put("Referer", pendingReferer)
                        }
                        val existing = grouped[key]
                        if (existing == null) {
                            val isFederal = key in FEDERAL_PRIORITY
                            val resolvedCategory = if (isFederal && pendingGroup == "Эфирные") "Основные" else pendingGroup
                            grouped[key] = MutableChannelBuilder(
                                id = key,
                                name = pendingName,
                                category = resolvedCategory,
                                logoUrl = pendingLogo,
                                epgId = pendingTvgId
                            ).apply { addStream(line, headers) }
                        } else {
                            if (existing.logoUrl.isBlank() && pendingLogo.isNotBlank()) {
                                existing.logoUrl = pendingLogo
                            }
                            if (existing.epgId.isBlank() && pendingTvgId.isNotBlank()) {
                                existing.epgId = pendingTvgId
                            }
                            existing.addStream(line, headers)
                        }
                    }
                }
                pendingName = ""
                pendingSkip = false
                pendingUa = ""
                pendingReferer = ""
            }
        }
    }

    private fun canonicalizeChannelName(cleaned: String): String {
        val lower = cleaned.lowercase(Locale.ROOT)
        return CANONICAL_ALIASES[lower] ?: cleaned
    }

    private fun defaultUserAgentFor(url: String): String {
        val lower = url.lowercase(Locale.ROOT)
        return when {
            lower.contains("cdn.ngenix.net") || lower.contains("zabava") -> "HlsWinkPlayer"
            else -> "Mozilla/5.0 (Linux; Android 12; SmartTV) AppleWebKit/537.36 Chrome/124.0.0.0 Safari/537.36"
        }
    }

    private fun translateCategory(raw: String): String {
        val lower = raw.lowercase(Locale.ROOT)
        return when {
            lower.contains("основн") || lower.contains("федерал") || lower.contains("общие") || lower.contains("general") -> "Основные"
            lower.contains("кино") || lower.contains("movie") || lower.contains("cinema") || lower.contains("series") -> "Кино и Сериалы"
            lower.contains("музык") || lower.contains("music") -> "Музыка"
            lower.contains("спорт") || lower.contains("sport") -> "Спорт"
            lower.contains("детск") || lower.contains("мульт") || lower.contains("kids") || lower.contains("animation") || lower.contains("family") -> "Детские"
            lower.contains("новост") || lower.contains("информац") || lower.contains("news") -> "Новости"
            lower.contains("познав") || lower.contains("science") || lower.contains("documentary") || lower.contains("education") -> "Познавательные"
            lower.contains("развлек") || lower.contains("entertainment") || lower.contains("comedy") || lower.contains("lifestyle") -> "Развлекательные"
            else -> "Эфирные"
        }
    }

    private suspend fun fetchCurrentAndNextEpg(wantedChannelIds: Set<String>): Map<String, Pair<TvProgramItem?, TvProgramItem?>> {
        val now = System.currentTimeMillis()
        val fmt = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)

        for (epgUrl in EPG_URLS) {
            currentCoroutineContext().ensureActive()
            val result = HashMap<String, Pair<TvProgramItem?, TvProgramItem?>>()
            try {
                val req = Request.Builder().url(epgUrl).build()
                LimioNetwork.executeStreamingCancellable(LimioNetwork.streamHttpClient, req) { resp ->
                    if (!resp.isSuccessful) return@executeStreamingCancellable
                    val rawStream: InputStream = resp.body?.byteStream() ?: return@executeStreamingCancellable
                    // Peek actual GZIP magic bytes (0x1f 0x8b) on a markable stream so non-gzipped XML
                    // (or OkHttp auto-gunzipped responses) NEVER lose their leading "<?" bytes!
                    val xmlStream: InputStream = wrapGzipIfMagicPresent(rawStream)

                    xmlStream.use { stream ->
                        val parser = XmlPullParserFactory.newInstance().newPullParser()
                        parser.setInput(stream, "UTF-8")

                        var event = parser.eventType
                        var loopCounter = 0
                        while (event != XmlPullParser.END_DOCUMENT) {
                            if ((++loopCounter and 63) == 0) {
                                currentCoroutineContext().ensureActive()
                            }
                            if (event == XmlPullParser.START_TAG && parser.name == "programme") {
                                val ch = parser.getAttributeValue(null, "channel").orEmpty()
                                val matchedId = wantedChannelIds.firstOrNull {
                                    it.equals(ch, ignoreCase = true) || it.substringBefore('@').equals(ch, ignoreCase = true)
                                }
                                if (matchedId != null) {
                                    val startStr = parser.getAttributeValue(null, "start").orEmpty()
                                    val stopStr = parser.getAttributeValue(null, "stop").orEmpty()
                                    val startMs = parseXmlTvTime(startStr, fmt)
                                    val stopMs = parseXmlTvTime(stopStr, fmt)
                                    if (stopMs > now && startMs < now + 6 * 3600_000L) {
                                        var progTitle = ""
                                        var inner = parser.next()
                                        while (!(inner == XmlPullParser.END_TAG && parser.name == "programme") && inner != XmlPullParser.END_DOCUMENT) {
                                            if (inner == XmlPullParser.START_TAG && parser.name == "title") {
                                                progTitle = parser.nextText().trim()
                                            }
                                            inner = parser.next()
                                        }
                                        if (progTitle.isNotBlank()) {
                                            val item = TvProgramItem(progTitle, startMs, stopMs)
                                            val curPair = result[matchedId]
                                            val existingNext = curPair?.second
                                            if (startMs <= now && stopMs >= now) {
                                                result[matchedId] = item to existingNext
                                            } else if (startMs > now && (existingNext == null || startMs < existingNext.startEpochMs)) {
                                                result[matchedId] = curPair?.first to item
                                            }
                                        }
                                    }
                                }
                            }
                            event = parser.next()
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            }
            if (result.isNotEmpty()) return result
        }
        return emptyMap()
    }

    private fun parseXmlTvTime(raw: String, fmt: SimpleDateFormat): Long {
        if (raw.length < 14) return 0L
        return runCatching {
            val normalized = if (raw.contains(" ")) raw else "${raw.take(14)} +0000"
            fmt.parse(normalized)?.time ?: 0L
        }.getOrDefault(0L)
    }
}
