package top.mcxiafeng.badger.data.repository

import android.app.Application
import android.database.sqlite.SQLiteException
import androidx.room.withTransaction
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.sync.withLock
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
import top.mcxiafeng.badger.data.account.AccountWriteLocks
import top.mcxiafeng.badger.testutil.InMemoryDatabaseRule

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ProfileFactsTest {
    @get:Rule val dbRule = InMemoryDatabaseRule(RuntimeEnvironment.getApplication())
    private val db get() = dbRule.db
    private lateinit var fields: FieldRepository
    private lateinit var person: Contact

    @Before
    fun setUp() = runTest {
        fields = FieldRepositoryImpl(db.contactFieldDao(), db.customFieldDao(), db.contactFieldValueDao(), db.contactPlatformDao(), db)
        for ((key, name) in mapOf("gender" to "性别", "birthday" to "生日", "country" to "国家", "region" to "地区")) {
            fields.insertField(ContactField(fieldKey = key, fieldName = name, isSystem = true))
        }
        val sample = Contact(name = "合成联系人", bio = "性别：女\n生日：2000/2/29\n国家：中国\n地区：杭州\n种族：白狐")
        person = sample.copy(id = db.contactDao().insertContact(sample))
    }

    @Test
    fun fillsOnlyEmptyRowsAndExistingVisibleSpeciesFieldOnce() = runTest {
        val customId = speciesField()
        fields.updateFieldValueByKey(person.id, "gender", "其他")
        val gender = values().single()
        val rowId = fields.insertFieldValue(ContactFieldValue(contactId = person.id, fieldId = fieldId("birthday"), value = " "))

        assertThat(fill()).isEqualTo(4)
        assertThat(fill()).isEqualTo(0)
        assertThat(values()).contains(gender)
        assertThat(values().single { it.id == rowId }.value).isEqualTo("2000-02-29")
        assertThat(fields.getFieldValueMapByContact(person.id)).containsExactly(
            "gender", "其他", "birthday", "2000-02-29", "country", "中国", "region", "杭州", "custom_$customId", "白狐",
        )
        assertThat(db.contactDao().getContactById(person.id)).isEqualTo(person)
    }

    @Test
    fun clearingOrDeletingPreventsRefillForEveryProfileKey() = runTest {
        val custom = speciesField()
        assertThat(fill()).isEqualTo(5)
        val birthdayId = fieldId("birthday")
        val birthday = values().single { it.fieldId == birthdayId }
        val species = values().single { it.customFieldId == custom }

        fields.updateFieldValueByKey(person.id, "gender", "")
        fields.updateFieldValue(birthday.copy(value = "  "))
        fields.updateContactRegion(person.id, "中国", "", emptyList())
        fields.updateContactCountry(person.id, "")
        fields.deleteFieldValue(species)

        assertThat(fill()).isEqualTo(0)
        assertThat(values().all { it.value.isBlank() }).isTrue()
        for (key in listOf("gender", "birthday", "country", "region", "species")) {
            assertThat(db.isProfileBlocked(person, key)).isTrue()
        }
    }

    @Test
    fun ignoresDisabledAmbiguousOrMultiValueFieldsWithoutCreatingSpeciesDefinitions() = runTest {
        fields.setFieldEnabled(fieldId("gender"), false)
        fields.saveContactFieldValues(person.id, listOf(fieldId("birthday") to "", fieldId("birthday") to "旧记录"))
        fields.insertField(ContactField(fieldName = "另一国家", fieldKey = "country"))
        val oldRows = values()
        val oldDefinitions = fields.getAllFieldsOnce()
        assertThat(fill()).isEqualTo(0)
        assertThat(fields.getAllFieldsOnce()).isEqualTo(oldDefinitions)
        assertThat(values()).containsExactlyElementsIn(oldRows)

        speciesField(name = "民族")
        speciesField(type = "number")
        assertThat(fill()).isEqualTo(0)
        speciesField()
        assertThat(fill()).isEqualTo(0)
        assertThat(values()).containsExactlyElementsIn(oldRows)
    }

    @Test
    fun speciesUsesOnlyTheExistingEnabledDefinitionAndRespectsCascadeDeletion() = runTest {
        val id = speciesField(name = "种族（设定）", enabled = false)
        assertThat(fill()).isEqualTo(4)
        fields.setCustomFieldEnabled(id, true)
        assertThat(fill()).isEqualTo(1)
        val other = person.copy(id = db.contactDao().insertContact(person.copy(id = 0)))
        fields.deleteCustomField(checkNotNull(fields.getCustomFieldById(id)))
        val official = fields.insertField(ContactField(fieldName = "种族", fieldKey = "species", isSystem = true))
        assertThat(fill()).isEqualTo(0)
        assertThat(db.isProfileBlocked(person, "species")).isTrue()
        assertThat(db.isProfileBlocked(other, "species")).isFalse()
        assertThat(fill(other)).isEqualTo(5)
        assertThat(db.contactFieldValueDao().getFieldValue(other.id, official)).isEqualTo("白狐")
    }

    @Test
    fun countryChangeClearsRegionWithoutBlockingItAndNeverRestoresTheWrongRegion() = runTest {
        fields.updateContactCountry(person.id, "中国")
        fields.updateContactRegion(person.id, "中国", "上海市", listOf("100000:中国", "310000:上海市"))
        fields.updateContactCountry(person.id, "日本")
        assertThat(db.isProfileBlocked(person, "region")).isFalse()
        assertThat(fill()).isEqualTo(2)
        assertThat(fields.getFieldValueByContactAndKey(person.id, "region")).isEmpty()
        assertThat(fields.getFieldValueByContactAndKey(person.id, "country")).isEqualTo("日本")
        val updated = person.copy(bio = "地区：东京")
        db.contactDao().updateContact(updated)
        assertThat(fill(updated)).isEqualTo(1)
        assertThat(fields.getFieldValueByContactAndKey(person.id, "region")).isEqualTo("东京")
        assertThat(fields.getContactRegionPath(person.id)).isEmpty()
    }

    @Test
    fun doesNotReinterpretAnExistingRegionOrReplaceItsPath() = runTest {
        val path = listOf("100000:中国", "310000:上海市")
        fields.updateContactRegion(person.id, null, "上海市", path)
        assertThat(fill()).isEqualTo(2)
        assertThat(fields.getFieldValueByContactAndKey(person.id, "country")).isNull()
        assertThat(fields.getFieldValueByContactAndKey(person.id, "region")).isEqualTo("上海市")
        assertThat(fields.getContactRegionPath(person.id)).isEqualTo(path)
    }

    @Test
    fun rollbackDoesNotLeaveARefusalForAnUnsuccessfulEdit() = runTest {
        fields.updateFieldValueByKey(person.id, "gender", "男")
        db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_clear BEFORE UPDATE ON contact_field_values " +
                "WHEN NEW.value = '' BEGIN SELECT RAISE(ABORT, 'reject clear'); END",
        )
        val failure = runCatching { fields.updateFieldValueByKey(person.id, "gender", "") }.exceptionOrNull()
        assertThat(failure).isInstanceOf(SQLiteException::class.java)
        assertThat(fields.getFieldValueByContactAndKey(person.id, "gender")).isEqualTo("男")
        assertThat(db.isProfileBlocked(person, "gender")).isFalse()
    }

    private suspend fun values() = fields.getFieldValuesByContactOnce(person.id)

    private suspend fun fieldId(key: String) = checkNotNull(fields.getFieldByKey(key)).id

    private suspend fun speciesField(name: String = "种族", type: String = "text", enabled: Boolean = true): Long =
        fields.insertCustomField(CustomField(fieldName = name, fieldType = type, options = "", isEnabled = enabled))

    private suspend fun fill(contact: Contact = person): Int = AccountWriteLocks.forDao(db.contactDao()).withLock {
        db.withTransaction { db.fillMissingProfileFacts(contact, contact.bio.orEmpty()) }
    }
}
