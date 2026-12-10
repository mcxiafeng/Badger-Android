package top.mcxiafeng.badger.pages.search

import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.SearchHistory
import top.mcxiafeng.badger.data.SearchHistoryScope
import top.mcxiafeng.badger.data.repository.SearchSuggestionRepository
import javax.inject.Inject

data class InstantContactMatches(val query: String, val contacts: List<Contact>)

@Immutable
internal data class RecentContactSuggestionsState(
    val history: List<SearchHistory> = emptyList(),
    val viewed: List<Contact> = emptyList(),
    val added: List<Contact> = emptyList(),
)

/**
 * 搜索建议 ViewModel：跨页面复用（联系人搜索 / 待办 / 标签管理）。
 *
 * - 历史按 scope 缓存 StateFlow：同一 scope 多处订阅拿到同一实例，避免重复建流。
 * - 实时匹配独立于主搜索 300ms 防抖：120ms 快速出建议，空输入立即清空。
 * - 数据全部来自 [SearchSuggestionRepository]，UI 不直访仓库。
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class SearchSuggestionViewModel @Inject constructor(
    private val suggestionRepository: SearchSuggestionRepository,
) : ViewModel() {
    private val historyCaches = mutableMapOf<String, StateFlow<List<SearchHistory>>>()

    /** 按场景取最近搜索；同 scope 复用同一 StateFlow，保证 collectAsState 稳定 */
    fun history(scope: String): StateFlow<List<SearchHistory>> = synchronized(historyCaches) {
        historyCaches.getOrPut(scope) {
            suggestionRepository.observeHistory(scope)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())
        }
    }

    // 三个 Room 查询都返回后再发布首批建议，避免先排头像行、又被较早的历史分区挤出视口。
    internal val recentContacts = combine(
        suggestionRepository.observeHistory(SearchHistoryScope.CONTACT),
        suggestionRepository.observeRecentViewed(RECENT_CONTACTS_LIMIT),
        suggestionRepository.observeRecentAdded(RECENT_CONTACTS_LIMIT),
        ::RecentContactSuggestionsState,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), RecentContactSuggestionsState())

    private val instantQuery = MutableStateFlow("")
    val instantMatches: StateFlow<InstantContactMatches> = instantQuery
        .debounce { query -> if (query.isBlank()) 0L else INSTANT_DEBOUNCE_MS }
        .distinctUntilChanged()
        .mapLatest { query ->
            InstantContactMatches(query, if (query.isBlank()) emptyList()
                else suggestionRepository.instantMatches(query, INSTANT_MATCH_LIMIT))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), InstantContactMatches("", emptyList()))

    /** 搜索输入变化驱动实时匹配；空串跳过防抖立即清空 */
    fun updateInstantQuery(query: String) {
        if (instantQuery.value == query) return
        instantQuery.value = query
        Log.d("SearchSuggestionTester", "Instant query updated; length=${query.length}")
    }

    /** IME 搜索提交时记录历史 */
    fun recordQuery(scope: String, keyword: String) {
        viewModelScope.launch { suggestionRepository.recordQuery(scope, keyword) }
    }

    fun deleteHistory(id: Long) {
        viewModelScope.launch { suggestionRepository.deleteHistory(id) }
        Log.d("SearchSuggestionTester", "Deleting history entry; id=$id")
    }

    fun clearHistory(scope: String) {
        viewModelScope.launch { suggestionRepository.clearHistory(scope) }
        Log.d("SearchSuggestionTester", "Clearing history; scope=$scope")
    }

    private companion object {
        /** 订阅停止后保留缓存的时长（毫秒），与 PersonViewModel 约定一致 */
        private const val STOP_TIMEOUT_MS = 5_000L

        /** 实时匹配防抖：比主搜索 300ms 更快，保证建议即时 */
        private const val INSTANT_DEBOUNCE_MS = 120L

        /** 实时匹配条数：移动端建议区可扫描上限内（调研结论 ≤8） */
        private const val INSTANT_MATCH_LIMIT = 5

        /** 最近查看 / 最近添加展示条数 */
        private const val RECENT_CONTACTS_LIMIT = 6
    }
}
