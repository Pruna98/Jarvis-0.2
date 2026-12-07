package com.example.jarvis.development

import org.junit.Assert.*
import org.junit.Test

class JarvisAgentRegistryTest {
    @Test fun specialistRolesAreRegistered() {
        val roles = JarvisAgentRegistry.profiles.map { it.role }.toSet()
        assertTrue(roles.contains(JarvisAgentRole.ARCHITECT))
        assertTrue(roles.contains(JarvisAgentRole.SECURITY_REVIEWER))
        assertTrue(roles.contains(JarvisAgentRole.TDD_GUIDE))
        assertTrue(roles.contains(JarvisAgentRole.DEPENDENCY_AUDITOR))
        assertEquals(JarvisAgentRole.SECURITY_REVIEWER, JarvisAgentRegistry.forTask("Проверить безопасность и утечку архива").role)
        assertEquals(JarvisAgentRole.BUILD_ERROR_RESOLVER, JarvisAgentRegistry.forTask("Исправить ошибку Gradle сборки").role)
        assertEquals(JarvisAgentRole.PLANNER, JarvisAgentRegistry.forTask("Спланируй и разбей задачу на этапы").role)
        assertEquals(JarvisAgentRole.CHANGE_IMPACT_REVIEWER, JarvisAgentRegistry.forTask("Проверь влияние изменений и регрессии").role)
        assertEquals(JarvisAgentRole.VERIFICATION_REVIEWER, JarvisAgentRegistry.forTask("Проверь готовность к релизу").role)
        assertEquals(JarvisAgentRole.DOCUMENTATION_RESEARCHER, JarvisAgentRegistry.forTask("Найди официальную документацию API").role)
    }
}
