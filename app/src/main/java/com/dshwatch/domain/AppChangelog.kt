package com.dshwatch.domain

/**
 * 版本更新日志。
 *
 * **每次发版，往 [entries] 最前面加一条** —— 关于页自动渲染，无需另维护文档。
 *
 * 书写约定（硬性）：
 *
 * 1. **只记正式版本**。beta 迭代属于测试通道，不进入此列表；正式版把这一轮
 *    的能力合并成一条，避免用户在关于页翻到几十条内部构建记录。
 * 2. **一条一句，动宾结构**：新增 / 支持 / 优化 / 修复 / 移除。不写实现细节，
 *    不写「以前怎样、现在怎样」的对比，不使用拟人化、口语化表达。
 * 3. **一版 1–4 条**，按重要性排序。没有新增能力的版本只保留版本号。
 * 4. **测试版不替稳定版占号**：1.24.0 之后只能叫 `1.24.1-beta.N`，不得跳到
 *    `1.25.0-beta.1`。稳定版由人明确要求才发，`publish_update.py --beta` 会拦截。
 */
data class ChangelogEntry(
    val version: String,
    val date: String,
    val highlights: List<String>,
)

object AppChangelog {

    val entries: List<ChangelogEntry> = listOf(
        ChangelogEntry(
            version = "1.24.1",
            date = "2026-11-26",
            highlights = listOf(
                "新增「养鱼」场景：独立角色会话，支持主动消息、每日动态、长期记忆与外观自定义",
                "新增 QQ 直连：扫码登录后在应用内收发私聊与群消息，回复不授予工具执行权限",
                "新增正文公式排版：$…$ 与 $$…$$ 原位渲染，支持上下标、分式、根号与重音记号",
                "新增 Cordis 插件包转译：从 .tgz 中提取提示词与预设，核对后导入",
            ),
        ),
        ChangelogEntry(
            version = "1.24.0",
            date = "2026-11-16",
            highlights = listOf(
                "新增手机版界面：Material 3 底部导航，对话、记录、设置分页，与手表主题相互独立",
                "新增上下文构成面板与实时生成速率：按系统提示、消息、工具调用分项统计占用",
                "新增对话归档：按 DeepSeek 官方格式导入导出，含思考过程与图片原件",
                "新增回答多版本、续写与提问编辑，并提供 DeepSeek 官方联网搜索",
            ),
        ),
        ChangelogEntry(
            version = "1.23.4",
            date = "2026-11-15",
            highlights = listOf(
                "新增「当前会话上下文」面板：按系统提示、消息、工具调用、工具输出分项统计占用",
                "新增生成速率显示：流式回复时实时显示 tok/s",
            ),
        ),
        ChangelogEntry(
            version = "1.23.3",
            date = "2026-11-15",
            highlights = listOf(
                "修复 M3E 界面下对话框仅显示首个动作，保存与提交按钮超出可视区域",
            ),
        ),
        ChangelogEntry(
            version = "1.23.2",
            date = "2026-11-15",
            highlights = listOf(
                "新增应用内更新支持将安装包保存至本地，并提供路径与安装命令复制",
                "支持已保存的安装包在更新页直接安装，无需重新下载",
            ),
        ),
        ChangelogEntry(
            version = "1.23.1",
            date = "2026-11-14",
            highlights = listOf(
                "修复后台唤醒的进程被误判为启动失败，导致重复提示",
                "新增启动体检区分启动路径与运行期异常，并附上次崩溃的异常行",
            ),
        ),
        ChangelogEntry(
            version = "1.23.0",
            date = "2026-11-14",
            highlights = listOf(
                "新增 SSH 连接 DSH：填写主机、用户名与密码，由设备自动启动服务并转发端口",
                "新增手机扫码配对 DSH Remote，无需在设备上输入凭据",
                "新增会话流通道：电脑端审批同步至设备，支持单次允许或拒绝",
                "新增界面体系切换：经典与 Wear M3E 两套界面并列可选",
            ),
        ),
        ChangelogEntry(
            version = "1.22.4",
            date = "2026-11-13",
            highlights = listOf(
                "修复浅色模式下玻璃卡片与对话框被判定为深色，导致文字不可读",
            ),
        ),
        ChangelogEntry(
            version = "1.22.3",
            date = "2026-11-13",
            highlights = listOf(
                "支持最大 32 MB 的插件包，采用流式读取，避免整包载入内存",
                "优化深色玻璃对话框对比度，正文对比度由 2.1:1 提升至 4.6:1",
            ),
        ),
        ChangelogEntry(
            version = "1.22.2",
            date = "2026-11-13",
            highlights = listOf(
                "新增从文件导入插件：支持 .tgz、.tar.gz 与 .json",
                "支持无文件管理器的设备从工作空间选取插件包",
            ),
        ),
        ChangelogEntry(
            version = "1.22.1",
            date = "2026-11-13",
            highlights = listOf(
                "新增插件清单 tools 段：支持隐藏工具、白名单与指定工具确认",
                "新增插件导入：支持剪贴板、链接与本地文件，导入前执行预检",
                "支持多份插件并行生效，白名单取交集、确认项取并集",
            ),
        ),
        ChangelogEntry(
            version = "1.22.0",
            date = "2026-11-13",
            highlights = listOf(
                "新增声明式插件：将 JSON 清单置于工作空间 plugins/ 目录即可修改系统提示",
                "支持按模型匹配与变量插值，同一份清单可限定于指定模型",
                "支持逐份校验，单份清单异常不影响其余加载",
            ),
        ),
        ChangelogEntry(
            version = "1.21.5",
            date = "2026-11-12",
            highlights = emptyList(),
        ),
        ChangelogEntry(
            version = "1.21.4",
            date = "2026-11-11",
            highlights = emptyList(),
        ),
        ChangelogEntry(
            version = "1.21.3",
            date = "2026-11-11",
            highlights = emptyList(),
        ),
        ChangelogEntry(
            version = "1.21.2",
            date = "2026-11-11",
            highlights = listOf(
                "修复 Shizuku 已安装并授权时仍提示未安装，包名匹配有误",
                "补充 Android 11 及以上包可见性声明",
            ),
        ),
        ChangelogEntry(
            version = "1.21.1",
            date = "2026-11-11",
            highlights = listOf(
                "工具恢复全量下发，移除按需获取导致的阻塞",
                "优化设备操控期间的工具表范围，任务结束后可直接写入文件",
            ),
        ),
        ChangelogEntry(
            version = "1.21.0",
            date = "2026-11-11",
            highlights = listOf(
                "新增 Shizuku 接入：以 adb 身份执行命令，支持安装应用、读取日志、调整屏幕与电量",
                "新增命令用途说明与危险命令二次确认，确认记录不作持久化",
                "新增按类别始终允许与执行审计记录",
            ),
        ),
        ChangelogEntry(
            version = "1.20.0",
            date = "2026-11-10",
            highlights = listOf(
                "工具改为按需加载，单轮工具表由约 1.8 万字降至 5 千字",
                "常驻 13 个高频工具，B 站、构建、提醒等分组按需注入",
                "新增 tool_search，模型可按需获取工具定义",
            ),
        ),
        ChangelogEntry(
            version = "1.19.0",
            date = "2026-11-10",
            highlights = listOf(
                "设备操控仅注入设备类工具，单轮工具表开销降至约十分之一",
                "设备操控历史中的旧屏幕内容自动折叠，仅保留最近三屏",
                "界面无变化时跳过整屏重发",
            ),
        ),
        ChangelogEntry(
            version = "1.18.3",
            date = "2026-11-09",
            highlights = listOf(
                "新增内置文件浏览器，不依赖系统文件管理器",
                "附件入口默认使用内置浏览器，可访问下载、文档、图片等目录",
                "支持在设置中切换回系统选择器",
            ),
        ),
        ChangelogEntry(
            version = "1.18.2",
            date = "2026-11-09",
            highlights = emptyList(),
        ),
        ChangelogEntry(
            version = "1.18.1",
            date = "2026-11-09",
            highlights = emptyList(),
        ),
        ChangelogEntry(
            version = "1.18.0",
            date = "2026-11-09",
            highlights = listOf(
                "新增设备操控：支持读取屏幕、点击、输入与打开应用",
                "操作期间应用退至后台，底部显示当前动作与停止入口",
                "密码、验证码与支付确认不代为填写",
            ),
        ),
        ChangelogEntry(
            version = "1.17.4",
            date = "2026-11-09",
            highlights = emptyList(),
        ),
        ChangelogEntry(
            version = "1.17.3",
            date = "2026-11-09",
            highlights = emptyList(),
        ),
        ChangelogEntry(
            version = "1.17.2",
            date = "2026-11-09",
            highlights = emptyList(),
        ),
        ChangelogEntry(
            version = "1.17.1",
            date = "2026-11-08",
            highlights = emptyList(),
        ),
        ChangelogEntry(
            version = "1.17.0",
            date = "2026-11-08",
            highlights = listOf(
                "新增智谱 GLM 内置通道：提供 GLM-4.7-Flash、GLM-4.6V-Flash 与 CogView-3-Flash，仅保留模型参数",
                "新增文件问答：支持 txt、md、docx、pdf 与代码文件",
                "新增画布：LaTeX 公式、思维导图与几何图在对话内渲染并支持全屏",
                "新增 B 站收藏夹查看、投币与收藏，默认关闭",
            ),
        ),
        ChangelogEntry(
            version = "1.16.0",
            date = "2026-11-08",
            highlights = listOf(
                "新增内置 Agnes 通道：提供 5 个免费模型，覆盖文本、图片与视频",
                "支持在对话页显示图片与视频，可放大、播放并分享",
                "新增新手教学：说明 API Key、供应商地址、模型选择、上下文窗口与温度",
                "支持图片作为多模态输入",
            ),
        ),
        ChangelogEntry(
            version = "1.15.26",
            date = "2026-11-07",
            highlights = emptyList(),
        ),
        ChangelogEntry(
            version = "1.15.22",
            date = "2026-11-06",
            highlights = listOf(
                "统一界面缩放：字号并入界面大小，文字、卡片与间距保持等比",
            ),
        ),
        ChangelogEntry(
            version = "1.15.21",
            date = "2026-11-06",
            highlights = listOf(
                "新增界面大小调节：卡片、间距与字号同步缩放，支持高 DPI 小屏自动适配",
            ),
        ),
        ChangelogEntry(
            version = "1.15.20",
            date = "2026-11-06",
            highlights = listOf(
                "新增帮助与教程：覆盖功能用法、状态面板语法、行动选项规则与导入格式",
                "更新检查支持运行期复查",
                "长期记忆改为按未压缩内容自动整理",
            ),
        ),
        ChangelogEntry(
            version = "1.15.19",
            date = "2026-11-06",
            highlights = listOf(
                "更新分发迁移至 GitHub Releases",
                "下载支持断点续传",
            ),
        ),
        ChangelogEntry(
            version = "1.15.18",
            date = "2026-11-06",
            highlights = listOf(
                "支持应用内检查更新并安装新版本",
                "支持配置启动后自动检查更新",
            ),
        ),
        ChangelogEntry(
            version = "1.15.16",
            date = "2026-11-06",
            highlights = emptyList(),
        ),
        ChangelogEntry(
            version = "1.15.15",
            date = "2026-11-05",
            highlights = listOf(
                "对话导入改为读取 txt 文件，自动识别 UTF-8 与 GBK 编码",
            ),
        ),
        ChangelogEntry(
            version = "1.15.14",
            date = "2026-11-05",
            highlights = listOf(
                "新增对话导出：按固定分隔格式生成纯文本，可复制、保存或分享",
                "支持同格式文本导入，自动识别说话人并重建会话",
            ),
        ),
        ChangelogEntry(
            version = "1.15.13",
            date = "2026-11-05",
            highlights = listOf(
                "写作模式将已写好的开头作为续写依据一并发送",
            ),
        ),
        ChangelogEntry(
            version = "1.15.12",
            date = "2026-11-04",
            highlights = listOf(
                "新增对话页状态面板：标题、条目与可展开详情三段结构",
                "面板数值支持「当前/上限」写法并渲染为进度条",
                "支持面板、选项与自定义界面在同一条回复中混排",
            ),
        ),
        ChangelogEntry(
            version = "1.15.11",
            date = "2026-11-04",
            highlights = listOf(
                "回复末尾的选项自动提取为可点击按钮",
                "选项支持自定义回复，点击后进入输入框",
                "历史消息中的选项自动置灰",
            ),
        ),
        ChangelogEntry(
            version = "1.15.10",
            date = "2026-11-04",
            highlights = listOf(
                "自定义界面改为在对话流内渲染，高度随内容自适应",
                "界面超出可视高度时提供全屏入口",
                "系统提示支持角色状态、物品、关系与场景等结构化信息",
            ),
        ),
        ChangelogEntry(
            version = "1.15.9",
            date = "2026-11-04",
            highlights = listOf(
                "酒馆与写作支持续接至该设定最近一次会话",
                "角色卡新增新开对话与历史记录入口，历史列表按角色过滤",
                "支持 HTML 与 CSS 自定义界面，代码块可全屏渲染",
            ),
        ),
        ChangelogEntry(
            version = "1.15.8",
            date = "2026-11-04",
            highlights = listOf(
                "圆屏返回键统一为 44dp 圆形按钮，触控区域与视觉边界一致",
                "对话页内容区改为内接矩形排版",
                "更新日志改为按版本列举功能变更",
            ),
        ),
        ChangelogEntry(
            version = "1.15.7",
            date = "2026-11-03",
            highlights = listOf(
                "圆屏对话页移除鱼眼特效，改为静态排版",
            ),
        ),
        ChangelogEntry(
            version = "1.15.6",
            date = "2026-11-03",
            highlights = listOf(
                "页面切换采用系统标准转场，速度遵循系统过渡动画缩放设置",
                "从二级页面返回时保留列表滚动位置",
            ),
        ),
        ChangelogEntry(
            version = "1.15.5",
            date = "2026-11-03",
            highlights = listOf(
                "转场改为单次几何计算驱动，自手指抬起当帧起播",
                "返回键与侧滑返回共用同一套退场逻辑",
            ),
        ),
        ChangelogEntry(
            version = "1.15.4",
            date = "2026-11-03",
            highlights = listOf(
                "转场首帧尺寸取自父级约束，避免先满屏后回缩",
                "崩溃报告与版本提示独立于页面层",
            ),
        ),
        ChangelogEntry(
            version = "1.15.3",
            date = "2026-11-03",
            highlights = listOf(
                "转场改为对页面直接缩放，由触发按钮位置展开",
                "启动体检新增性能档位与切页起点信息",
            ),
        ),
        ChangelogEntry(
            version = "1.15.2",
            date = "2026-11-03",
            highlights = listOf(
                "转场等待真实绘制完成后开始，最长等待 0.3 秒",
                "无法取得按钮位置时跳过动画",
            ),
        ),
        ChangelogEntry(
            version = "1.15.1",
            date = "2026-11-03",
            highlights = listOf(
                "转场动画增加几何兜底，异常时降级为直接切页",
            ),
        ),
        ChangelogEntry(
            version = "1.15",
            date = "2026-11-03",
            highlights = listOf(
                "新增崩溃取证：崩溃后可查看完整堆栈并复制",
                "新增质感玻璃外观，可与任意配色组合",
                "新增诊断入口：崩溃报告、最近问题、运行环境与启动体检",
                "小内存设备自动进入省内存档",
            ),
        ),
        ChangelogEntry(
            version = "1.14",
            date = "2026-11-03",
            highlights = listOf(
                "新增质感玻璃主题：胶囊、卡片与按钮采用半透明材质",
                "控件光效跟随触控位置，按压带形变反馈",
                "省电档自动关闭动画",
            ),
        ),
        ChangelogEntry(
            version = "1.13",
            date = "2026-11-02",
            highlights = listOf(
                "新增酒馆场景：角色卡、长期记忆与第一人称对话",
                "新增写作场景：世界书、剧情、人物、插件与独立提示词",
                "引导页新增用途选择，顶栏支持场景切换",
                "按键触控区统一扩大至 48dp",
            ),
        ),
        ChangelogEntry(
            version = "1.12",
            date = "2026-11-02",
            highlights = listOf(
                "移除内置 Python 引擎，保留设备自带的 shell 与 JavaScript",
                "新增代码静态检查：Python 缩进与语法、Java 类名与包名、C/C++ 预处理配对",
            ),
        ),
        ChangelogEntry(
            version = "1.11",
            date = "2026-11-01",
            highlights = listOf(
                "新增首次引导：屏幕形状、对话布局与主题三步配置",
                "新增圆屏专属排版，列表项按距圆心距离收窄",
                "新增四种对话布局：气泡、卡片、极简与环形",
                "提供 6 套底色与 6 种强调色，共 36 种组合",
            ),
        ),
        ChangelogEntry(
            version = "1.10",
            date = "2026-10-31",
            highlights = listOf(
                "B 站处理方式扩展为总结、评论与私信三种",
                "评论支持自动 @ 与配图，新增 bili_dm 私信工具",
                "支持每日定时任务，默认 03:30 执行",
                "新增动态发布与点赞能力",
            ),
        ),
        ChangelogEntry(
            version = "1.9",
            date = "2026-10-31",
            highlights = listOf(
                "新增 B 站扫码登录",
                "评论风格支持默认、认真点评、抽象玩梗与自定义",
                "新增 bili_inbox、bili_thread 与 bili_reply 工具",
                "后台任务支持通知栏进度与唤醒锁续期",
            ),
        ),
        ChangelogEntry(
            version = "1.8",
            date = "2026-10-31",
            highlights = listOf(
                "新增刷 B 站：搜索、读取字幕、筛选并写入当日日报",
                "新增七个 bili_* 工具，关闭后不进入上下文",
                "日报按 BV 号计数，同一视频当日不重复记录",
                "发评论默认仅预览，需显式开启并逐次确认",
            ),
        ),
        ChangelogEntry(
            version = "1.7",
            date = "2026-10-20",
            highlights = listOf(
                "界面迁移至 Jetpack Compose for Wear OS 与 Material 3",
                "启动后直接进入对话，左右滑动切换设置与对话",
                "对话气泡重做，角色名置于气泡上方",
                "设置页改为分组卡片，各页面统一顶栏与卡片样式",
            ),
        ),
        ChangelogEntry(
            version = "1.6",
            date = "2026-10-19",
            highlights = listOf(
                "新增完整上下文：工具结果全文回灌，历史不做裁剪",
                "执行确认分级：js 与 python 直接执行，shell 可按会话放行",
                "联网工具支持自定义请求头",
                "对话页新增工作流程块，统一展示思考与工具调用",
            ),
        ),
        ChangelogEntry(
            version = "1.5",
            date = "2026-10-17",
            highlights = listOf(
                "云端编译全流程自动化，从触发到产出 APK 无需人工介入",
                "提交后立即返回运行链接，构建在云端继续",
                "工具卡片标注预计耗时",
            ),
        ),
        ChangelogEntry(
            version = "1.4",
            date = "2026-10-17",
            highlights = listOf(
                "新增 MCP 服务器接入，外部服务工具进入 Agent 工具清单",
                "新增插件机制，四个模块可独立开关",
                "取消步数限制，长任务可持续执行",
                "设置页拆分为二级分组",
            ),
        ),
        ChangelogEntry(
            version = "1.3",
            date = "2026-10-15",
            highlights = listOf(
                "新增运行脚本：在设备上执行 shell、JavaScript 与 Python",
                "新增云端编译：构建任务交由 GitHub Actions 执行",
                "提供 lite 与 full 两种安装包",
                "内置两个云端模板，可部署至自有仓库",
            ),
        ),
        ChangelogEntry(
            version = "1.2",
            date = "2026-10-14",
            highlights = listOf(
                "新增多语言代码校验：Python、Kotlin、Java、C、Go、Rust、Swift、Shell 与 YAML",
                "新增 edit_file、glob、grep、todo_write、open_file、open_screen 与 create_event",
                "网页抓取自动转换为纯文本",
            ),
        ),
        ChangelogEntry(
            version = "1.1",
            date = "2026-10-14",
            highlights = listOf(
                "每个会话使用独立工作目录",
                "对话管理页支持自定义文件位置",
                "新增 ask_user 工具",
                "新增联网搜索、单位换算、文件操作与闹钟管理",
            ),
        ),
        ChangelogEntry(
            version = "1.0.0",
            date = "2026-10-13",
            highlights = listOf(
                "首个版本：双后端（直连 API 与 DSH 服务器）、Material 3 界面",
                "Token 用量看板：今日、近 7 天、本月与全部",
                "提供设备性能分档与无 WebView 的 Markdown 渲染",
            ),
        ),
    )

    /** 关于页里「当前版本」对应的那一条 */
    val latest: ChangelogEntry? get() = entries.firstOrNull()

    /**
     * 测试版更新日志。
     *
     * 正式版客户端不显示这段，正式版的 [entries] 也不合并 beta 内容 ——
     * 测试通道的构建号对正式用户没有意义。反过来，beta 客户端要能看到
     * 自己这一版的改动：装 beta 的人正在验证的就是这些条目。
     *
     * 书写约定与 [entries] 相同（见文件头），只多一条：版本号带 `-beta.N`。
     */
    val betaEntries: List<ChangelogEntry> = listOf(
        ChangelogEntry(
            version = "1.24.2-beta.59",
            date = "2027-01-02",
            highlights = listOf(
                "新增 Agnes 内置通道隐私提示、开放平台注册与 API Key 获取教程",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.58",
            date = "2027-01-01",
            highlights = listOf(
                "支持从提问或回复删除整轮对话，同步移除本轮思考、工具调用与结果",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.57",
            date = "2026-12-28",
            highlights = listOf(
                "新增工具连续失败三次后停止执行的开关",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.56",
            date = "2026-12-26",
            highlights = listOf(
                "修复所有列表与纵向滚动页在进入二级页面或切换页面时滚动进度丢失的问题",
                "新增首次引导页与上手教学页的 Wear M3E 界面适配，支持贴弧主按钮、原生单选与实时预览切换",
                "补齐关于页中历史测试版本的更新日志记录",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.55",
            date = "2026-12-25",
            highlights = listOf(
                "修复 M3E 底部贴弧按钮图标与文字错位，为弹窗底部操作区统一适配弧形按钮与安全间距",
                "新增 M3E 工作空间页，支持文件浏览、预览、编译、导出与管理操作",
                "会话工作目录改按会话标题命名并自动去重迁移，精简 QQ 设置页仅保留 QQ Max 本机桥接项",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.54",
            date = "2026-12-23",
            highlights = listOf(
                "在 M3E 输入页输入框下方新增快捷发送按钮，输入完成后可直接发出消息",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.53",
            date = "2026-12-23",
            highlights = listOf(
                "修复 M3E 方屏列表项边缘裁切与聊天消息误触问题",
                "修复角色与写作设定页进入时的闪退问题",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.52",
            date = "2026-12-23",
            highlights = listOf(
                "重构 M3E 顶层三屏横向导航：左屏快捷中枢、中屏主对话、右屏系统设置，次级页支持原生右滑返回",
                "重做 M3E 聊天页与会话管理页，采用贴弧主操作按钮、左滑操作与全屏操作表",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.51",
            date = "2026-12-22",
            highlights = listOf(
                "新增 QQ Max 本机桥接接入，默认连接本机端口并更新设置项说明",
                "新增本机工具桥接服务，供 QQ Max 调用联网搜索与 B 站只读工具",
                "梗库改为按需加载的 JSON 插件，减少安装包内置体积",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.50",
            date = "2026-12-21",
            highlights = listOf(
                "修复仅发送图片或文件时偶发误报上一轮仍在生成的问题，保留附件读取失败的具体原因",
                "重构 M3E Wear 页面骨架：统一手表安全边距、列表间距、卡片行高度和圆角，提升圆屏上的可读性与触控命中率",
                "聊天页顶栏改为最多三颗标准触控按钮，其余功能收进溢出菜单，保留模式切换、上下文用量和设置入口",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.49",
            date = "2026-12-21",
            highlights = listOf(
                "修复工具链执行刷新期间助手已输出正文被清空的问题",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.48",
            date = "2026-12-21",
            highlights = listOf(
                "恢复经典与 M3E 手表聊天页布局结构，保留设置页卡片与安全区调整",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.47",
            date = "2026-12-20",
            highlights = listOf(
                "优化手表聊天操作区与设置分组卡片排布，改善圆屏与小屏显示密度",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.46",
            date = "2026-12-20",
            highlights = listOf(
                "优化数学公式与几何画板渲染效果，整理设置页与关于页信息结构",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.45",
            date = "2026-12-20",
            highlights = listOf(
                "修复流式正文与思维链持续输出时聊天列表自动拉回底部的问题，保持当前阅读位置",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.44",
            date = "2026-12-20",
            highlights = listOf(
                "优化 Agent 任务授权策略、后台息屏保活与模型参数设置项",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.43",
            date = "2026-12-20",
            highlights = listOf(
                "修复云端编译工作区 Android 工程的构建流程，兼容未压缩产物并适配 Android 9（API 28）ADB",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.42",
            date = "2026-12-20",
            highlights = listOf(
                "优化云端编译任务进度同步，完善产物下载停滞检测与执行中断处理",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.41",
            date = "2026-12-19",
            highlights = listOf(
                "新增项目编程工具组与云端编译预设模板，支持在工作区直接组织与构建工程",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.40",
            date = "2026-12-19",
            highlights = listOf(
                "新增 Agent 任务中心，支持查看任务进度并从中断处继续执行",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.39",
            date = "2026-12-19",
            highlights = listOf(
                "新增插件中心与自定义提示词注入管理，支持统一开关、预览与导入插件",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.38",
            date = "2026-12-18",
            highlights = listOf(
                "修复 DeepSeek 账号登录渠道无法使用官方联网搜索的问题，新增全模型共用的独立搜索 Key 设置",
                "修复长对话保存与导出被截断至 400 条的问题，改为完整落盘与流式读写",
                "优化超长文本复制保护，超过剪贴板上限时引导保存文件或分享",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.37",
            date = "2026-12-13",
            highlights = listOf(
                "修复客户端标识仅发送 User-Agent 的问题，补齐 DSH 与 Codex 档配套请求头",
                "统一聊天、模型列表与四步诊断的鉴权与客户端标识逻辑",
                "接口返回网页首页时自动补齐 /v1 重试一次，失败时明确提示非 API 地址",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.36",
            date = "2026-12-11",
            highlights = listOf(
                "按 Wear Compose M3 规范重构 M3E 列表与双层骨架，接入弧形变换、表冠滚动与右侧滚动指示器",
                "新增贴底弧形主操作按钮，适配系统大字体下的顶部安全让位高度",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.35",
            date = "2026-12-07",
            highlights = listOf(
                "优化 SSH 连接超时分级与自动重试，支持 keyboard-interactive 认证方式",
                "新增 SSH 端口探测，连接失败时识别目标端口服务类型并提示快捷切换默认端口",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.34",
            date = "2026-12-07",
            highlights = listOf(
                "修复 DSH 服务器连接后因要求选择模型而无法发送消息的问题",
                "供应商页新增远端会话列表，支持绑定与续接电脑端已有会话",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.33",
            date = "2026-12-07",
            highlights = listOf(
                "接入 OpenCode Go 时自动补充 x-opencode-session 会话头并更新默认客户端标识",
                "覆盖对话、Responses 协议与连接诊断路径，缺少会话头报错时提示反代透传配置",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.32",
            date = "2026-12-07",
            highlights = listOf(
                "优化 SSH 长任务超时机制，改为按无事件空闲时长判定并增加 WebSocket 心跳保活",
                "修复任务取消被误报为服务端异常的问题，发送前先校验隧道连接状态",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.31",
            date = "2026-12-04",
            highlights = listOf(
                "修复非玻璃主题下确认弹窗按钮文字与底色同色导致不可见的问题",
                "新增模型空正文输出兜底重试与错误标注，修复养鱼页出现空白气泡的问题",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.30",
            date = "2026-12-04",
            highlights = listOf(
                "新增上下文自动折叠阈值设置，历史超出比例时自动压缩早期工具输出并保留近期全文",
                "新增 /compact 手动压缩指令，支持指定目标比例或关闭自动折叠",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.29",
            date = "2026-12-02",
            highlights = listOf(
                "新增客户端标识选项：供应商可按需声明为 DSH 客户端或自定义 User-Agent，适配只放行编程客户端的站点",
                "客户端标识作用于聊天、模型列表与连接测试，自定义内容按可见字符清洗并限制长度",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.28",
            date = "2026-12-02",
            highlights = listOf(
                "新增 Responses API 支持：供应商可切换 Chat Completions 与 Responses，覆盖函数工具、图片输入、思维链摘要与用量统计",
                "新增推理模型适配：o 系与 gpt-5 系自动省去温度参数，服务端拒绝不支持的字段时自动降级重试",
                "优化供应商自检：测试连接与诊断按所选协议走对应端点，404 直接指出地址缺少 /responses",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.27",
            date = "2026-12-02",
            highlights = listOf(
                "修复安装云端 workflow 模板时报 404 却不说明原因：改为区分仓库不可见、分支缺失与令牌缺少 workflow 权限，测试连接直接标出权限状态",
                "修复联网搜索静默回落到网页抓取：官方接口超时或失败时给出具体原因，长关键词按接口上限截断",
                "修复网页抓取把推广位当作结果：整批链接与关键词无一重合时判为无结果，避免把无关页面当作答案",
                "优化联网搜索结果：附带站点、发布时间与正文摘要，便于判断相关度",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.26",
            date = "2026-11-29",
            highlights = listOf(
                "新增随包技能：导入插件时把包内 skills 目录的文档落盘到工作空间，系统提示只放索引，模型按需读取",
                "新增自定义提示片段：工作空间 plugins/inject.md 有内容时追加到系统提示末尾，默认关闭",
                "优化导入提示：标出系统提示字数、预设与技能份数，只有预设时提醒还需选中一条",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.25",
            date = "2026-11-28",
            highlights = listOf(
                "适配社区服务端 HTTPS 强制跳转策略，确保登录、投稿与评论请求稳定送达",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.24",
            date = "2026-11-28",
            highlights = listOf(
                "重构社区卡片详情页为分组卡片并支持长文折叠，新增内嵌评论回复与点赞",
                "评分与点赞改为一次性落盘，新增注册邮箱填写与个人中心站内消息通知",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.23",
            date = "2026-11-28",
            highlights = listOf(
                "内置 Sectigo R46 根证书，修复老旧手表与手机访问社区 HTTPS 时报证书信任失败的问题",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.22",
            date = "2026-11-28",
            highlights = listOf(
                "社区客户端全面切换 HTTPS 并新增本地磁盘缓存，列表与详情冷启动优先展示缓存并静默刷新",
                "新增卡片评论、五星评分、作者撤回投稿与内容举报功能",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.21",
            date = "2026-11-28",
            highlights = listOf(
                "调整社区入口位置至列表底部以释放圆屏顶栏空间",
                "修复快速切换社区筛选条件时旧请求响应覆盖新结果的问题",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.20",
            date = "2026-11-28",
            highlights = listOf(
                "新增酒馆社区客户端：支持账号注册登录、分类浏览、下载导入角色卡与写作卡",
                "支持将本地卡片分享投稿至社区，并在个人中心查看审核状态与反馈原因",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.19",
            date = "2026-11-27",
            highlights = listOf(
                "进入对话默认停在最新一条，发出消息后同样跟随到最新",
                "酒馆角色卡与写作作品卡可以删除，列表在返回时即时刷新",
                "酒馆列表隐藏养鱼专用角色卡，该卡缺失时自动补回",
                "公式支持 boxed、mathbb 与 cases 多行环境，解题推导可以正常排版",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.18",
            date = "2026-11-27",
            highlights = listOf(
                "修好 beta.17 引入的回归：列表以外的页面滚到哪儿，卡片里的糊影就停在打开页面时那一帧",
                "缩放补偿只在鱼眼列表里生效，其他页面的采样回到默认坐标，不再被整体放大、平移",
                "视觉矩形改按「不计裁剪」计算，圆屏的圆形裁边不会再被误判成卡片缩小",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.17",
            date = "2026-11-27",
            highlights = listOf(
                "修好圆屏列表滚动时「卡片缩小、背景也跟着缩小」：采样改按卡片的视觉矩形，反向抵消鱼眼缩放",
                "没有 WebView 的手表也能登录 DeepSeek：优先唤起已安装的浏览器，不再在入口处被 WebView 检测挡住",
                "浏览器与 WebView 都没有时才提示改用 API Key，不再让 WebView 构造失败把应用带走",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.16",
            date = "2026-11-27",
            highlights = listOf(
                "暗色玻璃卡片：模糊与压暗的下限大幅下调，拉到最左几乎能看清底下的照片",
                "压暗不再是一块固定厚度的黑纱：底越暗压得越轻，糊影和色相能透上来",
                "高光改为沿上沿与两个圆角走的弧线，中间亮两端淡，边缘不再是等亮的一圈",
                "下沿的暗部与磨砂颗粒随压暗档位一起收放，最透的时候不会剩一条脏印",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.15",
            date = "2026-11-27",
            highlights = listOf(
                "「用内置文件浏览器」变成全 App 的总开关：附件、背景、插件、归档、皮肤、配图都跟它走",
                "内置文件浏览器界面接入玻璃材质，透出模糊的背景，不再是盖上去的一块实色",
                "选图片时给缩略图，选头像 / 背景不用再靠文件名盲猜",
                "关掉开关若系统里没有文件管理器，会自动退回内置，不会闪退也不会「点了没反应」",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.14",
            date = "2026-11-27",
            highlights = listOf(
                "修好华为手表点「自定义背景」闪退：没有系统文件管理器时改为打开内置浏览器，不再崩",
                "自定义背景新增「从文件里挑」：内置浏览器只列图片，完全不用系统相册",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.13",
            date = "2026-11-27",
            highlights = listOf(
                "修好「滚下去玻璃就不糊了」：卡片位置改为可触发重绘，滚动时糊影跟着走",
                "坐标万一滞后会退回整图铺满，不再有一帧看起来像透明玻璃纸",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.12",
            date = "2026-11-27",
            highlights = listOf(
                "修好「模糊开了却没变化」：不再依赖系统 RenderEffect 与 RenderScript，改为应用内自算高斯",
                "背景与卡片各一根强度滑块，互不影响",
                "弹窗也透出模糊的背景，不再是一块纯白板",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.11",
            date = "2026-11-27",
            highlights = listOf(
                "卡片自带高斯模糊：按自己在屏幕上的位置采样背景，关掉背景模糊后玻璃仍然是毛的，不再变透明",
                "用户消息改为染色玻璃，思维链卡片接入玻璃材质",
                "新增「模糊强度」滑块：背景层与卡片玻璃共用一根轴，6~38dp 可调",
                "新增「卡片压暗」滑块：深色控制黑纱厚度，浅色控制奶白厚度",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.10",
            date = "2026-11-27",
            highlights = listOf(
                "深色玻璃重做明暗配比，卡片透出背景色相，正文对比度提升到 4.9:1",
                "浅色磨砂颗粒强度减到三分之一",
                "背景模糊独立成开关，可与磨砂玻璃分开设置",
                "分段条、顶栏图标与开关轨道接入玻璃，弹窗本体透出背后的模糊底",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.9",
            date = "2026-11-27",
            highlights = listOf(
                "玻璃卡片与按钮新增高光描边：上沿受光，两侧渐隐，下沿收暗",
                "开启高斯模糊后，玻璃表面叠加顶面光泽与磨砂颗粒",
                "浅色主题的磨砂卡片补一层奶白，与背景区分更清楚",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.8",
            date = "2026-11-27",
            highlights = listOf(
                "玻璃高斯模糊在 Android 12 以下改用 RenderScript 离线计算，低版本同样生效",
                "设置页不再在低版本把高斯模糊标为不可用",
                "模糊计算失败时自动退回未模糊的背景，不影响界面显示",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.7",
            date = "2026-11-27",
            highlights = listOf(
                "外观设置新增「高斯模糊」开关，玻璃卡片下的背景可叠加真高斯模糊",
                "开启后玻璃卡片本体变薄，背景纹理透出更明显",
                "开关仅在玻璃材质下显示，M3E 材质卡片不透明、效果不可见",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.6",
            date = "2026-11-27",
            highlights = listOf(
                "修复深色模式下部分页面与弹窗文字颜色不随主题变化的问题",
                "确认弹窗与动态页正文按主题层级取色",
                "图标默认色统一跟随当前主题",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.5",
            date = "2026-11-27",
            highlights = listOf(
                "修复养鱼页在经典界面下仍使用 M3E 顶栏与弹窗的问题，改为跟随当前界面体系",
                "修复模型仅思考未调用工具时思维链无法展开的问题",
                "修复工作流卡片在两种界面体系下圆角与底色不一致的问题",
                "关于页在测试版客户端中显示测试通道日志，正式版仍只列正式版本",
            ),
        ),
        ChangelogEntry(
            version = "1.24.2-beta.4",
            date = "2026-11-26",
            highlights = listOf(
                "新增 ADB 直连通道：无线调试扫码配对或 USB 授权后，可在 Shizuku 不可用时执行 shell 命令",
                "修复 shell 命令执行中的长度解析异常与流复用问题，失败时按服务等级自动降级",
                "修复脚本输出无退出码时被误判为失败",
            ),
        ),
    )

    /**
     * 当前客户端应该显示的日志。
     *
     * `-beta.N` 构建 = 测试版条目 + 正式版历史；其余构建只显示正式版。
     * 传 `BuildConfig.VERSION_NAME` 即可，不在这里读构建信息（单测要好构造）。
     */
    fun visibleFor(versionName: String): List<ChangelogEntry> =
        if (versionName.contains("-beta", ignoreCase = true)) betaEntries + entries else entries
}
