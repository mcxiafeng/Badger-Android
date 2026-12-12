package top.mcxiafeng.badger.pages.person

import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class SelectionDialog { COLLECTIONS, TAGS, DELETE }

@Composable
internal fun rememberSelectionActionsVisibility(visible: Boolean): MutableTransitionState<Boolean> =
    remember { MutableTransitionState(false) }.apply { targetState = visible }

@Composable
internal fun PersonSelectionActionBar(
    viewModel: PersonViewModel, selection: PersonSelectionState, visibility: MutableTransitionState<Boolean>,
    isActive: Boolean = true,
) {
    val visible = visibility.targetState
    var dialog by rememberSaveable(visible) { mutableStateOf<SelectionDialog?>(null) }
    val dismiss = {
        if (!selection.applying) {
            dialog = null
            viewModel.clearBatchPickerFeedback()
        }
    }
    AnimatedVisibility(
        visibleState = visibility,
        enter = fadeIn(tween(BadgerMotion.DURATION_FAST)),
        exit = fadeOut(tween(BadgerMotion.DURATION_FAST)),
        label = "contactBatchActions",
    ) {
        val enabled = visible && selection.actionsEnabled
        SelectionActionRow(visible, enabled, previewAction = {
            if (visible && isActive) PersonQqPreviewAction(viewModel, selection, enabled && dialog == null)
        }) { action ->
            if (dialog == null) {
                Log.d("PersonSelectionActionBarTester", "Open $action for ${selection.ids.size} contacts")
                dialog = action
            }
        }
    }
    if (!visible) return
    when (dialog) {
        SelectionDialog.COLLECTIONS -> {
            val collections by viewModel.pickerCollections.collectAsStateWithLifecycle()
            BatchCollectionPickerDialog(selection, collections, viewModel::createPickerCollection,
                viewModel::consumeCreatedBatchTarget, dismiss,
                viewModel::addSelectedToCollections)
        }
        SelectionDialog.TAGS -> {
            val tags by viewModel.pickerTags.collectAsStateWithLifecycle()
            BatchTagPickerDialog(selection, tags, viewModel::createPickerTag,
                viewModel::consumeCreatedBatchTarget, dismiss, viewModel::tagSelectedContacts)
        }
        SelectionDialog.DELETE -> PersonDeleteDialog(selection.ids.size, onDismiss = dismiss, onConfirm = {
            dismiss()
            viewModel.confirmSelectionDeletion()
        })
        null -> Unit
    }
}

@Composable
private fun SelectionActionRow(
    visible: Boolean, enabled: Boolean, previewAction: @Composable () -> Unit, onAction: (SelectionDialog) -> Unit,
) {
    val semantics = if (visible) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() }
    val insideMargin = PaddingValues(horizontal = BadgerSpacing.sm, vertical = BadgerSpacing.xs)
    Column(Modifier.fillMaxWidth().then(semantics).background(MiuixTheme.colorScheme.surfaceContainer)) {
        HorizontalDivider()
        previewAction()
        Row(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(text = "加入名片夹", onClick = { onAction(SelectionDialog.COLLECTIONS) },
                modifier = Modifier.weight(1f), enabled = enabled, minHeight = BadgerSize.minimumTouchTarget,
                insideMargin = insideMargin)
            TextButton(text = "添加标签", onClick = { onAction(SelectionDialog.TAGS) },
                modifier = Modifier.weight(1f), enabled = enabled, minHeight = BadgerSize.minimumTouchTarget,
                insideMargin = insideMargin)
            IconButton(onClick = { onAction(SelectionDialog.DELETE) }, enabled = enabled,
                minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) {
                Icon(Icons.Default.Delete, contentDescription = "删除所选联系人",
                    tint = if (enabled) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.disabledOnSecondaryVariant)
            }
        }
    }
}
