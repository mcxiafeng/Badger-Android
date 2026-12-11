package top.mcxiafeng.badger.pages.person

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import top.mcxiafeng.badger.data.CardCollection
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.ui.components.BadgerSearchField
import top.mcxiafeng.badger.ui.components.BadgerTextAction
import top.mcxiafeng.badger.ui.components.TextEditingWindowDialog
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val TAG = "BatchPickerTester"
private val PickerContentMaxHeight = 336.dp
private val SelectedIdsSaver = listSaver<Set<Long>, Long>(save = { it.toList() }, restore = { it.toSet() })
private val TagDotSize = 12.dp

private data class BatchOption(val id: Long, val name: String, val description: String? = null, val color: Color? = null)

@Composable
internal fun BatchCollectionPickerDialog(
    selection: PersonSelectionState, collections: List<CardCollection>?, onCreate: (String) -> Unit, onCreationConsumed: () -> Unit,
    onDismiss: () -> Unit, onConfirm: (List<Long>) -> Unit,
) {
    val options = remember(collections) { collections?.map { BatchOption(it.id, it.name, it.description) } }
    BatchPickerDialog(selection, options, "加入名片夹", "名片夹", onCreate, onCreationConsumed, onDismiss, onConfirm)
}

@Composable
internal fun BatchTagPickerDialog(
    selection: PersonSelectionState, tags: List<Tag>?, onCreate: (String) -> Unit, onCreationConsumed: () -> Unit,
    onDismiss: () -> Unit, onConfirm: (List<Long>) -> Unit,
) {
    val options = remember(tags) { tags?.map { BatchOption(it.id, it.name, color = Color(it.color)) } }
    BatchPickerDialog(selection, options, "添加标签", "标签", onCreate, onCreationConsumed, onDismiss, onConfirm)
}

@Composable
private fun BatchPickerDialog(
    selection: PersonSelectionState, options: List<BatchOption>?, title: String, targetName: String,
    onCreate: (String) -> Unit, onCreationConsumed: () -> Unit, onDismiss: () -> Unit, onConfirm: (List<Long>) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var checked by rememberSaveable(stateSaver = SelectedIdsSaver) { mutableStateOf(emptySet<Long>()) }
    val selected = remember(options, checked) {
        options.orEmpty().mapNotNullTo(mutableSetOf()) { option -> option.id.takeIf { it in checked } }
    }
    var createExpanded by rememberSaveable { mutableStateOf(false) }
    var createName by rememberSaveable { mutableStateOf("") }
    val creation = selection.targetCreation
    val creating = creation == BatchTargetCreation.Creating
    LaunchedEffect(creation) {
        if (creation is BatchTargetCreation.Created) {
            checked = checked + creation.id
            query = ""
            createName = ""
            createExpanded = false
            onCreationConsumed()
        }
    }
    val term = query.trim()
    val results = remember(options, term) { options?.filter { it.name.contains(term, ignoreCase = true) } }
    val busy = selection.applying || creating
    val dismiss = { if (!busy) onDismiss() }
    BatchPickerWindow(targetName, busy, dismiss) {
        val focus = LocalFocusManager.current
        BatchPickerOptions(results, selected, targetName, term.isNotEmpty(), !busy, selection.batchError,
            onToggle = { id ->
                checked = if (id in checked) checked - id else checked + id
                Log.d(TAG, "Batch target selection changed; count=${checked.size}")
            }) {
            if (!options.isNullOrEmpty()) {
                BadgerSearchField(query, { query = it }, onSearch = { focus.clearFocus() }, label = "搜索$targetName")
            }
            Text("${selection.ids.size} 位联系人 · 已选 ${selected.size} 个$targetName", style = MiuixTheme.textStyles.body2)
            selection.batchError?.let { BatchPickerError(it) }
            BatchPickerCreateRow(targetName, createName, createExpanded, busy, creation,
                onExpand = { createExpanded = true }, onNameChange = { createName = it }, onCreate = {
                    focus.clearFocus()
                    onCreate(createName)
                })
        }
        BatchPickerButtons(title, busy, selection.applying, selected.isNotEmpty(), dismiss) {
            focus.clearFocus()
            onConfirm(selected.toList())
        }
    }
}

@Composable
private fun BatchPickerWindow(targetName: String, busy: Boolean, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    TextEditingWindowDialog(show = true, title = "选择$targetName", onDismissRequest = dismiss) {
        // Consume back in this window before Miuix starts moving a panel that must stay open.
        NavigationBackHandler(
            state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
            isBackEnabled = busy,
            onBackCompleted = { Log.d(TAG, "Back deferred while writing batch changes") },
        )
        Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm), content = content)
    }
}

@Composable
private fun ColumnScope.BatchPickerOptions(
    options: List<BatchOption>?, checked: Set<Long>, targetName: String, filtering: Boolean, enabled: Boolean,
    error: String?, onToggle: (Long) -> Unit, header: @Composable () -> Unit,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(error) { if (error != null) listState.scrollToItem(0) }
    LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = PickerContentMaxHeight),
        state = listState, contentPadding = PaddingValues(top = BadgerSpacing.scrollContentTopGap)) {
        item(key = "controls") { header() }
        when {
            options == null -> item(key = "status") {
                Box(Modifier.fillMaxWidth().heightIn(min = BadgerSize.minimumTouchTarget), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(BadgerSpacing.xl))
                }
            }
            options.isEmpty() -> item(key = "status") {
                Text(if (filtering) "未找到匹配的$targetName" else "还没有$targetName",
                    Modifier.fillMaxWidth().padding(vertical = BadgerSpacing.md),
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary, style = MiuixTheme.textStyles.body2)
            }
            else -> items(options, key = { it.id }) { option ->
                BatchPickerOptionRow(option, option.id in checked, enabled, onToggle = { onToggle(option.id) })
            }
        }
    }
}

@Composable
private fun BatchPickerOptionRow(option: BatchOption, checked: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = BadgerSize.minimumTouchTarget)
        .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() })
        .padding(horizontal = BadgerSpacing.sm, vertical = BadgerSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(state = if (checked) ToggleableState.On else ToggleableState.Off, onClick = null,
            enabled = enabled, modifier = Modifier.clearAndSetSemantics {})
        option.color?.let { Box(Modifier.size(TagDotSize).clip(CircleShape).background(it)) }
        Column(Modifier.weight(1f)) {
            Text(option.name, style = MiuixTheme.textStyles.body1)
            if (!option.description.isNullOrBlank()) Text(option.description, style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}

@Composable
private fun BatchPickerCreateRow(
    targetName: String, name: String, expanded: Boolean, busy: Boolean, creation: BatchTargetCreation,
    onExpand: () -> Unit, onNameChange: (String) -> Unit, onCreate: () -> Unit,
) {
    if (!expanded) {
        BadgerTextAction("新建$targetName", enabled = !busy, onClick = onExpand)
        return
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
        TextField(value = name, onValueChange = onNameChange, label = "新${targetName}名称",
            modifier = Modifier.weight(1f), enabled = !busy, singleLine = true)
        TextButton(text = if (creation == BatchTargetCreation.Creating) "创建中…" else "创建",
            enabled = name.isNotBlank() && !busy, onClick = onCreate)
    }
    if (creation == BatchTargetCreation.Failed) BatchPickerError("创建失败，请重试")
}

@Composable
private fun BatchPickerError(message: String) {
    Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MiuixTheme.colorScheme.error)
}

@Composable
private fun BatchPickerButtons(
    action: String, busy: Boolean, applying: Boolean, hasSelection: Boolean,
    onDismiss: () -> Unit, onConfirm: () -> Unit,
) {
    val insideMargin = PaddingValues(horizontal = BadgerSpacing.sm, vertical = BadgerSpacing.xs)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md),
        verticalAlignment = Alignment.CenterVertically) {
        TextButton(text = "取消", onClick = onDismiss, enabled = !busy, modifier = Modifier.weight(1f),
            minHeight = BadgerSize.minimumTouchTarget, insideMargin = insideMargin)
        TextButton(text = if (applying) "正在添加…" else action, onClick = onConfirm,
            enabled = !busy && hasSelection, modifier = Modifier.weight(1f), minHeight = BadgerSize.minimumTouchTarget,
            insideMargin = insideMargin, colors = ButtonDefaults.textButtonColorsPrimary())
    }
}
