package com.example.jarvis.ai

import android.app.ActivityManager
import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/**
 * Один владелец LiteRT-LM Engine/Conversation.
 * Модели переключаются последовательно, чтобы не держать E2B и E4B в RAM одновременно.
 */
class GemmaLocalModelEngine(context: Context) : LocalModelEngine {
    private val appContext = context.applicationContext
    private val modelStore = GemmaModelStore(appContext)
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
                output.toString().trim().takeIf { it.isNotBlank() }
            } catch (error: Exception) {
                lastError = error.message ?: error.javaClass.simpleName
                closeCurrent()
                null
            }
        }

    override suspend fun isReady(): Boolean = withContext(dispatcher) {
        val preferred = loadedVariant ?: GemmaVariant.E2B
        modelStore.isInstalled(preferred) || modelStore.isInstalled(GemmaVariant.E2B) ||
            modelStore.isInstalled(GemmaVariant.E4B)
    }

    override suspend fun generate(prompt: String): String? {
        val selected = withContext(dispatcher) {
            val taskText = prompt.substringAfter("ЦЕЛЬ:", prompt).substringBefore("\\nОПЫТ:")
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
        } ?: return null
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

    private fun ensureLoaded(variant: GemmaVariant, file: File) {
        if (loadedVariant == variant && engine != null && conversation != null) return
        closeCurrent()

        val config = EngineConfig(
            modelPath = file.absolutePath,
            backend = Backend.GPU(),
            cacheDir = appContext.cacheDir.absolutePath
        )
        val candidate = Engine(config)
        try {
            candidate.initialize()
            engine = candidate
            conversation = candidate.createConversation()
            loadedVariant = variant
            lastError = null
        } catch (gpuError: Exception) {
            // GPU backend may not be available on a given firmware. Retry once on CPU.
            try {
                val cpuCandidate = Engine(
                    EngineConfig(
                        modelPath = file.absolutePath,
                        backend = Backend.CPU(),
                        cacheDir = appContext.cacheDir.absolutePath
                    )
                )
                cpuCandidate.initialize()
                engine = cpuCandidate
                conversation = cpuCandidate.createConversation()
                loadedVariant = variant
                lastError = "GPU недоступен; используется CPU."
            } catch (cpuError: Exception) {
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
