package com.example.jarvis.accessibility

import android.content.Context
import java.security.MessageDigest

/**
 * Защита банковских приложений (§9.1 паспорта): пока владелец не задал PIN,
 * гейт не мешает; после задания PIN автоматические действия Джарвиса в
 * банковских приложениях блокируются до разблокировки тем же PIN.
 * Сам PIN нигде не хранится — только SHA-256 с постоянной солью.
 * PIN никогда не передаётся языковой модели или внешним сервисам.
 */
object BankGuardPolicy {
    private val BANK_MARKERS = listOf(
        "sberbank", "tinkoff", "alfabank", "vtb", "gazprombank", "raiffeisen",
        "otpbank", "bank", "sbbol", "tbank"
    )

    private const val SALT = "jarvis-bank-guard-v1:"

    fun isBankPackage(packageName: String): Boolean {
        val pkg = packageName.lowercase()
        return BANK_MARKERS.any { pkg.contains(it) }
    }

    fun hashPin(pin: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest((SALT + pin).toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun matches(pin: String, storedHash: String): Boolean {
        if (storedHash.isBlank()) return false
        val candidate = hashPin(pin).toByteArray(Charsets.UTF_8)
        val expected = storedHash.lowercase().toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(candidate, expected)
    }
}

class BankGuard(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "bank_guard", Context.MODE_PRIVATE
    )

    @Volatile
    private var unlockedSession: Boolean = false

    fun hasPin(): Boolean = prefs.getString(KEY_HASH, "").orEmpty().isNotBlank()

    /** Установка нового PIN сразу открывает сессию. */
    fun setPin(pin: String): Boolean {
        if (pin.length < 4) return false
        prefs.edit().putString(KEY_HASH, BankGuardPolicy.hashPin(pin)).apply()
        unlockedSession = true
        return true
    }

    fun unlock(pin: String): Boolean {
        val stored = prefs.getString(KEY_HASH, "").orEmpty()
        unlockedSession = BankGuardPolicy.matches(pin, stored)
        return unlockedSession
    }

    fun lock() {
        unlockedSession = false
    }

    fun isUnlocked(): Boolean = !hasPin() || unlockedSession

    /** true — действие в этом пакете должно быть заблокировано. */
    fun isBlocked(packageName: String?): Boolean =
        !packageName.isNullOrBlank() && BankGuardPolicy.isBankPackage(packageName) && !isUnlocked()

    fun stateText(): String = when {
        !hasPin() -> "PIN не задан: гейт выключен"
        unlockedSession -> "Разблокировано для этой сессии"
        else -> "Заблокировано: нужен PIN владельца"
    }

    companion object {
        private const val KEY_HASH = "pin_hash"
    }
}
