package com.example.jarvis.selfdev

import java.io.File

data class BuildEvidence(
    val runner: String,
    val success: Boolean,
    val message: String,
    val testsPassed: Int = 0,
    val testsFailed: Int = 0,
    val apkFile: File? = null,
    val commandOrJob: String = ""
)

/**
 * Сборка и тесты. Реализации не выполняют команд, предложенных моделью:
 * разрешён только фиксированный набор задач внутри реализации.
 */
interface BuildRunner {
    suspend fun runTests(workspaceRoot: File): BuildEvidence
    suspend fun buildApk(workspaceRoot: File): BuildEvidence
}

/**
 * Сборка внутри приложения. Спайк доступности JDK/Gradle/SDK в процессе приложения
 * не пройден: честно недоступен, а не имитирует результат.
 */
class OnDeviceBuildRunner : BuildRunner {
    override suspend fun runTests(workspaceRoot: File): BuildEvidence = unavailable("тесты")
    override suspend fun buildApk(workspaceRoot: File): BuildEvidence = unavailable("сборка APK")

    private fun unavailable(what: String): BuildEvidence = BuildEvidence(
        runner = "on-device",
        success = false,
        message = "Локальная сборка на устройстве недоступна: внутри APK нет проверенного " +
            "JDK/Gradle/Android SDK (спайк Этапа 0 не пройден). $what не запускались."
    )
}

/**
 * GitHub-сборка — только явно настроенный fallback владельца; без настроек недоступна.
 * Токен читается из Keystore-хранилища владельца (ModelSettingsStore), модели не передаётся.
 */
class GitHubBuildRunner(
    private val configured: Boolean = false,
    private val hasGithubToken: () -> Boolean = { configured }
) : BuildRunner {
    override suspend fun runTests(workspaceRoot: File): BuildEvidence = unavailable("тесты")
    override suspend fun buildApk(workspaceRoot: File): BuildEvidence = unavailable("сборка APK")

    private fun unavailable(what: String): BuildEvidence = BuildEvidence(
        runner = "github",
        success = false,
        message = if (configured || hasGithubToken())
            "GitHub-токен владельца сохранён, но адаптер сборки не активирован в этой сборке. $what не запускались."
        else
            "GitHub-сборка не настроена владельцем: токен не сохранён. $what не запускались."
    )
}

/** Проверка готового APK: package, подпись, версия, целостность. */
interface ApkVerifierGateway {
    suspend fun verify(apkFile: File, installedVersionCode: Int): ApkArtifact?
}
