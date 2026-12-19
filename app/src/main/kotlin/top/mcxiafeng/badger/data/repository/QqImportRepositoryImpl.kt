package top.mcxiafeng.badger.data.repository

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.mcxiafeng.badger.data.AppDatabase
import top.mcxiafeng.badger.data.CardCollection
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.ContactPlatformDao
import top.mcxiafeng.badger.data.ContactTagCrossRef
import top.mcxiafeng.badger.data.QqImportAction
import top.mcxiafeng.badger.data.QqImportCommitResult
import top.mcxiafeng.badger.data.QqImportCounts
import top.mcxiafeng.badger.data.QqImportDraft
import top.mcxiafeng.badger.data.QqImportError
import top.mcxiafeng.badger.data.QqImportException
import top.mcxiafeng.badger.data.QqImportManageException
import top.mcxiafeng.badger.data.QqImportOptions
import top.mcxiafeng.badger.data.QqImportPlan
import top.mcxiafeng.badger.data.QqImportReceipt
import top.mcxiafeng.badger.data.QqImportResultRow
import top.mcxiafeng.badger.data.QqImportRow
import top.mcxiafeng.badger.data.QqImportTargetPage
import top.mcxiafeng.badger.data.QqOptionsUpdate
import top.mcxiafeng.badger.data.ScanResult
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountScopedContext
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.data.sync.workspaceTransaction
import top.mcxiafeng.badger.ocr.buildPlatformLink
import top.mcxiafeng.badger.utils.Methods
import top.mcxiafeng.badger.utils.PinyinUtils
import javax.inject.Inject

class QqImportRepositoryImpl @Inject constructor(
    private val db: AppDatabase,
    private val scope: AccountScope,
    private val store: AccountStore,
    private val collections: CollectionRepository,
    private val tags: TagRepository,
    @param:AccountScopedContext private val context: Context,
) : QqImportRepository {
    // 仅串行化本条目签发和消费计划。数据库共享锁统一由 workspaceTransaction 获取。
    private val session = Mutex()
    private var pending: QqReviewedPlan? = null
    private val completed = mutableSetOf<String>()
    private val selectionVersion = store.selectionVersion.value
    private val directory by lazy { context.filesDir.canonicalFile }

    override suspend fun options(): QqImportOptions = read(scope.key) {
        val options = QqImportOptions(db.cardCollectionDao().getAllCollectionsOnce(), db.tagDao().getAllTagsOnce())
        Log.d(TAG, "Loaded assignment options; collections=${options.collections.size} tags=${options.tags.size}")
        options
    }

    override suspend fun targets(
        draft: QqImportDraft, uin: Long, query: String, offset: Int,
    ): QqImportTargetPage = session.withLock {
        read(draft.source.scopeKey) {
            checkBatch(draft)
            if (offset < 0 || uin !in draft.selectedUins || uin in draft.skippedUins || uin in draft.links) {
                throw QqImportException(QqImportError.INVALID_DRAFT)
            }
            val reviewed = pending?.takeIf { it.draft == draft }
            val matches = reviewed?.matches ?: db.qqMatches(draft.frozen())
            if (matches.owners.getValue(uin).isNotEmpty()) throw QqImportException(QqImportError.INVALID_DRAFT)
            db.qqTargetPage(draft, uin, query, offset, directory)
        }
    }

    override suspend fun preview(draft: QqImportDraft): QqImportPlan = session.withLock {
        val plan = read(draft.source.scopeKey) {
            checkBatch(draft)
            pending = null
            db.qqPreview(draft.frozen(), directory)
        }
        pending = plan
        Log.d(TAG, "Issued import preview; selected=${plan.counts.selected} skipped=${plan.counts.skipped}")
        plan
    }

    private fun checkBatch(draft: QqImportDraft) {
        if (draft.source.batchId in completed) throw QqImportException(QqImportError.ALREADY_COMMITTED)
        val previous = pending
        if (previous != null && previous.batchId == draft.source.batchId && previous.revision > draft.revision) {
            throw QqImportException(QqImportError.INVALID_DRAFT)
        }
    }

    private suspend fun checkScope(key: String) {
        currentCoroutineContext().ensureActive()
        if (scope.key != key || store.current().key != scope.key) throw QqImportException(QqImportError.SCOPE_CHANGED)
    }

    private suspend fun <T> read(key: String, block: suspend () -> T): T = try {
        checkScope(key)
        db.withTransaction {
            checkScope(key)
            block().also { checkScope(key) }
        }
    } catch (error: CancellationException) {
        Log.d(TAG, "Import read cancelled")
        throw error
    } catch (error: Exception) {
        currentCoroutineContext().ensureActive()
        val failure = error as? QqImportException ?: QqImportException(QqImportError.READ_FAILED)
        Log.e(TAG, "Import read stopped (${failure.reason}, ${error.javaClass.simpleName})")
        throw failure
    }

    override suspend fun commit(plan: QqImportPlan): QqImportCommitResult = session.withLock {
        try {
            val reviewed = pending
            // 账号离开后即使很快切回，也不能重新确认已经拒绝过的计划。
            if (reviewed === plan) pending = null
            checkScope(plan.scopeKey)
            if (plan.batchId in completed) throw QqImportException(QqImportError.ALREADY_COMMITTED)
            if (reviewed == null || reviewed !== plan) {
                Log.d(TAG, "Rejected a superseded import preview")
                return@withLock QqImportCommitResult.ReviewRequired
            }
            val receipt = workspaceTransaction(db) {
                checkScope(reviewed.scopeKey)
                val latest = db.qqPreview(reviewed.draft, directory)
                if (latest != reviewed) return@workspaceTransaction null
                write(latest).also { checkScope(reviewed.scopeKey) }
            }
            if (receipt == null) {
                Log.d(TAG, "Import baseline changed; review required")
                QqImportCommitResult.ReviewRequired
            } else {
                completed += receipt.batchId
                Log.d(TAG, "Import committed; created=${receipt.counts.created} updated=${receipt.counts.updated}")
                QqImportCommitResult.Saved(receipt)
            }
        } catch (error: CancellationException) {
            Log.d(TAG, "Import confirmation cancelled")
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            val reason = (error as? QqImportException)?.reason ?: QqImportError.WRITE_FAILED
            Log.e(TAG, "Import confirmation stopped ($reason, ${error.javaClass.simpleName})")
            if (reason == QqImportError.ASSIGNMENT_UNAVAILABLE) QqImportCommitResult.ReviewRequired
            else QqImportCommitResult.Failed(reason)
        }
    }

    private suspend fun write(plan: QqReviewedPlan): QqImportReceipt {
        val created = mutableSetOf<Long>()
        val updated = mutableSetOf<Long>()
        val results = plan.rows.map { row ->
            checkScope(plan.scopeKey)
            val contactId = when (row.action) {
                QqImportAction.CREATE -> createContact(row).also { check(created.add(it)) }
                QqImportAction.UPDATE -> checkNotNull(row.target).contactId.also { check(updated.add(it)) }
                QqImportAction.SKIP -> return@map QqImportResultRow(row, null)
            }
            check(contactId > 0L)
            val local = plan.matches.contacts[contactId]
            writeAccount(row, contactId, local?.account)
            row.addedCollection?.let { collection ->
                val membership = ScanResult(contactId = contactId, collectionId = collection.id, sourceType = "manual")
                check(db.scanResultDao().insertQqImportMembership(membership) > 0L)
            }
            if (row.addedTags.isNotEmpty()) {
                val refs = row.addedTags.map { ContactTagCrossRef(contactId, it.id) }
                val inserted = db.contactTagDao().insertQqImportTags(refs)
                check(inserted.size == refs.size && inserted.all { it > 0L })
            }
            db.contactDao().bumpContact(contactId)
            QqImportResultRow(row, contactId)
        }
        val counts = QqImportCounts(results.size, created.size, updated.size, results.count { it.contactId == null })
        check(counts == plan.counts && created.none { it in updated })
        return QqImportReceipt(scope.key, plan.batchId, results, counts, selectionVersion)
    }

    private suspend fun createContact(row: QqImportRow): Long {
        val name = row.entry.displayName
        return db.contactDao().insertContact(Contact(
            name = name,
            pinyinInitial = PinyinUtils.getContactPinyinInitial(name),
            avatarUrl = row.addedAvatarUrl,
        ))
    }

    private suspend fun writeAccount(row: QqImportRow, contactId: Long, account: ContactPlatform?) {
        val dao = db.contactPlatformDao()
        val platform = if (row.addedQq) {
            check(account == null)
            val value = row.entry.uin.toString()
            ContactPlatform(contactId = contactId, platformKey = QQ_KEY, value = value,
                displayName = row.addedNickname, avatarUrl = row.addedAvatarUrl,
                jumpLink = buildPlatformLink(QQ_KEY, value))
        } else {
            check(account != null && account.contactId == contactId)
            if (row.addedNickname == null) return
            check(account.displayName.isNullOrBlank())
            account.copy(displayName = row.addedNickname)
        }
        dao.saveImportedAccount(platform)
    }

    /** 仅旧版 JSON 中的记录尚无行 ID。已存在的行必须原位更新，不能 REPLACE。 */
    private suspend fun ContactPlatformDao.saveImportedAccount(platform: ContactPlatform) {
        if (platform.id == 0L) {
            check(insertImportedPlatform(platform) > 0L)
        } else {
            check(updateImportedPlatform(platform) == 1)
        }
    }

    // ========== 归属面板的名片夹/标签管理 ==========

    /** 面板管理不走预览事务：空间切换即时中断，业务校验失败以中文消息回传面板。 */
    private suspend fun <T> manage(block: suspend () -> T): T = try {
        checkScope(scope.key)
        val value = block()
        checkScope(scope.key)
        value
    } catch (error: CancellationException) {
        throw error
    } catch (error: QqImportManageException) {
        throw error
    } catch (error: QqImportException) {
        throw error
    } catch (error: Exception) {
        currentCoroutineContext().ensureActive()
        Log.e(TAG, "面板管理操作失败 (${error.javaClass.simpleName})")
        // require/check 抛出的消息是面向用户的中文提示；其余异常细节不外泄。
        val message = when (error) {
            is IllegalArgumentException, is IllegalStateException -> error.message
            else -> null
        } ?: "操作未完成，请重试"
        throw QqImportManageException(message)
    }

    private suspend fun freshOptions(): QqImportOptions = QqImportOptions(
        db.cardCollectionDao().getAllCollectionsOnce(), db.tagDao().getAllTagsOnce(),
    )

    override suspend fun createCollection(name: String): QqOptionsUpdate = manage {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "名称不能为空" }
        val id = collections.insertCollection(CardCollection(name = trimmed))
        Log.d(TAG, "面板新建名片夹 id=$id")
        QqOptionsUpdate(freshOptions(), id)
    }

    override suspend fun renameCollection(id: Long, name: String): QqImportOptions = manage {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "名称不能为空" }
        val latest = collections.getCollectionById(id) ?: throw QqImportManageException("名片夹已不存在，请刷新后重试")
        collections.updateCollection(latest.copy(name = trimmed))
        Log.d(TAG, "面板重命名名片夹 id=$id")
        freshOptions()
    }

    override suspend fun deleteCollection(id: Long): QqImportOptions = manage {
        val latest = collections.getCollectionById(id) ?: throw QqImportManageException("名片夹已不存在，请刷新后重试")
        Methods.deleteFileIfExists(latest.backgroundImagePath)
        collections.deleteCollection(latest)
        Log.d(TAG, "面板删除名片夹 id=$id")
        freshOptions()
    }

    override suspend fun createTag(name: String): QqOptionsUpdate = manage {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "名称不能为空" }
        val id = tags.upsertTag(trimmed)
        Log.d(TAG, "面板新建标签 id=$id")
        QqOptionsUpdate(freshOptions(), id)
    }

    override suspend fun renameTag(id: Long, name: String): QqImportOptions = manage {
        tags.renameTag(id, name.trim())
        Log.d(TAG, "面板重命名标签 id=$id")
        freshOptions()
    }

    override suspend fun deleteTag(id: Long): QqImportOptions = manage {
        tags.deleteTag(id)
        Log.d(TAG, "面板删除标签 id=$id")
        freshOptions()
    }

    private companion object {
        const val TAG = "QqImportRepositoryImplTester"
        const val QQ_KEY = "qq"
    }
}
