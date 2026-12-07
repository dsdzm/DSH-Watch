package com.dshwatch.ui.screens.pair

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dshwatch.BuildConfig
import com.dshwatch.core.AppContainer
import com.dshwatch.domain.model.Provider
import com.dshwatch.net.dshweb.DshLink
import com.dshwatch.net.dshweb.DshSession
import com.dshwatch.net.remote.RemoteCredentials
import com.dshwatch.net.remote.RemotePairing
import com.dshwatch.net.ssh.DshSshStep
import com.dshwatch.net.ssh.SshError
import com.dshwatch.net.ssh.SshTarget
import com.dshwatch.ui.components.GhostButton
import com.dshwatch.ui.components.SwitchRow
import com.dshwatch.ui.components.TextRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「怎么连上我那台电脑」这一块表单。
 *
 * ## 为什么不是「地址 + 配对码」
 *
 * 旧版这里要用户填 dsh web 的地址和一串配对码 —— 手表上敲 43 位令牌不现实，
 * 而那个配对接口在 dsh web 上根本不存在。现在改成 SSH：主机、用户名、密码三样，
 * 电脑上开一个 sshd 就行（macOS 自带，Linux 一条 apt）。
 *
 * ## 为什么粘贴整行也要认
 *
 * 用户手里最可能有的文本是 `ssh me@192.168.1.5 -p 2222`。让他把它拆成三个框手输，
 * 小屏上改错一个字符就得重来。所以主机那一栏接受整行，粘进去自动拆开。
 */
@Composable
fun DshConnectSection(
    container: AppContainer,
    draft: Provider,
    onDraftChange: (Provider) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }

    // 不能 remember 一次就算完：断开之后按钮还写着「断开连接」，用户点了没反应
    var linked by remember { mutableStateOf(container.dshLink.mode == DshLink.Mode.SSH) }

    var remoteBusy by remember { mutableStateOf(false) }
    var remoteLinked by remember { mutableStateOf(container.dshLink.mode == DshLink.Mode.REMOTE) }
    var remoteStatus by remember { mutableStateOf("") }
    var remoteFailed by remember { mutableStateOf(false) }

    /** 走 Noise 隧道连那台电脑。凭据都是配对时落库的，这里不再问用户 */
    fun connectRemote() {
        val scopeKey = RemotePairing.SCOPE
        val identity = container.keyStore.getIdentityKey(scopeKey)
        val access = container.keyStore.getRemoteAccess(scopeKey)
        if (identity.isNullOrBlank() || access.isNullOrBlank()) {
            remoteStatus = "配对凭据不在了（重装或清理过数据？），到「设置 → 手机配对」再来一次"
            remoteFailed = true
            return
        }
        val deviceId = container.keyStore.getRemoteDeviceId(scopeKey) ?: draft.remoteDeviceId
        scope.launch {
            remoteBusy = true
            remoteFailed = false
            remoteStatus = "准备中…"
            runCatching {
                container.dshLink.connectRemote(
                    credentials = RemoteCredentials(
                        server = draft.remoteServer,
                        deviceId = deviceId,
                        hostDeviceId = draft.remoteHostId,
                        hostIdentityKey = draft.remoteHostKey,
                        accessToken = access,
                        refreshToken = container.keyStore.getRemoteRefresh(scopeKey).orEmpty(),
                    ),
                    identityKey = identity,
                    clientVersion = BuildConfig.VERSION_NAME,
                    json = container.json,
                    onTokens = { newAccess, newRefresh ->
                        container.keyStore.putRemoteAccess(scopeKey, newAccess)
                        container.keyStore.putRemoteRefresh(scopeKey, newRefresh)
                    },
                    onStep = { message ->
                        scope.launch(Dispatchers.Main.immediate) { remoteStatus = message }
                    },
                )
            }.onSuccess {
                remoteLinked = true
                linked = false
                remoteStatus = "已连接 · ${container.dshLink.describePath()}"
                remoteFailed = false
            }.onFailure {
                remoteStatus = it.message ?: it.javaClass.simpleName
                remoteFailed = true
            }
            remoteBusy = false
        }
    }

    fun connect(portOverride: Int? = null) {
        scope.launch {
            busy = true
            result = null
            failed = false
            status = "准备中…"
            val target = SshTarget(
                host = draft.sshHost.trim(),
                port = portOverride ?: draft.sshPort,
                user = draft.sshUser.trim(),
                command = draft.sshCommand.ifBlank { "dsh web" },
                cwd = draft.sshCwd.trim(),
                fingerprint = draft.sshFingerprint,
            )
            runCatching {
                container.dshLink.connect(target, password) { step, message ->
                    // onStep 在 IO 线程回调，Compose 的状态只能在主线程写
                    scope.launch(Dispatchers.Main.immediate) {
                        status = stepLabel(step) + " · " + message
                    }
                }
            }.onSuccess { link ->
                // 首次连接把指纹记下来，之后每次比对 —— 变了就说明可能有人插在中间
                onDraftChange(draft.copy(sshPort = target.port, sshFingerprint = link.fingerprint))
                linked = true
                remoteLinked = false
                val sessions = runCatching { container.dshLink.listSessions().size }.getOrDefault(-1)
                result = if (sessions >= 0) {
                    "已连接 · 远端端口 ${link.remotePort} · ${sessions} 个会话"
                } else {
                    "已连接 · 远端端口 ${link.remotePort}"
                }
                failed = false
                status = ""
            }.onFailure {
                val message = when (it) {
                    is SshError -> it.describeForUser()
                    else -> it.message ?: it.javaClass.simpleName
                }
                result = message
                failed = true
                status = ""
            }
            busy = false
        }
    }

    if (draft.remoteServer.isNotBlank() && draft.remoteHostId.isNotBlank()) {
        Text(
            text = "通过 DSH Remote 连接",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "${draft.remoteHostName.ifBlank { "电脑" }} · ${draft.remoteServer}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
        )
        Spacer(Modifier.height(5.dp))
        when {
            remoteBusy -> GhostButton(text = remoteStatus.ifBlank { "连接中…" }, modifier = Modifier.fillMaxWidth(), onClick = {})
            remoteLinked -> GhostButton(
                text = "断开 Remote",
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    container.dshLink.close()
                    remoteLinked = false
                    remoteStatus = "已断开"
                    remoteFailed = false
                },
            )
            else -> GhostButton(
                text = "通过 Remote 连接",
                modifier = Modifier.fillMaxWidth(),
                onClick = { connectRemote() },
            )
        }
        if (remoteStatus.isNotBlank() && !remoteBusy) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = remoteStatus,
                style = MaterialTheme.typography.labelSmall,
                color = if (remoteFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "或者走 SSH",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
        )
        Spacer(Modifier.height(4.dp))
    }

    Text(
        text = "手表通过 SSH 连上电脑，在那边启动 dsh web，再把端口转发回手表。" +
            "电脑上要先开 SSH（macOS：系统设置 → 通用 → 共享 → 远程登录）。",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.outline,
    )
    Spacer(Modifier.height(6.dp))

    TextRow(
        label = "电脑地址",
        value = draft.sshHost,
        placeholder = "192.168.1.5 或 粘贴 ssh 整行",
        onValueChange = { raw ->
            // 粘贴 `ssh me@host -p 2222` 也能一次拆开 —— 小屏上手输三个字段是折磨
            val (host, port) = SshTarget.parseHostInput(raw)
            val user = SshTarget.parseUserInput(raw)
            onDraftChange(
                draft.copy(
                    sshHost = host,
                    sshPort = port ?: draft.sshPort,
                    sshUser = if (user.isNotBlank()) user else draft.sshUser,
                )
            )
        },
    )
    Spacer(Modifier.height(6.dp))

    TextRow(
        label = "端口（SSH，一般 22）",
        value = draft.sshPort.toString(),
        placeholder = "22",
        keyboardType = KeyboardType.Number,
        onValueChange = { raw ->
            val n = raw.filter { it.isDigit() }.take(5).toIntOrNull()
            onDraftChange(draft.copy(sshPort = n ?: 22))
        },
    )
    Spacer(Modifier.height(6.dp))

    TextRow(
        label = "用户名",
        value = draft.sshUser,
        placeholder = "电脑上的用户名",
        onValueChange = { onDraftChange(draft.copy(sshUser = it.trim())) },
    )
    Spacer(Modifier.height(6.dp))

    TextRow(
        label = "密码",
        value = password,
        placeholder = "SSH 登录密码",
        isSecret = true,
        onValueChange = onPasswordChange,
    )
    Spacer(Modifier.height(4.dp))

    SwitchRow(
        title = "高级",
        subtitle = "启动命令与工作目录",
        checked = advanced,
        onCheckedChange = { advanced = it },
    )
    if (advanced) {
        Spacer(Modifier.height(4.dp))
        TextRow(
            label = "启动命令",
            value = draft.sshCommand,
            placeholder = "dsh web",
            onValueChange = { onDraftChange(draft.copy(sshCommand = it)) },
        )
        Spacer(Modifier.height(6.dp))
        TextRow(
            label = "工作目录",
            value = draft.sshCwd,
            placeholder = "留空 = 登录目录",
            onValueChange = { onDraftChange(draft.copy(sshCwd = it)) },
        )
        Spacer(Modifier.height(6.dp))
    }

    Spacer(Modifier.height(4.dp))
    if (busy) {
        GhostButton(text = status.ifBlank { "连接中…" }, modifier = Modifier.fillMaxWidth(), onClick = {})
    } else if (linked) {
        GhostButton(
            text = "断开连接",
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                container.dshLink.close()
                linked = false
                result = "已断开"
                failed = false
            },
        )
    } else {
        GhostButton(
            text = "连接电脑",
            modifier = Modifier.fillMaxWidth(),
            onClick = { if (!draft.sshHost.isBlank() && !draft.sshUser.isBlank()) connect() },
        )
    }

    result?.let { text ->
        Spacer(Modifier.height(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
        )
    }

    // 端口填错的概率远高于「SSH 真的开在非 22」：dsh web 的 3080/4096 被当成
    // SSH 端口时，TCP 通、握手不回，最后就是一句 Read timed out。这里给一个
    // 一键改回 22 的入口，省得用户滚回去改数字再点一次。
    if (failed && !busy && draft.sshPort != 22 && result?.contains("22") == true) {
        Spacer(Modifier.height(4.dp))
        GhostButton(
            text = "改用 22 端口再试",
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                onDraftChange(draft.copy(sshPort = 22))
                connect(portOverride = 22)
            },
        )
    }

    if (linked) {
        DshSessionPicker(
            container = container,
            draft = draft,
            onDraftChange = onDraftChange,
        )
    }
}

/**
 * 电脑上已有的会话。
 *
 * 为什么必须有这一块：DSH 的「工作目录」是**会话的属性**，不是连接的属性。
 * 手表以前每次都 `session/create` 一个新会话，那个会话的 cwd 是空的 ——
 * 于是模型第一句话就是「我的工作目录是空的」，明明电脑上那个跑在项目里的
 * 会话就在旁边。
 *
 * 绑定之后，新对话会直接把 prompt 投进这个远端会话，历史、工作目录、
 * 模型设置全都跟着它。
 */
@Composable
private fun DshSessionPicker(
    container: AppContainer,
    draft: Provider,
    onDraftChange: (Provider) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var sessions by remember { mutableStateOf<List<DshSession>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var showAll by remember { mutableStateOf(false) }

    fun load() {
        scope.launch {
            loading = true
            error = ""
            runCatching { container.dshLink.listSessions() }
                .onSuccess { sessions = it.sortedByDescending { s -> s.updatedAt } }
                .onFailure { error = it.message ?: it.javaClass.simpleName }
            loading = false
        }
    }

    // 连上就自动读一次：用户刚连完最想看的就是「我电脑上有哪些会话」
    LaunchedEffect(Unit) { load() }

    Spacer(Modifier.height(12.dp))
    Text(
        text = "电脑上的会话",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Spacer(Modifier.height(2.dp))
    Text(
        text = "选一个继续，工作目录和历史都跟着它。不选就每次新建一个空会话。",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.outline,
    )
    Spacer(Modifier.height(5.dp))

    when {
        loading -> Text(
            text = "读取中…",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
        )

        error.isNotBlank() -> Text(
            text = "读不到会话列表：$error",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
        )

        sessions.isEmpty() -> Text(
            text = "电脑上还没有会话。发第一条消息时会自动建一个。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
        )

        else -> {
            val shown = if (showAll) sessions else sessions.take(6)
            shown.forEach { s ->
                val selected = s.id == draft.lastRemoteSession
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            else MaterialTheme.colorScheme.surface.copy(alpha = 0.35f)
                        )
                        .clickable { onDraftChange(draft.copy(lastRemoteSession = s.id)) }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = s.displayTitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = s.cwd.ifBlank { "（电脑默认目录）" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (selected) {
                        Text(
                            text = "已绑定",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            if (!showAll && sessions.size > shown.size) {
                GhostButton(
                    text = "显示全部 ${sessions.size} 个",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { showAll = true },
                )
            }
            if (draft.lastRemoteSession.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                GhostButton(
                    text = "不绑定，下次新建会话",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { onDraftChange(draft.copy(lastRemoteSession = "")) },
                )
            }
            Spacer(Modifier.height(4.dp))
            GhostButton(text = "刷新列表", modifier = Modifier.fillMaxWidth(), onClick = { load() })
        }
    }
}

private fun stepLabel(step: DshSshStep): String = when (step) {
    DshSshStep.SSH -> "SSH"
    DshSshStep.LAUNCH -> "启动 dsh web"
    DshSshStep.TUNNEL -> "端口转发"
    DshSshStep.LOGIN -> "登录"
}
