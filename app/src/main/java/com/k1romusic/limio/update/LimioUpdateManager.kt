package com.k1romusic.limio.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.k1romusic.limio.BuildConfig
import com.k1romusic.limio.network.LimioNetwork
import com.k1romusic.limio.util.LimioLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale

data class RemoteReleaseInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val apkSizeBytes: Long,
    val changelog: List<String>,
    val mandatory: Boolean = false
)

data class UpdateUiState(
    val availableRelease: RemoteReleaseInfo? = null,
    val promptDismissedForSession: Boolean = false,
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadedMb: Float = 0f,
    val totalMb: Float = 0f,
    val awaitingInstallPermission: Boolean = false,
    val statusNotice: String = "",
    val errorText: String = ""
) {
    val shouldShowPromptModal: Boolean
        get() = availableRelease != null && (!promptDismissedForSession || isDownloading || awaitingInstallPermission || errorText.isNotBlank())
}

/**
 * Self-contained Over-The-Air (OTA) Updater for Android TV / Google TV / Tablets:
 * - Checks GitHub Release manifest (`version.json`) in the background
 * - Downloads HTTPS APK with real-time MB/% progress
 * - Verifies cryptographic SHA-256 integrity before launching Android PackageInstaller
 * - Automatically resumes installation in onResume() after one-time "Install unknown apps" permission grant
 */
class LimioUpdateManager(private val appContext: Context) {

    companion object {
        val VERSION_MANIFEST_URLS = listOf(
            "https://github.com/k1romusic/limio-updates/releases/latest/download/version.json",
            "https://raw.githubusercontent.com/k1romusic/limio-updates/main/version.json"
        )
    }

    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private var downloadedApkFile: File? = null

    fun dismissPromptForSession() {
        val cur = _state.value
        if (cur.availableRelease?.mandatory == true || cur.isDownloading) return
        _state.value = cur.copy(
            promptDismissedForSession = true,
            awaitingInstallPermission = false,
            errorText = ""
        )
    }

    fun reopenPromptIfAvailable() {
        val cur = _state.value
        if (cur.availableRelease != null) {
            _state.value = cur.copy(promptDismissedForSession = false, errorText = "")
        }
    }

    suspend fun checkForUpdates(silent: Boolean = true) = withContext(Dispatchers.IO) {
        if (_state.value.isChecking || _state.value.isDownloading) return@withContext
        _state.value = _state.value.copy(
            isChecking = true,
            statusNotice = if (silent) "" else "Проверяем наличие обновлений…",
            errorText = ""
        )

        var parsedRelease: RemoteReleaseInfo? = null
        for (url in VERSION_MANIFEST_URLS) {
            val sep = if (url.contains("?")) "&" else "?"
            val bustUrl = "${url}${sep}t=${System.currentTimeMillis() / 60_000L}"
            val raw = LimioNetwork.getString(bustUrl) ?: continue
            parsedRelease = parseVersionManifest(raw)
            if (parsedRelease != null) break
        }

        if (parsedRelease == null) {
            _state.value = _state.value.copy(
                isChecking = false,
                statusNotice = if (silent) "" else "Установлена актуальная версия LIMIO v${BuildConfig.VERSION_NAME}"
            )
            return@withContext
        }

        if (parsedRelease.versionCode > BuildConfig.VERSION_CODE) {
            LimioLogger.info(
                "OTA",
                "New update available: v${parsedRelease.versionName} (code=${parsedRelease.versionCode}, current=${BuildConfig.VERSION_CODE})"
            )
            _state.value = _state.value.copy(
                availableRelease = parsedRelease,
                promptDismissedForSession = false,
                isChecking = false,
                statusNotice = "Доступна новая версия v${parsedRelease.versionName}",
                errorText = ""
            )
        } else {
            LimioLogger.info("OTA", "App is up to date (v${BuildConfig.VERSION_NAME}, code=${BuildConfig.VERSION_CODE})")
            _state.value = _state.value.copy(
                availableRelease = null,
                isChecking = false,
                statusNotice = if (silent) "" else "У вас самая свежая версия LIMIO v${BuildConfig.VERSION_NAME}"
            )
        }
    }

    suspend fun downloadAndInstallUpdate(activityOrContext: Context) {
        val rel = _state.value.availableRelease ?: return
        if (_state.value.isDownloading) return

        // If already downloaded & verified in this session, go straight to install!
        val existing = downloadedApkFile
        if (existing != null && existing.exists() && existing.length() > 1_000_000L) {
            if (rel.sha256.isBlank() || sha256Hex(existing).equals(rel.sha256, ignoreCase = true)) {
                triggerSystemApkInstall(activityOrContext, existing)
                return
            }
        }

        if (!rel.apkUrl.startsWith("https://", ignoreCase = true)) {
            _state.value = _state.value.copy(errorText = "Небезопасный адрес обновления (требуется HTTPS).")
            return
        }

        _state.value = _state.value.copy(
            isDownloading = true,
            downloadProgress = 0.02f,
            downloadedMb = 0f,
            totalMb = if (rel.apkSizeBytes > 0L) rel.apkSizeBytes / (1024f * 1024f) else 34f,
            errorText = "",
            statusNotice = "Скачиваем обновление v${rel.versionName}…"
        )

        val resultFile = withContext(Dispatchers.IO) {
            runCatching {
                val updatesDir = File(appContext.cacheDir, "updates").apply { mkdirs() }
                updatesDir.listFiles()?.forEach { runCatching { it.delete() } }
                val targetFile = File(updatesDir, "LIMIO_v${rel.versionName}.apk")

                val req = Request.Builder()
                    .url(rel.apkUrl)
                    .header("User-Agent", LimioNetwork.USER_AGENT)
                    .build()

                LimioNetwork.streamHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IllegalStateException("Пустой ответ сервера")
                    val expectedBytes = body.contentLength().takeIf { it > 0L } ?: rel.apkSizeBytes
                    val digest = MessageDigest.getInstance("SHA-256")

                    body.byteStream().use { input ->
                        FileOutputStream(targetFile).use { output ->
                            val buf = ByteArray(32 * 1024)
                            var downloaded = 0L
                            var lastEmitMs = 0L
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                output.write(buf, 0, read)
                                digest.update(buf, 0, read)
                                downloaded += read

                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs >= 90L) {
                                    lastEmitMs = now
                                    val prog = if (expectedBytes > 0L) {
                                        (downloaded.toFloat() / expectedBytes.toFloat()).coerceIn(0.02f, 0.99f)
                                    } else 0.5f
                                    _state.value = _state.value.copy(
                                        downloadProgress = prog,
                                        downloadedMb = downloaded / (1024f * 1024f),
                                        totalMb = if (expectedBytes > 0L) expectedBytes / (1024f * 1024f) else 34f
                                    )
                                }
                            }
                            output.flush()
                        }
                    }

                    val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                    if (rel.sha256.isNotBlank() && !actualSha.equals(rel.sha256, ignoreCase = true)) {
                        targetFile.delete()
                        throw IllegalStateException("Контрольная сумма файла не совпала, попробуйте ещё раз.")
                    }
                }
                targetFile
            }.onFailure { err ->
                LimioLogger.error("OTA", "Update download failed: ${err.message}", err)
            }
        }

        val apk = resultFile.getOrNull()
        if (apk == null || !apk.exists()) {
            val msg = resultFile.exceptionOrNull()?.message ?: "Ошибка сети"
            _state.value = _state.value.copy(
                isDownloading = false,
                errorText = "Не удалось скачать обновление ($msg)"
            )
            return
        }

        downloadedApkFile = apk
        _state.value = _state.value.copy(
            isDownloading = false,
            downloadProgress = 1f,
            statusNotice = "Запускаем установку обновления…"
        )

        triggerSystemApkInstall(activityOrContext, apk)
    }

    fun onActivityResumed(activityContext: Context) {
        val cur = _state.value
        val apk = downloadedApkFile
        if (cur.awaitingInstallPermission && apk != null && apk.exists()) {
            if (canInstallPackages(activityContext)) {
                _state.value = cur.copy(awaitingInstallPermission = false, errorText = "")
                launchPackageInstallerIntent(activityContext, apk)
            }
        }
    }

    private fun triggerSystemApkInstall(context: Context, apkFile: File) {
        if (!canInstallPackages(context)) {
            _state.value = _state.value.copy(
                awaitingInstallPermission = true,
                statusNotice = "Разрешите установку обновлений для LIMIO один раз и нажмите «Назад» на пульте."
            )
            runCatching {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${appContext.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(permIntent)
            }.onFailure {
                // Fallback on TV firmwares without per-app unknown-sources screen: try direct install intent
                _state.value = _state.value.copy(awaitingInstallPermission = false)
                launchPackageInstallerIntent(context, apkFile)
            }
            return
        }
        launchPackageInstallerIntent(context, apkFile)
    }

    private fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(true)
        } else {
            true
        }
    }

    private fun launchPackageInstallerIntent(context: Context, apkFile: File) {
        runCatching {
            val apkUri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            LimioLogger.info("OTA", "Launched Android PackageInstaller for ${apkFile.name}")
        }.onFailure { err ->
            LimioLogger.error("OTA", "Failed to launch installer: ${err.message}", err)
            _state.value = _state.value.copy(
                errorText = "Не удалось открыть системный установщик: ${err.message}"
            )
        }
    }

    internal fun parseVersionManifest(raw: String): RemoteReleaseInfo? = runCatching {
        val obj = JSONObject(raw)
        val code = obj.optInt("versionCode", 0)
        val name = obj.optString("versionName", "").trim()
        val url = obj.optString("apkUrl", "").trim()
        if (code <= 0 || name.isEmpty() || !url.startsWith("https://", ignoreCase = true)) {
            return null
        }
        val sha = obj.optString("sha256", "").trim().lowercase(Locale.ROOT)
        val size = obj.optLong("apkSizeBytes", 0L)
        val mandatory = obj.optBoolean("mandatory", false)
        val notesArr = obj.optJSONArray("changelog")
        val notes = buildList {
            if (notesArr != null) {
                for (i in 0 until notesArr.length()) {
                    val line = notesArr.optString(i, "").trim()
                    if (line.isNotBlank()) add(line)
                }
            }
        }
        RemoteReleaseInfo(
            versionCode = code,
            versionName = name,
            apkUrl = url,
            sha256 = sha,
            apkSizeBytes = size,
            changelog = notes,
            mandatory = mandatory
        )
    }.getOrNull()

    private fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val r = input.read(buf)
                if (r <= 0) break
                md.update(buf, 0, r)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
