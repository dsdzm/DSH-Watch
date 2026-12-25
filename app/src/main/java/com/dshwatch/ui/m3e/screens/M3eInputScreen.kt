package com.dshwatch.ui.m3e.screens

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme as W3
import androidx.wear.compose.material3.Text
import com.dshwatch.core.AppContainer
import com.dshwatch.data.attachment.AttachmentStore
import com.dshwatch.domain.DeepSeekPricing
import com.dshwatch.domain.model.Attachment
import com.dshwatch.domain.model.AttachmentKinds
import com.dshwatch.domain.model.ReasoningEffort
import com.dshwatch.domain.roleplay.Scenes
import com.dshwatch.ui.components.DeepSeekPriceBar
import com.dshwatch.ui.components.rememberCameraShot
import com.dshwatch.ui.i18n.LocalStrings
import com.dshwatch.ui.m3e.M3eActionSheetDialog
import com.dshwatch.ui.m3e.M3eEdgeButton
import com.dshwatch.ui.m3e.M3ePrimaryButton
import com.dshwatch.ui.m3e.M3eScreenScaffold
import com.dshwatch.ui.m3e.M3eSectionHeader
import com.dshwatch.ui.m3e.M3eSheetAction
import com.dshwatch.ui.m3e.M3eTextAction
import com.dshwatch.ui.m3e.M3eTextActionGroup
import com.dshwatch.ui.m3e.M3eWearTokens
import com.dshwatch.ui.nav.WatchNavigator
import com.dshwatch.ui.screens.files.rememberFilePicking
import com.dshwatch.ui.wear.wearVerticalScroll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Wear OS Material 3 Expressive 输入页（独立实现）。
 *
 * - 无固定顶栏，右滑即可返回对话页；
 * - 底部采用官方贴弧 `EdgeButton` 发送按钮，大面积易点按；
 * - 拍照 / 附件 / 模型与推理强度统一使用 M3E `ButtonGroup` 与全屏操作表弹窗。
 */
@Composable
fun M3eInputScreen(
    container: AppContainer,
    nav: WatchNavigator,
    initial: String = "",
) {
    val s = LocalStrings.current
    var text by remember { mutableStateOf(initial) }
    var busy by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    val streaming by container.engine.streaming.collectAsStateWithLifecycle()
    LaunchedEffect(streaming) { if (!streaming) busy = false }

    val focusRequester = remember { FocusRequester() }
    val settings by container.settings.collectAsStateWithLifecycle()
    val conversation by container.engine.conversation.collectAsStateWithLifecycle()
    val fishMode = conversation?.scene == Scenes.FISH

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val scrollState = com.dshwatch.ui.wear.rememberKeptScrollState("m3e:input")
    val attachments = remember { mutableStateListOf<Attachment>() }
    var attachBusy by remember { mutableStateOf(false) }
    var attachNote by remember { mutableStateOf("") }

    fun closeKeyboard() {
        runCatching { keyboard?.hide() }
        focusManager.clearFocus()
    }

    fun absorb(uri: Uri) {
        if (attachments.size >= AttachmentKinds.MAX_FILES) {
            attachNote = "一次最多带 ${AttachmentKinds.MAX_FILES} 个文件"
            return
        }
        if (attachBusy) return
        attachBusy = true
        attachNote = ""
        scope.launch {
            try {
                val att = withContext(Dispatchers.IO) {
                    AttachmentStore.import(context, context.filesDir, uri)
                }
                attachments.add(att)
                if (!att.ok) attachNote = "${att.name}：${att.error}"
            } finally {
                attachBusy = false
            }
        }
    }

    val picking = rememberFilePicking()
    val shoot = rememberCameraShot(
        context = context,
        onPicked = { uri -> absorb(uri) },
        onError = { attachNote = it },
    )

    val provider = settings.activeProvider
    val model = conversation?.model.orEmpty().ifBlank { provider?.defaultModel.orEmpty() }
    var showModelPicker by remember { mutableStateOf(false) }
    var showEffortPicker by remember { mutableStateOf(false) }
    var changingModel by remember { mutableStateOf(false) }
    val effort = provider?.effortFor(model) ?: ReasoningEffort.DEFAULT
    val modelChoices = (listOf(provider?.defaultModel.orEmpty()) + provider?.models.orEmpty())
        .filter { it.isNotBlank() }
        .distinct()

    fun effortLabel(value: ReasoningEffort) = if (s.isChinese) value.label else when (value) {
        ReasoningEffort.DEFAULT -> "Default"
        ReasoningEffort.LOW -> "Low"
        ReasoningEffort.MEDIUM -> "Medium"
        ReasoningEffort.HIGH -> "High"
    }

    val showPriceBar = provider != null &&
        DeepSeekPricing.isDeepSeek(provider.normalizedBaseUrl(), model, provider.name)

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    val canSend = !submitting && !attachBusy && !changingModel &&
        (text.isNotBlank() || attachments.any { it.ok })

    fun submit() {
        if (submitting || attachBusy || changingModel) return
        val value = text.trim()
        val atts = attachments.filter { it.ok }
        if (value.isEmpty() && atts.isEmpty()) return

        submitting = true
        fun dispatch() {
            if (container.engine.send(value, atts)) {
                nav.pop()
            } else {
                submitting = false
                busy = container.engine.streaming.value
                if (!busy) attachNote = "消息未发出，内容已保留，请重试"
            }
        }
        if (fishMode && container.engine.streaming.value) {
            scope.launch {
                container.engine.stop()
                delay(320)
                dispatch()
            }
        } else {
            dispatch()
        }
    }

    val formPadding = M3eWearTokens.responsiveFormPadding(hasBottomAction = true)

    M3eScreenScaffold(
        scrollState = scrollState,
        edgeButton = {
            M3eEdgeButton(
                text = s.send,
                icon = Icons.AutoMirrored.Filled.Send,
                enabled = canSend,
                buttonSize = EdgeButtonSize.Small,
                onClick = { submit() },
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .wearVerticalScroll(scrollState)
                .padding(formPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = if (fishMode) "对她说" else s.inputHint,
                style = W3.typography.titleSmall,
                color = W3.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )

            if (busy) {
                Text(
                    text = if (fishMode) {
                        "她还没停下来，等一下再发（内容已保留）"
                    } else {
                        "上一轮还在生成，等它写完再发（内容已保留）"
                    },
                    style = W3.typography.labelSmall,
                    color = W3.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }

            // Expressive 无描边高对比圆角输入容器
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    if (busy) busy = false
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(W3.colorScheme.surfaceContainerHigh)
                    .focusRequester(focusRequester),
                placeholder = {
                    Text(
                        text = s.inputHint,
                        style = W3.typography.bodySmall,
                        color = W3.colorScheme.onSurfaceVariant,
                    )
                },
                textStyle = W3.typography.bodyMedium.copy(color = W3.colorScheme.onSurface),
                minLines = 3,
                maxLines = 6,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedBorderColor = W3.colorScheme.primary.copy(alpha = 0.65f),
                    unfocusedBorderColor = Color.Transparent,
                    cursorColor = W3.colorScheme.primary,
                ),
                shape = RoundedCornerShape(22.dp),
            )

            M3ePrimaryButton(
                text = s.send,
                icon = Icons.AutoMirrored.Filled.Send,
                enabled = canSend,
                onClick = { submit() },
            )

            // 附件动作组（拍照 / 选择文件）
            M3eTextActionGroup(
                actions = listOf(
                    M3eTextAction(
                        label = "拍照",
                        icon = Icons.Outlined.PhotoCamera,
                        enabled = !attachBusy,
                        onClick = {
                            closeKeyboard()
                            shoot()
                        },
                    ),
                    M3eTextAction(
                        label = if (attachBusy) "读取中" else "文件",
                        icon = Icons.Outlined.AttachFile,
                        enabled = !attachBusy,
                        onClick = {
                            closeKeyboard()
                            picking.pick(mime = "*/*") { uri -> absorb(uri) }
                        },
                    ),
                ),
            )

            // 已选附件列表（点击即移除）
            if (attachments.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    attachments.forEach { att ->
                        FilledTonalButton(
                            onClick = { attachments.remove(att) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = if (att.ok) {
                                ButtonDefaults.filledTonalButtonColors()
                            } else {
                                ButtonDefaults.buttonColors(
                                    containerColor = W3.colorScheme.errorContainer,
                                    contentColor = W3.colorScheme.onErrorContainer,
                                )
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            icon = {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "移除附件",
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            label = {
                                Text(
                                    text = att.name,
                                    style = W3.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            secondaryLabel = {
                                Text(
                                    text = att.summary(),
                                    style = W3.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
            }

            if (attachNote.isNotBlank()) {
                Text(
                    text = attachNote,
                    style = W3.typography.labelSmall,
                    color = W3.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }

            // 模型与推理深度快捷组
            if (provider?.requiresModel == true) {
                val showEffort = provider.modelCapabilities[model]?.reasoning != false
                M3eTextActionGroup(
                    actions = buildList {
                        add(
                            M3eTextAction(
                                label = model.take(10).ifBlank { s.switchModel },
                                icon = Icons.Outlined.Tune,
                                onClick = {
                                    closeKeyboard()
                                    showModelPicker = true
                                },
                            ),
                        )
                        if (showEffort) {
                            add(
                                M3eTextAction(
                                    label = effortLabel(effort),
                                    icon = Icons.Outlined.Psychology,
                                    onClick = {
                                        closeKeyboard()
                                        showEffortPicker = true
                                    },
                                ),
                            )
                        }
                    },
                )
            }

            if (showPriceBar) {
                DeepSeekPriceBar()
            }

            // 非养鱼模式快捷指令（两两编组为 Expressive ButtonGroup）
            if (!fishMode) {
                M3eSectionHeader("快捷指令")
                M3E_QUICK_PROMPTS.chunked(2).forEach { pair ->
                    M3eTextActionGroup(
                        actions = pair.map { (label, prompt) ->
                            M3eTextAction(
                                label = label,
                                onClick = {
                                    text = if (text.isBlank()) prompt else (text.trimEnd() + "\n" + prompt)
                                },
                            )
                        },
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
        }
    }

    if (showModelPicker) {
        M3eActionSheetDialog(
            title = s.switchModel,
            subtitle = provider?.name,
            onDismiss = { showModelPicker = false },
            actions = modelChoices.map { choice ->
                M3eSheetAction(
                    title = choice,
                    selected = choice == model,
                    onClick = {
                        showModelPicker = false
                        changingModel = true
                        scope.launch {
                            try {
                                container.engine.overrideModel(choice)
                            } finally {
                                changingModel = false
                            }
                        }
                    },
                )
            },
        )
    }

    if (showEffortPicker && provider != null) {
        M3eActionSheetDialog(
            title = s.reasoningEffort,
            onDismiss = { showEffortPicker = false },
            actions = ReasoningEffort.entries.map { choice ->
                M3eSheetAction(
                    title = effortLabel(choice),
                    selected = effort == choice,
                    onClick = {
                        showEffortPicker = false
                        changingModel = true
                        scope.launch {
                            try {
                                container.settingsRepo.update { state ->
                                    state.copy(
                                        providers = state.providers.map {
                                            if (it.id == provider.id) it.copy(reasoningEffort = choice) else it
                                        },
                                    )
                                }
                            } finally {
                                changingModel = false
                            }
                        }
                    },
                )
            },
        )
    }
}

private val M3E_QUICK_PROMPTS: List<Pair<String, String>> = listOf(
    "解释" to "解释下面这段代码在做什么，并指出潜在问题：\n\n",
    "修 Bug" to "这段代码报错了，请定位根因并给出最小修复补丁：\n\n",
    "写测试" to "为下面这段代码补一份单元测试，覆盖边界情况：\n\n",
    "重构" to "重构下面这段代码，保持行为不变，说明改动理由：\n\n",
    "完整文件" to "给出完整可替换的文件内容，不要片段：\n\n",
    "继续" to "继续",
)
