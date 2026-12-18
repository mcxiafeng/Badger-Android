package top.mcxiafeng.badger.pages.settings

import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.mcxiafeng.badger.data.backup.BACKUP_FILE_EXTENSION
import top.mcxiafeng.badger.data.backup.BackupEncryptionScope
import top.mcxiafeng.badger.data.backup.BackupOptions
import top.mcxiafeng.badger.data.backup.BACKUP_MIME_TYPE
import top.mcxiafeng.badger.data.backup.BackupPreview
import top.mcxiafeng.badger.ui.components.DialogButtonRow
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val TAG = "AboutBackupSectionTester"

/** 部分文件管理器对自定义扩展名报告通用二进制类型，一并接受，读入后再按内容校验。 */
private val IMPORT_MIME_TYPES = arrayOf(
    "application/zip", "application/octet-stream", "application/x-zip-compressed", "application/x-zip",
)

/**
 * 关于页「备份与恢复」分区：导出本机全部数据 / 从备份文件覆盖恢复。
 * 恢复前弹窗核对备份来源与数量概要；破坏性确认按钮走错误色语义。
 */
@Composable
internal fun AboutBackupSection(viewModel: AboutBackupViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(state.event) {
        val event = state.event ?: return@LaunchedEffect
        when (event) {
            AboutBackupEvent.ExportSucceeded -> Toast.makeText(context, "导出成功", Toast.LENGTH_SHORT).show()
            is AboutBackupEvent.ImportSucceeded -> Toast.makeText(
                context,
                "已恢复联系人 ${event.counts.contacts} 个、名片夹 ${event.counts.collections} 个",
                Toast.LENGTH_SHORT,
            ).show()
            is AboutBackupEvent.Failed -> Toast.makeText(context, event.message, Toast.LENGTH_SHORT).show()
        }
        viewModel.consumeEvent()
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME_TYPE)) { uri ->
        if (uri != null) viewModel.exportTo(uri) else Log.d(TAG, "导出被取消")
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.parseBackup(uri) else Log.d(TAG, "选择备份文件被取消")
    }
    // 恢复/导出是长事务，进行中拦截返回，避免误退中断
    BackHandler(enabled = state.busy) { }
    AboutSection("备份与恢复") {
        ArrowPreference(
            title = "导出数据",
            summary = if (state.phase == AboutBackupPhase.Exporting) "正在导出…" else "选择内容，生成备份文件",
            enabled = !state.busy,
            onClick = viewModel::openExportOptions,
        )
        ArrowPreference(
            title = "导入数据",
            summary = if (state.phase == AboutBackupPhase.Parsing ||
                state.phase == AboutBackupPhase.Restoring
            ) "正在恢复…" else "从备份文件恢复，覆盖现有数据",
            enabled = !state.busy,
            onClick = { importLauncher.launch(IMPORT_MIME_TYPES) },
        )
    }
    state.exportDraft?.let { draft ->
        AboutExportOptionsDialog(
            draft = draft,
            onToggle = viewModel::toggleExportOption,
            onConfirm = viewModel::confirmExportOptions,
            onDismiss = viewModel::closeExportOptions,
        )
    }
    if (state.exportEncryptionVisible) {
        AboutExportEncryptionDialog(
            scope = state.exportScope,
            credentialsSelected = state.exportCredentialsSelected,
            onScopeChange = viewModel::toggleExportScope,
            // 不加密：直接进入系统保存器；选了加密：先到独立密码弹窗
            onConfirm = {
                viewModel.confirmExportScope()
                if (state.exportScope == BackupEncryptionScope.NONE) {
                    exportLauncher.launch(defaultBackupFileName())
                }
            },
            onDismiss = viewModel::closeExportEncryption,
        )
    }
    if (state.exportPasswordVisible) {
        AboutBackupPasswordDialog(
            title = "设置密码",
            summary = if (state.exportScope == BackupEncryptionScope.FULL) "此密码将用于加密整个备份" else "此密码将用于加密备份中的 API 密钥",
            label = "密码",
            confirmText = "加密导出",
            onConfirm = { password ->
                viewModel.confirmExportPassword(password)
                exportLauncher.launch(defaultBackupFileName())
            },
            onDismiss = viewModel::closeExportPassword,
        )
    }
    val preview = state.preview
    if (preview != null) {
        AboutBackupConfirmDialog(
            preview = preview,
            onConfirm = {
                if (preview.options.credentials == true && preview.credentialsEncrypted) {
                    viewModel.requestImportPassword()
                } else {
                    viewModel.confirmImport()
                }
            },
            onDismiss = viewModel::cancelImport,
        )
    }
    when (state.importPasswordMode) {
        ImportPasswordMode.FULL -> AboutBackupPasswordDialog(
            title = "输入密码",
            summary = "该备份已加密，密码正确才能查看其中内容",
            label = "密码",
            confirmText = "解密",
            onConfirm = { password -> viewModel.confirmFullArchivePassword(password) },
            onDismiss = viewModel::closeImportPassword,
        )
        ImportPasswordMode.CREDENTIALS -> AboutBackupPasswordDialog(
            title = "输入密码",
            summary = "该备份的 API 密钥已加密，密码正确才开始覆盖导入",
            label = "密码",
            confirmText = "解密并覆盖导入",
            isDestructive = true,
            onConfirm = { password -> viewModel.confirmImportPassword(password) },
            onDismiss = viewModel::closeImportPassword,
        )
        null -> Unit
    }
}

/** 导出加密范围选择（二次弹窗）：不加密 / 仅密钥（勾选密钥时） / 整备份；密码框随选择启用。 */
/** 导出加密范围选择（二次弹窗）：不加密 / 仅密钥（勾选密钥时） / 整备份；密码在下一步独立弹窗输入。 */
@Composable
private fun AboutExportEncryptionDialog(
    scope: BackupEncryptionScope,
    credentialsSelected: Boolean,
    onScopeChange: (BackupEncryptionScope) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    WindowDialog(show = true, title = "加密备份", summary = "选择加密范围", onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
                RadioButtonPreference(
                    title = "不加密",
                    summary = "备份内容明文保存",
                    selected = scope == BackupEncryptionScope.NONE,
                    onClick = { onScopeChange(BackupEncryptionScope.NONE) },
                )
                if (credentialsSelected) {
                    RadioButtonPreference(
                        title = "仅加密 API 密钥",
                        summary = "密钥加密保存，其他内容明文",
                        selected = scope == BackupEncryptionScope.CREDENTIALS,
                        onClick = { onScopeChange(BackupEncryptionScope.CREDENTIALS) },
                    )
                }
                RadioButtonPreference(
                    title = "加密整个备份",
                    summary = "全部内容加密，导入时需输入此密码",
                    selected = scope == BackupEncryptionScope.FULL,
                    onClick = { onScopeChange(BackupEncryptionScope.FULL) },
                )
            }
            DialogButtonRow(
                negativeText = "取消",
                positiveText = "确定",
                onNegative = onDismiss,
                onPositive = onConfirm,
            )
        }
    }
}

@Composable
private fun AboutBackupPasswordDialog(
    title: String,
    summary: String,
    label: String,
    confirmText: String,
    isDestructive: Boolean = false,
    /** true = 密码必填（空值置灰确认）；false = 允许留空确认。 */
    requirePassword: Boolean = true,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val hidden = remember { PasswordVisualTransformation() }
    // 确认可用条件与按钮置灰一致，键盘「完成」共用同一路径
    val canConfirm = !requirePassword || password.isNotBlank()
    WindowDialog(show = true, title = title, summary = summary, onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md),
        ) {
            TextField(
                value = password,
                onValueChange = { password = it },
                label = label,
                singleLine = true,
                visualTransformation = if (visible) VisualTransformation.None else hidden,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { if (canConfirm) onConfirm(password) }),
                trailingIcon = {
                    IconButton(
                        onClick = { visible = !visible },
                        modifier = Modifier.sizeIn(
                            minWidth = BadgerSize.minimumTouchTarget,
                            minHeight = BadgerSize.minimumTouchTarget,
                        ),
                    ) {
                        Icon(
                            if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = if (visible) "隐藏密码" else "显示密码",
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            )
            DialogButtonRow(
                negativeText = "取消",
                positiveText = confirmText,
                onNegative = onDismiss,
                onPositive = { onConfirm(password) },
                positiveEnabled = canConfirm,
                isDestructive = isDestructive,
            )
        }
    }
}

@Composable
private fun AboutExportOptionsDialog(
    draft: BackupOptions,
    onToggle: (AboutBackupOptionKind) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    WindowDialog(show = true, title = "导出数据", summary = "选择要写入备份的内容", onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs),
        ) {
            CheckboxPreference(
                title = "联系人与名片数据",
                summary = "联系人、名片夹、标签、我的名片及头像图片",
                checked = draft.contactsData ?: true,
                onCheckedChange = { onToggle(AboutBackupOptionKind.CONTACTS_DATA) },
            )
            CheckboxPreference(
                title = "待办",
                summary = "待办事项、类型与排序",
                checked = draft.todos ?: true,
                onCheckedChange = { onToggle(AboutBackupOptionKind.TODOS) },
            )
            CheckboxPreference(
                title = "应用设置",
                summary = "AI 识别与短链服务等配置",
                checked = draft.prefs ?: true,
                onCheckedChange = { onToggle(AboutBackupOptionKind.PREFS) },
            )
            CheckboxPreference(
                title = "API 密钥",
                summary = "解密后随备份文件保存，请妥善保管文件",
                checked = draft.credentials ?: false,
                onCheckedChange = { onToggle(AboutBackupOptionKind.CREDENTIALS) },
            )
            DialogButtonRow(
                negativeText = "取消",
                positiveText = "导出",
                onNegative = onDismiss,
                onPositive = onConfirm,
            )
        }
    }
}

@Composable
private fun AboutBackupConfirmDialog(
    preview: BackupPreview,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    WindowDialog(show = true, title = "导入备份", onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md),
        ) {
            Text(
                text = "来自「${preview.accountName}」· ${preview.channel} ${preview.appVersion} · ${formatBackupTime(preview.exportTime)} 导出",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = backupScopeSummary(preview),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = backupWarningText(preview),
                style = MiuixTheme.textStyles.body2,
            )
            DialogButtonRow(
                negativeText = "取消",
                positiveText = "覆盖导入",
                onNegative = onDismiss,
                onPositive = onConfirm,
                isDestructive = true,
            )
        }
    }
}

@Composable
private fun formatBackupTime(time: Long): String = remember(time) {
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(time))
}

/** 概要只列备份实际包含的分组，未含分组如实不展示。 */
private fun backupScopeSummary(preview: BackupPreview): String = buildList {
    if (preview.options.contactsData == true) {
        add("联系人 ${preview.counts.contacts} 个、名片夹 ${preview.counts.collections} 个、标签 ${preview.counts.tags} 个")
    }
    if (preview.options.todos == true) add("待办 ${preview.counts.todos} 项")
    if (preview.options.prefs == true) add("应用设置")
    if (preview.options.credentials == true) add(if (preview.credentialsEncrypted) "API 密钥（已加密）" else "API 密钥")
}.joinToString("；")

private fun backupWarningText(preview: BackupPreview): String {
    val scope = buildList {
        if (preview.options.contactsData == true) add("联系人与名片数据")
        if (preview.options.todos == true) add("待办")
        if (preview.options.prefs == true) add("应用设置")
        if (preview.options.credentials == true) add(if (preview.credentialsEncrypted) "API 密钥（已加密）" else "API 密钥")
    }.joinToString("、")
    val untouched = buildList {
        if (preview.options.contactsData != true) add("联系人与名片数据")
        if (preview.options.todos != true) add("待办")
        if (preview.options.prefs != true) add("应用设置")
    }
    return buildString {
        append("覆盖导入将替换「${preview.targetAccountName}」的$scope，此操作不可撤销。建议先导出当前数据。")
        if (preview.options.contactsData == true) {
            append("种族只存于此设备，备份不包含此项。覆盖时，仅保留同账号下可核对为同一联系人的本机种族，其余会被清除。")
        }
        if (untouched.isNotEmpty()) append("未包含在备份中的${untouched.joinToString("、")}保持不变。")
    }
}

private fun defaultBackupFileName(): String {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.getDefault()).format(Date())
    return "Badger备份-$stamp$BACKUP_FILE_EXTENSION"
}
