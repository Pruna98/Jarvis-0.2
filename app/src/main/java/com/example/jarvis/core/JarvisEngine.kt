
package com.example.jarvis.core

import com.example.jarvis.JarvisAccessibilityService
import com.example.jarvis.ai.LlmClient
import com.example.jarvis.ai.LlmMessage
import com.example.jarvis.ai.LocalModelEngine
import com.example.jarvis.apps.AppAccessRepository
import com.example.jarvis.database.JarvisRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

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

    companion object {
        private const val MAX_PATCH_JSON_LENGTH = 50_000
        private const val MAX_PATCH_FILES = 30
        private const val MAX_PATCH_CONTENT_LENGTH = 20_000
    }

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
                generateAiResponse()
            }
        }

        repository.rememberInteraction("assistant", response)

        JarvisEngineResponse(response)
    }

    private suspend fun generateAiResponse(): String {

        val history = repository.getRecentInteractions(20)

        val messages = mutableListOf<LlmMessage>()

        messages.add(
            LlmMessage(
                role = "system",
                content = """
                    Ты — JarvisAgent, персональный ИИ-помощник.

                    Отвечай на русском языке, если пользователь
                    не просит другой язык.

                    Будь точным, полезным и честным.

                    Не утверждай, что выполнил действие на устройстве,
                    если оно фактически не было выполнено.

                    Не запрашивай пароли, секретные ключи
                    и коды подтверждения.

                    Не выполняй опасные действия
                    без явного согласия пользователя.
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

        return try {
            llmClient.ask(messages)
        } catch (exception: Exception) {

            if (localModel.isReady()) {
                localModel.generate(
                    history.lastOrNull {
                        it.role == "user"
                    }?.content.orEmpty()
                ) ?: "Не удалось получить ответ от подключённой модели."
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

                val service = JarvisAccessibilityService.instance
                    ?: return@withContext "Служба специальных возможностей не запущена."

                if (service.openApp(action.packageName)) {
                    "Приложение открыто."
                } else {
                    "Не удалось открыть приложение. Возможно, оно не установлено или не имеет главного экрана."
                }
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

                if (
                    action.name.isBlank() ||
                    action.name.length > 100 ||
                    action.description.length > 1000 ||
                    action.prompt.isBlank() ||
                    action.prompt.length > 10000
                ) {
                    return@withContext "Данные навыка некорректны или превышают допустимый размер."
                }

                repository.addSkill(
                    name = action.name.trim(),
                    description = action.description.trim(),
                    prompt = action.prompt.trim(),
                    enabled = false
                )

                "Навык «${action.name}» сохранён и отключён. Его можно проверить и включить отдельно."
            }

            is JarvisAction.PrepareUpgrade -> {

                val validationError = validatePatchFiles(
                    action.patchFilesJson
                )

                if (validationError != null) {
                    return@withContext validationError
                }

                repository.addUpgrade(
                    title = action.title,
                    description = action.description,
                    patchFilesJson = action.patchFilesJson
                )

                "Обновление подготовлено и сохранено как заявка. Файлы приложения не изменялись и APK не устанавливался."
            }
        }
    }

    private fun validatePatchFiles(
        patchFilesJson: String
    ): String? {

        if (patchFilesJson.length > MAX_PATCH_JSON_LENGTH) {
            return "Размер набора патчей превышает допустимый предел."
        }

        val files = try {
            JSONArray(patchFilesJson)
        } catch (_: Exception) {
            return "Некорректный JSON патчей."
        }

        if (files.length() > MAX_PATCH_FILES) {
            return "В одном обновлении допускается не более $MAX_PATCH_FILES файлов."
        }

        for (index in 0 until files.length()) {

            val item = files.optJSONObject(index)
                ?: return "Некорректная запись патча №${index + 1}."

            val path = item.optString("path")
            val content = item.optString("content")

            if (!isSafeRelativePath(path)) {
                return "Недопустимый путь файла: $path"
            }

            if (content.length > MAX_PATCH_CONTENT_LENGTH) {
                return "Содержимое файла слишком большое: $path"
            }

            if (item.length() != 2) {
                return "Патч может содержать только поля path и content."
            }
        }

        return null
    }

    private fun isSafeRelativePath(
        path: String
    ): Boolean {

        if (path.isBlank() || path.length > 240) {
            return false
        }

        if (path.startsWith("/") || path.startsWith("\\")) {
            return false
        }

        if (
            '\\' in path ||
            ':' in path ||
            '\u0000' in path
        ) {
            return false
        }

        val segments = path.split("/")

        if (
            segments.any {
                it.isBlank() ||
                    it == "." ||
                    it == ".."
            }
        ) {
            return false
        }

        val normalized = path.lowercase()

        val forbidden = listOf(
            ".git/",
            "local.properties",
            "keystore",
            ".jks",
            ".keystore",
            "gradle-wrapper.jar"
        )

        return forbidden.none {
            normalized.contains(it)
        }
    }
}
