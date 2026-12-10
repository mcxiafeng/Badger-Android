package top.mcxiafeng.badger.data.repository

import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.ai.AiTagGenerator
import top.mcxiafeng.badger.data.AppDatabase
import top.mcxiafeng.badger.data.CONTACT_ID_SQL_BATCH_SIZE
import top.mcxiafeng.badger.data.ContactDao
import top.mcxiafeng.badger.data.ContactTagCrossRef
import top.mcxiafeng.badger.data.ContactTagDao
import top.mcxiafeng.badger.data.ContactTagJoin
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.data.TagDao
import top.mcxiafeng.badger.data.TagExport
import top.mcxiafeng.badger.data.TagFtsDao
import top.mcxiafeng.badger.utils.PinyinUtils
import javax.inject.Inject

/**
 * 标签仓库实现。
 *
 * - 写关联后通过 [ContactDao.bumpContact] 触发 PagingSource/Flow 重发
 *   （参见 ContactRepositoryImpl.insertOne 注释解释的失效链路）。
 * - upsertTag 在同名已存在时返回现 id，避免 unique 索引冲突。
 * - [applyAiTagCandidatesAtomic] / [applyImportedTags] 用 [AppDatabase.withTransaction]
 *   包整个写入过程,任一失败整批回滚。
 */
class TagRepositoryImpl @Inject constructor(
    private val tagDao: TagDao,
    private val contactTagDao: ContactTagDao,
    private val tagFtsDao: TagFtsDao,
    private val contactDao: ContactDao,
    private val db: AppDatabase,
) : TagRepository {

    // ========== 标签 CRUD ==========

    override fun observeAllTags(): Flow<List<Tag>> = tagDao.observeAllTags()

    override suspend fun getAllTagsOnce(): List<Tag> = withContext(Dispatchers.IO) {
        tagDao.getAllTagsOnce()
    }

    override suspend fun getTagById(id: Long): Tag? = withContext(Dispatchers.IO) {
        tagDao.getTagById(id)
    }

    override suspend fun getTagByNameIgnoreCase(name: String): Tag? = withContext(Dispatchers.IO) {
        tagDao.getTagByNameIgnoreCase(name.trim())
    }

    override suspend fun saveTag(
        tagId: Long?, name: String, color: Long, showDot: Boolean,
    ): Long = withContext(Dispatchers.IO) {
        db.withTransaction {
            val trimmed = name.trim()
            require(trimmed.isNotEmpty()) { "标签名不能为空" }
            checkDuplicateName(trimmed, tagId)
            val initial = PinyinUtils.getContactPinyinInitial(trimmed)
            val savedId = if (tagId == null) {
                tagDao.insertTag(Tag(name = trimmed, color = color, pinyinInitial = initial, showDot = showDot))
            } else {
                check(tagDao.updateTagEditorFields(tagId, trimmed, initial, color, showDot) == 1) {
                    "标签已不存在，请刷新后重试"
                }
                contactTagDao.getContactIdsByTag(tagId).forEach { contactDao.bumpContact(it) }
                tagId
            }
            Log.d(TAG, "saveTag: id=$savedId created=${tagId == null}")
            savedId
        }
    }

    private suspend fun checkDuplicateName(name: String, tagId: Long?) {
        val existing = tagDao.getTagByNameIgnoreCase(name)
        require(existing == null || existing.id == tagId) { "已存在同名标签" }
    }

    override suspend fun upsertTag(
        name: String,
        color: Long,
        source: String,
    ): Long = withContext(Dispatchers.IO) {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "tag name must not be blank" }
        tagDao.getTagByName(trimmed)?.let { existing ->
            Log.d(TAG, "upsertTag: reuse existing tag id=${existing.id}")
            return@withContext existing.id
        }
        val tag = Tag(
            name = trimmed,
            color = color,
            pinyinInitial = PinyinUtils.getContactPinyinInitial(trimmed),
            source = source,
        )
        val newId = tagDao.insertTag(tag)
        Log.d(TAG, "upsertTag: created new tag id=$newId source=$source")
        newId
    }

    override suspend fun renameTag(id: Long, newName: String): Unit = withContext(Dispatchers.IO) {
        db.withTransaction {
            val trimmed = newName.trim()
            require(trimmed.isNotEmpty()) { "标签名不能为空" }
            checkDuplicateName(trimmed, id)
            check(tagDao.renameTag(id, trimmed, PinyinUtils.getContactPinyinInitial(trimmed)) == 1) {
                "标签已不存在，请刷新后重试"
            }
            Log.d(TAG, "renameTag: id=$id")
        }
    }

    override suspend fun recomputePinyinInitial(id: Long) = withContext(Dispatchers.IO) {
        val current = tagDao.getTagById(id) ?: return@withContext
        tagDao.updatePinyinInitial(id, PinyinUtils.getContactPinyinInitial(current.name))
    }

    override suspend fun deleteTag(id: Long) {
        forceDeleteTag(id)
    }

    override suspend fun setTagDotVisible(id: Long, show: Boolean): Unit = withContext(Dispatchers.IO) {
        db.withTransaction {
            check(tagDao.setTagDotVisible(id, show) == 1) { "标签已不存在，请刷新后重试" }
            contactTagDao.getContactIdsByTag(id).forEach { contactDao.bumpContact(it) }
            Log.d(TAG, "setTagDotVisible: id=$id show=$show")
        }
    }

    override suspend fun setTagColor(id: Long, color: Long): Unit = withContext(Dispatchers.IO) {
        db.withTransaction {
            check(tagDao.setTagColor(id, color) == 1) { "标签已不存在，请刷新后重试" }
            val affectedContactIds = contactTagDao.getContactIdsByTag(id)
            affectedContactIds.forEach { contactDao.bumpContact(it) }
            Log.d(TAG, "setTagColor: tagId=$id affected=${affectedContactIds.size}")
        }
    }

    override suspend fun searchTagsByName(query: String): List<Tag> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        tagDao.searchTagsByName(query)
    }

    override suspend fun searchTagsFts(query: String, limit: Int): List<Tag> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        // FTS4 MATCH 语法:用空格分词 + 加 * 表示前缀匹配
        val ftsQuery = query.trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .joinToString(" ") { "$it*" }
        if (ftsQuery.isBlank()) return@withContext emptyList()
        tagFtsDao.searchTagsFtsProjected(ftsQuery, limit).map { row ->
            Tag(
                id = row.id,
                name = row.name,
                color = row.color,
                pinyinInitial = row.pinyinInitial,
                source = row.source,
                showDot = row.showDot,
                createTime = row.createTime,
            )
        }
    }

    override suspend fun reassignTagUsage(fromTagId: Long, toTagId: Long): Unit = withContext(Dispatchers.IO) {
        require(fromTagId != toTagId) { "fromTagId and toTagId must differ" }
        db.withTransaction {
            checkNotNull(tagDao.getTagById(fromTagId)) { "源标签已不存在" }
            checkNotNull(tagDao.getTagById(toTagId)) { "目标标签已不存在" }
            val refs = contactTagDao.getCrossRefsByTag(fromTagId)
            contactTagDao.insertMissingCrossRefs(refs.map { it.copy(tagId = toTagId) })
            check(tagDao.deleteTagById(fromTagId) == 1) { "源标签已不存在" }
            refs.map { it.contactId }.distinct().forEach { contactDao.bumpContact(it) }
            Log.d(TAG, "reassignTagUsage: from=$fromTagId to=$toTagId affectedContacts=${refs.size}")
        }
    }

    override suspend fun forceDeleteTag(tagId: Long): List<Long> = withContext(Dispatchers.IO) {
        db.withTransaction {
            val affectedContactIds = contactTagDao.getContactIdsByTag(tagId).distinct()
            check(tagDao.deleteTagById(tagId) == 1) { "标签已不存在，请刷新后重试" }
            affectedContactIds.forEach { contactDao.bumpContact(it) }
            Log.d(TAG, "forceDeleteTag: tagId=$tagId affectedContacts=${affectedContactIds.size}")
            affectedContactIds
        }
    }

    // ========== 联系人 ↔ 标签 关联 ==========

    override fun observeTagsByContact(contactId: Long): Flow<List<Tag>> =
        contactTagDao.observeTagsByContact(contactId)

    override suspend fun getTagsByContact(contactId: Long): List<Tag> =
        withContext(Dispatchers.IO) {
            contactTagDao.getTagsByContactOnce(contactId)
        }

    override suspend fun getContactsByTag(tagId: Long): List<top.mcxiafeng.badger.data.Contact> =
        withContext(Dispatchers.IO) {
            val contactIds = contactTagDao.getContactIdsByTag(tagId)
            if (contactIds.isEmpty()) return@withContext emptyList()
            contactIds.mapNotNull { contactDao.getContactById(it) }
        }

    override suspend fun addTagToContact(contactId: Long, tagId: Long) = withContext(Dispatchers.IO) {
        contactTagDao.insertCrossRef(ContactTagCrossRef(contactId, tagId))
        bumpContact(contactId)
    }

    override suspend fun addTagsToContact(contactId: Long, tagIds: List<Long>) =
        withContext(Dispatchers.IO) {
            if (tagIds.isEmpty()) return@withContext
            contactTagDao.insertCrossRefs(tagIds.map { ContactTagCrossRef(contactId, it) })
            bumpContact(contactId)
        }

    override suspend fun addTagsToContacts(tagIds: List<Long>, contactIds: List<Long>): Int =
        withContext(Dispatchers.IO) {
            val batches = contactIds.distinct().chunked(CONTACT_ID_SQL_BATCH_SIZE)
            db.withTransaction {
                val changedContacts = mutableSetOf<Long>()
                val added = tagIds.distinct().sumOf { tagId ->
                    batches.sumOf { batch ->
                        val existing = contactTagDao.getExistingContactIdsWithTag(batch, tagId).toSet()
                        val missing = batch.filterNot(existing::contains)
                        contactTagDao.insertMissingCrossRefs(missing.map { ContactTagCrossRef(it, tagId) })
                        changedContacts += missing
                        missing.size
                    }
                }
                changedContacts.forEach { bumpContact(it) }
                Log.d(TAG, "Batch tag assignment; added=$added contacts=${changedContacts.size}")
                added
            }
        }

    override suspend fun removeTagFromContact(contactId: Long, tagId: Long) =
        withContext(Dispatchers.IO) {
            contactTagDao.removeCrossRef(contactId, tagId)
            bumpContact(contactId)
        }

    override suspend fun clearContactTags(contactId: Long) = withContext(Dispatchers.IO) {
        contactTagDao.clearContactTags(contactId)
        bumpContact(contactId)
    }

    override suspend fun clearContactTagsBySource(contactId: Long, source: String) = withContext(Dispatchers.IO) {
        contactTagDao.clearCrossRefsBySource(contactId, source)
        bumpContact(contactId)
        Log.d(TAG, "clearContactTagsBySource: contact=$contactId source=$source")
    }

    override suspend fun getCrossRefsForContacts(contactIds: List<Long>): List<ContactTagCrossRef> =
        withContext(Dispatchers.IO) {
            if (contactIds.isEmpty()) return@withContext emptyList()
            contactTagDao.getCrossRefsForContacts(contactIds)
        }

    override suspend fun getTagsForContactsOnce(contactIds: List<Long>): Map<Long, List<Tag>> =
        withContext(Dispatchers.IO) {
            if (contactIds.isEmpty()) return@withContext emptyMap()
            val rows = contactTagDao.getTagsForContactsOnce(contactIds)
            rows.groupBy { it.contactId }.mapValues { entry ->
                entry.value.map(::joinToTag)
            }
        }

    override fun observeTagsForContacts(contactIds: List<Long>): Flow<Map<Long, List<Tag>>> =
        contactTagDao.observeTagsForContacts(contactIds).map { rows ->
            rows.groupBy { it.contactId }.mapValues { entry ->
                entry.value.map(::joinToTag)
            }
        }

    private fun joinToTag(j: ContactTagJoin): Tag = Tag(
        id = j.id,
        name = j.name,
        color = j.color,
        pinyinInitial = j.pinyinInitial,
        source = j.source,
        showDot = j.showDot,
        createTime = j.createTime,
    )

    /**
     * 触发 PagingSource/Flow 重发（参见 ContactDao.bumpContact 注释）。
     * 单个联系人一次性 bump 即可，无需对每个 tag 单独处理。
     */
    private suspend fun bumpContact(contactId: Long) {
        contactDao.bumpContact(contactId)
    }

    /**
     * [P1-5] 原子采纳 AI 候选标签：先 distinctBy 去重，整批包在事务内，
     * 任一失败 → 整批回滚，避免半写入 + 撞 unique 索引 ABORT。
     *
     * @param contactId 目标联系人
     * @param selected AI 预览对话框中用户勾选的候选标签
     * @param source 写入 contact_tag.source 的值（默认 ai）
     */
    override suspend fun applyAiTagCandidatesAtomic(
        contactId: Long,
        selected: List<AiTagGenerator.TagCandidate>,
        source: String,
    ) = withContext(Dispatchers.IO) {
        // [P1-5] 先去重：同名 candidate 多次勾选只算一次
        val deduped = selected.distinctBy { it.name.trim() }.filter { it.name.isNotBlank() }
        if (deduped.isEmpty()) {
            Log.d(TAG, "applyAiTagCandidatesAtomic: empty after dedup, skip")
            return@withContext
        }
        val now = System.currentTimeMillis()
        db.withTransaction {
            val refs = deduped.map { c ->
                val tagId = if (c.matchedExisting && c.existingTagId != null) {
                    c.existingTagId
                } else {
                    // upsertTag 内部已处理同名复用;AI 标签统一 source="ai"
                    upsertTagInternal(c.name, c.color, source = "ai")
                }
                ContactTagCrossRef(
                    contactId = contactId,
                    tagId = tagId,
                    source = source,
                    confidence = c.confidence.takeIf { it in 0f..1f } ?: 1.0f,
                    createTime = now,
                )
            }
            contactTagDao.insertCrossRefs(refs)
        }
        bumpContact(contactId)
        Log.d(TAG, "applyAiTagCandidatesAtomic: contact=$contactId applied=${deduped.size}")
    }

    /**
     * [P1-5 / P1-9] 事务内 upsertTag（避免在事务外调用 withContext(Dispatchers.IO) 嵌套）。
     * 同名 tag 不重复创建,返回旧 id;source 跟随传入。
     */
    private suspend fun upsertTagInternal(name: String, color: Long, source: String): Long {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "tag name must not be blank" }
        val existing = tagDao.getTagByName(trimmed)
        return if (existing != null) {
            Log.d(TAG, "upsertTagInternal: reuse existing tag id=${existing.id}")
            existing.id
        } else {
            val tag = Tag(
                name = trimmed,
                color = color,
                pinyinInitial = PinyinUtils.getContactPinyinInitial(trimmed),
                source = source,
            )
            tagDao.insertTag(tag).also { newId ->
                Log.d(TAG, "upsertTagInternal: created id=$newId source=$source")
            }
        }
    }

    /**
     * [P1-9] 把导入的 tags 列表应用到指定联系人。
     * - 同名已存在的 tag：保持现有 source (用户手动改的 source 不能被导入覆盖);
     *   但 confidence/createTime 用导入的新值（因为是新建关联）。
     * - 整批包在一个事务里,任一失败回滚。
     */
    override suspend fun applyImportedTags(
        contactId: Long,
        tagExports: List<TagExport>,
        now: Long,
    ) = withContext(Dispatchers.IO) {
        if (tagExports.isEmpty()) return@withContext
        // 同名 tagExport 只写一次关联
        val deduped = tagExports.distinctBy { it.name.trim() }.filter { it.name.isNotBlank() }
        if (deduped.isEmpty()) return@withContext
        db.withTransaction {
            val refs = deduped.map { te ->
                val existing = tagDao.getTagByName(te.name.trim())
                val tagId = if (existing != null) {
                    // 同名已存在:不覆盖已有 source（保留用户手动修改）;
                    // color 如果不同,更新（用户期待"无损还原"）。
                    if (existing.color != te.color) {
                        try {
                            tagDao.setTagColor(existing.id, te.color)
                            Log.d(TAG, "applyImportedTags: kept existing id=${existing.id}, color synced")
                        } catch (e: Exception) {
                            Log.w(TAG, "applyImportedTags: color update failed for id=${existing.id}", e)
                        }
                    }
                    existing.id
                } else {
                    // 新建:source 跟随导入 JSON
                    val tag = Tag(
                        name = te.name.trim(),
                        color = te.color,
                        pinyinInitial = PinyinUtils.getContactPinyinInitial(te.name.trim()),
                        source = te.source.ifBlank { "import" },
                    )
                    tagDao.insertTag(tag)
                }
                ContactTagCrossRef(
                    contactId = contactId,
                    tagId = tagId,
                    source = te.source.ifBlank { "import" },
                    confidence = te.confidence.takeIf { it in 0f..1f } ?: 1.0f,
                    createTime = te.createTime.takeIf { it > 0 } ?: now,
                )
            }
            contactTagDao.insertCrossRefs(refs)
        }
        bumpContact(contactId)
        Log.d(TAG, "applyImportedTags: contact=$contactId applied=${deduped.size}")
    }

    private companion object {
        const val TAG = "TagRepositoryImplTester"
    }
}
