package com.example.jarvis.ai

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import com.example.jarvis.security.NetworkPermit
import com.example.jarvis.security.NetworkSecurityGateway

enum class GemmaVariant(
    val title: String,
    val fileName: String,
    val downloadUrl: String,
    val expectedBytes: Long,
    val sha256: String
) {
    E2B(
        "Gemma 4 E2B",
        "gemma-4-E2B-it.litertlm",
        "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/b3ca0d2f076785a8f4b2219ddbd2bdb99954eae1/gemma-4-E2B-it.litertlm",
        2_588_147_712L,
        "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"
    ),
    E4B(
        "Gemma 4 E4B",
        "gemma-4-E4B-it.litertlm",
        "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/e79300008823ca2174e612d698f8795cc8a014b6/gemma-4-E4B-it.litertlm",
        3_659_530_240L,
        "0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0"
    )
}

data class GemmaFileInspection(
    val path: String,
    val exists: Boolean,
    val actualBytes: Long,
    val expectedBytes: Long,
    val markerExists: Boolean,
    val markerMatches: Boolean
) {
    val isVerified: Boolean
        get() = exists && actualBytes == expectedBytes && markerExists && markerMatches
}

/**
 * Загружает модели отдельно от APK. Каждая загрузка проверяется по размеру и SHA-256.
 * Частичный файл никогда не считается установленной моделью.
 */
class GemmaModelStore(context: Context, private val networkGateway: NetworkSecurityGateway) {
    private val appContext = context.applicationContext
    private val modelDir = File(appContext.filesDir, "models").apply { mkdirs() }
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .addInterceptor(networkGateway.interceptor(logDecision = false))
        .addNetworkInterceptor(networkGateway.interceptor())
        .build()

    fun modelFile(variant: GemmaVariant): File = File(modelDir, variant.fileName)

    fun inspect(variant: GemmaVariant): GemmaFileInspection {
        val file = modelFile(variant)
        val marker = File(modelDir, variant.fileName + ".verified")
        val markerText = try {
            if (marker.isFile) marker.readText().trim() else ""
        } catch (_: Exception) {
            ""
        }
        return GemmaFileInspection(
            path = file.absolutePath,
            exists = file.isFile,
            actualBytes = if (file.isFile) file.length() else 0L,
            expectedBytes = variant.expectedBytes,
            markerExists = marker.isFile,
            markerMatches = markerText.equals(variant.sha256, ignoreCase = true)
        )
    }

    fun isInstalled(variant: GemmaVariant): Boolean = inspect(variant).isVerified

    fun availableBytes(): Long = StatFs(modelDir.absolutePath).availableBytes

    suspend fun download(
        variant: GemmaVariant,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> }
    ): File = withContext(Dispatchers.IO) {
        val target = modelFile(variant)
        if (isInstalled(variant)) return@withContext target

        val available = availableBytes()
        if (available < variant.expectedBytes + 256L * 1024L * 1024L) {
            throw IllegalStateException("Недостаточно свободного места для ${variant.title}. Нужно около ${variant.expectedBytes / (1024L * 1024L * 1024L)} ГБ и дополнительное место для проверки файла.")
        }

        val partial = File(modelDir, variant.fileName + ".part")
        partial.delete()
        val permit = networkGateway.userInitiatedModelDownloadPermit(variant.downloadUrl)
        val request = Request.Builder().url(variant.downloadUrl).get()
            .tag(NetworkPermit::class.java, permit).build()
        val downloadContext = currentCoroutineContext()
        try {
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("Сервер модели ответил HTTP ${response.code}")
            val body = response.body ?: throw IllegalStateException("Сервер не передал файл модели")
            val contentLength = body.contentLength()
            if (contentLength > variant.expectedBytes) {
                throw SecurityException("Сервер передал размер больше ожидаемого для ${variant.title}.")
            }
            val total = contentLength.takeIf { it > 0L } ?: variant.expectedBytes
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            var lastReported = 0L
            body.byteStream().use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        downloadContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (downloaded > variant.expectedBytes - count) {
                            throw SecurityException("Загрузка превышает ожидаемый размер модели; передача остановлена.")
                        }
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        downloaded += count
                        if (downloaded - lastReported >= 16L * 1024L * 1024L || downloaded == total) {
                            onProgress(downloaded, total)
                            lastReported = downloaded
                        }
                    }
                    output.fd.sync()
                }
            }

            if (downloaded != variant.expectedBytes) {
                partial.delete()
                throw IllegalStateException("Размер модели не совпадает с ожидаемым: получено $downloaded байт.")
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (!actualHash.equals(variant.sha256, ignoreCase = true)) {
                partial.delete()
                throw SecurityException("Проверка SHA-256 не пройдена. Файл модели удалён.")
            }
            if (target.exists() && !target.delete()) {
                partial.delete()
                throw IllegalStateException("Не удалось заменить старый файл модели.")
            }
            if (!partial.renameTo(target)) {
                partial.delete()
                throw IllegalStateException("Не удалось сохранить проверенную модель.")
            }
            File(modelDir, variant.fileName + ".verified").writeText(variant.sha256)
        }
        } catch (error: Throwable) {
            partial.delete()
            throw error
        }
        target
    }

    fun delete(variant: GemmaVariant): Boolean {
        val file = modelFile(variant)
        val removed = !file.exists() || file.delete()
        File(modelDir, variant.fileName + ".verified").delete()
        return removed
    }
}
