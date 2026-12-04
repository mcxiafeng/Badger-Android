package top.mcxiafeng.badger.pages.person

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import top.mcxiafeng.badger.data.QAuxvConflictAction
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun QAuxvReviewContent(
    state: QAuxvImportUiState,
    onToggle: (Long) -> Unit,
    onToggleAll: () -> Unit,
    onContinue: () -> Unit,
    onChooseAction: (Long?, QAuxvConflictAction) -> Unit,
    onConfirm: () -> Unit,
) {
    val selectionScroll = rememberLazyListState()
    val conflictScroll = rememberLazyListState()
    val conflict = state.stage == QAuxvImportStage.Conflicts
    Column {
        QAuxvReviewTools(state, onToggleAll, onChooseAction)
        QAuxvReviewList(state, if (conflict) conflictScroll else selectionScroll,
            Modifier.weight(1f), onToggle, onChooseAction)
        QAuxvReviewFooter(state, if (conflict) onConfirm else onContinue)
    }
}

@Composable
private fun QAuxvReviewList(
    state: QAuxvImportUiState,
    scrollState: LazyListState,
    modifier: Modifier,
    onToggle: (Long) -> Unit,
    onChooseAction: (Long?, QAuxvConflictAction) -> Unit,
) {
    val conflict = state.stage == QAuxvImportStage.Conflicts
    val entries = if (conflict) state.conflicts else state.entries
    LazyColumn(state = scrollState, modifier = modifier,
        contentPadding = PaddingValues(top = BadgerSpacing.scrollContentTopGap, bottom = BadgerSpacing.md)) {
        item(key = "source") { QAuxvSourceFile(state.fileName) }
        state.notice?.let { notice -> item(key = "notice") {
            Text(notice, Modifier.padding(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.sm),
                style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.error)
        } }
        if (conflict) item(key = "counts") {
            Box(Modifier.padding(vertical = BadgerSpacing.md)) {
                QAuxvImportCounts(state.insertCount, state.replaceCount, state.skipCount)
            }
        }
        itemsIndexed(entries, key = { _, entry -> entry.uin }) { index, entry ->
            if (conflict) {
                QAuxvConflictRow(entry, state.avatarUrls[entry.uin], state.actions.getValue(entry.uin),
                    canReplace = (state.existing[entry.uin] ?: 0L) > 0L) { onChooseAction(entry.uin, it) }
            } else {
                QAuxvSelectionRow(entry, state.avatarUrls[entry.uin], entry.uin in state.checked,
                    entry.uin in state.existing) { onToggle(entry.uin) }
            }
            if (index < entries.lastIndex) HorizontalDivider(modifier = Modifier.padding(
                start = BadgerSpacing.lg + BadgerSize.minimumTouchTarget + BadgerSpacing.md,
                end = BadgerSpacing.lg))
        }
    }
}

@Composable
private fun QAuxvSourceFile(name: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
        Icon(Icons.Outlined.InsertDriveFile, null, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Text(name, style = MiuixTheme.textStyles.body2, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

@Composable
private fun QAuxvReviewTools(
    state: QAuxvImportUiState,
    onToggleAll: () -> Unit,
    onChooseAction: (Long?, QAuxvConflictAction) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
        if (state.stage == QAuxvImportStage.Conflicts) {
            Text("重复 ${state.conflicts.size} 位", Modifier.weight(1f), style = MiuixTheme.textStyles.subtitle)
            if (state.conflicts.size > 1) QAuxvActionPicker(state.actions.values.distinct().singleOrNull(),
                description = "批量设置重复项", label = "批量",
                canReplace = state.conflicts.all { (state.existing[it.uin] ?: 0L) > 0L },
                onChoose = { onChooseAction(null, it) })
        } else {
            Text("已选 ${state.checked.size} / ${state.entries.size}", Modifier.weight(1f),
                style = MiuixTheme.textStyles.subtitle)
            TextButton(text = if (state.checked.size == state.entries.size) "全不选" else "全选", onClick = onToggleAll)
        }
    }
}

@Composable
private fun QAuxvReviewFooter(state: QAuxvImportUiState, onConfirm: () -> Unit) {
    val conflict = state.stage == QAuxvImportStage.Conflicts
    Column(Modifier.fillMaxWidth().padding(BadgerSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
        if (conflict && state.replaceCount > 0) Text("将替换 ${state.replaceCount} 位联系人",
            style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        TextButton(
            text = when {
                conflict -> "确认导入"
                state.conflicts.isNotEmpty() -> "处理重复 (${state.conflicts.size})"
                else -> "导入 (${state.checked.size})"
            },
            onClick = onConfirm, enabled = state.checked.isNotEmpty(), modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.textButtonColorsPrimary(),
        )
    }
}
