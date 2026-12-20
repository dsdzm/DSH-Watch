package com.dshwatch.domain.agent.tools

import com.dshwatch.domain.agent.AgentTool
import com.dshwatch.domain.agent.Schema
import com.dshwatch.domain.agent.ToolContext
import com.dshwatch.domain.agent.ToolResult
import com.dshwatch.domain.agent.ToolSafety
import com.dshwatch.domain.agent.cloud.ArtifactInfo
import com.dshwatch.domain.agent.cloud.CloudPayload
import com.dshwatch.domain.agent.cloud.CloudPlan
import com.dshwatch.domain.agent.cloud.awaitCloudRun
import com.dshwatch.domain.agent.cloud.CloudRunRecord
import com.dshwatch.domain.agent.cloud.CloudTargets
import com.dshwatch.domain.agent.cloud.GitHubApi
import com.dshwatch.domain.agent.cloud.GitHubException
import com.dshwatch.domain.agent.boolOf
import com.dshwatch.domain.agent.intOf
import com.dshwatch.domain.agent.strOf
import com.dshwatch.domain.agent.stringListOf
import com.dshwatch.domain.agent.stringMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipFile
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream

/**
 * 云端编译：把手表做不了的事情交给 GitHub Actions。
 *
 * ## 为什么需要它
 *
 * 手表上跑得了 shell / JS / Python，但**跑不了编译** —— 没有 JDK、没有 Kotlin 编译器、
 * 没有 Android SDK，而且物理上也装不下。可模型经常需要"真的编译出东西"：
 * 编一个 apk、跑一次 gradle 测试、用 gcc 生成一个可执行文件。
 *
 * 云端把这件事变得可行，而且**比本机快得多**（服务器 CPU 强几十倍）。
 *
 * ## 代价必须说清楚
 *
 * 这条路会把**代码发到你的 GitHub 仓库**，再跑到 GitHub 的机器上。
 * 所以它默认关闭、首次使用时需要确认，用的也必须是用户自己的仓库。
 * 这不是"数据不出设备"的路子 —— 那句话是本 App 的默认立场，而不是全部立场：
 * 用户显式开启云端、并看到确认框里的目标仓库时，选择权在他手上。
 */
object CloudTools {

    fun all(): List<AgentTool> = listOf(CloudBuildTool, CloudJobTool)

    private fun pending(record: CloudRunRecord) = ToolResult(true,
        formatRun(record) + "\nhttps://github.com/${record.repo}/actions/runs/${record.runId}\n尚未确认结束，已停止等待。请报告编号，勿重复提交或轮询。",
        cloudPending = true)

    private suspend fun monitor(api: GitHubApi, repo: String, initial: CloudRunRecord,
                                timeoutSec: Int, ctx: ToolContext): CloudRunRecord {
        var previous: CloudRunRecord? = null
        var polls = 0
        suspend fun publish(run: CloudRunRecord, errors: Int) {
            val phase = when {
                errors > 0 -> "网络重试中"
                run.settled -> if (run.conclusion == "success") "云端成功" else "云端已结束"
                run.status == "in_progress" -> "云端运行中"
                run.status == "waiting" -> "等待审批"
                else -> "排队中"
            }
            ctx.reportProgress("$phase · #${run.runId} · 已查询 $polls 次")
            if (previous != run) {
                ctx.cloudRuns?.put(ctx.sessionDir, run)
                previous = run
            }
        }
        publish(initial, 0)
        return awaitCloudRun(initial, timeoutSec, { run, errors ->
            polls++
            publish(run, errors)
        }) { api.getRun(repo, initial.runId) }
    }

    object CloudBuildTool : AgentTool {
        override val name = "cloud_build"
        override val description =
            "GitHub Actions 编译。选 preset 或自定义 workflow+inputs。Android 默认上传工作区 Gradle 工程，通用命令上传工作文件，产物写 dsh-out/。首次需确认，默认自动等待，勿轮询。"
        override val safety = ToolSafety.NETWORK
        override val parameters = Schema.obj(
            properties = mapOf(
                "preset" to Schema.str("android_check 含测试和 Debug，web_dist 构建 dist，cpp 编译 main.cpp", CloudPlan.presets.keys.toList()),
                "workflow" to Schema.str("自定义模板文件名"),
                "ref" to Schema.str("分支名，留空用设置里的默认值（通常是 main）"),
                /*
                 * 必须是 strMap 而不是 obj。
                 *
                 * obj 会把 outer 的 additionalProperties 写成 false，于是只剩这里列出的键合法 ——
                 * 而 dsh-build.yml 要的 variant / extra_tasks 在 schema 层就被判非法，
                 * 模型只能出默认的 debug 包。strMap 放行任意字符串键。
                 */
                "inputs" to Schema.strMap(
                    "dsh-run.yml 用 command，完整 Node 可加 node_version='22'，如 npm ci && npm test。dsh-build.yml 用 variant=debug|release、extra_tasks。"
                ),
                "source" to Schema.str("Android 默认 workspace 上传工作区，repository 构建仓库；inputs.source_repo 指定公开仓库", enum = listOf("workspace", "repository")),
                "files" to Schema.arr(
                    "上传的相对路径，默认打包工作目录"
                ),
                "wait" to Schema.bool(
                    "默认等待，仅要求提交时传 false"
                ),
                "timeout_sec" to Schema.int("wait=true 时的等待上限秒数，留空用设置里的值", min = 30, max = 3600),
                "collect_artifacts" to Schema.bool("结束后是否下载产物到工作目录（默认 true）"),
            ),
        )

        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
            val settings = ctx.settings()
            // 顺序有讲究：先报用户自己**能修**的问题（开关、仓库、令牌），
            // 再说环境问题。反过来的话，用户只开了一半配置时会收到一句
            // 他没发法处理的"不可用"，而真正缺的那一步反而看不到。
            if (!settings.cloudBuildEnabled) {
                return ToolResult.fail(
                    "云端编译未开启。请让用户到「设置 → 云端编译」打开开关并填好仓库与 Token" +
                        "（你也可以调用 open_screen 打开该设置页）。"
                )
            }
            // 这里再兜一次归一化：设置里可能还留着旧格式（用户升级了但没重新点保存）
            val repo = CloudTargets.normalizeRepo(settings.cloudRepo)
                ?: return ToolResult.fail(
                    "「目标仓库」填写有误：`${settings.cloudRepo.ifBlank { "（空）" }}`。" +
                        "要写成 owner/repo，例如 dsdzm/DSH-Watch —— 不要带 https:// 、github.com 前缀或 .git 后缀。" +
                        "请让用户在「设置 → 执行与编译」里改好（也可以调用 open_screen 直接把他送过去）。"
                )
            val api = ctx.github
                ?: return ToolResult.fail("云端编译不可用（当前环境没有 GitHub 通道）。")
            if (!api.hasToken()) {
                return ToolResult.fail(
                    "还没有配置 GitHub Token。请让用户在「设置 → 云端编译」里填入有 Actions 权限的令牌。"
                )
            }

            val preset = args.strOf("preset")
            val plan = try {
                CloudPlan.select(preset, args.strOf("workflow"), settings.cloudWorkflowFile, readInputs(args))
            } catch (e: IllegalArgumentException) { return ToolResult.fail(e.message.orEmpty()) }
            val workflow = CloudTargets.normalizeWorkflow(plan.workflow)
                ?: return ToolResult.fail(
                    "workflow 要写文件名，例如 dsh-run.yml（不要写 .github/workflows/ 完整路径）。"
                )
            val ref = args.strOf("ref") ?: settings.cloudRef
            val wait = args.boolOf("wait", default = true)
            val collect = args.boolOf("collect_artifacts", default = plan.collect)
            val timeoutSec = (args.intOf("timeout_sec") ?: settings.cloudPollTimeoutSec)
                .coerceIn(30, 3_600)
            val inputs = plan.inputs.toMutableMap()
            val command = inputs["command"].orEmpty()

            val accepted = runCatching { api.workflowInputs(repo, workflow, ref) }.getOrNull()
            if (workflow == "dsh-build.yml") {
                val source = args.strOf("source") ?: if (inputs["source_repo"].isNullOrBlank()) "workspace" else "repository"
                if (source !in setOf("workspace", "repository") || "workspace_zip" in inputs) {
                    return ToolResult.fail("请指定 source=workspace 或 repository，工作区由客户端打包。")
                }
                if (accepted == null || "workspace_zip" !in accepted) {
                    return ToolResult.fail("无法确认 Android 模板支持工作区，请在设置 → 执行与编译 → 安装 workflow 模板更新 dsh-build.yml 后再试。未触发构建。")
                }
                if (source == "workspace") {
                    if (!inputs["source_repo"].isNullOrBlank()) return ToolResult.fail("工作区构建不能同时指定 source_repo")
                    val root = File(ctx.workspace.rootDir(), ctx.sessionDir)
                    val payload = withContext(Dispatchers.IO) { CloudPayload.pack(root, args.stringListOf("files"), android = true) }
                    inputs["workspace_zip"] = when (payload) {
                        is CloudPayload.Outcome.Ok -> payload.packed.base64
                        is CloudPayload.Outcome.Failed -> return ToolResult.fail(payload.message)
                        is CloudPayload.Outcome.TooLarge -> return ToolResult.fail("Android 工作区过大（${payload.needChars} 字符），请用 files 选择必要源码或明确指定仓库。未提交。")
                        CloudPayload.Outcome.Nothing -> return ToolResult.fail("工作区没有 Android 工程。构建仓库请明确指定 source=repository。")
                    }
                } else if (args.stringListOf("files").isNotEmpty()) return ToolResult.fail("仓库构建不接收工作区 files")
            }
            if (inputs.containsKey("node_version") && accepted != null && "node_version" !in accepted) {
                return ToolResult.fail("该模板尚不支持指定 Node.js 版本，请更新 dsh-run.yml 模板，或省略 node_version 并在命令中先检查 node -v。")
            }
            if (preset != null && accepted != null && !accepted.containsAll(inputs.keys)) {
                return ToolResult.fail("当前模板不支持 $preset 所需参数，请更新 $workflow")
            }
            val acceptsCommand = accepted?.contains("command") ?: (workflow != "dsh-build.yml")

            if (!acceptsCommand) {
                if (command.isNotBlank()) {
                    return ToolResult.fail(
                        "workflow `$workflow` 不接受 `command` 参数" +
                            "（它接受：${accepted.orEmpty().sorted().joinToString("、").ifBlank { "无" }}）。\n" +
                            "要跑任意命令，把 workflow 换成 dsh-run.yml；" +
                            "这个模板有自己的参数，按它的 inputs 传即可 —— " +
                            "例如构建本项目 APK 用 dsh-build.yml，只需 inputs.variant=debug 或 release。"
                    )
                }
            } else {
                if (command.isBlank()) {
                    return ToolResult.fail(
                        "缺少命令。请在 inputs.command 里给出要执行的 shell 命令" +
                            "（例如 `python main.py`、`gcc main.c -o main && ./main`）。"
                    )
                }

                // 工作目录里的文件要一起带上：云端是在一个空仓库里执行命令的，
                // 手表上 write_file 写出来的文件不会自己过去 —— 真机上就踩了这一条，
                // 云端报 `python: can't open file '.../main.py'`，模型只好自己
                // 把源码 heredoc 内联进命令，还在回答里提醒用户"记住这个坑"
                val workDir = File(ctx.workspace.rootDir(), ctx.sessionDir)
                when (val payload = CloudPayload.pack(workDir, args.stringListOf("files"))) {
                    is CloudPayload.Outcome.Ok -> {
                        inputs["command"] = CloudPayload.wrap(command, payload.packed)
                    }
                    // 目录里没文件：命令照原样执行，不引入任何额外脚本
                    CloudPayload.Outcome.Nothing -> Unit
                    is CloudPayload.Outcome.TooLarge -> return ToolResult.fail(
                        "工作目录打包后超出云端能接收的长度上限" +
                            "（${payload.fileCount} 个文件、压缩前 ${payload.rawBytes / 1024} KB，" +
                            "内联后需要 ${payload.needChars} 字符，上限 ${CloudPayload.MAX_BASE64_CHARS}）。\n" +
                            "两种办法：① 用 files 参数只挑必要的文件（例如 files=[\"main.py\"]）；" +
                            "② 把关键源码内联进 command（用 heredoc 写文件再执行）。"
                    )
                    is CloudPayload.Outcome.Failed -> return ToolResult.fail(payload.message)
                }
            }

            // 只保留模板真的接受的键。多传的必须丢掉 —— GitHub 遇到未声明的 input
            // 不是"忽略"，是直接 422 拒绝整个请求。
            val finalInputs = if (accepted == null) inputs else inputs.filterKeys { it in accepted }
            val droppedKeys = inputs.keys - finalInputs.keys

            return try {
                // 模板已经可读时无需重复探测，失败时才分步诊断仓库和工作流。
                if (accepted == null) {
                    val repoProbe = api.probeRepo(repo)
                    if (!repoProbe.ok) return ToolResult.fail(repoProbe.message)
                    val workflowProbe = api.probeWorkflow(repo, workflow)
                    if (!workflowProbe.ok) return ToolResult.fail(
                        "仓库 $repo 的 workflow 不可用：${workflowProbe.message}" +
                            "若模板还没安装，可在「设置 → 执行与编译 → 安装 workflow 模板」里一键安装。"
                    )
                }

                // 触发前先记下基线 run id。
                // 实测：GitHub 的 dispatch 返回 204 且没有 body（不给 run id），
                // 所以"把刚触发的那次找回来"是主路径而不是兜底，必须可靠。
                // 用 id 比较而不是时间窗 —— 手表的时钟未必准。
                val baselineId = runCatching { api.latestRunId(repo, workflow) }.getOrNull()

                val triggeredAt = System.currentTimeMillis()
                val runId = api.dispatch(repo, workflow, ref, finalInputs)

                val located = if (runId != null) {
                    CloudRunRecord(runId, repo, workflow, ref = ref, startedAt = triggeredAt, status = "queued")
                } else {
                    locateRun(api, repo, ref, workflow, baselineId, triggeredAt)
                }

                if (located == null) {
                    return ToolResult(false, locateFailedMessage(api, repo, workflow, baselineId), cloudPending = true)
                }

                if (!wait && !located.settled) {
                    ctx.cloudRuns?.put(ctx.sessionDir, located)
                    return pending(located)
                }

                val record = monitor(api, repo, located, timeoutSec, ctx)

                if (!record.settled) {
                    return pending(record)
                }

                val text = StringBuilder()
                text.append(formatRun(record)).append('\n')
                if (droppedKeys.isNotEmpty()) {
                    text.append("（已忽略该 workflow 不接受的参数：")
                        .append(droppedKeys.sorted().joinToString("、"))
                        .append("）\n")
                }

                if (record.conclusion != "success") {
                    val tail = runCatching { latestJobLogTail(api, repo, record.runId, 80) }.getOrNull()
                    if (!tail.isNullOrBlank()) {
                        text.append("\n--- 日志末尾 ---\n").append(tail).append('\n')
                    }
                }

                var artifactPath: String? = null
                if (collect && record.conclusion == "success") {
                    val result = collectArtifacts(api, repo, record, ctx, primaryOnly = true)
                    if (result != null) {
                        text.append('\n').append(result.first).append('\n')
                        artifactPath = result.second ?: return ToolResult.fail("$text\n仅需重试 cloud_job(action=artifacts, run_id=${record.runId})，不要重新构建。")
                    } else if (record.conclusion == "success") {
                        // "跑成功了但什么都没有"是最容易让人懵的状态：
                        // 用户看到绿勾，却在工作空间里找不到任何文件。
                        // 直接说清模板只上传 dsh-out/，并指出 Android 构建该换模板
                        text.append("\n云端运行成功，但**没有可下载的产物**。\n")
                        text.append("模板只上传 `dsh-out/` 目录（为空时会自动收集 build/dist 等常见目录）。\n")
                        text.append("如果命令本该产出文件：把它写到 `dsh-out/` 再跑一次；\n")
                        text.append("如果是要构建 Android APK：改用 `dsh-build.yml` —— ")
                        text.append("该模板固定 JDK 17，自动收集 APK。\n")
                        return ToolResult.fail(text.toString())
                    }
                }

                if (record.conclusion == "success") {
                    ToolResult.ok(text.toString(), artifactPath.orEmpty())
                } else {
                    ToolResult.fail(text.toString())
                }
            } catch (e: GitHubException) {
                ToolResult.fail("云端编译失败：${e.message}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolResult.fail("云端编译出错：${e.message ?: e::class.simpleName}")
            }
        }

        /*
         * 用 stringMapOf 而不是裸 jsonObject：
         * 模型常把对象写成「字符串里裹 JSON」（`"{\"variant\":\"release\"}"`），
         * 裸 jsonObject 会抛异常、静默退化成空 Map，最后只报「缺少命令」，
         * 真正的原因被盖住。stringMapOf 两种形态都认。
         */
        private fun readInputs(args: JsonObject): Map<String, String> = args.stringMapOf("inputs")

        override fun summarize(args: JsonObject): String {
            val name = args.strOf("preset") ?: args.strOf("workflow") ?: "默认模板"
            val source = when {
                name.startsWith("android_") || name == "dsh-build.yml" -> if (args.strOf("source") == "repository" || !readInputs(args)["source_repo"].isNullOrBlank()) "构建仓库源码" else "上传工作区 Android 工程"
                else -> "可能上传工作目录"
            }
            return "$name · $source · " + (args.strOf("ref") ?: "默认分支")
        }
    }

    object CloudJobTool : AgentTool {
        override val name = "cloud_job"
        override val description =
            "接续云端任务用 wait 自动等待，status 单次查看，logs 日志，artifacts 下载，cancel 取消。勿循环查询。"
        override val safety = ToolSafety.NETWORK
        override val parameters = Schema.obj(
            properties = mapOf(
                "action" to Schema.str("操作", enum = listOf("wait", "status", "logs", "artifacts", "cancel")),
                "run_id" to Schema.str("运行 id；留空用本会话最近一次"),
                "tail_lines" to Schema.int("logs 时返回末尾多少行，默认 100，上限 500", min = 10, max = 500),
            ),
            required = listOf("action"),
        )

        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
            val action = args.strOf("action")?.lowercase()
                ?: return ToolResult.fail("缺少 action 参数，可选：wait / status / logs / artifacts / cancel。")
            // 先校验动作，再去找 run —— 参数写错时应该立刻说清楚，
            // 而不是先报一句"找不到运行记录"把人带偏
            if (action !in ACTIONS) {
                return ToolResult.fail("不支持的 action：$action。可选：wait / status / logs / artifacts / cancel。")
            }

            val api = ctx.github ?: return ToolResult.fail("云端编译不可用（当前环境没有 GitHub 通道）。")
            val settings = ctx.settings()
            val repo = CloudTargets.normalizeRepo(settings.cloudRepo)
                ?: return ToolResult.fail(
                    "「目标仓库」填写有误：`${settings.cloudRepo.ifBlank { "（空）" }}`。" +
                        "要写成 owner/repo，例如 dsdzm/DSH-Watch。"
                )

            if (!settings.cloudBuildEnabled) return ToolResult.fail("云端编译未开启")
            val runId = if ("run_id" in args) args.strOf("run_id")?.trim()?.toLongOrNull()?.takeIf { it > 0 }
                ?: return ToolResult.fail("请提供有效的 run_id")
            else ctx.cloudRuns?.list(ctx.sessionDir)?.lastOrNull { it.repo.equals(repo, true) }?.runId
                ?: return ToolResult.fail("本会话没有该仓库的 cloud_build 记录，请明确指定 run_id。")

            return try {
                if (action == "logs" || action == "artifacts") {
                    val known = ctx.cloudRuns?.findByRunId(ctx.sessionDir, runId)
                    if (known?.settled != true || !known.repo.equals(repo, true)) {
                        val current = api.getRun(repo, runId)
                        ctx.cloudRuns?.put(ctx.sessionDir, current)
                        if (!current.settled) return pending(current)
                    }
                }
                when (action) {
                    "status", "wait" -> {
                        val initial = api.getRun(repo, runId)
                        val record = if (action == "status") {
                            ctx.cloudRuns?.put(ctx.sessionDir, initial)
                            initial
                        } else monitor(api, repo, initial, settings.cloudPollTimeoutSec.coerceIn(30, 3600), ctx)
                        if (!record.settled) return pending(record)
                        if (action == "wait" && record.conclusion != "success") {
                            return ToolResult.fail(formatRun(record) + "\n" + latestJobLogTail(api, repo, runId, 80).orEmpty())
                        }
                        val jobs = runCatching { api.listJobs(repo, runId) }.getOrDefault(emptyList())
                        ToolResult.ok(formatRun(record) + "\n" + formatJobs(jobs))
                    }

                    "logs" -> {
                        val lines = (args.intOf("tail_lines") ?: 100).coerceIn(10, 500)
                        val jobs = api.listJobs(repo, runId)
                        if (jobs.isEmpty()) {
                            ToolResult.fail("这次运行还没有 job（可能仍在排队）。稍后再试。")
                        } else {
                            val target = jobs.firstOrNull { it.conclusion == "failure" } ?: jobs.first()
                            val log = api.jobLog(repo, target.id, lines)
                            ToolResult.ok("job：${target.name}\n$log")
                        }
                    }

                    "artifacts" -> {
                        val record = ctx.cloudRuns?.findByRunId(ctx.sessionDir, runId)
                            ?: api.getRun(repo, runId)
                        val result = collectArtifacts(api, repo, record, ctx)
                        if (result == null) {
                            ToolResult.fail("这次运行没有可下载的产物（可能失败了、或者模板没有上传产物）。")
                        } else if (result.second == null) {
                            ToolResult.fail(result.first)
                        } else {
                            ToolResult.ok(result.first, result.second.orEmpty())
                        }
                    }

                    "cancel" -> {
                        val record = api.getRun(repo, runId)
                        if (record.settled) {
                            ToolResult.ok("这次运行已经结束（${record.conclusion}），无需取消。\n" + formatRun(record))
                        } else if (api.cancel(repo, runId)) {
                            ToolResult.ok("已请求取消运行 $runId。云端会在几秒内停止。")
                        } else {
                            ToolResult.fail("取消请求没有被接受（可能已经结束了）。用 cloud_job(action=status) 确认。")
                        }
                    }

                    else -> ToolResult.fail("不支持的 action：$action。")
                }
            } catch (e: GitHubException) {
                ToolResult(false, "查询 #$runId 失败：${e.message}，本轮停止查询。", cloudPending = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolResult(false, "查询 #$runId 出错：${e.message ?: e::class.simpleName}，本轮停止查询。", cloudPending = true)
            }
        }

        override fun summarize(args: JsonObject): String =
            (args.strOf("action") ?: "?") + " · " + (args.strOf("run_id") ?: "最近一次")
    }

    // ------------------------------------------------------------------
    // 内部流程
    // ------------------------------------------------------------------

    /**
     * dispatch 之后把刚触发的那次运行找回来。
     *
     * 这里曾经有一个**必然失败**的判断：用 workflow 文件名（`dsh-run`）去
     * `contains` 运行的显示名（`DSH Run`）—— 文件名叫 `dsh-run.yml`，显示名却写作 `DSH Run`，
     * 于是永远匹配不上，用户看到的就是"触发成功但查不到记录"。
     * 现在改成查 **workflow 专属的 runs 端点**（GitHub 那边就过滤好了），
     * 客户端不再做任何名字判断。
     *
     * 重试 8 次 × 2.5 秒：实测运行在触发后约 1 秒出现，但网络抖动时留足余量。
     */
    private suspend fun locateRun(
        api: GitHubApi,
        repo: String,
        ref: String,
        workflow: String,
        baselineId: Long?,
        sinceMs: Long,
    ): CloudRunRecord? {
        repeat(8) { attempt ->
            runCatching { api.findRun(repo, ref, workflow, baselineId, sinceMs) }
                .getOrNull()
                ?.let { return it }
            if (attempt < 7) delay(2_500)
        }
        return null
    }

    /**
     * 定位失败的诊断信息。
     *
     * 旧版本这里只回一句"没能定位到对应的运行记录"，用户和模型都只能猜 ——
     * 真机上模型当场开始猜"是不是仓库/令牌/分支配错了"，而配置其实完全正常，
     * 猜的方向全错。所以这里把该 workflow 最近的运行直接列出来：
     * **「一条运行都没有」和「有几条但对不上」是两种完全不同的故障**，
     * 前者说明触发请求没被真正执行，后者说明匹配逻辑出了问题。
     */
    private suspend fun locateFailedMessage(
        api: GitHubApi,
        repo: String,
        workflow: String,
        baselineId: Long?,
    ): String {
        val recent = runCatching { api.recentRuns(repo, workflow, 5) }.getOrDefault(emptyList())
        val detail = if (recent.isEmpty()) {
            "该 workflow 下**没有任何运行记录**，说明触发请求虽然被接受，但运行没有建立。" +
                "常见原因：workflow 的 `on: workflow_dispatch` 与请求的 inputs 不匹配，" +
                "或该 workflow 被停用。"
        } else {
            buildString {
                append("该 workflow 最近的运行（触发前基线 run id = ${baselineId ?: "未知"}）：\n")
                recent.forEach { r ->
                    append("  · #${r.runId} 分支=${r.ref} 状态=${r.status}")
                    if (r.conclusion.isNotBlank()) append("/${r.conclusion}")
                    append(" ${formatTime(r.startedAt)}\n")
                }
            }
        }
        return "已触发 $workflow，但没能定位到对应的运行记录。\n$detail" +
            "请核对 GitHub 运行编号，后续指定 run_id。不要重复触发。"
    }

    /** 手表上显示不了长日期，够用即可 */
    private fun formatTime(ms: Long): String =
        if (ms <= 0) "时间未知"
        else SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(ms))

    private suspend fun latestJobLogTail(api: GitHubApi, repo: String, runId: Long, lines: Int): String? {
        val jobs = runCatching { api.listJobs(repo, runId) }.getOrDefault(emptyList())
        val target = jobs.firstOrNull { it.conclusion == "failure" } ?: jobs.firstOrNull() ?: return null
        return runCatching { api.jobLog(repo, target.id, lines) }.getOrNull()
    }

    /**
     * 下载并解压产物。
     *
     * 返回「给模型看的文本」和「界面产物卡片用的路径」。
     * 产物解压到当前会话的 `artifacts/<名字>/` 下 —— 和本地构建的 `dist/` 并列，
     * 用户在工作空间页能看到，也能直接导出。
     */
    private suspend fun collectArtifacts(
        api: GitHubApi,
        repo: String,
        record: CloudRunRecord,
        ctx: ToolContext,
        primaryOnly: Boolean = false,
    ): Pair<String, String?>? {
        val state = if (record.conclusion == "success") "云端成功" else "云端已结束"
        ctx.reportProgress("$state · 正在获取产物 #${record.runId}")
        val artifacts = try {
            api.listArtifacts(repo, record.runId).filterNot { primaryOnly && it.name == "gradle-profile" }
        } catch (e: java.io.IOException) {
            return "获取产物失败（${e.message}）" to null
        }
        if (artifacts.isEmpty()) return null

        val sessionDir = File(ctx.workspace.rootDir(), ctx.sessionDir)
        val baseDir = File(sessionDir, ARTIFACT_DIR)
        val text = StringBuilder("产物：\n")
        var bestFile: String? = null
        var bestSize = -1L

        withContext(Dispatchers.IO) {
            artifacts.forEach { artifact ->
                if (artifact.expired) {
                    text.append("- ${artifact.name}（已过期，GitHub 上保留期到了）\n")
                    return@forEach
                }
                baseDir.mkdirs()
                val zip = File.createTempFile("download-", ".zip", baseDir)
                val outDir = File(baseDir, artifact.name)
                val files = try {
                    require(outDir.canonicalFile.parentFile == baseDir.canonicalFile)
                    ctx.reportProgress("$state · 正在下载 ${artifact.name}")
                    api.downloadArtifact(repo, artifact.id, zip) { done, total ->
                        val size = if (total > 0) "${done * 100 / total}%" else humanSize(done)
                        ctx.reportProgress("$state · 下载 $size · ${artifact.name}")
                    }
                    ctx.reportProgress("$state · 正在解压 ${artifact.name}")
                    unzip(zip, outDir).also { require(it.isNotEmpty()) { "压缩包无有效文件" } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    text.append("- ${artifact.name}：下载失败（${e.message ?: "未知原因"}）\n")
                    return@forEach
                } finally {
                    zip.delete()
                }
                text.append("- ${artifact.name}（${files.size} 个文件，${humanSize(artifact.sizeBytes)}）")
                text.append(" → 已放到 `$ARTIFACT_DIR/${artifact.name}/`\n")

                files.filter { it.isFile }.maxByOrNull { it.length() }?.let { f ->
                    if (f.length() > bestSize) {
                        bestSize = f.length()
                        bestFile = workspaceRelative(ctx, f)
                    }
                }
            }
        }
        return text.toString() to bestFile
    }

    /** 绝对路径 → 工作空间内的相对路径（界面产物卡片要的是后者） */
    internal fun workspaceRelative(ctx: ToolContext, file: File): String = runCatching {
        ctx.workspace.rootDir().canonicalFile.toPath()
            .relativize(file.canonicalFile.toPath())
            .toString()
            .replace(File.separatorChar, '/')
    }.getOrDefault("")

    /**
     * 解压 zip。
     *
     * 目标路径做一次显式校验：虽然 Android 14 起 `ZipInputStream.getNextEntry()`
     * 已经会对 `..` / 绝对路径抛异常，但显式检查能让行为在所有版本上一致 ——
     * 这是"路径穿越"的经典入口，不能靠版本差异兜底。
     */
    internal fun unzip(zip: File, destDir: File): List<File> {
        val written = mutableListOf<File>()
        val canonicalRoot = destDir.canonicalFile
        // Actions 的 STORED 条目可以把大小放在尾部描述符，须从中央目录读取。
        ZipFile(zip).use { archive ->
            for (entry in archive.entries().asSequence()) {
                val target = File(destDir, entry.name).canonicalFile
                if (!target.path.startsWith(canonicalRoot.path + File.separator)) continue
                if (entry.isDirectory) {
                    target.mkdirs()
                    continue
                }
                target.parentFile?.mkdirs()
                val temp = File.createTempFile("extract-", ".part", target.parentFile)
                try {
                    val crc = CRC32()
                    val length = CheckedInputStream(archive.getInputStream(entry), crc).use { input ->
                        temp.outputStream().use { input.copyTo(it) }
                    }
                    require(length == entry.size && crc.value == entry.crc) { "产物校验失败" }
                    check(temp.renameTo(target)) { "产物保存失败" }
                    written += target
                } finally {
                    temp.delete()
                }
            }
        }
        return written
    }

    internal fun humanSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
        else -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    }

    internal fun formatRun(record: CloudRunRecord): String = buildString {
        append("运行 #${record.runId}")
        if (record.workflow.isNotBlank()) append("（${record.workflow}）")
        append('\n')
        append("状态：")
        append(
            when {
                !record.settled -> "${record.status.ifBlank { "排队中" }}（未结束）"
                record.conclusion == "success" -> "成功 ✅"
                record.conclusion == "cancelled" -> "已取消"
                record.conclusion == "timed_out" -> "超时"
                else -> "失败 ❌（${record.conclusion.ifBlank { "未知原因" }}）"
            }
        )
        append('\n')
        if (record.ref.isNotBlank()) append("分支：${record.ref}\n")
        if (record.htmlUrl.isNotBlank()) append("链接：${record.htmlUrl}\n")
    }

    internal fun formatJobs(jobs: List<com.dshwatch.domain.agent.cloud.JobInfo>): String {
        if (jobs.isEmpty()) return "（没有 job 信息）"
        return buildString {
            append("步骤：\n")
            jobs.forEach { job ->
                append("- ${job.name}：${job.conclusion.ifBlank { job.status }}\n")
                job.steps.forEach { step ->
                    val mark = when (step.conclusion) {
                        "success" -> "✓"
                        "failure" -> "✗"
                        "skipped" -> "–"
                        else -> "…"
                    }
                    append("    $mark ${step.name}\n")
                }
            }
        }
    }

    internal const val ARTIFACT_DIR = "artifacts"

    private val ACTIONS = setOf("wait", "status", "logs", "artifacts", "cancel")
}
