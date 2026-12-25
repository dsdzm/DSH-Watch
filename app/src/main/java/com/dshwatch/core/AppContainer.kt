package com.dshwatch.core

import android.content.Context
import android.content.Intent
import com.dshwatch.DshWatchApp
import com.dshwatch.MainActivity
import com.dshwatch.data.settings.SecureKeyStore
import com.dshwatch.data.settings.SettingsRepository
import com.dshwatch.data.store.ConversationStore
import com.dshwatch.data.workspace.WorkspaceStore
import com.dshwatch.data.usage.UsageRepository
import com.dshwatch.domain.ChatEngine
import com.dshwatch.domain.plugin.BundledSkill
import com.dshwatch.domain.DeviceProfile
import com.dshwatch.domain.DeviceProfiler
import com.dshwatch.domain.DeviceTier
import com.dshwatch.domain.PerfProfile
import com.dshwatch.domain.PerfProfiles
import com.dshwatch.domain.agent.ToolContext
import com.dshwatch.domain.agent.ToolRegistry
import com.dshwatch.domain.model.AppSettings
import com.dshwatch.domain.model.PerfMode
import com.dshwatch.domain.model.WorkspaceLocation
import com.dshwatch.net.backend.BackendRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

/**
 * 手写依赖容器。
 * 不引入 Hilt/Koin：手表项目总共就这么几个单例，手写反而更短、更透明，
 * 也省掉了注解处理带来的构建时间与 APK 体积。
 */
class AppContainer(private val app: Context) {

    /** 少数需要 Context 的组件（局域网配对门户要读 assets）用这个，别让它们各自再传一遍 */
    val appContext: Context get() = app

    val json = Jsonx.lenient

    /*
     * 下面每个字段都在构造时打一个点（CrashLog.mark）。
     *
     * 理由很直接：属性是按声明顺序初始化的，哪个字段一崩，后面全都不会执行。
     * 用户报「装上就闪退、打不开、拿不到日志」时，我们唯一的线索就是
     * 「最后一步走到哪」—— 而这里恰好把启动拆成了能被跳着读的台阶。
     *
     * 其中最容易在国产 ROM 上碎的是 keyStore（Keystore 在部分设备上
     * 首次访问会抛 KeyStoreException）和 settingsRepo（DataStore 首次建库）。
     */

    val settingsRepo = SettingsRepository(app, json)
        .also { CrashLog.mark("设置仓库已构造") }

    val keyStore = SecureKeyStore(app)
        .also { CrashLog.mark("密钥库已构造") }

    val conversationStore = ConversationStore(File(app.filesDir, "conversations"), json)
        .also { CrashLog.mark("会话库已构造") }

    /**
     * 角色卡库（酒馆与写作共用一套结构，按 `kind` 分）。
     *
     * 放 filesDir 而不是工作空间：卡是"配置资产"，用户不该在「工作空间」里
     * 误删它；而记忆文档恰好相反 —— 那是要能看见、能编辑、能导出的文本，
     * 所以放在工作空间内（见 [MemoryStore]）。
     */
    val roleCardStore = com.dshwatch.data.store.RoleCardStore(File(app.filesDir, "rolecards"), json)

    /**
     * 酒馆社区（UGC）。
     *
     * [communityApi] 打的是我们自己的那台虚拟主机，和聊天后端没有任何关系；
     * [communityAccount] 只管登录态与 token，两者都无状态，谁先构造都行。
     * 但 account 要读 [keyStore]，所以只能排它后面。
     */
    val communityApi = com.dshwatch.data.community.CommunityApi(json)

    /**
     * 社区数据缓存（列表 + 详情，内存 + 磁盘）。
     *
     * 构造时同步读一次盘，让列表页第一帧就有内容；具体理由写在类上。
     * 和 [communityAccount] 用同一个 `community/` 目录，但文件名不同，互不干扰。
     */
    val communityCache = com.dshwatch.data.community.CommunityCache(
        dir = File(app.filesDir, "community"),
        json = json,
    )

    val communityAccount = com.dshwatch.data.community.CommunityAccount(
        keyStore = keyStore,
        dir = File(app.filesDir, "community"),
        json = json,
    )


    /** 工作空间默认放应用内部私有目录 */
    private val internalWorkspace = File(app.filesDir, "workspace")

    /**
     * 外部私有目录（`Android/data/<包名>/files/workspace`）。
     * 同样不需要任何权限，但用户能用文件管理器 / USB 连电脑直接看到并拷出文件。
     * 少数 ROM 上 getExternalFilesDir 会返回 null，那就只能留在内部。
     */
    private val externalWorkspace: File? =
        runCatching { app.getExternalFilesDir("workspace") }.getOrNull()

    val workspaceStore = WorkspaceStore(internalWorkspace)

    /**
     * 长期记忆文档：落在工作空间 `memory/` 下，用户可见可编辑。
     *
     * ⚠️ 必须声明在 [workspaceStore] **之后**：Kotlin 的属性按声明顺序初始化，
     * 写在前面会拿到一个尚未赋值的 null 引用（NPE 在启动第一眼就炸）。
     */
    val memoryStore = com.dshwatch.data.store.MemoryStore(
        workspaceRoot = { workspaceStore.rootDir() },
    )

    /**
     * 「上次整理记忆走到哪一步」。
     *
     * 和记忆文档同目录（`memory/_health.json`）。存在的唯一理由是
     * 让「她怎么什么都不记得」变成一句能看懂的话：没到门槛、请求失败、
     * 还是摘要为空 —— 以前这四种情况在界面上完全一样。
     */
    val memoryHealth = com.dshwatch.data.store.MemoryHealthStore(
        workspaceRoot = { workspaceStore.rootDir() },
        json = json,
    )

    val usageRepo = UsageRepository(File(app.filesDir, "usage"), json)

    /**
     * 养鱼页的外观（名字 / 头像 / 背景 / 气泡色）。
     *
     * 单独一份，不碰全局主题：用户要的是「只在养鱼页生效」。
     * 图片放 `fish/`，配置放 `fish/skin.json` —— 都在工作空间里，
     * 用户插上电脑就能换掉。
     */
    val fishSkin = com.dshwatch.data.store.FishSkinStore(
        workspaceRoot = { workspaceStore.rootDir() },
        json = json,
    )

    /**
     * 当前连着的那台电脑。
     *
     * 放在 [backends] 之前：Kotlin 按声明顺序初始化，反过来会拿到未赋值的 null。
     */
    val dshLink = com.dshwatch.net.dshweb.DshLink()

    val backends = BackendRegistry(json, dshLink)

    /**
     * 连接本机 / 局域网上的 `dsh web`。
     *
     * 与 [backends] 并列而不是塞进去：这是一条**连接**通道（登录、探测、会话枚举），
     * 不是聊天后端。混在一起会让「连不上」和「模型报错」共用同一个失败出口，
     * 而这两种情况的处理方式完全不同。
     */
    val dshWeb = com.dshwatch.net.dshweb.DshWebConnector()

    /** 图片 / 视频生成通道，与聊天后端并列 */
    val mediaApi = com.dshwatch.net.media.MediaApi(json)

    /**
     * 媒体落盘根目录。
     *
     * 放 filesDir 而不是工作空间：工作空间是给 agent 用、用户能删能改的地方，
     * 而会话里的图是**会话数据的一部分**，删了消息就变成一张裂图。
     */
    val mediaRoot: File = File(app.filesDir, "media")

    /**
     * 应用级后台作用域。
     *
     * `SupervisorJob` 只能保证「一个子任务失败不连坐兄弟」，**不能**兜住
     * 那些在 launch 里没被 try 住的异常 —— 它们会走到默认处理器，
     * 直接把整个进程带走。而这里跑的多半是后台的活儿（播报、同步、
     * 预取），失败了大可以说一声就完了，没理由让用户看到闪退。
     *
     * 所以再挂一个 [CoroutineExceptionHandler] 兜底：记一笔、继续活着。
     * 这也是「华为手表 4 打开就闪退」这类反馈里最该先堵的一个口子 ——
     * 只要有一个后台任务炸了，App 从外面看就是"打不开"。
     */
    private val scopeErrors = kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        Logx.e("AppScope", "后台任务异常（已兜住，不影响前台）", e)
    }

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + scopeErrors)

    /** 设备画像：性能档 + 屏幕尺寸 + 圆角安全边距 */
    private val _profile = MutableStateFlow(DeviceProfiler.detect(app, -1))
    val profile: StateFlow<DeviceProfile> = _profile.asStateFlow()

    val deviceTier: DeviceTier get() = _profile.value.tier

    private val _perf = MutableStateFlow(PerfProfiles.of(PerfMode.AUTO, deviceTier))
    val perf: StateFlow<PerfProfile> = _perf.asStateFlow()

    /** agent 设过的闹钟（AlarmManager 查不到自己的闹钟，只能自己记账） */
    val alarmStore = com.dshwatch.data.store.AlarmStore(File(app.filesDir, "alarms"), json)

    /**
     * 她自己约的「待会儿跟你说句话」。
     *
     * 和闹钟分开存：闹钟是给用户用的工具，这是角色行为的一部分，
     * 取消/清空时不该互相牵连（比如用户清闹钟，不该把她约的消息一起清掉）。
     */
    val proactiveStore = com.dshwatch.data.store.ProactiveStore(
        File(app.filesDir, "fish-proactive"),
        json,
    )

    /**
     * 她的动态（每天一条的碎碎念）。
     *
     * 放 filesDir 而不是工作空间：这是"她自己的东西"，
     * 混进工作空间会和用户的文件、会话目录挤在一起，
     * 用户翻文件时看到一堆 `fish-moments.json` 只会困惑。
     */
    val momentStore = com.dshwatch.data.store.MomentStore(
        File(app.filesDir, "fish-moments"),
        json,
    )

    /** ask_user 的通道：工具集先构造、引擎后构造，靠它在两者之间搭桥 */
    val promptChannel = com.dshwatch.domain.agent.UserPromptChannel()

    /** agent 的多步任务清单；界面直接订阅它的 state */
    val todoBoard = com.dshwatch.domain.agent.TodoBoard(File(app.filesDir, "todos"), json)

    /** 需要界面才能完成的动作（打开页面 / 弹预览），由聊天页在进入时注册 */
    val uiActions = com.dshwatch.domain.agent.UiActionChannel()

    /** 云端编译的 run 记录（按会话分键） */
    val cloudRunStore = com.dshwatch.domain.agent.cloud.CloudRunStore(
        File(app.filesDir, "cloud"),
        json,
    )

    /**
     * GitHub 通道。
     * token 用 lambda 现取：用户在设置里刚填完就要能用，不能在构造时快照成 null。
     */
    val githubApi = com.dshwatch.domain.agent.cloud.GitHubApi { keyStore.getGithubToken() }

    /**
     * 工具的公共上下文。
     *
     * 提成字段而不是内联在 ToolRegistry 构造里：MCP 连上/断开后要**重建**注册表，
     * 重建时得复用同一个上下文（尤其 `settings` 那个 lambda —— 换成快照会让
     * 工具一直看到旧设置）。
     */
    private val toolContext = ToolContext(
        appContext = app,
        workspace = workspaceStore,
        usage = usageRepo,
        profile = { _profile.value },
        // sessionDir 是空的：真正的会话目录在每次执行工具时由 withSession 换上
        workspaceRoot = { workspaceStore.rootPath() },
        prompter = promptChannel,
        alarms = alarmStore,
        proactive = proactiveStore,
        todos = todoBoard,
        fishSkin = fishSkin,
        uiActions = uiActions,
        settings = { settings.value },
        cloudRuns = cloudRunStore,
        github = githubApi,
        // B站 Cookie 同样是现取：用户刚粘完就要能发评论
        biliCookie = { keyStore.getBiliCookie().orEmpty() },
        apiKeyOf = { id -> keyStore.getApiKey(id).orEmpty() },
        deepSeekToken = { keyStore.getDeepSeekToken().orEmpty() },
    )

    /** agent 工具集；ToolContext 通过 lambda 拿实时设备画像 */
    private val _toolRegistry = MutableStateFlow(ToolRegistry(toolContext))
    val toolRegistry: StateFlow<ToolRegistry> = _toolRegistry.asStateFlow()

    /** MCP 连接池：连接远程 server 并把它们的工具并入注册表 */
    val mcpManager = com.dshwatch.domain.agent.mcp.McpManager(toolContext, keyStore)

    val settings: StateFlow<AppSettings> = settingsRepo.flow
        .stateIn(appScope, SharingStarted.Eagerly, AppSettings())

    /**
     * 设置是否已从磁盘读出来。
     *
     * `stateIn` 的初始值是内存里的默认 [AppSettings]（onboardingDone=false），
     * 直接拿它渲染会让老用户每次启动闪一下引导页。界面先等这个标志再出内容。
     */
    private val _settingsReady = MutableStateFlow(false)
    val settingsReady: StateFlow<Boolean> = _settingsReady.asStateFlow()

    val engine = ChatEngine(
        appScope = appScope,
        settingsRepo = settingsRepo,
        keyStore = keyStore,
        store = conversationStore,
        usageRepo = usageRepo,
        backends = backends,
        perfProvider = { _perf.value },
        toolRegistry = { _toolRegistry.value },
        workspaceRoot = { workspaceStore.rootPath() },
        promptChannel = promptChannel,
        roleCard = { id -> roleCardStore.load(id) },
        memoryReader = { id -> memoryStore.render(id) },
        // 用户自己放的注入正文；文件不存在时读回 null，按空串处理
        injectReader = {
            workspaceStore.read(BundledSkill.INJECT_FILE, maxChars = BundledSkill.INJECT_MAX).orEmpty()
        },
        json = json,
        mediaApi = mediaApi,
        mediaRoot = { mediaRoot },
    ).also { CrashLog.mark("对话引擎已构造") }

    // ---------------- QQ 桥接 ----------------

    /** QQ Max 本机桥客户端（默认 127.0.0.1:18811），跟着设置里的地址走 */
    val qqMax = com.dshwatch.net.qq.QqMaxClient(json)

    /**
     * QQ 专用引擎。
     *
     * **必须是独立实例。** 主引擎的「当前会话」由界面控制，用户正在看的
     * 是哪一段，后台不该改；反过来 QQ 来消息时把主引擎切走，用户眼前的
     * 对话会突然变成「QQ 群 123456」。
     *
     * 两件强制项写在这里而不是运行时判断：
     *  - `forceAgentOff`：QQ 消息来自外部，可能是群里任何人，不能让它自动
     *    执行工具（装应用、改屏幕、读写文件）；
     *  - `extraSystemPrompt`：QQ 不渲染 Markdown，得让模型按纯文本短句说话。
     */
    private val qqEngine = ChatEngine(
        appScope = appScope,
        settingsRepo = settingsRepo,
        keyStore = keyStore,
        store = conversationStore,
        usageRepo = usageRepo,
        backends = backends,
        perfProvider = { _perf.value },
        toolRegistry = { _toolRegistry.value },
        workspaceRoot = { workspaceStore.rootPath() },
        /*
         * 刻意**不**传 promptChannel。
         *
         * 那个通道是"全局唯一、最后注册者生效"的：工具集在 AppContainer 里
         * 构造时拿的是 [promptChannel] 这**一个**实例，`ask_user` 调用它之后，
         * 由注册在它上面的引擎把问题塞进自己的 `_question` 让界面弹窗。
         *
         * 这里以前传了同一个实例，而它构造在主引擎之后 —— 于是 handler 被
         * 覆盖成 QQ 引擎的：主引擎调 ask_user 时，问题进了 QQ 引擎的状态流，
         * 用户眼前的界面永远等不到弹窗，五分钟后工具返回"用户没有回答"。
         * 表现就是「ask_user 没有选择页面」。
         *
         * QQ 引擎本来 `forceAgentOff = true`，一个工具都不会下发，不需要这条通道。
         */
        roleCard = { id -> roleCardStore.load(id) },
        memoryReader = { id -> memoryStore.render(id) },
        json = json,
        mediaApi = mediaApi,
        mediaRoot = { mediaRoot },
        forceAgentOff = true,
        extraSystemPrompt = { com.dshwatch.domain.qq.QqBridge.QQ_PROMPT },
    )

    /** QQ ↔ 对话的桥。轮询由 [com.dshwatch.service.QqService] 驱动 */
    val qqBridge = com.dshwatch.domain.qq.QqBridge(
        appContext = app,
        settingsRepo = settingsRepo,
        engine = qqEngine,
        store = conversationStore,
        client = qqMax,
        json = json,
        scope = appScope,
    )

    /**
     * 应用内更新：检查、下载、安装的状态中心。
     *
     * 挂在容器上而不是页面里：检查可能在关于页发起、在更新页看结果，
     * 下载还要能在用户退出页面后继续。
     */
    val updateCenter = com.dshwatch.domain.update.UpdateCenter(app, settingsRepo, appScope)

    /**
     * DeepSeek 账号：登录态、余额，以及「登录后自动生成的那条供应商」。
     *
     * 放在容器而不是页面里：登录要跨页面（账号页发起、网页授权页回调、
     * 供应商页显示状态），而且聊天请求要从这里取 token。
     */
    val deepSeekAccount = com.dshwatch.data.account.DeepSeekAccountRepo(
        context = app,
        keyStore = keyStore,
        settingsRepo = settingsRepo,
        scope = appScope,
        language = {
            when (settings.value.appLanguage) {
                "en" -> "en"
                "zh" -> "zh"
                else -> java.util.Locale.getDefault().language
            }
        },
    )

    /**
     * 长期记忆压缩器。
     *
     * 单例：压缩是"后台悄悄发生"的事，每轮建一个新对象会让同一段时间内
     * 多次触发重复压缩（同一段对话被写进记忆两遍）。
     */
    val memoryCompressor = com.dshwatch.domain.roleplay.MemoryCompressor(
        scope = appScope,
        engine = engine,
        memory = memoryStore,
        loadCard = { id -> roleCardStore.load(id) },
        health = memoryHealth,
    )

    init {
        // 外观读一次即可：之后所有写入都通过 flow 推给页面，不必再读盘
        appScope.launch { runCatching { fishSkin.load() } }

        /*
         * 有登录态就在后台把昵称与余额拉回来。
         *
         * 不挡启动：账号接口挂了也不该让 App 停在白屏上。失败只更新账号页的
         * 一行提示，界面照常可用（聊天仍会带着本地 token 发出去）。
         */
        if (deepSeekAccount.isSignedIn) {
            appScope.launch {
                runCatching { deepSeekAccount.refresh() }
                    .onFailure { Logx.w("AppContainer", "账号资料刷新失败", it) }
            }
        }

        /*
         * 设备操控的「停止」要一路传到对话引擎。
         *
         * 悬浮条上的停止按钮在无障碍服务里，它只认识状态中枢，拿不到这次对话的 Job。
         * 所以在这里把两端接起来：中枢说「停」，引擎真正 cancel，
         * 再把用户拉回对话页 —— 否则屏幕停在一个第三方 App 上，
         * 用户不知道 AI 到底停没停。
         */
        com.dshwatch.domain.device.DeviceControlHub.onStopRequested = { reason ->
            engine.stop()
            com.dshwatch.domain.device.DeviceControlHub.end()
            Logx.i("DeviceControl", "已停止：$reason")
            runCatching {
                app.startActivity(
                    Intent(app, MainActivity::class.java).apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
                        )
                    },
                )
            }
        }

        val pluginLifecycle = com.dshwatch.domain.plugin.PluginLifecycle()
        appScope.launch {
            engine.conversation.map { it?.id }.distinctUntilChanged().collect(pluginLifecycle::sessionChanged)
        }
        appScope.launch {
            settings.collect { s ->
                pluginLifecycle.settingsChanged(s)
                _settingsReady.value = true                // 屏幕形状可能是用户在引导页里手选的（ROM 的 isScreenRound 不一定可信）
                // 设备探测要读 Resources / WindowManager，个别 ROM 上屏幕形状会抛，
                // 而它失败不该让整个界面出不来 —— 兜一个默认档继续跑。
                val prof = runCatching { DeviceProfiler.detect(app, s.cornerInsetDp, s.screenShape) }
                    .onFailure { Logx.w("Profile", "设备探测失败，回退默认档", it) }
                    .getOrElse {
                        DeviceProfiler.detect(app, -1, com.dshwatch.domain.model.ScreenShapes.AUTO)
                    }
                _profile.value = prof

                var p = PerfProfiles.of(s.perfMode, prof.tier)
                if (s.maxRenderedMessagesOverride > 0) {
                    p = p.copy(maxRenderedMessages = s.maxRenderedMessagesOverride)
                }
                if (s.streamThrottleOverrideMs > 0) {
                    p = p.copy(streamThrottleMs = s.streamThrottleOverrideMs.toLong())
                }
                p = p.copy(enableHaptics = s.haptics)
                _perf.value = p
            }
        }
        appScope.launch { usageRepo.ensureLoaded() }

        appScope.launch {
            // 铺内置角色卡：让用户点开「酒馆」就有东西能试，而不是面对空列表先自己想人设。
            // 按 id 补齐（见 ensureBuiltins）—— 版本升级新增的卡，老用户也能拿到。
            runCatching {
                roleCardStore.ensureBuiltins(com.dshwatch.domain.roleplay.BuiltinCards.all())
            }
        }

        appScope.launch {
            // MCP 连接对齐。
            // 用增量而不是"每次都全断全连"：用户只是勾掉一个工具时，
            // 全量重连要等好几秒，而那个改动根本不需要重新握手。
            settings
                .map { it.mcpServers }
                .distinctUntilChanged()
                .collect { servers ->
                    val wanted = servers.filter { it.enabled && it.confirmed && it.isValid }
                        .map { it.id }.toSet()

                    mcpManager.connectedIds().filter { it !in wanted }.forEach { mcpManager.disconnect(it) }

                    var connectedAny = false
                    for (server in servers.filter { it.id in wanted }) {
                        if (server.id in mcpManager.connectedIds()) continue
                        val outcome = runCatching { mcpManager.connect(server) }.getOrNull()
                        if (outcome is com.dshwatch.domain.agent.mcp.McpConnectOutcome.Ok) {
                            connectedAny = true
                        }
                    }

                    // disabledTools 变化不需要重连，但需要重建表（工具会被过滤掉）
                    if (connectedAny || servers.isNotEmpty()) refreshToolRegistry()
                }
        }

        appScope.launch {
            /*
             * 启动 10 秒后再查更新。
             *
             * 不能更早：首帧、设置加载、角色卡铺数据都在这个窗口里，
             * 再插一次网络请求只会让首屏更慢（而且手表上用户根本不会在意
             * 第 3 秒有没有查到新版本）。
             * 具体是否真的发请求由 [UpdateCenter.autoCheckIfDue] 里的节流决定。
             */
            delay(10_000)
            updateCenter.autoCheckIfDue()
            // 之后每 6 小时再看一眼（真正是否发请求仍由 24h 节流决定）。
            // 手表上的 App 可能挂着好几天不关，只在启动时查一次等于永远不查。
            updateCenter.startPeriodicCheck()
        }

        appScope.launch {
            // 清掉升级前堆积的空会话：旧版本每点一次「新建对话」就落一条盘，
            // 用户点几下之后列表里全是同名、点开没内容的「新对话」。
            // 现在既不再产生，也要把历史存量收干净。
            val removed = conversationStore.pruneEmpty()
            if (removed > 0) Logx.d("AppContainer", "清理了 $removed 个空会话")
            conversationStore.workspace = workspaceStore
            val migrated = conversationStore.migrateWorkDirsToTitles(workspaceStore)
            if (migrated > 0) Logx.d("AppContainer", "已按对话标题迁移 $migrated 个工作空间目录")
        }
        appScope.launch {
            // 先把历史脏数据搬回正确位置：早期版本会把模型给的绝对路径当成相对路径，
            // 写进 data/data/<pkg>/files/workspace/ 那种嵌套目录，表现为「构建时找不到入口文件」。
            workspaceStore.selfHeal()

            // 再按用户的设置决定文件到底放在内部还是外部私有目录
            settings.collect { s ->
                val target = when (s.workspaceLocation) {
                    WorkspaceLocation.INTERNAL -> internalWorkspace
                    WorkspaceLocation.EXTERNAL -> externalWorkspace ?: internalWorkspace
                }
                if (target.absolutePath != workspaceStore.rootPath()) {
                    // 返回 -1 表示目标不可写（外部存储没挂载 / 只读），此时保持原位置不动
                    if (workspaceStore.relocate(target) >= 0) {
                        // 脏数据会随目录一起被搬过去，换完位置再收敛一次
                        workspaceStore.selfHeal()
                    }
                }
            }
        }
    }

    /**
     * 用「内置工具 + 当前 MCP 工具」重建注册表。
     *
     * 引擎每轮都实时读 `_toolRegistry.value`，所以热替换就能立刻生效 ——
     * **不需要改 ChatEngine 一行代码**。这也是当初把注册表放在 StateFlow 上的原因。
     */
    fun refreshToolRegistry() {
        val builtin = com.dshwatch.domain.agent.tools.BuiltinTools.all()
        _toolRegistry.value = mcpManager.buildRegistry(builtin, settings.value.mcpServers)
    }

    /** 设置页用来显示工作空间实际路径 */
    fun workspacePaths(): Pair<String, String?> =
        internalWorkspace.absolutePath to externalWorkspace?.absolutePath

    /** 本地数据目录，设置页用来显示占用 */
    fun appFilesDir(): File = app.filesDir

    companion object {
        fun of(context: Context): AppContainer =
            (context.applicationContext as DshWatchApp).container
    }
}
