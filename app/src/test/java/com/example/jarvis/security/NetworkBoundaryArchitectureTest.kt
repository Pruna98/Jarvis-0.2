package com.example.jarvis.security

import java.nio.file.Files
import java.nio.file.Paths
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkBoundaryArchitectureTest {
    @Test fun directNetworkClientsAreLimitedToGatewayAdapters() {
        val root = Paths.get("src/main/java")
        assertTrue("Android source tree was not found from the app module test task", Files.isDirectory(root))
        val violations = mutableListOf<String>()
        val allowedOkHttpFiles = setOf(
            "com/example/jarvis/ai/LlmClient.kt",
            "com/example/jarvis/ai/GemmaModelStore.kt"
        )
        val directClientPatterns = listOf(
            Regex("""OkHttpClient\s*\.\s*Builder"""),
            Regex("""HttpURLConnection"""),
            Regex("""URL\s*\([^)]*\)\s*\.\s*openConnection"""),
            Regex("""Socket\s*\("""),
            Regex("""ServerSocket\s*\("""),
            Regex("""WebSocketListener"""),
            Regex("""Retrofit\s*\.\s*Builder"""),
            Regex("""HttpClient\s*\(""")
        )
        Files.walk(root).use { paths ->
            paths.filter { Files.isRegularFile(it) && it.toString().endsWith(".kt") }.forEach { path ->
                val relative = root.relativize(path).toString()
                val source = Files.readString(path)
                if (directClientPatterns.first().containsMatchIn(source) && relative !in allowedOkHttpFiles) {
                    violations += "$relative: direct OkHttp client construction"
                }
                if (directClientPatterns.drop(1).any { it.containsMatchIn(source) }) {
                    violations += "$relative: non-gateway network primitive"
                }
            }
        }
        assertTrue("Network boundary bypass candidates: \${violations.joinToString()}", violations.isEmpty())
    }
}
