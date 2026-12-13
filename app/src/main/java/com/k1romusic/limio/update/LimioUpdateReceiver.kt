package com.k1romusic.limio.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.k1romusic.limio.MainActivity
import com.k1romusic.limio.R
import com.k1romusic.limio.util.LimioLogger
import java.io.File

/**
 * Handles silent PackageInstaller session callbacks (Android 12–15 USER_ACTION_NOT_REQUIRED,
 * with automatic 1-click confirmation fallback when OS returns STATUS_PENDING_USER_ACTION)
 * and automatically relaunches MainActivity right after an in-app OTA update completes.
 */
class LimioUpdateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return

        when (action) {
            LimioUpdateManager.ACTION_OTA_INSTALL_STATUS -> {
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()

                when (status) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        @Suppress("DEPRECATION")
                        val confirmIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                        } else {
                            intent.getParcelableExtra(Intent.EXTRA_INTENT)
                        }
                        if (confirmIntent != null) {
                            LimioLogger.info("OTA", "OS requested confirmation dialog (STATUS_PENDING_USER_ACTION), launching prompt")
                            runCatching {
                                // Sanitize nested EXTRA_INTENT per Google android-intent-security (prevent selector / URI grant redirection)
                                confirmIntent.selector = null
                                confirmIntent.removeFlags(
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                                        Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                                )
                                val resolvedAppInfo = (
                                    confirmIntent.resolveActivityInfo(context.packageManager, PackageManager.MATCH_SYSTEM_ONLY)
                                        ?: confirmIntent.resolveActivityInfo(context.packageManager, 0)
                                    )?.applicationInfo
                                val isTrustedSystemInstaller = resolvedAppInfo != null && (
                                    (resolvedAppInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                                )
                                if (!isTrustedSystemInstaller) {
                                    throw SecurityException("Rejected non-system confirmation activity: ${resolvedAppInfo?.packageName}")
                                }
                                confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(confirmIntent)
                            }.onFailure { err ->
                                LimioLogger.error("OTA", "Failed to start confirmation activity: ${err.message}", err)
                                if (err is SecurityException) {
                                    LimioUpdateManager.onSessionInstallTerminalError(err.message.orEmpty())
                                } else {
                                    LimioUpdateManager.onSessionInstallFailed(context, err.message.orEmpty())
                                }
                            }
                        } else {
                            LimioUpdateManager.onSessionInstallTerminalError("Missing confirmation intent")
                        }
                    }

                    PackageInstaller.STATUS_SUCCESS -> {
                        LimioLogger.info("OTA", "Silent OTA self-update committed successfully!")
                    }

                    PackageInstaller.STATUS_FAILURE_ABORTED -> {
                        LimioLogger.info("OTA", "User cancelled OTA install")
                        LimioUpdateManager.onSessionInstallAborted(context)
                    }

                    PackageInstaller.STATUS_FAILURE_CONFLICT,
                    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE,
                    PackageInstaller.STATUS_FAILURE_STORAGE -> {
                        LimioLogger.warn("OTA", "Terminal PackageInstaller status=$status msg=$msg")
                        LimioUpdateManager.onSessionInstallTerminalError(msg.ifBlank { "Код $status" })
                    }

                    else -> {
                        LimioLogger.warn("OTA", "PackageInstaller session status=$status msg=$msg")
                        LimioUpdateManager.onSessionInstallFailed(context, msg.ifBlank { "Код $status" })
                    }
                }
            }

            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val prefs = context.getSharedPreferences(LimioUpdateManager.OTA_PREFS_NAME, Context.MODE_PRIVATE)
                val relaunchUntil = prefs.getLong(LimioUpdateManager.KEY_RELAUNCH_UNTIL_MS, 0L)
                prefs.edit().remove(LimioUpdateManager.KEY_RELAUNCH_UNTIL_MS).apply()

                // Purge downloaded ~36 MB OTA APK from cacheDir/updates right after package replacement succeeds!
                runCatching {
                    File(context.cacheDir, "updates").listFiles()?.forEach { it.delete() }
                }

                val verName = LimioUpdateManager.installedVersionName(context)
                val verCode = LimioUpdateManager.installedVersionCode(context)
                LimioLogger.info(
                    "OTA",
                    "Package replaced -> now running LIMIO v$verName (code=$verCode)"
                )

                if (System.currentTimeMillis() <= relaunchUntil) {
                    val launch = Intent(context, MainActivity::class.java).apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                        )
                    }
                    // Fallback notification for strict Android 14/15 BAL ROMs; auto-cancelled immediately in MainActivity.onResume()!
                    postRelaunchFallbackNotification(context, launch, verName)
                    runCatching {
                        context.startActivity(launch)
                        LimioLogger.info("OTA", "Auto-relaunched MainActivity after OTA self-update")
                    }.onFailure { err ->
                        LimioLogger.warn("OTA", "Auto-relaunch skipped by OS policy: ${err.message}")
                    }
                }
            }
        }
    }

    private fun postRelaunchFallbackNotification(context: Context, launchIntent: Intent, versionName: String) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channelId = "limio_ota_updates"
            val channel = NotificationChannel(
                channelId,
                "Обновления LIMIO",
                NotificationManager.IMPORTANCE_HIGH
            )
            nm.createNotificationChannel(channel)
            val pi = PendingIntent.getActivity(
                context,
                LimioUpdateManager.OTA_RELAUNCH_NOTIFICATION_ID,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle("LIMIO обновлён до v$versionName")
                .setContentText("Нажмите, чтобы открыть обновлённое приложение")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            nm.notify(LimioUpdateManager.OTA_RELAUNCH_NOTIFICATION_ID, notification)
        }
    }
}
