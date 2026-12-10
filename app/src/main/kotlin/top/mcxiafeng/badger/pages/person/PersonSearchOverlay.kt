package top.mcxiafeng.badger.pages.person

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.mcxiafeng.badger.data.SearchHistoryScope
import top.mcxiafeng.badger.pages.search.RecentContactSuggestionsState
import top.mcxiafeng.badger.pages.search.SearchPage
import top.mcxiafeng.badger.pages.search.SearchSuggestionViewModel
import top.mcxiafeng.badger.pages.search.searchResultsAfterFirstQuery
import top.mcxiafeng.badger.ui.components.SkeletonListPlaceholder
import top.mcxiafeng.badger.ui.components.searchHistorySection
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PersonSearchOverlay(
    onClose: () -> Unit, onContactClick: (Long) -> Unit,
    resultsViewModel: @Composable () -> PersonViewModel = { hiltViewModel() },
    suggestions: SearchSuggestionViewModel = hiltViewModel(),
) {
    var query by rememberSaveable { mutableStateOf("") }
    val term = query.trim()
    val viewModel = searchResultsAfterFirstQuery(term, resultsViewModel)
    val session = viewModel?.pagingSession?.collectAsStateWithLifecycle()?.value
    val selection = viewModel?.selection?.collectAsStateWithLifecycle()?.value
    // 进场期间先读本地数据，结果区出现时只需排一次可见行。
    val recent = if (term.isEmpty()) suggestions.recentContacts.collectAsStateWithLifecycle() else null
    LaunchedEffect(term, viewModel) {
        viewModel?.updateSearchQuery(term)
        suggestions.updateInstantQuery(term)
    }
    if (viewModel != null) BackHandler(enabled = selection?.enabled == true, onBack = viewModel::exitSelection)
    SearchPage("搜索联系人", "姓名、账号或标签", query, { query = it },
        onSubmit = { suggestions.recordQuery(SearchHistoryScope.CONTACT, term) },
        onCancel = { if (selection?.applying != true) onClose() },
        selectionHeader = if (viewModel != null && selection?.enabled == true) ({ SearchSelectionHeader(viewModel, selection) }) else null,
    ) { hideKeyboard, openResult ->
        val openContact: (Long) -> Unit = { id -> openResult { onContactClick(id) } }
        if (viewModel != null && session != null && term.isNotEmpty() && session.query == term) {
            if (selection?.enabled != true) Row(Modifier.fillMaxWidth().padding(horizontal = BadgerSpacing.lg),
                verticalAlignment = Alignment.CenterVertically) {
                Text("搜索结果", Modifier.weight(1f), style = MiuixTheme.textStyles.subtitle)
                PersonMoreMenu(onSelect = { hideKeyboard(); viewModel.enterSelection() })
            }
            key(term) {
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                    PersonPagingContent(viewModel, session, rememberLazyListState(),
                        onContactClick = openContact, onShareOpened = hideKeyboard)
                }
            }
        } else if (recent != null) {
            RecentContactSuggestions(recent.value, suggestions, { query = it }, openContact)
        } else {
            InstantContactSuggestions(term, suggestions, openContact)
        }
        if (viewModel != null && selection?.enabled == true) PersonSelectionActionBar(viewModel, selection)
    }
    if (viewModel != null) PersonSelectionFeedback(viewModel)
}

@Composable
private fun RecentContactSuggestions(
    state: RecentContactSuggestionsState, suggestions: SearchSuggestionViewModel,
    onQuery: (String) -> Unit, onContact: (Long) -> Unit,
) {
    val (history, viewed, added) = state
    if (history.isEmpty() && viewed.isEmpty() && added.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("输入姓名、账号或标签查找联系人") }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        searchHistorySection(history, onQuery, suggestions::deleteHistory) {
            suggestions.clearHistory(SearchHistoryScope.CONTACT)
        }
        contactSuggestionSection("viewed", "最近查看", viewed, onContact)
        contactSuggestionSection("added", "最近添加", added, onContact)
    }
}

@Composable
private fun InstantContactSuggestions(term: String, suggestions: SearchSuggestionViewModel, onContact: (Long) -> Unit) {
    val instant = suggestions.instantMatches.collectAsStateWithLifecycle().value
    LaunchedEffect(Unit) { Log.d("PersonSearchOverlayTester", "订阅实时匹配联系人") }
    if (instant.query != term || instant.contacts.isEmpty()) {
        SkeletonListPlaceholder(Modifier.fillMaxSize().padding(top = BadgerSpacing.lg))
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        contactSuggestionSection("match", "匹配联系人", instant.contacts, onContact, highlightQuery = term)
    }
}

@Composable
private fun SearchSelectionHeader(viewModel: PersonViewModel, selection: PersonSelectionState) {
    Row(Modifier.fillMaxWidth().padding(horizontal = BadgerSpacing.lg), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = viewModel::exitSelection, enabled = !selection.applying, minWidth = BadgerSize.minimumTouchTarget,
            minHeight = BadgerSize.minimumTouchTarget) { Icon(Icons.Default.Close, "退出多选") }
        Text(if (selection.applying) "正在添加…" else "已选择 ${selection.ids.size} 项",
            Modifier.weight(1f), style = MiuixTheme.textStyles.title4)
        PersonSelectAllButton(viewModel, selection)
    }
}
