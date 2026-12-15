package top.mcxiafeng.badger.data.repository

import android.app.Application
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactField
import top.mcxiafeng.badger.data.ContactFieldValue
import top.mcxiafeng.badger.data.CustomField
import top.mcxiafeng.badger.data.SyncStateEntity
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.data.account.LocalContactMetadata
import top.mcxiafeng.badger.testutil.InMemoryDatabaseRule

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ContactLocalFieldsRepositoryTest {
    @get:Rule val dbRule = InMemoryDatabaseRule(RuntimeEnvironment.getApplication())
    private lateinit var accounts: AccountStore
    private lateinit var repository: ContactLocalFieldsRepository
    private val db get() = dbRule.db
    private var contactId = 0L
    private var countryId = 0L
    private var regionId = 0L

    @Before
    fun seed() = runTest {
        accounts = AccountStore(RuntimeEnvironment.getApplication())
        repository = ContactLocalFieldsRepository(db, accounts.current(), accounts)
        LocalContactMetadata.installContactTriggers(db.openHelper.writableDatabase)
        contactId = db.contactDao().insertContact(Contact(name = "测试联系人", createTime = 100, updateTime = 100))
        countryId = db.contactFieldDao().insertField(ContactField(fieldName = "国家", fieldKey = "country", isSystem = true))
        regionId = db.contactFieldDao().insertField(ContactField(fieldName = "地区", fieldKey = "region", isSystem = true))
    }

    @Test
    fun duplicateValuesAreEditedByRecordIdAndDisabledValuesAreProtected() = runTest {
        val first = insert(countryId, " Deutschland ")
        val second = insert(countryId, "日本")
        val blank = insert(regionId, " ")
        val disabled = db.contactFieldDao().insertField(ContactField(fieldName = "地区旧定义", fieldKey = "region",
            isSystem = true, isEnabled = false))
        val protected = insert(disabled, "山城")
        val before = current()
        assertThat(before.country.rows.map { it.value.id }).containsExactly(first, second).inOrder()
        assertThat(before.region.rows.map { it.value.id }).containsExactly(blank, protected).inOrder()
        assertThat(before.regionSummary).isEqualTo(" Deutschland \n日本\n山城")

        val edit = ContactLocalEdit.Region(LocalRegionEdit(mapOf(second to "Réunion")), LocalRegionEdit(), emptyList())
        assertThat(repository.save(before, edit)).isInstanceOf(LocalFieldsSaveResult.Saved::class.java)
        val after = current()
        assertThat(after.country.rows.map { it.value.id to it.value.value })
            .containsExactly(first to " Deutschland ", second to "Réunion").inOrder()
        assertThat(after.region).isEqualTo(before.region)
        assertThat(runCatching { repository.save(after, edit.copy(region = LocalRegionEdit(clearAll = true))) }.isFailure).isTrue()
        assertThat(current().region).isEqualTo(before.region)
    }

    @Test
    fun staleClearAllAndRestoredContactIdentityRequireReview() = runTest {
        insert(regionId, "旧地区")
        val before = current()
        val incoming = insert(regionId, "远端新增")
        val clear = ContactLocalEdit.Region(LocalRegionEdit(), LocalRegionEdit(clearAll = true), emptyList())
        assertThat(repository.save(before, clear)).isInstanceOf(LocalFieldsSaveResult.Conflict::class.java)
        assertThat(current().region.rows.last().value.id).isEqualTo(incoming)
        val fresh = current()
        db.syncStateDao().put(SyncStateEntity(LocalContactMetadata.EDITOR_GENERATION, "restored-test"))
        assertThat(repository.save(fresh, clear)).isInstanceOf(LocalFieldsSaveResult.Conflict::class.java)
        assertThat(repository.save(current(), clear)).isInstanceOf(LocalFieldsSaveResult.Saved::class.java)
        assertThat(current().region.rows).isEmpty()
    }

    @Test
    fun secondFieldFailureRollsBackFirstFieldAndAllowsRetry() = runTest {
        val country = insert(countryId, "中国")
        val region = insert(regionId, "朝阳区")
        val before = current()
        val edit = ContactLocalEdit.Region(LocalRegionEdit(mapOf(country to "日本")),
            LocalRegionEdit(mapOf(region to null)), emptyList())
        val raw = db.openHelper.writableDatabase
        raw.execSQL("CREATE TRIGGER reject_region_delete BEFORE DELETE ON contact_field_values " +
            "WHEN OLD.id = $region BEGIN SELECT RAISE(ABORT, 'test rejected region clear'); END")
        assertThat(runCatching { repository.save(before, edit) }.isFailure).isTrue()
        assertThat(current()).isEqualTo(before)
        assertThat(db.contactDao().getContactById(contactId)?.updateTime).isEqualTo(100L)
        raw.execSQL("DROP TRIGGER reject_region_delete")
        assertThat(repository.save(before, edit)).isInstanceOf(LocalFieldsSaveResult.Saved::class.java)
        assertThat(current().regionSummary).isEqualTo("日本")
        assertThat(db.contactDao().getContactById(contactId)?.updateTime ?: 0L).isGreaterThan(100L)
    }

    @Test
    fun countryOnlyChangeInvalidatesPathWithoutChangingRegion() = runTest {
        val country = insert(countryId, "中国")
        val region = insert(regionId, "朝阳区")
        val path = listOf("100000:中国", "110000:北京市", "110105:朝阳区")
        val savePath = ContactLocalEdit.Region(LocalRegionEdit(), LocalRegionEdit(), path)
        repository.save(current(), savePath)
        assertThat(current().verifiedPath).containsExactlyElementsIn(path).inOrder()
        repository.save(current(), ContactLocalEdit.Species("赤狐"))
        assertThat(current().verifiedPath).containsExactlyElementsIn(path).inOrder()

        val existing = current().country.rows.single().value
        db.contactFieldValueDao().updateFieldValue(existing.copy(value = " 中国 ", updateTime = existing.updateTime + 1))
        val after = current()
        assertThat(after.verifiedPath).isEmpty()
        assertThat(after.region.rows.single().value.id).isEqualTo(region)
        assertThat(after.country.rows.single().value.id).isEqualTo(country)
    }

    @Test
    fun customNamesAndLocalSpeciesHaveIndependentLifetimes() = runTest {
        val custom = db.customFieldDao().insertCustomField(CustomField(fieldName = "种族", fieldType = "text", options = ""))
        db.contactFieldValueDao().insertFieldValue(ContactFieldValue(contactId = contactId, customFieldId = custom, value = "旧自定义值"))
        repository.save(current(), ContactLocalEdit.Species("赤狐"))
        assertThat(current().species).isEqualTo("赤狐")
        assertThat(db.contactFieldValueDao().getFieldValuesByContactOnce(contactId).single().value).isEqualTo("旧自定义值")
        repository.save(current(), ContactLocalEdit.Species(null))
        assertThat(current().species).isNull()
        repository.save(current(), ContactLocalEdit.Species("狼狐"))
        val oldContact = checkNotNull(db.contactDao().getContactById(contactId))
        db.contactDao().deleteContact(oldContact)
        db.contactDao().insertContact(oldContact.copy(createTime = oldContact.createTime + 1))
        assertThat(current().species).isNull()
        repository.save(current(), ContactLocalEdit.Species("龙"))
        db.contactDao().insertContact(oldContact.copy(name = "另一位联系人"))
        assertThat(current().species).isNull()
    }

    @Test
    fun rapidSwitchBackInvalidatesTheOldEditorEvenWithTheSameAccountAndRow() = runTest {
        val before = current()
        accounts.activateRemote("server-1", "user-1", "epoch-1", "云端账号", "https://example.com")
        accounts.switchToLocal()
        val edit = ContactLocalEdit.Species("狼狐")
        assertThat(repository.save(before, edit)).isEqualTo(LocalFieldsSaveResult.Unavailable)
        repository = ContactLocalFieldsRepository(db, accounts.current(), accounts)
        assertThat(current().species).isNull()
    }

    @Test
    fun refreshedAccountMetadataDoesNotChangeSpaceGeneration() = runTest {
        accounts.activateRemote("server-1", "user-1", "epoch-1", "旧名称", "https://example.com")
        val before = accounts.captureActivation()
        accounts.activateRemote("server-1", "user-1", "epoch-1", "新名称", "https://example.org")
        val after = accounts.captureActivation()
        assertThat(after).isEqualTo(accounts.activationFlow.value)
        assertThat(after.sameSpaceGeneration(before)).isTrue()
        assertThat(after.scope.username).isEqualTo("新名称")
    }

    @Test
    fun aQueuedAccountSwitchInvalidatesTheSaveThatFollowsIt() = runTest {
        val before = current()
        val queued = accounts.withSelectionLock {
            val switch = async(start = CoroutineStart.UNDISPATCHED) {
                accounts.withSelectionLock {
                    accounts.activateRemote("server-1", "user-1", "epoch-1", "云端账号", "https://example.com")
                }
            }
            assertThat(switch.isCompleted).isFalse()
            val save = async(start = CoroutineStart.UNDISPATCHED) {
                repository.save(before, ContactLocalEdit.Species("狼狐"))
            }
            assertThat(save.isCompleted).isFalse()
            switch to save
        }
        queued.first.await()
        assertThat(queued.second.await()).isEqualTo(LocalFieldsSaveResult.Unavailable)
        accounts.switchToLocal()
        repository = ContactLocalFieldsRepository(db, accounts.current(), accounts)
        assertThat(current().species).isNull()
    }

    @Test
    fun switchWaitsForCommit() = runTest {
        val initial = current()
        val completing = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val write = async {
            repository.withCurrentContact(initial, unavailable = false) { contact ->
                repository.applyConfirmedLocalEdit(contact, ContactLocalEdit.Species("赤狐"))
                completing.complete(Unit)
                release.await()
                true
            }
        }
        completing.await()
        val switch = async(start = CoroutineStart.UNDISPATCHED) {
            accounts.withSelectionLock {
                accounts.activateRemote("server-1", "user-1", "epoch-1", "云端账号", "https://example.com")
            }
        }
        assertThat(switch.isCompleted).isFalse()
        assertThat(repository.isActive()).isTrue()
        release.complete(Unit)
        assertThat(write.await()).isTrue()
        switch.await()
        assertThat(repository.isActive()).isFalse()
        assertThat(db.syncStateDao().get(LocalContactMetadata.speciesKey(contactId))).endsWith("赤狐")
    }

    @Test
    fun importAddsRegionBesideTheBlankHistoryWithoutReplacingExistingContent() = runTest {
        val blank = insert(regionId, "  ")
        val country = insert(countryId, "日本")
        val fields = FieldRepositoryImpl(db.contactFieldDao(), db.customFieldDao(), db.contactFieldValueDao(), db.contactPlatformDao(), db)
        fields.mergeMissingImportedFields(contactId, listOf("country" to "中国", "region" to "", "region" to "東京都", "region" to "Tokyo"))
        val saved = current()
        assertThat(saved.country.rows.map { it.value.id to it.value.value }).containsExactly(country to "日本")
        assertThat(saved.region.rows.map { it.value.value }).containsExactly("  ", "東京都", "Tokyo").inOrder()
        assertThat(saved.region.rows.first().value.id).isEqualTo(blank)
        fields.mergeMissingImportedFields(contactId, listOf("region" to "Other"))
        assertThat(current().region).isEqualTo(saved.region)
    }

    @Test
    fun oldDomesticPathRecognizesWhitespaceWithoutRewritingCountry() = runTest {
        insert(countryId, " 中国 ")
        insert(regionId, "朝阳区")
        val row = current().region.rows.single().value
        val keys = listOf("100000:中国", "110000:北京市", "110105:朝阳区")
        val stamp = "${row.id}:${row.updateTime}" + 10.toChar()
        db.syncStateDao().put(SyncStateEntity("local/region-path/$contactId", stamp + keys.joinToString(10.toChar().toString())))
        assertThat(current().verifiedPath).containsExactlyElementsIn(keys).inOrder()
        assertThat(current().country.rows.single().value.value).isEqualTo(" 中国 ")
    }

    private suspend fun current() = checkNotNull(repository.read(contactId))

    private suspend fun insert(field: Long, value: String) =
        db.contactFieldValueDao().insertFieldValue(ContactFieldValue(contactId = contactId, fieldId = field, value = value))
}
