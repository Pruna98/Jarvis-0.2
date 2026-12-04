package com.example.jarvis.core

import java.util.concurrent.ConcurrentHashMap

/**
 * In-process authority boundary. Only JarvisEngine (the coordinator) issues grants.
 * Model grants are task-scoped and intentionally exclude archive, device and action access.
 */
enum class CoordinatorCapability {
    LOCAL_REASONING,
    CLOUD_REASONING,
    READ_ARCHIVE,
    READ_DEVICE_FILES,
    EXECUTE_PREAPPROVED_ACTION,
    EXECUTE_CONFIRMED_ACTION
}

data class ModuleGrant(
    val moduleId: String,
    val taskId: String,
    val capabilities: Set<CoordinatorCapability>,
    val expiresAt: Long
)

class CoordinatorAuthority {
    private val grants = ConcurrentHashMap<String, ModuleGrant>()

    fun beginTask(taskId: String) {
        grants.keys.removeAll { it.endsWith(":$taskId") }
    }

    fun grantToModule(
        moduleId: String,
        taskId: String,
        capabilities: Set<CoordinatorCapability>,
        durationMs: Long = 120_000L
    ): ModuleGrant {
        require(moduleId.isNotBlank() && taskId.isNotBlank())
        require(durationMs in 1_000L..600_000L)
        require(capabilities.none {
            it == CoordinatorCapability.READ_ARCHIVE ||
                it == CoordinatorCapability.READ_DEVICE_FILES ||
                it == CoordinatorCapability.EXECUTE_PREAPPROVED_ACTION ||
                it == CoordinatorCapability.EXECUTE_CONFIRMED_ACTION
        }) { "Моделям нельзя делегировать доступ к архиву, файлам или выполнение действий." }
        val grant = ModuleGrant(
            moduleId = moduleId,
            taskId = taskId,
            capabilities = capabilities.toSet(),
            expiresAt = System.currentTimeMillis() + durationMs
        )
        grants["$moduleId:$taskId"] = grant
        return grant
    }

    fun isAllowed(moduleId: String, taskId: String, capability: CoordinatorCapability): Boolean {
        val grant = grants["$moduleId:$taskId"] ?: return false
        if (grant.expiresAt < System.currentTimeMillis()) {
            grants.remove("$moduleId:$taskId")
            return false
        }
        return capability in grant.capabilities
    }

    fun revokeTask(taskId: String) {
        grants.keys.removeAll { it.endsWith(":$taskId") }
    }
}
