# 客户端标识（客户端身份）

供应商编辑页 →「直连 API」→「客户端标识」，四档：

| 档位 | 实际发送 | 用途 |
|---|---|---|
| 默认 | 什么都不加，OkHttp 自带 `okhttp/4.x` | 官方端点、DeepSeek、Ollama |
| DSH | `deepseek-harness/0.2.1 (+https://github.com/deepseek-ai/deepseek-harness) dsh-profile/web`，有会话时再加 `x-deepseek-harness-session-id: <会话 id>` | 声明自己是 DeepSeek Harness |
| Codex | `codex_cli_rs/0.147.0` + `originator: codex_cli_rs` | 只放行编程客户端的网关（Codex 系中转） |
| 自定义 | 用户输入的可见 ASCII，**只改 UA** | 站点要求某个特定标识（如 `claude-cli/1.0.0`） |

## 为什么需要

部分中转站按「你是什么客户端」做准入：`okhttp/x` 被判定成脚本客户端，直接 429 / 403，
或者干脆把站点首页丢回来。这类拒绝通常只回一句泛化的错误，从聊天界面看不出是标识的问题 ——
本次改动的起因就是实际撞到。

## 只改 UA 是不够的（1.24.2-beta.37）

beta.29 起这里只发一个 `User-Agent`，结果用户反馈「选了 DSH 照样被拦」。
发送环节本身没问题（`OpenAiCompatBackendUaTest` 一直守着「真的上路了」），
问题在于**真实的编程客户端从来不是只靠 UA 表明身份**：

| 客户端 | 除 UA 之外必须带的头 | 出处 |
|---|---|---|
| Codex CLI | `originator: codex_cli_rs` | `openai/codex` → `codex-rs/login/src/auth/default_client.rs` 的 `DEFAULT_ORIGINATOR` |
| DeepSeek Harness | `x-deepseek-harness-session-id` | 官方 `deepseek-llm-api-wire-extensions` 文档的「请求标头」一节 |

于是「客户端标识」现在的语义是**一整套身份**（UA + 配套头），取值都对着源码/协议文档抄，
不是拍脑袋。DSH 档的 UA 也从早期简写的 `dsh/1.0.0 (deepseek-harness)` 换成了文档里的
`product/version (+url) dsh-profile/<profile>` 形态 —— 只有前半截反而不像真客户端。

## 作用范围

| 请求 | 是否带 |
|---|---|
| 聊天（Chat Completions / Responses） | 是 |
| 模型列表 `GET /models` | 是 |
| 测试连接、四步诊断 | 是 |
| 联网搜索的网页抓取 | 否，它有自己的浏览器 UA |
| 图片下载 | 否，与 API 准入无关 |

三条入口共用 `ApiHttp` 里的同一份实现，避免「聊天能过、测试不通」这种一半生效的状态。

## 顺带修掉的另一个坑：地址打到站点首页

站点对认不出的路径普遍回 **200 + 首页网页**（不是 404）。Base URL 少写 `/v1` 时，
以前会显示「响应格式异常」外加一屏 `<!DOCTYPE html>`。现在：

1. 看 content-type，是 `text/html` 就判断为「打到首页」；
2. 路径里还没有 `v1` / `v4` 这类版本段时，自动补 `/v1` 重发一次；
3. 两次都是网页才报 `DshError.NotApi`：说清**真正请求的 URL**和网页标题，
   不再把 HTML 丢给用户猜。

已经是版本化地址（`…/v1`、`…/api/paas/v4`）时不会补，避免拼成 `/v1/v1/chat/completions`。

## 健壮性

`OkHttp` 对 header 值是强校验：出现非 ASCII 或控制字符会抛
`IllegalArgumentException`，整条消息发不出去。自定义输入在发送前会：

- 只保留 `0x20`–`0x7E`（可见 ASCII），中文、全角、换行一并去掉；
- 截断到 256 字符；
- 清洗后为空则退回默认，不发空 UA。

## 存量兼容

`Provider.uaMode` 默认 `DEFAULT`，`userAgent` 默认空串。
老配置反序列化时没有这两个字段，落回默认值，升级后标识不会突然变化。
枚举按名字序列化，新增 `CODEX` 不影响已有存档。

## 代码位置

| 文件 | 职责 |
|---|---|
| `domain/model/Provider.kt` | `UserAgentMode`（默认 / DSH / Codex / 自定义）与两个字段 |
| `net/backend/ClientUa.kt` | 各档的 UA 与配套头、清洗、长度上限 |
| `net/backend/ApiHttp.kt` | 三条入口共用的鉴权、标识与地址容错 |
| `net/backend/OpenAiCompatBackend.kt` | 聊天、模型列表、诊断；首页检测与 `/v1` 回退 |
| `net/backend/OpenAiResponsesBackend.kt` | 同上（`/responses`） |
| `ui/screens/provider/ProviderEditScreen.kt` | 四档选择与自定义输入 |
