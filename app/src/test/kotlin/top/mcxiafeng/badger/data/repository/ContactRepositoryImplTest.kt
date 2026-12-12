package top.mcxiafeng.badger.data.repository

import android.app.Application
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.*
import top.mcxiafeng.badger.testutil.TestDataProvider

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ContactRepositoryImplTest {

    private lateinit var contactDao: ContactDao
    private lateinit var contactFieldDao: ContactFieldDao
    private lateinit var customFieldDao: CustomFieldDao
    private lateinit var contactFieldValueDao: ContactFieldValueDao
    private lateinit var scanResultDao: ScanResultDao
    private lateinit var contactPlatformDao: ContactPlatformDao
    private lateinit var contactFtsDao: ContactFtsDao
    private lateinit var repository: ContactRepositoryImpl

    @Before
    fun setup() {
        contactDao = mockk(relaxed = true)
        contactFieldDao = mockk(relaxed = true)
        customFieldDao = mockk(relaxed = true)
        contactFieldValueDao = mockk(relaxed = true)
        scanResultDao = mockk(relaxed = true)
        contactPlatformDao = mockk(relaxed = true)
        contactFtsDao = mockk(relaxed = true)
        val db = mockk<AppDatabase>()
        every { db.contactDao() } returns contactDao
        every { db.contactFieldDao() } returns contactFieldDao
        every { db.customFieldDao() } returns customFieldDao
        every { db.contactFieldValueDao() } returns contactFieldValueDao
        every { db.scanResultDao() } returns scanResultDao
        every { db.contactPlatformDao() } returns contactPlatformDao
        every { db.contactFtsDao() } returns contactFtsDao
        repository = ContactRepositoryImpl(db, mockk(relaxed = true))
    }

    @Test
    fun updateIdentityPreservesLatestUnrelatedFieldsAndClearsOldRemoteAvatarForManualImage() = runTest {
        val latest = Contact(id = MY_CONTACT_ID, name = "Old", bio = "最新介绍", note = "保留备注",
            avatarPath = "old.webp", avatarUrl = "https://example.com/old.png")
        coEvery { contactDao.getContactById(MY_CONTACT_ID) } returns latest
        repository.updateContactIdentity(MY_CONTACT_ID, " New ", "manual.webp", null)
        coVerify { contactDao.updateContact(match {
            it.name == "New" && it.avatarPath == "manual.webp" && it.avatarUrl == null &&
                it.bio == latest.bio && it.note == latest.note && it.createTime == latest.createTime
        }) }
    }

    @Test
    fun updateIdentityWithoutSuggestionsKeepsExistingNameAndAvatar() = runTest {
        val latest = Contact(id = MY_CONTACT_ID, name = "Existing", avatarPath = "existing.webp")
        coEvery { contactDao.getContactById(MY_CONTACT_ID) } returns latest
        repository.updateContactIdentity(MY_CONTACT_ID, null, null, null)
        coVerify { contactDao.updateContact(match {
            it.name == "Existing" && it.avatarPath == "existing.webp"
        }) }
    }

    @Test
    fun enrichmentPreservesRowAndManualMetadataAndRejectsRemovedOrChangedAccount() = runTest {
        val original = PlatformEntry(value = "octocat", jumpLink = "https://github.com/octocat")
        val resolved = original.copy(displayName = "Remote", avatarUrl = "https://example.com/avatar.png")
        val current = ContactPlatform(id = 9, contactId = MY_CONTACT_ID, platformKey = "github",
            value = original.value, jumpLink = original.jumpLink, displayName = "Manual")
        coEvery { contactPlatformDao.getPlatformsByContact(MY_CONTACT_ID) } returns listOf(current)
        assertThat(repository.enrichContactPlatform(MY_CONTACT_ID, "github", original, resolved)?.id).isEqualTo(9L)
        coVerify(exactly = 1) { contactPlatformDao.insertPlatform(match {
            it.id == 9L && it.value == "octocat" && it.displayName == "Manual" && it.avatarUrl == resolved.avatarUrl
        }) }
        coEvery { contactPlatformDao.getPlatformsByContact(MY_CONTACT_ID) } returns listOf(current.copy(value = "other"))
        assertThat(repository.enrichContactPlatform(MY_CONTACT_ID, "github", original, resolved)).isNull()
        coEvery { contactPlatformDao.getPlatformsByContact(MY_CONTACT_ID) } returns emptyList()
        assertThat(repository.enrichContactPlatform(MY_CONTACT_ID, "github", original, resolved)).isNull()
        coVerify(exactly = 1) { contactPlatformDao.insertPlatform(any()) }
    }

    // ========== calculateNameSimilarity (via reflection) ==========

    @Test
    fun calculateNameSimilarity_identicalNames_returns1() {
        val method = ContactRepositoryImpl::class.java.getDeclaredMethod(
            "calculateNameSimilarity", String::class.java, String::class.java
        )
        method.isAccessible = true
        val result = method.invoke(repository, "张三", "张三") as Float
        assertThat(result).isEqualTo(1.0f)
    }

    @Test
    fun calculateNameSimilarity_completelyDifferent_returns0() {
        val method = ContactRepositoryImpl::class.java.getDeclaredMethod(
            "calculateNameSimilarity", String::class.java, String::class.java
        )
        method.isAccessible = true
        val result = method.invoke(repository, "ABC", "XYZ") as Float
        assertThat(result).isEqualTo(0.0f)
    }

    @Test
    fun calculateNameSimilarity_partialOverlap_returnsBetween0And1() {
        val method = ContactRepositoryImpl::class.java.getDeclaredMethod(
            "calculateNameSimilarity", String::class.java, String::class.java
        )
        method.isAccessible = true
        val result = method.invoke(repository, "AB", "BC") as Float
        assertThat(result).isGreaterThan(0f)
        assertThat(result).isLessThan(1f)
    }

    @Test
    fun calculateNameSimilarity_caseInsensitive_returns1() {
        val method = ContactRepositoryImpl::class.java.getDeclaredMethod(
            "calculateNameSimilarity", String::class.java, String::class.java
        )
        method.isAccessible = true
        val result = method.invoke(repository, "test", "TEST") as Float
        assertThat(result).isEqualTo(1.0f)
    }

    // ========== checkDuplicate ==========

    @Test
    fun checkDuplicate_emptyFieldValues_returnsNotDuplicate() = runTest {
        coEvery { contactDao.getContactsByName(any()) } returns emptyList()
        every { contactDao.searchContactsByName(any()) } returns flowOf(emptyList())
        val result = repository.checkDuplicate("张三", emptyMap(), emptyMap())
        assertThat(result.isDuplicate).isFalse()
        assertThat(result.similarityScore).isEqualTo(0f)
    }

    // ========== getContactWithFieldsById ==========

    @Test
    fun getContactWithFieldsById_filtersDisabledFields() = runTest {
        val contact = TestDataProvider.testContact(id = 1, name = "张三")
        coEvery { contactDao.getContactById(1L) } returns contact
        coEvery { contactFieldValueDao.getFieldValuesByContactOnce(1L) } returns listOf(
            TestDataProvider.testFieldValue(fieldId = 1L, value = "13800138000"),
            TestDataProvider.testFieldValue(fieldId = 100L, value = "disabled_value")
        )
        coEvery { contactFieldDao.getFieldsByIds(listOf(1L, 100L)) } returns listOf(
            TestDataProvider.testContactField(id = 1, fieldKey = "phone", isEnabled = true),
            TestDataProvider.testContactField(id = 100, fieldKey = "disabled_field", isEnabled = false)
        )
        val result = repository.getContactWithFieldsById(1L)
        assertThat(result).isNotNull()
        assertThat(result!!.fieldValues).hasSize(1)
        assertThat(result.fieldValues[0].fieldKey).isEqualTo("phone")
    }

    // ========== getAllContactsWithFields ==========

    @Test
    fun getAllContactsWithFields_returnsEmptyFieldValues() = runTest {
        every { contactDao.getAllContacts() } returns flowOf(listOf(TestDataProvider.testContact(name = "张三")))
        val result = repository.getAllContactsWithFields().first()
        assertThat(result).hasSize(1)
        assertThat(result[0].fieldValues).isEmpty()
    }
}