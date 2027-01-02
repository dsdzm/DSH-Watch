package com.dshwatch.ui.screens.provider

import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.dshwatch.domain.model.BuiltinProviders
import com.dshwatch.ui.components.GhostButton
import com.dshwatch.ui.components.QrCode
import com.dshwatch.ui.components.SectionHeader
import com.dshwatch.ui.components.SettingCard
import com.dshwatch.ui.i18n.LocalStrings

private const val AGNES_PLATFORM = "https://platform.agnes-ai.cn/"

@Composable
internal fun AgnesPrivacyNotice(providerId: String) {
    if (providerId != BuiltinProviders.AGNES_ID) return
    Text(
        text = if (LocalStrings.current.isChinese) {
            "隐私提示：上游提供商 Agnes 可能会将你的对话用于模型训练。请勿发送密码、证件号码等敏感信息。"
        } else {
            "Privacy: Agnes may use your conversations to train models. Do not send passwords, ID numbers or other sensitive information."
        },
        modifier = Modifier.padding(top = 4.dp),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.error,
    )
}

@Composable
internal fun AgnesApiGuide() {
    val zh = LocalStrings.current.isChinese
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val agnes = BuiltinProviders.AGNES
    SectionHeader(if (zh) "获取个人 API Key" else "Get an API key")
    SettingCard {
        Text(
            if (zh) "申请个人 API Key 需要在 Agnes 开放平台完成实名认证。实名认证用于核实身份，不是验证是否成年。" else
                "Agnes requires real-name verification for a personal API key. This checks your identity, not whether you are an adult.",
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            if (zh) "1. 点击下方按钮或用手机扫码，注册或登录 Agnes 账号，按提示完成实名认证。" else
                "1. Open the platform or scan with your phone. Sign up or sign in and verify your identity.",
            modifier = Modifier.padding(vertical = 6.dp),
            style = MaterialTheme.typography.bodySmall,
        )
        GhostButton(
            text = if (zh) "打开 Agnes 开放平台" else "Open Agnes platform",
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                try {
                    uriHandler.openUri(AGNES_PLATFORM)
                } catch (_: IllegalArgumentException) {
                    Toast.makeText(context, if (zh) "无法打开浏览器，请用手机扫码" else "Scan with your phone instead", Toast.LENGTH_SHORT).show()
                }
            },
        )
        QrCode(AGNES_PLATFORM, Modifier.align(Alignment.CenterHorizontally).padding(vertical = 6.dp).size(116.dp))
        Text(
            if (zh) "2. 在平台控制台找到 API Key 管理，创建并复制密钥。请勿分享密钥或将它发到对话中。" else
                "2. Find API keys in the console. Create and copy a key. Never share it or paste it into chat.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            text = if (!agnes.configured) {
                if (zh) "3. 将密钥粘贴到本页上方的 API Key 栏，测试连接后保存。" else
                    "3. Paste the key into the API Key field above, test the connection and save."
            } else if (zh) {
                "3. 内置密钥不能替换。返回供应商列表，新建 OpenAI 兼容供应商，粘贴个人密钥，测试连接后保存。\n接口地址：${agnes.baseUrl}\n模型：${agnes.defaultModel}"
            } else {
                "3. The built-in key is fixed. Add an OpenAI-compatible provider, paste your key, test and save.\nBase URL: ${agnes.baseUrl}\nModel: ${agnes.defaultModel}"
            },
            modifier = Modifier.padding(vertical = 6.dp),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
