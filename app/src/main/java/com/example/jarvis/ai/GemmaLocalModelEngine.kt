package com.example.jarvis.ai

import android.app.ActivityManager
import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import java.io.File
import com.example.jarvis.security.NetworkSecurityGateway
import java.util.concurrent.Executors

/**
 * Один владелец LiteRT-LM Engine/Conversation.
 * Модели переключаются последовательно, чтобы не держать E2B и E4B в RAM одновременно.
 */
class GemmaLocalModelEngine(context: Context, networkGateway: NetworkSecurityGateway) : LocalModelEngine {
    private val appContext = context.applicationContext
    private val modelStore = GemmaModelStore(appContext, networkGateway)
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "jarvis-litert-owner").apply { priority = Thread.NORM_PRIORITY }
    }
    private val dispatcher = executor.asCoroutineDispatcher()

    private var engine: Engine? = null
    private var conversation: com.google.ai.edge.litertlm.Conversation? = null
    private var loadedVariant: GemmaVariant? = null
    private var lastError: String? = null

    suspend fun isInstalled(variant: GemmaVariant): Boolean =
        withContext(dispatcher) { modelStore.isInstalled(variant) }

    suspend fun status(variant: GemmaVariant): String = withContext(dispatcher) {
        when {
            loadedVariant == variant && engine != null -> "Загружена в память"
            modelStore.isInstalled(variant) -> "Установлена · готова к загрузке"
            else -> "Не загружена"
        }
    }

    suspend fun diagnosticStatus(variant: GemmaVariant): String = withContext(dispatcher) {
        val file = modelStore.inspect(variant)
        val runtimeState = if (loadedVariant == variant && engine != null && conversation != null) {
            "движок загружен"
        } else {
            "движок не загружен"
        }
        val fileState = when {
            file.isVerified -> "файл установлен и проверен"
            !file.exists -> "файл отсутствует"
            !file.markerExists -> "нет маркера проверки SHA-256"
            !file.markerMatches -> "маркер SHA-256 не совпадает"
            file.actualBytes != file.expectedBytes -> "неверный размер файла"
            else -> "неизвестное состояние файла"
        }
        "${variant.title}: $fileState; $runtimeState; ${file.actualBytes}/${file.expectedBytes} байт; путь: ${file.path}"
    }

    suspend fun generateWithVariant(variant: GemmaVariant, prompt: String): String? =
        withContext(dispatcher) {
            if (prompt.isBlank()) return@withContext null
            val file = modelStore.modelFile(variant)
            if (!modelStore.isInstalled(variant)) {
                lastError = "Файл ${variant.title} ещё не загружен."
                return@withContext null
            }
            if (variant == GemmaVariant.E4B && loadedVariant != null && loadedVariant != variant) closeCurrent()
            if (variant == GemmaVariant.E4B && !hasMemoryHeadroom()) {
                lastError = "Для безопасной загрузки E4B сейчас недостаточно свободной оперативной памяти."
                return@withContext null
            }
            try {
                ensureLoaded(variant, file)
                val activeConversation = conversation ?: return@withContext null
                val output = StringBuilder()
                activeConversation.sendMessageAsync(prompt).collect { message ->
                    output.append(message.toString())
                }
                output.toString().trim().takeIf { it.isNotBlank() } ?: run {
                    lastError = "LiteRT-LM завершил генерацию без текстового ответа."
                    null
                }
            } catch (error: CancellationException) {
                // Stop native generation before propagating coroutine cancellation.
                try { conversation?.cancelProcess() } catch (_: Exception) {}
                throw error
            } catch (error: Exception) {
                lastError = error.message ?: error.javaClass.simpleName
                closeCurrent()
                null
            }
        }

    override suspend fun isReady(): Boolean = withContext(dispatcher) {
        val ready = modelStore.isInstalled(GemmaVariant.E2B) ||
            (modelStore.isInstalled(GemmaVariant.E4B) && hasMemoryHeadroom())
        if (!ready) lastError = "Ни одна локальная модель Gemma не установлена и не готова к запуску."
        ready
    }

    override suspend fun generate(prompt: String): String? {
        val selected = withContext(dispatcher) {
            val taskText = prompt.substringAfter("ЦЕЛЬ:", prompt).substringBefore("\nОПЫТ:")
            val complexity = taskText.length > 900 ||
                listOf("сравни", "проанализируй", "спланируй", "архитектур", "ошибк", "код", "несколько этапов")
                    .any { taskText.contains(it, ignoreCase = true) }
            if (complexity && modelStore.isInstalled(GemmaVariant.E4B)) {
                if (loadedVariant != null && loadedVariant != GemmaVariant.E4B) closeCurrent()
                if (hasMemoryHeadroom()) return@withContext GemmaVariant.E4B
            }
            if (modelStore.isInstalled(GemmaVariant.E2B)) {
                GemmaVariant.E2B
            } else if (modelStore.isInstalled(GemmaVariant.E4B) && hasMemoryHeadroom()) {
                GemmaVariant.E4B
            } else null
        }
        if (selected == null) {
            withContext(dispatcher) {
                lastError = "Файлы Gemma E2B и E4B отсутствуют либо E4B недоступна из-за нехватки свободной RAM. Загрузите E2B в разделе Статистика."
            }
            return null
        }
        return generateWithVariant(selected, prompt)
    }

    suspend fun lastFailure(): String? = withContext(dispatcher) { lastError }

    private fun hasMemoryHeadroom(): Boolean {
        val manager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        // E4B официально требует устройство с 12 ГБ RAM; оставляем запас системе и UI.
        return memory.availMem >= 4L * 1024L * 1024L * 1024L && !memory.lowMemory
    }

    private fun hasCpuMemoryHeadroom(variant: GemmaVariant): Boolean {
        val manager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        // Google reports about 1.7 GB peak CPU RAM for E2B and 3.3 GB for E4B.
        // Keep additional headroom for Android, the app and native runtime buffers.
        val requiredBytes = if (variant == GemmaVariant.E4B) 5L else 3L
        return memory.availMem >= requiredBytes * 1024L * 1024L * 1024L && !memory.lowMemory
    }

    private fun ensureLoaded(variant: GemmaVariant, file: File) {
        if (loadedVariant == variant && engine != null && conversation != null) return
        closeCurrent()

        val config = EngineConfig(
            modelPath = file.absolutePath,
            backend = Backend.GPU(),
            cacheDir = appContext.cacheDir.absolutePath
        )
        val gpuCandidate = Engine(config)
        var gpuInitialized = false
        try {
            gpuCandidate.initialize()
            gpuInitialized = true
            val gpuConversation = gpuCandidate.createConversation()
            engine = gpuCandidate
            conversation = gpuConversation
            loadedVariant = variant
            lastError = null
        } catch (gpuError: Exception) {
            if (gpuInitialized) {
                try { gpuCandidate.close() } catch (_: Exception) {}
            }
            // GPU backend may not be available on a given firmware. Retry once on CPU.
            if (!hasCpuMemoryHeadroom(variant)) {
                lastError = "GPU недоступен; запуск ${variant.title} на CPU отменён из-за недостаточного запаса RAM."
                throw IllegalStateException(lastError!!)
            }
            val cpuCandidate = Engine(
                EngineConfig(
                    modelPath = file.absolutePath,
                    backend = Backend.CPU(),
                    cacheDir = appContext.cacheDir.absolutePath
                )
            )
            var cpuInitialized = false
            try {
                cpuCandidate.initialize()
                cpuInitialized = true
                val cpuConversation = cpuCandidate.createConversation()
                engine = cpuCandidate
                conversation = cpuConversation
                loadedVariant = variant
                lastError = "GPU недоступен; используется CPU."
            } catch (cpuError: Exception) {
                if (cpuInitialized) {
                    try { cpuCandidate.close() } catch (_: Exception) {}
                }
                lastError = "GPU: ${gpuError.message}; CPU: ${cpuError.message}"
                throw cpuError
            }
        }
    }

    private fun closeCurrent() {
        try { conversation?.close() } catch (_: Exception) {}
        conversation = null
        try { engine?.close() } catch (_: Exception) {}
        engine = null
        loadedVariant = null
    }

    override fun shutdown() {
        try {
            executor.submit { closeCurrent() }
            executor.shutdown()
        } catch (_: Exception) {
        }
    }
}
