# Responses API 支持

供应商编辑页 →「接口协议」二选一：

| 选项 | 端点 | 适用 |
|---|---|---|
| Chat Completions（默认） | `POST {base}/chat/completions` | DeepSeek、各类中转、Ollama、vLLM |
| Responses | `POST {base}/responses` | OpenAI 官方新接口、Codex 系模型 |

同一个供应商、同一份 Key，切协议不需要重填任何东西。`{base}` 仍写到 `/v1` 为止。

## 为什么做成开关而不是自动探测

两条协议的请求体与流式事件**没有一处相同**：`messages` vs `input`、
`tool_calls` 数组 vs 独立的 `function_call` item、`choices[0].delta` vs
`response.output_text.delta`。探测意味着先把请求发错一次，再根据 400 猜，
对按次计费的服务是白花钱；而且「端点存在但模型不支持」与「端点不存在」
在 404 上无法区分。让用户明确选一次，比每次请求都猜便宜。

默认 `CHAT`：老配置反序列化时没有这个字段，必须落回覆盖面最广的那条。

## 已实现

| 能力 | 实现方式 |
|---|---|
| 系统提示 | 顶层 `instructions`，不再塞进 `input` |
| 多轮历史 | 扁平 item 数组：`message` / `function_call` / `function_call_output` |
| 函数工具 | 声明摊平（`name` 直接在 `type:function` 上）；结果按 `call_id` 回传 |
| 流式工具组装 | `output_item.added` 建 item，`function_call_arguments.delta` 追加，`output_item.done` 兜底 |
| 图片输入 | `input_image` + data URL，仅当供应商开了 `visionInput` |
| 思维链 | `reasoning.summary=auto`，解析 `reasoning_summary_text.delta` |
| 用量 | `input_tokens` / `output_tokens` / `input_tokens_details.cached_tokens` |
| 非流式 | `output[]` 一次解析，`incomplete_details` 映射成 `length` |
| 取消 | 协程取消 → `Call.cancel()`，与 Chat Completions 同一条路径 |
| 测试连接 / 诊断 | 配置 → 模型列表 → 非流式 → 流式，四步分别报结果 |

### 针对推理模型的特殊处理

`o1` / `o3` / `o4` / `gpt-5` / `codex` 前缀的模型：

- 不下发 `temperature` 与 `top_p`（它们只接受默认值）；
- 即使「跟随模型」也带上 `reasoning.summary=auto`，否则思考过程是空的。

判断按前缀，宁可漏判也不误判：漏判只是多一次 400 降级重试，误判会让
普通模型失去温度调节。

### 400 降级重试

服务端报 `Unsupported parameter: 'temperature' …` 这类「能力差异」时，
去掉对应字段重发一次（最多 3 次），字段顺序：`temperature` → `top_p` →
`reasoning` → `stream`。只认带 `support` / `unsupported` 字样的报错 ——
`temperature must be between 0 and 2` 属于真的参数非法，去掉等于掩盖问题。

## 故意不做

| 项 | 原因 |
|---|---|
| `store: true` / `previous_response_id` | 手表上是私人对话，不把上下文留在服务端；跨轮历史由本地 `messages` 维护 |
| 服务端内置工具（`web_search` / `file_search` / `code_interpreter`） | App 已有自己的 `web_search` 与文件工具，两套并存会让「到底谁执行的」变得不可解释 |
| `background: true` | 手表场景没有「稍后回来取结果」的界面 |
| `text.format` 结构化输出 | 现有解析链路按纯文本消费，加 schema 没有落点 |

## 排错

| 现象 | 原因 | 处理 |
|---|---|---|
| 404 | 地址没有 `/responses`（多数中转只有 chat） | 切回 Chat Completions，或换官方端点 |
| 400 提到 `max_output_tokens` | 额度给太小 | 调大「最大输出」 |
| 一直没有正文 | 模型只输出推理 | 看思维链面板；或在请求里已带 `summary=auto` 时确认网关是否透传该事件 |
| 工具参数是两段 JSON 拼在一起 | 网关在 delta 与 done 里各给一份完整参数 | 已处理：收到过 delta 就不再补 done 的全文 |

## 代码位置

| 文件 | 职责 |
|---|---|
| `domain/model/Provider.kt` | `WireApi` 枚举与 `Provider.wireApi` |
| `net/backend/OpenAiResponsesBackend.kt` | 请求组装、流式状态机、诊断 |
| `net/backend/BackendRegistry.kt` | 按 `Provider` 路由（`of(provider)`） |
| `ui/screens/provider/ProviderEditScreen.kt` | 协议选择 |
| `test/.../OpenAiResponsesBackendTest.kt` | 25 条纯函数 + 3 条 MockWebServer 端到端 |
