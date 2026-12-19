package top.mcxiafeng.badger.data.repository

import android.util.Log
import top.mcxiafeng.badger.data.AppDatabase
import top.mcxiafeng.badger.data.CONTACT_ID_SQL_BATCH_SIZE
import top.mcxiafeng.badger.data.CardCollection
import top.mcxiafeng.badger.data.ContactTagCrossRef
import top.mcxiafeng.badger.data.MY_CONTACT_ID
import top.mcxiafeng.badger.data.QAuxvFriendEntry
import top.mcxiafeng.badger.data.QqImportAction
import top.mcxiafeng.badger.data.QqImportCounts
import top.mcxiafeng.badger.data.QqImportDraft
import top.mcxiafeng.badger.data.QqImportError
import top.mcxiafeng.badger.data.QqImportException
import top.mcxiafeng.badger.data.QqImportPlan
import top.mcxiafeng.badger.data.QqImportRow
import top.mcxiafeng.badger.data.QqImportSkipReason
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.network.PlatformNetworkMethods
import java.io.File

private const val TAG = "QqImportRepositoryPlanTester"

/** 所有可变集合在进入预览时复制，界面后续编辑不能改变已审核的批次。 */
internal fun QqImportDraft.frozen(): QqImportDraft {
    val entries = source.entries.toList()
    val uins = entries.mapTo(mutableSetOf()) { it.uin }
    if (source.batchId.isBlank() || revision < 0L || selectedUins.isEmpty() || entries.size != uins.size ||
        !uins.containsAll(selectedUins) || entries.any { it.uin <= 0L || it.displayName.isBlank() }) {
        throw QqImportException(QqImportError.INVALID_DRAFT)
    }
    return copy(
        source = source.copy(entries = entries), selectedUins = selectedUins.toSet(),
        assignments = assignments.mapValues { (_, choice) -> choice.copy(tagIds = choice.tagIds.toSet()) },
        links = links.toMap(), skippedUins = skippedUins.toSet(),
    )
}

/** 除匹配全集外，所选分类自身的变化、已有成员关系和标签元数据同样使预览过期。 */
internal data class QqAssignmentBaseline(
    val collections: Map<Long, CardCollection>,
    val tags: Map<Long, Tag>,
    val memberships: Map<Long, Set<Long>>,
    val references: Map<Long, Set<ContactTagCrossRef>>,
)

internal data class QqReviewedPlan(
    val draft: QqImportDraft,
    val matches: QqImportMatches,
    val baseline: QqAssignmentBaseline,
    override val rows: List<QqImportRow>,
) : QqImportPlan {
    override val scopeKey = draft.source.scopeKey
    override val batchId = draft.source.batchId
    override val revision = draft.revision
    override val counts = QqImportCounts(
        selected = rows.size,
        created = rows.count { it.action == QqImportAction.CREATE },
        updated = rows.filter { it.action == QqImportAction.UPDATE }.map { checkNotNull(it.target).contactId }.toSet().size,
        skipped = rows.count { it.action == QqImportAction.SKIP },
    )
}

internal suspend fun AppDatabase.qqPreview(draft: QqImportDraft, directory: File): QqReviewedPlan {
    val entries = draft.source.entries.filter { it.uin in draft.selectedUins }
    val matches = qqMatches(draft)
    val assignments = assignmentBaseline(draft, entries, matches.contacts.keys)
    val reservations = draft.activeLinks().values.groupingBy { it }.eachCount()
    val rows = entries.map { entry ->
        val linked = draft.links[entry.uin]
        val owners = matches.owners.getValue(entry.uin)
        val contact = (linked ?: owners.singleOrNull())?.let(matches.contacts::get)
        val blocked = when {
            entry.uin in draft.skippedUins -> QqImportSkipReason.USER
            MY_CONTACT_ID in owners -> QqImportSkipReason.SELF
            owners.size > 1 -> QqImportSkipReason.AMBIGUOUS
            linked != null && (owners.isNotEmpty() || linked <= 0L || reservations[linked] != 1 ||
                contact == null || contact.hasQq) -> QqImportSkipReason.TARGET_UNAVAILABLE
            owners.isNotEmpty() && (contact?.account == null || contact.contact.id <= 0L) -> QqImportSkipReason.AMBIGUOUS
            else -> null
        }
        if (blocked != null) {
            QqImportRow(entry, QqImportAction.SKIP, linked = linked != null, skipReason = blocked)
        } else {
            assignments.changes(draft, entry, contact, directory)
        }
    }
    Log.d(TAG, "Calculated import differences; selected=${rows.size}")
    return QqReviewedPlan(draft, matches, assignments, rows)
}

private suspend fun AppDatabase.assignmentBaseline(
    draft: QqImportDraft, entries: List<QAuxvFriendEntry>, ids: Set<Long>,
): QqAssignmentBaseline {
    val groups = entries.filterNot { it.uin in draft.skippedUins }.map { it.group?.key }.toSet()
    val choices = groups.mapNotNull { draft.assignments[it] }
    val collectionIds = choices.mapNotNull { it.collectionId }.toSet()
    val tagIds = choices.flatMap { it.tagIds }.toSet()
    val collections = if (collectionIds.isEmpty()) emptyMap() else cardCollectionDao().getAllCollectionsOnce()
        .filter { it.id in collectionIds }.associateBy { it.id }
    val tags = if (tagIds.isEmpty()) emptyMap() else tagDao().getAllTagsOnce()
        .filter { it.id in tagIds }.associateBy { it.id }
    if (collections.keys != collectionIds || tags.keys != tagIds) {
        throw QqImportException(QqImportError.ASSIGNMENT_UNAVAILABLE)
    }
    val batches = ids.chunked(CONTACT_ID_SQL_BATCH_SIZE)
    val memberships = batches.flatMap { scanResultDao().getQqImportMemberships(it) }
        .groupBy({ it.contactId }, { it.collectionId }).mapValues { it.value.toSet() }
    val references = batches.flatMap { contactTagDao().getCrossRefsForContacts(it) }
        .groupBy { it.contactId }.mapValues { it.value.toSet() }
    return QqAssignmentBaseline(collections, tags, memberships, references)
}

private fun QqAssignmentBaseline.changes(
    draft: QqImportDraft, entry: QAuxvFriendEntry, person: QqLocalContact?, directory: File,
): QqImportRow {
    val id = person?.contact?.id
    val choice = draft.assignments[entry.group?.key]
    val collection = choice?.collectionId?.takeUnless { id != null && it in memberships[id].orEmpty() }
        ?.let(collections::getValue)
    val existing = id?.let(references::get).orEmpty().mapTo(mutableSetOf()) { it.tagId }
    val additions = choice?.tagIds.orEmpty().filterNot { it in existing }.map(tags::getValue)
    // 追加（关联或同号更新）不补资料：昵称与头像只随新建联系人写入。
    // 昵称备注优先、回退昵称，并剔除等于 QQ 号本身的值（文件里存在号码昵称，无展示意义）。
    val nickname = if (person == null) (entry.rawRemark ?: entry.rawNick)
        ?.takeIf { it.isNotBlank() && it != entry.uin.toString() } else null
    val avatarUrl = if (person == null) PlatformNetworkMethods.qqFallbackAvatarUrl(entry.uin.toString()) else null
    val addAccount = person?.hasQq != true
    val action = when {
        person == null -> QqImportAction.CREATE
        addAccount || collection != null || additions.isNotEmpty() -> QqImportAction.UPDATE
        else -> QqImportAction.SKIP
    }
    return QqImportRow(
        entry, action, target = person?.target(directory), linked = entry.uin in draft.links,
        skipReason = if (action == QqImportAction.SKIP) QqImportSkipReason.UNCHANGED else null,
        addedQq = addAccount, addedNickname = nickname, addedAvatarUrl = avatarUrl,
        addedCollection = collection, addedTags = additions,
    )
}
