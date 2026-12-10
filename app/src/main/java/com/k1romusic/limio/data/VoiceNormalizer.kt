package com.k1romusic.limio.data

import java.util.Locale

/**
 * Recognizes and normalizes voiceover studio names and converts technical audio/video tags
 * into clear, friendly Russian labels for everyday viewers — plus filters out ad-injected
 * or low-grade camrip releases.
 */
object VoiceNormalizer {

    private data class StudioRule(
        val canonical: String,
        val patterns: List<String>
    )

    private val STUDIO_RULES = listOf(
        StudioRule("Red Head Sound", listOf("red head sound", "redheadsound", "rhs")),
        StudioRule("Дубляж", listOf("дубляж", "дублирован", "пифагор", "мосфильм", "невафильм", "кириллица", "dub")),
        StudioRule("HDRezka (18+)", listOf("hdrezka studio (18+)", "rezka 18+", "hdrezka 18+")),
        StudioRule("HDRezka Studio", listOf("hdrezka", "rezka studio", "хдрезка")),
        StudioRule("Кубик в Кубе", listOf("кубик в кубе", "kubik v kube", "kubikvkube", "квк")),
        StudioRule("TVShows", listOf("tvshows", "tv shows")),
        StudioRule("LostFilm", listOf("lostfilm", "лостфильм")),
        StudioRule("NewStudio", listOf("newstudio", "ньюстудио")),
        StudioRule("NewComers", listOf("newcomers", "ньюкомерс")),
        StudioRule("AlexFilm", listOf("alexfilm", "алексфильм")),
        StudioRule("Jaskier", listOf("jaskier", "яскьер")),
        StudioRule("М. Яроцкий", listOf("яроцкий", "kyberpunk")),
        StudioRule("Ю. Сербин", listOf("сербин", "serbin")),
        StudioRule("А. Гаврилов", listOf("гаврилов", "gavrilov")),
        StudioRule("Д. Пучков", listOf("пучков", "гоблин", "goblin")),
        StudioRule("И. Есаулов", listOf("есаулов")),
        StudioRule("ColdFilm", listOf("coldfilm", "колдфильм")),
        StudioRule("Ultradox", listOf("ultradox", "ультрадокс")),
        StudioRule("BaibaKo", listOf("baibako", "байбако")),
        StudioRule("ViruseProject", listOf("viruseproject", "вируспроджект")),
        StudioRule("Octopus", listOf("octopus", "октопус")),
        StudioRule("RuDub", listOf("rudub")),
        StudioRule("LE-Production", listOf("le-production", "le production")),
        StudioRule("WStudio", listOf("wstudio")),
        StudioRule("LineFilm", listOf("linefilm")),
        StudioRule("Dragon Money Studio", listOf("dragon money", "dms")),
        StudioRule("AniLibria", listOf("anilibria", "aniliberty", "анилибрия")),
        StudioRule("Студийная Банда", listOf("студийная банда", "studioband", "studio band")),
        StudioRule("AniDUB", listOf("anidub", "анидаб")),
        StudioRule("SHIZA Project", listOf("shiza")),
        StudioRule("Dream Cast", listOf("dream cast", "dreamcast")),
        StudioRule("Амедиатека", listOf("амедиа", "amedia")),
        StudioRule("Кинопоиск", listOf("кинопоиск", "яндекс студия")),
        StudioRule("Переводман", listOf("переводман")),
        StudioRule("Оригинал (Англ.)", listOf("eng.original", "original", "оригинал", "english"))
    )

    private val JUNK_TRACK_TOKENS = setOf("delete", "deleted", "none", "null", "test", "empty", "-")

    private val AD_SPONSOR_PATTERNS = listOf(
        "1xbet", "1xstavka", "melbet", "mostbet", "fonbet", "betboom", "betwinner",
        "winline", "parimatch", "pin-up", "pinup", "dragon money", "joycasino", "azino"
    )
    private val CAMRIP_REGEX = Regex("\\b(camrip|cam|ts|telesync|tc|telecine|hdcam|звук с ts|line audio|экранк)\\b")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val DUB_WORD_REGEX = Regex("\\bdub\\b")
    private val MVO_REGEX = Regex("\\b(mvo|многоголос)")
    private val DVO_REGEX = Regex("\\b(dvo|двухголос)")
    private val AVO_REGEX = Regex("\\b(avo|авторск)")
    private val SUB_REGEX = Regex("\\b(sub|субтитр)")
    private val DTS_WORD_REGEX = Regex("\\bdts\\b")
    private val HDR_BADGE_REGEX = Regex("""\b(?:dovi|dv|hdr(?:10\+?)?|hlg)\b""")

    fun isJunkVoiceTrack(raw: String): Boolean {
        val clean = raw.trim().lowercase(Locale.ROOT)
        return clean.isEmpty() || clean in JUNK_TRACK_TOKENS
    }

    /**
     * Returns a clear, human-friendly warning label if a voiceover or release contains embedded
     * sponsor ads or is an early cinema recording — empty string means 100% clean copy!
     */
    fun detectContentWarning(titleOrLabel: String, rawVoices: List<String> = emptyList()): String {
        val lower = titleOrLabel.lowercase(Locale.ROOT)
        val voicesLower = rawVoices.map { it.lowercase(Locale.ROOT) }

        val isCamRip = CAMRIP_REGEX.containsMatchIn(lower)

        val hasSponsorInTitle = AD_SPONSOR_PATTERNS.any { lower.contains(it) } ||
            (lower.contains("реклам") && !lower.contains("без реклам"))

        val hasSponsorInVoice = voicesLower.isNotEmpty() && voicesLower.any { v ->
            AD_SPONSOR_PATTERNS.any { v.contains(it) } || (v.contains("реклам") && !v.contains("без реклам"))
        }

        val hasAds = hasSponsorInTitle || (rawVoices.size <= 1 && hasSponsorInVoice)

        return when {
            isCamRip && hasAds -> "Запись из зала · Возможна реклама"
            isCamRip -> "Запись из кинотеатра"
            hasAds -> "Возможна реклама"
            else -> ""
        }
    }

    fun isAdOrCamRipRelease(title: String, rawVoices: List<String> = emptyList()): Boolean {
        return detectContentWarning(title, rawVoices).isNotEmpty()
    }

    fun normalizeStudioName(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "Русская озвучка"
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.contains("укр") || lower.contains("dnipro") || lower.contains("toloka")) {
            return "Украинская дорожка"
        }
        for (rule in STUDIO_RULES) {
            if (rule.patterns.any { lower.contains(it) }) {
                return rule.canonical
            }
        }
        return trimmed
            .replace(WHITESPACE_REGEX, " ")
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
    }

    fun extractStudiosFromRelease(rawVoices: List<String>, releaseTitle: String): List<String> {
        val found = linkedSetOf<String>()
        for (v in rawVoices) {
            if (isJunkVoiceTrack(v)) continue
            val cleaned = normalizeStudioName(v)
            if (cleaned.isNotBlank() && cleaned != "Украинская дорожка") found.add(cleaned)
        }
        val lowerTitle = releaseTitle.lowercase(Locale.ROOT)
        for (rule in STUDIO_RULES) {
            if (rule.patterns.any { p ->
                    if (p == "dub") DUB_WORD_REGEX.containsMatchIn(lowerTitle)
                    else lowerTitle.contains(p)
                }
            ) {
                found.add(rule.canonical)
            }
        }
        if (found.isEmpty()) {
            when {
                MVO_REGEX.containsMatchIn(lowerTitle) -> found.add("Многоголосая озвучка")
                DVO_REGEX.containsMatchIn(lowerTitle) -> found.add("Двухголосая озвучка")
                AVO_REGEX.containsMatchIn(lowerTitle) -> found.add("Авторская озвучка")
                SUB_REGEX.containsMatchIn(lowerTitle) -> found.add("Русские субтитры")
                lowerTitle.contains("rus") || lowerTitle.contains("лицензия") -> found.add("Дубляж")
            }
        }
        return found.toList()
    }

    /**
     * Friendly, non-technical sound quality description for regular viewers.
     */
    fun extractAudioFormatBadge(releaseTitle: String): String {
        val lower = releaseTitle.lowercase(Locale.ROOT)
        return when {
            lower.contains("atmos") -> "Объёмный звук Dolby Atmos"
            lower.contains("truehd") || lower.contains("dts-hd") || lower.contains("dtshd") -> "Кинотеатральный звук 7.1 / 5.1"
            DTS_WORD_REGEX.containsMatchIn(lower) ||
                lower.contains("e-ac-3") || lower.contains("eac3") ||
                lower.contains("dd+") || lower.contains("ddp") ||
                lower.contains("ac-3") || lower.contains("ac3") ||
                lower.contains("5.1") -> "Объёмный звук 5.1"
            lower.contains("flac") -> "Студийный звук без потерь"
            lower.contains("bdremux") || lower.contains("bluray") || lower.contains("bdrip") -> "Объёмный звук 5.1"
            else -> "Чистый стереозвук"
        }
    }

    /**
     * Friendly, non-technical picture quality description for regular viewers.
     */
    fun extractVideoBadge(qualityInt: Int, videoType: String, releaseTitle: String): String {
        val lower = releaseTitle.lowercase(Locale.ROOT)
        val vt = videoType.lowercase(Locale.ROOT)
        val isHdr = vt.contains("dolby") || vt == "hdr" ||
            lower.contains("dolby vision") ||
            HDR_BADGE_REGEX.containsMatchIn(lower)

        return when {
            qualityInt >= 2160 || lower.contains("2160p") || lower.contains("4k") || lower.contains("uhd") ->
                if (isHdr) "Ультра 4K HDR" else "Ультра 4K"
            qualityInt >= 1080 || lower.contains("1080p") ->
                if (isHdr) "Full HD 1080p HDR" else "Full HD 1080p"
            qualityInt >= 720 || lower.contains("720p") -> "HD 720p"
            else -> "Стандартное качество"
        }
    }

    fun studioMatchesPreference(candidateStudio: String, preferredStudio: String): Boolean {
        if (preferredStudio.isBlank() || candidateStudio.isBlank()) return false
        val a = normalizeStudioName(candidateStudio).lowercase(Locale.ROOT)
        val b = normalizeStudioName(preferredStudio).lowercase(Locale.ROOT)
        return a == b || a.contains(b) || b.contains(a)
    }
}
