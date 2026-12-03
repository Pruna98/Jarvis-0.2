package com.example.jarvis.ai

import android.content.Context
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
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()

    fun isPaidEnabled(): Boolean = settings.snapshot().paidEnabled

    suspend fun ask(messages: List<LlmMessage>): String = withContext(Dispatchers.IO) {
        require(messages.isNotEmpty()) { "Список сообщений пуст" }
        val selection = settings.snapshot()

        if (!selection.paidEnabled) {
            throw IOException("GPT выключен. Включите платный режим в настройках или используйте локальные функции.")
        }
        if (selection.apiKey.isBlank()) {
            throw IOException("Не добавлен API-ключ OpenAI. Откройте настройки моделей и добавьте ключ.")
        }

        requestChatCompletion(selection.apiKey, messages)
    }

    private fun requestChatCompletion(apiKey: String, messages: List<LlmMessage>): String {
        val messageArray = JSONArray()
        messages.forEach { message ->
            messageArray.put(JSONObject().put("role", message.role).put("content", message.content))
        }
        val requestJson = JSONObject()
            .put("model", "gpt-4.1-mini")
            .put("messages", messageArray)
            .put("temperature", 0.7)

        val request = Request.Builder()
            .url("https://api.openai.com/v1/chat/completions")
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
                throw IOException(errorMessage ?: "Ошибка OpenAI API: HTTP ${response.code}")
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
                        val part = value.optJSONObject(i)?.optString("text").orEmpty()
                        if (part.isNotBlank()) append(part)
                    }
                }.trim()
                else -> ""
            }
            if (result.isBlank()) throw IOException("GPT вернул пустой ответ")
            result
        }
    }

    suspend fun ask(systemPrompt: String, userPrompt: String): String =
        ask(listOf(LlmMessage("system", systemPrompt), LlmMessage("user", userPrompt)))

    suspend fun askJson(systemPrompt: String, userPrompt: String): JSONObject {
        val response = ask(systemPrompt, userPrompt)
        val cleaned = response.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        return try { JSONObject(cleaned) } catch (error: Exception) {
            throw IOException("GPT вернул некорректный JSON", error)
        }
    }

    fun configurationStatus(): String {
        val selection = settings.snapshot()
        return buildList {
            add("OpenRouter: полностью удалён.")
            add("GPT API: ${if (selection.paidEnabled) "включён вручную" else "выключен"}")
            add("Ключ OpenAI: ${if (selection.apiKey.isNotBlank()) "сохранён локально (значение скрыто)" else "не добавлен"}")
            add("Личные архивы, история и профиль голоса в GPT не передаются.")
        }.joinToString("\n")
    }

    fun performanceSummary(): String =
        if (isPaidEnabled()) "GPT-4.1 mini: измерение будет доступно после первого запроса."
        else "Облачная модель отключена. Доступны только реализованные локальные функции."

    suspend fun testConnection(): String {
        if (!isPaidEnabled()) return "GPT выключен. Проверка не выполнялась и сетевой запрос не отправлялся."
        return try {
            val answer = ask(
                listOf(
                    LlmMessage("system", "Ответьте только словом OK."),
                    LlmMessage("user", "Проверка соединения.")
                )
            )
            "УСПЕХ: OpenAI API ответил. Модель: GPT-4.1 mini. Ответ: ${answer.take(80)}"
        } catch (error: Exception) {
            "ОШИБКА GPT: ${error.message?.take(350) ?: error.javaClass.simpleName}"
        }
    }

    fun shutdown() {
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
    }
}
