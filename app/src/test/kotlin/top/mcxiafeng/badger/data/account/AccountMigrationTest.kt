package top.mcxiafeng.badger.data.account

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.AppDatabase
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactTagCrossRef
import top.mcxiafeng.badger.data.ScanResult
import top.mcxiafeng.badger.data.SyncStateEntity
import top.mcxiafeng.badger.data.repository.CollectionRepositoryImpl
import top.mcxiafeng.badger.data.repository.TagRepositoryImpl
import top.mcxiafeng.badger.testutil.createHistoricalDatabase

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AccountMigrationTest {
    private lateinit var context: Context
    private lateinit var scope: AccountScope
    private var opened: AppDatabase? = null
    private val databaseFile get() = context.getDatabasePath(scope.databaseName)

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        scope = AccountStore(context).localScope()
        context.deleteDatabase(scope.databaseName)
    }

    @After
    fun cleanup() {
        opened?.close()
        context.deleteDatabase(scope.databaseName)
    }

    @Test
    fun historicalBetaPreservesBusinessRowsAndConvertsScanColors() = runBlocking<Unit>(Dispatchers.IO) {
        seedBetaDatabase()
        val db = openAccount()
        val sql = db.openHelper.writableDatabase
        assertThat(sql.version).isEqualTo(CURRENT_VERSION)
        assertThat(db.contactDao().getContactById(CONTACT_ID)?.name).isEqualTo("legacy-contact")
        assertThat(db.userProfileDao().getProfileOnce()?.cardImagePath).isEqualTo("legacy-card.webp")
        assertThat(sql.scalarText("SELECT fieldName FROM contact_fields WHERE id = 99")).isEqualTo("Phone")
        assertThat(sql.scalarText("SELECT fieldName FROM custom_fields WHERE id = 8")).isEqualTo("Custom")
        assertThat(sql.scalarText("SELECT value FROM contact_field_values WHERE id = 9 AND contactId = 42")).isEqualTo("legacy-value")
        assertThat(sql.scalarText("SELECT value FROM contact_platforms WHERE id = 10 AND contactId = 42")).isEqualTo("123")
        assertThat(sql.scalarText("SELECT name FROM card_collections WHERE id = 7")).isEqualTo("legacy-collection")
        val scans = db.scanResultDao().getScanResultsByContact(CONTACT_ID).first().sortedBy { it.id }
        assertThat(scans.map { it.id }).containsExactly(9L, 10L, 11L).inOrder()
        assertThat(scans.first()).isEqualTo(ScanResult(9, CONTACT_ID, COLLECTION_ID, 1, "scan", "raw", "ocr", "qr", 1f))
        val tag = db.tagDao().getAllTagsOnce().single()
        assertThat(tag.name).isEqualTo("遗留样式_112233_legacy-contact")
        assertThat(tag.color).isEqualTo(0x112233L)
        assertThat(tag.source).isEqualTo("legacy")
        assertThat(db.contactTagDao().getCrossRefsForContacts(listOf(CONTACT_ID)))
            .containsExactly(ContactTagCrossRef(CONTACT_ID, tag.id, "manual", 1f, 0))
        assertThat(sql.scalarLong("SELECT COUNT(*) FROM contacts_fts WHERE contacts_fts MATCH 'legacy' AND rowid = 42")).isEqualTo(1L)
        assertThat(sql.rowCount("todos")).isEqualTo(0L)
        assertThat(sql.rowCount("sync_state")).isEqualTo(0L)
        sql.assertIntegrity()
        db.scanResultDao().insertScanResult(ScanResult(contactId = CONTACT_ID, collectionId = COLLECTION_ID, sourceType = "manual"))
        assertThat(sql.scalarLong("SELECT MAX(id) FROM scan_results")).isGreaterThan(DELETED_SCAN_ID)
        assertThat(db.contactDao().insertContact(Contact(name = "after-migration"))).isGreaterThan(CONTACT_ID)
    }

    @Test
    fun publishedV7RetainsTodoTagAndSyncDataWhenAddingSearchTables() = runBlocking<Unit>(Dispatchers.IO) {
        seedPublishedDatabase()
        val db = openAccount()
        val sql = db.openHelper.writableDatabase
        assertThat(sql.version).isEqualTo(CURRENT_VERSION)
        assertThat(sql.scalarText("SELECT contactIds FROM todos WHERE id = 't1'")).isEqualTo("[42]")
        assertThat(sql.scalarText("SELECT name FROM todo_types WHERE id = 'work'")).isEqualTo("Work")
        assertThat(sql.scalarText("SELECT manualOrder FROM todo_sort WHERE id = 1")).isEqualTo("[\"t1\"]")
        assertThat(db.syncStateDao().get("mapping")).isEqualTo("retained")
        assertThat(db.contactDao().getContactById(CONTACT_ID)?.bio).isEqualTo("legacy-bio")
        assertThat(db.contactTagDao().getCrossRefsForContacts(listOf(CONTACT_ID)))
            .containsExactly(ContactTagCrossRef(CONTACT_ID, 11, "ai", 0.75f, 4))
        assertThat(sql.rowCount("search_history")).isEqualTo(0L)
        assertThat(sql.rowCount("contact_views")).isEqualTo(0L)
        sql.assertIntegrity()
    }

    @Test
    fun batchAssignmentsOnMigratedDatabasePreserveExistingLinks() = runBlocking<Unit>(Dispatchers.IO) {
        seedPublishedDatabase()
        val db = openAccount()
        assertThat(db.openHelper.writableDatabase.version).isEqualTo(CURRENT_VERSION)
        val collections = CollectionRepositoryImpl(db.cardCollectionDao(), db.scanResultDao(), db.contactDao())
        val tags = TagRepositoryImpl(db.tagDao(), db.contactTagDao(), db.tagFtsDao(), db.contactDao(), db)
        val legacyScan = collections.getScanResultsByContact(CONTACT_ID).first().single()
        val legacyTag = tags.getCrossRefsForContacts(listOf(CONTACT_ID)).single()
        val newId = db.contactDao().insertContact(Contact(name = "after-migration"))
        val contacts = listOf(CONTACT_ID, newId)
        val collectionIds = listOf(legacyScan.collectionId)
        val tagIds = listOf(legacyTag.tagId)

        assertThat(collections.addContactsToCollections(contacts, collectionIds)).isEqualTo(1)
        assertThat(tags.addTagsToContacts(tagIds, contacts)).isEqualTo(1)
        assertThat(collections.addContactsToCollections(contacts, collectionIds)).isEqualTo(0)
        assertThat(tags.addTagsToContacts(tagIds, contacts)).isEqualTo(0)

        assertThat(collections.getScanResultsByContact(CONTACT_ID).first()).containsExactly(legacyScan)
        assertThat(collections.getContactCollectionIds(newId).first()).containsExactlyElementsIn(collectionIds)
        assertThat(tags.getCrossRefsForContacts(listOf(CONTACT_ID))).containsExactly(legacyTag)
        assertThat(tags.getTagsByContact(newId).map { it.id }).containsExactlyElementsIn(tagIds)
    }

    @Test
    fun v2StillMigratesThroughV3ToCurrentVersion() = runBlocking<Unit>(Dispatchers.IO) {
        createHistoricalDatabase(databaseFile, EARLIER_VERSION) {
            execSQL("INSERT INTO contacts (id,name,createTime,updateTime) VALUES (42,'legacy-contact',1,2)")
        }
        val db = openAccount()
        assertThat(db.openHelper.writableDatabase.version).isEqualTo(CURRENT_VERSION)
        assertThat(db.contactDao().getContactById(CONTACT_ID)?.name).isEqualTo("legacy-contact")
        db.openHelper.writableDatabase.assertIntegrity()
    }

    @Test
    fun syncStateAndBusinessRowsCommitAndRollBackTogether() = runBlocking(Dispatchers.IO) {
        val db = openAccount()
        val result = runCatching {
            db.withTransaction {
                db.contactDao().insertContact(Contact(id = CONTACT_ID, name = "must-rollback"))
                db.syncStateDao().put(SyncStateEntity("outbox", "must-rollback"))
                error("Test transaction rollback")
            }
        }
        assertThat(result.isFailure).isTrue()
        assertThat(db.contactDao().getContactById(CONTACT_ID)).isNull()
        assertThat(db.syncStateDao().getAll()).isEmpty()
        db.withTransaction {
            db.contactDao().insertContact(Contact(id = CONTACT_ID, name = "committed"))
            db.syncStateDao().put(SyncStateEntity("mapping", "one"))
            db.syncStateDao().put(SyncStateEntity("mapping", "two"))
        }
        assertThat(db.syncStateDao().getAll()).containsExactly(SyncStateEntity("mapping", "two"))
        db.syncStateDao().delete("mapping")
        assertThat(db.syncStateDao().get("mapping")).isNull()
        db.syncStateDao().put(SyncStateEntity("other", "value"))
        db.syncStateDao().clear()
        assertThat(db.syncStateDao().getAll()).isEmpty()
        assertThat(db.contactDao().getContactById(CONTACT_ID)?.name).isEqualTo("committed")
    }

    @Test
    fun unregisteredIntermediateVersionLeavesOriginalDataIntact() = runBlocking(Dispatchers.IO) {
        createHistoricalDatabase(databaseFile, INTERMEDIATE_VERSION) {
            execSQL("INSERT INTO contacts (id,name,pinyinInitial,createTime,updateTime) VALUES (42,'legacy-contact','L',1,2)")
        }
        val db = openAccount()
        assertThat(runCatching { db.contactDao().getContactById(CONTACT_ID) }.isFailure).isTrue()
        db.close()
        opened = null
        SQLiteDatabase.openDatabase(databaseFile.path, null, SQLiteDatabase.OPEN_READONLY).use { raw ->
            assertThat(raw.version).isEqualTo(INTERMEDIATE_VERSION)
            raw.rawQuery("SELECT name FROM contacts WHERE id = ?", arrayOf(CONTACT_ID.toString())).use { cursor ->
                assertThat(cursor.moveToFirst()).isTrue()
                assertThat(cursor.getString(0)).isEqualTo("legacy-contact")
            }
        }
    }

    private fun openAccount() = AccountDatabaseProvider(context).open(scope).also { opened = it }

    private fun seedPublishedDatabase() = createHistoricalDatabase(databaseFile, PUBLISHED_VERSION) {
        execSQL("INSERT INTO contacts (id,name,bio,pinyinInitial,createTime,updateTime) VALUES (42,'legacy-contact','legacy-bio','L',1,2)")
        execSQL("INSERT INTO tags (id,name,color,pinyinInitial,source,showDot,createTime) VALUES (11,'legacy-tag',1,'L','ai',1,1)")
        execSQL("INSERT INTO contact_tag (contactId,tagId,source,confidence,createTime) VALUES (42,11,'ai',0.75,4)")
        execSQL("INSERT INTO todo_types (id,name,color,createTime) VALUES ('work','Work',1,2)")
        execSQL("INSERT INTO todos (id,title,note,date,place,time,completed,createdAt,typeId,contactIds) VALUES ('t1','Task','','','','',0,1,'work','[42]')")
        execSQL("INSERT INTO todo_sort (id,mode,manualOrder) VALUES (1,'manual','[\"t1\"]')")
        execSQL("INSERT INTO sync_state (`key`,`value`) VALUES ('mapping','retained')")
        execSQL("INSERT INTO card_collections (id,name,createTime) VALUES (7,'legacy-collection',1)")
        execSQL("INSERT INTO scan_results (id,contactId,collectionId,scannedTime,sourceType,confidence) VALUES (9,42,7,1,'scan',1)")
    }

    private fun seedBetaDatabase() = createHistoricalDatabase(databaseFile, BETA_VERSION) {
        execSQL("INSERT INTO contacts (id,name,note,pinyinInitial,createTime,updateTime) VALUES (42,'legacy-contact','memo','L',1,2)")
        execSQL("INSERT INTO contact_fields (id,fieldName,fieldKey,sortOrder,isSystem,isEnabled,createTime) VALUES (99,'Phone','phone',0,1,1,1)")
        execSQL("INSERT INTO custom_fields (id,fieldName,fieldType,options,sortOrder,isEnabled,createTime) VALUES (8,'Custom','text','[]',0,1,1)")
        execSQL("INSERT INTO contact_field_values (id,contactId,customFieldId,value,createTime,updateTime) VALUES (9,42,8,'legacy-value',1,2)")
        execSQL("INSERT INTO card_collections (id,name,createTime) VALUES (7,'legacy-collection',1)")
        execSQL("INSERT INTO scan_results (id,contactId,collectionId,scannedTime,sourceType,styleColor,rawData,ocrText,qrCodeContent,confidence) VALUES (9,42,7,1,'scan',1122867,'raw','ocr','qr',1)")
        execSQL("INSERT INTO scan_results (id,contactId,collectionId,scannedTime,sourceType,styleColor,confidence) VALUES (10,42,7,2,'scan',1122867,1),(11,42,7,3,'scan',NULL,1),(99,42,7,4,'scan',NULL,1)")
        execSQL("DELETE FROM scan_results WHERE id = ?", arrayOf(DELETED_SCAN_ID))
        execSQL("INSERT INTO user_profile (id,name,cardImagePath,updateTime) VALUES (1,'legacy-self','legacy-card.webp',2)")
        execSQL("INSERT INTO contact_platforms (id,contactId,platformKey,value,jumpLink) VALUES (10,42,'qq','123','https://example.test')")
    }

    private fun SupportSQLiteDatabase.rowCount(table: String) = scalarLong("SELECT COUNT(*) FROM `$table`")

    private fun SupportSQLiteDatabase.scalarLong(statement: String) = query(statement).use { cursor ->
        check(cursor.moveToFirst())
        cursor.getLong(0)
    }

    private fun SupportSQLiteDatabase.scalarText(statement: String) = query(statement).use { cursor ->
        check(cursor.moveToFirst())
        cursor.getString(0)
    }

    private fun SupportSQLiteDatabase.assertIntegrity() {
        assertThat(scalarText("PRAGMA integrity_check")).isEqualTo("ok")
        query("PRAGMA foreign_key_check").use { assertThat(it.moveToFirst()).isFalse() }
    }

    private companion object {
        const val CONTACT_ID = 42L
        const val COLLECTION_ID = 7L
        const val DELETED_SCAN_ID = 99L
        const val EARLIER_VERSION = 2
        const val BETA_VERSION = 3
        const val INTERMEDIATE_VERSION = 5
        const val PUBLISHED_VERSION = 7
        const val CURRENT_VERSION = 8
    }
}
