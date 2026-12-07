package com.dshwatch.net.ssh

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** SSH 层失败的原因。与 [DshWebError][com.dshwatch.net.dshweb.DshWebError] 一样按「怎么处理」分类 */
sealed class SshError(message: String) : Exception(message) {

    /** 连不上主机：DNS、拒绝连接、超时、端口没开 */
    class Network(message: String) : SshError(message)

    /** 认证被拒：用户名或密码错，或电脑上没开密码登录 */
    class Auth(message: String) : SshError(message)

    /** 主机密钥变了 —— 可能是换了机器，也可能是有人在中间 */
    class HostKeyChanged(val expected: String, val actual: String) :
        SshError("主机密钥和上次不一样（上次 $expected，这次 $actual）")

    /** 连上了，但远端缺少 dsh，或 dsh web 起不来 */
    class Remote(message: String) : SshError(message)

    fun describeForUser(): String = when (this) {
        // 走到这里时 message 已经是「人能看懂」的句子（见 connect 的 classify/explain），
        // 再拼一层「连不上这台电脑：」只会变成「连不上：端口 3080 是网页服务…」
        is Network -> message ?: "连不上这台电脑。确认地址、端口、以及电脑和手表在同一个网络"
        is Auth -> "登录被拒绝：${message ?: "用户名或密码不对"}。Linux 还要确认 sshd 允许密码登录（PasswordAuthentication yes）"
        is HostKeyChanged -> "这台电脑的主机密钥变了。如果不是你换了系统，就该怀疑有人在中间截获"
        is Remote -> message ?: "远端出错"
    }
}

/**
 * 一条到电脑的 SSH 连接，外加它开出来的本地端口。
 *
 * 这里只做两件事：**跑命令**、**把本地端口接到远端端口**。
 * 上层（[DshOverSsh]）负责「用这两件事把 dsh web 弄起来并连上」。
 *
 * 为什么端口转发要自己实现而不是用 jsch 的 `setPortForwardingL`：
 * jsch 的转发在断线时的行为是静默的（本地连接挂着、远端早断了），
 * 而 DSH 的客户端会一直等一个永远不来的响应。自己写能保证
 * 「SSH 一断，本地连接立刻全断」—— 上层才能收到错误并重连。
 */
class SshTunnel private constructor(
    private val session: Session,
    private val target: SshTarget,
) {

    /** 最近一次看到的指纹（首次连接时用于回写设置） */
    val fingerprint: String get() = session.hostKey?.key?.let { SshTunnel.fingerprintOf(it) }.orEmpty()

    /**
     * 这条 SSH 会话还活着吗。
     *
     * jsch 的 serverAlive 探活失败会把它置 false。以前上层把它写死成 true，
     * 于是隧道断了界面仍显示「已连接」，消息发出去只能等超时。
     */
    val connected: Boolean get() = session.isConnected

    /** 跑一段脚本，返回 (exitCode, stdout)。stderr 混在 stdout 里 —— 脚本自己会打标记 */
    suspend fun exec(script: String, timeoutMs: Int = 30_000): ExecResult = withContext(Dispatchers.IO) {
        val channel = session.openChannel("exec") as ChannelExec
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        try {
            channel.setCommand(script)
            channel.setInputStream(null)
            channel.setErrStream(err)
            channel.connect(timeoutMs)
            channel.inputStream.use { it.copyTo(out) }
            // 等退出码落地；命令结束后这个循环最多再转一两次
            val deadline = System.currentTimeMillis() + 5_000
            while (!channel.isClosed && System.currentTimeMillis() < deadline) Thread.sleep(20)
            ExecResult(channel.exitStatus, out.toString("UTF-8"), err.toString("UTF-8"))
        } catch (t: Throwable) {
            throw SshError.Remote("执行远端命令失败：${t.message ?: t.javaClass.simpleName}")
        } finally {
            runCatching { channel.disconnect() }
        }
    }

    /**
     * 把 `127.0.0.1:<随机端口>` 接到远端的 `127.0.0.1:<remotePort>`。
     *
     * 用 jsch 自带的 L 转发而不是自己 pump：它的字节流接管、半关闭、
     * 断线清理都处理过（手写版本第一版就是「连上了但一个字节不走」）。
     * 只绑回环 —— 这个端口没有认证，暴露到局域网等于把这台电脑的 shell 送人。
     */
    suspend fun forward(remotePort: Int): Int = withContext(Dispatchers.IO) {
        try {
            session.setPortForwardingL("127.0.0.1", 0, "127.0.0.1", remotePort)
        } catch (t: Throwable) {
            throw SshError.Remote("端口转发建不起来：${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun close() {
        runCatching { session.disconnect() }
    }

    companion object {
        /** TCP 三次握手的上限。局域网通常 <50ms，12 秒是给手机信号差留的 */
        private const val TCP_CONNECT_TIMEOUT_MS = 12_000

        /**
         * SSH 协议握手 + 认证读包的上限。
         *
         * 原来 socket 读超时和 TCP 连接超时共用一个 15 秒，慢一点的电脑
         * （sshd 开了 UseDNS、反向解析卡住）就会在握手阶段被判死，报
         * `SocketTimeoutException: Read timed out`。dsh-go 用的是 20 秒握手 +
         * 30 秒认证，这里取 20 秒；失败还会再试一次，总共最多约 40 秒。
         */
        private const val HANDSHAKE_TIMEOUT_MS = 20_000

        /** 第一次失败后等多久再试。移动网络偶发丢包，重试一次能救回大部分 */
        private const val RETRY_DELAY_MS = 700L

        /**
         * 建立连接：**失败重试一次**，两次都失败再探测端口给出具体原因。
         *
         * 重试只针对网络类错误。认证失败、主机密钥变了属于「再试也一样」，
         * 立刻上抛 —— 尤其是指纹对不上，重试等于多给中间人一次机会。
         */
        suspend fun connect(
            target: SshTarget,
            password: String,
            timeoutMs: Int = HANDSHAKE_TIMEOUT_MS,
        ): SshTunnel = withContext(Dispatchers.IO) {
            var last: SshError? = null
            for (attempt in 0..1) {
                try {
                    return@withContext open(target, password, timeoutMs)
                } catch (e: SshError.Auth) {
                    throw e
                } catch (e: SshError.HostKeyChanged) {
                    throw e
                } catch (e: SshError) {
                    last = e
                    if (attempt == 0) delay(RETRY_DELAY_MS)
                }
            }
            throw explain(target, last ?: SshError.Network("连不上这台电脑"), timeoutMs)
        }

        private fun open(target: SshTarget, password: String, timeoutMs: Int): SshTunnel {
            val jsch = JSch()
            val session = try {
                jsch.getSession(target.user, target.host, target.port)
            } catch (t: Throwable) {
                throw SshError.Network("地址无效：${target.host}:${target.port}（${t.message ?: "格式不对"}）")
            }
            session.setPassword(password)
            session.setConfig("StrictHostKeyChecking", "no")
            // 手表上没必要为每条隧道协商压缩；省一点 CPU
            session.setConfig("compression.s2c", "none")
            session.setConfig("compression.c2s", "none")
            // 手表上没有私钥，先试公钥只会白等一轮；密码登录还有 keyboard-interactive
            // 这一种变体（sshd 关掉 PasswordAuthentication 时常只剩它），两种都留着
            session.setConfig("PubkeyAuthentication", "no")
            session.setConfig("PreferredAuthentications", "password,keyboard-interactive")
            session.setUserInfo(PasswordUserInfo(password))
            session.serverAliveInterval = 15_000
            session.serverAliveCountMax = 3
            // 读超时：握手/认证阶段每读一个包最多等这么久
            session.timeout = timeoutMs
            try {
                // 参数是 TCP 连接超时，与上面的读超时是两件事
                session.connect(TCP_CONNECT_TIMEOUT_MS)
            } catch (t: Throwable) {
                runCatching { session.disconnect() }
                throw classify(t, target, timeoutMs)
            }

            val tunnel = SshTunnel(session, target)
            // 首次连接记住指纹；之后对不上就中止 —— 这正是中间人的样子
            val actual = session.hostKey?.key?.let { fingerprintOf(it) }.orEmpty()
            if (target.fingerprint.isNotBlank() && actual.isNotBlank() && target.fingerprint != actual) {
                tunnel.close()
                throw SshError.HostKeyChanged(target.fingerprint, actual)
            }
            return tunnel
        }

        /** 把 jsch 的异常翻译成「用户知道下一步做什么」的错误 */
        private fun classify(t: Throwable, target: SshTarget, timeoutMs: Int): SshError {
            val chain = generateSequence(t) { it.cause }.toList()
            val msg = t.message.orEmpty()
            val lower = msg.lowercase()
            val timedOut = chain.any { it is SocketTimeoutException } ||
                lower.contains("timed out") || lower.contains("timeout")
            return when {
                lower.contains("auth") || lower.contains("userauth") ->
                    SshError.Auth(msg.ifBlank { "用户名或密码不对" })

                chain.any { it is UnknownHostException } || lower.contains("unknownhost") ->
                    SshError.Network("找不到这台电脑：${target.host}。检查地址有没有打错，以及是否在同一个网络")

                lower.contains("refused") ->
                    SshError.Network("端口 ${target.port} 没有服务在监听（连接被拒绝）。确认电脑开了「远程登录」，以及端口是不是 22")

                timedOut ->
                    SshError.Network("SSH 握手超时：${timeoutMs / 1000} 秒内没有完成。端口可能不是 SSH，或者电脑太慢、网络丢包")

                else -> SshError.Network(msg.ifBlank { "连接 ${target.label} 失败" })
            }
        }

        /**
         * 两次都失败之后，连上去读一行 banner，把「Read timed out」拆成具体原因。
         *
         * 这一步只在失败路径上跑，正常连接不多花时间。
         */
        private fun explain(target: SshTarget, last: SshError, timeoutMs: Int): SshError {
            val port = target.port
            val probe = SshPortProbe.probe(target.host, port, timeoutMs.coerceIn(800, 4_000))
            return when (probe) {
                SshPortProbe.Result.Http -> SshError.Network(
                    "端口 $port 上跑的是网页服务（HTTP），不是 SSH。" +
                        if (port == 22) {
                            "22 端口被网页服务占了，SSH 可能开在别的端口。"
                        } else {
                            "SSH 端口通常是 22 —— 把端口改成 22 再试。"
                        }
                )

                is SshPortProbe.Result.Other -> SshError.Network(
                    "端口 $port 有服务在监听，但它不是 SSH（回的是「${probe.banner}」）。SSH 端口通常是 22"
                )

                is SshPortProbe.Result.Refused -> SshError.Network(
                    "端口 $port 没有服务在监听（连接被拒绝）。确认电脑开了「远程登录」，以及端口是不是 22"
                )

                SshPortProbe.Result.Silent -> SshError.Network(
                    "端口 $port 有服务，但它没有回应 SSH 握手。" +
                        "多半不是 SSH 端口（SSH 通常是 22）；如果确认是，可能是电脑负载太高或网络丢包"
                )

                SshPortProbe.Result.Ssh -> SshError.Network(
                    (last.message ?: "SSH 握手失败") +
                        "。端口确实是 SSH，卡在握手或认证阶段：可能是网络不稳，也可能服务器不接受这个客户端"
                )

                SshPortProbe.Result.Unreachable -> SshError.Network(
                    "找不到这台电脑：${target.host}。检查地址有没有打错，以及是否在同一个网络"
                )
            }
        }

        /** base64(sha256(key)) 无填充，与 `ssh-keygen -lf` 的 SHA256 段一致 */
        fun fingerprintOf(key: String): String {
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.ISO_8859_1))
            return java.util.Base64.getEncoder().withoutPadding().encodeToString(digest)
        }
    }
}

data class ExecResult(val exitCode: Int, val stdout: String, val stderr: String) {
    val ok: Boolean get() = exitCode == 0
}

/**
 * 把密码同时喂给 password 与 keyboard-interactive 两种认证。
 *
 * 有些发行版（Fedora、部分 Ubuntu 镜像）默认 `PasswordAuthentication no`，
 * 只留 `KbdInteractiveAuthentication yes`。jsch 的 setPassword 只覆盖前者，
 * 那种机器上会报 Auth fail —— 其实密码是对的，只是走错了门。
 */
private class PasswordUserInfo(private val password: String) : UserInfo, UIKeyboardInteractive {
    override fun getPassphrase(): String? = null
    override fun getPassword(): String = password
    override fun promptPassword(message: String?): Boolean = true
    override fun promptPassphrase(message: String?): Boolean = true
    override fun promptYesNo(message: String?): Boolean = true
    override fun showMessage(message: String?) = Unit

    override fun promptKeyboardInteractive(
        destination: String?,
        name: String?,
        instruction: String?,
        prompt: Array<out String>?,
        echo: BooleanArray?,
    ): Array<String> = Array(prompt?.size ?: 0) { password }
}
