package com.dshwatch.ui.m3e

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.MaterialTheme as M3
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ButtonGroup
import androidx.wear.compose.material3.ButtonGroupDefaults
import androidx.wear.compose.material3.Card
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonDefaults
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.FilledIconButton
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButton
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.MaterialTheme as W3
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.RadioButton
import androidx.wear.compose.material3.Slider
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TextButton
import androidx.wear.compose.material3.TextToggleButton
import androidx.wear.compose.material3.TextToggleButtonDefaults

/**
 * M3E 图标动作定义，供 [M3eIconActionGroup] 渲染表达性弹性按钮组。
 */
data class M3eIconAction(
    val icon: ImageVector,
    val contentDescription: String,
    val primary: Boolean = false,
    val danger: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/**
 * M3E 文字动作定义，供 [M3eTextActionGroup] 渲染双胶囊弹性动作条。
 */
data class M3eTextAction(
    val label: String,
    val icon: ImageVector? = null,
    val primary: Boolean = false,
    val danger: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/**
 * M3E 全屏操作表条目定义，供 [M3eActionSheetDialog] 渲染大触控区滚屏选项。
 */
data class M3eSheetAction(
    val title: String,
    val subtitle: String? = null,
    val icon: ImageVector? = null,
    val selected: Boolean = false,
    val danger: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/**
 * Wear OS M3E 招牌交互组件：图标弹性按钮组 (`ButtonGroup` + `animateWidth` + `animatedShapes`)。
 *
 * 按下任一按钮时当前按钮横向弹性扩张、相邻按钮平滑避让，且圆角发生 Expressive 形变。
 */
@Composable
fun M3eIconActionGroup(
    actions: List<M3eIconAction>,
    modifier: Modifier = Modifier,
) {
    if (actions.isEmpty()) return
    ButtonGroup(
        modifier = modifier.fillMaxWidth(),
        spacing = ButtonGroupDefaults.Spacing,
        contentPadding = PaddingValues(horizontal = 2.dp),
    ) {
        actions.forEach { action ->
            val source = remember { MutableInteractionSource() }
            val btnMod = Modifier
                .weight(1f)
                .height(52.dp)
                .animateWidth(source)
            when {
                action.danger -> FilledTonalIconButton(
                    onClick = action.onClick,
                    modifier = btnMod,
                    enabled = action.enabled,
                    interactionSource = source,
                    shapes = IconButtonDefaults.animatedShapes(),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = W3.colorScheme.errorContainer,
                        contentColor = W3.colorScheme.onErrorContainer,
                    ),
                ) {
                    Icon(
                        imageVector = action.icon,
                        contentDescription = action.contentDescription,
                        modifier = Modifier.size(24.dp),
                    )
                }

                action.primary -> FilledIconButton(
                    onClick = action.onClick,
                    modifier = btnMod,
                    enabled = action.enabled,
                    interactionSource = source,
                    shapes = IconButtonDefaults.animatedShapes(),
                ) {
                    Icon(
                        imageVector = action.icon,
                        contentDescription = action.contentDescription,
                        modifier = Modifier.size(24.dp),
                    )
                }

                else -> FilledTonalIconButton(
                    onClick = action.onClick,
                    modifier = btnMod,
                    enabled = action.enabled,
                    interactionSource = source,
                    shapes = IconButtonDefaults.animatedShapes(),
                ) {
                    Icon(
                        imageVector = action.icon,
                        contentDescription = action.contentDescription,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

/**
 * Wear OS M3E 文字弹性按钮组（用于双胶囊操作，如「导入 TXT」「多选」或「拍照」「文件」）。
 */
@Composable
fun M3eTextActionGroup(
    actions: List<M3eTextAction>,
    modifier: Modifier = Modifier,
) {
    if (actions.isEmpty()) return
    ButtonGroup(
        modifier = modifier.fillMaxWidth(),
        spacing = 4.dp,
        contentPadding = PaddingValues(0.dp),
    ) {
        actions.forEach { action ->
            val source = remember { MutableInteractionSource() }
            val btnMod = Modifier
                .weight(1f)
                .height(48.dp)
                .animateWidth(source)
            val contentSlot: @Composable RowScope.() -> Unit = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (action.icon != null) {
                        Icon(
                            imageVector = action.icon,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = action.label,
                        style = W3.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            when {
                action.danger -> Button(
                    onClick = action.onClick,
                    modifier = btnMod,
                    enabled = action.enabled,
                    interactionSource = source,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = W3.colorScheme.errorContainer,
                        contentColor = W3.colorScheme.onErrorContainer,
                    ),
                    label = contentSlot,
                )

                action.primary -> Button(
                    onClick = action.onClick,
                    modifier = btnMod,
                    enabled = action.enabled,
                    interactionSource = source,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    label = contentSlot,
                )

                else -> FilledTonalButton(
                    onClick = action.onClick,
                    modifier = btnMod,
                    enabled = action.enabled,
                    interactionSource = source,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    label = contentSlot,
                )
            }
        }
    }
}

/**
 * M3E 入口卡片行（官方 `Card` + 圆形主色容器图标徽章 + 可选原生 [SurfaceTransformation]）。
 */
@Composable
fun M3eCardRow(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: String? = null,
    onClick: (() -> Unit)? = null,
    transformation: SurfaceTransformation? = null,
) {
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val compact = config.screenWidthDp < 200 || config.fontScale > 1.15f
    val body: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .size(if (compact) 34.dp else 38.dp)
                    .clip(CircleShape)
                    .background(W3.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(if (compact) 18.dp else 20.dp),
                    tint = W3.colorScheme.onPrimaryContainer,
                )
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
                Spacer(Modifier.width(4.dp))
                Text(
                    text = trailing,
                    style = W3.typography.labelSmall,
                    color = W3.colorScheme.secondary,
                    maxLines = 1,
                )
            }
            if (onClick != null) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = W3.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (onClick != null) {
        Card(
            onClick = onClick,
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = M3eWearTokens.rowMinHeight),
            contentPadding = M3eWearTokens.cardPadding,
            transformation = transformation,
        ) { body() }
    } else {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .clip(M3eWearTokens.cardShape)
                .background(W3.colorScheme.surfaceContainer),
        ) {
            Box(Modifier.padding(start = 14.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)) { body() }
        }
    }
}

/**
 * 一组设置项的外壳：M3E 中每项是独立的圆角卡片，中间留缝，不再用大卡片加细分隔线。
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

/** 一行设置项（可点走官方 `Card`，不可点走等形态 `M3eStaticSurface` 以免内容变灰） */
@Composable
fun M3eSettingRow(
    title: String,
    subtitle: String? = null,
    trailing: String? = null,
    @Suppress("UNUSED_PARAMETER") showDivider: Boolean = false,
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
                Spacer(Modifier.width(6.dp))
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
        Card(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(0.dp),
        ) { body() }
    } else {
        M3eStaticSurface { body() }
    }
}

/** 不可点击的静态容器，形状与色彩层级与官方 Card 保持一致 */
@Composable
internal fun M3eStaticSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(M3eWearTokens.cardShape)
            .background(W3.colorScheme.surfaceContainerHigh),
    ) {
        content()
    }
}

/** 整行开关：直接使用官方 Wear M3E `SwitchButton` */
@Composable
fun M3eSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    transformation: SurfaceTransformation? = null,
) {
    SwitchButton(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = Modifier.fillMaxWidth(),
        transformation = transformation,
        label = {
            Text(
                text = title,
                style = M3.typography.bodyMedium,
                maxLines = 2,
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
 * 分段选择器：官方 `ButtonGroup` + `TextToggleButton`（Expressive 形状随选中态由圆变圆角矩形）。
 */
@Composable
fun M3eSegmentedRow(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    if (options.isEmpty()) return
    ButtonGroup(
        modifier = Modifier.fillMaxWidth(),
        spacing = 4.dp,
        contentPadding = PaddingValues(0.dp),
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val source = remember { MutableInteractionSource() }
            TextToggleButton(
                checked = selected,
                onCheckedChange = { onSelect(index) },
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .animateWidth(source),
                interactionSource = source,
                shapes = TextToggleButtonDefaults.variantAnimatedShapes(),
            ) {
                Text(
                    text = label,
                    style = W3.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** 紧凑态标记：用于聊天/筛选场景控制 Chip 高度 */
internal val LocalCompactChatControls = androidx.compose.runtime.staticCompositionLocalOf { false }

/** 轻量胶囊标签（选中走 `FilledTonalButton`，未选中走 `OutlinedButton`） */
@Composable
fun M3eChip(
    text: String,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val sizing = if (LocalCompactChatControls.current) Modifier.height(34.dp) else Modifier.heightIn(min = 44.dp)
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
 * Wear OS Material 3 Expressive 贴底弧形主操作按钮 (`EdgeButton`)。
 *
 * 必须放置在 `ScreenScaffold` 的 `edgeButton` 槽内，随列表滚动自动贴合底部圆弧形变。
 */
@Composable
fun M3eEdgeButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    danger: Boolean = false,
    buttonSize: EdgeButtonSize = EdgeButtonSize.Small,
) {
    val colors = if (danger) {
        ButtonDefaults.buttonColors(
            containerColor = W3.colorScheme.errorContainer,
            contentColor = W3.colorScheme.onErrorContainer,
        )
    } else {
        ButtonDefaults.buttonColors()
    }
    EdgeButton(
        onClick = onClick,
        modifier = modifier,
        buttonSize = buttonSize,
        enabled = enabled,
        colors = colors,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(EdgeButtonDefaults.iconSizeFor(buttonSize)),
                )
                if (text.isNotBlank()) Spacer(Modifier.width(6.dp))
            }
            if (text.isNotBlank()) {
                Text(
                    text = text,
                    style = W3.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 主按钮（Wear 标准 52dp 高 + 26dp 图标 + 20sp 标签） */
@Composable
fun M3ePrimaryButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
    transformation: SurfaceTransformation? = null,
) {
    Button(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .height(ButtonDefaults.Height),
        enabled = enabled,
        transformation = transformation,
        icon = if (icon != null) {
            {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
            }
        } else {
            null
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

/** 柔和主操作按钮（Tonal 52dp，适合列表次级入口） */
@Composable
fun M3eTonalButton(
    text: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    transformation: SurfaceTransformation? = null,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = ButtonDefaults.Height),
        enabled = enabled,
        transformation = transformation,
        icon = if (icon != null) {
            {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
            }
        } else {
            null
        },
        label = {
            Text(
                text = text,
                style = W3.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        secondaryLabel = subtitle?.let {
            {
                Text(
                    text = it,
                    style = W3.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    )
}

/** 次级描边按钮（与主按钮同样 52dp 高，保证手表点击命中率） */
@Composable
fun M3eGhostButton(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    danger: Boolean = false,
    onClick: () -> Unit,
    transformation: SurfaceTransformation? = null,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .height(ButtonDefaults.Height),
        enabled = enabled,
        transformation = transformation,
        border = BorderStroke(
            1.dp,
            if (danger) W3.colorScheme.error else W3.colorScheme.outlineVariant,
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = if (danger) W3.colorScheme.error else W3.colorScheme.onSurface,
        ),
        icon = if (icon != null) {
            {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
            }
        } else {
            null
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

/** 空态展示 */
@Composable
fun M3eEmptyState(
    title: String,
    hint: String? = null,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 18.dp, horizontal = 14.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(W3.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = W3.colorScheme.onPrimaryContainer,
                )
            }
            Spacer(Modifier.height(10.dp))
        }
        Text(
            text = title,
            style = W3.typography.titleMedium,
            color = W3.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        if (!hint.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = hint,
                style = W3.typography.bodySmall,
                color = W3.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * Wear OS M3E 全屏滚屏操作表弹窗。
 *
 * 使用官方 `AlertDialog` 的 `ScalingLazyListScope` + 底部贴弧 `AlertDialogDefaults.EdgeButton`：
 * 每一项都是 52dp 大按钮并带鱼眼滚动缩放，彻底取代旧版挤在 190dp 框里的窄列表弹窗。
 */
@Composable
fun M3eActionSheetDialog(
    title: String,
    actions: List<M3eSheetAction>,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    cancelLabel: String? = null,
) {
    val s = com.dshwatch.ui.i18n.LocalStrings.current
    AlertDialog(
        visible = true,
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = title,
                style = W3.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        text = subtitle?.takeIf { it.isNotBlank() }?.let { sub ->
            {
                Text(
                    text = sub,
                    style = W3.typography.bodySmall,
                    color = W3.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        edgeButton = {
            AlertDialogDefaults.EdgeButton(
                onClick = onDismiss,
                colors = ButtonDefaults.filledTonalButtonColors(),
            ) {
                Text(
                    text = cancelLabel ?: s.cancel,
                    style = W3.typography.labelMedium,
                    maxLines = 1,
                )
            }
        },
    ) {
        items(actions.size) { index ->
            val act = actions[index]
            val iconSlot: (@Composable BoxScope.() -> Unit)? = act.icon?.let { vec ->
                {
                    Icon(
                        imageVector = vec,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            val labelSlot: @Composable RowScope.() -> Unit = {
                Text(
                    text = act.title,
                    style = W3.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val secondarySlot: (@Composable RowScope.() -> Unit)? = act.subtitle?.takeIf { it.isNotBlank() }?.let { sub ->
                {
                    Text(
                        text = sub,
                        style = W3.typography.labelSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            when {
                act.danger -> Button(
                    onClick = act.onClick,
                    enabled = act.enabled,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = W3.colorScheme.errorContainer,
                        contentColor = W3.colorScheme.onErrorContainer,
                    ),
                    icon = iconSlot,
                    label = labelSlot,
                    secondaryLabel = secondarySlot,
                )

                act.selected -> Button(
                    onClick = act.onClick,
                    enabled = act.enabled,
                    modifier = Modifier.fillMaxWidth(),
                    icon = iconSlot ?: {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    label = labelSlot,
                    secondaryLabel = secondarySlot,
                )

                else -> FilledTonalButton(
                    onClick = act.onClick,
                    enabled = act.enabled,
                    modifier = Modifier.fillMaxWidth(),
                    icon = iconSlot,
                    label = labelSlot,
                    secondaryLabel = secondarySlot,
                )
            }
        }
        item(key = "__edge_spacer__") {
            Spacer(Modifier.height(12.dp))
        }
    }
}

/**
 * 通用 M3E 对话框（兼容全项目 `GlassDialog` 分派与自定义表单弹窗）。
 *
 * 将正文放到官方 `AlertDialog` 的可滚动 `ScalingLazyListScope` 槽中，避免长内容被截断；
 * 底部使用官方贴弧 `AlertDialogDefaults.EdgeButton`。
 */
@Composable
fun M3eDialog(
    onDismissRequest: () -> Unit,
    title: String? = null,
    @Suppress("UNUSED_PARAMETER") maxContentHeight: Int = 300,
    edgeButton: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
    buttons: @Composable () -> Unit,
) {
    val s = com.dshwatch.ui.i18n.LocalStrings.current
    AlertDialog(
        visible = true,
        onDismissRequest = onDismissRequest,
        edgeButton = edgeButton ?: {
            AlertDialogDefaults.EdgeButton(
                onClick = onDismissRequest,
                colors = ButtonDefaults.filledTonalButtonColors(),
            ) {
                Text(
                    text = s.close,
                    style = W3.typography.labelMedium,
                    maxLines = 1,
                )
            }
        },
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
        content = {
            item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    content = content,
                )
            }
            item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    buttons()
                }
            }
            item(key = "__edge_spacer__") {
                Spacer(Modifier.height(12.dp))
            }
        },
    )
}

/**
 * Wear OS M3E 标准二次确认弹窗：顶部语义图标 + 标题正文 + 官方双圆按钮 (`ConfirmButton` / `DismissButton`)。
 */
@Composable
fun M3eConfirmDialog(
    title: String,
    text: String,
    @Suppress("UNUSED_PARAMETER") confirmText: String? = null,
    destructive: Boolean = true,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        visible = true,
        onDismissRequest = onDismiss,
        icon = {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(
                        if (destructive) W3.colorScheme.errorContainer else W3.colorScheme.primaryContainer,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (destructive) Icons.Filled.DeleteOutline else Icons.Outlined.Info,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = if (destructive) W3.colorScheme.onErrorContainer else W3.colorScheme.onPrimaryContainer,
                )
            }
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
            Text(
                text = text,
                style = W3.typography.bodySmall,
                color = W3.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(
                onClick = onConfirm,
                colors = if (destructive) {
                    IconButtonDefaults.filledIconButtonColors(
                        containerColor = W3.colorScheme.errorContainer,
                        contentColor = W3.colorScheme.onErrorContainer,
                    )
                } else {
                    IconButtonDefaults.filledIconButtonColors()
                },
            )
        },
        dismissButton = {
            AlertDialogDefaults.DismissButton(onClick = onDismiss)
        },
    )
}

/** 滑块（官方 Wear M3E `Slider`） */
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

/** 加减步进控制行 */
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
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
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
                shapes = IconButtonDefaults.animatedShapes(),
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
                shapes = IconButtonDefaults.animatedShapes(),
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

/** 行尾勾选图标 */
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

/** 轻量说明文字 */
@Composable
fun M3eCaption(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = M3.typography.labelSmall,
        color = W3.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** 分组小标题 */
@Composable
fun M3eSectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = W3.typography.labelMedium,
        color = W3.colorScheme.primary,
        textAlign = TextAlign.Start,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

/** 兼容入口：保留供经典页 M3E 气泡分派引用 */
@Composable
fun M3eBubble(
    isUser: Boolean,
    label: String,
    headerTrailing: @Composable RowScope.() -> Unit = {},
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

/** 对话框底部动作按钮 */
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

/** 整行单选按钮（官方 Wear M3E `RadioButton`） */
@Composable
fun M3eRadioRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    hint: String? = null,
    transformation: SurfaceTransformation? = null,
) {
    RadioButton(
        selected = selected,
        onSelect = onClick,
        modifier = Modifier.fillMaxWidth(),
        transformation = transformation,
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

/** 对话框内的选项行（兼容 `GlassDialogRow` 分派） */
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
            .heightIn(min = if (compact) 44.dp else 48.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(
                if (selected) W3.colorScheme.primaryContainer.copy(alpha = 0.55f)
                else W3.colorScheme.surfaceContainer,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = M3.typography.bodyMedium,
                color = when {
                    !enabled -> W3.colorScheme.onSurface.copy(alpha = 0.42f)
                    selected -> W3.colorScheme.onPrimaryContainer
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
