package top.mcxiafeng.badger.pages.person

import android.net.Uri
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.data.QqImportAction
import top.mcxiafeng.badger.data.QqImportCommitResult
import top.mcxiafeng.badger.data.QqImportDraft
import top.mcxiafeng.badger.data.QqImportError
import top.mcxiafeng.badger.data.QqImportException
import top.mcxiafeng.badger.data.QqImportFileError
import top.mcxiafeng.badger.data.QqImportFileException
import top.mcxiafeng.badger.data.QqImportFileSource
import top.mcxiafeng.badger.data.QqImportPlan
import top.mcxiafeng.badger.data.QqImportReceipt
import top.mcxiafeng.badger.data.QqImportRow
import top.mcxiafeng.badger.data.QqImportSkipReason
import top.mcxiafeng.badger.data.QqImportTarget
import top.mcxiafeng.badger.data.QqSourceBatch
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.data.repository.QqImportRepository
import top.mcxiafeng.badger.domain.QqEnrichmentProgress
import top.mcxiafeng.badger.domain.QqImportEnrichment
import java.security.MessageDigest
import javax.inject.Inject

@HiltViewModel
internal class QAuxvImportViewModel @Inject constructor(
    private val source: QqImportFileSource,
    private val repository: QqImportRepository,
    private val scope: AccountScope,
    private val accounts: AccountStore,
    private val savedState: SavedStateHandle,
    private val enrichment: QqImportEnrichment,
) : ViewModel() {
    private val current = MutableStateFlow(QAuxvImportUiState())
    val state = current.asStateFlow()
    private var work: Job? = null
    private var progressObserver: Job? = null
    // 只在当前草稿存活时核对来源，不保存 URI，也不把摘要写入选择器票据。
    private var draftUriDigest: ByteArray? = null
    private val selectionVersion = accounts.selectionVersion.value

    init {
        viewModelScope.launch {
            // 快速切出再切回同一空间时，scopeFlow 可能合并掉中间值。
            accounts.scopeFlow.combine(accounts.selectionVersion) { selected, version ->
                selected.key != scope.key || version != selectionVersion
            }.first { it }
            invalidate(SPACE_CHANGED)
        }
    }

    // Only the pending picker ticket survives process death. Never persist a URI, friends or a plan.
    private fun ticket(id: String, draft: QqImportDraft?) = arrayListOf(
        id, scope.key, draft?.source?.batchId.orEmpty(), draft?.revision?.toString().orEmpty(),
    )

    fun requestFile(id: String): Boolean {
        val screen = current.value
        if (!active() || screen.stage != QAuxvImportStage.File || screen.discarding || savedState.contains(PICKER)) return false
        savedState[PICKER] = ticket(id, screen.draft)
        Log.d(TAG, "打开系统选择器")
        return true
    }

    fun acceptFile(id: String, uri: Uri?, launchFailed: Boolean = false) {
        val pending = savedState.get<ArrayList<String>>(PICKER)
        if (pending?.firstOrNull() != id) {
            Log.d(TAG, "忽略已过期的选择器回调")
            return
        }
        savedState.remove<ArrayList<String>>(PICKER)
        val screen = current.value
        if (!active() || screen.stage != QAuxvImportStage.File) return
        if (pending != ticket(id, screen.draft)) {
            // 进程回收后只剩选择器票据，不把新文件套到已经失效的草稿上。
            Log.d(TAG, "选择文件期间导入草稿已失效")
            if (screen.draft == null && uri != null) {
                show(screen.copy(notice = "上次的选择已失效，请重新选择文件"))
            }
            return
        }
        if (launchFailed || uri == null) {
            show(screen.copy(notice = if (launchFailed) "无法打开文件选择器，请重试" else screen.notice))
            return
        }
        request(screen.copy(stage = QAuxvImportStage.Reading, notice = null), { source.read(uri) }) { batch ->
            if (batch.scopeKey != scope.key) invalidate(SPACE_CHANGED) else fileReady(screen, batch, uri)
        }
    }

    private fun fileReady(previous: QAuxvImportUiState, batch: QqSourceBatch, uri: Uri) {
        if (batch.entries.isEmpty()) {
            val report = batch.report.summary()
            show(previous.copy(notice = listOf("未找到好友", report).filter(String::isNotBlank).joinToString("\n")))
            return
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(uri.toString().toByteArray(Charsets.UTF_8))
        val draft = previous.draft
        // 每次读取都会生成新批次号。除批次号外，来源、账号、完整有序记录和解析报告均须一致。
        if (draft != null && draftUriDigest?.contentEquals(digest) == true &&
            draft.source.copy(batchId = batch.batchId) == batch) {
            Log.d(TAG, "重选同一好友文件，保留草稿并要求重新预览")
            val restored = draft.copy(source = batch, revision = draft.revision + 1)
            show(previous.selection().copy(draft = restored))
            return
        }
        if (draft != null) Log.d(TAG, "重选文件的来源或内容已变化，开始新批次")
        draftUriDigest = digest
        val first = batch.entries.firstNotNullOfOrNull { it.group?.key }
        show(QAuxvImportUiState(QAuxvImportStage.Selection, QqImportDraft(batch), expanded = setOfNotNull(first)))
    }

    fun resume(draft: QqImportDraft) {
        val screen = current.value
        if (screen.stage == QAuxvImportStage.File && screen.draft === draft && !savedState.contains(PICKER) && active()) {
            show(screen.copy(stage = QAuxvImportStage.Selection, notice = null))
        }
    }

    fun back() {
        val screen = current.value
        if (screen.stage == QAuxvImportStage.Saving) return
        work?.cancel()
        when {
            screen.discarding -> show(screen.copy(discarding = false))
            screen.panel != null -> show(screen.copy(panel = null))
            screen.stage == QAuxvImportStage.Preview || screen.checking -> show(screen.selection())
            screen.stage == QAuxvImportStage.File && screen.draft != null -> askDiscard()
            screen.stage == QAuxvImportStage.Selection || screen.stage == QAuxvImportStage.Reading ->
                show(screen.copy(stage = QAuxvImportStage.File, notice = null))
        }
    }

    fun askDiscard() {
        val screen = current.value
        if (screen.draft == null || screen.checking || screen.panel != null ||
            screen.stage == QAuxvImportStage.Saving) return
        show(screen.copy(discarding = true))
    }

    fun discard() {
        if (current.value.discarding) reset()
    }

    fun newBatch(receipt: QqImportReceipt) {
        if (current.value.receipt === receipt && active()) reset()
    }

    override fun onCleared() {
        // The entry is gone. A callback captured by the previous route must no longer open a result.
        reset()
        super.onCleared()
    }

    private fun reset(next: QAuxvImportUiState = QAuxvImportUiState()) {
        work?.cancel()
        progressObserver?.cancel()
        progressObserver = null
        savedState.remove<ArrayList<String>>(PICKER)
        show(next)
    }

    private fun selectable(draft: QqImportDraft): Boolean = with(current.value) {
        stage == QAuxvImportStage.Selection && this.draft === draft && !checking && !discarding && panel == null && active()
    }

    fun expand(draft: QqImportDraft, key: String) {
        if (!selectable(draft)) return
        val expanded = current.value.expanded
        show(current.value.copy(expanded = if (key in expanded) expanded - key else expanded + key))
    }

    fun toggle(draft: QqImportDraft, uin: Long) {
        if (selectable(draft) && draft.source.entries.any { it.uin == uin }) changeSelection(draft, setOf(uin))
    }

    fun toggleGroup(draft: QqImportDraft, key: String? = null) {
        if (!selectable(draft)) return
        val members = draft.source.entries.filter { key == null || it.group?.key == key }.mapTo(mutableSetOf()) { it.uin }
        if (members.isNotEmpty()) changeSelection(draft, members)
    }

    private fun changeSelection(draft: QqImportDraft, members: Set<Long>) {
        val selected = draft.selectedUins
        val next = if (selected.containsAll(members)) selected - members else selected + members
        show(current.value.copy(draft = draft.copy(revision = draft.revision + 1, selectedUins = next), notice = null))
    }

    fun assignments(draft: QqImportDraft, key: String?, bulk: Boolean) {
        if (!selectable(draft)) return
        val panel = draft.assignmentPanel(key, bulk) ?: return
        request(current.value.copy(panel = panel), { repository.options() }) { options ->
            // Missing choices remain on the draft until the user explicitly applies this panel.
            val available = panel.value.copy(
                collectionId = panel.value.collectionId?.takeIf { id -> options.collections.any { it.id == id } },
                tagIds = panel.value.tagIds.intersect(options.tags.map { it.id }.toSet()),
            )
            show(current.value.copy(options = options, collectionLabels = options.distinctCollectionLabels(),
                panel = panel.copy(loading = false, value = available)))
        }
    }

    private fun canEditAssignment(panel: QqAssignmentPanel): Boolean {
        val ready = current.value.panel === panel && !panel.loading && panel.error == null && active()
        if (!ready) Log.d(TAG, "忽略已过期或不可编辑的归属选择")
        return ready
    }

    fun editAssignment(panel: QqAssignmentPanel, next: QqAssignmentPanel) {
        if (!canEditAssignment(panel)) return
        show(current.value.copy(panel = panel.copy(keepCollection = next.keepCollection, value = next.value)))
    }

    fun applyAssignment(panel: QqAssignmentPanel) {
        val screen = current.value
        val draft = screen.draft ?: return
        if (!canEditAssignment(panel)) return
        val id = panel.value.collectionId
        if ((id != null && screen.options.collections.none { it.id == id }) ||
            !screen.options.tags.map { it.id }.containsAll(panel.value.tagIds)) {
            show(screen.copy(panel = panel.copy(error = "归属已变化，请关闭后重新选择")))
            return
        }
        show(screen.copy(draft = panel.applyTo(draft), panel = null, notice = null))
    }

    fun preview(draft: QqImportDraft) {
        if (selectable(draft) && draft.selectedUins.isNotEmpty()) checkDraft(draft)
    }

    private fun checkDraft(draft: QqImportDraft) {
        val checking = current.value.copy(draft = draft, checking = true, panel = null, notice = null)
        request(checking, { repository.preview(draft) }) { plan ->
            if (!plan.matches(draft)) {
                show(checking.selection("预览已过期，请重新预览"))
                return@request
            }
            val consent = checking.enrichmentConsent?.restrictTo(plan)
            if (checking.enrichmentConsent != null && consent == null) Log.d(TAG, "补全范围已变化，清除授权")
            show(checking.copy(stage = QAuxvImportStage.Preview, checking = false, plan = plan, enrichmentConsent = consent))
        }
    }

    private fun QqImportPlan.matches(draft: QqImportDraft): Boolean = scopeKey == scope.key &&
        batchId == draft.source.batchId && revision == draft.revision && draft.source.scopeKey == scope.key

    private fun reviewed(plan: QqImportPlan): QqImportDraft? {
        val screen = current.value
        if (screen.stage != QAuxvImportStage.Preview || screen.checking || screen.discarding || screen.plan !== plan) return null
        return screen.draft?.takeIf { plan.matches(it) && active() }
    }

    fun setEnrichment(plan: QqImportPlan, enabled: Boolean) {
        val screen = current.value
        if (reviewed(plan) == null || screen.panel != null || !plan.counts.hasWrites) return
        if (enabled == (screen.enrichmentConsent != null)) return
        val consent = if (enabled) QqEnrichmentConsent(plan.enrichmentRecipients()) else null
        Log.d(TAG, "切换本批资料补全，启用=$enabled")
        show(screen.copy(enrichmentConsent = consent))
    }

    fun linkPicker(plan: QqImportPlan, row: QqImportRow) {
        val draft = reviewed(plan) ?: return
        if (current.value.panel != null || row.action != QqImportAction.CREATE || row.target != null ||
            plan.rows.none { it === row }) return
        loadTargets(draft, QqTargetPanel(row.entry))
    }

    fun search(panel: QqTargetPanel, query: String) {
        if (current.value.panel !== panel || query == panel.query || !active()) return
        loadTargets(current.value.draft ?: return, QqTargetPanel(panel.entry, query))
    }

    fun moreTargets(panel: QqTargetPanel) {
        if (current.value.panel !== panel || panel.loading || !active()) return
        loadTargets(current.value.draft ?: return, panel.copy(loading = true, error = null))
    }

    private fun loadTargets(draft: QqImportDraft, panel: QqTargetPanel) {
        val offset = panel.nextOffset ?: return
        request(current.value.copy(panel = panel), {
            repository.targets(draft, panel.entry.uin, panel.query, offset)
        }) { page ->
            val items = (panel.items + page.items).filter { it.contactId > 0 }.distinctBy { it.contactId }
            show(current.value.copy(panel = panel.copy(items = items, loading = false, nextOffset = page.nextOffset)))
        }
    }

    fun link(panel: QqTargetPanel, target: QqImportTarget) {
        val screen = current.value
        if (screen.panel !== panel || panel.loading || target.block != null || target.contactId <= 0 ||
            panel.items.none { it === target }) {
            Log.d(TAG, "忽略已过期或不可用的关联目标")
            return
        }
        val draft = reviewed(screen.plan ?: return) ?: return
        val occupied = draft.links.any { (uin, id) ->
            id == target.contactId && uin in draft.selectedUins && uin !in draft.skippedUins
        }
        if (occupied) return
        // Reusing a target releases its old dormant link, so restoring a skipped row cannot steal it back.
        val links = draft.links.filterValues { it != target.contactId } + (panel.entry.uin to target.contactId)
        checkDraft(draft.copy(links = links, revision = draft.revision + 1))
    }

    fun unlink(plan: QqImportPlan, row: QqImportRow) {
        val draft = reviewed(plan) ?: return
        if (current.value.panel != null || row.entry.uin !in draft.links || plan.rows.none { it === row }) return
        checkDraft(draft.copy(links = draft.links - row.entry.uin, revision = draft.revision + 1))
    }

    fun toggleSkip(plan: QqImportPlan, row: QqImportRow) {
        val draft = reviewed(plan) ?: return
        if (current.value.panel != null || plan.rows.none { it === row } ||
            (row.action == QqImportAction.SKIP && row.skipReason != QqImportSkipReason.USER)) return
        val uin = row.entry.uin
        val skipped = if (uin in draft.skippedUins) draft.skippedUins - uin else draft.skippedUins + uin
        checkDraft(draft.copy(skippedUins = skipped, revision = draft.revision + 1))
    }

    fun confirm(plan: QqImportPlan) {
        val draft = reviewed(plan) ?: return
        if (current.value.panel != null || draft.selectedUins.isEmpty()) return
        val saving = current.value.copy(stage = QAuxvImportStage.Saving, plan = null, notice = null)
        request(saving, { repository.commit(plan) }) { result ->
            when (result) {
                is QqImportCommitResult.Saved -> finish(result.receipt, draft)
                QqImportCommitResult.ReviewRequired -> show(saving.selection("联系人或归属已变化，请重新预览"))
                is QqImportCommitResult.Failed -> failed(result.reason)
            }
        }
    }

    private fun finish(receipt: QqImportReceipt, draft: QqImportDraft) {
        if (receipt.batchId != draft.source.batchId || receipt.scopeKey != scope.key ||
            receipt.selectionVersion != selectionVersion) {
            invalidate("无法核对本批结果，请返回联系人查看")
            return
        }
        val consent = current.value.enrichmentConsent
        savedState.remove<ArrayList<String>>(PICKER)
        // 先消费草稿并固定本地回执。后续联网失败也不能退回保存流程。
        show(QAuxvImportUiState(stage = QAuxvImportStage.Finished, receipt = receipt))
        if (consent == null || !receipt.counts.hasWrites || !active() || current.value.receipt !== receipt) return
        if (!consent.covers(receipt)) {
            Log.d(TAG, "回执与授权范围不符，未启动补全")
            show(current.value.copy(notice = "导入对象有变化，未补全资料"))
            return
        }
        try {
            val updates = enrichment.start(receipt)
            Log.d(TAG, "已启动本批资料补全")
            if (current.value.receipt === receipt && active()) observeProgress(receipt.batchId, updates)
        } catch (failure: Exception) {
            Log.e(TAG, "资料补全启动失败，类型=${failure.javaClass.simpleName}")
            if (current.value.receipt === receipt && active()) show(current.value.copy(notice = "资料补全未能启动"))
        }
    }

    // 任务属于应用进程。仅观察当前批次，结束即退订，不在协程中留存草稿或回执。
    private fun observeProgress(batchId: String, updates: StateFlow<QqEnrichmentProgress>) {
        progressObserver = viewModelScope.launch {
            updates.first { progress ->
                if (current.value.receipt?.batchId != batchId || !active()) return@first true
                current.value = current.value.copy(enrichmentProgress = progress)
                if (progress.finished) Log.d(TAG, "资料补全结束，更新=${progress.updated}，失败=${progress.failed}，取消=${progress.cancelled}")
                progress.finished
            }
        }
    }

    fun canOpen(receipt: QqImportReceipt, id: Long): Boolean = current.value.receipt === receipt &&
        receipt.scopeKey == scope.key && id > 0 && active() &&
        receipt.rows.any { it.contactId == id && it.row.action != QqImportAction.SKIP }

    private fun <T> request(next: QAuxvImportUiState, read: suspend () -> T, accept: (T) -> Unit) {
        work?.cancel()
        show(next)
        val expected = current.value
        work = viewModelScope.launch {
            try {
                val value = read()
                ensureActive()
                if (expected === current.value && active()) accept(value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ensureActive()
                if (expected !== current.value || !active()) return@launch
                Log.e(TAG, "导入操作失败，阶段=${expected.stage}，类型=${failure.javaClass.simpleName}")
                when (failure) {
                    is QqImportFileException -> fileFailed(failure.reason)
                    is QqImportException -> failed(failure.reason)
                    else -> when (expected.stage) {
                        QAuxvImportStage.Reading -> fileFailed(QqImportFileError.UNREADABLE)
                        QAuxvImportStage.Saving -> failed(QqImportError.WRITE_FAILED)
                        else -> failed(QqImportError.READ_FAILED)
                    }
                }
            }
        }
    }

    private fun fileFailed(reason: QqImportFileError) {
        if (reason == QqImportFileError.SCOPE_CHANGED) invalidate(SPACE_CHANGED)
        else show(current.value.copy(stage = QAuxvImportStage.File, notice = reason.message()))
    }

    private fun failed(reason: QqImportError) {
        Log.d(TAG, "本次操作未完成，原因=$reason")
        if (reason == QqImportError.SCOPE_CHANGED || reason == QqImportError.ALREADY_COMMITTED) {
            invalidate(reason.message())
            return
        }
        val screen = current.value
        val message = reason.message()
        when (val panel = screen.panel) {
            is QqTargetPanel -> show(screen.copy(panel = panel.copy(loading = false, error = message)))
            is QqAssignmentPanel -> show(screen.copy(panel = panel.copy(loading = false, error = message)))
            null -> show(screen.selection(message))
        }
    }

    private fun QAuxvImportUiState.selection(message: String? = null) = copy(
        stage = QAuxvImportStage.Selection, plan = null, checking = false, panel = null, notice = message,
    )

    private fun active(): Boolean {
        if (accounts.current().key != scope.key || accounts.selectionVersion.value != selectionVersion) invalidate(SPACE_CHANGED)
        return current.value.stage != QAuxvImportStage.Invalidated
    }

    private fun invalidate(message: String) {
        reset(QAuxvImportUiState(QAuxvImportStage.Invalidated, notice = message))
    }

    private fun show(screen: QAuxvImportUiState) {
        if (screen.draft == null) draftUriDigest = null
        current.value = screen
        Log.d(TAG, "导入阶段=${screen.stage}，面板=${screen.panel?.javaClass?.simpleName}，核对中=${screen.checking}")
    }

    private companion object {
        const val TAG = "QAuxvImportViewModelTester"
        const val PICKER = "qq_import_picker"
    }
}
