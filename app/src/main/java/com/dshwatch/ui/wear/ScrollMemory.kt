package com.dshwatch.ui.wear

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key as composeKey
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * 跨页面保留的滚动位置。
 *
 * ## 解决的是什么
 *
 * 用户在会话列表翻到第 30 条，点进一个会话，再返回 —— 列表回到顶部。
 * 这不是"偶发"或"手感问题"，是**必然**：
 *
 * AppRoot 里是 `when (screen) { ... }`，push 新页之后旧页整棵子树被移出组合，
 * 它里面的 `rememberScrollState()` 随之销毁。pop 回来时页面重新组合，
 * 拿到的是一个从 0 开始的全新 ScrollState。滚动位置从来没被任何地方存过。
 *
 * ## 为什么不用 rememberSaveable
 *
 * `rememberSaveable` 能在**配置变更 / 进程重建**时恢复，但它依赖 SaveableStateRegistry
 * 沿组合树传递，而页面整个被移出组合时这份状态就跟树一起没了。
 * 也就是说它解决不了"返回上一页"这个场景，只解决"旋转屏幕"。
 *
 * ## 所以
 *
 * 位置必须存在**组合树之外**、且按页面身份索引。这里用一个挂在导航层的
 * 全局表（[ScrollMemory]），页面回来时按自己的 key 取回上次的值。
 * 页面卸载时把当前值写回去 —— 用 DisposableEffect 的 onDispose，它会在
 * 页面离开组合的那一刻执行。
 *
 * key 的选择决定了"什么算同一个页面"：见各页面调用点传的字符串。
 */
object ScrollMemory {
    /**
     * 用 String 存 key，不存 Screen。
     *
     * Screen 是 data class，等于比较时会把参数算进去 ——
     * 这本身是对的（不同会话的列表本就该分开记），但 Screen 里有的字段
     * 是内部对象，直接拿来当 HashMap 的 key 会在参数变化时产生"假不相等"。
     * 调用方传一个明确的字符串，比让这里猜更可控。
     */
    private val offsets = HashMap<String, Int>()
    private val positions = HashMap<String, Pair<Int, Int>>()
    private val markers = HashMap<String, String>()

    fun hasOffset(key: String): Boolean = offsets.containsKey(key)

    fun offsetOf(key: String): Int = offsets[key] ?: 0

    fun putOffset(key: String, value: Int) {
        offsets[key] = value
    }

    fun hasItem(key: String): Boolean = positions.containsKey(key)

    fun savedItemOf(key: String): Pair<Int, Int>? = positions[key]

    fun itemOf(key: String): Pair<Int, Int> = positions[key] ?: (0 to 0)

    fun putItem(key: String, index: Int, offset: Int) {
        positions[key] = index to offset
    }

    fun markerOf(key: String): String? = markers[key]

    fun putMarker(key: String, value: String) {
        markers[key] = value
    }

    /** 测试用：清空。生产代码不应该调它 */
    fun clearAll() {
        offsets.clear()
        positions.clear()
        markers.clear()
    }
}

/**
 * 带回记忆的竖直滚动。
 *
 * 用法与 `rememberScrollState()` 相同，只是多一个 key：
 * ```
 * val scroll = rememberKeptScrollState("settings")
 * ```
 * 同一个 key 的页面下次组合时会落在上次的位置。
 *
 * @param keep 关掉它就退化成普通 `rememberScrollState()` —— 给那些
 *   "每次进来都该回到顶部"的页面用（例如对话页，要看到最新消息）。
 */
@Composable
fun rememberKeptScrollState(key: String, keep: Boolean = true): ScrollState {
    if (!keep) return androidx.compose.foundation.rememberScrollState()
    val savedOffset = remember(key) {
        if (ScrollMemory.hasOffset(key)) ScrollMemory.offsetOf(key) else null
    }
    val state = rememberSaveable(
        key,
        // 关键：初始值取记忆里的位置。
        // 用 rememberSaveable 而不是 remember 是为了同时兜住进程重建 ——
        // 两条恢复路径（组合内 / 组合外）都走一遍，谁起作用都行。
        saver = ScrollState.Saver,
    ) {
        ScrollState(savedOffset ?: 0)
    }
    val needsRestore = savedOffset != null && savedOffset > 0
    val readyToSave = remember(key, state) { booleanArrayOf(!needsRestore) }

    LaunchedEffect(key, state) {
        if (savedOffset != null && savedOffset > 0) {
            withTimeoutOrNull(600L) {
                snapshotFlow { state.maxValue to state.isScrollInProgress }
                    .first { (max, scrolling) -> scrolling || max in savedOffset until Int.MAX_VALUE }
            }
            if (!state.isScrollInProgress && state.maxValue in 1 until Int.MAX_VALUE) {
                val target = savedOffset.coerceAtMost(state.maxValue)
                if (abs(state.value - target) > 2) {
                    runCatching { state.scrollTo(target) }
                }
            }
            readyToSave[0] = true
        }
        snapshotFlow { state.value to state.maxValue }
            .collect { (value, maxValue) ->
                if (maxValue in 1 until Int.MAX_VALUE) {
                    readyToSave[0] = true
                    ScrollMemory.putOffset(key, value)
                } else if (value > 0) {
                    ScrollMemory.putOffset(key, value)
                }
            }
    }

    DisposableEffect(key, state) {
        onDispose {
            if (readyToSave[0] && (state.value > 0 || state.maxValue in 1 until Int.MAX_VALUE)) {
                ScrollMemory.putOffset(key, state.value)
            }
        }
    }
    return state
}

/**
 * `TransformingLazyColumn` 版本的滚动记忆。
 *
 * 首帧直接把记忆的 `(index, offset)` 交给 `rememberTransformingLazyColumnState`，
 * 避免闪回顶部；若列表数据是异步加载的（首帧条目数为 0 导致被夹回 0），
 * 会在条目出现后自动补一次无动画恢复。滚动期间通过 `snapshotFlow` 实时落表，
 * 不触发多余重组，也不怕 `SwipeToDismissBox` / 转场期间的背景页重挂载读到旧值。
 */
@Composable
fun rememberKeptListState(
    key: String,
    keep: Boolean = true,
    initialIndex: Int = 0,
    initialOffset: Int = 0,
): TransformingLazyColumnState {
    if (!keep) return rememberTransformingLazyColumnState(initialIndex, initialOffset)
    val saved = remember(key) { ScrollMemory.savedItemOf(key) }
    val startIndex = saved?.first ?: initialIndex
    val startOffset = saved?.second ?: initialOffset
    val state = composeKey(key) {
        rememberTransformingLazyColumnState(
            initialAnchorItemIndex = startIndex,
            initialAnchorItemScrollOffset = startOffset,
        )
    }
    val needsRestore = saved != null && (startIndex > 0 || startOffset != 0)
    val readyToSave = remember(key, state) { booleanArrayOf(!needsRestore) }

    LaunchedEffect(key, state) {
        if (needsRestore) {
            withTimeoutOrNull(600L) {
                snapshotFlow { state.layoutInfo.totalItemsCount to state.isScrollInProgress }
                    .first { (total, scrolling) -> scrolling || total > startIndex }
            }
            val total = state.layoutInfo.totalItemsCount
            if (!state.isScrollInProgress && total > 0) {
                val targetIndex = startIndex.coerceAtMost(total - 1)
                val targetOffset = if (targetIndex == startIndex) startOffset else 0
                if (state.anchorItemIndex != targetIndex || abs(state.anchorItemScrollOffset - targetOffset) > 2) {
                    runCatching { state.scrollToItem(targetIndex, targetOffset) }
                }
            }
            readyToSave[0] = true
        }
        snapshotFlow {
            Triple(
                state.layoutInfo.totalItemsCount,
                state.anchorItemIndex,
                state.anchorItemScrollOffset,
            )
        }.collect { (total, idx, off) ->
            if (total > 0) {
                readyToSave[0] = true
                ScrollMemory.putItem(key, idx, off)
            }
        }
    }

    DisposableEffect(key, state) {
        onDispose {
            if (readyToSave[0] && state.layoutInfo.totalItemsCount > 0) {
                ScrollMemory.putItem(key, state.anchorItemIndex, state.anchorItemScrollOffset)
            }
        }
    }
    return state
}

/**
 * `LazyColumn` 版本的滚动记忆（[FlatList] 用）。
 *
 * 和 [rememberKeptListState] 是同一套思路，只是换了一种列表状态：
 * `LazyListState` 自己就有 `firstVisibleItemIndex/Offset`，比
 * `TransformingLazyColumnState` 的 anchor 更好读。
 */
@Composable
fun rememberKeptLazyState(
    key: String,
    keep: Boolean = true,
    initialIndex: Int = 0,
    initialOffset: Int = 0,
): LazyListState {
    if (!keep) return rememberLazyListState(initialIndex, initialOffset)
    val saved = remember(key) { ScrollMemory.savedItemOf(key) }
    val startIndex = saved?.first ?: initialIndex
    val startOffset = saved?.second ?: initialOffset
    val state = composeKey(key) {
        rememberLazyListState(
            initialFirstVisibleItemIndex = startIndex,
            initialFirstVisibleItemScrollOffset = startOffset,
        )
    }
    val needsRestore = saved != null && (startIndex > 0 || startOffset != 0)
    val readyToSave = remember(key, state) { booleanArrayOf(!needsRestore) }

    LaunchedEffect(key, state) {
        if (needsRestore) {
            withTimeoutOrNull(600L) {
                snapshotFlow { state.layoutInfo.totalItemsCount to state.isScrollInProgress }
                    .first { (total, scrolling) -> scrolling || total > startIndex }
            }
            val total = state.layoutInfo.totalItemsCount
            if (!state.isScrollInProgress && total > 0) {
                val targetIndex = startIndex.coerceAtMost(total - 1)
                val targetOffset = if (targetIndex == startIndex) startOffset else 0
                if (state.firstVisibleItemIndex != targetIndex || abs(state.firstVisibleItemScrollOffset - targetOffset) > 2) {
                    runCatching { state.scrollToItem(targetIndex, targetOffset) }
                }
            }
            readyToSave[0] = true
        }
        snapshotFlow {
            Triple(
                state.layoutInfo.totalItemsCount,
                state.firstVisibleItemIndex,
                state.firstVisibleItemScrollOffset,
            )
        }.collect { (total, idx, off) ->
            if (total > 0) {
                readyToSave[0] = true
                ScrollMemory.putItem(key, idx, off)
            }
        }
    }

    DisposableEffect(key, state) {
        onDispose {
            if (readyToSave[0] && state.layoutInfo.totalItemsCount > 0) {
                ScrollMemory.putItem(key, state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
            }
        }
    }
    return state
}
