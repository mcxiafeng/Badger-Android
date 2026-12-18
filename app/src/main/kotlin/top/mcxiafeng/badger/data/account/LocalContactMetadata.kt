package top.mcxiafeng.badger.data.account

import android.util.Log
import androidx.sqlite.db.SupportSQLiteDatabase

/** Stable, account-local keys. This metadata is outside the generic field and sync projections. */
internal object LocalContactMetadata {
    const val EDITOR_GENERATION = "local/contact-editor-generation"

    // 这两个成员在此提交里暂时保留，供尚未改写的旧地区存储层编译；地区提交会一并删除。
    const val SPECIES_PREFIX = "local/contact-species/"

    fun speciesKey(contactId: Long) = "$SPECIES_PREFIX$contactId"

    fun installContactTriggers(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TRIGGER IF NOT EXISTS delete_local_contact_species AFTER DELETE ON contacts
                BEGIN DELETE FROM sync_state WHERE `key` = '$SPECIES_PREFIX' || OLD.id; END""",
        )
        // SQLite REPLACE does not always dispatch DELETE triggers for its implicit deletion.
        db.execSQL(
            """CREATE TRIGGER IF NOT EXISTS reset_local_contact_species AFTER INSERT ON contacts
                BEGIN DELETE FROM sync_state WHERE `key` = '$SPECIES_PREFIX' || NEW.id; END""",
        )
    }

    // 旧版本把种族存成仅此设备的键；现在种族是普通的 species 字段值，参与同步与备份。
    private const val LEGACY_SPECIES_PREFIX = "local/contact-species/"
    private const val SPECIES_FIELD_KEY = "species"
    private const val TAG = "LocalContactMetadataTester"

    /**
     * 把旧版本的本机种族一次性搬进 species 字段，并移除配套的触发器。
     *
     * 必须在 [AccountDatabaseDefaults.ensureDefaults] 之后调用，保证 species 字段定义已存在。
     * 定义缺失时不删除任何旧键，下次打开数据库会重试；中途失败则整体回滚。
     */
    fun migrateLegacySpecies(db: SupportSQLiteDatabase) {
        try {
            db.beginTransaction()
            try {
                db.execSQL("DROP TRIGGER IF EXISTS `delete_local_contact_species`")
                db.execSQL("DROP TRIGGER IF EXISTS `reset_local_contact_species`")
                val definitionId = db.query(
                    "SELECT id FROM contact_fields WHERE fieldKey = ? ORDER BY id LIMIT 1", arrayOf(SPECIES_FIELD_KEY),
                ).use { if (it.moveToFirst()) it.getLong(0) else null } ?: return
                val legacy = db.query(
                    "SELECT `key`, value FROM sync_state WHERE `key` LIKE ?", arrayOf("$LEGACY_SPECIES_PREFIX%"),
                ).use { cursor ->
                    buildList { while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getString(1)) }
                }
                val now = System.currentTimeMillis()
                legacy.forEach { (key, record) ->
                    val contactId = key.removePrefix(LEGACY_SPECIES_PREFIX).toLongOrNull()
                    // 旧记录的第一行是随机标识，换行之后才是用户填写的种族。
                    val value = record.substringAfter('\n').trim()
                    if (contactId != null && value.isNotEmpty() && contactHasNoSpecies(db, contactId)) {
                        db.execSQL(
                            "INSERT INTO contact_field_values (contactId, fieldId, value, createTime, updateTime) VALUES (?, ?, ?, ?, ?)",
                            arrayOf<Any>(contactId, definitionId, value, now, now),
                        )
                    }
                    db.execSQL("DELETE FROM sync_state WHERE `key` = ?", arrayOf(key))
                }
                db.setTransactionSuccessful()
                if (legacy.isNotEmpty()) Log.d(TAG, "旧版本的本机种族已迁移到种族字段，条数=${legacy.size}")
            } finally {
                db.endTransaction()
            }
        } catch (e: Exception) {
            Log.e(TAG, "迁移旧版本的本机种族失败，下次打开数据库时重试", e)
        }
    }

    /** 联系人必须仍然存在（外键会拒绝为已删除的联系人写入），且尚无种族值时不覆盖。 */
    private fun contactHasNoSpecies(db: SupportSQLiteDatabase, contactId: Long): Boolean {
        val exists = db.query("SELECT 1 FROM contacts WHERE id = ?", arrayOf(contactId)).use { it.moveToFirst() }
        if (!exists) return false
        return db.query(
            "SELECT 1 FROM contact_field_values WHERE contactId = ? AND fieldId IN " +
                "(SELECT id FROM contact_fields WHERE fieldKey = ?) LIMIT 1",
            arrayOf<Any>(contactId, SPECIES_FIELD_KEY),
        ).use { !it.moveToFirst() }
    }
}
