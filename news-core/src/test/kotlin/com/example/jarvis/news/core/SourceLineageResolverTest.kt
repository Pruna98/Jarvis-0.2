
package com.example.jarvis.news.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SourceLineageResolverTest {
    @Test
    fun sameDeclaredOriginIsNotCountedAsIndependent() {
        val first = NewsSource("a", "Outlet A", "wire-1")
        val second = NewsSource("b", "Outlet B", "wire-1")

        assertEquals(
            SourceOriginRelation.SAME_DECLARED_ORIGIN,
            SourceLineageResolver.classify(first, second)
        )
    }

    @Test
    fun missingOriginInformationRemainsUnknown() {
        val first = NewsSource("a", "Outlet A", null)
        val second = NewsSource("b", "Outlet B", "wire-2")

        assertEquals(
            SourceOriginRelation.UNKNOWN,
            SourceLineageResolver.classify(first, second)
        )
    }

    @Test
    fun differentDeclaredGroupsAreNotAutomaticallyCalledIndependent() {
        val first = NewsSource("a", "Outlet A", "origin-a")
        val second = NewsSource("b", "Outlet B", "origin-b")

        assertEquals(
            SourceOriginRelation.DISTINCT_DECLARED_ORIGIN_GROUPS,
            SourceLineageResolver.classify(first, second)
        )
    }
}
