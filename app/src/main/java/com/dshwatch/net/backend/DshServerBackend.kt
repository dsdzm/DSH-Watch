package com.dshwatch.net.backend

import com.dshwatch.domain.model.Provider
import com.dshwatch.net.dshweb.DshLink
import com.dshwatch.net.dshweb.DshSessionChannel
import com.dshwatch.net.dshweb.DshWebError
import com.dshwatch.net.dshweb.MuxEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * DSH 服务器模式：连接你自己电脑上运行的 DeepSeek Harness。
 *
 * ## 这里曾经错得很彻底
 *
 * 旧实现假想了一套 REST 接口：`POST /api/v1/sessions`、`/sessions/{id}/messages`
 * 配合 SSE 与 `Authorization: Bearer <设备令牌>`。那套东西在 `dsh web` 上
 * **一个都不存在** —— 它是照着「远程访问插件」猜的。所以用户填对地址也只会 404，
 * 界面上表现为「一直连不上」。
 *
 * 真实协议分三层（对照 dshgo 的 `packages/dsh_client`，0.2.x）：
 *
 *  1. **连接**：`GET /?token=…` 换一枚 `dsh-auth-*` cookie（见 net/dshweb）；
 *  2. **一元调用**：`POST /api/<endpoint>`，信封 `client-request` / `server-response`，
 *     业务失败也是 HTTP 200，必须看 `result.ok`；
 *  3. **对话流**：`/api/remote.mux` 上开 `session/follow` 逻辑流，增量靠它推回来。
 *
 * 所以本类只做「会话 → 提问 → 追流」三件事，其余（怎么连上电脑）在 [DshLink] 里。
 */
class DshServerBackend(
    private val json: Json,
    private val link: DshLink,
) : ChatBackend {

    override fun cancelActive() {
        link.cancelActive()
    }

    override fun streamChat(request: ChatRequest): Flow<ChatEvent> = channelFlow {
        /*
         * 先看链路还在不在。
         *
         * SSH 隧道断了但界面还停在「已连接」时，旧代码会照常开 mux，
         * 然后拿回一个 WebSocket 的 "Connection refused"，最后显示成
         * 「服务端错误」—— 用户以为是 DSH 坏了。直接说清楚是连接掉了。
         */
        if (!link.connected) {
            send(
                ChatEvent.Failure(
                    DshError.BadConfig(
                        if (link.mode == DshLink.Mode.NONE) {
                            "还没有连接电脑上的 DSH。到「供应商 → DSH 服务器」里点连接"
                        } else {
                            "到这台电脑的连接已经断开。到「供应商 → DSH 服务器」里重新连接（电脑别睡眠，手表别离网）"
                        }
                    )
                )
            )
            return@channelFlow
        }

        val mux = link.mux()
        if (mux == null) {
            send(
                ChatEvent.Failure(
                    DshError.BadConfig("还没有连接电脑上的 DSH。到「供应商 → DSH 服务器」里点连接")
                )
            )
            return@channelFlow
        }

        val text = request.history.lastOrNull { it.role == "user" }?.content.orEmpty()
        if (text.isBlank()) {
            send(ChatEvent.Failure(DshError.BadConfig("消息为空")))
            return@channelFlow
        }

        var sessionId = request.remoteSessionId
        if (sessionId.isBlank()) {
            sessionId = try {
                link.createSession().also { send(ChatEvent.RemoteSession(it)) }
            } catch (t: Throwable) {
                send(ChatEvent.Failure(toDshError(t)))
                return@channelFlow
            }
        }

        followTurn(this, mux, sessionId, text)
        send(ChatEvent.Completed)
    }

    /**
     * 订阅这一回合，并在快照到达后把 prompt 投进去。
     *
     * 顺序不能反：先 prompt 再开 follow，中间那几百毫秒的增量就永久丢了
     * （Host 不重放已经发出的流式帧），表现是「回答开头缺几个字」。
     *
     * ## 超时只按「多久没动静」算
     *
     * 旧实现是**总时长 300 秒**硬切。SSH 隧道下跑一个带工具的任务，五分钟很容易
     * 就过去了；超时后 `job.cancel()` 抛的 `CancellationException` 又被当普通异常，
     * 界面显示「服务端错误：z was cancelled」（`z` 是混淆后的协程类名）。
     * 用户以为是服务端坏了，其实是客户端不等了。
     *
     * 现在每收到一帧就记一次时间，**连续 [IDLE_TIMEOUT_MS] 没有任何事件**才判死；
     * 另外留一个 [TURN_HARD_CAP_MS] 的硬上限，防止流一直发心跳却永远不结束。
     */
    private suspend fun followTurn(
        scope: ProducerScope<ChatEvent>,
        mux: DshSessionChannel,
        sessionId: String,
        text: String,
    ) {
        val prompted = AtomicBoolean(false)
        val sawDelta = AtomicBoolean(false)
        val timedOut = AtomicBoolean(false)
        val finished = CompletableDeferred<Unit>()
        val lastEventAt = AtomicLong(System.currentTimeMillis())

        val job = scope.launch {
            try {
                mux.follow(sessionId).collect { event ->
                    lastEventAt.set(System.currentTimeMillis())
                    when (event) {
                        is MuxEvent.Snapshot -> {
                            if (prompted.compareAndSet(false, true)) {
                                scope.launch {
                                    try {
                                        link.prompt(sessionId, text)
                                    } catch (c: CancellationException) {
                                        // 用户停止 / 超时：不算失败
                                        finished.complete(Unit)
                                    } catch (t: Throwable) {
                                        scope.send(ChatEvent.Failure(toDshError(t)))
                                        finished.complete(Unit)
                                    }
                                }
                            }
                        }

                        is MuxEvent.Delta -> {
                            sawDelta.set(true)
                            scope.send(ChatEvent.Text(event.text))
                        }

                        is MuxEvent.Message -> {
                            // 定稿消息与流式增量是同一段内容：已经逐字显示过就别再补一遍
                            if (event.role == "assistant" && !sawDelta.get() && event.text.isNotBlank()) {
                                scope.send(ChatEvent.Text(event.text))
                            }
                        }

                        MuxEvent.TurnEnded, MuxEvent.Ended -> finished.complete(Unit)

                        is MuxEvent.Failed -> {
                            scope.send(ChatEvent.Failure(DshError.Server(event.reason)))
                            finished.complete(Unit)
                        }
                    }
                }
            } catch (c: CancellationException) {
                // 我们自己 cancel 的（超时 / 停止）：不是服务端错误，安静退出。
                // 以前这里被 catch(Throwable) 接住，才有了「z was cancelled」。
                throw c
            } catch (t: Throwable) {
                scope.send(ChatEvent.Failure(toDshError(t)))
                finished.complete(Unit)
            } finally {
                runCatching { finished.complete(Unit) }
            }
        }

        // 看门狗：只盯「多久没有新事件」，长任务只要还在出字/跑工具就一直等
        val watchdog = scope.launch {
            while (isActive && !finished.isCompleted) {
                delay(WATCHDOG_POLL_MS)
                if (System.currentTimeMillis() - lastEventAt.get() >= IDLE_TIMEOUT_MS) {
                    timedOut.set(true)
                    finished.complete(Unit)
                    return@launch
                }
            }
        }

        val bounded = withTimeoutOrNull(TURN_HARD_CAP_MS) { finished.await() } != null
        watchdog.cancel()
        job.cancel()
        if (!bounded) timedOut.set(true)

        if (timedOut.get()) {
            scope.send(
                ChatEvent.Failure(
                    DshError.Timeout(
                        if (bounded) {
                            "已经 ${IDLE_TIMEOUT_MS / 60_000} 分钟没有收到这台电脑的任何新内容，连接可能断开了"
                        } else {
                            "这一轮超过 ${TURN_HARD_CAP_MS / 60_000} 分钟还没结束"
                        }
                    )
                )
            )
        }
    }

    // ---------------- 自检 / 诊断 ----------------

    override suspend fun listModels(provider: Provider, apiKey: String, serverToken: String): List<String> {
        // DSH 的模型由服务端与预设决定，手表这边不让选 —— 返回空而不是假装拉到
        return emptyList()
    }

    override suspend fun testConnection(provider: Provider, apiKey: String, serverToken: String): String {
        if (!link.connected) throw DshError.BadConfig("还没有连接电脑上的 DSH")
        val sessions = try {
            link.listSessions()
        } catch (t: Throwable) {
            throw toDshError(t)
        }
        return "已连接 ${provider.name.ifBlank { "DSH" }}（${link.describePath()}，${sessions.size} 个会话）"
    }

    /**
     * 只读诊断，不建会话、不往电脑上写东西。
     *
     * 三步对应这条链上三件会各自失败的事：隧道在不在、cookie 还有效吗、
     * 会话列表能不能读。合成一句「连接失败」等于什么都没说。
     */
    override suspend fun diagnose(provider: Provider, apiKey: String, serverToken: String): List<DiagStep> {
        val steps = ArrayList<DiagStep>(3)

        steps += runStep("连接通道") {
            if (!link.connected) throw DshError.BadConfig("还没有连接")
            link.describePath()
        }

        if (!link.connected) {
            steps += DiagStep("登录", false, "还没有连接电脑")
            return steps
        }

        steps += runStep("登录") {
            when (link.mode) {
                com.dshwatch.net.dshweb.DshLink.Mode.REMOTE -> "设备令牌有效（Noise 隧道已加密）"
                else -> "cookie 有效（${link.host()?.cookie?.name ?: "dsh-auth"}）"
            }
        }

        steps += runStep("会话列表") {
            val sessions = link.listSessions()
            "${sessions.size} 个会话"
        }

        return steps
    }

    private suspend fun runStep(name: String, block: suspend () -> String): DiagStep {
        val t0 = System.currentTimeMillis()
        return try {
            DiagStep(name, true, block(), System.currentTimeMillis() - t0)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            DiagStep(name, false, toDshError(t).describeForUser(), System.currentTimeMillis() - t0)
        }
    }

    private fun toDshError(t: Throwable): DshError = when (t) {
        is DshError -> t
        // 取消不是故障，别落到 else 变成「服务端错误」
        is CancellationException -> DshError.Canceled
        is DshWebError.Unauthorized -> DshError.Auth(t.describeForUser())
        is DshWebError.Http -> DshError.Http(t.code, t.body)
        is DshWebError.Protocol -> DshError.Parse(t.describeForUser())
        is DshWebError.Remote -> DshError.Server(t.describeForUser())
        is DshWebError.Network -> DshError.Network(t)
        is com.dshwatch.net.ssh.SshError -> DshError.BadConfig(t.describeForUser())
        else -> DshError.Server(t.message ?: t.javaClass.simpleName)
    }

    companion object {
        /** 连续这么久没收到任何事件，就当这条流已经死了 */
        private const val IDLE_TIMEOUT_MS = 180_000L

        /** 一轮的硬上限：防止远端一直发心跳、却永远不报回合结束 */
        private const val TURN_HARD_CAP_MS = 30 * 60_000L

        private const val WATCHDOG_POLL_MS = 5_000L
    }
}
