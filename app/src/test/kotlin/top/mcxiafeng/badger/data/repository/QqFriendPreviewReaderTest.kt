package top.mcxiafeng.badger.data.repository

import android.app.Application
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.CONTACT_ID_SQL_BATCH_SIZE
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactFieldValue
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.MY_CONTACT_ID
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.data.setDeveloperMode
import top.mcxiafeng.badger.testutil.InMemoryDatabaseRule

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class QqFriendPreviewReaderTest {
    private val context = RuntimeEnvironment.getApplication()
    @get:Rule val database = InMemoryDatabaseRule(context)
    private val db get() = database.db
    private val original = AccountScope.local("preview-test")
    private val active = MutableStateFlow(original)
    private val version = MutableStateFlow(0L)
    private lateinit var reader: QqFriendPreviewReader

    @Before fun setup() {
        val accounts = mockk<AccountStore> {
            every { current() } answers { active.value }
            every { scopeFlow } returns active
            every { selectionVersion } returns version
        }
        setDeveloperMode(context, true)
        reader = QqFriendPreviewReader(db, original, accounts, context)
    }

    @Test fun associatesBySelectedContactAcrossBatchesIncludingMissingRowsAndIdenticalNames() = runBlocking<Unit> {
        val lastId = CONTACT_ID_SQL_BATCH_SIZE + 1L
        for (id in listOf(MY_CONTACT_ID, 1L, lastId, lastId + 1L)) {
            db.contactDao().insertContact(Contact(id, "同名"))
        }
        val platforms = listOf(
            ContactPlatform(contactId = MY_CONTACT_ID, platformKey = "qq", value = "70001"),
            ContactPlatform(contactId = 1L, platformKey = "qqGroup", value = "70002"),
            ContactPlatform(contactId = lastId, platformKey = "qq", value = "70003"),
            ContactPlatform(contactId = lastId, platformKey = "QQ_2", value = "70003，70004"),
            ContactPlatform(contactId = lastId + 1L, platformKey = "qq", value = "70005"),
        )
        db.contactPlatformDao().insertPlatforms(platforms)
        val ids = (lastId downTo 1L).toSet()
        val rows = checkNotNull(reader.read(ids))
        assertThat(rows.map { it.id }).containsExactlyElementsIn(ids).inOrder()
        assertThat(rows.first().numbers).containsExactly("70003", "70004").inOrder()
        assertThat(rows.last().numbers).isEmpty()
        assertThat(rows[1].name).isNull()
        assertThat(rows.flatMap { it.numbers }).containsExactly("70003", "70004")
        assertThat(db.contactPlatformDao().getAllPlatforms().map { it.copy(id = 0) }).containsExactlyElementsIn(platforms)
    }

    @Test fun ignoresGroupsAmbiguousLinksAndUnrelatedFieldsButReadsLocalPersonalLinks() = runBlocking<Unit> {
        val platforms = listOf(
            ContactPlatform(contactId = 1L, platformKey = "QQ 号", jumpLink = "https://tool.gljlw.com/qq/?qq=81001"),
            ContactPlatform(contactId = 2L, platformKey = "qq", jumpLink = "https://qun.qq.com/81002/?uin=81002"),
            ContactPlatform(contactId = 3L, platformKey = "qq", value = "81003", originalLink = "mqq://card/?card_type=group&uin=81003"),
            ContactPlatform(contactId = 4L, platformKey = "qq", value = "81004", jumpLink = "https://user.qzone.qq.com/81005"),
            ContactPlatform(contactId = 5L, platformKey = "qq", displayName = "81006", jumpLink = "https://qq.com.invalid/?uin=81006"),
            ContactPlatform(contactId = 6L, platformKey = "QQ邮箱", value = "81007"),
            ContactPlatform(contactId = 7L, platformKey = "qq", value = "012345"),
            ContactPlatform(contactId = 8L, platformKey = "QQ群", value = "81008"),
        )
        val ids = platforms.map { it.contactId }.toSet()
        ids.forEach { db.contactDao().insertContact(Contact(it, "测试$it", note = "81009")) }
        db.contactPlatformDao().insertPlatforms(platforms)
        val rows = checkNotNull(reader.read(ids))
        assertThat(rows.first().numbers).containsExactly("81001")
        assertThat(rows.drop(1).flatMap { it.numbers }).isEmpty()
    }

    @Test fun currentPlatformTakesPrecedenceOverOldMapsAndDisabledFieldsStayHidden() = runBlocking<Unit> {
        val old = mapOf("QQ 账号" to PlatformEntry(value = "82001"))
        db.contactDao().insertContact(Contact(1L, "当前", platforms = old))
        db.contactDao().insertContact(Contact(2L, "旧映射", platforms = old))
        db.contactDao().insertContact(Contact(3L, "旧字段"))
        val fieldId = checkNotNull(db.contactFieldDao().getFieldByKey("qq")).id
        db.contactFieldValueDao().insertFieldValue(ContactFieldValue(contactId = 3L, fieldId = fieldId, value = "82002"))
        db.contactPlatformDao().insertPlatform(ContactPlatform(contactId = 1L, platformKey = "qq", value = "82003"))
        val rows = checkNotNull(reader.read(setOf(1L, 2L, 3L)))
        assertThat(rows.map { it.numbers }).containsExactly(listOf("82003"), listOf("82001"), listOf("82002")).inOrder()
        db.contactFieldDao().setFieldEnabled(fieldId, false)
        assertThat(checkNotNull(reader.read(setOf(3L))).single().numbers).isEmpty()
    }

    @Test fun refusesSelfEmptyDisabledAndReactivatedSpacesEvenWithIdenticalIds() = runBlocking<Unit> {
        val ids = setOf(1L)
        db.contactDao().insertContact(Contact(1L, "测试"))
        assertThat(reader.read(emptySet())).isNull()
        assertThat(reader.read(ids + MY_CONTACT_ID)).isNull()
        setDeveloperMode(context, false)
        assertThat(reader.available.first()).isFalse()
        assertThat(reader.read(ids)).isNull()
        setDeveloperMode(context, true)
        assertThat(reader.available.first()).isTrue()
        active.value = AccountScope.local("different-test-space")
        assertThat(reader.read(ids)).isNull()
        active.value = original
        version.value++
        assertThat(reader.available.first()).isFalse()
        assertThat(reader.read(ids)).isNull()
    }
}
