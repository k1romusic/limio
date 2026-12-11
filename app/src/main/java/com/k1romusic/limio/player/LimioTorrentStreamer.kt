package com.k1romusic.limio.player

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.k1romusic.limio.BuildConfig
import com.k1romusic.limio.model.TorrentVideoFile
import com.k1romusic.limio.util.LimioLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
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

    @Volatile
    private var dhtStateFileRef: File? = null

    private val activeMainReaderGen = AtomicLong(0L)

    @Volatile
    private var lastMainPieceIndex: Int = -1

    private var serverScope: CoroutineScope? = null
    private var monitorJob: Job? = null
    private var bufferDir: File? = null

    suspend fun startStream(
        context: Context,
        magnetUri: String,
        title: String = "",
        targetSeason: Int,
        targetEpisode: Int,
        preferEmbedded: Boolean = false,
        onStatus: (TorrentStreamStatus) -> Unit
    ): String? = withContext(Dispatchers.IO) {
        stopStream()
        val mainHandler = Handler(Looper.getMainLooper())
        val uiStatus: (TorrentStreamStatus) -> Unit = { st ->
            if (Looper.myLooper() == Looper.getMainLooper()) {
                onStatus(st)
            } else {
                mainHandler.post { onStatus(st) }
            }
        }
        val enrichedMagnet = enrichMagnetWithTrackers(magnetUri)

        // Contour 1: Check local TorrServe MatriX on 127.0.0.1:8090 unless caller explicitly bypassed it after a stall
        if (!preferEmbedded && isLocalTorrServeAlive()) {
            LimioLogger.info("STREAMER", "Detected local TorrServe on 127.0.0.1:8090 — using zero-RAM fast path")
            val tsUrl = startViaLocalTorrServe(enrichedMagnet, title, targetSeason, targetEpisode, uiStatus)
            if (!tsUrl.isNullOrBlank()) {
                return@withContext tsUrl
            }
            LimioLogger.warn("STREAMER", "Local TorrServe fallback triggered -> switching to embedded engine")
        }

        // Contour 2: Embedded on-demand libtorrent4j engine
        startViaEmbeddedEngine(context, enrichedMagnet, targetSeason, targetEpisode, uiStatus)
    }

    fun switchEmbeddedFilePriority(fileIdx: Int) {
        val ti = activeInfo ?: return
        val h = activeHandle ?: return
        if (fileIdx !in 0 until ti.numFiles()) return
        selectedFileIndex = fileIdx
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

    private suspend fun startViaLocalTorrServe(
        enrichedMagnet: String,
        title: String,
        targetSeason: Int,
        targetEpisode: Int,
        onStatus: (TorrentStreamStatus) -> Unit
    ): String? {
        return try {
            onStatus(TorrentStreamStatus(stageText = "Подключение к раздаче..."))
            val addPayload = JSONObject().apply {
                put("action", "add")
                put("link", enrichedMagnet)
                put("title", title.ifBlank { "LIMIO Stream" })
                put("save_to_db", false)
            }
            val addResp = postTorrServeJson(addPayload, timeoutMs = 15_000) ?: return null
            val hash = addResp.optString("hash").ifBlank { extractInfoHash(enrichedMagnet) }
            if (hash.isBlank()) return null
            activeTorrServeHash = hash

            var statsObj = addResp
            var attempts = 0
            while (statsObj.optJSONArray("file_stats") == null && attempts < 36) {
                delay(450)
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

            val fileStats = statsObj.optJSONArray("file_stats") ?: return null
            val rawCandidates = mutableListOf<Triple<Int, String, Long>>()
            for (i in 0 until fileStats.length()) {
                val f = fileStats.optJSONObject(i) ?: continue
                val id = f.optInt("id", i + 1)
                val path = f.optString("path")
                val length = f.optLong("length", 0L)
                val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
                val low = path.lowercase(Locale.ROOT)
                if (ext in VIDEO_EXTENSIONS && length > 15L * 1024 * 1024 && !low.contains("sample") && !low.contains("trailer")) {
                    rawCandidates.add(Triple(id, path, length))
                }
            }
            if (rawCandidates.isEmpty()) return null

            val chosenId = selectBestCandidateId(rawCandidates, targetSeason, targetEpisode)
            val allVideoFiles = buildCleanVideoFileList(rawCandidates) { id, path ->
                val fName = URLEncoder.encode(path.substringAfterLast('/').ifBlank { "video.mkv" }, "UTF-8")
                "$LOCAL_TORRSERVE_BASE/stream/$fName?link=$hash&index=$id&play"
            }
            if (chosenId == -2) {
                onStatus(
                    TorrentStreamStatus(
                        stageText = "",
                        files = allVideoFiles,
                        error = "В выбранной раздаче только ${rawCandidates.size} сер. — серии $targetEpisode в ней нет. Выберите полную раздачу во вкладке «Торренты» или файл в «Меню → Список файлов»."
                    )
                )
                return null
            }
            val chosenEntry = allVideoFiles.firstOrNull { it.fileIndex == chosenId } ?: allVideoFiles.first()

            // Trigger TorrServe preload buffer & verify actual swarm activity before handing URL to ExoPlayer
            val preloadUrl = chosenEntry.streamUrl.replace("&play", "&preload")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            serverScope = scope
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
            while (preloadPolls < 22) {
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
            if (!tsReady) {
                LimioLogger.warn("STREAMER", "TorrServe stalled with 0 preload after 10s (hash=${hash.take(10)}) -> dropping to embedded engine")
                runCatching { postTorrServeJson(JSONObject().put("action", "drop").put("hash", hash), timeoutMs = 1_200) }
                activeTorrServeHash = ""
                runCatching { scope.coroutineContext[Job]?.cancel() }
                serverScope = null
                return null
            }

            monitorJob = scope.launch {
                while (isActive && activeTorrServeHash == hash) {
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
            chosenEntry.streamUrl
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            LimioLogger.warn("STREAMER", "TorrServe start error: ${t.message}")
            null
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

    private suspend fun startViaEmbeddedEngine(
        context: Context,
        enrichedMagnet: String,
        targetSeason: Int,
        targetEpisode: Int,
        onStatus: (TorrentStreamStatus) -> Unit
    ): String? {
        // Unique per-session workDir prevents async stopStream() cleanup of a previous torrent
        // from ever deleting an active new torrent session's downloaded pieces!
        val rootBufDir = File(context.cacheDir, "limio_torrent_buf").apply { mkdirs() }
        val workDir = File(rootBufDir, "s_${System.nanoTime()}").apply { mkdirs() }
        bufferDir = workDir
        val dhtFile = File(context.cacheDir, DHT_STATE_FILE_NAME)
        dhtStateFileRef = dhtFile
        lastMainPieceIndex = -1
        activeMainReaderGen.incrementAndGet()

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

            val sm = SessionManager(false)
            sm.start(sessionParams)
            sessionManager = sm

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
                stopStream()
                return null
            }

            val addFlags = TorrentFlags.DEFAULT_DONT_DOWNLOAD.or_(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            sm.download(enrichedMagnet, workDir, addFlags)

            var handle: TorrentHandle? = null
            var findLoops = 0
            while (handle == null && findLoops < 45) {
                val found = runCatching { sm.find(targetSha1) }.getOrNull()
                if (found != null && found.isValid) {
                    handle = found
                    break
                }
                delay(100)
                findLoops++
            }
            if (handle == null) {
                onStatus(TorrentStreamStatus(stageText = "", error = "Не удалось добавить раздачу. Пробуем соседний вариант."))
                stopStream()
                return null
            }
            activeHandle = handle
            runCatching { handle.resume() }

            var metaLoops = 0
            while (!handle.status().hasMetadata() && metaLoops < 68) {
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

            val ti = if (handle.status().hasMetadata()) runCatching { handle.torrentFile() }.getOrNull() else null
            if (ti == null) {
                val st = runCatching { handle.status() }.getOrNull()
                LimioLogger.warn(
                    "STREAMER",
                    "Magnet metadata timeout (24s) peers=${st?.numPeers() ?: 0} dht=${runCatching { sm.dhtNodes() }.getOrDefault(0)} for ${enrichedMagnet.take(80)}"
                )
                onStatus(TorrentStreamStatus(stageText = "", error = "Раздача долго не отвечает (0 метаданных). Переключаемся или выберите соседнюю раздачу."))
                stopStream()
                return null
            }
            activeInfo = ti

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
                onStatus(
                    TorrentStreamStatus(
                        stageText = "",
                        error = "В выбранной раздаче только ${rawCandidates.size} сер. — серии $targetEpisode в ней нет. Откройте полную раздачу во вкладке «Торренты»."
                    )
                )
                stopStream()
                return null
            }
            if (chosenIdx < 0) {
                onStatus(TorrentStreamStatus(stageText = "", error = "В этой раздаче не найден видеофайл нужной серии."))
                stopStream()
                return null
            }
            selectedFileIndex = chosenIdx

            val filePriorities = Priority.array(Priority.IGNORE, ti.numFiles())
            filePriorities[chosenIdx] = Priority.TOP_PRIORITY
            handle.prioritizeFiles(filePriorities)

            val fileName = fs.fileName(chosenIdx)
            val fileSize = fs.fileSize(chosenIdx)

            prioritizeHeaderAndTail(ti, handle, chosenIdx, fileSize)

            val srv = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
            serverSocket = srv
            val localPort = srv.localPort

            val allVideoFiles = buildCleanVideoFileList(rawCandidates) { idx, p ->
                val ext = p.substringAfterLast('.', "mkv").lowercase(Locale.ROOT)
                "http://127.0.0.1:$localPort/file/$idx/stream.$ext"
            }

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            serverScope = scope
            scope.launch {
                while (isActive && !srv.isClosed) {
                    val client = runCatching { srv.accept() }.getOrNull() ?: break
                    launch { handleHttpClient(client, workDir, ti, handle) }
                }
            }

            val firstReq = ti.mapFile(chosenIdx, 0L, 64 * 1024)
            val firstPiece = firstReq.piece()
            val tailLastPiece = if (fileSize > 4L * 1024 * 1024) {
                ti.mapFile(chosenIdx, fileSize - 1, 1).piece()
            } else -1

            var waitedLoops = 0
            while (!handle.havePiece(firstPiece) && waitedLoops < 62) {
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
                stopStream()
                return null
            }

            // Give MKV Cues / MP4 moov tail piece up to 2.4s bonus when header loaded quickly so ExoPlayer opens instantaneously
            if (tailLastPiece >= 0 && !handle.havePiece(tailLastPiece) && waitedLoops < 20) {
                var tailLoops = 0
                while (!handle.havePiece(tailLastPiece) && tailLoops < 8) {
                    delay(300)
                    tailLoops++
                }
            }
            runCatching { handle.flushCache() }

            val ext = fileName.substringAfterLast('.', "mkv").lowercase(Locale.ROOT)
            val streamUrl = "http://127.0.0.1:$localPort/file/$chosenIdx/stream.$ext"

            monitorJob = scope.launch {
                while (isActive) {
                    val h = activeHandle ?: break
                    val st = h.status()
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
            stopStream()
            throw ce
        } catch (t: Throwable) {
            LimioLogger.error("STREAMER", "Streamer failure", t)
            onStatus(TorrentStreamStatus(stageText = "", error = "Не удалось запустить выбранную раздачу. Попробуйте соседний вариант."))
            stopStream()
            null
        }
    }

    fun stopStream() {
        runCatching { monitorJob?.cancel() }
        monitorJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { serverScope?.coroutineContext?.get(Job)?.cancel() }
        serverScope = null
        activeHandle = null
        activeInfo = null
        selectedFileIndex = -1

        val tsHash = activeTorrServeHash
        activeTorrServeHash = ""
        if (tsHash.isNotBlank()) {
            Thread {
                runCatching {
                    postTorrServeJson(JSONObject().put("action", "drop").put("hash", tsHash), timeoutMs = 1_500)
                }
            }.start()
        }

        val sm = sessionManager
        sessionManager = null
        val dirToClean = bufferDir
        bufferDir = null
        val dhtFile = dhtStateFileRef
        activeMainReaderGen.incrementAndGet()
        lastMainPieceIndex = -1
        if (sm != null) {
            Thread {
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
            }.start()
        } else {
            runCatching { dirToClean?.deleteRecursively() }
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

    private suspend fun handleHttpClient(
        socket: Socket,
        saveRoot: File,
        ti: TorrentInfo,
        handle: TorrentHandle
    ) {
        socket.use { sock ->
            sock.soTimeout = 35_000
            runCatching { sock.tcpNoDelay = true }
            val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
            val reqLine = reader.readLine() ?: return
            val isHead = reqLine.startsWith("HEAD", ignoreCase = true)
            val reqPath = reqLine.substringAfter(' ').substringBefore(' ')
            val pathFileIdx = Regex("""/file/(\d+)/""").find(reqPath)?.groupValues?.get(1)?.toIntOrNull()
            val fileIndex = if (pathFileIdx != null && pathFileIdx in 0 until ti.numFiles()) {
                if (pathFileIdx != selectedFileIndex) switchEmbeddedFilePriority(pathFileIdx)
                pathFileIdx
            } else {
                selectedFileIndex.coerceAtLeast(0)
            }

            var rangeHeader = ""
            while (true) {
                val h = reader.readLine() ?: break
                if (h.isEmpty()) break
                if (h.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = h.substringAfter(':').trim()
                }
            }

            val fs = ti.files()
            val totalSize = fs.fileSize(fileIndex)
            val relPath = fs.filePath(fileIndex)
            val targetFile = File(saveRoot, relPath)
            val mime = guessMime(fs.fileName(fileIndex))

            var startByte = 0L
            var endByte = totalSize - 1L
            val isPartial = rangeHeader.startsWith("bytes=", ignoreCase = true)
            if (isPartial) {
                val spec = rangeHeader.substringAfter("bytes=").substringBefore(',')
                val sPart = spec.substringBefore('-').trim()
                val ePart = spec.substringAfter('-', "").trim()
                startByte = sPart.toLongOrNull()?.coerceIn(0L, totalSize - 1L) ?: 0L
                if (ePart.isNotEmpty()) {
                    endByte = ePart.toLongOrNull()?.coerceIn(startByte, totalSize - 1L) ?: (totalSize - 1L)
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
            if (isHead) return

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

            try {
                while (pos <= endByte && activeHandle != null) {
                    if (myMainGen > 0L && activeMainReaderGen.get() != myMainGen) {
                        return
                    }
                    val toRead = min(buf.size.toLong(), (endByte - pos) + 1L).toInt()
                    val firstPiece = ti.mapFile(fileIndex, pos, 1).piece()
                    val secondPiece = ti.mapFile(fileIndex, pos + toRead - 1, 1).piece()

                    if (firstPiece != lastScheduledWindowPiece) {
                        lastScheduledWindowPiece = firstPiece
                        if (myMainGen > 0L) lastMainPieceIndex = firstPiece
                        val windowBytes = if (isSmallTailOrHeaderProbe) 4L * 1024 * 1024 else 20L * 1024 * 1024
                        val windowCount = (windowBytes / pieceLen).toInt().coerceIn(3, 36)
                        for (w in 0 until windowCount) {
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
                    while ((!handle.havePiece(firstPiece) || !handle.havePiece(secondPiece)) && activeHandle != null) {
                        if (myMainGen > 0L && activeMainReaderGen.get() != myMainGen) {
                            return
                        }
                        if (shouldRefreshStalledDeadline(waitCycles)) {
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

                    if (!targetFile.exists()) {
                        runCatching { handle.flushCache() }
                        delay(50)
                        continue
                    }

                    val raf = openRaf ?: runCatching { RandomAccessFile(targetFile, "r") }.getOrNull()?.also {
                        openRaf = it
                    }
                    if (raf == null) {
                        delay(50)
                        continue
                    }

                    val readBytes = runCatching {
                        raf.seek(pos)
                        raf.read(buf, 0, toRead)
                    }.getOrElse {
                        runCatching { openRaf?.close() }
                        openRaf = null
                        -1
                    }
                    if (readBytes <= 0) {
                        runCatching { handle.flushCache() }
                        delay(45)
                        continue
                    }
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
        if (candidates.size == 1) {
            return if (targetEpisode == 1) candidates.first().first else {
                // Single-file torrent: allow if filename explicitly matches targetEpisode, else reject if episode > 1 on series
                val onlyPath = candidates.first().second
                val epExplicit = Regex("""(?:s0?\d+[._\s-]*e0?${targetEpisode}\b|\b0?\d+x0?${targetEpisode}\b|(?:ep?|серия|выпуск)[._\s-]*0?${targetEpisode}\b)""", RegexOption.IGNORE_CASE)
                if (targetSeason <= 0 || epExplicit.containsMatchIn(onlyPath)) candidates.first().first else -2
            }
        }

        val sNum = targetSeason.coerceAtLeast(1)
        val ePad = String.format(Locale.US, "%02d", targetEpisode)

        // Match both Western ("Season 2", "S02", "02x") and Russian ("2 сезон", "02 сезон", "2-й сезон", "Сезон 2") folders/names!
        val seasonFolderRegex = Regex(
            """(?:\bs0?${sNum}(?:[._\s/\-\]]|e\d)|\[s0?${sNum}\]|\b0?${sNum}x\d|\bseason[._\s-]*0?${sNum}\b|\bсезон[._\s-]*0?${sNum}\b|\b0?${sNum}(?:-?й)?[._\s-]*сезон\b)""",
            RegexOption.IGNORE_CASE
        )
        val matchedSeasonPool = if (targetSeason > 0) {
            candidates.filter { (_, path, _) -> seasonFolderRegex.containsMatchIn(path) }
        } else emptyList()

        val seasonFiltered = matchedSeasonPool.ifEmpty { candidates }

        // 1. High-confidence season+episode patterns first (e.g. S02E09, s02.E09, 02x09)
        val strictSeasonEpPatterns = listOf(
            Regex("""s0?${sNum}[._\s-]*e0?${targetEpisode}\b""", RegexOption.IGNORE_CASE),
            Regex("""\b0?${sNum}x0?${targetEpisode}\b""", RegexOption.IGNORE_CASE)
        )
        for (pat in strictSeasonEpPatterns) {
            val hit = seasonFiltered.firstOrNull { pat.containsMatchIn(it.second) }
            if (hit != null) return hit.first
        }

        // 2. Episode-number patterns inside the isolated season folder (avoiding false matches against S01 when S02 wasn't isolated!)
        val otherSeasonRegex = if (targetSeason > 0) {
            Regex("""(?:\bs0?(?!${sNum}\b)\d+(?:[._\s/\-\]]|e\d)|\b0?(?!${sNum}\b)\d+x\d|\bсезон[._\s-]*0?(?!${sNum}\b)\d+\b|\b0?(?!${sNum}\b)\d+(?:-?й)?[._\s-]*сезон\b)""", RegexOption.IGNORE_CASE)
        } else null

        val safeEpisodePool = if (otherSeasonRegex != null && matchedSeasonPool.isEmpty()) {
            seasonFiltered.filterNot { otherSeasonRegex.containsMatchIn(it.second) }
        } else {
            seasonFiltered
        }

        val episodeOnlyPatterns = listOf(
            Regex("""(?:ep?|серия|эпизод|выпуск)[._\s-]*0?${targetEpisode}\b""", RegexOption.IGNORE_CASE),
            Regex("""(?:^|[/\\._\s\-\[])${ePad}(?:[._\s\-\]]|$)""")
        )
        for (pat in episodeOnlyPatterns) {
            val hit = safeEpisodePool.firstOrNull { pat.containsMatchIn(it.second.substringAfterLast('/')) }
                ?: safeEpisodePool.firstOrNull { pat.containsMatchIn(it.second) }
            if (hit != null) return hit.first
        }

        // 3. Ordered positional match within isolated season folder (handles TNT through-numbered files like 21..36 inside Season 2!)
        val sorted = safeEpisodePool.sortedBy { it.second.lowercase(Locale.ROOT) }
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
        val sorted = candidates.sortedBy { it.second.lowercase(Locale.ROOT) }
        return sorted.mapIndexed { orderIdx, (id, path, bytes) ->
            val rawBase = path.substringAfterLast('/')
            val epMatch = Regex("""(?:s(\d+)[._\s-]*e(\d+)|(?:ep?|серия)\s*0?(\d+))""", RegexOption.IGNORE_CASE).find(rawBase)
            val cleanTitle = when {
                sorted.size == 1 -> "Основной фильм"
                epMatch != null -> {
                    val sNum = epMatch.groupValues[1].toIntOrNull()
                    val eNum = epMatch.groupValues[2].toIntOrNull() ?: epMatch.groupValues[3].toIntOrNull() ?: (orderIdx + 1)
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
