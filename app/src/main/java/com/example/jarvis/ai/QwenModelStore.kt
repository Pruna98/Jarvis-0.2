package com.example.jarvis.ai

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Локальная модель Jarvis 0.5: Qwen3-8B GGUF Q4_K_M (официальный репозиторий
 * Qwen/Qwen3-8B-GGUF). Файл: Qwen3-8B-Q4_K_M.gguf, 5 027 783 488 байт.
 *
 * Загрузка идёт через системный DownloadManager: её выполняет система,
 * поэтому выход из приложения загрузку не прерывает.
 */
object QwenModelSpec {
    const val FILE_NAME = "Qwen3-8B-Q4_K_M.gguf"
    const val PART_NAME = "Qwen3-8B-Q4_K_M.gguf.part"
    const val TITLE = "Qwen3-8B Q4_K_M"
    const val DOWNLOAD_URL =
        "https://huggingface.co/Qwen/Qwen3-8B-GGUF/resolve/main/Qwen3-8B-Q4_K_M.gguf"
    const val EXPECTED_BYTES = 5_027_783_488L
    const val SHA256 = "d98cdcbd03e17ce47681435b5150e34c1417f50b5c0019dd560e4882c5745785"
}

data class QwenInspection(
    val installed: Boolean,
    val fileBytes: Long,
    val partBytes: Long,
    val markerMatches: Boolean
) {
    val isVerified: Boolean get() = installed && fileBytes == QwenModelSpec.EXPECTED_BYTES && markerMatches
    val isDownloading: Boolean get() = partBytes in 1..<QwenModelSpec.EXPECTED_BYTES && !installed
}

data class QwenDownloadProgress(
    val status: Int,
    val downloadedBytes: Long,
    val totalBytes: Long
) {
    val fraction: Float get() = if (totalBytes > 0) downloadedBytes.toFloat() / totalBytes else 0f
    val isRunning: Boolean get() = status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PAUSED
    val isSuccessful: Boolean get() = status == DownloadManager.STATUS_SUCCESSFUL
    val isFailed: Boolean get() = status == DownloadManager.STATUS_FAILED
}

class QwenModelStore(context: Context) {

    companion object {
        /** Запас поверх размера файла: временная копия при установке съедает место. */
        const val SPACE_MARGIN_BYTES = 512L * 1024 * 1024
    }
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("qwen_model_download", Context.MODE_PRIVATE)
    private val modelDir = File(appContext.filesDir, "models").apply { mkdirs() }

    fun modelFile(): File = File(modelDir, QwenModelSpec.FILE_NAME)

    /** Свободное место рядом с загрузкой; загрузка не стартует без запаса §4.2. */
    fun availableBytes(): Long = runCatching {
        android.os.StatFs(partFile().parentFile?.absolutePath ?: modelDir.absolutePath).availableBytes
    }.getOrDefault(0L)

    fun hasSpaceForDownload(): Boolean =
        availableBytes() >= QwenModelSpec.EXPECTED_BYTES + SPACE_MARGIN_BYTES

    fun freeSpaceText(): String = "свободно %.2f ГБ из нужных %.2f ГБ".format(
        availableBytes() / 1_000_000_000.0,
        QwenModelSpec.EXPECTED_BYTES / 1_000_000_000.0
    )

    fun partFile(): File {
        val external = appContext.getExternalFilesDir("models")
        val dir = (external ?: modelDir).also { it.mkdirs() }
        return File(dir, QwenModelSpec.PART_NAME)
    }

    fun inspect(): QwenInspection {
        val file = modelFile()
        val part = partFile()
        val marker = File(modelDir, QwenModelSpec.FILE_NAME + ".verified")
        val markerText = runCatching { if (marker.isFile) marker.readText().trim() else "" }.getOrDefault("")
        return QwenInspection(
            installed = file.isFile,
            fileBytes = if (file.isFile) file.length() else 0L,
            partBytes = if (part.isFile) part.length() else 0L,
            markerMatches = markerText.equals(QwenModelSpec.SHA256, ignoreCase = true)
        )
    }

    /** Ставит загрузку в системный DownloadManager. Повторный вызов ничего не меняет. */
    fun enqueueDownload(): Long {
        val existing = prefs.getLong("download_id", -1L)
        if (existing > 0 && queryDownload(existing).isRunning) return existing
        val manager = appContext.getSystemService(DownloadManager::class.java)
        val request = DownloadManager.Request(Uri.parse(QwenModelSpec.DOWNLOAD_URL))
            .setTitle("Jarvis: ${QwenModelSpec.TITLE}")
            .setDescription("Локальная модель, загрузка идёт в фоне и не прервётся при закрытии приложения")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedNetworkTypes(DownloadManager.Request.NETWORK_WIFI or DownloadManager.Request.NETWORK_MOBILE)
            .setDestinationInExternalFilesDir(appContext, "models", QwenModelSpec.PART_NAME)
        val id = manager.enqueue(request)
        prefs.edit().putLong("download_id", id).apply()
        return id
    }

    fun queryDownload(downloadId: Long = prefs.getLong("download_id", -1L)): QwenDownloadProgress {
        if (downloadId <= 0) return QwenDownloadProgress(DownloadManager.STATUS_PENDING, 0L, 0L)
        val manager = appContext.getSystemService(DownloadManager::class.java)
        manager.query(DownloadManager.Query().setFilterById(downloadId)).use { cursor ->
            if (!cursor.moveToFirst()) return QwenDownloadProgress(DownloadManager.STATUS_FAILED, 0L, 0L)
            val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val downloaded = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            return QwenDownloadProgress(status, downloaded, total)
        }
    }

    fun cancelDownload() {
        val id = prefs.getLong("download_id", -1L)
        if (id > 0) appContext.getSystemService(DownloadManager::class.java).remove(id)
        prefs.edit().remove("download_id").apply()
    }

    /**
     * Проверяет скачанный файл по размеру и SHA-256 и переносит в внутреннюю папку моделей.
     * Частичный или повреждённый файл моделью не считается.
     */
    suspend fun verifyAndInstall(): Result<String> = withContext(Dispatchers.IO) {
        // UI и WorkManager могут проверять одновременно; файловая блокировка — одна проверка за раз.
        val lockFile = File(modelDir, ".verify.lock")
        lockFile.createNewFile()
        java.io.RandomAccessFile(lockFile, "rw").use { raf ->
            raf.channel.lock().use { verifyAndInstallLocked() }
        }
    }

    private fun verifyAndInstallLocked(): Result<String> {
        val part = partFile()
        if (!part.isFile) return Result.failure(IllegalStateException("Файл загрузки не найден"))
        if (part.length() != QwenModelSpec.EXPECTED_BYTES) {
            return Result.failure(
                IllegalStateException("Размер ${part.length()} не совпадает с ожидаемым ${QwenModelSpec.EXPECTED_BYTES}")
            )
        }
        val digest = MessageDigest.getInstance("SHA-256")
        part.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        // Заголовок GGUF обязателен §4.2: случайный файл нужного размера моделью не станет.
        val magicOk = runCatching {
            part.inputStream().use { input ->
                val header = ByteArray(4)
                input.read(header) == 4 && header.contentEquals(byteArrayOf(0x47, 0x47, 0x55, 0x46)) // "GGUF"
            }
        }.getOrDefault(false)
        if (!magicOk) {
            return Result.failure(IllegalStateException("Файл не является GGUF: нет магического заголовка"))
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actual.equals(QwenModelSpec.SHA256, ignoreCase = true)) {
            return Result.failure(IllegalStateException("SHA-256 не совпадает"))
        }
        val targetTmp = File(modelDir, QwenModelSpec.FILE_NAME + ".installing")
        part.copyTo(targetTmp, overwrite = true)
        if (!targetTmp.renameTo(modelFile())) {
            targetTmp.copyTo(modelFile(), overwrite = true)
            targetTmp.delete()
        }
        File(modelDir, QwenModelSpec.FILE_NAME + ".verified").writeText(actual)
        part.delete()
        return Result.success("Модель Qwen3-8B Q4_K_M установлена и проверена: ${modelFile().absolutePath}")
    }
}
