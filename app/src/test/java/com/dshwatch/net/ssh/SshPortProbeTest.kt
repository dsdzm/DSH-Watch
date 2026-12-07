package com.dshwatch.net.ssh

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * 端口探测：把「Read timed out」拆成「不是 SSH」/「没人监听」/「不说话」。
 *
 * 这几种情况在用户眼里都是「连不上」，但处理方式完全不同：端口填错要把 3080
 * 改成 22，没人监听要去开远程登录，网络丢包则应该重试。
 */
class SshPortProbeTest {

    @Test
    fun `对面先发 SSH banner 就是 SSH`() {
        val server = serve("SSH-2.0-OpenSSH_9.6\r\n")
        try {
            assertThat(SshPortProbe.probe("127.0.0.1", server.localPort, 1_000))
                .isEqualTo(SshPortProbe.Result.Ssh)
        } finally {
            server.close()
        }
    }

    @Test
    fun `回 HTTP 的是网页服务，不是 SSH`() {
        val server = serve("HTTP/1.1 400 Bad Request\r\nServer: dsh-web\r\n\r\n")
        try {
            assertThat(SshPortProbe.probe("127.0.0.1", server.localPort, 1_000))
                .isEqualTo(SshPortProbe.Result.Http)
        } finally {
            server.close()
        }
    }

    @Test
    fun `有服务但一直不说话`() {
        val server = serve(banner = null, holdMs = 2_000)
        try {
            assertThat(SshPortProbe.probe("127.0.0.1", server.localPort, 300))
                .isEqualTo(SshPortProbe.Result.Silent)
        } finally {
            server.close()
        }
    }

    @Test
    fun `端口没人监听`() {
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val result = SshPortProbe.probe("127.0.0.1", port, 500)
        // Linux 上关掉的端口通常回 RST（Refused）；极少数环境会静默丢弃
        assertThat(result is SshPortProbe.Result.Refused || result is SshPortProbe.Result.Unreachable).isTrue()
    }

    @Test
    fun `别的东西在监听时把 banner 带回来`() {
        val server = serve("220 mail.example ESMTP\r\n")
        try {
            val result = SshPortProbe.probe("127.0.0.1", server.localPort, 1_000)
            assertThat(result).isInstanceOf(SshPortProbe.Result.Other::class.java)
            assertThat((result as SshPortProbe.Result.Other).banner).contains("ESMTP")
        } finally {
            server.close()
        }
    }

    /** 起一个会一直接受连接的假服务；[banner] 为 null 表示只接受、不说话 */
    private fun serve(banner: String?, holdMs: Long = 1_500): ServerSocket {
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true, name = "probe-fake") {
            while (!server.isClosed) {
                val client: Socket = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        if (banner != null) {
                            client.getOutputStream().write(banner.toByteArray())
                            client.getOutputStream().flush()
                        }
                        Thread.sleep(holdMs)
                    }
                    runCatching { client.close() }
                }
            }
        }
        return server
    }
}
