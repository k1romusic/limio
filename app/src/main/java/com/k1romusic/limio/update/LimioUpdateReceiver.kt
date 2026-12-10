package com.k1romusic.limio.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.k1romusic.limio.BuildConfig
import com.k1romusic.limio.MainActivity
import com.k1romusic.limio.util.LimioLogger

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
                                confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(confirmIntent)
                            }.onFailure { err ->
                                LimioLogger.error("OTA", "Failed to start confirmation activity: ${err.message}", err)
                                LimioUpdateManager.onSessionInstallFailed(context, err.message.orEmpty())
                            }
                        } else {
                            LimioUpdateManager.onSessionInstallFailed(context, "Missing confirmation intent")
                        }
                    }

                    PackageInstaller.STATUS_SUCCESS -> {
                        LimioLogger.info("OTA", "Silent OTA self-update committed successfully!")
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

                LimioLogger.info(
                    "OTA",
                    "Package replaced -> now running LIMIO v${LimioUpdateManager.installedVersionName(context)} (code=${LimioUpdateManager.installedVersionCode(context)})"
                )

                if (System.currentTimeMillis() <= relaunchUntil) {
                    runCatching {
                        val launch = Intent(context, MainActivity::class.java).apply {
                            addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or
                                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                            )
                        }
                        context.startActivity(launch)
                        LimioLogger.info("OTA", "Auto-relaunched MainActivity after OTA self-update")
                    }.onFailure { err ->
                        LimioLogger.warn("OTA", "Auto-relaunch skipped by OS policy: ${err.message}")
                    }
                }
            }
        }
    }
}
