package com.example.jarvis.selfdev

import com.example.jarvis.ai.LlmClient
import com.example.jarvis.ai.LocalModelEngine
import com.example.jarvis.ai.QwenLocalModelEngine
import com.example.jarvis.ai.QwenModelStore

/** Единый шлюз к моделям для координатора. Локальная модель — основная. */
interface SelfDevelopmentModelGateway {
    suspend fun generate(systemPrompt: String, userPrompt: String): String?
}

class LocalModelGateway(private val engine: LocalModelEngine) : SelfDevelopmentModelGateway {
    override suspend fun generate(systemPrompt: String, userPrompt: String): String? =
        if (engine.isReady()) engine.generate("$systemPrompt\n\n$userPrompt") else null
}

/**
 * Локальная модель по решению владельца — Qwen3-8B GGUF. Пока файл Qwen не установлен,
 * работает прежняя Gemma; после установки и проверки Qwen становится единственной
 * локальной моделью, и её недоступность не маскируется запасным вариантом.
 */
class QwenPreferredGateway(
    private val qwen: QwenLocalModelEngine,
    private val qwenStore: QwenModelStore,
    private val fallback: LocalModelEngine
) : SelfDevelopmentModelGateway {
    override suspend fun generate(systemPrompt: String, userPrompt: String): String? {
        val prompt = "$systemPrompt\n\n$userPrompt"
        return if (qwenStore.inspect().isVerified) {
            qwen.generate(prompt)
        } else {
            if (fallback.isReady()) fallback.generate(prompt) else null
        }
    }
}

class CloudModelGateway(private val client: LlmClient) : SelfDevelopmentModelGateway {
    override suspend fun generate(systemPrompt: String, userPrompt: String): String? =
        runCatching { client.ask(systemPrompt, userPrompt) }.getOrNull()
}
