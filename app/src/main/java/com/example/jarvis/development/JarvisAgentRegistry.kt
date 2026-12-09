package com.example.jarvis.development

enum class JarvisAgentRole {
    PLANNER, ARCHITECT, KOTLIN_ANDROID_REVIEWER, BUILD_ERROR_RESOLVER,
    TDD_GUIDE, SECURITY_REVIEWER, DEPENDENCY_AUDITOR, DOCUMENTATION_RESEARCHER,
    CHANGE_IMPACT_REVIEWER, VERIFICATION_REVIEWER
}

data class AgentProfile(
    val role: JarvisAgentRole,
    val purpose: String,
    val requiredEvidence: List<String>,
    val mayProposeCodeChanges: Boolean,
    val instruction: String
)

/**
 * ECC-inspired role catalogue. Roles are coordinator-selected prompt profiles,
 * not autonomous Android processes and never carry permission-bearing capabilities.
 */
object JarvisAgentRegistry {
    val profiles: List<AgentProfile> = listOf(
        AgentProfile(JarvisAgentRole.PLANNER, "Разбивает запрос на независимые проверяемые задачи.", listOf("acceptance criteria", "dependencies"), false, "Сначала уточните цель и критерии результата. Не выдумывайте недостающие данные."),
        AgentProfile(JarvisAgentRole.ARCHITECT, "Проверяет совместимость с архитектурой Android/Kotlin.", listOf("module map", "data flow", "migration impact"), true, "Изучите существующие модули, зависимости, потоки данных и миграции. Сохраняйте совместимость."),
        AgentProfile(JarvisAgentRole.KOTLIN_ANDROID_REVIEWER, "Проверяет Kotlin, coroutines, lifecycle, Compose и Android API.", listOf("source diff", "API compatibility"), true, "Проверьте null-safety, structured concurrency, lifecycle, Compose state и совместимость Android API."),
        AgentProfile(JarvisAgentRole.BUILD_ERROR_RESOLVER, "Анализирует Gradle/компиляционные ошибки.", listOf("CI logs", "dependency graph"), true, "Опирайтесь на фактические логи Gradle. Не меняйте версии зависимостей без доказанной необходимости."),
        AgentProfile(JarvisAgentRole.TDD_GUIDE, "Требует тест до реализации и подтверждение RED/GREEN.", listOf("failing test", "passing test"), true, "Сформулируйте тест, который сначала демонстрирует дефект, затем минимальное исправление. Не заявляйте RED/GREEN без результатов запуска."),
        AgentProfile(JarvisAgentRole.SECURITY_REVIEWER, "Проверяет границы доступа, секреты, сеть и передачу личных данных.", listOf("threat model", "data-flow review"), true, "Проверяйте границы полномочий, секреты, сетевые разрешения и утечки. Запрещайте обход координатора."),
        AgentProfile(JarvisAgentRole.DEPENDENCY_AUDITOR, "Проверяет новые зависимости, лицензии, происхождение и уязвимости.", listOf("dependency diff", "license", "CVE status"), false, "Проверяйте происхождение, поддержку, лицензию, транзитивные зависимости и известные уязвимости."),
        AgentProfile(JarvisAgentRole.DOCUMENTATION_RESEARCHER, "Изучает официальную документацию и совместимость.", listOf("official documentation", "version evidence"), false, "Сначала найдите официальную документацию именно для используемой версии. Отделяйте подтверждённое от предположений."),
        AgentProfile(JarvisAgentRole.CHANGE_IMPACT_REVIEWER, "Проверяет побочные эффекты, миграции и сохранение функций.", listOf("impact map", "regression tests"), false, "Проверьте вызывающие места, обратную совместимость, Room migrations, permissions и регрессионные сценарии."),
        AgentProfile(JarvisAgentRole.VERIFICATION_REVIEWER, "Проверяет трёхэтапный отчёт и доказательства.", listOf("gate report", "CI run", "device evidence"), false, "Проверьте доказательства каждого этапа. Сборка не доказывает runtime-поведение на устройстве.")
    )

    fun forTask(description: String): AgentProfile {
        val text = description.lowercase()
        val role = when {
            listOf("security", "безопас", "секрет", "сеть", "архив", "утеч").any(text::contains) -> JarvisAgentRole.SECURITY_REVIEWER
            listOf("gradle", "сборк", "компиляц", "build").any(text::contains) -> JarvisAgentRole.BUILD_ERROR_RESOLVER
            listOf("тест", "test", "tdd", "red/green").any(text::contains) -> JarvisAgentRole.TDD_GUIDE
            listOf("архитект", "модул", "совместим").any(text::contains) -> JarvisAgentRole.ARCHITECT
            listOf("документац", "api", "библиотек").any(text::contains) -> JarvisAgentRole.DOCUMENTATION_RESEARCHER
            listOf("зависимост", "dependency", "лиценз").any(text::contains) -> JarvisAgentRole.DEPENDENCY_AUDITOR
            listOf("влияние изменений", "регресс", "миграц", "обратную совместим").any(text::contains) -> JarvisAgentRole.CHANGE_IMPACT_REVIEWER
            listOf("готовность", "верификац", "релиз", "итоговая провер").any(text::contains) -> JarvisAgentRole.VERIFICATION_REVIEWER
            listOf("спланируй", "план работ", "разбей задачу").any(text::contains) -> JarvisAgentRole.PLANNER
            else -> JarvisAgentRole.KOTLIN_ANDROID_REVIEWER
        }
        return profiles.first { it.role == role }
    }
}
