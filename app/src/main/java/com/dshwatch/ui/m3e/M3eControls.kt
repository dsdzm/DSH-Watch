package com.dshwatch.ui.m3e

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.MaterialTheme as M3
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ButtonGroup
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonDefaults
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.MaterialTheme as W3
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.RadioButton
import androidx.wear.compose.material3.Slider
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TextButton

/**
 * M3E 的「一行入口卡片」。
 *
 * 对应经典界面的 `WearCardRow`：图标 + 标题 + 副标题 + 右侧箭头。
 *
 * ## 为什么不用 Row 自己画
 *
 * `Card` 提供的不只是圆角底色：它带 Expressive 的**按下形变**
 * （按住时形状圆角变大、松手回弹）、涟漪从手指落点扩散、以及
 * `SurfaceTransformation` 在高亮/聚焦时的整体位移。
 *
 * 自己画 Row 只能做到「有背景 + 点了有回调」，那正是两套界面看起来
 * 「一个是原生应用、一个是仿的」的差别所在。
 */
@Composable
fun M3eCardRow(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val compact = config.screenWidthDp < 200 || config.fontScale > 1.15f
    val body: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier.size(if (compact) 36.dp else 40.dp)
                    .clip(RoundedCornerShape(50))
                    .background(W3.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(if (compact) 18.dp else 22.dp),
                    tint = W3.colorScheme.onPrimaryContainer)
            }
            Spacer(Modifier.width(if (compact) 10.dp else 12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = W3.typography.labelMedium,
                    color = W3.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = W3.typography.bodySmall,
                        color = W3.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (trailing != null) {
                Text(trailing, style = W3.typography.labelSmall, color = W3.colorScheme.secondary, maxLines = 1)
            }
            if (onClick != null) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = W3.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (onClick != null) {
        Card(
            onClick = onClick,
            modifier = modifier.fillMaxWidth().heightIn(min = M3eWearTokens.rowMinHeight),
            contentPadding = M3eWearTokens.cardPadding,
        ) { body() }
    } else {
        // 同 [M3eSettingRow]：不可点 ≠ 不可用，别压低整块内容的透明度
        Box(
            modifier = modifier
                .fillMaxWidth()
                .clip(M3eWearTokens.cardShape)
                .background(W3.colorScheme.surfaceContainer),
        ) {
            Box(Modifier.padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)) { body() }
        }
    }
}

/**
 * 一组设置项的外壳。
 *
 * 经典界面里它是一张**大卡片**，里面用分隔线切成多行；M3E 里反过来 ——
 * 每一项自己是独立卡片，之间留 6dp。这是 Expressive 的「一组胶囊」形态：
 * 相邻卡片之间看得见缝，单独一项就是一颗完整的圆角块。
 *
 * 所以这个容器只剩「纵向排列」一个职责，不再画背景。
 */
@Composable
fun M3eSettingCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(M3eWearTokens.itemGap),
        content = content,
    )
}

/**
 * 一行设置文本（不带卡片背景）。
 *
 * 用于「卡片内部的多行文字」：标题 + 副标题 + 右侧当前值。
 * 与 [M3eSettingRow] 的区别是它**自己不是卡片**——放在 [M3eSettingCard] 里
 * 就是一整块内容，放在外面就是裸文字。
 */
@Composable
fun M3eSettingRow(
    title: String,
    subtitle: String? = null,
    trailing: String? = null,
    showDivider: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val body: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = M3eWearTokens.rowMinHeight)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = M3.typography.bodyMedium,
                    color = W3.colorScheme.onSurface,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = M3.typography.labelSmall,
                        color = W3.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (trailing != null) {
                Text(
                    text = trailing,
                    style = M3.typography.labelMedium,
                    color = W3.colorScheme.primary,
                    maxLines = 1,
                )
            }
        }
    }
    if (onClick != null) {
        Card(onClick = onClick, modifier = Modifier.fillMaxWidth(), content = { body() })
    } else {
        // 不可点的行不能走 `Card(enabled = false)`：那会把内容压到 38% 透明，
        // 读起来像"这一项坏了"。它只是没有动作，不是不可用 —— 所以画一块
        // 同样形状、同样容器色的静态底。
        M3eStaticSurface { body() }
    }
}

/** 一块不可点击的容器，形状与 [Card] 一致 */
@Composable
internal fun M3eStaticSurface(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(M3eWearTokens.cardShape)
            .background(W3.colorScheme.surfaceContainerHigh),
    ) {
        content()
    }
}

/**
 * 带开关的一行。
 *
 * 直接用它自己的 `SwitchButton`：这个组件的开关不是"一个开关控件贴在行尾"，
 * 而是**整行就是开关**——按下整块卡片，拇指从左边滑到右边，文字跟着变色。
 * 这正是 Expressive 的交互语言，也是自己拼 Row + Switch 拼不出来的部分。
 */
@Composable
fun M3eSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    SwitchButton(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = Modifier.fillMaxWidth(),
        label = {
            Text(
                text = title,
                style = M3.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        secondaryLabel = subtitle?.let {
            {
                Text(
                    text = it,
                    style = M3.typography.labelSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    )
}

/**
 * 分段选择器。
 *
 * 用 [ButtonGroup]：这是 M3E 最标志性的组件。组内按钮**共享宽度**、
 * 相邻处圆角压平，看起来是一条连续的控件而不是三颗独立按钮。
 *
 * 选中态用 `Button`（实心主色），未选中用 `FilledTonalButton`（浅一档）——
 * 两者同属 ButtonGroup，宽度会自动对齐，不需要把 `weight` 算成 1/n。
 */
@Composable
fun M3eSegmentedRow(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    if (options.isEmpty()) return
    ButtonGroup(
        Modifier.fillMaxWidth(),
        // 组内间距 4dp：Expressive 的按钮组靠"挨得近"成为一个整体，
        // 拉开到 8dp 以上就变成三颗独立按钮了
        4.dp,
        0.dp,
        PaddingValues(0.dp),
        Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            // InteractionSource 必须 remember：它承载"按住了"的状态，
            // 每次重组新建一个的话，形变动画会在手指还没抬起来时被重置
            val source = androidx.compose.runtime.remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            /*
             * 高度给到 48dp 而不是默认 52dp。
             *
             * 52dp 是单个按钮的高度；一组横排按钮并排时，视觉重心会往下压，
             * 52 在圆屏上会把下面的内容挤走。48dp 仍然是规范里触摸目标的下限，
             * 所以"变小"只发生在视觉上，命中率没变。
             */
            val itemModifier = Modifier
                .weight(1f)
                .height(48.dp)
                .animateWidth(source)
            // 标签用 labelMedium（15sp）而不是按钮的 labelLarge（20sp）：
            // 一组里要放 2–3 项，20sp 在三分之一屏宽里会直接省略成「…」
            val itemLabel: @Composable RowScope.() -> Unit = {
                Text(
                    text = label,
                    style = W3.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
            if (selected) {
                Button(
                    onClick = { onSelect(index) },
                    modifier = itemModifier,
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    label = itemLabel,
                )
            } else {
                FilledTonalButton(
                    onClick = { onSelect(index) },
                    modifier = itemModifier,
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    label = itemLabel,
                )
            }
        }
    }
}

/** 小标签。选中 = 实心主色，未选中 = 描边 */
// 聊天页的模型和 Agent 按钮共用一行，其他页面保留较大的触控区。
internal val LocalCompactChatControls = androidx.compose.runtime.staticCompositionLocalOf { false }

@Composable
fun M3eChip(
    text: String,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val sizing = if (LocalCompactChatControls.current) Modifier.height(32.dp) else Modifier.heightIn(min = 44.dp)
    if (selected) {
        FilledTonalButton(
            onClick = onClick ?: {},
            enabled = onClick != null,
            modifier = sizing,
            contentPadding = PaddingValues(horizontal = 12.dp),
            label = {
                Text(
                    text = text,
                    style = W3.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
        )
    } else {
        OutlinedButton(
            onClick = onClick ?: {},
            enabled = onClick != null,
            modifier = sizing,
            contentPadding = PaddingValues(horizontal = 12.dp),
            border = BorderStroke(1.dp, W3.colorScheme.outlineVariant),
            label = {
                Text(
                    text = text,
                    style = W3.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
        )
    }
}

/**
 * 页面底部的「边缘按钮」（EdgeButton）。
 *
 * ## 为什么不是把主按钮塞在列表最后一项
 *
 * 圆屏的底部弧线只有中间一小段够宽。列表的最后一项滚到底时正落在**圆周上**，
 * 那一行的可点宽度只剩中间几十 dp —— 按钮看起来有 200dp 宽，实际能按中的
 * 只有中间那一块。这就是官方把 EdgeButton 单独做在页面底边的原因：
 * 它沿着底部弧线展开，把整条边都变成命中区。
 *
 * ## 什么时候用它
 *
 * 一屏只有**一个**主操作时（开始新对话、重试、继续）。两个以上的动作
 * 用 [M3eButtonRow]，不要并排两颗 EdgeButton —— 底部弧线放不下，
 * 两侧会被切掉。
 *
 * 它必须放在 [M3eScaffold] 的 `edgeButton` 槽里，不能作为列表项：
 * `TransformingLazyColumn` 会给列表项套鱼眼变换，按钮会跟着缩小、变形。
 */
@Composable
fun M3eEdgeButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    EdgeButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(EdgeButtonDefaults.MediumIconSize),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            style = W3.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 主按钮。
 *
 * ## 尺寸是查出来的，不是估的
 *
 * Wear M3 的按钮高度就是 [ButtonDefaults.Height]（52dp），标签是
 * `labelLarge`（20sp），图标 26dp。这三个数决定了「这看起来像不像手表」：
 *
 * - **52dp** 是戴着手套、手指有点湿时也点得中的高度；手机上 40dp 的那套搬过来
 *   会显得又矮又挤。
 * - **20sp** 的标签不是"字号偏大"，而是手表上的正文尺寸：屏幕离眼睛近，
 *   字必须比手机上大。用 14sp 会让整屏幕看起来像缩略图。
 * - **26dp 图标**同理，18dp 在 52dp 的按钮里会显得孤零零。
 *
 * ## 为什么用 icon / label 两个槽，而不是自己拼 Row
 *
 * 组件内部会算「图标占左边多少、标签在剩下的空间里居中」。
 * 自己拼 Row 只能做到「图标 + 左对齐文字」，那正是手机按钮的样子。
 */
@Composable
fun M3ePrimaryButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {    Button(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .height(ButtonDefaults.Height),
        enabled = enabled,
        icon = {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
            }
        },
        label = {
            Text(
                text = text,
                style = W3.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        },
    )
}

/**
 * 次级按钮：描边、同样 52dp。
 *
 * 和主按钮**同样的高度**是刻意的。手表上「次要」不等于「更小」——
 * 它仍然必须点得中，只是视觉权重低一档（描边 vs 实心）。
 * 手机上那个「主按钮大、次按钮小」的层级，搬到手表上就变成了
 * 「次按钮点不到」。
 */
@Composable
fun M3eGhostButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .height(ButtonDefaults.Height),
        enabled = enabled,
        border = BorderStroke(
            1.dp,
            if (danger) W3.colorScheme.error else W3.colorScheme.outlineVariant,
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = if (danger) W3.colorScheme.error else W3.colorScheme.onSurface,
        ),
        icon = {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
            }
        },
        label = {
            Text(
                text = text,
                style = W3.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        },
    )
}

/** 空态 */
@Composable
fun M3eEmptyState(title: String, hint: String? = null, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp, horizontal = 12.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = M3.typography.titleSmall,
            color = W3.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (!hint.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = hint,
                style = M3.typography.bodySmall,
                color = W3.colorScheme.outline,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * 对话框。
 *
 * 用 Wear 的 [AlertDialog]，不是手机的 `AlertDialog`：前者会把内容做成
 * **可滚动的圆形卡片**，在圆屏上边缘永远收在圆周内；后者是矩形，
 * 顶部那行标题会被圆周切掉。
 *
 * ## `confirmButton` 是一行，不是一个盒子
 *
 * 这一点是踩出来的：Wear 的签名是
 * `confirmButton: @Composable RowScope.() -> Unit` —— 它把槽里发出的东西
 * **横着排**。而 M3E 的按钮是整宽按钮（52dp 高、`fillMaxWidth`），
 * 两个一起塞进去，第一个就吃掉整行宽度，第二个被挤到对话框外面：
 * 界面上只剩「取消」，「保存」整个人间蒸发。
 *
 * 用户报的现象就是这一句：「m3e 主题有一些保存的选项没有了，只剩取消了」。
 *
 * 所以这里**必须**先包一层 [Column]：在 [RowScope] 里它拿到整行宽度，
 * 里面的按钮再纵向堆叠，每颗都是整宽、都能点到。竖排也正好合乎手表读法 ——
 * 两颗并排各 90dp，1.4 英寸屏上根本按不准。
 *
 * ## 为什么显式把 `dismissButton` 置空
 *
 * Wear 的 `AlertDialog` **默认带一颗 × 图标按钮**（`AlertDialogDefaults.DismissButton`），
 * 即使调用方没传。于是「切换模式」这类只有一个「取消」的弹窗会同时出现
 * **左下角一颗 ×、下面一行「取消」** —— 两个按钮干的是同一件事，
 * 而手表一屏本来就只够放一个动作。
 *
 * 关掉它的正确姿势不是「调用方别传取消」，而是这里显式给一个空的
 * `dismissButton`：关闭依然有三条路（下滑、按返回、点遮罩），
 * 只是不再多画一颗重复的按钮。
 */
@Composable
fun M3eDialog(
    onDismissRequest: () -> Unit,
    title: String? = null,
    maxContentHeight: Int = 300,
    content: @Composable ColumnScope.() -> Unit,
    buttons: @Composable () -> Unit,
) {
    AlertDialog(
        visible = true,
        onDismissRequest = onDismissRequest,
        confirmButton = {
            // 见上：这一槽是 RowScope，不包一层 Column 就会被横着排，第二颗按钮出界
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                buttons()
            }
        },
        // 见上：默认那颗 × 与调用方的「取消」重复，这里不要
        dismissButton = {},
        title = {
            if (title != null) {
                Text(
                    text = title,
                    style = W3.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        text = {
            /*
             * 高度上限压到 190dp。
             *
             * `text` 槽是固定区域，不像 `content` 那样能滚 —— 给它 300dp
             * 在直径 400dp 的表上会直接顶到圆周外面，底部按钮被切掉。
             * 190dp 是「标题 + 按钮 + 上下留白」之后还能落进圆里的余量。
             *
             * 内容自己带滚动（`scrollable = false` 那类调用）时，这里仍然只是
             * 一个上限，不会产生第二层滚动容器。
             */
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = minOf(maxContentHeight, 190).dp)
                    /*
                     * 内容超出上限时必须能滚，不能裁。
                     *
                     * 会话菜单五项、模型列表十二项都超过 190dp：不滚的话
                     * 底部那几项直接被切掉，而且**不会有任何报错** ——
                     * 用户看到的是「菜单里没有删除」，而不是「内容被截断了」。
                     * 这一条和 1.23.3 的按钮出界是同一类问题：槽位溢出后
                     * 不会崩，只是静静地少东西。
                     */
                    .verticalScroll(rememberScrollState()),
                content = content,
            )
        },
    )
}

/**
 * 二次确认。
 *
 * ## 只有一个按钮，这是规范不是偷懒
 *
 * Wear 的对话框里**没有「取消」按钮**：关掉它的方式是下滑，或者按表冠/返回。
 * 手机上的「取消 / 确定」并排是双指操作留下的习惯，在 1.5 英寸的屏幕上
 * 两颗并排按钮各自只有 60dp 宽，命中率会掉一半。
 *
 * 所以这里只画确认那一个（52dp、整宽），并在正文下面补一句「下滑取消」——
 * 提示比多画一个按钮便宜，也比用户以为退不出去好。
 */
@Composable
fun M3eConfirmDialog(
    title: String,
    text: String,
    confirmText: String? = null,
    destructive: Boolean = true,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val s = com.dshwatch.ui.i18n.LocalStrings.current
    AlertDialog(
        visible = true,
        onDismissRequest = onDismiss,
        // 同上：默认那颗 × 与「下滑取消」的提示重复，这里不画
        dismissButton = {},
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ButtonDefaults.Height),
                colors = if (destructive) {
                    // 破坏性动作用 errorContainer 而不是纯 error：
                    // 纯红实心在 OLED 表上整块发光，反而看不清字
                    ButtonDefaults.buttonColors(
                        containerColor = W3.colorScheme.errorContainer,
                        contentColor = W3.colorScheme.onErrorContainer,
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
                label = {
                    Text(
                        text = confirmText ?: if (destructive) s.delete else s.ok,
                        style = W3.typography.labelLarge,
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                    )
                },
            )
        },
        title = {
            Text(
                text = title,
                style = W3.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = text,
                    style = W3.typography.bodySmall,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "下滑取消",
                    style = W3.typography.labelSmall,
                    color = W3.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        },
    )
}

/**
 * 滑块。
 *
 * M3E 的 Slider 自带上下两个图标位（减/加），按下时轨道会变粗、
 * 拇指会放大。这些都是组件内部状态，不需要调用方管。
 */
@Composable
fun M3eSlider(
    value: Float,
    onChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    label: String,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    valueText: String? = null,
    enabled: Boolean = true,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = M3.typography.bodyMedium,
                color = W3.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (valueText != null) {
                Text(
                    text = valueText,
                    style = M3.typography.labelMedium,
                    color = W3.colorScheme.primary,
                )
            }
        }
        Slider(
            value = value,
            onValueChange = onChange,
            steps = steps,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            valueRange = valueRange,
        )
    }
}

/**
 * 加减一行。
 *
 * 用两颗 `IconButton` 而不是自绘：M3E 的图标按钮有固定的 48dp 触摸区和
 * 按下形变，戴手套时命中率明显高于裸图标。
 */
@Composable
fun M3eStepperRow(
    title: String,
    value: String,
    onDecrease: (() -> Unit)? = null,
    onIncrease: (() -> Unit)? = null,
    subtitle: String? = null,
) {
    M3eStaticSurface {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = M3.typography.bodyMedium,
                    color = W3.colorScheme.onSurface,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = M3.typography.labelSmall,
                        color = W3.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(
                onClick = { onDecrease?.invoke() },
                enabled = onDecrease != null,
                modifier = Modifier.size(44.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = value,
                style = M3.typography.labelLarge,
                color = W3.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
            IconButton(
                onClick = { onIncrease?.invoke() },
                enabled = onIncrease != null,
                modifier = Modifier.size(44.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowUp,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** 勾选态的小图标，给「已选」这类行尾用 */
@Composable
fun M3eCheckMark(visible: Boolean) {
    if (!visible) return
    Icon(
        imageVector = Icons.Filled.Check,
        contentDescription = null,
        modifier = Modifier.size(16.dp),
        tint = W3.colorScheme.primary,
    )
}

/** 一行说明文字（无卡片），常用于卡片内补充 */
@Composable
fun M3eCaption(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = M3.typography.labelSmall,
        color = W3.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

/** 分组标题 */
@Composable
fun M3eSectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = W3.typography.labelMedium,
        color = W3.colorScheme.primary,
        textAlign = TextAlign.Start,
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

/** 一个空箱子，只为占位（对齐用） */
@Composable
internal fun M3eGap(height: Int) = Spacer(Modifier.height(height.dp))

/** 未使用告警的抑制：保留 import 供后续扩展 */
private val unusedBox: (@Composable () -> Unit)? = null

/**
 * 对话气泡。
 *
 * ## 为什么 M3E 下不看 `layout` 设置
 *
 * 经典界面给了三种排版（气泡 / 卡片 / 极简），那是**在没有 M3E 的情况下**
 * 自己凑出来的层次手段。M3E 里这件事由组件本身解决：`Card` 的容器色、
 * 圆角、按下形变已经把「这是一条消息」说清楚了，再加一层「卡片模式 / 极简模式」
 * 只是在同一套视觉语言上叠补丁。
 *
 * 所以 M3E 下统一走这一种：**标签在上、卡片在下**。用户选气泡还是卡片，
 * 切回经典界面依然生效。
 */
@Composable
fun M3eBubble(
    isUser: Boolean,
    label: String,
    headerTrailing: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = M3.typography.labelSmall,
                color = if (isUser) W3.colorScheme.primary else W3.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(4.dp))
            headerTrailing()
        }
        /*
         * 消息气泡用静态容器，不用 `Card(enabled = false)`。
         *
         * 那会把整条消息压到 38% 透明 —— 表现是「一进 M3E 模式，历史消息全变灰」。
         * 气泡本来也不需要按下的形变：它是内容，不是按钮。
         */
        Box(
            modifier = Modifier
                .fillMaxWidth(if (isUser) 0.96f else 1f)
                .clip(RoundedCornerShape(26.dp))
                .background(
                    if (isUser) W3.colorScheme.primaryContainer else W3.colorScheme.surfaceContainerHigh,
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides if (isUser) {
                    W3.colorScheme.onPrimaryContainer
                } else {
                    W3.colorScheme.onSurface
                },
            ) {
                Column(content = content)
            }
        }
    }
}

/**
 * 对话框底部的一个动作。
 *
 * 对应经典界面的 `GlassDialogButton`。区别在高度：那边是 34dp 的胶囊，
 * 这边 52/48dp —— 对话框是"必须点准"的场景，尤其是确认删除。
 *
 * [primary] 为 true 用实心主色，否则用 Wear 的 [TextButton]：
 * 它是"只剩文字"的按钮，仍然整宽、仍然 48dp 高，不是手机上那个
 * 挤在右下角的小文字链接。
 */
@Composable
fun M3eDialogAction(
    label: String,
    primary: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    if (primary) {
        M3ePrimaryButton(text = label, enabled = enabled, onClick = onClick)
        return
    }
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .height(ButtonDefaults.CompactButtonHeight),
    ) {
        Text(
            text = label,
            style = W3.typography.labelLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * 单选项。
 *
 * Wear 的 [RadioButton] 不是"一个小圆点贴在行尾"——**整行就是单选项**，
 * 左边的圆圈、中间的主副标题、按下时整块的形变，都是同一个组件。
 * 手机上的写法（Row + RadioButton + 自己处理点击）在表上会出现
 * "只有圆点能点"的空洞感，而这里整行 48dp 都能点。
 *
 * 没有 `leading`（图标、色块）时才用它；有自定义前置内容的选择行
 * 仍然走经典实现 —— 硬塞进 RadioButton 会把前置内容挤掉。
 */
@Composable
fun M3eRadioRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    hint: String? = null,
) {
    RadioButton(
        selected = selected,
        onSelect = onClick,
        modifier = Modifier.fillMaxWidth(),
        label = {
            Text(
                text = title,
                style = W3.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        secondaryLabel = hint?.let {
            {
                Text(
                    text = it,
                    style = W3.typography.labelSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    )
}

/**
 * 对话框里的一行选项（紧凑形态）。
 *
 * ## 为什么不用 [RadioButton]
 *
 * Wear 的 `RadioButton` 每行 56~64dp：它要留出按下形变的空间，还要把
 * 主标题和副标题分开排。放进 `AlertDialog` 的正文槽（上限 190dp）时，
 * 三个选项就已经 170dp 打底 —— 标题和底部按钮会把内容顶出圆周。
 *
 * 这里保留同样的信息密度（标题 + 一行说明，40dp 一行），但把「选中」
 * 表达成**染色底 + 行尾勾**。手表上一眼能看出选了哪个，代价是 0dp 高度。
 */
@Composable
fun M3eDialogRow(
    title: String,
    subtitle: String? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val compact = LocalCompactChatControls.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (compact) 40.dp else 48.dp)
            .clip(RoundedCornerShape(if (compact) 14.dp else 20.dp))
            .then(
                if (selected) {
                    Modifier.background(W3.colorScheme.primaryContainer.copy(alpha = 0.45f))
                } else {
                    Modifier
                },
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = M3.typography.bodyMedium,
                color = when {
                    !enabled -> W3.colorScheme.onSurface.copy(alpha = 0.42f)
                    selected -> W3.colorScheme.primary
                    else -> W3.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = M3.typography.labelSmall,
                    color = W3.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Spacer(Modifier.width(6.dp))
            M3eCheckMark(visible = true)
        }
    }
}
