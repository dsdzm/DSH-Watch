package com.dshwatch.ui.m3e

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight

/**
 * M3E 页面统一用的列表。
 *
 * ## 为什么必须是 `TransformingLazyColumn`
 *
 * 经典那套用 `LazyColumn` 加逐项的 padding / scale —— 那是「模拟」出鱼眼，
 * 每一项的几何都随滚动重算，文字可用宽度逐帧变化，换行位置会跳（这条
 * 在 1.15.7 因为抖动被整套删掉了）。
 *
 * `TransformingLazyColumn` 是官方的做法：变换发生在**绘制阶段**，
 * 布局尺寸只算一次，靠边时缩小、变淡、形状收窄，文字不重排、不抖动。
 * 这是 M3E 列表「会呼吸」的来源，也是自己拼不出来的部分。
 *
 * ## 每一项都必须套变换（这一版补上的）
 *
 * `TransformingLazyColumn` **自己不会变换内容** —— 它只负责把项滚到该在的
 * 位置。缩放、淡出、收窄要由调用方在 item 上声明：
 *
 * 1. `Modifier.transformedHeight(this, spec)`：告诉布局「这项变换后只有这么高」。
 *    少了它，滚动范围按原始高度算，最后一项永远滚不到底（底部截断）；
 * 2. `spec.applyContainerTransformation(scrollProgress)`：真正把项缩小、推移、淡出。
 *    少了它，项保持原尺寸，贴边的项直接画到圆周外 —— 看起来就是「列表没有
 *    鱼眼效果，只是被硬切」。
 *
 * 官方文档把这两条写成硬规则：**只做 `transformedHeight` 会产生视觉重叠**。
 * 所以这里做成 [M3eListScope]，由列表在 `item` / `items` 里统一套，
 * 调用方不必每处重复写、也不会漏。
 *
 * ### 为什么用容器变换，而不是给每个组件传 `transformation`
 *
 * 官方 `Button` / `Card` 的 `transformation = SurfaceTransformation(spec)` 参数
 * 只对**官方组件**有效。M3E 的卡片是自定义组合（[M3eCardRow] 等），
 * 没有这个参数可传；如果在组件内部再加一层 `applyContainerTransformation`，
 * 同一项就会被缩放两次（变成 0.6×0.6）。
 *
 * 容器变换是官方给自定义内容留的口子：等价于 `SurfaceTransformation`，
 * 但只在一处维护，调用方不用关心。
 *
 * ## 内边距是全项目共用的三个常量
 *
 * 官方给的是 `PaddingValues(horizontal = 6.dp, vertical = 32.dp)`：
 * 上下各 32dp 是为了让首尾项能完整露出来（圆屏边缘会被切），
 * 左右 6dp 让卡片的圆角不被圆周吃掉。这两个数不要各页各写一套 ——
 * 一页一个值的结果是翻页时列表左右边界在跳。
 *
 * ## 表冠
 *
 * `TransformingLazyColumn` 的表冠要显式接：传
 * `RotaryScrollableDefaults.behavior(state)`。不传就只能滑屏幕，
 * 转表冠毫无反应 —— 手表上少了一半操作方式。
 */
@Composable
fun M3eList(
    state: TransformingLazyColumnState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = M3eListPadding,
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(6.dp),
    /**
     * 要不要给每一项套鱼眼变换。
     *
     * 默认开：这是 Wear M3 的官方观感，也是 [TransformingLazyColumn] 的正确用法。
     *
     * 关掉只用于一种情况：整页是**一条连续阅读流**（例如一份长文），
     * 缩放会让正在读的那一段在滚动中变形。M3E 目前没有这样的页面，
     * 留在签名里是为了不必再改一次 API。
     */
    transform: Boolean = true,
    content: M3eListScope.() -> Unit,
) {
    val spec = rememberTransformationSpec()
    val rotary = RotaryScrollableDefaults.behavior(state)
    TransformingLazyColumn(
        /*
         * `clipToBounds` 是**必须**的，不是保险。
         *
         * `TransformingLazyColumn` 为了让贴边项能缩小、淡出，绘制时不裁剪 ——
         * 缩放后的项需要画到列表边界之外才好看。但这条自由一旦遇上「列表上方
         * 还压着一个固定顶栏」的页面，滚上去的项就会直接画在顶栏和时间文字上面。
         *
         * 用户截图里那两处错乱都是这个：设置页的开关卡盖住了返回键，
         * 对话页的最新消息盖住了顶栏那一排图标。两者都不报错，只是看着像布局乱了。
         *
         * 裁掉的只是还没进入列表区域的部分 —— 那部分本来就在圆周外，看不见。
         */
        modifier = modifier.clipToBounds(),
        state = state,
        contentPadding = contentPadding,
        verticalArrangement = verticalArrangement,
        horizontalAlignment = Alignment.CenterHorizontally,
        rotaryScrollableBehavior = rotary,
    ) {
        M3eListScope(this, spec, transform).content()
    }
}

/** 列表的内边距：上下留够首尾项的呼吸，左右让圆角躲开圆周 */
val M3eListPadding = PaddingValues(horizontal = 6.dp, vertical = 32.dp)

/**
 * [M3eList] 的 scope。
 *
 * 存在的唯一理由是：在 `item` / `items` 里统一套上
 * `transformedHeight` + 容器变换，而不是让每个页面各写一遍。
 */
class M3eListScope internal constructor(
    private val scope: TransformingLazyColumnScope,
    private val spec: TransformationSpec,
    private val transform: Boolean,
) {
    fun item(
        key: Any? = null,
        contentType: Any? = null,
        content: @Composable TransformingLazyColumnItemScope.() -> Unit,
    ) {
        scope.item(key = key, contentType = contentType) {
            M3eItem(spec = spec, transform = transform, content = content)
        }
    }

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
 * 单项的鱼眼变换。
 *
 * 两件事必须一起做，少一件就会错位：
 * 1. `transformedHeight` —— 告诉布局「这项变换后只剩这么高」，否则滚动范围会按
 *    原始高度算，最后一项永远滚不到底（正是用户说的「底部截断」）。
 * 2. `applyContainerTransformation` —— 真正把这一项缩放、推移、淡出。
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

/**
 * 建一个记住的列表状态。
 *
 * 单独包一层是为了统一初始锚点：`initialFirstVisibleItemIndex = 0` 时
 * Wear 会把第 0 项放在**圆心**（不是顶部），这正是官方列表的默认观感 ——
 * 列表从屏幕中间开始，上面那一截留给时间与下滑的余量。
 */
@Composable
fun rememberM3eListState(
    initialIndex: Int = 0,
    initialOffset: Int = 0,
): TransformingLazyColumnState = rememberTransformingLazyColumnState(
    initialIndex,
    initialOffset,
)
