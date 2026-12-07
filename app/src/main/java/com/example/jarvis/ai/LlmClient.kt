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
import com.example.jarvis.security.NetworkPermit
import com.example.jarvis.security.NetworkSecurityGateway
import com.example.jarvis.core.CoordinatorAuthority

data class LlmMessage(
    val role: String,
    val content: String,
    val outboundClass: com.example.jarvis.security.OutboundDataClass = com.example.jarvis.security.OutboundDataClass.LOCAL_ONLY
)

enum class CloudModel { GEMINI, GROQ, GPT }

class LlmClient(context: Context, private val networkGateway: NetworkSecurityGateway) {
    private val settings = ModelSettingsStore(context)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .addInterceptor(networkGateway.interceptor(logDecision = false))
        .addNetworkInterceptor(networkGateway.interceptor())
        .build()

    fun isPaidEnabled(): Boolean = settings.snapshot().paidEnabled

    /** Store provider credentials encrypted by Android Keystore. Never expose key values to UI diagnostics. */
    fun saveOpenAiKey(value: String) {
        settings.setApiKey(value)
        settings.setPaidEnabled(value.isNotBlank())
    }

    fun saveGeminiKey(value: String) {
        settings.setGeminiApiKey(value)
    }

    fun saveGroqKey(value: String) {
        settings.setGroqApiKey(value)
    }

    fun providerConfigurationStatus(): String = configurationStatus()

    fun enabledCloudModels(): List<CloudModel> {
        val state = settings.snapshot()
        return buildList {
            if (state.geminiEnabled && state.geminiApiKey.isNotBlank()) add(CloudModel.GEMINI)
            if (state.groqEnabled && state.groqApiKey.isNotBlank()) add(CloudModel.GROQ)
            if (state.paidEnabled && state.apiKey.isNotBlank()) add(CloudModel.GPT)
        }
    }

    suspend fun ask(model: CloudModel, messages: List<LlmMessage>, taskId: String, moduleId: String, authority: CoordinatorAuthority): String =
        withContext(Dispatchers.IO) {
            require(messages.isNotEmpty()) { "Список сообщений пуст" }
            val permit = networkGateway.coordinatorCloudPermit(hostFor(model), taskId, moduleId, authority)
            askWithPermit(model, messages, permit)
        }

    private fun askWithPermit(model: CloudModel, messages: List<LlmMessage>, permit: NetworkPermit): String {
        val allowedClasses = when (permit.purpose) {
            com.example.jarvis.security.NetworkPurpose.CLOUD_INFERENCE -> setOf(
                com.example.jarvis.security.OutboundDataClass.SYSTEM_INSTRUCTION,
                com.example.jarvis.security.OutboundDataClass.TASK_TEXT
            )
            com.example.jarvis.security.NetworkPurpose.API_DIAGNOSTIC -> setOf(
                com.example.jarvis.security.OutboundDataClass.SYSTEM_INSTRUCTION,
                com.example.jarvis.security.OutboundDataClass.DIAGNOSTIC_TEXT
            )
            com.example.jarvis.security.NetworkPurpose.MODEL_DOWNLOAD -> emptySet()
        }
        if (messages.isEmpty() || messages.any { it.outboundClass !in allowedClasses }) {
            throw SecurityException("Облачный запрос содержит данные, не разрешённые для этого сетевого назначения.")
        }
        val state = settings.snapshot()
        return when (model) {
            CloudModel.GEMINI -> {
                if (!state.geminiEnabled || state.geminiApiKey.isBlank()) throw IOException("Gemini выключена или не настроена.")
                requestGemini(state.geminiApiKey, messages, permit)
            }
            CloudModel.GROQ -> {
                if (!state.groqEnabled || state.groqApiKey.isBlank()) throw IOException("Groq выключен или не настроен.")
                requestChatCompletion(state.groqApiKey, messages, "https://api.groq.com/openai/v1/chat/completions", "openai/gpt-oss-120b", permit)
            }
            CloudModel.GPT -> {
                if (!state.paidEnabled || state.apiKey.isBlank()) throw IOException("OpenAI выключен или не настроен.")
                requestChatCompletion(state.apiKey, messages, permit = permit)
            }
        }
    }

    private fun hostFor(model: CloudModel): String = when (model) {
        CloudModel.GEMINI -> "generativelanguage.googleapis.com"
        CloudModel.GROQ -> "api.groq.com"
        CloudModel.GPT -> "api.openai.com"
    }
    private fun requestChatCompletion(apiKey: String, messages: List<LlmMessage>, endpoint: String = "https://api.openai.com/v1/chat/completions", model: String = "gpt-4.1-mini", permit: NetworkPermit): String {
        val messageArray = JSONArray()
        messages.forEach { message ->
            messageArray.put(JSONObject().put("role", message.role).put("content", message.content))
        }
        val requestJson = JSONObject()
            .put("model", model)
            .put("messages", messageArray)
            .put("temperature", 0.7)

        val request = Request.Builder()
            .url(endpoint)
            .post(requestJson.toString().toRequestBody(jsonMediaType))
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .tag(NetworkPermit::class.java, permit)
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

    private fun requestGemini(apiKey: String, messages: List<LlmMessage>, permit: NetworkPermit): String {
        val systemText = messages.filter { it.role == "system" }.joinToString("\n") { it.content }
        val contents = JSONArray()
        messages.filter { it.role != "system" }.forEach { message ->
            contents.put(JSONObject().put("role", if (message.role == "assistant") "model" else "user")
                .put("parts", JSONArray().put(JSONObject().put("text", message.content))))
        }
        if (contents.length() == 0) throw IOException("Для Gemini нет пользовательского сообщения.")
        val payload = JSONObject().put("contents", contents)
            .put("generationConfig", JSONObject().put("temperature", 0.3).put("maxOutputTokens", 2048))
        if (systemText.isNotBlank()) payload.put("systemInstruction", JSONObject()
            .put("parts", JSONArray().put(JSONObject().put("text", systemText))))
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("x-goog-api-key", apiKey)
            .header("Content-Type", "application/json")
            .tag(NetworkPermit::class.java, permit).build()
        return client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = try { JSONObject(body).optJSONObject("error")?.optString("message") } catch (_: Exception) { null }
                throw IOException(detail?.takeIf { it.isNotBlank() } ?: ("Ошибка Gemini API: HTTP " + response.code))
            }
            val parts = JSONObject(body).optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts") ?: throw IOException("Gemini не вернула текст.")
            val answer = buildString { for (i in 0 until parts.length()) append(parts.optJSONObject(i)?.optString("text").orEmpty()) }.trim()
            if (answer.isBlank()) throw IOException("Gemini вернула пустой ответ.")
            answer
        }
    }
    /** Legacy unscoped API retained for source compatibility; fail closed. */
    @Deprecated("Use the coordinator-authorized ask overload.")
    suspend fun ask(systemPrompt: String, userPrompt: String): String =
        throw SecurityException("Облачный запрос без разрешения координатора запрещён.")

    @Deprecated("Use the coordinator-authorized ask overload.")
    suspend fun askJson(systemPrompt: String, userPrompt: String): JSONObject =
        throw SecurityException("Облачный запрос без разрешения координатора запрещён.")

    fun configurationStatus(): String {
        val state = settings.snapshot()
        return listOf(
            "Gemini: " + (if (state.geminiEnabled) "включена" else "выключена") +
                "; ключ: " + state.geminiKeyStatus,
            "Groq: " + (if (state.groqEnabled) "включён" else "выключен") +
                "; ключ: " + state.groqKeyStatus,
            "GPT: " + (if (state.paidEnabled) "включён вручную" else "выключен") +
                "; ключ: " + state.openAiKeyStatus,
            "Ключи не выводятся в отчёт; хранение — Android Keystore.",
            "Автоматическая передача архива, Room и истории запрещена."
        ).joinToString("\n")
    }

    fun performanceSummary(): String =
        "Скорость Gemma E2B/E4B и облачных моделей будет указана после реальных замеров."

    suspend fun testConnection(): String = withContext(Dispatchers.IO) {
        val enabled = enabledCloudModels()
        if (enabled.isEmpty()) {
            "Нет включённых и настроенных облачных моделей. Сетевые запросы не выполнялись."
        } else enabled.map { model ->
            try {
                val permit = networkGateway.diagnosticPermit(hostFor(model))
                val answer = askWithPermit(model, listOf(LlmMessage("user", "Ответьте только словом OK.", com.example.jarvis.security.OutboundDataClass.DIAGNOSTIC_TEXT)), permit)
                model.name + ": доступна (ответ: " + answer.take(30) + ")"
            } catch (error: Exception) {
                model.name + ": ошибка — " + (error.message?.take(160) ?: error.javaClass.simpleName)
            }
        }.joinToString("\n")
    }

    fun shutdown() {
        client.dispatcher.cancelAll()
        client.connectionPool.evictAll()
    }
}
