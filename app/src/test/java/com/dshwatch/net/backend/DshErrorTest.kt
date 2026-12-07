package com.dshwatch.net.backend

import com.dshwatch.net.dshweb.DshLink
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import org.junit.Test

/**
 * 取消与超时的展示方式。
 *
 * 线上出现过「服务端错误：z was cancelled」：SSH 隧道下这一轮跑过 5 分钟，
 * 客户端自己 cancel 掉协程，`CancellationException` 的 message 是
 * 「<混淆后的协程类名> was cancelled」，再被当成普通异常转成 `DshError.Server`。
 * 用户以为是 DSH 坏了，实际上只是客户端不等了。
 */
class DshErrorTest {

    @Test
    fun `cancellation is not a server error`() {
        val e = DshError.from(CancellationException("z was cancelled"))
        assertThat(e).isInstanceOf(DshError.Canceled::class.java)
        assertThat(e.friendly).isEqualTo("已停止")
        assertThat(e.describeForUser()).doesNotContain("服务端")
        assertThat(e.describeForUser()).doesNotContain("cancelled")
    }

    @Test
    fun `timeout says the remote may still be running`() {
        val e = DshError.Timeout("已经 3 分钟没有收到这台电脑的任何新内容，连接可能断开了")
        assertThat(e.friendly).isEqualTo("等待超时")
        assertThat(e.describeForUser()).contains("电脑上可能还在继续")
        assertThat(e.describeForUser()).contains("SSH")
    }

    @Test
    fun `a link that was never connected is not connected`() {
        assertThat(DshLink().connected).isFalse()
    }
}
