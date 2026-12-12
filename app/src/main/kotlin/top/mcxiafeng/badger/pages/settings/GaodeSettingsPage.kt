package top.mcxiafeng.badger.pages.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.mcxiafeng.badger.data.repository.GaodeService
import top.mcxiafeng.badger.ui.LocalFloatingBarBottomPadding
import top.mcxiafeng.badger.ui.components.DialogButtonRow
import top.mcxiafeng.badger.ui.components.TextEditingWindowDialog
import top.mcxiafeng.badger.ui.components.mergePagePadding
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.mcxiafeng.badger.ui.glass.TopAppBar
import top.mcxiafeng.badger.ui.glass.scrollTopFade
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun GaodeSettingsPage(onBack: () -> Unit) {
    val viewModel: GaodeSettingsViewModel = hiltViewModel()
    val editor by viewModel.editor.collectAsStateWithLifecycle()
    Scaffold(topBar = {
        TopAppBar(
            title = if (compactSettingsWindow()) "高德地图" else "高德地图配置",
            navigationIcon = {
                IconButton(
                    onClick = onBack,
                    minWidth = BadgerSize.minimumTouchTarget,
                    minHeight = BadgerSize.minimumTouchTarget,
                ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
            },
        )
    }) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            GaodeServiceList(padding, viewModel)
        }
    }
    editor?.let { GaodeEditorDialog(it, viewModel) }
}

@Composable
private fun GaodeServiceList(padding: PaddingValues, viewModel: GaodeSettingsViewModel) {
    val viewport = settingsViewport(padding)
    val contentPadding = mergePagePadding(viewport.contentPadding, PaddingValues(
        start = BadgerSpacing.md, end = BadgerSpacing.md,
        top = BadgerSpacing.sm + BadgerSpacing.settingsContentTopOffset,
        bottom = BadgerSpacing.lg + LocalFloatingBarBottomPadding.current,
    ))
    LazyColumn(
        modifier = viewport.modifier.widthIn(max = BadgerSize.contentMaxWidth).fillMaxSize().scrollTopFade(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.cardGap),
    ) {
        GaodeService.entries.forEach { service ->
            item(key = service.name) {
                val flow = remember(viewModel, service) { viewModel.stateFor(service) }
                val state by flow.collectAsStateWithLifecycle()
                GaodeServiceCard(service, state, viewModel)
            }
        }
        item {
            Text(
                text = "Key 按账号加密保存在本机。验证时只向对应的高德服务发送 Key 和示例国家，不读取联系人。",
                modifier = Modifier.padding(horizontal = BadgerSpacing.lg),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun GaodeServiceCard(service: GaodeService, state: GaodeServiceUiState, viewModel: GaodeSettingsViewModel) {
    val status = when (state.configured) {
        true -> "已配置"
        false -> "未配置"
        null -> if (state.busy) "正在读取…" else "重新读取"
    }
    val summary = if (service == GaodeService.Overseas) "$status · 海外权限需向高德提交工单开通" else status
    Card(insideMargin = PaddingValues()) {
        ArrowPreference(
            title = "${service.label} Web 服务 Key",
            summary = summary,
            enabled = !state.busy,
            onClick = {
                if (state.configured == null) viewModel.loadKey(service) else viewModel.editKey(service)
            },
        )
        if (state.configured == true) {
            BasicComponent(
                summary = state.message ?: "查询${service.testCountry}的下级行政区划",
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                endActions = {
                    TextButton(
                        text = "验证${service.label}",
                        enabled = !state.busy,
                        minHeight = BadgerSize.minimumTouchTarget,
                        onClick = { viewModel.testConnection(service) },
                    )
                },
            )
        } else if (state.hasError && state.message != null) {
            GaodeError(state.message, Modifier.padding(horizontal = BadgerSpacing.lg).padding(bottom = BadgerSpacing.md))
        }
    }
}

@Composable
private fun GaodeEditorDialog(editor: GaodeKeyEditor, viewModel: GaodeSettingsViewModel) {
    BackHandler(onBack = viewModel::dismissEditor)
    TextEditingWindowDialog(
        show = true,
        title = "${editor.service.label} Web 服务 Key",
        onDismissRequest = viewModel::dismissEditor,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.lg)) {
            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm),
            ) {
                GaodeKeyField(editor, viewModel::onKeyChanged)
                if (editor.replacing) {
                    Text(
                        text = if (editor.removing) "移除后，当前账号将无法使用${editor.service.label}区划查询。"
                        else "清空后可移除此 Key。",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                editor.error?.let { GaodeError(it) }
            }
            DialogButtonRow(
                onNegative = viewModel::dismissEditor,
                onPositive = viewModel::saveKey,
                positiveText = if (editor.removing) "移除" else "保存",
                positiveEnabled = editor.changed && !editor.saving,
                isDestructive = editor.removing,
            )
        }
    }
}

@Composable
private fun GaodeKeyField(editor: GaodeKeyEditor, onChange: (String) -> Unit) {
    var visible by remember(editor.service) { mutableStateOf(false) }
    val label = "${editor.service.label} Key"
    TextField(
        value = editor.draft,
        onValueChange = onChange,
        label = label,
        cornerRadius = BadgerRadius.surface,
        enabled = !editor.saving,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(
                onClick = { visible = !visible },
                minWidth = BadgerSize.minimumTouchTarget,
                minHeight = BadgerSize.minimumTouchTarget,
            ) {
                Icon(
                    imageVector = if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (visible) "隐藏$label" else "显示$label",
                )
            }
        },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
    )
}

@Composable
private fun GaodeError(message: String, modifier: Modifier = Modifier) {
    Text(
        text = message,
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.error,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}
