
package com.example.jarvis.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

sealed class ApkInstallResult {

    data object Started : ApkInstallResult()

    data object PermissionRequired : ApkInstallResult()

    data class Failed(
        val reason: String
    ) : ApkInstallResult()
}

class ApkInstaller(
    context: Context
) {

    private val appContext = context.applicationContext

    private val authority: String
        get() = "${appContext.packageName}.fileprovider"

    fun canInstallPackages(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return true
        }

        return try {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            appContext.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun install(
        apkFile: File
    ): ApkInstallResult {

        if (!apkFile.exists() || !apkFile.isFile) {
            return ApkInstallResult.Failed(
                "APK-файл не найден"
            )
        }

        if (apkFile.length() <= 0L) {
            return ApkInstallResult.Failed(
                "APK-файл пуст"
            )
        }

        if (!canInstallPackages()) {
            return ApkInstallResult.PermissionRequired
        }

        return try {
            val apkUri = FileProvider.getUriForFile(
                appContext,
                authority,
                apkFile
            )

            val intent = Intent(
                Intent.ACTION_VIEW
            ).apply {
                setDataAndType(
                    apkUri,
                    "application/vnd.android.package-archive"
                )

                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            appContext.startActivity(intent)

            ApkInstallResult.Started

        } catch (error: Exception) {
            ApkInstallResult.Failed(
                error.message ?: "Не удалось открыть системный установщик"
            )
        }
    }
}
