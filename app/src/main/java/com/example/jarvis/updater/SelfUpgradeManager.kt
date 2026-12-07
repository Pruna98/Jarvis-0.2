
package com.example.jarvis.updater

import com.example.jarvis.database.JarvisRepository
import com.example.jarvis.development.JarvisDevelopmentQualityGate
import com.example.jarvis.development.PatchCandidate
import com.example.jarvis.development.GateStatus
import org.json.JSONArray
import org.json.JSONObject

data class UpgradePreparationResult(
    val success: Boolean,
    val upgradeId: Long? = null,
    val message: String
)

class SelfUpgradeManager(
    private val repository: JarvisRepository
) {

    companion object {
        private const val MAX_PATCH_JSON_LENGTH = 50_000
        private const val MAX_PATCH_FILES = 30
        private const val MAX_PATCH_CONTENT_LENGTH = 20_000
    }

    /**
     * Сохраняет навык в локальную память.
     * Новый навык всегда создаётся отключённым.
     */
    suspend fun createSkill(
        name: String,
        description: String,
        prompt: String
    ): Long {

        require(name.isNotBlank() && name.length <= 100) {
            "Некорректное название навыка"
        }

        require(description.length <= 1000) {
            "Описание навыка слишком длинное"
        }

        require(prompt.isNotBlank() && prompt.length <= 10000) {
            "Некорректная инструкция навыка"
        }

        return repository.addSkill(
            name = name.trim(),
            description = description.trim(),
            prompt = prompt.trim(),
            enabled = false
        )
    }

    /**
     * Сохраняет описание обновления и его патчи.
     * Файлы пока только хранятся как предложения изменений.
     */
    suspend fun prepareUpgrade(
        title: String,
        description: String,
        patchFilesJson: String
    ): UpgradePreparationResult {

        if (title.isBlank() || title.length > 150) {
            return UpgradePreparationResult(
                success = false,
                message = "Некорректное название обновления"
            )
        }

        if (description.length > 2000) {
            return UpgradePreparationResult(
                success = false,
                message = "Описание обновления слишком длинное"
            )
        }

        val candidates = parsePatchCandidates(patchFilesJson)
            ?: return UpgradePreparationResult(false, message = "Патч отклонён: неверный JSON или структура файлов.")
        val report = JarvisDevelopmentQualityGate.evaluate(candidates)
        val integrity = report.checks[0]
        if (integrity.status != GateStatus.PASSED)
            return UpgradePreparationResult(false, message = "Патч отклонён этапом 1: " + integrity.details.joinToString("; "))
        val compatibility = report.checks[1]
        if (compatibility.status == GateStatus.REJECTED)
            return UpgradePreparationResult(false, message = "Патч отклонён этапом 2: " + compatibility.details.joinToString("; "))
        val status = if (compatibility.status == GateStatus.REVIEW_REQUIRED) "REVIEW_REQUIRED" else "WAITING_FOR_CI"
        val summary = report.checks.joinToString("\n") { "Этап ${it.stage} — ${it.name}: ${it.status}. " + it.details.joinToString("; ") }
        val id = repository.addUpgrade(title.trim(), (description.trim() + "\n\nПроверка качества:\n" + summary).take(4000), patchFilesJson, status)
        return UpgradePreparationResult(true, id, "Черновик сохранён со статусом $status. Этап 3 требует подтверждённых результатов GitHub Actions.")
    }

    private fun parsePatchCandidates(patchFilesJson: String): List<PatchCandidate>? {
        if (patchFilesJson.length > MAX_PATCH_JSON_LENGTH) return null
        val files = try { JSONArray(patchFilesJson) } catch (_: Exception) { return null }
        if (files.length() !in 1..MAX_PATCH_FILES) return null
        val candidates = mutableListOf<PatchCandidate>()
        for (index in 0 until files.length()) {
            val item = files.optJSONObject(index) ?: return null
            val path = item.optString("path")
            val content = item.optString("content")
            if (item.length() != 2 || !isSafeRelativePath(path) || content.length > MAX_PATCH_CONTENT_LENGTH) return null
            candidates += PatchCandidate(path, content)
        }
        return candidates
    }

    private fun isSafeRelativePath(
        path: String
    ): Boolean {

        if (path.isBlank() || path.length > 240) return false

        if (path.startsWith("/") || path.startsWith("\\")) return false

        if ('\\' in path || ':' in path || '\u0000' in path) return false

        val segments = path.split("/")

        if (segments.any {
                it.isBlank() || it == "." || it == ".."
            }
        ) {
            return false
        }

        val normalized = path.lowercase()

        val forbidden = listOf(
            ".git/",
            "local.properties",
            "keystore",
            ".jks",
            ".keystore",
            "gradle-wrapper.jar"
        )

        return forbidden.none { normalized.contains(it) }
    }
}
