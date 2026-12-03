package com.dshwatch.net.backend

import com.dshwatch.domain.model.Provider
import com.dshwatch.domain.model.ProviderType
import kotlinx.serialization.json.Json

open class BackendRegistry(json: Json, dshLink: com.dshwatch.net.dshweb.DshLink = com.dshwatch.net.dshweb.DshLink()) {

    val openAiCompat = OpenAiCompatBackend(json)
    val openAiResponses = OpenAiResponsesBackend(json)
    val dshServer = DshServerBackend(json, dshLink)

    /**
     * 对外暴露的后端统一包一层 [IoBackend]。
     *
     * 起因是真机上的一行报错：`拉取失败: NetworkOnMainThreadException` ——
     * `listModels()` 当时是裸的阻塞网络调用，被 UI 的 Main dispatcher 直接调了。
     * 这类问题在 JVM 单测里永远抓不到（没有主线程网络检查），所以用包装器把它结构性地堵死：
     * 只要从 [of] 拿后端，就不可能跑在主线程上。
     */
    private val ioOpenAi: ChatBackend = IoBackend(openAiCompat)
    private val ioResponses: ChatBackend = IoBackend(openAiResponses)
    private val ioDsh: ChatBackend = IoBackend(dshServer)

    /** open 是为了让单测替换成假后端，避免测试真的发网络请求 */
    open fun of(type: ProviderType): ChatBackend = when (type) {
        ProviderType.OPENAI_COMPAT -> ioOpenAi
        ProviderType.DSH_SERVER -> ioDsh
    }

    /**
     * 按供应商挑后端。
     *
     * Responses 与 Chat Completions 是同一个 [ProviderType] 下的两条协议，
     * 只有 `wireApi` 能区分，所以聊天入口必须传整个 [Provider] 而不是 type。
     * 内部仍然回落到 [of]，单测替换 type 级实现的做法不受影响。
     */
    open fun of(provider: Provider): ChatBackend =
        if (provider.usesResponses) ioResponses else of(provider.type)

    fun cancelAll() {
        openAiCompat.cancelActive()
        openAiResponses.cancelActive()
        dshServer.cancelActive()
    }
}
