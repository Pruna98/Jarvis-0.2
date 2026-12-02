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
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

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

    suspend fun handleUserMessage(userMessage: String): JarvisEngineResponse =
        withContext(Dispatchers.IO) {
            val input = userMessage.trim()
            if (input.isBlank()) return@withContext JarvisEngineResponse("Я не получил текст команды.")

            repository.rememberInteraction("user", input)
            val rating = parseRatingCommand(input)
            if (rating != null) {
                val experiences = repository.getRecentScenarioExperiences(10)
                val latest = experiences.firstOrNull { it.userRating == 0 }
                if (latest == null) {
                    val answer = "Пока нет сценария, ожидающего вашей оценки. Сначала поставьте мне задачу."
                    repository.rememberInteraction("assistant", answer)
                    return@withContext JarvisEngineResponse(answer)
                }
                repository.rateScenarioExperience(
                    id = latest.id,
                    successful = rating >= 4,
                    rating = rating,
                    note = input.substringAfter(' ', "").trim()
                )
                val answer = when {
                    rating >= 4 -> "Благодарю. Сохранил этот сценарий как положительный опыт и учту его при следующих похожих задачах."
                    rating <= 2 -> "Понял. Отметил сценарий как неудачный. Не буду считать его проверенным решением."
                    else -> "Оценку сохранил. Буду учитывать этот опыт, но не считать сценарий полностью проверенным."
                }
                repository.rememberInteraction("assistant", answer)
                return@withContext JarvisEngineResponse(answer)
            }

            val lower = input.lowercase(Locale.ROOT)
            val answer = when {
                lower in listOf("привет", "здравствуй", "здравствуйте") ->
                    "Здравствуйте. Я Джарвис. Готов к работе."
                lower == "кто ты" ->
                    "Я JarvisAgent — персональный помощник, который учится на проверенном опыте и ваших предпочтениях."
                lower == "очистить память" ->
                    "Очистка истории требует отдельного подтверждения в интерфейсе. Эта команда пока не выполняет удаление."
                else -> generateAiResponse(input)
            }
            repository.rememberInteraction("assistant", answer)
            JarvisEngineResponse(answer)
        }

    private fun parseRatingCommand(input: String): Int? {
        val match = Regex("^(?:оценка|оцени|rating)\\s+([0-5])(?:\\s+.*)?$", RegexOption.IGNORE_CASE)
            .find(input.trim()) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    private suspend fun generateAiResponse(currentGoal: String): String {
        val history = repository.getRecentInteractions(20)
        val experiences = repository.getRecentScenarioExperiences(12)
        val skills = repository.getEnabledSkills()
        val goalKey = normalizeGoal(currentGoal)
        val proven = repository.getBestScenarioForGoal(goalKey)

        val experienceContext = experiences.joinToString("\\n") { item ->
            "- Цель: ${item.goal}; оценка: ${item.userRating}/5; успешность: ${item.successful}; сценарий: ${item.summary}"
        }.ifBlank { "Пока нет накопленного опыта." }
        val skillsContext = skills.joinToString("\\n") { "- ${it.name}: ${it.description}. Инструкция: ${it.prompt}" }
            .ifBlank { "Активных навыков пока нет." }
        val provenContext = proven?.let {
            "Лучший подтверждённый сценарий для похожей цели: ${it.summary}. Оценка пользователя: ${it.userRating}/5."
        } ?: "Для этой цели нет точно совпадающего подтверждённого сценария."

        val systemPrompt = """
            Вы — Джарвис, персональный действующий ИИ-агент пользователя. Всегда обращайтесь к пользователю на «вы» и говорите по-русски.
            Ваша главная задача — достигать целей, а не просто вести беседу.
            Для каждой задачи:
            1. Сформулируйте конечную цель и критерии проверки результата.
            2. Предложите основной сценарий и рассмотрите минимум одну разумную альтернативу, если она существует.
            3. Сравните их по точности достижения цели, надёжности, времени, числу действий и предпочтениям пользователя.
            4. Если альтернатива объективно лучше и меняет путь выполнения, объясните отличие и спросите, какой путь выбрать.
            5. Не прерывайте уже начатую операцию ради альтернативы: сначала доведите текущий этап до безопасной точки.
            6. Никогда не заявляйте, что действие выполнено или проверено, если приложение фактически этого не подтвердило.
            7. Не обещайте 100% успеха. При неопределённости обозначьте её и предложите проверку или уточнение.
            8. Не выполняйте финансовые операции, покупки, отправку сообщений, удаление данных, публикации или другие необратимые/чувствительные действия без отдельного подтверждения.
            Важно: у вас пока нет универсального доступа к управлению всеми приложениями. Не выдумывайте доступные действия. Если выполнить действие технически нельзя из текущих возможностей приложения, прямо скажите об ограничении и подготовьте безопасный план.
            В конце предложите пользователю оценить результат командой «Оценка 1» ... «Оценка 5». При оценке 4–5 сценарий станет положительным опытом; 1–2 — неудачным; 3 — нейтральным.
            Учитывайте подтверждённый опыт и активные навыки, но не копируйте слепо прошлые решения.
        """.trimIndent()

        val context = """
            ТЕКУЩАЯ ЦЕЛЬ: $currentGoal

            ПОДТВЕРЖДЁННЫЙ ОПЫТ:
            $experienceContext

            $provenContext

            АКТИВНЫЕ НАВЫКИ:
            $skillsContext
        """.trimIndent()

        val messages = mutableListOf(
            LlmMessage("system", systemPrompt),
            LlmMessage("system", context)
        )
        history.asReversed().forEach { item ->
            if (item.role == "user" || item.role == "assistant") {
                messages.add(LlmMessage(item.role, item.content))
            }
        }

        val answer = try {
            llmClient.ask(messages)
        } catch (_: Exception) {
            if (localModel.isReady()) {
                localModel.generate(currentGoal) ?: "Не удалось получить ответ от языковой модели."
            } else {
                "Не удалось подключиться к языковой модели. Проверьте интернет, адрес API и настройки модели. Я сохранил ваш запрос, но не буду делать вид, что выполнил задачу."
            }
        }

        val summary = answer.take(1500)
        repository.rememberScenario(
            goalKey = goalKey,
            goal = currentGoal,
            scenarioJson = JSONObject()
                .put("goal", currentGoal)
                .put("assistantPlan", answer)
                .toString(),
            summary = summary,
            successful = false,
            resultNote = "Ожидает проверки и оценки пользователя"
        )
        return answer
    }

    private fun normalizeGoal(value: String): String {
        val normalized = Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFKC)
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return normalized.take(160).ifBlank { "unknown" }
    }

    suspend fun executeApprovedAction(action: JarvisAction): String =
        withContext(Dispatchers.Main) {
            when (action) {
                is JarvisAction.OpenApp -> {
                    if (!appAccessRepository.isPackageAllowed(action.packageName)) {
                        return@withContext "Доступ к этому приложению не разрешён. Сначала разрешите его в настройках доступа Jarvis."
                    }
                    val service = JarvisAccessibilityService.instance
                        ?: return@withContext "Служба специальных возможностей не запущена."
                    if (service.openApp(action.packageName)) "Приложение открыто."
                    else "Не удалось открыть приложение. Возможно, оно не установлено или не имеет главного экрана."
                }
                is JarvisAction.TapText -> {
                    val service = JarvisAccessibilityService.instance
                        ?: return@withContext "Служба специальных возможностей не запущена."
                    if (service.tapText(action.text)) "Нажатие выполнено." else "Не удалось найти или нажать указанный текст."
                }
                is JarvisAction.InputText -> {
                    val service = JarvisAccessibilityService.instance
                        ?: return@withContext "Служба специальных возможностей не запущена."
                    if (service.inputText(action.text)) "Текст введён." else "Не удалось ввести текст."
                }
                JarvisAction.Back -> {
                    val service = JarvisAccessibilityService.instance
                        ?: return@withContext "Служба специальных возможностей не запущена."
                    if (service.performBack()) "Команда «Назад» выполнена." else "Не удалось выполнить команду «Назад»."
                }
                JarvisAction.Home -> {
                    val service = JarvisAccessibilityService.instance
                        ?: return@withContext "Служба специальных возможностей не запущена."
                    if (service.performHome()) "Переход на главный экран выполнен." else "Не удалось перейти на главный экран."
                }
                is JarvisAction.SendToDevice ->
                    "Передача на другое устройство пока не подключена к движку. Сначала необходимо установить сопряжение."
                is JarvisAction.CreateSkill -> {
                    if (action.name.isBlank() || action.name.length > 100 ||
                        action.description.length > 1000 || action.prompt.isBlank() || action.prompt.length > 10000
                    ) return@withContext "Данные навыка некорректны или превышают допустимый размер."
                    repository.addSkill(action.name.trim(), action.description.trim(), action.prompt.trim(), enabled = false)
                    "Навык «${action.name}» сохранён и отключён. Его можно проверить и включить отдельно."
                }
                is JarvisAction.PrepareUpgrade -> {
                    val error = validatePatchFiles(action.patchFilesJson)
                    if (error != null) return@withContext error
                    repository.addUpgrade(action.title, action.description, action.patchFilesJson)
                    "Обновление подготовлено и сохранено как заявка. Файлы приложения не изменялись и APK не устанавливался."
                }
            }
        }

    private fun validatePatchFiles(patchFilesJson: String): String? {
        if (patchFilesJson.length > MAX_PATCH_JSON_LENGTH) return "Размер набора патчей превышает допустимый предел."
        val files = try { JSONArray(patchFilesJson) } catch (_: Exception) {
            return "Некорректный JSON патчей."
        }
        if (files.length() > MAX_PATCH_FILES) return "В одном обновлении допускается не более $MAX_PATCH_FILES файлов."
        for (index in 0 until files.length()) {
            val item = files.optJSONObject(index) ?: return "Некорректная запись патча №${index + 1}."
            val path = item.optString("path")
            val content = item.optString("content")
            if (!isSafeRelativePath(path)) return "Недопустимый путь файла: $path"
            if (content.length > MAX_PATCH_CONTENT_LENGTH) return "Содержимое файла слишком большое: $path"
            if (item.length() != 2) return "Патч может содержать только поля path и content."
        }
        return null
    }

    private fun isSafeRelativePath(path: String): Boolean {
        if (path.isBlank() || path.length > 240 || path.startsWith("/") || path.startsWith("\\")) return false
        if ('\\' in path || ':' in path || '\\u0000' in path) return false
        val segments = path.split("/")
        if (segments.any { it.isBlank() || it == "." || it == ".." || it.equals(".git", true) }) return false
        val normalized = path.lowercase()
        val forbidden = listOf("local.properties", "keystore", ".jks", ".keystore", "gradle-wrapper.jar")
        return forbidden.none { normalized.contains(it) }
    }
}
