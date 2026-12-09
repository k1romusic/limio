package com.k1romusic.limio.util

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.RandomAccessFile
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Silent, size-capped diagnostic file logger + Crash Breadcrumb & ANR Freeze Watchdog for LIMIO.
 * - Atomically records uncaught exceptions into last_crash.log with hardware/RAM context before exit,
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

    private val lock = Any()
    private val watchdogStarted = AtomicBoolean(false)

    fun init(context: Context) {
        var recoveredCrashSummary = ""
        synchronized(lock) {
            if (logFile == null) {
                val baseDir = runCatching { context.getExternalFilesDir(null) }.getOrNull() ?: context.filesDir
                val dir = File(baseDir, "logs").apply { mkdirs() }
                logFile = File(dir, "limio.log")
                val crashFile = File(dir, "last_crash.log")
                lastCrashFile = crashFile
                if (crashFile.exists() && crashFile.length() > 0L) {
                    recoveredCrashSummary = runCatching { crashFile.readText().take(800) }.getOrDefault("")
                }
            }
        }

        val appCtx = context.applicationContext ?: context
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
                runCatching {
                    LimioTelemetry.recordFatalCrashSync(header, throwable, getRecentLogTail(28))
                }
                error("CRASH", header, throwable)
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
    }

    fun getLastCrashReport(): String {
        val f = lastCrashFile ?: return ""
        return if (f.exists()) runCatching { f.readText() }.getOrDefault("") else ""
    }

    internal fun writeLastCrashBreadcrumb(header: String, throwable: Throwable) {
        val f = lastCrashFile ?: return
        synchronized(lock) {
            runCatching {
                val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val payload = buildString {
                    append(ts).append(" | ").append(header).append('\n')
                    append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                        .append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
                    append(sw.toString())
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
                            runCatching {
                                LimioTelemetry.reportAnrFreeze(
                                    screen = activeScreenBreadcrumb,
                                    stackTrace = "at $trace",
                                    recentLogs = getRecentLogTail(24)
                                )
                            }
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

    fun info(area: String, message: String) {
        runCatching { Log.i(TAG, "[$area] $message") }
        appendLine("INFO", area, message, null)
    }

    fun warn(area: String, message: String, throwable: Throwable? = null) {
        runCatching { Log.w(TAG, "[$area] $message", throwable) }
        appendLine("WARN", area, message, throwable)
    }

    fun error(area: String, message: String, throwable: Throwable? = null) {
        runCatching { Log.e(TAG, "[$area] $message", throwable) }
        appendLine("ERROR", area, message, throwable)
        if (area != "CRASH" && area != "PLAYER_ERR" && area != "TELEMETRY") {
            runCatching {
                LimioTelemetry.reportRuntimeError(area, message, throwable, getRecentLogTail(20))
            }
        }
    }

    fun getRecentLogTail(maxLines: Int = 30, maxBytes: Int = 4096): String {
        val f = logFile ?: return ""
        synchronized(lock) {
            return runCatching {
                if (!f.exists() || f.length() == 0L) return@runCatching ""
                RandomAccessFile(f, "r").use { raf ->
                    val len = raf.length()
                    val start = (len - maxBytes.toLong()).coerceAtLeast(0L)
                    val buf = ByteArray((len - start).toInt())
                    raf.seek(start)
                    raf.readFully(buf)
                    val text = String(buf, Charsets.UTF_8)
                    val lines = text.lines().filter { it.isNotBlank() }
                    lines.takeLast(maxLines).joinToString("\n")
                }
            }.getOrDefault("")
        }
    }

    fun getLogPath(): String = logFile?.absolutePath.orEmpty()

    fun getLogSizeKb(): Long {
        val f = logFile ?: return 0L
        return if (f.exists()) (f.length() / 1024L) else 0L
    }

    fun clearLogs() {
        synchronized(lock) {
            val f = logFile ?: return
            runCatching {
                File(f.parentFile, "limio_prev.log").delete()
                lastCrashFile?.delete()
                f.writeText("")
            }
            info("LOG", "Diagnostic log cleared by user")
        }
    }

    private fun appendLine(level: String, area: String, message: String, throwable: Throwable?) {
        val target = logFile ?: return
        synchronized(lock) {
            runCatching {
                if (target.exists() && target.length() > MAX_LOG_BYTES) {
                    val prev = File(target.parentFile, "limio_prev.log")
                    if (prev.exists()) prev.delete()
                    target.renameTo(prev)
                }
                val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
                val sb = StringBuilder()
                    .append(ts)
                    .append(" [").append(level).append("] ")
                    .append('[').append(area).append("] ")
                    .append(message)
                    .append('\n')
                if (throwable != null) {
                    val sw = StringWriter()
                    throwable.printStackTrace(PrintWriter(sw))
                    sb.append(sw.toString()).append('\n')
                }
                target.appendText(sb.toString())
            }
        }
    }
}
