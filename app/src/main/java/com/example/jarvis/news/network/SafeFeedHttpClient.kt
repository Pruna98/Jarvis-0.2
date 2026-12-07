package com.example.jarvis.news.network

import com.example.jarvis.news.data.NewsSourceEntity
import com.example.jarvis.news.data.NewsFeedCheckpointEntity
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.util.concurrent.TimeUnit

data class SafeFeedResponse(
    val finalUrl: String,
    val statusCode: Int,
    val contentType: String,
    val body: ByteArray,
    val etag: String?,
    val lastModified: String?
)

class SafeFeedHttpClient(
    private val resolver: (String) -> List<InetAddress> = { host -> InetAddress.getAllByName(host).toList() }
) {
    fun fetch(source: NewsSourceEntity, checkpoint: NewsFeedCheckpointEntity? = null): SafeFeedResponse {
        val approved = FeedEndpointPolicy.validate(source)
        var current = approved.uri
        var redirects = 0

        while (true) {
            val host = current.host.lowercase()
            if (host != approved.host) {
                throw FeedPolicyException("Redirect target is outside the approved exact host")
            }
            val addresses = try {
                resolver(host)
            } catch (error: Exception) {
                throw IOException("DNS resolution failed for approved feed host", error)
            }
            PublicAddressPolicy.requireAllPublic(addresses)

            val pinnedDns = Dns { requestedHost ->
                if (!requestedHost.equals(host, ignoreCase = true)) {
                    throw IOException("Unexpected DNS lookup for a different host")
                }
                addresses
            }
            // A fresh client per hop prevents connection-pool reuse across DNS validations.
            val client = OkHttpClient.Builder()
                .dns(pinnedDns)
                .proxy(Proxy.NO_PROXY)
                .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(TOTAL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .build()

            val request = Request.Builder()
                .url(current.toURL())
                .header("Accept", "application/rss+xml, application/atom+xml, application/rdf+xml, application/xml, text/xml")
                .header("Accept-Encoding", "identity")
                .header("User-Agent", "Jarvis-NewsIntelligence/0.1")
                .apply {
                    checkpoint?.etag?.let { header("If-None-Match", it) }
                    checkpoint?.lastModified?.let { header("If-Modified-Since", it) }
                }
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (response.isRedirect) {
                    if (redirects >= MAX_REDIRECTS) {
                        throw FeedPolicyException("Feed exceeded the redirect limit")
                    }
                    val location = response.header("Location")
                        ?: throw FeedPolicyException("Redirect response has no Location header")
                    val next = current.resolve(location)
                    if (!next.scheme.equals("https", ignoreCase = true) ||
                        next.host?.equals(approved.host, ignoreCase = true) != true ||
                        (if (next.port == -1) 443 else next.port) != 443 ||
                        next.rawUserInfo != null || next.rawFragment != null
                    ) {
                        throw FeedPolicyException("Redirect target violates HTTPS host policy")
                    }
                    current = next
                    redirects++
                    return@use
                }

                if (response.code == 304) {
                    return SafeFeedResponse(
                        finalUrl = current.toString(),
                        statusCode = 304,
                        contentType = "not-modified",
                        body = ByteArray(0),
                        etag = response.header("ETag") ?: checkpoint?.etag,
                        lastModified = response.header("Last-Modified") ?: checkpoint?.lastModified
                    )
                }
                if (response.code != 200) {
                    throw IOException("Feed endpoint returned HTTP ${response.code}; only a complete HTTP 200 response is accepted")
                }
                val body = response.body ?: throw IOException("Feed response body is empty")
                val contentType = body.contentType()?.let {
                    listOfNotNull(it.type, it.subtype).joinToString("/")
                }?.lowercase() ?: throw FeedPolicyException("Feed response has no Content-Type")
                if (contentType !in ALLOWED_CONTENT_TYPES) {
                    throw FeedPolicyException("Unsupported feed Content-Type: $contentType")
                }
                val encoding = response.header("Content-Encoding")
                if (!encoding.isNullOrBlank() && !encoding.equals("identity", true)) {
                    throw FeedPolicyException("Compressed feed responses are disabled by policy")
                }
                val bytes = readBounded(body.byteStream())
                return SafeFeedResponse(
                    finalUrl = current.toString(),
                    statusCode = response.code,
                    contentType = contentType,
                    body = bytes,
                    etag = response.header("ETag"),
                    lastModified = response.header("Last-Modified")
                )
            }

            // The redirect branch exits the response scope and resolves/pins the next hop.
            if (redirects > 0) continue
        }
    }

    private fun readBounded(input: java.io.InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        input.use { stream ->
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (output.size() + read > MAX_RESPONSE_BYTES) {
                    throw FeedPolicyException("Feed response exceeds the 2 MiB limit")
                }
                output.write(buffer, 0, read)
            }
        }
        return output.toByteArray()
    }

    companion object {
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
        const val MAX_REDIRECTS = 3
        private const val CONNECT_TIMEOUT_SECONDS = 5L
        private const val READ_TIMEOUT_SECONDS = 10L
        private const val TOTAL_TIMEOUT_SECONDS = 20L
        private val ALLOWED_CONTENT_TYPES = setOf(
            "application/rss+xml",
            "application/atom+xml",
            "application/rdf+xml",
            "application/xml",
            "text/xml"
        )
    }
}
