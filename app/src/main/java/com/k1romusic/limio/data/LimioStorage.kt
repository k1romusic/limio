package com.k1romusic.limio.data

import android.content.Context
import com.k1romusic.limio.BuildConfig
import com.k1romusic.limio.model.AtmosphereTheme
import com.k1romusic.limio.model.MediaCard
import com.k1romusic.limio.model.MotionMode
import com.k1romusic.limio.model.WatchHistoryEntry
import com.k1romusic.limio.util.optCleanString
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Crash-safe local user storage for Watch History, Favorites, Studio Preferences, and UI settings.
 * - All in-memory StateFlow reads & mutations execute in 0 ms without touching disk on the Main UI Thread.
 * - JSON serialization + atomic `.tmp` write + `fd.sync()` + `renameTo` run sequentially on a single
 *   dedicated background IO executor so TV eMMC flash stalls NEVER cause UI jank or ANRs.
 */
class LimioStorage(context: Context, loadAsync: Boolean = false) {

    companion object {
        private val diskExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "limio-storage-io").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
            }
        }
    }

    private data class LoadedUiPrefs(
        val isDarkTheme: Boolean,
        val snowEnabled: Boolean,
        val atmosphereTheme: AtmosphereTheme,
        val motionMode: MotionMode
    )

    private val dir = File(context.filesDir, "limio_store")
    private val historyFile = File(dir, "watch_history.json")
    private val favoritesFile = File(dir, "favorites.json")
    private val studioPrefsFile = File(dir, "studio_prefs.json")
    private val uiPrefsFile = File(dir, "ui_prefs.json")
    private val stateLock = Any()
    private val fileWriteLock = Any()

    // Track in-memory mutations performed while loadAsync = true initial disk load is still in flight
    private var initialLoadCompleted = false
    private var uiThemeMutated = false
    private var uiAtmosphereMutated = false
    private var uiMotionMutated = false
    private var historyCleared = false
    private val historyRemovedKeys = HashSet<String>()
    private val historyUpserted = LinkedHashMap<String, WatchHistoryEntry>()
    private val favoritesToggled = LinkedHashMap<String, MediaCard?>()
    private val earlyStudioOverrides = HashMap<String, String>()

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
        if (loadAsync) {
            val queued = runCatching {
                diskExecutor.execute {
                    synchronized(fileWriteLock) {
                        runCatching { loadAll() }
                    }
                }
            }.isSuccess
            if (!queued) {
                loadAll()
            }
        } else {
            loadAll()
        }
    }

    private fun loadAll() {
        runCatching { if (!dir.exists()) dir.mkdirs() }
        val diskHistory = readHistory()
        val diskFavorites = readFavorites()
        val diskStudios = readStudioPrefs()
        val diskUi = readUiPrefsData()
        synchronized(stateLock) {
            if (diskUi != null) {
                if (!uiThemeMutated) _isDarkTheme.value = diskUi.isDarkTheme
                if (!uiAtmosphereMutated) {
                    _snowEnabled.value = diskUi.snowEnabled
                    _atmosphereTheme.value = diskUi.atmosphereTheme
                }
                if (!uiMotionMutated) _motionMode.value = diskUi.motionMode
            }

            val baseHistory = if (historyCleared) {
                emptyList()
            } else {
                diskHistory.filterNot { it.mediaKey in historyRemovedKeys || it.mediaKey in historyUpserted }
            }
            _history.value = (historyUpserted.values + baseHistory)
                .sortedByDescending { it.updatedAt }
                .take(80)

            val baseFavorites = diskFavorites.filterNot { favoritesToggled.containsKey(it.mediaKey) }
            val addedFavorites = favoritesToggled.values.filterNotNull().reversed()
            _favorites.value = addedFavorites + baseFavorites

            studioMap.clear()
            studioMap.putAll(diskStudios)
            studioMap.putAll(earlyStudioOverrides)

            initialLoadCompleted = true
            uiThemeMutated = false
            uiAtmosphereMutated = false
            uiMotionMutated = false
            historyCleared = false
            historyRemovedKeys.clear()
            historyUpserted.clear()
            favoritesToggled.clear()
            earlyStudioOverrides.clear()
        }
    }

    internal fun awaitPendingIo() {
        val latch = CountDownLatch(1)
        val queued = runCatching {
            diskExecutor.execute { latch.countDown() }
        }.isSuccess
        if (queued) {
            runCatching { latch.await(5, TimeUnit.SECONDS) }
        }
    }

    fun toggleTheme() {
        synchronized(stateLock) {
            _isDarkTheme.value = !_isDarkTheme.value
            if (!initialLoadCompleted) uiThemeMutated = true
        }
        scheduleUiPrefsWrite()
    }

    fun toggleSnow() {
        cycleAtmosphere()
    }

    fun cycleAtmosphere() {
        synchronized(stateLock) {
            val next = _atmosphereTheme.value.next()
            _atmosphereTheme.value = next
            _snowEnabled.value = next != AtmosphereTheme.NONE
            if (!initialLoadCompleted) uiAtmosphereMutated = true
        }
        scheduleUiPrefsWrite()
    }

    fun cycleMotionMode() {
        synchronized(stateLock) {
            _motionMode.value = _motionMode.value.next()
            if (!initialLoadCompleted) uiMotionMutated = true
        }
        scheduleUiPrefsWrite()
    }

    fun setMotionMode(mode: MotionMode) {
        synchronized(stateLock) {
            _motionMode.value = mode
            if (!initialLoadCompleted) uiMotionMutated = true
        }
        scheduleUiPrefsWrite()
    }

    fun getPreferredStudio(mediaKey: String): String {
        synchronized(stateLock) {
            return studioMap[mediaKey].orEmpty()
        }
    }

    fun savePreferredStudio(mediaKey: String, studio: String) {
        if (studio.isBlank()) return
        val shouldWrite = synchronized(stateLock) {
            if (studioMap[mediaKey] == studio) {
                false
            } else {
                studioMap[mediaKey] = studio
                if (!initialLoadCompleted) {
                    earlyStudioOverrides[mediaKey] = studio
                }
                true
            }
        }
        if (shouldWrite) {
            scheduleDiskWrite {
                val snapshot = synchronized(stateLock) { HashMap(studioMap) }
                writeStudioPrefs(snapshot)
            }
        }
    }

    fun getHistoryEntry(mediaKey: String): WatchHistoryEntry? {
        return _history.value.firstOrNull { it.mediaKey == mediaKey }
    }

    fun upsertWatchHistory(entry: WatchHistoryEntry) {
        val writeStudios = synchronized(stateLock) {
            var studiosChanged = false
            if (entry.preferredStudio.isNotBlank() && studioMap[entry.mediaKey] != entry.preferredStudio) {
                studioMap[entry.mediaKey] = entry.preferredStudio
                if (!initialLoadCompleted) {
                    earlyStudioOverrides[entry.mediaKey] = entry.preferredStudio
                }
                studiosChanged = true
            }
            if (!initialLoadCompleted) {
                historyRemovedKeys.remove(entry.mediaKey)
                historyUpserted[entry.mediaKey] = entry
            }
            val updated = buildList {
                add(entry)
                _history.value.filterTo(this) { it.mediaKey != entry.mediaKey }
            }.sortedByDescending { it.updatedAt }.take(80)
            _history.value = updated
            studiosChanged
        }
        scheduleDiskWrite {
            if (writeStudios) {
                val studioSnapshot = synchronized(stateLock) { HashMap(studioMap) }
                writeStudioPrefs(studioSnapshot)
            }
            val historySnapshot = synchronized(stateLock) { _history.value }
            writeHistory(historySnapshot)
        }
    }

    fun removeHistoryEntry(mediaKey: String) {
        val changed = synchronized(stateLock) {
            val next = _history.value.filterNot { it.mediaKey == mediaKey }
            val wasInList = next.size != _history.value.size
            _history.value = next
            if (!initialLoadCompleted) {
                historyRemovedKeys.add(mediaKey)
                historyUpserted.remove(mediaKey)
                true
            } else {
                wasInList
            }
        }
        if (changed) {
            scheduleDiskWrite {
                val snapshot = synchronized(stateLock) { _history.value }
                writeHistory(snapshot)
            }
        }
    }

    fun clearWatchHistory() {
        val cleared = synchronized(stateLock) {
            val hadItems = _history.value.isNotEmpty()
            _history.value = emptyList()
            if (!initialLoadCompleted) {
                historyCleared = true
                historyRemovedKeys.clear()
                historyUpserted.clear()
                true
            } else {
                hadItems
            }
        }
        if (cleared) {
            scheduleDiskWrite {
                val snapshot = synchronized(stateLock) { _history.value }
                writeHistory(snapshot)
            }
        }
    }

    fun markNewEpisodeAvailable(mediaKey: String, latestSeason: Int, latestEpisode: Int) {
        val changed = synchronized(stateLock) {
            val current = _history.value.toMutableList()
            val idx = current.indexOfFirst { it.mediaKey == mediaKey }
            if (idx == -1) return@synchronized false
            val item = current[idx]
            val newer = latestSeason > item.seasonNumber ||
                (latestSeason == item.seasonNumber && latestEpisode > item.episodeNumber)
            if (newer && !item.hasNewEpisode) {
                current[idx] = item.copy(
                    lastKnownSeason = latestSeason,
                    lastKnownEpisode = latestEpisode,
                    hasNewEpisode = true
                )
                _history.value = current.toList()
                true
            } else false
        }
        if (changed) {
            scheduleDiskWrite {
                val snapshot = synchronized(stateLock) { _history.value }
                writeHistory(snapshot)
            }
        }
    }

    fun isFavorite(mediaKey: String): Boolean {
        return _favorites.value.any { it.mediaKey == mediaKey }
    }

    fun toggleFavorite(card: MediaCard): Boolean {
        val added = synchronized(stateLock) {
            val exists = _favorites.value.any { it.mediaKey == card.mediaKey }
            val next = if (exists) {
                _favorites.value.filterNot { it.mediaKey == card.mediaKey }
            } else {
                listOf(card) + _favorites.value
            }
            _favorites.value = next
            val isNowAdded = !exists
            if (!initialLoadCompleted) {
                favoritesToggled.remove(card.mediaKey)
                favoritesToggled[card.mediaKey] = if (isNowAdded) card else null
            }
            isNowAdded
        }
        scheduleDiskWrite {
            val snapshot = synchronized(stateLock) { _favorites.value }
            writeFavorites(snapshot)
        }
        return added
    }

    private fun scheduleUiPrefsWrite() {
        scheduleDiskWrite {
            val (isDark, atmosphere, motion) = synchronized(stateLock) {
                Triple(_isDarkTheme.value, _atmosphereTheme.value, _motionMode.value)
            }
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

    private fun readUiPrefsData(): LoadedUiPrefs? {
        if (!uiPrefsFile.exists()) return null
        return runCatching {
            val o = JSONObject(uiPrefsFile.readText())
            val isDark = o.optBoolean("isDarkTheme", true)
            val snow = o.optBoolean("snowEnabled", !BuildConfig.IS_LITE_EDITION)
            val savedAtm = o.optCleanString("atmosphereTheme", "")
            val atmosphere = if (savedAtm.isNotBlank()) {
                AtmosphereTheme.fromId(savedAtm)
            } else {
                if (snow) AtmosphereTheme.WINTER else AtmosphereTheme.NONE
            }
            val motion = MotionMode.fromId(o.optCleanString("motionMode", MotionMode.MEMC_AUTO.id))
            LoadedUiPrefs(isDark, snow, atmosphere, motion)
        }.getOrNull()
    }

    private fun readHistory(): List<WatchHistoryEntry> {
        if (!historyFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(historyFile.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val mediaKey = o.optCleanString("mediaKey")
                    val id = o.optInt("id", 0)
                    if (mediaKey.isBlank() || id <= 0) continue
                    add(
                        WatchHistoryEntry(
                            mediaKey = mediaKey,
                            id = id,
                            mediaType = o.optCleanString("mediaType", "movie").ifBlank { "movie" },
                            title = o.optCleanString("title"),
                            originalTitle = o.optCleanString("originalTitle"),
                            posterUrl = o.optCleanString("posterUrl"),
                            backdropUrl = o.optCleanString("backdropUrl"),
                            year = o.optCleanString("year"),
                            rating = o.optDouble("rating", 0.0),
                            positionMs = o.optLong("positionMs", 0L),
                            durationMs = o.optLong("durationMs", 0L),
                            seasonNumber = o.optInt("seasonNumber", 0),
                            episodeNumber = o.optInt("episodeNumber", 0),
                            episodeTitle = o.optCleanString("episodeTitle"),
                            preferredStudio = o.optCleanString("preferredStudio"),
                            preferredAudioFormat = o.optCleanString("preferredAudioFormat"),
                            lastKnownSeason = o.optInt("lastKnownSeason", 0),
                            lastKnownEpisode = o.optInt("lastKnownEpisode", 0),
                            hasNewEpisode = o.optBoolean("hasNewEpisode", false),
                            updatedAt = o.optLong("updatedAt", 0L)
                        )
                    )
                }
            }.distinctBy { it.mediaKey }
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
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optInt("id", 0)
                    if (id <= 0) continue
                    add(
                        MediaCard(
                            id = id,
                            mediaType = o.optCleanString("mediaType", "movie").ifBlank { "movie" },
                            title = o.optCleanString("title"),
                            originalTitle = o.optCleanString("originalTitle"),
                            posterUrl = o.optCleanString("posterUrl"),
                            backdropUrl = o.optCleanString("backdropUrl"),
                            year = o.optCleanString("year"),
                            rating = o.optDouble("rating", 0.0),
                            releaseDate = o.optCleanString("releaseDate"),
                            overview = o.optCleanString("overview")
                        )
                    )
                }
            }.distinctBy { it.mediaKey }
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
                val rawKey = keys.next()
                val cleanKey = rawKey.trim()
                if (cleanKey.isBlank() || cleanKey.equals("null", ignoreCase = true)) continue
                val v = obj.optCleanString(rawKey)
                if (v.isNotBlank()) {
                    map[cleanKey] = v
                }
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
