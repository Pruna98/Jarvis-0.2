package com.example.jarvis.security

import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URI
import java.util.UUID
import com.example.jarvis.core.CoordinatorAuthority
import com.example.jarvis.core.CoordinatorCapability

enum class NetworkPurpose { CLOUD_INFERENCE, API_DIAGNOSTIC, MODEL_DOWNLOAD }
enum class OutboundDataClass { LOCAL_ONLY, SYSTEM_INSTRUCTION, TASK_TEXT, DIAGNOSTIC_TEXT, MODEL_ARTIFACT, API_CREDENTIAL, ROOM_DATA, ARCHIVE_DATA, AUDIO_RECORDING, DEVICE_FILE }

class NetworkPermit internal constructor(
    internal val issuer: String,
    internal val taskId: String,
    internal val purpose: NetworkPurpose,
    internal val allowedHosts: Set<String>,
    internal val dataClasses: Set<OutboundDataClass>,
    internal val expiresAtMillis: Long,
    internal val authority: CoordinatorAuthority? = null,
    internal val moduleId: String? = null
)

/**
 * Mandatory outbound HTTP boundary for Jarvis-owned OkHttp clients.
 * Requests without a coordinator/user-action permit, non-HTTPS URLs, unknown hosts,
 * expired permits, or private-data classifications are denied before transmission.
 */
class NetworkSecurityGateway internal constructor(
    private val audit: (taskId: String, detail: String, allowed: Boolean) -> Unit = { _, _, _ -> }
) {
    private val issuer = UUID.randomUUID().toString()

    fun coordinatorCloudPermit(host: String, taskId: String, moduleId: String, authority: CoordinatorAuthority): NetworkPermit {
        require(authority.isAllowed(moduleId, taskId, CoordinatorCapability.CLOUD_REASONING)) { "Координатор не выдал разрешение на облачный запрос." }
        require(taskId.isNotBlank())
        val normalized = normalizeHost(host)
        require(normalized in PROVIDER_HOSTS) { "Облачный адрес отсутствует в списке разрешённых." }
        return permit(taskId, NetworkPurpose.CLOUD_INFERENCE, setOf(normalized),
            setOf(OutboundDataClass.SYSTEM_INSTRUCTION, OutboundDataClass.TASK_TEXT, OutboundDataClass.API_CREDENTIAL), authority, moduleId)
    }

    fun diagnosticPermit(host: String): NetworkPermit {
        val normalized = normalizeHost(host)
        require(normalized in PROVIDER_HOSTS) { "Адрес диагностики не разрешён." }
        return permit("diagnostic", NetworkPurpose.API_DIAGNOSTIC, setOf(normalized),
            setOf(OutboundDataClass.SYSTEM_INSTRUCTION, OutboundDataClass.DIAGNOSTIC_TEXT, OutboundDataClass.API_CREDENTIAL))
    }

    fun userInitiatedModelDownloadPermit(url: String): NetworkPermit {
        val uri = parseHttps(url)
        require(uri.host.lowercase() in MODEL_HOSTS) { "Источник модели не входит в список доверенных." }
        return permit("user-model-download", NetworkPurpose.MODEL_DOWNLOAD, MODEL_HOSTS,
            setOf(OutboundDataClass.MODEL_ARTIFACT))
    }

    fun interceptor(logDecision: Boolean = true): Interceptor = Interceptor { chain ->
        val request = chain.request()
        validate(request, logDecision)
        chain.proceed(request)
    }

    internal fun areOutboundDataClassesAllowed(purpose: NetworkPurpose, classes: Set<OutboundDataClass>): Boolean {
        if (classes.isEmpty()) return false
        val allowed = when (purpose) {
            NetworkPurpose.CLOUD_INFERENCE -> setOf(OutboundDataClass.SYSTEM_INSTRUCTION, OutboundDataClass.TASK_TEXT)
            NetworkPurpose.API_DIAGNOSTIC -> setOf(OutboundDataClass.SYSTEM_INSTRUCTION, OutboundDataClass.DIAGNOSTIC_TEXT)
            NetworkPurpose.MODEL_DOWNLOAD -> emptySet()
        }
        return classes.all { it in allowed }
    }

    internal fun validate(request: Request, logDecision: Boolean = false) {
        val permit = request.tag(NetworkPermit::class.java)
        val bodyBytes = try { request.body?.contentLength() ?: 0L } catch (_: Exception) { -1L }
        try {
            validateRequest(request, permit, bodyBytes)
            if (logDecision) recordDecision(request, permit, bodyBytes, true, "ok")
        } catch (error: IOException) {
            if (logDecision) recordDecision(request, permit, bodyBytes, false, error.message ?: "blocked")
            throw error
        }
    }

    private fun validateRequest(request: Request, permit: NetworkPermit?, bodyBytes: Long) {
        permit ?: throw IOException("Сетевой запрос заблокирован: отсутствует разрешение координатора.")
        val uri = try { URI(request.url.toString()) } catch (error: Exception) {
            throw IOException("Сетевой запрос заблокирован: некорректный адрес.", error)
        }
        if (permit.issuer != issuer || permit.expiresAtMillis < System.currentTimeMillis()) {
            throw IOException("Сетевой запрос заблокирован: разрешение недействительно или истекло.")
        }
        if (!uri.scheme.equals("https", true) || uri.host?.lowercase() !in permit.allowedHosts || (uri.rawQuery != null && permit.purpose != NetworkPurpose.MODEL_DOWNLOAD)) {
            throw IOException("Сетевой запрос заблокирован: протокол или адрес не разрешён.")
        }
        if (permit.purpose == NetworkPurpose.CLOUD_INFERENCE &&
            (permit.authority?.isAllowed(permit.moduleId.orEmpty(), permit.taskId, CoordinatorCapability.CLOUD_REASONING) != true)) {
            throw IOException("Сетевой запрос заблокирован: полномочия координатора отозваны.")
        }
        if (bodyBytes < 0L) throw IOException("Сетевой запрос заблокирован: размер тела запроса неизвестен.")
        when (permit.purpose) {
            NetworkPurpose.CLOUD_INFERENCE -> if (request.method != "POST" || bodyBytes > MAX_CLOUD_BODY_BYTES)
                throw IOException("Сетевой запрос заблокирован: неверный метод или превышен лимит облачного запроса.")
            NetworkPurpose.API_DIAGNOSTIC -> if (request.method != "POST" || bodyBytes > MAX_DIAGNOSTIC_BODY_BYTES)
                throw IOException("Сетевой запрос заблокирован: неверный метод или превышен лимит диагностики.")
            NetworkPurpose.MODEL_DOWNLOAD -> if (request.method != "GET" || request.body != null)
                throw IOException("Сетевой запрос заблокирован: загрузка модели допускает только GET без тела.")
        }
        if (request.header("Cookie") != null || request.header("Proxy-Authorization") != null)
            throw IOException("Сетевой запрос заблокирован: запрещённый заголовок.")
        if (permit.dataClasses.any { it in PRIVATE_DATA_CLASSES }) {
            throw IOException("Сетевой запрос заблокирован: обнаружена запрещённая категория личных данных.")
        }
        val purposeAllowed = when (permit.purpose) {
            NetworkPurpose.CLOUD_INFERENCE -> permit.dataClasses.all {
                it in setOf(OutboundDataClass.SYSTEM_INSTRUCTION, OutboundDataClass.TASK_TEXT, OutboundDataClass.API_CREDENTIAL)
            }
            NetworkPurpose.API_DIAGNOSTIC -> permit.dataClasses.all {
                it in setOf(OutboundDataClass.SYSTEM_INSTRUCTION, OutboundDataClass.DIAGNOSTIC_TEXT, OutboundDataClass.API_CREDENTIAL)
            }
            NetworkPurpose.MODEL_DOWNLOAD -> permit.dataClasses == setOf(OutboundDataClass.MODEL_ARTIFACT)
        }
        if (!purposeAllowed) throw IOException("Сетевой запрос заблокирован: назначение не соответствует данным.")
    }

    private fun recordDecision(request: Request, permit: NetworkPermit?, bytes: Long, allowed: Boolean, reason: String) {
        val safeReason = reason.replace(Regex("[\\r\\n]"), " ").take(160)
        val detail = "purpose=${permit?.purpose ?: "UNKNOWN"} host=${request.url.host} method=${request.method} bytes=$bytes decision=${if (allowed) "ALLOW" else "DENY"} reason=$safeReason"
        runCatching { audit(permit?.taskId ?: "network-unscoped", detail, allowed) }
    }

    private fun permit(
        taskId: String,
        purpose: NetworkPurpose,
        hosts: Set<String>,
        data: Set<OutboundDataClass>,
        authority: CoordinatorAuthority? = null,
        moduleId: String? = null
    ) = NetworkPermit(issuer, taskId, purpose, hosts, data, System.currentTimeMillis() + PERMIT_TTL_MS, authority, moduleId)

    private fun normalizeHost(host: String): String = host.trim().lowercase().also {
        require(it.isNotBlank() && it !in setOf("localhost", "127.0.0.1", "::1"))
    }

    private fun parseHttps(url: String): URI {
        val uri = try { URI(url) } catch (error: Exception) {
            throw IllegalArgumentException("Некорректный URL.", error)
        }
        require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank()) {
            "Разрешены только HTTPS-адреса."
        }
        return uri
    }

    companion object {
        private const val PERMIT_TTL_MS = 120_000L
        private const val MAX_CLOUD_BODY_BYTES = 256L * 1024L
        private const val MAX_DIAGNOSTIC_BODY_BYTES = 8L * 1024L
        private val PROVIDER_HOSTS = setOf(
            "api.openai.com", "api.groq.com", "generativelanguage.googleapis.com"
        )
        // Hugging Face may redirect large artifacts to its documented CDN hosts.
        private val MODEL_HOSTS = setOf(
            "huggingface.co",
            "cas-server.xethub.hf.co", "cas-server.xethub-eu.hf.co",
            "transfer.xethub.hf.co", "transfer.xethub-eu.hf.co",
            "us.aws.cdn.hf.co", "us.gcp.cdn.hf.co",
            "cdn-lfs-us-1.hf.co", "cdn-lfs-eu-1.hf.co"
        )
        private val PRIVATE_DATA_CLASSES = setOf(
            OutboundDataClass.ROOM_DATA, OutboundDataClass.ARCHIVE_DATA,
            OutboundDataClass.AUDIO_RECORDING, OutboundDataClass.DEVICE_FILE, OutboundDataClass.LOCAL_ONLY
        )
    }
}
