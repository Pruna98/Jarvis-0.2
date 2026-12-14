package com.example.jarvis.selfdev

/**
 * Стадии саморазвития. Порядок объявления задаёт допустимую последовательность:
 * движение только вперёд на один шаг, плюс FAILED/CANCELLED из любой рабочей стадии.
 */
enum class SelfDevelopmentStage(val label: String) {
    IDLE("Ожидание"),
    ANALYZE("Анализ"),
    PLAN("План"),
    DRAFT("Черновик"),
    REVIEW("Проверка"),
    APPLY("Применение"),
    TEST("Тесты"),
    BUILD("Сборка"),
    VERIFY("Проверка APK"),
    READY("Готово"),
    FAILED("Ошибка"),
    CANCELLED("Отменено")
}

/** Проверки, подтверждающие стадию. Пустые значения трактуются как «не подтверждено». */
data class SelfDevelopmentEvidence(
    val checksPassed: Boolean = false,
    val apkVerified: Boolean = false,
    val independentReviewDone: Boolean = false,
    val staticCheckPassed: Boolean = false,
    val cloudConsentUsed: Boolean = false
)

/** Готовый APK, который можно ставить только при совпадении подписи и росте версии. */
data class ApkArtifact(
    val path: String,
    val versionCode: Int,
    val versionName: String,
    val sha256: String,
    val signerSha256: String,
    val signatureMatchesInstalled: Boolean,
    val verified: Boolean
)

/** Источник/решение из исследования: лицензия и совместимость фиксируются явно. */
data class SourceEvidence(
    val title: String,
    val url: String = "",
    val license: String = "не указана",
    val version: String = "",
    val compatibility: String = ""
)

data class SelfDevelopmentTask(
    val taskId: String = "task-${System.currentTimeMillis()}",
    val taskText: String,
    val stage: SelfDevelopmentStage = SelfDevelopmentStage.IDLE,
    val plan: List<String> = emptyList(),
    val changedFiles: Map<String, String> = emptyMap(),
    val evidence: SelfDevelopmentEvidence = SelfDevelopmentEvidence(),
    val apk: ApkArtifact? = null,
    val ownerConfirmed: Boolean = false,
    val cloudEnabled: Boolean = false,
    val cloudConsentGiven: Boolean = false,
    val installedVersionCode: Int = 600,
    val lastError: String? = null,
    /** Хеш исходного файла по каждому пути патча, null — файла не было. */
    val sourceHashes: Map<String, String?> = emptyMap(),
    val sources: List<SourceEvidence> = emptyList(),
    val appliedBackupId: String? = null,
    val planApproved: Boolean = false
) {
    val stageLabel: String get() = stage.name

    val isTerminal: Boolean
        get() = stage == SelfDevelopmentStage.READY ||
            stage == SelfDevelopmentStage.FAILED ||
            stage == SelfDevelopmentStage.CANCELLED

    fun withStage(next: SelfDevelopmentStage): SelfDevelopmentTask = copy(stage = next)

    /** Возвращает текст ошибки или null, если переход допустим. */
    fun advance(next: SelfDevelopmentStage, newEvidence: SelfDevelopmentEvidence = evidence): String? {
        if (isTerminal) return "Задача уже завершена"
        if (next == SelfDevelopmentStage.FAILED || next == SelfDevelopmentStage.CANCELLED) return null
        if (next == SelfDevelopmentStage.READY) {
            if (!newEvidence.checksPassed) return "Переход к готовности требует успешных проверок"
            if (!newEvidence.apkVerified || apk == null) return "Переход к готовности требует проверенного APK"
            return null
        }
        val order = orderedStages
        val currentIndex = order.indexOf(stage)
        val nextIndex = order.indexOf(next)
        if (nextIndex < 0 || currentIndex < 0) return "Неизвестный этап"
        if (nextIndex == currentIndex) return null
        if (nextIndex < currentIndex) return "Возврат к предыдущему этапу запрещён"
        if (nextIndex > currentIndex + 1) return "Нельзя перескочить этап"
        return null
    }

    /** Продолжение прерванной задачи без повторного применения патча. */
    fun resume(): SelfDevelopmentTask =
        if (stage == SelfDevelopmentStage.IDLE) copy(stage = SelfDevelopmentStage.ANALYZE) else this

    val canInstall: Boolean
        get() = installBlocker() == null

    /** Текст причины, по которой установка запрещена, или null. */
    fun installBlocker(): String? {
        val artifact = apk ?: return "APK не подготовлен"
        if (!artifact.verified) return "APK не прошёл проверку"
        if (!artifact.signatureMatchesInstalled) return "Подпись не совпадает с установленной версией"
        if (artifact.versionCode <= installedVersionCode) return "Версия должна быть выше установленной"
        if (artifact.sha256.isBlank() || artifact.signerSha256.isBlank()) return "Не подтверждена целостность APK"
        if (!ownerConfirmed) return "Требуется явное подтверждение владельца"
        return null
    }

    fun requiresCloudEscalation(): Boolean {
        val text = taskText.lowercase()
        if (taskText.length > 260) return true
        return complexMarkers.any { it in text }
    }

    fun cloudBlocker(): String? = when {
        !requiresCloudEscalation() -> null
        !cloudEnabled -> "Облако отключено"
        !cloudConsentGiven -> "Требуется согласие на отправку"
        else -> null
    }

    companion object {
        val orderedStages = listOf(
            SelfDevelopmentStage.IDLE,
            SelfDevelopmentStage.ANALYZE,
            SelfDevelopmentStage.PLAN,
            SelfDevelopmentStage.DRAFT,
            SelfDevelopmentStage.REVIEW,
            SelfDevelopmentStage.APPLY,
            SelfDevelopmentStage.TEST,
            SelfDevelopmentStage.BUILD,
            SelfDevelopmentStage.VERIFY
        )

        private val complexMarkers = listOf(
            "архитектур", "несколько файлов", "миграци", "рефактор", "спроектируй",
            "интеграц", "подсистем", "перепиши", "с нуля", "комплексн"
        )
    }
}
