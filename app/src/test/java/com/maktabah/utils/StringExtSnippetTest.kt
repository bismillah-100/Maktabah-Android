package com.maktabah.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StringExtSnippetTest {
    @Test
    fun snippetAroundReturnsThreeClustersAndCountsTheRest() {
        val text = repeatedBlocks(5) { index ->
            "مقدمة $index ${"حشو ".repeat(8)} كلمة ${"نهاية ".repeat(8)}"
        }

        val result = text.snippetAround(listOf("كلمة"), contextLength = 8)

        assertEquals(2, result.text.split(" ~ ").size - 1)
        assertEquals(2, result.remainingCount)
    }

    @Test
    fun snippetNearReturnsThreeClustersAndCountsTheRest() {
        val text = repeatedBlocks(5) { index ->
            "مقدمة $index ${"حشو ".repeat(8)} عنوان وسط هدف ${"نهاية ".repeat(8)}"
        }

        val result = text.snippetNear(listOf("عنوان", "هدف"), nearDistance = 1, contextLength = 8)

        assertEquals(2, result.text.split(" ~ ").size - 1)
        assertEquals(2, result.remainingCount)
    }

    @Test
    fun snippetsHaveNoRemainingCountForAtMostThreeClustersOrFallback() {
        val text = repeatedBlocks(3) { index ->
            "مقدمة $index ${"حشو ".repeat(8)} كلمة ${"نهاية ".repeat(8)}"
        }

        assertEquals(0, text.snippetAround(listOf("كلمة"), contextLength = 8).remainingCount)
        val nearText = repeatedBlocks(3) { index ->
            "مقدمة $index ${"حشو ".repeat(8)} عنوان وسط هدف ${"نهاية ".repeat(8)}"
        }
        assertEquals(0, nearText.snippetNear(listOf("عنوان", "هدف"), nearDistance = 1, contextLength = 8).remainingCount)

        val fallback = "هذا نص لا يحتوي على كلمة البحث المطلوبة"
            .snippetAround(listOf("غيرموجودة"), contextLength = 8)
        assertEquals(0, fallback.remainingCount)
        assertTrue(fallback.text.isNotEmpty())
    }

    private fun repeatedBlocks(count: Int, block: (Int) -> String): String =
        (0 until count).joinToString(separator = " ${"فاصل ".repeat(8)} ", transform = block)
}
