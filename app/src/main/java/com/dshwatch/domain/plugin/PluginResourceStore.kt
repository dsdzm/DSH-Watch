package com.dshwatch.domain.plugin

import com.dshwatch.data.workspace.WorkspaceStore
import com.dshwatch.domain.model.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

/**
 * 只读插件文档。URI 只能选中已授权清单中的条目，不能直接指定磁盘路径。
 * 新文件以摘要命名，位于工作空间以外。清单持久化是版本切换点：写到一半、
 * 或提交失败时，旧清单引用的文件仍在，进程重启也不需要重建目录映射。
 */
object PluginResourceStore {
    const val SCHEME = "plugin://"
    private val mutex = Mutex()
    private val digestPattern = Regex("[0-9a-f]{64}")
    private const val MAX_BYTES = 4 * BundledSkill.MAX_BODY

    suspend fun read(workspace: WorkspaceStore, settings: AppSettings, uri: String): String? {
        if (!uri.startsWith(SCHEME)) return null
        val request = uri.removePrefix(SCHEME)
        val id = request.substringBefore('/')
        if (!PluginManifest.ID_PATTERN.matches(id) || '/' !in request) return null
        if (id !in settings.pluginsResolved(PluginRegistry.defaultEnabled())) return null
        val plugin = PluginRegistry.allFor(settings).firstOrNull { it.id == id } as? ManifestPlugin ?: return null
        val m = plugin.manifest
        if (m.isPromptOnly || settings.pluginOptions[id]?.skillsEnabled == false ||
            m.skills.isEmpty() || m.validate() != null || !plugin.applies(settings)
        ) return null
        val slug = request.substringAfter('/')
        if (slug.isEmpty()) return catalogue(m)
        val doc = m.skills.singleOrNull { it.id == slug } ?: return null
        return withContext(Dispatchers.IO) {
            mutex.withLock { load(workspace, id, doc)?.decodeToString() }
        }
    }

    internal fun catalogue(manifest: PluginManifest): String = manifest.skills.joinToString("\n") { doc ->
        val summary = doc.summary.takeIf { it.isNotBlank() && it != doc.title }?.let { " — $it" }.orEmpty()
        "- ${doc.title}（$SCHEME${manifest.id}/${doc.id}）$summary"
    }

    suspend fun verify(workspace: WorkspaceStore, m: PluginManifest): Int = withContext(Dispatchers.IO) {
        mutex.withLock { m.skills.count { load(workspace, m.id, it) != null } }
    }

    /** commit 必须等待清单实际写入完成，写入失败应抛异常。 */
    suspend fun install(
        workspace: WorkspaceStore,
        manifest: PluginManifest,
        drafts: List<BundledSkill.Draft>,
        commit: suspend (PluginManifest) -> Unit,
    ): PluginManifest = mutex.withLock {
        val id = manifest.id
        val created = mutableListOf<File>()
        var committed = false
        var stage = "校验清单"
        try {
            require(PluginManifest.ID_PATTERN.matches(id) && drafts.size <= PluginManifest.MAX_SKILLS)
            if (!manifest.isPromptOnly && drafts.isNotEmpty() && manifest.skills.isNotEmpty()) {
                require(manifest.skills.map { it.id }.sorted() == drafts.map { it.slug }.sorted()) {
                    "文档与清单不匹配，声明 ${manifest.skills.size} 份，收到 ${drafts.size} 份"
                }
            }
            val index = withContext(Dispatchers.IO) {
                when {
                    manifest.isPromptOnly -> emptyList()
                    drafts.isEmpty() -> manifest.skills.onEach {
                        stage = "校验文档 ${it.id}"
                        check(load(workspace, id, it) != null) { "缺少正文或文件已损坏，请导入完整资源包" }
                    }
                    else -> drafts.mapIndexed { i, draft ->
                        stage = "安装文档 ${i + 1}/${drafts.size}（${draft.slug}）"
                        stageDocument(workspace, id, draft, created)
                    }
                }
            }
            stage = "保存插件清单"
            val next = manifest.copy(skills = index)
            next.validate()?.let { error(it) }
            // 一旦进入提交阶段，避免弹窗销毁在保存完成后、返回前触发清理新文件。
            withContext(NonCancellable) {
                commit(next)
                committed = true
                withContext(Dispatchers.IO) { prune(workspace, id, index.map { it.sha256 }.toSet()) }
            }
            next
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (committed) throw e
            throw IOException("$stage 失败，已回滚，原版本未替换。${e.message.orEmpty()}", e)
        } finally {
            if (!committed) withContext(NonCancellable + Dispatchers.IO) { created.forEach { it.delete() } }
        }
    }

    private fun stageDocument(
        workspace: WorkspaceStore,
        id: String,
        draft: BundledSkill.Draft,
        created: MutableList<File>,
    ): SkillIndex {
        require(PluginManifest.SKILL_ID.matches(draft.slug)) { "文档标识无效" }
        require(draft.body.isNotBlank() && draft.body.length <= BundledSkill.MAX_BODY) { "正文为空或超长" }
        val bytes = draft.body.encodeToByteArray()
        val doc = SkillIndex(
            id = draft.slug, title = draft.title, summary = draft.summary,
            path = BundledSkill.indexPath(id, draft.slug), bytes = bytes.size, sha256 = sha256(bytes),
        )
        if (load(workspace, id, doc) != null) return doc
        val dir = privateDir(workspace, id)
        check(dir.isDirectory || dir.mkdirs()) { "无法创建文档目录" }
        val file = File(dir, doc.sha256)
        val tmp = File.createTempFile("doc-", ".tmp", dir)
        try {
            tmp.writeBytes(bytes)
            check(tmp.readBytes().contentEquals(bytes)) { "写入校验失败" }
            val existed = file.exists()
            check(tmp.renameTo(file)) { "无法保存文档" }
            if (!existed) created.add(file)
        } finally {
            tmp.delete()
        }
        check(load(workspace, id, doc) != null) { "正文校验失败" }
        return doc
    }

    suspend fun uninstall(workspace: WorkspaceStore, m: PluginManifest, commit: suspend () -> Unit) {
        require(PluginManifest.ID_PATTERN.matches(m.id))
        mutex.withLock {
            withContext(NonCancellable) {
                commit()
                withContext(Dispatchers.IO) {
                    prune(workspace, m.id, emptySet())
                    // 旧版目录可能混有用户文档，只清理原清单明确登记且仍匹配的普通文件。
                    for (doc in m.skills) {
                        if (doc.sha256.isEmpty() && load(workspace, m.id, doc) != null) {
                            legacyFile(workspace, m.id, doc)?.delete()
                        }
                    }
                }
            }
        }
    }

    private fun privateDir(workspace: WorkspaceStore, id: String): File {
        require(PluginManifest.ID_PATTERN.matches(id))
        val root = workspace.pluginResourceRoot
        val dir = File(root, id)
        check(!Files.isSymbolicLink(root.toPath()) && !Files.isSymbolicLink(dir.toPath()))
        return dir
    }

    private fun legacyFile(workspace: WorkspaceStore, id: String, doc: SkillIndex): File? {
        if (!PluginManifest.ID_PATTERN.matches(id) || !PluginManifest.SKILL_ID.matches(doc.id)) return null
        val file = File(workspace.rootDir().canonicalFile, BundledSkill.indexPath(id, doc.id))
        return file.takeIf { it.canonicalFile == it }
    }

    private fun load(workspace: WorkspaceStore, id: String, doc: SkillIndex): ByteArray? {
        if (doc.path != BundledSkill.indexPath(id, doc.id) || doc.bytes !in 0..MAX_BYTES) return null
        return try {
            val file = when {
                doc.sha256.isEmpty() -> legacyFile(workspace, id, doc) ?: return null
                digestPattern.matches(doc.sha256) -> File(privateDir(workspace, id), doc.sha256)
                else -> return null
            }
            if (Files.isSymbolicLink(file.toPath()) || !file.isFile || file.length() !in 1L..MAX_BYTES.toLong()) return null
            val bytes = file.readBytes()
            if ((doc.bytes != 0 || doc.sha256.isNotEmpty()) && bytes.size != doc.bytes) return null
            if (doc.sha256.isNotEmpty() && sha256(bytes) != doc.sha256) return null
            bytes
        } catch (_: IOException) {
            null
        } catch (_: IllegalStateException) {
            null
        }
    }

    /** 只操作应用私有目录中由本类创建的文件。清理可在下一次更新时重试。 */
    private fun prune(workspace: WorkspaceStore, id: String, keep: Set<String>) {
        val dir = privateDir(workspace, id)
        val files = dir.listFiles() ?: return
        for (file in files) {
            val name = file.name
            if (name !in keep && (digestPattern.matches(name) || name.startsWith("doc-") && name.endsWith(".tmp"))) {
                file.delete()
            }
        }
        if (keep.isEmpty()) dir.delete()
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}
