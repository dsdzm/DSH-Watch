package com.dshwatch.net.qq

import com.dshwatch.core.Logx
import com.dshwatch.domain.model.QqSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * QQ Max 本机桥的 HTTP 客户端（默认 `127.0.0.1:18811`）。
 *
 * QQ Max 是装在手表上的 QQ 改版，自己持有 QQ 内核登录态；它在回环地址上暴露
 * `/ping` `/messages` `/send`。DSH 不再需要 OneBot 后端或账号密码 ——
 * 只要 QQ Max 的「QQMax 本机桥」开着、机器人处于运行状态，就能收发 QQ 消息。
 *
 * 公开方法与原来的 `OneBotClient` 保持一致，[com.dshwatch.domain.qq.QqBridge] 的
 * 轮询 / 触发逻辑不用重写。
 */
class QqMaxClient(
    private val json: Json,
) {

    @Volatile
    private var cfg: QqSettings = QqSettings()

    fun update(settings: QqSettings) {
        cfg = settings
    }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    private suspend fun get(path: String): QqResult<JsonObject> = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(cfg.normalizedBaseUrl() + path).get().build()
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val err = runCatching {
                        json.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.contentOrNull
                    }.getOrNull() ?: text.take(120)
                    return@use QqResult.Err("QQMax 返回 HTTP ${resp.code}：$err")
                }
                val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                    ?: return@use QqResult.Err("QQMax 返回的不是 JSON：${text.take(120)}")
                val ok = root["ok"]?.jsonPrimitive?.contentOrNull == "true" || root["ok"] == null
                if (!ok) {
                    return@use QqResult.Err(root["error"]?.jsonPrimitive?.contentOrNull ?: "QQMax 返回失败")
                }
                QqResult.Ok(root)
            }
        } catch (e: Exception) {
            Logx.w(TAG, "QQMax 调用失败：$path", e)
            QqResult.Err(describe(e))
        }
    }

    private suspend fun post(path: String, body: JsonObject): QqResult<JsonObject> = withContext(Dispatchers.IO) {
        try {
            val payload = json.encodeToString(JsonObject.serializer(), body)
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder().url(cfg.normalizedBaseUrl() + path).post(payload).build()
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                if (!resp.isSuccessful || root == null) {
                    return@use QqResult.Err("QQMax 返回 HTTP ${resp.code}：${text.take(120)}")
                }
                val ok = root["ok"]?.jsonPrimitive?.contentOrNull == "true" || root["ok"] == null
                if (!ok) {
                    return@use QqResult.Err(root["error"]?.jsonPrimitive?.contentOrNull ?: "QQMax 发送失败")
                }
                QqResult.Ok(root)
            }
        } catch (e: Exception) {
            Logx.w(TAG, "QQMax 发送失败：$path", e)
            QqResult.Err(describe(e))
        }
    }

    private fun describe(e: Exception): String = when (e) {
        is java.net.ConnectException ->
            "连不上 QQMax（${cfg.normalizedBaseUrl()}）—— QQ Max 未运行或本机桥未开启"
        is java.net.SocketTimeoutException -> "QQMax（${cfg.normalizedBaseUrl()}）响应超时"
        is java.net.UnknownHostException -> "地址解析不了：${cfg.normalizedBaseUrl()}"
        else -> "${e.javaClass.simpleName}: ${e.message.orEmpty()}"
    }

    // ---------------- 账号 ----------------

    suspend fun loginInfo(): QqResult<QqLogin> = when (val r = get("/ping")) {
        is QqResult.Err -> r
        is QqResult.Ok -> {
            val o = r.value
            val uin = (o["uin"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val uid = (o["uid"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            QqResult.Ok(QqLogin(userId = uin.ifBlank { uid }, nickname = "QQMax"))
        }
    }

    // ---------------- 消息 ----------------

    suspend fun friendHistory(userId: String, count: Int): QqResult<List<QqMessage>> =
        history("private", userId, count)

    suspend fun groupHistory(groupId: String, count: Int): QqResult<List<QqMessage>> =
        history("group", groupId, count)

    private suspend fun history(type: String, peer: String, count: Int): QqResult<List<QqMessage>> {
        val enc = java.net.URLEncoder.encode(peer, "UTF-8")
        val path = "/messages?type=$type&peer=$enc&after=0&limit=${count.coerceIn(1, 100)}"
        return when (val r = get(path)) {
            is QqResult.Err -> r
            is QqResult.Ok -> {
                val out = ArrayList<QqMessage>()
                val arr = r.value["messages"] as? JsonArray ?: JsonArray(emptyList())
                arr.forEach { el ->
                    val o = runCatching { el.jsonObject }.getOrNull() ?: return@forEach
                    val id = o["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (id.isBlank() || id == "0") return@forEach
                    val text = o["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val segs = ArrayList<QqSegment>()
                    if (text.isNotBlank()) segs.add(QqSegment(type = "text", text = text))
                    (o["images"] as? JsonArray)?.forEach { img ->
                        val u = runCatching { img.jsonPrimitive.contentOrNull }.getOrNull().orEmpty()
                        if (u.isNotBlank()) segs.add(QqSegment(type = "image", url = u))
                    }
                    if (segs.isEmpty()) return@forEach
                    out.add(
                        QqMessage(
                            id = id,
                            peerId = o["peer"]?.jsonPrimitive?.contentOrNull?.ifBlank { peer } ?: peer,
                            isGroup = type == "group",
                            senderId = o["senderId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            senderName = o["senderName"]?.jsonPrimitive?.contentOrNull?.ifBlank { "QQ" } ?: "QQ",
                            timeSec = (o["time"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L) / 1000L,
                            segments = segs,
                        )
                    )
                }
                QqResult.Ok(out)
            }
        }
    }

    suspend fun sendPrivate(userId: String, segments: List<QqSegment>): QqResult<String> =
        send("private", userId, segments)

    suspend fun sendGroup(groupId: String, segments: List<QqSegment>): QqResult<String> =
        send("group", groupId, segments)

    private suspend fun send(type: String, peer: String, segments: List<QqSegment>): QqResult<String> {
        val text = segments.filter { it.type == "text" }.joinToString("") { it.text }.trim()
        if (text.isBlank()) return QqResult.Err("回复内容为空")
        val body = buildJsonObject {
            put("type", type)
            put("peer", peer)
            put("text", text)
        }
        return when (val r = post("/send", body)) {
            is QqResult.Err -> r
            is QqResult.Ok -> QqResult.Ok("sent")
        }
    }

    private companion object {
        const val TAG = "QqMaxClient"
    }
}
