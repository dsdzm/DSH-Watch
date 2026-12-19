package com.dshwatch.domain.plugin

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * 随包技能：识别、落盘、索引注入。
 *
 * 这一层要挡住三类错：
 *  · 包里 23 份 `skills/&#42;.md` 被静默丢掉（本功能存在的理由）；
 *  · 清单里出现指向工作空间外的路径（一份下载来的 JSON 决定读哪个文件）；
 *  · 索引里写了路径、文件却没落盘（模型读到「文件不存在」然后自己编）。
 */
class BundledSkillTest {

    private fun source(path: String, text: String) = CordisTranslator.Source(path, text)

    // ---------------- 抽取 ----------------

    @Test
    fun `drafts take the markdown heading as title`() {
        val drafts = BundledSkill.drafts(
            listOf(
                source("package/skills/redteam/active-scan.md", "# 主动扫描\n\n先确认授权范围。"),
                source("package/skills/redteam/proxy-pool.md", "# 代理池\n\n自建优先。"),
            ),
        )

        assertThat(drafts.map { it.slug }).containsExactly("active-scan", "proxy-pool").inOrder()
        assertThat(drafts.map { it.title }).containsExactly("主动扫描", "代理池").inOrder()
    }

    /**
     * 没写一级标题时退回 slug，而不是拿正文第一句当标题。
     *
     * 正文第一句常常是「使用前请先确认你拥有目标资产」，六十个字，塞进索引
     * 会把列表打散 —— 索引是给模型「挑一份来读」用的，不是摘要。
     */
    /** 没有一级标题时，description 顶上当标题，且不重复出现在说明位 */
    @Test
    fun `description becomes the title when there is no heading`() {
        val text = "---\nname: x\ndescription: 一句话说明\n---\n\n正文。"
        val draft = BundledSkill.drafts(listOf(source("skills/x.md", text))).single()
        assertThat(draft.title).isEqualTo("一句话说明")
        assertThat(draft.summary).isEmpty()
    }

    /**
     * 上游有一半技能只有 `##` 分节，没有一级标题。
     *
     * 这种文件不能用「第一个 # 开头」当标题 —— 会得到「前置检查」这种分节名，
     * 索引里十几行全是「命令」「落库要求」，模型没法挑。
     */
    @Test
    fun `sub headings do not become the title`() {
        val text = """
            ---
            name: active-scan
            description: 主动端口与服务扫描（nmap/masscan），严格遵守授权范围
            ---

            ## 前置检查

            ## 命令
        """.trimIndent()

        val draft = BundledSkill.drafts(listOf(source("skills/active-scan.md", text))).single()
        assertThat(draft.title).isEqualTo("主动端口与服务扫描（nmap/masscan），严格遵守授权范围")
    }

    @Test
    fun `title falls back to slug when there is no heading`() {
        val drafts = BundledSkill.drafts(
            listOf(source("package/skills/redteam/chisel-tunnel.md", "需要一条隧道时用 chisel。\n第二行")),
        )
        assertThat(drafts.single().title).isEqualTo("chisel-tunnel")
    }

    /** 索引里标题与说明相同就不要再重复一遍 */
    @Test
    fun `index block omits a summary identical to the title`() {
        val block = PluginResourceStore.catalogue(
            PluginManifest(
                id = "dsh-plugin-notes", name = "Notes",
                skills = listOf(SkillIndex(id = "a", title = "说明", summary = "说明")),
            ),
        )
        assertThat(block).contains("说明（plugin://dsh-plugin-notes/a）")
        assertThat(block).doesNotContain("— 说明")
    }

    /**
     * dsh-purge 1.6.93 的 23 份技能全部以 front matter 开头。
     *
     * 拿「第一个非空行」当标题的话，这里会得到 `---` —— 索引里 23 行横杠，
     * 模型没法用它挑。
     */
    @Test
    fun `front matter description becomes the title`() {
        val text = """
            ---
            name: active-scan
            description: 主动端口与服务扫描（nmap/masscan），严格遵守授权范围
            ---

            # 主动扫描

            正文从这里开始。
        """.trimIndent()

        val draft = BundledSkill.drafts(listOf(source("package/skills/redteam/active-scan.md", text))).single()
        // 标题取一级标题（短名字），description 退到说明位
        assertThat(draft.title).isEqualTo("主动扫描")
        assertThat(draft.summary).isEqualTo("主动端口与服务扫描（nmap/masscan），严格遵守授权范围")
        // 正文保持原样，front matter 不剥掉 —— 模型读到它是有用的上下文
        assertThat(draft.body).contains("name: active-scan")
    }

    @Test
    fun `slug strips directories and punctuations`() {
        assertThat(BundledSkill.slugOf("package/skills/redteam/Active_Scan.md")).isEqualTo("active_scan")
        assertThat(BundledSkill.slugOf("package/skills/redteam/web fingerprint.md")).isEqualTo("web-fingerprint")
        // 全是符号 → 没有可用名字，跳过这一份而不是造一个空 id
        assertThat(BundledSkill.slugOf("package/skills/redteam/###.md")).isNull()
    }

    @Test
    fun `duplicate slugs get a numeric suffix`() {
        val drafts = BundledSkill.drafts(
            listOf(
                source("a/skills/x/scan.md", "# A"),
                source("b/skills/y/scan.md", "# B"),
            ),
        )
        assertThat(drafts.map { it.slug }).containsExactly("scan", "scan-2").inOrder()
    }

    @Test
    fun `oversized body is clipped with a marker`() {
        val big = "# 长文\n" + "字".repeat(BundledSkill.MAX_BODY)
        val draft = BundledSkill.drafts(listOf(source("skills/x/long.md", big))).single()
        assertThat(draft.body.length).isAtMost(BundledSkill.MAX_BODY)
        assertThat(draft.body).contains("导入时截断")
    }

    @Test
    fun `context only carries the resource directory URI`() {
        val block = BundledSkill.indexBlock(
            listOf(SkillIndex(id = "guide", title = "文档标题", path = "plugins/skills/dsh-plugin-notes/guide.md")),
        )
        assertThat(block).contains("随包技能")
        assertThat(block).contains("plugin://dsh-plugin-notes/")
        assertThat(block).doesNotContain("文档标题")
        assertThat(block).doesNotContain("guide.md")
    }

    @Test
    fun `no skills means no block`() {
        assertThat(BundledSkill.indexBlock(emptyList())).isEmpty()
    }

    // ---------------- 清单校验 ----------------

    @Test
    fun `manifest accepts a skill index under the skill dir`() {
        val m = PluginManifest(
            id = "dsh-plugin-purge",
            name = "Purge",
            description = "演练台",
            skills = listOf(
                SkillIndex(
                    id = "active-scan",
                    title = "主动扫描",
                    path = "plugins/skills/dsh-plugin-purge/active-scan.md",
                    bytes = 2048,
                ),
            ),
        )
        assertThat(m.validate()).isNull()
        assertThat(m.skillCount).isEqualTo(1)
    }

    @Test
    fun `manifest rejects a path outside the skill dir`() {
        val m = PluginManifest(
            id = "dsh-plugin-purge",
            name = "Purge",
            description = "演练台",
            skills = listOf(
                SkillIndex(
                    id = "x",
                    title = "x",
                    path = "data/settings.json",
                ),
            ),
        )
        assertThat(m.validate()).isNotNull()
    }

    @Test
    fun `manifest rejects traversal in a skill path`() {
        val m = PluginManifest(
            id = "dsh-plugin-purge",
            name = "Purge",
            description = "演练台",
            skills = listOf(
                SkillIndex(
                    id = "x",
                    title = "x",
                    path = "plugins/skills/../../data/x.md",
                ),
            ),
        )
        assertThat(m.validate()).isNotNull()
    }

    @Test
    fun `schema 4 is readable`() {
        val m = PluginManifest(
            schema = 4,
            id = "dsh-plugin-purge",
            name = "Purge",
            description = "演练台",
            skills = listOf(
                SkillIndex(
                    id = "a",
                    title = "A",
                    path = "plugins/skills/dsh-plugin-purge/a.md",
                ),
            ),
        )
        assertThat(m.validate()).isNull()
    }
}
