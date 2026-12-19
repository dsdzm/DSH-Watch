package com.dshwatch.domain.plugin

import com.dshwatch.data.usage.UsageRepository
import com.dshwatch.data.workspace.WorkspaceStore
import com.dshwatch.domain.agent.ToolContext
import com.dshwatch.domain.agent.tools.WorkspaceTools
import com.dshwatch.domain.model.AppSettings
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PluginResourceStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val ws by lazy { WorkspaceStore(tmp.newFolder("workspace")) }
    private val notes = PluginManifest(id = "dsh-plugin-notes", name = "笔记")
    private val uri = "plugin://${notes.id}/"
    private val guide = BundledSkill.Draft("指南", "guide", "示例文档", "摘要")
    private val resources = PluginResourceStore
    private fun settings(m: PluginManifest) = AppSettings(
        importedPlugins = listOf(m), enabledPlugins = setOf(m.id), pluginsCustomized = true,
    )

    @Test fun `nested session gets authorized catalogue then read-only text on demand`() = runTest {
        val m = resources.install(ws, notes, listOf(guide)) {}
        assertThat(ws.exists(m.skills.single().path)).isFalse()
        assertThat(resources.verify(ws, m)).isEqualTo(1)
        val ctx = ToolContext(
            appContext = null, workspace = ws, usage = UsageRepository(tmp.newFolder("usage"), Json),
            profile = { error("not needed") }, settings = { settings(m) },
        ).withSession("progress/demo")
        val index = WorkspaceTools.ReadFileTool.execute(buildJsonObject { put("path", uri) }, ctx)
        assertThat(index.content).contains(uri + "guide")
        assertThat(index.content).doesNotContain(guide.body)
        val result = WorkspaceTools.ReadFileTool.execute(buildJsonObject {
            put("path", uri + "guide")
            put("offset", 2)
        }, ctx)
        assertThat(result.content).isEqualTo("文档")
        assertThat(ctx.scope(uri + "guide")).isNull()
        assertThat(ctx.scope("hello.md")).isEqualTo("progress/demo/hello.md")
        assertThat(WorkspaceTools.WriteFileTool.execute(buildJsonObject {
            put("path", uri + "guide")
            put("content", "改写")
        }, ctx).ok).isFalse()
        assertThat(resources.read(ws, settings(m), uri + "guide")).isEqualTo(guide.body)
    }

    @Test fun `policy and model conditions apply to both directory and document`() = runTest {
        val m = resources.install(ws, notes, listOf(guide)) {}
        val enabled = settings(m)
        for (s in listOf(
            enabled.copy(enabledPlugins = emptySet()),
            enabled.copy(pluginOptions = mapOf(m.id to PluginOptions(skillsEnabled = false))),
            settings(m.copy(promptOnly = true)),
            settings(m.copy(prompt = PromptPart(append = "提示", condition = Condition(model = "missing-model")))),
        )) {
            assertThat(resources.read(ws, s, uri)).isNull()
            assertThat(resources.read(ws, s, uri + "guide")).isNull()
        }
        for (suffix in listOf("..", "guide/..", "guide.md", "other", "/guide", "%2e%2e")) {
            assertThat(resources.read(ws, enabled, uri + suffix)).isNull()
        }
    }

    @Test fun `update drops stale files without affecting other plugin with same slug`() = runTest {
        val other = notes.copy(id = "dsh-plugin-other")
        val second = resources.install(ws, other, listOf(guide)) {}
        val old = resources.install(ws, notes, listOf(guide, guide.copy(slug = "faq", body = "旧内容"))) {}
        assertThat(resources.verify(ws, old)).isEqualTo(2)
        val latest = resources.install(ws, notes, listOf(guide)) {}
        assertThat(resources.verify(ws, old)).isEqualTo(1)
        assertThat(resources.verify(ws, latest)).isEqualTo(1)
        resources.uninstall(ws, latest) {}
        assertThat(resources.verify(ws, latest)).isEqualTo(0)
        assertThat(resources.verify(ws, second)).isEqualTo(1)
        assertThat(File(ws.pluginResourceRoot, notes.id).exists()).isFalse()
    }

    @Test fun `invalid second draft and failed manifest commit each preserve previous version`() = runTest {
        val old = resources.install(ws, notes, listOf(guide)) {}
        val new = guide.copy(body = "新内容")
        val failure = runCatching {
            resources.install(ws, notes, listOf(new, guide.copy(slug = "../other"))) { error("不可提交") }
        }.exceptionOrNull()
        assertThat(failure?.message).contains("2/2")
        val commitFailure = runCatching {
            resources.install(ws, notes, listOf(new)) { error("设置写入失败") }
        }.exceptionOrNull()
        assertThat(commitFailure?.message).contains("已回滚")
        assertThat(runCatching { resources.uninstall(ws, old) { error("设置未移除") } }.isFailure).isTrue()
        assertThat(resources.read(ws, settings(old), uri + "guide")).isEqualTo(guide.body)
        assertThat(File(ws.pluginResourceRoot, notes.id).list().orEmpty().toList()).containsExactly(old.skills.single().sha256)
    }

    @Test fun `same size corruption is detected and reinstall repairs it`() = runTest {
        val m = resources.install(ws, notes, listOf(guide)) {}
        File(File(ws.pluginResourceRoot, notes.id), m.skills.single().sha256).writeText("相同长度")
        assertThat(resources.verify(ws, m)).isEqualTo(0)
        assertThat(resources.read(ws, settings(m), uri + "guide")).isNull()
        resources.install(ws, notes, listOf(guide)) {}
        assertThat(resources.verify(ws, m)).isEqualTo(1)
    }

    @Test fun `incomplete update cannot silently drop a declared document`() = runTest {
        val original = resources.install(ws, notes, listOf(guide, guide.copy(slug = "faq"))) {}
        val result = runCatching { resources.install(ws, original, listOf(guide)) {} }
        assertThat(result.exceptionOrNull()?.message).contains("声明 2 份，收到 1 份")
        assertThat(resources.verify(ws, original)).isEqualTo(2)
    }

    @Test fun `legacy files are limited to owner and never follow symlinks`() = runTest {
        val path = BundledSkill.indexPath(notes.id, guide.slug)
        val doc = SkillIndex(guide.slug, guide.title, path)
        val m = notes.copy(skills = listOf(doc))
        val other = BundledSkill.indexPath("dsh-plugin-other", guide.slug)
        ws.write(other, "另一个插件")
        assertThat(resources.verify(ws, m.copy(skills = listOf(doc.copy(path = other))))).isEqualTo(0)
        val file = File(ws.rootDir(), path)
        file.parentFile!!.mkdirs()
        Files.createSymbolicLink(file.toPath(), File(ws.rootDir(), other).toPath())
        assertThat(resources.read(ws, settings(m), uri + guide.slug)).isNull()
        file.delete()
        ws.write(path, guide.body)
        assertThat(resources.read(ws, settings(m), uri + guide.slug)).isEqualTo(guide.body)
        resources.uninstall(ws, m) {}
        assertThat(ws.exists(path)).isFalse()
        assertThat(ws.read(other)).isEqualTo("另一个插件")
    }

    @Test fun `prompt only manifest discards drafts and removes prior private documents`() = runTest {
        val old = resources.install(ws, notes, listOf(guide)) {}
        val updated = resources.install(ws, notes.copy(promptOnly = true), listOf(guide)) {}
        assertThat(updated.skills).isEmpty()
        assertThat(resources.verify(ws, old)).isEqualTo(0)
    }
}
