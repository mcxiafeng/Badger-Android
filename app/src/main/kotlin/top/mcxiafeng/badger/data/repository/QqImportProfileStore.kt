package top.mcxiafeng.badger.data.repository

import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import top.mcxiafeng.badger.data.AppDatabase
import top.mcxiafeng.badger.data.CONTACT_ID_SQL_BATCH_SIZE
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.ContactPlatformDao
import top.mcxiafeng.badger.data.MY_CONTACT_ID
import top.mcxiafeng.badger.data.PersonContactQueries
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.data.QqImportAction
import top.mcxiafeng.badger.data.QqImportResultRow
import top.mcxiafeng.badger.data.account.AccountWriteLocks
import top.mcxiafeng.badger.utils.PinyinUtils

private const val TAG = "QqImportProfileStoreTester"

/** 仅旧版 JSON 中的记录尚无行 ID。已存在的行必须原位更新，不能 REPLACE。 */
internal suspend fun ContactPlatformDao.saveImportedAccount(platform: ContactPlatform): ContactPlatform {
    if (platform.id == 0L) {
        val id = insertImportedPlatform(platform)
        check(id > 0L)
        return platform.copy(id = id)
    }
    check(updateImportedPlatform(platform) == 1)
    return platform
}

internal data class QqProfileNeeds(val nickname: Boolean, val platformAvatar: Boolean, val contactAvatar: Boolean) {
    val avatar get() = platformAvatar || contactAvatar
}

internal enum class QqProfileWrite { UNCHANGED, UPDATED, AVATAR_SAVED }

/** 在同一账号的数据库中，联网前和落库时都核对回执。不在事务或联系人锁中等待网络。 */
internal class QqImportProfileStore(private val db: AppDatabase, private val checkSelection: () -> Unit) {
    private val contacts = db.contactDao()
    private val platforms = db.contactPlatformDao()

    suspend fun needs(item: QqImportResultRow): QqProfileNeeds? = db.withTransaction {
        current(item)?.let { it.needs(item) }?.takeIf { it.nickname || it.avatar }
    }

    suspend fun apply(item: QqImportResultRow, profile: PlatformEntry, avatarPath: String?): QqProfileWrite =
        AccountWriteLocks.forDao(contacts).withLock {
            db.withTransaction {
                val local = current(item) ?: return@withTransaction QqProfileWrite.UNCHANGED
                val needs = local.needs(item)
                val account = checkNotNull(local.account)
                val available = profile.copy(
                    displayName = profile.displayName.takeIf { needs.nickname } ?: account.displayName,
                    avatarUrl = profile.avatarUrl.takeIf { needs.platformAvatar } ?: account.avatarUrl,
                )
                val enriched = account.fillMissingProfile(available)
                val person = local.contact.fillProfile(item, profile.displayName.takeIf { needs.nickname },
                    profile.avatarUrl, avatarPath.takeIf { needs.contactAvatar })
                if (enriched != account) platforms.saveImportedAccount(enriched)
                if (person != local.contact) contacts.updateContact(person.copy(updateTime = System.currentTimeMillis()))
                else if (enriched != account) contacts.bumpContact(person.id)
                currentCoroutineContext().ensureActive()
                checkSelection()
                when {
                    person.avatarPath != local.contact.avatarPath -> QqProfileWrite.AVATAR_SAVED
                    person != local.contact || enriched != account -> QqProfileWrite.UPDATED
                    else -> QqProfileWrite.UNCHANGED
                }
            }
        }

    private suspend fun current(item: QqImportResultRow): QqLocalContact? {
        checkSelection()
        val expected = checkNotNull(item.account)
        val contact = contacts.getContactById(expected.contactId) ?: return null
        val local = db.localContacts(listOf(contact)).single()
        val account = local.account
        if (account == null || account.id != expected.id || account.value != expected.value ||
            account.jumpLink != expected.jumpLink || account.originalLink != expected.originalLink ||
            hasOtherOwner(item.row.entry.uin, contact.id)) {
            Log.d(TAG, "跳过已变更、移除或归属不明的 QQ 账号")
            return null
        }
        return local
    }

    // 预览已核对全部旧数据。等待期间新增的账号和字段用现有 FTS 索引找候选，逐个核实号码。
    private suspend fun hasOtherOwner(uin: Long, contactId: Long): Boolean {
        val profile = db.userProfileDao().getProfileOnce()
        val self = Contact(MY_CONTACT_ID, profile?.name.orEmpty(), platforms = profile?.platforms)
        if (uin in QqLocalContact(self, emptyList(), emptyList()).numbers) return true
        val matches = contacts.getPersonContactIds(PersonContactQueries.ids(uin.toString()))
        val others = (matches - contactId) + MY_CONTACT_ID
        return others.chunked(CONTACT_ID_SQL_BATCH_SIZE).any { ids ->
            db.localContacts(contacts.getQqImportTargets(ids)).any { uin in it.numbers }
        }
    }

    private suspend fun QqLocalContact.needs(item: QqImportResultRow): QqProfileNeeds {
        val expected = checkNotNull(item.account)
        return QqProfileNeeds(
            nickname = expected.displayName.isNullOrBlank() && !hasNickname,
            platformAvatar = expected.avatarUrl.isNullOrBlank() && !hasPlatformAvatar,
            contactAvatar = item.missingAvatar && contact.avatarPath.isNullOrBlank() && contact.avatarUrl.isNullOrBlank() &&
                !db.isProfileBlocked(contact, "avatar"),
        )
    }

    private fun Contact.fillProfile(item: QqImportResultRow, fetched: String?, url: String?, path: String?): Contact {
        val source = item.row.entry
        val placeholder = item.row.action == QqImportAction.CREATE && source.rawNick.isNullOrBlank() &&
            source.rawRemark.isNullOrBlank() && name == source.uin.toString()
        val nickname = fetched?.takeIf { placeholder && it.isNotBlank() }
        return copy(
            name = nickname ?: name,
            pinyinInitial = nickname?.let(PinyinUtils::getContactPinyinInitial) ?: pinyinInitial,
            avatarPath = path ?: avatarPath,
            avatarUrl = if (path != null) url else avatarUrl,
        )
    }
}
