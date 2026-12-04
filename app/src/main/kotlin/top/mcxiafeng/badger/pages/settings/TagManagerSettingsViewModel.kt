package top.mcxiafeng.badger.pages.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import top.mcxiafeng.badger.data.repository.TagRepository
import javax.inject.Inject

/** 页面状态、编辑保存和批量写入统一在此处理；日志不包含标签名或搜索文字。 */
@HiltViewModel
class TagManagerSettingsViewModel @Inject constructor(
    private val tagRepository: TagRepository,
) : ViewModel() {
    private var content = TagManagerUiState.Success(tags = emptyList())
    private val _uiState = MutableStateFlow<TagManagerUiState>(TagManagerUiState.Loading)
    val uiState: StateFlow<TagManagerUiState> = _uiState.asStateFlow()
    private val _editorError = MutableStateFlow<String?>(null)
    val editorError: StateFlow<String?> = _editorError.asStateFlow()
    private val _messages = Channel<TagManagerMessage>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()
    private val writeMutex = Mutex()
    private var observation: Job? = null
    private var selectionRevision = 0L

    init {
        refresh()
    }

    fun onEvent(event: TagManagerEvent) {
        Log.d(TAG, "onEvent: ${event.javaClass.simpleName}")
        when (event) {
            is TagManagerEvent.ChangeQuery -> updateContent {
                if (query == event.query) this else copy(query = event.query, selectedIds = emptySet())
            }
            is TagManagerEvent.ChangeFilter -> updateContent {
                if (filterMode == event.mode) this else copy(filterMode = event.mode, selectedIds = emptySet())
            }
            is TagManagerEvent.ChangeSort -> updateContent { copy(sortMode = event.mode) }
            is TagManagerEvent.EnterMultiSelect -> updateContent {
                val initial = event.initialSelectedId?.takeIf { id -> visibleTags.any { it.id == id } }
                copy(multiSelect = true, selectedIds = selectedIds + listOfNotNull(initial))
            }
            TagManagerEvent.ExitMultiSelect -> updateContent { copy(multiSelect = false, selectedIds = emptySet()) }
            is TagManagerEvent.ToggleSelect -> updateContent {
                if (visibleTags.none { it.id == event.tagId }) this
                else copy(selectedIds = if (event.tagId in selectedIds) selectedIds - event.tagId else selectedIds + event.tagId)
            }
            TagManagerEvent.SelectAll -> updateContent { copy(selectedIds = visibleTags.map { it.id }.toSet()) }
            TagManagerEvent.ClearSelection -> updateContent { copy(selectedIds = emptySet()) }
            TagManagerEvent.Refresh -> refresh()
            else -> handleWriteEvent(event)
        }
    }

    private fun handleWriteEvent(event: TagManagerEvent) {
        when (event) {
            is TagManagerEvent.Create -> launchWrite("新建失败") {
                val name = validateName(event.name)
                requireUniqueName(name, null)
                tagRepository.upsertTag(name, event.colorArgb, "manual")
                sendInfo("已新建「$name」")
            }
            is TagManagerEvent.Rename -> launchWrite("重命名失败") {
                val name = validateName(event.newName)
                requireUniqueName(name, event.tagId)
                tagRepository.renameTag(event.tagId, name)
                sendInfo("已重命名")
            }
            is TagManagerEvent.SetColor -> launchWrite("改色失败") {
                tagRepository.setTagColor(event.tagId, event.colorArgb)
                sendInfo("颜色已更新")
            }
            is TagManagerEvent.SetShowDot -> launchWrite("操作失败") {
                tagRepository.setTagDotVisible(event.tagId, event.show)
            }
            is TagManagerEvent.ForceDelete -> launchWrite("删除失败") {
                val affected = tagRepository.forceDeleteTag(event.tagId).toSet()
                updateContent { copy(selectedIds = selectedIds - event.tagId) }
                sendInfo(if (affected.isEmpty()) "标签已删除" else "已删除，影响 ${affected.size} 个联系人")
            }
            is TagManagerEvent.Merge -> launchWrite("合并失败") {
                require(event.fromTagId != event.toTagId) { "源标签与目标标签不能相同" }
                tagRepository.reassignTagUsage(event.fromTagId, event.toTagId)
                updateContent { copy(selectedIds = selectedIds - event.fromTagId) }
                sendInfo("已合并")
            }
            is TagManagerEvent.BatchSetColor -> launchWrite("改色失败") {
                runBatch(event.tagIds, deleting = false) { id ->
                    tagRepository.setTagColor(id, event.colorArgb)
                    emptyList()
                }
            }
            is TagManagerEvent.BatchDelete -> launchWrite("删除失败") {
                runBatch(event.tagIds, deleting = true, action = tagRepository::forceDeleteTag)
            }
            else -> Unit
        }
    }

    /** UI 仅在返回 true 后关闭编辑器；失败时输入仍由 UI 保留。 */
    suspend fun saveTag(tagId: Long?, name: String, color: Long, showDot: Boolean): Boolean =
        runWrite("保存失败", editor = true) {
            _editorError.value = null
            tagRepository.saveTag(tagId, validateName(name), color, showDot)
            _editorError.value = null
            sendInfo(if (tagId == null) "标签已新建" else "标签已保存")
        }

    fun clearEditorError() {
        _editorError.value = null
        Log.d(TAG, "clearEditorError")
    }

    private fun refresh() {
        Log.d(TAG, "refresh: resubscribe")
        observation?.cancel()
        _uiState.value = TagManagerUiState.Loading
        observation = viewModelScope.launch {
            try {
                tagRepository.observeAllTags().collect { tags ->
                    val updated = content.copy(tags = tags)
                    val visibleIds = updated.visibleTags.map { it.id }.toSet()
                    content = updated.copy(selectedIds = content.selectedIds.intersect(visibleIds))
                    _uiState.value = content
                    Log.d(TAG, "observeAllTags: count=${tags.size}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logFailure("observeAllTags", e)
                _uiState.value = TagManagerUiState.Error(e.message ?: "加载失败，请重试")
            }
        }
    }

    private fun updateContent(transform: TagManagerUiState.Success.() -> TagManagerUiState.Success) {
        val updated = content.transform()
        if (updated.query != content.query || updated.filterMode != content.filterMode ||
            updated.selectedIds != content.selectedIds || updated.multiSelect != content.multiSelect
        ) selectionRevision++
        content = updated
        if (_uiState.value is TagManagerUiState.Success) _uiState.value = content
    }

    private fun launchWrite(failure: String, action: suspend () -> Unit) {
        // 立即获取写锁，连续点击不会在调度器中排队后重复提交。
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { runWrite(failure, action = action) }
    }

    private suspend fun runWrite(
        failure: String, editor: Boolean = false, action: suspend () -> Unit,
    ): Boolean {
        if (!writeMutex.tryLock()) {
            Log.d(TAG, "write rejected: busy")
            if (editor) reportFailure("正在处理，请稍后重试", editor = true)
            return false
        }
        updateContent { copy(isWorking = true) }
        Log.d(TAG, "write started: editor=$editor")
        return try {
            action()
            Log.d(TAG, "write completed: editor=$editor")
            true
        } catch (e: CancellationException) {
            Log.d(TAG, "write cancelled")
            throw e
        } catch (e: Exception) {
            logFailure("write", e)
            val reason = if (e is IllegalArgumentException || e is IllegalStateException) e.message else null
            reportFailure(reason ?: "$failure，请重试", editor)
            false
        } finally {
            updateContent { copy(isWorking = false) }
            writeMutex.unlock()
        }
    }

    private suspend fun runBatch(
        ids: List<Long>, deleting: Boolean, action: suspend (Long) -> List<Long>,
    ) {
        val uniqueIds = ids.distinct()
        if (uniqueIds.isEmpty()) return
        val initialRevision = selectionRevision
        val failed = mutableSetOf<Long>()
        val affected = mutableSetOf<Long>()
        for (id in uniqueIds) {
            try {
                affected.addAll(action(id))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logFailure("batch id=$id", e)
                failed += id
            }
        }
        // 不覆盖写入期间的新选择；否则保留仍可见的失败项供重试。
        if (selectionRevision == initialRevision) updateContent {
            val remaining = failed.intersect(visibleTags.map { it.id }.toSet())
            copy(selectedIds = remaining, multiSelect = remaining.isNotEmpty())
        }
        val succeeded = uniqueIds.size - failed.size
        Log.d(TAG, "batch completed: deleting=$deleting ok=$succeeded failed=${failed.size} contacts=${affected.size}")
        val actionText = if (deleting) "删除" else "更新颜色"
        val text = buildString {
            append("已$actionText $succeeded 个标签")
            if (failed.isNotEmpty()) append("，${failed.size} 个失败")
            if (deleting && affected.isNotEmpty()) append("，影响 ${affected.size} 个联系人")
        }
        if (failed.isEmpty()) sendInfo(text) else reportFailure(text)
    }

    private fun validateName(name: String): String = name.trim().also {
        require(it.isNotEmpty()) { "标签名不能为空" }
    }

    private suspend fun requireUniqueName(name: String, id: Long?) {
        val existing = tagRepository.getTagByNameIgnoreCase(name)
        require(existing == null || existing.id == id) { "已存在同名标签" }
    }

    private suspend fun sendInfo(text: String) {
        _messages.send(TagManagerMessage.Info(text))
    }

    private suspend fun reportFailure(text: String, editor: Boolean = false) {
        if (editor) _editorError.value = text
        _messages.send(TagManagerMessage.Error(text))
    }

    private fun logFailure(operation: String, error: Exception) {
        // SQLite 异常文本可能包含用户名称，日志仅保留操作与异常类型。
        Log.e(TAG, "$operation failed: ${error.javaClass.simpleName}")
    }

    private companion object {
        const val TAG = "TagManagerSettingsViewModelTester"
    }
}
