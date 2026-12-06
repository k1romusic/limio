package com.k1romusic.limio.util

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Silent, size-capped diagnostic file logger for LIMIO.
 * Keeps all technical details, HTTP codes, codec fallbacks, and stack traces out of the TV UI
 * while saving structured logs to disk for easy future inspection.
 */
object LimioLogger {

    private const val TAG = "LIMIO"
    private const val MAX_LOG_BYTES = 1_500_000L // 1.5 MB cap with automatic rotation

    @Volatile
    private var logFile: File? = null
    private val lock = Any()
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        synchronized(lock) {
            if (logFile != null) return
            val baseDir = runCatching { context.getExternalFilesDir(null) }.getOrNull() ?: context.filesDir
            val dir = File(baseDir, "logs").apply { mkdirs() }
            logFile = File(dir, "limio.log")
        }

        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            error("CRASH", "Uncaught exception on thread ${thread.name}", throwable)
            previousHandler?.uncaughtException(thread, throwable)
        }

        info(
            "BOOT",
            "LIMIO started | device=${Build.MANUFACTURER} ${Build.MODEL} | sdk=${Build.VERSION.SDK_INT} | abis=${Build.SUPPORTED_ABIS.joinToString()}"
        )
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
                val ts = fmt.format(Date())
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
