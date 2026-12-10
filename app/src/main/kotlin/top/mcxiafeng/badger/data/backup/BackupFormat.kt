package top.mcxiafeng.badger.data.backup

import androidx.compose.runtime.Immutable
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.annotations.SerializedName

/**
 * 本机全量备份格式（`.badgerbackup`，ZIP 容器）。
 *
 * 备份范围 = 当前账号的 Room 数据库（14 张业务表 + 同步账本 + 待办排序 + 自增序列）
 * + 账号文件树（头像、名片背景、资产引用）+ 账号明文业务偏好。
 * 不迁移：Tink 加密偏好（密钥不可跨包迁移）、设备级偏好（外观等）。
 * FTS 表由 Room 触发器在写入时自动维护，不随备份走。
 */
internal const val BACKUP_FORMAT_ID = "badger-local-backup"
internal const val BACKUP_FORMAT_VERSION = 2

internal const val BACKUP_FILE_EXTENSION = ".badgerbackup"
internal const val BACKUP_MIME_TYPE = "application/zip"

internal const val ENTRY_MANIFEST = "manifest.json"
internal const val ENTRY_DATABASE = "database.db"
internal const val ENTRY_DATABASE_WAL = "database.db-wal"

internal const val ENTRY_FILES_DIR = "files"
internal const val ENTRY_FILE_PREFIX = "$ENTRY_FILES_DIR/"
internal const val ENTRY_PREFS_DIR = "prefs"
internal const val ENTRY_PREFS_PREFIX = "$ENTRY_PREFS_DIR/"
/** 勾选密钥并设置密码时，全部凭证加密后的单一条目（明文条目不再出现）。 */
internal const val ENTRY_CREDENTIALS_ENC = "prefs/credentials.enc"

/** 整备份加密容器的魔数前缀；普通备份是 ZIP（PK 头），二者不冲突。 */
internal const val ENCRYPTED_ARCHIVE_MAGIC = "BADGERENC1"

/** 导出加密范围：不加密 / 仅加密 API 密钥 / 加密整个备份。 */
enum class BackupEncryptionScope { NONE, CREDENTIALS, FULL }

/** 整备份已加密、需要先输入密码才能读取的信号；导入流程据此弹出密码框。 */
class BackupPasswordRequiredException : IllegalArgumentException("该备份已加密，请输入密码")

/** local 账号的 filesDir 就是应用根目录，其他账号数据住在 accounts/ 下，导出时必须剪掉该子树。 */
internal const val OTHER_ACCOUNTS_DIR = "accounts"

/** 插入顺序：父表在前，满足即时外键校验；删除顺序为其逆序（子表先删）。 */
internal val TABLE_INSERT_ORDER = listOf(
    "contact_fields", "custom_fields", "contacts", "card_collections", "tags",
    "user_profile", "todo_types", "todo_sort",
    "contact_field_values", "contact_platforms", "contact_tag", "scan_results",
    "todos", "contact_views", "search_history", "sync_state",
)
internal val TABLE_DELETE_ORDER = TABLE_INSERT_ORDER.asReversed()

/** schema 8 共 9 张 AUTOINCREMENT 表；恢复后需核对 sqlite_sequence，防止已删高 id 被复用。 */
internal val AUTOINCREMENT_TABLES = setOf(
    "contacts", "contact_fields", "custom_fields", "contact_field_values",
    "card_collections", "scan_results", "contact_platforms", "tags", "search_history",
)

/** 表 → 存本地绝对路径的列；恢复时按账号目录前缀重写。 */
internal val PATH_COLUMNS = mapOf(
    "contacts" to listOf("avatarPath"),
    "user_profile" to listOf("avatarPath", "cardImagePath"),
    "card_collections" to listOf("backgroundImagePath"),
)

/** 随账号走、可安全导出的明文业务偏好；两个 *_credentials（Tink 加密）按用户选择导出。 */
internal val EXPORTED_PREFS = listOf("ai_ocr_config", "short_link_settings", "social_prefs")

/** 加密偏好（API 密钥）：仅在用户勾选「API 密钥」时解密导出、随备份明文保存。 */
internal val CREDENTIAL_PREFS = listOf("ai_ocr_credentials", "short_link_credentials")

/** 联系人与名片数据组：含头像/背景等账号文件树的引用。搜索建议数据（最近查看/搜索历史）随本组走。 */
internal val CONTACT_DATA_TABLES = setOf(
    "contacts", "contact_fields", "custom_fields", "contact_field_values",
    "contact_platforms", "card_collections", "scan_results", "user_profile", "tags", "contact_tag",
    "contact_views", "search_history",
)

/** 待办组。 */
internal val TODO_TABLES = setOf("todos", "todo_types", "todo_sort")

private val SECRET_KEY_HINTS = listOf("api_key", "apikey", "password", "token", "secret")

/** 「应用设置」组的键过滤仍然生效（该组永不携带密钥）；凭证文件只在用户勾选后整体导出。 */
internal fun isSecretPrefsKey(key: String): Boolean =
    SECRET_KEY_HINTS.any { key.lowercase().contains(it) }

/** 渠道 build variant 名 → 产品名（foxfire → Foxfire）。 */
internal fun channelDisplayName(channel: String): String =
    channel.replaceFirstChar { it.uppercase() }

/**
 * 用户选择的导出内容分组。v1 备份无此字段，读取时按全量数据+设置、不含密钥解析。
 */
data class BackupOptions(
    @SerializedName("contactsData") val contactsData: Boolean? = null,
    @SerializedName("todos") val todos: Boolean? = null,
    @SerializedName("prefs") val prefs: Boolean? = null,
    @SerializedName("credentials") val credentials: Boolean? = null,
) {


    /** 数据分组全选才视为同账号完整克隆（携带同步账本）。 */
    val fullDataClone: Boolean get() = contactsData == true && todos == true

    companion object {
        private val LEGACY = BackupOptions(contactsData = true, todos = true, prefs = true, credentials = false)
        fun allExceptCredentials() = LEGACY
    }
}

/** v1 备份无 options（null）等价于除密钥外全选；字段不全时按同规则兜底。 */
fun BackupOptions?.resolvedOrLegacy(): BackupOptions =
    if (this != null && contactsData != null && todos != null && prefs != null && credentials != null) this
    else BackupOptions.allExceptCredentials()

/**
 * 备份清单。全部字段可空，[validated] 在解析后逐项校验并给出用户可读的失败原因。
 */
data class BackupManifest(
    @SerializedName("format") val format: String? = null,
    @SerializedName("formatVersion") val formatVersion: Int? = null,
    @SerializedName("schemaVersion") val schemaVersion: Int? = null,
    @SerializedName("appVersion") val appVersion: String? = null,
    @SerializedName("channel") val channel: String? = null,
    @SerializedName("accountScopeKey") val accountScopeKey: String? = null,
    @SerializedName("accountName") val accountName: String? = null,
    @SerializedName("isLocal") val isLocal: Boolean? = null,
    @SerializedName("exportTime") val exportTime: Long? = null,
    @SerializedName("sourceRoot") val sourceRoot: String? = null,
    @SerializedName("counts") val counts: BackupCounts? = null,
    @SerializedName("options") val options: BackupOptions? = null,
    /** v2：勾选密钥导出时必填——true=凭证已加密（credentials.enc），false=明文凭证条目。 */
    @SerializedName("credentialsEncrypted") val credentialsEncrypted: Boolean? = null,
)

data class BackupCounts(
    @SerializedName("contacts") val contacts: Int? = null,
    @SerializedName("collections") val collections: Int? = null,
    @SerializedName("todos") val todos: Int? = null,
    @SerializedName("tags") val tags: Int? = null,
)

/** 导入确认弹窗所需的真实清单摘要（全部来自解析出的 manifest，禁止 UI 层兜底）。 */
@Immutable
data class BackupPreview(
    val accountName: String,
    val channel: String,
    val appVersion: String,
    val exportTime: Long,
    val counts: BackupCounts,
    /** 备份实际包含的内容分组（v1 备份按除密钥外全选解析）。 */
    val options: BackupOptions,
    /** 所含凭证是否加密（需密码才能恢复）。 */
    val credentialsEncrypted: Boolean,
    /** 备份账号与当前账号是否同一 scope（remote 同 key 才算同账号）。 */
    val sameAccount: Boolean,
    val targetAccountName: String,
)

@Immutable
data class RestoreResult(
    val counts: BackupCounts,
    /** remote 账号且 scope 一致时建议恢复后立即向云端核对一次。 */
    val syncRecommended: Boolean,
)

internal fun parseManifest(json: String): BackupManifest {
    val manifest = BACKUP_GSON.fromJson(json, BackupManifest::class.java)
    return manifest.validated()
}

internal fun BackupManifest.validated(): BackupManifest = apply {
    require(format == BACKUP_FORMAT_ID) { "不是 Badger 备份文件" }
    require(formatVersion in 1..BACKUP_FORMAT_VERSION) { "不支持的备份格式版本：$formatVersion" }
    requireNotNull(schemaVersion) { "备份缺少数据库版本信息" }
    requireNotNull(appVersion) { "备份缺少应用版本信息" }
    requireNotNull(channel) { "备份缺少来源渠道信息" }
    requireNotNull(accountScopeKey) { "备份缺少账号标识" }
    requireNotNull(accountName) { "备份缺少账号名" }
    requireNotNull(isLocal) { "备份缺少账号类型" }
    requireNotNull(exportTime) { "备份缺少导出时间" }
    requireNotNull(sourceRoot) { "备份缺少源目录信息" }
    requireNotNull(counts?.contacts) { "备份缺少联系人数量" }
    requireNotNull(counts.collections) { "备份缺少名片夹数量" }
    requireNotNull(counts.todos) { "备份缺少待办数量" }
    requireNotNull(counts.tags) { "备份缺少标签数量" }
    // v2 起必须显式携带分组选项；v1 按除密钥外全选解析（options 为 null）
    if (formatVersion == BACKUP_FORMAT_VERSION) {
        requireNotNull(options?.contactsData) { "备份缺少内容选项信息" }
        requireNotNull(options.todos) { "备份缺少待办选项信息" }
        requireNotNull(options.prefs) { "备份缺少设置选项信息" }
        requireNotNull(options.credentials) { "备份缺少密钥选项信息" }
        if (options.credentials == true) {
            requireNotNull(credentialsEncrypted) { "备份缺少密钥加密信息" }
        }
    }
}

private val BACKUP_GSON: Gson = GsonBuilder().create()
