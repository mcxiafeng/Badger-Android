package top.mcxiafeng.badger.data.repository

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactDao
import top.mcxiafeng.badger.data.PersonContactQueries
import top.mcxiafeng.badger.data.ContactView
import top.mcxiafeng.badger.data.ContactViewDao
import top.mcxiafeng.badger.data.SearchHistory
import top.mcxiafeng.badger.data.SearchHistoryDao
import top.mcxiafeng.badger.data.repository.SearchSuggestionRepository.Companion.VIEW_MARK_DEDUPE_MS
import javax.inject.Inject

/**
 * 搜索建议仓库实现。
 *
 * - 历史记录 (scope, keyword) 唯一 + REPLACE：重搜刷新时间，无需先查再删。
 * - 实时匹配与联系人分页复用 [PersonContactQueries] 的全文索引和匹配规则。
 * - 查看标记用「读旧值 + 时间窗判断」去抖，无进程内状态，进程重建后依然生效。
 */
class SearchSuggestionRepositoryImpl @Inject constructor(
    private val searchHistoryDao: SearchHistoryDao,
    private val contactViewDao: ContactViewDao,
    private val contactDao: ContactDao,
) : SearchSuggestionRepository {

    override fun observeHistory(scope: String): Flow<List<SearchHistory>> =
        searchHistoryDao.observeByScope(scope, HISTORY_STORE_LIMIT)

    override suspend fun recordQuery(scope: String, keyword: String) {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return
        withContext(Dispatchers.IO) {
            searchHistoryDao.record(SearchHistory(scope = scope, keyword = trimmed), HISTORY_STORE_LIMIT)
            Log.d("SearchSuggestionTester", "Recorded search history; scope=$scope, length=${trimmed.length}")
        }
    }

    override suspend fun deleteHistory(id: Long) {
        withContext(Dispatchers.IO) {
            searchHistoryDao.deleteById(id)
            Log.d("SearchSuggestionTester", "Deleted search history entry; id=$id")
        }
    }

    override suspend fun clearHistory(scope: String) {
        withContext(Dispatchers.IO) {
            searchHistoryDao.clearScope(scope)
            Log.d("SearchSuggestionTester", "Cleared search history; scope=$scope")
        }
    }

    override fun observeRecentViewed(limit: Int): Flow<List<Contact>> =
        contactViewDao.observeRecentViewed(limit)

    override fun observeRecentAdded(limit: Int): Flow<List<Contact>> =
        contactDao.recentAddedContacts(limit)

    override suspend fun instantMatches(query: String, limit: Int): List<Contact> =
        withContext(Dispatchers.IO) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return@withContext emptyList()
            val rows = contactDao.getSuggestedContacts(PersonContactQueries.suggestions(trimmed, limit))
            Log.d("SearchSuggestionTester", "Instant matches; length=${trimmed.length}, count=${rows.size}")
            rows
        }

    override suspend fun markContactViewed(contactId: Long) {
        val now = System.currentTimeMillis()
        val recorded = contactViewDao.markIfDue(ContactView(contactId = contactId, lastViewedAt = now), now - VIEW_MARK_DEDUPE_MS)
        Log.d("SearchSuggestionTester", "Contact view updated=$recorded")
    }

    companion object {
        /** 历史存储上限：超出自动淘汰最旧记录（BiliPai 参考模式 LIMIT 20） */
        private const val HISTORY_STORE_LIMIT = 20
    }
}
