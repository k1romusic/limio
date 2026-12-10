package com.k1romusic.limio.data

import com.k1romusic.limio.model.CatalogRow
import com.k1romusic.limio.model.CastMember
import com.k1romusic.limio.model.EpisodeItem
import com.k1romusic.limio.model.MediaCard
import com.k1romusic.limio.model.MediaDetails
import com.k1romusic.limio.model.NavSection
import com.k1romusic.limio.model.PersonDetails
import com.k1romusic.limio.model.SeasonSummary
import com.k1romusic.limio.network.LimioNetwork
import com.k1romusic.limio.update.LimioRemoteConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.time.LocalDate

/**
 * Entity-First Catalog Repository:
 * - Multi-mirror access out-of-the-box in Russia without VPN
 * - Unified Series Card with ALL seasons 1..N linked under one entity
 * - Chronological Franchises/Collections, Similar titles, and full Actor Filmography
 * - Dedicated Announcements ("Анонсы"), Movies, Series, Shows ("Шоу"), and Animation shelves
 */
class CatalogRepository {

    companion object {
        private const val API_KEY = "45ddf563ac3fb845f2d5c363190d1a33"
        private val API_MIRRORS = listOf(
            "http://nmtmdb.duckdns.org/3",
            "http://nmapi.duckdns.org/3",
            "https://nmtmdb.duckdns.org/3",
            "https://nmapi.duckdns.org/3",
            "https://api.themoviedb.org/3"
        )
        // w342 (342x513px) exceeds 1080p TV 148dp card native pixels (296x444px) while cutting
        // decode time, GPU texture upload bandwidth, and RAM footprint by >2.1x during 60 FPS scroll!
        private const val POSTER_BASE = "http://nmtmdb.duckdns.org/t/p/w342"
        private const val BACKDROP_BASE = "http://nmtmdb.duckdns.org/t/p/w1280"
        private const val PROFILE_BASE = "http://nmtmdb.duckdns.org/t/p/w342"
        private const val STILL_BASE = "http://nmtmdb.duckdns.org/t/p/w500"
    }

    @Volatile
    private var activeMirrorIndex = 0

    private val detailsCache = LinkedHashMap<String, MediaDetails>(48, 0.75f, true)
    private val episodesCache = LinkedHashMap<String, List<EpisodeItem>>(48, 0.75f, true)
    private val personCache = LinkedHashMap<Int, PersonDetails>(24, 0.75f, true)
    private val endpointCache = LinkedHashMap<String, Pair<Long, JSONObject>>(64, 0.75f, true)
    private val endpointTtlMs = 10 * 60 * 1000L

    fun getCachedDetails(mediaType: String, id: Int): MediaDetails? =
        synchronized(detailsCache) { detailsCache["$mediaType:$id"] }

    fun getCachedSeasonEpisodes(tvId: Int, seasonNumber: Int): List<EpisodeItem>? =
        synchronized(episodesCache) { episodesCache["$tvId:$seasonNumber"] }

    fun getCachedPerson(personId: Int): PersonDetails? =
        synchronized(personCache) { personCache[personId] }

    private fun fetchApiJson(pathAndQuery: String): JSONObject? {
        val nowMs = System.currentTimeMillis()
        synchronized(endpointCache) {
            val hit = endpointCache[pathAndQuery]
            if (hit != null && (nowMs - hit.first) < endpointTtlMs) {
                return hit.second
            }
        }

        val sep = if (pathAndQuery.contains("?")) "&" else "?"
        val suffix = "$pathAndQuery${sep}api_key=$API_KEY&language=ru-RU"

        val mirrors = (LimioRemoteConfig.catalogMirrors + API_MIRRORS).distinct()
        if (mirrors.isEmpty()) return null
        val startIdx = activeMirrorIndex.coerceIn(0, mirrors.lastIndex)
        for (offset in mirrors.indices) {
            val idx = (startIdx + offset) % mirrors.size
            val url = "${mirrors[idx]}$suffix"
            val raw = LimioNetwork.getString(url)
            if (!raw.isNullOrBlank()) {
                val parsed = runCatching { JSONObject(raw) }.getOrNull()
                if (parsed != null && !parsed.has("status_code")) {
                    activeMirrorIndex = idx
                    synchronized(endpointCache) {
                        if (endpointCache.size >= 80) {
                            val oldest = endpointCache.keys.firstOrNull()
                            if (oldest != null) endpointCache.remove(oldest)
                        }
                        endpointCache[pathAndQuery] = nowMs to parsed
                    }
                    return parsed
                }
            }
        }
        return null
    }

    suspend fun loadSectionRows(
        section: NavSection,
        maxRows: Int = Int.MAX_VALUE
    ): List<CatalogRow> = withContext(Dispatchers.IO) {
        val now = LocalDate.now()
        val today = now.toString()
        val soonCap = now.plusDays(14).toString()

        val specs: List<Triple<String, String, String>> = when (section) {
            NavSection.HOME -> listOf(
                Triple("trending_all", "Сейчас смотрят", "/trending/all/week?page=1"),
                Triple("popular_tv", "Популярные сериалы", "/tv/popular?page=1"),
                Triple("popular_movies", "Главные фильмы", "/movie/popular?page=1"),
                Triple("new_episodes", "Новые серии этой недели", "/tv/on_the_air?page=1"),
                Triple("top_rated", "Золотой фонд кино", "/movie/top_rated?page=1")
            )

            NavSection.TRAILERS -> listOf(
                Triple("tr_upcoming", "Трейлеры самых ожидаемых премьер", "/movie/upcoming?page=1"),
                Triple("tr_now_movies", "Трейлеры новинок кино", "/movie/now_playing?page=1"),
                Triple("tr_trend_tv", "Трейлеры главных сериалов", "/trending/tv/week?page=1"),
                Triple("tr_pop_movies", "Трейлеры кассовых хитов", "/movie/popular?page=1")
            )

            NavSection.ANNOUNCEMENTS -> listOf(
                Triple("airing_today", "Новые серии вышли сегодня", "/tv/airing_today?page=1"),
                Triple("on_the_air", "Свежие сезоны в эфире", "/tv/on_the_air?page=1"),
                Triple("now_playing", "Свежие кинорелизы", "/movie/now_playing?region=RU&page=1"),
                Triple("upcoming_movies", "Скоро выходят (Анонсы)", "/movie/upcoming?page=1"),
                Triple("upcoming_tv", "Ожидаемые сериалы года", "/discover/tv?sort_by=popularity.desc&first_air_date.gte=${now.minusMonths(2)}&page=1")
            )

            NavSection.MOVIES -> listOf(
                Triple("mov_trend", "Главные фильмы недели", "/trending/movie/week?page=1"),
                Triple("mov_new", "Свежие новинки кино", "/movie/now_playing?page=1"),
                Triple(
                    "mov_ru_pop",
                    "Популярные российские фильмы",
                    "/discover/movie?with_origin_country=RU&without_genres=16&sort_by=popularity.desc&vote_count.gte=8&page=1"
                ),
                Triple(
                    "mov_ru_new",
                    "Новые российские фильмы",
                    "/discover/movie?with_origin_country=RU&without_genres=16&primary_release_date.gte=${now.minusMonths(15)}&primary_release_date.lte=$soonCap&sort_by=popularity.desc&vote_count.gte=2&page=1"
                ),
                Triple(
                    "mov_foreign_pop",
                    "Популярные зарубежные фильмы",
                    "/discover/movie?without_origin_country=RU&without_genres=16&sort_by=popularity.desc&vote_count.gte=40&page=1"
                ),
                Triple(
                    "mov_foreign_new",
                    "Новые зарубежные фильмы",
                    "/discover/movie?without_origin_country=RU&without_genres=16&primary_release_date.gte=${now.minusMonths(8)}&primary_release_date.lte=$today&sort_by=popularity.desc&vote_count.gte=25&page=1"
                ),
                Triple("mov_top", "Золотой фонд кино (Высший рейтинг)", "/movie/top_rated?page=1"),
                Triple("mov_scifi", "Фантастика и фэнтези", "/discover/movie?with_genres=878%7C14&without_genres=16&sort_by=popularity.desc&page=1"),
                Triple("mov_action", "Боевики и приключения", "/discover/movie?with_genres=28%7C12&without_genres=16&sort_by=popularity.desc&page=1"),
                Triple("mov_thriller", "Триллеры, детективы и криминал", "/discover/movie?with_genres=53%7C9648%7C80&without_genres=16&sort_by=popularity.desc&page=1"),
                Triple("mov_comedy", "Комедии на вечер", "/discover/movie?with_genres=35&without_genres=16&sort_by=popularity.desc&page=1"),
                Triple("mov_horror", "Ужасы и мистика", "/discover/movie?with_genres=27&without_genres=16&sort_by=popularity.desc&page=1"),
                Triple("mov_drama", "Драмы и реальные истории", "/discover/movie?with_genres=18%7C36&without_genres=16&sort_by=popularity.desc&page=1")
            )

            NavSection.SERIES -> listOf(
                Triple("tv_trend", "Главные сериалы недели", "/trending/tv/week?page=1"),
                Triple("tv_air", "Выходят новые серии", "/tv/on_the_air?page=1"),
                Triple(
                    "tv_ru_pop",
                    "Популярные российские сериалы",
                    "/discover/tv?with_origin_country=RU&without_genres=16,10764,10767&sort_by=popularity.desc&vote_count.gte=3&page=1"
                ),
                Triple(
                    "tv_ru_new",
                    "Новые российские сериалы",
                    "/discover/tv?with_origin_country=RU&without_genres=16,10764,10767&first_air_date.gte=${now.minusMonths(14)}&first_air_date.lte=$soonCap&sort_by=popularity.desc&vote_count.gte=1&page=1"
                ),
                Triple(
                    "tv_foreign_pop",
                    "Популярные зарубежные сериалы",
                    "/discover/tv?without_origin_country=RU,KR,CN,JP&without_genres=16,10764,10767&sort_by=popularity.desc&vote_count.gte=25&page=1"
                ),
                Triple(
                    "tv_foreign_new",
                    "Новые зарубежные сериалы",
                    "/discover/tv?without_origin_country=RU,KR,CN,JP&without_genres=16,10764,10767&first_air_date.gte=${now.minusMonths(9)}&first_air_date.lte=$soonCap&sort_by=popularity.desc&vote_count.gte=8&page=1"
                ),
                Triple("tv_top", "Высший рейтинг зрителей", "/tv/top_rated?page=1"),
                Triple("tv_crime", "Детективы и криминал", "/discover/tv?with_genres=80%7C9648&without_genres=16,10764,10767&sort_by=popularity.desc&page=1"),
                Triple("tv_scifi", "Фантастика, фэнтези и антиутопии", "/discover/tv?with_genres=10765&without_genres=16,10764,10767&sort_by=popularity.desc&page=1"),
                Triple("tv_comedy", "Комедийные сериалы", "/discover/tv?with_genres=35&without_genres=16,10764,10767&sort_by=popularity.desc&page=1"),
                Triple("tv_drama", "Захватывающие драмы", "/discover/tv?with_genres=18&without_genres=16,10764,10767&sort_by=popularity.desc&page=1"),
                Triple("tv_action", "Боевики и приключения", "/discover/tv?with_genres=10759&without_genres=16,10764,10767&sort_by=popularity.desc&page=1")
            )

            NavSection.DORAMAS -> listOf(
                Triple(
                    "dor_pop_all",
                    "Главные дорамы сейчас",
                    "/discover/tv?with_origin_country=KR%7CCN%7CJP%7CTW%7CTH&without_genres=16,10764,10767,99&sort_by=popularity.desc&vote_count.gte=5&page=1"
                ),
                Triple(
                    "dor_new_all",
                    "Новые дорамы и свежие серии",
                    "/discover/tv?with_origin_country=KR%7CCN%7CJP%7CTW%7CTH&without_genres=16,10764,10767,99&first_air_date.gte=${now.minusMonths(12)}&first_air_date.lte=$soonCap&sort_by=popularity.desc&vote_count.gte=1&page=1"
                ),
                Triple(
                    "dor_kr_pop",
                    "Популярные корейские дорамы (K-Drama)",
                    "/discover/tv?with_origin_country=KR&without_genres=16,10764,10767,99&sort_by=popularity.desc&vote_count.gte=5&page=1"
                ),
                Triple(
                    "dor_kr_new",
                    "Новые корейские дорамы",
                    "/discover/tv?with_origin_country=KR&without_genres=16,10764,10767,99&first_air_date.gte=${now.minusMonths(12)}&first_air_date.lte=$soonCap&sort_by=popularity.desc&vote_count.gte=1&page=1"
                ),
                Triple(
                    "dor_top",
                    "Золотой фонд дорам (Высший рейтинг)",
                    "/discover/tv?with_origin_country=KR%7CCN%7CJP&without_genres=16,10764,10767,99&sort_by=vote_average.desc&vote_count.gte=80&page=1"
                ),
                Triple(
                    "dor_cn_jp",
                    "Популярные китайские и японские дорамы",
                    "/discover/tv?with_origin_country=CN%7CJP%7CTW&without_genres=16,10764,10767,99&sort_by=popularity.desc&vote_count.gte=3&page=1"
                ),
                Triple(
                    "dor_fantasy",
                    "Фэнтези, мистика и перемещения во времени",
                    "/discover/tv?with_origin_country=KR%7CCN%7CJP&with_genres=10765&without_genres=16,10764,10767,99&sort_by=popularity.desc&page=1"
                ),
                Triple(
                    "dor_thriller",
                    "Корейские триллеры, детективы и криминал",
                    "/discover/tv?with_origin_country=KR%7CJP&with_genres=9648%7C80&without_genres=16,10764,10767,99&sort_by=popularity.desc&page=1"
                )
            )

            NavSection.SHOWS -> listOf(
                Triple("show_reality", "Реалити и популярные ТВ-шоу", "/discover/tv?with_genres=10764&sort_by=popularity.desc&page=1"),
                Triple("show_talk", "Ток-шоу, интервью и вечерние шоу", "/discover/tv?with_genres=10767&sort_by=popularity.desc&page=1"),
                Triple("show_ru", "Русскоязычные шоу и проекты", "/discover/tv?with_origin_country=RU&with_genres=10764%7C10767%7C35&sort_by=popularity.desc&page=1"),
                Triple("show_doc_tv", "Документальные сериалы и расследования", "/discover/tv?with_genres=99&sort_by=popularity.desc&page=1"),
                Triple("show_doc_mov", "Документальные фильмы и стендап", "/discover/movie?with_genres=99&sort_by=popularity.desc&page=1")
            )

            NavSection.ANIMATION -> listOf(
                Triple("anim_movies", "Полнометражные мультфильмы", "/discover/movie?with_genres=16&sort_by=popularity.desc&page=1"),
                Triple("anime_tv", "Популярное аниме", "/discover/tv?with_genres=16&with_origin_country=JP&sort_by=popularity.desc&page=1"),
                Triple("anim_tv", "Мультсериалы для всей семьи", "/discover/tv?with_genres=16&without_origin_country=JP&sort_by=popularity.desc&page=1")
            )

            else -> emptyList()
        }

        val activeSpecs = if (maxRows in 1 until specs.size) specs.take(maxRows) else specs

        coroutineScope {
            activeSpecs.map { (id, rowTitle, endpoint) ->
                async {
                    val defaultType = when {
                        endpoint.contains("/tv") || endpoint.contains("discover/tv") -> "tv"
                        else -> "movie"
                    }
                    val badgeHint = when (id) {
                        "airing_today", "new_episodes", "tv_air", "dor_new_all" -> "НОВЫЕ СЕРИИ"
                        "tv_ru_new", "tv_foreign_new", "mov_new", "mov_ru_new", "mov_foreign_new", "dor_kr_new" -> "НОВИНКА"
                        "upcoming_movies" -> "СКОРО"
                        else -> ""
                    }
                    val json = fetchApiJson(endpoint)
                    val items = parseMediaCards(json?.optJSONArray("results"), defaultType, badgeHint)
                    if (items.isNotEmpty()) CatalogRow(id, rowTitle, items) else null
                }
            }.awaitAll().filterNotNull()
        }
    }

    suspend fun loadFilteredCatalogCards(
        section: NavSection,
        presetId: String,
        genreId: String
    ): List<MediaCard> = withContext(Dispatchers.IO) {
        val now = LocalDate.now()
        val today = now.toString()
        val soonCap = now.plusDays(14).toString()
        val genreParam = if (genreId.isNotBlank()) "&with_genres=$genreId" else ""

        val defaultType = if (section == NavSection.MOVIES) "movie" else "tv"
        val badgeHint = when (presetId) {
            "new_episodes" -> "НОВЫЕ СЕРИИ"
            "ru_new", "foreign_new", "new_cinema", "new_doramas" -> "НОВИНКА"
            else -> ""
        }

        fun endpointForPage(page: Int): String = when (section) {
            NavSection.SERIES -> when (presetId) {
                "new_episodes" -> if (genreId.isBlank()) {
                    "/tv/on_the_air?page=$page"
                } else {
                    "/discover/tv?without_genres=16,10764,10767$genreParam&air_date.gte=${now.minusDays(21)}&air_date.lte=${now.plusDays(7)}&sort_by=popularity.desc&page=$page"
                }
                "ru_popular" ->
                    "/discover/tv?with_origin_country=RU&without_genres=16,10764,10767$genreParam&sort_by=popularity.desc&vote_count.gte=2&page=$page"
                "ru_new" ->
                    "/discover/tv?with_origin_country=RU&without_genres=16,10764,10767$genreParam&first_air_date.gte=${now.minusMonths(15)}&first_air_date.lte=$soonCap&sort_by=popularity.desc&page=$page"
                "foreign_popular" ->
                    "/discover/tv?without_origin_country=RU,KR,CN,JP&without_genres=16,10764,10767$genreParam&sort_by=popularity.desc&vote_count.gte=20&page=$page"
                "foreign_new" ->
                    "/discover/tv?without_origin_country=RU,KR,CN,JP&without_genres=16,10764,10767$genreParam&first_air_date.gte=${now.minusMonths(9)}&first_air_date.lte=$soonCap&sort_by=popularity.desc&vote_count.gte=5&page=$page"
                "top_rated" -> if (genreId.isBlank()) {
                    "/tv/top_rated?page=$page"
                } else {
                    "/discover/tv?without_genres=16,10764,10767$genreParam&sort_by=vote_average.desc&vote_count.gte=150&page=$page"
                }
                else ->
                    "/discover/tv?without_genres=16,10764,10767$genreParam&sort_by=popularity.desc&vote_count.gte=10&page=$page"
            }

            NavSection.MOVIES -> when (presetId) {
                "new_cinema" -> if (genreId.isBlank()) {
                    "/movie/now_playing?page=$page"
                } else {
                    "/discover/movie?without_genres=16$genreParam&primary_release_date.gte=${now.minusMonths(5)}&primary_release_date.lte=$soonCap&sort_by=popularity.desc&vote_count.gte=8&page=$page"
                }
                "ru_popular" ->
                    "/discover/movie?with_origin_country=RU&without_genres=16$genreParam&sort_by=popularity.desc&vote_count.gte=5&page=$page"
                "ru_new" ->
                    "/discover/movie?with_origin_country=RU&without_genres=16$genreParam&primary_release_date.gte=${now.minusMonths(16)}&primary_release_date.lte=$soonCap&sort_by=popularity.desc&page=$page"
                "foreign_popular" ->
                    "/discover/movie?without_origin_country=RU&without_genres=16$genreParam&sort_by=popularity.desc&vote_count.gte=40&page=$page"
                "foreign_new" ->
                    "/discover/movie?without_origin_country=RU&without_genres=16$genreParam&primary_release_date.gte=${now.minusMonths(8)}&primary_release_date.lte=$today&sort_by=popularity.desc&vote_count.gte=20&page=$page"
                "top_rated" -> if (genreId.isBlank()) {
                    "/movie/top_rated?page=$page"
                } else {
                    "/discover/movie?without_genres=16$genreParam&sort_by=vote_average.desc&vote_count.gte=350&page=$page"
                }
                else ->
                    "/discover/movie?without_genres=16$genreParam&sort_by=popularity.desc&vote_count.gte=20&page=$page"
            }

            NavSection.DORAMAS -> when (presetId) {
                "new_doramas" ->
                    "/discover/tv?with_origin_country=KR%7CCN%7CJP%7CTW%7CTH&without_genres=16,10764,10767,99$genreParam&first_air_date.gte=${now.minusMonths(12)}&first_air_date.lte=$soonCap&sort_by=popularity.desc&vote_count.gte=1&page=$page"
                "top_rated" ->
                    "/discover/tv?with_origin_country=KR%7CCN%7CJP%7CTW%7CTH&without_genres=16,10764,10767,99$genreParam&sort_by=vote_average.desc&vote_count.gte=60&page=$page"
                "kr" ->
                    "/discover/tv?with_origin_country=KR&without_genres=16,10764,10767,99$genreParam&sort_by=popularity.desc&vote_count.gte=3&page=$page"
                "cn" ->
                    "/discover/tv?with_origin_country=CN%7CTW&without_genres=16,10764,10767,99$genreParam&sort_by=popularity.desc&vote_count.gte=2&page=$page"
                "jp" ->
                    "/discover/tv?with_origin_country=JP&without_genres=16,10764,10767,99$genreParam&sort_by=popularity.desc&vote_count.gte=3&page=$page"
                else ->
                    "/discover/tv?with_origin_country=KR%7CCN%7CJP%7CTW%7CTH&without_genres=16,10764,10767,99$genreParam&sort_by=popularity.desc&vote_count.gte=4&page=$page"
            }

            else -> "/trending/all/week?page=$page"
        }

        val pages = coroutineScope {
            listOf(1, 2).map { page ->
                async {
                    val json = fetchApiJson(endpointForPage(page))
                    parseMediaCards(json?.optJSONArray("results"), defaultType, badgeHint)
                }
            }.awaitAll()
        }
        pages.flatten().distinctBy { it.mediaKey }
    }

    suspend fun searchMulti(query: String): List<MediaCard> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val json = fetchApiJson("/search/multi?query=$encoded&include_adult=false&page=1")
        val results = json?.optJSONArray("results") ?: return@withContext emptyList()
        val cards = mutableListOf<MediaCard>()
        for (i in 0 until results.length()) {
            val o = results.optJSONObject(i) ?: continue
            val mType = o.optString("media_type")
            if (mType == "movie" || mType == "tv") {
                parseSingleCard(o, mType, "")?.let { cards.add(it) }
            } else if (mType == "person") {
                val knownFor = o.optJSONArray("known_for")
                if (knownFor != null) {
                    for (j in 0 until knownFor.length()) {
                        val kf = knownFor.optJSONObject(j) ?: continue
                        val kfType = kf.optString("media_type", "movie")
                        parseSingleCard(kf, kfType, "")?.let { cards.add(it) }
                    }
                }
            }
        }
        cards.distinctBy { it.mediaKey }
    }

    suspend fun getMediaDetails(mediaType: String, id: Int): MediaDetails? = withContext(Dispatchers.IO) {
        val cacheKey = "$mediaType:$id"
        synchronized(detailsCache) {
            detailsCache[cacheKey]?.let { return@withContext it }
        }

        val typePath = if (mediaType == "tv") "tv" else "movie"
        val json = fetchApiJson("/$typePath/$id?append_to_response=credits,recommendations,similar,external_ids")
            ?: return@withContext null

        val title = if (typePath == "tv") {
            json.optString("name").ifBlank { json.optString("original_name") }
        } else {
            json.optString("title").ifBlank { json.optString("original_title") }
        }
        val origTitle = if (typePath == "tv") json.optString("original_name") else json.optString("original_title")
        val relDate = if (typePath == "tv") json.optString("first_air_date") else json.optString("release_date")
        val year = relDate.take(4)

        val runtimeText = if (typePath == "tv") {
            val numSeasons = json.optInt("number_of_seasons", 0)
            val numEps = json.optInt("number_of_episodes", 0)
            val epRun = json.optJSONArray("episode_run_time")?.optInt(0, 0) ?: 0
            buildString {
                if (numSeasons > 0) append("$numSeasons сез.")
                if (numEps > 0) append(" · $numEps сер.")
                if (epRun > 0) append(" · ~$epRun мин")
            }
        } else {
            val mins = json.optInt("runtime", 0)
            if (mins > 0) "${mins / 60} ч ${mins % 60} мин" else ""
        }

        val countries = buildList {
            val arr = json.optJSONArray("production_countries")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i)?.optString("name").orEmpty()
                    if (c.isNotBlank()) add(c)
                }
            }
        }.take(3).joinToString(", ")

        val genres = buildList {
            val arr = json.optJSONArray("genres")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val g = arr.optJSONObject(i)?.optString("name").orEmpty()
                    if (g.isNotBlank()) add(g.replaceFirstChar { it.uppercase() })
                }
            }
        }

        val extIds = json.optJSONObject("external_ids")
        val imdbId = extIds?.optString("imdb_id").orEmpty().ifBlank { json.optString("imdb_id") }

        // ALL seasons 1..N sorted cleanly so Season 1 & 2 are ALWAYS accessible even when Season 3 drops!
        val seasons = mutableListOf<SeasonSummary>()
        if (typePath == "tv") {
            val sArr = json.optJSONArray("seasons")
            if (sArr != null) {
                val specials = mutableListOf<SeasonSummary>()
                for (i in 0 until sArr.length()) {
                    val s = sArr.optJSONObject(i) ?: continue
                    val sNum = s.optInt("season_number", -1)
                    val epCount = s.optInt("episode_count", 0)
                    if (epCount <= 0) continue
                    val summary = SeasonSummary(
                        seasonNumber = sNum,
                        name = if (sNum > 0) "Сезон $sNum" else s.optString("name", "Спецвыпуски"),
                        episodeCount = epCount,
                        airDate = s.optString("air_date"),
                        posterUrl = buildImageUrl(POSTER_BASE, s.optString("poster_path"))
                    )
                    if (sNum > 0) seasons.add(summary) else if (sNum == 0) specials.add(summary)
                }
                seasons.sortBy { it.seasonNumber }
                seasons.addAll(specials)
            }
        }

        // Franchise / Collection parts (chronological order of movies in the same universe!)
        var franchiseTitle = ""
        val franchiseParts = mutableListOf<MediaCard>()
        val collectionObj = json.optJSONObject("belongs_to_collection")
        if (collectionObj != null) {
            val colId = collectionObj.optInt("id", 0)
            franchiseTitle = collectionObj.optString("name")
            if (colId > 0) {
                val colJson = fetchApiJson("/collection/$colId")
                val parts = parseMediaCards(colJson?.optJSONArray("parts"), "movie", "")
                    .sortedBy { it.releaseDate.ifBlank { "9999" } }
                franchiseParts.addAll(parts)
            }
        }

        // Cast + Creators/Directors
        val cast = mutableListOf<CastMember>()
        val creditsObj = json.optJSONObject("credits")
        val castArr = creditsObj?.optJSONArray("cast")
        if (castArr != null) {
            for (i in 0 until minOf(castArr.length(), 20)) {
                val c = castArr.optJSONObject(i) ?: continue
                cast.add(
                    CastMember(
                        id = c.optInt("id"),
                        name = c.optString("name"),
                        role = c.optString("character").ifBlank { "Актёр" },
                        photoUrl = buildImageUrl(PROFILE_BASE, c.optString("profile_path"))
                    )
                )
            }
        }

        // Merge recommendations + similar (deduplicated, excluding current ID)
        val recs = parseMediaCards(json.optJSONObject("recommendations")?.optJSONArray("results"), typePath, "")
        val sim = parseMediaCards(json.optJSONObject("similar")?.optJSONArray("results"), typePath, "")
        val similarCombined = (recs + sim)
            .filter { it.id != id }
            .distinctBy { it.mediaKey }
            .take(20)

        val statusRaw = json.optString("status")
        val statusRu = when (statusRaw) {
            "Returning Series" -> "Выходит · снимается продолжение"
            "Ended" -> "Завершён"
            "Released" -> "Вышел"
            "In Production", "Post Production", "Planned" -> "Анонс / В производстве"
            else -> statusRaw
        }

        val details = MediaDetails(
            id = id,
            mediaType = typePath,
            title = title,
            originalTitle = origTitle,
            year = year,
            releaseDate = relDate,
            rating = json.optDouble("vote_average", 0.0),
            runtimeText = runtimeText,
            countries = countries,
            genres = genres,
            tagline = json.optString("tagline"),
            overview = json.optString("overview"),
            posterUrl = buildImageUrl(POSTER_BASE, json.optString("poster_path")),
            backdropUrl = buildImageUrl(BACKDROP_BASE, json.optString("backdrop_path")),
            imdbId = imdbId,
            statusText = statusRu,
            seasons = seasons,
            franchiseTitle = franchiseTitle,
            franchiseParts = franchiseParts,
            cast = cast,
            similar = similarCombined
        )

        synchronized(detailsCache) {
            if (detailsCache.size >= 80 && !detailsCache.containsKey(cacheKey)) {
                detailsCache.keys.firstOrNull()?.let { detailsCache.remove(it) }
            }
            detailsCache[cacheKey] = details
        }
        details
    }

    suspend fun getSeasonEpisodes(tvId: Int, seasonNumber: Int): List<EpisodeItem> = withContext(Dispatchers.IO) {
        val cacheKey = "$tvId:$seasonNumber"
        synchronized(episodesCache) {
            episodesCache[cacheKey]?.takeIf { it.isNotEmpty() }?.let { return@withContext it }
        }
        val json = fetchApiJson("/tv/$tvId/season/$seasonNumber") ?: return@withContext emptyList()
        val arr = json.optJSONArray("episodes") ?: return@withContext emptyList()
        val today = LocalDate.now().toString()
        val list = buildList {
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                val epNum = e.optInt("episode_number", i + 1)
                val air = e.optString("air_date")
                val released = air.isBlank() || air <= today
                add(
                    EpisodeItem(
                        seasonNumber = seasonNumber,
                        episodeNumber = epNum,
                        name = e.optString("name").ifBlank { "Серия $epNum" },
                        overview = e.optString("overview"),
                        stillUrl = buildImageUrl(STILL_BASE, e.optString("still_path")),
                        airDate = air,
                        runtimeMinutes = e.optInt("runtime", 0),
                        rating = e.optDouble("vote_average", 0.0),
                        isReleased = released
                    )
                )
            }
        }
        if (list.isNotEmpty()) {
            synchronized(episodesCache) {
                if (episodesCache.size >= 60) {
                    episodesCache.keys.firstOrNull()?.let { episodesCache.remove(it) }
                }
                episodesCache[cacheKey] = list
            }
        }
        list
    }

    suspend fun getPersonDetails(personId: Int): PersonDetails? = withContext(Dispatchers.IO) {
        synchronized(personCache) {
            personCache[personId]?.let { return@withContext it }
        }
        val json = fetchApiJson("/person/$personId?append_to_response=combined_credits")
            ?: return@withContext null
        val creditsObj = json.optJSONObject("combined_credits")
        val castArr = creditsObj?.optJSONArray("cast")
        val rawCards = mutableListOf<Pair<Double, MediaCard>>()
        if (castArr != null) {
            for (i in 0 until castArr.length()) {
                val c = castArr.optJSONObject(i) ?: continue
                val mType = c.optString("media_type", "movie")
                if (mType != "movie" && mType != "tv") continue
                val pop = c.optDouble("popularity", 0.0) + c.optInt("vote_count", 0) * 0.02
                parseSingleCard(c, mType, "")?.let { rawCards.add(pop to it) }
            }
        }
        val sortedCredits = rawCards
            .sortedByDescending { it.first }
            .map { it.second }
            .distinctBy { it.mediaKey }
            .take(40)

        PersonDetails(
            id = personId,
            name = json.optString("name"),
            biography = json.optString("biography"),
            photoUrl = buildImageUrl(PROFILE_BASE, json.optString("profile_path")),
            knownFor = json.optString("known_for_department"),
            birthYear = json.optString("birthday").take(4),
            credits = sortedCredits
        ).also { built ->
            synchronized(personCache) {
                if (personCache.size >= 40 && !personCache.containsKey(personId)) {
                    personCache.keys.firstOrNull()?.let { personCache.remove(it) }
                }
                personCache[personId] = built
            }
        }
    }

    suspend fun checkLatestAiredEpisode(tvId: Int): Pair<Int, Int>? = withContext(Dispatchers.IO) {
        val json = fetchApiJson("/tv/$tvId") ?: return@withContext null
        val lastEp = json.optJSONObject("last_episode_to_air") ?: return@withContext null
        val s = lastEp.optInt("season_number", 0)
        val e = lastEp.optInt("episode_number", 0)
        if (s > 0 && e > 0) (s to e) else null
    }

    private fun parseMediaCards(arr: JSONArray?, fallbackType: String, defaultBadge: String): List<MediaCard> {
        if (arr == null) return emptyList()
        val today = LocalDate.now().toString()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val mType = o.optString("media_type").ifBlank { fallbackType }
                if (mType != "movie" && mType != "tv") continue
                parseSingleCard(o, mType, defaultBadge, today)?.let { add(it) }
            }
        }
    }

    private fun parseSingleCard(
        o: JSONObject,
        mediaType: String,
        defaultBadge: String,
        today: String = LocalDate.now().toString()
    ): MediaCard? {
        val id = o.optInt("id", 0)
        if (id <= 0) return null
        val title = if (mediaType == "tv") {
            o.optString("name").ifBlank { o.optString("original_name") }
        } else {
            o.optString("title").ifBlank { o.optString("original_title") }
        }
        if (title.isBlank()) return null
        val posterPath = o.optString("poster_path")
        val backdropPath = o.optString("backdrop_path")
        if (posterPath.isBlank() && backdropPath.isBlank()) return null

        val orig = if (mediaType == "tv") o.optString("original_name") else o.optString("original_title")
        val relDate = if (mediaType == "tv") o.optString("first_air_date") else o.optString("release_date")
        val computedBadge = when {
            relDate.isNotBlank() && relDate > today -> "СКОРО · ${relDate.substring(5).replace('-', '.')}"
            defaultBadge.isNotBlank() -> defaultBadge
            else -> ""
        }

        return MediaCard(
            id = id,
            mediaType = mediaType,
            title = title,
            originalTitle = orig,
            posterUrl = buildImageUrl(POSTER_BASE, posterPath),
            backdropUrl = buildImageUrl(BACKDROP_BASE, backdropPath),
            year = relDate.take(4),
            rating = o.optDouble("vote_average", 0.0),
            releaseDate = relDate,
            overview = o.optString("overview"),
            badge = computedBadge
        )
    }

    private fun buildImageUrl(base: String, path: String?): String {
        if (path.isNullOrBlank() || path == "null") return ""
        return if (path.startsWith("http")) path else "$base$path"
    }
}
