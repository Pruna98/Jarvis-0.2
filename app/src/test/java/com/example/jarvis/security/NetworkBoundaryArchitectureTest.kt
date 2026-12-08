package com.example.jarvis.security

import java.nio.file.Files
import java.nio.file.Paths
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkBoundaryArchitectureTest {
    @Test fun directNetworkClientsAreLimitedToGatewayAdapters() {
        val sourceRoots = listOf(Paths.get("src/main/java"), Paths.get("../news-core/src/main/kotlin"))
        assertTrue("Android source tree was not found from the app module test task", Files.isDirectory(sourceRoots[0]))
        assertTrue("News core source tree was not found from the app module test task", Files.isDirectory(sourceRoots[1]))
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
        sourceRoots.forEach { root ->
            Files.walk(root).use { paths ->
                paths.filter { Files.isRegularFile(it) && (it.toString().endsWith(".kt") || it.toString().endsWith(".java")) }.forEach { path ->
                    val relative = root.relativize(path).toString()
                    val source = String(Files.readAllBytes(path), Charsets.UTF_8)
                    val allowed = root == sourceRoots[0] && relative in allowedOkHttpFiles
                    if (directClientPatterns.first().containsMatchIn(source) && !allowed) {
                        violations += "$relative: direct OkHttp client construction"
                    }
                    if (directClientPatterns.drop(1).any { it.containsMatchIn(source) }) {
                        violations += "$relative: non-gateway network primitive"
                    }
                }
            }
        }
        assertTrue("Network boundary bypass candidates: ${violations.joinToString()}", violations.isEmpty())
    }
}
