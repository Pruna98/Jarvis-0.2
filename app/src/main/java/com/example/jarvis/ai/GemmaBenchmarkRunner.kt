package com.example.jarvis.ai

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock

data class GemmaBenchmarkResult(
    val variant: GemmaVariant,
    val elapsedMs: Long?,
    val availableRamBeforeMb: Long,
    val availableRamAfterMb: Long,
    val answer: String?,
    val failure: String?
)

class GemmaBenchmarkRunner(
    context: Context,
    private val engine: GemmaLocalModelEngine
) {
    private val appContext = context.applicationContext

    suspend fun run(
        prompt: String,
        onModelStarted: (GemmaVariant) -> Unit = {}
    ): List<GemmaBenchmarkResult> {
        return listOf(GemmaVariant.E2B, GemmaVariant.E4B).map { variant ->
            onModelStarted(variant)
            val before = availableRamMb()
            val started = SystemClock.elapsedRealtime()
            val answer = engine.generateWithVariant(variant, prompt)
            val elapsed = SystemClock.elapsedRealtime() - started
            val after = availableRamMb()
            val failure = if (answer.isNullOrBlank()) engine.lastFailure() ?: "Модель не вернула ответ." else null
            GemmaBenchmarkResult(
                variant = variant,
                elapsedMs = if (answer.isNullOrBlank()) null else elapsed,
                availableRamBeforeMb = before,
                availableRamAfterMb = after,
                answer = answer,
                failure = failure
            )
        }
    }

    private fun availableRamMb(): Long {
        val manager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        return memory.availMem / (1024L * 1024L)
    }

    companion object {
        val DEFAULT_TEST_PROMPT = """
            Ты — локальный координатор личного ИИ-агента. Спланируй автономную работу на следующие 24 часа.
            Условия: интернет может полностью пропасть; личные файлы и архивы нельзя отправлять в облако;
            телефон имеет ограниченные RAM, заряд и тепловой запас; действия с данными и приложениями требуют
            подтверждения, кроме заранее разрешённых безопасных действий.
            Составь конкретный план: разбей задачу на этапы, расставь приоритеты, укажи зависимости,
            оцени риски, предложи офлайн-резерв, определи когда выбрать компактную или более мощную модель,
            объясни что делать при нехватке памяти или низком заряде. Отдели известные факты от допущений.
            Не придумывай показатели телефона, время, состояние сети или успешность действий.
            В конце дай краткий контрольный список и перечисли данные, которых не хватает для точного плана.
        """.trimIndent()
    }
}
