package com.maktabah.search

internal data class ChapterEntry(
    val id: Int,
    val title: String?,
)

internal class CachedChapterEntries(
    private val entries: List<ChapterEntry>,
) {
    fun chapterTitle(contentId: Int): String? {
        var low = 0
        var high = entries.lastIndex
        var candidate = -1

        while (low <= high) {
            val mid = low + (high - low) / 2
            if (entries[mid].id <= contentId) {
                candidate = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }

        return entries.getOrNull(candidate)?.title?.takeIf { it.isNotBlank() }
    }
}
