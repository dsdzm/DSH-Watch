package com.dshwatch.ui.m3e.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme as W3
import androidx.wear.compose.material3.RadioButton
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import com.dshwatch.core.AppContainer
import com.dshwatch.domain.UiScale
import com.dshwatch.domain.model.Appearances
import com.dshwatch.domain.model.AppSettings
import com.dshwatch.domain.model.ChatLayouts
import com.dshwatch.domain.model.DeviceKinds
import com.dshwatch.domain.model.ScreenShapes
import com.dshwatch.domain.model.ThemeMode
import com.dshwatch.domain.model.UiStyles
import com.dshwatch.domain.roleplay.Scenes
import com.dshwatch.ui.components.PageDots
import com.dshwatch.ui.components.withHaptic
import com.dshwatch.ui.i18n.LocalStrings
import com.dshwatch.ui.m3e.M3eAppFrame
import com.dshwatch.ui.m3e.M3eCaption
import com.dshwatch.ui.m3e.M3eEdgeButton
import com.dshwatch.ui.m3e.M3eList
import com.dshwatch.ui.m3e.M3eReportTimeStatus
import com.dshwatch.ui.m3e.M3eScreenScaffold
import com.dshwatch.ui.m3e.M3eSegmentedRow
import com.dshwatch.ui.m3e.M3eSlider
import com.dshwatch.ui.m3e.M3eStaticSurface
import com.dshwatch.ui.m3e.M3eSwitchRow
import com.dshwatch.ui.m3e.M3eTonalButton
import com.dshwatch.ui.m3e.rememberM3eListState
import com.dshwatch.ui.screens.onboarding.OnboardingLayoutThumb
import com.dshwatch.ui.screens.onboarding.OnboardingSceneChoices
import com.dshwatch.ui.screens.onboarding.OnboardingShapeThumb
import com.dshwatch.ui.screens.onboarding.isChineseLanguage
import com.dshwatch.ui.screens.onboarding.tutorialPages
import com.dshwatch.ui.screens.scene.sceneIcon
import com.dshwatch.ui.theme.Accents
import com.dshwatch.ui.theme.LocalUiScale
import com.dshwatch.ui.theme.ThemePresets
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Wear OS Material 3 Expressive 首次启动五步引导页。
 *
 * 采用官方 `M3eAppFrame` + `M3eScreenScaffold` + `M3eList` + 贴弧 `M3eEdgeButton`：
 * - 弧顶 `TimeText` 自动叠加当前步骤进度（如 `1 / 5`），滚动时自动淡出；
 * - 所有选项采用原生 Wear M3E `RadioButton` / `SwitchButton` / `Slider` / `ButtonGroup`；
 * - 每步独立记住滚动进度，并在第 5 步切换「经典 / M3E」时即时原位预览。
 */
@Composable
internal fun M3eOnboardingScreen(
    container: AppContainer,
    settings: AppSettings,
    step: Int,
    onStepChange: (Int) -> Unit,
) {
    val s = LocalStrings.current
    val scope = rememberCoroutineScope()
    val configuration = LocalConfiguration.current
    val detectedRound = runCatching { configuration.isScreenRound }.getOrDefault(false)
    val round = ScreenShapes.resolve(settings.screenShape, detectedRound)
    val layouts = ChatLayouts.available(round)
    val dark = when (settings.themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val currentScale = LocalUiScale.current
    val update: ((AppSettings) -> AppSettings) -> Unit = { block ->
        scope.launch { container.settingsRepo.update(block) }
    }

    BackHandler {
        if (step > 0) onStepChange(step - 1) else update { it.copy(onboardingDone = true) }
    }

    fun goNext() {
        if (step >= 4) {
            update { it.copy(onboardingDone = true) }
            return
        }
        if (step == 1 && settings.screenShape == ScreenShapes.AUTO) {
            update { it.copy(screenShape = if (detectedRound) ScreenShapes.ROUND else ScreenShapes.SQUARE) }
        }
        onStepChange(step + 1)
    }

    val listState = rememberM3eListState(key = "m3e:onboarding:step:$step")
    val stepTitle = when (step) {
        0 -> "你在什么设备上？"
        1 -> s.onboardingShapeTitle
        2 -> "主要用来做什么？"
        3 -> s.onboardingLayoutTitle
        else -> s.onboardingThemeTitle
    }
    val stepHint = when (step) {
        0 -> "手表与手机是两套独立界面，随时能在设置里改。"
        1 -> s.onboardingShapeHint
        2 -> "决定进 App 先进哪个界面，之后随时可切换。"
        3 -> s.onboardingLayoutHint
        else -> s.onboardingThemeHint
    }

    M3eAppFrame {
        M3eReportTimeStatus("${step + 1} / 5")
        M3eScreenScaffold(
            listState = listState,
            edgeButton = {
                M3eEdgeButton(
                    text = if (step >= 4) s.onboardingStart else s.onboardingNext,
                    icon = if (step >= 4) Icons.Filled.Check else Icons.AutoMirrored.Filled.ArrowForward,
                    buttonSize = EdgeButtonSize.Small,
                    onClick = ::goNext,
                )
            },
        ) {
            M3eList(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                hasEdgeButton = true,
            ) {
                header(
                    title = stepTitle,
                    subtitle = "${step + 1} / 5 · ${s.onboardingTitle}",
                )

                item(key = "__dots_$step") {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        PageDots(
                            count = 5,
                            current = step,
                            activeColor = W3.colorScheme.primary,
                            inactiveColor = W3.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                        )
                        Spacer(Modifier.height(6.dp))
                        M3eCaption(stepHint)
                    }
                }

                when (step) {
                    0 -> {
                        val currentKind = if (DeviceKinds.of(settings.deviceKind) == DeviceKinds.AUTO) {
                            DeviceKinds.WATCH
                        } else {
                            DeviceKinds.of(settings.deviceKind)
                        }
                        nativeItem(key = "dev_watch") { itemMod, transform ->
                            M3eIconRadioRow(
                                title = "手表",
                                subtitle = "表盘交互 · M3E / 经典两套界面",
                                selected = currentKind == DeviceKinds.WATCH,
                                onClick = { update { it.copy(deviceKind = DeviceKinds.WATCH, deviceKindChosen = true) } },
                                modifier = itemMod,
                                transformation = transform,
                                icon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Watch,
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp),
                                    )
                                },
                            )
                        }
                        nativeItem(key = "dev_phone") { itemMod, transform ->
                            M3eIconRadioRow(
                                title = "手机",
                                subtitle = "底部导航 · Material 3 手机界面",
                                selected = currentKind == DeviceKinds.PHONE,
                                onClick = { update { it.copy(deviceKind = DeviceKinds.PHONE, deviceKindChosen = true) } },
                                modifier = itemMod,
                                transformation = transform,
                                icon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Smartphone,
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp),
                                    )
                                },
                            )
                        }
                        item(key = "dev_note") {
                            M3eCaption("选错的代价只是界面不合手，不会影响数据。")
                        }
                    }

                    1 -> {
                        nativeItem(key = "shape_round") { itemMod, transform ->
                            M3eIconRadioRow(
                                title = s.shapeRound,
                                subtitle = if (detectedRound) "当前设备推荐" else "圆形表盘弧形收窄排版",
                                selected = round,
                                onClick = { update { it.copy(screenShape = ScreenShapes.ROUND) } },
                                modifier = itemMod,
                                transformation = transform,
                                icon = {
                                    OnboardingShapeThumb(round = true, active = round, size = 28.dp)
                                },
                            )
                        }
                        nativeItem(key = "shape_square") { itemMod, transform ->
                            M3eIconRadioRow(
                                title = s.shapeSquare,
                                subtitle = if (!detectedRound) "当前设备推荐" else "方形表盘全宽排版",
                                selected = !round,
                                onClick = { update { it.copy(screenShape = ScreenShapes.SQUARE) } },
                                modifier = itemMod,
                                transformation = transform,
                                icon = {
                                    OnboardingShapeThumb(round = false, active = !round, size = 28.dp)
                                },
                            )
                        }
                        item(key = "shape_detected") {
                            M3eCaption(if (detectedRound) s.onboardingDetectedRound else s.onboardingDetectedSquare)
                        }
                    }

                    2 -> {
                        val activeScene = Scenes.of(settings.useScene)
                        nativeItems(
                            count = OnboardingSceneChoices.size,
                            key = { "scene_${OnboardingSceneChoices[it].first}" },
                        ) { idx, itemMod, transform ->
                            val (id, label, hint) = OnboardingSceneChoices[idx]
                            M3eIconRadioRow(
                                title = label,
                                subtitle = hint,
                                selected = activeScene == id,
                                onClick = { update { it.copy(useScene = id) } },
                                modifier = itemMod,
                                transformation = transform,
                                icon = {
                                    Icon(
                                        imageVector = sceneIcon(id),
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp),
                                    )
                                },
                            )
                        }
                    }

                    3 -> {
                        val activeLayout = ChatLayouts.of(settings.chatLayout)
                        nativeItems(
                            count = layouts.size,
                            key = { "layout_${layouts[it]}" },
                        ) { idx, itemMod, transform ->
                            val id = layouts[idx]
                            val selected = activeLayout == id
                            M3eIconRadioRow(
                                title = s.chatLayoutLabel(id),
                                subtitle = s.chatLayoutHint(id),
                                selected = selected,
                                onClick = { update { it.copy(chatLayout = id) } },
                                modifier = itemMod,
                                transformation = transform,
                                icon = {
                                    OnboardingLayoutThumb(
                                        layout = id,
                                        tint = if (selected) W3.colorScheme.primary else W3.colorScheme.onSurfaceVariant,
                                        size = 26.dp,
                                    )
                                },
                            )
                        }
                    }

                    else -> {
                        val scaleText = String.format(Locale.US, "%.2f×", currentScale)
                        subHeader(title = s.uiScale, key = "h_scale")
                        item(key = "scale_slider") {
                            M3eStaticSurface {
                                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                    M3eSlider(
                                        value = (if (settings.uiScaleAuto) currentScale else settings.uiScale)
                                            .coerceIn(UiScale.MIN, UiScale.MAX),
                                        onChange = { v -> update { it.copy(uiScale = v, uiScaleAuto = false) } },
                                        valueRange = UiScale.MIN..UiScale.MAX,
                                        steps = 10,
                                        label = s.uiScale,
                                        valueText = if (settings.uiScaleAuto) "自动 $scaleText" else scaleText,
                                    )
                                }
                            }
                        }
                        nativeItem(key = "scale_auto") { itemMod, transform ->
                            Box(modifier = itemMod.fillMaxWidth()) {
                                M3eSwitchRow(
                                    title = s.uiScaleAuto,
                                    subtitle = s.uiScaleHint,
                                    checked = settings.uiScaleAuto,
                                    onCheckedChange = { auto ->
                                        update {
                                            it.copy(
                                                uiScaleAuto = auto,
                                                uiScale = if (auto) it.uiScale else currentScale,
                                            )
                                        }
                                    },
                                    transformation = transform,
                                )
                            }
                        }

                        subHeader(title = "界面体系", key = "h_uistyle")
                        item(key = "uistyle_seg") {
                            M3eSegmentedRow(
                                options = listOf("经典", "M3E"),
                                selectedIndex = if (UiStyles.isM3e(settings.uiStyle)) 1 else 0,
                                onSelect = { index ->
                                    update {
                                        it.copy(uiStyle = if (index == 1) UiStyles.M3E else UiStyles.CLASSIC)
                                    }
                                },
                            )
                        }
                        item(key = "uistyle_hint") {
                            M3eCaption("经典：自绘骨架，每屏多放一行。M3E：Wear 原生组件，观感更接近系统。")
                        }

                        subHeader(title = "外观风格", key = "h_appearance")
                        item(key = "appearance_seg") {
                            val activeAppearance = Appearances.of(settings.appearance)
                            M3eSegmentedRow(
                                options = listOf("M3E", "质感玻璃"),
                                selectedIndex = if (activeAppearance == Appearances.GLASS) 1 else 0,
                                onSelect = { index ->
                                    val id = if (index == 1) Appearances.GLASS else Appearances.M3E
                                    update {
                                        it.copy(
                                            appearance = id,
                                            dynamicColor = if (id == Appearances.GLASS) false else it.dynamicColor,
                                        )
                                    }
                                },
                            )
                        }

                        subHeader(title = s.themePreset, key = "h_preset")
                        nativeItems(
                            count = ThemePresets.all.size,
                            key = { "preset_${ThemePresets.all[it].id}" },
                        ) { idx, itemMod, transform ->
                            val preset = ThemePresets.all[idx]
                            val active = preset.id == settings.themePreset
                            M3eIconRadioRow(
                                title = s.themePresetLabel(preset.id),
                                selected = active,
                                onClick = {
                                    update {
                                        it.copy(themePreset = preset.id, dynamicColor = false, seedColor = "")
                                    }
                                },
                                modifier = itemMod,
                                transformation = transform,
                                icon = {
                                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                        ThemePresets.swatch(preset.id, settings.accentColor, dark).forEach { c ->
                                            Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .background(c, CircleShape)
                                                    .border(0.8.dp, Color.White.copy(alpha = 0.28f), CircleShape),
                                            )
                                        }
                                    }
                                },
                            )
                        }

                        subHeader(title = s.accentColor, key = "h_accent")
                        val accentRows = Accents.all.chunked(3)
                        items(
                            count = accentRows.size,
                            key = { "accent_row_$it" },
                        ) { rowIdx ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                accentRows[rowIdx].forEach { accent ->
                                    val active = accent.id == settings.accentColor
                                    val dotColor = if (dark) accent.darkPrimary else accent.lightPrimary
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(
                                                if (active) W3.colorScheme.primaryContainer
                                                else W3.colorScheme.surfaceContainer,
                                            )
                                            .border(
                                                width = if (active) 1.5.dp else 0.dp,
                                                color = if (active) W3.colorScheme.primary else Color.Transparent,
                                                shape = RoundedCornerShape(16.dp),
                                            )
                                            .clickable(
                                                onClick = withHaptic {
                                                    update {
                                                        it.copy(
                                                            accentColor = accent.id,
                                                            dynamicColor = false,
                                                            seedColor = "",
                                                        )
                                                    }
                                                },
                                            )
                                            .padding(vertical = 8.dp, horizontal = 4.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(14.dp)
                                                .background(dotColor, CircleShape)
                                                .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape),
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = s.accentLabel(accent.id),
                                            style = W3.typography.labelSmall,
                                            color = if (active) W3.colorScheme.onPrimaryContainer
                                            else W3.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (step > 0) {
                    nativeItem(key = "__prev_step__") { itemMod, transform ->
                        M3eTonalButton(
                            text = s.onboardingBack,
                            icon = Icons.AutoMirrored.Filled.ArrowBack,
                            transformation = transform,
                            onClick = { onStepChange(step - 1) },
                            modifier = itemMod.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Wear OS Material 3 Expressive 新手上手教学页。
 */
@Composable
internal fun M3eTutorialScreen(
    container: AppContainer,
    settings: AppSettings,
    step: Int,
    onStepChange: (Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val zh = isChineseLanguage(settings)
    val pages = remember(zh) { tutorialPages(zh) }
    val safeStep = step.coerceIn(0, pages.lastIndex)
    val page = pages[safeStep]
    val last = pages.lastIndex

    fun finish() {
        scope.launch { container.settingsRepo.update { it.copy(tutorialDone = true) } }
    }

    BackHandler {
        if (safeStep > 0) onStepChange(safeStep - 1) else finish()
    }

    val listState = rememberM3eListState(key = "m3e:tutorial:step:$safeStep")

    M3eAppFrame {
        M3eReportTimeStatus("${safeStep + 1} / ${pages.size}")
        M3eScreenScaffold(
            listState = listState,
            edgeButton = {
                M3eEdgeButton(
                    text = if (safeStep >= last) {
                        if (zh) "开始使用" else "Start"
                    } else {
                        if (zh) "下一步" else "Next"
                    },
                    icon = if (safeStep >= last) Icons.Filled.Check else Icons.AutoMirrored.Filled.ArrowForward,
                    buttonSize = EdgeButtonSize.Small,
                    onClick = { if (safeStep >= last) finish() else onStepChange(safeStep + 1) },
                )
            },
        ) {
            M3eList(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                hasEdgeButton = true,
            ) {
                header(
                    title = page.title,
                    subtitle = if (zh) "上手 · ${safeStep + 1} / ${pages.size}" else "Guide · ${safeStep + 1} / ${pages.size}",
                )

                item(key = "__tutorial_badge_$safeStep") {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        PageDots(
                            count = pages.size,
                            current = safeStep,
                            activeColor = W3.colorScheme.primary,
                            inactiveColor = W3.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                        )
                        Spacer(Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .background(W3.colorScheme.primaryContainer, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = page.icon,
                                contentDescription = null,
                                tint = W3.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }

                item(key = "__tutorial_body_$safeStep") {
                    M3eStaticSurface {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            page.body.forEach { line ->
                                Text(
                                    text = line,
                                    style = W3.typography.bodySmall,
                                    color = W3.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }

                item(key = "__tutorial_tip_$safeStep") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(W3.colorScheme.secondaryContainer.copy(alpha = 0.65f))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lightbulb,
                            contentDescription = null,
                            tint = W3.colorScheme.onSecondaryContainer,
                            modifier = Modifier
                                .padding(top = 1.dp)
                                .size(16.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = page.tip,
                            style = W3.typography.labelSmall,
                            color = W3.colorScheme.onSecondaryContainer,
                            textAlign = TextAlign.Start,
                        )
                    }
                }

                if (safeStep > 0) {
                    nativeItem(key = "__tutorial_prev__") { itemMod, transform ->
                        M3eTonalButton(
                            text = if (zh) "上一步" else "Back",
                            icon = Icons.AutoMirrored.Filled.ArrowBack,
                            transformation = transform,
                            onClick = { onStepChange(safeStep - 1) },
                            modifier = itemMod.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

/** 带前置图标/色卡的原生 Wear M3E 单选行 */
@Composable
private fun M3eIconRadioRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    transformation: SurfaceTransformation? = null,
    icon: (@Composable () -> Unit)? = null,
) {
    RadioButton(
        selected = selected,
        onSelect = withHaptic(onClick),
        modifier = modifier.fillMaxWidth(),
        transformation = transformation,
        icon = icon?.let { content -> { content() } },
        label = {
            Text(
                text = title,
                style = W3.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        secondaryLabel = subtitle?.let {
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
