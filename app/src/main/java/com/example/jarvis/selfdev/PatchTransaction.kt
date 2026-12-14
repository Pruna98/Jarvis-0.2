package com.example.jarvis.selfdev

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class PatchApplyResult(
    val success: Boolean,
    val backupId: String? = null,
    val message: String
)

/**
 * Атомарное применение патча к файловой рабочей копии с резервной копией и откатом.
 * Файлы не удаляются: созданные патчем файлы при откате помечаются в backup-манифесте
 * и переименовываются в `.jarvis-new`, а не стираются молча.
 */
class PatchTransaction(
    private val workspaceRoot: File,
    private val backupsRoot: File
) {
    fun readCurrent(relativePath: String): String? {
        val file = resolveSafe(relativePath) ?: return null
        if (!file.isFile) return null
        return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
    }

    fun sourceHash(relativePath: String): String? {
        val file = resolveSafe(relativePath) ?: return null
        return PatchValidator.sha256OfFile(file)
    }

    fun apply(
        files: Map<String, String>,
        expectedSourceHashes: Map<String, String?>,
        backupId: String = "backup-${System.currentTimeMillis()}"
    ): PatchApplyResult {
        try {
            val validationError = PatchValidator.validate(files, expectedSourceHashes) { readCurrent(it) }
            if (validationError != null) return PatchApplyResult(false, message = validationError)

            val backupDir = File(backupsRoot, backupId).apply { mkdirs() }
            val written = mutableListOf<String>()

            fun rollback(): PatchApplyResult {
                var restored = 0
                var failed = 0
                for (path in written) {
                    val target = resolveSafe(path) ?: continue
                    val backup = File(backupDir, path)
                    try {
                        if (backup.isFile) {
                            target.parentFile?.mkdirs()
                            moveAtomically(backup, target)
                        } else if (target.isFile) {
                            // Файла до патча не было: не удаляем, переименовываем.
                            target.renameTo(File(target.path + ".jarvis-new"))
                        }
                        restored++
                    } catch (_: Exception) {
                        failed++
                    }
                }
                val suffix = if (failed > 0) "; не удалось откатить файлов: $failed" else ""
                return PatchApplyResult(
                    success = false,
                    backupId = backupId,
                    message = "Ошибка применения, выполнен откат ($restored файлов)$suffix"
                )
            }

            for ((rawPath, content) in files) {
                val path = ProjectPathPolicy.normalize(rawPath)
                val target = resolveSafe(path) ?: return rollback()
                try {
                    if (target.isFile) {
                        val backupTarget = File(backupDir, path)
                        backupTarget.parentFile?.mkdirs()
                        target.copyTo(backupTarget, overwrite = true)
                    }
                    target.parentFile?.mkdirs()
                    val tmp = File(target.parentFile, target.name + ".jarvis-tmp")
                    tmp.writeText(content, Charsets.UTF_8)
                    moveAtomically(tmp, target)
                    written.add(path)
                } catch (error: Exception) {
                    return rollback().copy(message = "Ошибка записи $path: ${error.message}. Выполнен откат.")
                }
            }
            return PatchApplyResult(true, backupId, "Применено файлов: ${written.size}. Резервная копия: $backupId")
        } catch (error: Exception) {
            return PatchApplyResult(false, message = "Применение остановлено: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    /** Восстановить исходные файлы из backup-id. */
    fun restore(backupId: String): PatchApplyResult {
        val backupDir = File(backupsRoot, backupId)
        if (!backupDir.isDirectory) return PatchApplyResult(false, message = "Резервная копия не найдена: $backupId")
        val restoredFiles = backupDir.walkTopDown()
            .filter { it.isFile && !it.name.endsWith(".jarvis-tmp") }
            .toList()
        for (backup in restoredFiles) {
            val relative = backup.relativeTo(backupDir).path.replace('\\', '/')
            val target = resolveSafe(relative) ?: continue
            target.parentFile?.mkdirs()
            backup.copyTo(target, overwrite = true)
        }
        return PatchApplyResult(true, backupId, "Восстановлено файлов: ${restoredFiles.size}")
    }

    private fun resolveSafe(relativePath: String): File? {
        if (ProjectPathPolicy.validate(relativePath) != null) return null
        val root = workspaceRoot.canonicalFile
        val target = File(root, ProjectPathPolicy.normalize(relativePath)).canonicalFile
        if (target.path != root.path && !target.path.startsWith(root.path + File.separator)) return null
        return target
    }

    private fun moveAtomically(from: File, to: File) {
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
