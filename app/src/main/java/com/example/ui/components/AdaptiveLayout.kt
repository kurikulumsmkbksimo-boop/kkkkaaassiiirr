package com.example.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class AdaptiveWidthClass {
    COMPACT,
    MEDIUM,
    EXPANDED
}

fun adaptiveWidthClass(availableWidth: Dp): AdaptiveWidthClass = when {
    availableWidth >= 840.dp -> AdaptiveWidthClass.EXPANDED
    availableWidth >= 600.dp -> AdaptiveWidthClass.MEDIUM
    else -> AdaptiveWidthClass.COMPACT
}

fun adaptivePosThumbnailColumns(availableWidth: Dp): Int = when {
    availableWidth >= 980.dp -> 5
    availableWidth >= 740.dp -> 4
    availableWidth >= 500.dp -> 3
    else -> 2
}

fun adaptivePosListColumns(availableWidth: Dp): Int =
    if (availableWidth >= 640.dp) 2 else 1

fun adaptiveQuickMenuColumns(availableWidth: Dp): Int = when {
    availableWidth >= 860.dp -> 4
    availableWidth >= 580.dp -> 3
    else -> 2
}

@Composable
fun AdaptiveCenteredPane(
    maxWidth: Dp = 960.dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = maxWidth)
                .fillMaxWidth()
                .fillMaxHeight()
        ) {
            content()
        }
    }
}
