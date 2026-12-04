package top.mcxiafeng.badger.pages.person

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.data.QAuxvConflictAction
import top.mcxiafeng.badger.data.QAuxvFriendEntry
import top.mcxiafeng.badger.data.QAuxvFriendImporter
import top.mcxiafeng.badger.data.QAuxvImportProgress
import top.mcxiafeng.badger.data.account.AccountScopedContext
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.mcxiafeng.badger.data.repository.ContactRepositoryImpl
import javax.inject.Inject

internal enum class QAuxvImportStage { File, Reading, Selection, Conflicts, Importing, Finished, Empty, ReadError, WriteError }

@Immutable
internal data class QAuxvImportResult(val inserted: Int, val replaced: Int, val skipped: Int, val failed: Int)

@Immutable
internal data class QAuxvImportUiState(
    val stage: QAuxvImportStage = QAuxvImportStage.File,
    val fileName: String = "好友文件",
    val entries: List<QAuxvFriendEntry> = emptyList(),
    val existing: Map<Long, Long> = emptyMap(),
    val avatarUrls: Map<Long, String> = emptyMap(),
    val checked: Set<Long> = emptySet(),
    val actions: Map<Long, QAuxvConflictAction> = emptyMap(),
    val progress: QAuxvImportProgress? = null,
    val result: QAuxvImportResult? = null,
    val notice: String? = null,
) {
    val selectedEntries: List<QAuxvFriendEntry> get() = entries.filter { it.uin in checked }
    val conflicts: List<QAuxvFriendEntry> get() = selectedEntries.filter { it.uin in existing }
    val replaceCount: Int get() = actions.values.count { it == QAuxvConflictAction.Replace }
    val skipCount: Int get() = actions.values.count { it == QAuxvConflictAction.Skip }
    val insertCount: Int get() = checked.size - replaceCount - skipCount
    val busy: Boolean get() = stage == QAuxvImportStage.Reading || stage == QAuxvImportStage.Importing
}

@HiltViewModel
internal class QAuxvImportViewModel @Inject constructor(
    private val repository: ContactRepository,
    @AccountScopedContext private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(QAuxvImportUiState())
    val state = _state.asStateFlow()
    private var readingJob: Job? = null
    private var awaitingFile = false

    fun requestFile(): Boolean {
        if (_state.value.busy || awaitingFile) return false
        awaitingFile = true
        Log.d(TAG, "Open system file picker")
        return true
    }

    fun acceptFile(uri: Uri?) {
        if (!awaitingFile) {
            Log.d(TAG, "Ignore file result without an active picker request")
            return
        }
        awaitingFile = false
        if (uri == null) Log.d(TAG, "File picker cancelled") else selectFile(uri)
    }

    private fun selectFile(uri: Uri) {
        if (_state.value.busy) return
        _state.value = QAuxvImportUiState(stage = QAuxvImportStage.Reading)
        Log.d(TAG, "Reading selected friend file")
        readingJob = viewModelScope.launch {
            try {
                val (name, entries) = withContext(Dispatchers.IO) {
                    val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: error("无法读取文件")
                    val parsed = QAuxvFriendImporter.parse(text)
                    require(parsed.map { it.uin }.distinct().size == parsed.size) { "文件内包含重复 QQ 记录" }
                    fileName(uri) to parsed
                }
                val existing = repository.findExistingQQContacts(entries)
                _state.value = QAuxvImportUiState(
                    stage = if (entries.isEmpty()) QAuxvImportStage.Empty else QAuxvImportStage.Selection,
                    fileName = name, entries = entries, existing = existing,
                    avatarUrls = entries.associate { it.uin to ContactRepositoryImpl.qqAvatarUrl(it.uin) },
                    checked = entries.map { it.uin }.toSet(),
                )
                Log.d(TAG, "File ready: entries=${entries.size}, existing=${existing.size}")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Could not prepare friend file", error)
                _state.value = QAuxvImportUiState(stage = QAuxvImportStage.ReadError)
            }
        }
    }

    private fun fileName(uri: Uri): String = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
        }?.takeIf { it.isNotBlank() } ?: "好友文件"
    } catch (error: Exception) {
        Log.w(TAG, "File display name unavailable", error)
        "好友文件"
    }

    fun toggle(uin: Long) {
        val current = _state.value
        if (current.stage != QAuxvImportStage.Selection || current.entries.none { it.uin == uin }) return
        _state.value = current.copy(checked = if (uin in current.checked) current.checked - uin else current.checked + uin)
        Log.d(TAG, "Selection changed: count=${_state.value.checked.size}")
    }

    fun toggleAll() {
        val current = _state.value
        if (current.stage != QAuxvImportStage.Selection) return
        val checked = if (current.checked.size == current.entries.size) emptySet() else current.entries.map { it.uin }.toSet()
        _state.value = current.copy(checked = checked)
        Log.d(TAG, "Bulk selection changed: count=${checked.size}")
    }

    fun continueImport() {
        val current = _state.value
        if (current.stage != QAuxvImportStage.Selection || current.checked.isEmpty()) return
        if (current.conflicts.isEmpty()) {
            commit(current)
        } else {
            _state.value = current.copy(stage = QAuxvImportStage.Conflicts,
                actions = current.conflicts.associate { it.uin to QAuxvConflictAction.Skip })
            Log.d(TAG, "Review duplicates: count=${current.conflicts.size}")
        }
    }

    fun chooseAction(uin: Long?, action: QAuxvConflictAction) {
        val current = _state.value
        if (current.stage != QAuxvImportStage.Conflicts) return
        val targets = if (uin == null) current.actions.keys else setOf(uin)
        if (action == QAuxvConflictAction.Replace && targets.any { (current.existing[it] ?: 0L) <= 0L }) {
            Log.d(TAG, "Replacement rejected for a protected target")
            return
        }
        val actions = if (uin == null) current.actions.mapValues { action }
            else if (uin in current.actions) current.actions + (uin to action) else return
        _state.value = current.copy(actions = actions)
        Log.d(TAG, "Duplicate choice changed: action=$action, batch=${uin == null}")
    }

    fun backToSelection() {
        if (_state.value.stage != QAuxvImportStage.Conflicts) return
        _state.update { it.copy(stage = QAuxvImportStage.Selection, actions = emptyMap()) }
        Log.d(TAG, "Return to friend selection")
    }

    fun cancelReading() {
        if (_state.value.stage != QAuxvImportStage.Reading) return
        readingJob?.cancel()
        _state.value = QAuxvImportUiState()
        Log.d(TAG, "File reading cancelled")
    }

    fun confirmImport() {
        val current = _state.value
        if (current.stage == QAuxvImportStage.Conflicts) commit(current)
    }

    private fun commit(current: QAuxvImportUiState) {
        val decisions = current.selectedEntries.map { entry ->
            Triple(entry, current.existing[entry.uin], current.actions[entry.uin] ?: QAuxvConflictAction.InsertAnyway)
        }
        val skipped = decisions.count { it.third == QAuxvConflictAction.Skip }
        _state.value = current.copy(stage = QAuxvImportStage.Importing, progress = null)
        Log.d(TAG, "Import started: selected=${decisions.size}, skipped=$skipped")
        viewModelScope.launch {
            var writing = false
            try {
                if (!verifyTargets(current)) return@launch
                writing = true
                val result = repository.importQAuxvFriends(decisions, context) { progress ->
                    _state.update { it.copy(progress = progress) }
                }
                // Repository includes failed writes in skipped; keep explicit skips separate in the UI.
                val summary = QAuxvImportResult(result.inserted, result.replaced, skipped, result.skipped - skipped)
                _state.update { it.copy(stage = QAuxvImportStage.Finished, result = summary, progress = null) }
                Log.d(TAG, "Import finished: $summary")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Import did not finish normally", error)
                _state.update { it.copy(stage = if (writing) QAuxvImportStage.WriteError else QAuxvImportStage.ReadError, progress = null) }
            }
        }
    }

    private suspend fun verifyTargets(current: QAuxvImportUiState): Boolean {
        val latest = repository.findExistingQQContacts(current.selectedEntries)
        if (latest == current.existing.filterKeys { it in current.checked }) return true
        val conflicts = current.selectedEntries.filter { it.uin in latest }
        _state.value = current.copy(
            stage = if (conflicts.isEmpty()) QAuxvImportStage.Selection else QAuxvImportStage.Conflicts,
            existing = current.existing.filterKeys { it !in current.checked } + latest,
            actions = conflicts.associate { it.uin to QAuxvConflictAction.Skip },
            notice = "联系人已有变化，请重新确认处理方式",
        )
        Log.d(TAG, "Duplicate targets changed before writing; returning to review")
        return false
    }

    private companion object { const val TAG = "QAuxvImportViewModelTester" }
}
