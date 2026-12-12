package com.k1romusic.limio.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.k1romusic.limio.BuildConfig
import com.k1romusic.limio.network.LimioNetwork
import com.k1romusic.limio.util.LimioLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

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
    val isInstallingSession: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadedMb: Float = 0f,
    val totalMb: Float = 0f,
    val awaitingInstallPermission: Boolean = false,
    val statusNotice: String = "",
    val errorText: String = ""
) {
    val shouldShowPromptModal: Boolean
        get() = availableRelease != null && (
            !promptDismissedForSession ||
                isDownloading ||
                isInstallingSession ||
                awaitingInstallPermission ||
                errorText.isNotBlank()
            )
}

/**
 * Self-contained Over-The-Air (OTA) Updater for Android TV / Google TV / Tablets:
 * - Checks fast HTTPS VPS mirror first, with GitHub Releases fallback
 * - Automatically downloads & verifies cryptographic SHA-256 integrity on launch
 * - Uses Android 12–15 PackageInstaller.Session (USER_ACTION_NOT_REQUIRED + UPDATE_PACKAGES_WITHOUT_USER_ACTION)
 *   for zero-click hands-free self-updates, with automatic 1-click confirmation fallback on older ROMs
 * - Auto-relaunches MainActivity right after package replacement completes
 */
class LimioUpdateManager(private val appContext: Context) {

    companion object {
        const val ACTION_OTA_INSTALL_STATUS = "${BuildConfig.APPLICATION_ID}.OTA_INSTALL_STATUS"
        const val OTA_PREFS_NAME = "limio_ota_prefs"
        const val KEY_RELAUNCH_UNTIL_MS = "pending_relaunch_until_ms"
        const val KEY_SKIPPED_VERSION_CODE = "skipped_version_code"

        fun installedVersionCode(context: Context): Int {
            val pmCode = runCatching {
                val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                PackageInfoCompat.getLongVersionCode(pInfo).toInt()
            }.getOrDefault(0)
            return maxOf(pmCode, BuildConfig.VERSION_CODE)
        }

        fun installedVersionName(context: Context): String {
            val pmCode = runCatching {
                val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                PackageInfoCompat.getLongVersionCode(pInfo).toInt()
            }.getOrDefault(0)
            val pmName = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName?.trim()
            }.getOrNull()
            return if (pmCode >= BuildConfig.VERSION_CODE && !pmName.isNullOrBlank()) {
                pmName
            } else {
                BuildConfig.VERSION_NAME
            }
        }

        private val MANIFEST_FILE_NAME = if (BuildConfig.IS_LITE_EDITION) "version_lite.json" else "version.json"

        val VERSION_MANIFEST_URLS = listOf(
            "https://31-187-64-184.sslip.io:8443/limio/$MANIFEST_FILE_NAME",
            "https://raw.githubusercontent.com/k1romusic/limio-updates/main/$MANIFEST_FILE_NAME",
            "https://github.com/k1romusic/limio-updates/releases/latest/download/$MANIFEST_FILE_NAME"
        )

        @Volatile
        private var activeInstance: LimioUpdateManager? = null

        internal fun onSessionInstallFailed(context: Context, reason: String) {
            val mgr = activeInstance ?: return
            val apk = mgr.downloadedApkFile
            mgr._state.value = mgr._state.value.copy(isInstallingSession = false)
            if (apk != null && apk.exists()) {
                mgr.launchLegacyPackageInstallerIntent(context, apk)
            } else {
                mgr._state.value = mgr._state.value.copy(
                    errorText = "Не удалось установить обновление ($reason)"
                )
            }
        }
    }

    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private var downloadedApkFile: File? = null
    private val checkInFlight = AtomicBoolean(false)
    private val promoteToManualFeedback = AtomicBoolean(false)
    @Volatile
    private var activeCheckDone: CompletableDeferred<Unit>? = null
    @Volatile
    private var lastAutoCheckAtMs: Long = 0L

    fun shouldAutoCheckOnResume(nowMs: Long = System.currentTimeMillis()): Boolean {
        return !checkInFlight.get() &&
            !_state.value.isChecking &&
            !_state.value.isDownloading &&
            !_state.value.isInstallingSession &&
            (nowMs - lastAutoCheckAtMs >= 60_000L)
    }

    init {
        activeInstance = this
    }

    fun dismissPromptForSession() {
        val cur = _state.value
        if (cur.availableRelease?.mandatory == true || cur.isDownloading || cur.isInstallingSession) return
        _state.value = cur.copy(
            promptDismissedForSession = true,
            awaitingInstallPermission = false,
            errorText = ""
        )
    }

    fun skipCurrentReleaseVersion() {
        val cur = _state.value
        val rel = cur.availableRelease ?: return
        if (rel.mandatory || cur.isDownloading || cur.isInstallingSession) return
        appContext.getSharedPreferences(OTA_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_SKIPPED_VERSION_CODE, rel.versionCode)
            .apply()
        dismissPromptForSession()
    }

    fun reopenPromptIfAvailable() {
        val cur = _state.value
        if (cur.availableRelease != null) {
            _state.value = cur.copy(promptDismissedForSession = false, errorText = "")
        }
    }

    suspend fun checkForUpdates(silent: Boolean = true, autoInstall: Boolean = false) = withContext(Dispatchers.IO) {
        if (_state.value.isDownloading || _state.value.isInstallingSession) {
            return@withContext
        }
        if (!checkInFlight.compareAndSet(false, true)) {
            if (!silent) {
                // Promote an already running silent check so manual "Проверить обновления" always shows feedback!
                promoteToManualFeedback.set(true)
                _state.update {
                    it.copy(
                        isChecking = true,
                        statusNotice = "Проверяем наличие обновлений…",
                        errorText = ""
                    )
                }
                val pending = activeCheckDone
                if (pending != null) {
                    runCatching { pending.await() }
                }
            }
            return@withContext
        }
        val doneSignal = CompletableDeferred<Unit>()
        activeCheckDone = doneSignal
        if (!silent) {
            promoteToManualFeedback.set(true)
        }
        val shouldEmitUiFeedback = { !silent || promoteToManualFeedback.get() }
        try {
            val currentCode = installedVersionCode(appContext)
            val currentName = installedVersionName(appContext)
            lastAutoCheckAtMs = System.currentTimeMillis()

            // For silent background checks, avoid mutating UI StateFlow unless an actual update is found
            // (eliminates unnecessary top-level LimioBrowseRoot recompositions during startup scrolling).
            if (shouldEmitUiFeedback()) {
                _state.update {
                    it.copy(
                        isChecking = true,
                        statusNotice = "Проверяем наличие обновлений…",
                        errorText = ""
                    )
                }
            }

            var parsedRelease: RemoteReleaseInfo? = null
            for (url in VERSION_MANIFEST_URLS) {
                val sep = if (url.contains("?")) "&" else "?"
                val bustUrl = "${url}${sep}t=${System.currentTimeMillis() / 15_000L}"
                val raw = LimioNetwork.getString(bustUrl) ?: continue
                val candidate = parseVersionManifest(raw) ?: continue
                if (parsedRelease == null || candidate.versionCode > parsedRelease.versionCode) {
                    parsedRelease = candidate
                }
                // Only stop early once we find a manifest genuinely newer than installed currentCode!
                if (candidate.versionCode > currentCode) break
            }

            if (parsedRelease == null) {
                if (shouldEmitUiFeedback()) {
                    _state.update {
                        it.copy(
                            isChecking = false,
                            statusNotice = "Установлена актуальная версия LIMIO v$currentName"
                        )
                    }
                }
                return@withContext
            }

            val isNewerRelease = parsedRelease.versionCode > currentCode
            // Hash the ~36 MB installed APK ONLY when a manifest actually claims a newer versionCode!
            // Skipping SHA-256 on up-to-date launches eliminates a 36 MB eMMC flash read & CPU spike on startup.
            val installedApkMatch = if (isNewerRelease && parsedRelease.sha256.isNotBlank()) {
                runCatching {
                    val srcPath = appContext.applicationInfo?.sourceDir
                    if (!srcPath.isNullOrBlank()) {
                        val srcFile = File(srcPath)
                        srcFile.exists() && sha256Hex(srcFile).equals(parsedRelease.sha256, ignoreCase = true)
                    } else false
                }.getOrDefault(false)
            } else false

            if (isNewerRelease && !installedApkMatch) {
                val skippedCode = appContext.getSharedPreferences(OTA_PREFS_NAME, Context.MODE_PRIVATE)
                    .getInt(KEY_SKIPPED_VERSION_CODE, 0)
                val isSkippedByUser = !shouldEmitUiFeedback() && !parsedRelease.mandatory && skippedCode >= parsedRelease.versionCode

                LimioLogger.info(
                    "OTA",
                    "New update available: v${parsedRelease.versionName} (code=${parsedRelease.versionCode}, current=$currentCode, autoInstall=$autoInstall, skipped=$isSkippedByUser)"
                )
                _state.update {
                    it.copy(
                        availableRelease = parsedRelease,
                        promptDismissedForSession = isSkippedByUser,
                        isChecking = false,
                        statusNotice = "Доступна новая версия v${parsedRelease.versionName}",
                        errorText = ""
                    )
                }
                if (autoInstall && !isSkippedByUser && canInstallPackages(appContext)) {
                    downloadAndInstallUpdate(appContext)
                }
            } else {
                LimioLogger.info("OTA", "App is up to date (v$currentName, code=$currentCode)")
                if (shouldEmitUiFeedback() || _state.value.availableRelease != null || _state.value.isChecking) {
                    val showNotice = shouldEmitUiFeedback()
                    _state.update {
                        it.copy(
                            availableRelease = null,
                            isChecking = false,
                            statusNotice = if (showNotice) "У вас самая свежая версия LIMIO v$currentName" else ""
                        )
                    }
                }
            }
        } finally {
            val hadManual = promoteToManualFeedback.getAndSet(false)
            activeCheckDone = null
            checkInFlight.set(false)
            if ((hadManual || !silent) && _state.value.isChecking) {
                _state.update { it.copy(isChecking = false) }
            }
            doneSignal.complete(Unit)
        }
    }

    suspend fun downloadAndInstallUpdate(activityOrContext: Context) {
        val rel = _state.value.availableRelease ?: return
        if (_state.value.isDownloading || _state.value.isInstallingSession) return

        // If already downloaded & verified in this session, go straight to install (offload 34MB SHA-256 hash to IO thread)!
        val existing = downloadedApkFile
        if (existing != null && existing.exists() && existing.length() > 1_000_000L) {
            val verifiedCached = withContext(Dispatchers.IO) {
                rel.sha256.isBlank() || sha256Hex(existing).equals(rel.sha256, ignoreCase = true)
            }
            if (verifiedCached) {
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
            isInstallingSession = false,
            downloadProgress = 0.02f,
            downloadedMb = 0f,
            totalMb = if (rel.apkSizeBytes > 0L) rel.apkSizeBytes / (1024f * 1024f) else 34f,
            errorText = "",
            statusNotice = "Автообновление до v${rel.versionName}…"
        )

        val resultFile = withContext(Dispatchers.IO) {
            val apkName = "LIMIO_v${rel.versionName}.apk"
            val candidateApkUrls = listOf(
                rel.apkUrl,
                "https://31-187-64-184.sslip.io:8443/limio/$apkName",
                "https://raw.githubusercontent.com/k1romusic/limio-updates/main/$apkName",
                "https://github.com/k1romusic/limio-updates/releases/download/v${rel.versionName}/$apkName"
            ).filter { it.startsWith("https://", ignoreCase = true) }.distinct()

            var downloadedOk: File? = null
            var lastErr: Throwable? = null

            for (downloadUrl in candidateApkUrls) {
                val attempt = runCatching {
                    val updatesDir = File(appContext.cacheDir, "updates").apply { mkdirs() }
                    updatesDir.listFiles()?.forEach { runCatching { it.delete() } }
                    val targetFile = File(updatesDir, apkName)

                    val req = Request.Builder()
                        .url(downloadUrl)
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
                                    if (now - lastEmitMs >= 80L) {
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
                    lastErr = err
                    LimioLogger.warn("OTA", "Mirror download failed ($downloadUrl): ${err.message}")
                }

                if (attempt.isSuccess) {
                    downloadedOk = attempt.getOrNull()
                    break
                }
            }

            if (downloadedOk != null) {
                Result.success(downloadedOk)
            } else {
                val err = lastErr ?: IllegalStateException("Все зеркала недоступны")
                LimioLogger.error("OTA", "Update download failed across all mirrors: ${err.message}", err)
                Result.failure(err)
            }
        }

        val apk = resultFile.getOrNull()
        if (apk == null || !apk.exists()) {
            val msg = resultFile.exceptionOrNull()?.message ?: "Ошибка сети"
            _state.value = _state.value.copy(
                isDownloading = false,
                isInstallingSession = false,
                errorText = "Не удалось скачать обновление ($msg)"
            )
            return
        }

        downloadedApkFile = apk
        _state.value = _state.value.copy(
            isDownloading = false,
            downloadProgress = 1f,
            statusNotice = "Устанавливаем обновление v${rel.versionName}…"
        )

        triggerSystemApkInstall(activityOrContext, apk)
    }

    fun onActivityResumed(activityContext: Context) {
        val cur = _state.value
        val apk = downloadedApkFile
        if (cur.awaitingInstallPermission && apk != null && apk.exists()) {
            if (canInstallPackages(activityContext)) {
                _state.value = cur.copy(awaitingInstallPermission = false, errorText = "")
                installViaPackageInstallerSession(activityContext, apk)
            }
        }
    }

    private fun triggerSystemApkInstall(context: Context, apkFile: File) {
        if (!canInstallPackages(context)) {
            _state.value = _state.value.copy(
                awaitingInstallPermission = true,
                isInstallingSession = false,
                statusNotice = "Разрешите автообновление для LIMIO один раз и нажмите «Назад» на пульте."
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
                _state.value = _state.value.copy(awaitingInstallPermission = false)
                installViaPackageInstallerSession(context, apkFile)
            }
            return
        }
        installViaPackageInstallerSession(context, apkFile)
    }

    private fun installViaPackageInstallerSession(context: Context, apkFile: File) {
        val rel = _state.value.availableRelease
        markPendingAutoRelaunch()
        _state.value = _state.value.copy(
            isInstallingSession = true,
            errorText = "",
            statusNotice = "Устанавливаем обновление LIMIO v${rel?.versionName.orEmpty()}…"
        )

        val sessionResult = runCatching {
            val installer = appContext.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(appContext.packageName)
                if (apkFile.length() > 0L) {
                    setSize(apkFile.length())
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
            }

            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                apkFile.inputStream().use { input ->
                    session.openWrite("limio_ota.apk", 0L, apkFile.length()).use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            out.write(buf, 0, r)
                        }
                        session.fsync(out)
                    }
                }

                val callbackIntent = Intent(appContext, LimioUpdateReceiver::class.java).apply {
                    action = ACTION_OTA_INSTALL_STATUS
                    setPackage(appContext.packageName)
                }
                val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
                val pendingIntent = PendingIntent.getBroadcast(appContext, sessionId, callbackIntent, piFlags)

                LimioLogger.info("OTA", "Committing PackageInstaller session #$sessionId for ${apkFile.name}")
                session.commit(pendingIntent.intentSender)
            }
        }

        sessionResult.onFailure { err ->
            LimioLogger.warn("OTA", "Session install threw (${err.message}), falling back to legacy installer")
            _state.value = _state.value.copy(isInstallingSession = false)
            launchLegacyPackageInstallerIntent(context, apkFile)
        }
    }

    private fun markPendingAutoRelaunch() {
        appContext.getSharedPreferences(OTA_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_RELAUNCH_UNTIL_MS, System.currentTimeMillis() + 180_000L)
            .apply()
    }

    private fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(true)
        } else {
            true
        }
    }

    internal fun launchLegacyPackageInstallerIntent(context: Context, apkFile: File) {
        markPendingAutoRelaunch()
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
            LimioLogger.info("OTA", "Launched fallback Android PackageInstaller for ${apkFile.name}")
        }.onFailure { err ->
            LimioLogger.error("OTA", "Failed to launch installer: ${err.message}", err)
            _state.value = _state.value.copy(
                isInstallingSession = false,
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
