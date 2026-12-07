
package com.example.jarvis.news.core

enum class SourceOriginRelation {
    SAME_SOURCE,
    SAME_DECLARED_ORIGIN,
    DISTINCT_DECLARED_ORIGIN_GROUPS,
    UNKNOWN
}

object SourceLineageResolver {
    fun classify(first: NewsSource, second: NewsSource): SourceOriginRelation {
        if (first.id == second.id) {
            return SourceOriginRelation.SAME_SOURCE
        }

        val firstGroup = first.declaredOriginGroupId
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val secondGroup = second.declaredOriginGroupId
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        if (firstGroup == null || secondGroup == null) {
            return SourceOriginRelation.UNKNOWN
        }

        return if (firstGroup == secondGroup) {
            SourceOriginRelation.SAME_DECLARED_ORIGIN
        } else {
            SourceOriginRelation.DISTINCT_DECLARED_ORIGIN_GROUPS
        }
    }
}
