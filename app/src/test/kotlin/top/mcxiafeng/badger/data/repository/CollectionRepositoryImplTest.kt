package top.mcxiafeng.badger.data.repository

import android.app.Application
import com.google.common.truth.Truth.assertThat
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
import top.mcxiafeng.badger.data.ScanResult
import top.mcxiafeng.badger.testutil.InMemoryDatabaseRule

/** 使用真实 Room 验证批量加入名片夹的防重语义：不产生重复扫描记录、重复执行幂等。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CollectionRepositoryImplTest {
    @get:Rule
    val databaseRule = InMemoryDatabaseRule(RuntimeEnvironment.getApplication())
    private val db get() = databaseRule.db
    private lateinit var repository: CollectionRepositoryImpl

    @Before
    fun setup() {
        repository = CollectionRepositoryImpl(db.cardCollectionDao(), db.scanResultDao(), db.contactDao())
    }

    @Test
    fun addContactsToCollection_skipsExistingRecordsAndIsIdempotent() = runBlocking<Unit> {
        db.cardCollectionDao().insertCollection(CardCollection(id = 1L, name = "夹子"))
        db.contactDao().insertContact(Contact(id = 11L, name = "甲"))
        db.contactDao().insertContact(Contact(id = 12L, name = "乙"))
        db.scanResultDao().insertScanResult(ScanResult(contactId = 11L, collectionId = 1L, sourceType = "scan"))

        val added = repository.addContactsToCollections(listOf(11L, 12L), listOf(1L))

        assertThat(added).isEqualTo(1)
        val contact11Rows = db.scanResultDao().getScanResultsByContact(11L).first()
        val contact12Rows = db.scanResultDao().getScanResultsByContact(12L).first()
        // 已在夹中的联系人保留原记录，不产生第二条
        assertThat(contact11Rows).hasSize(1)
        assertThat(contact11Rows.first().sourceType).isEqualTo("scan")
        assertThat(contact12Rows).hasSize(1)
        assertThat(contact12Rows.first().sourceType).isEqualTo("manual")
        // 重复执行幂等：全部已存在时零写入
        assertThat(repository.addContactsToCollections(listOf(11L, 12L), listOf(1L))).isEqualTo(0)
        assertThat(db.scanResultDao().getScanResultsByContact(11L).first()).hasSize(1)
        assertThat(db.scanResultDao().getScanResultsByContact(12L).first()).hasSize(1)
    }

    @Test
    fun staleCollectionRollsBackTheWholeAssignment() = runBlocking<Unit> {
        db.cardCollectionDao().insertCollection(CardCollection(id = 1L, name = "夹子"))
        db.contactDao().insertContact(Contact(id = 11L, name = "甲"))

        val result = runCatching { repository.addContactsToCollections(listOf(11L), listOf(1L, 999L)) }

        assertThat(result.isFailure).isTrue()
        assertThat(db.scanResultDao().getScanResultsByContact(11L).first()).isEmpty()
    }

    @Test
    fun addContactsToCollection_emptyInputWritesNothing() = runBlocking<Unit> {
        db.cardCollectionDao().insertCollection(CardCollection(id = 1L, name = "夹子"))
        assertThat(repository.addContactsToCollections(emptyList(), listOf(1L))).isEqualTo(0)
        assertThat(repository.addContactsToCollections(listOf(11L), emptyList())).isEqualTo(0)
    }
}
