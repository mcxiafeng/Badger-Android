package top.mcxiafeng.badger.pages.todo

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.mcxiafeng.badger.data.todo.TodoSortMode
import top.mcxiafeng.badger.pages.account.AccountViewModel
import top.mcxiafeng.badger.pages.account.rememberSyncToastRefresh
import top.mcxiafeng.badger.ui.LocalFloatingBarBottomPadding
import top.mcxiafeng.badger.ui.components.BadgerTextAction
import top.mcxiafeng.badger.ui.components.SkeletonBox
import top.mcxiafeng.badger.ui.components.WorkspacePullRefresh
import top.mcxiafeng.badger.ui.components.rememberSkeletonDelayVisible
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.glass.DeleteIconButton
import top.mcxiafeng.badger.ui.glass.GlassActionGroup
import top.mcxiafeng.badger.ui.navigation.SearchEntryButton
import top.mcxiafeng.badger.ui.glass.PageActionBar
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.mcxiafeng.badger.ui.glass.TopAppBar
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun TodoRoute(
    onEdit: (String) -> Unit, onManageTypes: () -> Unit, isActive: Boolean, onSearch: () -> Unit,
    accountSync: AccountViewModel? = null,
    viewModel: TodoViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var clearingCompleted by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.reload() }
    LaunchedEffect(Unit) { Log.d(TAG, "Full viewport; title pinned with actions; top fade only") }
    BackHandler(enabled = isActive && (state.selecting || state.reordering)) {
        if (state.selecting) viewModel.exitSelection() else viewModel.cancelManualSort()
    }
    val title = if (state.reordering) "手动排序" else "待办"
    // Same subtitle slot the contact page uses for its count ("共 N 位联系人"); the total task
    // count stays stable while a search filters the visible list.
    val pendingSummary = if (state.loaded && !state.reordering) {
        "${state.items.count { !it.completed }}条未完成"
    } else ""
    Scaffold(topBar = {
        // Crossfade the whole pinned row when entering or leaving selection mode.
        AnimatedContent(
            targetState = state.selecting,
            transitionSpec = {
                (fadeIn(tween(BadgerMotion.DURATION_TOUCH_FEEDBACK, easing = FastOutSlowInEasing)))
                    .togetherWith(fadeOut(tween(BadgerMotion.DURATION_TOUCH_FEEDBACK, easing = FastOutSlowInEasing)))
            },
            label = "TodoTopBarMode",
        ) { selecting ->
            if (selecting) {
                // Cancel on the leading slot, delete on the trailing slot of the same top row.
                TopAppBar(
                    title = "已选择 ${state.selectedIds.size} 项",
                    color = Color.Transparent,
                    navigationIcon = { TodoCancelButton(onCancel = viewModel::exitSelection, enabled = !state.saving) },
                    actions = {
                        TodoTopDeleteAction(state, onDelete = viewModel::deleteSelected)
                    },
                )
            } else {
                // The count's bottom edge sits on the title's bottom edge rather than its centre.
                PageActionBar(title = title, subtitle = pendingSummary, subtitleBottomAligned = true, actions = {
                    TodoActions(state, onSearch = onSearch, onCreate = { onEdit("") }, onManageTypes = onManageTypes,
                        onSelect = viewModel::beginSelection,
                        onCancel = { viewModel.cancelManualSort() }, onSort = { mode ->
                            if (mode == TodoSortMode.MANUAL) {
                                viewModel.beginManualSort()
                            } else viewModel.setSortMode(mode)
                        }, onClearCompleted = { clearingCompleted = true },
                        completedCount = state.items.count { it.completed })
                })
            }
        }
    }, floatingActionButton = {
        if (state.reordering) TextButton(text = if (state.saving) "保存中" else "完成",
            onClick = viewModel::finishManualSort, enabled = state.loaded && !state.saving,
            minHeight = BadgerSize.minimumTouchTarget, colors = ButtonDefaults.textButtonColorsPrimary(),
            modifier = Modifier.padding(bottom = LocalFloatingBarBottomPadding.current))
    }) { padding ->
        val sync = accountSync
        val loggedIn = sync?.canRefresh == true
        val refreshing = if (loggedIn) sync!!.refreshing else viewModel.refreshing
        val onRefresh: () -> Unit = if (loggedIn) rememberSyncToastRefresh(sync) else ({ viewModel.refreshFromLocal() })
        val pullEnabled = state.loaded && !state.selecting && !state.reordering && !state.saving
        val error = state.error
        Column(Modifier.fillMaxSize()) {
            if (error != null) Box(Modifier.padding(top = padding.calculateTopPadding())) {
                TodoError(error, viewModel::reload)
            }
            val listPadding = if (error == null) padding else PaddingValues(bottom = padding.calculateBottomPadding())
            WorkspacePullRefresh(refreshing, onRefresh, Modifier.fillMaxSize(), enabled = pullEnabled,
                topInset = listPadding.calculateTopPadding()) {
                TodoContent(state, viewModel, onEdit, listPadding, list)
            }
        }
    }
    val completedCount = state.items.count { it.completed }
    if (clearingCompleted && completedCount > 0) {
        ConfirmTodoDialog(
            title = "清除 $completedCount 条已完成待办？",
            message = "清除后无法恢复，未完成的待办和关联名片不受影响。",
            action = "清除",
            onDismiss = { clearingCompleted = false; Log.d(TAG, "Dismissed clear-completed confirmation") },
            onConfirm = { clearingCompleted = false; viewModel.clearCompleted() },
        )
    }
}

@Composable
private fun TodoActions(
    state: TodoUiState, onSearch: () -> Unit, onCreate: () -> Unit, onManageTypes: () -> Unit,
    onCancel: () -> Unit, onSort: (TodoSortMode) -> Unit, onSelect: () -> Unit,
    onClearCompleted: () -> Unit, completedCount: Int,
) {
    if (state.reordering) {
        TodoCancelButton(onCancel = onCancel, enabled = !state.saving)
    } else {
        GlassActionGroup {
            SearchEntryButton("搜索待办", onSearch)
            IconButton(onClick = onCreate, minWidth = BadgerSize.minimumTouchTarget,
                minHeight = BadgerSize.minimumTouchTarget) { Icon(Icons.Default.Add, "新建待办") }
            TodoMoreMenu(state.sort, state.loaded && !state.saving, onSort, onManageTypes, onSelect,
                onClearCompleted = onClearCompleted, completedCount = completedCount)
        }
    }
}

/** Selection-mode trailing delete: always visible, gray until a task is chosen, then red. */
@Composable
internal fun TodoTopDeleteAction(state: TodoUiState, onDelete: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.selecting, state.selectedIds.isEmpty()) {
        if (!state.selecting || state.selectedIds.isEmpty()) confirming = false
    }
    if (state.selectedIds.isNotEmpty()) Log.d(TAG, "Delete action ready; count=${state.selectedIds.size}")
    // Red once a task is selected, neutral gray otherwise; solid circle with the shared touch feel.
    DeleteIconButton(
        ready = state.selectedIds.isNotEmpty(),
        enabled = !state.saving,
        onClick = {
            confirming = true
            Log.d(TAG, "Opened selected task deletion confirmation; count=${state.selectedIds.size}")
        },
        contentDescription = "删除${state.selectedIds.size}项待办",
    )
    if (confirming && state.selectedIds.isNotEmpty()) {
        ConfirmTodoDialog(title = "删除 ${state.selectedIds.size} 项待办？",
            message = "删除后无法恢复，关联的名片不受影响。", action = "删除", onDismiss = {
                confirming = false
                Log.d(TAG, "Dismissed selected task deletion confirmation")
            }, onConfirm = {
                confirming = false
                onDelete()
            })
    }
}

@Composable
internal fun TodoCancelButton(onCancel: () -> Unit, enabled: Boolean) {
    GlassActionGroup {
        IconButton(onClick = {
            Log.d(TAG, "Cancelled the current task mode")
            onCancel()
        }, enabled = enabled, minWidth = BadgerSize.minimumTouchTarget,
            minHeight = BadgerSize.minimumTouchTarget) { Icon(Icons.Default.Close, "取消") }
    }
}

@Composable
internal fun TodoContent(
    state: TodoUiState, viewModel: TodoViewModel, onEdit: (String) -> Unit, padding: PaddingValues, list: LazyListState,
) {
    Box(Modifier.fillMaxSize()) {
        if (state.pending.isNotEmpty() || state.completed.isNotEmpty()) {
            TodoList(state, viewModel, onEdit, padding, list)
        } else {
            Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding() + LocalFloatingBarBottomPadding.current)) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    // ON_RESUME 的 reload 会短暂置 loading=true；此分支仅在列表确实为空时到达，
                    // 骨架不会覆盖已加载的列表（列表非空走上方 TodoList）
                    if (state.loading) {
                        TodoListSkeleton(Modifier.fillMaxWidth())
                    } else {
                        TodoEmptyState(state, onEdit)
                    }
                }
            }
        }
    }
}

@Composable
private fun TodoEmptyState(state: TodoUiState, onEdit: (String) -> Unit) {
    when {
        !state.loaded -> Text("待办暂时无法读取")
        state.query.isNotEmpty() -> Text("未找到匹配的待办")
        else -> Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
            Text("还没有待办")
            if (!state.reordering && !state.selecting) {
                BadgerTextAction("新建待办", onClick = { onEdit("") }, style = MiuixTheme.textStyles.main)
            }
        }
    }
}

@Composable
internal fun TodoError(message: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(BadgerSpacing.xl), verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
        Text(message, color = MiuixTheme.colorScheme.error)
        BadgerTextAction("点击重试", onClick = onRetry, style = MiuixTheme.textStyles.main)
    }
}

/** 待办骨架行数：与首屏可见行数接近，数据到达前占住列表高度 */
private const val TODO_SKELETON_ROW_COUNT = 4

/** 待办卡片骨架：与 TodoRow（48dp 图标 + 标题/摘要 + 箭头）同构 */
@Composable
private fun TodoListSkeleton(modifier: Modifier = Modifier) {
    if (!rememberSkeletonDelayVisible()) return
    Column(
        modifier = modifier.padding(horizontal = BadgerSpacing.xl),
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.cardGap)
    ) {
        repeat(TODO_SKELETON_ROW_COUNT) {
            Card(cornerRadius = BadgerRadius.card, insideMargin = PaddingValues(BadgerSpacing.sm)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SkeletonBox(
                        Modifier
                            .size(BadgerSize.minimumTouchTarget)
                            .clip(RoundedCornerShape(BadgerRadius.chip))
                    )
                    Column(
                        Modifier.weight(1f).padding(horizontal = BadgerSpacing.md),
                        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)
                    ) {
                        SkeletonBox(
                            Modifier.fillMaxWidth(0.7f).height(18.dp)
                                .clip(RoundedCornerShape(BadgerRadius.chip))
                        )
                        SkeletonBox(
                            Modifier.fillMaxWidth(0.5f).height(12.dp)
                                .clip(RoundedCornerShape(BadgerRadius.chip))
                        )
                    }
                    SkeletonBox(
                        Modifier
                            .size(BadgerSize.minimumTouchTarget)
                            .clip(RoundedCornerShape(BadgerRadius.chip))
                    )
                }
            }
        }
    }
}

private const val TAG = "TodoPageTester"