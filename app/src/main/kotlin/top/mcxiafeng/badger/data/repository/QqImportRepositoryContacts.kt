package top.mcxiafeng.badger.data.repository

import android.util.Log
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import top.mcxiafeng.badger.data.AppDatabase
import top.mcxiafeng.badger.data.CONTACT_ID_SQL_BATCH_SIZE
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.MY_CONTACT_ID
import top.mcxiafeng.badger.data.PersonContactQueries
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.data.QqImportDraft
import top.mcxiafeng.badger.data.QqImportField
import top.mcxiafeng.badger.data.QqImportTarget
import top.mcxiafeng.badger.data.QqImportTargetPage
import top.mcxiafeng.badger.data.QqTargetBlock
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import java.io.File
import java.io.IOException

private const val TAG = "QqImportRepositoryContactsTester"
private const val TARGET_PAGE_SIZE = 40
// 与 DAO 的候选筛选共用明确的个人 QQ 标识，兼容旧数据中的「QQ 号」，不匹配「QQ群」。
private const val CANONICAL_QQ_KEY = "qq"
private val qqKeys = listOf(CANONICAL_QQ_KEY, "qq号", "qq号码", "qq账号")
private val numberedQqKey = Regex("qq_[0-9]+")
private val qqLink = Regex("""^(?:https?://(?:(?:[a-z0-9-]+\.)*qq\.com/|tool\.gljlw\.com/qq/)|mqq://)""", RegexOption.IGNORE_CASE)
private val qqParameter = Regex("""[?&](?:qq|uin|uid)=([0-9]+)(?=[&#]|$)""", RegexOption.IGNORE_CASE)
private val qqProfilePath = Regex("""^https?://(?:[a-z0-9-]+\.)*qq\.com/([0-9]+)(?=[/?#]|$)""", RegexOption.IGNORE_CASE)

internal fun String.isQqKey(): Boolean {
    val key = replace(" ", "").lowercase()
    return key in qqKeys || numberedQqKey.matches(key)
}

private fun String.isDecimal() = isNotEmpty() && all { it in '0'..'9' }

private fun String?.number(): Long? = this?.trim()?.takeIf { it.isDecimal() }?.toLongOrNull()?.takeIf { it > 0L }

// 只读明确写在本地 QQ 账号或个人链接里的号码。短链、昵称和任意网址均不做身份推断。
private fun MutableSet<Long>.collectNumbers(text: String?, allowList: Boolean = false) {
    if (text.isNullOrBlank()) return
    text.number()?.let { add(it); return }
    val url = text.trim().substringBefore('#')
    if (qqLink.containsMatchIn(url)) {
        qqParameter.findAll(url).forEach { it.groupValues[1].number()?.let(::add) }
        qqProfilePath.find(url)?.groupValues?.get(1).number()?.let(::add)
    } else if (allowList && (',' in text || '，' in text)) {
        val parts = text.split(',', '，').map { it.trim() }
        if (parts.all { it.isDecimal() }) parts.mapNotNullTo(this) { it.number() }
    }
}

private fun Map<String, PlatformEntry>?.legacyAccounts(contactId: Long): List<ContactPlatform> =
    this.orEmpty().map { (key, entry) ->
        ContactPlatform(contactId = contactId, platformKey = key, value = entry.value,
            displayName = entry.displayName, jumpLink = entry.jumpLink.orEmpty(),
            originalLink = entry.originalLink, avatarUrl = entry.avatarUrl)
    }

internal data class QqLocalContact(
    val contact: Contact,
    val platforms: List<ContactPlatform>,
    val fields: List<QqImportField>,
) {
    private val legacy = contact.platforms.legacyAccounts(contact.id)
    private val qq = (platforms + legacy).filter { it.platformKey.isQqKey() }
    val hasQq = qq.isNotEmpty() || fields.isNotEmpty()
    val numbers = buildSet<Long> {
        qq.forEach {
            collectNumbers(it.value, allowList = true)
            collectNumbers(it.jumpLink)
            collectNumbers(it.originalLink)
        }
        fields.forEach { collectNumbers(it.record.value, allowList = true) }
    }

    // 别名、逗号列表和仅链接记录只能证明占用，不能用作自动补写的目标。
    val account: ContactPlatform? = qq.firstOrNull()?.takeIf {
        val number = numbers.singleOrNull()
        number != null && qq.all { it.platformKey == CANONICAL_QQ_KEY && it.value.number() == number } &&
            fields.all { it.fieldKey == CANONICAL_QQ_KEY && it.record.value.number() == number }
    }
    val hasNickname = qq.any { !it.displayName.isNullOrBlank() }
    val hasPlatformAvatar = qq.any { !it.avatarUrl.isNullOrBlank() }

    fun target(directory: File, block: QqTargetBlock? = null): QqImportTarget {
        val hint = (platforms + legacy).firstOrNull {
            !it.platformKey.isQqKey() && it.platformKey in FIELD_DEF_MAP &&
                (!it.displayName.isNullOrBlank() || !it.value.isNullOrBlank())
        }
        return QqImportTarget(contact.id, contact.name, localAvatar(directory),
            hint?.let { FIELD_DEF_MAP[it.platformKey]?.displayName },
            hint?.displayName?.takeIf { it.isNotBlank() } ?: hint?.value, block)
    }

    private fun localAvatar(directory: File): String? {
        val file = contact.avatarPath?.let(::File)?.takeIf { it.isAbsolute } ?: return null
        return try {
            file.canonicalFile.takeIf { it.parentFile == directory && it.isFile }?.path
        } catch (error: IOException) {
            Log.d(TAG, "Local avatar unavailable (${error.javaClass.simpleName})")
            null
        }
    }
}

internal data class QqImportMatches(
    val owners: Map<Long, Set<Long>>,
    val contacts: Map<Long, QqLocalContact>,
)

/** 每次只保留命中本批或被手动选中的联系人，不能将同号的多个目标折叠为第一个。 */
internal suspend fun AppDatabase.qqMatches(draft: QqImportDraft): QqImportMatches {
    val owners = draft.selectedUins.associateWith { mutableSetOf<Long>() }
    val contacts = mutableMapOf<Long, QqLocalContact>()
    val profile = userProfileDao().getProfileOnce()
    val self = Contact(MY_CONTACT_ID, profile?.name.orEmpty(), platforms = profile?.platforms)
    QqLocalContact(self, emptyList(), emptyList()).numbers.forEach { owners[it]?.add(MY_CONTACT_ID) }
    var after = Long.MIN_VALUE
    do {
        currentCoroutineContext().ensureActive()
        val batch = contactDao().getQqImportOwners(after, CONTACT_ID_SQL_BATCH_SIZE, qqKeys)
        for (person in localContacts(batch)) {
            for (uin in person.numbers) {
                val matches = owners[uin] ?: continue
                matches.add(person.contact.id)
                contacts[person.contact.id] = person
            }
        }
        after = batch.lastOrNull()?.id ?: break
    } while (batch.size == CONTACT_ID_SQL_BATCH_SIZE)
    val linked = draft.activeLinks().values.toSet() - contacts.keys
    for (ids in linked.chunked(CONTACT_ID_SQL_BATCH_SIZE)) {
        localContacts(contactDao().getQqImportTargets(ids)).associateByTo(contacts) { it.contact.id }
    }
    Log.d(TAG, "Checked local account owners; matched=${owners.values.count { it.isNotEmpty() }}")
    return QqImportMatches(owners, contacts)
}

internal fun QqImportDraft.activeLinks() = links.filterKeys { it in selectedUins && it !in skippedUins }

internal suspend fun AppDatabase.localContacts(batch: List<Contact>): List<QqLocalContact> {
    if (batch.isEmpty()) return emptyList()
    val ids = batch.map { it.id }
    val platforms = contactPlatformDao().getPlatformsByContacts(ids).sortedBy { it.id }.groupBy { it.contactId }
    val fields = contactDao().getQqImportFields(ids, qqKeys).groupBy { it.record.contactId }
    return batch.map { QqLocalContact(it, platforms[it.id].orEmpty(), fields[it.id].orEmpty()) }
}

internal suspend fun AppDatabase.qqTargetPage(
    draft: QqImportDraft, uin: Long, query: String, offset: Int, directory: File,
): QqImportTargetPage {
    // 复用联系人 FTS4 查询及参数绑定。分页只拼接已校验的整数，先去重再截取一页。
    val ids = PersonContactQueries.ids(query.trim())
    val page = object : SupportSQLiteQuery by ids {
        override val sql = "SELECT * FROM contacts WHERE id > 0 AND id IN (${ids.sql}) " +
            "ORDER BY pinyinInitial, name, id LIMIT ${TARGET_PAGE_SIZE + 1} OFFSET $offset"
    }
    val found = contactDao().getSuggestedContacts(page)
    val reserved = (draft.activeLinks() - uin).values.toSet()
    val items = localContacts(found.take(TARGET_PAGE_SIZE)).map { person ->
        val block = when {
            person.hasQq -> QqTargetBlock.HAS_QQ
            person.contact.id in reserved -> QqTargetBlock.RESERVED
            else -> null
        }
        person.target(directory, block)
    }
    Log.d(TAG, "Loaded association choices; count=${items.size}")
    return QqImportTargetPage(items, if (found.size > items.size) offset + items.size else null)
}
