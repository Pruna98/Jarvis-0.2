package com.example.jarvis.ai

import android.content.Context
import com.example.jarvis.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class LlmMessage(
    val role: String,
    val content: String
)

class LlmClient(context: Context) {
    private val settings = ModelSettingsStore(context)
    private val preferences = context.applicationContext.getSharedPreferences("jarvis_model_performance", Context.MODE_PRIVATE)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()

    private val paidBaseUrl get() = BuildConfig.LLM_BASE_URL.trim().trimEnd('/')
    private val paidApiKey get() = BuildConfig.LLM_API_KEY.trim()
    private val paidModel get() = BuildConfig.LLM_MODEL.trim()
    private val freeApiKey get() = BuildConfig.OPENROUTER_API_KEY.trim()

    suspend fun ask(messages: List<LlmMessage>): String = withContext(Dispatchers.IO) {
        require(messages.isNotEmpty()) { "Список сообщений пуст" }
        val selection = settings.snapshot()

        // Платный маршрут доступен только после отдельного явного включения в настройках.
        if (selection.paidEnabled) {
            require(paidBaseUrl.isNotBlank()) { "Не указан адрес платного LLM API" }
            require(paidApiKey.isNotBlank()) { "Не задан ключ платного LLM API" }
            require(paidModel.isNotBlank()) { "Не задана платная модель LLM" }
            return@withContext requestChatCompletion(paidBaseUrl, paidApiKey, paidModel, messages)
        }

        require(freeApiKey.isNotBlank()) {
            "Не задан OPENROUTER_API_KEY. Добавьте бесплатный ключ OpenRouter в GitHub Secrets. Платная модель не запускалась."
        }

        val models = if (selection.mode == ModelSettingsStore.Mode.FIXED) {
            listOf(selection.fixedModel)
        } else {
            ModelSettingsStore.FREE_MODELS
                .sortedBy { preferences.getLong("latency_${it.id}", -1L).let { latency -> if (latency < 0L) Long.MIN_VALUE else latency } }
                .map { it.id }
        }

        var lastError: Exception? = null
        for (modelId in models) {
            val startedAt = System.nanoTime()
            try {
                val answer = requestChatCompletion(
                    "https://openrouter.ai/api/v1",
                    freeApiKey,
                    modelId,
                    messages
                )
                val elapsedMs = ((System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L)
                val previous = preferences.getLong("latency_${modelId}", -1L)
                val updated = if (previous < 0L) elapsedMs else ((previous * 3L) + elapsedMs) / 4L
                preferences.edit().putLong("latency_${modelId}", updated).apply()
                preferences.edit().putString("last_successful_model", modelId).apply()
                return@withContext answer
            } catch (error: Exception) {
                lastError = error
                if (selection.mode == ModelSettingsStore.Mode.FIXED) break
            }
        }

        val detail = lastError?.message?.take(300) ?: "Все доступные бесплатные модели недоступны"
        throw IOException(
            "Не удалось получить ответ ни от одной выбранной бесплатной модели. Платный переход отключён. Причина: $detail",
            lastError
        )
    }

    private fun requestChatCompletion(
        baseUrl: String,
        apiKey: String,
        modelId: String,
        messages: List<LlmMessage>
    ): String {
        val messageArray = JSONArray()
        messages.forEach { message ->
            messageArray.put(JSONObject().put("role", message.role).put("content", message.content))
        }
        val requestJson = JSONObject()
            .put("model", modelId)
            .put("messages", messageArray)
            .put("temperature", 0.7)

        val request = Request.Builder()
            .url("$baseUrl/chat/completions")
            .post(requestJson.toString().toRequestBody(jsonMediaType))
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .build()

        return client.newCall(request).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val errorMessage = try {
                    JSONObject(responseBody).optJSONObject("error")?.optString("message")
                        ?.takeIf { it.isNotBlank() }
                } catch (_: Exception) { null }
                throw IOException(errorMessage ?: "Ошибка LLM API: HTTP ${response.code}")
            }
            val responseJson = JSONObject(responseBody)
            val choices = responseJson.optJSONArray("choices")
                ?: throw IOException("API не вернул choices")
            if (choices.length() == 0) throw IOException("API вернул пустой список ответов")
            val message = choices.optJSONObject(0)?.optJSONObject("message")
                ?: throw IOException("В ответе отсутствует message")
            val value = message.opt("content")
            val result = when (value) {
                is String -> value.trim()
                is JSONArray -> buildString {
                    for (i in 0 until value.length()) {
                        val text = value.optJSONObject(i)?.optString("text").orEmpty()
                        if (text.isNotBlank()) append(text)
                    }
                }.trim()
                else -> ""
            }
            if (result.isBlank()) throw IOException("ИИ вернул пустой ответ")
            result
        }
    }

    suspend fun ask(systemPrompt: String, userPrompt: String): String =
        ask(listOf(LlmMessage("system", systemPrompt), LlmMessage("user", userPrompt)))

    suspend fun askJson(systemPrompt: String, userPrompt: String): JSONObject {
        val response = ask(systemPrompt, userPrompt)
        val cleaned = response.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        return try { JSONObject(cleaned) } catch (error: Exception) {
            throw IOException("ИИ вернул некорректный JSON", error)
        }
    }

    fun configurationStatus(): String = buildList {
        val selection = settings.snapshot()
        add("Бесплатный OpenRouter API: ${if (freeApiKey.isNotBlank()) "ключ задан (значение скрыто)" else "ключ отсутствует"}")
        add("Режим моделей: ${if (selection.mode == ModelSettingsStore.Mode.AUTO) "автоматический подбор" else "одна модель"}")
        add("Выбранная модель: ${selection.fixedModel}")
        add("Платные запросы: ${if (selection.paidEnabled) "разрешены вручную" else "ОТКЛЮЧЕНЫ"}")
    }.joinToString("\n")

    fun performanceSummary(): String = ModelSettingsStore.FREE_MODELS.joinToString("\n") { model ->
        val ms = preferences.getLong("latency_${model.id}", -1L)
        "- ${model.title}: ${if (ms > 0) "$ms мс (среднее с весом последних ответов)" else "ещё нет измерений"}"
    }

    suspend fun testConnection(): String {
        return try {
            val answer = ask(
                listOf(
                    LlmMessage("system", "Ответьте только словом OK."),
                    LlmMessage("user", "Проверка соединения.")
                )
            )
            val model = preferences.getString("last_successful_model", "бесплатная модель")
            "УСПЕХ: API ответил. Активная модель: $model. Ответ: ${answer.take(80)}"
        } catch (error: Exception) {
            "ОШИБКА LLM: ${error.message?.take(350) ?: error.javaClass.simpleName}"
        }
    }

    fun shutdown() {
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
    }
}
