package com.dshwatch.domain.plugin

/** 随包文档的解析与逻辑索引。文件由 [PluginResourceStore] 按清单授权，按需读取。 */
object BundledSkill {
    /** 兼容旧清单的逻辑目录。新安装的正文保存在应用私有目录。 */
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

    /** 系统提示只放一个目录入口，标题和摘要在 read_file 请求目录时才提供。 */
    fun indexBlock(skills: List<SkillIndex>): String {
        val path = skills.firstOrNull()?.path ?: return ""
        val id = path.removePrefix("$DIR/").substringBefore('/')
        if (!PluginManifest.ID_PATTERN.matches(id)) return ""
        return "随包技能（${skills.size} 份只读文档）：如需要，用 read_file 读取目录 ${PluginResourceStore.SCHEME}$id/ 再选读正文。"
    }

    fun indexPath(pluginId: String, slug: String): String = "$DIR/$pluginId/$slug.md"

    /**
     * 单份技能的字数，用来在设置页写「带 23 份技能」之外再给个总量。
     * 索引本身很小，但用户有权知道这东西一共占了多少上下文预算。
     */
    fun totalBytes(skills: List<SkillIndex>): Int = skills.sumOf { it.bytes }

    // ---------------- 内部 ----------------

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
