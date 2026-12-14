package com.example.jarvis.selfdev

import java.io.File
import java.security.MessageDigest

/**
 * Независимая проверка патча перед применением: отдельный валидатор, не повторяющий
 * ответ модели. Проверяет политики путей, лимиты, актуальность исходных хешей
 * (защита от устаревшего патча) и баланс скобок Kotlin.
 */
object PatchValidator {

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    fun sha256OfFile(file: File): String? =
        if (!file.isFile) null else runCatching { sha256Hex(file.readBytes()) }.getOrNull()

    /**
     * @param files новый контент по относительным путям
     * @param expectedSourceHashes хеш исходного файла до патча, null = файл не существовал
     * @param readCurrent читает текущий контент файла в рабочей копии или null, если файла нет
     */
    fun validate(
        files: Map<String, String>,
        expectedSourceHashes: Map<String, String?>,
        readCurrent: (String) -> String?
    ): String? {
        ProjectPathPolicy.validatePatch(files)?.let { return it }
        for ((rawPath, content) in files) {
            val path = ProjectPathPolicy.normalize(rawPath)
            val expected = expectedSourceHashes[path]
            val current = readCurrent(path)
            val currentHash = current?.let { sha256Hex(it.toByteArray(Charsets.UTF_8)) }
            if (currentHash != expected) {
                return "Исходный файл изменился с момента подготовки патча: $path"
            }
            if (path.endsWith(".kt")) {
                validateKotlinBalance(content)?.let { return "$it: $path" }
            }
        }
        return null
    }

    fun validateKotlinBalance(code: String): String? {
        var depth = 0
        var i = 0
        var inLineComment = false
        var inBlockComment = false
        var inString = false
        var inRawString = false
        var inChar = false
        while (i < code.length) {
            val c = code[i]
            val next = code.getOrNull(i + 1)
            when {
                inLineComment -> if (c == '\n') inLineComment = false
                inBlockComment -> if (c == '*' && next == '/') { inBlockComment = false; i++ }
                inRawString -> if (c == '"' && next == '"' && code.getOrNull(i + 2) == '"') { inRawString = false; i += 2 }
                inString -> when {
                    c == '\\' -> i++
                    c == '"' -> inString = false
                    c == '\n' -> return "Незакрытая строка"
                }
                inChar -> when {
                    c == '\\' -> i++
                    c == '\'' -> inChar = false
                }
                c == '/' && next == '/' -> { inLineComment = true; i++ }
                c == '/' && next == '*' -> { inBlockComment = true; i++ }
                c == '"' && next == '"' && code.getOrNull(i + 2) == '"' -> { inRawString = true; i += 2 }
                c == '"' -> inString = true
                c == '\'' -> inChar = true
                c == '{' -> depth++
                c == '}' -> {
                    depth--
                    if (depth < 0) return "Несбалансированные фигурные скобки"
                }
            }
            i++
        }
        if (inString || inRawString || inBlockComment) return "Незакрытая строка или комментарий"
        return if (depth == 0) null else "Несбалансированные фигурные скобки"
    }
}
