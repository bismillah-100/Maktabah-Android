package com.maktabah.models

import androidx.compose.runtime.Immutable

@Immutable
data class SearchResult(
    val contentId: Int,
    val bookId: Int,
    val text: String,
    val page: Int,
    val part: Int,
    val remainingCount: Int = 0,
    val chapterTitle: String? = null,
)

@Immutable
data class BookResultGroup(
    val bookId: Int,
    val bookName: String,
    val archiveId: Int,
    val results: List<SearchResult>,
)
