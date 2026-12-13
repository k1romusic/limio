package com.k1romusic.limio.data

import com.k1romusic.limio.model.TrailerItem
import com.k1romusic.limio.network.LimioNetwork
import com.k1romusic.limio.util.LimioLogger
import com.k1romusic.limio.util.optCleanString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * Resolves Russian dubbed & official trailers in Full HD HLS directly from domestic CDN
 * (works instantaneously in Russia without YouTube, without VPN, and without pre-roll ads).
 */
class TrailerRepository {

    private val listCache = object : LinkedHashMap<String, List<TrailerItem>>(48, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<TrailerItem>>?): Boolean =
            size > 48
    }

    suspend fun loadTrailers(
        mediaKey: String,
        title: String,
        originalTitle: String,
        year: String,
        isSeries: Boolean,
        seasonNumber: Int = 1
    ): List<TrailerItem> = withContext(Dispatchers.IO) {
        val cacheKey = "${mediaKey}_s$seasonNumber"
        synchronized(listCache) {
            listCache[cacheKey]?.let { if (it.isNotEmpty()) return@withContext it }
        }

        val queries = buildList {
            if (isSeries && seasonNumber > 1) {
                add("$title $seasonNumber сезон русский трейлер")
            }
            if (year.isNotBlank()) {
                add("$title $year русский трейлер")
            }
            add("$title русский трейлер")
            if (originalTitle.isNotBlank() && !originalTitle.equals(title, ignoreCase = true)) {
                add("$originalTitle $year трейлер")
            }
        }.distinct()

        val collected = LinkedHashMap<String, TrailerItem>()
        for (q in queries) {
            val found = searchRutubeTrailers(q, title, originalTitle)
            for (item in found) {
                collected.putIfAbsent(item.videoId, item)
            }
            if (collected.size >= 5) break
        }

        val result = collected.values.take(6).toList()
        if (result.isNotEmpty()) {
            synchronized(listCache) { listCache[cacheKey] = result }
            LimioLogger.info("TRAILER", "Found ${result.size} trailers for $title ($year)")
        }
        result
    }

    suspend fun resolveStreamUrl(videoId: String): String? = withContext(Dispatchers.IO) {
        if (videoId.isBlank()) return@withContext null
        val url = "https://rutube.ru/api/play/options/$videoId/?no_404=true&referer=https://rutube.ru&format=json"
        val raw = LimioNetwork.getStringCancellable(url, mapOf("Referer" to "https://rutube.ru/")) ?: return@withContext null
        runCatching {
            val obj = JSONObject(raw)
            val m3u8 = obj.optJSONObject("video_balancer")?.optCleanString("m3u8").orEmpty()
            m3u8.takeIf { it.startsWith("http") }
        }.onFailure { err ->
            LimioLogger.warn("TRAILER", "Failed to resolve trailer stream for $videoId: ${err.message}")
        }.getOrNull()
    }

    private suspend fun searchRutubeTrailers(
        query: String,
        ruTitle: String,
        origTitle: String
    ): List<TrailerItem> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val url = "https://rutube.ru/api/search/video/?query=$enc&format=json"
        val raw = LimioNetwork.getStringCancellable(url, mapOf("Referer" to "https://rutube.ru/")) ?: return emptyList()
        val results = runCatching { JSONObject(raw).optJSONArray("results") }.getOrNull() ?: return emptyList()

        val significantWords = (ruTitle.split(Regex("[^\\p{L}\\p{N}]+")) +
            origTitle.split(Regex("[^\\p{L}\\p{N}]+")))
            .map { it.lowercase(Locale.ROOT) }
            .filter { it.length >= 3 }
            .distinct()

        val items = mutableListOf<TrailerItem>()
        for (i in 0 until minOf(results.length(), 14)) {
            val o = results.optJSONObject(i) ?: continue
            if (o.optBoolean("is_adult", false)) continue
            val vid = o.optCleanString("id")
            val rawTitle = o.optCleanString("title").replace(Regex("\\s+"), " ").trim()
            val dur = o.optInt("duration", 0)
            // Trailers & teasers are between 25 sec and 6 minutes (filters out full-movie uploads & long reviews)
            if (vid.isBlank() || rawTitle.isBlank() || dur !in 25..360) continue

            val lower = rawTitle.lowercase(Locale.ROOT)
            // Exclude reaction/review/walkthrough videos
            if (lower.contains("обзор") || lower.contains("разбор") || lower.contains("реакция") || lower.contains("прохождение")) {
                continue
            }
            val looksLikeTrailer = lower.contains("трейлер") || lower.contains("тизер") ||
                lower.contains("trailer") || lower.contains("teaser") || lower.contains("фрагмент")
            val matchesTitle = significantWords.isEmpty() || significantWords.any { lower.contains(it) }
            if (!looksLikeTrailer && !matchesTitle) continue

            val thumb = o.optCleanString("thumbnail_url")
            val author = o.optJSONObject("author")?.optCleanString("name").orEmpty()
            items.add(
                TrailerItem(
                    videoId = vid,
                    title = rawTitle,
                    durationSec = dur,
                    durationText = formatSec(dur),
                    thumbnailUrl = thumb,
                    channelName = author
                )
            )
        }
        return items
    }

    private fun formatSec(sec: Int): String {
        val m = sec / 60
        val s = sec % 60
        return String.format(Locale.US, "%d:%02d", m, s)
    }
}
