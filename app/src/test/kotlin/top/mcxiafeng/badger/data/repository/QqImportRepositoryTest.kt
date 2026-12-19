package top.mcxiafeng.badger.data.repository

import android.app.Application
import android.content.Context
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.CardCollection
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactField
import top.mcxiafeng.badger.data.ContactFieldValue
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.ContactSearchIndex
import top.mcxiafeng.badger.data.ContactTagCrossRef
import top.mcxiafeng.badger.data.MY_CONTACT_ID
import top.mcxiafeng.badger.data.PersonContactQueries
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.data.QAuxvFriendEntry
import top.mcxiafeng.badger.data.QAuxvFriendImporter
import top.mcxiafeng.badger.data.QqImportAction
import top.mcxiafeng.badger.data.QqImportAssignment
import top.mcxiafeng.badger.data.QqImportCommitResult
import top.mcxiafeng.badger.data.QqImportCounts
import top.mcxiafeng.badger.data.QqImportDraft
import top.mcxiafeng.badger.data.QqImportError
import top.mcxiafeng.badger.data.QqImportException
import top.mcxiafeng.badger.data.QqImportManageException
import top.mcxiafeng.badger.data.QqImportPlan
import top.mcxiafeng.badger.data.QqImportReceipt
import top.mcxiafeng.badger.data.QqImportSkipReason
import top.mcxiafeng.badger.data.QqSourceBatch
import top.mcxiafeng.badger.data.QqSourceGroup
import top.mcxiafeng.badger.data.QqSourceReport
import top.mcxiafeng.badger.data.QqTargetBlock
import top.mcxiafeng.badger.data.ScanResult
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.data.account.AccountContext
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.data.account.AccountWriteLocks
import top.mcxiafeng.badger.testutil.InMemoryDatabaseRule
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class QqImportRepositoryTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    @get:Rule val rule = InMemoryDatabaseRule(context)
    private val db get() = rule.db
    private lateinit var store: AccountStore
    private lateinit var scope: AccountScope
    private lateinit var collections: CollectionRepositoryImpl
    private lateinit var tags: TagRepositoryImpl
    private lateinit var repository: QqImportRepository

    @Before
    fun setup() {
        ContactSearchIndex.onOpen(db.openHelper.writableDatabase)
        store = AccountStore(context)
        scope = store.switchToLocal()
        collections = CollectionRepositoryImpl(db.cardCollectionDao(), db.scanResultDao(), db.contactDao())
        tags = TagRepositoryImpl(db.tagDao(), db.contactTagDao(), db.tagFtsDao(), db.contactDao(), db)
        repository = QqImportRepositoryImpl(db, scope, store, collections, tags, AccountContext(context, scope))
    }

    private fun entry(uin: Long, name: String = "Remark", nick: String? = "Nick", group: QqSourceGroup? = null) =
        QAuxvFriendEntry(uin, name, name, nick, 4, group)

    private fun draft(entries: List<QAuxvFriendEntry>) = QqImportDraft(
        source = QqSourceBatch(scope.key, UUID.randomUUID().toString(), "input.csv", entries),
        selectedUins = entries.mapTo(mutableSetOf()) { it.uin },
    )

    private suspend fun save(plan: QqImportPlan): QqImportReceipt {
        val result = repository.commit(plan)
        assertThat(result).isInstanceOf(QqImportCommitResult.Saved::class.java)
        val receipt = (result as QqImportCommitResult.Saved).receipt
        assertThat(receipt.counts).isEqualTo(plan.counts)
        assertThat(receipt.rows.map { it.row }).isEqualTo(plan.rows)
        return receipt
    }

    private suspend fun contact(name: String, number: Long? = null, nickname: String? = null): Long {
        val id = db.contactDao().insertContact(Contact(name = name))
        if (number != null) db.contactPlatformDao().insertPlatform(ContactPlatform(
            contactId = id, platformKey = "qq", value = number.toString(), displayName = nickname,
            jumpLink = "https://example.invalid/old", originalLink = "original", avatarUrl = "existing",
        ))
        return id
    }

    private suspend fun qq(id: Long) = db.contactPlatformDao().getPlatformsByContact(id).single { it.platformKey == "qq" }
    private suspend fun members(id: Long) = db.scanResultDao().getContactCollectionIds(id).first()
    private suspend fun search(text: String) = db.contactDao().getPersonContactIds(PersonContactQueries.ids(text))
    private fun qqAvatarUrl(number: String) = "https://q1.qlogo.cn/g?b=qq&nk=$number&s=100"

    @Test
    fun nineRecordsGiveFiveChoicesAndReceiptReflectsOnlyActualContactChanges() = runBlocking<Unit> {
        val parsed = QAuxvFriendImporter.parseWithReport("""
            10001,Alice,NewNick,4
            10002,Other,LinkedNick,4
            10003,Source,MissingNick,4
            10004,Source,DoNotReplace,4
            10005,Skipped,SkippedNick,4
            10001,Alice,NewNick,4
            10006,One,Conflict,4
            10006,Two,Conflict,4
            invalid,Ignore,Ignore,4
        """.trimIndent())
        assertThat(parsed.report).isEqualTo(QqSourceReport(1, 1, 1))
        val linked = contact("Handwritten")
        val fill = contact("Keep name", 10003L)
        val original = qq(fill)
        val unchanged = contact("Alice", 10004L, "Manual nickname")
        val input = draft(parsed.entries).copy(links = mapOf(10002L to linked), skippedUins = setOf(10005L))
        val plan = repository.preview(input)
        assertThat(plan.counts).isEqualTo(QqImportCounts(5, 1, 1, 3))
        assertThat(plan.rows[1].linked).isTrue()
        assertThat(plan.rows[2].skipReason).isEqualTo(QqImportSkipReason.UNCHANGED)
        assertThat(plan.rows.mapNotNull { it.skipReason }).containsExactly(
            QqImportSkipReason.UNCHANGED, QqImportSkipReason.UNCHANGED, QqImportSkipReason.USER).inOrder()
        val result = save(plan)
        val created = checkNotNull(result.rows.first().contactId)
        assertThat(result.rows.map { it.contactId }).isEqualTo(listOf(created, linked, null, null, null))
        assertThat(created).isNotEqualTo(unchanged)
        val person = checkNotNull(db.contactDao().getContactById(created))
        assertThat(person.name).isEqualTo("Alice")
        assertThat(person.pinyinInitial).isEqualTo("A")
        assertThat(person.avatarUrl).isEqualTo(qqAvatarUrl("10001"))
        assertThat(qq(created).displayName).isEqualTo("Alice")
        assertThat(qq(created).avatarUrl).isEqualTo(qqAvatarUrl("10001"))
        assertThat(qq(created).jumpLink).endsWith("?qq=10001")
        assertThat(db.contactDao().getContactById(linked)?.name).isEqualTo("Handwritten")
        assertThat(qq(linked).value).isEqualTo("10002")
        // 追加场景只补 QQ 号与归属，不覆盖已有资料。
        assertThat(qq(fill)).isEqualTo(original)
        assertThat(qq(unchanged).displayName).isEqualTo("Manual nickname")
        assertThat(search("MissingNick")).isEmpty()
        assertThat(search("10001")).containsExactly(created)
        assertThat(search("SkippedNick")).isEmpty()
        val repeated = draft(parsed.entries).copy(skippedUins = input.skippedUins)
        assertThat(save(repository.preview(repeated)).counts).isEqualTo(QqImportCounts(5, 0, 0, 5))
    }

    @Test
    fun groupsAppendOnlyMissingMembershipsAndPreserveLocalIdentityHistoryAndAiMetadata() = runBlocking<Unit> {
        val avatar = File(context.filesDir, "trusted.webp").apply { writeBytes(byteArrayOf(1, 2)) }
        val person = Contact(id = 10L, name = "My name", avatarPath = avatar.path, avatarUrl = "original",
            note = "keep", bio = "bio", pinyinInitial = "M")
        val id = db.contactDao().insertContact(person)
        val existing = ContactPlatform(id = 3L, contactId = id, platformKey = "bilibili", value = "101", displayName = "Local")
        db.contactPlatformDao().insertPlatform(existing)
        val folder = db.cardCollectionDao().insertCollection(CardCollection(name = "B"))
        val tag = db.tagDao().insertTag(Tag(name = "Group A"))
        val extra = db.tagDao().insertTag(Tag(name = "Group B"))
        val old = ContactTagCrossRef(id, tag, "ai", 0.7f, 31L)
        db.contactTagDao().insertCrossRef(old)
        val scans = listOf("scan", "photo").mapIndexed { index, source ->
            ScanResult(id = index + 1L, contactId = id, collectionId = 1L, sourceType = source, rawData = "keep")
        }
        db.scanResultDao().insertScanResults(scans)
        val group = QqSourceGroup("a", "First")
        val entries = listOf(entry(1L, group = group), entry(2L, group = QqSourceGroup("b", "Second")),
            entry(3L, group = group), entry(4L, nick = null))
        val input = draft(entries).copy(links = mapOf(1L to id), selectedUins = setOf(1L, 2L, 4L), assignments = mapOf(
            "a" to QqImportAssignment(1L, setOf(tag, extra)), "b" to QqImportAssignment(folder, setOf(extra))))
        assertThat(repository.options().tags.map { it.id }).containsExactly(tag, extra)
        val plan = repository.preview(input)
        val first = plan.rows.first()
        assertThat(first.target?.avatarPath).isEqualTo(avatar.canonicalPath)
        assertThat(first.target?.platformValue).isEqualTo("Local")
        assertThat(first.addedCollection).isNull()
        assertThat(first.addedTags.map { it.id }).containsExactly(extra)
        val result = save(plan)
        val second = checkNotNull(result.rows[1].contactId)
        val ungrouped = checkNotNull(result.rows[2].contactId)
        assertThat(db.contactDao().getContactById(id)).isEqualTo(person)
        assertThat(db.contactPlatformDao().getPlatformsByContact(id)).contains(existing)
        assertThat(avatar.readBytes()).isEqualTo(byteArrayOf(1, 2))
        assertThat(db.scanResultDao().getScanResultsByContact(id).first()).containsExactlyElementsIn(scans)
        assertThat(db.contactTagDao().getCrossRefsByTag(tag)).containsExactly(old)
        assertThat(db.contactTagDao().getContactIdsByTag(extra)).containsExactly(id, second)
        assertThat(members(second)).containsExactly(folder)
        assertThat(members(ungrouped)).isEmpty()
        // 昵称备注优先：无分组好友的 QQ 平台行直接写备注。
        assertThat(qq(ungrouped).displayName).isEqualTo("Remark")
        assertThat(db.contactPlatformDao().getAllPlatforms().map { it.value }).doesNotContain("3")
    }

    @Test
    fun ambiguousSelfLegacyAndLinkOnlyAccountsNeverAllowDuplicateAssociation() = runBlocking<Unit> {
        db.contactDao().insertContact(Contact(MY_CONTACT_ID, "Me"))
        db.contactPlatformDao().insertPlatform(ContactPlatform(contactId = MY_CONTACT_ID, platformKey = "qq", value = "50001"))
        contact("One", 50002L)
        contact("Two", 50002L)
        val legacy = db.contactDao().insertContact(Contact(name = "Old", platforms = mapOf(
            "qq" to PlatformEntry(value = "50003", displayName = "Existing", jumpLink = "original"))))
        val link = contact("Link")
        db.contactPlatformDao().insertPlatform(ContactPlatform(contactId = link, platformKey = "qq",
            jumpLink = "https://tool.gljlw.com/qq/?qq=50004"))
        val field = contact("Old field")
        db.contactFieldValueDao().insertFieldValue(ContactFieldValue(contactId = field, fieldId = 4L, value = "50005"))
        val input = draft((50001L..50006L).map { entry(it) })
        val choices = repository.targets(input, 50006L).items
        assertThat(choices.map { it.contactId }).doesNotContain(MY_CONTACT_ID)
        assertThat(choices.map { it.contactId }).containsAtLeast(legacy, link, field)
        assertThat(choices.all { it.block == QqTargetBlock.HAS_QQ }).isTrue()
        val plan = repository.preview(input.copy(links = mapOf(50006L to legacy)))
        assertThat(plan.rows.map { it.skipReason }).containsExactly(QqImportSkipReason.SELF,
            QqImportSkipReason.AMBIGUOUS, QqImportSkipReason.UNCHANGED, QqImportSkipReason.AMBIGUOUS,
            QqImportSkipReason.AMBIGUOUS, QqImportSkipReason.TARGET_UNAVAILABLE).inOrder()
        assertThat(save(plan).rows.all { it.contactId == null }).isTrue()
        assertThat(db.contactPlatformDao().getPlatformsByContact(legacy)).isEmpty()
        assertThat(qq(link).value).isNull()
    }

    @Test
    fun legacyQqProfilePathBlocksReimportAndAssociationWithoutTreatingGroupIdsAsPeople() = runBlocking<Unit> {
        val person = contact("Old account")
        val group = contact("Group")
        val input = draft(listOf(entry(50007L), entry(50008L)))
        val before = repository.preview(input)
        val platforms = db.contactPlatformDao()
        platforms.insertPlatform(ContactPlatform(contactId = person, platformKey = "QQ 号",
            jumpLink = "https://some.qq.com/50007/"))
        platforms.insertPlatform(ContactPlatform(contactId = group, platformKey = "qqGroup", value = "50008"))
        assertThat(repository.commit(before)).isEqualTo(QqImportCommitResult.ReviewRequired)
        val plan = repository.preview(input)
        assertThat(plan.rows.first().skipReason).isEqualTo(QqImportSkipReason.AMBIGUOUS)
        assertThat(plan.rows.last().action).isEqualTo(QqImportAction.CREATE)
        val choices = repository.targets(input, 50008L).items.associateBy { it.contactId }
        assertThat(choices.getValue(person).block).isEqualTo(QqTargetBlock.HAS_QQ)
        assertThat(choices.getValue(group).block).isNull()
        assertThat(save(plan).counts).isEqualTo(QqImportCounts(2, 1, 0, 1))
        assertThat(platforms.getPlatformsByContact(person).single().value).isNull()
    }

    @Test
    fun multiValueAndNumberedKeysReserveEveryNumberWithoutAllowingAutomaticUpdatesOrLinks() = runBlocking<Unit> {
        val profiles = db.userProfileDao()
        val profile = checkNotNull(profiles.getProfileOnce()).copy(platforms = mapOf(
            "qq" to PlatformEntry(value = "61001, 61002"), "qq_2" to PlatformEntry(value = "61003")))
        profiles.saveProfile(profile)
        val multi = contact("Multiple")
        val shared = contact("Also has second number", 61005L)
        val numbered = contact("Numbered")
        val field = contact("Old field")
        val legacy = db.contactDao().insertContact(Contact(name = "Old map", platforms = mapOf(
            "qq_1" to PlatformEntry(value = "61009"))))
        val fieldId = db.contactFieldDao().insertField(ContactField(fieldName = "QQ", fieldKey = "qq_3"))
        db.contactFieldValueDao().insertFieldValue(ContactFieldValue(contactId = field, fieldId = fieldId, value = "61007，61008"))
        val dao = db.contactPlatformDao()
        dao.insertPlatforms(listOf(
            ContactPlatform(contactId = multi, platformKey = "qq", value = "61004, 61005"),
            ContactPlatform(contactId = numbered, platformKey = "QQ_12", value = "61006"),
        ))
        val original = dao.getAllPlatforms()
        val input = draft((61001L..61010L).map { entry(it) })
        val choices = repository.targets(input, 61010L).items
        assertThat(choices.map { it.contactId }).containsExactly(multi, shared, numbered, field, legacy)
        assertThat(choices.all { it.block == QqTargetBlock.HAS_QQ }).isTrue()
        val plan = repository.preview(input.copy(links = mapOf(61010L to numbered)))
        assertThat(plan.rows.take(3).all { it.skipReason == QqImportSkipReason.SELF }).isTrue()
        assertThat(plan.rows.subList(3, 9).all { it.skipReason == QqImportSkipReason.AMBIGUOUS }).isTrue()
        assertThat(plan.rows.last().skipReason).isEqualTo(QqImportSkipReason.TARGET_UNAVAILABLE)
        assertThat(save(plan).counts).isEqualTo(QqImportCounts(10, 0, 0, 10))
        assertThat(profiles.getProfileOnce()).isEqualTo(profile)
        assertThat(dao.getAllPlatforms()).containsExactlyElementsIn(original)
        assertThat(db.contactDao().getAllContacts().first()).hasSize(5)
    }

    @Test
    fun newlyOccupiedNumberOrNumberedTargetInvalidatesAllRowsBeforeWriting() = runBlocking<Unit> {
        val existing = contact("Single", 62001L)
        val other = contact("Other")
        val target = contact("Target")
        val tag = db.tagDao().insertTag(Tag(name = "Group"))
        val input = draft((62001L..62003L).map { entry(it) }).copy(links = mapOf(62003L to target),
            assignments = mapOf(null to QqImportAssignment(1L, setOf(tag))))
        val before = repository.preview(input)
        assertThat(before.counts).isEqualTo(QqImportCounts(3, 1, 2, 0))
        val dao = db.contactPlatformDao()
        dao.insertPlatform(ContactPlatform(contactId = other, platformKey = "qq", value = "62002,62004"))
        assertThat(repository.commit(before)).isEqualTo(QqImportCommitResult.ReviewRequired)
        val next = repository.preview(input)
        assertThat(next.rows[1].skipReason).isEqualTo(QqImportSkipReason.AMBIGUOUS)
        dao.insertPlatform(ContactPlatform(contactId = target, platformKey = "qq_1", value = "62005"))
        assertThat(repository.commit(next)).isEqualTo(QqImportCommitResult.ReviewRequired)
        assertThat(repository.preview(input).rows.last().skipReason).isEqualTo(QqImportSkipReason.TARGET_UNAVAILABLE)
        assertThat(db.contactDao().getAllContacts().first()).hasSize(3)
        assertThat(qq(existing).displayName).isNull()
        assertThat(dao.getPlatformsByContact(target).single().platformKey).isEqualTo("qq_1")
        assertThat(db.scanResultDao().getAllScanResults().first()).isEmpty()
        assertThat(db.contactTagDao().getCrossRefsByTag(tag)).isEmpty()
    }

    @Test
    fun selectorDeduplicatesSearchAndRechecksReservedReleasedAndRestoredLinks() = runBlocking<Unit> {
        val id = contact("Local")
        listOf("Match A", "Match B").forEach { name ->
            val tag = db.tagDao().insertTag(Tag(name = name))
            db.contactTagDao().insertCrossRef(ContactTagCrossRef(id, tag))
        }
        val input = draft(listOf(entry(1L), entry(2L))).copy(links = mapOf(1L to id))
        assertThat(repository.targets(input, 2L, "Match").items.single().block).isEqualTo(QqTargetBlock.RESERVED)
        val released = input.copy(skippedUins = setOf(1L))
        assertThat(repository.targets(released, 2L).items.single().block).isNull()
        val both = released.copy(links = mapOf(1L to id, 2L to id))
        val restored = repository.preview(both.copy(skippedUins = emptySet()))
        assertThat(restored.rows.all { it.skipReason == QqImportSkipReason.TARGET_UNAVAILABLE }).isTrue()
        val plan = repository.preview(both.copy(revision = 1L))
        assertThat(repository.commit(restored)).isEqualTo(QqImportCommitResult.ReviewRequired)
        assertThat(save(plan).rows.map { it.contactId }).isEqualTo(listOf(null, id))
        assertThat(qq(id).value).isEqualTo("2")
    }

    @Test
    fun changedOrDeletedTargetAndNewAccountOwnerInvalidateEntireBatch() = runBlocking<Unit> {
        val id = contact("Local")
        val input = draft(listOf(entry(1L), entry(2L))).copy(links = mapOf(2L to id))
        val original = checkNotNull(db.contactDao().getContactById(id))
        val beforeEdit = repository.preview(input)
        db.contactDao().updateContact(original.copy(name = "Edited"))
        assertThat(repository.commit(beforeEdit)).isEqualTo(QqImportCommitResult.ReviewRequired)
        val beforeDelete = repository.preview(input)
        db.contactDao().deleteContact(original)
        assertThat(repository.commit(beforeDelete)).isEqualTo(QqImportCommitResult.ReviewRequired)
        assertThat(db.contactDao().getAllContacts().first()).isEmpty()
        val beforeInsert = repository.preview(input)
        assertThat(beforeInsert.rows.last().skipReason).isEqualTo(QqImportSkipReason.TARGET_UNAVAILABLE)
        val owner = contact("Elsewhere", 1L)
        assertThat(repository.commit(beforeInsert)).isEqualTo(QqImportCommitResult.ReviewRequired)
        val beforeConflict = repository.preview(input)
        contact("Another owner", 1L)
        assertThat(repository.commit(beforeConflict)).isEqualTo(QqImportCommitResult.ReviewRequired)
        assertThat(qq(owner).displayName).isNull()
        assertThat(db.contactPlatformDao().getAllPlatforms().map { it.value }).containsExactly("1", "1")
    }

    @Test
    fun missingCategoryChangedMembershipAndWrongSpaceCannotWrite() = runBlocking<Unit> {
        val id = contact("Local", 1L)
        val tag = db.tagDao().insertTag(Tag(name = "Chosen"))
        val input = draft(listOf(entry(1L), entry(2L))).copy(assignments = mapOf(null to QqImportAssignment(1L, setOf(tag))))
        val first = repository.preview(input)
        db.contactTagDao().insertCrossRef(ContactTagCrossRef(id, tag, "ai"))
        assertThat(repository.commit(first)).isEqualTo(QqImportCommitResult.ReviewRequired)
        val next = repository.preview(input)
        db.tagDao().deleteTagById(tag)
        assertThat(repository.commit(next)).isEqualTo(QqImportCommitResult.ReviewRequired)
        val error = runCatching { repository.preview(input) }.exceptionOrNull()
        assertThat((error as QqImportException).reason).isEqualTo(QqImportError.ASSIGNMENT_UNAVAILABLE)
        val cleared = input.copy(assignments = emptyMap())
        val plan = repository.preview(cleared)
        store.activateRemote("test", "local-fixture", "epoch", "user", "https://example.invalid")
        assertThat(repository.commit(plan)).isEqualTo(QqImportCommitResult.Failed(QqImportError.SCOPE_CHANGED))
        store.switchToLocal()
        assertThat(repository.commit(plan)).isEqualTo(QqImportCommitResult.ReviewRequired)
        assertThat(qq(id).displayName).isNull()
        assertThat(db.contactDao().getAllContacts().first()).hasSize(1)
        assertThat(members(id)).isEmpty()
    }

    @Test
    fun concurrentConfirmationIsSingleUseEvenAfterSuccessfulBatchIsReopened() = runBlocking<Unit> {
        val input = draft(listOf(entry(1L)))
        val plan = repository.preview(input)
        val results = listOf(async { repository.commit(plan) }, async { repository.commit(plan) }).awaitAll()
        assertThat(results.filterIsInstance<QqImportCommitResult.Saved>()).hasSize(1)
        assertThat(results).contains(QqImportCommitResult.Failed(QqImportError.ALREADY_COMMITTED))
        val error = runCatching { repository.preview(input) }.exceptionOrNull()
        assertThat((error as QqImportException).reason).isEqualTo(QqImportError.ALREADY_COMMITTED)
        assertThat(db.contactDao().getAllContacts().first()).hasSize(1)
        assertThat(db.contactPlatformDao().getAllPlatforms()).hasSize(1)
    }

    @Test
    fun cancellationWhileWaitingForWorkspaceWriterPropagatesAndConsumesPlan() = runBlocking<Unit> {
        val plan = repository.preview(draft(listOf(entry(1L))))
        val lock = AccountWriteLocks.forDao(db.contactDao())
        lock.lock()
        try {
            val job = async(start = CoroutineStart.UNDISPATCHED) { repository.commit(plan) }
            assertThat(job.isCompleted).isFalse()
            job.cancelAndJoin()
            assertThat(job.isCancelled).isTrue()
        } finally {
            lock.unlock()
        }
        assertThat(repository.commit(plan)).isEqualTo(QqImportCommitResult.ReviewRequired)
        assertThat(db.contactDao().getAllContacts().first()).isEmpty()
    }

    @Test
    fun abortOnLastTagRollsBackExistingUpdateNewContactMembershipsAndSearchIndex() = runBlocking<Unit> {
        val id = contact("Existing", 1L)
        val before = db.contactDao().getAllContacts().first()
        val account = qq(id)
        val tag = db.tagDao().insertTag(Tag(name = "Target"))
        val input = draft(listOf(entry(1L, nick = "RollbackNick"), entry(2L, name = "Last")))
            .copy(assignments = mapOf(null to QqImportAssignment(1L, setOf(tag))))
        val plan = repository.preview(input)
        assertThat(plan.counts).isEqualTo(QqImportCounts(2, 1, 1, 0))
        val sql = db.openHelper.writableDatabase
        sql.execSQL("""CREATE TRIGGER reject_last BEFORE INSERT ON contact_tag
            WHEN (SELECT name FROM contacts WHERE id = NEW.contactId) = 'Last'
            BEGIN SELECT RAISE(ABORT, 'reject last'); END""")
        assertThat(repository.commit(plan)).isEqualTo(QqImportCommitResult.Failed(QqImportError.WRITE_FAILED))
        assertThat(db.contactDao().getAllContacts().first()).isEqualTo(before)
        assertThat(db.contactPlatformDao().getAllPlatforms()).containsExactly(account)
        assertThat(db.scanResultDao().getAllScanResults().first()).isEmpty()
        assertThat(db.contactTagDao().getCrossRefsByTag(tag)).isEmpty()
        assertThat(search("RollbackNick")).isEmpty()
        sql.execSQL("DROP TRIGGER reject_last")
        assertThat(save(repository.preview(input)).counts).isEqualTo(plan.counts)
    }

    @Test
    fun createdContactGetsRemarkFirstNicknameAndUnifiedAvatarUrlWhileAppendNeverOverwrites() = runBlocking<Unit> {
        val appended = contact("Keep everything", 100L)
        val original = qq(appended)
        val group = QqSourceGroup("k", "G")
        // remark 优先、空 remark 回退昵称、号码昵称被剔除；三行都建新联系人。
        val entries = listOf(
            QAuxvFriendEntry(200L, "备注甲", "备注甲", "昵称甲", 4, group),
            QAuxvFriendEntry(201L, "昵称乙", null, "昵称乙", 4, group),
            QAuxvFriendEntry(202L, "202", null, "202", 4, group),
        )
        val input = draft(entries + listOf(entry(100L, name = "Remark")))
        val plan = repository.preview(input)
        assertThat(plan.rows.take(3).all { it.action == QqImportAction.CREATE && it.addedQq }).isTrue()
        assertThat(plan.rows[0].addedNickname).isEqualTo("备注甲")
        assertThat(plan.rows[1].addedNickname).isEqualTo("昵称乙")
        assertThat(plan.rows[2].addedNickname).isNull()
        assertThat(plan.rows[3].skipReason).isEqualTo(QqImportSkipReason.UNCHANGED)
        val result = save(plan)
        val created = result.rows.take(3).map { checkNotNull(it.contactId) }
        assertThat(created.map { qq(it).displayName }).containsExactly("备注甲", "昵称乙", null).inOrder()
        assertThat(created.map { qq(it).avatarUrl }).containsExactly(
            qqAvatarUrl("200"), qqAvatarUrl("201"), qqAvatarUrl("202")).inOrder()
        assertThat(created.map { db.contactDao().getContactById(it)?.avatarUrl }).containsExactly(
            qqAvatarUrl("200"), qqAvatarUrl("201"), qqAvatarUrl("202")).inOrder()
        // 追加行保持原资料不动。
        assertThat(qq(appended)).isEqualTo(original)
    }

    @Test
    fun panelCreatesRenamesAndDeletesCollectionsAndTagsWithFreshOptions() = runBlocking<Unit> {
        val update = repository.createCollection("新建夹")
        assertThat(update.createdId).isGreaterThan(0L)
        assertThat(update.options.collections.map { it.name }).contains("新建夹")
        assertThat(repository.createTag("新标签").options.tags.map { it.name }).contains("新标签")
        // 同名标签复用已有项，不重复插入。
        val reuse = repository.createTag("新标签")
        assertThat(reuse.options.tags.map { it.name }).contains("新标签")
        assertThat(reuse.createdId).isEqualTo(db.tagDao().getAllTagsOnce().single { it.name == "新标签" }.id)
        repository.renameCollection(update.createdId, "改名夹")
        assertThat(repository.options().collections.first { it.id == update.createdId }.name).isEqualTo("改名夹")
        repository.renameTag(reuse.createdId, "改名标签")
        assertThat(repository.options().tags.first { it.id == reuse.createdId }.name).isEqualTo("改名标签")
        repository.deleteCollection(update.createdId)
        assertThat(repository.options().collections.map { it.id }).doesNotContain(update.createdId)
        // 删除标签级联清理联系人上的引用。
        val id = contact("Person", 100L)
        db.contactTagDao().insertCrossRef(ContactTagCrossRef(id, reuse.createdId))
        repository.deleteTag(reuse.createdId)
        val options = repository.options()
        assertThat(options.collections.map { it.id }).doesNotContain(update.createdId)
        assertThat(options.tags.map { it.id }).doesNotContain(reuse.createdId)
        assertThat(db.contactTagDao().getCrossRefsForContacts(listOf(id))).isEmpty()
        // 空名与重名拒绝，消息面向用户。
        assertThat(runCatching { repository.createCollection("  ") }.exceptionOrNull())
            .isInstanceOf(QqImportManageException::class.java)
        val occupied = db.tagDao().insertTag(Tag(name = "占用"))
        val victim = db.tagDao().insertTag(Tag(name = "待改名"))
        assertThat(runCatching { repository.renameTag(victim, "占用") }.exceptionOrNull())
            .isInstanceOf(QqImportManageException::class.java)
        assertThat(occupied).isGreaterThan(0L)
    }

    @Test
    fun silentlyIgnoredTagCannotProduceSuccessOrLeaveTheCollectionWriteBehind() = runBlocking<Unit> {
        val id = contact("Existing", 1L, "Keep")
        val tag = db.tagDao().insertTag(Tag(name = "Target"))
        val input = draft(listOf(entry(1L))).copy(assignments = mapOf(null to QqImportAssignment(1L, setOf(tag))))
        val plan = repository.preview(input)
        assertThat(plan.counts).isEqualTo(QqImportCounts(1, 0, 1, 0))
        db.openHelper.writableDatabase.execSQL("""CREATE TRIGGER ignore_tag BEFORE INSERT ON contact_tag
            BEGIN SELECT RAISE(IGNORE); END""")
        assertThat(repository.commit(plan)).isEqualTo(QqImportCommitResult.Failed(QqImportError.WRITE_FAILED))
        assertThat(members(id)).isEmpty()
        assertThat(db.contactTagDao().getCrossRefsByTag(tag)).isEmpty()
        assertThat(qq(id).displayName).isEqualTo("Keep")
    }

    @Test
    fun moreThanNineHundredMatchesRemainUniqueAcrossSqlBatchesAndTargetPages() = runBlocking<Unit> {
        val entries = (10001L..10901L).map { entry(it, name = "Same") }
        val created = save(repository.preview(draft(entries)))
        assertThat(created.counts).isEqualTo(QqImportCounts(901, 901, 0, 0))
        assertThat(created.rows.map { it.contactId }.toSet()).hasSize(901)
        val repeated = repository.preview(draft(entries))
        assertThat(repeated.counts).isEqualTo(QqImportCounts(901, 0, 0, 901))
        assertThat(repeated.rows.last().action).isEqualTo(QqImportAction.SKIP)
        val fresh = draft(listOf(entry(99001L)))
        val first = repository.targets(fresh, 99001L)
        val next = repository.targets(fresh, 99001L, offset = checkNotNull(first.nextOffset))
        assertThat(first.items.map { it.contactId }.intersect(next.items.map { it.contactId }.toSet())).isEmpty()
    }
}
