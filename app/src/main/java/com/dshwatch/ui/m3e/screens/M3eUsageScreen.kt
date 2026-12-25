package com.dshwatch.ui.m3e.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.LinearProgressIndicator
import androidx.wear.compose.material3.MaterialTheme as W3
import androidx.wear.compose.material3.Text
import com.dshwatch.core.AppContainer
import com.dshwatch.data.usage.DayUsage
import com.dshwatch.data.usage.UsageAggregate
import com.dshwatch.data.usage.UsageRepository
import com.dshwatch.ui.components.ContextUsageCard
import com.dshwatch.ui.i18n.LocalStrings
import com.dshwatch.ui.m3e.M3eCaption
import com.dshwatch.ui.m3e.M3eConfirmDialog
import com.dshwatch.ui.m3e.M3eEmptyState
import com.dshwatch.ui.m3e.M3eGhostButton
import com.dshwatch.ui.m3e.M3eList
import com.dshwatch.ui.m3e.M3eScreenScaffold
import com.dshwatch.ui.m3e.M3eSegmentedRow
import com.dshwatch.ui.m3e.M3eStaticSurface
import com.dshwatch.ui.m3e.M3eWearTokens
import com.dshwatch.ui.m3e.rememberM3eListState
import com.dshwatch.ui.nav.WatchNavigator
import com.dshwatch.util.Fmt
import kotlinx.coroutines.launch

/**
 * Wear OS Material 3 Expressive 用量统计页（独立实现）。
 *
 * - 无固定顶栏，采用 `ListHeader` + 表达性 `ButtonGroup` 时间段选择器；
 * - 主汇总采用高强调 `primaryContainer` Hero 卡片展示总 Token 与花费；
 * - 按模型分布引入官方 Wear `LinearProgressIndicator` 直观对比占比。
 */
@Composable
fun M3eUsageScreen(
    container: AppContainer,
    @Suppress("UNUSED_PARAMETER") nav: WatchNavigator,
) {
    val s = LocalStrings.current
    val scope = rememberCoroutineScope()
    val listState = rememberM3eListState(key = "m3e:usage")

    val records by container.usageRepo.records.collectAsStateWithLifecycle()
    var period by remember { mutableIntStateOf(0) }
    var showClear by remember { mutableStateOf(false) }

    val snapshot by container.engine.context.collectAsStateWithLifecycle()
    val conversation by container.engine.conversation.collectAsStateWithLifecycle()
    val insight = snapshot?.takeIf { it.conversationId == conversation?.id }?.insight

    LaunchedEffect(Unit) { container.usageRepo.ensureLoaded() }

    val now = remember(records) { System.currentTimeMillis() }
    val (from, to) = when (period) {
        0 -> Fmt.startOfDay(now) to (now + 1)
        1 -> (now - 7 * 86_400_000L) to (now + 1)
        2 -> Fmt.startOfMonth(now) to (now + 1)
        else -> 0L to Long.MAX_VALUE
    }
    val aggregate = remember(records, period) { UsageRepository.aggregate(records, from, to) }
    val periodLabels = listOf(s.periodToday, s.periodWeek, s.periodMonth, s.periodAll)

    M3eScreenScaffold(listState = listState) {
        M3eList(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            hasEdgeButton = false,
        ) {
            header(
                title = s.usageTitle,
                subtitle = periodLabels.getOrNull(period),
            )

            // 两行 2x2 Expressive ButtonGroup 切换区间，避免四个中文标签挤在一行被省略
            item(key = "__period_top__") {
                M3eSegmentedRow(
                    options = listOf(s.periodToday, s.periodWeek),
                    selectedIndex = if (period in 0..1) period else -1,
                    onSelect = { period = it },
                )
            }
            item(key = "__period_bottom__") {
                M3eSegmentedRow(
                    options = listOf(s.periodMonth, s.periodAll),
                    selectedIndex = if (period in 2..3) period - 2 else -1,
                    onSelect = { period = it + 2 },
                )
            }

            if (insight != null) {
                subHeader(title = s.ctxTitle, key = "__hdr_ctx__")
                item(key = "__ctx__") { ContextUsageCard(insight) }
            }

            if (aggregate.isEmpty) {
                item(key = "__empty__") {
                    M3eEmptyState(
                        title = s.noUsage,
                        hint = "发几条消息后这里会出现统计",
                        icon = Icons.Outlined.BarChart,
                    )
                }
                return@M3eList
            }

            subHeader(title = s.totalTokens, key = "__hdr_total__")
            item(key = "__total__") { HeroTotalCard(aggregate) }

            if (aggregate.byDay.isNotEmpty()) {
                subHeader(title = s.byDay, key = "__hdr_day__")
                item(key = "__day__") {
                    M3eStaticSurface {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            DayBars(days = aggregate.byDay.takeLast(14))
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "${aggregate.byDay.first().day} → ${aggregate.byDay.last().day}",
                                style = W3.typography.labelSmall,
                                color = W3.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            subHeader(title = s.byModel, key = "__hdr_model__")
            val topModels = aggregate.byModel.take(8)
            val totalForRatio = aggregate.total.coerceAtLeast(1).toFloat()
            items(topModels.size, key = { "m_$it" }) { index ->
                val model = topModels[index]
                val share = ((model.prompt + model.completion).toFloat() / totalForRatio).coerceIn(0.02f, 1f)
                M3eStaticSurface {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = model.model,
                            style = W3.typography.labelMedium,
                            color = W3.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = model.providerName,
                                style = W3.typography.labelSmall,
                                color = W3.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "↑${Fmt.tokens(model.prompt)} ↓${Fmt.tokens(model.completion)}",
                                style = W3.typography.labelSmall,
                                color = W3.colorScheme.secondary,
                                maxLines = 1,
                            )
                        }
                        LinearProgressIndicator(
                            progress = { share },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            subHeader(title = "维护", key = "__hdr_maint__")
            nativeItem(key = "__clear__") { mod, tf ->
                M3eGhostButton(
                    text = s.clearUsage,
                    icon = Icons.Outlined.DeleteOutline,
                    danger = true,
                    modifier = mod,
                    transformation = tf,
                    onClick = { showClear = true },
                )
            }

            item(key = "__note__") {
                M3eCaption("标有「估算」的记录来自本地估算器；花费按供应商单价折算。")
            }
        }
    }

    if (showClear) {
        M3eConfirmDialog(
            title = s.clearUsage,
            text = s.clearUsageConfirm,
            onConfirm = {
                showClear = false
                scope.launch { container.usageRepo.clear() }
            },
            onDismiss = { showClear = false },
        )
    }
}

@Composable
private fun HeroTotalCard(aggregate: UsageAggregate) {
    val s = LocalStrings.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(M3eWearTokens.heroShape)
            .background(W3.colorScheme.primaryContainer)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = Fmt.tokens(aggregate.total),
                style = W3.typography.titleLarge,
                color = W3.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            Text(
                text = Fmt.money(aggregate.cost),
                style = W3.typography.labelMedium,
                color = W3.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
            )
        }
        Spacer(Modifier.height(2.dp))
        HeroKvRow(s.promptTokens, Fmt.tokens(aggregate.prompt))
        HeroKvRow(s.completionTokens, Fmt.tokens(aggregate.completion))
        if (aggregate.cached > 0) HeroKvRow(s.cachedTokens, Fmt.tokens(aggregate.cached))
        HeroKvRow(s.requestsLabel, aggregate.requests.toString())
    }
}

@Composable
private fun HeroKvRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = W3.typography.labelSmall,
            color = W3.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = value,
            style = W3.typography.labelMedium,
            color = W3.colorScheme.onPrimaryContainer,
        )
    }
}

@Composable
private fun DayBars(days: List<DayUsage>) {
    if (days.isEmpty()) return
    val max = days.maxOf { it.total }.coerceAtLeast(1)
    val latestColor = W3.colorScheme.primary
    val barColor = W3.colorScheme.secondary
    val emptyColor = W3.colorScheme.surfaceContainer

    Canvas(modifier = Modifier.fillMaxWidth().height(54.dp)) {
        val n = days.size
        val slot = size.width / n
        val barWidth = (slot * 0.62f).coerceAtLeast(3f)
        days.forEachIndexed { index, day ->
            val ratio = day.total.toFloat() / max
            val h = (size.height * ratio).coerceAtLeast(3f)
            val left = index * slot + (slot - barWidth) / 2f
            drawRoundRect(
                color = when {
                    day.total <= 0 -> emptyColor
                    index == days.lastIndex -> latestColor
                    else -> barColor
                },
                topLeft = Offset(left, size.height - h),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}
