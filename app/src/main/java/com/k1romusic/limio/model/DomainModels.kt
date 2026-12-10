package com.k1romusic.limio.model

import androidx.compose.runtime.Immutable

enum class NavSection(val title: String, val subtitle: String) {
    SEARCH("Поиск", "Название фильма, сериала, актёр или голосовой поиск"),
    HOME("Главная", "Продолжить просмотр и лучшие новинки"),
    TRAILERS("Трейлеры", "Русские трейлеры новинок кино, сериалов и скорых премьер"),
    ANNOUNCEMENTS("Анонсы", "Свежие серии и скорые премьеры"),
    MOVIES("Фильмы", "Популярные и новые российские и зарубежные фильмы по жанрам"),
    SERIES("Сериалы", "Все сезоны от первого до последнего · Российские и зарубежные по жанрам"),
    DORAMAS("Дорамы", "Популярные и новые корейские, китайские и японские дорамы"),
    SHOWS("Шоу", "Телешоу, юмор, реалити и документальные фильмы"),
    ANIMATION("Мульт и Аниме", "Мультфильмы для всей семьи и аниме"),
    LIVE_TV("ТВ-каналы", "Прямой эфир и телепрограмма"),
    LIBRARY("Моё", "История просмотров и Избранное");

    val supportsCatalogFilters: Boolean
        get() = this == MOVIES || this == SERIES || this == DORAMAS
}

data class CatalogPresetFilter(
    val id: String,
    val label: String
)

data class CatalogGenreOption(
    val id: String, // "" = Все жанры, or TMDB genre ID
    val label: String
)

object CatalogFilterCatalog {
    fun presetsFor(section: NavSection): List<CatalogPresetFilter> = when (section) {
        NavSection.SERIES -> listOf(
            CatalogPresetFilter("all", "Все подборки"),
            CatalogPresetFilter("new_episodes", "Новые серии"),
            CatalogPresetFilter("ru_popular", "Популярные российские"),
            CatalogPresetFilter("ru_new", "Новые российские"),
            CatalogPresetFilter("foreign_popular", "Популярные зарубежные"),
            CatalogPresetFilter("foreign_new", "Новые зарубежные"),
            CatalogPresetFilter("top_rated", "Высший рейтинг")
        )

        NavSection.MOVIES -> listOf(
            CatalogPresetFilter("all", "Все подборки"),
            CatalogPresetFilter("new_cinema", "Новинки кино"),
            CatalogPresetFilter("ru_popular", "Популярные российские"),
            CatalogPresetFilter("ru_new", "Новые российские"),
            CatalogPresetFilter("foreign_popular", "Популярные зарубежные"),
            CatalogPresetFilter("foreign_new", "Новые зарубежные"),
            CatalogPresetFilter("top_rated", "Золотой фонд")
        )

        NavSection.DORAMAS -> listOf(
            CatalogPresetFilter("all", "Все дорамы"),
            CatalogPresetFilter("popular", "Популярные"),
            CatalogPresetFilter("new_doramas", "Новые дорамы"),
            CatalogPresetFilter("top_rated", "Высший рейтинг"),
            CatalogPresetFilter("kr", "Корея"),
            CatalogPresetFilter("cn", "Китай"),
            CatalogPresetFilter("jp", "Япония")
        )

        else -> emptyList()
    }

    fun genresFor(section: NavSection): List<CatalogGenreOption> = when (section) {
        NavSection.SERIES -> listOf(
            CatalogGenreOption("", "Все жанры"),
            CatalogGenreOption("9648", "Детектив и мистика"),
            CatalogGenreOption("80", "Криминал"),
            CatalogGenreOption("10765", "Фантастика и фэнтези"),
            CatalogGenreOption("18", "Драма"),
            CatalogGenreOption("35", "Комедия"),
            CatalogGenreOption("10759", "Боевик и приключения"),
            CatalogGenreOption("10751", "Семейные"),
            CatalogGenreOption("10768", "Военные и история")
        )

        NavSection.MOVIES -> listOf(
            CatalogGenreOption("", "Все жанры"),
            CatalogGenreOption("28", "Боевик"),
            CatalogGenreOption("878", "Фантастика"),
            CatalogGenreOption("14", "Фэнтези"),
            CatalogGenreOption("35", "Комедия"),
            CatalogGenreOption("53", "Триллер"),
            CatalogGenreOption("9648", "Детектив"),
            CatalogGenreOption("80", "Криминал"),
            CatalogGenreOption("27", "Ужасы"),
            CatalogGenreOption("18", "Драма"),
            CatalogGenreOption("10749", "Мелодрама"),
            CatalogGenreOption("12", "Приключения"),
            CatalogGenreOption("10751", "Семейный"),
            CatalogGenreOption("36", "История"),
            CatalogGenreOption("10752", "Военный")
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
    val badge: String = ""
) {
    val mediaKey: String get() = "$mediaType:$id"
}

@Immutable
data class CatalogRow(
    val id: String,
    val title: String,
    val items: List<MediaCard>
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
    val nextProgram: TvProgramItem? = null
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
