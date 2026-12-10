package top.mcxiafeng.badger.data

import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

private const val TAG = "Migration3To7Tester"

/** Upgrades the historical Beta schema directly to the first published Foxfire schema. */
internal val MIGRATION_3_7 = object : Migration(3, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE contacts ADD COLUMN bio TEXT")
        createTagTables(db)
        migrateScanColors(db)
        rebuildScanResults(db)
        rebuildSearchIndexes(db)
        createWorkspaceTables(db)
        Log.d(TAG, "Migrated v3 to v7; preserved business data and converted scan colors to tags")
    }
}

private fun createTagTables(db: SupportSQLiteDatabase) {
    db.execSQL("""
        CREATE TABLE tags (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            name TEXT NOT NULL,
            color INTEGER NOT NULL DEFAULT -14847833,
            pinyinInitial TEXT NOT NULL DEFAULT '',
            source TEXT NOT NULL DEFAULT 'manual',
            showDot INTEGER NOT NULL DEFAULT 1,
            createTime INTEGER NOT NULL
        )
    """)
    db.execSQL("CREATE UNIQUE INDEX index_tags_name ON tags(name)")
    db.execSQL("""
        CREATE TABLE contact_tag (
            contactId INTEGER NOT NULL,
            tagId INTEGER NOT NULL,
            source TEXT NOT NULL DEFAULT 'manual',
            confidence REAL NOT NULL DEFAULT 1.0,
            createTime INTEGER NOT NULL DEFAULT 0,
            PRIMARY KEY(contactId, tagId),
            FOREIGN KEY(contactId) REFERENCES contacts(id) ON DELETE CASCADE,
            FOREIGN KEY(tagId) REFERENCES tags(id) ON DELETE CASCADE
        )
    """)
    db.execSQL("CREATE INDEX index_contact_tag_tagId ON contact_tag(tagId)")
    db.execSQL("CREATE INDEX index_contact_tag_contactId_source ON contact_tag(contactId, source)")
}

private fun migrateScanColors(db: SupportSQLiteDatabase) {
    // LegacyTagFixup fills pinyinInitial on app startup.
    db.execSQL("""
        INSERT INTO tags (name, color, pinyinInitial, source, showDot, createTime)
        SELECT DISTINCT '遗留样式_' || printf('%06X', sr.styleColor) || '_' || c.name,
            sr.styleColor, '', 'legacy', 1, ?
        FROM scan_results sr
        JOIN contacts c ON c.id = sr.contactId
        WHERE sr.styleColor IS NOT NULL
    """, arrayOf(System.currentTimeMillis()))
    db.execSQL("""
        INSERT INTO contact_tag (contactId, tagId)
        SELECT DISTINCT sr.contactId, t.id
        FROM scan_results sr
        JOIN contacts c ON c.id = sr.contactId
        JOIN tags t ON t.name = '遗留样式_' || printf('%06X', sr.styleColor) || '_' || c.name
        WHERE sr.styleColor IS NOT NULL
    """)
}

private fun rebuildScanResults(db: SupportSQLiteDatabase) {
    val oldSequence = db.query("SELECT MAX(seq) FROM sqlite_sequence WHERE name = 'scan_results'").use { cursor ->
        if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else 0L
    }
    db.execSQL("""
        CREATE TABLE scan_results_new (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            contactId INTEGER NOT NULL,
            collectionId INTEGER NOT NULL,
            scannedTime INTEGER NOT NULL,
            sourceType TEXT NOT NULL,
            rawData TEXT,
            ocrText TEXT,
            qrCodeContent TEXT,
            confidence REAL NOT NULL,
            FOREIGN KEY(contactId) REFERENCES contacts(id) ON DELETE CASCADE,
            FOREIGN KEY(collectionId) REFERENCES card_collections(id) ON DELETE CASCADE
        )
    """)
    db.execSQL("""
        INSERT INTO scan_results_new (id, contactId, collectionId, scannedTime, sourceType, rawData, ocrText, qrCodeContent, confidence)
        SELECT id, contactId, collectionId, scannedTime, sourceType, rawData, ocrText, qrCodeContent, confidence FROM scan_results
    """)
    db.execSQL("DROP TABLE scan_results")
    db.execSQL("ALTER TABLE scan_results_new RENAME TO scan_results")
    db.execSQL("CREATE INDEX index_scan_results_contactId_collectionId ON scan_results(contactId, collectionId)")
    db.execSQL("CREATE INDEX index_scan_results_collectionId ON scan_results(collectionId)")
    db.execSQL("CREATE INDEX index_scan_results_contactId ON scan_results(contactId)")
    // The old high-water mark can exceed the largest surviving row ID.
    db.execSQL("DELETE FROM sqlite_sequence WHERE name = 'scan_results'")
    db.execSQL("""
        INSERT INTO sqlite_sequence(name, seq)
        SELECT 'scan_results', MAX(?, COALESCE(MAX(id), 0)) FROM scan_results
    """, arrayOf(oldSequence))
}

private fun rebuildSearchIndexes(db: SupportSQLiteDatabase) {
    // Room drops its own content-sync triggers before migration and recreates them afterwards.
    for (trigger in listOf("contacts_ai", "contacts_ad", "contacts_au")) {
        db.execSQL("DROP TRIGGER IF EXISTS $trigger")
    }
    db.execSQL("DROP TABLE contacts_fts")
    db.execSQL("CREATE VIRTUAL TABLE contacts_fts USING fts4(name, note, bio, content=`contacts`)")
    db.execSQL("INSERT INTO contacts_fts(rowid, name, note, bio) SELECT id, name, note, bio FROM contacts")
    db.execSQL("CREATE VIRTUAL TABLE tags_fts USING fts4(name, pinyinInitial, content=`tags`)")
    db.execSQL("INSERT INTO tags_fts(rowid, name, pinyinInitial) SELECT id, name, pinyinInitial FROM tags")
}

private fun createWorkspaceTables(db: SupportSQLiteDatabase) {
    db.execSQL("CREATE TABLE `sync_state` (`key` TEXT NOT NULL, `value` TEXT NOT NULL, PRIMARY KEY(`key`))")
    // The todo repository imports account JSON files on first use.
    db.execSQL("""
        CREATE TABLE todos (
            id TEXT NOT NULL PRIMARY KEY,
            title TEXT NOT NULL,
            note TEXT NOT NULL,
            date TEXT NOT NULL,
            place TEXT NOT NULL,
            time TEXT NOT NULL,
            completed INTEGER NOT NULL,
            createdAt INTEGER NOT NULL,
            reminderDaysBefore INTEGER,
            reminderTime TEXT,
            typeId TEXT NOT NULL,
            updatedAt INTEGER,
            contactIds TEXT NOT NULL DEFAULT '[]'
        )
    """)
    db.execSQL("""
        CREATE TABLE todo_types (
            id TEXT NOT NULL PRIMARY KEY,
            name TEXT NOT NULL,
            color INTEGER NOT NULL,
            createTime INTEGER NOT NULL
        )
    """)
    db.execSQL("""
        CREATE TABLE todo_sort (
            id INTEGER NOT NULL PRIMARY KEY,
            mode TEXT NOT NULL,
            manualOrder TEXT NOT NULL
        )
    """)
}
