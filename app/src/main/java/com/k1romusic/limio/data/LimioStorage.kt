package com.k1romusic.limio.data

import android.content.Context
import com.k1romusic.limio.model.AtmosphereTheme
import com.k1romusic.limio.model.MediaCard
import com.k1romusic.limio.model.MotionMode
import com.k1romusic.limio.model.WatchHistoryEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class LimioStorage(context: Context) {

    private val dir = File(context.filesDir, "limio_store").apply { mkdirs() }
    private val historyFile = File(dir, "watch_history.json")
    private val favoritesFile = File(dir, "favorites.json")
    private val studioPrefsFile = File(dir, "studio_prefs.json")
    private val uiPrefsFile = File(dir, "ui_prefs.json")
    private val lock = Any()

    private val _history = MutableStateFlow<List<WatchHistoryEntry>>(emptyList())
    val history: StateFlow<List<WatchHistoryEntry>> = _history.asStateFlow()

    private val _favorites = MutableStateFlow<List<MediaCard>>(emptyList())
    val favorites: StateFlow<List<MediaCard>> = _favorites.asStateFlow()

    private val _isDarkTheme = MutableStateFlow(true)
    val isDarkTheme: StateFlow<Boolean> = _isDarkTheme.asStateFlow()

    private val _snowEnabled = MutableStateFlow(true)
    val snowEnabled: StateFlow<Boolean> = _snowEnabled.asStateFlow()

    private val _atmosphereTheme = MutableStateFlow(AtmosphereTheme.WINTER)
    val atmosphereTheme: StateFlow<AtmosphereTheme> = _atmosphereTheme.asStateFlow()

    private val _motionMode = MutableStateFlow(MotionMode.MEMC_AUTO)
    val motionMode: StateFlow<MotionMode> = _motionMode.asStateFlow()

    private val studioMap = mutableMapOf<String, String>()

    init {
        loadAll()
    }

    private fun loadAll() {
        synchronized(lock) {
            _history.value = readHistory()
            _favorites.value = readFavorites()
            studioMap.clear()
            studioMap.putAll(readStudioPrefs())
            readUiPrefs()
        }
    }

    fun toggleTheme() {
        synchronized(lock) {
            _isDarkTheme.value = !_isDarkTheme.value
            writeUiPrefs()
        }
    }

    fun toggleSnow() {
        cycleAtmosphere()
    }

    fun cycleAtmosphere() {
        synchronized(lock) {
            val next = _atmosphereTheme.value.next()
            _atmosphereTheme.value = next
            _snowEnabled.value = next != AtmosphereTheme.NONE
            writeUiPrefs()
        }
    }

    fun cycleMotionMode() {
        synchronized(lock) {
            _motionMode.value = _motionMode.value.next()
            writeUiPrefs()
        }
    }

    fun setMotionMode(mode: MotionMode) {
        synchronized(lock) {
            _motionMode.value = mode
            writeUiPrefs()
        }
    }

    fun getPreferredStudio(mediaKey: String): String {
        synchronized(lock) {
            return studioMap[mediaKey].orEmpty()
        }
    }

    fun savePreferredStudio(mediaKey: String, studio: String) {
        if (studio.isBlank()) return
        synchronized(lock) {
            studioMap[mediaKey] = studio
            writeStudioPrefs(studioMap)
        }
    }

    fun getHistoryEntry(mediaKey: String): WatchHistoryEntry? {
        return _history.value.firstOrNull { it.mediaKey == mediaKey }
    }

    fun upsertWatchHistory(entry: WatchHistoryEntry) {
        synchronized(lock) {
            if (entry.preferredStudio.isNotBlank()) {
                studioMap[entry.mediaKey] = entry.preferredStudio
                writeStudioPrefs(studioMap)
            }
            val updated = buildList {
                add(entry)
                _history.value.filterTo(this) { it.mediaKey != entry.mediaKey }
            }.sortedByDescending { it.updatedAt }.take(80)
            _history.value = updated
            writeHistory(updated)
        }
    }

    fun removeHistoryEntry(mediaKey: String) {
        synchronized(lock) {
            val updated = _history.value.filterNot { it.mediaKey == mediaKey }
            if (updated.size != _history.value.size) {
                _history.value = updated
                writeHistory(updated)
            }
        }
    }

    fun clearWatchHistory() {
        synchronized(lock) {
            if (_history.value.isNotEmpty()) {
                _history.value = emptyList()
                writeHistory(emptyList())
            }
        }
    }

    fun markNewEpisodeAvailable(mediaKey: String, latestSeason: Int, latestEpisode: Int) {
        synchronized(lock) {
            val current = _history.value.toMutableList()
            val idx = current.indexOfFirst { it.mediaKey == mediaKey }
            if (idx == -1) return
            val item = current[idx]
            val newer = latestSeason > item.seasonNumber ||
                (latestSeason == item.seasonNumber && latestEpisode > item.episodeNumber)
            if (newer && !item.hasNewEpisode) {
                current[idx] = item.copy(
                    lastKnownSeason = latestSeason,
                    lastKnownEpisode = latestEpisode,
                    hasNewEpisode = true
                )
                _history.value = current
                writeHistory(current)
            }
        }
    }

    fun isFavorite(mediaKey: String): Boolean {
        return _favorites.value.any { it.mediaKey == mediaKey }
    }

    fun toggleFavorite(card: MediaCard): Boolean {
        synchronized(lock) {
            val exists = _favorites.value.any { it.mediaKey == card.mediaKey }
            val updated = if (exists) {
                _favorites.value.filterNot { it.mediaKey == card.mediaKey }
            } else {
                listOf(card) + _favorites.value
            }
            _favorites.value = updated
            writeFavorites(updated)
            return !exists
        }
    }

    private fun readUiPrefs() {
        if (!uiPrefsFile.exists()) return
        runCatching {
            val o = JSONObject(uiPrefsFile.readText())
            _isDarkTheme.value = o.optBoolean("isDarkTheme", true)
            _snowEnabled.value = o.optBoolean("snowEnabled", true)
            val savedAtm = o.optString("atmosphereTheme", "")
            _atmosphereTheme.value = if (savedAtm.isNotBlank()) {
                AtmosphereTheme.fromId(savedAtm)
            } else {
                if (_snowEnabled.value) AtmosphereTheme.WINTER else AtmosphereTheme.NONE
            }
            _motionMode.value = MotionMode.fromId(o.optString("motionMode", MotionMode.MEMC_AUTO.id))
        }
    }

    private fun writeUiPrefs() {
        val o = JSONObject().apply {
            put("isDarkTheme", _isDarkTheme.value)
            put("snowEnabled", _atmosphereTheme.value != AtmosphereTheme.NONE)
            put("atmosphereTheme", _atmosphereTheme.value.id)
            put("motionMode", _motionMode.value.id)
        }
        atomicWrite(uiPrefsFile, o.toString())
    }

    private fun readHistory(): List<WatchHistoryEntry> {
        if (!historyFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(historyFile.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        WatchHistoryEntry(
                            mediaKey = o.optString("mediaKey"),
                            id = o.optInt("id"),
                            mediaType = o.optString("mediaType", "movie"),
                            title = o.optString("title"),
                            originalTitle = o.optString("originalTitle"),
                            posterUrl = o.optString("posterUrl"),
                            backdropUrl = o.optString("backdropUrl"),
                            year = o.optString("year"),
                            rating = o.optDouble("rating", 0.0),
                            positionMs = o.optLong("positionMs", 0L),
                            durationMs = o.optLong("durationMs", 0L),
                            seasonNumber = o.optInt("seasonNumber", 0),
                            episodeNumber = o.optInt("episodeNumber", 0),
                            episodeTitle = o.optString("episodeTitle"),
                            preferredStudio = o.optString("preferredStudio"),
                            preferredAudioFormat = o.optString("preferredAudioFormat"),
                            lastKnownSeason = o.optInt("lastKnownSeason", 0),
                            lastKnownEpisode = o.optInt("lastKnownEpisode", 0),
                            hasNewEpisode = o.optBoolean("hasNewEpisode", false),
                            updatedAt = o.optLong("updatedAt", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeHistory(list: List<WatchHistoryEntry>) {
        val arr = JSONArray()
        for (e in list) {
            arr.put(
                JSONObject().apply {
                    put("mediaKey", e.mediaKey)
                    put("id", e.id)
                    put("mediaType", e.mediaType)
                    put("title", e.title)
                    put("originalTitle", e.originalTitle)
                    put("posterUrl", e.posterUrl)
                    put("backdropUrl", e.backdropUrl)
                    put("year", e.year)
                    put("rating", e.rating)
                    put("positionMs", e.positionMs)
                    put("durationMs", e.durationMs)
                    put("seasonNumber", e.seasonNumber)
                    put("episodeNumber", e.episodeNumber)
                    put("episodeTitle", e.episodeTitle)
                    put("preferredStudio", e.preferredStudio)
                    put("preferredAudioFormat", e.preferredAudioFormat)
                    put("lastKnownSeason", e.lastKnownSeason)
                    put("lastKnownEpisode", e.lastKnownEpisode)
                    put("hasNewEpisode", e.hasNewEpisode)
                    put("updatedAt", e.updatedAt)
                }
            )
        }
        atomicWrite(historyFile, arr.toString())
    }

    private fun readFavorites(): List<MediaCard> {
        if (!favoritesFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(favoritesFile.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        MediaCard(
                            id = o.optInt("id"),
                            mediaType = o.optString("mediaType", "movie"),
                            title = o.optString("title"),
                            originalTitle = o.optString("originalTitle"),
                            posterUrl = o.optString("posterUrl"),
                            backdropUrl = o.optString("backdropUrl"),
                            year = o.optString("year"),
                            rating = o.optDouble("rating", 0.0),
                            releaseDate = o.optString("releaseDate"),
                            overview = o.optString("overview")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeFavorites(list: List<MediaCard>) {
        val arr = JSONArray()
        for (c in list) {
            arr.put(
                JSONObject().apply {
                    put("id", c.id)
                    put("mediaType", c.mediaType)
                    put("title", c.title)
                    put("originalTitle", c.originalTitle)
                    put("posterUrl", c.posterUrl)
                    put("backdropUrl", c.backdropUrl)
                    put("year", c.year)
                    put("rating", c.rating)
                    put("releaseDate", c.releaseDate)
                    put("overview", c.overview)
                }
            )
        }
        atomicWrite(favoritesFile, arr.toString())
    }

    private fun readStudioPrefs(): Map<String, String> {
        if (!studioPrefsFile.exists()) return emptyMap()
        return runCatching {
            val obj = JSONObject(studioPrefsFile.readText())
            val map = mutableMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = obj.optString(k)
            }
            map
        }.getOrDefault(emptyMap())
    }

    private fun writeStudioPrefs(map: Map<String, String>) {
        val obj = JSONObject()
        for ((k, v) in map) obj.put(k, v)
        atomicWrite(studioPrefsFile, obj.toString())
    }

    private fun atomicWrite(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content)
        tmp.renameTo(target)
    }
}
