package top.mcxiafeng.badger.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 单条待办。待办属于私有上下文，但通过协议 todo 根参与云同步（策略 A03 能力握手），
 * 因此与联系人一样按账号空间存放在各自的 Room 数据库中，远程变更可在同步事务内原子应用。
 *
 * [id] 是本机稳定主键（导入文件沿用原 UUID 字符串）；[remoteId] 是云端根 UUID，
 * 由同步账本负责双向映射，不参与本机业务逻辑。
 */
@Entity(tableName = "todos")
data class TodoEntity(
    @PrimaryKey
    val id: String,
    val title: String,
    val note: String,
    /** ISO 本地日期，空串表示未选日期。 */
    val date: String,
    val place: String,
    val time: String,
    val completed: Boolean,
    val createdAt: Long,
    val reminderDaysBefore: Long?,
    /** ISO 本地钟点，与 [reminderDaysBefore] 同时为空表示无提醒。 */
    val reminderTime: String?,
    val typeId: String,
    val updatedAt: Long?,
    /** 关联联系人本机 ID 的 JSON 数组（含 MY_CONTACT_ID）；空数组表示无关联。 */
    val contactIds: String,
)

/** 自定义待办类型；七种预设不入库。 */
@Entity(tableName = "todo_types")
data class TodoTypeEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    /** 无符号 ARGB Long。 */
    val color: Long,
    val createTime: Long,
)

/** 待办列表的排序方式与手动顺序，属于设备/空间偏好，不进同步协议。 */
@Entity(tableName = "todo_sort")
data class TodoSortEntity(
    @PrimaryKey
    val id: Int = 1,
    val mode: String,
    val manualOrder: String,
)
