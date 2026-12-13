package com.k1romusic.limio.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.k1romusic.limio.BuildConfig
import com.k1romusic.limio.network.LimioNetwork
import com.k1romusic.limio.util.LimioLogger
import com.k1romusic.limio.util.optCleanString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
        const val OTA_RELAUNCH_NOTIFICATION_ID = 4810

        fun installedVersionCode(context: Context): Int {
            val pmCode = runCatching {
                val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                PackageInfoCompat.getLongVersionCode(pInfo).toInt()
            }.getOrDefault(0)
            return if (pmCode > 0) pmCode else BuildConfig.VERSION_CODE
        }

        fun installedVersionName(context: Context): String {
            val pmCode = runCatching {
                val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                PackageInfoCompat.getLongVersionCode(pInfo).toInt()
            }.getOrDefault(0)
            val pmName = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName?.trim()
            }.getOrNull()
            return if (pmCode > 0 && !pmName.isNullOrBlank()) {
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

        internal fun onSessionInstallAborted(context: Context) {
            val mgr = activeInstance ?: return
            mgr._state.update {
                it.copy(
                    isInstallingSession = false,
                    isDownloading = false,
                    statusNotice = "",
                    errorText = "Установка обновления отменена"
                )
            }
        }

        internal fun onSessionInstallTerminalError(reason: String) {
            val mgr = activeInstance ?: return
            val detail = reason.ifBlank { "Неизвестная ошибка" }
            mgr._state.update {
                it.copy(
                    isInstallingSession = false,
                    isDownloading = false,
                    statusNotice = "",
                    errorText = "Не удалось установить обновление ($detail)"
                )
            }
        }

        internal fun onSessionInstallFailed(context: Context, reason: String) {
            val mgr = activeInstance ?: return
            val apk = mgr.downloadedApkFile
            mgr._state.update { it.copy(isInstallingSession = false) }
            if (apk != null && apk.exists()) {
                mgr.launchLegacyPackageInstallerIntent(context, apk)
            } else {
                mgr._state.update { it.copy(
                    errorText = "Не удалось установить обновление ($reason)"
                ) }
            }
        }
    }

    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    @Volatile
    private var downloadedApkFile: File? = null
    private val checkInFlight = AtomicBoolean(false)
    private val installFlowInFlight = AtomicBoolean(false)
    private val promoteToManualFeedback = AtomicBoolean(false)
    private val checkStateLock = Any()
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
        _state.update { it.copy(
            promptDismissedForSession = true,
            awaitingInstallPermission = false,
            errorText = ""
        ) }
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
            _state.update { it.copy(promptDismissedForSession = false, errorText = "") }
        }
    }

    suspend fun checkForUpdates(silent: Boolean = true, autoInstall: Boolean = false) = withContext(Dispatchers.IO) {
        val doneSignal = CompletableDeferred<Unit>()
        var pendingToAwait: CompletableDeferred<Unit>? = null
        var shouldProceed = false

        synchronized(checkStateLock) {
            if (_state.value.isDownloading || _state.value.isInstallingSession) {
                return@synchronized
            }
            if (checkInFlight.compareAndSet(false, true)) {
                activeCheckDone = doneSignal
                if (!silent) {
                    promoteToManualFeedback.set(true)
                }
                shouldProceed = true
            } else if (!silent) {
                // Promote an already running silent check so manual "Проверить обновления" always shows feedback!
                promoteToManualFeedback.set(true)
                pendingToAwait = activeCheckDone
                _state.update {
                    it.copy(
                        isChecking = true,
                        statusNotice = "Проверяем наличие обновлений…",
                        errorText = ""
                    )
                }
            }
        }

        if (!shouldProceed) {
            val pending = pendingToAwait
            if (pending != null) {
                try {
                    pending.await()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
            }
            if (!silent && !checkInFlight.get()) {
                val cur = _state.value
                if (cur.isChecking || cur.statusNotice == "Проверяем наличие обновлений…") {
                    val nextNotice = if (cur.statusNotice == "Проверяем наличие обновлений…") {
                        cur.availableRelease?.let { "Доступна новая версия v${it.versionName}" }.orEmpty()
                    } else {
                        cur.statusNotice
                    }
                    _state.update { it.copy(isChecking = false, statusNotice = nextNotice) }
                }
            }
            return@withContext
        }

        val shouldEmitUiFeedback = { !silent || promoteToManualFeedback.get() }
        var completedUpToDateVersionName: String? = null
        var checkFailedNetwork = false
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
                val raw = LimioNetwork.getStringCancellable(bustUrl, requireHttps = true) ?: continue
                val candidate = parseVersionManifest(raw) ?: continue
                if (parsedRelease == null || candidate.versionCode > parsedRelease.versionCode) {
                    parsedRelease = candidate
                }
                // Only stop early once we find a manifest genuinely newer than installed currentCode!
                if (candidate.versionCode > currentCode) break
            }

            if (parsedRelease == null) {
                checkFailedNetwork = true
                applyNetworkCheckFailure(shouldEmitUiFeedback())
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
                completedUpToDateVersionName = currentName
                applyUpToDateResult(currentName, shouldEmitUiFeedback)
            }
        } finally {
            val hadManual: Boolean
            synchronized(checkStateLock) {
                hadManual = promoteToManualFeedback.getAndSet(false)
                if (activeCheckDone === doneSignal) {
                    activeCheckDone = null
                }
                checkInFlight.set(false)
            }
            if (hadManual || !silent) {
                _state.update { cur ->
                    val failMsg = "Не удалось проверить обновления — проверьте подключение к сети"
                    val resolvedNotice = if (cur.statusNotice == "Проверяем наличие обновлений…") {
                        when {
                            cur.availableRelease != null -> "Доступна новая версия v${cur.availableRelease.versionName}"
                            completedUpToDateVersionName != null -> "У вас самая свежая версия LIMIO v$completedUpToDateVersionName"
                            checkFailedNetwork -> failMsg
                            else -> ""
                        }
                    } else {
                        cur.statusNotice
                    }
                    val resolvedError = when {
                        checkFailedNetwork && cur.errorText.isBlank() -> failMsg
                        completedUpToDateVersionName != null && !checkFailedNetwork -> ""
                        else -> cur.errorText
                    }
                    cur.copy(isChecking = false, statusNotice = resolvedNotice, errorText = resolvedError)
                }
            }
            doneSignal.complete(Unit)
        }
    }

    internal fun applyNetworkCheckFailure(emitUiFeedback: Boolean) {
        if (!emitUiFeedback) return
        val failMsg = "Не удалось проверить обновления — проверьте подключение к сети"
        _state.update {
            it.copy(
                isChecking = false,
                statusNotice = failMsg,
                errorText = failMsg
            )
        }
    }

    internal fun applyUpToDateResult(currentName: String, emitNoticeProvider: () -> Boolean) {
        val cur = _state.value
        if (emitNoticeProvider() ||
            cur.availableRelease != null ||
            cur.isChecking ||
            cur.errorText.isNotBlank() ||
            cur.statusNotice.isNotBlank()
        ) {
            _state.update {
                val showNotice = emitNoticeProvider()
                it.copy(
                    availableRelease = null,
                    isChecking = false,
                    errorText = "",
                    statusNotice = if (showNotice) "У вас самая свежая версия LIMIO v$currentName" else ""
                )
            }
        }
    }

    internal fun buildCandidateApkUrls(
        rel: RemoteReleaseInfo,
        isLiteEdition: Boolean = BuildConfig.IS_LITE_EDITION
    ): List<String> {
        val cleanVer = rel.versionName.removeSuffix("-lite").trim()
        val apkName = if (isLiteEdition) "LIMIO_Lite_v$cleanVer.apk" else "LIMIO_v$cleanVer.apk"
        return listOf(
            rel.apkUrl,
            "https://31-187-64-184.sslip.io:8443/limio/$apkName",
            "https://raw.githubusercontent.com/k1romusic/limio-updates/main/$apkName",
            "https://github.com/k1romusic/limio-updates/releases/download/v$cleanVer/$apkName"
        ).filter { it.startsWith("https://", ignoreCase = true) }.distinct()
    }

    suspend fun downloadAndInstallUpdate(activityOrContext: Context) {
        if (!installFlowInFlight.compareAndSet(false, true)) return
        try {
            val rel = _state.value.availableRelease ?: return
            if (_state.value.isDownloading || _state.value.isInstallingSession) return

            // If already downloaded & verified in this session, go straight to install (offload 34MB SHA-256 hash to IO thread)!
            val existing = downloadedApkFile
            if (existing != null && existing.exists() && existing.length() > 1_000_000L) {
                val verifiedCached = withContext(Dispatchers.IO) {
                    rel.sha256.isNotBlank() && sha256Hex(existing).equals(rel.sha256, ignoreCase = true)
                }
                if (verifiedCached) {
                    triggerSystemApkInstall(activityOrContext, existing)
                    return
                }
            }

            if (!rel.apkUrl.startsWith("https://", ignoreCase = true)) {
                _state.update { it.copy(errorText = "Небезопасный адрес обновления (требуется HTTPS).") }
                return
            }

            _state.update { it.copy(
                isDownloading = true,
                isInstallingSession = false,
                downloadProgress = 0.02f,
                downloadedMb = 0f,
                totalMb = if (rel.apkSizeBytes > 0L) rel.apkSizeBytes / (1024f * 1024f) else 34f,
                errorText = "",
                statusNotice = "Автообновление до v${rel.versionName}…"
            ) }

            val resultFile = withContext(Dispatchers.IO) {
                val cleanVer = rel.versionName.removeSuffix("-lite").trim()
                val apkName = if (BuildConfig.IS_LITE_EDITION) "LIMIO_Lite_v$cleanVer.apk" else "LIMIO_v$cleanVer.apk"
                val candidateApkUrls = buildCandidateApkUrls(rel)

                var downloadedOk: File? = null
                var lastErr: Throwable? = null

                for (downloadUrl in candidateApkUrls) {
                    currentCoroutineContext().ensureActive()
                    val attempt = runCatching {
                        val updatesDir = File(appContext.cacheDir, "updates").apply { mkdirs() }
                        updatesDir.listFiles()?.forEach { runCatching { it.delete() } }
                        val targetFile = File(updatesDir, apkName)

                        val req = Request.Builder()
                            .url(downloadUrl)
                            .header("User-Agent", LimioNetwork.USER_AGENT)
                            .build()

                        LimioNetwork.executeStreamingCancellable(LimioNetwork.httpsOnlyStreamHttpClient, req) { resp ->
                            if (!resp.isSuccessful) {
                                throw IllegalStateException("HTTP ${resp.code}")
                            }
                            if (!resp.request.url.isHttps) {
                                throw IllegalStateException("Небезопасный редирект обновления (HTTP заблокирован)")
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
                                        currentCoroutineContext().ensureActive()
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
                                            _state.update { it.copy(
                                                downloadProgress = prog,
                                                downloadedMb = downloaded / (1024f * 1024f),
                                                totalMb = if (expectedBytes > 0L) expectedBytes / (1024f * 1024f) else 34f
                                            ) }
                                        }
                                    }
                                    output.flush()
                                }
                            }

                            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                            if (rel.sha256.isBlank() || !actualSha.equals(rel.sha256, ignoreCase = true)) {
                                targetFile.delete()
                                throw IllegalStateException("Контрольная сумма файла не совпала, попробуйте ещё раз.")
                            }
                        }
                        targetFile
                    }.onFailure { err ->
                        if (err is CancellationException) throw err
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
                _state.update { it.copy(
                    isDownloading = false,
                    isInstallingSession = false,
                    errorText = "Не удалось скачать обновление ($msg)"
                ) }
                return
            }

            downloadedApkFile = apk
            _state.update { it.copy(
                isDownloading = false,
                downloadProgress = 1f,
                statusNotice = "Устанавливаем обновление v${rel.versionName}…"
            ) }

            triggerSystemApkInstall(activityOrContext, apk)
        } catch (ce: CancellationException) {
            _state.update { it.copy(isDownloading = false, isInstallingSession = false) }
            throw ce
        } finally {
            installFlowInFlight.set(false)
        }
    }

    suspend fun resumePendingInstallIfPermitted(activityContext: Context) {
        if (!installFlowInFlight.compareAndSet(false, true)) return
        try {
            val cur = _state.value
            val apk = downloadedApkFile
            if (cur.awaitingInstallPermission && apk != null && apk.exists() && canInstallPackages(activityContext)) {
                _state.update { it.copy(awaitingInstallPermission = false, errorText = "") }
                installViaPackageInstallerSession(activityContext, apk)
            }
        } finally {
            installFlowInFlight.set(false)
        }
    }

    private suspend fun triggerSystemApkInstall(context: Context, apkFile: File) {
        try {
            if (!canInstallPackages(context)) {
                _state.update { it.copy(
                    awaitingInstallPermission = true,
                    isInstallingSession = false,
                    statusNotice = "Разрешите автообновление для LIMIO один раз и нажмите «Назад» на пульте."
                ) }
                val launchedPerm = try {
                    withContext(Dispatchers.Main) {
                        val permIntent = Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${appContext.packageName}")
                        ).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(permIntent)
                    }
                    true
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    false
                }
                if (!launchedPerm) {
                    _state.update { it.copy(awaitingInstallPermission = false) }
                    installViaPackageInstallerSession(context, apkFile)
                }
                return
            }
            installViaPackageInstallerSession(context, apkFile)
        } catch (ce: CancellationException) {
            _state.update { it.copy(isDownloading = false, isInstallingSession = false) }
            throw ce
        }
    }

    private suspend fun installViaPackageInstallerSession(context: Context, apkFile: File) {
        val rel = _state.value.availableRelease
        _state.update { it.copy(
            isInstallingSession = true,
            errorText = "",
            statusNotice = "Устанавливаем обновление LIMIO v${rel?.versionName.orEmpty()}…"
        ) }

        val sessionResult = withContext(Dispatchers.IO) {
            runCatching {
                markPendingAutoRelaunch(syncCommit = true)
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
                var committed = false
                try {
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
                        committed = true
                    }
                } finally {
                    if (!committed) {
                        runCatching { installer.abandonSession(sessionId) }
                    }
                }
            }
        }

        val err = sessionResult.exceptionOrNull()
        if (err != null) {
            if (err is CancellationException) throw err
            LimioLogger.warn("OTA", "Session install threw (${err.message}), falling back to legacy installer")
            _state.update { it.copy(isInstallingSession = false) }
            withContext(Dispatchers.Main) {
                launchLegacyPackageInstallerIntent(context, apkFile)
            }
        }
    }

    @android.annotation.SuppressLint("ApplySharedPref")
    private fun markPendingAutoRelaunch(syncCommit: Boolean = true) {
        // Synchronous commit() is required on Dispatchers.IO before PackageInstaller.Session.commit()
        // because SIGKILL happens immediately; fallback/main-thread callers use async apply() to avoid ANR.
        val editor = appContext.getSharedPreferences(OTA_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_RELAUNCH_UNTIL_MS, System.currentTimeMillis() + 180_000L)
        if (syncCommit) editor.commit() else editor.apply()
    }

    private fun canInstallPackages(context: Context): Boolean =
        runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)

    internal fun launchLegacyPackageInstallerIntent(context: Context, apkFile: File) {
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
            val pm = context.packageManager
            @Suppress("DEPRECATION")
            val systemOnlyMatches = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    installIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_SYSTEM_ONLY.toLong())
                )
            } else {
                pm.queryIntentActivities(installIntent, PackageManager.MATCH_SYSTEM_ONLY)
            }
            @Suppress("DEPRECATION")
            val candidates = systemOnlyMatches.ifEmpty {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(installIntent, PackageManager.ResolveInfoFlags.of(0L))
                } else {
                    pm.queryIntentActivities(installIntent, 0)
                }
            }
            val trustedPkg = candidates.firstOrNull { ri ->
                val appInfo = ri.activityInfo?.applicationInfo ?: return@firstOrNull false
                (appInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
            }?.activityInfo?.packageName
            if (trustedPkg.isNullOrBlank()) {
                throw SecurityException("Системный установщик пакетов не найден")
            }
            markPendingAutoRelaunch(syncCommit = false)
            installIntent.setPackage(trustedPkg)
            context.startActivity(installIntent)
            LimioLogger.info("OTA", "Launched fallback Android PackageInstaller ($trustedPkg) for ${apkFile.name}")
        }.onFailure { err ->
            LimioLogger.error("OTA", "Failed to launch installer: ${err.message}", err)
            _state.update { it.copy(
                isInstallingSession = false,
                errorText = "Не удалось открыть системный установщик: ${err.message}"
            ) }
        }
    }

    internal fun parseVersionManifest(raw: String): RemoteReleaseInfo? = runCatching {
        val obj = JSONObject(raw)
        val code = obj.optInt("versionCode", 0)
        val name = obj.optCleanString("versionName")
        val url = obj.optCleanString("apkUrl")
        val sha = obj.optCleanString("sha256").lowercase(Locale.ROOT)
        if (code <= 0 || name.isEmpty() || !url.startsWith("https://", ignoreCase = true) ||
            !Regex("[0-9a-f]{64}").matches(sha)
        ) {
            return null
        }
        val size = obj.optLong("apkSizeBytes", 0L)
        val mandatory = obj.optBoolean("mandatory", false)
        val notesArr = obj.optJSONArray("changelog")
        val notes = buildList {
            if (notesArr != null) {
                for (i in 0 until notesArr.length()) {
                    val line = notesArr.optCleanString(i)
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
