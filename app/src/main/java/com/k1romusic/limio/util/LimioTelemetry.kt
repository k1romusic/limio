package com.k1romusic.limio.util

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.k1romusic.limio.BuildConfig
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Pure On-Demand User Log Sender for LIMIO (ZERO background telemetry, ZERO silent network calls).
 * - Never sends anything automatically in the background.
 * - Only when the user explicitly presses "Отправить лог" on the TV, bundles the local diagnostic log,
 *   last crash trace (if any), and TV hardware context, uploads it to Denis's VPS (works in RF without VPN),
 *   and returns the assigned ticket code (e.g. "LIM-001") so both user and developer can track the fix.
 */
object LimioTelemetry {

    private const val LOG_REPORT_ENDPOINT = "https://31-187-64-184.sslip.io:8443/limio/telemetry"
    private const val CLIENT_HEADER_KEY = "limio_tv_v1_k1ro_telemetry_9f4c2e7a"
    private const val PREFS_NAME = "limio_telemetry"
    private const val KEY_DEVICE_ID = "anon_device_id"

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var anonDeviceId: String = "tv-init"

    @Volatile
    private var appVersionName: String = BuildConfig.VERSION_NAME

    @Volatile
    private var appVersionCode: Int = BuildConfig.VERSION_CODE

    @Volatile
    private var detectedSoc: String = Build.HARDWARE.orEmpty().ifBlank { "arm" }

    @Volatile
    private var detectedDisplayInfo: String = "Android TV"

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "limio-log-sender").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    internal val isRobolectricUnitTest: Boolean
        get() = Build.FINGERPRINT.orEmpty().equals("robolectric", ignoreCase = true)

    fun init(context: Context) {
        val ctx = context.applicationContext ?: context
        appContext = ctx

        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existingId = prefs.getString(KEY_DEVICE_ID, null).orEmpty()
        anonDeviceId = if (existingId.startsWith("tv-") && existingId.length >= 9) {
            existingId
        } else {
            val fresh = "tv-" + UUID.randomUUID().toString().replace("-", "").take(8).lowercase(Locale.US)
            prefs.edit().putString(KEY_DEVICE_ID, fresh).apply()
            fresh
        }

        runCatching {
            val pkgInfo = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            appVersionName = pkgInfo.versionName ?: BuildConfig.VERSION_NAME
            appVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode
            }
        }
    }

    fun updateTvHardwareContext(caps: TvCapabilities) {
        if (caps.socPlatform.isNotBlank()) {
            detectedSoc = caps.socPlatform
        }
        detectedDisplayInfo = "${caps.resolutionSummary} · ${caps.hdrSummary}".take(92)
    }

    fun getAnonymousDeviceId(): String = anonDeviceId

    /**
     * Triggered strictly by an explicit user click on "Отправить лог".
     * Calls [onResult] on the main UI thread with (success, ticketCode like "LIM-001").
     */
    fun sendUserLogOnDemand(
        sourcePlace: String,
        lastMedia: String = "",
        onResult: (Boolean, String) -> Unit
    ) {
        val mainHandler = Handler(Looper.getMainLooper())
        if (isRobolectricUnitTest) {
            mainHandler.post { onResult(true, "LIM-TEST") }
            return
        }
        worker.execute {
            val payload = buildLogBundleJson(sourcePlace = sourcePlace, lastMedia = lastMedia)
            val ticketCode = postLogAndParseTicketSync(payload.toString())
            val ok = ticketCode.isNotBlank()
            mainHandler.post { onResult(ok, ticketCode) }
        }
    }

    internal fun sanitizeUrlForTelemetry(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return ""
        if (trimmed.startsWith("magnet:?", ignoreCase = true)) {
            return "magnet:?xt=urn:btih:[redacted]"
        }
        return runCatching {
            val uri = URI(trimmed)
            val scheme = uri.scheme ?: "https"
            val host = uri.host ?: return@runCatching trimmed.substringBefore('?').take(64)
            val path = uri.path.orEmpty()
            val ext = path.substringAfterLast('.', "").takeIf { it.length in 2..5 }
            if (ext != null) "$scheme://$host/...$ext" else "$scheme://$host${path.take(36)}"
        }.getOrElse {
            trimmed.substringBefore('?').take(64)
        }
    }

    private fun sanitizeLogText(raw: String): String {
        return Regex("""https?://\S+""").replace(raw) { m ->
            sanitizeUrlForTelemetry(m.value)
        }
    }

    internal fun buildLogBundleJson(
        sourcePlace: String,
        lastMedia: String = ""
    ): JSONObject {
        val availMb = queryAvailableRamMb()
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty().ifBlank { "arm" }
        val modelLabel = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        val crashText = LimioLogger.getLastCrashReport().take(20_000)
        val fullLogTail = sanitizeLogText(LimioLogger.getRecentLogTail(maxLines = 450, maxBytes = 140_000))

        return JSONObject().apply {
            put("eventType", "USER_REPORT")
            put("deviceId", anonDeviceId)
            put("appVersion", appVersionName)
            put("versionCode", appVersionCode)
            put("deviceModel", modelLabel)
            put("soc", detectedSoc)
            put("sdkInt", Build.VERSION.SDK_INT)
            put("abi", primaryAbi)
            put("displayInfo", detectedDisplayInfo)
            put("availRamMb", availMb)
            put("screen", LimioLogger.currentScreenBreadcrumb())
            put("sourcePlace", sourcePlace.take(120))
            put("lastMedia", lastMedia.take(140))
            put("crashReport", crashText)
            put("fullLog", fullLogTail)
        }
    }

    private fun postLogAndParseTicketSync(jsonBody: String): String {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(LOG_REPORT_ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 8_000
                doOutput = true
                useCaches = false
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("X-Limio-Key", CLIENT_HEADER_KEY)
                setRequestProperty("User-Agent", "LIMIO/$appVersionName ($anonDeviceId)")
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(jsonBody)
                writer.flush()
            }
            if (conn.responseCode !in 200..299) return ""
            val respText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val respJson = JSONObject(respText)
            if (respJson.optBoolean("ok", false)) {
                respJson.optString("ticketCode", "OK").ifBlank { "OK" }
            } else {
                ""
            }
        } catch (_: Throwable) {
            ""
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private fun queryAvailableRamMb(): Int {
        val ctx = appContext ?: return 0
        return runCatching {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            (mi.availMem / (1024L * 1024L)).toInt()
        }.getOrDefault(0)
    }
}
