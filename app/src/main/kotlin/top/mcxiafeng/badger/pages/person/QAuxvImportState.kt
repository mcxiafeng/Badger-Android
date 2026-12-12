package top.mcxiafeng.badger.pages.person

import androidx.compose.runtime.Immutable
import top.mcxiafeng.badger.data.CardCollection
import top.mcxiafeng.badger.data.QAuxvFriendEntry
import top.mcxiafeng.badger.data.QqImportAction
import top.mcxiafeng.badger.data.QqImportAssignment
import top.mcxiafeng.badger.data.QqImportCounts
import top.mcxiafeng.badger.data.QqImportDraft
import top.mcxiafeng.badger.data.QqImportError
import top.mcxiafeng.badger.data.QqImportFileError
import top.mcxiafeng.badger.data.QqImportOptions
import top.mcxiafeng.badger.data.QqImportPlan
import top.mcxiafeng.badger.data.QqImportReceipt
import top.mcxiafeng.badger.data.QqImportTarget
import top.mcxiafeng.badger.data.QqSourceReport
import top.mcxiafeng.badger.domain.QqEnrichmentProgress

internal enum class QAuxvImportStage(val title: String) {
    File("导入 QQ 好友"), Reading("读取好友"), Selection("选择好友"), Preview("预览导入"),
    Saving("正在导入"), Finished("导入结果"), Invalidated("导入 QQ 好友"),
}

@Immutable
internal data class QAuxvImportUiState(
    val stage: QAuxvImportStage = QAuxvImportStage.File,
    val draft: QqImportDraft? = null,
    val expanded: Set<String> = emptySet(),
    val options: QqImportOptions = QqImportOptions(emptyList(), emptyList()),
    val collectionLabels: Map<CardCollection, String> = emptyMap(),
    val panel: QqImportPanel? = null,
    val plan: QqImportPlan? = null,
    val checking: Boolean = false,
    val receipt: QqImportReceipt? = null,
    val notice: String? = null,
    val discarding: Boolean = false,
    val enrichmentConsent: QqEnrichmentConsent? = null,
    val enrichmentProgress: QqEnrichmentProgress? = null,
) {
    val handlesBack: Boolean get() = panel == null && !discarding &&
        (draft != null || stage == QAuxvImportStage.Reading || stage == QAuxvImportStage.Saving)

    fun collectionLabel(folder: CardCollection): String = collectionLabels[folder] ?: folder.name
}

internal val QqImportCounts.hasWrites: Boolean get() = created > 0 || updated > 0

/** 授权只随当前草稿留在内存。每个 QQ 号对应预览中的目标联系人，null 表示新建。 */
@Immutable
internal data class QqEnrichmentConsent(private val recipients: Map<Long, Long?>) {
    fun restrictTo(plan: QqImportPlan): QqEnrichmentConsent? {
        val next = plan.enrichmentRecipients()
        if (next.isEmpty() || !recipients.entries.containsAll(next.entries)) return null
        return copy(recipients = next)
    }

    fun covers(receipt: QqImportReceipt): Boolean {
        val written = receipt.rows.filter { it.row.action != QqImportAction.SKIP }
        return written.isNotEmpty() && written.all { (row, id) ->
            val uin = row.entry.uin
            id != null && id > 0 && uin in recipients && recipients[uin] == row.target?.contactId &&
                (row.action == QqImportAction.CREATE || id == recipients[uin])
        }
    }
}

internal fun QqImportPlan.enrichmentRecipients(): Map<Long, Long?> = buildMap {
    for (row in rows) if (row.action != QqImportAction.SKIP) put(row.entry.uin, row.target?.contactId)
}

internal const val QQ_KEEP_FOLDER = "保持各组原有名片夹"
internal const val QQ_NO_FOLDER = "不设置"

/** 仅在同名或与操作文案冲突时补充辨认信息。实际归属始终使用原来的 ID。 */
internal fun QqImportOptions.distinctCollectionLabels(): Map<CardCollection, String> = buildMap {
    val used = collections.mapTo(mutableSetOf(QQ_KEEP_FOLDER, QQ_NO_FOLDER)) { it.name }
    for ((name, sameName) in collections.groupBy { it.name }) {
        if (sameName.size == 1 && name != QQ_KEEP_FOLDER && name != QQ_NO_FOLDER) continue
        var ordinal = 1
        for (folder in sameName.sortedBy { it.id }) {
            val hint = folder.description?.trim()?.takeIf(String::isNotEmpty) ?: "名片夹"
            var label = "$name · $hint"
            while (!used.add(label)) label = "$name · $hint ${++ordinal}"
            put(folder, label)
        }
    }
}

internal sealed interface QqImportPanel

/** 单组允许修改本次设置，批量只为勾选范围追加标签。null 键对应无分组的好友。 */
@Immutable
internal data class QqAssignmentPanel(
    val keys: Set<String?>,
    val bulk: Boolean,
    val description: String,
    val keepCollection: Boolean,
    val value: QqImportAssignment,
    val loading: Boolean = true,
    val error: String? = null,
) : QqImportPanel {
    fun applyTo(draft: QqImportDraft): QqImportDraft {
        val changes = keys.associateWith { key ->
            val previous = draft.assignments[key] ?: QqImportAssignment()
            QqImportAssignment(
                collectionId = if (bulk && keepCollection) previous.collectionId else value.collectionId,
                tagIds = if (bulk) previous.tagIds + value.tagIds else value.tagIds,
            )
        }
        return draft.copy(revision = draft.revision + 1, assignments = draft.assignments + changes)
    }
}

@Immutable
internal data class QqTargetPanel(
    val entry: QAuxvFriendEntry,
    val query: String = "",
    val items: List<QqImportTarget> = emptyList(),
    val nextOffset: Int? = 0,
    val loading: Boolean = true,
    val error: String? = null,
) : QqImportPanel

internal fun QqImportDraft.assignmentPanel(key: String?, bulk: Boolean): QqAssignmentPanel? {
    val selected = source.entries.filter { it.uin in selectedUins }
    val keys = if (bulk) selected.mapTo(linkedSetOf<String?>()) { it.group?.key } else setOf(key)
    if (keys.isEmpty()) return null
    val section = if (bulk) {
        when {
            null !in keys -> "已选 ${keys.size} 组"
            keys.size == 1 -> "无分组好友"
            else -> "已选 ${keys.size - 1} 组及无分组好友"
        }
    } else {
        val member = source.entries.firstOrNull { it.group?.key == key } ?: return null
        member.group?.name ?: "无分组好友"
    }
    val count = selected.count { it.group?.key in keys }
    val previous = if (bulk) null else assignments[key]
    val summary = if (bulk && keys.any { it != null }) "$section · $count 位好友" else "$section · 已选 $count 位好友"
    return QqAssignmentPanel(keys, bulk, summary, bulk, previous ?: QqImportAssignment())
}

internal fun QqSourceReport.summary() = buildList {
    if (duplicateRows > 0) add("已合并 $duplicateRows 条重复记录")
    if (conflictingUins > 0) add("已排除 $conflictingUins 个资料冲突的号码")
    if (invalidRows > 0) add("已排除 $invalidRows 条无效记录")
}.joinToString("，")

internal fun QqImportFileError.message() = when (this) {
    QqImportFileError.UNREADABLE -> "无法读取文件，请重新选择"
    QqImportFileError.TOO_LARGE -> "文件过大或记录过多，请分批导入"
    QqImportFileError.INVALID_FORMAT -> "无法识别好友文件，请检查格式后重新选择"
    QqImportFileError.MAIL_LIST_UNAVAILABLE -> "未能读取 QQ 好友列表，请检查邮箱登录状态并重新获取通讯录"
    QqImportFileError.SCOPE_CHANGED -> SPACE_CHANGED
}

internal const val SPACE_CHANGED = "当前空间已切换，请返回联系人重新导入"

internal fun QqImportError.message() = when (this) {
    QqImportError.SCOPE_CHANGED -> SPACE_CHANGED
    QqImportError.INVALID_DRAFT -> "好友或关联已变化，请重新选择并预览"
    QqImportError.ASSIGNMENT_UNAVAILABLE -> "名片夹或标签已变化，请重新设置归属"
    QqImportError.READ_FAILED -> "无法读取本地资料，请重试"
    QqImportError.WRITE_FAILED -> "保存失败，请重新预览后再试"
    QqImportError.ALREADY_COMMITTED -> "本批已处理，请返回联系人核对"
}
