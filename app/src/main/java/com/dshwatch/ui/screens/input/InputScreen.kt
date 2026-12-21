package com.dshwatch.ui.screens.input

import androidx.compose.foundation.background
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dshwatch.core.AppContainer
import com.dshwatch.data.attachment.AttachmentStore
import com.dshwatch.domain.DeepSeekPricing
import com.dshwatch.domain.model.Attachment
import com.dshwatch.domain.model.AttachmentKinds
import com.dshwatch.domain.model.ReasoningEffort
import com.dshwatch.ui.components.GlassDialog
import com.dshwatch.ui.components.GlassDialogButton
import com.dshwatch.ui.components.GlassDialogRow
import com.dshwatch.ui.screens.chat.ModelPickerDialog
import com.dshwatch.ui.components.Chip
import com.dshwatch.ui.components.DeepSeekPriceBar
import com.dshwatch.ui.components.PrimaryButton
import com.dshwatch.ui.components.cornerSafe
import com.dshwatch.ui.components.WatchScaffold
import com.dshwatch.ui.i18n.LocalStrings
import com.dshwatch.ui.components.rememberCameraShot
import com.dshwatch.ui.nav.WatchNavigator
import com.dshwatch.ui.screens.files.rememberFilePicking
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.graphics.Color
import com.dshwatch.ui.components.glassSurface
import com.dshwatch.ui.theme.LocalGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 手表上的输入页。
 *
 * 为什么单独一页：手表键盘会占掉大半个屏，把输入框塞在对话页底部只剩两行可见，
 * 体验很差。这里做成全屏 + 顶部发送按钮，输入完直接回对话页。
 */
@Composable
fun InputScreen(
    container: AppContainer,
    nav: WatchNavigator,
    initial: String = "",
) {
    val s = LocalStrings.current
    var text by remember { mutableStateOf(initial) }
    // 上一次发送因为「正在生成」被挡下来：留在本页，并给出原因
    var busy by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    val streaming by container.engine.streaming.collectAsStateWithLifecycle()
    LaunchedEffect(streaming) { if (!streaming) busy = false }
    val focusRequester = remember { FocusRequester() }
    val settings by container.settings.collectAsStateWithLifecycle()
    val conversation by container.engine.conversation.collectAsStateWithLifecycle()

    /*
     * 养鱼模式下这一页还承担「插话」。
     *
     * 那一页的底部只有一颗「说话」的圆按钮（圆屏底部的横条放不下），
     * 所以"在她还在发的时候补充一句"必须从这一页进去。发送时若她还在生成，
     * 先让她停、隔一拍、再把新话发进去 —— 也就是她听到一半改口。
     */
    val fishMode = conversation?.scene == com.dshwatch.domain.roleplay.Scenes.FISH

    /*
     * 附件。
     *
     * 选哪条路由设置里的「用内置文件浏览器」决定（[rememberFilePicking]）：
     * 开着就在应用内列目录 —— 一部分手表 ROM 根本没有文件管理器，
     * `OpenDocument` 会静默失败，用户看到的是「点了没反应」；关着就走系统那套，
     * 有正常文件管理器的设备上能翻到网盘、第三方存储等更多地方。
     *
     * mime 传「任意类型」：手表上的文件管理器往往不认更细的类别，限死只会让可选文件为空。
     */
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val attachments = remember { mutableStateListOf<Attachment>() }
    var attachBusy by remember { mutableStateOf(false) }
    var attachNote by remember { mutableStateOf("") }

    /** 把一个 uri（系统选择器给的，或内置浏览器给的 file://）读成附件 */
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

    /*
     * 挑附件：由「用内置文件浏览器」这个开关决定走内置面板还是系统选择器。
     * 系统那条路不可用时（手表 ROM 把文件管理器裁掉了）会自动退回内置，
     * 不会再出现「点了没反应」或者闪退。
     */
    val picking = rememberFilePicking()

    /*
     * 手表上拍照比传文件常见得多（抬手就拍，文件管理器反而难翻）。
     * 和「＋ 文件」并排，少一层系统选择器。
     */
    val shoot = rememberCameraShot(
        context = context,
        onPicked = { uri -> absorb(uri) },
        onError = { attachNote = it },
    )

    // 只有 DeepSeek 才有峰谷计价，别的供应商显示这行只会是噪音
    val provider = settings.activeProvider
    val model = conversation?.model.orEmpty().ifBlank { provider?.defaultModel.orEmpty() }
    var modelPicker by remember { mutableStateOf(false) }
    var effortPicker by remember { mutableStateOf(false) }
    var changingModel by remember { mutableStateOf(false) }
    val effort = provider?.effortFor(model) ?: ReasoningEffort.DEFAULT
    val modelChoices = (listOf(provider?.defaultModel.orEmpty()) + provider?.models.orEmpty())
        .filter { it.isNotBlank() }.distinct()
    fun effortLabel(value: ReasoningEffort) = if (s.isChinese) value.label else when (value) {
        ReasoningEffort.DEFAULT -> "Default"
        ReasoningEffort.LOW -> "Low"
        ReasoningEffort.MEDIUM -> "Medium"
        ReasoningEffort.HIGH -> "High"
    }
    fun closeKeyboard() {
        keyboard?.hide()
        focusManager.clearFocus()
    }

    if (modelPicker) ModelPickerDialog(
        models = modelChoices,
        current = model,
        onPick = { selected ->
            modelPicker = false
            changingModel = true
            scope.launch {
                try { container.engine.overrideModel(selected) } finally { changingModel = false }
            }
        },
        onDismiss = { modelPicker = false },
    )
    if (effortPicker && provider != null) GlassDialog(
        onDismissRequest = { effortPicker = false },
        title = s.reasoningEffort,
        maxContentHeight = 220,
        content = {
            ReasoningEffort.entries.forEach { choice ->
                GlassDialogRow(title = effortLabel(choice), selected = effort == choice, onClick = {
                    effortPicker = false
                    changingModel = true
                    scope.launch {
                        try {
                            container.settingsRepo.update { state ->
                                state.copy(providers = state.providers.map {
                                    if (it.id == provider.id) it.copy(reasoningEffort = choice) else it
                                })
                            }
                        } finally { changingModel = false }
                    }
                })
            }
        },
        buttons = { GlassDialogButton(s.cancel, onClick = { effortPicker = false }) },
    )
    val showPriceBar = provider != null &&
        DeepSeekPricing.isDeepSeek(provider.normalizedBaseUrl(), model, provider.name)

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    /*
     * 发送后**只退一层**，回到把这一页推进来的那一页。
     *
     * 这里原来是 `nav.toChat()`（= popToRoot）。编程场景下输入页就压在根屏上，
     * 退到根和退一层是同一个结果，所以一直没人发现；但写作 / 酒馆的层级是
     * 列表 → 对话 → 输入，退到根会直接跳过对话页落在**列表页**上：
     * 用户刚说完一句话就被弹出对话，看不到自己发的内容，也看不到回复。
     * 更糟的是他再点「继续写」时，`engine.open()` 会把还在跑的生成取消掉 ——
     * 于是消息留在本地、回复永远不来。
     *
     * 另外这里要按 send 的返回值决定退不退：上一轮还在生成时消息根本没入队，
     * 关闭输入页等于把用户刚打的字吃掉。
     */
    fun submit() {
        if (submitting || attachBusy || changingModel) return
        val value = text.trim()
        val atts = attachments.filter { it.ok }
        // 只带附件不写字是合法用法：上传一份文件直接问「这份合同有什么风险」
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

    Box(modifier = Modifier.fillMaxSize()) {
        WatchScaffold(
            title = s.inputHint,
            onBack = { nav.pop() },
            bottom = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .cornerSafe(),

                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PrimaryButton(
                        text = s.send,
                        modifier = Modifier.weight(1f),
                        enabled = !submitting && !attachBusy && !changingModel && (text.isNotBlank() || attachments.any { it.ok }),
                        onClick = { submit() },
                    )
                }
            },
        ) {
            if (provider?.requiresModel == true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(Modifier.weight(1f)) {
                        Chip(text = model.ifBlank { s.switchModel }, onClick = {
                            closeKeyboard()
                            modelPicker = true
                        })
                    }
                    if (provider.modelCapabilities[model]?.reasoning != false) {
                        Chip(text = "${s.reasoningEffort} · ${effortLabel(effort)}", onClick = {
                            closeKeyboard()
                            effortPicker = true
                        })
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            // 发出去之前是最后能改主意的时刻，所以提示放在输入框正上方
            if (showPriceBar) {
                DeepSeekPriceBar()
                Spacer(Modifier.height(5.dp))
            }
            if (busy) {
                Text(
                    /*
                     * 两种场景的"为什么没发出去"不一样：
                     * 编程是"上一轮还在跑"，养鱼是"她还没停下来"。
                     * 用同一句话会让人以为这条鱼也卡在工具调用里。
                     */
                    text = if (fishMode) {
                        "她还没停下来，等一下再发（内容已保留）"
                    } else {
                        "上一轮还在生成，等它写完再发（内容已保留）"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(5.dp))
            }

            // 输入框本身做成玻璃卡片：OutlinedTextField 的描边框在玻璃主题下
            // 是一条突兀的主色细线（圆屏上尤其明显），所以这里去掉描边，
            // 只用玻璃的边与底色来界定「这是一个可输入的框」。
            val glass = LocalGlass.current
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    if (busy) busy = false
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .then(
                        if (glass) {
                            Modifier.glassSurface(
                                shape = RoundedCornerShape(18.dp),
                                cornerRadius = 18.dp,
                            )
                        } else {
                            Modifier
                        },
                    )
                    .focusRequester(focusRequester),
                placeholder = {
                    Text(s.inputHint, style = MaterialTheme.typography.bodySmall)
                },
                textStyle = MaterialTheme.typography.bodyMedium,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                // 玻璃主题：容器透明、无描边、无指示线 —— 框的形状由玻璃自己给
                colors = if (glass) {
                    OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        cursorColor = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    OutlinedTextFieldDefaults.colors()
                },
            )

            Spacer(Modifier.height(6.dp))

            /*
             * 附件区。
             *
             * 放在输入框和快捷指令之间：这两个都是「发送前最后一次调整」的东西，
             * 挨在一起比塞进顶栏更容易被发现。已选文件连同「提取出多少字」一起显示 ——
             * 用户需要知道这份 PDF 到底有没有读出内容，否则会得到一次基于空文档的回答。
             */
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Chip(
                    // 不用 emoji：部分手表 ROM 缺彩色 emoji，会渲染成一个方框
                    text = "拍照",
                    onClick = { if (!attachBusy) shoot() },
                )
                Chip(
                    text = when {
                        attachBusy -> "读取中…"
                        attachments.isEmpty() -> "＋ 文件"
                        else -> "＋ 再加一个"
                    },
                    onClick = {
                        if (attachBusy) return@Chip
                        // 键盘会盖掉半块表盘：内置面板要全屏，系统那张列表也只露一条
                        runCatching { keyboard?.hide() }
                        focusManager.clearFocus()
                        picking.pick(mime = "*/*") { uri -> absorb(uri) }
                    },
                )
                attachments.forEach { att ->
                    Chip(
                        text = "${att.name.take(12)} · ${att.summary()}  ✕",
                        onClick = { attachments.remove(att) },
                    )
                }
            }
            if (attachNote.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = attachNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (attachments.any { it.ok && it.kind != AttachmentKinds.IMAGE }) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "文本会在发送时随消息一起交给模型（最多 6 万字/文件）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }

            Spacer(Modifier.height(6.dp))

            /*
             * 快捷指令：手表打字慢，常用意图一键插入。
             *
             * 养鱼页不显示：那一列是「解释 / 修 Bug / 写测试」，对着一条鱼发过去
             * 只会把人设撞坏。那张页面本来就要求一次只说一句人话。
             */
            if (!fishMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    QUICK_PROMPTS.forEach { (label, prompt) ->
                        Chip(text = label, onClick = {
                            text = if (text.isBlank()) prompt else (text.trimEnd() + "\n" + prompt)
                        })
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }

        /*
         * 内置文件浏览器：盖在输入页上，而不是 push 一个新页面。
         *
         * 页面栈换页会销毁旧页的组合 —— 输入页里的草稿文字和已选附件都是普通
         * remember，一 push 就没了。用户挑完文件回来发现自己打的半句话不见了，
         * 这比「没有文件管理器」还难受。面板留在同一棵组合里，什么都不丢。
         */
    }
}

private val QUICK_PROMPTS: List<Pair<String, String>> = listOf(
    "解释" to "解释下面这段代码在做什么，并指出潜在问题：\n\n",
    "修 Bug" to "这段代码报错了，请定位根因并给出最小修复补丁：\n\n",
    "写测试" to "为下面这段代码补一份单元测试，覆盖边界情况：\n\n",
    "重构" to "重构下面这段代码，保持行为不变，说明改动理由：\n\n",
    "完整文件" to "给出完整可替换的文件内容，不要片段：\n\n",
    "继续" to "继续",
)
