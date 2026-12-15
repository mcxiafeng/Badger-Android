package top.mcxiafeng.badger.pages.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.hilt.navigation.compose.hiltViewModel
import top.mcxiafeng.badger.data.repository.GaodeService
import top.mcxiafeng.badger.ui.LocalFloatingBarBottomPadding
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.mcxiafeng.badger.ui.glass.TopAppBar
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun GaodeSettingsPage(onBack: () -> Unit) {
    val viewModel: GaodeSettingsViewModel = hiltViewModel()
    val state by viewModel.state.collectAsState()
    val bottomPadding = LocalFloatingBarBottomPadding.current
    Scaffold(topBar = {
        TopAppBar(
            title = "高德地图配置",
            navigationIcon = {
                IconButton(onClick = onBack, minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                }
            },
        )
    }) { innerPadding ->
        LazyColumn(
            modifier = Modifier.padding(innerPadding),
            contentPadding = PaddingValues(start = BadgerSpacing.md, end = BadgerSpacing.md,
                top = BadgerSpacing.md, bottom = BadgerSpacing.md + bottomPadding),
            verticalArrangement = Arrangement.spacedBy(BadgerSpacing.cardGap),
        ) {
            GaodeService.entries.forEach { service ->
                item(key = service.name) {
                    Card(insideMargin = PaddingValues(BadgerSpacing.cardPadding)) {
                        GaodeSettingsForm(service, state.getValue(service), viewModel)
                    }
                }
            }
        }
    }
}

@Composable
private fun GaodeSettingsForm(service: GaodeService, state: GaodeSettingsUiState, viewModel: GaodeSettingsViewModel) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
        Text("${service.label}行政区划", style = MiuixTheme.textStyles.title4, modifier = Modifier.semantics { heading() })
        GaodeKeyHelp(service)
        if (state.initialized) {
            GaodeKeyField(service, state.apiKey, enabled = !state.busy, onChange = { viewModel.onKeyChanged(service, it) })
            Button(
                onClick = { viewModel.saveKey(service) },
                enabled = state.dirty && !state.busy,
                modifier = Modifier.fillMaxWidth(),
                minHeight = BadgerSize.minimumTouchTarget,
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) { Text("保存${service.label} Key") }
            TextButton(
                text = "测试${service.label}连接",
                enabled = !state.busy && !state.dirty && state.apiKey.isNotBlank(),
                onClick = { viewModel.testConnection(service) },
                modifier = Modifier.fillMaxWidth(),
                minHeight = BadgerSize.minimumTouchTarget,
            )
        } else if (!state.busy) {
            TextButton(text = "重试读取${service.label} Key", onClick = { viewModel.loadKey(service) },
                minHeight = BadgerSize.minimumTouchTarget, colors = ButtonDefaults.textButtonColorsPrimary())
        }
        val status = if (state.busy) "处理中…" else state.message
        if (status != null) {
            Text(text = status, style = MiuixTheme.textStyles.body2,
                color = if (state.hasError) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}

@Composable
private fun GaodeKeyHelp(service: GaodeService) {
    val help = when (service) {
        GaodeService.Domestic -> "使用高德开放平台无需数字签名的 Web 服务 Key。清空后保存可移除配置。"
        GaodeService.Overseas -> "在高德全球开放平台单独申请无需数字签名的 Web 服务 Key，提交商务工单开通海外行政区划。" +
            "请确认费用和地区名称的保存、同步及备份许可。未开通时可手动填写地区。清空后保存可移除配置。"
    }
    Text(help, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

@Composable
private fun GaodeKeyField(service: GaodeService, key: String, enabled: Boolean, onChange: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    TextField(
        value = key,
        onValueChange = onChange,
        label = "${service.label} Web 服务 Key",
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    imageVector = if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (visible) "隐藏${service.label} Key" else "显示${service.label} Key",
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}
