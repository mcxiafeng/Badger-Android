package top.mcxiafeng.badger.data.repository

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import top.mcxiafeng.badger.data.AppDatabase
import top.mcxiafeng.badger.data.CONTACT_ID_SQL_BATCH_SIZE
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.data.isDeveloperMode
import top.mcxiafeng.badger.data.observeDeveloperMode
import top.mcxiafeng.badger.network.PlatformNetworkMethods.isValidQqNumber
import top.mcxiafeng.badger.network.PlatformNetworkMethods.personalQqNumber
import javax.inject.Inject

@Immutable
internal data class QqPreviewContact(val id: Long, val name: String?, val numbers: List<String>)

/** 与联系人分页共用 ViewModel 固定的库，切走再切回也不复用原选择。 */
class QqFriendPreviewReader @Inject constructor(
    private val db: AppDatabase,
    private val scope: AccountScope,
    private val accounts: AccountStore,
    @param:ApplicationContext private val context: Context,
) {
    private val version = accounts.selectionVersion.value
    internal val available = combine(
        observeDeveloperMode(context), accounts.scopeFlow, accounts.selectionVersion,
    ) { developer, active, currentVersion ->
        developer && active.key == scope.key && currentVersion == version
    }.distinctUntilChanged()

    internal fun canRead(): Boolean = isDeveloperMode(context) &&
        accounts.current().key == scope.key && accounts.selectionVersion.value == version

    /** null 表示授权失效。所有分批都在同一个快照内，按选中 ID 还原顺序，不能按查询结果的位置配对。 */
    internal suspend fun read(ids: Set<Long>): List<QqPreviewContact>? {
        if (ids.isEmpty() || ids.any { it <= 0L } || !canRead()) {
            Log.d(TAG, "拒绝无效或已失效的联系人预览")
            return null
        }
        return db.withTransaction {
            if (!canRead()) return@withTransaction null
            val enabledFields = db.contactFieldDao().getAllFieldsOnce()
                .filter { it.isEnabled && it.fieldKey.isQqKey() }.map { it.id }.toSet()
            val rows = ArrayList<QqPreviewContact>(ids.size)
            for (batch in ids.chunked(CONTACT_ID_SQL_BATCH_SIZE)) {
                currentCoroutineContext().ensureActive()
                if (!canRead()) return@withTransaction null
                val contacts = db.localContacts(db.contactDao().getQqImportTargets(batch)).associateBy { it.contact.id }
                for (id in batch) {
                    val person = contacts[id]
                    rows.add(QqPreviewContact(id, person?.contact?.name, person?.savedNumbers(enabledFields).orEmpty()))
                }
            }
            Log.d(TAG, "已读取本机 QQ 预览，联系人数量=${rows.size}")
            rows.takeIf { canRead() }
        }
    }

    private companion object {
        const val TAG = "QqFriendPreviewReaderTester"
    }
}

// 当前平台记录优先。只在不存在个人 QQ 平台时读取旧映射或已启用的系统字段，避免把过期号码拼回当前账号。
private fun QqLocalContact.savedNumbers(enabledFields: Set<Long>): List<String> {
    val current = platforms.filter { it.contactId == contact.id && it.platformKey.isQqKey() }
    if (current.isNotEmpty()) return current.flatMap { personalNumbers(it.value, it.jumpLink, it.originalLink) }.distinct()
    val legacy = contact.platforms.orEmpty().filterKeys { it.isQqKey() }
    if (legacy.isNotEmpty()) return legacy.values.flatMap { personalNumbers(it.value, it.jumpLink, it.originalLink) }.distinct()
    return fields.filter { it.record.contactId == contact.id && it.record.fieldId in enabledFields }
        .flatMap { personalNumbers(it.record.value) }.distinct()
}

// 导入时的占用线索范围较宽。预览仅接受明确账号或完整匹配的个人链接，不从昵称、群链接、短链参数猜号。
private val groupLink = Regex("""qun\.qq\.com|card_type=group|group_?(?:code|uin)=|/qm/qr\?k=""", RegexOption.IGNORE_CASE)

private fun personalNumbers(value: String?, vararg links: String?): List<String> {
    val sources = listOfNotNull(value, *links).map { it.trim() }
    if (sources.any(groupLink::containsMatchIn)) return emptyList()
    val linked = sources.mapNotNull(::personalQqNumber).distinct()
    if (linked.size > 1) return emptyList()
    val raw = value?.trim().orEmpty()
    if (raw.isEmpty() || personalQqNumber(raw) != null) return linked
    val numbers = raw.split(',', '，').map { it.trim() }
    return numbers.takeIf { it.all(::isValidQqNumber) && it.containsAll(linked) }.orEmpty()
}
