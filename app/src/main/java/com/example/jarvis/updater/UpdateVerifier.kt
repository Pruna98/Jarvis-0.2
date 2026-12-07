
package com.example.jarvis.updater

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

data class ApkVerificationResult(
    val valid: Boolean,
    val message: String,
    val packageName: String? = null,
    val versionName: String? = null,
    val versionCode: Long? = null,
    val sha256: String? = null
)

class UpdateVerifier(
    private val context: Context
) {

    fun verify(
        apkFile: File,
        expectedPackageName: String,
        expectedSha256: String,
        expectedCertificateSha256: String,
        minimumVersionCode: Long = 1L
    ): ApkVerificationResult {

        if (!apkFile.exists() || !apkFile.isFile) {
            return failure("APK-файл не найден")
        }

        if (apkFile.length() <= 0L) {
            return failure("APK-файл пуст")
        }

        if (expectedPackageName.isBlank()) {
            return failure("Не указан ожидаемый package name")
        }

        if (expectedSha256.isBlank()) {
            return failure("Не указана ожидаемая SHA-256 контрольная сумма")
        }

        if (expectedCertificateSha256.isBlank()) {
            return failure("Не указан ожидаемый сертификат подписи")
        }

        val actualSha256 = try {
            calculateSha256(apkFile)
        } catch (error: Exception) {
            return failure(
                "Не удалось вычислить SHA-256: ${error.message}"
            )
        }

        if (!actualSha256.equals(
                normalizeFingerprint(expectedSha256),
                ignoreCase = true
            )
        ) {
            return failure("SHA-256 APK не совпадает с ожидаемой")
        }

        val packageInfo = readPackageInfo(apkFile)
            ?: return failure("Android не смог прочитать структуру APK")

        val actualPackageName = packageInfo.packageName

        if (actualPackageName != expectedPackageName) {
            return failure("Идентификатор приложения не совпадает")
        }

        val versionCode = PackageInfoCompat.getLongVersionCode(packageInfo)

        if (versionCode < minimumVersionCode) {
            return failure("Версия APK ниже разрешённой")
        }

        val actualCertificate = try {
            getCertificateFingerprint(packageInfo)
        } catch (error: Exception) {
            return failure(
                "Не удалось проверить сертификат: ${error.message}"
            )
        } ?: return failure("APK не содержит доступной цифровой подписи")

        if (!actualCertificate.equals(
                normalizeFingerprint(expectedCertificateSha256),
                ignoreCase = true
            )
        ) {
            return failure(
                "Сертификат APK не совпадает с доверенным сертификатом"
            )
        }

        return ApkVerificationResult(
            valid = true,
            message = "APK прошёл проверки целостности и подписи",
            packageName = actualPackageName,
            versionName = packageInfo.versionName,
            versionCode = versionCode,
            sha256 = actualSha256
        )
    }

    private fun readPackageInfo(
        apkFile: File
    ): PackageInfo? {

        val packageManager = context.packageManager

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManager.PackageInfoFlags.of(
                    PackageManager.GET_SIGNING_CERTIFICATES.toLong()
                )
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManager.GET_SIGNING_CERTIFICATES
            )
        }
    }

    private fun getCertificateFingerprint(
        packageInfo: PackageInfo
    ): String? {

        val signatures = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        ) {
            packageInfo.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            packageInfo.signatures
        }

        val certificate = signatures?.firstOrNull()?.toByteArray()
            ?: return null

        return MessageDigest.getInstance("SHA-256")
            .digest(certificate)
            .joinToString("") {
                "%02X".format(it)
            }
    }

    private fun calculateSha256(
        file: File
    ): String {

        val digest = MessageDigest.getInstance("SHA-256")

        FileInputStream(file).use { input ->
            val buffer = ByteArray(8192)

            while (true) {
                val count = input.read(buffer)
                if (count < 0) break

                digest.update(buffer, 0, count)
            }
        }

        return digest.digest().joinToString("") {
            "%02X".format(it)
        }
    }

    private fun normalizeFingerprint(
        fingerprint: String
    ): String {
        return fingerprint
            .replace(":", "")
            .replace(" ", "")
            .trim()
            .uppercase()
    }

    private fun failure(
        message: String
    ): ApkVerificationResult {
        return ApkVerificationResult(
            valid = false,
            message = message
        )
    }
}
