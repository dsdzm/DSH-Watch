# 云端编译使用说明

> 适用版本：v1.4 起。这份文档解决一件事 —— **为什么我按直觉操作，云端总是失败。**

---

## 一、先搞清楚它到底是什么

`cloud_build` 做的事只有一件：**在你自己的 GitHub 仓库里触发一次 workflow，然后等它跑完、把产物取回来。**

所以有三件事必须先理解，否则后面每一步都会碰壁：

| 事实 | 后果 |
| --- | --- |
| 云端机器是一台**干净的 Ubuntu**，不是你手表的环境 | 预装工具版本可能变化。Android 模板固定 JDK 17，并检查 Android SDK |
| 执行目录取决于模板 | 通用命令在仓库中解包。Android 工作区模式在独立目录中解包，不检出宿主仓库 |
| 产物**不会自动回来** | 只有被 `upload-artifact` 上传的东西才会下载回手表。模板上传的是 `dsh-out/` 目录 |

最后一条是踩坑最多的地方，见第四节。

---

## 二、两个模板，分工完全不同

App 内置两个模板，装进你仓库后就是 `.github/workflows/` 下的两个文件：

| | `dsh-run.yml` | `dsh-build.yml` |
| --- | --- | --- |
| 干什么 | 跑**任意命令** | 构建工作区或指定仓库的 APK |
| 参数 | `command`（必填） | `variant`（debug/release）、`extra_tasks`、`source_repo`、客户端生成的 `workspace_zip` |
| 环境 | 基础 Ubuntu | JDK 17 + Android SDK + Gradle 缓存 |
| 不接受 | — | **不接受 `command`**，传了直接 422 |

**判断口诀**：

- 要**编 Android** → `dsh-build.yml`
- 要**跑别的东西**（Python 脚本、C 程序、Go 编译）→ `dsh-run.yml`
- 不确定 → 先想"需不需要 JDK/Android SDK"，需要就用 `dsh-build.yml`

> 升级旧模板时，在设置 → 执行与编译 → 安装 workflow 模板更新目标仓库。客户端会在提交前检查 `workspace_zip` 支持，防止工作区被忽略。

---

## 三、三个能直接抄的例子

### 3.1 跑一段 Python

```
1. write_file  path=main.py   content=<你的代码>
2. write_file  path=utils.py  content=<依赖>
3. cloud_build workflow=dsh-run.yml
              inputs={"command":"python3 main.py"}
```

工作目录里的 `main.py`、`utils.py` 会**自动打包上传**，解压到云端工作目录，然后执行那条命令。
跨文件 import、子目录（`models/user.py`）都能正常工作 —— 不需要手动把源码塞进命令里。

### 3.2 编一个 C 程序

```
1. write_file  path=main.c  content=<代码>
2. cloud_build workflow=dsh-run.yml
              inputs={"command":"gcc main.c -o main && ./main && cp main dsh-out/"}
```

注意最后那个 `cp main dsh-out/` —— 不加的话，程序编译出来了、也运行了，
但**你不会拿到那个二进制文件**（原因见第四节）。

### 3.3 构建 Android APK

```
cloud_build preset=android_debug
cloud_build preset=android_release source=repository
cloud_build preset=android_debug inputs={"source_repo":"owner/repo"}
```

三个例子分别构建本次会话工作区、目标仓库当前选定分支、指定公开仓库默认分支。工作区需包含 `app/build.gradle` 或 `app/build.gradle.kts`。产物下载到会话的 `artifacts/apk/` 下。

---

## 四、产物怎么才能回到手表

**只有被上传的东西才会回来。** 模板的做法是：

```
你的命令 → 产出文件 → 复制到 dsh-out/ → upload-artifact 上传 → 手表下载解压到 artifacts/
```

### 4.1 `dsh-run.yml` 会自动兜底

`dsh-out/` 为空时，模板会自动从这些目录收集 `apk / aab / jar / zip / tar.gz / so / exe / whl`：

```
app/build/outputs   build/outputs   build   dist   out   target/release   target/debug   bin
```

所以 `cargo build --release`、`go build`、`./gradlew assembleDebug` 这类产物在标准位置的，
通常不用手动 `cp`。但**目录不在上面这个列表里**的，还是要自己复制：

```bash
生成到 ./result/ 下 → 必须 cp result/* dsh-out/
```

### 4.2 "运行成功但没有可下载的产物"

这是最常见的一种"失败"—— 其实运行是成功的，只是没有东西上传。

App 现在会明确告诉你这句话，而不是留下一个空白的 `artifacts/`：

```
云端运行成功，但没有可下载的产物。
模板只上传 dsh-out/ 目录（为空时会自动收集 build/dist 等常见目录）。
```

**遇到它先检查两件事**：

1. 命令真的产出了文件吗？（`ls -la` 一下，日志里能看到）
2. 文件在 `dsh-out/` 或上面的自动收集目录里吗？

---

## 五、常见错误对照表

| 你看到的 | 真正的原因 | 怎么办 |
| --- | --- | --- |
| `422 Unexpected inputs provided: ["command"]` | 用了 `dsh-build.yml` 却传了 `command` | 换 `dsh-run.yml`，或去掉 `command` |
| `422 通常是分支名不存在` | 旧版 App 的兜底文案，真实原因同上 | 升级到 v1.4 修复版 |
| `运行成功但没有可下载的产物` | 产物不在 `dsh-out/`，也不在自动收集目录 | 命令末尾加 `cp <产物> dsh-out/` |
| `python: can't open file '.../main.py'` | 旧版没有自动上传工作目录 | 升级到 v1.4 |
| `./gradlew: not found` 或 `JAVA_HOME` 报错 | 缺少 wrapper 或 runner 默认 JDK 版本不兼容 | 改用 `dsh-build.yml` |
| `Could not find or load main class`（gradle 相关） | 同上 | 同上 |
| `401 / 403` | Token 无效或没有 Actions 权限 | 重新生成 PAT，勾 `repo` + `workflow` |
| `404 地址不对` | 仓库字段写成了 URL | 只写 `owner/repo` |
| 装模板报 `404 Not Found`，但「测试连接」显示仓库可访问、令牌可写 | 令牌缺 `workflow` 权限。GitHub 对 `.github/workflows/` 的写入在缺权限时回 **404 而不是 403**（回 403 等于承认该文件存在） | 经典 PAT 在 `repo` 之外补勾 `workflow`；细粒度 PAT 把 Repository permissions → **Workflows** 设为 Read and write，并确认 Repository access 包含该仓库。补权限后令牌值不变，不用重新粘贴 |
| 一直"排队中" | Actions 队列忙，或仓库的 Actions 被禁用 | 去仓库 Settings → Actions 确认已启用 |

---

## 六、工作区 Android 工程

在工作区根目录放置 Gradle 设置、构建文件和 `app` 模块。工作区使用 Gradle 8.11.1，执行 `:app:assembleDebug` 或 `:app:assembleRelease`。模板会检查 APK 的 ZIP 结构和清单，找不到对应产物时构建失败。Debug APK 可直接安装，工作区 Release 需要自行处理签名，模板不会给工作区或外部项目提供宿主仓库的签名密钥。

Android 工作区 ZIP 转为 Base64 后最多 55,000 字符。自动排除构建输出、下载产物、Gradle 缓存和常见签名文件。上传前仍需自行检查项目中是否包含敏感信息。大项目可以用 `files` 选择必要文件或显式指定仓库源码。

---

## 七、限制

| 项 | 值 | 说明 |
| --- | --- | --- |
| 单次运行上限 | 20 分钟 | 模板里 `timeout-minutes: 20` |
| 内联载荷上限 | 20,000 字符（base64 后） | 工作目录太大时用 `files` 参数只挑必要的 |
| 产物保留 | 7 天（run）/ 14 天（build） | 过期后 `cloud_job(action=artifacts)` 拿不到 |
| 并发 | 一次一个会话 | 别重复触发，查进度用 `cloud_job` |
| 费用 | 公开仓库免费 | 私有仓库消耗 Actions 分钟数 |

---

## 八、装模板

设置 → 执行与编译 → 云端编译 → **安装 workflow 模板**。

它会往你的仓库写两个文件（`dsh-run.yml` / `dsh-build.yml`），提交后 GitHub 需要十几秒索引。

> 已经在 `dsdzm/DSH-Watch` 里的模板是随仓库维护的，**不需要重复安装**。
> 但如果你仓库里的模板是旧版（没有自动收集产物那一步），重新点一次「安装 workflow 模板」会覆盖成新版。
