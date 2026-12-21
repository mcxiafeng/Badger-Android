package top.mcxiafeng.badger.pages.person

import android.net.Uri
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import top.mcxiafeng.badger.data.QqImportAction
import top.mcxiafeng.badger.data.QqImportCommitResult
import top.mcxiafeng.badger.data.QqImportDraft
import top.mcxiafeng.badger.data.QqImportError
import top.mcxiafeng.badger.data.QqImportException
import top.mcxiafeng.badger.data.QqImportFileError
import top.mcxiafeng.badger.data.QqImportFileException
import top.mcxiafeng.badger.data.QqImportFileSource
import top.mcxiafeng.badger.data.QqImportManageException
import top.mcxiafeng.badger.data.QqImportOptions
import top.mcxiafeng.badger.data.QqImportPlan
import top.mcxiafeng.badger.data.QqImportReceipt
import top.mcxiafeng.badger.data.QqImportRow
import top.mcxiafeng.badger.data.QqImportSkipReason
import top.mcxiafeng.badger.data.QqImportTarget
import top.mcxiafeng.badger.data.QqMailAddressListSource
import top.mcxiafeng.badger.data.QqMailLoginChain
import top.mcxiafeng.badger.data.QqMailPtlogin
import top.mcxiafeng.badger.data.QqMailWebSession
import top.mcxiafeng.badger.data.QqOptionsUpdate
import top.mcxiafeng.badger.data.QqSourceBatch
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.data.repository.QqImportRepository
import javax.inject.Inject

@HiltViewModel
internal class QAuxvImportViewModel @Inject constructor(
    private val source: QqImportFileSource,
    private val repository: QqImportRepository,
    private val scope: AccountScope,
    private val accounts: AccountStore,
    private val savedState: SavedStateHandle,
    private val mailSource: QqMailAddressListSource,
    private val mailExchange: QqMailLoginChain,
    private val mailSession: QqMailWebSession,
) : ViewModel() {
    private val current = MutableStateFlow(QAuxvImportUiState())
    val state = current.asStateFlow()
    private var work: Job? = null
    private var mailWait: Job? = null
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
        // 二选一：切到文件入口时自动放弃尚未完成的授权等待。
        abandonMailWait()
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
            return
        }
        if (launchFailed || uri == null) {
            show(screen.copy(notice = if (launchFailed) "无法打开文件选择器，请重试" else screen.notice))
            return
        }
        request(screen.copy(stage = QAuxvImportStage.Reading, notice = null), { source.read(uri) }) { batch ->
            if (batch.scopeKey != scope.key) invalidate(SPACE_CHANGED) else sourceReady(screen, batch)
        }
    }

    /** 返回拉起 QQ / TIM 的地址；当前不能发起登录时返回 null。授权结果由回调中转以事件送达 [acceptMailTicket]。 */
    fun requestMailLogin(): String? {
        val screen = current.value
        if (!active() || screen.stage != QAuxvImportStage.File || screen.discarding || savedState.contains(PICKER)) return null
        // 重复点击视为重新发起：旧等待作废，票据时间戳保证只消费新授权。
        mailWait?.cancel()
        sessionStart()
        val startedAt = System.currentTimeMillis()
        mailWait = viewModelScope.launch {
            val ticket = mailSession.events().first { it.deliveredAt >= startedAt }
            ensureActive()
            if (active()) acceptMailTicket(ticket)
        }
        Log.d(TAG, "直接拉起 QQ / TIM 完成一键授权")
        return QqMailPtlogin.qqLoginUrl()
    }

    /** 拉起 QQ / TIM 失败（未安装等）时取消等待并提示。 */
    fun cancelMailLogin(reason: String) {
        mailWait?.cancel()
        mailWait = null
        mailSession.clear()
        show(current.value.copy(notice = reason))
        Log.d(TAG, "取消一键导入，原因类别=${reason.length}")
    }

    /** 用户从 QQ / TIM 返回导入页但授权票据未到达：短暂宽限后视为放弃，解除入口锁定。 */
    fun onMailPageResumed() {
        if (mailWait == null) return
        viewModelScope.launch {
            delay(RESUME_GRACE_MS)
            if (mailWait?.isActive == true && current.value.stage == QAuxvImportStage.File) {
                Log.d(TAG, "返回导入页且授权未完成，放弃本次等待")
                abandonMailWait()
            }
        }
    }

    private fun abandonMailWait() {
        mailWait?.cancel()
        mailWait = null
        mailSession.clear()
    }

    /** 授权票据到达：沿用与文件导入相同的读取与解析链。 */
    private fun acceptMailTicket(ticket: QqMailWebSession.Ticket) {
        val screen = current.value
        if (ticket.scopeKey != scope.key) {
            Log.d(TAG, "QQ 授权票据不属于当前空间，丢弃")
            return
        }
        if (screen.stage != QAuxvImportStage.File) {
            Log.d(TAG, "授权到达时导入状态已变化，丢弃")
            return
        }
        request(screen.copy(stage = QAuxvImportStage.Reading, source = QqImportSource.MAIL, notice = null), {
            try {
                val credentials = runInterruptible(Dispatchers.IO) { mailExchange.exchange(scope.key, ticket.jumpUrl) }
                mailSource.fetch(credentials)
            } catch (failed: QqMailLoginChain.LoginFailed) {
                Log.e(TAG, "QQ 邮箱登录链失败：${failed.message}")
                throw QqImportFileException(QqImportFileError.MAIL_FETCH_FAILED)
            }
        }) { batch ->
            if (batch.scopeKey != scope.key) invalidate(SPACE_CHANGED) else sourceReady(screen, batch)
        }
    }

    private fun sessionStart() {
        mailSession.beginLogin(scope.key)
    }

    /** 读取成功即进入选择界面；选择中退出页面等同放弃，下次导入重新读取。 */
    private fun sourceReady(previous: QAuxvImportUiState, batch: QqSourceBatch) {
        if (batch.entries.isEmpty()) {
            val report = batch.report.summary()
            show(previous.copy(notice = listOf("未找到好友", report).filter(String::isNotBlank).joinToString("\n")))
            return
        }
        Log.d(TAG, "好友批次就绪，记录=${batch.entries.size}")
        val first = batch.entries.firstNotNullOfOrNull { it.group?.key }
        show(QAuxvImportUiState(QAuxvImportStage.Selection, QqImportDraft(batch), expanded = setOfNotNull(first)))
    }

    fun back() {
        val screen = current.value
        if (screen.stage == QAuxvImportStage.Saving) return
        when {
            screen.discarding -> show(screen.copy(discarding = false))
            screen.panel != null -> show(screen.copy(panel = null))
            screen.stage == QAuxvImportStage.Preview || screen.checking -> show(screen.selection())
        }
        // 选择界面与读取中不拦截系统返回：由页面直接退出，本批随之作废。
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
        mailWait?.cancel()
        mailWait = null
        savedState.remove<ArrayList<String>>(PICKER)
        mailSession.clear()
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

    // 面板管理期间保持归属面板打开：新建项自动选中，删除项清理引用，重命名按 ID 保留选择。
    // 上一次失败留在 panel.error 的文案在下一次提交时清除；编辑对话框随面板状态驱动，成功即关、失败保留供修正。

    private fun canManage(panel: QqAssignmentPanel): Boolean {
        val ready = current.value.panel === panel && !panel.loading && !panel.working && active()
        if (!ready) Log.d(TAG, "忽略已过期或进行中的归属管理")
        return ready
    }

    private fun <T> manage(
        panel: QqAssignmentPanel, read: suspend () -> T, accept: (T, QqAssignmentPanel) -> Unit,
    ) {
        if (!canManage(panel)) return
        val working = panel.copy(working = true, error = null)
        request(current.value.copy(panel = working), read) { result -> accept(result, working) }
    }

    fun openCreator(panel: QqAssignmentPanel, kind: QqManageKind) {
        if (!canManage(panel)) return
        show(current.value.copy(panel = panel.copy(editor = QqEditTarget(kind, null, null))))
    }

    fun openRenamer(panel: QqAssignmentPanel, target: QqManageTarget) {
        if (!canManage(panel)) return
        show(current.value.copy(panel = panel.copy(editor = QqEditTarget(target.kind, target.id, target.name))))
    }

    fun closeEditor(panel: QqAssignmentPanel) {
        if (current.value.panel === panel && !panel.working) {
            show(current.value.copy(panel = panel.copy(editor = null, error = null)))
        }
    }

    fun createCollection(panel: QqAssignmentPanel, name: String) = manage(panel, { repository.createCollection(name) }) { result, working ->
        showPanelOptions(result.options, working.copy(working = false, editor = null,
            value = working.value.copy(collectionId = result.createdId)))
    }

    fun renameCollection(panel: QqAssignmentPanel, id: Long, name: String) = manage(panel, { repository.renameCollection(id, name) }) { options, working ->
        showPanelOptions(options, working.copy(working = false, editor = null))
    }

    fun deleteCollection(panel: QqAssignmentPanel, id: Long) = manage(panel, { repository.deleteCollection(id) }) { options, working ->
        val value = if (working.value.collectionId == id) working.value.copy(collectionId = null) else working.value
        showPanelOptions(options, working.copy(working = false, value = value))
    }

    fun createTag(panel: QqAssignmentPanel, name: String) = manage(panel, { repository.createTag(name) }) { result, working ->
        showPanelOptions(result.options, working.copy(working = false, editor = null,
            value = working.value.copy(tagIds = working.value.tagIds + result.createdId)))
    }

    fun renameTag(panel: QqAssignmentPanel, id: Long, name: String) = manage(panel, { repository.renameTag(id, name) }) { options, working ->
        showPanelOptions(options, working.copy(working = false, editor = null))
    }

    fun deleteTag(panel: QqAssignmentPanel, id: Long) = manage(panel, { repository.deleteTag(id) }) { options, working ->
        showPanelOptions(options, working.copy(working = false,
            value = working.value.copy(tagIds = working.value.tagIds - id)))
    }

    private fun showPanelOptions(options: QqImportOptions, panel: QqAssignmentPanel) {
        show(current.value.copy(
            options = options,
            collectionLabels = options.distinctCollectionLabels(),
            panel = panel,
        ))
    }

    /** 编辑对话框被放弃时清除错误，恢复归属面板可交互。 */
    fun clearManageError(panel: QqAssignmentPanel) {
        if (current.value.panel === panel && !panel.working && !panel.loading) {
            show(current.value.copy(panel = panel.copy(error = null)))
        }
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
            show(checking.copy(stage = QAuxvImportStage.Preview, checking = false, plan = plan))
        }
    }

    private fun QqImportPlan.matches(draft: QqImportDraft): Boolean = scopeKey == scope.key &&
        batchId == draft.source.batchId && revision == draft.revision && draft.source.scopeKey == scope.key

    private fun reviewed(plan: QqImportPlan): QqImportDraft? {
        val screen = current.value
        if (screen.stage != QAuxvImportStage.Preview || screen.checking || screen.discarding || screen.plan !== plan) return null
        return screen.draft?.takeIf { plan.matches(it) && active() }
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
        savedState.remove<ArrayList<String>>(PICKER)
        show(QAuxvImportUiState(stage = QAuxvImportStage.Finished, receipt = receipt))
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
                    is QqImportManageException -> manageFailed(failure.messageText)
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

    private fun manageFailed(message: String) {
        Log.d(TAG, "归属面板管理未完成，原因=$message")
        val screen = current.value
        val panel = screen.panel as? QqAssignmentPanel ?: return show(screen.copy(notice = message))
        show(screen.copy(panel = panel.copy(loading = false, working = false, error = message)))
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
            is QqAssignmentPanel -> show(screen.copy(panel = panel.copy(loading = false, error = message, working = false)))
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
        current.value = screen
        Log.d(TAG, "导入阶段=${screen.stage}，面板=${screen.panel?.javaClass?.simpleName}，核对中=${screen.checking}")
    }

    private companion object {
        const val TAG = "QAuxvImportViewModelTester"
        const val PICKER = "qq_import_picker"
        /** 返回导入页后授权票据仍可能稍后到达（QQ 客户端写回有延迟），超时即视为放弃。 */
        const val RESUME_GRACE_MS = 2_000L
    }
}
