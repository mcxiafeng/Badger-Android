package top.mcxiafeng.badger.data.backup

import android.app.Application
import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.google.gson.JsonParser
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.test.runTest
import org.junit.Assert.fail
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.AppDatabase
import top.mcxiafeng.badger.data.account.AccountContext
import top.mcxiafeng.badger.data.account.AccountDatabaseProvider
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.data.account.LocalContactMetadata
import top.mcxiafeng.badger.utils.EncryptedPrefs
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import top.mcxiafeng.badger.testutil.createHistoricalDatabase
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LocalBackupManagerTest {
    private lateinit var context: Context
    private lateinit var accounts: AccountStore
    private lateinit var databases: AccountDatabaseProvider
    private lateinit var manager: LocalBackupManager

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        accounts = AccountStore(context)
        databases = AccountDatabaseProvider(context)
        manager = LocalBackupManager(context, accounts, databases)
    }

    private val openedDatabases = mutableListOf<AppDatabase>()

    @After
    fun closeDatabases() {
        // 文件库连接跨 Robolectric 测试释放（SyncFlowTest 同款收尾），降低 worker 原生内存压力
        openedDatabases.forEach { it.close() }
        openedDatabases.clear()
    }

    private fun sqlOf(scope: AccountScope = accounts.current()) =
        databases.open(scope).also { openedDatabases += it }.openHelper.writableDatabase

    /** 造一份带全量业务形态的账号数据：联系人/合集/标签/关联/待办/待办类型/头像文件/偏好。 */
    private fun seedBusinessData(scope: AccountScope) {
        val sql = sqlOf(scope)
        sql.execSQL("INSERT INTO contacts (id, name, pinyinInitial, createTime, updateTime) VALUES (1, '张三', 'Z', 1, 1)")
        sql.execSQL("INSERT INTO contacts (id, name, pinyinInitial, createTime, updateTime) VALUES (2, '李四', 'L', 1, 1)")
        sql.execSQL("INSERT INTO card_collections (id, name, description, createTime) VALUES (5, '展会', 'desc', 1)")
        sql.execSQL("INSERT INTO tags (id, name, color, pinyinInitial, source, showDot, createTime) VALUES (9, '同学', 1, 'T', 'manual', 1, 1)")
        sql.execSQL("INSERT INTO tags (id, name, color, pinyinInitial, source, showDot, createTime) VALUES (10, '同事', 1, 'T', 'manual', 1, 1)")
        // 删掉高 id 行：sqlite_sequence 仍停在 10，用于验证恢复后不复用已删 id
        sql.execSQL("DELETE FROM tags WHERE id = 10")
        sql.execSQL("INSERT INTO contact_tag (contactId, tagId, source, confidence, createTime) VALUES (1, 9, 'manual', 1.0, 1)")
        sql.execSQL("INSERT INTO todos (id, title, note, date, place, time, completed, createdAt, typeId, contactIds) VALUES ('t1', '约稿', '', '', '', '', 0, 1, 'work', '[1]')")
        sql.execSQL("INSERT INTO todo_types (id, name, color, createTime) VALUES ('work', '工作', 1, 1)")
        sql.execSQL("INSERT INTO sync_state (`key`, value) VALUES ('water/observed', 'r7')")
        val avatar = File(AccountContext(context, scope).filesDir, "contact_1_avatar.webp")
        avatar.parentFile?.mkdirs()
        avatar.writeBytes(byteArrayOf(1, 2, 3))
        sql.execSQL("UPDATE contacts SET avatarPath = ? WHERE id = 1", arrayOf<Any>(avatar.canonicalPath))
        // 其他账号子树（仅 local 账号根下存在）：导出必须剪掉
        File(context.filesDir, "accounts").resolve("remote_other").resolve("secret.webp").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(9))
        }
        val accountContext = AccountContext(context, scope)
        accountContext.getSharedPreferences("ai_ocr_config", Context.MODE_PRIVATE).edit()
            .putString("model", "deepseek-chat")
            .putString("api_key", "sk-secret")
            .putBoolean("ai_ocr_enabled", true)
            .commit()
        accountContext.getSharedPreferences("social_prefs", Context.MODE_PRIVATE).edit()
            .putStringSet("keys", setOf("a", "b"))
            .putLong("count", 7L)
            .commit()
    }

    private suspend fun exportArchive(): ByteArray =
        exportArchive(BackupOptions(contactsData = true, todos = true, prefs = true, credentials = false))

    private suspend fun exportArchive(
        options: BackupOptions,
        scope: BackupEncryptionScope = BackupEncryptionScope.NONE,
        password: String? = null,
    ): ByteArray =
        ByteArrayOutputStream().use { output ->
            manager.export(output, options, scope, password)
            output.toByteArray()
        }

    private fun zipEntries(bytes: ByteArray): Map<String, ByteArray> = buildMap {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) put(entry.name, zip.readBytes())
                entry = zip.nextEntry
            }
        }
    }

    @Test
    fun exportExcludesOtherAccountFilesAndSecretPrefs() = runTest {
        seedBusinessData(accounts.current())
        val entries = zipEntries(exportArchive())

        assertThat(entries.keys).containsAtLeast("manifest.json", "database.db", "files/contact_1_avatar.webp", "prefs/ai_ocr_config.json")
        assertThat(entries.keys.none { it.startsWith("files/accounts/") }).isTrue()
        val prefsJson = entries.getValue("prefs/ai_ocr_config.json").decodeToString()
        assertThat(prefsJson).contains("deepseek-chat")
        assertThat(prefsJson).doesNotContain("api_key")
        assertThat(prefsJson).doesNotContain("sk-secret")
    }

    /**
     * 跨账号恢复主链路：remote 备份 → local 目标。
     * 验证路径前缀重写（accounts/<key>/ → filesDir 根）、文件铺盖、sync_state 清空、
     * 自增序列、FTS 触发器维护、偏好密钥过滤与临时库清理。
     */
    @Test
    fun restoreIntoLocalAccountFromRemoteBackup() = runTest {
        val remote = accounts.activateRemote("server-1", "user-1", "epoch-1", "云端账号", "https://example.com")
        seedBusinessData(remote)
        val archive = exportArchive()
        val localScope = accounts.switchToLocal()

        val result = manager.restore(ByteArrayInputStream(archive))

        assertThat(result.counts.contacts).isEqualTo(2)
        assertThat(result.counts.collections).isEqualTo(2)
        assertThat(result.counts.todos).isEqualTo(1)
        assertThat(result.counts.tags).isEqualTo(1)
        assertThat(result.syncRecommended).isFalse()

        val sql = sqlOf(localScope)
        val long = { query: String -> sql.query(query).use { it.moveToFirst(); it.getLong(0) } }
        assertThat(long("SELECT COUNT(*) FROM contacts WHERE id = 1 AND name = '张三'")).isEqualTo(1)
        val rewritten = sql.query("SELECT avatarPath FROM contacts WHERE id = 1").use {
            it.moveToFirst(); it.getString(0)
        }
        assertThat(rewritten).startsWith(localRoot().canonicalPath)
        assertThat(File(rewritten).readBytes()).isEqualTo(byteArrayOf(1, 2, 3))
        assertThat(long("SELECT COUNT(*) FROM contact_tag")).isEqualTo(1)
        // 跨账号：同步账本不恢复
        assertThat(long("SELECT COUNT(*) FROM sync_state WHERE `key` != '${LocalContactMetadata.EDITOR_GENERATION}'")).isEqualTo(0)
        // 已删高 id 不复用：sqlite_sequence 恢复到备份时刻的 10
        assertThat(long("SELECT seq FROM sqlite_sequence WHERE name = 'tags'")).isEqualTo(10)
        // FTS 由触发器在 DELETE/INSERT 时自动维护
        assertThat(long("SELECT COUNT(*) FROM contacts_fts")).isEqualTo(long("SELECT COUNT(*) FROM contacts"))

        val localPrefs = localAccountContext().getSharedPreferences("ai_ocr_config", Context.MODE_PRIVATE)
        assertThat(localPrefs.getString("model", null)).isEqualTo("deepseek-chat")
        assertThat(localPrefs.getBoolean("ai_ocr_enabled", false)).isTrue()
        assertThat(localPrefs.getString("api_key", "untouched")).isEqualTo("untouched")
        val localSocial = localAccountContext().getSharedPreferences("social_prefs", Context.MODE_PRIVATE)
        assertThat(localSocial.getStringSet("keys", null)).containsExactly("a", "b")
        assertThat(localSocial.getLong("count", -1L)).isEqualTo(7L)

        // 临时库清理干净
        assertThat(context.databaseList().none { it.startsWith("badger_backup_restore_") }).isTrue()
    }

    @Test
    fun restoreIntoSameAccountKeepsSyncState() = runTest {
        val scope = accounts.current()
        seedBusinessData(scope)
        val archive = exportArchive()

        val result = manager.restore(ByteArrayInputStream(archive))

        assertThat(result.syncRecommended).isFalse()
        val sql = sqlOf(scope)
        val value = sql.query("SELECT value FROM sync_state WHERE `key` = 'water/observed'").use {
            it.moveToFirst(); it.getString(0)
        }
        assertThat(value).isEqualTo("r7")
        assertThat(sql.query("SELECT COUNT(*) FROM contacts WHERE id = 1").use { it.moveToFirst(); it.getLong(0) }).isEqualTo(1)
        assertThat(sql.query("SELECT COUNT(*) FROM tags WHERE id = 9").use { it.moveToFirst(); it.getLong(0) }).isEqualTo(1)
    }

    @Test
    fun backupCarriesSpeciesLikeOtherFieldValues() = runTest {
        val scope = accounts.current()
        seedBusinessData(scope)
        val sql = sqlOf(scope)
        val speciesField = sql.query("SELECT id FROM contact_fields WHERE fieldKey = 'species'").use { it.moveToFirst(); it.getLong(0) }
        sql.execSQL("INSERT INTO contact_field_values (contactId, fieldId, value, createTime, updateTime) VALUES (1, ?, '赤狐', 1, 1)",
            arrayOf<Any>(speciesField))
        val archive = exportArchive()
        sql.execSQL("UPDATE contact_field_values SET value = '改名后' WHERE contactId = 1 AND fieldId = $speciesField")

        manager.restore(ByteArrayInputStream(archive))

        val restored = sql.query("SELECT value FROM contact_field_values WHERE contactId = 1 AND fieldId = ?", arrayOf<Any>(speciesField))
            .use { it.moveToFirst(); it.getString(0) }
        assertThat(restored).isEqualTo("赤狐")
    }

    @Test
    fun restoreFromArchiveWithoutSpeciesRecreatesTheField() = runTest {
        val scope = accounts.current()
        seedBusinessData(scope)
        val sql = sqlOf(scope)
        // 模拟种族字段出现之前导出的备份：归档里没有 species 的字段定义。
        sql.execSQL("DELETE FROM contact_fields WHERE fieldKey = 'species'")
        val archive = exportArchive()
        val definitions = { sql.query("SELECT COUNT(*) FROM contact_fields WHERE fieldKey = 'species'").use { it.moveToFirst(); it.getLong(0) } }
        assertThat(definitions()).isEqualTo(0)

        manager.restore(ByteArrayInputStream(archive))

        // 恢复后立即可用，不需要等下次打开数据库。
        assertThat(definitions()).isEqualTo(1)
    }

    @Test
    fun readPreviewReportsManifestSummary() = runTest {
        seedBusinessData(accounts.current())

        val preview = manager.readPreview(ByteArrayInputStream(exportArchive()))

        assertThat(preview.accountName).isEqualTo("本地用户")
        assertThat(preview.channel).isEqualTo("Den")
        assertThat(preview.sameAccount).isTrue()
        assertThat(preview.counts.contacts).isEqualTo(2)
        assertThat(preview.counts.collections).isEqualTo(2)
        assertThat(preview.counts.todos).isEqualTo(1)
        assertThat(preview.counts.tags).isEqualTo(1)
    }

    // 方法名刻意保持精简：Robolectric 临时目录名含方法名，remote 库名 badger_<64位hash> 已 71 字符，
    // Windows MAX_PATH 之下长方法名会把 sqlite4java 的库路径推过 260 限制（CANTOPEN，与生产行为无关）
    @Test
    fun previewRejectsCrossAccountImport() = runTest {
        seedBusinessData(accounts.current())
        val archive = exportArchive()
        accounts.activateRemote("server-1", "user-1", "epoch-1", "云端账号", "https://example.com")

        assertPreviewRejected(archive, "备份来自其他账号，无法导入已登录账号")
    }

    @Test
    fun readPreviewRejectsNewerSchemaBackup() = runTest {
        val currentVersion = sqlOf().version
        val archive = zipOf("manifest.json" to fullManifestJson(currentVersion + 1).toByteArray())

        assertPreviewRejected(archive, "备份来自更新版本的 Badger，请先升级本应用")
    }

    @Test
    fun restoresHistoricalDatabaseThroughSharedMigrationChain() = runTest {
        val file = File(context.cacheDir, "restore-v3-fixture.db")
        val version = 3
        try {
            createHistoricalDatabase(file, version) {
                execSQL("INSERT INTO contacts (id,name,pinyinInitial,createTime,updateTime) VALUES (42,'Legacy','L',1,1)")
                execSQL("INSERT INTO card_collections (id,name,createTime) VALUES (7,'Archive',1)")
                execSQL("INSERT INTO scan_results (id,contactId,collectionId,scannedTime,sourceType,styleColor,confidence) VALUES (9,42,7,1,'scan',1122867,1)")
            }
            val archive = zipOf(
                ENTRY_MANIFEST to fullManifestJson(version).toByteArray(),
                ENTRY_DATABASE to file.readBytes(),
            )
            manager.restore(ByteArrayInputStream(archive))

            val sql = sqlOf()
            sql.query("SELECT name FROM contacts WHERE id = 42").use { rows ->
                assertThat(rows.moveToFirst()).isTrue()
                assertThat(rows.getString(0)).isEqualTo("Legacy")
            }
            sql.query("SELECT t.name FROM tags t JOIN contact_tag ref ON ref.tagId = t.id WHERE ref.contactId = 42").use { rows ->
                assertThat(rows.moveToFirst()).isTrue()
                assertThat(rows.getString(0)).isEqualTo("遗留样式_112233_Legacy")
            }
            sql.query("PRAGMA foreign_key_check").use { assertThat(it.moveToFirst()).isFalse() }
        } finally {
            context.deleteDatabase(file.absolutePath)
        }
    }

    @Test
    fun restoreRejectsArchiveWithoutDatabase() = runTest {
        val currentVersion = sqlOf().version
        val archive = zipOf("manifest.json" to fullManifestJson(currentVersion).toByteArray())
        try {
            manager.restore(ByteArrayInputStream(archive))
            fail("应被拒绝：备份缺少数据库文件")
        } catch (e: IllegalArgumentException) {
            assertThat(e).hasMessageThat().isEqualTo("备份文件缺少数据库")
        }
    }

    @Test
    fun readPreviewRejectsNonZipBytes() = runTest {
        assertPreviewRejected("这不是备份文件".toByteArray(), "备份文件已损坏或无法读取")
    }

    @Test
    fun readPreviewRejectsZipWithoutManifest() = runTest {
        assertPreviewRejected(zipOf("x.txt" to "x".toByteArray()), "备份文件已损坏或无法读取")
    }

    @Test
    fun readPreviewRejectsUnknownFormatMarker() = runTest {
        val manifest = """{"format":"other","formatVersion":1}"""
        assertPreviewRejected(zipOf("manifest.json" to manifest.toByteArray()), "不是 Badger 备份文件")
    }

    /** 未选待办：归档清单如实计 0，恢复后目标待办表保留原样、同步账本按数据副本清空。 */
    @Test
    fun partialRestoreKeepsTargetTodosAndStripsLedger() = runTest {
        val remote = accounts.activateRemote("server-1", "user-1", "epoch-1", "云端账号", "https://example.com")
        seedBusinessData(remote)
        val archive = exportArchive(BackupOptions(contactsData = true, todos = false, prefs = true, credentials = false))
        accounts.switchToLocal()
        sqlOf().execSQL(
            "INSERT INTO todos (id, title, note, date, place, time, completed, createdAt, typeId, contactIds) " +
                "VALUES ('local-todo', '本机待办', '', '', '', '', 0, 1, 'work', '[]')"
        )
        sqlOf().execSQL("INSERT INTO todo_types (id, name, color, createTime) VALUES ('work', '工作', 1, 1)")

        val result = manager.restore(ByteArrayInputStream(archive))

        assertThat(result.counts.contacts).isEqualTo(2)
        val count = { query: String ->
            sqlOf().query(query).use { it.moveToFirst(); it.getLong(0) }
        }
        assertThat(count("SELECT COUNT(*) FROM contacts WHERE id = 1 AND name = '张三'")).isEqualTo(1)
        assertThat(count("SELECT COUNT(*) FROM todos WHERE id = 'local-todo'")).isEqualTo(1)
        assertThat(count("SELECT COUNT(*) FROM sync_state WHERE `key` != '${LocalContactMetadata.EDITOR_GENERATION}'")).isEqualTo(0)
    }

    @Test
    fun credentialsRoundTripOnlyWhenOptedIn() = runTest {
        val remote = accounts.activateRemote("server-1", "user-1", "epoch-1", "云端账号", "https://example.com")
        seedBusinessData(remote)
        // Robolectric 无 AndroidKeyStore，真加密无法在 JVM 验证；用替身 SharedPreferences
        // 验证管理器的凭证读写路径（与 HceJournalTest 同款做法）
        val credentialStore = context.getSharedPreferences("credential-store-test", Context.MODE_PRIVATE)
        mockkObject(EncryptedPrefs)
        every { EncryptedPrefs.open(any(), "ai_ocr_credentials") } returns credentialStore
        every { EncryptedPrefs.open(any(), "short_link_credentials") } returns credentialStore
        try {
            credentialStore.edit().putString("api_key", TEST_CREDENTIAL_VALUE).commit()

            // 未勾选：归档不含凭证条目
            val plain = zipEntries(exportArchive())
            assertThat(plain.keys.none { it.contains("credentials") }).isTrue()

            // 勾选：凭证明文随备份导出；恢复到 local 目标后凭证可读回
            val archive = exportArchive(BackupOptions(contactsData = true, todos = true, prefs = true, credentials = true))
            val entries = zipEntries(archive)
            assertThat(entries.keys).contains("prefs/ai_ocr_credentials.json")
            assertThat(entries.getValue("prefs/ai_ocr_credentials.json").decodeToString()).contains(TEST_CREDENTIAL_VALUE)

            accounts.switchToLocal()
            manager.restore(ByteArrayInputStream(archive))

            val restoredKey = EncryptedPrefs.open(AccountContext(context, remote), "ai_ocr_credentials")
                .getString("api_key", null)
            assertThat(restoredKey).isEqualTo(TEST_CREDENTIAL_VALUE)
        } finally {
            unmockkObject(EncryptedPrefs)
        }
    }

    /** 勾选密钥并设密码：归档只含加密条目；无密码/错密码在触碰数据前被拒；正确密码往返成功。 */
    @Test
    fun credentialsEncryptedRoundTripRequiresPassword() = runTest {
        val remote = accounts.activateRemote("server-1", "user-1", "epoch-1", "云端账号", "https://example.com")
        seedBusinessData(remote)
        val credentialStore = context.getSharedPreferences("credential-store-test", Context.MODE_PRIVATE)
        mockkObject(EncryptedPrefs)
        every { EncryptedPrefs.open(any(), "ai_ocr_credentials") } returns credentialStore
        every { EncryptedPrefs.open(any(), "short_link_credentials") } returns credentialStore
        try {
            credentialStore.edit().putString("api_key", TEST_CREDENTIAL_VALUE).commit()
            val archive = exportArchive(
                BackupOptions(contactsData = true, todos = true, prefs = true, credentials = true),
                scope = BackupEncryptionScope.CREDENTIALS,
                password = "exportArchive",
            )
            val entries = zipEntries(archive)
            assertThat(entries.keys).contains("prefs/credentials.enc")
            assertThat(entries.keys.none { it.endsWith("credentials.json") }).isTrue()
            assertThat(entries.getValue("prefs/credentials.enc").decodeToString()).doesNotContain(TEST_CREDENTIAL_VALUE)
            assertThat(manager.readPreview(ByteArrayInputStream(archive)).credentialsEncrypted).isTrue()

            accounts.switchToLocal()
            val count = { query: String ->
                sqlOf().query(query).use { it.moveToFirst(); it.getLong(0) }
            }
            // 无密码：在触碰数据前拒绝
            assertImportRejected(archive, null, "该备份的 API 密钥已加密，请输入密码")
            // 错密码：同样在触碰数据前拒绝，目标保持原状
            assertImportRejected(archive, "wrong-password", "密码不正确，未导入任何数据")
            assertThat(count("SELECT COUNT(*) FROM contacts WHERE name = '张三'")).isEqualTo(0)

            // 正确密码：恢复成功，密钥经目标 Keystore 重新加密后可读
            val result = manager.restore(ByteArrayInputStream(archive), "exportArchive")
            assertThat(result.counts.contacts).isEqualTo(2)
            assertThat(count("SELECT COUNT(*) FROM contacts WHERE name = '张三'")).isEqualTo(1)
            val restoredKey = EncryptedPrefs.open(AccountContext(context, accounts.current()), "ai_ocr_credentials")
                .getString("api_key", null)
            assertThat(restoredKey).isEqualTo(TEST_CREDENTIAL_VALUE)
        } finally {
            unmockkObject(EncryptedPrefs)
        }
    }

    /** 整备份加密：魔数容器；无密码/错密码在预览与恢复前被拒；正确密码全程可用。 */
    @Test
    fun fullArchiveEncryptionRoundTrip() = runTest {
        val remote = accounts.activateRemote("server-1", "user-1", "epoch-1", "云端账号", "https://example.com")
        seedBusinessData(remote)
        val credentialStore = context.getSharedPreferences("credential-store-test", Context.MODE_PRIVATE)
        mockkObject(EncryptedPrefs)
        every { EncryptedPrefs.open(any(), "ai_ocr_credentials") } returns credentialStore
        every { EncryptedPrefs.open(any(), "short_link_credentials") } returns credentialStore
        try {
            credentialStore.edit().putString("api_key", TEST_CREDENTIAL_VALUE).commit()
            val archive = exportArchive(
                BackupOptions(contactsData = true, todos = true, prefs = true, credentials = true),
                scope = BackupEncryptionScope.FULL,
                password = "exportArchive",
            )

            // 魔数头 + 无明文 zip 头
            assertThat(archive.decodeToString(0, ENCRYPTED_ARCHIVE_MAGIC.length)).isEqualTo(ENCRYPTED_ARCHIVE_MAGIC)
            assertThat(archive.decodeToString()).doesNotContain(TEST_CREDENTIAL_VALUE)

            // 预览：无密码要求输入、错密码拒绝、正确密码出摘要
            assertPreviewRequiresPassword(archive, null, "该备份已加密，请输入密码")
            assertPreviewRequiresPassword(archive, "wrong-password", "密码不正确，未导入任何数据")
            val preview = manager.readPreview(ByteArrayInputStream(archive), "exportArchive")
            assertThat(preview.counts.contacts).isEqualTo(2)
            assertThat(preview.credentialsEncrypted).isFalse()

            accounts.switchToLocal()
            val count = { query: String ->
                sqlOf().query(query).use { it.moveToFirst(); it.getLong(0) }
            }
            // 恢复：无密码/错密码被拒且数据未动；正确密码恢复成功、密钥可读回
            assertImportRejected(archive, null, "该备份已加密，请输入密码")
            assertImportRejected(archive, "wrong-password", "密码不正确，未导入任何数据")
            assertThat(count("SELECT COUNT(*) FROM contacts WHERE name = '张三'")).isEqualTo(0)

            val result = manager.restore(ByteArrayInputStream(archive), "exportArchive")
            assertThat(result.counts.contacts).isEqualTo(2)
            assertThat(count("SELECT COUNT(*) FROM contacts WHERE name = '张三'")).isEqualTo(1)
            val restoredKey = EncryptedPrefs.open(AccountContext(context, accounts.current()), "ai_ocr_credentials")
                .getString("api_key", null)
            assertThat(restoredKey).isEqualTo(TEST_CREDENTIAL_VALUE)
        } finally {
            unmockkObject(EncryptedPrefs)
        }
    }

    private suspend fun assertPreviewRequiresPassword(archive: ByteArray, password: String?, expectedMessage: String) {
        try {
            manager.readPreview(ByteArrayInputStream(archive), password)
            fail("应被拒绝：$expectedMessage")
        } catch (e: IllegalArgumentException) {
            assertThat(e).hasMessageThat().isEqualTo(expectedMessage)
        }
    }

    private suspend fun assertImportRejected(archive: ByteArray, password: String?, expectedMessage: String) {
        try {
            manager.restore(ByteArrayInputStream(archive), password)
            fail("应被拒绝：$expectedMessage")
        } catch (e: IllegalArgumentException) {
            assertThat(e).hasMessageThat().isEqualTo(expectedMessage)
        }
    }

    @Test
    fun legacyManifestWithoutOptionsResolvesFullClone() = runTest {
        seedBusinessData(accounts.current())
        val entries = HashMap(zipEntries(exportArchive()))
        val manifest = JsonParser.parseString(
            entries.getValue("manifest.json").decodeToString()
        ).asJsonObject
        manifest.remove("options")
        manifest.addProperty("formatVersion", 1)
        entries["manifest.json"] = manifest.toString().toByteArray()
        val rebuilt = zipOf(*entries.map { (k, v) -> k to v }.toTypedArray())

        val preview = manager.readPreview(ByteArrayInputStream(rebuilt))

        assertThat(preview.options.contactsData).isTrue()
        assertThat(preview.options.todos).isTrue()
        assertThat(preview.options.prefs).isTrue()
        assertThat(preview.options.credentials).isFalse()
    }

    @Test
    fun secretPrefsKeysAreFiltered() {
        assertThat(isSecretPrefsKey("api_key")).isTrue()
        assertThat(isSecretPrefsKey("authToken")).isTrue()
        assertThat(isSecretPrefsKey("password")).isTrue()
        assertThat(isSecretPrefsKey("model")).isFalse()
        assertThat(isSecretPrefsKey("ai_ocr_enabled")).isFalse()
    }

    // ===== 辅助 =====

    private fun localRoot(): File = localAccountContext().filesDir

    private fun localAccountContext(): AccountContext = AccountContext(context, accounts.current())

    private suspend fun assertPreviewRejected(bytes: ByteArray, expectedMessage: String) {
        try {
            manager.readPreview(ByteArrayInputStream(bytes))
            fail("应被拒绝：$expectedMessage")
        } catch (e: IllegalArgumentException) {
            assertThat(e).hasMessageThat().isEqualTo(expectedMessage)
        }
    }

    private companion object {
        const val TEST_CREDENTIAL_VALUE = "sk-test-123"
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray =
        ByteArrayOutputStream().use { output ->
            ZipOutputStream(output).use { zip ->
                entries.forEach { (name, bytes) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            output.toByteArray()
        }

    /** 校验链要求 manifest 字段完整，版本拒绝用例用完整清单只改 schemaVersion。 */
    private fun fullManifestJson(schemaVersion: Int): String =
        "{\"format\":\"badger-local-backup\",\"formatVersion\":1,\"schemaVersion\":$schemaVersion," +
            "\"appVersion\":\"1.0.0\",\"channel\":\"den\",\"accountScopeKey\":\"local_x\"," +
            "\"accountName\":\"本地用户\",\"isLocal\":true,\"exportTime\":1000," +
            "\"sourceRoot\":\"/data/data/x/files\",\"counts\":{\"contacts\":1,\"collections\":1,\"todos\":1,\"tags\":1}}"
}
