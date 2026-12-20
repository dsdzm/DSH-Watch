package com.dshwatch.domain.agent

/**
 * Agent 模式的工具使用约定。
 *
 * ## 为什么单独成对象
 *
 * 原来它是一段拼在 [com.dshwatch.domain.ChatEngine.buildSystemPrompt] 里的长字符串。
 * 每轮请求都带着它，占的 token 比所有工具描述加起来还多一截，却没人量过 ——
 * 因为它是拼出来的，既看不见全貌，也没法写测试。抽出来之后有两件事变得可行：
 *
 *  - **量化**：`PromptBudgetTest` 可以直接断言总长度，防止下次又悄悄长回来；
 *  - **去重**：这里只写「怎么用、什么时候用」，参数细节留在工具描述里，
 *    两边不再各讲一遍云端构建有哪两个模板。
 *
 * ## 压缩的取舍
 *
 * 删掉的是解释性文字（"为什么要这样"）、重复的警告、以及能在工具 schema 里
 * 一眼看到的参数名。保留的是模型**不看就会做错**的硬约束：
 * edit_file 优先、单次写入上限、notes/ 文档、本机没有 python、云端要确认。
 */
object AgentGuide {

    val PROMPT: String = """
【工具使用】
需要外部信息时直接调用工具。独立查询同轮发起，依赖结果的操作分轮执行。先 glob 定位、grep 搜索，再按行读取相关片段。

【文件】
改已有文件用 edit_file，跨文件修改合并到 edits。新建或整份重写用 write_file，追加用 append_file。单次 write_file 控制在 200 行以内，更长的先写骨架再分段追加。

【计划与记录】
复杂任务用 todo_write 跟踪里程碑。仅在用户需要或长期交接时维护 notes/，避免重复记录。

【验证】
写完代码调 build_project 做静态检查，按「文件:行号」改到通过。它**不产出可执行文件**，不要说"我在本地编译"。
本地 run_script 可一次处理多文件并验证。js 用 const fs=require('fs')，readFileSync、writeFileSync、readdirSync 和 require('assert').strictEqual；已有测试直接传 file。shell 用 sh 语法、set -e 和管道，先 command -v 确认外部命令。完整 Node/npm 用获批的云端环境。报告实际执行结果和未验证项。

【云端】
云端用 cloud_build，优先按目标选 preset。Android 默认上传当前工作区的 Gradle 工程，仅明确要求仓库构建时传 source=repository。通用模板上传选定工作文件。首次需要用户授权。客户端自动等候，未结束就告知运行编号并结束本轮，禁止循环查询或重复提交。用户要求继续等时用 cloud_job(action=wait)。

【MCP】
`mcp_` 开头的工具来自用户接的外部服务，参数会发到那台服务器。只在确实能完成任务时调用，参数只放必要字段；失败先读错误，不要原样重试。

【需要用户操作】
要用户手动做事（配 Key、开权限、看产物）时，用 open_screen / open_file / create_event 直接把界面打开，不要只在回答里写路径。
""".trimIndent()
}
