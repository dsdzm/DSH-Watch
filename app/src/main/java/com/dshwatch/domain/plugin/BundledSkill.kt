package com.dshwatch.domain.plugin

import com.dshwatch.core.Logx
import com.dshwatch.data.workspace.WorkspaceStore

/**
 * 随包技能：插件带来的「操作手册」正文。
 *
 * ## 和预设、提示词段的区别
 *
 * | | 什么时候进上下文 | 谁决定 |
 * | --- | --- | --- |
 * | `prompt.append` | 每一轮都发 | 插件，无条件 |
 * | `presets` | 用户选中那条预设才发 | 用户 |
 * | **技能** | **模型自己按需读** | 模型 |
 *
 * dsh-purge 把红队演练拆成 23 份 `skills/redteam/&#42;.md`：扫之前要先确认范围、
 * 回连挑哪个端口、代理池怎么建。这些内容**不能**每轮都塞进系统提示 ——
 * 加起来 134 KB，等于每条消息都把整本手册发一遍；也不能做成预设，
 * 因为一次演练要用到其中七八份，而预设是单选题。
 *
 * 所以这里的做法与上游一致：正文落盘，每轮只注入一张**索引**
 * （名字 + 路径 + 一句话），模型需要哪份自己打开。代价是一次读文件，
 * 收益是上下文只多几十行。
 *
 * ## 正文为什么不进清单
 *
 * 清单整块序列化进 DataStore，且有 [PluginManifest.MAX_CHARS] 上限。
 * 23 份技能 134 KB，塞进去要么被截断、要么把上限撑到没有意义。
 * 落盘还有个好处：用户能在工作空间里直接打开看，也能自己改。
 */
object BundledSkill {

    private const val TAG = "BundledSkill"

    /** 技能正文的落盘目录（相对工作空间根）。与 [PluginLoader.DIR] 同层，便于用户找到 */
    const val DIR = "plugins/skills"

    /**
     * 用户自己放的注入正文（相对工作空间根）。
     *
     * 桌面端 DSH 的 `prompt-inject.md` 是这么工作的：一段正文每步重贴进系统提示。
     * 这里留同一条通道 —— 文件在用户自己的空间里，可见、可改、可删，
     * 而声明式插件的 `prompt.append` 只有 4000 字，装不下那种二十几 KB 的策略正文。
     */
    const val INJECT_FILE = "plugins/inject.md"

    /** 注入正文的读取上限。桌面端实测 25 KB，留三成余量 */
    const val INJECT_MAX = 40_000

    /**
     * 单份技能正文上限。
     *
     * 上游最长的一份是 `browser-automation.md`，4.3 KB。12 KB 留一倍余量；
     * 再长的「技能」多半是作者把整个 README 塞了进来，截断比全量更有用 ——
     * 模型读到一半就知道该干什么了，多出来的部分只会占上下文。
     */
    const val MAX_BODY = 12 * 1024

    /** 一份待落盘的技能。转译阶段产出，导入阶段写盘 */
    data class Draft(
        val title: String,
        val slug: String,
        val body: String,
        /** 一句话说明，索引用。取自正文的小标题或 front matter 的 `description` */
        val summary: String = "",
    )

    /**
     * 把包里读到的技能文档转成草稿。
     *
     * 只做三件事：抽标题、定 slug、截断超长正文。顺序按路径排 ——
     * tar 里的顺序取决于打包环境，而索引进提示词后模型会按顺序读，
     * 稳定的顺序能让同一份包在两次导入后表现一致。
     */
    fun drafts(sources: List<CordisTranslator.Source>): List<Draft> {
        val seen = LinkedHashMap<String, Draft>()
        for (src in sources.sortedBy { it.path }) {
            val slug = slugOf(src.path) ?: continue
            val body = clip(src.text)
            if (body.isBlank()) continue
            val unique = uniqueSlug(slug, seen.keys)
            val meta = metaOf(src.text)
            seen[unique] = Draft(
                // 没有 front matter 也没有标题时退回文件名 —— 清单校验要求 title 非空，
                // 而「一份没有标题的技能」比「导入整包失败」可接受得多
                title = meta.first.ifBlank { unique },
                slug = unique,
                body = body,
                summary = meta.second,
            )
        }
        return seen.values.toList()
    }

    /**
     * 写进工作空间，返回清单里要存的索引。
     *
     * 写失败的那一份**不进索引** —— 索引里有一条指向不存在文件的路径，
     * 模型照着读会得到「文件不存在」，然后开始自己编。少一份技能只是少一份，
     * 指向空气才是真问题。
     */
    suspend fun install(
        workspace: WorkspaceStore,
        pluginId: String,
        drafts: List<Draft>,
    ): List<SkillIndex> {
        if (drafts.isEmpty()) return emptyList()
        val out = ArrayList<SkillIndex>(drafts.size)
        for (d in drafts) {
            val path = indexPath(pluginId, d.slug)
            val entry = runCatching { workspace.write(path, d.body) }.getOrElse { t ->
                Logx.w(TAG, "技能 ${d.slug} 落盘失败，已跳过", t)
                null
            } ?: continue
            out += SkillIndex(
                id = d.slug,
                title = d.title,
                path = path,
                bytes = entry.size.toInt(),
                summary = d.summary,
            )
        }
        // 上一版导入留下的旧技能要清掉：换了包之后 slug 可能少了几个，
        // 不清就会留下「索引里没有、文件还在」的孤儿，模型找不到却占着目录。
        prune(workspace, pluginId, keep = out.map { it.id }.toSet())
        return out
    }

    /** 卸载插件时连带删掉它的技能目录 */
    suspend fun uninstall(workspace: WorkspaceStore, pluginId: String) {
        runCatching { prune(workspace, pluginId, keep = emptySet()) }
    }

    /**
     * 注入给模型的索引段。
     *
     * 三条信息缺一不可：名字（模型据此判断要不要读）、路径（怎么读）、
     * 一句话说明（正文第一行）。**不**预加载正文 —— 见类注释。
     */
    fun indexBlock(skills: List<SkillIndex>): String {
        if (skills.isEmpty()) return ""
        val lines = skills.joinToString("\n") { s ->
            val tail = s.summary.takeIf { it.isNotBlank() && it != s.title }?.let { " — $it" }.orEmpty()
            "- ${s.title}（${s.path}）$tail"
        }
        return "## 随包技能\n" +
            "下面是本插件自带的技能文档。需要时用读文件工具按路径打开，每次只读你要用的那几份，不要全部读进来。\n" +
            lines
    }

    fun indexPath(pluginId: String, slug: String): String = "$DIR/$pluginId/$slug.md"

    /**
     * 单份技能的字数，用来在设置页写「带 23 份技能」之外再给个总量。
     * 索引本身很小，但用户有权知道这东西一共占了多少上下文预算。
     */
    fun totalBytes(skills: List<SkillIndex>): Int = skills.sumOf { it.bytes }

    // ---------------- 内部 ----------------

    private suspend fun prune(workspace: WorkspaceStore, pluginId: String, keep: Set<String>) {
        val dir = "$DIR/$pluginId"
        val listed = runCatching { workspace.list(dir) }.getOrElse { return }
        for (entry in listed) {
            if (entry.isDir) continue
            val name = entry.path.substringAfterLast('/').removeSuffix(".md")
            if (name !in keep) runCatching { workspace.delete(entry.path) }
        }
    }

    /** `skills/redteam/active-scan.md` → `active-scan`。取不到就返回 null（跳过这份） */
    internal fun slugOf(path: String): String? {
        val base = path.substringAfterLast('/').removeSuffix(".md").removeSuffix(".MD")
        val slug = base.lowercase()
            .map { if (it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_') it else '-' }
            .joinToString("")
            .trim('-', '_')
            .replace(Regex("-{2,}"), "-")
            .take(40)
        return slug.ifBlank { null }
    }

    private fun uniqueSlug(slug: String, used: Set<String>): String {
        if (slug !in used) return slug
        var n = 2
        while ("$slug-$n" in used) n++
        return "$slug-$n"
    }

    /**
     * 标题与一句话说明。
     *
     * 真实形状是这样的（dsh-purge 1.6.93 的 23 份技能全部带 front matter）：
     *
     * ```
     * ---
     * name: active-scan
     * description: 主动端口与服务扫描（nmap/masscan），严格遵守授权范围
     * ---
     * ```
     *
     * 标题的顺序是：一级标题 → `description` → `name` → 文件名；
     * `description` 若没被选作标题，就留作索引里的那一句说明。
     * 上一版直接拿「第一个非空行」当标题，在这批文件上会得到 `---` ——
     * 索引里 23 行全是横杠，模型完全看不出该读哪一份。
     */
    internal fun metaOf(text: String): Pair<String, String> {
        val lines = text.lines()
        var name = ""
        var desc = ""
        var bodyStart = 0
        if (lines.firstOrNull()?.trim() == "---") {
            val end = lines.drop(1).indexOfFirst { it.trim() == "---" }
            if (end >= 0) {
                for (line in lines.subList(1, end + 1)) {
                    val at = line.indexOf(':')
                    if (at <= 0) continue
                    val key = line.substring(0, at).trim().lowercase()
                    val value = line.substring(at + 1).trim().removeSurrounding("\"")
                    when (key) {
                        "name" -> name = value
                        "description" -> desc = value
                    }
                }
                bodyStart = end + 2
            }
        }
        /*
         * 只认一级标题（`# `）。上游有一半技能文件根本不写一级标题，
         * 正文直接从 `## 前置检查` 开始 —— 把它当标题，索引里会出现
         * 「前置检查」「关联规则」这种分节名，模型完全看不出这一份讲什么。
         */
        val h1 = lines.drop(bodyStart)
            .map { it.trim() }
            .firstOrNull { it.startsWith("# ") }
            ?.removePrefix("# ")?.trim().orEmpty()

        /*
         * 标题优先用 Markdown 一级标题：它本来就是这一份技能的短名字
         * （「浏览器自动化（headless Chrome）」）。front matter 的 description
         * 是一句完整的话，当标题会在索引里排成一条长带 —— 实测 23 份里有
         * 一半被截在半句上。所以 description 退到后面当说明用。
         */
        val title = listOf(h1, desc, name)
            .firstOrNull { it.isNotBlank() }
            ?.replace('\n', ' ')
            ?.let { oneLine(it, 60) }
            .orEmpty()
        val summary = if (desc.isNotBlank() && desc != title) oneLine(desc, 60) else ""
        return title to summary
    }

    /** 兼容旧调用：只要标题 */
    internal fun titleOf(text: String, slug: String): String =
        metaOf(text).first.ifBlank { slug }

    /** 压成一行并按字符截断，截了会带省略号 —— 索引里每一行都要看得出「它没说完」 */
    private fun oneLine(text: String, max: Int): String {
        val t = text.replace('\n', ' ').trim()
        return if (t.length <= max) t else t.take(max - 1).trimEnd() + "…"
    }

    private fun clip(text: String): String {
        val t = text.trim()
        if (t.length <= MAX_BODY) return t
        return t.take(MAX_BODY - 24).trimEnd() + "\n\n（导入时截断：本份技能超长）"
    }
}
