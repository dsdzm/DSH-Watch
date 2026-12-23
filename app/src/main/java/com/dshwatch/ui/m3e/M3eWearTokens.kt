package com.dshwatch.ui.m3e

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Wear OS Material 3 Expressive 几何与间距规范。
 *
 * 所有 M3E 页面统一基于官方百分比边距（`screenWidthFraction` / `screenHeightFraction`），
 * 避免在圆屏/方屏之间写死固定像素而出现卡片被圆周切角或最后一项滚不到视口中央的问题。
 */
internal object M3eWearTokens {
    val screenInset = 10.dp
    val listHorizontalInset = 8.dp
    val listVerticalInset = 28.dp
    val itemGap = 6.dp
    val sectionGap = 12.dp
    val touchTarget = 48.dp
    val compactTouchTarget = 44.dp
    val rowMinHeight = 56.dp
    val cardRadius = 26.dp
    val heroRadius = 28.dp
    val cardPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
    val listPadding = PaddingValues(horizontal = listHorizontalInset, vertical = listVerticalInset)
    val cardShape = RoundedCornerShape(cardRadius)
    val heroShape = RoundedCornerShape(heroRadius)
    val pillShape = CircleShape

    /**
     * 计算官方推荐的 `TransformingLazyColumn` 响应式内边距。
     *
     * - 横向 5.2% 屏宽，确保在圆表盘与方表盘上卡片圆角都不被裁切；
     * - 顶部 16% 屏高，为弧形 `TimeText` 与首项 `ListHeader` 留足呼吸空间；
     * - 底部有 `EdgeButton` 时留足 32% 屏高（约 72~84dp），避免末尾内容被贴弧主操作压住；
     *   无 `EdgeButton` 时留 24% 屏高，保证末项能滚到圆心附近轻松点按。
     */
    @Composable
    fun responsiveListPadding(
        hasEdgeButton: Boolean = false,
        extraBottom: Dp = 0.dp,
    ): PaddingValues {
        val cfg = LocalConfiguration.current
        val horizontal = (cfg.screenWidthDp * 0.052f).dp.coerceAtLeast(6.dp)
        val top = (cfg.screenHeightDp * 0.15f).dp.coerceAtLeast(28.dp)
        val bottomBase = if (hasEdgeButton) {
            (cfg.screenHeightDp * 0.32f).dp.coerceAtLeast(72.dp)
        } else {
            (cfg.screenHeightDp * 0.24f).dp.coerceAtLeast(48.dp)
        }
        return PaddingValues(
            start = horizontal,
            end = horizontal,
            top = top,
            bottom = bottomBase + extraBottom,
        )
    }

    /** 滚动表单页（`ScrollState`）响应式边距 */
    @Composable
    fun responsiveFormPadding(hasBottomAction: Boolean = false): PaddingValues {
        val cfg = LocalConfiguration.current
        val horizontal = (cfg.screenWidthDp * 0.06f).dp.coerceAtLeast(8.dp)
        val top = (cfg.screenHeightDp * 0.14f).dp.coerceAtLeast(28.dp)
        val bottom = if (hasBottomAction) {
            (cfg.screenHeightDp * 0.30f).dp.coerceAtLeast(68.dp)
        } else {
            (cfg.screenHeightDp * 0.20f).dp.coerceAtLeast(36.dp)
        }
        return PaddingValues(start = horizontal, end = horizontal, top = top, bottom = bottom)
    }
}
