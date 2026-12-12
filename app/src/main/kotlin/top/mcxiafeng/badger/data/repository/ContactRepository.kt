package top.mcxiafeng.badger.data.repository

import androidx.paging.PagingData
import androidx.paging.PagingSource
import kotlinx.coroutines.flow.Flow
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.PersonContactRow
import top.mcxiafeng.badger.data.PersonContactSection
import top.mcxiafeng.badger.data.PersonContactAnchor
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.ContactWithFields
import top.mcxiafeng.badger.data.DuplicateCheckResult
import top.mcxiafeng.badger.data.LetterCount
import top.mcxiafeng.badger.data.PlatformEntry

/**
 * 联系人数据仓库接口
 *
 * 管理联系人基本操作和社交平台操作。
 */
interface ContactRepository {

    // ========== 联系人基本操作 ==========

    fun getAllContacts(): Flow<List<Contact>>

    fun getAllContactsPagingSource(): PagingSource<Int, Contact>

    fun personPagingSource(query: String): PagingSource<Int, PersonContactRow>

    fun observePersonSections(query: String): Flow<List<PersonContactSection>>

    /** Explicit user action: fetch IDs across the complete result, never only loaded pages. */
    suspend fun getPersonContactIds(query: String): List<Long>

    suspend fun getPersonAnchorPosition(query: String, anchor: PersonContactAnchor): Int


    fun searchContactsPagingSource(query: String): Flow<PagingData<Contact>>

    fun getLetterIndex(): Flow<List<LetterCount>>

    suspend fun getContactById(id: Long): Contact?

    /** 观察单个联系人（含"我的名片"id=-1） */
    fun observeContactById(id: Long): Flow<Contact?>

    fun getAllContactsWithFields(): Flow<List<ContactWithFields>>

    suspend fun getContactWithFieldsById(id: Long): ContactWithFields?

    suspend fun insertContact(contact: Contact): Long

    /** 更新姓名和头像等身份资料，不接收可能来自旧快照的备注或自介。 */
    suspend fun updateContact(contact: Contact)

    /** 编辑器只提交改动过的文本字段。null 表示未编辑，空串表示主动清空。 */
    suspend fun updateContactText(contactId: Long, name: String?, note: String?, bio: String?)

    /** Null name keeps the current name; null avatar path and URL keep the current avatar. */
    suspend fun updateContactIdentity(contactId: Long, name: String?, avatarPath: String?, avatarUrl: String?)

    /**
     * 仅更新个人介绍（bio）字段。保留其它字段不变，写入后自动 bumpContact
     * 触发 PagingSource/Flow 重发（详见 [[feedback_room_paging_invalidation]]）。
     */
    suspend fun updateContactBio(contactId: Long, bio: String?)

    suspend fun deleteContact(contact: Contact)

    suspend fun deleteByIds(ids: List<Long>)

    fun searchContacts(query: String): Flow<List<Contact>>

    /**
     * 触发 PagingSource/Flow 重发(参见 ContactDao.bumpContact 注释)。
     * 用于外部模块(如 TagRepository、FieldRepository)写库后让 PersonPage 列表刷新。
     */
    suspend fun bumpContact(contactId: Long)

    // ========== 联系人社交平台操作 ==========

    suspend fun updateContactPlatform(contactId: Long, fieldKey: String, entry: PlatformEntry)

    /** Fill missing metadata only while the saved account still matches the request. */
    suspend fun enrichContactPlatform(
        contactId: Long, fieldKey: String, expected: PlatformEntry, resolved: PlatformEntry,
    ): ContactPlatform?

    /** 写前查重；有重复时整批不写入，避免覆盖已有平台。 */
    suspend fun addContactPlatforms(contactId: Long, entries: Map<String, PlatformEntry>): AddPlatformsResult

    suspend fun removeContactPlatform(contactId: Long, fieldKey: String)

    /** 批量获取所有联系人的平台数据，按 contactId 分组 */
    suspend fun getAllContactPlatformsGrouped(): Map<Long, List<ContactPlatform>>

    /** 获取指定联系人已有的平台 key 集合 */
    suspend fun getContactPlatformKeys(contactId: Long): Set<String>

    /** 获取指定联系人的所有平台数据 */
    suspend fun getContactPlatforms(contactId: Long): List<ContactPlatform>

    /** 观察指定联系人的平台数据（Room Flow，写库后自动重发） */
    fun observeContactPlatforms(contactId: Long): Flow<List<ContactPlatform>>

    // ========== 重复检测 ==========

    suspend fun checkDuplicate(
        newContactName: String,
        fieldValues: Map<String, String>,
        customFieldValues: Map<Long, String>
    ): DuplicateCheckResult
}

sealed interface AddPlatformsResult {
    data object Saved : AddPlatformsResult
    data class Duplicate(val keys: Set<String>) : AddPlatformsResult
    data object ContactMissing : AddPlatformsResult
}
