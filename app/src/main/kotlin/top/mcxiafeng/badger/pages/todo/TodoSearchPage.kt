package top.mcxiafeng.badger.pages.todo

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.mcxiafeng.badger.data.SearchHistory
import top.mcxiafeng.badger.data.SearchHistoryScope
import top.mcxiafeng.badger.pages.search.SearchPage
import top.mcxiafeng.badger.pages.search.SearchSuggestionViewModel
import top.mcxiafeng.badger.pages.search.searchResultsAfterFirstQuery
import top.mcxiafeng.badger.ui.components.searchHistorySection
import top.yukonga.miuix.kmp.basic.Text

@Composable
internal fun TodoSearchPage(
    onClose: () -> Unit, onEdit: (String) -> Unit,
    resultsViewModel: @Composable () -> TodoViewModel = { hiltViewModel() },
    suggestions: SearchSuggestionViewModel = hiltViewModel(),
) {
    var query by rememberSaveable { mutableStateOf("") }
    val term = query.trim()
    val viewModel = searchResultsAfterFirstQuery(term, resultsViewModel)
    val state = viewModel?.uiState?.collectAsStateWithLifecycle()?.value
    val history = if (term.isEmpty()) suggestions.history(SearchHistoryScope.TODO).collectAsStateWithLifecycle() else null
    LaunchedEffect(term, viewModel) { viewModel?.search(term) }
    SearchPage("搜索待办", "搜索标题、说明、地点或类型", query, { query = it },
        onSubmit = { suggestions.recordQuery(SearchHistoryScope.TODO, term) }, onCancel = onClose,
    ) { _, openResult ->
        if (viewModel != null) state?.error?.let { TodoError(it, viewModel::reload) }
        if (history != null) {
            TodoSearchHistory(history.value, suggestions, onQuery = { query = it }, showEmptyHint = state?.error == null)
        } else if (viewModel != null && state != null && state.query == term) {
            key(term) {
                TodoContent(state, viewModel, { id -> openResult { onEdit(id) } }, PaddingValues(), rememberLazyListState())
            }
        }
    }
}

@Composable
private fun TodoSearchHistory(
    history: List<SearchHistory>, suggestions: SearchSuggestionViewModel,
    onQuery: (String) -> Unit, showEmptyHint: Boolean,
) {
    if (history.isNotEmpty()) {
        LazyColumn(Modifier.fillMaxSize()) {
            searchHistorySection(history, onQuery, suggestions::deleteHistory) {
                suggestions.clearHistory(SearchHistoryScope.TODO)
            }
        }
    } else if (showEmptyHint) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("输入关键词查找待办") }
    }
}
