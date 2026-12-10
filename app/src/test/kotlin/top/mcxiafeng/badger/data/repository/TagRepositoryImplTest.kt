package top.mcxiafeng.badger.data.repository

import android.app.Application
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactTagCrossRef
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.testutil.InMemoryDatabaseRule

/** 使用真实 Room 验证关联元数据、事务回滚和列级写入，而非仅验证 DAO 调用。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class TagRepositoryImplTest {
    @get:Rule
    val databaseRule = InMemoryDatabaseRule(RuntimeEnvironment.getApplication())
    private val db get() = databaseRule.db
    private lateinit var repository: TagRepositoryImpl

    @Before
    fun setup() {
        repository = TagRepositoryImpl(db.tagDao(), db.contactTagDao(), db.tagFtsDao(), db.contactDao(), db)
    }

    @Test
    fun merge_preservesSourceMetadataAndExistingTargetAssociation() = runBlocking<Unit> {
        seedMergeData()
        val sourceOnly = ContactTagCrossRef(101L, 1L, "ai", 0.65f, 123L)
        val overlappingSource = ContactTagCrossRef(102L, 1L, "import", 0.75f, 456L)
        val existingTarget = ContactTagCrossRef(102L, 2L, "manual", 1f, 789L)
        db.contactTagDao().insertCrossRefs(listOf(sourceOnly, overlappingSource, existingTarget))

        repository.reassignTagUsage(1L, 2L)

        assertThat(db.tagDao().getTagById(1L)).isNull()
        assertThat(db.contactTagDao().getCrossRefsForContacts(listOf(101L, 102L)))
            .containsExactly(sourceOnly.copy(tagId = 2L), existingTarget)
        assertThat(db.tagDao().getTagById(2L)?.source).isEqualTo("manual")
    }

    @Test
    fun merge_deleteFailure_rollsBackTransferredAssociations() = runBlocking<Unit> {
        seedMergeData()
        val source = ContactTagCrossRef(101L, 1L, "ai", 0.4f, 12L)
        db.contactTagDao().insertCrossRef(source)
        db.openHelper.writableDatabase.execSQL(
            """CREATE TRIGGER reject_source_delete BEFORE DELETE ON tags WHEN OLD.id = 1
                BEGIN SELECT RAISE(ABORT, 'injected delete failure'); END"""
        )

        val result = runCatching { repository.reassignTagUsage(1L, 2L) }

        assertThat(result.isFailure).isTrue()
        assertThat(db.tagDao().getTagById(1L)).isNotNull()
        assertThat(db.contactTagDao().getCrossRefsForContacts(listOf(101L))).containsExactly(source)
    }

    @Test
    fun merge_missingTargetFailsEvenWhenSourceHasNoContacts() = runBlocking<Unit> {
        db.tagDao().insertTag(Tag(id = 1L, name = "Source"))

        val result = runCatching { repository.reassignTagUsage(1L, 999L) }

        assertThat(result.isFailure).isTrue()
        assertThat(db.tagDao().getTagById(1L)).isNotNull()
    }

    @Test
    fun forceDelete_contactRefreshFailure_rollsBackTagAndCascade() = runBlocking<Unit> {
        seedMergeData()
        val ref = ContactTagCrossRef(101L, 1L, "legacy", 0.9f, 123L)
        db.contactTagDao().insertCrossRef(ref)
        failContactRefresh()

        val result = runCatching { repository.forceDeleteTag(1L) }

        assertThat(result.isFailure).isTrue()
        assertThat(db.tagDao().getTagById(1L)).isNotNull()
        assertThat(db.contactTagDao().getCrossRefsForContacts(listOf(101L))).containsExactly(ref)
    }

    @Test
    fun save_contactRefreshFailure_rollsBackAllEditorFields() = runBlocking<Unit> {
        seedMergeData()
        db.contactTagDao().insertCrossRef(ContactTagCrossRef(101L, 1L))
        val original = db.tagDao().getTagById(1L)
        failContactRefresh()

        val result = runCatching { repository.saveTag(1L, "Renamed", 0xFF123456L, false) }

        assertThat(result.isFailure).isTrue()
        assertThat(db.tagDao().getTagById(1L)).isEqualTo(original)
    }

    @Test
    fun duplicateValidation_isExactAndNotLimitedToThirtySearchResults() = runBlocking<Unit> {
        repeat(35) { index ->
            db.tagDao().insertTag(Tag(name = "A${index}Needle", pinyinInitial = "A"))
        }
        val existing = db.tagDao().insertTag(Tag(name = "Needle", pinyinInitial = "N"))
        val other = db.tagDao().insertTag(Tag(name = "Other", pinyinInitial = "O"))
        assertThat(db.tagDao().searchTagsByName("Needle").map { it.id }).doesNotContain(existing)

        assertThat(repository.getTagByNameIgnoreCase("needle")?.id).isEqualTo(existing)
        assertThat(runCatching { repository.saveTag(null, " needle ", 0xFF123456L, true) }.isFailure).isTrue()
        assertThat(runCatching { repository.renameTag(other, "NEEDLE") }.isFailure).isTrue()
        assertThat(db.tagDao().getTagById(other)?.name).isEqualTo("Other")
    }

    @Test
    fun colorAndEditorUpdates_preserveUnrelatedColumnsAndAssociation() = runBlocking<Unit> {
        seedMergeData()
        val original = Tag(id = 1L, name = "Latest", pinyinInitial = "L", source = "ai", showDot = false, createTime = 123L)
        db.tagDao().updateTag(original)
        val ref = ContactTagCrossRef(101L, 1L, "ai", 0.7f, 789L)
        db.contactTagDao().insertCrossRef(ref)

        repository.setTagColor(1L, 0xFF123456L)
        assertThat(db.tagDao().getTagById(1L)).isEqualTo(original.copy(color = 0xFF123456L))
        repository.saveTag(1L, "Edited", 0xFF654321L, true)
        val edited = requireNotNull(db.tagDao().getTagById(1L))
        assertThat(edited.name).isEqualTo("Edited")
        assertThat(edited.color).isEqualTo(0xFF654321L)
        assertThat(edited.showDot).isTrue()
        assertThat(edited.source).isEqualTo(original.source)
        assertThat(edited.createTime).isEqualTo(original.createTime)
        assertThat(db.contactTagDao().getCrossRefsForContacts(listOf(101L))).containsExactly(ref)
    }

    @Test
    fun addTagToContacts_skipsExistingLinksPreservesAiMetadataAndIsIdempotent() = runBlocking<Unit> {
        seedMergeData()
        val aiRef = ContactTagCrossRef(101L, 1L, "ai", 0.6f, 111L)
        db.contactTagDao().insertCrossRef(aiRef)

        val added = repository.addTagsToContacts(listOf(1L), listOf(101L, 102L))

        assertThat(added).isEqualTo(1)
        val refs = db.contactTagDao().getCrossRefsForContacts(listOf(101L, 102L))
        assertThat(refs).hasSize(2)
        assertThat(refs.first { it.contactId == 101L }).isEqualTo(aiRef)
        val manualRef = refs.first { it.contactId == 102L }
        assertThat(manualRef.tagId).isEqualTo(1L)
        assertThat(manualRef.source).isEqualTo("manual")
        assertThat(manualRef.confidence).isEqualTo(1f)
        // 重复执行幂等：全部已挂时跳过写入
        assertThat(repository.addTagsToContacts(listOf(1L), listOf(101L, 102L))).isEqualTo(0)
        assertThat(db.contactTagDao().getCrossRefsForContacts(listOf(101L, 102L))).hasSize(2)
    }

    @Test
    fun staleTagRollsBackTheWholeAssignment() = runBlocking<Unit> {
        seedMergeData()

        val result = runCatching { repository.addTagsToContacts(listOf(1L, 999L), listOf(101L, 102L)) }

        assertThat(result.isFailure).isTrue()
        assertThat(db.contactTagDao().getCrossRefsForContacts(listOf(101L, 102L))).isEmpty()
    }

    @Test
    fun missingTagWrites_failInsteadOfReportingSuccess() = runBlocking<Unit> {
        assertThat(runCatching { repository.setTagColor(999L, 0xFF123456L) }.isFailure).isTrue()
        assertThat(runCatching { repository.forceDeleteTag(999L) }.isFailure).isTrue()
        assertThat(runCatching { repository.saveTag(999L, "Missing", 0xFF123456L, true) }.isFailure).isTrue()
    }

    private suspend fun seedMergeData() {
        db.contactDao().insertContact(Contact(id = 101L, name = "First"))
        db.contactDao().insertContact(Contact(id = 102L, name = "Second"))
        db.tagDao().insertTag(Tag(id = 1L, name = "Source", source = "ai"))
        db.tagDao().insertTag(Tag(id = 2L, name = "Target"))
    }

    private fun failContactRefresh() {
        db.openHelper.writableDatabase.execSQL(
            """CREATE TRIGGER reject_contact_refresh BEFORE UPDATE ON contacts
                BEGIN SELECT RAISE(ABORT, 'injected refresh failure'); END"""
        )
    }
}
