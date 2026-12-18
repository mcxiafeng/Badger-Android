package top.mcxiafeng.badger.data.backup

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.room.Room
import androidx.room.withTransaction
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.BuildConfig
import top.mcxiafeng.badger.data.AppDatabase
import top.mcxiafeng.badger.data.SyncStateEntity
import top.mcxiafeng.badger.data.addAppMigrations
import top.mcxiafeng.badger.data.account.AccountContext
import top.mcxiafeng.badger.data.account.AccountDatabaseProvider
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.data.account.LocalContactMetadata
import top.mcxiafeng.badger.data.sync.workspaceTransaction
import top.mcxiafeng.badger.utils.EncryptedPrefs
import top.mcxiafeng.badger.utils.SafeLog
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.io.SequenceInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 本机全量备份的导出/恢复。数据归属当前活动账号（[AccountStore.current()]），
 * 目标场景是 Den/Foxfire/Trail/Hearth 四渠道包间无缝迁移（同一套 schema、不同沙箱）。
 *
 * 恢复语义 = 整体覆盖当前账号的业务数据；账号文件树按铺盖方式恢复（不删除目标多余文件，
 * 只可能留下无害孤儿）；与备份 scope 不同的 remote 目标直接拒绝，避免业务行无同步账本
 * 而被整库当作新建推上云端。
 */
@Singleton
class LocalBackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val accounts: AccountStore,
    private val databases: AccountDatabaseProvider,
) {
    private val gson = Gson()

    /**
     * 按用户选择导出当前账号备份。
     * NONE：ZIP 原样；CREDENTIALS：凭证整体加密为单一条目；FULL：整个 ZIP 加密为
     * 魔数前缀 + 密文容器（导入时需先输入密码才能读取任何内容）。
     */
    suspend fun export(
        output: OutputStream,
        options: BackupOptions,
        encryptionScope: BackupEncryptionScope = BackupEncryptionScope.NONE,
        password: String? = null,
    ): BackupCounts = withContext(Dispatchers.IO) {
        val scope = accounts.current()
        val db = databases.open(scope)
        val sql = db.openHelper.writableDatabase
        val live = liveCounts(sql)
        // 未选分组如实计数为 0：导入弹窗按此展示备份实际内容
        val counts = BackupCounts(
            contacts = if (options.contactsData == true) live.contacts else 0,
            collections = if (options.contactsData == true) live.collections else 0,
            todos = if (options.todos == true) live.todos else 0,
            tags = if (options.contactsData == true) live.tags else 0,
        )
        val accountContext = AccountContext(context, scope)
        val root = accountContext.filesDir.canonicalFile
        val dbFile = context.getDatabasePath(scope.databaseName)
        val walFile = File(dbFile.parentFile, dbFile.name + "-wal")
        // 空写事务冻结并发写入者；.db + -wal 两文件即完整快照（-wal 含已提交未合并页）
        val (dbBytes, walBytes) = db.withTransaction {
            dbFile.readBytes() to walFile.takeIf { it.isFile }?.readBytes()
        }
        val normalized = normalizeDatabaseSnapshot(dbBytes, walBytes, options)
        val manifest = BackupManifest(
            format = BACKUP_FORMAT_ID,
            formatVersion = BACKUP_FORMAT_VERSION,
            schemaVersion = sql.version,
            appVersion = BuildConfig.VERSION_NAME,
            channel = BuildConfig.CHANNEL,
            accountScopeKey = scope.key,
            accountName = scope.username.ifBlank { LOCAL_ACCOUNT_NAME },
            isLocal = scope.isLocal,
            exportTime = System.currentTimeMillis(),
            sourceRoot = root.path,
            counts = counts,
            options = options,
            credentialsEncrypted = options.credentials == true &&
                encryptionScope == BackupEncryptionScope.CREDENTIALS && !password.isNullOrBlank(),
        )
        var fileCount = 0
        val writeZip: (OutputStream) -> Unit = { sink ->
            ZipOutputStream(BufferedOutputStream(sink)).use { zip ->
                putEntry(zip, ENTRY_MANIFEST, gson.toJson(manifest).toByteArray(Charsets.UTF_8))
                putEntry(zip, ENTRY_DATABASE, normalized)
                if (options.contactsData == true) {
                    writeAccountFiles(zip, root, scope.isLocal) { fileCount++ }
                }
                if (options.prefs == true) writeAccountPrefs(zip, accountContext)
                if (options.credentials == true) {
                    if (encryptionScope == BackupEncryptionScope.CREDENTIALS && !password.isNullOrBlank()) {
                        writeCredentialPrefs(zip, accountContext, password)
                    } else {
                        // FULL 的外层容器已保护凭证，或用户选择不加密：内部明文条目
                        writeCredentialPrefs(zip, accountContext, null)
                    }
                }
            }
        }
        if (encryptionScope == BackupEncryptionScope.FULL && !password.isNullOrBlank()) {
            val plain = ByteArrayOutputStream().also(writeZip).toByteArray()
            output.write(ENCRYPTED_ARCHIVE_MAGIC.toByteArray(Charsets.US_ASCII))
            output.write(BackupCipher.encrypt(plain, password))
            output.flush()
        } else {
            writeZip(output)
        }
        Log.d(TAG, "export 完成（contactsData=${options.contactsData}、todos=${options.todos}、" +
            "prefs=${options.prefs}、credentials=${options.credentials}）：" +
            "联系人 ${counts.contacts}、名片夹 ${counts.collections}、" +
            "待办 ${counts.todos}、标签 ${counts.tags}、文件 $fileCount 个")
        counts
    }

    /** 只读取 manifest 并校验（不解压、不写库），返回确认弹窗所需摘要；整备份加密需先给密码。 */
    suspend fun readPreview(input: InputStream, password: String? = null): BackupPreview = withContext(Dispatchers.IO) {
        val manifest = try {
            ZipInputStream(BufferedInputStream(maybeDecryptFullArchive(input, password))).use { zip ->
                var entry = zip.nextEntry
                var parsed: BackupManifest? = null
                while (entry != null && parsed == null) {
                    if (entry.name == ENTRY_MANIFEST) {
                        parsed = parseManifest(zip.readBytes().decodeToString())
                    }
                    entry = zip.nextEntry
                }
                parsed ?: throw IllegalArgumentException("备份文件已损坏或无法读取")
            }
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "读取备份清单失败", e)
            throw IllegalArgumentException("备份文件已损坏或无法读取")
        }
        val target = accounts.current()
        validateForTarget(manifest, target)
        Log.d(TAG, "readPreview：账号 ${SafeLog.user(manifest.accountName)}、渠道 ${manifest.channel}、" +
            "schema v${manifest.schemaVersion} → 当前 v${databases.open(target).openHelper.writableDatabase.version}")
        BackupPreview(
            accountName = manifest.accountName!!,
            channel = channelDisplayName(manifest.channel!!),
            appVersion = manifest.appVersion!!,
            exportTime = manifest.exportTime!!,
            counts = manifest.counts!!,
            options = manifest.options.resolvedOrLegacy(),
            credentialsEncrypted = manifest.credentialsEncrypted == true,
            sameAccount = target.key == manifest.accountScopeKey,
            targetAccountName = target.username.ifBlank { LOCAL_ACCOUNT_NAME },
        )
    }

    /**
     * 整体恢复备份到当前账号：文件铺盖 → 数据库单事务覆盖 → 偏好/凭证回填。
     * 加密凭证在触碰任何目标数据前先解密验证——密码错误时目标原样不变。
     */
    suspend fun restore(input: InputStream, password: String? = null): RestoreResult = withContext(Dispatchers.IO) {
        val scope = accounts.current()
        val tempDir = File(context.cacheDir, "backup-restore-${UUID.randomUUID()}")
        check(tempDir.mkdirs()) { "无法创建恢复临时目录" }
        try {
            extractArchive(maybeDecryptFullArchive(input, password), tempDir)
            val manifestFile = File(tempDir, ENTRY_MANIFEST)
            if (!manifestFile.isFile) throw IllegalArgumentException("备份文件已损坏或无法读取")
            val manifest = parseManifest(manifestFile.readText())
            validateForTarget(manifest, scope)
            val options = manifest.options.resolvedOrLegacy()
            val encryptedCredentials = readEncryptedCredentials(tempDir, password)
            val archive = dumpArchiveDatabase(tempDir)
            val accountContext = AccountContext(context, scope)
            // 顺序：文件先铺（事务引用的路径可达）→ 数据库单事务（失败整体回滚）→ 偏好/凭证最后回填，
            // 使数据库失败时目标偏好与文件目录保持原状；未包含的分组目标侧原样保留
            if (options.contactsData == true) overlayFiles(tempDir, accountContext.filesDir)
            restoreDatabase(databases.open(scope), archive, manifest, scope, accountContext.filesDir, options)
            if (options.prefs == true) applyPrefs(tempDir, accountContext)
            applyCredentialEntries(accountContext, tempDir, options, encryptedCredentials)
            val counts = liveCounts(databases.open(scope).openHelper.writableDatabase)
            Log.d(TAG, "restore 完成（contactsData=${options.contactsData}、todos=${options.todos}、" +
                "prefs=${options.prefs}、credentials=${options.credentials}）：" +
                "联系人 ${counts.contacts}、名片夹 ${counts.collections}、" +
                "待办 ${counts.todos}、标签 ${counts.tags}")
            // 仅完整数据克隆（联系人数据+待办都在）恢复到同账号 remote 时建议立即核对云端
            RestoreResult(counts, syncRecommended = !scope.isLocal && scope.key == manifest.accountScopeKey && options.fullDataClone)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    /**
     * 快照规范化：临时文件恢复 WAL → 按选项删未选分组的表行（含 FTS 触发器自动清理）→
     * 关闭时 checkpoint → 返回自包含的 .db 字节。非完整数据克隆同时剥掉同步账本
     * （部分备份视为数据副本，避免恢复侧把整库当新建推上云端）。
     */
    private fun normalizeDatabaseSnapshot(dbBytes: ByteArray, walBytes: ByteArray?, options: BackupOptions): ByteArray {
        val temp = File(context.cacheDir, "backup-export-${UUID.randomUUID()}.db")
        try {
            temp.parentFile?.mkdirs()
            temp.writeBytes(dbBytes)
            walBytes?.let { File(temp.parentFile, temp.name + "-wal").writeBytes(it) }
            val raw = SQLiteDatabase.openDatabase(temp.path, null, SQLiteDatabase.OPEN_READWRITE)
            try {
                if (options.contactsData != true) {
                    deleteTables(raw, CONTACT_DATA_TABLES)
                }
                if (options.todos != true) {
                    deleteTables(raw, TODO_TABLES)
                }
                if (!options.resolvedOrLegacy().fullDataClone) {
                    raw.execSQL("DELETE FROM sync_state")
                } else {
                    raw.execSQL("DELETE FROM sync_state WHERE `key` LIKE ? OR `key` = ?",
                        arrayOf(LocalContactMetadata.SPECIES_PREFIX + "%", LocalContactMetadata.EDITOR_GENERATION))
                }
                // The archive contains SQLite file bytes. Compact to remove deleted local-only text from free pages.
                raw.execSQL("VACUUM")
            } finally {
                raw.close()
            }
            return temp.readBytes()
        } finally {
            File(temp.path + "-wal").delete()
            File(temp.path + "-shm").delete()
            temp.delete()
        }
    }

    private fun deleteTables(raw: SQLiteDatabase, tables: Set<String>) {
        TABLE_DELETE_ORDER.filter { it in tables }.forEach { table -> raw.execSQL("DELETE FROM $table") }
    }

    private fun writeCredentialPrefs(zip: ZipOutputStream, accountContext: Context, password: String?) {
        val collected = CREDENTIAL_PREFS.mapNotNull { name ->
            val values = EncryptedPrefs.open(accountContext, name).all
            if (values.isEmpty()) null else name to values
        }
        if (collected.isEmpty()) return
        if (password.isNullOrBlank()) {
            collected.forEach { (name, values) ->
                putEntry(zip, "$ENTRY_PREFS_DIR/$name.json", gson.toJson(values).toByteArray(Charsets.UTF_8))
                Log.d(TAG, "凭证明文随备份导出：$name ${values.size} 项（用户已确认）")
            }
        } else {
            val plain = gson.toJson(collected.toMap()).toByteArray(Charsets.UTF_8)
            putEntry(zip, ENTRY_CREDENTIALS_ENC, BackupCipher.encrypt(plain, password))
            Log.d(TAG, "凭证已加密随备份导出：${collected.size} 个文件")
        }
    }

    // ===== 导出 =====

    /** local 账号的 filesDir 就是应用根目录，必须剪掉 accounts/ 子树（其他账号数据不进备份）。 */
    private fun writeAccountFiles(zip: ZipOutputStream, root: File, isLocal: Boolean, onFile: () -> Unit) {
        root.walkTopDown()
            .onEnter { dir -> !(isLocal && dir.parentFile == root && dir.name == OTHER_ACCOUNTS_DIR) }
            .filter { it.isFile }
            .forEach { file ->
                putEntry(zip, ENTRY_FILE_PREFIX + file.relativeTo(root).invariantSeparatorsPath, file.readBytes())
                onFile()
            }
    }

    private fun writeAccountPrefs(zip: ZipOutputStream, accountContext: Context) {
        EXPORTED_PREFS.forEach { name ->
            val values = accountContext.getSharedPreferences(name, Context.MODE_PRIVATE).all
                .filterKeys { !isSecretPrefsKey(it) }
            if (values.isNotEmpty()) {
                putEntry(zip, "$ENTRY_PREFS_PREFIX$name.json", gson.toJson(values).toByteArray(Charsets.UTF_8))
            }
        }
    }

    // ===== 导入：解压与临时库 =====

    private fun extractArchive(input: InputStream, target: File) {
        ZipInputStream(BufferedInputStream(input)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val name = entry.name
                require(name.isNotBlank() && !name.startsWith("/") && !name.split('/').contains("..")) {
                    "备份文件包含非法路径"
                }
                val file = File(target, name)
                if (entry.isDirectory) {
                    file.mkdirs()
                } else {
                    file.parentFile?.mkdirs()
                    file.outputStream().use { output -> zip.copyTo(output) }
                }
                entry = zip.nextEntry
            }
        }
    }

    /**
     * 备份里的数据库经 databases 目录临时名打开：旧 schema 由 Room 迁移链升到当前版本，
     * 再 dump 全部恢复范围表。manifest 的 schemaVersion 只是预检，真实版本以打开结果为准。
     */
    private fun dumpArchiveDatabase(tempDir: File): ArchiveTables {
        val source = File(tempDir, ENTRY_DATABASE)
        if (!source.isFile) throw IllegalArgumentException("备份文件缺少数据库")
        val tempName = "$TEMP_DATABASE_PREFIX${UUID.randomUUID()}"
        val dbFile = context.getDatabasePath(tempName)
        dbFile.parentFile?.mkdirs()
        try {
            source.copyTo(dbFile, overwrite = true)
            File(tempDir, ENTRY_DATABASE_WAL).takeIf { it.isFile }
                ?.copyTo(File(dbFile.parentFile, "$tempName-wal"), overwrite = true)
            val tempDb = Room.databaseBuilder(context, AppDatabase::class.java, tempName)
                .addAppMigrations()
                .build()
            try {
                val sql = tempDb.openHelper.writableDatabase
                return ArchiveTables(
                    rows = TABLE_INSERT_ORDER.associateWith { sql.dumpRows(it) },
                    sequences = sql.dumpRows("sqlite_sequence"),
                )
            } finally {
                tempDb.close()
            }
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "备份数据库打开或迁移失败", e)
            throw IllegalArgumentException("备份文件与当前版本不兼容")
        } finally {
            context.deleteDatabase(tempName)
        }
    }

    // ===== 导入：文件与偏好 =====

    private fun overlayFiles(tempDir: File, targetRoot: File) {
        val filesDir = File(tempDir, ENTRY_FILES_DIR)
        if (!filesDir.isDirectory) return
        var count = 0
        filesDir.walkTopDown().filter { it.isFile }.forEach { source ->
            val target = File(targetRoot, source.relativeTo(filesDir).path)
            target.parentFile?.mkdirs()
            source.copyTo(target, overwrite = true)
            count++
        }
        Log.d(TAG, "文件铺盖恢复：$count 个")
    }

    private fun applyPrefs(tempDir: File, accountContext: Context) {
        applyPrefFiles(tempDir, accountContext, EXPORTED_PREFS, filterSecrets = true)
    }

    /** 凭证回填：明文值经目标设备 Keystore 重新加密，未勾选/未含凭证时目标密钥不动。 */
    private fun applyCredentials(tempDir: File, accountContext: Context) {
        applyPrefFiles(tempDir, accountContext, CREDENTIAL_PREFS, filterSecrets = false, encrypted = true)
    }

    /** 恢复侧凭证分发：加密条目优先（已预解密验证），否则回退明文条目。 */
    private fun applyCredentialEntries(
        accountContext: Context,
        tempDir: File,
        options: BackupOptions,
        encryptedCredentials: Map<String, Map<String, Any?>>?,
    ) {
        if (encryptedCredentials != null) {
            encryptedCredentials.forEach { (name, values) ->
                val editor = EncryptedPrefs.open(accountContext, name).edit()
                for ((key, value) in values) {
                    when (value) {
                        is String -> editor.putString(key, value)
                        is Boolean -> editor.putBoolean(key, value)
                        is Long -> editor.putLong(key, value)
                        is Double -> editor.putLong(key, value.toLong())
                        is Int -> editor.putInt(key, value)
                        is Float -> editor.putFloat(key, value)
                    }
                }
                editor.apply()
                Log.d(TAG, "加密凭证恢复：$name ${values.size} 项")
            }
        } else if (options.credentials == true) {
            applyCredentials(tempDir, accountContext)
        }
    }

    /**
     * 整备份加密的识别与解包：魔数头 -> 需要密码（缺失抛 [BackupPasswordRequiredException]，
     * 错误提示与数据零触碰）-> 解密为内存流；非加密归档原样续读（前缀拼接）。
     */
    private fun maybeDecryptFullArchive(input: InputStream, password: String?): InputStream {
        val magic = ENCRYPTED_ARCHIVE_MAGIC.toByteArray(Charsets.US_ASCII)
        val head = ByteArray(magic.size)
        var read = 0
        while (read < magic.size) {
            val n = input.read(head, read, magic.size - read)
            if (n < 0) break
            read += n
        }
        val prefix = head.copyOf(read)
        if (prefix.size != magic.size || !prefix.contentEquals(magic)) {
            return SequenceInputStream(ByteArrayInputStream(prefix), input)
        }
        if (password.isNullOrBlank()) throw BackupPasswordRequiredException()
        val plain = try {
            BackupCipher.decrypt(input.readBytes(), password)
        } catch (e: Exception) {
            Log.e(TAG, "整备份解密失败：密码不正确", e)
            throw IllegalArgumentException("密码不正确，未导入任何数据")
        }
        Log.d(TAG, "整备份已解密（${'$'}{plain.size} 字节）")
        return ByteArrayInputStream(plain)
    }

    /** 解密并校验加密凭证；任何失败都发生在恢复写入之前，抛出用户可读错误。 */
    private fun readEncryptedCredentials(tempDir: File, password: String?): Map<String, Map<String, Any?>>? {
        val encryptedFile = File(tempDir, ENTRY_CREDENTIALS_ENC)
        if (!encryptedFile.isFile) return null
        if (password.isNullOrBlank()) {
            throw IllegalArgumentException("该备份的 API 密钥已加密，请输入密码")
        }
        val plain = try {
            BackupCipher.decrypt(encryptedFile.readBytes(), password)
        } catch (e: Exception) {
            Log.e(TAG, "凭证解密失败：密码不正确", e)
            throw IllegalArgumentException("密码不正确，未导入任何数据")
        }
        val parsed = try {
            gson.fromJson<Map<String, Map<String, Any?>>>(
                plain.decodeToString(),
                object : TypeToken<Map<String, Map<String, Any?>>>() {}.type,
            )
        } catch (e: Exception) {
            Log.e(TAG, "解密后的凭证无法解析", e)
            throw IllegalArgumentException("备份文件已损坏或无法读取")
        }
        return parsed
    }

    private fun applyPrefFiles(
        tempDir: File,
        accountContext: Context,
        names: List<String>,
        filterSecrets: Boolean,
        encrypted: Boolean = false,
    ) {
        names.forEach { name ->
            val file = File(tempDir, "$ENTRY_PREFS_DIR/$name.json")
            if (!file.isFile) return@forEach
            val parsed = try {
                JsonParser.parseString(file.readText()).asJsonObject
            } catch (e: Exception) {
                Log.w(TAG, "偏好 $name 无法解析，跳过", e)
                return@forEach
            }
            val editor = (if (encrypted) {
                EncryptedPrefs.open(accountContext, name)
            } else {
                accountContext.getSharedPreferences(name, Context.MODE_PRIVATE)
            }).edit()
            for ((key, value) in parsed.entrySet()) {
                if (filterSecrets && isSecretPrefsKey(key)) continue
                applyEditorValue(editor, key, value)
            }
            editor.apply()
            Log.d(TAG, "偏好恢复：$name ${parsed.size()} 项")
        }
    }

    private fun applyEditorValue(editor: SharedPreferences.Editor, key: String, value: JsonElement) {
        when {
            value.isJsonNull -> editor.remove(key)
            value.isJsonArray -> editor.putStringSet(
                key, value.asJsonArray.mapNotNull { it.takeIf { e -> !e.isJsonNull }?.asString }.toSet())
            value.asJsonPrimitive.isBoolean -> editor.putBoolean(key, value.asBoolean)
            value.asJsonPrimitive.isString -> editor.putString(key, value.asString)
            else -> {
                val number = value.asJsonPrimitive.asBigDecimal
                if (number.stripTrailingZeros().scale() <= 0) editor.putLong(key, number.longValueExact())
                else editor.putFloat(key, number.toFloat())
            }
        }
    }

    // ===== 导入：数据库还原 =====

    /**
     * 锁序与 workspaceTransaction（联系人→名片→合集→待办仓库写锁）一致后进入单事务：
     * 仓库层读改写不会被恢复整体覆盖，也不会用旧快照写回。FTS 表由触发器自动维护。
     * 只覆盖备份所含分组的表；未包含的分组目标侧原样保留。
     */
    private suspend fun restoreDatabase(
        db: AppDatabase,
        archive: ArchiveTables,
        manifest: BackupManifest,
        scope: AccountScope,
        targetRoot: File,
        options: BackupOptions,
    ) {
        val rewrite = pathRewriter(manifest, targetRoot)
        val sameAccount = scope.key == manifest.accountScopeKey
        val selected = buildSet {
            if (options.contactsData == true) addAll(CONTACT_DATA_TABLES)
            if (options.todos == true) addAll(TODO_TABLES)
            // 同步账本只随数据组一起参与：完整数据克隆恢复到同账号时原样还原；
            // 部分数据备份视为数据副本（清空账本）；纯设置备份完全不动目标账本
            if (options.contactsData == true || options.todos == true) add("sync_state")
        }
        val restoreSyncState = sameAccount && options.resolvedOrLegacy().fullDataClone
        workspaceTransaction(db) {
            val sql = db.openHelper.writableDatabase
            val retainedSpecies = if (sameAccount && options.contactsData == true) {
                matchingLocalSpecies(sql, archive.rows["contacts"].orEmpty())
            } else emptyList()
            TABLE_DELETE_ORDER.filter { it in selected }.forEach { table ->
                if (table == "sync_state" && options.contactsData != true) {
                    sql.execSQL("DELETE FROM sync_state WHERE `key` NOT LIKE ? AND `key` != ?",
                        arrayOf(LocalContactMetadata.SPECIES_PREFIX + "%", LocalContactMetadata.EDITOR_GENERATION))
                } else {
                    sql.execSQL("DELETE FROM $table")
                }
            }
            TABLE_INSERT_ORDER.filter { it in selected }.forEach { table ->
                if (table == "sync_state" && !restoreSyncState) {
                    Log.d(TAG, "跨账号或部分备份恢复：同步账本不恢复，保持清空")
                    return@forEach
                }
                val pathColumns = PATH_COLUMNS[table].orEmpty()
                archive.rows[table].orEmpty().forEach rowLoop@{ row ->
                    pathColumns.forEach { column -> rewritePathColumn(row, column, rewrite) }
                    if (table == "sync_state") {
                        val key = row.get("key")?.asString.orEmpty()
                        if (key.startsWith(LocalContactMetadata.SPECIES_PREFIX) ||
                            key == LocalContactMetadata.EDITOR_GENERATION) return@rowLoop
                        rewriteSyncStateRow(row, targetRoot, rewrite)
                    }
                    sql.insertRow(table, row)
                }
            }
            if (options.contactsData == true) {
                val metadata = db.syncStateDao()
                retainedSpecies.forEach { metadata.put(it) }
                metadata.put(SyncStateEntity(LocalContactMetadata.EDITOR_GENERATION, UUID.randomUUID().toString()))
                Log.d(TAG, "联系人备份已替换，旧草稿失效，保留本机种族=${retainedSpecies.size}")
            }
            restoreSequences(sql, archive.sequences, selected)
        }
    }

    private fun matchingLocalSpecies(sql: SupportSQLiteDatabase, archivedContacts: List<JsonObject>): List<SyncStateEntity> {
        val archivedById = archivedContacts.associateBy { it.get("id").asLong }
        return sql.query(
            "SELECT c.id, c.createTime, s.`key`, s.value FROM contacts c " +
                "JOIN sync_state s ON s.`key` = ? || c.id",
            arrayOf(LocalContactMetadata.SPECIES_PREFIX),
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val archived = archivedById[cursor.getLong(0)] ?: continue
                    val createdAt = cursor.getLong(1)
                    // Import never reads species from the archive. Only reattach a live value to a positively matched row.
                    if (createdAt > 0 && archived.get("createTime").asLong == createdAt) {
                        add(SyncStateEntity(cursor.getString(2), cursor.getString(3)))
                    }
                }
            }
        }
    }

    private fun restoreSequences(sql: SupportSQLiteDatabase, sequences: List<JsonObject>, selected: Set<String>) {
        for (table in AUTOINCREMENT_TABLES.filter { it in selected }) {
            val archived = sequences.firstOrNull { it.get("name")?.takeIf { v -> !v.isJsonNull }?.asString == table }
                ?.get("seq")?.takeIf { it !is JsonNull }?.asLong ?: 0L
            val maxId = sql.query("SELECT COALESCE(MAX(id), 0) FROM $table").use {
                it.moveToFirst(); it.getLong(0)
            }
            val current = sql.query("SELECT seq FROM sqlite_sequence WHERE name = ?", arrayOf(table)).use {
                if (it.moveToFirst()) it.getLong(0) else 0L
            }
            val next = maxOf(maxOf(archived, maxId), current)
            if (next > current) {
                // sqlite_sequence 无唯一键，OR REPLACE 只会追加；先删后插
                sql.execSQL("DELETE FROM sqlite_sequence WHERE name = ?", arrayOf<Any>(table))
                sql.execSQL("INSERT INTO sqlite_sequence(name, seq) VALUES(?, ?)", arrayOf<Any>(table, next))
            }
        }
    }

    /** 目标账号目录可能因符号链接与备份记录的规范路径形态不同，双形态前缀替换后落点一致。 */
    private fun pathRewriter(manifest: BackupManifest, targetRoot: File): (String) -> String {
        val sourceRoot = File(manifest.sourceRoot!!).path
        return { value ->
            val canonical = File(value).canonicalFile
            when {
                canonical.path == sourceRoot -> targetRoot.path
                canonical.path.startsWith(sourceRoot + File.separator) ->
                    File(targetRoot, canonical.path.substring(sourceRoot.length + 1)).path
                else -> {
                    Log.w(TAG, "路径不在备份账号目录下，保持原样：$value")
                    value
                }
            }
        }
    }

    private fun rewritePathColumn(row: JsonObject, column: String, rewrite: (String) -> String) {
        val value = row.get(column)?.takeIf { !it.isJsonNull }?.asString ?: return
        val rewritten = rewrite(value)
        if (rewritten != value) row.addProperty(column, rewritten)
    }

    /** sync_state 的 filesRoot 与 assetPath 前缀键存绝对路径，恢复时重写到目标账号目录。 */
    private fun rewriteSyncStateRow(row: JsonObject, targetRoot: File, rewrite: (String) -> String) {
        val key = row.get("key")?.takeIf { !it.isJsonNull }?.asString ?: return
        when {
            key == "space/filesRoot" -> row.addProperty("value", targetRoot.path)
            key.startsWith("assetPath/") -> rewritePathColumn(row, "value", rewrite)
        }
    }

    // ===== 通用 =====

    private fun validateForTarget(manifest: BackupManifest, target: AccountScope) {
        val currentVersion = databases.open(target).openHelper.writableDatabase.version
        require(manifest.schemaVersion!! <= currentVersion) { "备份来自更新版本的 Badger，请先升级本应用" }
        if (!target.isLocal) {
            require(target.key == manifest.accountScopeKey) { "备份来自其他账号，无法导入已登录账号" }
        }
    }

    private fun liveCounts(sql: SupportSQLiteDatabase) = BackupCounts(
        contacts = sql.query("SELECT COUNT(*) FROM contacts WHERE id != -1").use { it.moveToFirst(); it.getInt(0) },
        collections = sql.query("SELECT COUNT(*) FROM card_collections").use { it.moveToFirst(); it.getInt(0) },
        todos = sql.query("SELECT COUNT(*) FROM todos").use { it.moveToFirst(); it.getInt(0) },
        tags = sql.query("SELECT COUNT(*) FROM tags").use { it.moveToFirst(); it.getInt(0) },
    )

    private fun putEntry(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    /** 与 data/sync 的 rows 同构，但恢复范围含 sync_state/todo_sort，因此独立实现。 */
    private fun SupportSQLiteDatabase.dumpRows(table: String): List<JsonObject> =
        query("SELECT * FROM $table").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(JsonObject().apply {
                        cursor.columnNames.forEachIndexed { index, name ->
                            when (cursor.getType(index)) {
                                Cursor.FIELD_TYPE_NULL -> add(name, JsonNull.INSTANCE)
                                Cursor.FIELD_TYPE_INTEGER -> addProperty(name, cursor.getLong(index))
                                Cursor.FIELD_TYPE_FLOAT -> addProperty(name, cursor.getDouble(index))
                                Cursor.FIELD_TYPE_STRING -> addProperty(name, cursor.getString(index))
                                else -> error("备份不支持的字段类型：$table.$name")
                            }
                        }
                    })
                }
            }
        }

    /** ABORT 传导真实失败；显式主键行（含 contacts.id=-1）直接整行插入。 */
    private fun SupportSQLiteDatabase.insertRow(table: String, row: JsonObject) {
        val values = ContentValues()
        for (key in row.keySet()) {
            val value = row[key]!!
            when {
                value.isJsonNull -> values.putNull(key)
                value.asJsonPrimitive.isString -> values.put(key, value.asString)
                value.asJsonPrimitive.isBoolean -> values.put(key, if (value.asBoolean) 1L else 0L)
                value.asJsonPrimitive.asBigDecimal.stripTrailingZeros().scale() <= 0 ->
                    values.put(key, value.asJsonPrimitive.asBigDecimal.longValueExact())
                else -> values.put(key, value.asJsonPrimitive.asDouble)
            }
        }
        insert(table, SQLiteDatabase.CONFLICT_ABORT, values)
    }

    private class ArchiveTables(
        val rows: Map<String, List<JsonObject>>,
        val sequences: List<JsonObject>,
    )

    companion object {
        private const val TAG = "LocalBackupManagerTester"
        private const val LOCAL_ACCOUNT_NAME = "本地用户"
        private const val TEMP_DATABASE_PREFIX = "badger_backup_restore_"
    }
}
