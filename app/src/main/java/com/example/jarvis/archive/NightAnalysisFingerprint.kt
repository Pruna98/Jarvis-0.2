package com.example.jarvis.archive

import com.example.jarvis.database.ArchiveEntryEntity
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest

/**
 * Versioned, unambiguous fingerprint of every archive field used to identify a batch.
 * Length-prefix encoding avoids delimiter ambiguity and does not rely on String.hashCode().
 */
internal object NightAnalysisFingerprint {
    fun forEntries(entries: List<ArchiveEntryEntity>): String {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeString("jarvis-night-analysis-batch-v2")
            output.writeInt(entries.size)
            entries.forEach { entry ->
                output.writeLong(entry.id)
                output.writeString(entry.category)
                output.writeNullableString(entry.contactName)
                output.writeString(entry.title)
                output.writeLong(entry.createdAt)
                output.writeBoolean(entry.important)
                output.writeNullableString(entry.audioFilePath)
                output.writeString(entry.content)
            }
        }
        return sha256(bytes.toByteArray())
    }

    fun forText(namespace: String, value: String): String {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeString(namespace)
            output.writeString(value)
        }
        return sha256(bytes.toByteArray())
    }

    private fun DataOutputStream.writeString(value: String) {
        val encoded = value.toByteArray(Charsets.UTF_8)
        writeInt(encoded.size)
        write(encoded)
    }

    private fun DataOutputStream.writeNullableString(value: String?) {
        writeBoolean(value != null)
        if (value != null) writeString(value)
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
