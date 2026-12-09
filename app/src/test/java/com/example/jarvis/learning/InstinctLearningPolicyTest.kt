package com.example.jarvis.learning

import org.junit.Assert.*
import org.junit.Test

class InstinctLearningPolicyTest {
    private fun sample(rating: Int = 5) = RatedExperience(
        goalKey = "kotlin-build-fix", goal = "Исправить сборку Kotlin",
        summary = "Проверить ошибку компиляции и исправить минимальное изменение",
        rating = rating, successful = rating >= 4, note = "Сначала проверять логи"
    )

    @Test fun onePositiveExperienceDoesNotCreateSkill() {
        assertNull(InstinctLearningPolicy.propose(listOf(sample())))
    }

    @Test fun repeatedPositiveExperiencesCreateDisabledReviewCandidate() {
        val draft = InstinctLearningPolicy.propose(listOf(sample(), sample()))
        assertNotNull(draft)
        assertEquals(2, draft!!.evidenceCount)
        assertTrue(draft.confidence >= 0.6)
        assertTrue(draft.prompt.contains("координатора"))
    }

    @Test fun negativeFeedbackDoesNotCreateSkill() {
        assertNull(InstinctLearningPolicy.propose(listOf(sample(2), sample(1))))
    }
}
