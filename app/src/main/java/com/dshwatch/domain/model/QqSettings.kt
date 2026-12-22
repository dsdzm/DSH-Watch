package com.dshwatch.domain.model

import kotlinx.serialization.Serializable

/**
 * QQ 桥接设置。
 *
 * ## 为什么连 QQ Max 而不是内置协议 / OneBot
 *
 * QQ Max 是手表上的 QQ 改版，自己持有 QQ 内核登录态，并在本机回环
 * （默认 `127.0.0.1:18811`）开了 HTTP 桥：`/ping` `/messages` `/send`。
 * DSH 只跟这组本机接口说话，不需要 OneBot 后端、账号密码，消息也不出设备。
 * QQ Max 反过来可以通过 DSH 的本机工具服务调用联网搜索、刷 B 站等能力。
 *
 * ## 字段为什么都是字符串
 *
 * QQ 号在部分实现里会超出 Int（虽然目前还没有），而且它从来不参与运算。
 * 存字符串省掉一次「解析失败 → 整包设置读不回来」的风险。
 */
@Serializable
data class QqSettings(
    /** 总开关。关掉后前台服务不再轮询，已收到的消息也不会转发 */
    val enabled: Boolean = false,

    /** QQ Max 本机桥地址，默认 `http://127.0.0.1:18811`（QQ Max 里「QQMax 本机桥」端口可改） */
    val baseUrl: String = "http://127.0.0.1:18811",

    /** 旧 OneBot 访问令牌，已不使用；保留字段兼容已保存的设置 */
    val token: String = "",

    /** 机器人自己的 QQ 号；留空则启动时问后端要（`get_login_info`） */
    val selfId: String = "",

    // ---------------- 私聊 ----------------
    val privateEnabled: Boolean = true,

    /**
     * 私聊对象 QQ 号。
     *
     * **必填。** OneBot 的历史接口按 `user_id` 查，没有「列出所有新私聊」这种调用；
     * 想回复谁，就得先知道是谁。留空时私聊方向直接不轮询。
     */
    val privatePeer: String = "",

    // ---------------- 群聊 ----------------
    val groupEnabled: Boolean = false,

    /** 群号 */
    val groupPeer: String = "",

    // ---------------- 触发 ----------------
    /**
     * 群里是否必须 @ 才回。
     *
     * 默认 true：群里没有 @ 就接话，等于给整个群装了一个自动回复机器人，
     * 而用户很可能只是想「让 AI 帮我看一眼这个群」。
     */
    val requireAt: Boolean = true,

    /** 触发前缀，逗号分隔，例如 `小D,ds`。命中前缀等同被点名 */
    val prefixes: String = "",

    // ---------------- 行为 ----------------
    /** 轮询间隔（秒）。太小会把后端打满，太大则响应迟钝 */
    val pollSeconds: Int = 4,

    /**
     * 是否下载对方发来的图片并交给模型。
     *
     * 关掉后图片消息只剩文字部分（表情包就是空的），省流量也省 token；
     * 用的是纯文本模型时应该关掉。
     */
    val sendImages: Boolean = true,

    /**
     * 单条 QQ 消息最多交给模型多少字。
     *
     * 群里有人贴一整篇长文时，原样塞进去会顶掉正常上下文；
     * 截断比整段丢弃好 —— 模型至少还能回答「这段在说什么」。
     */
    val maxInputChars: Int = 4_000,

    /**
     * 手表协议登录用的设备 GUID（32 位十六进制）。
     *
     * 必须跨次登录保持不变。每次换一副新指纹，等于每次都在陌生设备上登录，
     * 风控会直接拦下来；空串表示还没生成过，首次扫码时会补一份。
     */
    val watchGuid: String = "",

    /** 同上，16 位数字的 imei */
    val watchImei: String = "",
) {
    fun normalizedBaseUrl(): String {
        var u = baseUrl.trim()
        if (u.isEmpty()) return "http://127.0.0.1:18811"
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://$u"
        return u.trimEnd('/')
    }

    /** 前缀列表 */
    fun prefixList(): List<String> = prefixes
        .split(',', '，')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
}
