package com.example.jarvis.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WakeWordParserTest {
    @Test
    fun acceptsWakeWordAtBeginning() {
        assertEquals("какая погода", extractCommandAfterWakeWord("Джарвис, какая погода?"))
    }

    @Test
    fun acceptsWakeWordAtEnd() {
        assertEquals("какая сегодня погода", extractCommandAfterWakeWord("Какая сегодня погода, Джарвис?"))
    }

    @Test
    fun acceptsWakeWordInMiddle() {
        assertEquals("проверь пожалуйста погоду", extractCommandAfterWakeWord("Проверь, Джарвис, пожалуйста погоду"))
    }

    @Test
    fun rejectsWakeWordInsideAnotherWord() {
        assertNull(extractCommandAfterWakeWord("джарвисовский интерфейс"))
    }

    @Test
    fun rejectsWakeWordWithoutCommand() {
        assertNull(extractCommandAfterWakeWord("Джарвис!"))
    }

    @Test
    fun rejectsPhraseWithoutWakeWord() {
        assertNull(extractCommandAfterWakeWord("Какая сегодня погода?"))
    }
}
