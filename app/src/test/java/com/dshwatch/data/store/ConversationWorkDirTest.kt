package com.dshwatch.data.store

import com.dshwatch.data.workspace.WorkspaceStore
import com.dshwatch.domain.model.Role
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationWorkDirTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `newConversation names workDir after sanitized title`() {
        val conv = ConversationStore.newConversation(
            providerId = "p",
            model = "m",
            presetId = "",
            title = "写个/贪吃蛇:网页?",
        )
        assertThat(conv.workDir).isEqualTo("progress/写个_贪吃蛇_网页")
    }

    @Test
    fun `sanitizeWorkDirName falls back when title has only unsafe chars`() {
        assertThat(ConversationStore.defaultWorkDir("abcdef1234", "///..")).isEqualTo("progress/abcdef")
    }

    @Test
    fun `rename updates workDir and moves existing workspace folder`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val ws = WorkspaceStore(tmp.newFolder("ws"), dispatcher)
        val store = ConversationStore(tmp.newFolder("convs"), json, dispatcher).apply {
            workspace = ws
        }

        val conv = ConversationStore.newConversation("p", "m", "", title = "旧标题")
        store.save(
            StoredConversation(
                meta = conv,
                messages = listOf(ConversationStore.newMessage(Role.USER, "hi")),
            ),
        )
        ws.write("${conv.workDir}/index.html", "<h1>hi</h1>")

        store.rename(conv.id, "新游戏项目")

        val loaded = store.load(conv.id)!!
        assertThat(loaded.meta.title).isEqualTo("新游戏项目")
        assertThat(loaded.meta.workDir).isEqualTo("progress/新游戏项目")
        assertThat(ws.read("progress/新游戏项目/index.html")).isEqualTo("<h1>hi</h1>")
        assertThat(ws.exists("progress/旧标题/index.html")).isFalse()
    }

    @Test
    fun `duplicate titles get deduplicated workDir`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val store = ConversationStore(tmp.newFolder("convs"), json, dispatcher)

        val c1 = ConversationStore.newConversation("p", "m", "", title = "相同标题")
        store.save(StoredConversation(c1, listOf(ConversationStore.newMessage(Role.USER, "1"))))

        val resolved = store.resolveUniqueWorkDir("other123", "相同标题")
        assertThat(resolved).isEqualTo("progress/相同标题-othe")
    }

    @Test
    fun `migrateWorkDirsToTitles renames legacy id folders to titles`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val ws = WorkspaceStore(tmp.newFolder("ws"), dispatcher)
        val store = ConversationStore(tmp.newFolder("convs"), json, dispatcher)

        val conv = ConversationStore.newConversation("p", "m", "", title = "计算器").copy(
            workDir = "progress/legacy1",
        )
        store.save(StoredConversation(conv, listOf(ConversationStore.newMessage(Role.USER, "calc"))))
        ws.write("progress/legacy1/app.js", "console.log(1)")

        val migrated = store.migrateWorkDirsToTitles(ws)
        assertThat(migrated).isEqualTo(1)
        val loaded = store.load(conv.id)!!
        assertThat(loaded.meta.workDir).isEqualTo("progress/计算器")
        assertThat(ws.read("progress/计算器/app.js")).isEqualTo("console.log(1)")
        assertThat(ws.exists("progress/legacy1/app.js")).isFalse()
    }
}
