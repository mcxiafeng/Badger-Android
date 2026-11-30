package top.mcxiafeng.badger.domain

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.repository.CollectionRepositoryImpl
import top.mcxiafeng.badger.data.repository.ContactRepositoryImpl
import top.mcxiafeng.badger.data.repository.FieldRepositoryImpl
import top.mcxiafeng.badger.ocr.ExtractedContactInfo
import top.mcxiafeng.badger.testutil.InMemoryDatabaseRule

/**
 * HCE 碰一碰保存链路回归：SaveScannedContactUseCase 必须把平台条目写入
 * contact_platforms（此前缺失导致收到的联系人丢失网站条目）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SaveScannedContactUseCaseTest {

    @get:Rule
    val database = InMemoryDatabaseRule(ApplicationProvider.getApplicationContext<Context>())

    private lateinit var contactRepository: ContactRepositoryImpl
    private lateinit var useCase: SaveScannedContactUseCase

    @Before
    fun setUp() {
        val db = database.db
        contactRepository = ContactRepositoryImpl(
            db.contactDao(), db.contactFieldDao(), db.customFieldDao(),
            db.contactFieldValueDao(), db.scanResultDao(), db.contactPlatformDao(), db.contactFtsDao(),
        )
        val fieldRepository = FieldRepositoryImpl(
            db.contactFieldDao(), db.customFieldDao(), db.contactFieldValueDao(), db.contactPlatformDao(), db,
        )
        val collectionRepository = CollectionRepositoryImpl(
            db.cardCollectionDao(), db.scanResultDao(), db.contactDao(),
        )
        useCase = SaveScannedContactUseCase(contactRepository, fieldRepository, collectionRepository)
    }

    @Test
    fun websitePlatformEntryIsPersistedToContactPlatforms() = runTest {
        val url = "https://example.com/alice"
        useCase(
            contact = Contact(name = "Alice", pinyinInitial = "A"),
            extractedInfo = ExtractedContactInfo(
                name = "Alice",
                rawText = url,
                platforms = mapOf("website" to url),
            ),
            collectionId = 1L,
            sourceType = "nfc_hce",
            rawData = url,
        )

        val contact = database.db.contactDao().getAllContacts().first().single()
        val website = contactRepository.getContactPlatforms(contact.id).single { it.platformKey == "website" }
        assertThat(website.jumpLink).isEqualTo(url)
        assertThat(website.value).isEqualTo(url)
    }

    @Test
    fun contactWithoutPlatformsStillSaves() = runTest {
        useCase(
            contact = Contact(name = "Bob", pinyinInitial = "B"),
            extractedInfo = ExtractedContactInfo(name = "Bob", rawText = "Bob"),
            collectionId = 1L,
            sourceType = "nfc_hce",
        )

        val contact = database.db.contactDao().getAllContacts().first().single()
        assertThat(contact.name).isEqualTo("Bob")
        assertThat(contactRepository.getContactPlatforms(contact.id)).isEmpty()
    }
}
