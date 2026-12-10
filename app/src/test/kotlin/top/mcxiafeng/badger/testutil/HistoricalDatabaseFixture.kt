package top.mcxiafeng.badger.testutil

import android.database.sqlite.SQLiteDatabase
import com.google.gson.JsonParser
import java.io.File
import top.mcxiafeng.badger.data.AppDatabase

/** Creates a file using the exported Room schema before any current Room code opens it. */
internal fun createHistoricalDatabase(file: File, version: Int, seed: SQLiteDatabase.() -> Unit) {
    check(!file.exists()) { "Historical fixture already exists: ${file.name}" }
    val resource = "/${AppDatabase::class.java.name}/$version.json"
    val schema = checkNotNull(AppDatabase::class.java.getResourceAsStream(resource)) { "Missing $resource" }
        .bufferedReader().use { JsonParser.parseReader(it).asJsonObject.getAsJsonObject("database") }
    check(schema.get("version").asInt == version)
    file.parentFile?.mkdirs()
    SQLiteDatabase.openOrCreateDatabase(file, null).use { raw ->
        for (entity in schema.getAsJsonArray("entities").map { it.asJsonObject }) {
            val table = entity.get("tableName").asString
            raw.execSQL(entity.get("createSql").asString.replace("\${TABLE_NAME}", table))
            entity.getAsJsonArray("indices")?.forEach { index ->
                raw.execSQL(index.asJsonObject.get("createSql").asString.replace("\${TABLE_NAME}", table))
            }
            entity.getAsJsonArray("contentSyncTriggers")?.forEach { raw.execSQL(it.asString) }
        }
        schema.getAsJsonArray("setupQueries").forEach { raw.execSQL(it.asString) }
        raw.seed()
        raw.version = version
    }
}
