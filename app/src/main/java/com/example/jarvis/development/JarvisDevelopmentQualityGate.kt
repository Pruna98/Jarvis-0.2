package com.example.jarvis.development

data class PatchCandidate(val path: String, val content: String)
data class BuildEvidence(
    val commitSha: String,
    val workflowRunUrl: String,
    val unitTestsPassed: Boolean,
    val apkBuildPassed: Boolean
)
enum class GateStatus { PASSED, REJECTED, REVIEW_REQUIRED, WAITING_FOR_CI }
data class GateCheck(val stage: Int, val name: String, val status: GateStatus, val details: List<String>)
data class QualityGateReport(val checks: List<GateCheck>) {
    val canPreparePatch: Boolean get() = checks.take(2).all { it.status == GateStatus.PASSED }
    val releaseVerified: Boolean get() = checks.size == 3 && checks.all { it.status == GateStatus.PASSED }
}

/**
 * Three-stage gate adapted from ECC verification/TDD/security workflows.
 * It validates generated patch data only; it never executes generated scripts or shell commands.
 */
object JarvisDevelopmentQualityGate {
    private val forbiddenExtensions = setOf("sh", "bash", "bat", "cmd", "ps1", "py", "jar", "apk", "so", "dll", "exe")
    private val secretPatterns = listOf(
        Regex("(?i)-----BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY-----"),
        Regex("(?i)(api[_-]?key|secret|password)\\s*[:=]\\s*['\"][^'\"\\s]{12,}"),
        Regex("(?i)gh[pousr]_[A-Za-z0-9]{20,}")
    )
    private val sensitivePaths = setOf(
        "app/src/main/AndroidManifest.xml", "app/build.gradle.kts", "build.gradle.kts",
        "settings.gradle.kts", "gradle/libs.versions.toml"
    )

    fun evaluate(files: List<PatchCandidate>, evidence: BuildEvidence? = null, expectedCommitSha: String? = null): QualityGateReport {
        val stage1 = validatePatchIntegrity(files)
        val stage2 = if (stage1.status == GateStatus.PASSED) validateCompatibility(files)
            else GateCheck(2, "Совместимость и влияние изменений", GateStatus.REJECTED, listOf("Этап 1 не пройден."))
        val stage3 = when {
            stage2.status != GateStatus.PASSED -> GateCheck(3, "Сборка и тесты", GateStatus.REJECTED, listOf("Предыдущий этап не пройден."))
            evidence == null -> GateCheck(3, "Сборка и тесты", GateStatus.WAITING_FOR_CI,
                listOf("Нужны результаты GitHub Actions для конкретного commit SHA: unit tests и APK build."))
            !evidence.commitSha.matches(Regex("[0-9a-fA-F]{40}")) ->
                GateCheck(3, "Сборка и тесты", GateStatus.REJECTED, listOf("Некорректный commit SHA."))
            expectedCommitSha != null && !evidence.commitSha.equals(expectedCommitSha, ignoreCase = true) ->
                GateCheck(3, "Сборка и тесты", GateStatus.REJECTED, listOf("CI evidence относится к другому commit SHA."))
            !Regex("https://github\\.com/[^/]+/[^/]+/actions/runs/[0-9]+(?:/.*)?").matches(evidence.workflowRunUrl) ->
                GateCheck(3, "Сборка и тесты", GateStatus.REJECTED, listOf("Неизвестный источник CI evidence."))
            !evidence.unitTestsPassed || !evidence.apkBuildPassed ->
                GateCheck(3, "Сборка и тесты", GateStatus.REJECTED, listOf("CI не подтвердил успешное прохождение тестов и сборки."))
            else -> GateCheck(3, "Сборка и тесты", GateStatus.PASSED,
                listOf("Unit tests и APK build прошли для commit ${evidence.commitSha}."))
        }
        return QualityGateReport(listOf(stage1, stage2, stage3))
    }

    fun validatePatchIntegrity(files: List<PatchCandidate>): GateCheck {
        val errors = mutableListOf<String>()
        if (files.isEmpty()) errors += "Пустой набор изменений."
        if (files.size > 30) errors += "Превышен лимит 30 файлов."
        val duplicatePaths = files.groupBy { it.path.lowercase() }.filterValues { it.size > 1 }.keys
        if (duplicatePaths.isNotEmpty()) errors += "Повторяющиеся пути: ${duplicatePaths.joinToString()}"
        files.forEach { file ->
            val path = file.path
            val segments = path.split("/")
            if (path.isBlank() || path.length > 240 || path.startsWith("/") || '\\' in path ||
                ':' in path || segments.any { it.isBlank() || it == "." || it == ".." || it.equals(".git", true) }) {
                errors += "Небезопасный путь: $path"
            }
            if (file.content.length > 20_000) errors += "Файл слишком большой: $path"
            if (file.content.contains("\u0000")) errors += "NUL-символ в файле: $path"
            if (file.content.lineSequence().count() > 2_000) errors += "Слишком много строк: $path"
            if (secretPatterns.any { it.containsMatchIn(file.content) }) errors += "Возможный секрет в файле: $path"
            if (path.substringAfterLast('.', "").lowercase() in forbiddenExtensions) {
                errors += "Исполняемый или бинарный файл запрещён в патче: $path"
            }
        }
        return GateCheck(1, "Целостность, пути и секреты", if (errors.isEmpty()) GateStatus.PASSED else GateStatus.REJECTED, errors)
    }

    fun validateCompatibility(files: List<PatchCandidate>): GateCheck {
        val notes = mutableListOf<String>()
        val paths = files.map { it.path }
        val sourceChanged = paths.any { it.startsWith("app/src/main/") }
        val testsChanged = paths.any { it.startsWith("app/src/test/") || it.startsWith("news-core/src/test/") }
        if (sourceChanged && !testsChanged) notes += "Изменён production-код без соответствующего тестового изменения."
        val sensitive = paths.filter { it in sensitivePaths }
        if (sensitive.isNotEmpty()) notes += "Требуется отдельная проверка архитектуры/безопасности: ${sensitive.joinToString()}."
        val dependencyChanges = paths.any { it.contains("gradle", true) || it.endsWith(".toml") }
        if (dependencyChanges) notes += "Изменения зависимостей требуют проверки версии, лицензии, транзитивных зависимостей и CVE."
        val status = if (sensitive.isNotEmpty() || dependencyChanges || (sourceChanged && !testsChanged))
            GateStatus.REVIEW_REQUIRED else GateStatus.PASSED
        return GateCheck(2, "Совместимость и влияние изменений", status, notes)
    }
}
