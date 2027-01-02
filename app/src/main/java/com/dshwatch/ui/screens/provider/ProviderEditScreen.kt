package com.dshwatch.ui.screens.provider

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dshwatch.core.AppContainer
import com.dshwatch.core.Ids
import com.dshwatch.domain.PromptPresets
import com.dshwatch.domain.model.AppSettings
import com.dshwatch.domain.model.Provider
import com.dshwatch.domain.model.ModelCapabilities
import com.dshwatch.domain.model.ProviderType
import com.dshwatch.domain.model.ReasoningEffort
import com.dshwatch.domain.model.UserAgentMode
import com.dshwatch.domain.model.WireApi
import com.dshwatch.ui.components.Chip
import com.dshwatch.ui.components.ConfirmDialog
import com.dshwatch.ui.components.cornerSafe
import com.dshwatch.ui.components.GhostButton
import com.dshwatch.ui.components.PrimaryButton
import com.dshwatch.ui.components.SectionHeader
import com.dshwatch.ui.components.SegmentedRow
import com.dshwatch.ui.components.SettingCard
import com.dshwatch.ui.components.SettingRow
import com.dshwatch.ui.components.StepperRow
import com.dshwatch.ui.components.SwitchRow
import com.dshwatch.ui.components.TextRow
import com.dshwatch.ui.components.WatchScaffold
import com.dshwatch.ui.components.tap
import com.dshwatch.ui.components.withHaptic
import com.dshwatch.domain.model.BuiltinProviders
import com.dshwatch.ui.components.GlassDialog
import com.dshwatch.ui.components.GlassDialogButton
import com.dshwatch.ui.components.GlassDialogRow
import com.dshwatch.ui.i18n.LocalStrings
import com.dshwatch.ui.nav.Screen
import com.dshwatch.ui.nav.WatchNavigator
import com.dshwatch.util.Fmt
import com.dshwatch.ui.wear.wearVerticalScroll
import kotlinx.coroutines.launch
import java.util.Locale
import com.dshwatch.ui.components.glassSurface
import com.dshwatch.ui.theme.LocalGlass

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProviderEditScreen(
    container: AppContainer,
    settings: AppSettings,
    providerId: String?,
    nav: WatchNavigator,
) {
    val s = LocalStrings.current
    val scope = rememberCoroutineScope()
    var showModelOptions by remember(providerId) { mutableStateOf(false) }

    val existing = remember(providerId) {
        providerId?.let { id -> settings.providers.firstOrNull { it.id == id } }
    }
    val newId = remember { Ids.new() }

    var draft by remember(providerId) {
        mutableStateOf(
            existing ?: Provider(
                id = newId,
                name = "DeepSeek",
                baseUrl = "https://api.deepseek.com/v1",
                models = listOf("deepseek-chat", "deepseek-reasoner"),
                defaultModel = "deepseek-chat",
                presetId = PromptPresets.VIBE_CODING,
            )
        )
    }
    var apiKey by remember(providerId) {
        /*
         * 只预填**本机存过**的那份，不读编译期内置 Key。
         *
         * 内置 Key 一旦读进输入框，它就同时存在于界面状态和截图里了；而这一栏
         * 在「内置 Key 已就绪」时本来就不该存在。只在这份包没编进 Key 时，
         * 才把用户自己填过的那份显示出来 —— 那种情况下这一栏是他的唯一出路。
         */
        mutableStateOf(existing?.let { container.keyStore.storedApiKey(it.id) }.orEmpty())
    }
    var sshPassword by remember(providerId) {
        mutableStateOf(existing?.let { container.keyStore.getSshPassword(it.id) }.orEmpty())
    }

    var busy by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<String?>(null) }
    var resultIsError by remember { mutableStateOf(false) }
    var manualModel by remember { mutableStateOf("") }
    var showPresetPicker by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }
    var showPromptEditor by remember { mutableStateOf(false) }

    fun persist() {
        scope.launch {
            val toSave = draft.copy(baseUrl = draft.baseUrl.trim())
            container.settingsRepo.update { st ->
                val list = st.providers.toMutableList()
                val idx = list.indexOfFirst { it.id == toSave.id }
                if (idx >= 0) list[idx] = toSave else list.add(toSave)
                val active = st.activeProviderId.ifBlank { toSave.id }
                st.copy(providers = list, activeProviderId = active)
            }
            if (toSave.type == ProviderType.DSH_SERVER) {
                container.keyStore.putSshPassword(toSave.id, sshPassword.ifBlank { null })
            } else if (!toSave.accountAuth) {
                /*
                 * 内置项一般不写 key：它的 key 只在编译期注入、只在请求时按 id 取，
                 * 写进本机等于把内置 Key 复制一份到加密库，诊断导出或备份都能带出来。
                 *
                 * 例外是「这份包根本没编进内置 Key」：那时用户填的这份是唯一可用的
                 * 凭据，不写就等于让他每次发消息都鉴权失败。
                 */
                val builtinMissing = toSave.isBuiltin && !BuiltinProviders.isConfigured(toSave.id)
                if (!toSave.isBuiltin || builtinMissing) {
                    container.keyStore.putApiKey(toSave.id, apiKey.trim().ifBlank { null })
                }
            }
            nav.pop()
        }
    }

    fun test() {
        scope.launch {
            busy = "test"
            result = null
            resultIsError = false
            val outcome = runCatching {
                val backend = container.backends.of(draft)
                backend.testConnection(
                    provider = draft.copy(baseUrl = draft.baseUrl.trim()),
                    // 内置项的输入框是空的（也本来就不显示），这里要按 id 取内置 Key，
                    // 否则自检第一步就会卡在「API Key 为空」，看起来像通道坏了
                    apiKey = when {
                        // 内置通道优先用编译期注入的 Key；这份包没编进 Key 时，
                        // 退回用户在这里填的那份 —— 否则自检第一步就卡在「API Key 为空」
                        draft.isBuiltin -> BuiltinProviders.keyOf(draft.id) ?: apiKey.trim()
                        draft.accountAuth -> container.keyStore.getDeepSeekToken().orEmpty()
                        else -> apiKey.trim()
                    },
                    serverToken = "",
                )
            }
            outcome.onSuccess {
                result = it
                resultIsError = false
            }.onFailure {
                result = "${s.connectionFailed}：${it.message ?: it.javaClass.simpleName}"
                resultIsError = true
            }
            busy = ""
        }
    }

    fun fetchModels() {
        scope.launch {
            busy = "models"
            result = null
            resultIsError = false
            runCatching {
                container.backends.of(draft).listModels(
                    provider = draft.copy(baseUrl = draft.baseUrl.trim()),
                    apiKey = if (draft.accountAuth) {
                        container.keyStore.getDeepSeekToken().orEmpty()
                    } else {
                        apiKey.trim()
                    },
                    serverToken = "",
                )
            }.onSuccess { models ->
                if (models.isEmpty()) {
                    result = "服务端返回了空列表"
                    resultIsError = true
                } else {
                    draft = draft.copy(
                        models = models,
                        defaultModel = draft.defaultModel.ifBlank { models.first() },
                    )
                    result = "拉到 ${models.size} 个模型"
                    resultIsError = false
                }
            }.onFailure {
                result = "拉取失败：${it.message ?: it.javaClass.simpleName}"
                resultIsError = true
            }
            busy = ""
        }
    }

    WatchScaffold(
        title = if (existing == null) s.newProvider else s.editProvider,
        onBack = { nav.pop() },
        bottom = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .cornerSafe()
                    .background(MaterialTheme.colorScheme.surfaceContainerLow),

            ) {
                PrimaryButton(text = s.save, onClick = { persist() })
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .wearVerticalScroll(com.dshwatch.ui.wear.rememberKeptScrollState("provider_edit:${providerId.orEmpty()}"))
                .padding(bottom = 8.dp),
        ) {
            result?.let { text ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (resultIsError) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.secondary
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (LocalGlass.current) {
                                Modifier.glassSurface(
                                    shape = RoundedCornerShape(8.dp),
                                    cornerRadius = 8.dp,
                                    tint = if (resultIsError) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.secondary
                                    },
                                )
                            } else {
                                Modifier.background(
                                    MaterialTheme.colorScheme.surfaceContainerHigh,
                                    RoundedCornerShape(8.dp),
                                )
                            },
                        )
                        .padding(8.dp),
                )
            }

            SectionHeader("基础")
            SettingCard {
                if (draft.isBuiltin) {
                    // 内置项的名称与类型都锁定：改名字会让人以为这是自己新建的供应商，
                    // 把类型改成 DSH_SERVER 则会把这个 id 指向一个根本不存在的配对设备
                    Text(
                        text = draft.name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "内置通道 · 类型与名称固定，只能调整下面的模型参数",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    AgnesPrivacyNotice(draft.id)
                } else {
                    TextRow(
                        label = s.providerName,
                        value = draft.name,
                        onValueChange = { draft = draft.copy(name = it) },
                    )
                    Spacer(Modifier.height(6.dp))
                    if (draft.accountAuth) {
                        // 账号供应商的类型不能改：它靠 x-dsh-auth-token 打官方端点，
                        // 切成 DSH_SERVER 或换地址都会变成一条永远发不出消息的配置
                        Text(
                            text = if (LocalStrings.current.isChinese) {
                                "凭据来自 DeepSeek 账号登录，接口地址与类型固定"
                            } else {
                                "Credential comes from your DeepSeek account; endpoint and type are fixed"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    } else {
                        Text(
                            text = s.providerType,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(4.dp))
                        SegmentedRow(
                            options = listOf(s.typeOpenAi, s.typeDsh),
                            selectedIndex = if (draft.type == ProviderType.OPENAI_COMPAT) 0 else 1,
                            onSelect = { index ->
                                draft = draft.copy(
                                    type = if (index == 0) ProviderType.OPENAI_COMPAT else ProviderType.DSH_SERVER,
                                )
                            },
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (draft.type == ProviderType.OPENAI_COMPAT) s.typeOpenAiHint else s.typeDshHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                        if (draft.type == ProviderType.OPENAI_COMPAT) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = s.wireApi,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(Modifier.height(4.dp))
                            // 协议只有两个值，且同一份 Key 通用：给分段控件，不给下拉
                            SegmentedRow(
                                options = listOf(s.wireChat, s.wireResponses),
                                selectedIndex = if (draft.wireApi == WireApi.RESPONSES) 1 else 0,
                                onSelect = { index ->
                                    draft = draft.copy(
                                        wireApi = if (index == 0) WireApi.CHAT else WireApi.RESPONSES,
                                    )
                                },
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (draft.wireApi == WireApi.RESPONSES) {
                                    s.wireResponsesHint
                                } else {
                                    s.wireChatHint
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                            )

                            /*
                             * 客户端标识。
                             *
                             * 某些中转站按 UA 做准入：`okhttp/4.x` 会被当成脚本 429，
                             * 声明成编程客户端就放行。放在供应商级 —— 同一个 App
                             * 常常一边连官方、一边连挑 UA 的中转站。
                             */
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = s.uaTitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(Modifier.height(4.dp))
                            SegmentedRow(
                                options = listOf(s.uaDefault, s.uaDsh, s.uaCodex, s.uaCustom),
                                selectedIndex = when (draft.uaMode) {
                                    UserAgentMode.DEFAULT -> 0
                                    UserAgentMode.DSH -> 1
                                    UserAgentMode.CODEX -> 2
                                    UserAgentMode.CUSTOM -> 3
                                },
                                onSelect = { index ->
                                    draft = draft.copy(
                                        uaMode = when (index) {
                                            1 -> UserAgentMode.DSH
                                            2 -> UserAgentMode.CODEX
                                            3 -> UserAgentMode.CUSTOM
                                            else -> UserAgentMode.DEFAULT
                                        },
                                    )
                                },
                            )
                            if (draft.uaMode == UserAgentMode.CUSTOM) {
                                Spacer(Modifier.height(4.dp))
                                TextRow(
                                    label = s.uaCustomLabel,
                                    value = draft.userAgent,
                                    placeholder = "claude-cli/1.0.0",
                                    onValueChange = { draft = draft.copy(userAgent = it) },
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = when (draft.uaMode) {
                                    UserAgentMode.DSH -> s.uaDshHint
                                    UserAgentMode.CODEX -> s.uaCodexHint
                                    UserAgentMode.CUSTOM -> s.uaCustomHint
                                    else -> s.uaDefaultHint
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            SectionHeader("连接")
            SettingCard {
                if (draft.isBuiltin) {
                    /*
                     * 内置通道：地址与 key 都不展示。
                     *
                     * 不是「藏起来但可改」—— 是这两项对用户没有意义：
                     * 地址写死才不会让内置额度打到别的服务上，key 也不能换
                     * （换了就不是内置通道了，用户想要自己的 key 应该新建一个供应商）。
                     * 留一个测试按钮，是为了让「额度是不是用完了」这种问题能自查。
                     *
                     * 唯一的例外：**这份包没编进 Key**。
                     *
                     * Key 是构建期注入的，一份源码能编出「有内置额度」和
                     * 「没有内置额度」两种包。没有的那种，用户选中内置模型后只会
                     * 收到「鉴权失败：API Key 为空」，而设置里没有任何能填的地方 ——
                     * 那是死路。所以这种情况下必须把输入框放出来。
                     */
                    val builtinReady = BuiltinProviders.isConfigured(draft.id)
                    if (!builtinReady) {
                        Text(
                            text = if (LocalStrings.current.isChinese) {
                                "这个安装包没有内置 Key，内置通道现在用不了。" +
                                    "在下面填一个自己的 Key 就能继续用；或者返回去新建一个供应商。"
                            } else {
                                "This build ships without a built-in key. " +
                                    "Paste your own key below to use this channel."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(6.dp))
                        TextRow(
                            label = s.apiKey,
                            value = apiKey,
                            placeholder = s.apiKeyHint,
                            isSecret = true,
                            onValueChange = { apiKey = it },
                        )
                        Spacer(Modifier.height(6.dp))
                    } else {
                        Text(
                            text = BuiltinProviders.of(draft.id)?.note.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    if (busy == "test") {
                        GhostButton(
                            text = s.testing,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {},
                        )
                    } else {
                        GhostButton(
                            text = s.testConnection,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { test() },
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                } else if (draft.accountAuth) {
                    /*
                     * 账号供应商：没有地址和 Key 可填。
                     *
                     * 地址写死成官方 API（账号赠金只能花在官方端点上），
                     * 凭据来自账号页。这里只留「去账号页」与「测试连接」——
                     * 用户最常问的「为什么发不出消息」在这两处都能得到答案。
                     */
                    val tokenReady = !container.keyStore.getDeepSeekToken().isNullOrBlank()
                    Text(
                        text = if (LocalStrings.current.isChinese) {
                            if (tokenReady) "已用 DeepSeek 账号登录，请求会带账号凭据" else "还没登录 DeepSeek 账号"
                        } else {
                            if (tokenReady) "Signed in; requests carry your account credential" else "Not signed in"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (tokenReady) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                    Spacer(Modifier.height(6.dp))
                    GhostButton(
                        text = if (LocalStrings.current.isChinese) "打开账号页" else "Open account page",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { nav.push(Screen.DeepSeekAccount) },
                    )
                    Spacer(Modifier.height(6.dp))
                    if (busy == "test") {
                        GhostButton(
                            text = s.testing,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {},
                        )
                    } else {
                        GhostButton(
                            text = s.testConnection,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { test() },
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                } else {
                    if (draft.type == ProviderType.OPENAI_COMPAT) {
                        TextRow(
                            label = s.baseUrl,
                            value = draft.baseUrl,
                            placeholder = s.baseUrlHint,
                            keyboardType = KeyboardType.Uri,
                            onValueChange = { draft = draft.copy(baseUrl = it) },
                        )
                        Spacer(Modifier.height(6.dp))
                        TextRow(
                            label = s.apiKey,
                            value = apiKey,
                            placeholder = s.apiKeyHint,
                            isSecret = true,
                            onValueChange = { apiKey = it },
                        )
                    } else {
                        // DSH 不走「接口地址 + 配对码」：那条路在手表上无解
                        // （43 位令牌手输不了，也没有摄像头扫码）。这里换成 SSH。
                        com.dshwatch.ui.screens.pair.DshConnectSection(
                            container = container,
                            draft = draft,
                            onDraftChange = { draft = it },
                            password = sshPassword,
                            onPasswordChange = { sshPassword = it },
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    if (busy == "test") {
                        GhostButton(
                            text = s.testing,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {},
                        )
                    } else {
                        GhostButton(
                            text = s.testConnection,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { test() },
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                }
            }

            SectionHeader(s.modelsTitle)
            SettingCard {
                if (draft.type == ProviderType.DSH_SERVER) {
                    Text(
                        text = if (LocalStrings.current.isChinese) {
                            "模型由电脑上的 DeepSeek Harness 决定，手表这边不用选"
                        } else {
                            "The model is chosen by the harness on your computer"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (!draft.isBuiltin) {
                    TextRow(
                        label = s.defaultModel,
                        value = draft.defaultModel,
                        placeholder = "deepseek-chat",
                        onValueChange = { draft = draft.copy(defaultModel = it.trim()) },
                    )
                    Spacer(Modifier.height(6.dp))
                    TextRow(
                        label = s.addModelManually,
                        value = manualModel,
                        placeholder = s.modelNameInput,
                        onValueChange = { manualModel = it },
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Chip(text = s.add, onClick = {
                            val m = manualModel.trim()
                            if (m.isNotBlank() && m !in draft.models) {
                                draft = draft.copy(
                                    models = draft.models + m,
                                    defaultModel = draft.defaultModel.ifBlank { m },
                                )
                            }
                            manualModel = ""
                        })
                        Chip(
                            text = if (busy == "models") s.fetchingModels else s.fetchModels,
                            // 内置供应商不联网拉列表：官方 /v1/models 会把付费档一起列出来，
                            // 用户点了只会得到「额度不足」。这里固定只给免费档（见 BuiltinProviders）。
                            onClick = { if (busy.isEmpty() && !draft.isBuiltin) fetchModels() },
                        )
                    }
                } else {
                    Text(
                        text = "内置通道的模型是固定的免费档，只能在这里选，不能增删；" +
                            "列表不联网刷新，避免选到按量计费的模型。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
                if (draft.models.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        draft.models.forEach { model ->
                            val selected = model == draft.defaultModel
                            Chip(
                                text = if (selected) "✓ $model" else model,
                                selected = selected,
                                onClick = { draft = draft.copy(defaultModel = model) },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }

            if (draft.requiresModel) SettingCard {
                SettingRow(
                    title = if (s.isChinese) "模型能力与生成参数" else "Model capabilities and generation",
                    trailing = if (showModelOptions) "⌃" else "⌄",
                    onClick = { showModelOptions = !showModelOptions },
                )
                if (showModelOptions) {
                    val model = draft.defaultModel
                    if (model.isNotBlank()) {
                        val capabilities = draft.modelCapabilities[model] ?: ModelCapabilities()
                        fun updateCapabilities(value: ModelCapabilities) {
                            draft = draft.copy(modelCapabilities = draft.modelCapabilities + (model to value))
                        }
                        Text(model, style = MaterialTheme.typography.labelSmall)
                        CapabilityRow(if (s.isChinese) "支持图片输入" else "Image input", capabilities.images) {
                            updateCapabilities(capabilities.copy(images = it))
                        }
                        CapabilityRow(s.reasoningEffort, capabilities.reasoning) {
                            updateCapabilities(capabilities.copy(reasoning = it))
                        }
                        CapabilityRow(if (s.isChinese) "温度 / Top P" else "Temperature / Top P", capabilities.temperature) {
                            updateCapabilities(capabilities.copy(temperature = it))
                        }
                    }
                    StepperRow(
                        title = s.temperature,
                        value = String.format(Locale.US, "%.1f", draft.temperature),
                        onDecrease = {
                            draft = draft.copy(temperature = (draft.temperature - 0.1f).coerceAtLeast(0f))
                        },
                        onIncrease = {
                            draft = draft.copy(temperature = (draft.temperature + 0.1f).coerceAtMost(2f))
                        },
                    )
                    StepperRow(
                        title = s.maxTokens,
                        value = Fmt.tokens(draft.maxTokens),
                        onDecrease = {
                            draft = draft.copy(maxTokens = (draft.maxTokens - 256).coerceAtLeast(128))
                        },
                        onIncrease = {
                            draft = draft.copy(maxTokens = (draft.maxTokens + 256).coerceAtMost(32_768))
                        },
                    )
                    StepperRow(
                        title = s.contextWindow,
                        value = Fmt.tokens(draft.contextWindow),
                        onDecrease = {
                            draft = draft.copy(contextWindow = (draft.contextWindow - 16_384).coerceAtLeast(8_192))
                        },
                        onIncrease = {
                            draft = draft.copy(contextWindow = (draft.contextWindow + 16_384).coerceAtMost(2_000_000))
                        },
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = s.reasoningEffort,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(4.dp))
                    SegmentedRow(
                        options = listOf("默认", "低", "中", "高"),
                        selectedIndex = when (draft.reasoningEffort) {
                            ReasoningEffort.DEFAULT -> 0
                            ReasoningEffort.LOW -> 1
                            ReasoningEffort.MEDIUM -> 2
                            ReasoningEffort.HIGH -> 3
                        },
                        onSelect = { index ->
                            draft = draft.copy(
                                reasoningEffort = when (index) {
                                    1 -> ReasoningEffort.LOW
                                    2 -> ReasoningEffort.MEDIUM
                                    3 -> ReasoningEffort.HIGH
                                    else -> ReasoningEffort.DEFAULT
                                }
                            )
                        },
                    )
                    Spacer(Modifier.height(6.dp))
                    SwitchRow(
                        title = s.streamEnabled,
                        checked = draft.stream,
                        onCheckedChange = { draft = draft.copy(stream = it) },
                    )
                    SwitchRow(
                        title = s.requestUsage,
                        subtitle = "让服务端在流式响应末尾带上 usage",
                        checked = draft.requestUsageInStream,
                        onCheckedChange = { draft = draft.copy(requestUsageInStream = it) },
                    )
                }
            }

            SectionHeader("提示词")
            SettingCard {
                SettingRow(
                    title = s.preset,
                    subtitle = PromptPresets.byId(draft.presetId, settings).description
                        .ifBlank { PromptPresets.byId(draft.presetId, settings).sourceName },
                    trailing = PromptPresets.byId(draft.presetId, settings).name,
                    showDivider = true,
                    onClick = { showPresetPicker = true },
                )
                SettingRow(
                    title = s.customPrompt,
                    subtitle = Fmt.preview(draft.customPrompt.ifBlank { s.customPromptHint }, 30),
                    trailing = "›",
                    onClick = { showPromptEditor = !showPromptEditor },
                )
                if (showPromptEditor) {
                    Spacer(Modifier.height(6.dp))
                    TextRow(
                        label = s.customPrompt,
                        value = draft.customPrompt,
                        placeholder = s.customPromptHint,
                        singleLine = false,
                        onValueChange = { draft = draft.copy(customPrompt = it) },
                    )
                }
                Spacer(Modifier.height(4.dp))
            }

            SectionHeader("计价（用于估算花费）")
            SettingCard {
                TextRow(
                    label = "${s.priceIn}（${s.pricePerMillion}）",
                    value = draft.priceInPerMillion.toString(),
                    keyboardType = KeyboardType.Decimal,
                    onValueChange = {
                        draft = draft.copy(priceInPerMillion = it.toDoubleOrNull() ?: 0.0)
                    },
                )
                Spacer(Modifier.height(6.dp))
                TextRow(
                    label = "${s.priceOut}（${s.pricePerMillion}）",
                    value = draft.priceOutPerMillion.toString(),
                    keyboardType = KeyboardType.Decimal,
                    onValueChange = {
                        draft = draft.copy(priceOutPerMillion = it.toDoubleOrNull() ?: 0.0)
                    },
                )
                Spacer(Modifier.height(4.dp))
            }

            SectionHeader("操作")
            SettingCard {
                GhostButton(text = s.setActive, onClick = {
                    scope.launch {
                        // 必须先把草稿落盘再切当前，否则 activeProviderId 会指向一个
                        // 还不存在的 id，chat 侧会被 fallback 到「第一个供应商」，看起来像切换无效。
                        val toSave = draft.copy(baseUrl = draft.baseUrl.trim())
                        container.settingsRepo.update { st ->
                            val list = st.providers.toMutableList()
                            val idx = list.indexOfFirst { it.id == toSave.id }
                            if (idx >= 0) list[idx] = toSave else list.add(toSave)
                            st.copy(providers = list, activeProviderId = toSave.id)
                        }
                        if (toSave.type == ProviderType.DSH_SERVER) {
                            container.keyStore.putSshPassword(toSave.id, sshPassword.ifBlank { null })
                        } else if (!toSave.isBuiltin || !BuiltinProviders.isConfigured(toSave.id)) {
                            container.keyStore.putApiKey(toSave.id, apiKey.trim().ifBlank { null })
                        }
                        nav.pop()
                    }
                })
                if (existing != null) {
                    Spacer(Modifier.height(6.dp))
                    GhostButton(
                        text = s.deleteProvider,
                        danger = true,
                        onClick = { showDelete = true },
                    )
                }
                Spacer(Modifier.height(2.dp))
            }

            if (draft.id == BuiltinProviders.AGNES_ID) AgnesApiGuide()
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showPresetPicker) {
        GlassDialog(
            onDismissRequest = { showPresetPicker = false },
            title = s.preset,
            maxContentHeight = 240,
            content = {
                /*
                 * 插件预设也列在这里。
                 *
                 * 标出来源不是礼貌问题：插件关掉之后这几条会消失，
                 * 用户得能对上号「是那个插件带的」，而不是以为 App 弄丢了他的预设。
                 */
                PromptPresets.available(settings).forEach { preset ->
                    GlassDialogRow(
                        title = preset.name,
                        subtitle = if (preset.fromPlugin) {
                            listOfNotNull(
                                preset.description.takeIf { it.isNotBlank() },
                                "来自 ${preset.sourceName}",
                            ).joinToString(" · ")
                        } else {
                            preset.description
                        },
                        selected = preset.id == draft.presetId,
                        onClick = {
                            draft = draft.copy(presetId = preset.id)
                            showPresetPicker = false
                        },
                    )
                }
            },
            buttons = { GlassDialogButton(s.cancel, onClick = { showPresetPicker = false }) },
        )
    }

    if (showDelete && existing != null) {
        ConfirmDialog(
            title = s.deleteProvider,
            text = s.deleteProviderConfirm,
            onConfirm = {
                showDelete = false
                scope.launch {
                    container.keyStore.clear(existing.id)
                    container.settingsRepo.update { st ->
                        val list = st.providers.filterNot { it.id == existing.id }
                        st.copy(
                            providers = list,
                            activeProviderId = if (st.activeProviderId == existing.id) {
                                list.firstOrNull()?.id.orEmpty()
                            } else {
                                st.activeProviderId
                            },
                            // 内置供应商被删掉后不再自动补回，否则会出现「删了又出现」。
                            // 逐家记 id：删 Agnes 不该连累智谱（见 AppSettings.builtinDismissedIds）
                            builtinDismissed = st.builtinDismissed ||
                                existing.id == com.dshwatch.domain.model.BuiltinProviders.AGNES_ID,
                            builtinDismissedIds = if (existing.isBuiltin) {
                                st.builtinDismissedIds + existing.id
                            } else {
                                st.builtinDismissedIds
                            },
                        )
                    }
                    nav.pop()
                }
            },
            onDismiss = { showDelete = false },
        )
    }
}

@Composable
private fun CapabilityRow(title: String, value: Boolean?, onChange: (Boolean?) -> Unit) {
    val chinese = LocalStrings.current.isChinese
    Text(title, style = MaterialTheme.typography.labelMedium)
    SegmentedRow(
        options = if (chinese) listOf("自动", "支持", "禁用") else listOf("Auto", "On", "Off"),
        selectedIndex = when (value) { true -> 1; false -> 2; null -> 0 },
        onSelect = { onChange(when (it) { 1 -> true; 2 -> false; else -> null }) },
    )
}
