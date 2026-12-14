package com.example.jarvis.selfdev

import java.io.File

/**
 * Координатор саморазвития: ведёт задачу по стадиям, сохраняет каждое состояние
 * через [onTaskUpdated] (Room в приложении), не применяет патч без утверждения плана.
 * Простые задачи — локальная модель. Облако — только для сложных и только с согласия.
 */
class SelfDevelopmentCoordinator(
    private val localGateway: SelfDevelopmentModelGateway,
    private val cloudGateway: SelfDevelopmentModelGateway,
    private val workspaceRoot: File,
    private val backupsRoot: File,
    private val buildRunner: BuildRunner,
    private val apkVerifier: ApkVerifierGateway,
    private val installedVersionCode: Int = 600
) {
    var onTaskUpdated: suspend (SelfDevelopmentTask) -> Unit = {}

    private val transaction get() = PatchTransaction(workspaceRoot, backupsRoot)

    private suspend fun persist(task: SelfDevelopmentTask): SelfDevelopmentTask {
        onTaskUpdated(task)
        return task
    }

    private suspend fun generateFor(task: SelfDevelopmentTask, system: String, user: String): String? {
        val useCloud = task.requiresCloudEscalation() && task.cloudEnabled && task.cloudConsentGiven
        return (if (useCloud) cloudGateway else localGateway).generate(system, user)
    }

    suspend fun analyzeAndPlan(taskText: String, base: SelfDevelopmentTask = SelfDevelopmentTask(taskText = taskText)): SelfDevelopmentTask {
        val analyzing = base.copy(
            taskText = taskText.ifBlank { base.taskText },
            stage = SelfDevelopmentStage.ANALYZE,
            installedVersionCode = installedVersionCode,
            lastError = null
        )
        persist(analyzing)
        val raw = generateFor(
            analyzing,
            "Ты планировщик изменений Android-проекта Jarvis 0.5. Отвечай только списком строк плана, по одному действию на строку.",
            "Задача владельца: ${analyzing.taskText}\n" +
                "Если используешь внешнее решение, добавь строку вида: Источник: название | лицензия"
        ) ?: return persist(
            analyzing.copy(
                stage = SelfDevelopmentStage.FAILED,
                lastError = if (analyzing.requiresCloudEscalation())
                    "Модель недоступна. Задача сложная, а облако: ${analyzing.cloudBlocker() ?: "не отвечает"}."
                else "Локальная модель недоступна и вернула пустой результат."
            )
        )
        val (plan, sources) = parsePlan(raw)
        if (plan.isEmpty()) {
            return persist(
                analyzing.copy(
                    stage = SelfDevelopmentStage.FAILED,
                    lastError = "Модель не вернула план изменений."
                )
            )
        }
        return persist(
            analyzing.copy(
                stage = SelfDevelopmentStage.PLAN,
                plan = plan,
                sources = sources
            )
        )
    }

    suspend fun draft(task: SelfDevelopmentTask): SelfDevelopmentTask {
        if (task.stage != SelfDevelopmentStage.PLAN) {
            return persist(task.copy(lastError = "Черновик возможен только после плана."))
        }
        val drafting = task.copy(stage = SelfDevelopmentStage.DRAFT, lastError = null)
        persist(drafting)
        val raw = generateFor(
            drafting,
            "Ты пишешь код Android-проекта. Отвечай ТОЛЬКО JSON одной строкой вида " +
                "{\"files\":{\"<относительный путь>\":\"<полное содержимое файла>\"}}. Без markdown и пояснений.",
            "Задача: ${drafting.taskText}\nПлан:\n${drafting.plan.joinToString("\n")}"
        ) ?: return persist(drafting.copy(stage = SelfDevelopmentStage.FAILED, lastError = "Модель не вернула черновик изменений."))

        val files = parseFilesJson(raw)
        if (files == null) {
            return persist(drafting.copy(stage = SelfDevelopmentStage.FAILED, lastError = "Черновик не является JSON вида {\"files\":{...}}."))
        }
        val normalized = files.entries.associate { ProjectPathPolicy.normalize(it.key) to it.value }
        val hashes = normalized.keys.associateWith { transaction.sourceHash(it) }

        // Независимая проверка отдельным валидатором, не повторным запросом к модели.
        val reviewError = PatchValidator.validate(normalized, hashes) { transaction.readCurrent(it) }
        val reviewed = drafting.copy(
            stage = SelfDevelopmentStage.REVIEW,
            changedFiles = normalized,
            sourceHashes = hashes,
            evidence = task.evidence.copy(
                staticCheckPassed = reviewError == null,
                independentReviewDone = reviewError == null
            )
        )
        return persist(
            if (reviewError != null) reviewed.copy(
                stage = SelfDevelopmentStage.FAILED,
                lastError = "Независимая проверка отклонила патч: $reviewError"
            ) else reviewed
        )
    }

    fun approvePlan(task: SelfDevelopmentTask): SelfDevelopmentTask =
        task.copy(planApproved = true)

    suspend fun applyPatch(task: SelfDevelopmentTask): SelfDevelopmentTask {
        if (!task.planApproved) {
            return persist(task.copy(lastError = "Сначала согласуй план изменений."))
        }
        if (task.stage != SelfDevelopmentStage.REVIEW) {
            return persist(task.copy(lastError = "Патч можно применять только после независимой проверки."))
        }
        val result = transaction.apply(task.changedFiles, task.sourceHashes)
        return persist(
            if (result.success) task.copy(
                stage = SelfDevelopmentStage.TEST,
                appliedBackupId = result.backupId,
                lastError = null
            ) else task.copy(
                stage = SelfDevelopmentStage.FAILED,
                lastError = result.message
            )
        )
    }

    suspend fun runTestsAndBuild(task: SelfDevelopmentTask): SelfDevelopmentTask {
        if (task.stage != SelfDevelopmentStage.TEST) {
            return persist(task.copy(lastError = "Тесты возможны только после применения патча."))
        }
        val tests = buildRunner.runTests(workspaceRoot)
        if (!tests.success) {
            return persist(
                task.copy(
                    stage = SelfDevelopmentStage.FAILED,
                    lastError = "Тесты не пройдены (${tests.runner}): ${tests.message}",
                    evidence = task.evidence.copy(checksPassed = false)
                )
            )
        }
        val building = task.copy(stage = SelfDevelopmentStage.BUILD)
        persist(building)
        val build = buildRunner.buildApk(workspaceRoot)
        val apkFile = build.apkFile
        if (!build.success || apkFile == null) {
            return persist(
                building.copy(
                    stage = SelfDevelopmentStage.FAILED,
                    lastError = "Сборка не удалась (${build.runner}): ${build.message}"
                )
            )
        }
        val verifying = building.copy(stage = SelfDevelopmentStage.VERIFY)
        persist(verifying)
        val artifact = apkVerifier.verify(apkFile, installedVersionCode)
        val evidence = verifying.evidence.copy(
            checksPassed = true,
            apkVerified = artifact?.verified == true
        )
        val candidate = verifying.copy(apk = artifact, evidence = evidence)
        val blocker = candidate.advance(SelfDevelopmentStage.READY, evidence)
        return persist(
            if (blocker == null) candidate.copy(stage = SelfDevelopmentStage.READY)
            else verifying.copy(
                stage = SelfDevelopmentStage.FAILED,
                lastError = "APK не подтверждён: $blocker"
            )
        )
    }

    private fun parsePlan(raw: String): Pair<List<String>, List<SourceEvidence>> {
        val plan = mutableListOf<String>()
        val sources = mutableListOf<SourceEvidence>()
        for (line in raw.lineSequence()) {
            val trimmed = line.trim().trimStart('-', '•', '*').trim()
            val cleaned = trimmed.replaceFirst(Regex("^\\d+[.)]\\s*"), "").trim()
            if (cleaned.isBlank()) continue
            if (cleaned.startsWith("Источник:", ignoreCase = true)) {
                val rest = cleaned.removePrefix("Источник:").trim()
                val parts = rest.split("|").map { it.trim() }
                sources.add(
                    SourceEvidence(
                        title = parts.getOrElse(0) { "Источник" },
                        license = parts.getOrElse(1) { "не указана" }
                    )
                )
            } else if (plan.size < 12) {
                plan.add(cleaned.take(300))
            }
        }
        return plan to sources
    }

    /** Минимальный разбор строгого формата {"files":{"path":"content",...}}. */
    fun parseFilesJson(raw: String): Map<String, String>? {
        val trimmed = raw.trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val cursor = JsonCursor(trimmed.substring(start, end + 1))
        return runCatching {
            val root = cursor.readObject()
            val files = root["files"] as? Map<*, *> ?: return null
            val result = linkedMapOf<String, String>()
            for ((key, value) in files) {
                if (key is String && value is String) result[key] = value else return null
            }
            result
        }.getOrNull()
    }
}

/** Крошечный курсор JSON только для объектов и строк — формата, который требует координатор. */
private class JsonCursor(private val text: String) {
    private var pos = 0

    fun readObject(): Map<String, Any> {
        skipWs()
        expect('{')
        val result = linkedMapOf<String, Any>()
        skipWs()
        if (peek() == '}') { pos++; return result }
        while (true) {
            skipWs()
            val key = readString()
            skipWs()
            expect(':')
            skipWs()
            val value: Any = if (peek() == '{') readObject() else readString()
            result[key] = value
            skipWs()
            when (peek()) {
                ',' -> pos++
                '}' -> { pos++; return result }
                else -> throw IllegalArgumentException("Ожидалась запятая или закрытие объекта")
            }
        }
    }

    private fun readString(): String {
        expect('"')
        val out = StringBuilder()
        while (pos < text.length) {
            val c = text[pos++]
            when (c) {
                '"' -> return out.toString()
                '\\' -> {
                    if (pos >= text.length) throw IllegalArgumentException("Обрезанный escape")
                    when (val e = text[pos++]) {
                        '"' -> out.append('"')
                        '\\' -> out.append('\\')
                        '/' -> out.append('/')
                        'n' -> out.append('\n')
                        't' -> out.append('\t')
                        'r' -> out.append('\r')
                        'b' -> out.append('\b')
                        'u' -> {
                            if (pos + 4 > text.length) throw IllegalArgumentException("Битый \\u")
                            out.append(text.substring(pos, pos + 4).toInt(16).toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("Неизвестный escape: \\$e")
                    }
                }
                else -> out.append(c)
            }
        }
        throw IllegalArgumentException("Незакрытая строка")
    }

    private fun peek(): Char = text.getOrNull(pos) ?: throw IllegalArgumentException("Конец JSON")
    private fun expect(c: Char) {
        if (peek() != c) throw IllegalArgumentException("Ожидался символ $c")
        pos++
    }
    private fun skipWs() {
        while (pos < text.length && text[pos].isWhitespace()) pos++
    }
}
