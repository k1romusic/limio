package com.k1romusic.limio.data

import com.k1romusic.limio.model.TvChannel
import com.k1romusic.limio.model.TvProgramItem
import com.k1romusic.limio.network.LimioNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * Live IPTV playlist & streaming XMLTV EPG guide loader.
 * Parses gzipped EPG via pull-parser stream so RAM consumption stays under ~2 MB.
 */
class IptvRepository {

    companion object {
        private val PLAYLIST_URLS = listOf(
            "https://iptv-org.github.io/iptv/countries/ru.m3u"
        )
        private const val EPG_URL = "https://epg.pw/xmltv/epg_RU.xml.gz"
        private val TVG_LOGO_REGEX = Regex("""tvg-logo="([^"]*)"""")
        private val TVG_ID_REGEX = Regex("""tvg-id="([^"]*)"""")
        private val GROUP_TITLE_REGEX = Regex("""group-title="([^"]*)"""")
        private val RES_TAG_REGEX = Regex("""\s*\(\d+p\)""")
        private val BRACKET_TAG_REGEX = Regex("""\s*\[[^\]]*]""")
    }

    @Volatile
    private var cachedChannels: List<TvChannel>? = null

    suspend fun loadChannelsFastOnly(forceRefresh: Boolean = false): List<TvChannel> = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            cachedChannels?.let { return@withContext it }
        }
        val rawM3u = PLAYLIST_URLS.firstNotNullOfOrNull { LimioNetwork.getString(it) }
        val parsed = if (!rawM3u.isNullOrBlank()) parseM3u(rawM3u) else emptyList()
        if (parsed.isNotEmpty() && cachedChannels == null) {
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
        if (!forceRefresh) {
            cachedChannels?.let { return@withContext it }
        }

        val rawM3u = PLAYLIST_URLS.firstNotNullOfOrNull { LimioNetwork.getString(it) }
        val parsed = if (!rawM3u.isNullOrBlank()) parseM3u(rawM3u) else emptyList()
        if (parsed.isEmpty()) return@withContext emptyList()

        val wantedIds = parsed.mapNotNull { it.epgId.takeIf { id -> id.isNotBlank() } }.toSet()
        val epgMap = if (wantedIds.isNotEmpty()) fetchCurrentAndNextEpg(wantedIds) else emptyMap()

        val enriched = parsed.map { ch ->
            val pair = epgMap[ch.epgId]
            if (pair != null) ch.copy(currentProgram = pair.first, nextProgram = pair.second) else ch
        }
        cachedChannels = enriched
        enriched
    }

    private fun parseM3u(m3u: String): List<TvChannel> {
        val grouped = LinkedHashMap<String, TvChannel>()
        var pendingName = ""
        var pendingLogo = ""
        var pendingGroup = "Общие"
        var pendingTvgId = ""

        for (rawLine in m3u.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                pendingLogo = TVG_LOGO_REGEX.find(line)?.groupValues?.get(1).orEmpty()
                pendingTvgId = TVG_ID_REGEX.find(line)?.groupValues?.get(1).orEmpty()
                val rawGroup = GROUP_TITLE_REGEX.find(line)?.groupValues?.get(1).orEmpty()
                pendingGroup = translateCategory(rawGroup)
                pendingName = line.substringAfterLast(',').trim()
                    .replace(RES_TAG_REGEX, "")
                    .replace(BRACKET_TAG_REGEX, "")
                    .trim()
            } else if (!line.startsWith("#") && (line.startsWith("http://") || line.startsWith("https://"))) {
                if (pendingName.isNotBlank()) {
                    val key = pendingName.lowercase(Locale.ROOT)
                    val existing = grouped[key]
                    if (existing == null) {
                        grouped[key] = TvChannel(
                            id = key,
                            name = pendingName,
                            category = pendingGroup,
                            logoUrl = pendingLogo,
                            streamUrls = listOf(line),
                            epgId = pendingTvgId
                        )
                    } else if (!existing.streamUrls.contains(line)) {
                        grouped[key] = existing.copy(streamUrls = existing.streamUrls + line)
                    }
                }
                pendingName = ""
            }
        }
        return grouped.values.take(180)
    }

    private fun translateCategory(raw: String): String {
        val lower = raw.lowercase(Locale.ROOT)
        return when {
            lower.contains("movie") || lower.contains("cinema") || lower.contains("series") -> "Кино и Сериалы"
            lower.contains("music") -> "Музыка"
            lower.contains("sport") -> "Спорт"
            lower.contains("kids") || lower.contains("animation") || lower.contains("family") -> "Детские"
            lower.contains("news") -> "Новости"
            lower.contains("science") || lower.contains("documentary") || lower.contains("education") -> "Познавательные"
            lower.contains("entertainment") || lower.contains("comedy") || lower.contains("lifestyle") -> "Развлекательные"
            else -> "Эфирные"
        }
    }

    private fun fetchCurrentAndNextEpg(wantedChannelIds: Set<String>): Map<String, Pair<TvProgramItem?, TvProgramItem?>> {
        val now = System.currentTimeMillis()
        val result = HashMap<String, Pair<TvProgramItem?, TvProgramItem?>>()
        val fmt = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)

        runCatching {
            val req = Request.Builder().url(EPG_URL).build()
            LimioNetwork.streamHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyMap()
                val rawStream: InputStream = resp.body?.byteStream() ?: return emptyMap()
                GZIPInputStream(rawStream, 16 * 1024).use { gz ->
                    val parser = XmlPullParserFactory.newInstance().newPullParser()
                    parser.setInput(gz, "UTF-8")

                    var event = parser.eventType
                    while (event != XmlPullParser.END_DOCUMENT) {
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
                                        if (startMs <= now && stopMs >= now) {
                                            result[matchedId] = item to curPair?.second
                                        } else if (startMs > now && (curPair?.second == null || startMs < curPair.second!!.startEpochMs)) {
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
        }
        return result
    }

    private fun parseXmlTvTime(raw: String, fmt: SimpleDateFormat): Long {
        if (raw.length < 14) return 0L
        return runCatching {
            val normalized = if (raw.contains(" ")) raw else "${raw.take(14)} +0000"
            fmt.parse(normalized)?.time ?: 0L
        }.getOrDefault(0L)
    }
}
