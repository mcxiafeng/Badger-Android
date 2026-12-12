package top.mcxiafeng.badger.data.repository

import top.mcxiafeng.badger.data.QqImportCommitResult
import top.mcxiafeng.badger.data.QqImportDraft
import top.mcxiafeng.badger.data.QqImportException
import top.mcxiafeng.badger.data.QqImportOptions
import top.mcxiafeng.badger.data.QqImportPlan
import top.mcxiafeng.badger.data.QqImportTargetPage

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
}
