package com.dshwatch.domain.agent.tools

import com.dshwatch.data.workspace.WorkspaceStore
import com.dshwatch.domain.agent.AgentTool
import com.dshwatch.domain.agent.Schema
import com.dshwatch.domain.agent.ToolContext
import com.dshwatch.domain.agent.ToolResult
import com.dshwatch.domain.agent.ToolSafety
import com.dshwatch.domain.agent.boolOf
import com.dshwatch.domain.agent.intOf
import com.dshwatch.domain.agent.rawStrOf
import com.dshwatch.domain.agent.strOf
import com.dshwatch.domain.plugin.PluginResourceStore
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 路径不合法时的统一说辞。
 *
 * 关键是给出**怎么办**，而不是只说「不合法」——
 * 模型收到「路径越界」时会原地重试；收到「改用相对路径，例如 index.html」才会改。
 */
internal fun badWorkspacePath(path: String): ToolResult = ToolResult.fail(
    "路径「" + path + "」不允许使用：不能用绝对路径（如 /data/data/...），" +
        "也不能用 .. 跳出工作目录。请改成当前工作目录下的相对路径，例如 index.html、src/app.js。"
)

/**
 * 本地工作空间的基础文件工具。
 *
 * 这是 agent 在手表上「真正产出东西」的落点：写文件 → 校验 → 打包成可预览产物。
 * 搜索（glob/grep）与构建（build_project）拆在各自文件里，见 [SearchTools] / [BuildTools]。
 *
 * ## 路径约定
 * 工具收到的 path 是**相对于「当前会话的工作目录」**的短路径（如 `index.html`、`src/app.py`）。
 * 每个会话有独立目录（`progress/<会话 id 前缀>`），所以两个会话各写同名文件不会互相覆盖。
 * 拼接与反向转换由 [ToolContext.scope] / [ToolContext.unscope] 完成。
 */
object WorkspaceTools {

    fun all(): List<AgentTool> = listOf(
        ListFilesTool,
        ReadFileTool,
        WriteFileTool,
        EditFileTool,
        AppendFileTool,
        MakeDirTool,
        MoveFileTool,
        DeleteFileTool,
    ) + SearchTools.all() + BuildTools.all()

    // ------------------------------------------------------------------

    object ListFilesTool : AgentTool {
        override val name = "list_files"
        override val description =
            "列出当前工作目录下的所有文件（递归、带大小与修改时间）。" +
                "返回的路径就是后续 read_file / edit_file / build_project 该使用的格式。" +
                "留空表示列出当前工作目录的全部内容。"
        override val safety = ToolSafety.READ_ONLY
        override val parameters = Schema.obj(
            properties = mapOf(
                "dir" to Schema.str("限定子目录，留空表示当前工作目录"),
            ),
        )

        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
            val raw = args.strOf("dir").orEmpty()
            val dir = ctx.scope(raw) ?: return badWorkspacePath(raw)
            val files = ctx.workspace.listFilesRecursive(dir)
            if (files.isEmpty()) {
                val where = if (raw.isBlank()) "" else "（" + raw + "）"
                return ToolResult.ok("当前工作目录" + where + "里还没有文件。可以用 write_file 创建。")
            }
            val total = files.sumOf { it.size }
            val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
            val head = "工作目录：" + ctx.workDirLabel + "\n" +
                "共 " + files.size + " 个文件，合计 " + (total / 1024) + " KB（路径相对于工作目录）：\n"
            val body = buildString {
                files.take(120).forEach { f ->
                    append("- ").append(ctx.unscope(f.path))
                        .append("  (").append(f.size).append(" B, ")
                        .append(fmt.format(Date(f.updatedAt))).append(")\n")
                }
                if (files.size > 120) append("…（还有 ").append(files.size - 120).append(" 个未列出）")
            }
            return ToolResult.ok(head + body)
        }

        override fun summarize(args: JsonObject) = args.strOf("dir")?.let { "目录 " + it } ?: "全部"
    }

    object ReadFileTool : AgentTool {
        override val name = "read_file"
        override val description =
            "读原文。按 grep 行号用 start_line 和 limit，或用字符 offset 分段读取。"
        override val safety = ToolSafety.READ_ONLY
        override val parameters = Schema.obj(
            properties = mapOf(
                "path" to Schema.str("文件相对路径，或已启用插件提供的只读 plugin:// 文档地址"),
                "offset" to Schema.int("字符偏移，默认 0", 0, 400_000),
                "start_line" to Schema.int("起始行，从 1 计", 1, 400000),
                "limit" to Schema.int("行数，默认 100", 1, 500),
                "max_chars" to Schema.int("最多返回多少字符，默认 24000", 100, 24000),
            ),
            required = listOf("path"),
        )

        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
            val path = args.strOf("path") ?: return ToolResult.fail("缺少 path 参数")
            val max = (args.intOf("max_chars") ?: WorkspaceStore.MAX_READ_CHARS)
                .coerceIn(100, WorkspaceStore.MAX_READ_CHARS)
            val offset = (args.intOf("offset") ?: 0).coerceIn(0, 400_000)
            val byLine = "start_line" in args || "limit" in args
            if (byLine && offset != 0) return ToolResult.fail("行号与字符偏移不能混用")
            fun slice(raw: String): ToolResult {
                if (!byLine) return ToolResult.ok(raw.drop(offset).take(max))
                val start = (args.intOf("start_line") ?: 1).coerceIn(1, 400000)
                val limit = (args.intOf("limit") ?: 100).coerceIn(1, 500)
                val lines = raw.lineSequence().drop(start - 1).take(limit + 1).toList()
                if (lines.isEmpty()) return ToolResult.fail("起始行 $start 超过文件可读范围")
                val body = lines.take(limit).joinToString("\n")
                val note = when {
                    body.length > max -> "\n[已截断，可缩小行数或按字符读取]"
                    lines.size > limit -> "\n[下一行 ${start + limit}]"
                    else -> ""
                }
                return ToolResult.ok(body.take(max) + note)
            }
            if (path.startsWith(PluginResourceStore.SCHEME)) {
                val doc = PluginResourceStore.read(ctx.workspace, ctx.settings(), path)
                    ?: return ToolResult.fail("文档未获授权、未安装或校验失败，请在插件中心检查。")
                return slice(doc)
            }
            val scoped = ctx.scope(path) ?: return badWorkspacePath(path)
            // WorkspaceStore.read 只支持「从头读 n 个字符」，这里多读 offset 个再切掉前缀。
            // 单文件上限 256KB，多读这一点内存可以接受，也比新增一套 range API 简单。
            val raw = ctx.workspace.read(scoped, if (byLine) Int.MAX_VALUE else offset + max)
            if (raw == null) {
                // 路径不合法和「文件不存在」是两回事，必须分开说，否则模型会一直重试同一个错路径
                val why = ctx.workspace.describeIssue(scoped)
                return ToolResult.fail(
                    if (why != null) {
                        "读不到「" + path + "」：" + why
                    } else {
                        "读不到「" + path + "」：文件不存在，或它是一个目录。可以先用 list_files 看有什么。"
                    }
                )
            }
            return slice(raw)
        }

        override fun summarize(args: JsonObject) = args.strOf("path") ?: "—"
    }

    object WriteFileTool : AgentTool {
        override val name = "write_file"
        override val description =
            "创建或覆盖工作目录里的文件，目录自动创建，单文件上限 256KB。path 用**相对路径**（index.html、src/app.py）。" +
            "**改已有文件优先用 edit_file**；只有整份重写才用它。内容长先写骨架再 append_file 分段追加。"
        override val safety = ToolSafety.WRITE
        override val parameters = Schema.obj(
            properties = mapOf(
                "path" to Schema.str("相对路径，例如 index.html、src/app.py、styles/main.css"),
                "content" to Schema.str("完整文件内容"),
            ),
            required = listOf("path", "content"),
        )

        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
            val path = args.strOf("path") ?: return ToolResult.fail("缺少 path 参数")
            val content = args.strOf("content") ?: return ToolResult.fail("缺少 content 参数")
            val scoped = ctx.scope(path) ?: return badWorkspacePath(path)
            val entry = ctx.workspace.write(scoped, content)
            if (entry == null) {
                val why = ctx.workspace.describeIssue(scoped)
                return ToolResult.fail(
                    if (why != null) {
                        "写入「" + path + "」失败：" + why
                    } else {
                        "写入「" + path + "」失败：单文件超过 256KB，或工作空间已达上限（400 个文件 / 32MB）。"
                    }
                )
            }
            return ToolResult.ok("已写入 " + ctx.unscope(entry.path) + "（" + entry.size + " 字节）")
        }

        override fun summarize(args: JsonObject) =
            (args.strOf("path") ?: "—") + "（" + (args.strOf("content")?.length ?: 0) + " 字）"
    }

    /**
     * 精确字符串替换。
     *
     * 这是**改文件时应该优先用的工具**。以前模型只能 read 全文再 write 回去 ——
     * 在电脑上无所谓，但在手表上这意味着：读一遍花掉一次上下文，再写一遍又花一次，
     * 而且写全文特别容易撞上单次输出上限、参数被截断，整次调用白费。
     * 改一行就只花一行的大小，才是对的选择。
     *
     * 失败时给的都是**可执行的下一步**，而不是「替换失败」四个字。
     */
    object EditFileTool : AgentTool {
        override val name = "edit_file"
        override val description =
            "精确替换。单处传 path/old_string/new_string，多处只传 edits，按序匹配，全部成功才保存。"
        private val fields = mapOf(
            "path" to Schema.str("相对路径"),
            "old_string" to Schema.str("唯一原文含缩进"),
            "new_string" to Schema.str("替换文本，可为空"),
        )
        override val safety = ToolSafety.WRITE
        override val parameters = Schema.obj(
            properties = fields + mapOf(
                "replace_all" to Schema.bool("单处模式替换全部"),
                "edits" to buildJsonObject {
                    put("type", "array"); put("maxItems", 32)
                    put("items", Schema.obj(fields, fields.keys.toList()))
                },
            ),
        )

        private suspend fun batch(args: JsonObject, ctx: ToolContext): ToolResult = withContext(Dispatchers.IO) {
            val edits = args["edits"] as? JsonArray
            if (args.size != 1 || edits == null || edits.size !in 1..32) return@withContext ToolResult.fail("请单独传入 1–32 条 edits")
            val root = ctx.workspace.rootDir().canonicalFile
            val base = File(root, ctx.sessionDir).canonicalFile
            if (!base.toPath().startsWith(root.toPath())) return@withContext badWorkspacePath(ctx.sessionDir)
            val pending = linkedMapOf<File, String>()
            val project = com.dshwatch.domain.agent.exec.JsProject(base, base)
            var total = 0
            try {
                for ((index, item) in edits.withIndex()) {
                    val edit = item as? JsonObject ?: error("第 ${index+1} 条格式错误")
                    val path = edit.strOf("path") ?: error("缺少 path")
                    val old = edit.rawStrOf("old_string")?.takeIf { it.isNotEmpty() } ?: error("$path 缺少原文")
                    val new = edit.rawStrOf("new_string") ?: error("$path 缺少替换文本")
                    val file = File(root, ctx.scope(path) ?: return@withContext badWorkspacePath(path))
                    check(file.canonicalFile == file && file.toPath().startsWith(base.toPath()) && file.isFile && file.length() <= WorkspaceStore.MAX_FILE_BYTES) { "$path 不可编辑或超过 256 KiB" }
                    val text = pending[file] ?: project.read(file)
                    val at = text.indexOf(old)
                    check(at >= 0 && text.indexOf(old, at + old.length) < 0) { "第 ${index+1} 条 $path 原文${if (at < 0) "未找到" else "不唯一"}，请读取上下文" }
                    val updated = text.replaceRange(at, at + old.length, new)
                    total += updated.length - (pending[file]?.length ?: 0)
                    check(total <= 1024 * 1024) { "请拆分批次" }
                    pending[file] = updated
                }
                ctx.workspace.commitProject(base, emptySet(), pending, project.originals)
                ToolResult.ok("已替换 ${edits.size} 处，涉及 ${pending.size} 个文件")
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { ToolResult.fail("批量编辑失败：${e.message}") }
        }

        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
            if ("edits" in args) return batch(args, ctx)
            val path = args.strOf("path") ?: return ToolResult.fail("缺少 path 参数")
            val old = args.rawStrOf("old_string")
                ?: return ToolResult.fail("缺少 old_string 参数（要替换掉的原文）")
            val new = args.rawStrOf("new_string")
                ?: return ToolResult.fail("缺少 new_string 参数（替换成的内容；删除这段就传空字符串）")
            if (old.isEmpty()) {
                return ToolResult.fail(
                    "old_string 不能为空。要追加内容请用 append_file；要整份重写请用 write_file。"
                )
            }
            if (old == new) return ToolResult.ok("新旧内容相同，无需修改")

            val scoped = ctx.scope(path) ?: return badWorkspacePath(path)
            val content = ctx.workspace.read(scoped, maxChars = Int.MAX_VALUE)
            if (content == null) {
                val why = ctx.workspace.describeIssue(scoped)
                return ToolResult.fail(
                    if (why != null) {
                        "读不到「" + path + "」：" + why
                    } else {
                        "读不到「" + path + "」：文件不存在。要新建文件请用 write_file。"
                    }
                )
            }

            // 不要用 content.windowed(old.length, 1)：它会把全文切成 N 个子串，
            // 256KB 文件 + 200 字符 old_string 就是约 26 万个临时 String（≈50MB 垃圾），
            // 手表上一次 edit_file 要卡 1-2 秒，还容易把堆顶爆。indexOf 是原地扫描，零分配。
            var hits = 0
            var at = content.indexOf(old)
            while (at >= 0) {
                hits++
                at = content.indexOf(old, at + old.length)
            }
            if (hits == 0) {
                return ToolResult.fail(
                    "在「" + path + "」里找不到 old_string。最常见的原因是缩进（空格/制表符）" +
                        "或换行与原文不一致 —— 建议先用 read_file 读回来，把要改的那几行**原样**复制进去，" +
                        "不要凭记忆重写。"
                )
            }
            val replaceAll = args.boolOf("replace_all", false)
            if (hits > 1 && !replaceAll) {
                return ToolResult.fail(
                    "old_string 在「" + path + "」里出现了 " + hits + " 次，无法确定改哪一处。" +
                        "请多带几行上下文（前后各留一行通常就够）让它唯一，或者把 replace_all 设为 true。"
                )
            }

            val updated = if (replaceAll) content.replace(old, new) else content.replaceFirst(old, new)
            if (updated == content) return ToolResult.ok("新旧内容相同，无需修改")

            val written = ctx.workspace.write(scoped, updated)
                ?: return ToolResult.fail("改写「" + path + "」失败：可能超过单文件 256KB 上限。")
            return ToolResult.ok(
                "已编辑 " + ctx.unscope(written.path) + "（替换 " + hits + " 处，现在 " +
                    written.size + " 字节）"
            )
        }

        override fun summarize(args: JsonObject): String {
            (args["edits"] as? JsonArray)?.let { edits ->
                return "${edits.size} 处 · " + edits.mapNotNull { (it as? JsonObject)?.strOf("path") }.distinct().joinToString().take(120)
            }
            val del = args.rawStrOf("old_string")?.length ?: 0
            val add = args.rawStrOf("new_string")?.length ?: 0
            return (args.strOf("path") ?: "—") + "（-" + del + "/+" + add + " 字）"
        }
    }

    object AppendFileTool : AgentTool {
        override val name = "append_file"
        override val description =
            "在当前工作目录的文件末尾追加内容。文件不存在时会创建。" +
                "适合分几次写长文件 —— 单次输出有上限，一次写完长文件很容易被截断。"
        override val safety = ToolSafety.WRITE
        override val parameters = Schema.obj(
            properties = mapOf(
                "path" to Schema.str("相对路径"),
                "content" to Schema.str("要追加的内容"),
            ),
            required = listOf("path", "content"),
        )

        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
            val path = args.strOf("path") ?: return ToolResult.fail("缺少 path 参数")
            val content = args.strOf("content") ?: return ToolResult.fail("缺少 content 参数")
            val scoped = ctx.scope(path) ?: return badWorkspacePath(path)
            val entry = ctx.workspace.append(scoped, content)
            if (entry == null) {
                val why = ctx.workspace.describeIssue(scoped)
                return ToolResult.fail(
                    if (why != null) {
                        "追加到「" + path + "」失败：" + why
                    } else {
                        "追加到「" + path + "」失败：追加后会超过 256KB 单文件上限。"
                    }
                )
            }
            return ToolResult.ok(
                "已追加到 " + ctx.unscope(entry.path) + "，现在共 " + entry.size + " 字节"
            )
        }

        override fun summarize(args: JsonObject) =
            (args.strOf("path") ?: "—") + "（+" + (args.strOf("content")?.length ?: 0) + " 字）"
    }

    object MakeDirTool : AgentTool {
        override val name = "make_dir"
        override val description =
            "创建目录（含中间层级）。**多数情况不用调它** —— write_file 会自动建父目录。"
        override val safety = ToolSafety.WRITE
        override val parameters = Schema.obj(
            properties = mapOf("path" to Schema.str("目录相对路径，例如 src/styles")),
            required = listOf("path"),
        )

        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
            val path = args.strOf("path") ?: return ToolResult.fail("缺少 path 参数")
            val scoped = ctx.scope(path) ?: return badWorkspacePath(path)
            return if (ctx.workspace.mkdir(scoped)) {
                ToolResult.ok("已创建目录 " + path)
            } else {
                ToolResult.fail("创建目录「" + path + "」失败：路径不合法，或它已经是个文件。")
            }
        }

        override fun summarize(args: JsonObject) = args.strOf("path") ?: "—"
    }

    object MoveFileTool : AgentTool {
        override val name = "move_file"
        override val description =
            "把文件或目录移动到新位置（也可用于重命名）。目标已存在时会失败，不会覆盖 —— " +
                "确认要覆盖请先 delete_file。"
        override val safety = ToolSafety.WRITE
        override val parameters = Schema.obj(
            properties = mapOf(
                "from" to Schema.str("源路径（相对当前工作目录）"),
                "to" to Schema.str("目标路径（相对当前工作目录）"),
            ),
            required = listOf("from", "to"),
        )

        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
            val from = args.strOf("from") ?: return ToolResult.fail("缺少 from 参数")
            val to = args.strOf("to") ?: return ToolResult.fail("缺少 to 参数")
            val src = ctx.scope(from) ?: return badWorkspacePath(from)
            val dst = ctx.scope(to) ?: return badWorkspacePath(to)
            if (src == dst) return ToolResult.ok("源和目标相同，无需移动")
            return if (ctx.workspace.move(src, dst)) {
                ToolResult.ok("已移动 " + from + " → " + to)
            } else {
                ToolResult.fail(
                    "移动失败：源「" + from + "」不存在，或目标「" + to + "」已经存在（本工具不覆盖）。" +
                        "可以用 list_files 确认现状。"
                )
            }
        }

        override fun summarize(args: JsonObject) =
            (args.strOf("from") ?: "—") + " → " + (args.strOf("to") ?: "—")
    }

    object DeleteFileTool : AgentTool {
        override val name = "delete_file"
        override val description =
            "删除文件或目录（目录连内容一起删）。**不可恢复**，不确定先 list_files。"
        override val safety = ToolSafety.WRITE
        override val parameters = Schema.obj(
            properties = mapOf("path" to Schema.str("要删除的相对路径")),
            required = listOf("path"),
        )

        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
            val path = args.strOf("path") ?: return ToolResult.fail("缺少 path 参数")
            val scoped = ctx.scope(path) ?: return badWorkspacePath(path)
            return if (ctx.workspace.delete(scoped)) {
                ToolResult.ok("已删除 " + path)
            } else {
                ToolResult.fail("删除「" + path + "」失败：文件不存在，或路径不合法。")
            }
        }

        override fun summarize(args: JsonObject) = args.strOf("path") ?: "—"
    }
}
