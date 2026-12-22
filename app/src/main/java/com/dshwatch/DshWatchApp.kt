package com.dshwatch

import android.app.Application
import com.dshwatch.core.AppContainer
import com.dshwatch.core.CrashLog
import com.dshwatch.core.Logx
import com.dshwatch.domain.bili.BiliSchedule
import com.dshwatch.domain.fish.FishProactiveSchedule
import com.dshwatch.domain.device.DeviceControlHub
import com.dshwatch.service.StreamingService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class DshWatchApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        // Shizuku 的多进程支持必须在 super.onCreate() 之前启用：
        // 它要在 ContentProvider 初始化之前把 binder 的转发进程登记好，
        // 晚一步就会表现为「授权成功但 newProcess 拿不到 binder」。
        runCatching { rikka.shizuku.ShizukuProvider.enableMultiProcessSupport(true) }
        super.onCreate()

        // 监听 binder 送达。Shizuku 是推送模型，只在进程启动/变活跃时推一次，
        // 推不进来不会重试；界面不能只靠点按钮那一刻的 ping 判断。
        // 越早挂越好（sticky 版会在已经有 binder 时立刻回调一次）。
        com.dshwatch.domain.shell.ShizukuShell.installListeners()
        // 恢复上次的 ADB 端点，让界面一进来就显示正确的通道状态；
        // 这里只读配置，不发起连接 —— 启动阶段做网络握手会把冷启动拖慢。
        runCatching { com.dshwatch.domain.adb.AdbShell.restore(this) }
        // 最开头就写下"启动中"标记。
        //
        // 顺序很重要：必须在任何可能崩的事情之前。这个 App 启动路径上有几个
        // 已知在国产 ROM 上易碎的环节（Keystore、外部存储、DataStore 首次建库），
        // 标记如果写在它们后面，崩在那一步就等于什么都没记下。
        CrashLog.beginLaunch(this)
        CrashLog.mark("Application.onCreate 开始")

        Logx.enabled = BuildConfig.DEBUG
        // 崩溃兜底要尽量早装：越早，能抓到的启动期问题越多
        CrashLog.install(this)
        CrashLog.mark("崩溃兜底已安装")

        // 下面这几步各自包一层：任何一步失败都不该让整个 App 起不来。
        // 用户报的是「装上就闪退」，而启动路径上绝大多数操作都不是必须的 ——
        // 读不到 GitHub token 就用不了 GitHub，但不该连主界面都进不去。
        container = runCatching { AppContainer(this) }
            .onFailure { Logx.e("App", "依赖容器构造失败", it) }
            .getOrElse { cause ->
                // 容器都构造不出来，说明是致命问题（磁盘满、权限异常）。
                // 这时候没有 container 什么都做不了，只能把现场写下来再抛。
                runCatching {
                    CrashLog.export(this, CrashLog.buildLaunchFailureReport(this), "启动失败-容器.txt")
                }
                throw cause
            }
        CrashLog.mark("依赖容器构造完成")

        // 本机工具服务（127.0.0.1:18812）：QQ Max 调用联网搜索 / B 站查询用，失败不影响主流程
        runCatching { com.dshwatch.domain.agent.LocalToolServer.start(this) }
            .onFailure { Logx.w("ToolServer", "启动本机工具服务失败", it) }

        // 生成开始 / 结束时同步前台服务，保证手表锁屏后不被冻结
        container.engine.onStreamingChanged = { streaming ->
            if (streaming) {
                if (container.settings.value.foregroundService) StreamingService.start(this)
            } else {
                StreamingService.stop(this)
                if (container.settings.value.biliNotifyDone) StreamingService.notifyDone(this)
            }
        }

        container.appScope.launch {
            combine(container.engine.approval, container.dshLink.approvals) { local, remote ->
                local?.let { "local:${it.callId}" } ?: remote.firstOrNull()?.let { "remote:${it.eventId}" }
            }.distinctUntilChanged().collect { approvalId ->
                StreamingService.setApprovalReminder(this@DshWatchApp, approvalId != null)
            }
        }

        // 通知上写「正在做什么」。刷一轮 B站 动辄几十次工具调用，
        // 一直显示「正在生成」等于什么都没说。
        container.engine.onToolStarted = { text ->
            if (container.settings.value.foregroundService) {
                StreamingService.update(this, text)
            }
        }

        /*
         * 设备操控期间的保活。
         *
         * 这里**不看** `foregroundService` 开关。那个开关管的是「生成时要不要保活」，
         * 而操控是另一件事：此刻 DSH 已经 moveTaskToBack 到后台，用户盯着的是
         * 别的 App，屏幕上只剩一条悬浮条。这时候进程被回收，表现就是
         * 「操作到一半，条没了，任务也没了」，而且没有任何提示 —— 比慢更糟。
         *
         * 所以只要操控会话在跑，就占用一次前台服务。生成结束时的那次 stop
         * 只会释放它自己那一份，不会把操控的保活一起撤掉。
         */
        container.appScope.launch {
            DeviceControlHub.state
                .map { it.running to it.intent }
                .distinctUntilChanged()
                .collect { (running, intent) ->
                    if (running) {
                        StreamingService.holdDevice(this@DshWatchApp)
                        if (intent.isNotBlank()) StreamingService.update(this@DshWatchApp, intent)
                    } else {
                        StreamingService.releaseDevice(this@DshWatchApp)
                    }
                }
        }
        CrashLog.mark("引擎回调已挂上")

        // 定时刷 B站：启动时对齐一次，之后只在「开关 / 时间」变化时重排。
        // 订阅整个 settings 会让改个关键词也重排闹钟，没必要。
        //
        // 外层套 runCatching：AlarmManager 在部分 ROM 上对
        // setExactAndAllowWhileIdle 有额外限制，抛异常不该带走整个启动。
        /*
         * 心跳：每 30 秒把"我还活着"写进 filesDir/alive.at。
         *
         * 目的是让"上次没走完"这句话变得可解释。现在它只有两种可能，
         * 靠存活时长就能分开：
         *   - 几秒内就没 → 启动期崩溃或被系统杀，是故障
         *   - 跑了几小时才没 → 用户切走、系统回收后台，不算故障
         *
         * 用 appScope 里的死循环，而不是 AlarmManager：这是纯诊断用的，
         * 不值得为它换醒系统。进程被冻结时这个循环也跟着停 —— 那恰好也是
         * 我们想知道的事实（心跳停了）。
         */
        container.appScope.launch {
            while (true) {
                CrashLog.touchAlive(this@DshWatchApp)
                delay(30_000L)
            }
        }

        container.appScope.launch {
            runCatching {
                container.settings
                    .map { Triple(it.biliEnabled, it.biliAutoRun, it.biliAutoHour to it.biliAutoMinute) }
                    .distinctUntilChanged()
                    .collect { BiliSchedule.sync(this@DshWatchApp, container.settings.value) }
            }.onFailure { Logx.w("Bili", "定时同步失败", it) }
        }

        /*
         * 养鱼主动发言：启动时对齐一次，之后设置一改就重排。
         *
         * 订阅的键里带上「时间列表」本身：改了 07:00 → 08:00 必须重排，
         * 而改主题、改模型不该动闹钟 —— 后者每改一次就让下一次触发重新计时，
         * 用户会发现"越改越不准"。
         *
         * 一次性计划（她自己约的）也参与计算，所以要读一次 store；
         * 读盘失败时按空表处理，至少每天的四个点还能响。
         */
        container.appScope.launch {
            runCatching {
                container.settings
                    // 带 fishEnabled：用户在启用卡片上点「开始养鱼」时要立刻排上闹钟，
                    // 关掉时要立刻撤掉 —— 那一秒差里多响一次，就是一次白花的请求
                    .map { listOf<Any>(it.fishEnabled, it.fishProactive, it.fishProactiveTimes, it.fishProviderId) }
                    .distinctUntilChanged()
                    .collect {
                        val plans = runCatching {
                            container.proactiveStore.pending().map { p -> p.triggerAt }
                        }.getOrDefault(emptyList())
                        FishProactiveSchedule.sync(
                            this@DshWatchApp,
                            container.settings.value,
                            plans,
                        )
                    }
            }.onFailure { Logx.w("FishProactive", "主动发言同步失败", it) }
        }
        CrashLog.mark("Application.onCreate 结束")
    }
}
