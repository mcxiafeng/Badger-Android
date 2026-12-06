package top.mcxiafeng.badger.pages.settings

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.data.backup.BackupCounts
import top.mcxiafeng.badger.data.backup.BackupEncryptionScope
import top.mcxiafeng.badger.data.backup.BackupOptions
import top.mcxiafeng.badger.data.backup.BackupPasswordRequiredException
import top.mcxiafeng.badger.data.backup.BackupPreview
import top.mcxiafeng.badger.data.backup.LocalBackupManager
import top.mcxiafeng.badger.data.backup.RestoreResult
import top.mcxiafeng.badger.data.sync.SyncCoordinator
import kotlinx.coroutines.CancellationException
import top.mcxiafeng.badger.utils.SafeLog
import java.io.IOException
import javax.inject.Inject

@Immutable
data class AboutBackupUiState(
    val phase: AboutBackupPhase = AboutBackupPhase.Idle,
    val preview: BackupPreview? = null,
    val event: AboutBackupEvent? = null,
    /** 导出内容选项草稿；null = 选项弹窗未打开。 */
    val exportDraft: BackupOptions? = null,
    /** 导出加密范围选择弹窗；勾选密钥时含“仅密钥”选项。 */
    val exportEncryptionVisible: Boolean = false,
    /** 选择加密后的密码输入弹窗（选“不加密”不弹）。 */
    val exportPasswordVisible: Boolean = false,
    val exportScope: BackupEncryptionScope = BackupEncryptionScope.NONE,
    /** 导出选项里是否勾选了 API 密钥（决定“仅加密密钥”是否可选）。 */
    val exportCredentialsSelected: Boolean = false,
    /** 导入密码弹窗：null 关闭；FULL=整备份加密（预览前）；CREDENTIALS=仅密钥加密（确认时）。 */
    val importPasswordMode: ImportPasswordMode? = null,
) {
    val busy: Boolean get() = phase != AboutBackupPhase.Idle
}

@Immutable
enum class AboutBackupPhase { Idle, Exporting, Parsing, Restoring }

/** 一次性结果事件；UI 消费（Toast）后必须调 [AboutBackupViewModel.consumeEvent] 复位。 */
@Immutable
sealed interface AboutBackupEvent {
    data object ExportSucceeded : AboutBackupEvent
    data class ImportSucceeded(val counts: BackupCounts) : AboutBackupEvent
    data class Failed(val message: String) : AboutBackupEvent
}

/** 导出选项弹窗的四个分组。 */
@Immutable
enum class AboutBackupOptionKind { CONTACTS_DATA, TODOS, PREFS, CREDENTIALS }

/** 导入侧两种密码弹窗的来源。 */
@Immutable
enum class ImportPasswordMode { FULL, CREDENTIALS }

@HiltViewModel
class AboutBackupViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val backup: LocalBackupManager,
    private val sync: SyncCoordinator,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AboutBackupUiState())
    val uiState: StateFlow<AboutBackupUiState> = _uiState.asStateFlow()

    private var pendingUri: Uri? = null
    private var pendingExportOptions: BackupOptions? = null
    private var pendingExportScope: BackupEncryptionScope = BackupEncryptionScope.NONE
    private var pendingExportPassword: String? = null
    private var pendingImportPassword: String? = null

    /** 打开导出内容选项弹窗（默认：数据+设置选中、密钥不选）。 */
    fun openExportOptions() {
        if (guardBusy()) return
        Log.d(TAG, "openExportOptions: 打开导出选项弹窗")
        _uiState.update {
            it.copy(exportDraft = it.exportDraft ?: BackupOptions.allExceptCredentials())
        }
    }

    /** 切换导出选项弹窗中的分组勾选。 */
    fun toggleExportOption(kind: AboutBackupOptionKind) {
        _uiState.update { state ->
            val draft = state.exportDraft ?: return@update state
            state.copy(exportDraft = when (kind) {
                AboutBackupOptionKind.CONTACTS_DATA -> draft.copy(contactsData = !(draft.contactsData ?: true))
                AboutBackupOptionKind.TODOS -> draft.copy(todos = !(draft.todos ?: true))
                AboutBackupOptionKind.PREFS -> draft.copy(prefs = !(draft.prefs ?: true))
                AboutBackupOptionKind.CREDENTIALS -> draft.copy(credentials = !(draft.credentials ?: false))
            })
        }
    }

    /**
     * 选项弹窗确认：锁定所选内容并进入加密范围选择（二次弹窗）。
     * “仅加密 API 密钥”只在勾选密钥导出时可选；随后由 UI 侧发起系统保存器。
     */
    fun confirmExportOptions() {
        val draft = _uiState.value.exportDraft ?: return
        pendingExportOptions = draft
        Log.d(TAG, "confirmExportOptions: contactsData=${draft.contactsData}、todos=${draft.todos}" +
            "、prefs=${draft.prefs}、credentials=${draft.credentials}")
        _uiState.update {
            it.copy(
                exportDraft = null,
                exportEncryptionVisible = true,
                exportScope = BackupEncryptionScope.NONE,
                exportCredentialsSelected = draft.credentials == true,
            )
        }
    }

    fun toggleExportScope(scope: BackupEncryptionScope) {
        Log.d(TAG, "toggleExportScope: $scope")
        _uiState.update { it.copy(exportScope = scope) }
    }

    /**
     * 加密范围弹窗确认：不加密直接完成（UI 随即发起系统保存器）；
     * 选择加密则进入独立密码弹窗。
     */
    fun confirmExportScope() {
        val scope = _uiState.value.exportScope
        Log.d(TAG, "confirmExportScope: $scope")
        pendingExportScope = scope
        if (scope == BackupEncryptionScope.NONE) {
            pendingExportPassword = null
            _uiState.update { it.copy(exportEncryptionVisible = false) }
        } else {
            _uiState.update { it.copy(exportEncryptionVisible = false, exportPasswordVisible = true) }
        }
    }

    /** 密码弹窗确认：密码必填（按钮已置灰防空值）；随后由 UI 侧发起系统保存器。 */
    fun confirmExportPassword(password: String) {
        Log.d(TAG, "confirmExportPassword: 已设置，scope=$pendingExportScope")
        pendingExportPassword = password
        _uiState.update { it.copy(exportPasswordVisible = false) }
    }

    /** 密码弹窗取消：回到范围选择（可改选不加密）。 */
    fun closeExportPassword() {
        Log.d(TAG, "closeExportPassword: 返回加密范围选择")
        _uiState.update { it.copy(exportPasswordVisible = false, exportEncryptionVisible = true) }
    }

    fun closeExportEncryption() {
        Log.d(TAG, "closeExportEncryption: 已取消加密选择，放弃本次导出")
        pendingExportOptions = null
        pendingExportScope = BackupEncryptionScope.NONE
        pendingExportPassword = null
        _uiState.update { it.copy(exportEncryptionVisible = false, exportPasswordVisible = false, exportScope = BackupEncryptionScope.NONE) }
    }

    fun closeExportOptions() {
        Log.d(TAG, "closeExportOptions: 已取消导出选项")
        _uiState.update { it.copy(exportDraft = null) }
    }

    /** SAF CreateDocument 回调：按用户所选内容与加密范围把当前账号备份写入所选位置。 */
    fun exportTo(uri: Uri) {
        if (guardBusy()) return
        val options = pendingExportOptions ?: BackupOptions.allExceptCredentials()
        val scope = pendingExportScope
        val password = pendingExportPassword
        pendingExportOptions = null
        pendingExportScope = BackupEncryptionScope.NONE
        pendingExportPassword = null
        Log.d(TAG, "exportTo: 开始导出（credentials=${options.credentials}、scope=$scope、encrypted=${password != null}）")
        viewModelScope.launch {
            _uiState.update { it.copy(phase = AboutBackupPhase.Exporting, event = null) }
            try {
                context.contentResolver.openOutputStream(uri)?.use { output -> backup.export(output, options, scope, password) }
                    ?: throw IOException("无法写入所选位置")
                _uiState.update { it.copy(phase = AboutBackupPhase.Idle, event = AboutBackupEvent.ExportSucceeded) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "exportTo: 导出失败", e)
                _uiState.update {
                    it.copy(phase = AboutBackupPhase.Idle, event = AboutBackupEvent.Failed(failureMessage("导出失败", e)))
                }
            }
        }
    }

    /** SAF OpenDocument 回调：只读清单校验；整备份加密时先要求密码，成功后由 preview 驱动确认弹窗。 */
    fun parseBackup(uri: Uri) {
        if (guardBusy()) return
        pendingUri = uri
        pendingImportPassword = null
        Log.d(TAG, "parseBackup: 开始解析备份清单")
        viewModelScope.launch {
            _uiState.update { it.copy(phase = AboutBackupPhase.Parsing, event = null) }
            try {
                readPreviewWithPassword(uri, null)
                _uiState.update { it.copy(phase = AboutBackupPhase.Idle) }
            } catch (e: BackupPasswordRequiredException) {
                Log.d(TAG, "parseBackup: 整备份已加密，等待密码")
                _uiState.update { it.copy(phase = AboutBackupPhase.Idle, importPasswordMode = ImportPasswordMode.FULL) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                pendingUri = null
                Log.e(TAG, "parseBackup: 解析失败", e)
                _uiState.update {
                    it.copy(phase = AboutBackupPhase.Idle, event = AboutBackupEvent.Failed(failureMessage("导入失败", e)))
                }
            }
        }
    }

    /** 整备份加密的密码确认：验证通过后展示预览（密码保留供恢复复用）。 */
    fun confirmFullArchivePassword(password: String) {
        val uri = pendingUri ?: return
        Log.d(TAG, "confirmFullArchivePassword: 验证整备份密码")
        viewModelScope.launch {
            _uiState.update { it.copy(phase = AboutBackupPhase.Parsing, importPasswordMode = null) }
            try {
                pendingImportPassword = password
                readPreviewWithPassword(uri, password)
                _uiState.update { it.copy(phase = AboutBackupPhase.Idle) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                pendingImportPassword = null
                Log.e(TAG, "confirmFullArchivePassword: 密码验证失败", e)
                _uiState.update {
                    it.copy(phase = AboutBackupPhase.Idle, event = AboutBackupEvent.Failed(failureMessage("导入失败", e)))
                }
            }
        }
    }

    private suspend fun readPreviewWithPassword(uri: Uri, password: String?) {
        val preview = context.contentResolver.openInputStream(uri)?.use { input -> backup.readPreview(input, password) }
            ?: throw IOException("无法读取所选文件")
        Log.d(TAG, "readPreview: 账号 ${SafeLog.user(preview.accountName)}、渠道 ${preview.channel}、" +
            "同账号=${preview.sameAccount}、加密=${preview.credentialsEncrypted}")
        _uiState.update { it.copy(preview = preview) }
    }

    /** 确认弹窗的覆盖导入；含加密密钥时先弹密码（密码错误不触达任何数据）。 */
    fun requestImportPassword() {
        if (pendingUri == null) return
        Log.d(TAG, "requestImportPassword: 备份密钥已加密，先验证密码")
        _uiState.update { it.copy(importPasswordMode = ImportPasswordMode.CREDENTIALS) }
    }

    fun closeImportPassword() {
        Log.d(TAG, "closeImportPassword: 已取消密码输入")
        _uiState.update { it.copy(importPasswordMode = null) }
    }

    fun confirmImportPassword(password: String) {
        _uiState.update { it.copy(importPasswordMode = null) }
        startImport(password)
    }

    /** 确认弹窗的覆盖导入；恢复是单事务，成功前不产生任何部分成功提示。 */
    fun confirmImport() {
        startImport(pendingImportPassword)
    }

    private fun startImport(password: String?) {
        val uri = pendingUri ?: return
        if (guardBusy()) return
        Log.d(TAG, "startImport: 开始覆盖导入（password=${password != null}）")
        viewModelScope.launch {
            _uiState.update { it.copy(phase = AboutBackupPhase.Restoring, preview = null, event = null) }
            try {
                val result: RestoreResult = context.contentResolver.openInputStream(uri)?.use { input -> backup.restore(input, password) }
                    ?: throw IOException("无法读取所选文件")
                if (result.syncRecommended) {
                    // 同一 remote 账号恢复后向云端核对一次；账号可能已切换，失败只记录不影响恢复
                    try {
                        sync.synchronize()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "恢复后同步失败，等待下次常规同步", e)
                    }
                }
                _uiState.update {
                    it.copy(phase = AboutBackupPhase.Idle, event = AboutBackupEvent.ImportSucceeded(result.counts))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "confirmImport: 恢复失败", e)
                _uiState.update {
                    it.copy(phase = AboutBackupPhase.Idle, event = AboutBackupEvent.Failed(failureMessage("导入失败", e)))
                }
            } finally {
                pendingUri = null
                pendingImportPassword = null
            }
        }
    }

    /** 确认弹窗外部关闭/取消共用；确认路径由 [confirmImport] 清空 preview。 */
    fun cancelImport() {
        Log.d(TAG, "cancelImport: 已取消导入，pendingUri=${pendingUri != null}")
        pendingUri = null
        pendingImportPassword = null
        _uiState.update { it.copy(preview = null) }
    }

    fun consumeEvent() {
        _uiState.update { it.copy(event = null) }
    }

    private fun guardBusy(): Boolean {
        if (_uiState.value.busy) {
            Log.w(TAG, "操作进行中，忽略重复触发：${_uiState.value.phase}")
            return true
        }
        return false
    }

    /** 校验/IO 类消息本身面向用户；其余只给统一前缀，细节进日志。 */
    private fun failureMessage(prefix: String, e: Exception): String =
        if ((e is IllegalArgumentException || e is IOException) && !e.message.isNullOrBlank()) e.message!! else prefix

    companion object {
        private const val TAG = "AboutBackupViewModelTester"
    }
}
