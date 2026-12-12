package com.example.jarvis.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.util.concurrent.ConcurrentHashMap

/**
 * In-process authority boundary. Only JarvisEngine (the coordinator) issues grants.
 * Model grants are task-scoped and intentionally exclude archive, device and action access.
 */
enum class CoordinatorCapability {
    LOCAL_REASONING,
    CLOUD_REASONING,
    READ_ARCHIVE,
    READ_DEVICE_FILES,
    EXECUTE_PREAPPROVED_ACTION,
    EXECUTE_CONFIRMED_ACTION
}

data class ModuleGrant(
    val moduleId: String,
    val taskId: String,
    val capabilities: Set<CoordinatorCapability>,
    val expiresAt: Long
)

class CoordinatorAuthority(context: Context) {
    // The archive key never leaves this coordinator-owned vault.
    private val archiveKeyStore = CoordinatorArchiveKeyStore(context.applicationContext)
    internal fun encryptArchiveText(value: String?): String? = value?.let(archiveKeyStore::encryptText)
    internal fun decryptArchiveText(value: String?): String? = value?.let(archiveKeyStore::decryptText)
    internal fun encryptArchiveBytes(value: ByteArray): ByteArray = archiveKeyStore.encryptBytes(value)
    internal fun decryptArchiveBytes(value: ByteArray): ByteArray = archiveKeyStore.decryptBytes(value)

    /** Key presence only; key material is never exposed. */
    fun archiveKeyStatus(): String = try {
        if (archiveKeyStore.keyPresent()) "Ключ архива создан: Android Keystore, AES-256-GCM, не экспортируется."
        else "Ключ архива отсутствует: будет создан при первой шифруемой записи."
    } catch (_: Exception) {
        "Статус ключа архива недоступен."
    }

    private val grants = ConcurrentHashMap<String, ModuleGrant>()

    fun beginTask(taskId: String) {
        grants.keys.removeAll { it.endsWith(":$taskId") }
    }

    fun grantToModule(
        moduleId: String,
        taskId: String,
        capabilities: Set<CoordinatorCapability>,
        durationMs: Long = 120_000L
    ): ModuleGrant {
        require(moduleId.isNotBlank() && taskId.isNotBlank())
        require(durationMs in 1_000L..600_000L)
        require(capabilities.none {
            it == CoordinatorCapability.READ_ARCHIVE ||
                it == CoordinatorCapability.READ_DEVICE_FILES ||
                it == CoordinatorCapability.EXECUTE_PREAPPROVED_ACTION ||
                it == CoordinatorCapability.EXECUTE_CONFIRMED_ACTION
        }) { "Моделям нельзя делегировать доступ к архиву, файлам или выполнение действий." }
        val grant = ModuleGrant(
            moduleId = moduleId,
            taskId = taskId,
            capabilities = capabilities.toSet(),
            expiresAt = System.currentTimeMillis() + durationMs
        )
        grants["$moduleId:$taskId"] = grant
        return grant
    }

    fun isAllowed(moduleId: String, taskId: String, capability: CoordinatorCapability): Boolean {
        val grant = grants["$moduleId:$taskId"] ?: return false
        if (grant.expiresAt < System.currentTimeMillis()) {
            grants.remove("$moduleId:$taskId")
            return false
        }
        return capability in grant.capabilities
    }

    fun revokeTask(taskId: String) {
        grants.keys.removeAll { it.endsWith(":$taskId") }
    }
}


/**
 * One archive-wide AES-256-GCM key and one versioned envelope for active and
 * compressed archive data. The Android Keystore key is non-exportable.
 * Backup/key portability is intentionally not implemented yet.
 */
private class CoordinatorArchiveKeyStore(context: Context) {
    private val keyAlias = "jarvis_archive_master_v1"
    fun keyPresent(): Boolean {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.containsAlias(keyAlias)
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    fun encryptText(value: String): String {
        if (value.startsWith(TEXT_PREFIX)) return value
        val encrypted = encryptBytes(value.toByteArray(Charsets.UTF_8))
        return TEXT_PREFIX + Base64.encodeToString(encrypted, Base64.NO_WRAP)
    }

    fun decryptText(value: String): String {
        if (!value.startsWith(TEXT_PREFIX)) return value
        val encoded = value.removePrefix(TEXT_PREFIX)
        return String(decryptBytes(Base64.decode(encoded, Base64.NO_WRAP)), Charsets.UTF_8)
    }

    fun encryptBytes(value: ByteArray): ByteArray {
        if (hasBinaryPrefix(value)) return value
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(value)
        return BINARY_PREFIX + byteArrayOf(iv.size.toByte()) + iv + encrypted
    }

    fun decryptBytes(value: ByteArray): ByteArray {
        if (!hasBinaryPrefix(value)) return value
        val offset = BINARY_PREFIX.size
        val ivSize = value[offset].toInt() and 0xff
        require(ivSize in 12..16 && value.size > offset + 1 + ivSize) { "Повреждён заголовок архива" }
        val iv = value.copyOfRange(offset + 1, offset + 1 + ivSize)
        val payload = value.copyOfRange(offset + 1 + ivSize, value.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return cipher.doFinal(payload)
    }

    private fun hasBinaryPrefix(value: ByteArray): Boolean =
        value.size >= BINARY_PREFIX.size && value.copyOfRange(0, BINARY_PREFIX.size).contentEquals(BINARY_PREFIX)

    companion object {
        private const val TEXT_PREFIX = "JARVIS-ARCHIVE-V1:"
        private val BINARY_PREFIX = byteArrayOf(0x4a, 0x41, 0x52, 0x56, 0x49, 0x53, 0x01)
    }
}
