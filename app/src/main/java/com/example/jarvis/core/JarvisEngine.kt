
package com.example.jarvis.core

import com.example.jarvis.ai.LlmClient
import com.example.jarvis.ai.LlmMessage
import com.example.jarvis.ai.LocalModelEngine
import com.example.jarvis.apps.AppAccessRepository
import com.example.jarvis.database.JarvisRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class PendingJarvisAction(
    val id: String,
    val action: JarvisAction,
    val description: String
)

data class JarvisEngineResponse(
    val message: String,
    val pendingActions: List<PendingJarvisAction> = emptyList()
)

class JarvisEngine(
    private val repository: JarvisRepository,
    private val llmClient: LlmClient,
    private val localModel: LocalModelEngine,
    private val appAccessRepository: AppAccessRepository
) {

    private val systemPrompt = """
        Ты — Jarvis, персональный интеллектуальный помощник пользователя.

        Отвечай на русском языке, если пользователь не попросил другой язык.
        Будь точным, полезным и честным.
        Не утверждай, что действие выполнено, если оно не было выполнено.

        Ты можешь предложить безопасные действия:
        OPEN_APP, TAP_TEXT, INPUT_TEXT, BACK, HOME,
        SEND_TO_DEVICE, CREATE_SKILL, PREPARE_UPGRADE.

        Если действие не требуется, верни пустой массив actions.

        Возвращай строго JSON следующего вида:
        {
          "message": "Текст ответа пользователю",
          "actions": []
        }

        Каждый элемент actions должен содержать:
        {
          "type": "OPEN_APP",
          "packageName": "идентификатор приложения"
        }

        Для TAP_TEXT:
        {
          "type": "TAP_TEXT",
          "text": "текст элемента"
        }

        Для INPUT_TEXT:
        {
          "type": "INPUT_TEXT",
          "text": "текст для ввода"
        }

        Для BACK и HOME дополнительных параметров не требуется.

        Для SEND_TO_DEVICE:
        {
          "type": "SEND_TO_DEVICE",
          "deviceId": "идентификатор устройства",
          "message": "сообщение"
        }

        Для CREATE_SKILL:
        {
          "type": "CREATE_SKILL",
          "name": "название навыка",
          "description": "описание",
          "prompt": "инструкция навыка"
        }

        Для PREPARE_UPGRADE:
        {
          "type": "PREPARE_UPGRADE",
          "title": "название обновления",
          "description": "описание обновления",
          "patchFilesJson": "[]"
        }

        Не выдумывай идентификаторы приложений и устройств.
        Не предлагай опасные или скрытые действия.
        Никогда не пытайся обойти разрешения Android.
    """.trimIndent()

    suspend fun handleUserMessage(
        userMessage: String
    ): JarvisEngineResponse = withContext(Dispatchers.IO) {

        val input = userMessage.trim()

        if (input.isBlank()) {
            return@withContext JarvisEngineResponse(
                message = "Напиши или произнеси команду."
            )
        }

        repository.rememberInteraction(
            role = "user",
            content = input
        )

        val history = repository.getRecentInteractions(20)
            .asReversed()
            .map {
                LlmMessage(
                    role = if (it.role == "assistant") "assistant" else "user",
                    content = it.content
                )
            }

        val prompt = buildString {
            appendLine(systemPrompt)
            appendLine()
            appendLine("История разговора:")
            history.forEach {
                appendLine("${it.role}: ${it.content}")
            }
            appendLine()
            appendLine("Последняя команда пользователя:")
            appendLine(input)
        }

        val rawResponse = try {
            if (localModel.isReady()) {
                localModel.generate(prompt)
                    ?.takeIf { it.isNotBlank() }
                    ?: llmClient.ask(
                        listOf(
                            LlmMessage("system", systemPrompt),
                            LlmMessage("user", prompt)
                        )
                    )
            } else {
                llmClient.ask(
                    listOf(
                        LlmMessage("system", systemPrompt),
                        LlmMessage("user", prompt)
                    )
                )
            }
        } catch (error: Exception) {
            val errorMessage = "Не удалось получить ответ ИИ: " +
                (error.message ?: "неизвестная ошибка")

            repository.rememberInteraction(
                role = "assistant",
                content = errorMessage
            )

            return@withContext JarvisEngineResponse(errorMessage)
        }

        val parsed = try {
            parseResponse(rawResponse)
        } catch (_: Exception) {
            JarvisEngineResponse(
                message = rawResponse.trim().take(4000)
            )
        }

        repository.rememberInteraction(
            role = "assistant",
            content = parsed.message
        )

        parsed
    }

    private fun parseResponse(
        raw: String
    ): JarvisEngineResponse {

        val cleaned = raw
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val json = JSONObject(cleaned)
        val message = json.optString(
            "message",
            "Я обработал запрос."
        )

        val actionsJson = json.optJSONArray("actions") ?: JSONArray()
        val pending = mutableListOf<PendingJarvisAction>()

        for (index in 0 until actionsJson.length()) {
            val item = actionsJson.optJSONObject(index) ?: continue
            val action = parseAction(item) ?: continue

            pending += PendingJarvisAction(
                id = "${System.currentTimeMillis()}_$index",
                action = action,
                description = describeAction(action)
            )
        }

        return JarvisEngineResponse(
            message = message,
            pendingActions = pending
        )
    }

    private fun parseAction(
        item: JSONObject
    ): JarvisAction? {

        return when (item.optString("type")) {

            "OPEN_APP" -> {
                val packageName = item.optString("packageName").trim()

                if (
                    packageName.isNotBlank() &&
                    packageName.length <= 255 &&
                    appAccessRepository.isPackageAllowed(packageName)
                ) {
                    JarvisAction.OpenApp(packageName)
                } else {
                    null
                }
            }

            "TAP_TEXT" -> {
                item.optString("text")
                    .takeIf { it.isNotBlank() && it.length <= 200 }
                    ?.let { JarvisAction.TapText(it) }
            }

            "INPUT_TEXT" -> {
                item.optString("text")
                    .takeIf { it.isNotBlank() && it.length <= 2000 }
                    ?.let { JarvisAction.InputText(it) }
            }

            "BACK" -> JarvisAction.Back

            "HOME" -> JarvisAction.Home

            "SEND_TO_DEVICE" -> {
                val deviceId = item.optString("deviceId").trim()
                val message = item.optString("message").trim()

                if (
                    deviceId.isNotBlank() &&
                    deviceId.length <= 200 &&
                    message.isNotBlank() &&
                    message.length <= 2000
                ) {
                    JarvisAction.SendToDevice(deviceId, message)
                } else {
                    null
                }
            }

            "CREATE_SKILL" -> {
                val name = item.optString("name").trim()
                val description = item.optString("description").trim()
                val prompt = item.optString("prompt").trim()

                if (
                    name.isNotBlank() &&
                    name.length <= 100 &&
                    description.length <= 1000 &&
                    prompt.isNotBlank() &&
                    prompt.length <= 10000
                ) {
                    JarvisAction.CreateSkill(
                        name,
                        description,
                        prompt
                    )
                } else {
                    null
                }
            }

            "PREPARE_UPGRADE" -> {
                val title = item.optString("title").trim()
                val description = item.optString("description").trim()
                val patchFilesJson = item.optString(
                    "patchFilesJson",
                    "[]"
                )

                if (
                    title.isNotBlank() &&
                    title.length <= 150 &&
                    description.length <= 2000 &&
                    patchFilesJson.length <= 50000
                ) {
                    JarvisAction.PrepareUpgrade(
                        title,
                        description,
                        patchFilesJson
                    )
                } else {
                    null
                }
            }

            else -> null
        }
    }

    private fun describeAction(action: JarvisAction): String {
        return when (action) {
            is JarvisAction.OpenApp ->
                "Открыть приложение ${action.packageName}"

            is JarvisAction.TapText ->
                "Нажать элемент: ${action.text}"

            is JarvisAction.InputText ->
                "Ввести текст: ${action.text.take(80)}"

            JarvisAction.Back ->
                "Вернуться назад"

            JarvisAction.Home ->
                "Перейти на главный экран"

            is JarvisAction.SendToDevice ->
                "Отправить сообщение на сопряжённое устройство"

            is JarvisAction.CreateSkill ->
                "Подготовить новый навык: ${action.name}"

            is JarvisAction.PrepareUpgrade ->
                "Подготовить обновление: ${action.title}"
        }
    }

    suspend fun executeApprovedAction(
        action: JarvisAction
    ): String = withContext(Dispatchers.IO) {

        when (action) {
            is JarvisAction.CreateSkill -> {
                repository.addSkill(
                    name = action.name,
                    description = action.description,
                    prompt = action.prompt,
                    enabled = false
                )
                "Навык сохранён. Он отключён до отдельного подтверждения."
            }

            is JarvisAction.PrepareUpgrade -> {
                repository.addUpgrade(
                    title = action.title,
                    description = action.description,
                    patchFilesJson = action.patchFilesJson
                )
                "Обновление подготовлено к проверке. Оно не установлено."
            }

            is JarvisAction.OpenApp -> {
                if (!appAccessRepository.isPackageAllowed(action.packageName)) {
                    "Доступ к этому приложению не разрешён."
                } else {
                    "Для открытия приложения требуется подключённый Accessibility Service."
                }
            }

            is JarvisAction.TapText,
            is JarvisAction.InputText,
            JarvisAction.Back,
            JarvisAction.Home -> {
                "Действие ожидает подключения и проверки Accessibility Service."
            }

            is JarvisAction.SendToDevice -> {
                "Передача ожидает подключения сопряжённого устройства."
            }
        }
    }
}
