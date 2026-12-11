package top.mcxiafeng.badger.pages.settings

import android.util.Log
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.data.SearchHistoryScope
import top.mcxiafeng.badger.pages.search.SearchSuggestionViewModel
import top.mcxiafeng.badger.ui.components.BadgerSearchField
import top.mcxiafeng.badger.ui.components.SearchHistorySection
import top.mcxiafeng.badger.ui.components.destructiveTextButtonColors
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerShapes
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.designsystem.continuousClip
import top.mcxiafeng.badger.ui.glass.GlassActionGroup
import top.mcxiafeng.badger.ui.glass.TopAppBar
import top.mcxiafeng.badger.ui.glass.scrollTopFade
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.DropdownImpl
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayListPopup
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun TagManagerTopBar(
    state: TagManagerUiState.Success?, onBack: () -> Unit,
    onEvent: (TagManagerEvent) -> Unit, onOpen: (TagManagerDialog) -> Unit,
    interactionEnabled: Boolean = true,
) {
    TopAppBar(
        title = if (state?.multiSelect == true) "已选 ${state.selectedIds.size} 项" else "标签管理",
        navigationIcon = {
            IconButton(onClick = onBack, minWidth = BadgerSize.minimumTouchTarget,
                minHeight = BadgerSize.minimumTouchTarget) {
                Icon(if (state?.multiSelect == true) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack,
                    if (state?.multiSelect == true) "取消多选" else "返回")
            }
        },
        actions = {
            if (state?.multiSelect == true) {
                val all = state.visibleTags.isNotEmpty() && state.visibleTags.all { it.id in state.selectedIds }
                TextButton(text = if (all) "取消全选" else "全选", enabled = !state.isWorking && interactionEnabled,
                    onClick = { onEvent(if (all) TagManagerEvent.ClearSelection else TagManagerEvent.SelectAll) })
            } else if (state != null && state.tags.isNotEmpty()) {
                GlassActionGroup {
                    IconButton(onClick = { onOpen(TagManagerDialog.Editor()) }, enabled = !state.isWorking && interactionEnabled,
                        minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) {
                        Icon(Icons.Default.Add, "新建标签")
                    }
                    TagManagerMoreMenu(state, onEvent, interactionEnabled)
                }
            }
        },
    )
}

@Composable
private fun TagManagerMoreMenu(
    state: TagManagerUiState.Success, onEvent: (TagManagerEvent) -> Unit, interactionEnabled: Boolean,
) {
    var show by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { show = true }, enabled = !state.isWorking && interactionEnabled,
            minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) {
            Icon(Icons.Default.MoreVert, "排序与多选")
        }
        OverlayListPopup(show = show, alignment = PopupPositionProvider.Align.End,
            onDismissRequest = { show = false }) {
            ListPopupColumn {
                val count = TagSortMode.entries.size + 1
                TagSortMode.entries.forEachIndexed { index, mode ->
                    DropdownImpl(text = if (mode == TagSortMode.Alphabetical) "按名称排序" else "最新创建优先",
                        optionSize = count, index = index, isSelected = mode == state.sortMode,
                        onSelectedIndexChange = { show = false; onEvent(TagManagerEvent.ChangeSort(mode)) })
                }
                DropdownImpl(text = "多选标签", optionSize = count, index = count - 1,
                    isSelected = false, onSelectedIndexChange = {
                        show = false
                        onEvent(TagManagerEvent.EnterMultiSelect())
                    })
            }
        }
    }
}

@Composable
internal fun TagManagerContent(
    state: TagManagerUiState.Success, onEvent: (TagManagerEvent) -> Unit,
    onOpen: (TagManagerDialog) -> Unit,
    searchSuggestions: SearchSuggestionViewModel,
    pager: PagerState = rememberPagerState(initialPage = state.filterMode.ordinal) { TagFilterMode.entries.size },
) {
    if (state.tags.isEmpty()) {
        TagManagerEmptyContent("还没有标签", "新建标签") { onOpen(TagManagerDialog.Editor()) }
        return
    }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val categoryFocus = remember { FocusRequester() }
    val finishEditing = {
        if (!categoryFocus.requestFocus()) focus.clearFocus()
        keyboard?.hide()
        Unit
    }
    SynchronizeTagManagerPager(pager, state.filterMode, onEvent)
    Column(Modifier.fillMaxSize().widthIn(max = BadgerSize.contentMaxWidth)
        .padding(top = BadgerSpacing.scrollContentTopGap + BadgerSpacing.settingsContentTopOffset)) {
        TagManagerSearch(state.query, { onEvent(TagManagerEvent.ChangeQuery(it)) }, searchSuggestions, finishEditing)
        TabRowWithContour(tabs = TagFilterMode.entries.map { it.label },
            selectedTabIndex = pager.currentPage,
            onTabSelected = {
                finishEditing()
                onEvent(TagManagerEvent.ChangeFilter(TagFilterMode.entries[it]))
            },
            modifier = Modifier.focusRequester(categoryFocus).padding(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.sm))
        HorizontalPager(state = pager, modifier = Modifier.weight(1f)
            .semantics { contentDescription = "标签分类" },
            userScrollEnabled = !state.isWorking && !state.multiSelect,
            key = { TagFilterMode.entries[it].name }) { page ->
            val mode = TagFilterMode.entries[page]
            val pageState = remember(state, mode) { state.copy(filterMode = mode) }
            TagManagerFilterPage(pageState, pager.isScrollInProgress, onEvent, onOpen)
        }
    }
}

@Composable
private fun SynchronizeTagManagerPager(
    pager: PagerState, filter: TagFilterMode, onEvent: (TagManagerEvent) -> Unit,
) {
    val latestEvent by rememberUpdatedState(onEvent)
    LaunchedEffect(pager, filter) {
        val target = filter.ordinal
        if (pager.currentPage != target || pager.currentPageOffsetFraction != 0f) {
            launch { pager.animateScrollToPage(target, animationSpec = tween(BadgerMotion.DURATION_BASE)) }.join()
        }
        snapshotFlow { pager.settledPage to pager.isScrollInProgress }.collect { (page, scrolling) ->
            if (!scrolling && page != target) {
                Log.d("TagManagerComponentsTester", "Settled filter page=$page")
                latestEvent(TagManagerEvent.ChangeFilter(TagFilterMode.entries[page]))
            }
        }
    }
}

@Composable
private fun TagManagerFilterPage(
    state: TagManagerUiState.Success, scrolling: Boolean,
    onEvent: (TagManagerEvent) -> Unit, onOpen: (TagManagerDialog) -> Unit,
) {
    Column(Modifier.fillMaxSize().testTag("tag_filter_${state.filterMode.name}")) {
        Text(text = if (state.isWorking) "正在处理…" else "${state.visibleTags.size} 个标签",
            style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(horizontal = BadgerSpacing.xl, vertical = BadgerSpacing.sm))
        if (state.visibleTags.isEmpty()) {
            val filtered = state.filterMode != TagFilterMode.All
            TagManagerEmptyContent("没有匹配的标签", if (filtered) "清除筛选" else "清除搜索") {
                onEvent(if (filtered) TagManagerEvent.ChangeFilter(TagFilterMode.All)
                    else TagManagerEvent.ChangeQuery(""))
            }
        } else TagManagerList(state, onEvent, onOpen, enabled = !scrolling)
    }
}

// 保留至少半屏给筛选、标签列表和键盘导航。
private const val INLINE_HISTORY_HEIGHT_FRACTION = 0.5f

@Composable
private fun TagManagerSearch(
    query: String, onQueryChange: (String) -> Unit,
    suggestions: SearchSuggestionViewModel, finishEditing: () -> Unit,
) {
    val history by suggestions.history(SearchHistoryScope.TAG).collectAsStateWithLifecycle()
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = BadgerSpacing.lg)) {
        val historyMaxHeight = maxHeight * INLINE_HISTORY_HEIGHT_FRACTION
        BadgerSearchField(
            query, onQueryChange,
            onSearch = {
                suggestions.recordQuery(SearchHistoryScope.TAG, query)
                finishEditing()
            },
            label = "搜索标签",
            suggestions = if (history.isEmpty()) null else ({
                Column(Modifier.heightIn(max = historyMaxHeight).verticalScroll(rememberScrollState())) {
                    SearchHistorySection(history, onQueryChange, suggestions::deleteHistory,
                        { suggestions.clearHistory(SearchHistoryScope.TAG) })
                }
            }),
        )
    }
}

@Composable
private fun TagManagerList(
    state: TagManagerUiState.Success, onEvent: (TagManagerEvent) -> Unit,
    onOpen: (TagManagerDialog) -> Unit, enabled: Boolean,
) {
    LazyColumn(modifier = Modifier.fillMaxSize().scrollTopFade(),
        contentPadding = PaddingValues(start = BadgerSpacing.lg, end = BadgerSpacing.lg,
            top = BadgerSpacing.scrollContentTopGap, bottom = BadgerSpacing.xl),
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.cardGap)) {
        items(state.visibleTags, key = { it.id }) { tag ->
            TagManagerRow(tag, state.multiSelect, tag.id in state.selectedIds, enabled && !state.isWorking,
                onClick = {
                    if (state.multiSelect) onEvent(TagManagerEvent.ToggleSelect(tag.id))
                    else onOpen(TagManagerDialog.Editor(tag))
                },
                onLongClick = { onEvent(TagManagerEvent.EnterMultiSelect(tag.id)) },
                onOpen = onOpen)
        }
    }
}

@Composable
internal fun TagManagerRow(
    tag: Tag, multiSelect: Boolean, selected: Boolean, enabled: Boolean,
    onClick: () -> Unit, onLongClick: () -> Unit, onOpen: (TagManagerDialog) -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val background by animateColorAsState(if (selected) cs.primaryContainer else cs.surfaceContainer,
        tween(BadgerMotion.DURATION_FAST), label = "tagSelection")
    val action = if (multiSelect) Modifier.toggleable(value = selected, enabled = enabled,
        role = Role.Checkbox, onValueChange = { onClick() })
    else Modifier.combinedClickable(enabled = enabled, role = Role.Button, onClickLabel = "编辑标签",
        onLongClickLabel = "选择标签", onClick = onClick, onLongClick = onLongClick)
    Row(Modifier.fillMaxWidth().continuousClip(BadgerShapes.Surface).background(background)
        .then(if (multiSelect) action else Modifier), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).then(if (multiSelect) Modifier else action)
            .padding(BadgerSpacing.lg), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
            TagManagerColorDot(tag.color)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
                Text(tag.name, style = MiuixTheme.textStyles.body1)
                Text(when (tag.source) { "ai" -> "AI 推荐"; "manual" -> "手动创建"; else -> "导入标签" },
                    style = MiuixTheme.textStyles.footnote1, color = cs.onSurfaceVariantSummary)
                if (!tag.showDot) Text("已在联系人列表隐藏", style = MiuixTheme.textStyles.footnote1,
                    color = cs.onSurfaceVariantSummary)
            }
        }
        Box(Modifier.padding(end = BadgerSpacing.sm)) {
            if (multiSelect) Checkbox(state = if (selected) ToggleableState.On else ToggleableState.Off,
                onClick = null, modifier = Modifier.clearAndSetSemantics {})
            else TagManagerRowMenu(tag, enabled, onOpen)
        }
    }
}

@Composable
private fun TagManagerRowMenu(tag: Tag, enabled: Boolean, onOpen: (TagManagerDialog) -> Unit) {
    var show by remember(tag.id) { mutableStateOf(false) }
    Box {
        IconButton(onClick = {
            show = true
            Log.d("TagManagerComponentsTester", "Open tag menu id=${tag.id}")
        }, enabled = enabled, minWidth = BadgerSize.minimumTouchTarget,
            minHeight = BadgerSize.minimumTouchTarget) {
            Icon(Icons.Default.MoreVert, "管理标签：${tag.name}")
        }
        OverlayListPopup(show = show, alignment = PopupPositionProvider.Align.End,
            onDismissRequest = { show = false }) {
            ListPopupColumn {
                val actions = listOf(
                    "编辑标签" to TagManagerDialog.Editor(tag),
                    "合并到其他标签" to TagManagerDialog.Merge(tag),
                    "删除标签" to TagManagerDialog.Delete(listOf(tag)),
                )
                actions.forEachIndexed { index, (label, action) ->
                    DropdownImpl(text = label, optionSize = actions.size, index = index, isSelected = false,
                        onSelectedIndexChange = {
                            show = false
                            onOpen(action)
                        })
                }
            }
        }
    }
}

@Composable
internal fun TagManagerColorDot(argb: Long) {
    val color = remember(argb) { Color(argb) }
    Box(Modifier.size(BadgerSpacing.lg).continuousClip(CircleShape).background(color))
}

@Composable
internal fun TagManagerBatchBar(
    state: TagManagerUiState.Success, onOpen: (TagManagerDialog) -> Unit, interactionEnabled: Boolean = true,
) {
    val selected = state.tags.filter { it.id in state.selectedIds }
    Row(Modifier.fillMaxWidth().background(MiuixTheme.colorScheme.surfaceContainer)
        .navigationBarsPadding().padding(BadgerSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
        TextButton(text = "修改颜色", enabled = selected.isNotEmpty() && !state.isWorking && interactionEnabled,
            onClick = { onOpen(TagManagerDialog.BatchColor(selected.map { it.id })) },
            modifier = Modifier.weight(1f).heightIn(min = BadgerSize.minimumTouchTarget))
        TextButton(text = "删除", enabled = selected.isNotEmpty() && !state.isWorking && interactionEnabled,
            colors = destructiveTextButtonColors(), onClick = { onOpen(TagManagerDialog.Delete(selected)) },
            modifier = Modifier.weight(1f).heightIn(min = BadgerSize.minimumTouchTarget))
    }
}

@Composable
internal fun TagManagerEmptyContent(title: String, action: String, onAction: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(BadgerSpacing.xl), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(BadgerSpacing.lg)) {
            Text(title, style = MiuixTheme.textStyles.body1)
            TextButton(text = action, onClick = onAction, colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
}
