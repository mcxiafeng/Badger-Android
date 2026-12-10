package top.mcxiafeng.badger.stress

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.AppDatabase
import top.mcxiafeng.badger.data.CardCollection
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactTagCrossRef
import top.mcxiafeng.badger.data.ScanResult
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.data.addAppMigrations
import top.mcxiafeng.badger.testutil.createHistoricalDatabase

/** Exercises writes and FTS triggers after a real historical database upgrade. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MigrationChainStressTest {
    @Test
    fun tagMetadataAndCascadeWorkAfterMigration() = withMigratedDatabase { db ->
        val contactId = db.contactDao().insertContact(Contact(name = "Contact"))
        val aiTag = db.tagDao().insertTag(Tag(name = "Imported tag", source = "ai"))
        val manualTag = db.tagDao().insertTag(Tag(name = "Manual tag"))
        val aiRef = ContactTagCrossRef(contactId, aiTag, "ai", 0.85f, 124)
        val manualRef = ContactTagCrossRef(contactId, manualTag)
        db.contactTagDao().insertCrossRefs(listOf(aiRef, manualRef))
        assertThat(db.contactTagDao().getCrossRefsForContacts(listOf(contactId))).containsExactly(aiRef, manualRef)

        db.contactTagDao().clearCrossRefsBySource(contactId, "ai")
        assertThat(db.contactTagDao().getCrossRefsForContacts(listOf(contactId))).containsExactly(manualRef)
        db.contactDao().deleteByIds(listOf(contactId))
        assertThat(db.contactTagDao().getCrossRefsForContacts(listOf(contactId))).isEmpty()
    }

    @Test
    fun rebuiltFtsIndexesFollowInsertUpdateAndDelete() = withMigratedDatabase { db ->
        val contacts = db.contactDao()
        val tags = db.tagDao()
        val contact = Contact(name = "Contact", bio = "oldbio")
        val contactId = contacts.insertContact(contact)
        val tag = Tag(name = "oldtag")
        val tagId = tags.insertTag(tag)
        assertThat(db.contactFtsContains("oldbio", contactId)).isTrue()
        assertThat(db.tagFtsDao().searchTagsFtsProjected("oldtag*").map { it.id }).containsExactly(tagId)

        contacts.updateContact(contact.copy(id = contactId, bio = "newbio"))
        tags.updateTag(tag.copy(id = tagId, name = "newtag"))
        assertThat(db.contactFtsContains("oldbio", contactId)).isFalse()
        assertThat(db.contactFtsContains("newbio", contactId)).isTrue()
        assertThat(db.tagFtsDao().searchTagsFtsProjected("oldtag*")).isEmpty()
        assertThat(db.tagFtsDao().searchTagsFtsProjected("newtag*").map { it.id }).containsExactly(tagId)

        contacts.deleteByIds(listOf(contactId))
        tags.deleteTagById(tagId)
        assertThat(db.contactFtsContains("newbio", contactId)).isFalse()
        assertThat(db.tagFtsDao().searchTagsFtsProjected("newtag*")).isEmpty()
    }

    @Test
    fun emptyScanTableRetainsItsPriorHighWaterMark() = withMigratedDatabase(seed = {
        execSQL("INSERT INTO contacts (id,name,pinyinInitial,createTime,updateTime) VALUES (1,'Legacy','L',1,1)")
        execSQL("INSERT INTO card_collections (id,name,createTime) VALUES (2,'Archive',1)")
        execSQL("INSERT INTO scan_results (id,contactId,collectionId,scannedTime,sourceType,confidence) VALUES (200,1,2,1,'scan',1)")
        execSQL("DELETE FROM scan_results")
    }) { db ->
        db.scanResultDao().insertScanResult(ScanResult(contactId = 1, collectionId = 2, sourceType = "manual"))
        db.openHelper.writableDatabase.query("SELECT id FROM scan_results").use { rows ->
            assertThat(rows.moveToFirst()).isTrue()
            assertThat(rows.getLong(0)).isEqualTo(201L)
        }
    }

    private fun withMigratedDatabase(
        seed: SQLiteDatabase.() -> Unit = {},
        test: suspend (AppDatabase) -> Unit,
    ) = runBlocking<Unit>(Dispatchers.IO) {
        val context = RuntimeEnvironment.getApplication()
        val name = "migration-stress.db"
        context.deleteDatabase(name)
        try {
            createHistoricalDatabase(context.getDatabasePath(name), BETA_VERSION, seed)
            val db = Room.databaseBuilder(context, AppDatabase::class.java, name).addAppMigrations().build()
            try {
                assertThat(db.openHelper.writableDatabase.version).isEqualTo(CURRENT_VERSION)
                test(db)
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private fun AppDatabase.contactFtsContains(term: String, id: Long) = openHelper.writableDatabase
        .query("SELECT rowid FROM contacts_fts WHERE contacts_fts MATCH ? AND rowid = ?", arrayOf<Any>(term, id))
        .use { it.moveToFirst() }

    private companion object {
        const val BETA_VERSION = 3
        const val CURRENT_VERSION = 8
    }
}
