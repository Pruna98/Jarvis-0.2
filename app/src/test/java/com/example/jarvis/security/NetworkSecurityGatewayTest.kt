package com.example.jarvis.security

import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test

class NetworkSecurityGatewayTest {
    private val gateway = NetworkSecurityGateway()

    @Test fun missingPermitIsRejected() {
        val request = Request.Builder().url("https://api.openai.com/v1/chat/completions").build()
        assertThrows(java.io.IOException::class.java) { gateway.validate(request) }
    }

    @Test fun diagnosticPermitAllowsOnlyApprovedProvider() {
        val permit = gateway.diagnosticPermit("api.openai.com")
        val request = Request.Builder().url("https://api.openai.com/v1/chat/completions")
            .post(okhttp3.RequestBody.create(null, ByteArray(0)))
            .tag(NetworkPermit::class.java, permit).build()
        gateway.validate(request)
    }

    @Test fun privateDataClassificationIsRejected() {
        val permit = gateway.diagnosticPermit("api.openai.com")
        val forged = NetworkPermit(permit.issuer, permit.taskId, permit.purpose, permit.allowedHosts,
            setOf(OutboundDataClass.ARCHIVE_DATA), permit.expiresAtMillis)
        val request = Request.Builder().url("https://api.openai.com/v1/chat/completions")
            .post(okhttp3.RequestBody.create(null, ByteArray(0)))
            .tag(NetworkPermit::class.java, forged).build()
        assertThrows(java.io.IOException::class.java) { gateway.validate(request) }
    }

    @Test fun nonHttpsAndUnapprovedHostAreRejected() {
        val permit = gateway.diagnosticPermit("api.openai.com")
        val http = Request.Builder().url("http://api.openai.com/v1/chat/completions")
            .post(okhttp3.RequestBody.create(null, ByteArray(0)))
            .tag(NetworkPermit::class.java, permit).build()
        val unknown = Request.Builder().url("https://example.com/data")
            .post(okhttp3.RequestBody.create(null, ByteArray(0)))
            .tag(NetworkPermit::class.java, permit).build()
        assertThrows(java.io.IOException::class.java) { gateway.validate(http) }
        assertThrows(java.io.IOException::class.java) { gateway.validate(unknown) }
    }

    @Test fun permitsCannotBeReusedAcrossGatewayInstances() {
        val first = NetworkSecurityGateway()
        val second = NetworkSecurityGateway()
        val permit = first.diagnosticPermit("api.openai.com")
        val request = Request.Builder().url("https://api.openai.com/v1/chat/completions")
            .post(okhttp3.RequestBody.create(null, ByteArray(0)))
            .tag(NetworkPermit::class.java, permit).build()
        assertThrows(java.io.IOException::class.java) { second.validate(request) }
    }

    @Test fun oversizedDiagnosticPayloadIsRejected() {
        val permit = gateway.diagnosticPermit("api.openai.com")
        val request = Request.Builder().url("https://api.openai.com/v1/chat/completions")
            .post(okhttp3.RequestBody.create(null, ByteArray(9 * 1024)))
            .tag(NetworkPermit::class.java, permit).build()
        assertThrows(java.io.IOException::class.java) { gateway.validate(request) }
    }

    @Test fun queryParametersAreRejected() {
        val permit = gateway.diagnosticPermit("api.openai.com")
        val request = Request.Builder().url("https://api.openai.com/v1/chat/completions?key=leak")
            .post(okhttp3.RequestBody.create(null, ByteArray(0)))
            .tag(NetworkPermit::class.java, permit).build()
        assertThrows(java.io.IOException::class.java) { gateway.validate(request) }
    }

    @Test fun signedModelDownloadRedirectUsesDocumentedHuggingFaceCdnHost() {
        val permit = gateway.userInitiatedModelDownloadPermit("https://huggingface.co/model/file?token=signed")
        val request = Request.Builder().url("https://cdn-lfs-eu-1.hf.co/model/file?token=signed")
            .get().tag(NetworkPermit::class.java, permit).build()
        gateway.validate(request)
    }

    @Test fun outboundMessageClassesArePurposeScoped() {
        assertTrue(gateway.areOutboundDataClassesAllowed(
            NetworkPurpose.CLOUD_INFERENCE,
            setOf(OutboundDataClass.SYSTEM_INSTRUCTION, OutboundDataClass.TASK_TEXT)
        ))
        assertFalse(gateway.areOutboundDataClassesAllowed(
            NetworkPurpose.CLOUD_INFERENCE,
            setOf(OutboundDataClass.LOCAL_ONLY)
        ))
        assertFalse(gateway.areOutboundDataClassesAllowed(
            NetworkPurpose.CLOUD_INFERENCE,
            setOf(OutboundDataClass.DIAGNOSTIC_TEXT)
        ))
        assertTrue(gateway.areOutboundDataClassesAllowed(
            NetworkPurpose.API_DIAGNOSTIC,
            setOf(OutboundDataClass.DIAGNOSTIC_TEXT)
        ))
    }

    @Test fun modelDownloadRejectsUntrustedSource() {
        assertThrows(IllegalArgumentException::class.java) {
            gateway.userInitiatedModelDownloadPermit("https://example.com/model.bin")
        }
    }
}
