package com.dshwatch.domain.agent.tools

import com.dshwatch.domain.agent.AgentTool
import com.dshwatch.domain.agent.Schema
import com.dshwatch.domain.agent.ToolContext
import com.dshwatch.domain.agent.ToolResult
import com.dshwatch.domain.agent.ToolSafety
import com.dshwatch.domain.agent.exec.ExecGuard
import com.dshwatch.domain.agent.exec.ExecLimits
import com.dshwatch.domain.agent.exec.ExecOutput
import com.dshwatch.domain.agent.exec.JsRunner
import com.dshwatch.domain.agent.exec.JsProject
import com.dshwatch.domain.agent.exec.ShellRunner
import com.dshwatch.domain.agent.intOf
import com.dshwatch.domain.agent.rawStrOf
import com.dshwatch.domain.agent.strOf
import com.dshwatch.domain.agent.stringListOf
import com.dshwatch.domain.model.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * 本地脚本执行。
 *
 * ## 和 `build_project` 的分工
 *
 * `build_project` 做**静态校验**：不上编译器，只看括号配平、缩进、配对关键字。
 * 它是"写完先看一眼"，快、零风险。
 *
 * `run_script` 是**真的把它跑起来**：拿到真实的 stdout、真实的报错、真实的退出码。
 * 前者能抓的都抓了，但"跑一遍"能抓的是另一类问题 ——
 * 变量名打错、索引越界、逻辑写反、读文件路径不对，这些只有执行才暴露。
 *
 * ## 两种语言的现实差异（工具描述里必须说清楚，否则模型会误判）
 *
 * | 语言 | 能力 | 限制 |
 * | --- | --- | --- |
 * | shell | 设备上真实的 `sh`，管道/重定向/`sed`/`grep` 都能用 | 需设备有 `/system/bin/sh` |
 * | js | Rhino 引擎，ES6 大部分语法 | **不支持 async/await**；无 DOM、无 `fetch` |
 *
 * 本地不嵌入 Python 引擎：需要 Python 时走 `cloud_build`，或先做静态校验。
 *
 * ## 安全
 *
 * 这是**权限最大的一个工具** —— 它能执行任意代码。所以：
 *  - 出厂默认关闭，由用户在设置里显式开启；
 *  - 即使开启，也走 `ALWAYS_CONFIRM_TOOLS`，每次执行都要用户点确认；
 *  - 工作目录锁定在当前会话目录，环境变量清空后重建，绝不注入凭据；
 *  - 全局同时只允许一个脚本，输出有上限，超时强制结束。
 */
object ScriptTools {

    fun all(): List<AgentTool> = listOf(RunScriptTool)

    /** 进程内复用：shell 的探测结果要缓存 */
    @Volatile
    private var shell: ShellRunner? = null

    private val js = JsRunner()

    private fun shellRunner(): ShellRunner = shell ?: synchronized(this) {
        shell ?: ShellRunner().also { shell = it }
    }

    object RunScriptTool : AgentTool {
        override val name = "run_script"

        override val description =
            "项目内执行并返回退出码、输出。js 支持 require('fs'/'path'/'assert')、相对 JS/JSON 模块、process.argv、return。同步 UTF-8 文件批量修改在成功后保存，断言失败丢弃。无 npm/async/DOM。shell 为设备 sh，需授权，写入立即生效。"
        override val safety = ToolSafety.WRITE
        override val parameters = Schema.obj(
            properties = mapOf(
                "language" to Schema.str(
                    "执行语言",
                    enum = listOf("shell", "js"),
                ),
                "code" to Schema.str("内联源码，与 file 二选一"),
                "file" to Schema.str("已有入口文件，相对 cwd"),
                "cwd" to Schema.str("项目内子目录，默认项目根"),
                "stdin" to Schema.str("标准输入，JS 用 fs.readFileSync(0,'utf8')"),
                "args" to Schema.arr("传给脚本的位置参数（shell 的 $1/$2，js 的全局 args 数组）"),
                "timeout_sec" to Schema.int("超时秒数，1..120，默认取设置里的值", min = 1, max = 120),
            ),
            required = listOf("language"),
        )

        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
            val language = args.strOf("language")?.trim()?.lowercase()
                ?: return ToolResult.fail(
                    "缺少 language 参数。可选值：shell / js。" +
                        "如果要跑的是你刚写的 sh 文件，用 shell 执行它。"
                )
            if (language !in SUPPORTED) {
                return ToolResult.fail(
                    "不支持的 language：$language。本机只支持 shell / js；" +
                        "Python / Java / C++ / Go / Rust 等请用 cloud_build 交给云端执行。"
                )
            }

            val inline = args.rawStrOf("code")?.takeIf { it.isNotBlank() }
            val entry = args.strOf("file")?.takeIf { it.isNotBlank() }
            if ((inline == null) == (entry == null)) return ToolResult.fail("请提供 code 源码或 file 入口文件，二选一。")
            val stdin = args.rawStrOf("stdin").orEmpty()
            if (stdin.length > 65536) return ToolResult.fail("标准输入最多 65536 字符")

            val settings = ctx.settings()
            val gate = checkEnabled(language, settings)
            if (gate != null) return ToolResult.fail(gate)

            val scriptArgs = args.stringListOf("args")
            val timeoutSec = (args.intOf("timeout_sec") ?: settings.execTimeoutSec)
                .coerceIn(1, MAX_TIMEOUT_SEC)
            val limits = ExecLimits(
                timeoutMs = timeoutSec * 1000L,
                maxChars = settings.execMaxOutputChars.coerceIn(1_000, 60_000),
            )

            val workspace = ctx.workspace.rootDir().canonicalFile
            val root = File(workspace, ctx.sessionDir).toPath().normalize().toFile()
            if (root != root.canonicalFile || !root.toPath().startsWith(workspace.toPath()) || !(root.isDirectory || root.mkdirs()))
                return ToolResult.fail("会话工作目录不可用")
            val cwd = args.strOf("cwd") ?: "."
            val workDir = runCatching { JsProject(root, root).file(cwd) }.getOrNull()
                ?.takeIf { it.isDirectory } ?: return ToolResult.fail("cwd 必须是项目内已有目录")
            val project = JsProject(root, workDir, stdin)

            // 全局只允许一个脚本：手表 CPU 小，两个失控脚本叠加会让设备卡到没法操作
            val guard = ExecGuard.shared
            if (!guard.tryAcquire()) {
                return ToolResult.fail(
                    "上一次脚本仍在运行，本次已拒绝执行。" +
                        "如果确认它已经不会再结束，请到「设置 → 本地执行」强制释放执行闸门。"
                )
            }

            val before = if (language == "js") emptySet() else runCatching {
                ctx.workspace.listFilesRecursive(ctx.sessionDir).filter { !it.isDir }.map { it.path }.toSet()
            }.getOrDefault(emptySet())

            var keepGate = false
            try {
                val code = inline ?: project.read(project.file(requireNotNull(entry))).removePrefix("\uFEFF")
                val output = when (language) {
                    "shell" -> shellRunner().run(code, workDir, limits, scriptArgs, stdin)
                    else -> js.run(if (code.startsWith("#!")) "//" + code else code, limits, scriptArgs, project, entry ?: "script.js")
                }
                if (output.stillRunning) keepGate = true

                val artifact = if (output.ok && language == "js") {
                    ctx.workspace.commitProject(root, project.directories, project.writes, project.originals)
                    project.writes.keys.maxByOrNull { it.length() }?.relativeTo(workspace)?.invariantSeparatorsPath
                } else if (output.ok) {
                    detectArtifact(ctx, before)
                } else {
                    null
                }
                val text = formatExecOutput(language, output, workDir.relativeTo(workspace).invariantSeparatorsPath) +
                    if (language != "js" || output.stillRunning || project.writes.isEmpty()) "" else
                        (if (output.ok) "已保存" else "未保存") + " ${project.writes.size} 个文件 · " +
                            project.writes.keys.take(8).joinToString { it.relativeTo(root).invariantSeparatorsPath }.take(420)
                return if (output.ok) {
                    ToolResult.ok(text, artifact.orEmpty())
                } else {
                    ToolResult.fail(text)
                }
            } catch (e: CancellationException) {
                // 用户点「停止」：原样抛出，别把它当成脚本执行失败写进历史
                throw e
            } catch (e: Exception) {
                return ToolResult.fail(
                    "执行 $language 脚本时出错：${e.message ?: e::class.simpleName}。" +
                        "如果反复出现，请把这段报错发给用户。"
                )
            } finally {
                // 超时且脚本可能还在后台跑时，闸门保持占用 —— 宁可挡住新任务，
                // 也不让失控脚本叠加（用户可在设置页强制释放）
                if (!keepGate) guard.release()
            }
        }

        /** 开关检查。返回 null 表示放行，否则是给模型看的失败原因（都带可执行的下一步） */
        private fun checkEnabled(language: String, settings: AppSettings): String? {
            if (!settings.localExecEnabled) {
                return "本地执行未开启，无法运行脚本。请让用户到「设置 → 本地执行」打开总开关" +
                    "（你也可以调用 open_screen 打开设置页），或者改用 build_project 做静态校验、" +
                    "用 cloud_build 交给云端执行。"
            }
            val allowed = when (language) {
                "shell" -> settings.allowShell
                "js" -> settings.allowJs
                else -> false
            }
            if (!allowed) {
                val label = if (language == "shell") "Shell" else "JavaScript"
                return "$label 执行未开启（总开关已开，但这一项没开）。" +
                    "请让用户到「设置 → 本地执行」勾选「$label」；也可以换用其它已开启的语言。"
            }
            return null
        }

        /** 执行后新出现的文件里挑一个最有代表性的当产物（界面会渲染成可点开的卡片） */
        private suspend fun detectArtifact(ctx: ToolContext, before: Set<String>): String? {
            val after = runCatching {
                ctx.workspace.listFilesRecursive(ctx.sessionDir)
                    .filter { !it.isDir && !it.path.contains(ShellRunner.SCRATCH_DIR) }
            }.getOrNull() ?: return null
            val fresh = after.filter { it.path !in before }
            if (fresh.isEmpty()) return null
            return fresh.maxByOrNull { it.size }?.path
        }

        override fun summarize(args: JsonObject): String {
            val lang = args.strOf("language") ?: "?"
            args.strOf("file")?.let { return "$lang · ${it.take(100)}" }
            val lines = args.rawStrOf("code")?.lines()?.size ?: 0
            return "$lang · $lines 行"
        }
    }

    private val SUPPORTED = setOf("shell", "js")
    private const val MAX_TIMEOUT_SEC = 120

    /**
     * 统一的结果文本。
     *
     * 两种语言走同一个格式，模型不需要为每种语言学一套读法；
     * 而"超时/截断/仍在后台"这些**必须出现** —— 少写一句，
     * 模型就会把一次失败的执行当成成功的。
     */
    internal fun formatExecOutput(
        language: String,
        out: ExecOutput,
        /** 相对工作空间根的工作目录，失败时回显给模型看 */
        workDir: String = "",
    ): String = buildString {
        val label = if (language == "shell") "shell" else "JavaScript"
        if (out.ok) {
            append("$label 执行成功（退出码 ${out.exitCode}，用时 ${out.elapsedMs} ms）")
        } else if (out.timedOut) {
            append("$label 执行**超时被中止**（用时 ${out.elapsedMs} ms）")
        } else {
            append("$label 执行失败（退出码 ${out.exitCode}，用时 ${out.elapsedMs} ms）")
        }
        append('\n')

        // 失败时把"当前在哪个目录"直接写出来。
        // 真机上模型就是在这一点上栽的：它写了 `cd progress/8560e5`，
        // 而脚本本来就已经在那个目录里，于是路径变成
        // `.../progress/8560e5/progress/8560e5` → No such file or directory，
        // 而它从报错里看不出"我根本不需要 cd"。
        if (!out.ok && workDir.isNotBlank()) {
            append("（脚本已在 `").append(workDir).append("` 下执行 —— ")
            append("相对路径直接写文件名即可，不需要再 cd 进去）\n")
        }

        if (out.stdout.isNotBlank()) {
            append("\n--- stdout ---\n").append(out.stdout.trimEnd()).append('\n')
        }
        if (out.stderr.isNotBlank()) {
            append("\n--- stderr ---\n").append(out.stderr.trimEnd()).append('\n')
        }
        if (out.stdout.isBlank() && out.stderr.isBlank()) {
            append("\n（没有任何输出）\n")
        }
        if (out.truncated) {
            append("\n注意：输出过长已被截断（保留了开头和结尾）。\n")
        }
        if (out.note.isNotBlank()) {
            append("\n").append(out.note).append('\n')
        }
        if (language == "js" && !out.ok && out.stderr.contains("async")) {
            append("\n提示：本地 JS 引擎不支持 async/await，请改写为同步写法" +
                "（这台设备上没有 node，shell 里也没有，所以只能改写）。\n")
        }
        val hint = interpreterHint(language, out)
        if (hint.isNotBlank()) append('\n').append(hint).append('\n')
    }

    /**
     * `sh: python: not found` 这类失败要翻译成"下一步该怎么做"。
     *
     * 这不是锦上添花：模型非常容易假设 shell 里能调 `python main.py` / `node app.js`，
     * 而**这台设备上根本没有这些系统级运行时** —— JS 是另一条执行路径
     * （跑在 App 进程内），两者不能互相调用。
     * 不提示的话，模型往往会反复重试同一个死路，或者改去怀疑自己的代码写错了。
     */
    internal fun interpreterHint(language: String, out: ExecOutput): String {
        if (language != "shell" || out.ok) return ""
        val missing = missingCommand(out.stderr) ?: return ""
        return when (missing) {
            "python", "python3", "py", "pip", "pip3" ->
                "提示：shell 里没有 python —— 本地不嵌入 Python 引擎。" +
                    "要跑 Python 请用 cloud_build 交给云端（代码会离开设备，需要用户确认）。"
            "node", "nodejs", "npm", "npx", "deno", "bun" ->
                "提示：shell 里没有 node —— 要跑 JavaScript 请把 language 改成 js。"
            "java", "javac", "kotlinc", "gradle", "gcc", "g++", "clang", "go", "cargo", "rustc", "dotnet", "mvn" ->
                "提示：shell 里没有 $missing —— 手表上没有这些编译器/工具链。" +
                    "这类「真的编译出东西」的需求请用 cloud_build 交给云端（GitHub Actions）。"
            else ->
                "提示：shell 里没有 $missing。可用的是设备自带的 sh 与常见的 toybox 命令" +
                    "（ls/cat/grep/sed/awk/echo 等）；其它运行时请换 language，或改用 cloud_build。"
        }
    }

    /** 从 shell 的报错里认出「哪个命令不存在」。认不出就返回 null，不硬猜 */
    private fun missingCommand(stderr: String): String? {
        val patterns = listOf(
            Regex("""(?:^|\s)([\w.+-]+):\s*(?:command )?not found""", RegexOption.IGNORE_CASE),
            Regex("""(?:^|\s)([\w.+-]+):\s*No such file or directory""", RegexOption.IGNORE_CASE),
            Regex("""(?:^|\s)([\w.+-]+):\s*not found in""", RegexOption.IGNORE_CASE),
        )
        stderr.lines().forEach { line ->
            patterns.forEach { p ->
                p.find(line)?.let { return it.groupValues[1].trim() }
            }
        }
        return null
    }
}
