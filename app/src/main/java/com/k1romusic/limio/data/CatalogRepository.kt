package com.k1romusic.limio.data

import com.k1romusic.limio.BuildConfig
import com.k1romusic.limio.model.CatalogFilterCatalog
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
import com.k1romusic.limio.util.optCleanString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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
        // Standard edition uses crisp w500 (500x750px) posters for razor-sharp 1080p/4K TV rendering;
        // Lite edition uses compact w342 (342x513px) for 1-2 GB TV boxes.
        private val POSTER_BASE = if (BuildConfig.IS_LITE_EDITION) {
            "http://nmtmdb.duckdns.org/t/p/w342"
        } else {
            "http://nmtmdb.duckdns.org/t/p/w500"
        }
        private val BACKDROP_BASE = if (BuildConfig.IS_LITE_EDITION) {
            "http://nmtmdb.duckdns.org/t/p/w780"
        } else {
            "http://nmtmdb.duckdns.org/t/p/w1280"
        }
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

    private suspend fun fetchApiJson(pathAndQuery: String): JSONObject? {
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
            val raw = LimioNetwork.getStringCancellable(url)
            if (!raw.isNullOrBlank()) {
                val parsed = runCatching { JSONObject(raw) }.getOrNull()
                if (parsed != null && !parsed.has("status_code")) {
                    activeMirrorIndex = idx
                    synchronized(endpointCache) {
                        if (endpointCache.size >= 80 && !endpointCache.containsKey(pathAndQuery)) {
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

    private data class ShelfSpec(
        val id: String,
        val title: String,
        val endpoint: String,
        val secondaryEndpoint: String = "",
        val defaultType: String = "",
        val badgeHint: String = "",
        val strictNoveltyMovie: Boolean = false,
        val strictNoveltySeries: Boolean = false,
        val openSection: NavSection? = null,
        val openPresetId: String = "all",
        val openGenreId: String = ""
    )

    internal fun noveltyWindowStart(now: LocalDate): LocalDate =
        if (now.monthValue >= 4) LocalDate.of(now.year, 1, 1) else now.minusMonths(4)

    internal fun filterStrictNoveltyMovies(
        cards: List<MediaCard>,
        minYear: Int,
        maxYear: Int
    ): List<MediaCard> = cards.filter { card ->
        val y = card.year.toIntOrNull() ?: return@filter false
        y in minYear..maxYear
    }

    internal fun mergeStrictNoveltySeries(
        premieredThisYear: List<MediaCard>,
        airingNewSeason: List<MediaCard>,
        minYear: Int,
        maxYear: Int
    ): List<MediaCard> {
        val strictNew = premieredThisYear.filter { card ->
            val y = card.year.toIntOrNull() ?: return@filter false
            y in minYear..maxYear
        }.map { card ->
            if (card.badge.isBlank()) card.copy(badge = "НОВИНКА") else card
        }
        val returningSeasons = airingNewSeason.mapNotNull { card ->
            val y = card.year.toIntOrNull() ?: return@mapNotNull null
            if (y > maxYear) return@mapNotNull null
            val badge = when {
                card.badge.startsWith("СКОРО") -> card.badge
                y >= minYear -> "НОВИНКА"
                else -> "НОВЫЙ СЕЗОН"
            }
            card.copy(badge = badge)
        }
        return (strictNew + returningSeasons).distinctBy { it.mediaKey }
    }

    private fun buildYearQueryParams(
        mediaType: String,
        yearId: String,
        today: String
    ): String {
        val opt = CatalogFilterCatalog.findYearOption(yearId) ?: return ""
        val start = opt.startYear ?: return ""
        val end = opt.endYear ?: start
        val dateField = if (mediaType == "tv") "first_air_date" else "primary_release_date"
        val startDate = "$start-01-01"
        val endDate = if (end >= LocalDate.now().year) today else "$end-12-31"
        return "&$dateField.gte=$startDate&$dateField.lte=$endDate"
    }

    suspend fun loadSectionRows(
        section: NavSection,
        maxRows: Int = Int.MAX_VALUE,
        maxConcurrency: Int = Int.MAX_VALUE,
        shouldYield: (() -> Boolean)? = null
    ): List<CatalogRow> = withContext(Dispatchers.IO) {
        val now = LocalDate.now()
        val curYear = now.year
        val today = now.toString()
        val noveltyStart = noveltyWindowStart(now).toString()
        val minNoveltyYear = noveltyWindowStart(now).year
        val recentSeasonStart = now.minusDays(75).toString()

        val specs: List<ShelfSpec> = when (section) {
            NavSection.HOME -> listOf(
                ShelfSpec(
                    id = "home_mov_foreign_new",
                    title = "Новинки зарубежного кино $curYear",
                    endpoint = "/discover/movie?without_origin_country=RU&without_genres=16&primary_release_date.gte=$noveltyStart&primary_release_date.lte=$today&sort_by=popularity.desc&vote_count.gte=15&page=1",
                    defaultType = "movie",
                    badgeHint = "НОВИНКА",
                    strictNoveltyMovie = true,
                    openSection = NavSection.MOVIES,
                    openPresetId = "foreign_new"
                ),
                ShelfSpec(
                    id = "home_mov_ru_new",
                    title = "Новые российские фильмы $curYear",
                    endpoint = "/discover/movie?with_origin_country=RU&without_genres=16&primary_release_date.gte=$noveltyStart&primary_release_date.lte=$today&sort_by=popularity.desc&vote_count.gte=1&page=1",
                    defaultType = "movie",
                    badgeHint = "НОВИНКА",
                    strictNoveltyMovie = true,
                    openSection = NavSection.MOVIES,
                    openPresetId = "ru_new"
                ),
                ShelfSpec(
                    id = "home_tv_foreign_new",
                    title = "Новые зарубежные сериалы $curYear",
                    endpoint = "/discover/tv?without_origin_country=RU,KR,CN,JP&without_genres=16,10764,10767&first_air_date.gte=$noveltyStart&first_air_date.lte=$today&sort_by=popularity.desc&vote_count.gte=5&page=1",
                    secondaryEndpoint = "/discover/tv?without_origin_country=RU,KR,CN,JP&without_genres=16,10764,10767&air_date.gte=$recentSeasonStart&air_date.lte=$today&sort_by=popularity.desc&vote_count.gte=15&page=1",
                    defaultType = "tv",
                    strictNoveltySeries = true,
                    openSection = NavSection.SERIES,
                    openPresetId = "foreign_new"
                ),
                ShelfSpec(
                    id = "home_tv_ru_new",
                    title = "Новые российские сериалы $curYear",
                    endpoint = "/discover/tv?with_origin_country=RU&without_genres=16,10764,10767&first_air_date.gte=$noveltyStart&first_air_date.lte=$today&sort_by=popularity.desc&vote_count.gte=1&page=1",
                    secondaryEndpoint = "/discover/tv?with_origin_country=RU&without_genres=16,10764,10767&air_date.gte=$recentSeasonStart&air_date.lte=$today&sort_by=popularity.desc&vote_count.gte=2&page=1",
                    defaultType = "tv",
                    strictNoveltySeries = true,
                    openSection = NavSection.SERIES,
                    openPresetId = "ru_new"
                ),
                ShelfSpec(
                    id = "home_anim_new",
                    title = "Новые мультфильмы и аниме $curYear",
                    endpoint = "/discover/movie?with_genres=16&primary_release_date.gte=$noveltyStart&primary_release_date.lte=$today&sort_by=popularity.desc&vote_count.gte=5&page=1",
                    defaultType = "movie",
                    badgeHint = "НОВИНКА",
                    strictNoveltyMovie = true,
                    openSection = NavSection.ANIMATION,
                    openPresetId = "anim_new"
                ),
                ShelfSpec(
                    id = "home_upcoming",
                    title = "Скоро выходят (Премьеры)",
                    endpoint = "/discover/movie?without_genres=16&primary_release_date.gte=${now.plusDays(1)}&primary_release_date.lte=${now.plusMonths(4)}&sort_by=popularity.desc&page=1",
                    defaultType = "movie",
                    badgeHint = "СКОРО"
                ),
                ShelfSpec(
                    id = "home_top_movies",
                    title = "Золотой фонд кино",
                    endpoint = "/movie/top_rated?page=1",
                    defaultType = "movie",
                    openSection = NavSection.MOVIES,
                    openPresetId = "top_rated"
                )
            )

            NavSection.MOVIES -> listOf(
                ShelfSpec(
                    id = "mov_new",
                    title = "Новинки кино $curYear",
                    endpoint = "/discover/movie?without_genres=16&primary_release_date.gte=$noveltyStart&primary_release_date.lte=$today&sort_by=popularity.desc&vote_count.gte=10&page=1",
                    defaultType = "movie",
                    badgeHint = "НОВИНКА",
                    strictNoveltyMovie = true,
                    openSection = NavSection.MOVIES,
                    openPresetId = "new_cinema"
                ),
                ShelfSpec(
                    id = "mov_ru_new",
                    title = "Новые российские фильмы $curYear",
                    endpoint = "/discover/movie?with_origin_country=RU&without_genres=16&primary_release_date.gte=$noveltyStart&primary_release_date.lte=$today&sort_by=popularity.desc&vote_count.gte=1&page=1",
                    defaultType = "movie",
                    badgeHint = "НОВИНКА",
                    strictNoveltyMovie = true,
                    openSection = NavSection.MOVIES,
                    openPresetId = "ru_new"
                ),
                ShelfSpec(
                    id = "mov_foreign_pop",
                    title = "Популярные зарубежные фильмы",
                    endpoint = "/discover/movie?without_origin_country=RU&without_genres=16&sort_by=popularity.desc&vote_count.gte=40&page=1",
                    defaultType = "movie",
                    openSection = NavSection.MOVIES,
                    openPresetId = "popular"
                ),
                ShelfSpec(
                    id = "mov_ru_pop",
                    title = "Популярные российские фильмы",
                    endpoint = "/discover/movie?with_origin_country=RU&without_genres=16&sort_by=popularity.desc&vote_count.gte=8&page=1",
                    defaultType = "movie",
                    openSection = NavSection.MOVIES,
                    openPresetId = "ru_popular"
                ),
                ShelfSpec(
                    id = "mov_top",
                    title = "Золотой фонд кино (Высший рейтинг)",
                    endpoint = "/movie/top_rated?page=1",
                    defaultType = "movie",
                    openSection = NavSection.MOVIES,
                    openPresetId = "top_rated"
                )
            )

            NavSection.SERIES -> listOf(
                ShelfSpec(
                    id = "tv_ru_new",
                    title = "Новые российские сериалы $curYear",
                    endpoint = "/discover/tv?with_origin_country=RU&without_genres=16,10764,10767&first_air_date.gte=$noveltyStart&first_air_date.lte=$today&sort_by=popularity.desc&vote_count.gte=1&page=1",
                    secondaryEndpoint = "/discover/tv?with_origin_country=RU&without_genres=16,10764,10767&air_date.gte=$recentSeasonStart&air_date.lte=$today&sort_by=popularity.desc&vote_count.gte=2&page=1",
                    defaultType = "tv",
                    strictNoveltySeries = true,
                    openSection = NavSection.SERIES,
                    openPresetId = "ru_new"
                ),
                ShelfSpec(
                    id = "tv_foreign_new",
                    title = "Новые зарубежные сериалы и сезоны $curYear",
                    endpoint = "/discover/tv?without_origin_country=RU,KR,CN,JP&without_genres=16,10764,10767&first_air_date.gte=$noveltyStart&first_air_date.lte=$today&sort_by=popularity.desc&vote_count.gte=5&page=1",
                    secondaryEndpoint = "/discover/tv?without_origin_country=RU,KR,CN,JP&without_genres=16,10764,10767&air_date.gte=$recentSeasonStart&air_date.lte=$today&sort_by=popularity.desc&vote_count.gte=15&page=1",
                    defaultType = "tv",
                    strictNoveltySeries = true,
                    openSection = NavSection.SERIES,
                    openPresetId = "foreign_new"
                ),
                ShelfSpec(
                    id = "tv_ru_pop",
                    title = "Популярные российские сериалы",
                    endpoint = "/discover/tv?with_origin_country=RU&without_genres=16,10764,10767&sort_by=popularity.desc&vote_count.gte=3&page=1",
                    defaultType = "tv",
                    openSection = NavSection.SERIES,
                    openPresetId = "ru_popular"
                ),
                ShelfSpec(
                    id = "tv_foreign_pop",
                    title = "Популярные зарубежные сериалы",
                    endpoint = "/discover/tv?without_origin_country=RU,KR,CN,JP&without_genres=16,10764,10767&sort_by=popularity.desc&vote_count.gte=25&page=1",
                    defaultType = "tv",
                    openSection = NavSection.SERIES,
                    openPresetId = "foreign_popular"
                ),
                ShelfSpec(
                    id = "tv_doramas",
                    title = "Дорамы (Корея, Китай, Япония)",
                    endpoint = "/discover/tv?with_origin_country=KR%7CCN%7CJP&without_genres=16,10764,10767,99&first_air_date.gte=$noveltyStart&first_air_date.lte=$today&sort_by=popularity.desc&vote_count.gte=1&page=1",
                    secondaryEndpoint = "/discover/tv?with_origin_country=KR%7CCN%7CJP&without_genres=16,10764,10767,99&sort_by=popularity.desc&vote_count.gte=5&page=1",
                    defaultType = "tv",
                    openSection = NavSection.DORAMAS,
                    openPresetId = "all"
                ),
                ShelfSpec(
                    id = "tv_shows",
                    title = "Шоу, реалити и документальные",
                    endpoint = "/discover/tv?with_genres=10764%7C10767%7C99&sort_by=popularity.desc&page=1",
                    defaultType = "tv",
                    openSection = NavSection.SERIES,
                    openPresetId = "shows"
                ),
                ShelfSpec(
                    id = "tv_top",
                    title = "Высший рейтинг зрителей",
                    endpoint = "/tv/top_rated?page=1",
                    defaultType = "tv",
                    openSection = NavSection.SERIES,
                    openPresetId = "top_rated"
                )
            )

            NavSection.ANIMATION -> listOf(
                ShelfSpec(
                    id = "anim_new",
                    title = "Новинки мультфильмов и аниме $curYear",
                    endpoint = "/discover/movie?with_genres=16&primary_release_date.gte=$noveltyStart&primary_release_date.lte=$today&sort_by=popularity.desc&vote_count.gte=5&page=1",
                    defaultType = "movie",
                    badgeHint = "НОВИНКА",
                    strictNoveltyMovie = true,
                    openSection = NavSection.ANIMATION,
                    openPresetId = "anim_new"
                ),
                ShelfSpec(
                    id = "anim_movies",
                    title = "Полнометражные мультфильмы",
                    endpoint = "/discover/movie?with_genres=16&sort_by=popularity.desc&page=1",
                    defaultType = "movie",
                    openSection = NavSection.ANIMATION,
                    openPresetId = "anim_movies"
                ),
                ShelfSpec(
                    id = "anime_tv",
                    title = "Популярное аниме",
                    endpoint = "/discover/tv?with_genres=16&with_origin_country=JP&sort_by=popularity.desc&page=1",
                    defaultType = "tv",
                    openSection = NavSection.ANIMATION,
                    openPresetId = "anime"
                ),
                ShelfSpec(
                    id = "anim_tv",
                    title = "Мультсериалы для всей семьи",
                    endpoint = "/discover/tv?with_genres=16&without_origin_country=JP&sort_by=popularity.desc&page=1",
                    defaultType = "tv",
                    openSection = NavSection.ANIMATION,
                    openPresetId = "anim_tv"
                )
            )

            NavSection.TRAILERS -> listOf(
                ShelfSpec("tr_upcoming", "Трейлеры самых ожидаемых премьер", "/movie/upcoming?page=1", defaultType = "movie"),
                ShelfSpec("tr_now_movies", "Трейлеры новинок кино $curYear", "/discover/movie?without_genres=16&primary_release_date.gte=$noveltyStart&primary_release_date.lte=$today&sort_by=popularity.desc&page=1", defaultType = "movie", strictNoveltyMovie = true),
                ShelfSpec("tr_trend_tv", "Трейлеры главных сериалов", "/trending/tv/week?page=1", defaultType = "tv")
            )

            NavSection.ANNOUNCEMENTS -> listOf(
                ShelfSpec("airing_today", "Новые серии вышли сегодня", "/tv/airing_today?page=1", defaultType = "tv", badgeHint = "НОВЫЕ СЕРИИ"),
                ShelfSpec("on_the_air", "Свежие сезоны в эфире", "/tv/on_the_air?page=1", defaultType = "tv", badgeHint = "НОВЫЙ СЕЗОН"),
                ShelfSpec("upcoming_movies", "Скоро выходят (Анонсы)", "/movie/upcoming?page=1", defaultType = "movie", badgeHint = "СКОРО")
            )

            NavSection.DORAMAS -> listOf(
                ShelfSpec(
                    id = "dor_new_all",
                    title = "Новые дорамы $curYear",
                    endpoint = "/discover/tv?with_origin_country=KR%7CCN%7CJP%7CTW%7CTH&without_genres=16,10764,10767,99&first_air_date.gte=$noveltyStart&first_air_date.lte=$today&sort_by=popularity.desc&vote_count.gte=1&page=1",
                    secondaryEndpoint = "/discover/tv?with_origin_country=KR%7CCN%7CJP%7CTW%7CTH&without_genres=16,10764,10767,99&air_date.gte=$recentSeasonStart&air_date.lte=$today&sort_by=popularity.desc&vote_count.gte=2&page=1",
                    defaultType = "tv",
                    strictNoveltySeries = true,
                    openSection = NavSection.DORAMAS,
                    openPresetId = "new_doramas"
                ),
                ShelfSpec(
                    id = "dor_kr_new",
                    title = "Новые корейские дорамы $curYear",
                    endpoint = "/discover/tv?with_origin_country=KR&without_genres=16,10764,10767,99&first_air_date.gte=$noveltyStart&first_air_date.lte=$today&sort_by=popularity.desc&vote_count.gte=1&page=1",
                    secondaryEndpoint = "/discover/tv?with_origin_country=KR&without_genres=16,10764,10767,99&air_date.gte=$recentSeasonStart&air_date.lte=$today&sort_by=popularity.desc&vote_count.gte=2&page=1",
                    defaultType = "tv",
                    strictNoveltySeries = true,
                    openSection = NavSection.DORAMAS,
                    openPresetId = "kr_new"
                ),
                ShelfSpec(
                    id = "dor_kr_pop",
                    title = "Популярные корейские дорамы (K-Drama)",
                    endpoint = "/discover/tv?with_origin_country=KR&without_genres=16,10764,10767,99&sort_by=popularity.desc&vote_count.gte=5&page=1",
                    defaultType = "tv",
                    openSection = NavSection.DORAMAS,
                    openPresetId = "kr"
                ),
                ShelfSpec(
                    id = "dor_cn_jp",
                    title = "Китайские и японские дорамы",
                    endpoint = "/discover/tv?with_origin_country=CN%7CJP%7CTW&without_genres=16,10764,10767,99&sort_by=popularity.desc&vote_count.gte=3&page=1",
                    defaultType = "tv",
                    openSection = NavSection.DORAMAS,
                    openPresetId = "cn"
                ),
                ShelfSpec(
                    id = "dor_top",
                    title = "Золотой фонд дорам (Высший рейтинг)",
                    endpoint = "/discover/tv?with_origin_country=KR%7CCN%7CJP&without_genres=16,10764,10767,99&sort_by=vote_average.desc&vote_count.gte=80&page=1",
                    defaultType = "tv",
                    openSection = NavSection.DORAMAS,
                    openPresetId = "top_rated"
                )
            )

            NavSection.SHOWS -> listOf(
                ShelfSpec("show_reality", "Реалити и популярные ТВ-шоу", "/discover/tv?with_genres=10764&sort_by=popularity.desc&page=1", defaultType = "tv"),
                ShelfSpec("show_doc_tv", "Документальные сериалы", "/discover/tv?with_genres=99&sort_by=popularity.desc&page=1", defaultType = "tv")
            )

            else -> emptyList()
        }

        val activeSpecs = if (maxRows in 1 until specs.size) specs.take(maxRows) else specs
        val limiter = if (maxConcurrency in 1 until activeSpecs.size) Semaphore(maxConcurrency) else null

        coroutineScope {
            activeSpecs.map { spec ->
                async {
                    suspend fun loadSpec(): CatalogRow? {
                        if (shouldYield != null) {
                            var waited = 0
                            while (shouldYield() && waited < 40) {
                                delay(160L)
                                waited++
                            }
                        }
                        val defaultType = spec.defaultType.ifBlank {
                            if (spec.endpoint.contains("/tv") || spec.endpoint.contains("discover/tv")) "tv" else "movie"
                        }
                        val json1 = fetchApiJson(spec.endpoint)
                        val primaryItems = parseMediaCards(json1?.optJSONArray("results"), defaultType, spec.badgeHint)
                        val items = when {
                            spec.strictNoveltyMovie -> filterStrictNoveltyMovies(primaryItems, minNoveltyYear, curYear)
                            spec.strictNoveltySeries -> {
                                val secondaryItems = if (spec.secondaryEndpoint.isNotBlank()) {
                                    val json2 = fetchApiJson(spec.secondaryEndpoint)
                                    parseMediaCards(json2?.optJSONArray("results"), defaultType, "")
                                } else emptyList()
                                mergeStrictNoveltySeries(primaryItems, secondaryItems, minNoveltyYear, curYear)
                            }
                            spec.secondaryEndpoint.isNotBlank() -> {
                                val json2 = fetchApiJson(spec.secondaryEndpoint)
                                val secondaryItems = parseMediaCards(json2?.optJSONArray("results"), defaultType, "")
                                (primaryItems + secondaryItems).distinctBy { it.mediaKey }
                            }
                            else -> primaryItems
                        }
                        return if (items.isNotEmpty()) {
                            CatalogRow(
                                id = spec.id,
                                title = spec.title,
                                items = items,
                                openSection = spec.openSection,
                                openPresetId = spec.openPresetId,
                                openGenreId = spec.openGenreId
                            )
                        } else null
                    }
                    if (limiter != null) {
                        limiter.withPermit { loadSpec() }
                    } else {
                        loadSpec()
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    suspend fun loadFilteredCatalogCards(
        section: NavSection,
        presetId: String,
        genreId: String,
        yearId: String = ""
    ): List<MediaCard> = withContext(Dispatchers.IO) {
        val now = LocalDate.now()
        val curYear = now.year
        val today = now.toString()
        val noveltyStart = noveltyWindowStart(now).toString()
        val minNoveltyYear = noveltyWindowStart(now).year
        val recentSeasonStart = now.minusDays(75).toString()
        val genreParam = if (genreId.isNotBlank()) "&with_genres=$genreId" else ""
        val hasExplicitYear = CatalogFilterCatalog.findYearOption(yearId) != null

        val isAnimTvPreset = section == NavSection.ANIMATION && (presetId == "anime" || presetId == "anim_tv")
        val defaultType = when {
            section == NavSection.MOVIES -> "movie"
            section == NavSection.ANIMATION && !isAnimTvPreset -> "movie"
            else -> "tv"
        }
        val yearParam = buildYearQueryParams(defaultType, yearId, today)
        val isNovelty = !hasExplicitYear && CatalogFilterCatalog.isNoveltyPreset(section, presetId)
        val badgeHint = if (isNovelty) "НОВИНКА" else ""

        // Series & Doramas novelty presets merge brand-new current-year series + currently airing new seasons
        if ((section == NavSection.SERIES || section == NavSection.DORAMAS) && isNovelty) {
            val originParam = when {
                section == NavSection.DORAMAS && presetId == "kr_new" -> "&with_origin_country=KR"
                section == NavSection.DORAMAS -> "&with_origin_country=KR%7CCN%7CJP%7CTW%7CTH"
                presetId == "ru_new" -> "&with_origin_country=RU"
                presetId == "foreign_new" -> "&without_origin_country=RU,KR,CN,JP"
                else -> ""
            }
            val excludedGenres = if (section == NavSection.DORAMAS) "16,10764,10767,99" else "16,10764,10767"
            val minVotesNew = if (presetId == "ru_new" || section == NavSection.DORAMAS) 1 else 4
            val minVotesSeason = if (presetId == "ru_new" || section == NavSection.DORAMAS) 1 else 10
            val base = "/discover/tv?without_genres=$excludedGenres$originParam$genreParam&sort_by=popularity.desc"
            val (newPremieres, activeSeasons) = coroutineScope {
                val p1 = async {
                    val a = fetchApiJson("$base&first_air_date.gte=$noveltyStart&first_air_date.lte=$today&vote_count.gte=$minVotesNew&page=1")
                    val b = fetchApiJson("$base&first_air_date.gte=$noveltyStart&first_air_date.lte=$today&vote_count.gte=$minVotesNew&page=2")
                    parseMediaCards(a?.optJSONArray("results"), "tv", "НОВИНКА") +
                        parseMediaCards(b?.optJSONArray("results"), "tv", "НОВИНКА")
                }
                val p2 = async {
                    val a = fetchApiJson("$base&air_date.gte=$recentSeasonStart&air_date.lte=$today&vote_count.gte=$minVotesSeason&page=1")
                    parseMediaCards(a?.optJSONArray("results"), "tv", "")
                }
                p1.await() to p2.await()
            }
            return@withContext mergeStrictNoveltySeries(newPremieres, activeSeasons, minNoveltyYear, curYear)
        }

        fun endpointForPage(page: Int): String = when (section) {
            NavSection.MOVIES -> when (presetId) {
                "new_cinema" ->
                    "/discover/movie?without_genres=16$genreParam${if (hasExplicitYear) yearParam else "&primary_release_date.gte=$noveltyStart&primary_release_date.lte=$today"}&sort_by=popularity.desc&vote_count.gte=5&page=$page"
                "ru_new" ->
                    "/discover/movie?with_origin_country=RU&without_genres=16$genreParam${if (hasExplicitYear) yearParam else "&primary_release_date.gte=$noveltyStart&primary_release_date.lte=$today"}&sort_by=popularity.desc&vote_count.gte=1&page=$page"
                "foreign_new" ->
                    "/discover/movie?without_origin_country=RU&without_genres=16$genreParam${if (hasExplicitYear) yearParam else "&primary_release_date.gte=$noveltyStart&primary_release_date.lte=$today"}&sort_by=popularity.desc&vote_count.gte=10&page=$page"
                "ru_popular" ->
                    "/discover/movie?with_origin_country=RU&without_genres=16$genreParam$yearParam&sort_by=popularity.desc&vote_count.gte=3&page=$page"
                "foreign_popular" ->
                    "/discover/movie?without_origin_country=RU&without_genres=16$genreParam$yearParam&sort_by=popularity.desc&vote_count.gte=30&page=$page"
                "top_rated" ->
                    "/discover/movie?without_genres=16$genreParam$yearParam&sort_by=vote_average.desc&vote_count.gte=250&page=$page"
                else -> // "popular" or "all"
                    "/discover/movie?without_genres=16$genreParam$yearParam&sort_by=popularity.desc&vote_count.gte=15&page=$page"
            }

            NavSection.SERIES -> when (presetId) {
                "new_episodes" ->
                    "/discover/tv?without_genres=16,10764,10767$genreParam&air_date.gte=${now.minusDays(21)}&air_date.lte=$today&sort_by=popularity.desc&page=$page"
                "ru_popular" ->
                    "/discover/tv?with_origin_country=RU&without_genres=16,10764,10767$genreParam$yearParam&sort_by=popularity.desc&vote_count.gte=2&page=$page"
                "foreign_popular" ->
                    "/discover/tv?without_origin_country=RU,KR,CN,JP&without_genres=16,10764,10767$genreParam$yearParam&sort_by=popularity.desc&vote_count.gte=20&page=$page"
                "doramas" ->
                    "/discover/tv?with_origin_country=KR%7CCN%7CJP%7CTW%7CTH&without_genres=16,10764,10767,99$genreParam$yearParam&sort_by=popularity.desc&vote_count.gte=3&page=$page"
                "shows" -> {
                    val showGenre = if (genreId.isNotBlank()) "&with_genres=$genreId" else "&with_genres=10764%7C10767%7C99"
                    "/discover/tv?without_genres=16$showGenre$yearParam&sort_by=popularity.desc&page=$page"
                }
                "top_rated" ->
                    "/discover/tv?without_genres=16,10764,10767$genreParam$yearParam&sort_by=vote_average.desc&vote_count.gte=150&page=$page"
                else ->
                    "/discover/tv?without_genres=16,10764,10767$genreParam$yearParam&sort_by=popularity.desc&vote_count.gte=10&page=$page"
            }

            NavSection.ANIMATION -> {
                val combinedAnimGenre = if (genreId.isNotBlank()) "16,$genreId" else "16"
                when (presetId) {
                    "anim_new" ->
                        "/discover/movie?with_genres=$combinedAnimGenre${if (hasExplicitYear) yearParam else "&primary_release_date.gte=$noveltyStart&primary_release_date.lte=$today"}&sort_by=popularity.desc&vote_count.gte=3&page=$page"
                    "anime" ->
                        "/discover/tv?with_genres=$combinedAnimGenre&with_origin_country=JP$yearParam&sort_by=popularity.desc&page=$page"
                    "anim_tv" ->
                        "/discover/tv?with_genres=$combinedAnimGenre&without_origin_country=JP$yearParam&sort_by=popularity.desc&page=$page"
                    "anim_ru" ->
                        "/discover/movie?with_genres=$combinedAnimGenre&with_origin_country=RU$yearParam&sort_by=popularity.desc&page=$page"
                    "top_rated" ->
                        "/discover/movie?with_genres=$combinedAnimGenre$yearParam&sort_by=vote_average.desc&vote_count.gte=150&page=$page"
                    else ->
                        "/discover/movie?with_genres=$combinedAnimGenre$yearParam&sort_by=popularity.desc&page=$page"
                }
            }

            NavSection.DORAMAS -> when (presetId) {
                "new_doramas" ->
                    "/discover/tv?with_origin_country=KR%7CCN%7CJP%7CTW%7CTH&without_genres=16,10764,10767,99$genreParam${if (hasExplicitYear) yearParam else "&first_air_date.gte=$noveltyStart&first_air_date.lte=$today"}&sort_by=popularity.desc&vote_count.gte=1&page=$page"
                "kr_new" ->
                    "/discover/tv?with_origin_country=KR&without_genres=16,10764,10767,99$genreParam${if (hasExplicitYear) yearParam else "&first_air_date.gte=$noveltyStart&first_air_date.lte=$today"}&sort_by=popularity.desc&vote_count.gte=1&page=$page"
                "top_rated" ->
                    "/discover/tv?with_origin_country=KR%7CCN%7CJP%7CTW%7CTH&without_genres=16,10764,10767,99$genreParam$yearParam&sort_by=vote_average.desc&vote_count.gte=60&page=$page"
                "kr" ->
                    "/discover/tv?with_origin_country=KR&without_genres=16,10764,10767,99$genreParam$yearParam&sort_by=popularity.desc&vote_count.gte=3&page=$page"
                "cn" ->
                    "/discover/tv?with_origin_country=CN%7CTW&without_genres=16,10764,10767,99$genreParam$yearParam&sort_by=popularity.desc&vote_count.gte=2&page=$page"
                "jp" ->
                    "/discover/tv?with_origin_country=JP&without_genres=16,10764,10767,99$genreParam$yearParam&sort_by=popularity.desc&vote_count.gte=3&page=$page"
                else ->
                    "/discover/tv?with_origin_country=KR%7CCN%7CJP%7CTW%7CTH&without_genres=16,10764,10767,99$genreParam$yearParam&sort_by=popularity.desc&vote_count.gte=4&page=$page"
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
        val combined = pages.flatten().distinctBy { it.mediaKey }
        if (isNovelty && defaultType == "movie") {
            filterStrictNoveltyMovies(combined, minNoveltyYear, curYear)
        } else {
            combined
        }
    }

    suspend fun searchMulti(query: String): List<MediaCard> =
        searchWithFilters(query = query, mediaTypeFilter = "", genreId = "", yearId = "")

    suspend fun searchWithFilters(
        query: String,
        mediaTypeFilter: String,
        genreId: String,
        yearId: String
    ): List<MediaCard> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        val yearOpt = CatalogFilterCatalog.findYearOption(yearId)
        val hasFilters = mediaTypeFilter.isNotBlank() || genreId.isNotBlank() || yearOpt != null

        if (clean.length < 2 && !hasFilters) return@withContext emptyList()

        // Discovery mode inside Search: user picked Genre / Year / Type without typing a title!
        if (clean.length < 2) {
            val today = LocalDate.now().toString()
            val movYearParam = buildYearQueryParams("movie", yearId, today)
            val tvYearParam = buildYearQueryParams("tv", yearId, today)
            val movGenre = when {
                mediaTypeFilter == "animation" && genreId.isNotBlank() -> "&with_genres=16,$genreId"
                mediaTypeFilter == "animation" -> "&with_genres=16"
                genreId.isNotBlank() -> "&with_genres=$genreId&without_genres=16"
                else -> "&without_genres=16"
            }
            val tvMappedGenre = CatalogFilterCatalog.tvGenreIdForUnified(genreId)
            val tvGenre = when {
                mediaTypeFilter == "animation" && tvMappedGenre.isNotBlank() -> "&with_genres=16,$tvMappedGenre"
                mediaTypeFilter == "animation" -> "&with_genres=16"
                tvMappedGenre.isNotBlank() -> "&with_genres=$tvMappedGenre&without_genres=16,10764,10767"
                else -> "&without_genres=16,10764,10767"
            }

            return@withContext coroutineScope {
                val movDeferred = if (mediaTypeFilter != "tv") {
                    async {
                        val j1 = fetchApiJson("/discover/movie?sort_by=popularity.desc$movGenre$movYearParam&vote_count.gte=5&page=1")
                        val j2 = fetchApiJson("/discover/movie?sort_by=popularity.desc$movGenre$movYearParam&vote_count.gte=5&page=2")
                        parseMediaCards(j1?.optJSONArray("results"), "movie", "") +
                            parseMediaCards(j2?.optJSONArray("results"), "movie", "")
                    }
                } else null

                val tvDeferred = if (mediaTypeFilter != "movie") {
                    async {
                        val j1 = fetchApiJson("/discover/tv?sort_by=popularity.desc$tvGenre$tvYearParam&vote_count.gte=5&page=1")
                        val j2 = fetchApiJson("/discover/tv?sort_by=popularity.desc$tvGenre$tvYearParam&vote_count.gte=5&page=2")
                        parseMediaCards(j1?.optJSONArray("results"), "tv", "") +
                            parseMediaCards(j2?.optJSONArray("results"), "tv", "")
                    }
                } else null

                val movies = movDeferred?.await().orEmpty()
                val tv = tvDeferred?.await().orEmpty()
                // Interleave movies & TV cleanly when "Всё" is selected
                val merged = if (movies.isNotEmpty() && tv.isNotEmpty()) {
                    buildList {
                        val maxLen = maxOf(movies.size, tv.size)
                        for (i in 0 until maxLen) {
                            if (i < movies.size) add(movies[i])
                            if (i < tv.size) add(tv[i])
                        }
                    }
                } else {
                    movies + tv
                }
                merged.distinctBy { it.mediaKey }.take(48)
            }
        }

        // Text / Voice Search + optional Type / Genre / Year post-filters
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val rawCards = coroutineScope {
            val pages = if (hasFilters) listOf(1, 2) else listOf(1)
            pages.map { p ->
                async {
                    val json = fetchApiJson("/search/multi?query=$encoded&include_adult=false&page=$p")
                    val results = json?.optJSONArray("results") ?: return@async emptyList<MediaCard>()
                    val list = mutableListOf<MediaCard>()
                    for (i in 0 until results.length()) {
                        val o = results.optJSONObject(i) ?: continue
                        val mType = o.optCleanString("media_type")
                        if (mType == "movie" || mType == "tv") {
                            parseSingleCard(o, mType, "")?.let { list.add(it) }
                        } else if (mType == "person") {
                            val knownFor = o.optJSONArray("known_for")
                            if (knownFor != null) {
                                for (j in 0 until knownFor.length()) {
                                    val kf = knownFor.optJSONObject(j) ?: continue
                                    val kfType = kf.optCleanString("media_type", "movie")
                                    parseSingleCard(kf, kfType, "")?.let { list.add(it) }
                                }
                            }
                        }
                    }
                    list
                }
            }.awaitAll().flatten().distinctBy { it.mediaKey }
        }

        if (!hasFilters) return@withContext rawCards

        val wantedGenreInt = genreId.toIntOrNull()
        val wantedTvGenreInt = CatalogFilterCatalog.tvGenreIdForUnified(genreId).toIntOrNull()
        rawCards.filter { card ->
            val typeOk = when (mediaTypeFilter) {
                "movie" -> card.mediaType == "movie" && !card.genreIds.contains(16)
                "tv" -> card.mediaType == "tv" && !card.genreIds.contains(16)
                "animation" -> card.genreIds.contains(16)
                else -> true
            }
            val genreOk = when {
                wantedGenreInt == null -> true
                card.mediaType == "tv" -> card.genreIds.contains(wantedGenreInt) ||
                    (wantedTvGenreInt != null && card.genreIds.contains(wantedTvGenreInt))
                else -> card.genreIds.contains(wantedGenreInt)
            }
            val yearOk = if (yearOpt?.startYear != null) {
                val y = card.year.toIntOrNull()
                y != null && y in yearOpt.startYear..(yearOpt.endYear ?: yearOpt.startYear)
            } else true
            typeOk && genreOk && yearOk
        }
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
            json.optCleanString("name").ifBlank { json.optCleanString("original_name") }
        } else {
            json.optCleanString("title").ifBlank { json.optCleanString("original_title") }
        }
        val origTitle = if (typePath == "tv") json.optCleanString("original_name") else json.optCleanString("original_title")
        val relDate = if (typePath == "tv") json.optCleanString("first_air_date") else json.optCleanString("release_date")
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
                    val c = arr.optJSONObject(i)?.optCleanString("name").orEmpty()
                    if (c.isNotBlank()) add(c)
                }
            }
        }.take(3).joinToString(", ")

        val genres = buildList {
            val arr = json.optJSONArray("genres")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val g = arr.optJSONObject(i)?.optCleanString("name").orEmpty()
                    if (g.isNotBlank()) add(g.replaceFirstChar { it.uppercase() })
                }
            }
        }

        val extIds = json.optJSONObject("external_ids")
        val imdbId = extIds?.optCleanString("imdb_id").orEmpty().ifBlank { json.optCleanString("imdb_id") }

        // ALL seasons 1..N sorted cleanly so Season 1 & 2 are ALWAYS accessible even when Season 3 drops!
        val seasons = mutableListOf<SeasonSummary>()
        if (typePath == "tv") {
            val sArr = json.optJSONArray("seasons")
            if (sArr != null) {
                val specials = mutableListOf<SeasonSummary>()
                val seenSeasons = HashSet<Int>()
                for (i in 0 until sArr.length()) {
                    val s = sArr.optJSONObject(i) ?: continue
                    val sNum = s.optInt("season_number", -1)
                    val epCount = s.optInt("episode_count", 0)
                    if (epCount <= 0 || sNum < 0 || !seenSeasons.add(sNum)) continue
                    val summary = SeasonSummary(
                        seasonNumber = sNum,
                        name = if (sNum > 0) "Сезон $sNum" else "Спецвыпуски",
                        episodeCount = epCount,
                        airDate = s.optCleanString("air_date"),
                        posterUrl = buildImageUrl(POSTER_BASE, s.optCleanString("poster_path"))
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
            franchiseTitle = collectionObj.optCleanString("name")
            if (colId > 0) {
                val colJson = fetchApiJson("/collection/$colId")
                val parts = parseMediaCards(colJson?.optJSONArray("parts"), "movie", "")
                    .sortedBy { it.releaseDate.ifBlank { "9999" } }
                franchiseParts.addAll(parts)
            }
        }

        // Cast + Creators/Directors
        val cast = parseCastMembers(json.optJSONObject("credits")?.optJSONArray("cast"))

        // Merge recommendations + similar (deduplicated, excluding current ID)
        val recs = parseMediaCards(json.optJSONObject("recommendations")?.optJSONArray("results"), typePath, "")
        val sim = parseMediaCards(json.optJSONObject("similar")?.optJSONArray("results"), typePath, "")
        val similarCombined = (recs + sim)
            .filter { it.id != id }
            .distinctBy { it.mediaKey }
            .take(20)

        val statusRaw = json.optCleanString("status")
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
            tagline = json.optCleanString("tagline"),
            overview = json.optCleanString("overview"),
            posterUrl = buildImageUrl(POSTER_BASE, json.optCleanString("poster_path")),
            backdropUrl = buildImageUrl(BACKDROP_BASE, json.optCleanString("backdrop_path")),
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
                val air = e.optCleanString("air_date")
                val released = air.isBlank() || air <= today
                val rawEpName = e.optCleanString("name")
                val cleanEpName = if (rawEpName.isBlank() || Regex("""^Episode\s+\d+$""", RegexOption.IGNORE_CASE).matches(rawEpName)) {
                    "Серия $epNum"
                } else {
                    rawEpName
                }
                add(
                    EpisodeItem(
                        seasonNumber = seasonNumber,
                        episodeNumber = epNum,
                        name = cleanEpName,
                        overview = e.optCleanString("overview"),
                        stillUrl = buildImageUrl(STILL_BASE, e.optCleanString("still_path")),
                        airDate = air,
                        runtimeMinutes = e.optInt("runtime", 0),
                        rating = e.optDouble("vote_average", 0.0),
                        isReleased = released
                    )
                )
            }
        }.distinctBy { it.episodeNumber }
        if (list.isNotEmpty()) {
            synchronized(episodesCache) {
                if (episodesCache.size >= 60 && !episodesCache.containsKey(cacheKey)) {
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
                val mType = c.optCleanString("media_type", "movie")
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
            name = json.optCleanString("name"),
            biography = json.optCleanString("biography"),
            photoUrl = buildImageUrl(PROFILE_BASE, json.optCleanString("profile_path")),
            knownFor = json.optCleanString("known_for_department"),
            birthYear = json.optCleanString("birthday").take(4),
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

    internal fun parseCastMembers(castArr: JSONArray?): List<CastMember> {
        if (castArr == null) return emptyList()
        val seenIds = HashSet<Int>()
        return buildList {
            for (i in 0 until castArr.length()) {
                if (size >= 20) break
                val c = castArr.optJSONObject(i) ?: continue
                val actorId = c.optInt("id", 0)
                val actorName = c.optCleanString("name")
                if (actorId <= 0 || actorName.isBlank() || !seenIds.add(actorId)) continue
                add(
                    CastMember(
                        id = actorId,
                        name = actorName,
                        role = c.optCleanString("character").ifBlank { "Актёр" },
                        photoUrl = buildImageUrl(PROFILE_BASE, c.optCleanString("profile_path"))
                    )
                )
            }
        }
    }

    internal fun parseMediaCards(arr: JSONArray?, fallbackType: String, defaultBadge: String): List<MediaCard> {
        if (arr == null) return emptyList()
        val today = LocalDate.now().toString()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val mType = o.optCleanString("media_type").ifBlank { fallbackType }
                if (mType != "movie" && mType != "tv") continue
                parseSingleCard(o, mType, defaultBadge, today)?.let { add(it) }
            }
        }.distinctBy { it.mediaKey }
    }

    internal fun parseSingleCard(
        o: JSONObject,
        mediaType: String,
        defaultBadge: String,
        today: String = LocalDate.now().toString()
    ): MediaCard? {
        val id = o.optInt("id", 0)
        if (id <= 0) return null
        val title = if (mediaType == "tv") {
            o.optCleanString("name").ifBlank { o.optCleanString("original_name") }
        } else {
            o.optCleanString("title").ifBlank { o.optCleanString("original_title") }
        }
        if (title.isBlank()) return null
        val posterPath = o.optCleanString("poster_path")
        val backdropPath = o.optCleanString("backdrop_path")
        if (posterPath.isBlank() && backdropPath.isBlank()) return null

        val orig = if (mediaType == "tv") o.optCleanString("original_name") else o.optCleanString("original_title")
        val relDate = if (mediaType == "tv") o.optCleanString("first_air_date") else o.optCleanString("release_date")
        val computedBadge = when {
            relDate.isNotBlank() && relDate > today -> {
                val shortDate = if (relDate.length >= 10) relDate.substring(5, 10).replace('-', '.') else relDate
                "СКОРО · $shortDate"
            }
            defaultBadge.isNotBlank() -> defaultBadge
            else -> ""
        }

        val parsedGenres = buildList {
            val gArr = o.optJSONArray("genre_ids")
            if (gArr != null) {
                for (gIdx in 0 until gArr.length()) {
                    val gVal = gArr.optInt(gIdx, 0)
                    if (gVal > 0) add(gVal)
                }
            }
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
            overview = o.optCleanString("overview"),
            badge = computedBadge,
            genreIds = parsedGenres
        )
    }

    private fun buildImageUrl(base: String, path: String?): String {
        if (path.isNullOrBlank() || path == "null") return ""
        return if (path.startsWith("http")) path else "$base$path"
    }
}
