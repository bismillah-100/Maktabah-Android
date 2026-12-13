package com.maktabah.models

import androidx.compose.runtime.Immutable

@Immutable
data class SnippetResult(
    val text: String,
    val remainingCount: Int = 0,
)
