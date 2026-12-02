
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

    suspend fun handleUserMessage(
        userMessage: String
    ): JarvisEngineResponse = withContext(Dispatchers.IO) {

        val input = userMessage.trim()

        if (input.isBlank()) {
            return@withContext JarvisEngineResponse(
                "Я не получил текст команды."
            )
        }

        repository.rememberInteraction("user", input)

        val lower = input.lowercase()

        val response = when {
            lower == "привет" ||
                lower == "здравствуй" ||
                lower == "здравствуйте" -> {
                "Здравствуйте. Я Джарвис. Готов к работе."
            }

            lower == "кто ты" -> {
                "Я JarvisAgent — персональный ИИ-помощник с локальной памятью и подключаемой языковой моделью."
            }

            lower == "очистить память" -> {
                "Очистка истории требует отдельного подтверждения в интерфейсе. Эта команда пока не выполняет удаление."
            }

            else -> {
                generateAiResponse(input)
            }
        }

        repository.rememberInteraction("assistant", response)

        JarvisEngineResponse(response)
    }

    private suspend fun generateAiResponse(
        userMessage: String
    ): String {

        val history = repository.getRecentInteractions(20)

        val messages = mutableListOf<LlmMessage>()

        messages.add(
            LlmMessage(
                role = "system",
                content = """
                    Ты — JarvisAgent, персональный ИИ-помощник.
                    Отвечай на русском языке, если пользователь не просит другой язык.
                    Будь точным, полезным и честным.
                    Не утверждай, что выполнил действие на устройстве,
                    если оно фактически не было выполнено.
                    Не запрашивай пароли, секретные ключи и коды подтверждения.
                    Не выполняй опасные действия без явного согласия пользователя.
                """.trimIndent()
            )
        )

        history
            .asReversed()
            .forEach { interaction ->
                if (
                    interaction.role == "user" ||
                    interaction.role == "assistant"
                ) {
                    messages.add(
                        LlmMessage(
                            role = interaction.role,
                            content = interaction.content
                        )
                    )
                }
            }

        messages.add(
            LlmMessage(
                role = "user",
                content = userMessage
            )
        )

        return try {
            llmClient.ask(messages)
        } catch (exception: Exception) {
            if (localModel.isReady()) {
                localModel.generate(userMessage)
                    ?: "Не удалось получить ответ от подключённой модели."
            } else {
                "Не удалось подключиться к языковой модели. Проверьте интернет, адрес API и настройки модели."
            }
        }
    }

    suspend fun executeApprovedAction(
        action: JarvisAction
    ): String = withContext(Dispatchers.Main) {

        when (action) {

            is JarvisAction.OpenApp -> {
                if (!appAccessRepository.isPackageAllowed(action.packageName)) {
                    return@withContext "Доступ к этому приложению не разрешён. Сначала разрешите его в настройках доступа Jarvis."
                }

                "Для открытия приложения требуется подключить выполнение через Android PackageManager. Команда пока не выполнена."
            }

            is JarvisAction.TapText -> {
                val service = JarvisAccessibilityService.instance
                    ?: return@withContext "Служба специальных возможностей не запущена."

                if (service.tapText(action.text)) {
                    "Нажатие выполнено."
                } else {
                    "Не удалось найти или нажать указанный текст."
                }
            }

            is JarvisAction.InputText -> {
                val service = JarvisAccessibilityService.instance
                    ?: return@withContext "Служба специальных возможностей не запущена."

                if (service.inputText(action.text)) {
                    "Текст введён."
                } else {
                    "Не удалось ввести текст."
                }
            }

            JarvisAction.Back -> {
                val service = JarvisAccessibilityService.instance
                    ?: return@withContext "Служба специальных возможностей не запущена."

                if (service.performBack()) {
                    "Команда «Назад» выполнена."
                } else {
                    "Не удалось выполнить команду «Назад»."
                }
            }

            JarvisAction.Home -> {
                val service = JarvisAccessibilityService.instance
                    ?: return@withContext "Служба специальных возможностей не запущена."

                if (service.performHome()) {
                    "Переход на главный экран выполнен."
                } else {
                    "Не удалось перейти на главный экран."
                }
            }

            is JarvisAction.SendToDevice -> {
                "Передача на другое устройство пока не подключена к движку. Сначала необходимо установить сопряжение."
            }

            is JarvisAction.CreateSkill -> {
                repository.addSkill(
                    name = action.name,
                    description = action.description,
                    prompt = action.prompt,
                    enabled = false
                )

                "Навык «${action.name}» сохранён и отключён. Его можно проверить и включить отдельно."
            }

            is JarvisAction.PrepareUpgrade -> {
                val json = try {
                    JSONArray(action.patchFilesJson)
                } catch (_: Exception) {
                    return@withContext "Некорректный формат списка файлов обновления."
                }

                if (json.length() > 50) {
                    return@withContext "В одном обновлении допускается не более 50 файлов."
                }

                for (index in 0 until json.length()) {
                    val path = json.optString(index)

                    if (
                        path.isBlank() ||
                        path.startsWith("/") ||
                        path.contains("..") ||
                        path.contains("\\")
                    ) {
                        return@withContext "Обновление содержит недопустимый путь файла."
                    }
                }

                repository.addUpgrade(
                    title = action.title,
                    description = action.description,
                    patchFilesJson = json.toString()
                )

                "Обновление подготовлено и сохранено как заявка. Файлы приложения не изменялись и APK не устанавливался."
            }
        }
    }
}
