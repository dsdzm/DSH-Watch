package com.dshwatch.ui.m3e

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ListSubHeader
import androidx.wear.compose.material3.MaterialTheme as W3
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import com.dshwatch.ui.wear.rememberKeptListState

/**
 * Wear OS Material 3 Expressive 统一列表容器。
 *
 * 严格遵循 M3E 规范：
 * 1. 基于官方 `TransformingLazyColumn` + `rememberTransformationSpec()` 实现绘制期弧形缩放与收窄；
 * 2. 强制接入表冠旋钮滚动（`RotaryScrollableDefaults.behavior(state)`）；
 * 3. `M3eListScope` 同时支持两类列表项：
 *    - `nativeItem` / `nativeItems` / `header` / `subHeader`：直接将官方 `SurfaceTransformation(this, spec)`
 *      与 `Modifier.transformedHeight(this, spec)` 注入原生 M3E 组件（`Card` / `Button` / `ListHeader` 等）；
 *    - `item` / `items`：为自定义组合内容自动套上 `transformedHeight` + `applyContainerTransformation`，
 *      防止双重缩放或滚动底部截断。
 */
@Composable
fun M3eList(
    state: TransformingLazyColumnState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues? = null,
    hasEdgeButton: Boolean = false,
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(M3eWearTokens.itemGap),
    transform: Boolean = true,
    content: M3eListScope.() -> Unit,
) {
    val useTransform = transform && LocalConfiguration.current.isScreenRound
    val spec = rememberTransformationSpec()
    val rotary = RotaryScrollableDefaults.behavior(state)
    val resolvedPadding = contentPadding ?: M3eWearTokens.responsiveListPadding(hasEdgeButton = hasEdgeButton)

    TransformingLazyColumn(
        modifier = modifier.clipToBounds(),
        state = state,
        contentPadding = resolvedPadding,
        verticalArrangement = verticalArrangement,
        horizontalAlignment = Alignment.CenterHorizontally,
        rotaryScrollableBehavior = rotary,
    ) {
        M3eListScope(this, spec, useTransform).content()
    }
}

/** 列表默认静态内边距（保留供兼容调用点使用） */
val M3eListPadding = M3eWearTokens.listPadding

/**
 * [M3eList] 的构建作用域。
 */
class M3eListScope internal constructor(
    private val scope: TransformingLazyColumnScope,
    private val spec: TransformationSpec,
    private val transform: Boolean,
) {
    /**
     * 页面首部标题（Wear OS M3E 官方 `ListHeader`）。
     *
     * 取代旧版固定顶栏：作为列表第一项随滚动平滑缩放淡出，不占常驻视口。
     */
    fun header(
        title: String,
        subtitle: String? = null,
        key: Any = "__m3e_header__",
    ) {
        scope.item(key = key, contentType = "m3e_header") {
            val transformation = if (transform) SurfaceTransformation(spec) else null
            val heightMod = if (transform) Modifier.transformedHeight(this, spec) else Modifier
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(heightMod),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ListHeader(
                    modifier = Modifier.fillMaxWidth(),
                    transformation = transformation,
                ) {
                    Text(
                        text = title,
                        style = W3.typography.titleMedium,
                        color = W3.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = W3.typography.labelSmall,
                        color = W3.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }

    /** 分组小标题（Wear OS M3E 官方 `ListSubHeader`） */
    fun subHeader(
        title: String,
        key: Any? = null,
    ) {
        scope.item(key = key, contentType = "m3e_subheader") {
            val transformation = if (transform) SurfaceTransformation(spec) else null
            val heightMod = if (transform) Modifier.transformedHeight(this, spec) else Modifier
            ListSubHeader(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(heightMod),
                transformation = transformation,
            ) {
                Text(
                    text = title,
                    style = W3.typography.labelMedium,
                    color = W3.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    /**
     * 原生 M3E 组件项：将 [SurfaceTransformation] 与 `transformedHeight` Modifier 交给调用方，
     * 避免外层再叠加一次容器级缩放。
     */
    fun nativeItem(
        key: Any? = null,
        contentType: Any? = null,
        content: @Composable TransformingLazyColumnItemScope.(
            itemModifier: Modifier,
            transformation: SurfaceTransformation?,
        ) -> Unit,
    ) {
        scope.item(key = key, contentType = contentType) {
            val itemMod = if (transform) Modifier.transformedHeight(this, spec) else Modifier
            val transformation = if (transform) SurfaceTransformation(spec) else null
            content(itemMod, transformation)
        }
    }

    /** 原生 M3E 组件批量项 */
    fun nativeItems(
        count: Int,
        key: ((index: Int) -> Any)? = null,
        contentType: (index: Int) -> Any? = { null },
        itemContent: @Composable TransformingLazyColumnItemScope.(
            index: Int,
            itemModifier: Modifier,
            transformation: SurfaceTransformation?,
        ) -> Unit,
    ) {
        scope.items(count = count, key = key, contentType = contentType) { index ->
            val itemMod = if (transform) Modifier.transformedHeight(this, spec) else Modifier
            val transformation = if (transform) SurfaceTransformation(spec) else null
            itemContent(index, itemMod, transformation)
        }
    }

    /** 自定义容器项：统一包裹 `transformedHeight` + `applyContainerTransformation` */
    fun item(
        key: Any? = null,
        contentType: Any? = null,
        content: @Composable TransformingLazyColumnItemScope.() -> Unit,
    ) {
        scope.item(key = key, contentType = contentType) {
            M3eItem(spec = spec, transform = transform, content = content)
        }
    }

    /** 自定义容器批量项 */
    fun items(
        count: Int,
        key: ((index: Int) -> Any)? = null,
        contentType: (index: Int) -> Any? = { null },
        itemContent: @Composable TransformingLazyColumnItemScope.(index: Int) -> Unit,
    ) {
        scope.items(count = count, key = key, contentType = contentType) { index ->
            M3eItem(spec = spec, transform = transform) { itemContent(index) }
        }
    }
}

/**
 * 单项鱼眼容器变换。
 *
 * 必须同时套 `transformedHeight` 与 `applyContainerTransformation`，缺一会导致视觉重叠或底部截断。
 */
@Composable
private fun TransformingLazyColumnItemScope.M3eItem(
    spec: TransformationSpec,
    transform: Boolean,
    content: @Composable TransformingLazyColumnItemScope.() -> Unit,
) {
    if (!transform) {
        content()
        return
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .transformedHeight(this, spec)
            .graphicsLayer {
                with(spec) {
                    applyContainerTransformation(scrollProgress)
                }
            },
    ) {
        content()
    }
}

/** 创建 M3E 列表状态 */
@Composable
fun rememberM3eListState(
    key: String? = null,
    initialIndex: Int = 0,
    initialOffset: Int = 0,
): TransformingLazyColumnState = if (key != null) {
    rememberKeptListState(
        key = key,
        initialIndex = initialIndex,
        initialOffset = initialOffset,
    )
} else {
    rememberTransformingLazyColumnState(
        initialIndex,
        initialOffset,
    )
}
