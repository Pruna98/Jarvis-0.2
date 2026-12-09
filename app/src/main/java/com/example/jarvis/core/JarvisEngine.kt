package com.example.jarvis.core

import com.example.jarvis.JarvisAccessibilityService
import com.example.jarvis.ai.LlmClient
import com.example.jarvis.ai.LlmMessage
import com.example.jarvis.ai.CloudModel
import com.example.jarvis.ai.LocalModelEngine
import com.example.jarvis.development.JarvisDevelopmentQualityGate
import com.example.jarvis.development.PatchCandidate
import com.example.jarvis.development.JarvisAgentRegistry
import com.example.jarvis.learning.InstinctLearningPolicy
import com.example.jarvis.learning.RatedExperience
import com.example.jarvis.apps.AppAccessRepository
import com.example.jarvis.database.JarvisRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

data class PendingJarvisAction(
    val id: String,
    val action: JarvisAction,
    val description: String,
    val originatingTaskId: String
)

data class JarvisEngineResponse(
    val message: String,
    val pendingActions: List<PendingJarvisAction> = emptyList()
)

class JarvisEngine(
    private val authority: CoordinatorAuthority,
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

    suspend fun handleUserMessage(userMessage: String): JarvisEngineResponse = handleMessage(userMessage, allowCloudModels = true)

    /** Voice-derived text is private input and must never be sent to a cloud provider. */
    suspend fun handleVoiceMessage(userMessage: String): JarvisEngineResponse = handleMessage(userMessage, allowCloudModels = false)

    private suspend fun handleMessage(userMessage: String, allowCloudModels: Boolean): JarvisEngineResponse =
        withContext(Dispatchers.IO) {
            val input = userMessage.trim()
            if (input.isBlank()) return@withContext JarvisEngineResponse("Я не получил текст команды.")

            val taskId = java.util.UUID.randomUUID().toString()
            authority.beginTask(taskId)
            try {
                repository.recordAuditEvent(taskId, "task_started", "coordinator", input)
                repository.rememberInteraction("user", input)
                val rating = parseRatingCommand(input)
                if (rating != null) {
                    val experiences = repository.getRecentScenarioExperiences(20)
                    val latest = experiences.firstOrNull { it.userRating == 0 }
                    val answer = if (latest == null) {
                        "Пока нет сценария, ожидающего вашей оценки. Сначала поставьте мне задачу."
                    } else {
                        val feedbackNote = input.substringAfter(' ', "").trim()
                        repository.rateScenarioExperience(
                            id = latest.id,
                            successful = rating >= 4,
                            rating = rating,
                            note = feedbackNote
                        )
                        if (rating >= 4) {
                            val learningSamples = experiences.map { item ->
                                RatedExperience(item.goalKey, item.goal, item.summary, item.userRating, item.successful, item.resultNote)
                            } + RatedExperience(latest.goalKey, latest.goal, latest.summary, rating, true, feedbackNote)
                            InstinctLearningPolicy.propose(learningSamples)?.let { draft ->
                                // Never replace an existing user-created or previously reviewed skill.
                                if (repository.getSkillByName(draft.name) == null) {
                                    repository.addSkill(draft.name, draft.description, draft.prompt, enabled = false)
                                }
                            }
                        }
                        when {
                            rating >= 4 -> "Благодарю. Сохранил этот сценарий как положительный опыт и учту его при следующих похожих задачах."
                            rating <= 2 -> "Понял. Отметил сценарий как неудачный. Не буду считать его проверенным решением."
                            else -> "Оценку сохранил. Буду учитывать этот опыт, но не считать сценарий полностью проверенным."
                        }
                    }
                    repository.rememberInteraction("assistant", answer)
                    repository.recordAuditEvent(taskId, "task_answered", "jarvis", answer, true)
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
                    else -> generateAiResponse(input, taskId, allowCloudModels)
                }
                repository.rememberInteraction("assistant", response.message)
                repository.recordAuditEvent(taskId, "task_answered", "jarvis", response.message, true)
                response
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val detail = error.message ?: error.javaClass.simpleName
                runCatching {
                    repository.recordAuditEvent(taskId, "task_failed", "coordinator", detail, false)
                }
                JarvisEngineResponse("Задача не выполнена. Причина: ${detail.take(240)}")
            } finally {
                authority.revokeTask(taskId)
                runCatching {
                    repository.recordAuditEvent(taskId, "task_closed", "coordinator", "Полномочия задачи отозваны.")
                }
            }
        }

    private fun parseRatingCommand(input: String): Int? {
        val match = Regex("^(?:оценка|оцени|rating)\\s+([0-5])(?:\\s+.*)?$", RegexOption.IGNORE_CASE)
            .find(input.trim()) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    private suspend fun generateAiResponse(currentGoal: String, taskId: String, allowCloudModels: Boolean): JarvisEngineResponse {
        val experiences = repository.getRecentScenarioExperiences(12)
        val skills = repository.getEnabledSkills()
        val goalKey = normalizeGoal(currentGoal)
        val proven = repository.getBestScenarioForGoal(goalKey)
        val experienceContext = experiences.joinToString("\n") {
            "- Цель: " + it.goal + "; оценка: " + it.userRating + "/5; успешность: " + it.successful + "; сценарий: " + it.summary
        }.ifBlank { "Пока нет накопленного опыта." }
        val skillsContext = skills.joinToString("\n") { "- " + it.name + ": " + it.description + ". Инструкция: " + it.prompt }
            .ifBlank { "Активных навыков пока нет." }
        val provenContext = if (proven != null) {
            "Лучший подтверждённый сценарий: " + proven.summary + ". Оценка: " + proven.userRating + "/5."
        } else "Для этой цели нет точно совпадающего подтверждённого сценария."

        val systemPrompt = """
            Вы — интеллектуальная модель, работающая внутри системы Джарвиса. Главный координатор — отдельный программный компонент приложения; вы не являетесь владельцем полномочий.
            Ваша роль: понимать естественный язык, рассуждать, анализировать, строить планы и предлагать варианты. Координатор сам выбирает модели, проверяет ваши выводы, управляет памятью, доступом к данным, инструментами и выполнением действий.
            У вас нет прямого доступа к Room, архиву, файлам телефона, настройкам Android или инструментам. Не утверждайте, что читали или изменяли данные, если координатор не предоставил результат.
            Всегда отвечайте по-русски и обращайтесь к пользователю на «вы». Точность важнее скорости и уверенного тона.
            Для простых однозначных задач отвечайте сами, без облачных моделей. Не усложняйте простые команды.
            Для сложной задачи оцените, какие внешние модели действительно помогут. Не опрашивайте все модели автоматически.
            Приоритет: локальная Gemma. Если задача требует облачной проверки или локальная модель недоступна, координатор выбирает Gemini, затем Groq. GPT участвует только если пользователь вручную включил его.
            Сопоставляйте аргументы и проверяемость, а не количество совпадающих ответов. Не выдумывайте факты и уверенность.
            Личные файлы и архив доступны только через локального координатора. Если для текущей задачи нужен архивный фрагмент, координатор выбирает минимально необходимую часть; полный архив никогда не передаётся. Передавайте фрагмент только выбранной для задачи включённой модели. Не создавайте отдельный журнал передач.
            Не начинайте фоновые действия на основании догадок о намерениях пользователя. Анализировать и готовить решение можно самостоятельно, но действия на устройстве выполняются только после явной команды пользователя. Любое предложенное действие показывайте пользователю до выполнения; модель не может сама подтвердить своё предложение.
            Не выполняйте платежи, покупки, отправку сообщений, удаление данных, публикации, ввод паролей и кодов.
            Если не знаете точный packageName приложения, не создавайте действие open_app.
            Верните только JSON: {"message":"краткий общий план","subtasks":[{"id":"task_1","description":"конкретная самостоятельная часть работы","dependsOn":[]}],"actions":[],"alternatives":[]}. Если задача простая или её нельзя безопасно разделить, верните пустой массив subtasks. Разделяйте только действительно независимые части; зависимые части указывайте через dependsOn. Не более 8 подзадач. Не включайте в подзадачи действия на устройстве.
            Типы действий: open_app(packageName), tap_text(text), input_text(text), back, home.
            Максимум """ + MAX_PLANNED_ACTIONS + """ действий. При отсутствии безопасных действий верните пустой массив.
        """.trimIndent() + "\n\n" + com.example.jarvis.ai.Ste80WritingGuide.PROMPT
        val localContext = "ЦЕЛЬ: " + currentGoal + "\nОПЫТ: " + experienceContext +
            "\n" + provenContext + "\nАКТИВНЫЕ НАВЫКИ: " + skillsContext +
            "\nФАКТИЧЕСКИЕ ИЗМЕРЕНИЯ: " + llmClient.performanceSummary()
        val localPrompt = systemPrompt + "\n" + localContext + "\nСформируйте план для текущей задачи."

        // Координатор сначала пробует локальную модель. Архив и контекст остаются внутри устройства.
        authority.grantToModule("gemma-local", taskId, setOf(CoordinatorCapability.LOCAL_REASONING))
        val localAnswer = try {
            check(authority.isAllowed("gemma-local", taskId, CoordinatorCapability.LOCAL_REASONING))
            repository.recordAuditEvent(
                taskId, "model_invoked", "gemma-local",
                "Вызов локальной модели; архив и файловая система напрямую не предоставлялись."
            )
            val answer = localModel.generate(localPrompt)
            repository.recordAuditEvent(
                taskId, "model_response_received", "gemma-local",
                "Ответ локальной модели получен: ${answer?.length ?: 0} символов.",
                answer != null
            )
            answer
        } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
            repository.recordAuditEvent(taskId, "model_failed", "gemma-local", error.message ?: error.javaClass.simpleName, false)
            null
        }
        val available = llmClient.enabledCloudModels()
        val selected = if (allowCloudModels) chooseCloudModels(currentGoal, available, localAnswer == null) else emptyList()
        val cloudPrompt = listOf(
            LlmMessage("system", systemPrompt + "\nВерните структурированный JSON-план. Не добавляйте историю или личные сведения.", com.example.jarvis.security.OutboundDataClass.SYSTEM_INSTRUCTION),
            LlmMessage("user", currentGoal, com.example.jarvis.security.OutboundDataClass.TASK_TEXT)
        )
        val attemptedModels = mutableListOf<CloudModel>()
        val cloudErrors = mutableListOf<String>()
        val cloudAnswers = mutableListOf<Pair<CloudModel, String>>()
        // One provider at a time: coordinator chooses the first suitable provider and only
        // falls back when it fails. This avoids duplicate requests and unnecessary API costs.
        val primaryModels = selected.take(1)
        for (model in primaryModels) {
            attemptedModels += model
            val moduleId = "cloud-${model.name.lowercase(Locale.ROOT)}"
            try {
                authority.grantToModule(moduleId, taskId, setOf(CoordinatorCapability.CLOUD_REASONING))
                check(authority.isAllowed(moduleId, taskId, CoordinatorCapability.CLOUD_REASONING))
                repository.recordAuditEvent(
                    taskId, "model_invoked", moduleId,
                    "Отправлена только текущая формулировка задачи; архив и память не передавались."
                )
                val answer = llmClient.ask(model, cloudPrompt, taskId, moduleId, authority)
                if (answer.isBlank()) throw IllegalStateException("Модель вернула пустой ответ.")
                repository.recordAuditEvent(
                    taskId, "model_response_received", moduleId,
                    "Получен ответ облачной модели: ${answer.length} символов.",
                    true
                )
                cloudAnswers.add(model to answer)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val detail = error.message ?: error.javaClass.simpleName
                cloudErrors += model.name + ": " + detail
                repository.recordAuditEvent(taskId, "model_failed", moduleId, detail, false)
            }
        }

        // Remaining enabled providers are tried sequentially only after the selected provider fails.
        // Voice input never reaches this block with allowCloudModels=true.
        if (allowCloudModels && selected.isNotEmpty() && cloudAnswers.isEmpty()) {
            val fallbackCandidates = (selected.drop(1) + available.filterNot { it in selected }).distinct()
            for (model in fallbackCandidates) {
                attemptedModels += model
                val moduleId = "cloud-${model.name.lowercase(Locale.ROOT)}"
                try {
                    authority.grantToModule(moduleId, taskId, setOf(CoordinatorCapability.CLOUD_REASONING))
                    check(authority.isAllowed(moduleId, taskId, CoordinatorCapability.CLOUD_REASONING))
                    repository.recordAuditEvent(
                        taskId, "model_invoked", moduleId,
                        "Резервная попытка: передана только текущая формулировка задачи; архив и память не передавались."
                    )
                    val answer = llmClient.ask(model, cloudPrompt, taskId, moduleId, authority)
                    if (answer.isBlank()) throw IllegalStateException("Модель вернула пустой ответ.")
                    repository.recordAuditEvent(
                        taskId, "model_response_received", moduleId,
                        "Получен ответ резервной облачной модели: ${answer.length} символов.",
                        true
                    )
                    cloudAnswers.add(model to answer)
                    break
                } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                    val detail = error.message ?: error.javaClass.simpleName
                    cloudErrors += model.name + ": " + detail
                    repository.recordAuditEvent(taskId, "model_failed", moduleId, detail, false)
                }
            }
        }

        val cloudFailures = attemptedModels.filter { model -> cloudAnswers.none { it.first == model } }
        val finalRaw = when {
            localAnswer != null && cloudAnswers.isNotEmpty() -> {
                val comparison = buildString {
                    append("ЗАДАЧА: ").append(currentGoal).append("\nЛОКАЛЬНЫЙ ОТВЕТ: ").append(localAnswer)
                    cloudAnswers.forEach { (model, answer) -> append("\nОТВЕТ ").append(model.name).append(": ").append(answer) }
                }
                val judgePrompt = """
                    Вы — координатор и независимый оценщик. Сравните варианты по точности, логике, практической пользе, полноте, рискам и проверяемости.
                    Не голосуйте большинством. Выберите наиболее обоснованный ответ, объедините сильные части, отметьте противоречия и неизвестное.
                    Не считайте утверждения проверенными только потому, что их повторили несколько моделей.
                    Сохраните безопасные действия только если они конкретны и соответствуют разрешённым типам.
                    Верните только JSON с полями message, actions, alternatives.
                """.trimIndent() + "\n" + comparison
                try { localModel.generate(judgePrompt) ?: localAnswer } catch (error: CancellationException) { throw error } catch (_: Exception) { localAnswer }
            }
            localAnswer != null -> localAnswer
            cloudAnswers.isNotEmpty() -> cloudAnswers.first().second
            else -> {
                val cloudReason = when {
                    !allowCloudModels -> "облачные модели намеренно отключены для голосового ввода; требуется установленная локальная Gemma"
                    selected.isEmpty() -> "подходящие облачные модели выключены или не настроены"
                    else -> "облачные модели не ответили: " +
                        (cloudErrors.takeIf { it.isNotEmpty() }?.joinToString("; ")
                            ?: cloudFailures.joinToString(", ") { it.name })
                }
                "Ответ не получен. Локальная модель недоступна. Причина: " + cloudReason + ". Установите Gemma или проверьте настройки облачных моделей."
            }
        }

        repository.recordAuditEvent(taskId, "model_selection", "coordinator", "Выбраны облачные модели: " + attemptedModels.joinToString { it.name } + ". GPT включается только по настройке пользователя.")
        repository.recordAuditEvent(taskId, "planning_completed", "coordinator", "Локальный ответ: ${if (localAnswer != null) "получен" else "недоступен"}; облачных ответов: ${cloudAnswers.size}.", localAnswer != null || cloudAnswers.isNotEmpty())
        val orchestratedRaw = executeDecomposedSubtasks(finalRaw, currentGoal, taskId, available, allowCloudModels)
        val parsed = parsePlannerResponse(orchestratedRaw, taskId)
        val message = parsed.first
        val actions = parsed.second
        repository.recordAuditEvent(
            taskId,
            "plan_parsed",
            "coordinator",
            "План обработан. Предложено действий: ${actions.size}; длина итогового ответа: ${message.length} символов. Содержимое модели в аудит не копировалось.",
            true
        )
        val scenarioJson = JSONObject().put("goal", currentGoal).put("assistantPlan", message)
            .put("actions", JSONArray().apply {
                actions.forEach { pending ->
                    val actionType = when (pending.action) {
                        is JarvisAction.OpenApp -> "OPEN_APP"
                        is JarvisAction.TapText -> "TAP_TEXT"
                        is JarvisAction.InputText -> "INPUT_TEXT"
                        JarvisAction.Back -> "BACK"
                        JarvisAction.Home -> "HOME"
                        is JarvisAction.SendToDevice -> "SEND_TO_DEVICE"
                        is JarvisAction.CreateSkill -> "CREATE_SKILL"
                        is JarvisAction.PrepareUpgrade -> "PREPARE_UPGRADE"
                    }
                    put(actionType)
                }
            }).toString()
        repository.rememberScenario(
            goalKey = goalKey, goal = currentGoal, scenarioJson = scenarioJson,
            summary = message.take(1500), successful = false,
            resultNote = if (actions.isEmpty()) "План предложен; действий для выполнения нет" else "Ожидает выполнения и оценки пользователя"
        )
        return JarvisEngineResponse(message, actions)
    }


    /**
     * Executes only coordinator-approved subtasks. Dependencies are resolved by
     * TaskOrchestrator; independent tasks run concurrently. Models receive only
     * their assigned subtask, never archive or Room contents.
     */
    private suspend fun executeDecomposedSubtasks(
        plannerRaw: String,
        originalGoal: String,
        taskId: String,
        availableModels: List<CloudModel>,
        allowCloudModels: Boolean
    ): String {
        val cleaned = plannerRaw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val plan = try { JSONObject(cleaned) } catch (_: Exception) { return plannerRaw }
        val subtasksJson = plan.optJSONArray("subtasks") ?: return plannerRaw
        if (subtasksJson.length() == 0) return plannerRaw

        val specs = mutableListOf<CoordinatorSubtask>()
        for (i in 0 until minOf(subtasksJson.length(), 8)) {
            val item = subtasksJson.optJSONObject(i) ?: continue
            val id = item.optString("id").trim()
            val description = item.optString("description").trim()
            if (!id.matches(Regex("[A-Za-z0-9_-]{1,40}")) || description.isBlank() || description.length > 2000) continue
            val dependencies = item.optJSONArray("dependsOn") ?: JSONArray()
            val dependsOn = (0 until dependencies.length()).map { dependencies.optString(it) }.filter { it.isNotBlank() }
            specs += CoordinatorSubtask(id, description, dependsOn)
        }
        if (specs.isEmpty()) return plannerRaw

        repository.recordAuditEvent(taskId, "task_decomposed", "coordinator",
            "Создано подзадач: ${specs.size}. Проверяются зависимости и возможность параллельного запуска.")
        val cloudModels = availableModels.distinct()
        val localInferenceGate = Semaphore(1)
        val maxAttempts = 3
        val execution = TaskOrchestrator.execute(specs, maxAttempts = maxAttempts) { subtask, attempt ->
            val prompt = listOf(
                LlmMessage("system", JarvisAgentRegistry.forTask(subtask.description).let { profile ->
                    "Вы исполнитель одной подзадачи Джарвиса. Специализация: ${profile.role}. ${profile.instruction} Выполните только указанную часть. Не выполняйте действия на устройстве. Не запрашивайте и не выдумывайте доступ к архиву или файлам. Верните конкретный результат, факты и ограничения."
                }, com.example.jarvis.security.OutboundDataClass.SYSTEM_INSTRUCTION),
                LlmMessage("user", "ОБЩАЯ ЦЕЛЬ: $originalGoal\nВАША ПОДЗАДАЧА: ${subtask.description}", com.example.jarvis.security.OutboundDataClass.TASK_TEXT)
            )
            // Coordinator selects a primary provider and one independent fallback.
            // A retry never reuses a failed cloud provider when another is enabled.
            val localReady = runCatching { localModel.isReady() }.getOrDefault(false)
            val selectedCloud = if (allowCloudModels) {
                // A failed local attempt activates the cloud fallback even for a normally simple task.
                chooseCloudModels(
                    subtask.description,
                    cloudModels,
                    localUnavailable = !localReady || (localReady && attempt > 1)
                )
            } else emptyList()
            // Attempt 1 uses Gemma whenever ready. Later attempts use different
            // coordinator-selected cloud providers; voice-derived tasks remain local-only.
            val model: CloudModel? = when {
                localReady && attempt == 1 -> null
                localReady -> selectedCloud.getOrNull(attempt - 2)
                else -> selectedCloud.getOrNull(attempt - 1)
            }
            if (model == null && !(localReady && attempt == 1)) {
                throw IllegalStateException(
                    if (!allowCloudModels) "Голосовая команда не может быть передана облачной модели; локальная Gemma недоступна."
                    else "Исчерпаны резервные модели для повторной попытки."
                )
            }
            val moduleId = if (model == null) "gemma-local-subtask-${subtask.id}-try$attempt"
                else "cloud-${model.name.lowercase(Locale.ROOT)}-${subtask.id}-try$attempt"
            val capability = if (model == null) CoordinatorCapability.LOCAL_REASONING else CoordinatorCapability.CLOUD_REASONING
            authority.grantToModule(moduleId, taskId, setOf(capability))
            check(authority.isAllowed(moduleId, taskId, capability))
            repository.recordAuditEvent(taskId, "subtask_started", moduleId,
                "Подзадача ${subtask.id}, попытка $attempt из $maxAttempts.")
            try {
                val answer = if (model != null) {
                    llmClient.ask(model, prompt, taskId, moduleId, authority)
                } else {
                    localInferenceGate.withPermit {
                        localModel.generate(prompt.joinToString("\n") { it.content })
                    } ?: throw IllegalStateException("Локальная модель недоступна.")
                }
                if (answer.isBlank()) throw IllegalStateException("Модель вернула пустой результат.")
                repository.recordAuditEvent(taskId, "subtask_completed", moduleId,
                    "Подзадача ${subtask.id} завершена.", true)
                answer
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                repository.recordAuditEvent(taskId, "subtask_attempt_failed", moduleId,
                    "Подзадача ${subtask.id}, попытка $attempt: ${error.message ?: error.javaClass.simpleName}", false)
                throw error
            }
        }

        val resultsText = execution.joinToString("\n\n") { result ->
            "${result.id} [${result.status}]: ${result.output ?: result.error.orEmpty()}"
        }
        val synthesisPrompt = """
            Вы — локальный координатор Джарвиса. Объедините результаты подзадач в один ответ на исходную цель.
            Учитывайте только успешно выполненные результаты. Укажите, если часть работы не выполнена или заблокирована.
            Устраните противоречия, не выдавайте предположения за факты. Сохраните исходные безопасные действия из плана.
            Верните только JSON с полями message, actions, alternatives.
        """.trimIndent() + "\nИСХОДНАЯ ЦЕЛЬ: $originalGoal\nПЕРВИЧАЛЬНЫЙ ПЛАН: ${plan.optString("message")}\nРЕЗУЛЬТАТЫ:\n$resultsText"
        val synthesized = try { localModel.generate(synthesisPrompt) } catch (error: CancellationException) { throw error } catch (_: Exception) { null }
        val fallback = JSONObject()
            .put("message", plan.optString("message") + "\n\nРезультаты выполнения частей:\n" + resultsText)
            .put("actions", plan.optJSONArray("actions") ?: JSONArray())
            .put("alternatives", plan.optJSONArray("alternatives") ?: JSONArray())
            .toString()
        return synthesized?.takeIf { it.isNotBlank() } ?: fallback
    }

    private fun chooseCloudModels(goal: String, available: List<CloudModel>, localUnavailable: Boolean): List<CloudModel> {
        if (available.isEmpty()) return emptyList()
        val text = goal.lowercase(Locale.ROOT)
        val coding = listOf("код", "программ", "android", "kotlin", "gradle", "архитектур", "ошибк", "github").any { text.contains(it) }
        val deepReasoning = listOf("проанализ", "сравни", "спланируй", "стратег", "несколько этап", "проверь", "точность", "риски").any { text.contains(it) } || goal.length > 700
        if (!coding && !deepReasoning && !localUnavailable) return emptyList()
        val preferred = when {
            coding -> listOf(CloudModel.GEMINI, CloudModel.GROQ, CloudModel.GPT)
            deepReasoning -> listOf(CloudModel.GEMINI, CloudModel.GROQ, CloudModel.GPT)
            else -> listOf(CloudModel.GEMINI, CloudModel.GROQ, CloudModel.GPT)
        }
        val limit = if (localUnavailable) available.size else if (deepReasoning || coding) 2 else 1
        return preferred.filter { it in available }.take(limit).ifEmpty { available.take(1) }
    }
    fun isPreapprovedSafeAction(action: JarvisAction): Boolean {
        // Actions are never executed merely because a model proposed them.
        // The user must issue an explicit command and approve the proposed action.
        return false
    }

    private fun parsePlannerResponse(raw: String, taskId: String): Pair<String, List<PendingJarvisAction>> {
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
            actions.add(PendingJarvisAction("plan_$index", action, description, taskId))
        }
        val alternatives = json.optJSONArray("alternatives")
        val finalMessage = if (alternatives != null && alternatives.length() > 0) {
            message + "\n\nЯ также рассмотрел альтернативы: " +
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

    suspend fun executeApprovedAction(action: JarvisAction, taskId: String, actionId: String): String {
        val actionType = when (action) {
            is JarvisAction.OpenApp -> "OPEN_APP"
            is JarvisAction.TapText -> "TAP_TEXT"
            is JarvisAction.InputText -> "INPUT_TEXT"
            JarvisAction.Back -> "BACK"
            JarvisAction.Home -> "HOME"
            is JarvisAction.SendToDevice -> "SEND_TO_DEVICE"
            is JarvisAction.CreateSkill -> "CREATE_SKILL"
            is JarvisAction.PrepareUpgrade -> "PREPARE_UPGRADE"
        }
        repository.recordAuditEvent(taskId, "action_execution_started", "coordinator", "$actionType; actionId=$actionId")
        return try {
            val result = performApprovedAction(action)
            repository.recordAuditEvent(taskId, "action_execution_finished", "coordinator", "$actionType; actionId=$actionId; result=" + result.take(240), true)
            result
        } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
            val detail = error.message ?: error.javaClass.simpleName
            repository.recordAuditEvent(taskId, "action_execution_failed", "coordinator", "$actionType; actionId=$actionId; error=" + detail.take(240), false)
            "Действие завершилось ошибкой: $detail"
        }
    }

    private suspend fun performApprovedAction(action: JarvisAction): String =
        withContext(Dispatchers.Main) {
            when (action) {
                is JarvisAction.OpenApp -> {
                    if (!appAccessRepository.isPackageAllowed(action.packageName)) {
                        return@withContext "Доступ к этому приложению не разрешён. Сначала разрешите его в настройках доступа Jarvis."
                    }
                    val service = JarvisAccessibilityService.instance
                        ?: return@withContext "Служба специальных возможностей не запущена."
                    if (service.openApp(action.packageName)) "Приложение открыто."
                    else "Приложение не открылось. Проверьте, что оно установлено и поддерживает запуск с главного экрана."
                }
                is JarvisAction.TapText -> {
                    val service = JarvisAccessibilityService.instance
                        ?: return@withContext "Служба специальных возможностей не запущена."
                    if (service.tapText(action.text)) "Нажатие выполнено." else "Элемент «${action.text}» не найден или недоступен для нажатия."
                }
                is JarvisAction.InputText -> {
                    val service = JarvisAccessibilityService.instance
                        ?: return@withContext "Служба специальных возможностей не запущена."
                    if (service.inputText(action.text)) "Текст введён." else "Текст не введён. Поле ввода недоступно."
                }
                JarvisAction.Back -> {
                    val service = JarvisAccessibilityService.instance
                        ?: return@withContext "Служба специальных возможностей не запущена."
                    if (service.performBack()) "Команда «Назад» выполнена." else "Команда «Назад» не выполнена."
                }
                JarvisAction.Home -> {
                    val service = JarvisAccessibilityService.instance
                        ?: return@withContext "Служба специальных возможностей не запущена."
                    val ok = service.performHome()
                    if (ok) "Переход на главный экран выполнен." else "Переход на главный экран не выполнен."
                }
                is JarvisAction.SendToDevice ->
                    "Передача на другое устройство пока не подключена к движку."
                is JarvisAction.CreateSkill -> {
                    if (action.name.isBlank() || action.name.length > 100 ||
                        action.description.length > 1000 || action.prompt.isBlank() || action.prompt.length > 10000
                    ) return@withContext "Навык не сохранён. Проверьте название, описание и инструкцию. Одно из полей пустое или превышает допустимый размер."
                    repository.addSkill(action.name.trim(), action.description.trim(), action.prompt.trim(), enabled = false)
                    "Навык «${action.name}» сохранён и отключён. Его можно проверить и включить отдельно."
                }
                is JarvisAction.PrepareUpgrade -> {
                    val validation = validatePatchFiles(action.patchFilesJson)
                    if (!validation.accepted) return@withContext validation.message
                    val description = action.description.take(1500) + "\n\nПроверка качества:\n" + validation.message
                    repository.addUpgrade(action.title, description, action.patchFilesJson, validation.status)
                    "Патч сохранён как черновик со статусом ${validation.status}. ${validation.message} Файлы приложения не изменялись; для выпуска нужны проверка и успешная сборка."
                }
            }
        }

    private data class PatchValidation(val accepted: Boolean, val status: String, val message: String)

    private fun validatePatchFiles(patchFilesJson: String): PatchValidation {
        if (patchFilesJson.length > MAX_PATCH_JSON_LENGTH) return PatchValidation(false, "REJECTED", "Размер набора патчей превышает лимит.")
        val files = try { JSONArray(patchFilesJson) } catch (_: Exception) {
            return PatchValidation(false, "REJECTED", "Формат JSON патча некорректен.")
        }
        if (files.length() > MAX_PATCH_FILES) return PatchValidation(false, "REJECTED", "Превышен лимит файлов в патче.")
        val candidates = mutableListOf<PatchCandidate>()
        for (index in 0 until files.length()) {
            val item = files.optJSONObject(index) ?: return PatchValidation(false, "REJECTED", "Неверная запись патча №${index + 1}.")
            val path = item.optString("path")
            val content = item.optString("content")
            if (item.length() != 2 || !isSafeRelativePath(path) || content.length > MAX_PATCH_CONTENT_LENGTH)
                return PatchValidation(false, "REJECTED", "Недопустимая структура или содержимое файла: $path")
            candidates += PatchCandidate(path, content)
        }
        val report = JarvisDevelopmentQualityGate.evaluate(candidates)
        val integrity = report.checks[0]
        if (integrity.status != com.example.jarvis.development.GateStatus.PASSED)
            return PatchValidation(false, "REJECTED", "Этап 1 отклонил патч: " + integrity.details.joinToString("; "))
        val compatibility = report.checks[1]
        if (compatibility.status == com.example.jarvis.development.GateStatus.REJECTED)
            return PatchValidation(false, "REJECTED", "Этап 2 отклонил патч: " + compatibility.details.joinToString("; "))
        val status = if (compatibility.status == com.example.jarvis.development.GateStatus.REVIEW_REQUIRED) "REVIEW_REQUIRED" else "WAITING_FOR_CI"
        val reportText = report.checks.joinToString("\n") { check ->
            "Этап ${check.stage} — ${check.name}: ${check.status}. " + check.details.joinToString("; ")
        }
        return PatchValidation(true, status, reportText)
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
