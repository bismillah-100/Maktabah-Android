package com.maktabah.search

import org.junit.Assert.assertEquals
import org.junit.Test

class CachedChapterEntriesTest {
    private val entries = CachedChapterEntries(
        listOf(
            ChapterEntry(10, "Bab pertama"),
            ChapterEntry(30, "Bab kedua"),
            ChapterEntry(55, null),
        ),
    )

    @Test
    fun resolvesTheNearestChapterAtOrBeforeContentId() {
        assertEquals("Bab pertama", entries.chapterTitle(10))
        assertEquals("Bab pertama", entries.chapterTitle(29))
        assertEquals("Bab kedua", entries.chapterTitle(30))
        assertEquals("Bab kedua", entries.chapterTitle(54))
    }

    @Test
    fun returnsNullBeforeFirstChapterAndForBlankTitleEntry() {
        assertEquals(null, entries.chapterTitle(9))
        assertEquals(null, entries.chapterTitle(55))
        assertEquals(null, entries.chapterTitle(100))
    }
}
