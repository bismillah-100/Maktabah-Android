package com.maktabah.ui.search

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maktabah.R
import com.maktabah.models.SearchMode
import com.maktabah.models.SnippetResult
import com.maktabah.search.SearchHitResolver
import com.maktabah.ui.common.InsetGroupedItem
import com.maktabah.ui.common.RemainingCountBadge
import com.maktabah.ui.common.SwipeToDeleteBox
import com.maktabah.utils.convertToArabicDigits

/**
 * One search-result row, shared by the library search overlay and the in-book search sheet.
 * Resolves the snippet, chapter title, remaining count and highlight ranges through
 * [SearchHitResolver]'s caches, so both hosts render identical content.
 */
@Composable
fun LazyItemScope.SearchResultRow(
    bookId: Int,
    contentId: Int,
    archiveId: Int,
    index: Int,
    lastIndex: Int,
    searchKeywords: List<String>,
    searchMode: SearchMode,
    nearDistance: Int,
    onClick: () -> Unit,
    part: Int? = null,
    page: Int? = null,
    cachedSnippet: String? = null,
    cachedRemainingCount: Int = 0,
    cachedChapterTitle: String? = null,
    onDelete: (() -> Unit)? = null,
    canStartSwipe: () -> Boolean = { true },
) {
    val context = LocalContext.current
    val packedId = (bookId.toLong() shl 32) or (contentId.toLong() and 0xFFFFFFFFL)
    val hasCachedSnippet = !cachedSnippet.isNullOrEmpty()

    val cachedHit = remember(packedId, searchKeywords, searchMode, nearDistance) {
        SearchHitResolver.getCachedHit(packedId, searchKeywords, searchMode, nearDistance)
    }
    var snippetText by remember(packedId, cachedSnippet, searchKeywords, searchMode, nearDistance) {
        mutableStateOf(cachedSnippet?.takeIf { it.isNotEmpty() } ?: cachedHit?.snippet ?: "")
    }
    var remainingCount by remember(packedId, cachedSnippet, cachedRemainingCount, searchKeywords, searchMode, nearDistance) {
        mutableStateOf(if (hasCachedSnippet) cachedRemainingCount else cachedHit?.remainingCount ?: 0)
    }
    var chapterTitle by remember(packedId, cachedChapterTitle) {
        mutableStateOf(cachedChapterTitle ?: SearchHitResolver.getCachedChapterTitle(packedId))
    }
    var highlightRanges by remember(packedId, snippetText, searchKeywords, searchMode, nearDistance) {
        mutableStateOf(
            if (snippetText.isNotEmpty()) {
                SearchHitResolver.getCachedHighlightRanges(packedId, snippetText, searchKeywords, searchMode, nearDistance)
            } else {
                emptyList()
            }
        )
    }

    LaunchedEffect(packedId, archiveId, searchKeywords, searchMode, nearDistance, cachedSnippet, cachedRemainingCount) {
        if (snippetText.isEmpty() || chapterTitle.isNullOrBlank()) {
            SearchHitResolver.resolveHit(
                context = context,
                bookId = bookId,
                contentId = contentId,
                archiveId = archiveId,
                searchKeywords = searchKeywords,
                mode = searchMode,
                nearDistance = nearDistance,
                cachedSnippet = cachedSnippet?.takeIf { it.isNotEmpty() }?.let { SnippetResult(it, cachedRemainingCount) },
            )?.let {
                snippetText = it.snippet
                remainingCount = it.remainingCount
                chapterTitle = it.chapterTitle
            }
        }
    }

    LaunchedEffect(packedId, snippetText, searchKeywords, searchMode, nearDistance) {
        if (snippetText.isNotEmpty() && highlightRanges == null) {
            highlightRanges = SearchHitResolver.resolveHighlightRanges(packedId, snippetText, searchKeywords, searchMode, nearDistance)
        }
    }

    val formattedPage = remember(part, page) {
        if (part == null || page == null) null else "ج $part — ص $page".convertToArabicDigits()
    }

    val shape = when {
        index == 0 && lastIndex == 0 -> RoundedCornerShape(30.dp)
        index == 0 -> RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
        index == lastIndex -> RoundedCornerShape(bottomStart = 30.dp, bottomEnd = 30.dp)
        else -> RoundedCornerShape(0.dp)
    }

    val row: @Composable () -> Unit = {
        InsetGroupedItem(
            index = index,
            lastIndex = lastIndex,
            onClick = onClick,
            color = MaterialTheme.colorScheme.surface,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            dividerStartPadding = Dp.Hairline,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (snippetText.isNotEmpty()) {
                    val highlightedText = remember(snippetText, highlightRanges) {
                        buildHighlightedAnnotatedString(
                            text = snippetText,
                            ranges = highlightRanges ?: emptyList(),
                        )
                    }
                    Text(
                        text = highlightedText,
                        style = MaterialTheme.typography.bodyMedium,
                        lineHeight = 22.sp,
                        maxLines = 3,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text(
                        text = "...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        maxLines = 1,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = chapterTitle ?: "-",
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Start,
                            maxLines = 1,
                            color = MaterialTheme.colorScheme.secondary,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (formattedPage != null) {
                            Text(
                                text = formattedPage,
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = TextAlign.Start,
                                maxLines = 1,
                                color = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                    if (remainingCount > 0) {
                        Spacer(modifier = Modifier.width(28.dp))
                        RemainingCountBadge(count = remainingCount)
                    }
                }
            }
        }
    }

    if (onDelete == null) {
        row()
    } else {
        SwipeToDeleteBox(
            onDismiss = onDelete,
            modifier = Modifier.animateItem(),
            canStartSwipe = canStartSwipe,
            backgroundModifier = Modifier.padding(horizontal = 16.dp),
            shape = shape,
            revealedWidthOffset = 16.dp,
            contentDescription = stringResource(R.string.reader_ann_editor_delete),
            iconSize = 38.dp,
        ) {
            row()
        }
    }
}
