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
        private const val MAX_PLANNED_ACTIONS = 12
    }

    suspend fun handleUserMessage(userMessage: String): JarvisEngineResponse =
        withContext(Dispatchers.IO) {
            val input = userMessage.trim()
            if (input.isBlank()) return@withContext JarvisEngineResponse("Я не получил текст команды.")

            repository.rememberInteraction("user", input)
            val rating = parseRatingCommand(input)
            if (rating != null) {
                val experiences = repository.getRecentScenarioExperiences(20)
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
            val response = when {
                lower in listOf("привет", "здравствуй", "здравствуйте") ->
                    JarvisEngineResponse("Здравствуйте. Я Джарвис. Готов к работе.")
                lower == "кто ты" ->
                    JarvisEngineResponse("Я JarvisAgent — персональный помощник, который учится на проверенном опыте и ваших предпочтениях.")
                lower == "очистить память" ->
                    JarvisEngineResponse("Очистка истории требует отдельного подтверждения в интерфейсе. Эта команда пока не выполняет удаление.")
                else -> generateAiResponse(input)
            }
            repository.rememberInteraction("assistant", response.message)
            response
        }

    private fun parseRatingCommand(input: String): Int? {
        val match = Regex("^(?:оценка|оцени|rating)\\s+([0-5])(?:\\s+.*)?$", RegexOption.IGNORE_CASE)
            .find(input.trim()) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    private suspend fun generateAiResponse(currentGoal: String): JarvisEngineResponse {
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
            "Лучший подтверждённый сценарий: ${it.summary}. Оценка: ${it.userRating}/5."
        } ?: "Для этой цели нет точно совпадающего подтверждённого сценария."

        val systemPrompt = """
            Вы — Джарвис, персональный действующий ИИ-агент. Всегда обращайтесь к пользователю на «вы» и говорите по-русски.
            Ваша главная задача — достигать целей, а не только разговаривать.
            Проанализируйте цель, доступные возможности Android, опыт пользователя и разумные альтернативы.
            Для каждой нетривиальной цели предложите не менее двух реально отличающихся путей, если они существуют. Не создавайте искусственные альтернативы ради количества.
            Сравнивайте пути по ожидаемому качеству результата, надёжности, времени, числу действий, рискам и предпочтениям пользователя.
            Учитывайте фактическую скорость доступных бесплатных моделей из контекста. Если измерений ещё нет, прямо укажите, что скорость пока неизвестна; не выдумывайте миллисекунды и рейтинги.
            Выбирайте путь по совокупности критериев, а не только по скорости. Объясните преимущества, недостатки и причины выбора.
            Если нашли существенно лучший путь, сначала доведите текущий этап до безопасной точки, затем объясните разницу и спросите, какой путь выбрать.
            Не спрашивайте разрешение на каждый шаг: сформируйте единый сценарий, требующий одного подтверждения перед выполнением.
            Не утверждайте, что действие уже выполнено. После действий результат должен быть отдельно проверен.
            Не обещайте 100% успеха. Не выполняйте платежи, покупки, отправку сообщений, удаление данных, публикации, ввод паролей/кодов и другие чувствительные или необратимые операции.
            Доступные типы действий: open_app(packageName), tap_text(text), input_text(text), back, home.
            Не придумывайте packageName. Если не знаете точный пакет приложения, не создавайте действие open_app.
            Верните только JSON без markdown в формате:
            {"message":"краткий ответ пользователю, выбранный путь и причины выбора","actions":[{"type":"open_app","packageName":"точный.пакет"},{"type":"tap_text","text":"точная надпись"}],"alternatives":["альтернативный путь, его преимущества и недостатки"]}
            Если безопасных исполнимых действий нет, верните пустой массив actions и объясните ограничение.
            Максимум $MAX_PLANNED_ACTIONS действий. Не включайте чувствительные операции.
            В message попросите оценить результат после выполнения командой «Оценка 1» ... «Оценка 5».
        """.trimIndent()

        val context = """
            ЦЕЛЬ: $currentGoal
            ОПЫТ:
            $experienceContext
            $provenContext
            ИЗМЕРЕНИЯ СКОРОСТИ БЕСПЛАТНЫХ МОДЕЛЕЙ:
            ${llmClient.performanceSummary()}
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

        // При ручном включении GPT отправляем только текущую явно сформулированную команду.
        // Личная история, Room, навыки, архивы и контекст прошлых разговоров остаются на устройстве.
        val raw = try {
            if (llmClient.isPaidEnabled()) {
                llmClient.ask(
                    listOf(
                        LlmMessage("system", systemPrompt),
                        LlmMessage("user", currentGoal)
                    )
                )
            } else {
                throw java.io.IOException("Облачный GPT выключен; личные данные остаются локально.")
            }
        } catch (error: Exception) {
            val fallback = if (localModel.isReady()) {
                localModel.generate(currentGoal) ?: "Не удалось получить ответ от языковой модели."
            } else {
                val detail = error.message?.take(350) ?: error.javaClass.simpleName
                "Не удалось связаться с языковой моделью. Причина: $detail. GPT выключен или недоступен. Проверьте локальные функции и настройки подключения. Никакие личные архивы не отправлялись."
            }
            return JarvisEngineResponse(fallback)
        }

        val parsed = parsePlannerResponse(raw)
        val message = parsed.first
        val actions = parsed.second
        val scenarioJson = JSONObject()
            .put("goal", currentGoal)
            .put("assistantPlan", message)
            .put("actions", JSONArray().apply {
                actions.forEach { action -> put(action.description) }
            })
            .toString()

        repository.rememberScenario(
            goalKey = goalKey,
            goal = currentGoal,
            scenarioJson = scenarioJson,
            summary = message.take(1500),
            successful = false,
            resultNote = if (actions.isEmpty()) "План предложен; действий для выполнения нет" else "Ожидает подтверждения, выполнения и оценки пользователя"
        )
        return JarvisEngineResponse(message, actions)
    }

    private fun parsePlannerResponse(raw: String): Pair<String, List<PendingJarvisAction>> {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val json = try {
            JSONObject(cleaned)
        } catch (_: Exception) {
            return raw to emptyList()
        }
        val message = json.optString("message").ifBlank { "План подготовлен." }
        val array = json.optJSONArray("actions") ?: JSONArray()
        val actions = mutableListOf<PendingJarvisAction>()
        for (index in 0 until minOf(array.length(), MAX_PLANNED_ACTIONS)) {
            val item = array.optJSONObject(index) ?: continue
            val type = item.optString("type").lowercase(Locale.ROOT)
            val action: JarvisAction = when (type) {
                "open_app" -> {
                    val packageName = item.optString("packageName").trim()
                    if (!packageName.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+"))) continue
                    JarvisAction.OpenApp(packageName)
                }
                "tap_text" -> {
                    val text = item.optString("text").trim()
                    if (text.isBlank() || text.length > 200) continue
                    JarvisAction.TapText(text)
                }
                "input_text" -> {
                    val text = item.optString("text")
                    if (text.isBlank() || text.length > 1000) continue
                    JarvisAction.InputText(text)
                }
                "back" -> JarvisAction.Back
                "home" -> JarvisAction.Home
                else -> continue
            }
            val description = when (action) {
                is JarvisAction.OpenApp -> "Открыть приложение ${action.packageName}"
                is JarvisAction.TapText -> "Нажать элемент «${action.text}»"
                is JarvisAction.InputText -> "Ввести текст: «${action.text}»"
                JarvisAction.Back -> "Перейти назад"
                JarvisAction.Home -> "Перейти на главный экран"
                else -> "Действие"
            }
            actions.add(PendingJarvisAction("plan_$index", action, description))
        }
        val alternatives = json.optJSONArray("alternatives")
        val finalMessage = if (alternatives != null && alternatives.length() > 0) {
            message + "\\n\\nЯ также рассмотрел альтернативы: " +
                (0 until alternatives.length()).mapNotNull { alternatives.optString(it).takeIf(String::isNotBlank) }.joinToString("; ") +
                ". Если альтернативный путь заметно лучше, я сначала завершу текущий безопасный этап и уточню у вас, стоит ли переключиться."
        } else message
        return finalMessage to actions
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
                    val ok = service.performHome()
                    if (ok) "Переход на главный экран выполнен." else "Не удалось перейти на главный экран."
                }
                is JarvisAction.SendToDevice ->
                    "Передача на другое устройство пока не подключена к движку."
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
        if ('\\' in path || ':' in path || '\u0000' in path) return false
        val segments = path.split("/")
        if (segments.any { it.isBlank() || it == "." || it == ".." || it.equals(".git", true) }) return false
        val normalized = path.lowercase(Locale.ROOT)
        val forbidden = listOf("local.properties", "keystore", ".jks", ".keystore", "gradle-wrapper.jar")
        return forbidden.none { normalized.contains(it) }
    }
}
