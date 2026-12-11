package com.k1romusic.limio.model

import androidx.compose.runtime.Immutable
import java.time.LocalDate

enum class NavSection(
    val title: String,
    val subtitle: String,
    val showInSidebar: Boolean = true
) {
    SEARCH("Поиск", "Поиск по названию, актёру, жанру и году", showInSidebar = true),
    HOME("Главная", "Лучшие новинки и главные подборки", showInSidebar = true),
    TRAILERS("Трейлеры", "Русские трейлеры новинок кино, сериалов и скорых премьер", showInSidebar = false),
    ANNOUNCEMENTS("Анонсы", "Свежие серии и скорые премьеры", showInSidebar = false),
    MOVIES("Фильмы", "Новинки, российские и зарубежные фильмы · фильтры по жанру и году", showInSidebar = true),
    SERIES("Сериалы", "Новинки, свежие сезоны, российские, зарубежные, дорамы и шоу", showInSidebar = true),
    DORAMAS("Дорамы", "Новинки, корейские, китайские и японские дорамы · фильтры по жанру и году", showInSidebar = true),
    SHOWS("Шоу", "Телешоу, юмор, реалити и документальные фильмы", showInSidebar = false),
    ANIMATION("Мульт и Аниме", "Новинки, мультфильмы для всей семьи и аниме", showInSidebar = true),
    LIVE_TV("ТВ-каналы", "Прямой эфир и телепрограмма", showInSidebar = true),
    LIBRARY("Моё", "История просмотров и Избранное", showInSidebar = true);

    val supportsCatalogFilters: Boolean
        get() = this == MOVIES || this == SERIES || this == ANIMATION || this == DORAMAS

    companion object {
        val sidebarEntries: List<NavSection>
            get() = entries.filter { it.showInSidebar }
    }
}

data class CatalogPresetFilter(
    val id: String,
    val label: String,
    val isNovelty: Boolean = false
)

data class CatalogGenreOption(
    val id: String, // "" = Все жанры, or TMDB genre ID
    val label: String
)

data class CatalogYearOption(
    val id: String, // "" = Все годы
    val label: String,
    val startYear: Int? = null,
    val endYear: Int? = null
)

data class SearchMediaTypeFilter(
    val id: String, // "", "movie", "tv", "animation"
    val label: String
)

@Immutable
data class GenrePreviewTile(
    val id: String,
    val label: String,
    val subtitle: String,
    val genreId: String,
    val presetId: String = "all",
    val accentHex: Long
)

object CatalogFilterCatalog {
    fun currentYear(): Int = LocalDate.now().year

    fun presetsFor(section: NavSection): List<CatalogPresetFilter> {
        val y = currentYear()
        return when (section) {
            NavSection.MOVIES -> listOf(
                CatalogPresetFilter("all", "Все подборки"),
                CatalogPresetFilter("new_cinema", "Новинки $y", isNovelty = true),
                CatalogPresetFilter("ru_new", "Российские новинки", isNovelty = true),
                CatalogPresetFilter("foreign_new", "Зарубежные новинки", isNovelty = true),
                CatalogPresetFilter("popular", "Популярные"),
                CatalogPresetFilter("ru_popular", "Российские хиты"),
                CatalogPresetFilter("top_rated", "Золотой фонд")
            )

            NavSection.SERIES -> listOf(
                CatalogPresetFilter("all", "Все подборки"),
                CatalogPresetFilter("new_series", "Новинки $y", isNovelty = true),
                CatalogPresetFilter("ru_new", "Российские новинки", isNovelty = true),
                CatalogPresetFilter("foreign_new", "Зарубежные новинки", isNovelty = true),
                CatalogPresetFilter("ru_popular", "Российские хиты"),
                CatalogPresetFilter("foreign_popular", "Зарубежные хиты"),
                CatalogPresetFilter("doramas", "Дорамы"),
                CatalogPresetFilter("shows", "Шоу и реалити"),
                CatalogPresetFilter("top_rated", "Высший рейтинг")
            )

            NavSection.ANIMATION -> listOf(
                CatalogPresetFilter("all", "Все подборки"),
                CatalogPresetFilter("anim_new", "Новинки $y", isNovelty = true),
                CatalogPresetFilter("anim_movies", "Мультфильмы"),
                CatalogPresetFilter("anime", "Аниме"),
                CatalogPresetFilter("anim_tv", "Мультсериалы"),
                CatalogPresetFilter("anim_ru", "Российские"),
                CatalogPresetFilter("top_rated", "Высший рейтинг")
            )

            NavSection.DORAMAS -> listOf(
                CatalogPresetFilter("all", "Все подборки"),
                CatalogPresetFilter("new_doramas", "Новинки $y", isNovelty = true),
                CatalogPresetFilter("kr_new", "Корея новинки", isNovelty = true),
                CatalogPresetFilter("kr", "Корея хиты"),
                CatalogPresetFilter("cn", "Китай"),
                CatalogPresetFilter("jp", "Япония"),
                CatalogPresetFilter("popular", "Популярные"),
                CatalogPresetFilter("top_rated", "Высший рейтинг")
            )

            else -> emptyList()
        }
    }

    fun isNoveltyPreset(section: NavSection, presetId: String): Boolean =
        presetsFor(section).any { it.id == presetId && it.isNovelty }

    fun genresFor(section: NavSection): List<CatalogGenreOption> = when (section) {
        NavSection.MOVIES -> listOf(
            CatalogGenreOption("", "Все жанры"),
            CatalogGenreOption("27", "Ужасы"),
            CatalogGenreOption("28", "Боевик"),
            CatalogGenreOption("878", "Фантастика"),
            CatalogGenreOption("14", "Фэнтези"),
            CatalogGenreOption("35", "Комедия"),
            CatalogGenreOption("53", "Триллер"),
            CatalogGenreOption("9648", "Детектив"),
            CatalogGenreOption("80", "Криминал"),
            CatalogGenreOption("18", "Драма"),
            CatalogGenreOption("10749", "Мелодрама"),
            CatalogGenreOption("12", "Приключения"),
            CatalogGenreOption("10751", "Семейный"),
            CatalogGenreOption("36", "История"),
            CatalogGenreOption("10752", "Военный"),
            CatalogGenreOption("99", "Документальный")
        )

        NavSection.SERIES -> listOf(
            CatalogGenreOption("", "Все жанры"),
            CatalogGenreOption("9648", "Детектив и мистика"),
            CatalogGenreOption("80", "Криминал"),
            CatalogGenreOption("10765", "Фантастика и фэнтези"),
            CatalogGenreOption("18", "Драма"),
            CatalogGenreOption("35", "Комедия"),
            CatalogGenreOption("10759", "Боевик и приключения"),
            CatalogGenreOption("10751", "Семейные"),
            CatalogGenreOption("10768", "Военные и история"),
            CatalogGenreOption("99", "Документальные")
        )

        NavSection.ANIMATION -> listOf(
            CatalogGenreOption("", "Все жанры"),
            CatalogGenreOption("10751", "Семейные"),
            CatalogGenreOption("35", "Комедия"),
            CatalogGenreOption("12", "Приключения"),
            CatalogGenreOption("14", "Фэнтези"),
            CatalogGenreOption("878", "Фантастика"),
            CatalogGenreOption("28", "Боевик"),
            CatalogGenreOption("18", "Драма")
        )

        NavSection.DORAMAS -> listOf(
            CatalogGenreOption("", "Все жанры"),
            CatalogGenreOption("18", "Драма и романтика"),
            CatalogGenreOption("10765", "Фэнтези и мистика"),
            CatalogGenreOption("35", "Комедия"),
            CatalogGenreOption("9648", "Детектив и триллер"),
            CatalogGenreOption("80", "Криминал"),
            CatalogGenreOption("10759", "Боевик и приключения"),
            CatalogGenreOption("10751", "Семейные")
        )

        else -> emptyList()
    }

    fun years(): List<CatalogYearOption> {
        val y = currentYear()
        return listOf(
            CatalogYearOption("", "Все годы"),
            CatalogYearOption("$y", "$y", startYear = y, endYear = y),
            CatalogYearOption("${y - 1}", "${y - 1}", startYear = y - 1, endYear = y - 1),
            CatalogYearOption("${y - 2}", "${y - 2}", startYear = y - 2, endYear = y - 2),
            CatalogYearOption("2020_2023", "2020–2023", startYear = 2020, endYear = 2023),
            CatalogYearOption("2010_2019", "2010–2019", startYear = 2010, endYear = 2019),
            CatalogYearOption("classic", "До 2010", startYear = 1950, endYear = 2009)
        )
    }

    fun findYearOption(yearId: String): CatalogYearOption? =
        years().firstOrNull { it.id == yearId && yearId.isNotBlank() }

    fun searchMediaTypes(): List<SearchMediaTypeFilter> = listOf(
        SearchMediaTypeFilter("", "Всё"),
        SearchMediaTypeFilter("movie", "Фильмы"),
        SearchMediaTypeFilter("tv", "Сериалы"),
        SearchMediaTypeFilter("animation", "Мульт и Аниме")
    )

    fun searchGenres(): List<CatalogGenreOption> = listOf(
        CatalogGenreOption("", "Все жанры"),
        CatalogGenreOption("27", "Ужасы"),
        CatalogGenreOption("28", "Боевик"),
        CatalogGenreOption("878", "Фантастика"),
        CatalogGenreOption("14", "Фэнтези"),
        CatalogGenreOption("35", "Комедия"),
        CatalogGenreOption("53", "Триллер"),
        CatalogGenreOption("9648", "Детектив"),
        CatalogGenreOption("80", "Криминал"),
        CatalogGenreOption("18", "Драма"),
        CatalogGenreOption("10749", "Мелодрама"),
        CatalogGenreOption("12", "Приключения"),
        CatalogGenreOption("10751", "Семейный"),
        CatalogGenreOption("10752", "Военный"),
        CatalogGenreOption("99", "Документальный")
    )

    /**
     * Maps a movie TMDB genre ID to the equivalent TV genre ID for unified Search filtering.
     */
    fun tvGenreIdForUnified(genreId: String): String = when (genreId) {
        "28", "12" -> "10759" // Action & Adventure
        "878", "14" -> "10765" // Sci-Fi & Fantasy
        "10752", "36" -> "10768" // War & Politics
        "27", "53" -> "9648" // Mystery / Suspense on TV
        else -> genreId
    }

    fun genrePreviewTilesFor(section: NavSection): List<GenrePreviewTile> = when (section) {
        NavSection.MOVIES -> listOf(
            GenrePreviewTile("g_mov_horror", "Ужасы", "Мистика и хорроры", genreId = "27", accentHex = 0xFF7F1D1D),
            GenrePreviewTile("g_mov_action", "Боевики", "Экшен и драйв", genreId = "28", accentHex = 0xFF9A3412),
            GenrePreviewTile("g_mov_scifi", "Фантастика", "Космос и будущее", genreId = "878", accentHex = 0xFF0C4A6E),
            GenrePreviewTile("g_mov_comedy", "Комедии", "Лёгкое кино на вечер", genreId = "35", accentHex = 0xFF854D0E),
            GenrePreviewTile("g_mov_thriller", "Триллеры", "Напряжённый сюжет", genreId = "53", accentHex = 0xFF3B0764),
            GenrePreviewTile("g_mov_detective", "Детективы", "Тайны и расследования", genreId = "9648", accentHex = 0xFF1E3A5F),
            GenrePreviewTile("g_mov_crime", "Криминал", "Гангстеры и аферы", genreId = "80", accentHex = 0xFF334155),
            GenrePreviewTile("g_mov_fantasy", "Фэнтези", "Магия и миры", genreId = "14", accentHex = 0xFF312E81),
            GenrePreviewTile("g_mov_drama", "Драмы", "Сильные истории", genreId = "18", accentHex = 0xFF4C1D95),
            GenrePreviewTile("g_mov_family", "Семейные", "Для всей семьи", genreId = "10751", accentHex = 0xFF065F46),
            GenrePreviewTile("g_mov_war", "Военные", "История и подвиги", genreId = "10752", accentHex = 0xFF3F3F46)
        )

        NavSection.SERIES -> listOf(
            GenrePreviewTile("g_tv_detective", "Детективы", "Загадки и мистика", genreId = "9648", accentHex = 0xFF1E3A5F),
            GenrePreviewTile("g_tv_crime", "Криминал", "Расследования и мафия", genreId = "80", accentHex = 0xFF334155),
            GenrePreviewTile("g_tv_scifi", "Фантастика", "Фэнтези и антиутопии", genreId = "10765", accentHex = 0xFF0C4A6E),
            GenrePreviewTile("g_tv_drama", "Драмы", "Захватывающие истории", genreId = "18", accentHex = 0xFF4C1D95),
            GenrePreviewTile("g_tv_comedy", "Комедии", "Ситкомы и юмор", genreId = "35", accentHex = 0xFF854D0E),
            GenrePreviewTile("g_tv_action", "Боевики", "Приключения и экшен", genreId = "10759", accentHex = 0xFF9A3412),
            GenrePreviewTile("g_tv_doramas", "Дорамы", "Корея, Китай, Япония", genreId = "", presetId = "doramas", accentHex = 0xFF831843),
            GenrePreviewTile("g_tv_shows", "Шоу и реалити", "Юмор, реалити, док", genreId = "", presetId = "shows", accentHex = 0xFF115E59),
            GenrePreviewTile("g_tv_war", "Военные", "Исторические саги", genreId = "10768", accentHex = 0xFF3F3F46)
        )

        NavSection.DORAMAS -> listOf(
            GenrePreviewTile("g_dor_kr", "Корея (K-Drama)", "Лучшие корейские дорамы", genreId = "", presetId = "kr", accentHex = 0xFF831843),
            GenrePreviewTile("g_dor_cn", "Китай (C-Drama)", "Уся, фэнтези и романтика", genreId = "", presetId = "cn", accentHex = 0xFF991B1B),
            GenrePreviewTile("g_dor_jp", "Япония (J-Drama)", "Японские сериалы", genreId = "", presetId = "jp", accentHex = 0xFF1E3A8A),
            GenrePreviewTile("g_dor_drama", "Драма и романтика", "Чувственные истории", genreId = "18", accentHex = 0xFF701A75),
            GenrePreviewTile("g_dor_fantasy", "Фэнтези и мистика", "Магия и перемещения", genreId = "10765", accentHex = 0xFF312E81),
            GenrePreviewTile("g_dor_mystery", "Детектив и триллер", "Загадки и саспенс", genreId = "9648", accentHex = 0xFF1E3A5F),
            GenrePreviewTile("g_dor_comedy", "Комедия", "Лёгкие дорамы", genreId = "35", accentHex = 0xFF854D0E),
            GenrePreviewTile("g_dor_crime", "Криминал", "Расследования и месть", genreId = "80", accentHex = 0xFF334155),
            GenrePreviewTile("g_dor_action", "Боевик", "Экшен и приключения", genreId = "10759", accentHex = 0xFF9A3412)
        )

        NavSection.ANIMATION -> listOf(
            GenrePreviewTile("g_an_movies", "Мультфильмы", "Полнометражные хиты", genreId = "", presetId = "anim_movies", accentHex = 0xFF0369A1),
            GenrePreviewTile("g_an_anime", "Аниме", "Японская анимация", genreId = "", presetId = "anime", accentHex = 0xFF6D28D9),
            GenrePreviewTile("g_an_tv", "Мультсериалы", "Для детей и взрослых", genreId = "", presetId = "anim_tv", accentHex = 0xFF047857),
            GenrePreviewTile("g_an_ru", "Российские", "Наши мультфильмы", genreId = "", presetId = "anim_ru", accentHex = 0xFF9A3412)
        )

        else -> emptyList()
    }
}

enum class AtmosphereTheme(val id: String, val menuLabel: String) {
    WINTER("winter", "Атмосфера: Зима ❄"),
    COSMOS("cosmos", "Атмосфера: Космос ✨"),
    AUTUMN("autumn", "Атмосфера: Осень 🍂"),
    NONE("none", "Атмосфера: Чистая");

    fun next(): AtmosphereTheme = when (this) {
        WINTER -> COSMOS
        COSMOS -> AUTUMN
        AUTUMN -> NONE
        NONE -> WINTER
    }

    companion object {
        fun fromId(id: String): AtmosphereTheme = entries.firstOrNull { it.id == id } ?: WINTER
    }
}

data class TrailerItem(
    val videoId: String,
    val title: String,
    val durationSec: Int,
    val durationText: String,
    val thumbnailUrl: String,
    val channelName: String = ""
)

/**
 * Controls how LIMIO interacts with the TV's hardware motion interpolation (MEMC) engine.
 */
enum class MotionMode(val id: String, val menuLabel: String, val shortBadge: String, val playerDescription: String) {
    MEMC_AUTO(
        id = "memc_auto",
        menuLabel = "Плавность ТВ (MEMC): Вкл",
        shortBadge = "MEMC ТВ: Вкл",
        playerDescription = "Штатная уплавнялка процессора ТВ (60 Гц + точный каденс 24p)"
    ),
    MEMC_STANDARD(
        id = "memc_soft",
        menuLabel = "Плавность ТВ: Макс (HDR10)",
        shortBadge = "MEMC: Макс",
        playerDescription = "Включает уплавнялку ТВ даже на Dolby Vision торрентах (через HDR10)"
    ),
    CINEMA_24P(
        id = "cinema_24p",
        menuLabel = "Плавность ТВ: Выкл (24 к/с)",
        shortBadge = "Кино 24 к/с",
        playerDescription = "Оригинальная частота кадров без сглаживания движений"
    );

    fun next(): MotionMode = when (this) {
        MEMC_AUTO -> MEMC_STANDARD
        MEMC_STANDARD -> CINEMA_24P
        CINEMA_24P -> MEMC_AUTO
    }

    companion object {
        fun fromId(id: String): MotionMode = entries.firstOrNull { it.id == id } ?: MEMC_AUTO
    }
}

data class SkipSegment(
    val kind: String, // "intro", "recap", "outro", "ads"
    val startMs: Long,
    val endMs: Long
)

data class EpisodeSkipSegments(
    val intro: SkipSegment? = null,
    val recap: SkipSegment? = null,
    val outro: SkipSegment? = null,
    val adRanges: List<SkipSegment> = emptyList(),
    val noIntroConfirmed: Boolean = false
)

data class SubtitleTrackOption(
    val label: String,
    val url: String,
    val language: String = "ru"
)

@Immutable
data class MediaCard(
    val id: Int,
    val mediaType: String, // "movie" or "tv"
    val title: String,
    val originalTitle: String = "",
    val posterUrl: String = "",
    val backdropUrl: String = "",
    val year: String = "",
    val rating: Double = 0.0,
    val releaseDate: String = "",
    val overview: String = "",
    val badge: String = "",
    val genreIds: List<Int> = emptyList()
) {
    val mediaKey: String get() = "$mediaType:$id"
}

@Immutable
data class CatalogRow(
    val id: String,
    val title: String,
    val items: List<MediaCard>,
    val openSection: NavSection? = null,
    val openPresetId: String = "all",
    val openGenreId: String = ""
)

data class SeasonSummary(
    val seasonNumber: Int,
    val name: String,
    val episodeCount: Int,
    val airDate: String,
    val posterUrl: String
)

data class EpisodeItem(
    val seasonNumber: Int,
    val episodeNumber: Int,
    val name: String,
    val overview: String,
    val stillUrl: String,
    val airDate: String,
    val runtimeMinutes: Int,
    val rating: Double,
    val isReleased: Boolean
)

data class CastMember(
    val id: Int,
    val name: String,
    val role: String,
    val photoUrl: String
)

data class PersonDetails(
    val id: Int,
    val name: String,
    val biography: String,
    val photoUrl: String,
    val knownFor: String,
    val birthYear: String,
    val credits: List<MediaCard>
)

data class MediaDetails(
    val id: Int,
    val mediaType: String, // "movie" or "tv"
    val title: String,
    val originalTitle: String,
    val year: String,
    val releaseDate: String,
    val rating: Double,
    val runtimeText: String,
    val countries: String,
    val genres: List<String>,
    val tagline: String,
    val overview: String,
    val posterUrl: String,
    val backdropUrl: String,
    val imdbId: String,
    val statusText: String,
    val seasons: List<SeasonSummary>, // Always sorted 1..N so Season 1 is never lost!
    val franchiseTitle: String,
    val franchiseParts: List<MediaCard>, // Chronological sequels/prequels
    val cast: List<CastMember>,
    val similar: List<MediaCard>
) {
    val mediaKey: String get() = "$mediaType:$id"
    val isSeries: Boolean get() = mediaType == "tv"
}

data class AudioVoiceOption(
    val studioName: String,
    val audioFormatLabel: String,
    val trackOrderIndex: Int = 0
)

data class OnlineStreamOption(
    val id: String,
    val providerName: String,
    val studioName: String,
    val qualityLabel: String,
    val audioFormatLabel: String,
    val streamUrl: String,
    val dashUrl: String = "",
    val fallbackUrl: String = "",
    val preferredAudioIndex: Int = 0,
    val allVoicesInStream: List<String> = emptyList(),
    val subtitles: List<SubtitleTrackOption> = emptyList(),
    val embeddedSkips: List<SkipSegment> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val hasAdsWarning: Boolean = false,
    val warningLabel: String = ""
)

data class TorrentVideoFile(
    val fileIndex: Int,
    val displayTitle: String,
    val fileName: String,
    val sizeLabel: String,
    val streamUrl: String
)

data class TorrentReleaseOption(
    val id: String,
    val title: String,
    val tracker: String,
    val magnet: String,
    val sizeLabel: String,
    val sizeBytes: Long,
    val seeds: Int,
    val peers: Int,
    val qualityInt: Int,
    val videoType: String = "sdr", // "sdr", "hdr", "dolbyvision"
    val videoBadge: String,
    val audioFormatBadge: String,
    val studios: List<String>,
    val seasons: List<Int>,
    val hasAdsWarning: Boolean = false,
    val warningLabel: String = ""
)

@Immutable
data class WatchHistoryEntry(
    val mediaKey: String,
    val id: Int,
    val mediaType: String,
    val title: String,
    val originalTitle: String,
    val posterUrl: String,
    val backdropUrl: String,
    val year: String,
    val rating: Double,
    val positionMs: Long,
    val durationMs: Long,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val episodeTitle: String,
    val preferredStudio: String,
    val preferredAudioFormat: String,
    val lastKnownSeason: Int,
    val lastKnownEpisode: Int,
    val hasNewEpisode: Boolean,
    val updatedAt: Long
)

@Immutable
data class TvProgramItem(
    val title: String,
    val startEpochMs: Long,
    val stopEpochMs: Long,
    val description: String = ""
)

@Immutable
data class TvChannel(
    val id: String,
    val name: String,
    val category: String,
    val logoUrl: String,
    val streamUrls: List<String>,
    val epgId: String = "",
    val currentProgram: TvProgramItem? = null,
    val nextProgram: TvProgramItem? = null,
    val streamHeaders: Map<String, Map<String, String>> = emptyMap()
)

data class PlaybackRequest(
    val mediaKey: String,
    val mediaId: Int,
    val mediaType: String,
    val title: String,
    val subtitle: String,
    val originalTitle: String,
    val posterUrl: String,
    val backdropUrl: String,
    val year: String,
    val rating: Double,
    val imdbId: String,
    val seasonNumber: Int = 0,
    val episodeNumber: Int = 0,
    val episodeTitle: String = "",
    val seasons: List<SeasonSummary> = emptyList(),
    val seasonEpisodes: List<EpisodeItem> = emptyList(),
    val streamUrl: String = "",
    val dashUrl: String = "",
    val fallbackUrl: String = "",
    val magnetUri: String = "",
    val isLiveTv: Boolean = false,
    val isTrailer: Boolean = false,
    val startPositionMs: Long = 0L,
    val selectedStudio: String = "",
    val selectedAudioFormat: String = "",
    val preferredAudioTrackIndex: Int = -1,
    val knownStreamVoices: List<String> = emptyList(),
    val externalSubtitles: List<SubtitleTrackOption> = emptyList(),
    val embeddedSkips: List<SkipSegment> = emptyList(),
    val alternativeStreams: List<OnlineStreamOption> = emptyList(),
    val alternativeTorrents: List<TorrentReleaseOption> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val lastKnownSeason: Int = 0,
    val lastKnownEpisode: Int = 0,
    val initialError: String = ""
)
