package com.example.jarvis.learning

data class RatedExperience(
    val goalKey: String,
    val goal: String,
    val summary: String,
    val rating: Int,
    val successful: Boolean,
    val note: String
)

data class LearnedSkillDraft(
    val name: String,
    val description: String,
    val prompt: String,
    val confidence: Double,
    val evidenceCount: Int
)

/**
 * Local-only, feedback-driven learning policy.
 * A single positive rating is not enough to create a skill; two independently rated
 * successful experiences are required. Generated skills remain disabled for review.
 */
object InstinctLearningPolicy {
    fun propose(experiences: List<RatedExperience>): LearnedSkillDraft? {
        val eligible = experiences.filter {
            it.goalKey.isNotBlank() && it.rating >= 4 && it.successful &&
                it.summary.isNotBlank() && it.goal.isNotBlank()
        }
        val group = eligible.groupBy { it.goalKey }.maxByOrNull { it.value.size } ?: return null
        val samples = group.value
        if (samples.size < 2) return null
        val latest = samples.maxBy { it.rating }
        val evidenceCount = samples.size
        val confidence = (0.45 + evidenceCount * 0.1).coerceAtMost(0.9)
        val note = samples.map { it.note }.filter { it.isNotBlank() }.distinct().take(3)
        val instruction = buildString {
            append("Применяй только к похожей цели: ").append(latest.goal).append(". ")
            append("Используй подтверждённый сценарий: ").append(latest.summary).append(". ")
            if (note.isNotEmpty()) append("Учти обратную связь: ").append(note.joinToString("; ")).append(". ")
            append("Не выполняй действия без разрешений координатора и подтверждений пользователя.")
        }
        return LearnedSkillDraft(
            name = "Learned instinct: " + group.key.take(70),
            description = "Кандидат локального навыка на основе $evidenceCount положительно оценённых сценариев. Уверенность: %.2f".format(java.util.Locale.ROOT, confidence),
            prompt = instruction,
            confidence = confidence,
            evidenceCount = evidenceCount
        )
    }
}
