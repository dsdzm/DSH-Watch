package com.dshwatch.domain.agent

import android.content.Context
import com.dshwatch.core.AppContainer
import com.dshwatch.core.Logx
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * DSH 的本机工具 HTTP 服务（127.0.0.1:18812），给 QQ Max 的机器人调用。
 *
 * QQ Max 的模型在聊天时输出 `[工具:web_search 关键词]` / `[工具:bili_search 关键词]`，
 * 由它转到这里执行 DSH 里的联网搜索、B 站查询等**只读/查信息**工具，再把文本结果
 * 喂回模型。刻意只放白名单里的工具，不暴露文件写入、脚本、设备操控、发评论/私信等能力。
 */
object LocalToolServer {

    private const val PORT = 18812
    private const val TAG = "ToolServer"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }

    /** 只开放只读/联网查信息类工具；写操作、设备操控、脚本、文件系统一律不开放。 */
    private val ALLOWED = setOf(
        "web_search",
        "http_fetch",
        "get_datetime",
        "calculate",
        "get_device_info",
        "bili_status",
        "bili_search",
        "bili_video",
        "bili_subtitle",
        "bili_comments",
        "bili_inbox",
        "bili_thread",
        "bili_fav_folders",
        "bili_fav_list",
    )

    @Volatile
    private var appContext: Context? = null
    private var server: ServerSocket? = null
    private var thread: Thread? = null
    @Volatile
    private var running = false

    @Synchronized
    fun start(context: Context) {
        appContext = context.applicationContext
        if (running) return
        runCatching {
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT), 16)
            server = ss
            running = true
            thread = Thread {
                while (running) {
                    val socket = runCatching { ss.accept() }.getOrNull() ?: continue
                    Thread { handle(socket) }.apply {
                        isDaemon = true
                        name = "dsh-tool-conn"
                    }.start()
                }
            }.apply {
                isDaemon = true
                name = "dsh-tool-server"
            }.also { it.start() }
            Logx.i(TAG, "DSH 本机工具服务已启动 127.0.0.1:$PORT")
        }.onFailure {
            running = false
            Logx.w(TAG, "启动本机工具服务失败", it)
        }
    }

    @Synchronized
    fun stop() {
        running = false
        runCatching { server?.close() }
        server = null
        thread = null
    }

    fun isRunning(): Boolean = running

    private fun handle(socket: Socket) {
        socket.use { s ->
            runCatching {
                s.soTimeout = 15_000
                val input = BufferedInputStream(s.getInputStream())
                val out = s.getOutputStream()
                val requestLine = readLine(input) ?: return
                val parts = requestLine.split(' ')
                if (parts.size < 2) {
                    respond(out, 400, "{\"ok\":false,\"error\":\"bad request\"}")
                    return
                }
                val method = parts[0].uppercase()
                val target = parts[1]
                val path = target.substringBefore('?')
                var contentLength = 0
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0 && line.substring(0, idx).trim().equals("content-length", true)) {
                        contentLength = line.substring(idx + 1).trim().toIntOrNull() ?: 0
                    }
                }
                val body = if (contentLength > 0) {
                    val buf = ByteArray(contentLength.coerceAtMost(2_000_000))
                    var read = 0
                    while (read < buf.size) {
                        val n = input.read(buf, read, buf.size - read)
                        if (n <= 0) break
                        read += n
                    }
                    String(buf, 0, read, Charsets.UTF_8)
                } else ""

                when {
                    path == "/ping" && method == "GET" -> respond(
                        out, 200,
                        buildJsonObject {
                            put("ok", true)
                            put("app", "dsh")
                            put("tools", buildJsonArray { ALLOWED.forEach { add(JsonPrimitive(it)) } })
                        }.toString(),
                    )
                    path == "/tools" && method == "GET" -> handleTools(out)
                    path == "/tool" && method == "POST" -> handleTool(out, body)
                    else -> respond(out, 404, "{\"ok\":false,\"error\":\"not found\"}")
                }
            }.onFailure { Logx.w(TAG, "连接处理失败", it) }
        }
    }

    private fun container(): AppContainer? =
        appContext?.let { runCatching { AppContainer.of(it) }.getOrNull() }

    private fun handleTools(out: OutputStream) {
        val reg = container()?.toolRegistry?.value
        if (reg == null) {
            respond(out, 503, "{\"ok\":false,\"error\":\"DSH 未就绪\"}")
            return
        }
        val arr = buildJsonArray {
            reg.tools.filter { it.name in ALLOWED }.forEach { t ->
                add(
                    buildJsonObject {
                        put("name", t.name)
                        put("description", t.description)
                        put("parameters", t.parameters)
                    }
                )
            }
        }
        respond(out, 200, buildJsonObject {
            put("ok", true)
            put("tools", arr)
        }.toString())
    }

    private fun handleTool(out: OutputStream, body: String) {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
        if (root == null) {
            respond(out, 400, "{\"ok\":false,\"error\":\"bad json\"}")
            return
        }
        val name = root["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (name !in ALLOWED) {
            respond(
                out, 403,
                buildJsonObject {
                    put("ok", false)
                    put("error", "工具不可用或不在白名单：$name")
                }.toString(),
            )
            return
        }
        val c = container()
        val reg = c?.toolRegistry?.value
        if (c == null || reg == null) {
            respond(out, 503, "{\"ok\":false,\"error\":\"DSH 未就绪\"}")
            return
        }
        val tool = reg.get(name)
        if (tool == null) {
            respond(
                out, 200,
                buildJsonObject {
                    put("ok", false)
                    put("error", "工具 $name 在当前设置下不可用（例如未开启 B 站或未填 Cookie/搜索 Key）")
                }.toString(),
            )
            return
        }
        val argText = root["arg"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        val argsObj = root["args"] as? JsonObject ?: buildArgs(tool, argText)
        val result = runCatching {
            runBlocking {
                tool.execute(argsObj, reg.toolContext.withSession("qqmax"))
            }
        }
        val res = result.getOrNull()
        val resp = buildJsonObject {
            if (res != null) {
                put("ok", res.ok)
                put("content", res.content)
            } else {
                put("ok", false)
                put("error", result.exceptionOrNull()?.message ?: "工具执行失败")
                put("content", "工具执行失败：${result.exceptionOrNull()?.message ?: "未知错误"}")
            }
        }
        respond(out, 200, resp.toString())
    }

    /** 模型只给了一段裸参数时，按工具名或 schema 必填字段把它填进去。 */
    private fun buildArgs(tool: AgentTool, arg: String): JsonObject {
        val trimmed = arg.trim()
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()?.let { return it }
        }
        val params = tool.parameters
        val props = params["properties"] as? JsonObject
        val required = (params["required"] as? JsonArray)
            ?.mapNotNull { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
            .orEmpty()

        fun typeOf(key: String): String? =
            (props?.get(key) as? JsonObject)?.get("type")?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }

        val out = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
        fun putValue(key: String, value: String) {
            out[key] = when (typeOf(key)) {
                "integer" -> value.toIntOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(value)
                "number" -> value.toDoubleOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(value)
                "object" -> runCatching { json.parseToJsonElement(value).jsonObject }.getOrNull() ?: JsonPrimitive(value)
                "array" -> runCatching { json.parseToJsonElement(value) }.getOrNull() ?: JsonPrimitive(value)
                else -> JsonPrimitive(value)
            }
        }

        val wholeValueKeys = setOf("query", "url") // 这些字段本身可以含空格，整段给
        val firstTokenKeys = setOf("keyword", "bvid") // 这些取第一个词即可
        if (trimmed.isEmpty()) {
            // 无参工具（如 bili_inbox / 时间）
        } else if (required.isEmpty()) {
            val key = props?.keys?.firstOrNull() ?: "input"
            putValue(key, trimmed)
        } else if (required.size == 1 && required[0] in wholeValueKeys) {
            putValue(required[0], trimmed)
        } else if (required.size == 1 && required[0] in firstTokenKeys) {
            putValue(required[0], trimmed.split(Regex("\\s+")).firstOrNull().orEmpty())
        } else {
            val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }
            required.forEachIndexed { i, key ->
                val tok = tokens.getOrNull(i) ?: return@forEachIndexed
                putValue(key, tok)
            }
            if (out.isEmpty()) {
                val key = required.firstOrNull() ?: props?.keys?.firstOrNull()
                if (key != null) putValue(key, trimmed)
            }
        }
        // 数字型可选参数给一个保守默认值（模型在 QQ 里通常只写关键词）
        if (props?.containsKey("num") == true && "num" !in out) out["num"] = JsonPrimitive(5)
        return JsonObject(out)
    }

    private fun respond(out: OutputStream, code: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = when (code) {
            200 -> "OK"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            503 -> "Service Unavailable"
            else -> "Error"
        }
        val head = "HTTP/1.1 $code $reason\r\nContent-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        var any = false
        while (true) {
            val c = input.read()
            if (c < 0) return if (any) sb.toString() else null
            any = true
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 16_384) return sb.toString()
            sb.append(c.toChar())
        }
    }
}
