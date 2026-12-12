package top.mcxiafeng.badger.data.repository

import android.util.Log
import androidx.room.withTransaction
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import top.mcxiafeng.badger.data.account.AccountWriteLocks
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.PersonContactRow
import top.mcxiafeng.badger.data.PersonContactSection
import top.mcxiafeng.badger.data.PersonContactAnchor
import top.mcxiafeng.badger.data.PersonContactQueries
import top.mcxiafeng.badger.data.AppDatabase
import top.mcxiafeng.badger.data.ContactFieldDisplay
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.ContactWithFields
import top.mcxiafeng.badger.data.DuplicateCheckResult
import top.mcxiafeng.badger.data.LetterCount
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.ocr.PLATFORM_FIELD_KEYS
import top.mcxiafeng.badger.network.PlatformIdExtractor
import top.mcxiafeng.badger.utils.PinyinUtils
import javax.inject.Inject

/** 由调用方在写锁内读取最新记录。只合并显示字段，保留本地账号和链接。 */
internal fun ContactPlatform.fillMissingProfile(resolved: PlatformEntry) = copy(
    displayName = displayName?.takeIf(String::isNotBlank) ?: resolved.displayName,
    avatarUrl = avatarUrl?.takeIf(String::isNotBlank) ?: resolved.avatarUrl,
)

/** 仅在保存成功、释放联系人写锁后通知。空平台集合表示只处理本机新保存的自介。 */
interface ContactProfileChanges {
    suspend fun saved(contactId: Long, entries: Map<String, PlatformEntry>)
    fun invalidate(contactId: Long)
}

class ContactRepositoryImpl @Inject constructor(
    private val db: AppDatabase,
    private val changes: ContactProfileChanges,
) : ContactRepository {
    private val contactDao = db.contactDao()
    private val contactFieldDao = db.contactFieldDao()
    private val customFieldDao = db.customFieldDao()
    private val contactFieldValueDao = db.contactFieldValueDao()
    private val scanResultDao = db.scanResultDao()
    private val contactPlatformDao = db.contactPlatformDao()
    private val contactFtsDao = db.contactFtsDao()
    private val contactMutex = AccountWriteLocks.forDao(contactDao)

    // ========== 联系人基本操作 ==========

    override fun getAllContacts(): Flow<List<Contact>> = contactDao.getAllContacts()

    override fun getAllContactsPagingSource(): PagingSource<Int, Contact> =
        contactDao.getAllContactsPagingSource()

    override fun searchContactsPagingSource(query: String): Flow<PagingData<Contact>> {
        val ftsQuery = escapeFtsQuery(query)
        Log.d("Tester", "searchContactsPagingSource: length=${query.length}, indexed=${ftsQuery.isNotEmpty()}")
        return Pager(
            config = PagingConfig(pageSize = 30, enablePlaceholders = false)
        ) {
            if (ftsQuery.isNotEmpty()) {
                contactFtsDao.searchContactsCombinedPagingSource(ftsQuery, query)
            } else {
                // FTS 查询为空（纯特殊字符），退化为仅 LIKE 搜索
                contactDao.searchContactsByNameLikePagingSource(query)
            }
        }.flow
    }

    override fun personPagingSource(query: String): PagingSource<Int, PersonContactRow> {
        Log.d("ContactRepositoryImplTester", "Create database person page source; search=${query.isNotBlank()}")
        return contactDao.personPagingSource(PersonContactQueries.page(query))
    }

    override fun observePersonSections(query: String): Flow<List<PersonContactSection>> =
        contactDao.observePersonSections(PersonContactQueries.sections(query))

    override suspend fun getPersonContactIds(query: String): List<Long> = withContext(Dispatchers.IO) {
        contactDao.getPersonContactIds(PersonContactQueries.ids(query)).also {
            Log.d("ContactRepositoryImplTester", "Explicit select-all resolved ${it.size} IDs")
        }
    }

    override suspend fun getPersonAnchorPosition(query: String, anchor: PersonContactAnchor): Int = withContext(Dispatchers.IO) {
        contactDao.getPersonAnchorPosition(PersonContactQueries.position(query, anchor)).also {
            Log.d("ContactRepositoryImplTester", "Resolved stable person anchor to position=$it")
        }
    }

    override fun getLetterIndex(): Flow<List<LetterCount>> =
        contactDao.getLetterIndex()

    override suspend fun getContactById(id: Long): Contact? = withContext(Dispatchers.IO) {
        contactDao.getContactById(id)
    }

    override fun observeContactById(id: Long): Flow<Contact?> = contactDao.observeContactById(id)

    override fun getAllContactsWithFields(): Flow<List<ContactWithFields>> {
        return contactDao.getAllContacts().map { contacts ->
            contacts.map { contact ->
                ContactWithFields(contact, emptyList())
            }
        }
    }

    override suspend fun getContactWithFieldsById(id: Long): ContactWithFields? = withContext(Dispatchers.IO) {
        val contact = contactDao.getContactById(id) ?: return@withContext null
        val fieldValues = contactFieldValueDao.getFieldValuesByContactOnce(id)

        val fieldIds = fieldValues.mapNotNull { it.fieldId }.distinct()
        val customFieldIds = fieldValues.mapNotNull { it.customFieldId }.distinct()

        val fieldMap = if (fieldIds.isNotEmpty()) {
            contactFieldDao.getFieldsByIds(fieldIds).filter { it.isEnabled }.associateBy { it.id }
        } else emptyMap()
        val customFieldMap = if (customFieldIds.isNotEmpty()) {
            customFieldDao.getCustomFieldsByIds(customFieldIds).filter { it.isEnabled }.associateBy { it.id }
        } else emptyMap()

        val fields = fieldValues.mapNotNull { value ->
            if (value.fieldId != null) {
                val field = fieldMap[value.fieldId] ?: return@mapNotNull null
                ContactFieldDisplay(
                    valueId = value.id,
                    fieldId = field.id,
                    customFieldId = null,
                    fieldName = field.fieldName,
                    fieldKey = field.fieldKey,
                    icon = field.icon,
                    fieldType = null,
                    value = value.value,
                    sortOrder = field.sortOrder
                )
            } else if (value.customFieldId != null) {
                val customField = customFieldMap[value.customFieldId] ?: return@mapNotNull null
                ContactFieldDisplay(
                    valueId = value.id,
                    fieldId = null,
                    customFieldId = customField.id,
                    fieldName = customField.fieldName,
                    fieldKey = null,
                    icon = null,
                    fieldType = customField.fieldType,
                    value = value.value,
                    sortOrder = customField.sortOrder
                )
            } else null
        }.sortedBy { it.sortOrder }

        ContactWithFields(contact, fields)
    }

    override suspend fun insertContact(contact: Contact): Long = withContext(Dispatchers.IO) {
        val withPinyin = if (contact.pinyinInitial.isBlank() && contact.name.isNotBlank()) {
            contact.copy(pinyinInitial = PinyinUtils.getContactPinyinInitial(contact.name))
        } else contact
        contactDao.insertContact(withPinyin)
    }

    override suspend fun updateContact(contact: Contact) = contactMutex.withLock {
        db.withTransaction {
            val latest = contactDao.getContactById(contact.id) ?: return@withTransaction
            if (latest.createTime != contact.createTime || latest.updateTime > contact.updateTime) {
                Log.d("ContactRepositoryImplTester", "跳过身份已变化或过期的联系人快照")
                return@withTransaction
            }
            if (contact.avatarPath.isNullOrBlank() && contact.avatarUrl.isNullOrBlank() &&
                (!latest.avatarPath.isNullOrBlank() || !latest.avatarUrl.isNullOrBlank())) {
                db.blockProfile(latest, "avatar")
            }
            // 头像同步等操作可能携带旧备注和自介。仅文本编辑器可显式提交这些字段。
            contactDao.updateContact(latest.copy(name = contact.name, avatarUrl = contact.avatarUrl,
                avatarPath = contact.avatarPath, updateTime = contact.updateTime,
                pinyinInitial = normalizePinyinInitial(contact.name, contact.pinyinInitial)))
            contactDao.bumpContact(contact.id)
        }
    }

    override suspend fun updateContactText(contactId: Long, name: String?, note: String?, bio: String?) {
        require(name == null || name.isNotBlank())
        val changed = contactMutex.withLock {
            db.withTransaction {
                val latest = checkNotNull(contactDao.getContactById(contactId)) { "联系人已不存在" }
                val next = latest.copy(name = name ?: latest.name,
                    note = if (note == null) latest.note else note.ifBlank { null },
                    bio = if (bio == null) latest.bio else bio.ifBlank { null })
                if (next == latest) return@withTransaction false
                if (latest.bio != next.bio) {
                    changes.invalidate(contactId)
                    if (next.bio.isNullOrBlank()) db.blockProfile(latest, "bio")
                }
                contactDao.updateContact(next.copy(pinyinInitial = normalizePinyinInitial(next.name, latest.pinyinInitial),
                    updateTime = System.currentTimeMillis()))
                Log.d("ContactRepositoryImplTester", "已按最新记录保存改动过的文本字段")
                latest.bio != next.bio
            }
        }
        if (changed && contactId > 0 && !bio.isNullOrBlank()) changes.saved(contactId, emptyMap())
    }

    override suspend fun updateContactIdentity(
        contactId: Long, name: String?, avatarPath: String?, avatarUrl: String?,
    ): Unit = contactMutex.withLock {
        withContext(Dispatchers.IO) {
            val latest = requireNotNull(contactDao.getContactById(contactId)) { "Contact missing" }
            val resolvedName = name?.trim()?.takeIf(String::isNotEmpty) ?: latest.name
            val replaceAvatar = avatarPath != null || avatarUrl != null
            contactDao.updateContact(latest.copy(
                name = resolvedName,
                pinyinInitial = normalizePinyinInitial(resolvedName, latest.pinyinInitial),
                avatarPath = if (replaceAvatar) avatarPath else latest.avatarPath,
                avatarUrl = if (replaceAvatar) avatarUrl else latest.avatarUrl,
                updateTime = System.currentTimeMillis(),
            ))
            contactDao.bumpContact(contactId)
            Log.d("ContactRepositoryImplTester", "身份字段已更新，保留其他联系人数据")
        }
    }

    override suspend fun updateContactBio(contactId: Long, bio: String?) {
        val changed = contactMutex.withLock {
            db.withTransaction {
                val existing = contactDao.getContactById(contactId) ?: return@withTransaction false
                if (existing.bio == bio) return@withTransaction false
                changes.invalidate(contactId)
                if (bio.isNullOrBlank()) db.blockProfile(existing, "bio")
                contactDao.updateContact(existing.copy(bio = bio, updateTime = System.currentTimeMillis()))
                Log.d("ContactRepositoryImplTester", "个人介绍已更新，其他字段保留")
                true
            }
        }
        if (changed && contactId > 0 && !bio.isNullOrBlank()) changes.saved(contactId, emptyMap())
    }

    override suspend fun deleteContact(contact: Contact) = contactMutex.withLock {
        changes.invalidate(contact.id)
        contactDao.deleteContact(contact)
    }

    override suspend fun deleteByIds(ids: List<Long>) = contactMutex.withLock {
        Log.d("ContactRepositoryImplTester", "批量删除前取消资料补全，人数=${ids.size}")
        ids.forEach(changes::invalidate)
        contactDao.deleteContactsInBatches(ids)
    }

    override fun searchContacts(query: String): Flow<List<Contact>> {
        return if (query.isBlank()) {
            contactDao.getAllContacts()
        } else {
            val ftsQuery = escapeFtsQuery(query)
            Log.d("Tester", "searchContacts: length=${query.length}, indexed=${ftsQuery.isNotEmpty()}")
            if (ftsQuery.isNotEmpty()) {
                contactFtsDao.searchContactsCombined(ftsQuery, query)
            } else {
                // FTS 查询为空，退化到 LIKE 搜索 name + field values
                contactDao.searchContacts(query)
            }
        }
    }

    override suspend fun bumpContact(contactId: Long) = withContext(Dispatchers.IO) {
        contactDao.bumpContact(contactId)
    }

    // ========== 联系人社交平台操作 ==========

    override suspend fun updateContactPlatform(contactId: Long, fieldKey: String, entry: PlatformEntry) {
        contactMutex.withLock {
            db.withTransaction {
                val previous = contactPlatformDao.getPlatformsByContact(contactId).firstOrNull { it.platformKey == fieldKey }
                if (previous != null) {
                    changes.invalidate(contactId)
                    if (previous.value != entry.value || entry.jumpLink.isBlank() && entry.value.isNullOrBlank()) {
                        removeLegacyCopies(previous)
                    }
                }
                if (entry.jumpLink.isBlank() && entry.value.isNullOrBlank()) {
                    contactPlatformDao.deleteByContactAndKey(contactId, fieldKey)
                } else {
                    contactPlatformDao.insertPlatform(
                        ContactPlatform(
                            contactId = contactId,
                            platformKey = fieldKey,
                            value = entry.value,
                            displayName = entry.displayName,
                            jumpLink = entry.jumpLink,
                            originalLink = entry.originalLink,
                            avatarUrl = entry.avatarUrl
                        )
                    )
                }
            }
        }
    }

    override suspend fun enrichContactPlatform(
        contactId: Long, fieldKey: String, expected: PlatformEntry, resolved: PlatformEntry,
    ): ContactPlatform? = contactMutex.withLock {
        withContext(Dispatchers.IO) {
            val current = contactPlatformDao.getPlatformsByContact(contactId).firstOrNull { it.platformKey == fieldKey }
            if (current == null || current.value != expected.value || current.jumpLink != expected.jumpLink ||
                current.originalLink != expected.originalLink) {
                Log.d("ContactRepositoryImplTester", "丢弃过期平台资料，账号已变化或移除")
                return@withContext null
            }
            val enriched = current.fillMissingProfile(resolved)
            if (enriched != current) contactPlatformDao.insertPlatform(enriched)
            Log.d("ContactRepositoryImplTester", "平台资料补全完成，保留现有身份与手动资料")
            enriched
        }
    }

    override suspend fun addContactPlatforms(
        contactId: Long,
        entries: Map<String, PlatformEntry>
    ): AddPlatformsResult {
        val result = contactMutex.withLock { insertPlatforms(contactId, entries) }
        if (result == AddPlatformsResult.Saved && contactId > 0) changes.saved(contactId, entries)
        return result
    }

    private suspend fun insertPlatforms(contactId: Long, entries: Map<String, PlatformEntry>): AddPlatformsResult =
        withContext(Dispatchers.IO) {
            require(entries.isNotEmpty() && entries.all { (key, entry) ->
                key.isNotBlank() && (entry.jumpLink.isNotBlank() || !entry.value.isNullOrBlank())
            })
            if (contactDao.getContactById(contactId) == null) {
                Log.d("ContactRepositoryImplTester", "批量添加中止: contact missing")
                return@withContext AddPlatformsResult.ContactMissing
            }
            val keys = entries.keys.map(PlatformIdExtractor::normalizeToKey)
            require(keys.distinct().size == keys.size)
            val existingKeys = contactPlatformDao.getPlatformsByContact(contactId)
                .map { PlatformIdExtractor.normalizeToKey(it.platformKey) }.toSet()
            val duplicates = keys.toSet().intersect(existingKeys)
            if (duplicates.isNotEmpty()) {
                Log.d("ContactRepositoryImplTester", "批量添加中止: duplicateCount=${duplicates.size}")
                return@withContext AddPlatformsResult.Duplicate(duplicates)
            }
            // Room 的批量 @Insert 在同一事务内执行；持锁期间重读并校验，整批成功才返回。
            contactPlatformDao.insertPlatforms(entries.map { (key, entry) ->
                ContactPlatform(contactId = contactId, platformKey = key,
                    value = entry.value, displayName = entry.displayName,
                    jumpLink = entry.jumpLink, originalLink = entry.originalLink,
                    avatarUrl = entry.avatarUrl)
            })
            Log.d("ContactRepositoryImplTester", "批量添加完成: count=${entries.size}")
            AddPlatformsResult.Saved
        }

    override suspend fun removeContactPlatform(contactId: Long, fieldKey: String) = contactMutex.withLock {
        db.withTransaction {
            changes.invalidate(contactId)
            contactPlatformDao.getPlatformsByContact(contactId).firstOrNull { it.platformKey == fieldKey }
                ?.let { removeLegacyCopies(it) }
            contactPlatformDao.deleteByContactAndKey(contactId, fieldKey)
        }
    }

    /** 旧扫码可能同时写入平台表和普通字段。只清除同一账号的精确副本，不影响其他账号。 */
    private suspend fun removeLegacyCopies(previous: ContactPlatform) {
        val id = previous.contactId
        val key = previous.platformKey
        val values = listOfNotNull(previous.value, previous.jumpLink, previous.originalLink)
            .map(String::trim).filter(String::isNotBlank).toSet()
        if (values.isEmpty()) return
        val person = contactDao.getContactById(id) ?: return
        val old = person.platforms?.get(key)
        val oldIdentity = old?.value?.takeIf(String::isNotBlank) ?: old?.jumpLink?.takeIf(String::isNotBlank) ?: old?.originalLink
        if (oldIdentity?.trim() in values) {
            val remaining = person.platforms.orEmpty() - key
            contactDao.updateContact(person.copy(platforms = remaining.ifEmpty { null }))
        }
        val field = contactFieldDao.getFieldByKey(key) ?: return
        val copies = contactFieldValueDao.getFieldValuesByContactOnce(id).filter {
            it.fieldId == field.id && it.customFieldId == null && it.value.trim() in values
        }
        copies.forEach { contactFieldValueDao.deleteFieldValue(it) }
        Log.d("ContactRepositoryImplTester", "移除旧平台字段副本，数量=${copies.size}")
    }

    override suspend fun getAllContactPlatformsGrouped(): Map<Long, List<ContactPlatform>> =
        withContext(Dispatchers.IO) {
            contactPlatformDao.getAllPlatforms().groupBy { it.contactId }
        }

    override suspend fun getContactPlatformKeys(contactId: Long): Set<String> =
        withContext(Dispatchers.IO) {
            contactPlatformDao.getPlatformsByContact(contactId).map { it.platformKey }.toSet()
        }

    override suspend fun getContactPlatforms(contactId: Long): List<ContactPlatform> =
        withContext(Dispatchers.IO) {
            contactPlatformDao.getPlatformsByContact(contactId)
        }

    override fun observeContactPlatforms(contactId: Long): Flow<List<ContactPlatform>> =
        contactPlatformDao.observePlatformsByContact(contactId)

    // ========== 重复检测 ==========

    override suspend fun checkDuplicate(
        newContactName: String,
        fieldValues: Map<String, String>,
        customFieldValues: Map<Long, String>
    ): DuplicateCheckResult = withContext(Dispatchers.IO) {
        var bestMatch: Contact? = null
        var bestScore = 0f
        var matchedFields = emptyList<String>()

        // 1. Name matching: use SQL exact match first, then Jaccard for fuzzy
        if (newContactName.isNotBlank()) {
            val exactMatches = contactDao.getContactsByName(newContactName)
            for (contact in exactMatches) {
                if (contact.name.equals(newContactName, ignoreCase = true)) {
                    if (1.0f > bestScore) {
                        bestScore = 1.0f
                        bestMatch = contact
                        matchedFields = listOf("name")
                    }
                }
            }
            // Fuzzy: search contacts starting with similar prefix
            if (bestScore < 1.0f) {
                val prefixMatches = contactDao.searchContactsByName(newContactName).first()
                for (contact in prefixMatches) {
                    val nameSimilarity = calculateNameSimilarity(newContactName, contact.name)
                    if (nameSimilarity > 0.7f && nameSimilarity < 1.0f) {
                        val score = nameSimilarity * 0.5f
                        if (score > bestScore) {
                            bestScore = score
                            bestMatch = contact
                            matchedFields = listOf("name")
                        }
                    }
                }
            }
        }

        if (fieldValues.isEmpty() && customFieldValues.isEmpty()) {
            Log.d("ContactRepositoryImplTester", "姓名查重完成，命中=${bestMatch != null}")
            return@withContext DuplicateCheckResult(
                isDuplicate = bestScore >= 1.0f,
                existingContact = bestMatch,
                similarityScore = bestScore.coerceIn(0f, 2f),
                matchFields = matchedFields
            )
        }

        val platformKeys = fieldValues.keys.filter { it in PLATFORM_FIELD_KEYS }.toSet()

        for ((key, value) in fieldValues) {
            if (value.isBlank()) continue

            if (key in platformKeys) {
                // Use SQL to find platform duplicates directly
                val platformDuplicates = contactPlatformDao.findDuplicatesByPlatform(key, value, -1)
                for (contact in platformDuplicates) {
                    var score = 0f
                    val fields = mutableListOf<String>()
                    score += 1.0f
                    fields.add(key)
                    val nameSimilarity = calculateNameSimilarity(newContactName, contact.name)
                    if (nameSimilarity > 0.7f) {
                        score += nameSimilarity * 0.5f
                        fields.add("name")
                    }
                    if (score > bestScore) {
                        bestScore = score
                        bestMatch = contact
                        matchedFields = fields
                    }
                }
            } else {
                // 组合搜索：FTS 匹配 name + LIKE 匹配字段值/二维码/OCR
                val ftsQuery = escapeFtsQuery(value)
                Log.d("ContactRepositoryImplTester", "字段查重，使用全文检索=${ftsQuery.isNotEmpty()}")

                val potentialDuplicates = buildList {
                    addAll(scanResultDao.findPotentialDuplicates(value, null))
                    if (ftsQuery.isNotEmpty()) {
                        addAll(contactFtsDao.searchContactsFtsOnce(ftsQuery, 5))
                    }
                }.distinctBy { it.id }

                for (potential in potentialDuplicates) {
                    var score = 0f
                    val fields = mutableListOf<String>()
                    val existingValues = contactFieldValueDao.getFieldValuesByContactOnce(potential.id)
                    for (existingValue in existingValues) {
                        val fieldId = existingValue.fieldId ?: continue
                        val field = contactFieldDao.getFieldById(fieldId)
                        if (field != null && field.fieldKey == key && existingValue.value == value) {
                            score += 1.0f
                            fields.add(field.fieldName)
                        }
                    }
                    val nameSimilarity = calculateNameSimilarity(newContactName, potential.name)
                    if (nameSimilarity > 0.7f) {
                        score += nameSimilarity * 0.5f
                        fields.add("name")
                    }
                    if (score > bestScore) {
                        bestScore = score
                        bestMatch = potential
                        matchedFields = fields
                    }
                }
            }
        }

        Log.d("ContactRepositoryImplTester", "查重完成，命中=${bestMatch != null}，字段数=${matchedFields.size}")

        DuplicateCheckResult(
            isDuplicate = bestScore >= 1.0f,
            existingContact = bestMatch,
            similarityScore = bestScore.coerceIn(0f, 2f),
            matchFields = matchedFields
        )
    }

    private fun calculateNameSimilarity(name1: String, name2: String): Float {
        if (name1.equals(name2, ignoreCase = true)) return 1.0f
        val set1 = name1.lowercase().toSet()
        val set2 = name2.lowercase().toSet()
        val intersection = set1.intersect(set2).size.toFloat()
        val union = set1.union(set2).size.toFloat()
        return if (union > 0) intersection / union else 0f
    }

    /**
     * 规范化 pinyinInitial:只要 name 变化或当前 pinyinInitial 与按 name 重算的结果不一致,
     * 就用重算结果覆盖。空 name 退化为 '#'。
     *
     * 为什么放在 Repository 而不是 ViewModel:排序字段是 DB 一致性问题,不该依赖每个 caller
     * 记得去算。Repository 是写入最后一道关口,在此收敛契约。
     */
    private fun normalizePinyinInitial(name: String, currentPinyinInitial: String): String {
        if (name.isBlank()) return currentPinyinInitial.ifBlank { "#" }
        val expected = PinyinUtils.getContactPinyinInitial(name)
        // name 没变 + 当前 pinyinInitial 与重算一致 → 信任现有值(避免无意义 diff)
        // name 变了 或 当前值与重算不一致 → 用重算结果
        return if (currentPinyinInitial == expected) currentPinyinInitial else expected
    }
}

/** 转义旧版选择器的 FTS4 前缀查询。 */
private fun escapeFtsQuery(query: String): String {
    val sanitized = query.replace(Regex("[\"^~]"), "").trim()
    if (sanitized.isBlank()) return ""
    return "$sanitized*"
}
