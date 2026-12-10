package top.mcxiafeng.badger.data.repository

import kotlinx.coroutines.flow.Flow
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.SearchHistory

/**
 * 搜索建议数据仓库（v8 schema）。
 *
 * 统一供给搜索建议面板四类数据：
 * 搜索历史（按场景）、最近查看的联系人、最近添加的联系人、输入时实时匹配。
 * 建议数据均为本地辅助索引性质，不参与云端同步。
 */
interface SearchSuggestionRepository {

    /** 按场景观察最近搜索关键词，时间倒序 */
    fun observeHistory(scope: String): Flow<List<SearchHistory>>

    /** 记录一次搜索提交；空白关键词忽略，同关键词重复搜索刷新时间 */
    suspend fun recordQuery(scope: String, keyword: String)

    /** 删除单条搜索历史 */
    suspend fun deleteHistory(id: Long)

    /** 清空某场景全部搜索历史 */
    suspend fun clearHistory(scope: String)

    /** 观察最近查看的联系人（进入详情页时记录），时间倒序 */
    fun observeRecentViewed(limit: Int): Flow<List<Contact>>

    /** 观察最近添加的联系人，createTime 倒序 */
    fun observeRecentAdded(limit: Int): Flow<List<Contact>>

    /**
     * 输入时实时匹配联系人；命中语义与主搜索一致（姓名前缀 + 字段、平台、标签的 FTS4 索引）。
     * 一次性查询：建议面板按每次输入重新触发，不维持长连接观察。
     */
    suspend fun instantMatches(query: String, limit: Int): List<Contact>

    /**
     * 标记联系人被查看（进入详情页时调用）。
     * 60 秒内重复标记自动跳过，避免来回进出详情页高频写库。
     */
    suspend fun markContactViewed(contactId: Long)

    companion object {
        /** 查看标记去抖窗口（毫秒）：窗口内重复标记跳过 */
        const val VIEW_MARK_DEDUPE_MS = 60_000L
    }
}
