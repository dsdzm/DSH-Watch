package com.dshwatch.ui.m3e

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.ScrollInfoProvider
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.FilledIconButton
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.ScreenScaffoldDefaults
import androidx.wear.compose.material3.ScrollIndicator
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import androidx.wear.compose.material3.timeTextCurvedText
import androidx.wear.compose.material3.timeTextSeparator
import com.dshwatch.ui.i18n.LocalStrings
import com.dshwatch.ui.wear.LocalCircle

/**
 * 顶部弧形时间文字的安全让位高度。
 *
 * `AppScaffold` 的 `TimeText` 是浮层绘制，不占位；列表页使用 `TransformingLazyColumn` 的响应式
 * 顶部内边距自动避让，非列表回落页则以该值为下限防止首行文字与时间重叠。
 */
internal val M3eTimeTextInset = 32.dp

/** 非列表回落页的默认横向安全边距 */
internal val M3ePageInset = M3eWearTokens.screenInset

/** 标记当前子树是否已经处于 M3E 全局唯一的 [M3eAppFrame] 内部，避免每页重复嵌套 `AppScaffold` */
internal val LocalInsideM3eAppScaffold = compositionLocalOf { false }

/**
 * 当前页面向顶部弧形 `TimeText` 汇报的实时简短状态（例如 `"38 t/s"` 或 `"思考中"`）。
 * 为空时弧顶仅显示纯净时间。
 */
internal val LocalM3eTimeStatus = compositionLocalOf<MutableState<String?>> { mutableStateOf(null) }

/** 在 M3E 三屏顶层工作区中将页面平滑切回中屏（主对话页）的回调 */
internal val LocalM3eJumpToMain = compositionLocalOf<() -> Unit> { {} }

/** 页面向全局弧形时间文字上报临时状态，并在退出组合时自动清理 */
@Composable
internal fun M3eReportTimeStatus(status: String?) {
    val holder = LocalM3eTimeStatus.current
    DisposableEffect(holder, status) {
        holder.value = status
        onDispose {
            if (holder.value == status) holder.value = null
        }
    }
}

/**
 * M3E 全局唯一的应用级骨架（位于 [M3eAppRoot] 最外层）。
 *
 * 严格遵循 Wear OS Material 3 Expressive 规范：
 * 整个应用只创建一份 `AppScaffold`，顶部弧形 `TimeText` 与当前活动页的 `ScreenScaffold`
 * 自动联动（上滑淡出、停下恢复），页面切换时时间文字稳定无闪烁。
 */
@Composable
internal fun M3eAppFrame(content: @Composable BoxScope.() -> Unit) {
    val statusState = remember { mutableStateOf<String?>(null) }
    val bg = MaterialTheme.colorScheme.background
    CompositionLocalProvider(
        LocalInsideM3eAppScaffold provides true,
        LocalM3eTimeStatus provides statusState,
    ) {
        AppScaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = bg,
            timeText = {
                val status = statusState.value
                TimeText { time ->
                    if (!status.isNullOrBlank()) {
                        timeTextCurvedText(status)
                        timeTextSeparator()
                    }
                    timeTextCurvedText(time)
                }
            },
            content = content,
        )
    }
}

/**
 * Wear OS M3E 原生列表页骨架（无固定顶栏、无左上角返回键）。
 *
 * - 顶部由全局 `AppScaffold` 的弧形 `TimeText` 接管，上滑时自动淡出；
 * - 页面标题由调用方在 [M3eList] 首项通过 `header(...)` 渲染并随滚动缩放；
 * - 右侧挂载官方弧形 `ScrollIndicator`；
 * - 底部主操作通过官方 `edgeButton` 槽贴合表盘底弧并随滚动动态形变；
 * - 返回操作由外层 `SwipeToDismissBox` 原生右滑与系统返回键负责。
 */
@Composable
fun M3eScreenScaffold(
    listState: TransformingLazyColumnState,
    modifier: Modifier = Modifier,
    edgeButton: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable BoxScope.(PaddingValues) -> Unit,
) {
    val host: @Composable () -> Unit = {
        if (edgeButton != null) {
            ScreenScaffold(
                scrollState = listState,
                edgeButton = edgeButton,
                edgeButtonSpacing = ScreenScaffoldDefaults.EdgeButtonSpacing,
                scrollIndicator = { ScrollIndicator(state = listState) },
                modifier = modifier.fillMaxSize(),
                content = content,
            )
        } else {
            ScreenScaffold(
                scrollState = listState,
                scrollIndicator = { ScrollIndicator(state = listState) },
                modifier = modifier.fillMaxSize(),
                content = content,
            )
        }
    }
    if (LocalInsideM3eAppScaffold.current) {
        host()
    } else {
        M3eAppFrame { host() }
    }
}

/**
 * Wear OS M3E 原生滚动表单页骨架（配合 `ScrollState`）。
 *
 * 同样无固定顶栏、挂载右侧官方 `ScrollIndicator` 与可选贴弧 `edgeButton`。
 */
@Composable
fun M3eScreenScaffold(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    edgeButton: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable BoxScope.(PaddingValues) -> Unit,
) {
    val host: @Composable () -> Unit = {
        if (edgeButton != null) {
            ScreenScaffold(
                scrollInfoProvider = ScrollInfoProvider(scrollState),
                edgeButton = edgeButton,
                edgeButtonSpacing = ScreenScaffoldDefaults.EdgeButtonSpacing,
                scrollIndicator = { ScrollIndicator(state = scrollState) },
                modifier = modifier.fillMaxSize(),
                content = content,
            )
        } else {
            ScreenScaffold(
                scrollState = scrollState,
                scrollIndicator = { ScrollIndicator(state = scrollState) },
                modifier = modifier.fillMaxSize(),
                content = content,
            )
        }
    }
    if (LocalInsideM3eAppScaffold.current) {
        host()
    } else {
        M3eAppFrame { host() }
    }
}

/**
 * M3E 兼容页骨架（供尚未独立重写的次级回落页以及 `WatchScaffold` 分派使用）。
 *
 * ## 彻底抛弃旧版手机式固定顶栏
 *
 * 不再绘制左上角 `ArrowBack` 返回键，也不再在屏幕顶部压一条占据 80dp 的固定 `CenteredBar` / `StackedBar`：
 * - 返回统一交给 [M3eAppRoot] 的官方 `SwipeToDismissBox` 原生右滑与系统返回键；
 * - 若调用方传入标题或顶栏 `actions`，仅在顶部安全区下渲染轻盈的居中 M3E 标题/动作行，
 *   配合 `clipToBounds` 与轻柔顶沿渐隐，确保 `ScreenScaffold` 与右侧 `ScrollIndicator` 顺畅联动。
 */
@Composable
fun M3eScaffold(
    title: String,
    @Suppress("UNUSED_PARAMETER") onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottom: (@Composable () -> Unit)? = null,
    bottomOverlay: Boolean = false,
    @Suppress("UNUSED_PARAMETER") stackedBar: Boolean = false,
    horizontalInset: Dp = M3ePageInset,
    listState: TransformingLazyColumnState? = null,
    scrollState: ScrollState? = null,
    edgeButton: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val bg = MaterialTheme.colorScheme.background
    val circle = LocalCircle.current
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    val minTopGap = (M3eTimeTextInset.value * fontScale.coerceIn(1f, 1.5f)).dp
    val topGap = if (circle != null) {
        maxOf((circle.top.value + circle.diameter.value * 0.085f).dp, minTopGap)
    } else {
        minTopGap
    }
    val hasHeaderText = title.isNotBlank() || !subtitle.isNullOrBlank()
    val edgeReserve = if (edgeButton != null) 60.dp else 0.dp

    val body: @Composable (PaddingValues) -> Unit = { padding ->
        val resolvedTop = maxOf(padding.calculateTopPadding(), topGap)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = edgeReserve),
        ) {
            Spacer(Modifier.height(resolvedTop))

            // 轻盈的居中 M3E 页头与可选动作胶囊行（无左上角返回箭头）
            if (hasHeaderText) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = if (circle != null) 28.dp else 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (title.isNotBlank()) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (circle != null) 20.dp else 10.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = horizontalInset),
                    content = content,
                )

                // 轻柔顶部过渡渐隐，避免滚动项在内容区上沿硬切
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .align(Alignment.TopCenter)
                        .background(Brush.verticalGradient(colors = listOf(bg, bg.copy(alpha = 0f)))),
                )

                if (bottom != null && bottomOverlay) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        bottom()
                    }
                }
            }

            if (bottom != null && !bottomOverlay) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = horizontalInset, end = horizontalInset, bottom = 6.dp),
                ) {
                    bottom()
                }
            }
        }
    }

    val edgeSlot: (@Composable BoxScope.() -> Unit)? = edgeButton?.let { btn -> { btn() } }
    val host: @Composable () -> Unit = {
        when {
            listState != null && edgeSlot != null -> ScreenScaffold(
                scrollState = listState,
                edgeButton = edgeSlot,
                edgeButtonSpacing = ScreenScaffoldDefaults.EdgeButtonSpacing,
                scrollIndicator = { ScrollIndicator(state = listState) },
                modifier = Modifier.fillMaxSize(),
                content = { padding -> body(padding) },
            )
            listState != null -> ScreenScaffold(
                scrollState = listState,
                scrollIndicator = { ScrollIndicator(state = listState) },
                modifier = Modifier.fillMaxSize(),
                content = { padding -> body(padding) },
            )
            scrollState != null && edgeSlot != null -> ScreenScaffold(
                scrollInfoProvider = ScrollInfoProvider(scrollState),
                edgeButton = edgeSlot,
                edgeButtonSpacing = ScreenScaffoldDefaults.EdgeButtonSpacing,
                scrollIndicator = { ScrollIndicator(state = scrollState) },
                modifier = Modifier.fillMaxSize(),
                content = { padding -> body(padding) },
            )
            scrollState != null -> ScreenScaffold(
                scrollState = scrollState,
                scrollIndicator = { ScrollIndicator(state = scrollState) },
                modifier = Modifier.fillMaxSize(),
                content = { padding -> body(padding) },
            )
            else -> {
                val staticScroll: LazyListState = rememberLazyListState()
                if (edgeSlot != null) {
                    ScreenScaffold(
                        scrollState = staticScroll,
                        edgeButton = edgeSlot,
                        edgeButtonSpacing = ScreenScaffoldDefaults.EdgeButtonSpacing,
                        modifier = Modifier.fillMaxSize(),
                        content = { padding -> body(padding) },
                    )
                } else {
                    ScreenScaffold(
                        scrollState = staticScroll,
                        modifier = Modifier.fillMaxSize(),
                        content = { padding -> body(padding) },
                    )
                }
            }
        }
    }

    if (LocalInsideM3eAppScaffold.current) {
        host()
    } else {
        M3eAppFrame { host() }
    }
}

/** 兼容入口：供经典圆屏等既有引用保留的 M3E 风格返回图标按钮 */
@Composable
fun M3eBackButton(onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(M3eWearTokens.touchTarget),
        shapes = IconButtonDefaults.animatedShapes(),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = LocalStrings.current.back,
            modifier = Modifier.size(24.dp),
        )
    }
}

/** M3E 图标按钮：采用官方弹性按压形变 (`animatedShapes`) 与标准 48dp 触摸目标 */
@Composable
fun M3eIconTap(
    icon: ImageVector,
    contentDescription: String?,
    enabled: Boolean = true,
    onClick: () -> Unit,
    diameter: Dp = M3eWearTokens.touchTarget,
    iconSize: Dp = 24.dp,
) {
    FilledTonalIconButton(
        onClick = onClick,
        modifier = Modifier.size(diameter),
        enabled = enabled,
        shapes = IconButtonDefaults.animatedShapes(),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * M3E 圆形强调按钮（兼容养鱼页及特殊浮层场景，带官方 Expressive 按压形变）。
 */
@Composable
fun M3eFab(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
) {
    if (danger) {
        FilledTonalIconButton(
            onClick = onClick,
            modifier = modifier.size(52.dp),
            shapes = IconButtonDefaults.animatedShapes(),
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            ),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(26.dp),
            )
        }
        return
    }
    FilledIconButton(
        onClick = onClick,
        modifier = modifier.size(52.dp),
        shapes = IconButtonDefaults.animatedShapes(),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(26.dp),
        )
    }
}

/** 一组横向紧挨着的 M3E 按钮 */
@Composable
fun M3eButtonRow(
    modifier: Modifier = Modifier,
    spacing: Dp = 6.dp,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}
