package com.k1romusic.limio.data

import com.k1romusic.limio.model.EpisodeSkipSegments
import com.k1romusic.limio.model.SkipSegment
import com.k1romusic.limio.network.LimioNetwork
import com.k1romusic.limio.util.LimioLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Resolves exact opening/intro, recap, and end-credits timestamps from IntroDB + provider metadata
 * so the viewer gets a one-click «Пропустить заставку» button right when the intro starts.
 */
object SkipIntroRepository {

    private val SAFE_IMDB_ID_REGEX = Regex("""^tt\d{5,12}$""")

    fun fromEmbedded(embeddedSkips: List<SkipSegment>): EpisodeSkipSegments = EpisodeSkipSegments(
        intro = embeddedSkips.firstOrNull { it.kind == "intro" && it.endMs > it.startMs },
        recap = embeddedSkips.firstOrNull { it.kind == "recap" && it.endMs > it.startMs },
        outro = embeddedSkips.firstOrNull { it.kind == "outro" && it.endMs > it.startMs },
        adRanges = embeddedSkips.filter { it.kind == "ads" && it.endMs > it.startMs }
    )

    suspend fun resolveSegments(
        imdbId: String,
        isSeries: Boolean,
        seasonNumber: Int,
        episodeNumber: Int,
        embeddedSkips: List<SkipSegment>
    ): EpisodeSkipSegments = withContext(Dispatchers.IO) {
        var intro = embeddedSkips.firstOrNull { it.kind == "intro" && it.endMs > it.startMs }
        var recap = embeddedSkips.firstOrNull { it.kind == "recap" && it.endMs > it.startMs }
        var outro = embeddedSkips.firstOrNull { it.kind == "outro" && it.endMs > it.startMs }
        val ads = embeddedSkips.filter { it.kind == "ads" && it.endMs > it.startMs }
        var noIntroConfirmed = false

        val cleanImdb = imdbId.trim()
        if (SAFE_IMDB_ID_REGEX.matches(cleanImdb) && (intro == null || outro == null)) {
            val url = if (isSeries && seasonNumber >= 0 && episodeNumber > 0) {
                "https://api.introdb.app/segments?imdb_id=$cleanImdb&season=$seasonNumber&episode=$episodeNumber"
            } else {
                "https://api.introdb.app/segments?imdb_id=$cleanImdb&is_movie=true"
            }

            val raw = LimioNetwork.getStringCancellable(url)
            if (!raw.isNullOrBlank()) {
                runCatching {
                    val obj = JSONObject(raw)
                    noIntroConfirmed = obj.optBoolean("no_intro", false)
                    if (intro == null) {
                        intro = parseSegmentNode(obj.optJSONObject("intro"), "intro")
                    }
                    if (recap == null) {
                        recap = parseSegmentNode(obj.optJSONObject("recap"), "recap")
                    }
                    if (outro == null) {
                        outro = parseSegmentNode(obj.optJSONObject("outro"), "outro")
                    }
                }.onFailure { err ->
                    LimioLogger.warn("SKIP_INTRO", "Failed to parse IntroDB response for $imdbId", err)
                }
            }
        }

        if (intro != null || outro != null || ads.isNotEmpty()) {
            LimioLogger.info(
                "SKIP_INTRO",
                "Segments for $imdbId S${seasonNumber}E${episodeNumber}: intro=$intro, recap=$recap, outro=$outro, ads=${ads.size}"
            )
        }

        EpisodeSkipSegments(
            intro = intro,
            recap = recap,
            outro = outro,
            adRanges = ads,
            noIntroConfirmed = noIntroConfirmed
        )
    }

    private fun parseSegmentNode(node: JSONObject?, kind: String): SkipSegment? {
        if (node == null) return null
        val startMs = when {
            node.has("start_ms") && !node.isNull("start_ms") -> node.optLong("start_ms", -1L)
            node.has("start_sec") && !node.isNull("start_sec") -> (node.optDouble("start_sec", -1.0) * 1000.0).toLong()
            else -> 0L
        }.coerceAtLeast(0L)

        val endMs = when {
            node.has("end_ms") && !node.isNull("end_ms") -> node.optLong("end_ms", -1L)
            node.has("end_sec") && !node.isNull("end_sec") -> (node.optDouble("end_sec", -1.0) * 1000.0).toLong()
            else -> -1L
        }

        return if (endMs > startMs + 3_000L) {
            SkipSegment(kind = kind, startMs = startMs, endMs = endMs)
        } else null
    }
}
