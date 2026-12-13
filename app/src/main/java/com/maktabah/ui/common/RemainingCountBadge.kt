package com.maktabah.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.maktabah.utils.convertToArabicDigits

@Composable
fun RemainingCountBadge(
    count: Int,
    modifier: Modifier = Modifier,
) {
    if (count <= 0) return

    val color = MaterialTheme.colorScheme.onSurface
    val label = remember(count) { "+ $count".convertToArabicDigits() }
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        maxLines = 1,
        modifier = modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, color.copy(alpha = 0.3f), CircleShape)
            .padding(horizontal = 7.dp, vertical = 3.dp),
    )
}
