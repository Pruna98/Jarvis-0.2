
package com.example.jarvis.ai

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

class LlmClient {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()

    private val baseUrl: String
        get() = BuildConfig.LLM_BASE_URL.trim().trimEnd('/')

    private val apiKey: String
        get() = BuildConfig.LLM_API_KEY.trim()

    private val model: String
        get() = BuildConfig.LLM_MODEL.trim()

    suspend fun ask(
        messages: List<LlmMessage>
    ): String = withContext(Dispatchers.IO) {

        require(baseUrl.isNotBlank()) {
            "Не указан адрес LLM API"
        }

        require(model.isNotBlank()) {
            "Не указана модель LLM. Проверьте LLM_MODEL в настройках сборки."
        }

        require(apiKey.isNotBlank()) {
            "Не задан ключ LLM_API_KEY. Добавьте ключ провайдера в GitHub Secrets и пересоберите APK."
        }

        require(messages.isNotEmpty()) {
            "Список сообщений пуст"
        }

        val messageArray = JSONArray()

        messages.forEach { message ->
            messageArray.put(
                JSONObject()
                    .put("role", message.role)
                    .put("content", message.content)
            )
        }

        val requestJson = JSONObject()
            .put("model", model)
            .put("messages", messageArray)
            .put("temperature", 0.7)

        val request = Request.Builder()
            .url("$baseUrl/chat/completions")
            .post(
                requestJson.toString().toRequestBody(jsonMediaType)
            )
            .apply {
                if (apiKey.isNotBlank()) {
                    header("Authorization", "Bearer $apiKey")
                }
                header("Content-Type", "application/json")
            }
            .build()

        client.newCall(request).execute().use { response ->

            val responseBody = response.body?.string().orEmpty()

            if (!response.isSuccessful) {
                val errorMessage = try {
                    JSONObject(responseBody)
                        .optJSONObject("error")
                        ?.optString("message")
                        ?.takeIf { it.isNotBlank() }
                } catch (_: Exception) {
                    null
                }

                throw IOException(
                    errorMessage ?: "Ошибка LLM API: HTTP ${response.code}"
                )
            }

            val responseJson = JSONObject(responseBody)

            val choices = responseJson.optJSONArray("choices")
                ?: throw IOException("API не вернул choices")

            if (choices.length() == 0) {
                throw IOException("API вернул пустой список ответов")
            }

            val message = choices
                .optJSONObject(0)
                ?.optJSONObject("message")
                ?: throw IOException("В ответе отсутствует message")

            val content = message.opt("content")

            when (content) {
                is String -> content.trim()

                is JSONArray -> {
                    buildString {
                        for (i in 0 until content.length()) {
                            val item = content.optJSONObject(i)
                            val text = item?.optString("text").orEmpty()
                            if (text.isNotBlank()) {
                                append(text)
                            }
                        }
                    }.trim()
                }

                else -> ""
            }.also { result ->
                if (result.isBlank()) {
                    throw IOException("ИИ вернул пустой ответ")
                }
            }
        }
    }

    suspend fun ask(
        systemPrompt: String,
        userPrompt: String
    ): String {
        return ask(
            listOf(
                LlmMessage("system", systemPrompt),
                LlmMessage("user", userPrompt)
            )
        )
    }

    suspend fun askJson(
        systemPrompt: String,
        userPrompt: String
    ): JSONObject {
        val response = ask(systemPrompt, userPrompt)

        val cleaned = response
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        return try {
            JSONObject(cleaned)
        } catch (error: Exception) {
            throw IOException("ИИ вернул некорректный JSON", error)
        }
    }


    fun configurationStatus(): String = buildList {
        add("Адрес API: ${if (baseUrl.isNotBlank()) "задан" else "ОТСУТСТВУЕТ"}")
        add("Модель: ${if (model.isNotBlank()) model else "ОТСУТСТВУЕТ"}")
        add("Ключ API: ${if (apiKey.isNotBlank()) "задан (значение скрыто)" else "ОТСУТСТВУЕТ"}")
    }.joinToString("\\n")

    suspend fun testConnection(): String {
        if (apiKey.isBlank()) return "ОШИБКА: LLM_API_KEY не попал в APK. Проверьте GitHub Secret и пересоберите приложение."
        if (model.isBlank()) return "ОШИБКА: LLM_MODEL не задан."
        return try {
            val answer = ask(
                listOf(
                    LlmMessage("system", "Ответьте только словом OK."),
                    LlmMessage("user", "Проверка соединения.")
                )
            )
            "УСПЕХ: API ответил. Модель: $model. Ответ: ${answer.take(120)}"
        } catch (error: Exception) {
            val detail = error.message?.take(350) ?: error.javaClass.simpleName
            "ОШИБКА LLM: $detail"
        }
    }

    fun shutdown() {
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
    }
}
