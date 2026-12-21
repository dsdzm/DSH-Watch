package com.dshwatch.ui.m3e

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/** Wear geometry shared by every M3E page. Keep layout decisions in one place. */
internal object M3eWearTokens {
    val screenInset = 12.dp
    val listHorizontalInset = 8.dp
    val listVerticalInset = 28.dp
    val itemGap = 8.dp
    val sectionGap = 14.dp
    val touchTarget = 48.dp
    val compactTouchTarget = 44.dp
    val rowMinHeight = 64.dp
    val cardRadius = 24.dp
    val cardPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
    val listPadding = PaddingValues(horizontal = listHorizontalInset, vertical = listVerticalInset)
    val cardShape = RoundedCornerShape(cardRadius)
}
