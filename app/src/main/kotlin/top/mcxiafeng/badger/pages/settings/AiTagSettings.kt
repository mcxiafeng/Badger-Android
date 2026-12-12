package top.mcxiafeng.badger.pages.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import top.mcxiafeng.badger.ai.AiTagGenerator.AuthorizationTarget
import top.mcxiafeng.badger.ui.components.DialogButtonRow
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
internal fun AiOcrConsent(state: AiOcrConsentUiState, onChange: (Boolean) -> Unit) {
    val target = state.target
    val content = if (state.vision) "整张图片" else "本机提取的文字，不发送图片"
    val alternatives = if (state.fallback) "失败后可重发至同一服务的备用模型。" else ""
    Card(modifier = Modifier.fillMaxWidth()) {
        SwitchPreference(
            title = "允许 AI 拍照识别",
            summary = state.message ?: if (target == null) {
                "请先填写有效的 HTTPS 服务地址、密钥和识别模型"
            } else {
                "拍照或选图时，向 ${target.origin} 的 ${target.model} 发送$content。${alternatives}服务商可能留存内容或收费。"
            },
            checked = state.enabled,
            enabled = target != null || state.enabled,
            onCheckedChange = onChange,
        )
    }
}

@Composable
internal fun AiTagSettings(state: AiTagSettingsUiState, viewModel: AiTagSettingsViewModel) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column {
            SwitchPreference(
                title = "启用 AI 标签",
                summary = if (!state.enabled && state.message != null) state.message else "根据自我介绍推荐标签，优先复用已有标签",
                checked = state.enabled,
                onCheckedChange = viewModel::setEnabled,
            )
            if (state.enabled) {
                TagModelField(state.model, viewModel::setModel)
                TagConsent(state, viewModel::setConsent)
                ArrowPreference(
                    title = "测试 AI 标签连接",
                    summary = when {
                        state.testing -> "正在测试标签模型…"
                        state.message != null -> state.message
                        state.authorized == null -> "请先确认标签授权"
                        else -> "仅发送测试文本，不读取圈友资料或标签库"
                    },
                    enabled = state.authorized != null && !state.testing && !state.checking,
                    onClick = viewModel::testConnection,
                )
            }
        }
    }
}

/** OCR 与标签共用服务地址，预览使用实际解析结果，避免重复路径或未显示的目标变化。 */
@Composable
internal fun AiServiceAddressFields(
    address: String,
    path: String,
    resolved: String,
    onAddressChange: (String) -> Unit,
    onPathChange: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = BadgerSpacing.md),
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm),
    ) {
        Text("API 地址", style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        ServiceField(address, "https://api.openai.com/v1", onAddressChange, description = "服务地址")
        ServiceField(path, "/chat/completions", onPathChange, description = "接口路径")
        if (resolved.isNotBlank()) {
            Text(resolved, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}

@Composable
private fun ServiceField(value: String, label: String, onChange: (String) -> Unit, description: String? = null) {
    TextField(
        value = value,
        onValueChange = onChange,
        label = label,
        useLabelAsPlaceholder = description != null,
        cornerRadius = BadgerRadius.surface,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = description ?: label },
    )
}

@Composable
private fun TagModelField(model: String, onChange: (String) -> Unit) {
    Column(
        modifier = Modifier.padding(horizontal = BadgerSpacing.cardPadding, vertical = BadgerSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs),
    ) {
        ServiceField(model, "标签模型", onChange)
        Text(
            text = "沿用上方的服务地址和密钥。更换地址、密钥或标签模型后需重新授权。",
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun TagConsent(state: AiTagSettingsUiState, onChange: (AuthorizationTarget?) -> Unit) {
    val configured = state.configured
    var pending by remember(configured) { mutableStateOf<AuthorizationTarget?>(null) }
    SwitchPreference(
        title = "允许发送自我介绍和全部标签名",
        summary = when {
            state.checking -> "正在核对配置…"
            configured == null -> "请填写有效的 HTTPS 服务地址、密钥和标签模型"
            state.authorized == null -> "当前仅在本机匹配。允许后会发往 ${configured.origin}，开启自动补全后也会自动打标。"
            else -> "已授权 ${configured.origin}。开启自动补全后也会自动打标。"
        },
        checked = state.authorized != null,
        enabled = !state.checking && configured != null,
        onCheckedChange = { checked -> if (checked) pending = configured else onChange(null) },
    )
    pending?.let { shown ->
        WindowDialog(show = true, title = "允许 AI 服务生成标签？", onDismissRequest = { pending = null }) {
            Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
                Text(
                    text = "${shown.origin}\n模型 ${shown.model}\n\n" +
                        "手动推荐时，会将这位圈友的自我介绍和本账号的全部标签名称发送给该服务。开启自动补全后，也会自动发送这些信息并打标。\n\n" +
                        "标签名可能包含隐私。服务商可能留存内容或收费。授权仅限本机当前账号，可随时关闭。",
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    style = MiuixTheme.textStyles.body2,
                )
                DialogButtonRow(
                    positiveText = "允许发送",
                    onNegative = { pending = null },
                    onPositive = {
                        pending = null
                        onChange(shown)
                    },
                )
            }
        }
    }
}
