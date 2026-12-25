package com.dshwatch.data.store

import com.dshwatch.core.Ids
import com.dshwatch.core.Logx
import com.dshwatch.domain.model.ChatMessage
import com.dshwatch.domain.model.Conversation
import com.dshwatch.domain.model.MessageStatus
import com.dshwatch.domain.model.Role
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File

@Serializable
data class StoredConversation(
    val meta: Conversation,
    val messages: List<ChatMessage> = emptyList(),
)

/**
 * 会话持久化。
 *
 * 选型说明：手表上不引入 Room（注解处理器 + 生成的 DAO 会让 APK 与构建时间都变重），
 * 改用「一个会话一个 JSON 文件 + 一个 index.json」的极简方案：
 *  - 列表页只读 index.json（几十 KB，一次读入内存缓存）；
 *  - 打开某个会话才读它的完整消息；
 *  - 写入走 临时文件 + rename，避免掉电/被杀进程时写坏文件。
 */
class ConversationStore(
    private val dir: File,
    private val json: Json,
    /** 可注入：单测里换成 TestDispatcher，保证断言时机确定 */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    private val indexFile = File(dir, "index.json")
    val tasks = com.dshwatch.domain.agent.TaskStore(File(dir, ".agent-tasks"), json, io)
    private fun tail(id: String) = File(dir, "$id.tail")
    private val mutex = Mutex()

    /** 可选关联的工作空间存储：标题变更或迁移时同步重命名 `progress/<标题>` 目录。 */
    @Volatile
    var workspace: com.dshwatch.data.workspace.WorkspaceStore? = null

    private var indexCache: MutableList<Conversation>? = null

    init {
        if (!dir.exists()) dir.mkdirs()
    }

    /**
     * 会话列表。
     *
     * ⚠️ 这里会**过滤掉一条消息都没有的会话**。
     * 旧版本每点一次「新建对话」就立刻落盘一条空会话，用户连着点几下，
     * 列表里就堆满了一串同名的「新对话」，还全都点不出内容 ——
     * 列表就不再是「聊过什么」的记录，而是「点过几次加号」的记录。
     *
     * 配合 [ChatEngine.startNew] 的延迟落盘：真正的会话在第一条消息写入时才进列表。
     * 这里再兜一层，是为了让**升级前就已经存在的空会话**也不再显示。
     */
    suspend fun index(): List<Conversation> = withContext(io) {
        mutex.withLock { readIndexLocked().filter { it.messageCount > 0 }.toList() }
    }

    /**
     * 某个角色卡（或写作设定）下最近一次真正聊过的会话。
     *
     * 「开始对话 / 继续写」现在走这里：有就直接续上，没有才新建。
     *
     * 之前这两个按钮每次都 `startNew` —— 用户聊了三天的角色，第二天点「开始对话」
     * 得到的是一个空会话，之前的内容只能自己去历史列表里翻。
     * 卡 id 为空（编程场景）时返回 null，行为不变。
     */
    suspend fun latestFor(scene: String, roleCardId: String): Conversation? = withContext(io) {
        if (roleCardId.isBlank()) return@withContext null
        mutex.withLock {
            readIndexLocked()
                .asSequence()
                .filter {
                    it.messageCount > 0 &&
                        it.scene == com.dshwatch.domain.roleplay.Scenes.of(scene) &&
                        it.roleCardId == roleCardId
                }
                .maxByOrNull { it.updatedAt }
        }
    }

    /** 某个角色卡下的全部会话，按更新时间倒序（历史记录页用） */
    suspend fun listFor(scene: String, roleCardId: String): List<Conversation> = withContext(io) {
        mutex.withLock {
            readIndexLocked()
                .filter {
                    it.messageCount > 0 &&
                        it.scene == com.dshwatch.domain.roleplay.Scenes.of(scene) &&
                        (roleCardId.isBlank() || it.roleCardId == roleCardId)
                }
                .sortedWith(
                    compareByDescending<Conversation> { it.pinned }
                        .thenByDescending { it.updatedAt },
                )
        }
    }


    /**
     * 物理清掉没有任何消息的空会话（连同它的 json 文件）。
     * 在 App 启动时调用一次，把升级前堆积的空会话清干净。
     *
     * @return 清理掉的条数
     */
    suspend fun pruneEmpty(): Int = withContext(io) {
        mutex.withLock {
            val idx = readIndexLocked()
            val empties = idx.filter { it.messageCount <= 0 }
            if (empties.isEmpty()) return@withLock 0
            empties.forEach { runCatching { file(it.id).delete() } }
            idx.removeAll { it.messageCount <= 0 }
            writeIndexLocked(idx)
            empties.size
        }
    }

    suspend fun load(id: String): StoredConversation? = withContext(io) {
        mutex.withLock {
            val f = file(id)
            if (!f.exists()) return@withLock null
            runCatching { readConversation(f) }
                .getOrElse {
                    Logx.e("ConvStore", "会话 $id 解析失败", it)
                    null
                }
        }
    }

    // 工具轮只更新最后一条消息。下次整轮保存合并到主文件，导出和冷启动共用同一读入口。
    suspend fun saveToolTail(id: String, message: ChatMessage) = withContext(io) {
        mutex.withLock {
            check(file(id).exists() && writeAtomic(tail(id)) {
                it.writeText(json.encodeToString(ChatMessage.serializer(), message))
            }) { "工具结果保存失败" }
        }
    }

    suspend fun save(conv: StoredConversation): Unit = withContext(io) {
        mutex.withLock {
            val meta = conv.meta.copy(
                messageCount = conv.messages.size,
                updatedAt = if (conv.meta.updatedAt == 0L) System.currentTimeMillis() else conv.meta.updatedAt,
            )
            // 窗口限制只用于渲染和模型上下文。导出会重新读盘，必须保存完整历史。
            check(writeConversation(file(meta.id), conv.copy(meta = meta))) { "会话保存失败" }
            val idx = readIndexLocked()
            val pos = idx.indexOfFirst { it.id == meta.id }
            if (pos >= 0) idx[pos] = meta else idx.add(meta)
            writeIndexLocked(idx)
        }
    }

    suspend fun create(conversation: Conversation): Unit = withContext(io) {
        mutex.withLock {
            val idx = readIndexLocked()
            idx.add(0, conversation)
            writeIndexLocked(idx)
        }
    }

    suspend fun rename(id: String, title: String): Unit = withContext(io) {
        var movePair: Pair<String, String>? = null
        mutex.withLock {
            val idx = readIndexLocked()
            val pos = idx.indexOfFirst { it.id == id }
            if (pos < 0) return@withLock
            val current = idx[pos]
            val newWorkDir = if (current.workDir.startsWith("$WORKSPACE_ROOT_DIR/")) {
                resolveUniqueWorkDirLocked(id, title, idx)
            } else {
                current.workDir
            }
            if (newWorkDir != current.workDir && current.workDir.startsWith("$WORKSPACE_ROOT_DIR/")) {
                movePair = current.workDir to newWorkDir
            }
            val updated = current.copy(
                title = title,
                workDir = newWorkDir,
                updatedAt = System.currentTimeMillis(),
            )
            idx[pos] = updated
            writeIndexLocked(idx)
            val stored = file(id)
            if (stored.exists()) {
                runCatching {
                    val sc = readConversation(stored)
                    writeConversation(
                        stored,
                        sc.copy(meta = sc.meta.copy(title = title, workDir = newWorkDir)),
                    )
                }
            }
        }
        val (oldDir, newDir) = movePair ?: return@withContext
        workspace?.let { ws ->
            if (ws.exists(oldDir) && !ws.exists(newDir)) {
                ws.move(oldDir, newDir)
            }
        }
    }

    /** 为会话计算不与现有会话冲突的 `progress/<标题>` 工作目录。 */
    suspend fun resolveUniqueWorkDir(id: String, title: String): String = withContext(io) {
        mutex.withLock {
            resolveUniqueWorkDirLocked(id, title, readIndexLocked())
        }
    }

    /**
     * 将存量会话的默认工作目录（如旧版 `progress/<id前6位>`）按当前对话标题迁移。
     */
    suspend fun migrateWorkDirsToTitles(ws: com.dshwatch.data.workspace.WorkspaceStore): Int = withContext(io) {
        val pendingMoves = mutableListOf<Pair<String, String>>()
        val updatedCount = mutex.withLock {
            val idx = readIndexLocked()
            var changed = 0
            for (i in idx.indices) {
                val conv = idx[i]
                if (!conv.workDir.startsWith("$WORKSPACE_ROOT_DIR/")) continue
                val target = resolveUniqueWorkDirLocked(conv.id, conv.title, idx)
                if (target == conv.workDir) continue
                pendingMoves.add(conv.workDir to target)
                val updated = conv.copy(workDir = target)
                idx[i] = updated
                val stored = file(conv.id)
                if (stored.exists()) {
                    runCatching {
                        val sc = readConversation(stored)
                        writeConversation(stored, sc.copy(meta = sc.meta.copy(workDir = target)))
                    }
                }
                changed++
            }
            if (changed > 0) writeIndexLocked(idx)
            changed
        }
        for ((oldDir, newDir) in pendingMoves) {
            if (ws.exists(oldDir) && !ws.exists(newDir)) {
                ws.move(oldDir, newDir)
            }
        }
        updatedCount
    }

    /** 改会话的元信息（标题除外，标题走 rename）。主要用于切换工作目录。 */
    suspend fun updateMeta(id: String, transform: (Conversation) -> Conversation): Unit =
        withContext(io) {
            mutex.withLock {
                val idx = readIndexLocked()
                val pos = idx.indexOfFirst { it.id == id }
                if (pos < 0) return@withLock
                val updated = transform(idx[pos])
                idx[pos] = updated
                writeIndexLocked(idx)
                val stored = file(id)
                if (stored.exists()) {
                    runCatching {
                        val sc = readConversation(stored)
                        writeConversation(stored, sc.copy(meta = updated.copy(messageCount = sc.messages.size)))
                    }.onFailure { Logx.e("ConvStore", "更新会话 $id 元信息失败", it) }
                }
            }
        }

    /** 列出某个目录下的子目录名（用于「选择文件位置」时给候选） */
    suspend fun listSubDirs(parent: String): List<String> = withContext(io) {
        mutex.withLock {
            val base = if (parent.isBlank()) dir else File(dir, parent)
            base.listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith(".") }
                ?.map { it.name }
                ?.sorted()
                .orEmpty()
        }
    }

    suspend fun setPinned(id: String, pinned: Boolean): Unit = withContext(io) {
        mutex.withLock {
            val idx = readIndexLocked()
            val pos = idx.indexOfFirst { it.id == id }
            if (pos < 0) return@withLock
            idx[pos] = idx[pos].copy(pinned = pinned)
            writeIndexLocked(idx)
        }
    }

    suspend fun delete(id: String): Unit = withContext(io) {
        tasks.removeConversation(id)
        mutex.withLock {
            val idx = readIndexLocked()
            idx.removeAll { it.id == id }
            writeIndexLocked(idx)
            file(id).delete()
            tail(id).delete()
        }
    }

    suspend fun clearAll(): Unit = withContext(io) {
        tasks.clear()
        mutex.withLock {
            dir.listFiles()?.forEach { it.delete() }
            indexCache = mutableListOf()
        }
    }

    // ---------------- 内部 ----------------

    private fun resolveUniqueWorkDirLocked(
        id: String,
        title: String,
        idx: List<Conversation>,
    ): String {
        val base = defaultWorkDir(id, title)
        val hasConflict = idx.any { it.id != id && it.workDir.equals(base, ignoreCase = true) }
        if (!hasConflict) return base
        val suffix = id.take(4).ifBlank { "1" }
        var candidate = "$base-$suffix"
        var n = 2
        while (idx.any { it.id != id && it.workDir.equals(candidate, ignoreCase = true) }) {
            candidate = "$base-$suffix-$n"
            n++
        }
        return candidate
    }

    private fun file(id: String) = File(dir, "$id.json")

    private fun readIndexLocked(): MutableList<Conversation> {
        indexCache?.let { return it }
        val loaded = if (indexFile.exists()) {
            runCatching { json.decodeFromString(ListSerializerConversation, indexFile.readText()) }
                .getOrElse {
                    Logx.e("ConvStore", "index 解析失败，重建空索引", it)
                    mutableListOf()
                }
        } else {
            mutableListOf()
        }
        indexCache = loaded.toMutableList()
        return indexCache!!
    }

    private fun writeIndexLocked(list: List<Conversation>) {
        // 置顶的排前面，其余按 updatedAt 倒序
        val sorted = list.sortedWith(
            compareByDescending<Conversation> { it.pinned }
                .thenByDescending { it.updatedAt }
        )
        indexCache = sorted.toMutableList()
        writeAtomic(indexFile) { it.writeText(json.encodeToString(ListSerializerConversation, sorted)) }
    }

    // 流式读写，避免长会话在手表上同时持有完整 JSON 字符串和消息对象。
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    private fun readConversation(file: File): StoredConversation {
        val stored = file.inputStream().buffered().use { json.decodeFromStream(StoredConversation.serializer(), it) }
        val patch = tail(stored.meta.id)
        val last = stored.messages.lastOrNull() ?: return stored
        if (!patch.exists() || last.toolCalls.isEmpty()) return stored
        val updated = json.decodeFromString(ChatMessage.serializer(), patch.readText())
        if (last.id != updated.id || last.toolCalls.map { it.id } != updated.toolCalls.map { it.id }) return stored
        return stored.copy(messages = stored.messages.toMutableList().apply { this[lastIndex] = updated })
    }

    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    private fun writeConversation(file: File, conversation: StoredConversation) = writeAtomic(file) { tmp ->
        tmp.outputStream().buffered().use {
            json.encodeToStream(StoredConversation.serializer(), conversation, it)
        }
    }.also { if (it) tail(conversation.meta.id).delete() }

    private fun writeAtomic(target: File, write: (File) -> Unit): Boolean =
        runCatching {
            val tmp = File(target.parentFile, target.name + ".tmp")
            write(tmp)
            // 某些外置存储（FUSE）上 renameTo 不能覆盖已存在的目标，先删再换。
            if (!tmp.renameTo(target)) {
                target.delete()
                check(tmp.renameTo(target)) { "替换 ${target.name} 失败" }
            }
        }.onFailure { Logx.e("ConvStore", "写入 ${target.name} 失败", it) }.isSuccess

    companion object {
        private val ListSerializerConversation =
            kotlinx.serialization.builtins.ListSerializer(Conversation.serializer())

        /** 会话工作目录的上级目录名 */
        const val WORKSPACE_ROOT_DIR = "progress"

        private val UNSAFE_DIR_CHARS = Regex("[/\\\\:*?\"<>|\\p{Cntrl}]+")
        private val MULTI_SPACES = Regex("\\s+")

        /** 将对话标题清洗为安全、简洁的目录名。 */
        fun sanitizeWorkDirName(title: String): String {
            val cleaned = title.trim()
                .replace(UNSAFE_DIR_CHARS, "_")
                .replace(MULTI_SPACES, " ")
                .trim(' ', '.', '_')
                .take(40)
                .trim(' ', '.', '_')
            return if (cleaned == "." || cleaned == "..") "" else cleaned
        }

        /**
         * 新会话的默认工作目录：`progress/<对话标题>`（标题为空或全非法字符时回退 `<id 前 6 位>`）。
         */
        fun defaultWorkDir(id: String, title: String = ""): String {
            val clean = sanitizeWorkDirName(title)
            val folder = clean.ifBlank { id.take(6).ifBlank { "chat" } }
            return "$WORKSPACE_ROOT_DIR/$folder"
        }

        fun newConversation(
            providerId: String,
            model: String,
            presetId: String,
            title: String = "新对话",
            remoteSessionId: String = "",
        ): Conversation {
            val now = System.currentTimeMillis()
            val id = Ids.new()
            return Conversation(
                id = id,
                title = title,
                createdAt = now,
                updatedAt = now,
                providerId = providerId,
                model = model,
                presetId = presetId,
                workDir = defaultWorkDir(id, title),
                remoteSessionId = remoteSessionId,
            )
        }

        fun newMessage(
            role: Role,
            content: String,
            status: MessageStatus = MessageStatus.DONE,
            model: String = "",
            providerId: String = "",
            parentId: String = "",
            media: List<com.dshwatch.domain.model.MediaRef> = emptyList(),
            attachments: List<com.dshwatch.domain.model.Attachment> = emptyList(),
        ): ChatMessage = ChatMessage(
            id = Ids.new(),
            role = role,
            content = content,
            createdAt = System.currentTimeMillis(),
            status = status,
            model = model,
            providerId = providerId,
            parentId = parentId,
            media = media,
            attachments = attachments,
        )
    }
}
