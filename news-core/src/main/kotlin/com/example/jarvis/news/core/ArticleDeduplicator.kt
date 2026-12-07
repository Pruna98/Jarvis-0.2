
package com.example.jarvis.news.core

enum class ArticleMatchKind {
    SAME_PUBLICATION,
    SAME_SOURCE_CONTENT,
    SYNDICATED_COPY_CANDIDATE,
    NEW_ARTICLE
}

data class ArticleDeduplicationResult(
    val kind: ArticleMatchKind,
    val matchedArticleIds: List<String>
)

object ArticleDeduplicator {
    fun classify(
        incoming: ArticleRecord,
        existing: Collection<ArticleRecord>
    ): ArticleDeduplicationResult {
        val sameUrl = existing
            .filter { it.canonicalUrl == incoming.canonicalUrl }
            .sortedBy { it.id }

        if (sameUrl.isNotEmpty()) {
            return ArticleDeduplicationResult(
                ArticleMatchKind.SAME_PUBLICATION,
                sameUrl.map { it.id }
            )
        }

        val sameSourceContent = existing
            .filter {
                it.sourceId == incoming.sourceId &&
                    it.contentSha256 == incoming.contentSha256
            }
            .sortedBy { it.id }

        if (sameSourceContent.isNotEmpty()) {
            return ArticleDeduplicationResult(
                ArticleMatchKind.SAME_SOURCE_CONTENT,
                sameSourceContent.map { it.id }
            )
        }

        val syndicatedCandidates = existing
            .filter {
                it.sourceId != incoming.sourceId &&
                    it.contentSha256 == incoming.contentSha256
            }
            .sortedBy { it.id }

        if (syndicatedCandidates.isNotEmpty()) {
            return ArticleDeduplicationResult(
                ArticleMatchKind.SYNDICATED_COPY_CANDIDATE,
                syndicatedCandidates.map { it.id }
            )
        }

        return ArticleDeduplicationResult(
            ArticleMatchKind.NEW_ARTICLE,
            emptyList()
        )
    }
}
