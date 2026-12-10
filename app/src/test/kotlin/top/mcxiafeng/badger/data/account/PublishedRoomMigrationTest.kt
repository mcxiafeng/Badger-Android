package top.mcxiafeng.badger.data.account

import android.app.Application
import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.testutil.createHistoricalDatabase

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PublishedRoomMigrationTest {
    @Test
    fun everyPublishedRoomVersionOpensThroughProductionMigrations() = runBlocking<Unit>(Dispatchers.IO) {
        val context = RuntimeEnvironment.getApplication()
        val scope = AccountStore(context).localScope()
        context.deleteDatabase(scope.databaseName)
        val fresh = AccountDatabaseProvider(context).open(scope)
        val currentVersion = try {
            fresh.openHelper.writableDatabase.version
        } finally {
            fresh.close()
            context.deleteDatabase(scope.databaseName)
        }
        for (version in publishedVersions()) {
            check(version in 1..currentVersion) { "Published Room v$version is newer than current v$currentVersion" }
            try {
                verifyUpgrade(context, scope, version, currentVersion)
            } catch (error: Exception) {
                throw AssertionError("Published Room v$version must open as v$currentVersion", error)
            }
        }
    }

    private suspend fun verifyUpgrade(context: Context, scope: AccountScope, version: Int, currentVersion: Int) {
        createHistoricalDatabase(context.getDatabasePath(scope.databaseName), version) {
            execSQL("INSERT INTO contacts (id,name,pinyinInitial,createTime,updateTime) VALUES (42,'Published fixture','P',1,1)")
        }
        val db = AccountDatabaseProvider(context).open(scope)
        try {
            val sql = db.openHelper.writableDatabase
            assertThat(sql.version).isEqualTo(currentVersion)
            assertThat(db.contactDao().getContactById(42L)?.name).isEqualTo("Published fixture")
            sql.query("PRAGMA integrity_check").use { cursor ->
                assertThat(cursor.moveToFirst()).isTrue()
                assertThat(cursor.getString(0)).isEqualTo("ok")
            }
            sql.query("PRAGMA foreign_key_check").use { assertThat(it.moveToFirst()).isFalse() }
        } finally {
            db.close()
            context.deleteDatabase(scope.databaseName)
        }
    }

    private fun publishedVersions(): Set<Int> {
        val requested = System.getenv("BADGER_PUBLISHED_ROOM_VERSIONS")
        val versions = if (requested != null) requested.split(',') else {
            checkNotNull(javaClass.getResourceAsStream("/account/published-room-baselines.json"))
                .bufferedReader().use { JsonParser.parseReader(it).asJsonObject.keySet().toList() }
        }
        require(versions.isNotEmpty()) { "No published Room versions to verify" }
        return versions.map { it.toInt().also { version -> require(version > 0) } }.toSortedSet()
    }
}
