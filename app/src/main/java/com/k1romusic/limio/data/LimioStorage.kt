package com.k1romusic.limio.data

import android.content.Context
import com.k1romusic.limio.BuildConfig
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
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * Crash-safe local user storage for Watch History, Favorites, Studio Preferences, and UI settings.
 * - All in-memory StateFlow reads & mutations execute in 0 ms without touching disk on the Main UI Thread.
 * - JSON serialization + atomic `.tmp` write + `fd.sync()` + `renameTo` run sequentially on a single
 *   dedicated background IO executor so TV eMMC flash stalls NEVER cause UI jank or ANRs.
 */
class LimioStorage(context: Context) {

    companion object {
        private val diskExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "limio-storage-io").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
            }
        }
    }

    private val dir = File(context.filesDir, "limio_store").apply { mkdirs() }
    private val historyFile = File(dir, "watch_history.json")
    private val favoritesFile = File(dir, "favorites.json")
    private val studioPrefsFile = File(dir, "studio_prefs.json")
    private val uiPrefsFile = File(dir, "ui_prefs.json")
    private val stateLock = Any()
    private val fileWriteLock = Any()

    private val _history = MutableStateFlow<List<WatchHistoryEntry>>(emptyList())
    val history: StateFlow<List<WatchHistoryEntry>> = _history.asStateFlow()

    private val _favorites = MutableStateFlow<List<MediaCard>>(emptyList())
    val favorites: StateFlow<List<MediaCard>> = _favorites.asStateFlow()

    private val _isDarkTheme = MutableStateFlow(true)
    val isDarkTheme: StateFlow<Boolean> = _isDarkTheme.asStateFlow()

    private val _snowEnabled = MutableStateFlow(!BuildConfig.IS_LITE_EDITION)
    val snowEnabled: StateFlow<Boolean> = _snowEnabled.asStateFlow()

    private val _atmosphereTheme = MutableStateFlow(
        if (BuildConfig.IS_LITE_EDITION) AtmosphereTheme.NONE else AtmosphereTheme.WINTER
    )
    val atmosphereTheme: StateFlow<AtmosphereTheme> = _atmosphereTheme.asStateFlow()

    private val _motionMode = MutableStateFlow(MotionMode.MEMC_AUTO)
    val motionMode: StateFlow<MotionMode> = _motionMode.asStateFlow()

    private val studioMap = HashMap<String, String>()

    init {
        loadAll()
    }

    private fun loadAll() {
        synchronized(stateLock) {
            _history.value = readHistory()
            _favorites.value = readFavorites()
            studioMap.clear()
            studioMap.putAll(readStudioPrefs())
            readUiPrefs()
        }
    }

    fun toggleTheme() {
        val (dark, atm, motion) = synchronized(stateLock) {
            val nextDark = !_isDarkTheme.value
            _isDarkTheme.value = nextDark
            Triple(nextDark, _atmosphereTheme.value, _motionMode.value)
        }
        scheduleUiPrefsWrite(dark, atm, motion)
    }

    fun toggleSnow() {
        cycleAtmosphere()
    }

    fun cycleAtmosphere() {
        val (dark, atm, motion) = synchronized(stateLock) {
            val next = _atmosphereTheme.value.next()
            _atmosphereTheme.value = next
            _snowEnabled.value = next != AtmosphereTheme.NONE
            Triple(_isDarkTheme.value, next, _motionMode.value)
        }
        scheduleUiPrefsWrite(dark, atm, motion)
    }

    fun cycleMotionMode() {
        val (dark, atm, motion) = synchronized(stateLock) {
            val next = _motionMode.value.next()
            _motionMode.value = next
            Triple(_isDarkTheme.value, _atmosphereTheme.value, next)
        }
        scheduleUiPrefsWrite(dark, atm, motion)
    }

    fun setMotionMode(mode: MotionMode) {
        val (dark, atm, motion) = synchronized(stateLock) {
            _motionMode.value = mode
            Triple(_isDarkTheme.value, _atmosphereTheme.value, mode)
        }
        scheduleUiPrefsWrite(dark, atm, motion)
    }

    fun getPreferredStudio(mediaKey: String): String {
        synchronized(stateLock) {
            return studioMap[mediaKey].orEmpty()
        }
    }

    fun savePreferredStudio(mediaKey: String, studio: String) {
        if (studio.isBlank()) return
        val snapshot: Map<String, String>? = synchronized(stateLock) {
            if (studioMap[mediaKey] == studio) {
                null
            } else {
                studioMap[mediaKey] = studio
                HashMap(studioMap)
            }
        }
        if (snapshot != null) {
            scheduleDiskWrite { writeStudioPrefs(snapshot) }
        }
    }

    fun getHistoryEntry(mediaKey: String): WatchHistoryEntry? {
        return _history.value.firstOrNull { it.mediaKey == mediaKey }
    }

    fun upsertWatchHistory(entry: WatchHistoryEntry) {
        var studiosSnapshot: Map<String, String>? = null
        val updatedHistory: List<WatchHistoryEntry> = synchronized(stateLock) {
            if (entry.preferredStudio.isNotBlank() && studioMap[entry.mediaKey] != entry.preferredStudio) {
                studioMap[entry.mediaKey] = entry.preferredStudio
                studiosSnapshot = HashMap(studioMap)
            }
            val updated = buildList {
                add(entry)
                _history.value.filterTo(this) { it.mediaKey != entry.mediaKey }
            }.sortedByDescending { it.updatedAt }.take(80)
            _history.value = updated
            updated
        }
        scheduleDiskWrite {
            studiosSnapshot?.let(::writeStudioPrefs)
            writeHistory(updatedHistory)
        }
    }

    fun removeHistoryEntry(mediaKey: String) {
        val updated: List<WatchHistoryEntry>? = synchronized(stateLock) {
            val next = _history.value.filterNot { it.mediaKey == mediaKey }
            if (next.size != _history.value.size) {
                _history.value = next
                next
            } else null
        }
        if (updated != null) {
            scheduleDiskWrite { writeHistory(updated) }
        }
    }

    fun clearWatchHistory() {
        val cleared = synchronized(stateLock) {
            if (_history.value.isNotEmpty()) {
                _history.value = emptyList()
                true
            } else false
        }
        if (cleared) {
            scheduleDiskWrite { writeHistory(emptyList()) }
        }
    }

    fun markNewEpisodeAvailable(mediaKey: String, latestSeason: Int, latestEpisode: Int) {
        val updated: List<WatchHistoryEntry>? = synchronized(stateLock) {
            val current = _history.value.toMutableList()
            val idx = current.indexOfFirst { it.mediaKey == mediaKey }
            if (idx == -1) return@synchronized null
            val item = current[idx]
            val newer = latestSeason > item.seasonNumber ||
                (latestSeason == item.seasonNumber && latestEpisode > item.episodeNumber)
            if (newer && !item.hasNewEpisode) {
                current[idx] = item.copy(
                    lastKnownSeason = latestSeason,
                    lastKnownEpisode = latestEpisode,
                    hasNewEpisode = true
                )
                val immutable = current.toList()
                _history.value = immutable
                immutable
            } else null
        }
        if (updated != null) {
            scheduleDiskWrite { writeHistory(updated) }
        }
    }

    fun isFavorite(mediaKey: String): Boolean {
        return _favorites.value.any { it.mediaKey == mediaKey }
    }

    fun toggleFavorite(card: MediaCard): Boolean {
        val (added, updated) = synchronized(stateLock) {
            val exists = _favorites.value.any { it.mediaKey == card.mediaKey }
            val next = if (exists) {
                _favorites.value.filterNot { it.mediaKey == card.mediaKey }
            } else {
                listOf(card) + _favorites.value
            }
            _favorites.value = next
            (!exists) to next
        }
        scheduleDiskWrite { writeFavorites(updated) }
        return added
    }

    private fun scheduleUiPrefsWrite(isDark: Boolean, atmosphere: AtmosphereTheme, motion: MotionMode) {
        scheduleDiskWrite {
            val o = JSONObject().apply {
                put("isDarkTheme", isDark)
                put("snowEnabled", atmosphere != AtmosphereTheme.NONE)
                put("atmosphereTheme", atmosphere.id)
                put("motionMode", motion.id)
            }
            atomicWrite(uiPrefsFile, o.toString())
        }
    }

    private fun scheduleDiskWrite(block: () -> Unit) {
        runCatching {
            diskExecutor.execute {
                synchronized(fileWriteLock) {
                    runCatching { block() }
                }
            }
        }
    }

    private fun readUiPrefs() {
        if (!uiPrefsFile.exists()) return
        runCatching {
            val o = JSONObject(uiPrefsFile.readText())
            _isDarkTheme.value = o.optBoolean("isDarkTheme", true)
            _snowEnabled.value = o.optBoolean("snowEnabled", !BuildConfig.IS_LITE_EDITION)
            val savedAtm = o.optString("atmosphereTheme", "")
            _atmosphereTheme.value = if (savedAtm.isNotBlank()) {
                AtmosphereTheme.fromId(savedAtm)
            } else {
                if (_snowEnabled.value) AtmosphereTheme.WINTER else AtmosphereTheme.NONE
            }
            _motionMode.value = MotionMode.fromId(o.optString("motionMode", MotionMode.MEMC_AUTO.id))
        }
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
        val parent = target.parentFile?.apply { if (!exists()) mkdirs() } ?: return
        val tmp = File(parent, "${target.name}.tmp")
        val bytes = content.toByteArray(Charsets.UTF_8)
        FileOutputStream(tmp).use { fos ->
            fos.write(bytes)
            fos.flush()
            runCatching { fos.fd.sync() }
        }
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            runCatching { tmp.delete() }
        }
    }
}
