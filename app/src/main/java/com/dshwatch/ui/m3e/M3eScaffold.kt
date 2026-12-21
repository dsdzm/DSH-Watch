package com.dshwatch.ui.m3e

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.FilledIconButton
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import com.dshwatch.ui.i18n.LocalStrings
import com.dshwatch.ui.wear.LocalCircle

/**
 * 顶栏顶部的让位高度。
 *
 * `AppScaffold` 的时间文字是**画在内容之上的浮层**，不参与布局 ——
 * 它不会把内容往下推，只会在原地盖住第一行。所以内容必须自己让出这一段。
 *
 * 这个值是量出来的，不是拍的：Wear M3 的 `TimeText` 是 24dp 的字，
 * 上下各留 4dp 呼吸，合计 32dp。之前这里写的 24dp 只够字高、不含呼吸，
 * 结果顶栏第一行贴着时间文字的下沿，视觉上像被压住。
 */
internal val M3eTimeTextInset = 32.dp

/**
 * 内容区的横向内收。
 *
 * **不再读 `profile.cornerInsetDp`。**
 *
 * 那个值是给经典界面用的「用户可调」参数，用户可以把它设成 0（这台就是 0），
 * 于是 M3E 的卡片会一直贴到屏幕边 —— 圆屏的四个角直接把卡片切掉。
 * 圆屏的安全区是物理事实，不该跟着一个偏好开关走。
 *
 * 列表页传 0：`TransformingLazyColumn` 自己有一份统一的列表内边距，
 * 表单页则使用这里的页面安全边距。
 */
internal val M3ePageInset = M3eWearTokens.screenInset

/**
 * 给 [M3eEdgeButton] 让出的高度。
 *
 * 官方 EdgeButton 的可见高度约 56dp（`EdgeButtonDefaults` 的垂直 padding +
 * 一行 20sp 标签），再留 4dp 缝隙，免得最后一张卡片贴着按钮的上沿。
 */
private val M3eEdgeButtonGap = 60.dp

/**
 * M3E 的页面骨架（固定顶栏版）。
 *
 * ## 这一版修掉的两个真 bug
 *
 * ### 一、列表滚上去的内容会盖住顶栏
 *
 * `TransformingLazyColumn` 为了让贴边项能缩小、淡出，**关掉了绘制裁剪** ——
 * 这是它做鱼眼变换的前提（缩放后的项需要画到列表边界之外）。
 *
 * 代价是：只要列表上面压着一个固定顶栏，滚上去的项就会**直接画在顶栏上面**。
 * 这不是「层级错了」，而是列表压根不管边界。
 *
 * 那两张截图正是这个：
 * - 设置页里「自动检查更新」那张卡滚到了时间文字上面，返回键和标题被压在它下面
 * - 对话页里最新的消息盖住了顶栏那一排图标，图标只露出下半截
 *
 * 修法是把「不裁剪」这个自由收回来：内容区显式 `clipToBounds()`。
 * 贴边项的缩放本来就在列表内部完成，裁掉的只是那些**还没进来**的部分 ——
 * 那部分原本就看不见（在圆周外），裁掉没有损失。
 *
 * ### 二、时间文字被压住
 *
 * 见 [M3eTimeTextInset]。
 *
 * ## 顶栏为什么是固定的，而不是跟着列表滚
 *
 * 官方的 `ScreenScaffold` 把标题和动作当作列表项，滚动时会滚走。那对
 * 「一屏一件事」的设置页没问题，但对话页不行 —— 用户一进来就在最底部，
 * 顶栏要是滚走了，他连「设置在哪」都看不到。
 *
 * 所以这里保留固定顶栏，用上面那条裁剪把边界守住。
 */
@Composable
fun M3eScaffold(
    title: String,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottom: (@Composable () -> Unit)? = null,
    bottomOverlay: Boolean = false,
    /**
     * 顶栏形态。
     *
     * `false`（默认）：返回在左、标题居中、动作在右。
     * `true`：动作收成一排**居中**的圆图标，标题变成下面一行小字。
     */
    stackedBar: Boolean = false,
    /** 内容区横向内收。列表页传 0（列表自己带内边距），表单页用默认值。 */
    horizontalInset: Dp = M3ePageInset,
    /**
     * 这一页列表的 listState。
     *
     * 传了它，[ScreenScaffold] 才会把时间文字、滚动指示器与滚动进度绑定 ——
     * 时间文字在上滑时淡出，右侧指示器跟着走。不传（表单页、空态）时
     * 用一个永不滚动的占位 state，行为与旧版一致。
     */
    listState: TransformingLazyColumnState? = null,
    /**
     * 页面底部的边缘主操作（[M3eEdgeButton]）。
     *
     * 与 [bottom] 的区别：`bottom` 是页脚里的一条控件（输入框、多颗按钮），
     * 有左右内边距；`edgeButton` 是**贴着屏幕底边**的单颗 CTA，两侧会被
     * 圆屏裁掉一截，这是它的形态本身（官方 `ScreenScaffold.edgeButton` 同义）。
     *
     * 给了它以后，列表末尾需要自己留出一段空白（一个 `Spacer` 列表项），
     * 否则最后一条内容会被按钮压住 —— 官方 `ScreenScaffold` 也是这样要求
     * 调用方把 `contentPadding.bottom` 加上按钮高度。
     */
    edgeButton: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val bg = MaterialTheme.colorScheme.background
    /*
     * 圆屏的顶栏不能从屏幕顶边起算。
     *
     * `ScreenScaffold` 也不知道这是个圆：它按矩形给出全宽，44dp 的返回键放在
     * x=8..52，而那一行的圆周只覆盖中间约 90dp 宽 —— 按钮一大半画在圆外，
     * 用户看到的是「返回键被切掉/被挡住」。
     *
     * 所以圆屏上按圆周几何把顶栏整体下移、左右收窄：起点取圆顶下方 0.072d
     * （和经典骨架 CircleScaffold 同一个位置），横向边距取顶栏中线那一行的
     * 弦内余量。方屏（LocalCircle == null）交给 Scaffold 的 contentPadding。
     */
    val circle = LocalCircle.current
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    /** 圆屏上的顶栏起点。方屏是 null —— 那种情况用官方的 contentPadding */
    val circleGap: Dp? = circle?.let { (it.top.value + it.diameter.value * 0.072f).dp }
    /*
     * 方屏的兜底高度。
     *
     * `ScreenScaffold` 给的 `contentPadding.top` 已经包含时间文字，
     * 但它是按默认字号算的；用户把字号调到 1.15 / 1.3（老花眼很常见）时
     * TimeText 会等比变高，而它是浮层、不推内容 —— 顶栏标题的上沿就会被
     * 盖掉一截，看着像「被切掉了」。所以取两者中较大的一个。
     */
    val minGap = (M3eTimeTextInset.value * fontScale.coerceIn(1f, 1.6f)).dp
    val barInset: Dp = if (circle != null && circleGap != null) {
        // 顶栏中线：(起点 + 约半行高)。边长按这一行算，按钮才不会越界
        (circle.insetAt(circleGap.value + 22f) + 1f).dp
    } else {
        horizontalInset
    }

    val body: @Composable (PaddingValues) -> Unit = { padding ->
        val gap = circleGap ?: maxOf(padding.calculateTopPadding(), minGap)
        Column(
            modifier = Modifier
                .fillMaxSize()
                /*
                 * 有边缘按钮时把内容整体抬起来一条。
                 *
                 * EdgeButton 是画在内容之上的（官方槽位就是这么分的），
                 * 不给它让位，列表最后一项 —— 通常是「导入」「重试」这类
                 * 收尾操作 —— 会被压在按钮下面，用户滚到底也点不到。
                 */
                .padding(bottom = if (edgeButton != null) M3eEdgeButtonGap else 0.dp),
        ) {
            // 给浮层的时间文字让位。圆屏上这个距离由圆周几何决定。
            Spacer(Modifier.height(gap))

            if (stackedBar) {
                StackedBar(title = title, onBack = onBack, actions = actions)
            } else {
                CenteredBar(
                    title = title,
                    subtitle = subtitle,
                    onBack = onBack,
                    actions = actions,
                    inset = barInset,
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    /*
                     * 这一行是本次修复的核心。
                     *
                     * 少了它，滚上去的列表项会画到顶栏和时间文字上面 ——
                     * 而且**不会报错**，只是看着像布局乱了。
                     */
                    .clipToBounds(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = horizontalInset),
                    content = content,
                )

                /*
                 * 顶栏下沿的一条渐隐。
                 *
                 * `clipToBounds` 能让滚上去的内容停在边界上，但**停得很硬** ——
                 * 卡片上边缘会被一刀切平，看着像被裁坏了。
                 *
                 * 铺一条从页面底色到透明的竖渐变，被切的那一截就"化"进背景里。
                 * 12dp 是刚好够遮住切口、又不至于吃掉一行正文的高度。
                 */
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(12.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(bg, bg.copy(alpha = 0f)),
                            )
                        ),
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

    /*
     * 每屏都走官方的 `ScreenScaffold`，而不是自己拿 `AppScaffold` 拼。
     *
     * 差别不在外观，在三件它替我们做的事：
     * 1. **时间文字与滚动联动**：滚上去时 TimeText 会淡出，不再一直压在内容上；
     * 2. **滚动指示器**：右侧那条细弧跟着列表走，长列表能看出自己在哪；
     * 3. **边缘按钮的定位**：`edgeButton` 槽按屏幕底边算形状，比自己 align
     *    到内容区底部更准（内容区底部不等于屏幕底边）。
     *
     * 传进去的必须是**列表自己的 state**，否则上面三件事都不跟手。
     * 没有列表的页面（表单、空态）传 null，用一个静态 ScrollState 顶上 ——
     * 它永远不滚，效果就是「时间文字常显」，与原来一致。
     */
    val edgeSlot: (@Composable BoxScope.() -> Unit) = { edgeButton?.invoke() }
    val staticScroll: LazyListState = rememberLazyListState()

    /*
     * `AppScaffold` 是**根**，`ScreenScaffold` 是**每屏**，两者不能只留一个。
     *
     * - `AppScaffold` 负责真正画出时间文字，并持有 `ScaffoldState`；
     * - `ScreenScaffold` 把这一屏的滚动状态交给那个 `ScaffoldState`，
     *   时间文字才知道「现在滚到哪了」——上滑时淡出、停下时回来。
     *
     * 只留 `ScreenScaffold` 的话不会报错，但**时间文字会消失**：
     * 它把内容登记给了一个没人绘制的空 state。反过来只留 `AppScaffold`
     * 就是改造前的样子：文字永远压在内容上，没有指示器、没有边缘按钮定位。
     */
    AppScaffold(
        modifier = Modifier.fillMaxSize(),
        timeText = { TimeText() },
        containerColor = bg,
    ) {
        if (listState != null) {
            ScreenScaffold(
                scrollState = listState,
                edgeButton = edgeSlot,
                modifier = Modifier.fillMaxSize(),
            ) { padding -> body(padding) }
        } else {
            ScreenScaffold(
                scrollState = staticScroll,
                edgeButton = edgeSlot,
                modifier = Modifier.fillMaxSize(),
            ) { padding -> body(padding) }
        }
    }
}

/**
 * 标准 Wear 顶栏：返回在左、标题居中、动作在右。
 *
 * 标题用 `Box` 铺满整行再居中，而不是「weight(1f) 后居中」——
 * 后者会被两侧按钮的宽度推偏：左边一颗返回、右边一颗设置，标题就会右移 22dp，
 * 左右不对称在圆屏上非常明显。
 */
@Composable
private fun CenteredBar(
    title: String,
    subtitle: String?,
    onBack: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit,
    inset: Dp,
) {
    /*
     * 圆表盘上顶栏再压 6dp：46 → 40。
     *
     * 屏幕直径只有 330dp，一屏能放的正文字数是固定的；顶栏每多占 6dp，
     * 就少半行对话。46 是 Wear 官方在方形/手机上的取值，圆盘上不需要那么多
     * 上下呼吸 —— 两侧本来就是黑的。
     */
    val round = LocalCircle.current != null
    val barHeight = if (round) 40.dp else 46.dp
    val titleSide = if (round) 40.dp else 48.dp
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = barHeight)
            .padding(horizontal = inset),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(horizontal = titleSide),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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

        if (onBack != null) {
            Box(modifier = Modifier.align(Alignment.CenterStart)) {
                M3eBackButton(onClick = onBack)
            }
        }

        Row(
            modifier = Modifier.align(Alignment.CenterEnd),
            verticalAlignment = Alignment.CenterVertically,
            content = actions,
        )
    }
}

/**
 * 动作多的页面用的顶栏：一排居中的圆图标 + 下方一行标题小字。
 *
 * 四颗 40dp 的图标加间隔是 172dp，圆屏顶栏的弦宽正好是这个量级 ——
 * 再塞一个标题就必然互相压。把标题降到第二行，两组各占一行，谁都不挤。
 *
 * 返回键也排进这一行（放在最左）。它是「动作」里最先被找的一个，
 * 混在一排 26dp 的图标里也认得出。
 */
@Composable
private fun StackedBar(
    title: String,
    onBack: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            // 间距 0：四颗 44dp 已经是 176dp，圆屏那一行的弦宽只有 189dp，
            // 再留间隔就顶到圆周了。图标本身只有 26dp，相邻之间视觉上仍有 18dp 空隙。
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) M3eBackButton(onClick = onBack)
            actions()
        }
        if (title.isNotBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 2.dp),
            )
        }
    }
}

/**
 * M3E 的返回键。
 *
 * ## 为什么是无底色的图标
 *
 * 灰底圆形（`FilledTonalIconButton`）在手机上是 FAB 的语言，出现在顶栏
 * 左上角会被读成「一颗悬在标题旁边的按钮」，而不是「返回」。
 *
 * Wear 的顶栏动作一律**无容器**：只有 26dp 的图标 + 44dp 的命中区。
 */
@Composable
fun M3eBackButton(onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(M3eWearTokens.touchTarget),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = LocalStrings.current.back,
            modifier = Modifier.size(24.dp),
        )
    }
}

/**
 * M3E 的顶栏图标按钮。
 *
 * 用 [IconButton] 而不是自己画：它会自动处理涟漪、最小触摸区与无障碍语义。
 *
 * 44dp 命中区 + 26dp 图标是 Wear 的 `IconSize` 规格。
 */
@Composable
fun M3eIconTap(
    icon: ImageVector,
    contentDescription: String?,
    enabled: Boolean = true,
    onClick: () -> Unit,
    /**
     * 命中区直径。默认 48dp（Wear 的推荐触控目标）。
     *
     * 五颗动作时传 36dp：5×44=220dp 已经超过圆屏那一行的弦宽（约 189dp），
     * 两侧的图标会被圆周切掉。
     */
    diameter: Dp = M3eWearTokens.touchTarget,
    /** 图标边长，默认 26dp（Wear M3 规范） */
    iconSize: Dp = 26.dp,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(diameter),
        enabled = enabled,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * M3E 底部的主操作按钮。
 *
 * 圆屏底部的 FAB 有硬要求：**直径不能超过 0.20d**。再大就会顶到圆周。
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
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                contentColor = MaterialTheme.colorScheme.error,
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
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(26.dp),
        )
    }
}

/** 一组横向紧挨着的 M3E 按钮：Expressive 的按钮组形态 */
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
