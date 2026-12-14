package com.example.jarvis.selfdev

/**
 * Правила путей для патчей саморазвития. Пределы совпадают с SelfUpgradeManager:
 * не более 30 файлов и 20 000 символов на файл. Чистые строковые правила, без ФС.
 */
object ProjectPathPolicy {

    const val MAX_FILES = 30
    const val MAX_FILE_CHARS = 20_000

    private const val ERROR_ABSOLUTE = "Абсолютные пути запрещены"
    private const val ERROR_SEGMENT = "Путь содержит запрещённый сегмент"
    private const val ERROR_SECRET = "Файл содержит секреты или ключи подписи"
    private const val ERROR_BINARY = "Бинарные файлы и артефакты сборки запрещены"
    private const val ERROR_EMPTY = "Пустой путь"

    private val forbiddenDirNames = setOf(".git", ".gradle", "build", ".idea", ".superpowers", "secrets")

    private val forbiddenFileFragments = listOf(
        "keystore", ".jks", ".keystore", ".p12", ".pfx",
        "local.properties", "signing.properties", "keystore-password", "gradle-wrapper.jar"
    )

    private val forbiddenExtensions = listOf(
        ".apk", ".aab", ".jar", ".so", ".dex", ".class", ".zip", ".png", ".jpg", ".jpeg", ".webp", ".ttf", ".otf"
    )

    fun normalize(rawPath: String): String {
        var path = rawPath.replace('\\', '/').trim()
        while (path.contains("//")) path = path.replace("//", "/")
        while (path.startsWith("./")) path = path.removePrefix("./")
        return path
    }

    /** Текст ошибки или null, если путь допустим. */
    fun validate(rawPath: String): String? {
        val path = normalize(rawPath)
        if (path.isBlank()) return ERROR_EMPTY
        if (path.startsWith("/")) return ERROR_ABSOLUTE
        if (path.length > 1 && path[1] == ':') return ERROR_ABSOLUTE
        if ('\u0000' in path) return ERROR_SEGMENT

        val segments = path.split('/')
        if (segments.any { it.isBlank() || it == "." || it == ".." }) return ERROR_SEGMENT
        if (segments.dropLast(1).any { it in forbiddenDirNames }) return ERROR_SEGMENT
        if (segments.firstOrNull() == ".git") return ERROR_SEGMENT

        val fileName = segments.last().lowercase()
        if (forbiddenFileFragments.any { it in fileName }) return ERROR_SECRET
        if (forbiddenExtensions.any { fileName.endsWith(it) }) return ERROR_BINARY
        return null
    }

    /** Проверка всего патча: лимиты, пути. Возвращает первую ошибку или null. */
    fun validatePatch(files: Map<String, String>): String? {
        if (files.isEmpty()) return "Пустой патч"
        if (files.size > MAX_FILES) return "Патч превышает лимит $MAX_FILES файлов"
        for ((path, content) in files) {
            validate(path)?.let { return "$it: ${normalize(path)}" }
            if (content.length > MAX_FILE_CHARS) return "Файл превышает лимит $MAX_FILE_CHARS символов: ${normalize(path)}"
            if (content.contains('\u0000')) return "Файл содержит бинарные данные: ${normalize(path)}"
        }
        return null
    }
}
