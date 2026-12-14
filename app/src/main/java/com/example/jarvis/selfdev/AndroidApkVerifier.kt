package com.example.jarvis.selfdev

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/**
 * Проверка собранного APK средствами Android: пакет, подпись (сертификат),
 * версия и целостность. Совпадение требует отпечатка release-сертификата владельца.
 */
class AndroidApkVerifier(
    context: Context,
    private val expectedSignerSha256: String,
    private val expectedPackageName: String = "com.example.jarvis"
) : ApkVerifierGateway {

    private val appContext = context.applicationContext

    override suspend fun verify(apkFile: File, installedVersionCode: Int): ApkArtifact? {
        if (!apkFile.isFile || apkFile.length() == 0L) return null
        val sha256 = PatchValidator.sha256OfFile(apkFile) ?: return null

        @Suppress("DEPRECATION")
        val info: PackageInfo = appContext.packageManager.getPackageArchiveInfo(
            apkFile.absolutePath,
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        ) ?: return null
        if (info.packageName != expectedPackageName) return null

        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION") info.versionCode.toLong()
        }

        val signerSha256 = signerFingerprint(info) ?: return null
        val signatureMatches = normalizeFingerprint(signerSha256)
            .equals(normalizeFingerprint(expectedSignerSha256), ignoreCase = true)
        val verified = signatureMatches && versionCode > installedVersionCode

        return ApkArtifact(
            path = apkFile.absolutePath,
            versionCode = versionCode.toInt(),
            versionName = info.versionName.orEmpty(),
            sha256 = sha256,
            signerSha256 = signerSha256,
            signatureMatchesInstalled = signatureMatches,
            verified = verified
        )
    }

    private fun signerFingerprint(info: PackageInfo): String? {
        val signatureBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.firstOrNull()?.toByteArray()
        }
        if (signatureBytes == null) return null
        return MessageDigest.getInstance("SHA-256").digest(signatureBytes)
            .joinToString(":") { "%02X".format(it) }
    }

    companion object {
        fun normalizeFingerprint(value: String): String = value.replace(":", "").replace(" ", "").trim()
    }
}
