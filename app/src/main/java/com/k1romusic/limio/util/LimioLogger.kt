package com.k1romusic.limio.util

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.k1romusic.limio.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.RandomAccessFile
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Non-blocking, size-capped diagnostic file logger + Crash Breadcrumb & ANR Freeze Watchdog for LIMIO.
 * - Normal info/warn/error calls enqueue formatted entries lock-free and flush on a single background
 *   daemon thread so the Main UI Thread NEVER blocks on eMMC flash writes or contended file locks.
 * - Atomically records uncaught exceptions synchronously into last_crash.log with hardware/RAM context before exit,
 *   and recovers/logs them on next startup (zero Google Play Services / Crashlytics dependency!).
 * - Monitors main UI Looper for >= 4.5s freezes on slow TV boxes and records exact UI stack traces.
 */
object LimioLogger {

    private const val TAG = "LIMIO"
    private const val MAX_LOG_BYTES = 1_500_000L // 1.5 MB cap with automatic rotation
    private const val ANR_THRESHOLD_MS = 4_500L

    @Volatile
    private var logFile: File? = null

    @Volatile
    private var lastCrashFile: File? = null

    @Volatile
    private var appInForeground = true

    @Volatile
    private var activeScreenBreadcrumb = "Boot"

    private val fileWriteLock = Any()
    private val pendingLines = ConcurrentLinkedQueue<String>()
    private val drainScheduled = AtomicBoolean(false)
    private val watchdogStarted = AtomicBoolean(false)

    private val writerExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "limio-log-writer").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    fun init(context: Context) {
        val appCtx = context.applicationContext ?: context
        var recoveredCrashSummary = ""
        synchronized(fileWriteLock) {
            val appFilesDir = appCtx.filesDir
            if (logFile == null || logFile?.parentFile?.parentFile != appFilesDir) {
                val dir = File(appFilesDir, "logs").apply { mkdirs() }
                logFile = File(dir, "limio.log")
                val crashFile = File(dir, "last_crash.log")
                lastCrashFile = crashFile
                if (crashFile.exists() && crashFile.length() > 0L) {
                    recoveredCrashSummary = runCatching { crashFile.readText().take(800) }.getOrDefault("")
                }
            }
        }
        runCatching {
            writerExecutor.execute {
                runCatching { appCtx.getExternalFilesDir(null)?.let { ext -> File(ext, "logs").deleteRecursively() } }
            }
        }

        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        if (previousHandler?.javaClass?.name?.contains("LimioLogger") != true) {
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                val memInfo = runCatching {
                    val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                    val mi = ActivityManager.MemoryInfo()
                    am?.getMemoryInfo(mi)
                    "availRam=${mi.availMem / (1024 * 1024)}MB lowMem=${mi.lowMemory}"
                }.getOrDefault("mem=unknown")
                val header = "Uncaught exception on thread=${thread.name} | screen=$activeScreenBreadcrumb | $memInfo"
                writeLastCrashBreadcrumb(header, throwable)
                appendLine("ERROR", "CRASH", header, throwable, forceSync = true)
                previousHandler?.uncaughtException(thread, throwable)
            }
        }

        info(
            "BOOT",
            "LIMIO started | device=${Build.MANUFACTURER} ${Build.MODEL} | sdk=${Build.VERSION.SDK_INT} | abis=${Build.SUPPORTED_ABIS.joinToString()}"
        )
        if (recoveredCrashSummary.isNotBlank()) {
            warn("RECOVERY", "Previous session ended with a recorded crash breadcrumb (${recoveredCrashSummary.lineSequence().firstOrNull().orEmpty()})")
        }
        startAnrWatchdogIfNeeded()
    }

    fun setScreenBreadcrumb(screenName: String) {
        activeScreenBreadcrumb = screenName
    }

    fun currentScreenBreadcrumb(): String = activeScreenBreadcrumb

    fun setForegroundState(inForeground: Boolean) {
        appInForeground = inForeground
        if (!inForeground) {
            scheduleAsyncDrain()
        }
    }

    fun getLastCrashReport(): String {
        val f = lastCrashFile ?: return ""
        return if (f.exists()) runCatching { f.readText() }.getOrDefault("") else ""
    }

    internal fun writeLastCrashBreadcrumb(header: String, throwable: Throwable) {
        val f = lastCrashFile ?: return
        synchronized(fileWriteLock) {
            runCatching {
                val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val safeHeader = redactSensitiveText(header)
                val safeTrace = redactSensitiveText(sw.toString())
                val payload = buildString {
                    append(ts).append(" | ").append(safeHeader).append('\n')
                    append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                        .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
                    append(safeTrace)
                }
                f.writeText(payload)
            }
        }
    }

    private fun startAnrWatchdogIfNeeded() {
        if (!watchdogStarted.compareAndSet(false, true)) return
        val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull() ?: return
        val mainHandler = Handler(mainLooper)
        val thread = Thread({
            val pongReceived = AtomicBoolean(true)
            var alreadyLoggedCurrentStall = false
            val pingTask = Runnable { pongReceived.set(true) }
            while (!Thread.currentThread().isInterrupted) {
                try {
                    if (!appInForeground) {
                        Thread.sleep(ANR_THRESHOLD_MS)
                        continue
                    }
                    pongReceived.set(false)
                    mainHandler.post(pingTask)
                    Thread.sleep(ANR_THRESHOLD_MS)
                    if (!pongReceived.get() && appInForeground) {
                        if (!alreadyLoggedCurrentStall) {
                            alreadyLoggedCurrentStall = true
                            val trace = mainLooper.thread.stackTrace
                                .take(18)
                                .joinToString("\n  at ") { it.toString() }
                            warn(
                                "ANR_WATCHDOG",
                                "Main UI thread blocked >= ${ANR_THRESHOLD_MS}ms on screen=$activeScreenBreadcrumb:\n  at $trace"
                            )
                        }
                    } else {
                        alreadyLoggedCurrentStall = false
                    }
                } catch (_: InterruptedException) {
                    break
                } catch (_: Throwable) {
                    // Never allow watchdog to crash host app
                }
            }
        }, "limio-anr-watchdog").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
        runCatching { thread.start() }
    }

    private val LOGCAT_SECRET_REGEX =
        Regex("""(?:https?://|magnet:\?)[^\s)\]"'<>]+""", RegexOption.IGNORE_CASE)

    internal fun redactSensitiveText(text: String): String {
        if (text.isEmpty()) return text
        return LOGCAT_SECRET_REGEX.replace(text) { m ->
            LimioTelemetry.sanitizeUrlForTelemetry(m.value)
        }
    }

    private fun redactForSystemLogcat(message: String): String {
        return if (BuildConfig.DEBUG) message else redactSensitiveText(message)
    }

    fun info(area: String, message: String) {
        if (BuildConfig.DEBUG) {
            runCatching { Log.i(TAG, "[$area] $message") }
        }
        appendLine("INFO", area, message, null)
    }

    fun warn(area: String, message: String, throwable: Throwable? = null) {
        runCatching {
            val safeMsg = redactForSystemLogcat(message)
            if (BuildConfig.DEBUG) Log.w(TAG, "[$area] $safeMsg", throwable) else Log.w(TAG, "[$area] $safeMsg")
        }
        appendLine("WARN", area, message, throwable)
    }

    fun error(area: String, message: String, throwable: Throwable? = null) {
        runCatching {
            val safeMsg = redactForSystemLogcat(message)
            if (BuildConfig.DEBUG) Log.e(TAG, "[$area] $safeMsg", throwable) else Log.e(TAG, "[$area] $safeMsg")
        }
        appendLine("ERROR", area, message, throwable)
    }

    fun getRecentLogTail(maxLines: Int = 30, maxBytes: Int = 4096): String {
        val f = logFile ?: return ""
        flushPendingSync()
        synchronized(fileWriteLock) {
            return runCatching {
                if (!f.exists() || f.length() == 0L) return@runCatching ""
                RandomAccessFile(f, "r").use { raf ->
                    val len = raf.length()
                    val start = (len - maxBytes.toLong()).coerceAtLeast(0L)
                    val buf = ByteArray((len - start).toInt())
                    raf.seek(start)
                    raf.readFully(buf)
                    val rawText = String(buf, Charsets.UTF_8)
                    // When seeking mid-file, drop the partial first line so split multi-byte UTF-8 chars never leak
                    val cleanText = if (start > 0L && rawText.contains('\n')) {
                        rawText.substringAfter('\n')
                    } else rawText
                    val lines = cleanText.lines().filter { it.isNotBlank() }
                    lines.takeLast(maxLines).joinToString("\n")
                }
            }.getOrDefault("")
        }
    }

    fun getLogPath(): String = logFile?.absolutePath.orEmpty()

    fun getLogSizeKb(): Long {
        val f = logFile ?: return 0L
        flushPendingSync()
        return if (f.exists()) (f.length() / 1024L) else 0L
    }

    fun clearLogs() {
        pendingLines.clear()
        synchronized(fileWriteLock) {
            pendingLines.clear()
            val f = logFile ?: return
            runCatching {
                File(f.parentFile, "limio_prev.log").delete()
                lastCrashFile?.delete()
                f.writeText("")
            }
        }
        appendLine("INFO", "LOG", "Diagnostic log cleared by user", null, forceSync = true)
    }

    private fun formatLogEntry(level: String, area: String, message: String, throwable: Throwable?): String {
        val safeMsg = redactSensitiveText(message)
        val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val sb = StringBuilder(safeMsg.length + 64)
            .append(ts)
            .append(" [").append(level).append("] ")
            .append('[').append(area).append("] ")
            .append(safeMsg)
            .append('\n')
        if (throwable != null) {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            sb.append(redactSensitiveText(sw.toString())).append('\n')
        }
        return sb.toString()
    }

    private fun appendLine(
        level: String,
        area: String,
        message: String,
        throwable: Throwable?,
        forceSync: Boolean = false
    ) {
        if (logFile == null) return
        val entry = formatLogEntry(level, area, message, throwable)
        pendingLines.offer(entry)
        if (forceSync) {
            flushPendingSync()
        } else {
            scheduleAsyncDrain()
        }
    }

    private fun scheduleAsyncDrain() {
        if (drainScheduled.compareAndSet(false, true)) {
            runCatching {
                writerExecutor.execute {
                    try {
                        flushPendingSync()
                    } finally {
                        drainScheduled.set(false)
                        if (pendingLines.isNotEmpty()) {
                            scheduleAsyncDrain()
                        }
                    }
                }
            }.onFailure {
                drainScheduled.set(false)
            }
        }
    }

    internal fun flushPendingSync() {
        val target = logFile ?: return
        if (pendingLines.isEmpty()) return
        synchronized(fileWriteLock) {
            if (pendingLines.isEmpty()) return
            runCatching {
                val batch = StringBuilder()
                while (true) {
                    val line = pendingLines.poll() ?: break
                    batch.append(line)
                    if (batch.length >= 65_536) break
                }
                if (batch.isEmpty()) return@runCatching
                if (target.exists() && target.length() > MAX_LOG_BYTES) {
                    val prev = File(target.parentFile, "limio_prev.log")
                    if (prev.exists()) prev.delete()
                    target.renameTo(prev)
                }
                target.appendText(batch.toString())
            }
        }
    }
}
