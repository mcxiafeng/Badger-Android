package top.mcxiafeng.badger.data.account

import androidx.sqlite.db.SupportSQLiteDatabase

/** Stable, account-local keys. This metadata is outside the generic field and sync projections. */
internal object LocalContactMetadata {
    const val SPECIES_PREFIX = "local/contact-species/"
    const val EDITOR_GENERATION = "local/contact-editor-generation"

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
}
