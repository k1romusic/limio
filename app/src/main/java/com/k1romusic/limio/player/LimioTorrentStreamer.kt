package com.k1romusic.limio.player

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.k1romusic.limio.BuildConfig
import com.k1romusic.limio.model.TorrentVideoFile
import com.k1romusic.limio.util.LimioLogger
import com.k1romusic.limio.util.optCleanString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.swig.settings_pack
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.min

data class TorrentStreamStatus(
    val stageText: String,
    val seeds: Int = 0,
    val peers: Int = 0,
    val speedKbps: Int = 0,
    val selectedFileName: String = "",
    val readyUrl: String = "",
    val files: List<TorrentVideoFile> = emptyList(),
    val error: String = ""
)

data class TorrentStartOutcome(
    val streamUrl: String?,
    val errorMessage: String = "",
    val isEpisodeMissing: Boolean = false
)

internal data class TorrentEngineConfig(
    val connectionsLimit: Int,
    val connectionSpeed: Int,
    val torrentConnectBoost: Int,
    val unchokeSlotsLimit: Int,
    val maxOutRequestQueue: Int,
    val aioThreads: Int,
    val uploadRateLimitBytes: Int,
    val trackerCompletionTimeoutSec: Int,
    val trackerReceiveTimeoutSec: Int,
    val peerConnectTimeoutSec: Int,
    val requestTimeoutSec: Int,
    val pieceTimeoutSec: Int,
    val announceToAllTrackers: Boolean,
    val announceToAllTiers: Boolean,
    val useDhtAsFallback: Boolean,
    val strictEndGameMode: Boolean,
    val prioritizePartialPieces: Boolean,
    val enableUpnp: Boolean,
    val enableNatPmp: Boolean,
    val usePosixDiskIo: Boolean,
    val dhtBootstrapNodes: String
)

/**
 * Hybrid dual-contour torrent-to-HTTP streamer:
 * 1. Fast-path: If local TorrServe MatriX (`http://127.0.0.1:8090`) is running on the TV,
 *    delegates to it with active preload verification, automatically falling back to Contour 2 if
 *    TorrServe stalls with 0 peers/bytes.
 * 2. Self-contained embedded engine: Single-stage `libtorrent4j` live magnet streaming
 *    (`DEFAULT_DONT_DOWNLOAD | SEQUENTIAL_DOWNLOAD` — zero peer disconnect after metadata fetch),
 *    POSIX disk I/O (safe for 40-80 GB 4K MKVs on 32-bit boxes and 4 GB TVs), parallel tracker +
 *    DHT/PEX/LSD announces, persistent DHT routing table, and non-resetting time-critical piece deadlines.
 */
object LimioTorrentStreamer {

    private const val LOCAL_TORRSERVE_BASE = "http://127.0.0.1:8090"
    private const val DHT_STATE_FILE_NAME = "limio_dht_state.dat"
    private const val DHT_BOOTSTRAP_NODES =
        "router.bittorrent.com:6881,dht.transmissionbt.com:6881,router.utorrent.com:6881,dht.libtorrent.org:25401"

    private val VIDEO_EXTENSIONS = setOf("mkv", "mp4", "avi", "m4v", "ts", "m2ts", "webm", "mov")

    // Ordered fastest globally/RU-reachable public UDP & HTTP trackers FIRST so parallel announce
    // connects in <1s even when ISP-blocked RuTracker endpoints time out.
    internal val EXTRA_TRACKERS = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://open.demonii.com:1337/announce",
        "udp://explodie.org:6969/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://tracker.dler.org:6969/announce",
        "http://tracker.opentrackr.org:1337/announce",
        "http://retracker.local/announce",
        "http://retracker.hq.ertelecom.ru/announce",
        "http://bt.t-ru.org/ann?magnet",
        "http://bt2.t-ru.org/ann?magnet",
        "http://bt3.t-ru.org/ann?magnet",
        "http://bt4.t-ru.org/ann?magnet"
    )

    internal fun computeStreamingEngineConfig(
        isLowRam: Boolean,
        isLiteEdition: Boolean = BuildConfig.IS_LITE_EDITION
    ): TorrentEngineConfig = TorrentEngineConfig(
        connectionsLimit = when {
            isLiteEdition -> 40
            isLowRam -> 55
            else -> 130
        },
        connectionSpeed = when {
            isLiteEdition -> 24
            isLowRam -> 30
            else -> 45
        },
        torrentConnectBoost = when {
            isLiteEdition -> 30
            isLowRam -> 40
            else -> 60
        },
        unchokeSlotsLimit = when {
            isLiteEdition -> 8
            isLowRam -> 10
            else -> 16
        },
        maxOutRequestQueue = when {
            isLiteEdition -> 180
            isLowRam -> 250
            else -> 500
        },
        aioThreads = if (isLowRam || isLiteEdition) 2 else 4,
        uploadRateLimitBytes = 160 * 1024,
        trackerCompletionTimeoutSec = 10,
        trackerReceiveTimeoutSec = 8,
        peerConnectTimeoutSec = 6,
        requestTimeoutSec = 8,
        pieceTimeoutSec = 10,
        announceToAllTrackers = true,
        announceToAllTiers = true,
        useDhtAsFallback = false,
        strictEndGameMode = false,
        prioritizePartialPieces = true,
        enableUpnp = true,
        enableNatPmp = true,
        usePosixDiskIo = true,
        dhtBootstrapNodes = DHT_BOOTSTRAP_NODES
    )

    internal fun shouldRefreshStalledDeadline(waitCycles: Int): Boolean =
        waitCycles == 0 || (waitCycles > 0 && waitCycles % 50 == 0)

    @Volatile
    private var sessionManager: SessionManager? = null

    @Volatile
    private var activeHandle: TorrentHandle? = null

    @Volatile
    private var activeInfo: TorrentInfo? = null

    @Volatile
    private var selectedFileIndex: Int = -1

    @Volatile
    private var activeTorrServeHash: String = ""

    @Volatile
    private var serverSocket: ServerSocket? = null

    /** Per-session secret so other apps on the device cannot read the loopback stream. */
    @Volatile
    private var streamToken: String = ""

    /** Tracks active & asynchronously stopping session dirs so orphan cleanup NEVER races with C++ libtorrent I/O. */
    private val activeOrStoppingDirs: MutableSet<String> = Collections.synchronizedSet(HashSet())
    private val lifecycleLock = Any()

    @Volatile
    private var dhtStateFileRef: File? = null

    private val activeMainReaderGen = AtomicLong(0L)

    @Volatile
    private var lastMainPieceIndex: Int = -1

    private sealed interface TorrServeResult {
        data class Ready(val streamUrl: String) : TorrServeResult
        data object EpisodeMissing : TorrServeResult
        data object Unavailable : TorrServeResult
    }

    private val streamSessionGen = AtomicLong(0L)
    private val streamerErrHandler = CoroutineExceptionHandler { _, t ->
        LimioLogger.warn("STREAMER", "Background coroutine error: ${t.message}")
    }

    @Volatile
    private var serverScope: CoroutineScope? = null
    @Volatile
    private var monitorJob: Job? = null
    @Volatile
    private var bufferDir: File? = null
    @Volatile
    private var activeClientSockets: MutableSet<Socket>? = null

    suspend fun startStream(
        context: Context,
        magnetUri: String,
        title: String = "",
        targetSeason: Int,
        targetEpisode: Int,
        preferEmbedded: Boolean = false,
        onStatus: (TorrentStreamStatus) -> Unit
    ): String? = startStreamOutcome(
        context = context,
        magnetUri = magnetUri,
        title = title,
        targetSeason = targetSeason,
        targetEpisode = targetEpisode,
        preferEmbedded = preferEmbedded,
        onStatus = onStatus
    ).streamUrl

    suspend fun startStreamOutcome(
        context: Context,
        magnetUri: String,
        title: String = "",
        targetSeason: Int,
        targetEpisode: Int,
        preferEmbedded: Boolean = false,
        onStatus: (TorrentStreamStatus) -> Unit
    ): TorrentStartOutcome = withContext(Dispatchers.IO) {
        val enrichedMagnet = enrichMagnetWithTrackers(magnetUri)
        val myGen = beginNewStreamSession(
            incomingHash = extractInfoHash(enrichedMagnet),
            allowKeepSameTorrServe = !preferEmbedded
        )
        val capturedError = AtomicReference("")
        val episodeMissingFlag = AtomicBoolean(false)
        val mainHandler = Handler(Looper.getMainLooper())
        val uiStatus: (TorrentStreamStatus) -> Unit = { st ->
            if (streamSessionGen.get() == myGen) {
                if (st.error.isNotBlank()) {
                    capturedError.set(st.error)
                }
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    onStatus(st)
                } else {
                    mainHandler.post {
                        if (streamSessionGen.get() == myGen) {
                            onStatus(st)
                        }
                    }
                }
            }
        }

        // Contour 1: Check local TorrServe MatriX on 127.0.0.1:8090 unless caller explicitly bypassed it after a stall
        if (!preferEmbedded && isLocalTorrServeAlive()) {
            LimioLogger.info("STREAMER", "Detected local TorrServe on 127.0.0.1:8090 — using zero-RAM fast path")
            when (val tsRes = startViaLocalTorrServe(enrichedMagnet, title, targetSeason, targetEpisode, myGen, uiStatus)) {
                is TorrServeResult.Ready -> return@withContext TorrentStartOutcome(tsRes.streamUrl)
                TorrServeResult.EpisodeMissing -> {
                    return@withContext TorrentStartOutcome(
                        streamUrl = null,
                        errorMessage = capturedError.get(),
                        isEpisodeMissing = true
                    )
                }
                TorrServeResult.Unavailable -> {
                    if (streamSessionGen.get() != myGen) {
                        return@withContext TorrentStartOutcome(streamUrl = null)
                    }
                    LimioLogger.warn("STREAMER", "Local TorrServe fallback triggered -> switching to embedded engine")
                }
            }
        }

        if (streamSessionGen.get() != myGen) {
            return@withContext TorrentStartOutcome(streamUrl = null)
        }

        // Contour 2: Embedded on-demand libtorrent4j engine
        val embeddedUrl = startViaEmbeddedEngine(
            context = context,
            enrichedMagnet = enrichedMagnet,
            targetSeason = targetSeason,
            targetEpisode = targetEpisode,
            myGen = myGen,
            episodeMissingOut = episodeMissingFlag,
            onStatus = uiStatus
        )
        TorrentStartOutcome(
            streamUrl = embeddedUrl,
            errorMessage = if (embeddedUrl == null) capturedError.get() else "",
            isEpisodeMissing = episodeMissingFlag.get()
        )
    }

    fun switchEmbeddedFilePriority(fileIdx: Int, expectedGen: Long? = null) {
        if (expectedGen != null && streamSessionGen.get() != expectedGen) return
        val ti: TorrentInfo
        val h: TorrentHandle
        synchronized(lifecycleLock) {
            if (expectedGen != null && streamSessionGen.get() != expectedGen) return
            ti = activeInfo ?: return
            h = activeHandle ?: return
            if (fileIdx !in 0 until ti.numFiles()) return
            selectedFileIndex = fileIdx
        }
        if (expectedGen != null && streamSessionGen.get() != expectedGen) return
        runCatching {
            val prios = Priority.array(Priority.IGNORE, ti.numFiles())
            prios[fileIdx] = Priority.TOP_PRIORITY
            h.prioritizeFiles(prios)
            prioritizeHeaderAndTail(ti, h, fileIdx, ti.files().fileSize(fileIdx))
        }
    }

    private fun isLocalTorrServeAlive(): Boolean {
        return runCatching {
            val conn = (URL("$LOCAL_TORRSERVE_BASE/echo").openConnection() as HttpURLConnection).apply {
                connectTimeout = 400
                readTimeout = 400
                requestMethod = "GET"
            }
            val code = conn.responseCode
            conn.disconnect()
            code in 200..299
        }.getOrDefault(false)
    }

    private fun dropTorrServeHashIfGen(hash: String, myGen: Long) {
        if (hash.isBlank()) return
        val shouldDrop = synchronized(lifecycleLock) {
            if (streamSessionGen.get() == myGen && activeTorrServeHash == hash) {
                activeTorrServeHash = ""
                true
            } else {
                false
            }
        }
        if (shouldDrop) {
            runCatching {
                postTorrServeJson(
                    JSONObject().put("action", "drop").put("hash", hash),
                    timeoutMs = 1_500
                )
            }
        }
    }

    private suspend fun startViaLocalTorrServe(
        enrichedMagnet: String,
        title: String,
        targetSeason: Int,
        targetEpisode: Int,
        myGen: Long,
        onStatus: (TorrentStreamStatus) -> Unit
    ): TorrServeResult {
        var trackedHash = ""
        var localScope: CoroutineScope? = null
        return try {
            if (streamSessionGen.get() != myGen) return TorrServeResult.Unavailable
            onStatus(TorrentStreamStatus(stageText = "Подключение к раздаче..."))
            val addPayload = JSONObject().apply {
                put("action", "add")
                put("link", enrichedMagnet)
                put("title", title.ifBlank { "LIMIO Stream" })
                put("save_to_db", false)
            }
            val addResp = postTorrServeJson(addPayload, timeoutMs = 15_000) ?: return TorrServeResult.Unavailable
            val hash = addResp.optCleanString("hash").ifBlank { extractInfoHash(enrichedMagnet) }
            if (hash.isBlank()) return TorrServeResult.Unavailable
            val genOkHash = synchronized(lifecycleLock) {
                if (streamSessionGen.get() == myGen) {
                    activeTorrServeHash = hash
                    true
                } else {
                    false
                }
            }
            if (!genOkHash) {
                val shouldDropHash = synchronized(lifecycleLock) {
                    !activeTorrServeHash.equals(hash, ignoreCase = true)
                }
                if (shouldDropHash) {
                    runCatching {
                        postTorrServeJson(
                            JSONObject().put("action", "drop").put("hash", hash),
                            timeoutMs = 1_500
                        )
                    }
                }
                return TorrServeResult.Unavailable
            }
            trackedHash = hash

            var statsObj = addResp
            var attempts = 0
            while (statsObj.optJSONArray("file_stats") == null && attempts < 36 && streamSessionGen.get() == myGen) {
                delay(450)
                if (streamSessionGen.get() != myGen) return TorrServeResult.Unavailable
                val getReq = JSONObject().apply {
                    put("action", "get")
                    put("hash", hash)
                }
                val polled = postTorrServeJson(getReq, timeoutMs = 4_000)
                if (polled != null) {
                    statsObj = polled
                    val seeds = polled.optInt("connected_seeders", polled.optInt("active_peers", 0))
                    val peers = polled.optInt("total_peers", 0)
                    val speedKbps = (polled.optDouble("download_speed", 0.0) / 1024.0).toInt()
                    onStatus(
                        TorrentStreamStatus(
                            stageText = "Получаем список видеофайлов...",
                            seeds = seeds,
                            peers = peers,
                            speedKbps = speedKbps
                        )
                    )
                }
                attempts++
            }
            if (streamSessionGen.get() != myGen) return TorrServeResult.Unavailable

            val fileStats = statsObj.optJSONArray("file_stats")
            if (fileStats == null) {
                dropTorrServeHashIfGen(hash, myGen)
                return TorrServeResult.Unavailable
            }
            val rawCandidates = mutableListOf<Triple<Int, String, Long>>()
            for (i in 0 until fileStats.length()) {
                val f = fileStats.optJSONObject(i) ?: continue
                val id = f.optInt("id", i + 1)
                val path = f.optCleanString("path")
                val length = f.optLong("length", 0L)
                val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
                val low = path.lowercase(Locale.ROOT)
                if (ext in VIDEO_EXTENSIONS && length > 15L * 1024 * 1024 && !low.contains("sample") && !low.contains("trailer")) {
                    rawCandidates.add(Triple(id, path, length))
                }
            }
            if (rawCandidates.isEmpty()) {
                dropTorrServeHashIfGen(hash, myGen)
                return TorrServeResult.Unavailable
            }

            val chosenId = selectBestCandidateId(rawCandidates, targetSeason, targetEpisode)
            val allVideoFiles = buildCleanVideoFileList(rawCandidates) { id, path ->
                val fName = URLEncoder.encode(path.substringAfterLast('/').ifBlank { "video.mkv" }, "UTF-8")
                "$LOCAL_TORRSERVE_BASE/stream/$fName?link=$hash&index=$id&play"
            }
            if (chosenId == -2) {
                dropTorrServeHashIfGen(hash, myGen)
                onStatus(
                    TorrentStreamStatus(
                        stageText = "",
                        files = allVideoFiles,
                        error = "В выбранной раздаче только ${rawCandidates.size} сер. — серии $targetEpisode в ней нет. Выберите полную раздачу во вкладке «Торренты» или файл в «Меню → Список файлов»."
                    )
                )
                return TorrServeResult.EpisodeMissing
            }
            val chosenEntry = allVideoFiles.firstOrNull { it.fileIndex == chosenId } ?: allVideoFiles.first()

            // Trigger TorrServe preload buffer & verify actual swarm activity before handing URL to ExoPlayer
            val preloadUrl = chosenEntry.streamUrl.replace("&play", "&preload")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + streamerErrHandler)
            val genOkScope = synchronized(lifecycleLock) {
                if (streamSessionGen.get() == myGen) {
                    serverScope = scope
                    true
                } else {
                    false
                }
            }
            if (!genOkScope) {
                runCatching { scope.coroutineContext[Job]?.cancel() }
                return TorrServeResult.Unavailable
            }
            localScope = scope
            scope.launch {
                runCatching {
                    val conn = (URL(preloadUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 2_000
                        readTimeout = 4_000
                        requestMethod = "GET"
                    }
                    runCatching { conn.inputStream.use { it.read(ByteArray(256)) } }
                    conn.disconnect()
                }
            }

            var tsReady = false
            var preloadPolls = 0
            while (preloadPolls < 22 && streamSessionGen.get() == myGen) {
                val polled = postTorrServeJson(
                    JSONObject().put("action", "get").put("hash", hash),
                    timeoutMs = 2_000
                )
                if (polled != null) {
                    statsObj = polled
                    val seeds = polled.optInt("connected_seeders", polled.optInt("active_peers", 0))
                    val peers = polled.optInt("total_peers", 0)
                    val speedKbps = (polled.optDouble("download_speed", 0.0) / 1024.0).toInt()
                    val preloaded = polled.optLong("preloaded_bytes", 0L)
                    val statCode = polled.optInt("stat", 0)
                    onStatus(
                        TorrentStreamStatus(
                            stageText = if (preloaded > 0L) "Буферизация TorrServe..." else "Подключение к сидам (TorrServe)...",
                            seeds = seeds,
                            peers = peers,
                            speedKbps = speedKbps,
                            selectedFileName = chosenEntry.displayTitle,
                            files = allVideoFiles
                        )
                    )
                    if (preloaded >= 512L * 1024L || statCode == 3 || (seeds > 0 && speedKbps > 80)) {
                        tsReady = true
                        break
                    }
                }
                delay(450)
                preloadPolls++
            }
            if (streamSessionGen.get() != myGen) {
                runCatching { scope.coroutineContext[Job]?.cancel() }
                return TorrServeResult.Unavailable
            }
            if (!tsReady) {
                LimioLogger.warn("STREAMER", "TorrServe stalled with 0 preload after 10s (hash=${hash.take(10)}) -> dropping to embedded engine")
                dropTorrServeHashIfGen(hash, myGen)
                runCatching { scope.coroutineContext[Job]?.cancel() }
                synchronized(lifecycleLock) {
                    if (streamSessionGen.get() == myGen && serverScope === scope) serverScope = null
                }
                return TorrServeResult.Unavailable
            }

            val mJob = scope.launch {
                try {
                    while (isActive && streamSessionGen.get() == myGen && activeTorrServeHash == hash) {
                        val polled = postTorrServeJson(
                            JSONObject().put("action", "get").put("hash", hash),
                            timeoutMs = 2_500
                        )
                        if (polled != null) {
                            onStatus(
                                TorrentStreamStatus(
                                    stageText = "Воспроизведение",
                                    seeds = polled.optInt("connected_seeders", polled.optInt("active_peers", 0)),
                                    peers = polled.optInt("total_peers", 0),
                                    speedKbps = (polled.optDouble("download_speed", 0.0) / 1024.0).toInt(),
                                    selectedFileName = chosenEntry.displayTitle,
                                    readyUrl = chosenEntry.streamUrl,
                                    files = allVideoFiles
                                )
                            )
                        }
                        delay(2000)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
            }
            val genOkMonitor = synchronized(lifecycleLock) {
                if (streamSessionGen.get() == myGen) {
                    monitorJob = mJob
                    true
                } else {
                    false
                }
            }
            if (!genOkMonitor) {
                runCatching { mJob.cancel() }
                runCatching { scope.coroutineContext[Job]?.cancel() }
                return TorrServeResult.Unavailable
            }

            onStatus(
                TorrentStreamStatus(
                    stageText = "Запуск видео...",
                    seeds = statsObj.optInt("connected_seeders", statsObj.optInt("active_peers", 0)),
                    peers = statsObj.optInt("total_peers", 0),
                    speedKbps = (statsObj.optDouble("download_speed", 0.0) / 1024.0).toInt(),
                    selectedFileName = chosenEntry.displayTitle,
                    readyUrl = chosenEntry.streamUrl,
                    files = allVideoFiles
                )
            )
            TorrServeResult.Ready(chosenEntry.streamUrl)
        } catch (ce: CancellationException) {
            dropTorrServeHashIfGen(trackedHash, myGen)
            localScope?.let { sc ->
                runCatching { sc.coroutineContext[Job]?.cancel() }
                synchronized(lifecycleLock) {
                    if (streamSessionGen.get() == myGen && serverScope === sc) serverScope = null
                }
            }
            throw ce
        } catch (t: Throwable) {
            LimioLogger.warn("STREAMER", "TorrServe start error: ${t.message}")
            dropTorrServeHashIfGen(trackedHash, myGen)
            localScope?.let { sc ->
                runCatching { sc.coroutineContext[Job]?.cancel() }
                synchronized(lifecycleLock) {
                    if (streamSessionGen.get() == myGen && serverScope === sc) serverScope = null
                }
            }
            TorrServeResult.Unavailable
        }
    }

    private fun postTorrServeJson(payload: JSONObject, timeoutMs: Int): JSONObject? {
        return runCatching {
            val bytes = payload.toString().toByteArray(Charsets.UTF_8)
            val conn = (URL("$LOCAL_TORRSERVE_BASE/torrents").openConnection() as HttpURLConnection).apply {
                connectTimeout = 1_500
                readTimeout = timeoutMs
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
            }
            conn.outputStream.use { it.write(bytes) }
            val respText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            conn.disconnect()
            if (respText.trim().startsWith("{")) JSONObject(respText) else null
        }.getOrNull()
    }

    private fun cleanupUnstoredLocalResources(
        localSrv: ServerSocket?,
        srvStored: Boolean,
        localSm: SessionManager?,
        smStored: Boolean,
        localScope: CoroutineScope?,
        scopeStored: Boolean,
        workDir: File?,
        dirStored: Boolean,
        localClientSockets: MutableSet<Socket>? = null
    ) {
        if (!scopeStored) {
            localClientSockets?.toList()?.forEach { c -> runCatching { c.close() } }
            localClientSockets?.clear()
        }
        if (localScope != null && !scopeStored) {
            runCatching { localScope.coroutineContext[Job]?.cancel() }
        }
        if (localSrv != null && !srvStored) {
            runCatching { localSrv.close() }
        }
        val unstoredSm = if (!smStored) localSm else null
        val unstoredDir = if (!dirStored) workDir else null
        if (unstoredSm != null || unstoredDir != null) {
            val dirCanon = runCatching { unstoredDir?.canonicalPath }.getOrNull()
            Thread {
                try {
                    runCatching { unstoredSm?.stop() }
                    runCatching { unstoredDir?.deleteRecursively() }
                } finally {
                    if (dirCanon != null) activeOrStoppingDirs.remove(dirCanon)
                }
            }.start()
        }
    }

    private suspend fun startViaEmbeddedEngine(
        context: Context,
        enrichedMagnet: String,
        targetSeason: Int,
        targetEpisode: Int,
        myGen: Long,
        episodeMissingOut: AtomicBoolean = AtomicBoolean(false),
        onStatus: (TorrentStreamStatus) -> Unit
    ): String? {
        // Unique per-session workDir prevents async stopStream() cleanup of a previous torrent
        // from ever deleting an active new torrent session's downloaded pieces!
        val rootBufDir = File(context.cacheDir, "limio_torrent_buf").apply { mkdirs() }
        purgeOrphanSessionDirs(rootBufDir)
        val workDir = File(rootBufDir, "s_${System.nanoTime()}").apply { mkdirs() }
        runCatching { activeOrStoppingDirs.add(workDir.canonicalPath) }
        val dhtFile = File(context.cacheDir, DHT_STATE_FILE_NAME)

        var localSm: SessionManager? = null
        var localSrv: ServerSocket? = null
        var localScope: CoroutineScope? = null
        var smStored = false
        var srvStored = false
        var scopeStored = false
        var dirStored = false

        val genOkDir = synchronized(lifecycleLock) {
            if (streamSessionGen.get() == myGen) {
                bufferDir = workDir
                dhtStateFileRef = dhtFile
                lastMainPieceIndex = -1
                activeMainReaderGen.incrementAndGet()
                dirStored = true
                true
            } else {
                false
            }
        }
        if (!genOkDir) {
            cleanupUnstoredLocalResources(null, false, null, false, null, false, workDir, false)
            return null
        }

        return try {
            onStatus(TorrentStreamStatus(stageText = "Запуск торрент-движка..."))

            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)
            val isLowRam = BuildConfig.IS_LITE_EDITION ||
                (am?.isLowRamDevice == true) ||
                (memInfo.totalMem in 1..2_800_000_000L)
            val cfg = computeStreamingEngineConfig(isLowRam)

            val sp = SettingsPack().apply {
                setInteger(settings_pack.int_types.connections_limit.swigValue(), cfg.connectionsLimit)
                setInteger(settings_pack.int_types.connection_speed.swigValue(), cfg.connectionSpeed)
                setInteger(settings_pack.int_types.torrent_connect_boost.swigValue(), cfg.torrentConnectBoost)
                setInteger(settings_pack.int_types.unchoke_slots_limit.swigValue(), cfg.unchokeSlotsLimit)
                setInteger(settings_pack.int_types.max_out_request_queue.swigValue(), cfg.maxOutRequestQueue)
                setInteger(settings_pack.int_types.aio_threads.swigValue(), cfg.aioThreads)
                setInteger(settings_pack.int_types.upload_rate_limit.swigValue(), cfg.uploadRateLimitBytes)
                setInteger(settings_pack.int_types.tracker_completion_timeout.swigValue(), cfg.trackerCompletionTimeoutSec)
                setInteger(settings_pack.int_types.tracker_receive_timeout.swigValue(), cfg.trackerReceiveTimeoutSec)
                setInteger(settings_pack.int_types.stop_tracker_timeout.swigValue(), 1)
                setInteger(settings_pack.int_types.peer_connect_timeout.swigValue(), cfg.peerConnectTimeoutSec)
                setInteger(settings_pack.int_types.request_timeout.swigValue(), cfg.requestTimeoutSec)
                setInteger(settings_pack.int_types.piece_timeout.swigValue(), cfg.pieceTimeoutSec)
                setInteger(settings_pack.int_types.peer_timeout.swigValue(), 20)
                setInteger(settings_pack.int_types.active_downloads.swigValue(), 1)
                setInteger(settings_pack.int_types.active_seeds.swigValue(), 1)
                setInteger(settings_pack.int_types.active_limit.swigValue(), 4)
                setInteger(
                    settings_pack.int_types.disk_write_mode.swigValue(),
                    settings_pack.io_buffer_mode_t.write_through.swigValue()
                )
                setBoolean(settings_pack.bool_types.enable_dht.swigValue(), true)
                setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), true)
                setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), cfg.enableUpnp)
                setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), cfg.enableNatPmp)
                setBoolean(settings_pack.bool_types.announce_to_all_trackers.swigValue(), cfg.announceToAllTrackers)
                setBoolean(settings_pack.bool_types.announce_to_all_tiers.swigValue(), cfg.announceToAllTiers)
                setBoolean(settings_pack.bool_types.use_dht_as_fallback.swigValue(), cfg.useDhtAsFallback)
                setBoolean(settings_pack.bool_types.dht_aggressive_lookups.swigValue(), true)
                setBoolean(settings_pack.bool_types.dht_extended_routing_table.swigValue(), true)
                setBoolean(settings_pack.bool_types.strict_end_game_mode.swigValue(), cfg.strictEndGameMode)
                setBoolean(settings_pack.bool_types.prioritize_partial_pieces.swigValue(), cfg.prioritizePartialPieces)
                setDhtBootstrapNodes(cfg.dhtBootstrapNodes)
            }

            // Load persisted DHT routing table when available for sub-second swarm discovery, and switch to
            // POSIX disk I/O so 32-bit boxes & 4 GB TVs never hit 64-bit mmap OOM/stalls on 40-80 GB 4K MKVs!
            val sessionParams = if (dhtFile.exists() && dhtFile.length() in 32L..512_000L) {
                runCatching { SessionParams(dhtFile).apply { setSettings(sp) } }
                    .getOrElse { SessionParams(sp) }
            } else {
                SessionParams(sp)
            }
            if (cfg.usePosixDiskIo) {
                runCatching { sessionParams.setPosixDiskIO() }
            }

            currentCoroutineContext().ensureActive()
            if (streamSessionGen.get() != myGen) {
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                return null
            }
            val sm = SessionManager(false)
            localSm = sm
            sm.start(sessionParams)
            val genOkSm = synchronized(lifecycleLock) {
                if (streamSessionGen.get() == myGen) {
                    sessionManager = sm
                    smStored = true
                    true
                } else {
                    false
                }
            }
            if (!genOkSm) {
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                return null
            }

            // Single-stage live magnet join (DEFAULT_DONT_DOWNLOAD | SEQUENTIAL_DOWNLOAD):
            // Peers connected during metadata exchange STAY CONNECTED immediately for streaming with ZERO re-announce penalty!
            onStatus(TorrentStreamStatus(stageText = "Подключение к сидам и трекерам..."))
            val targetSha1: Sha1Hash? = runCatching {
                AddTorrentParams.parseMagnetUri(enrichedMagnet).infoHashes.best
            }.getOrNull() ?: extractInfoHash(enrichedMagnet).takeIf { it.length == 40 }?.let {
                runCatching { Sha1Hash.parseHex(it) }.getOrNull()
            }
            if (targetSha1 == null) {
                onStatus(TorrentStreamStatus(stageText = "", error = "Повреждённая magnet-ссылка раздачи."))
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                stopStreamIfGen(myGen)
                return null
            }

            val addFlags = TorrentFlags.DEFAULT_DONT_DOWNLOAD.or_(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            sm.download(enrichedMagnet, workDir, addFlags)

            var handle: TorrentHandle? = null
            var findLoops = 0
            while (handle == null && findLoops < 45 && streamSessionGen.get() == myGen) {
                val found = runCatching { sm.find(targetSha1) }.getOrNull()
                if (found != null && found.isValid) {
                    handle = found
                    break
                }
                delay(100)
                findLoops++
            }
            if (streamSessionGen.get() != myGen) {
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                return null
            }
            if (handle == null) {
                onStatus(TorrentStreamStatus(stageText = "", error = "Не удалось добавить раздачу. Пробуем соседний вариант."))
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                stopStreamIfGen(myGen)
                return null
            }
            val genOkHandle = synchronized(lifecycleLock) {
                if (streamSessionGen.get() == myGen) {
                    activeHandle = handle
                    true
                } else {
                    false
                }
            }
            if (!genOkHandle) {
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                return null
            }
            runCatching { handle.resume() }

            var metaLoops = 0
            while (!handle.status().hasMetadata() && metaLoops < 68 && streamSessionGen.get() == myGen) {
                val st = handle.status()
                val dhtCount = runCatching { sm.dhtNodes() }.getOrDefault(0L)
                if (metaLoops == 11 || metaLoops == 28 || metaLoops == 46) {
                    if (st.numPeers() == 0) {
                        runCatching { handle.forceReannounce(0, -1, TorrentHandle.IGNORE_MIN_INTERVAL) }
                        runCatching { handle.forceDHTAnnounce() }
                        runCatching { handle.forceLSDAnnounce() }
                    }
                }
                val metaStage = when {
                    st.numPeers() > 0 -> "Получаем список файлов от пиров (${st.numPeers()})..."
                    dhtCount > 0L -> "Поиск раздающих (DHT: $dhtCount узлов)..."
                    else -> "Подключение к трекерам и DHT..."
                }
                onStatus(
                    TorrentStreamStatus(
                        stageText = metaStage,
                        seeds = st.numSeeds(),
                        peers = st.numPeers(),
                        speedKbps = st.downloadPayloadRate() / 1024
                    )
                )
                delay(350)
                metaLoops++
            }
            if (streamSessionGen.get() != myGen) {
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                return null
            }

            val ti = if (handle.status().hasMetadata()) runCatching { handle.torrentFile() }.getOrNull() else null
            if (ti == null) {
                val st = runCatching { handle.status() }.getOrNull()
                LimioLogger.warn(
                    "STREAMER",
                    "Magnet metadata timeout (24s) peers=${st?.numPeers() ?: 0} dht=${runCatching { sm.dhtNodes() }.getOrDefault(0)} for ${enrichedMagnet.take(80)}"
                )
                onStatus(TorrentStreamStatus(stageText = "", error = "Раздача долго не отвечает (0 метаданных). Переключаемся или выберите соседнюю раздачу."))
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                stopStreamIfGen(myGen)
                return null
            }
            val genOkInfo = synchronized(lifecycleLock) {
                if (streamSessionGen.get() == myGen) {
                    activeInfo = ti
                    true
                } else {
                    false
                }
            }
            if (!genOkInfo) {
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                return null
            }

            val fs = ti.files()
            val rawCandidates = mutableListOf<Triple<Int, String, Long>>()
            for (i in 0 until ti.numFiles()) {
                val p = fs.filePath(i)
                val ext = p.substringAfterLast('.', "").lowercase(Locale.ROOT)
                val sz = fs.fileSize(i)
                if (ext in VIDEO_EXTENSIONS && sz > 15L * 1024 * 1024 &&
                    !p.contains("sample", ignoreCase = true) && !p.contains("trailer", ignoreCase = true)
                ) {
                    rawCandidates.add(Triple(i, p, sz))
                }
            }

            val chosenIdx = selectBestCandidateId(rawCandidates, targetSeason, targetEpisode)
            if (chosenIdx == -2) {
                episodeMissingOut.set(true)
                onStatus(
                    TorrentStreamStatus(
                        stageText = "",
                        error = "В выбранной раздаче только ${rawCandidates.size} сер. — серии $targetEpisode в ней нет. Откройте полную раздачу во вкладке «Торренты»."
                    )
                )
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                stopStreamIfGen(myGen)
                return null
            }
            if (chosenIdx < 0) {
                onStatus(TorrentStreamStatus(stageText = "", error = "В этой раздаче не найден видеофайл нужной серии."))
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                stopStreamIfGen(myGen)
                return null
            }
            val genOkIdx = synchronized(lifecycleLock) {
                if (streamSessionGen.get() == myGen) {
                    selectedFileIndex = chosenIdx
                    true
                } else {
                    false
                }
            }
            if (!genOkIdx) {
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                return null
            }

            val filePriorities = Priority.array(Priority.IGNORE, ti.numFiles())
            filePriorities[chosenIdx] = Priority.TOP_PRIORITY
            handle.prioritizeFiles(filePriorities)

            val fileName = fs.fileName(chosenIdx)
            val fileSize = fs.fileSize(chosenIdx)

            prioritizeHeaderAndTail(ti, handle, chosenIdx, fileSize)

            currentCoroutineContext().ensureActive()
            if (streamSessionGen.get() != myGen) {
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                return null
            }
            val srv = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
            localSrv = srv
            val token = java.util.UUID.randomUUID().toString().replace("-", "")
            val genOkSrv = synchronized(lifecycleLock) {
                if (streamSessionGen.get() == myGen) {
                    serverSocket = srv
                    streamToken = token
                    srvStored = true
                    true
                } else {
                    false
                }
            }
            if (!genOkSrv) {
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                return null
            }
            val localPort = srv.localPort

            val allVideoFiles = buildCleanVideoFileList(rawCandidates) { idx, p ->
                val ext = p.substringAfterLast('.', "mkv").lowercase(Locale.ROOT)
                "http://127.0.0.1:$localPort/file/$idx/$token/stream.$ext"
            }

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + streamerErrHandler)
            val sessionClients: MutableSet<Socket> = Collections.newSetFromMap(ConcurrentHashMap())
            localScope = scope
            val genOkScope = synchronized(lifecycleLock) {
                if (streamSessionGen.get() == myGen) {
                    serverScope = scope
                    activeClientSockets = sessionClients
                    scopeStored = true
                    true
                } else {
                    false
                }
            }
            if (!genOkScope) {
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored, sessionClients)
                return null
            }
            scope.launch {
                while (isActive && !srv.isClosed && streamSessionGen.get() == myGen) {
                    val client = runCatching { srv.accept() }.getOrNull() ?: break
                    if (streamSessionGen.get() != myGen || !isActive) {
                        runCatching { client.close() }
                        break
                    }
                    launch { handleHttpClient(client, workDir, ti, handle, myGen, token, sessionClients) }
                }
            }

            val firstReq = ti.mapFile(chosenIdx, 0L, 64 * 1024)
            val firstPiece = firstReq.piece()
            val tailLastPiece = if (fileSize > 4L * 1024 * 1024) {
                ti.mapFile(chosenIdx, fileSize - 1, 1).piece()
            } else -1

            var waitedLoops = 0
            while (!handle.havePiece(firstPiece) && waitedLoops < 62 && streamSessionGen.get() == myGen) {
                val st = handle.status()
                if (waitedLoops == 17 || waitedLoops == 37) {
                    if (st.downloadPayloadRate() <= 0) {
                        runCatching { handle.forceReannounce(0, -1, TorrentHandle.IGNORE_MIN_INTERVAL) }
                        runCatching { handle.forceDHTAnnounce() }
                    }
                }
                onStatus(
                    TorrentStreamStatus(
                        stageText = "Предзагрузка начала видео...",
                        seeds = st.numSeeds(),
                        peers = st.numPeers(),
                        speedKbps = st.downloadPayloadRate() / 1024,
                        selectedFileName = fileName,
                        files = allVideoFiles
                    )
                )
                delay(350)
                waitedLoops++
            }
            if (streamSessionGen.get() != myGen) {
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                return null
            }

            // NEVER hand ExoPlayer a dead 0-byte localhost URL when firstPiece never arrived!
            if (!handle.havePiece(firstPiece)) {
                val st = runCatching { handle.status() }.getOrNull()
                LimioLogger.warn(
                    "STREAMER",
                    "Prebuffer failed: firstPiece=$firstPiece missing after 22s (seeds=${st?.numSeeds() ?: 0}, peers=${st?.numPeers() ?: 0}, rate=${st?.downloadPayloadRate() ?: 0})"
                )
                onStatus(
                    TorrentStreamStatus(
                        stageText = "",
                        seeds = st?.numSeeds() ?: 0,
                        peers = st?.numPeers() ?: 0,
                        error = "Раздача не отдаёт видеопоток (сидов: ${st?.numSeeds() ?: 0}, пиров: ${st?.numPeers() ?: 0}). Выберите другую раздачу."
                    )
                )
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                stopStreamIfGen(myGen)
                return null
            }

            // Give MKV Cues / MP4 moov tail piece up to 2.4s bonus when header loaded quickly so ExoPlayer opens instantaneously
            if (tailLastPiece >= 0 && !handle.havePiece(tailLastPiece) && waitedLoops < 20) {
                var tailLoops = 0
                while (!handle.havePiece(tailLastPiece) && tailLoops < 8 && streamSessionGen.get() == myGen) {
                    delay(300)
                    tailLoops++
                }
            }
            if (streamSessionGen.get() != myGen) {
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                return null
            }
            runCatching { handle.flushCache() }

            val ext = fileName.substringAfterLast('.', "mkv").lowercase(Locale.ROOT)
            val streamUrl = "http://127.0.0.1:$localPort/file/$chosenIdx/$token/stream.$ext"

            val mJob = scope.launch {
                try {
                    while (isActive && streamSessionGen.get() == myGen) {
                        val h = activeHandle ?: break
                        val st = runCatching { h.takeIf { it.isValid }?.status() }.getOrNull() ?: break
                        onStatus(
                            TorrentStreamStatus(
                                stageText = "Воспроизведение",
                                seeds = st.numSeeds(),
                                peers = st.numPeers(),
                                speedKbps = st.downloadPayloadRate() / 1024,
                                selectedFileName = fileName,
                                readyUrl = streamUrl,
                                files = allVideoFiles
                            )
                        )
                        delay(1500)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
            }
            val genOkMonitor = synchronized(lifecycleLock) {
                if (streamSessionGen.get() == myGen) {
                    monitorJob = mJob
                    true
                } else {
                    false
                }
            }
            if (!genOkMonitor) {
                runCatching { mJob.cancel() }
                cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
                return null
            }

            val readyStatus = handle.status()
            onStatus(
                TorrentStreamStatus(
                    stageText = "Готово",
                    seeds = readyStatus.numSeeds(),
                    peers = readyStatus.numPeers(),
                    speedKbps = readyStatus.downloadPayloadRate() / 1024,
                    selectedFileName = fileName,
                    readyUrl = streamUrl,
                    files = allVideoFiles
                )
            )
            streamUrl
        } catch (ce: CancellationException) {
            cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
            stopStreamIfGen(myGen)
            throw ce
        } catch (t: Throwable) {
            LimioLogger.error("STREAMER", "Streamer failure", t)
            onStatus(TorrentStreamStatus(stageText = "", error = "Не удалось запустить выбранную раздачу. Попробуйте соседний вариант."))
            cleanupUnstoredLocalResources(localSrv, srvStored, localSm, smStored, localScope, scopeStored, workDir, dirStored)
            stopStreamIfGen(myGen)
            null
        }
    }

    fun purgeOrphanBuffersOnStartup(context: Context) {
        Thread({
            runCatching {
                val rootBufDir = File(context.cacheDir, "limio_torrent_buf")
                if (rootBufDir.exists()) {
                    purgeOrphanSessionDirs(rootBufDir)
                }
            }
        }, "limio-torrent-orphan-clean").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
            start()
        }
    }

    private fun purgeOrphanSessionDirs(rootBufDir: File) {
        val children = rootBufDir.listFiles() ?: return
        for (child in children) {
            val canon = runCatching { child.canonicalPath }.getOrNull() ?: continue
            if (canon !in activeOrStoppingDirs) {
                runCatching { child.deleteRecursively() }
            }
        }
    }

    private fun beginNewStreamSession(incomingHash: String, allowKeepSameTorrServe: Boolean): Long {
        val myGen: Long
        val mon: Job?
        val sock: ServerSocket?
        val scope: CoroutineScope?
        val clientSockets: MutableSet<Socket>?
        val oldTsHash: String
        val sm: SessionManager?
        val dirToClean: File?
        val dhtFile: File?
        synchronized(lifecycleLock) {
            myGen = streamSessionGen.incrementAndGet()
            mon = monitorJob
            monitorJob = null
            sock = serverSocket
            serverSocket = null
            streamToken = ""
            scope = serverScope
            serverScope = null
            clientSockets = activeClientSockets
            activeClientSockets = null
            activeHandle = null
            activeInfo = null
            selectedFileIndex = -1
            val keepSameTs = allowKeepSameTorrServe &&
                incomingHash.isNotBlank() &&
                activeTorrServeHash.equals(incomingHash, ignoreCase = true)
            if (activeTorrServeHash.isNotBlank() && !keepSameTs) {
                oldTsHash = activeTorrServeHash
                activeTorrServeHash = ""
            } else {
                oldTsHash = ""
            }
            sm = sessionManager
            sessionManager = null
            dirToClean = bufferDir
            bufferDir = null
            dhtFile = dhtStateFileRef
            activeMainReaderGen.incrementAndGet()
            lastMainPieceIndex = -1
        }
        teardownCapturedResources(
            mon = mon,
            sock = sock,
            scope = scope,
            clientSockets = clientSockets,
            tsHash = oldTsHash,
            syncDropTorrServe = true,
            sm = sm,
            dirToClean = dirToClean,
            dhtFile = dhtFile
        )
        return myGen
    }

    fun stopStream() {
        stopStreamInternal(expectedGen = null)
    }

    private fun stopStreamIfGen(myGen: Long) {
        stopStreamInternal(expectedGen = myGen)
    }

    private fun stopStreamInternal(expectedGen: Long?) {
        val mon: Job?
        val sock: ServerSocket?
        val scope: CoroutineScope?
        val clientSockets: MutableSet<Socket>?
        val tsHash: String
        val sm: SessionManager?
        val dirToClean: File?
        val dhtFile: File?
        synchronized(lifecycleLock) {
            if (expectedGen != null && streamSessionGen.get() != expectedGen) return
            streamSessionGen.incrementAndGet()
            mon = monitorJob
            monitorJob = null
            sock = serverSocket
            serverSocket = null
            streamToken = ""
            scope = serverScope
            serverScope = null
            clientSockets = activeClientSockets
            activeClientSockets = null
            activeHandle = null
            activeInfo = null
            selectedFileIndex = -1
            tsHash = activeTorrServeHash
            activeTorrServeHash = ""
            sm = sessionManager
            sessionManager = null
            dirToClean = bufferDir
            bufferDir = null
            dhtFile = dhtStateFileRef
            activeMainReaderGen.incrementAndGet()
            lastMainPieceIndex = -1
        }
        teardownCapturedResources(
            mon = mon,
            sock = sock,
            scope = scope,
            clientSockets = clientSockets,
            tsHash = tsHash,
            syncDropTorrServe = false,
            sm = sm,
            dirToClean = dirToClean,
            dhtFile = dhtFile
        )
    }

    private fun teardownCapturedResources(
        mon: Job?,
        sock: ServerSocket?,
        scope: CoroutineScope?,
        clientSockets: MutableSet<Socket>?,
        tsHash: String,
        syncDropTorrServe: Boolean,
        sm: SessionManager?,
        dirToClean: File?,
        dhtFile: File?
    ) {
        runCatching { mon?.cancel() }
        runCatching { sock?.close() }
        clientSockets?.toList()?.forEach { c -> runCatching { c.close() } }
        clientSockets?.clear()
        val scopeJob = scope?.coroutineContext?.get(Job)
        runCatching { scopeJob?.cancel() }

        if (tsHash.isNotBlank()) {
            if (syncDropTorrServe) {
                runCatching {
                    postTorrServeJson(JSONObject().put("action", "drop").put("hash", tsHash), timeoutMs = 1_200)
                }
            } else {
                Thread {
                    runCatching {
                        postTorrServeJson(JSONObject().put("action", "drop").put("hash", tsHash), timeoutMs = 1_500)
                    }
                }.start()
            }
        }

        val dirCanon = runCatching { dirToClean?.canonicalPath }.getOrNull()
        if (sm != null) {
            Thread {
                try {
                    runCatching {
                        runBlocking {
                            withTimeoutOrNull(1_500L) {
                                mon?.join()
                                scopeJob?.join()
                            }
                        }
                    }
                    if (dhtFile != null) {
                        runCatching {
                            if (sm.dhtNodes() >= 15L) {
                                val stateBytes = sm.saveState()
                                if (stateBytes != null && stateBytes.size in 32..512_000) {
                                    val tmp = File(dhtFile.parentFile, "${dhtFile.name}.tmp")
                                    tmp.writeBytes(stateBytes)
                                    tmp.renameTo(dhtFile)
                                }
                            }
                        }
                    }
                    runCatching { sm.stop() }
                    runCatching { dirToClean?.deleteRecursively() }
                } finally {
                    if (dirCanon != null) activeOrStoppingDirs.remove(dirCanon)
                }
            }.start()
        } else if (dirToClean != null) {
            Thread {
                try {
                    runCatching {
                        runBlocking {
                            withTimeoutOrNull(1_500L) {
                                mon?.join()
                                scopeJob?.join()
                            }
                        }
                    }
                    runCatching { dirToClean.deleteRecursively() }
                } finally {
                    if (dirCanon != null) activeOrStoppingDirs.remove(dirCanon)
                }
            }.start()
        }
    }

    private fun prioritizeHeaderAndTail(
        ti: TorrentInfo,
        handle: TorrentHandle,
        fileIndex: Int,
        fileSize: Long
    ) {
        val pieceLen = ti.pieceLength().coerceAtLeast(32 * 1024)
        val headPieces = ((8L * 1024 * 1024) / pieceLen).toInt().coerceIn(2, 24)
        val startPiece = ti.mapFile(fileIndex, 0L, 1024).piece()
        for (i in 0 until headPieces) {
            val p = (startPiece + i).coerceAtMost(ti.numPieces() - 1)
            handle.piecePriority(p, Priority.TOP_PRIORITY)
            handle.setPieceDeadline(p, i * 120)
        }

        if (fileSize > 4L * 1024 * 1024) {
            val tailStartOffset = (fileSize - 2L * 1024 * 1024).coerceAtLeast(0L)
            val tailFirstPiece = ti.mapFile(fileIndex, tailStartOffset, 1024).piece()
            val tailLastPiece = ti.mapFile(fileIndex, fileSize - 1, 1).piece()
            for (p in tailFirstPiece..tailLastPiece) {
                handle.piecePriority(p, Priority.TOP_PRIORITY)
                handle.setPieceDeadline(p, 400)
            }
        }
    }

    /**
     * Strictly byte-bounded HTTP header line reader: stops reading at [maxBytes] BEFORE allocating
     * strings on the heap, so an untrusted local socket client can never trigger OOM via newline-less spam.
     */
    internal fun readBoundedHttpLine(input: InputStream, maxBytes: Int = 4096): String? {
        val buf = ByteArrayOutputStream(min(maxBytes, 256))
        var sawAny = false
        while (buf.size() < maxBytes) {
            val b = input.read()
            if (b == -1) {
                return if (sawAny) buf.toString(Charsets.ISO_8859_1.name()) else null
            }
            sawAny = true
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                buf.write(b)
            }
        }
        return buf.toString(Charsets.ISO_8859_1.name())
    }

    internal sealed interface HttpByteRange {
        data class Full(val startByte: Long, val endByte: Long) : HttpByteRange
        data class Partial(val startByte: Long, val endByte: Long) : HttpByteRange
        data object Unsatisfiable : HttpByteRange
    }

    internal fun parseHttpByteRange(rangeHeader: String, totalSize: Long): HttpByteRange {
        if (totalSize <= 0L) return HttpByteRange.Unsatisfiable
        val trimmed = rangeHeader.trim()
        if (!trimmed.startsWith("bytes=", ignoreCase = true)) {
            return HttpByteRange.Full(startByte = 0L, endByte = totalSize - 1L)
        }
        val spec = trimmed.drop(6).substringBefore(',').trim()
        if (!spec.contains('-')) return HttpByteRange.Unsatisfiable
        val sPart = spec.substringBefore('-').trim()
        val ePart = spec.substringAfter('-', "").trim()
        if (sPart.isEmpty()) {
            if (ePart.isEmpty()) return HttpByteRange.Unsatisfiable
            val suffixLen = ePart.toLongOrNull() ?: return HttpByteRange.Unsatisfiable
            if (suffixLen <= 0L) return HttpByteRange.Unsatisfiable
            return HttpByteRange.Partial(
                startByte = (totalSize - suffixLen).coerceAtLeast(0L),
                endByte = totalSize - 1L
            )
        }
        val parsedStart = sPart.toLongOrNull() ?: return HttpByteRange.Unsatisfiable
        if (parsedStart < 0L || parsedStart >= totalSize) return HttpByteRange.Unsatisfiable
        if (ePart.isEmpty()) {
            return HttpByteRange.Partial(startByte = parsedStart, endByte = totalSize - 1L)
        }
        val parsedEnd = ePart.toLongOrNull() ?: return HttpByteRange.Unsatisfiable
        if (parsedEnd < parsedStart) return HttpByteRange.Unsatisfiable
        return HttpByteRange.Partial(
            startByte = parsedStart,
            endByte = parsedEnd.coerceAtMost(totalSize - 1L)
        )
    }

    private suspend fun handleHttpClient(
        socket: Socket,
        saveRoot: File,
        ti: TorrentInfo,
        handle: TorrentHandle,
        myGen: Long,
        expectedToken: String,
        sessionClients: MutableSet<Socket>
    ) {
        if (streamSessionGen.get() != myGen || !currentCoroutineContext().isActive) {
            runCatching { socket.close() }
            return
        }
        sessionClients.add(socket)
        try {
            if (streamSessionGen.get() != myGen || !currentCoroutineContext().isActive) {
                runCatching { socket.close() }
                return
            }
            socket.use { sock ->
                sock.soTimeout = 35_000
                runCatching { sock.tcpNoDelay = true }
                val input = BufferedInputStream(sock.getInputStream(), 8 * 1024)
                val reqLine = readBoundedHttpLine(input, maxBytes = 2048) ?: return
                if (streamSessionGen.get() != myGen) return
                val isHead = reqLine.startsWith("HEAD", ignoreCase = true)
                val reqPath = reqLine.substringAfter(' ').substringBefore(' ')
                if (expectedToken.isEmpty() || !reqPath.contains("/$expectedToken/")) {
                    runCatching {
                        sock.getOutputStream().apply {
                            write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            flush()
                        }
                    }
                    return
                }
                val pathFileIdx = Regex("""/file/(\d+)/""").find(reqPath)?.groupValues?.get(1)?.toIntOrNull()
                if (streamSessionGen.get() != myGen) return
                val fileIndex = if (pathFileIdx != null && pathFileIdx in 0 until ti.numFiles()) {
                    if (pathFileIdx != selectedFileIndex) switchEmbeddedFilePriority(pathFileIdx, expectedGen = myGen)
                    pathFileIdx
                } else {
                    selectedFileIndex.coerceAtLeast(0)
                }

                var rangeHeader = ""
                var headerCount = 0
                while (headerCount++ < 100 && streamSessionGen.get() == myGen) {
                    val h = readBoundedHttpLine(input, maxBytes = 4096) ?: break
                    if (h.isEmpty()) break
                    if (h.startsWith("Range:", ignoreCase = true)) {
                        rangeHeader = h.substringAfter(':').trim()
                    }
                }
                if (streamSessionGen.get() != myGen) return

                val fs = ti.files()
                val totalSize = fs.fileSize(fileIndex)
                val relPath = fs.filePath(fileIndex)
                val targetFile = File(saveRoot, relPath)
                val insideRoot = runCatching {
                    targetFile.canonicalPath.startsWith(saveRoot.canonicalPath + File.separator)
                }.getOrDefault(false)
                if (!insideRoot) {
                    runCatching {
                        sock.getOutputStream().apply {
                            write("HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            flush()
                        }
                    }
                    return
                }
                if (totalSize <= 0L) {
                    runCatching {
                        sock.getOutputStream().apply {
                            write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            flush()
                        }
                    }
                    return
                }
                val mime = guessMime(fs.fileName(fileIndex))

                val parsedRange = parseHttpByteRange(rangeHeader, totalSize)
                val isPartial: Boolean
                val startByte: Long
                val endByte: Long
                when (parsedRange) {
                    is HttpByteRange.Full -> {
                        isPartial = false
                        startByte = parsedRange.startByte
                        endByte = parsedRange.endByte
                    }
                    is HttpByteRange.Partial -> {
                        isPartial = true
                        startByte = parsedRange.startByte
                        endByte = parsedRange.endByte
                    }
                    HttpByteRange.Unsatisfiable -> {
                        runCatching {
                            sock.getOutputStream().apply {
                                write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$totalSize\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                                flush()
                            }
                        }
                        return
                    }
                }

                val contentLength = (endByte - startByte) + 1L
                val out: OutputStream = sock.getOutputStream()
                val statusHeader = if (isPartial) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 200 OK"
                val headers = buildString {
                    append("$statusHeader\r\n")
                    append("Content-Type: $mime\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    if (isPartial) {
                        append("Content-Range: bytes $startByte-$endByte/$totalSize\r\n")
                    }
                    append("Content-Length: $contentLength\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(headers.toByteArray(Charsets.US_ASCII))
                out.flush()
                if (isHead || streamSessionGen.get() != myGen) return

                val pieceLen = ti.pieceLength().coerceAtLeast(32 * 1024)
                val startPiece = ti.mapFile(fileIndex, startByte, 1).piece()
                val isSmallTailOrHeaderProbe = contentLength <= 4L * 1024 * 1024 || startByte >= (totalSize - 8L * 1024 * 1024).coerceAtLeast(0L)
                val myMainGen = if (!isSmallTailOrHeaderProbe) {
                    val gen = activeMainReaderGen.incrementAndGet()
                    val prevMain = lastMainPieceIndex
                    if (prevMain >= 0 && abs(startPiece - prevMain) > 12) {
                        runCatching { handle.clearPieceDeadlines() }
                    }
                    lastMainPieceIndex = startPiece
                    gen
                } else {
                    -1L
                }

                val buf = ByteArray(64 * 1024)
                var pos = startByte
                var lastScheduledWindowPiece = -1
                var openRaf: RandomAccessFile? = null
                var diskFailRetries = 0

                try {
                    while (pos <= endByte && streamSessionGen.get() == myGen && currentCoroutineContext().isActive) {
                        if (myMainGen > 0L && activeMainReaderGen.get() != myMainGen) {
                            return
                        }
                        if (streamSessionGen.get() != myGen) return
                        val toRead = min(buf.size.toLong(), (endByte - pos) + 1L).toInt()
                        val firstPiece = ti.mapFile(fileIndex, pos, 1).piece()
                        val secondPiece = ti.mapFile(fileIndex, pos + toRead - 1, 1).piece()

                        if (firstPiece != lastScheduledWindowPiece) {
                            lastScheduledWindowPiece = firstPiece
                            if (myMainGen > 0L) lastMainPieceIndex = firstPiece
                            val windowBytes = if (isSmallTailOrHeaderProbe) 4L * 1024 * 1024 else 20L * 1024 * 1024
                            val windowCount = (windowBytes / pieceLen).toInt().coerceIn(3, 36)
                            for (w in 0 until windowCount) {
                                if (streamSessionGen.get() != myGen) return
                                val wp = firstPiece + w
                                if (wp >= ti.numPieces()) break
                                if (!handle.havePiece(wp)) {
                                    handle.piecePriority(wp, Priority.TOP_PRIORITY)
                                    handle.setPieceDeadline(wp, w * 130)
                                }
                            }
                        }

                        // CRITICAL libtorrent streaming rule: set time-critical deadline ONCE on entry
                        // (and refresh at most every ~4s), NEVER every 80ms — resetting every 80ms wipes
                        // libtorrent's adaptive slow-peer timeout and stops double-requesting from faster peers!
                        var waitCycles = 0
                        while (streamSessionGen.get() == myGen &&
                            currentCoroutineContext().isActive &&
                            (!handle.havePiece(firstPiece) || !handle.havePiece(secondPiece))
                        ) {
                            if (myMainGen > 0L && activeMainReaderGen.get() != myMainGen) {
                                return
                            }
                            if (shouldRefreshStalledDeadline(waitCycles)) {
                                if (streamSessionGen.get() != myGen) return
                                if (!handle.havePiece(firstPiece)) {
                                    handle.piecePriority(firstPiece, Priority.TOP_PRIORITY)
                                    handle.setPieceDeadline(firstPiece, 0)
                                }
                                if (secondPiece != firstPiece && !handle.havePiece(secondPiece)) {
                                    handle.piecePriority(secondPiece, Priority.TOP_PRIORITY)
                                    handle.setPieceDeadline(secondPiece, 60)
                                }
                                if (waitCycles > 0 && handle.status().numPeers() < 3) {
                                    runCatching { handle.forceReannounce(0, -1, TorrentHandle.IGNORE_MIN_INTERVAL) }
                                    runCatching { handle.forceDHTAnnounce() }
                                }
                            }
                            delay(80)
                            waitCycles++
                            if (waitCycles > 340) return
                        }
                        if (streamSessionGen.get() != myGen || !currentCoroutineContext().isActive) return

                        if (!targetFile.exists()) {
                            if (++diskFailRetries > 160) return
                            runCatching { handle.flushCache() }
                            delay(50)
                            continue
                        }

                        if (streamSessionGen.get() != myGen) return
                        val raf = openRaf ?: runCatching { RandomAccessFile(targetFile, "r") }.getOrNull()?.also {
                            openRaf = it
                        }
                        if (raf == null) {
                            if (++diskFailRetries > 160) return
                            delay(50)
                            continue
                        }

                        val readBytes = if (streamSessionGen.get() == myGen) {
                            runCatching {
                                raf.seek(pos)
                                raf.read(buf, 0, toRead)
                            }.getOrElse {
                                runCatching { openRaf?.close() }
                                openRaf = null
                                -1
                            }
                        } else {
                            return
                        }
                        if (readBytes <= 0) {
                            if (streamSessionGen.get() != myGen) return
                            if (++diskFailRetries > 160) return
                            runCatching { handle.flushCache() }
                            delay(45)
                            continue
                        }
                        diskFailRetries = 0
                        runCatching {
                            out.write(buf, 0, readBytes)
                        }.onFailure {
                            return
                        }
                        pos += readBytes
                    }
                    runCatching { out.flush() }
                } finally {
                    runCatching { openRaf?.close() }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            /* Client closed socket or session stopped */
        } finally {
            sessionClients.remove(socket)
        }
    }

    internal fun selectBestVideoFileIndex(
        ti: TorrentInfo,
        targetSeason: Int,
        targetEpisode: Int
    ): Int {
        val fs = ti.files()
        val candidates = mutableListOf<Triple<Int, String, Long>>()
        for (i in 0 until ti.numFiles()) {
            val path = fs.filePath(i)
            val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val size = fs.fileSize(i)
            if (ext in VIDEO_EXTENSIONS && size > 15L * 1024 * 1024) {
                val lower = path.lowercase(Locale.ROOT)
                if (!lower.contains("sample") && !lower.contains("trailer")) {
                    candidates.add(Triple(i, path, size))
                }
            }
        }
        if (candidates.isEmpty()) return -1
        return selectBestCandidateId(candidates, targetSeason, targetEpisode)
    }

    internal fun comparePathsNaturally(a: String, b: String): Int {
        var ia = 0
        var ib = 0
        val la = a.length
        val lb = b.length
        while (ia < la && ib < lb) {
            val ca = a[ia]
            val cb = b[ib]
            if (ca in '0'..'9' && cb in '0'..'9') {
                val startA = ia
                while (ia < la && a[ia] in '0'..'9') ia++
                val startB = ib
                while (ib < lb && b[ib] in '0'..'9') ib++

                var nonZeroA = startA
                while (nonZeroA < ia && a[nonZeroA] == '0') nonZeroA++
                var nonZeroB = startB
                while (nonZeroB < ib && b[nonZeroB] == '0') nonZeroB++

                val sigLenA = ia - nonZeroA
                val sigLenB = ib - nonZeroB
                if (sigLenA != sigLenB) return sigLenA - sigLenB

                for (k in 0 until sigLenA) {
                    val cmp = a[nonZeroA + k].compareTo(b[nonZeroB + k])
                    if (cmp != 0) return cmp
                }
                val rawLenDiff = (ia - startA) - (ib - startB)
                if (rawLenDiff != 0) return rawLenDiff
            } else {
                val lowA = ca.lowercaseChar()
                val lowB = cb.lowercaseChar()
                if (lowA != lowB) return lowA.compareTo(lowB)
                ia++
                ib++
            }
        }
        return (la - ia) - (lb - ib)
    }

    /**
     * Selects the exact video file for (targetSeason, targetEpisode).
     * Returns -2 when a multi-episode torrent pack genuinely does NOT contain [targetEpisode]
     * (e.g. partial pack with 8 files when user requested Episode 10) — NEVER silently replays Episode 1 or 8!
     */
    internal fun selectBestCandidateId(
        candidates: List<Triple<Int, String, Long>>,
        targetSeason: Int,
        targetEpisode: Int
    ): Int {
        if (candidates.isEmpty()) return -1
        if (targetEpisode <= 0) {
            return candidates.maxByOrNull { it.third }?.first ?: candidates.first().first
        }

        val explicitSpecialsRegex = Regex(
            """(?:(?<![\p{L}\p{N}])s00(?:[._\s/\-\]]|e\d)|\[s00\]|(?<![\p{L}\p{N}])00x\d|(?<![\p{L}\p{N}])season[._\s-]*0+(?!\d)|(?<![\p{L}\p{N}])сезон[._\s-]*0+(?!\d)|(?<![\p{L}\p{N}])(?:specials|special(?=[._\s-]*#?\d)|спецвыпуск[а-я]*|спешл[а-я]*|спэшл[а-я]*|ova|oad|ona)(?![\p{L}\p{N}]))""",
            RegexOption.IGNORE_CASE
        )
        val unambiguousBonusSpecialRegex = Regex(
            """(?:(?<![\p{L}\p{N}])s00(?:[._\s/\-\]]|e\d)|\[s00\]|(?<![\p{L}\p{N}])00x\d|(?<![\p{L}\p{N}])season[._\s-]*0+(?!\d)|(?<![\p{L}\p{N}])сезон[._\s-]*0+(?!\d)|(?<![\p{L}\p{N}])(?:specials|special(?=[._\s-]*#?\d)|спецвыпуск[а-я]*|спешл[а-я]*|спэшл[а-я]*|ova|oad)(?![\p{L}\p{N}]))""",
            RegexOption.IGNORE_CASE
        )
        val seasonZeroOtherSeasonRegex = Regex(
            """(?:(?<![\p{L}\p{N}])s(?!0+(?!\d))\d{1,2}(?:[._\s/\-\]]|e\d)|\[s(?!0+(?!\d))\d{1,2}\]|(?<![\p{L}\p{N}])(?!4x3(?![\p{L}\p{N}])|16x9(?![\p{L}\p{N}])|16x10(?![\p{L}\p{N}])|21x9(?![\p{L}\p{N}])|0+x)0*\d{1,2}x0*\d{1,3}(?![\p{L}\p{N}])|(?<![\p{L}\p{N}])season[._\s-]*(?!0+(?!\d))\d{1,2}(?!\d)|(?<![\p{L}\p{N}])сезон[._\s-]*(?!0+(?!\d))\d{1,2}(?!\d)|(?<![\p{L}\p{N}])(?!0+(?!\d))\d{1,2}(?:-?й)?[._\s-]*сезон(?![\p{L}\p{N}]))""",
            RegexOption.IGNORE_CASE
        )
        val strictNonZeroSeasonEpRegex = Regex(
            """(?:(?<![\p{L}\p{N}])s(?!0+(?!\d))0*\d{1,2}[._\s-]*e0*\d{1,3}(?!\d)|(?<![\p{L}\p{N}])(?!4x3(?![\p{L}\p{N}])|16x9(?![\p{L}\p{N}])|16x10(?![\p{L}\p{N}])|21x9(?![\p{L}\p{N}])|0+x)0*\d{1,2}x0*\d{1,3}(?!\d))""",
            RegexOption.IGNORE_CASE
        )
        fun isSeasonZeroCandidatePath(path: String): Boolean {
            if (!explicitSpecialsRegex.containsMatchIn(path)) return false
            if (strictNonZeroSeasonEpRegex.containsMatchIn(path)) return false
            val base = path.substringAfterLast('/')
            if (explicitSpecialsRegex.containsMatchIn(base)) {
                val lastSpecInBase = explicitSpecialsRegex.findAll(base).lastOrNull()?.range?.first ?: -1
                val lastOtherInBase = seasonZeroOtherSeasonRegex.findAll(base).lastOrNull()?.range?.first ?: -1
                if (lastOtherInBase > lastSpecInBase && !unambiguousBonusSpecialRegex.containsMatchIn(base)) {
                    return false
                }
                return true
            }
            val lastSpec = explicitSpecialsRegex.findAll(path).lastOrNull()?.range?.first ?: -1
            val lastOther = seasonZeroOtherSeasonRegex.findAll(path).lastOrNull()?.range?.first ?: -1
            return lastSpec > lastOther
        }
        val hasSpecialsCandidates = targetSeason == 0 && candidates.any { isSeasonZeroCandidatePath(it.second) }
        if (targetSeason == 0 && !hasSpecialsCandidates) {
            return -2
        }
        val isExplicitSeasonOrSpecials = targetSeason > 0 || hasSpecialsCandidates
        val sNum = if (hasSpecialsCandidates) 0 else targetSeason.coerceAtLeast(1)
        val seasonToken = if (sNum == 0) "0+" else "0*${sNum}"

        val otherSeasonRegex = if (isExplicitSeasonOrSpecials) {
            Regex(
                """(?:(?<![\p{L}\p{N}])s(?!0*${sNum}(?!\d))\d{1,2}(?:[._\s/\-\]]|e\d)|\[s(?!0*${sNum}(?!\d))\d{1,2}\]|(?<![\p{L}\p{N}])(?!4x3(?![\p{L}\p{N}])|16x9(?![\p{L}\p{N}])|16x10(?![\p{L}\p{N}])|21x9(?![\p{L}\p{N}])|0*${sNum}x)0*\d{1,2}x0*\d{1,3}(?![\p{L}\p{N}])|(?<![\p{L}\p{N}])season[._\s-]*(?!0*${sNum}(?!\d))\d{1,2}(?!\d)|(?<![\p{L}\p{N}])сезон[._\s-]*(?!0*${sNum}(?!\d))\d{1,2}(?!\d)|(?<![\p{L}\p{N}])(?!0*${sNum}(?!\d))\d{1,2}(?:-?й)?[._\s-]*сезон(?![\p{L}\p{N}]))""",
                RegexOption.IGNORE_CASE
            )
        } else null

        val strictSeasonEpBody =
            """(?<![\p{L}\p{N}])s0*\d{1,2}[._\s-]*e0*\d{1,3}(?!\d)|(?<![\p{L}\p{N}])(?!4x3(?![\p{L}\p{N}])|16x9(?![\p{L}\p{N}])|16x10(?![\p{L}\p{N}])|21x9(?![\p{L}\p{N}]))0*\d{1,2}x0*\d{1,3}(?!\d)"""
        val strictAnySeasonEpTagRegex = Regex("(?:$strictSeasonEpBody)", RegexOption.IGNORE_CASE)

        val unitSuffixExclusion = """(?!\s*-?\s*(?:bit|бит|fps|к/с|hz|гц|ch|кан|p|i|k|mb|gb)\b)"""
        val specialsEpTagPrefix =
            """(?<![\p{L}\p{N}])(?:ova|oad|ona|specials?|спецвыпуск[а-я]*|спешл[а-я]*|спэшл[а-я]*)[._\s-]*#?"""

        val anyKeywordEpisodeTagPart =
            """(?<![\p{L}\p{N}])(?:(?:episode|ep|серия|эпизод|выпуск)[._\s-]*|e[._-]?)0*\d{1,3}(?!\d)|(?<!\d)0*\d{1,3}(?:-?я)?[._\s-]*(?:серия|эпизод|выпуск)(?![\p{L}\p{N}])"""
        val anySpecialsEpTagPart = """${specialsEpTagPrefix}0*\d{1,3}(?![\p{L}\p{N}])$unitSuffixExclusion"""

        val anyExplicitEpisodeTagRegex = Regex(
            buildList {
                add(strictSeasonEpBody)
                add(anyKeywordEpisodeTagPart)
                add(anySpecialsEpTagPart)
            }.joinToString("|", prefix = "(?:", postfix = ")"),
            RegexOption.IGNORE_CASE
        )

        val episodeKeywordPatterns = buildList {
            add(Regex("""(?<![\p{L}\p{N}])(?:(?:episode|ep|серия|эпизод|выпуск)[._\s-]*|e[._-]?)0*${targetEpisode}(?!\d)""", RegexOption.IGNORE_CASE))
            add(Regex("""(?<!\d)0*${targetEpisode}(?:-?я)?[._\s-]*(?:серия|эпизод|выпуск)(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE))
            if (hasSpecialsCandidates) {
                add(Regex("""${specialsEpTagPrefix}0*${targetEpisode}(?![\p{L}\p{N}])$unitSuffixExclusion""", RegexOption.IGNORE_CASE))
            }
        }

        if (candidates.size == 1) {
            val onlyPath = candidates.first().second
            val onlyBase = onlyPath.substringAfterLast('/')
            val allowSeason0WithSeasonLabel = hasSpecialsCandidates && isSeasonZeroCandidatePath(onlyPath)
            if (targetSeason > 0 && unambiguousBonusSpecialRegex.containsMatchIn(onlyPath)) return -2
            if (!allowSeason0WithSeasonLabel && otherSeasonRegex != null && otherSeasonRegex.containsMatchIn(onlyPath)) return -2
            // Single-file torrent (including Season 0 Specials): enforce strict SxxExx when present; avoid title-word false positives!
            val epSeasonToken = if (isExplicitSeasonOrSpecials) seasonToken else """0*\d+"""
            val epStrictOnly = Regex(
                """(?:(?<![\p{L}\p{N}])s${epSeasonToken}[._\s-]*e0*${targetEpisode}(?!\d)|(?<![\p{L}\p{N}])(?!4x3(?![\p{L}\p{N}])|16x9(?![\p{L}\p{N}])|16x10(?![\p{L}\p{N}])|21x9(?![\p{L}\p{N}]))${epSeasonToken}x0*${targetEpisode}(?!\d))""",
                RegexOption.IGNORE_CASE
            )
            return when {
                epStrictOnly.containsMatchIn(onlyPath) -> candidates.first().first
                strictAnySeasonEpTagRegex.containsMatchIn(onlyPath) -> -2
                episodeKeywordPatterns.any { it.containsMatchIn(onlyPath) } -> candidates.first().first
                targetEpisode == 1 &&
                    !anyExplicitEpisodeTagRegex.containsMatchIn(onlyBase) &&
                    !anyExplicitEpisodeTagRegex.containsMatchIn(onlyPath) -> candidates.first().first
                else -> -2
            }
        }

        val ePad = String.format(Locale.US, "%02d", targetEpisode)

        // Match Season N / Season 0 Specials folders cleanly across space, dot, dash, slash, and underscore delimiters!
        val seasonFolderRegex = Regex(
            """(?:(?<![\p{L}\p{N}])s${seasonToken}(?:[._\s/\-\]]|e\d)|\[s${seasonToken}\]|(?<![\p{L}\p{N}])${seasonToken}x\d|(?<![\p{L}\p{N}])season[._\s-]*${seasonToken}(?!\d)|(?<![\p{L}\p{N}])сезон[._\s-]*${seasonToken}(?!\d)|(?<![\p{L}\p{N}])${seasonToken}(?:-?й)?[._\s-]*сезон(?![\p{L}\p{N}]))""",
            RegexOption.IGNORE_CASE
        )
        val matchedSeasonPool = when {
            hasSpecialsCandidates -> candidates.filter { (_, path, _) -> isSeasonZeroCandidatePath(path) }
            targetSeason > 0 -> candidates
                .filter { (_, path, _) -> seasonFolderRegex.containsMatchIn(path) && !unambiguousBonusSpecialRegex.containsMatchIn(path) }
                .let { pool -> pool.filterNot { isSeasonZeroCandidatePath(it.second) }.ifEmpty { pool } }
            else -> emptyList()
        }

        val seasonFiltered = matchedSeasonPool.ifEmpty { candidates }

        // 1. High-confidence season+episode patterns first (e.g. S02E09, S01E02_1080p, Series_01x02_RUS, S00E02, S01E009)
        val strictSeasonEpPatterns = listOf(
            Regex("""(?<![\p{L}\p{N}])s${seasonToken}[._\s-]*e0*${targetEpisode}(?!\d)""", RegexOption.IGNORE_CASE),
            Regex("""(?<![\p{L}\p{N}])${seasonToken}x0*${targetEpisode}(?!\d)""", RegexOption.IGNORE_CASE)
        )
        for (pat in strictSeasonEpPatterns) {
            val hit = seasonFiltered.firstOrNull { pat.containsMatchIn(it.second) }
            if (hit != null) return hit.first
        }

        // 2. Episode-number patterns inside the isolated season folder (avoiding false matches against S01 when S02 wasn't isolated!)
        val baseSafePool = if (otherSeasonRegex != null && matchedSeasonPool.isEmpty()) {
            seasonFiltered.filterNot { otherSeasonRegex.containsMatchIn(it.second) }
        } else {
            seasonFiltered
        }
        val safeEpisodePool = if (targetSeason > 0) {
            baseSafePool
                .filterNot { unambiguousBonusSpecialRegex.containsMatchIn(it.second) }
                .let { pool -> pool.filterNot { isSeasonZeroCandidatePath(it.second) }.ifEmpty { pool } }
        } else {
            baseSafePool
        }
        if (safeEpisodePool.isEmpty()) return -2

        val prefixOnlyPattern = Regex("""^0*${targetEpisode}\.[a-z0-9]{2,4}$""", RegexOption.IGNORE_CASE)

        // 2a. Explicit episode-keyword match ONLY on files without a conflicting SxxExx / NNxNN tag
        val nonConflictingSeasonEpPool = safeEpisodePool.filterNot {
            strictAnySeasonEpTagRegex.containsMatchIn(it.second)
        }
        for (pat in episodeKeywordPatterns) {
            val hit = nonConflictingSeasonEpPool.firstOrNull { pat.containsMatchIn(it.second.substringAfterLast('/')) }
                ?: nonConflictingSeasonEpPool.firstOrNull { pat.containsMatchIn(it.second) }
            if (hit != null) return hit.first
        }

        // 2b. Bare numeric filename stem match — ONLY when ALL pool files are untagged
        val untaggedEpisodePool = safeEpisodePool.filterNot {
            anyExplicitEpisodeTagRegex.containsMatchIn(it.second.substringAfterLast('/')) ||
                anyExplicitEpisodeTagRegex.containsMatchIn(it.second)
        }
        // If ANY files carry explicit episode tags (e.g. partial S01E01..S01E08 + Extras/Bonus 10.mkv),
        // NEVER fall through to untagged stem matching or positional fallback!
        if (untaggedEpisodePool.size != safeEpisodePool.size) {
            return -2
        }

        val stemNoiseRegex = Regex(
            """[\[\(]\s*0*\d{1,3}\s*(?:[-–—~]|\.\.)\s*0*\d{1,3}(?:\s*(?:of|из|/)\s*0*\d{1,3})?\s*[\]\)]|\b(?:of|из)\s+0*\d{1,3}\b|[\[\(]\s*0*\d{1,3}\s*(?:ep|eps|episodes?|сер(?:ий|ии|\.)?|выпуск(?:ов)?)\s*[\]\)]|\b(?:19|20)\d{2}[._-]\d{2}[._-]\d{2}\b|\b\d{2}[._-]\d{2}[._-](?:19|20)\d{2}\b""",
            RegexOption.IGNORE_CASE
        )
        val bareNumericStemPattern = Regex(
            """(?<!\b(?:x|h)\.?)(?:^|[._\s\-\[\(])0*${ePad}(?!\s*-?\s*(?:bit|бит|fps|к/с|hz|гц|ch|кан|p|i|k|mb|gb)\b)(?:[._\s\-\]\)]|$)""",
            RegexOption.IGNORE_CASE
        )
        val bareHit = untaggedEpisodePool.firstOrNull {
            val baseName = it.second.substringAfterLast('/')
            val stem = baseName.substringBeforeLast('.', baseName)
            val cleanStem = stemNoiseRegex.replace(stem, " ")
            bareNumericStemPattern.containsMatchIn(cleanStem)
        }
        if (bareHit != null) return bareHit.first

        val pureNumericHit = untaggedEpisodePool.firstOrNull {
            prefixOnlyPattern.containsMatchIn(it.second.substringAfterLast('/'))
        }
        if (pureNumericHit != null) return pureNumericHit.first

        val unpaddedSlotPattern = Regex(
            """(?:^0*${targetEpisode}(?=\s*[-._\)\]]\s+|\s*[-._]\s*(?!\d))|[-–—]\s*0*${targetEpisode}(?!\s*-?\s*(?:bit|бит|fps|к/с|hz|гц|ch|кан|p|i|k|mb|gb)\b)\s*(?:(?:[\[\(][^\]\)]*[\]\)]\s*)*)$)""",
            RegexOption.IGNORE_CASE
        )
        val unpaddedSlotHit = untaggedEpisodePool.firstOrNull {
            val baseName = it.second.substringAfterLast('/')
            val rawStem = baseName.substringBeforeLast('.', baseName)
            val cleanedStem = stemNoiseRegex.replace(rawStem, " ")
            unpaddedSlotPattern.containsMatchIn(cleanedStem)
        }
        if (unpaddedSlotHit != null) return unpaddedSlotHit.first

        // 3. Ordered positional match within untagged season pool (handles TNT through-numbered files 21..36 inside Season 2!)
        val sorted = untaggedEpisodePool.sortedWith { x, y -> comparePathsNaturally(x.second, y.second) }
        val slotExtractor = Regex(
            """(?:^\s*0*(\d{1,3})(?=\s*[-._\)\]]\s+|\s*[-._]\s*(?!\d)|\s*\.[a-z0-9]{2,4}$)|[-–—]\s*0*(\d{1,3})(?!\s*-?\s*(?:bit|бит|fps|к/с|hz|гц|ch|кан|p|i|k|mb|gb)\b)\s*(?:(?:[\[\(][^\]\)]*[\]\)]\s*)*)$)""",
            RegexOption.IGNORE_CASE
        )
        val pureStemRegex = Regex("""^0*(\d{1,3})\.[a-z0-9]{2,4}$""", RegexOption.IGNORE_CASE)
        val extractedNums = sorted.mapNotNull { (_, path, _) ->
            val baseName = path.substringAfterLast('/')
            val pure = pureStemRegex.find(baseName)?.groupValues?.get(1)?.toIntOrNull()
            if (pure != null) return@mapNotNull pure
            val rawStem = baseName.substringBeforeLast('.', baseName)
            val cleanedStem = stemNoiseRegex.replace(rawStem, " ")
            slotExtractor.find(cleanedStem)?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }?.toIntOrNull()
        }
        if (extractedNums.size == sorted.size && extractedNums.isNotEmpty()) {
            val minEp = extractedNums.min()
            val maxEp = extractedNums.max()
            val isContiguousSeason2Plus = targetSeason > 1 &&
                minEp > 1 &&
                (maxEp - minEp + 1 == sorted.size) &&
                extractedNums.distinct().size == sorted.size
            if (!isContiguousSeason2Plus) return -2
        }
        return if (targetEpisode - 1 in sorted.indices) {
            sorted[targetEpisode - 1].first
        } else {
            // Requested episode exceeds the files present in this torrent pack — NEVER replay an old episode!
            -2
        }
    }

    private fun buildCleanVideoFileList(
        candidates: List<Triple<Int, String, Long>>,
        urlBuilder: (Int, String) -> String
    ): List<TorrentVideoFile> {
        val sorted = candidates.sortedWith { x, y -> comparePathsNaturally(x.second, y.second) }
        return sorted.mapIndexed { orderIdx, (id, path, bytes) ->
            val rawBase = path.substringAfterLast('/')
            val epMatch = Regex(
                """(?:(?<![\p{L}\p{N}])s(\d+)[._\s-]*e0*(\d+)(?!\d)|(?<![\p{L}\p{N}])(?!4x3(?![\p{L}\p{N}])|16x9(?![\p{L}\p{N}])|16x10(?![\p{L}\p{N}])|21x9(?![\p{L}\p{N}]))0*(\d{1,2})x0*(\d{1,3})(?!\d)|(?<![\p{L}\p{N}])(?:episode|ep?|серия)[._\s-]*0*(\d+)(?!\d)|(?<!\d)0*(\d+)(?:-?я)?[._\s-]*(?:серия|эпизод)(?![\p{L}\p{N}]))""",
                RegexOption.IGNORE_CASE
            ).find(rawBase)
            val cleanTitle = when {
                sorted.size == 1 -> "Основной фильм"
                epMatch != null -> {
                    val sNum = epMatch.groupValues[1].toIntOrNull() ?: epMatch.groupValues[3].toIntOrNull()
                    val eNum = epMatch.groupValues[2].toIntOrNull()
                        ?: epMatch.groupValues[4].toIntOrNull()
                        ?: epMatch.groupValues[5].toIntOrNull()
                        ?: epMatch.groupValues[6].toIntOrNull()
                        ?: (orderIdx + 1)
                    if (sNum != null && sNum > 0) "Сезон $sNum · $eNum серия" else "$eNum серия"
                }
                else -> "${orderIdx + 1} файл · ${rawBase.substringBeforeLast('.')}"
            }
            val gb = bytes / (1024.0 * 1024.0 * 1024.0)
            val sizeLabel = if (gb >= 1.0) String.format(Locale.US, "%.2f ГБ", gb)
            else String.format(Locale.US, "%.0f МБ", bytes / (1024.0 * 1024.0))

            TorrentVideoFile(
                fileIndex = id,
                displayTitle = cleanTitle,
                fileName = rawBase,
                sizeLabel = sizeLabel,
                streamUrl = urlBuilder(id, path)
            )
        }
    }

    private fun extractInfoHash(magnet: String): String {
        return Regex("btih:([a-zA-Z0-9]{32,40})", RegexOption.IGNORE_CASE)
            .find(magnet)?.groupValues?.get(1)?.lowercase(Locale.ROOT).orEmpty()
    }

    internal fun enrichMagnetWithTrackers(magnet: String): String {
        val sb = StringBuilder(magnet.trim())
        for (tr in EXTRA_TRACKERS) {
            val enc = URLEncoder.encode(tr, "UTF-8")
            if (!magnet.contains(enc, ignoreCase = true) && !magnet.contains(tr, ignoreCase = true)) {
                sb.append("&tr=").append(enc)
            }
        }
        return sb.toString()
    }

    private fun guessMime(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"
            "ts", "m2ts" -> "video/mp2t"
            else -> "video/x-matroska"
        }
    }
}
