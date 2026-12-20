package com.dshwatch.domain.agent.cloud

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

internal data class CloudPlan(val workflow: String, val inputs: Map<String, String>, val collect: Boolean = true) {
    companion object {
        private const val INSTALL = "if [ -f package-lock.json ]; then npm ci --no-audit --no-fund; else npm install --no-audit --no-fund; fi"
        private fun run(command: String, collect: Boolean = false) = CloudPlan("dsh-run.yml", mapOf("command" to "set -eo pipefail\n$command"), collect)
        private fun android(variant: String) = CloudPlan("dsh-build.yml", mapOf("variant" to variant))
        val presets = mapOf(
            "android_debug" to android("debug"),
            "android_release" to android("release"),
            "android_check" to CloudPlan("dsh-build.yml", mapOf("variant" to "debug", "extra_tasks" to ":app:testDebugUnitTest")),
            "node_test" to run("$INSTALL\nnpm test"),
            "web_dist" to run("$INSTALL\nnpm run build\nmkdir -p dsh-out\ncp -R dist/. dsh-out/", true),
            "python_test" to run("python3 -m unittest discover -v"),
            "go_test" to run("go test ./..."),
            "rust_test" to run("cargo test"),
            "cpp" to run("mkdir -p dsh-out\ng++ -std=c++17 -O2 main.cpp -o dsh-out/main", true),
        )

        fun select(preset: String?, workflow: String?, default: String, inputs: Map<String, String>): CloudPlan {
            if (preset == null) return CloudPlan(workflow ?: default, inputs)
            val plan = requireNotNull(presets[preset]) { "未知预设 $preset，可选 ${presets.keys.joinToString()}" }
            require(workflow == null || workflow == plan.workflow) { "$preset 需要 ${plan.workflow}，请省略 workflow" }
            val allowed = when {
                preset.startsWith("android_") -> setOf("source_repo")
                preset == "node_test" || preset == "web_dist" -> setOf("node_version")
                else -> emptySet()
            }
            require(inputs.keys.all { it in allowed }) { "预设已指定编译参数。自定义命令请省略 preset。" }
            return plan.copy(inputs = plan.inputs + inputs)
        }
    }
}

/** One tool call owns the wait. Coroutine timeout includes network and backoff. */
internal suspend fun awaitCloudRun(
    initial: CloudRunRecord,
    timeoutSec: Int,
    onPoll: suspend (CloudRunRecord, Int) -> Unit = { _, _ -> },
    fetch: suspend () -> CloudRunRecord,
): CloudRunRecord {
    var last = initial
    var interval = 10_000L
    var errors = 0
    withTimeoutOrNull(timeoutSec * 1000L) {
        while (!last.settled) {
            delay(interval)
            try {
                val next = fetch()
                require(next.runId == initial.runId) { "运行编号不一致" }
                interval = 10_000L
                errors = 0
                last = next
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (e is GitHubException && e.code in 400..499 || ++errors >= 3) break
                interval = 15_000L
            }
            onPoll(last, errors)
        }
    }
    return last
}
