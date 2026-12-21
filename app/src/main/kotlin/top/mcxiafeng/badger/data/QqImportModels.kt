package top.mcxiafeng.badger.data

/** 仅来自文件明确提供的分组。无分组的好友保留 null，不创建来源分组。 */
data class QqSourceGroup(val key: String, val name: String)

/** 重复和无效按记录数统计，资料冲突按被整体排除的号码数统计。 */
data class QqSourceReport(
    val duplicateRows: Int = 0,
    val conflictingUins: Int = 0,
    val invalidRows: Int = 0,
    /** 仅 QQ 邮箱响应统计成功匹配的非空分组和无法确定原分组的好友。 */
    val mailGroupCount: Int? = null,
    val ungroupedFriends: Int = 0,
)

/** 一次选取产生一个新批次。entries 按来源顺序排列，号码唯一且为正。 */
data class QqSourceBatch(
    val scopeKey: String,
    val batchId: String,
    val fileName: String,
    val entries: List<QAuxvFriendEntry>,
    val report: QqSourceReport = QqSourceReport(),
)

/** MAIL_* 仅用于在线登录 QQ 邮箱：拉取失败、邮箱未返回好友列表、登录结果未及时使用。 */
enum class QqImportFileError {
    UNREADABLE, TOO_LARGE, INVALID_FORMAT, MAIL_LIST_UNAVAILABLE, MAIL_FETCH_FAILED, MAIL_SESSION_EXPIRED, SCOPE_CHANGED,
}

class QqImportFileException(val reason: QqImportFileError) : Exception(reason.name)

/** QQ 邮箱会话凭据：ptlogin 登录链产出、通讯录拉取消费，只在内存中一次性传递。toString 不输出凭据值。 */
class QqMailCredentials(val scopeKey: String, val cookie: String, val sid: String) {
    override fun toString() = "QqMailCredentials(scopeKey=${scopeKey.length}字符, cookie=${cookie.length}字符)"
}

data class QqImportOptions(val collections: List<CardCollection>, val tags: List<Tag>)

/** 归属面板新建/重命名/删除后的刷新结果；createdId 供面板自动勾选新建项。 */
data class QqOptionsUpdate(val options: QqImportOptions, val createdId: Long)

/** 面板管理操作失败，消息直接展示给用户（如重名），不携带文件内容或账号。 */
class QqImportManageException(val messageText: String) : Exception(messageText)

/** null 和空集表示本次不追加，绝不删除联系人原来的归属。 */
data class QqImportAssignment(
    val collectionId: Long? = null,
    val tagIds: Set<Long> = emptySet(),
)

/**
 * 每次更改选择、归属、关联或跳过都递增 revision。assignments 的 null 键仅作用于无组成员。
 * links 为来源号码到联系人 ID 的手动关联。未选或主动跳过的号码不占用目标。
 */
data class QqImportDraft(
    val source: QqSourceBatch,
    val revision: Long = 0L,
    val selectedUins: Set<Long> = emptySet(),
    val assignments: Map<String?, QqImportAssignment> = emptyMap(),
    val links: Map<Long, Long> = emptyMap(),
    val skippedUins: Set<Long> = emptySet(),
)

enum class QqTargetBlock { HAS_QQ, RESERVED }

/** 仅暴露本地头像与一条用于辨认联系人的平台摘要。block 仅用于手动关联选择器。 */
data class QqImportTarget(
    val contactId: Long,
    val name: String,
    val avatarPath: String? = null,
    val platformName: String? = null,
    val platformValue: String? = null,
    val block: QqTargetBlock? = null,
)

data class QqImportTargetPage(val items: List<QqImportTarget>, val nextOffset: Int?)

enum class QqImportAction { CREATE, UPDATE, SKIP }

enum class QqImportSkipReason { USER, UNCHANGED, SELF, AMBIGUOUS, TARGET_UNAVAILABLE }

/** 只列出将实际写入的差异。target 是写入前的联系人，linked 仅表示用户手动关联。
 *  addedNickname 与 addedAvatarUrl 只在新建联系人时产生：昵称备注优先、回退昵称并剔除等于号码的值；头像直接拼接统一接口。 */
data class QqImportRow(
    val entry: QAuxvFriendEntry,
    val action: QqImportAction,
    val target: QqImportTarget? = null,
    val linked: Boolean = false,
    val skipReason: QqImportSkipReason? = null,
    val addedQq: Boolean = false,
    val addedNickname: String? = null,
    val addedAvatarUrl: String? = null,
    val addedCollection: CardCollection? = null,
    val addedTags: List<Tag> = emptyList(),
)

/** selected、skipped 按来源好友计数，created、updated 分别按不同的联系人计数。 */
data class QqImportCounts(val selected: Int, val created: Int, val updated: Int, val skipped: Int)

/** 只读预览。仓储私有实现持有草稿快照、完整匹配集合、目标和归属基线。 */
interface QqImportPlan {
    val scopeKey: String
    val batchId: String
    val revision: Long
    val rows: List<QqImportRow>
    val counts: QqImportCounts
}

/** 只有写入成功的行携带可导航的真实正 ID。跳过行的 contactId 始终为 null。 */
data class QqImportResultRow(
    val row: QqImportRow,
    val contactId: Long?,
)

data class QqImportReceipt(
    val scopeKey: String,
    val batchId: String,
    val rows: List<QqImportResultRow>,
    val counts: QqImportCounts,
    val selectionVersion: Long = 0L,
)

enum class QqImportError { SCOPE_CHANGED, INVALID_DRAFT, ASSIGNMENT_UNAVAILABLE, READ_FAILED, WRITE_FAILED, ALREADY_COMMITTED }

class QqImportException(val reason: QqImportError) : Exception(reason.name)

sealed interface QqImportCommitResult {
    data class Saved(val receipt: QqImportReceipt) : QqImportCommitResult
    data object ReviewRequired : QqImportCommitResult
    data class Failed(val reason: QqImportError) : QqImportCommitResult
}
