
package com.example.jarvis.news.core

import java.net.IDN
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

object CanonicalUrl {
    private val trackingParameters = setOf(
        "fbclid",
        "gclid",
        "mc_cid",
        "mc_eid"
    )

    fun normalize(rawUrl: String): String {
        require(rawUrl.isNotBlank()) { "URL must not be blank" }

        val uri = try {
            URI(rawUrl.trim()).normalize()
        } catch (exception: Exception) {
            throw IllegalArgumentException("Invalid URL", exception)
        }

        val scheme = uri.scheme?.lowercase()
            ?: throw IllegalArgumentException("URL scheme is required")

        require(scheme == "http" || scheme == "https") {
            "Only HTTP and HTTPS URLs are accepted"
        }
        require(uri.rawUserInfo == null) {
            "URLs containing user information are not accepted"
        }

        val rawHost = uri.host
            ?: throw IllegalArgumentException("A valid URL host is required")
        val host = if (rawHost.contains(":")) {
            rawHost.lowercase()
        } else {
            IDN.toASCII(rawHost).lowercase()
        }

        val port = when {
            scheme == "http" && uri.port == 80 -> -1
            scheme == "https" && uri.port == 443 -> -1
            else -> uri.port
        }

        val authorityHost = if (host.contains(":")) {
            if (host.startsWith("[")) host else "[$host]"
        } else {
            host
        }
        val authority = if (port >= 0) "$authorityHost:$port" else authorityHost

        val path = uri.rawPath?.ifEmpty { "/" } ?: "/"
        val queryParts = uri.rawQuery
            ?.split("&")
            ?.filterNot { part ->
                val rawKey = part.substringBefore("=")
                val decodedKey = try {
                    URLDecoder.decode(rawKey, StandardCharsets.UTF_8)
                } catch (_: IllegalArgumentException) {
                    rawKey
                }
                val key = decodedKey.lowercase()
                key.startsWith("utm_") || key in trackingParameters
            }
            .orEmpty()
        val query = queryParts.joinToString("&").takeIf { it.isNotEmpty() }

        return buildString {
            append(scheme)
            append("://")
            append(authority)
            append(path)
            if (query != null) {
                append('?')
                append(query)
            }
        }
    }
}
