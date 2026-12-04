package com.example.jarvis.database

/**
 * Removes common credentials and authentication values before an event is persisted.
 * The audit trail records that a sensitive field was present, never its value.
 */
internal object AuditSanitizer {
    private val patterns = listOf(
        Regex("(?i)(password|passwd|пароль|pin|cvv|cvc|api[_ -]?key|token|secret|authorization)(\\\\s+(is|это|равен|:)\\\\s*|\\\\s*[:=]\\\\s*)[^\\\\s,;]+"),
        Regex("(?i)bearer\\s+[A-Za-z0-9._~+/-]+=*"),
        Regex("\\b\\d{12,19}\\b")
    )

    fun sanitize(value: String): String {
        var result = value
        patterns.forEachIndexed { index, pattern ->
            result = pattern.replace(result) { match ->
                if (index == 2) "[номер скрыт]" else {
                    val separator = match.value.indexOfFirst { it == ':' || it == '=' }
                    if (separator >= 0) match.value.substring(0, separator + 1) + " [скрыто]" else "[учётные данные скрыты]"
                }
            }
        }
        return result
    }
}
