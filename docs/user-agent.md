# 客户端标识（User-Agent）

供应商编辑页 →「直连 API」→「客户端标识」，三档：

| 档位 | 实际发送 | 用途 |
|---|---|---|
| 默认 | 不设置，OkHttp 自带 `okhttp/4.x` | 官方端点、DeepSeek、Ollama |
| DSH | `dsh/1.0.0 (deepseek-harness)` | 只放行编程客户端的中转站 |
| 自定义 | 用户输入的可见 ASCII | 站点要求特定标识（如 `claude-cli/1.0.0`） |

## 为什么需要

部分中转站按 UA 做准入：`okhttp/x` 被判定成脚本客户端，直接 429 / 403。
这类拒绝通常只回一句泛化的错误，从聊天界面看不出是 UA 的问题 ——
本次改动的起因就是实际撞到。

DSH 指 `deepseek-ai/deepseek-harness`，它的 CLI 标识是 `dsh/`。
用 DSH 档相当于声明「我是那个编程客户端」，不涉及伪造浏览器指纹，
也不改任何其它请求头。

## 作用范围

| 请求 | 是否带 |
|---|---|
| 聊天（Chat Completions / Responses） | 是 |
| 模型列表 `GET /models` | 是 |
| 测试连接、四步诊断 | 是 |
| 联网搜索的网页抓取 | 否，它有自己的浏览器 UA |
| 图片下载 | 否，与 API 准入无关 |

## 健壮性

`OkHttp` 对 header 值是强校验：出现非 ASCII 或控制字符会抛
`IllegalArgumentException`，整条消息发不出去。自定义输入在发送前会：

- 只保留 `0x20`–`0x7E`（可见 ASCII），中文、全角、换行一并去掉；
- 截断到 256 字符；
- 清洗后为空则退回默认，不发空 UA。

## 存量兼容

`Provider.uaMode` 默认 `DEFAULT`，`userAgent` 默认空串。
老配置反序列化时没有这两个字段，落回默认值，升级后 UA 不会突然变化。

## 代码位置

| 文件 | 职责 |
|---|---|
| `domain/model/Provider.kt` | `UserAgentMode` 与两个字段 |
| `net/backend/ClientUa.kt` | 取值、清洗、长度上限 |
| `net/backend/OpenAiCompatBackend.kt` | 聊天、模型列表、诊断三处 headers |
| `net/backend/OpenAiResponsesBackend.kt` | 同上 |
| `ui/screens/provider/ProviderEditScreen.kt` | 三档选择与自定义输入 |
