package top.mcxiafeng.badger.data.account

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactField
import top.mcxiafeng.badger.data.ContactFieldValue
import top.mcxiafeng.badger.data.SyncStateEntity
import top.mcxiafeng.badger.testutil.InMemoryDatabaseRule

/** 旧版本「仅此设备」的种族值在打开数据库时迁入种族字段。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LocalContactMetadataMigrationTest {
    @get:Rule val dbRule = InMemoryDatabaseRule(ApplicationProvider.getApplicationContext())
    private val db get() = dbRule.db
    private val sql get() = db.openHelper.writableDatabase
    private var contactId = 0L
    private var speciesFieldId = 0L

    @Before
    fun seed() = runTest {
        contactId = db.contactDao().insertContact(Contact(name = "测试联系人", createTime = 1, updateTime = 1))
        speciesFieldId = db.contactFieldDao().insertField(ContactField(fieldName = "种族", fieldKey = "species", isSystem = true))
    }

    @Test
    fun legacySpeciesMoveIntoTheFieldAndOrphanKeysAreRemoved() = runTest {
        sql.execSQL(
            "CREATE TRIGGER delete_local_contact_species AFTER DELETE ON contacts " +
                "BEGIN DELETE FROM sync_state WHERE `key` = 'local/contact-species/' || OLD.id; END",
        )
        putLegacy(contactId, "7b0f0d3c-1111-4222-8333-444455556666\n赤狐")
        putLegacy(LEGACY_ORPHAN_ID, "x\n孤儿键")
        db.syncStateDao().put(SyncStateEntity("local/region-path/$contactId", "v2:path"))

        LocalContactMetadata.migrateLegacySpecies(sql)

        assertThat(speciesValues()).containsExactly(speciesFieldId to "赤狐")
        assertThat(db.syncStateDao().get(legacyKey(contactId))).isNull()
        assertThat(db.syncStateDao().get(legacyKey(LEGACY_ORPHAN_ID))).isNull()
        assertThat(db.syncStateDao().get("local/region-path/$contactId")).isEqualTo("v2:path")
        assertThat(triggerNames()).doesNotContain("delete_local_contact_species")
    }

    @Test
    fun anExistingSpeciesValueIsKeptAndRunningTwiceCreatesNoDuplicates() = runTest {
        db.contactFieldValueDao().insertFieldValue(ContactFieldValue(contactId = contactId, fieldId = speciesFieldId, value = "狼"))
        putLegacy(contactId, "id\n赤狐")

        LocalContactMetadata.migrateLegacySpecies(sql)
        LocalContactMetadata.migrateLegacySpecies(sql)

        assertThat(speciesValues()).containsExactly(speciesFieldId to "狼")
        assertThat(db.syncStateDao().get(legacyKey(contactId))).isNull()
    }

    @Test
    fun blankLegacyValuesAndDeletedContactsLeaveNoFieldRow() = runTest {
        putLegacy(contactId, "id\n   ")
        putLegacy(DELETED_CONTACT_ID, "id\n赤狐")

        LocalContactMetadata.migrateLegacySpecies(sql)

        assertThat(speciesValues()).isEmpty()
        assertThat(db.contactFieldValueDao().getFieldValuesByContactOnce(DELETED_CONTACT_ID)).isEmpty()
        assertThat(db.syncStateDao().get(legacyKey(contactId))).isNull()
    }

    @Test
    fun aMissingSpeciesDefinitionKeepsTheLegacyValuesForTheNextOpen() = runTest {
        db.contactFieldDao().deleteField(db.contactFieldDao().getFieldByKey("species")!!)
        putLegacy(contactId, "id\n赤狐")

        LocalContactMetadata.migrateLegacySpecies(sql)

        assertThat(db.syncStateDao().get(legacyKey(contactId))).isEqualTo("id\n赤狐")
        assertThat(speciesValues()).isEmpty()
    }

    private suspend fun putLegacy(id: Long, record: String) = db.syncStateDao().put(SyncStateEntity(legacyKey(id), record))

    private fun legacyKey(id: Long) = "local/contact-species/$id"

    private suspend fun speciesValues() =
        db.contactFieldValueDao().getFieldValuesByContactOnce(contactId).filter { it.fieldId == speciesFieldId }.map { it.fieldId to it.value }

    private fun triggerNames() = sql.query("SELECT name FROM sqlite_master WHERE type = 'trigger'").use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    private companion object {
        const val LEGACY_ORPHAN_ID = 999L
        const val DELETED_CONTACT_ID = 500L
    }
}
