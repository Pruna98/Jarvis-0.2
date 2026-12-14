package com.example.jarvis.ai

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Движок локальной модели Qwen3-8B GGUF на llama.cpp JNI (libllama-android.so,
 * собран из app/src/main/cpp/llama_jni.cpp, b6099, arm64-v8a).
 * Если .so отсутствует в сборке, движок честно недоступен — не маскируется.
 */
class QwenLocalModelEngine(context: Context) : LocalModelEngine {

    private val store = QwenModelStore(context.applicationContext)

    val jniAvailable: Boolean = runCatching {
        System.loadLibrary("llama-android")
    }.isSuccess

    @Volatile
    private var nativeHandle: Long = 0L

    @Volatile
    private var lastError: String? = null

    private val loadLock = Any()

    fun diagnostic(): String {
        val inspection = store.inspect()
        return when {
            !inspection.isVerified -> "Qwen3-8B Q4_K_M: файл не установлен или не проверен " +
                "(${inspection.fileBytes}/${QwenModelSpec.EXPECTED_BYTES} байт)"
            !jniAvailable -> "Qwen3-8B Q4_K_M: файл установлен и проверен, но libllama-android.so " +
                "не загрузилась в этой сборке"
            else -> "Qwen3-8B Q4_K_M: файл готов, llama.cpp JNI доступен"
        }
    }

    fun lastError(): String? = lastError

    override suspend fun isReady(): Boolean {
        val ready = store.inspect().isVerified && jniAvailable
        if (!ready) lastError = diagnostic()
        return ready
    }

    private fun ensureLoadedLocked(): Boolean {
        if (nativeHandle != 0L) return true
        val file = store.modelFile()
        val threads = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 8)
        nativeHandle = nativeLoad(file.absolutePath, threads, 2048)
        if (nativeHandle == 0L) {
            lastError = "llama.cpp не смог загрузить GGUF: ${file.absolutePath}"
        }
        return nativeHandle != 0L
    }

    override suspend fun generate(prompt: String): String? {
        if (!jniAvailable || !store.inspect().isVerified) {
            lastError = diagnostic()
            return null
        }
        return withContext(Dispatchers.Default) {
            synchronized(loadLock) {
                if (!ensureLoadedLocked()) return@synchronized null
                val text = nativeGenerate(nativeHandle, prompt, 512)
                if (text == null) {
                    lastError = "llama.cpp: генерация не вернула текста (ошибка загрузки или промпта)"
                } else {
                    lastError = null
                }
                text
            }
        }
    }

    override fun shutdown() {
        synchronized(loadLock) {
            if (nativeHandle != 0L) {
                nativeUnload(nativeHandle)
                nativeHandle = 0L
            }
        }
    }

    private external fun nativeLoad(path: String, threads: Int, nCtx: Int): Long
    private external fun nativeGenerate(handle: Long, prompt: String, maxTokens: Int): String?
    private external fun nativeUnload(handle: Long)
}
