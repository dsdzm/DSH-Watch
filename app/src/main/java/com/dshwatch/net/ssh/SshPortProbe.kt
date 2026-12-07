package com.dshwatch.net.ssh

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * 连上端口读第一行，判断对面到底是不是 SSH。
 *
 * ## 为什么需要这个
 *
 * SSH 客户端只会说「Read timed out」。这句话对用户毫无用处：它可能是端口填错、
 * 可能是电脑太慢，也可能对面根本不是 sshd。而最常见的错法是**把 dsh web 的端口
 * 当成 SSH 端口填进来** —— 那是个 HTTP 服务，收到 `SSH-2.0-…` 会一直等请求头，
 * 一个字节都不回，最后就是 `Read timed out`。
 *
 * TCP 连上之后，SSH 服务端必须**先**发一行 `SSH-2.0-…`；HTTP 服务端则在收到完整
 * 请求前不发任何东西。所以读第一行就能把这两种情况分开，给出的提示也就具体了：
 * 「这个端口跑的是网页服务，SSH 一般是 22」。
 *
 * 只在**连接已经失败之后**才调用，正常连接不会多这一次往返。
 */
object SshPortProbe {

    sealed class Result {
        /** 对面先发了 `SSH-2.0-…`：端口是对的 */
        data object Ssh : Result()

        /** 对面回了 `HTTP/…`：这是网页服务，不是 SSH */
        data object Http : Result()

        /** 有别的东西在监听，回了别的内容 */
        data class Other(val banner: String) : Result()

        /** TCP 通了，但对面一直不说话 */
        data object Silent : Result()

        /** 端口没人监听 */
        data class Refused(val reason: String) : Result()

        /** DNS 失败 / 网络不可达 */
        data object Unreachable : Result()
    }

    fun probe(host: String, port: Int, timeoutMs: Int = 4_000): Result {
        val socket = Socket()
        return try {
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.soTimeout = timeoutMs
            val line = readLine(socket, timeoutMs)
            when {
                line == null -> Result.Silent
                line.startsWith("SSH-") -> Result.Ssh
                line.startsWith("HTTP/") -> Result.Http
                line.isBlank() -> Result.Silent
                else -> Result.Other(line.take(48))
            }
        } catch (e: SocketTimeoutException) {
            Result.Silent
        } catch (e: UnknownHostException) {
            Result.Unreachable
        } catch (e: IOException) {
            val msg = e.message ?: e.javaClass.simpleName
            if (msg.contains("refused", ignoreCase = true)) Result.Refused(msg) else Result.Unreachable
        } finally {
            runCatching { socket.close() }
        }
    }

    /**
     * 读到换行或够判断为止。
     *
     * 不能只 `read` 一次：TCP 可能只送到 `SSH` 三个字节，一次读会把 SSH 误判成
     * 「别的东西」。SSH 的 banner 最长 255 字节，读到 8 个字节就足以分辨前缀。
     */
    private fun readLine(socket: Socket, timeoutMs: Int): String? {
        val input = socket.getInputStream()
        val buf = ByteArray(256)
        var len = 0
        val deadline = System.currentTimeMillis() + timeoutMs
        while (len < buf.size) {
            if (System.currentTimeMillis() > deadline) break
            val n = input.read(buf, len, buf.size - len)
            if (n <= 0) break
            len += n
            val text = String(buf, 0, len, Charsets.ISO_8859_1)
            if (text.contains('\n') || len >= 8) break
        }
        if (len == 0) return null
        return String(buf, 0, len, Charsets.ISO_8859_1).substringBefore('\n').trimEnd('\r')
    }
}
