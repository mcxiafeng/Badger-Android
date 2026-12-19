package top.mcxiafeng.badger.data.repository

import top.mcxiafeng.badger.data.QqImportCommitResult
import top.mcxiafeng.badger.data.QqImportDraft
import top.mcxiafeng.badger.data.QqImportException
import top.mcxiafeng.badger.data.QqImportManageException
import top.mcxiafeng.badger.data.QqImportOptions
import top.mcxiafeng.badger.data.QqImportPlan
import top.mcxiafeng.badger.data.QqImportTargetPage
import top.mcxiafeng.badger.data.QqOptionsUpdate

/** 固定于当前 ViewModel 的账户空间。读取失败抛 [QqImportException]，协程取消直接透传。 */
interface QqImportRepository {
    suspend fun options(): QqImportOptions

    /** 仅供未匹配的已选好友使用。正 ID 联系人按 ID 去重，已占用项附带禁用原因。 */
    suspend fun targets(
        draft: QqImportDraft,
        uin: Long,
        query: String = "",
        offset: Int = 0,
    ): QqImportTargetPage

    /** 冻结草稿及本次选择涉及的匹配和归属，不写入数据库。 */
    suspend fun preview(draft: QqImportDraft): QqImportPlan

    /** 只接收本仓储签发的当前计划。锁和事务内重读并复算，变化则整批不写，失败整批回滚。 */
    suspend fun commit(plan: QqImportPlan): QqImportCommitResult

    // ========== 归属面板的名片夹/标签管理 ==========
    // 名称在仓储内 trim；新建名片夹同名时直接再建一个（靠描述消歧），新建标签同名时复用已有项。

    /** 新建名片夹并返回刷新后的选项与新建 ID（供面板自动选中）。 */
    suspend fun createCollection(name: String): QqOptionsUpdate

    /** 重命名名片夹，不存在时抛 [QqImportManageException]。 */
    suspend fun renameCollection(id: Long, name: String): QqImportOptions

    /** 删除名片夹（成员关系级联清理，联系人保留），不存在时抛 [QqImportManageException]。 */
    suspend fun deleteCollection(id: Long): QqImportOptions

    /** 新建标签（同名复用已有项）并返回刷新后的选项与 ID（供面板自动勾选）。 */
    suspend fun createTag(name: String): QqOptionsUpdate

    /** 重命名标签，重名或不存在时抛 [QqImportManageException]。 */
    suspend fun renameTag(id: Long, name: String): QqImportOptions

    /** 删除标签（联系人上的引用级联清理），不存在时抛 [QqImportManageException]。 */
    suspend fun deleteTag(id: Long): QqImportOptions
}
