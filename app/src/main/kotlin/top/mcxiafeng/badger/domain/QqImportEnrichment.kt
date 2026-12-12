package top.mcxiafeng.badger.domain

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.data.QqImportAction
import top.mcxiafeng.badger.data.QqImportReceipt
import top.mcxiafeng.badger.data.QqImportResultRow
import top.mcxiafeng.badger.data.account.AccountContext
import top.mcxiafeng.badger.data.account.AccountDatabaseProvider
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.data.repository.QqImportProfileStore
import top.mcxiafeng.badger.data.repository.QqProfileWrite
import top.mcxiafeng.badger.network.PlatformNetworkMethods
import top.mcxiafeng.badger.utils.HttpUtil
import top.mcxiafeng.badger.utils.Methods
import java.io.File
import java.util.UUID
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "QqImportEnrichmentTester"
private const val MAX_PARALLEL_LOOKUPS = 3
private const val QQ_KEY = "qq"

private enum class Outcome { UPDATED, SKIPPED, FAILED }

data class QqEnrichmentProgress(
    val total: Int,
    val processed: Int = 0,
    val updated: Int = 0,
    val failed: Int = 0,
    val cancelled: Boolean = false,
) {
    val finished: Boolean get() = cancelled || processed >= total
}

/** 进程内执行。离开回执只结束观察，切换账号立即取消该次授权下的工作。 */
@Singleton
class QqImportEnrichment @Inject constructor(
    private val accounts: AccountStore,
    private val databases: AccountDatabaseProvider,
    private val resolver: ResolvePlatformEntryUseCase,
    @param:ApplicationContext private val context: Context,
) {
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val permits = Semaphore(MAX_PARALLEL_LOOKUPS)
    // 批次 UUID 随回执一起释放，不在进程里长期保留联系人或历史进度。
    private val batches = WeakHashMap<String, StateFlow<QqEnrichmentProgress>>()

    @Synchronized
    fun start(receipt: QqImportReceipt): StateFlow<QqEnrichmentProgress> {
        val scope = accounts.current()
        val total = receipt.counts.created + receipt.counts.updated
        if (scope.key != receipt.scopeKey || accounts.selectionVersion.value != receipt.selectionVersion) {
            Log.d(TAG, "批次所属空间已切换，不启动补全")
            return MutableStateFlow(QqEnrichmentProgress(total, cancelled = true)).asStateFlow()
        }
        batches[receipt.batchId]?.let { return it }
        val progress = MutableStateFlow(QqEnrichmentProgress(total))
        val result = progress.asStateFlow()
        batches[receipt.batchId] = result
        if (total > 0) background.launch { runBatch(receipt, scope, progress) }
        return result
    }

    private suspend fun runBatch(
        receipt: QqImportReceipt, scope: AccountScope, progress: MutableStateFlow<QqEnrichmentProgress>,
    ) {
        try {
            val rows = receipt.rows.filter { it.row.action != QqImportAction.SKIP }
            check(rows.size == progress.value.total && rows.distinctBy { it.row.entry.uin }.size == rows.size)
            val batch = Batch(scope, receipt.selectionVersion)
            Log.d(TAG, "启动导入后补全，数量=${rows.size}")
            coroutineScope {
                val monitor = launch {
                    accounts.selectionVersion.first { it != receipt.selectionVersion }
                    this@coroutineScope.cancel("Account selection changed")
                }
                try {
                    val next = AtomicInteger()
                    List(minOf(rows.size, MAX_PARALLEL_LOOKUPS)) {
                        async {
                            while (true) {
                                val row = rows.getOrNull(next.getAndIncrement()) ?: break
                                val outcome = permits.withPermit { batch.process(row) }
                                progress.update { it.record(outcome) }
                            }
                        }
                    }.awaitAll()
                } finally {
                    monitor.cancel()
                }
            }
            Log.d(TAG, "导入后补全结束，更新=${progress.value.updated} 失败=${progress.value.failed}")
        } catch (error: CancellationException) {
            progress.update { it.copy(cancelled = true) }
            Log.d(TAG, "导入后补全停止，已处理=${progress.value.processed}")
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "无法完成本批补全 (${error.javaClass.simpleName})")
            progress.update { it.copy(processed = it.total, failed = it.failed + it.total - it.processed) }
        }
    }

    private fun QqEnrichmentProgress.record(outcome: Outcome) = copy(
        processed = processed + 1,
        updated = if (outcome == Outcome.UPDATED) updated + 1 else updated,
        failed = if (outcome == Outcome.FAILED) failed + 1 else failed,
    )

    private inner class Batch(private val scope: AccountScope, private val version: Long) {
        private val db = databases.open(scope)
        private val files = AccountContext(context, scope)
        private val profiles = QqImportProfileStore(db, ::checkSelection)

        private fun checkSelection() {
            if (accounts.selectionVersion.value != version || accounts.current().key != scope.key) {
                throw CancellationException("Account selection changed")
            }
        }

        suspend fun process(item: QqImportResultRow): Outcome {
            val number = item.row.entry.uin.toString()
            if (!item.matches(number)) return Outcome.SKIPPED
            if (!PlatformNetworkMethods.isValidQqNumber(number)) return Outcome.FAILED
            return try {
                if (profiles.needs(item) == null) return Outcome.SKIPPED
                currentCoroutineContext().ensureActive()
                checkSelection()
                // 不向解析器传入已存链接、备注、分组或标签。普通签名也不作为个人介绍入库。
                val remote = resolver.resolveProfile(QQ_KEY, PlatformEntry(value = number))?.entry
                if (remote != null && remote.value != number) return Outcome.FAILED
                val needs = profiles.needs(item) ?: return Outcome.SKIPPED
                val nickname = remote?.displayName?.takeIf { needs.nickname && it.isNotBlank() && it != number }
                val avatar = if (needs.avatar) fetchAvatar(remote?.avatarUrl ?: PlatformNetworkMethods.qqFallbackAvatarUrl(number),
                    needs.contactAvatar) else null
                if (nickname == null && avatar == null) return Outcome.FAILED
                val data = PlatformEntry(value = number, displayName = nickname, avatarUrl = avatar?.url)
                write(item, data, avatar?.file)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                Log.e(TAG, "单条补全失败，继续处理其余联系人 (${error.javaClass.simpleName})")
                Outcome.FAILED
            }
        }

        private suspend fun fetchAvatar(url: String, saveFile: Boolean): Avatar? {
            checkSelection()
            currentCoroutineContext().ensureActive()
            return try {
                val bitmap = HttpUtil.downloadBitmap(url) ?: return null
                try {
                    currentCoroutineContext().ensureActive()
                    checkSelection()
                    val file = if (saveFile) Methods.saveBitmapAsAvatar(files, bitmap, "contact_${UUID.randomUUID()}_avatar.webp") else null
                    Avatar(url, file)
                } finally {
                    bitmap.recycle()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                Log.e(TAG, "头像不可用，保留可用昵称 (${error.javaClass.simpleName})")
                null
            }
        }

        private suspend fun write(item: QqImportResultRow, profile: PlatformEntry, file: File?): Outcome {
            var saved = false
            try {
                currentCoroutineContext().ensureActive()
                val result = profiles.apply(item, profile, file?.absolutePath)
                saved = result == QqProfileWrite.AVATAR_SAVED
                return if (result == QqProfileWrite.UNCHANGED) Outcome.SKIPPED else Outcome.UPDATED
            } finally {
                // 提交完成和协程收到取消之间也可能有竞态，删除前先确认文件未被引用。
                if (!saved && file != null) withContext(NonCancellable) {
                    val current = db.contactDao().getContactById(checkNotNull(item.contactId))
                    if (current?.avatarPath != file.absolutePath && file.exists() && !file.delete()) {
                        Log.e(TAG, "未能删除本批未采用的头像")
                    }
                }
            }
        }
    }

    private data class Avatar(val url: String, val file: File?)

    private fun QqImportResultRow.matches(number: String): Boolean {
        val id = contactId ?: return false
        return id > 0L && account != null && account.contactId == id && account.platformKey == QQ_KEY &&
            account.value?.trim() == number && row.skipReason == null && when (row.action) {
                QqImportAction.CREATE -> row.target == null && row.addedQq
                QqImportAction.UPDATE -> row.target?.contactId == id
                QqImportAction.SKIP -> false
            }
    }
}
