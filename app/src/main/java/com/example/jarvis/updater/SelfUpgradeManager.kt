
package com.example.jarvis.updater

import com.example.jarvis.database.JarvisRepository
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

        val validationError = validatePatchFiles(patchFilesJson)

        if (validationError != null) {
            return UpgradePreparationResult(
                success = false,
                message = validationError
            )
        }

        val id = repository.addUpgrade(
            title = title.trim(),
            description = description.trim(),
            patchFilesJson = patchFilesJson
        )

        return UpgradePreparationResult(
            success = true,
            upgradeId = id,
            message = "Обновление сохранено для проверки. Изменения ещё не применены."
        )
    }

    private fun validatePatchFiles(
        patchFilesJson: String
    ): String? {

        if (patchFilesJson.length > MAX_PATCH_JSON_LENGTH) {
            return "Размер набора патчей превышает допустимый предел"
        }

        val files = try {
            JSONArray(patchFilesJson)
        } catch (_: Exception) {
            return "Некорректный JSON патчей"
        }

        if (files.length() > MAX_PATCH_FILES) {
            return "Слишком много файлов в одном обновлении"
        }

        for (index in 0 until files.length()) {

            val item = files.optJSONObject(index)
                ?: return "Некорректная запись патча №${index + 1}"

            val path = item.optString("path")
            val content = item.optString("content")

            if (!isSafeRelativePath(path)) {
                return "Недопустимый путь файла: $path"
            }

            if (content.length > MAX_PATCH_CONTENT_LENGTH) {
                return "Содержимое файла слишком большое: $path"
            }

            if (item.length() != 2) {
                return "Патч может содержать только path и content"
            }
        }

        return null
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
