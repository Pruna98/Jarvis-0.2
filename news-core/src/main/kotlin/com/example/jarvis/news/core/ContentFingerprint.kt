
package com.example.jarvis.news.core

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

object ContentFingerprint {
    fun sha256(content: String): String {
        val normalizedLineEndings = content
            .replace("\r\n", "\n")
            .replace("\r", "\n")
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(normalizedLineEndings.toByteArray(StandardCharsets.UTF_8))
        val hex = "0123456789abcdef"

        return buildString(digest.size * 2) {
            digest.forEach { byte ->
                val value = byte.toInt() and 0xff
                append(hex[value ushr 4])
                append(hex[value and 0x0f])
            }
        }
    }
}
