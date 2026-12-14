package com.example.jarvis.accessibility

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BankGuardPolicyTest {

    @Test
    fun bankPackagesDetected() {
        assertTrue(BankGuardPolicy.isBankPackage("ru.sberbankmobile"))
        assertTrue(BankGuardPolicy.isBankPackage("com.tinkoff.bank"))
        assertTrue(BankGuardPolicy.isBankPackage("ru.alfabank.mobile"))
        assertTrue(BankGuardPolicy.isBankPackage("com.example.MyBankApp"))
    }

    @Test
    fun ordinaryPackagesNotBank() {
        assertFalse(BankGuardPolicy.isBankPackage("com.example.jarvis"))
        assertFalse(BankGuardPolicy.isBankPackage("org.telegram.messenger"))
        assertFalse(BankGuardPolicy.isBankPackage(""))
    }

    @Test
    fun pinHashAndMatch() {
        val hash = BankGuardPolicy.hashPin("4271")
        assertEquals(64, hash.length)
        assertFalse(hash.contains("4271"))
        assertTrue(BankGuardPolicy.matches("4271", hash))
        assertFalse(BankGuardPolicy.matches("4272", hash))
        assertFalse(BankGuardPolicy.matches("4271", ""))
    }

    @Test
    fun hashIsDeterministic() {
        assertEquals(BankGuardPolicy.hashPin("0000"), BankGuardPolicy.hashPin("0000"))
    }
}
