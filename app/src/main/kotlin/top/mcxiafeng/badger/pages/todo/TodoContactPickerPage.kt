package top.mcxiafeng.badger.pages.todo

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.offset
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.PersonContactRow
import top.mcxiafeng.badger.pages.person.ContactLetterIndex
import top.mcxiafeng.badger.pages.person.PersonLetterHeader
import top.mcxiafeng.badger.pages.person.PersonLoadStatus
import top.mcxiafeng.badger.pages.person.PersonPlaceholder
import top.mcxiafeng.badger.pages.person.PersonSectionHeader
import top.mcxiafeng.badger.pages.person.PersonViewModel
import top.mcxiafeng.badger.ui.components.BadgerSearchField
import top.mcxiafeng.badger.ui.components.ContactAvatar
import top.mcxiafeng.badger.ui.components.SkeletonListPlaceholder
import top.mcxiafeng.badger.ui.components.mergePagePadding
import top.mcxiafeng.badger.ui.designsystem.BadgerShapes
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.designsystem.continuousClip
import top.mcxiafeng.badger.ui.glass.GlassActionGroup
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.mcxiafeng.badger.ui.glass.TopAppBar
import top.mcxiafeng.badger.ui.glass.scrollTopFade
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun TodoContactPickerPage(
    selected: List<Long>, onCancel: () -> Unit, onConfirm: (List<Long>) -> Unit,
    viewModel: PersonViewModel = hiltViewModel(),
) {
    var picked by rememberSaveable(
        stateSaver = listSaver<List<Long>, Long>(save = { it }, restore = { it }),
    ) { mutableStateOf(selected.distinct().filter { it > 0 }) }
    var query by rememberSaveable { mutableStateOf("") }
    val ids = remember(picked) { picked.toSet() }
    LaunchedEffect(viewModel, query) { viewModel.updateSearchQuery(query) }
    Scaffold(modifier = Modifier.imePadding(), topBar = {
        PickerTopBar(picked.size, onCancel = {
            Log.d(TAG, "取消选择联系人")
            onCancel()
        }, onConfirm = {
            Log.d(TAG, "确认选择联系人，人数=${picked.size}")
            onConfirm(picked)
        })
    }) { padding ->
        PickerContent(viewModel, query, { query = it }, ids, padding) { id ->
            picked = if (id in picked) picked - id else picked + id
            Log.d(TAG, "切换联系人勾选，人数=${picked.size}")
        }
    }
}

@Composable
private fun PickerTopBar(count: Int, onCancel: () -> Unit, onConfirm: () -> Unit) {
    TopAppBar(title = "选择联系人", navigationIcon = {
        TodoCancelButton(onCancel = onCancel, enabled = true)
    }, actions = {
        GlassActionGroup {
            IconButton(onClick = onConfirm, minWidth = BadgerSize.minimumTouchTarget,
                minHeight = BadgerSize.minimumTouchTarget) { Icon(Icons.Default.Check, "确定") }
        }
    }, bottomContent = {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text("已选 $count 人", style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    })
}

@Composable
private fun PickerContent(
    viewModel: PersonViewModel, query: String, onQuery: (String) -> Unit, picked: Set<Long>,
    padding: PaddingValues, onToggle: (Long) -> Unit,
) {
    val session by viewModel.pagingSession.collectAsStateWithLifecycle()
    val rows = session.rows.collectAsLazyPagingItems()
    val pending = query.trim() != session.query
    val browsing = session.query.isEmpty() && !pending
    val letters = if (browsing) viewModel.letterCounts.collectAsStateWithLifecycle(emptyList()).value else emptyList()
    val groups = if (!browsing && !pending) session.sections.collectAsStateWithLifecycle(emptyList()).value else emptyList()
    val letterHeaders = remember(letters) { groupStarts(letters) { it.count } }
    val searchHeaders = remember(groups) { groupStarts(groups) { it.count } }
    val showRows = !pending && rows.itemCount > 0
    val showIndex = showRows && letters.isNotEmpty()
    val listState = rememberLazyListState()
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxSize().consumeWindowInsets(padding).padding(mergePagePadding(padding))) {
        Box(Modifier.weight(1f)) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().scrollTopFade(),
                userScrollEnabled = showRows) {
                item(key = SEARCH_HEADER_KEY, contentType = "search") {
                    // 横向 16dp：与全应用搜索框统一边距
                    Column((if (showRows) Modifier else Modifier.fillParentMaxHeight())
                        .padding(horizontal = BadgerSpacing.lg)) {
                        BadgerSearchField(query, onQuery, onSearch = { focus.clearFocus() }, label = "搜索姓名、账号或标签")
                        if (!showRows) PickerStatus(rows, pending, session.query.isNotEmpty(), Modifier.weight(1f))
                    }
                }
                if (showRows) pickerRows(rows, picked, showIndex, onToggle) { index ->
                    letterHeaders[index]?.let { PersonLetterHeader(it.letter) }
                    searchHeaders[index]?.let { PersonSectionHeader(it) }
                }
            }
            if (showIndex) ContactLetterIndex(letters, listState, fixedItemCount = SEARCH_HEADER_ITEMS,
                profileIndex = -1, showProfile = false,
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().belowSearchHeader(listState))
        }
        if (showRows && rows.loadState.hasError) PersonLoadStatus(rows::retry)
    }
}

private fun Modifier.belowSearchHeader(listState: LazyListState) = layout { measurable, constraints ->
    val viewport = listState.layoutInfo
    val header = viewport.visibleItemsInfo.firstOrNull { it.key == SEARCH_HEADER_KEY }
    val top = header?.let { (it.offset + it.size - viewport.viewportStartOffset).coerceIn(0, constraints.maxHeight) } ?: 0
    val rail = measurable.measure(constraints.offset(vertical = -top))
    layout(rail.width, rail.height + top) { rail.placeRelative(0, top) }
}

private fun LazyListScope.pickerRows(
    rows: LazyPagingItems<PersonContactRow>, picked: Set<Long>, showIndex: Boolean,
    onToggle: (Long) -> Unit, header: @Composable (Int) -> Unit,
) {
    val inset = if (showIndex) BadgerSize.indexRailWidth else BadgerSpacing.md
    items(rows.itemCount, key = rows.itemKey { it.key }, contentType = { "contact" }) { index ->
        Column(Modifier.padding(start = BadgerSpacing.md, end = inset)) {
            header(index)
            val contact = rows[index]?.contact
            if (contact == null) PersonPlaceholder()
            else PickerRow(contact, contact.id in picked) { onToggle(contact.id) }
        }
    }
}

@Composable
private fun PickerRow(contact: Contact, checked: Boolean, onToggle: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth().continuousClip(BadgerShapes.Surface)
        .then(if (checked) Modifier.background(colors.surfaceContainer) else Modifier)
        .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
        .heightIn(min = BadgerSize.minimumTouchTarget)
        .padding(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(state = ToggleableState(checked), onClick = null)
        Box(Modifier.clearAndSetSemantics {}) {
            ContactAvatar(name = contact.name, avatarPath = contact.avatarPath, avatarUrl = contact.avatarUrl)
        }
        Text(contact.name, Modifier.weight(1f), style = MiuixTheme.textStyles.body1)
    }
}

@Composable
private fun PickerStatus(rows: LazyPagingItems<PersonContactRow>, pending: Boolean, searching: Boolean, modifier: Modifier) {
    Box(modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, contentAlignment = Alignment.Center) {
        when {
            pending || rows.loadState.refresh is LoadState.Loading -> SkeletonListPlaceholder()
            rows.loadState.refresh is LoadState.Error -> PersonLoadStatus(rows::retry)
            else -> Text(if (searching) "未找到联系人" else "还没有联系人", style = MiuixTheme.textStyles.body1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}

private fun <T> groupStarts(groups: List<T>, count: (T) -> Int): Map<Int, T> = buildMap {
    var offset = 0
    for (group in groups) {
        put(offset, group)
        offset += count(group)
    }
}

private const val TAG = "TodoContactPickerPageTester"
private const val SEARCH_HEADER_KEY = "picker_search"
private const val SEARCH_HEADER_ITEMS = 1
