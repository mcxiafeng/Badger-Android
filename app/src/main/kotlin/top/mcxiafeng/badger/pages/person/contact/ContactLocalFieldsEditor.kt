package top.mcxiafeng.badger.pages.person.contact

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import top.mcxiafeng.badger.ui.components.DialogButtonRow
import top.mcxiafeng.badger.ui.components.destructiveTextButtonColors
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.mcxiafeng.badger.ui.glass.TopAppBar
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBarDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

private sealed interface EditorOverlay {
    data object Discard : EditorOverlay
    data object RegionLookup : EditorOverlay
    data class CountryCatalog(val valueId: Long?) : EditorOverlay
}

@Composable
internal fun ContactLocalFieldsEditor(
    state: ContactLocalFieldsState,
    draft: LocalFieldDraft,
    editor: ContactLocalFieldsViewModel,
    onSaved: () -> Unit,
) {
    var overlay by remember { mutableStateOf<EditorOverlay?>(null) }
    val bodyScroll = rememberScrollState()
    LaunchedEffect(state.error) { if (state.error != null) bodyScroll.scrollTo(0) }
    val keyboard = LocalSoftwareKeyboardController.current
    val openOverlay: (EditorOverlay) -> Unit = {
        keyboard?.hide()
        overlay = it
        Log.d(TAG, "已打开本机字段编辑子层，type=${it.javaClass.simpleName}")
    }
    val leave: () -> Unit = {
        if (!state.busy) {
            if (draft.dirty) openOverlay(EditorOverlay.Discard) else editor.close()
        }
    }
    BackHandler(enabled = overlay == null, onBack = leave)
    Scaffold(modifier = Modifier.contactForeground(overlay == null), topEffects = false, topBar = {
        EditorTopBar(draft.editor, state.busy, draft.valid && state.conflict == null && !state.unavailable, leave) {
            // The current EditText callback already supplied the composing text to the draft.
            // Keep input focus on a failed save so the user can make corrections in place.
            Log.d(TAG, "已请求保存本机字段，editor=${draft.editor}")
            editor.save(onSaved)
        }
    }) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding()
            .verticalScroll(bodyScroll).padding(horizontal = BadgerSpacing.lg)
            .padding(top = BadgerSpacing.scrollContentTopGap, bottom = BadgerSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(BadgerSpacing.lg)) {
            EditorFeedback(state, draft, editor::startOver)
            if (draft.editor == LocalEditor.Region) RegionEditor(state, draft, editor,
                onCatalog = { openOverlay(EditorOverlay.CountryCatalog(it)) }, onLookup = { openOverlay(EditorOverlay.RegionLookup) })
            else SpeciesEditor(draft, !state.busy) { value -> editor.change { it.copy(species = value) } }
        }
    }
    EditorOverlayContent(overlay, draft, editor) { overlay = null }
}

@Composable
private fun EditorTopBar(
    editor: LocalEditor, busy: Boolean, valid: Boolean, onBack: () -> Unit, onSave: () -> Unit,
) {
    val title = if (editor == LocalEditor.Region) "编辑地区" else "编辑种族"
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val textMeasurer = rememberTextMeasurer()
        val titleWidth = textMeasurer.measure(title, style = MiuixTheme.textStyles.title3, maxLines = 1).size.width
        val actionWidth = textMeasurer.measure("保存中", style = MiuixTheme.textStyles.body1, maxLines = 1).size.width
        val horizontalSpace = TopAppBarDefaults.TitlePadding * 2 + TopAppBarDefaults.NavigationIconPadding +
            TopAppBarDefaults.ActionIconPadding + BadgerSize.minimumTouchTarget + BadgerSpacing.lg * 2
        val stacked = with(LocalDensity.current) { maxWidth.toPx() < titleWidth + actionWidth + horizontalSpace.toPx() }
        val save: @Composable () -> Unit = {
            TextButton(if (busy) "保存中" else "保存", onClick = onSave, enabled = !busy && valid,
                minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget,
                colors = ButtonDefaults.textButtonColorsPrimary())
        }
        TopAppBar(title = title, navigationIcon = {
            IconButton(onClick = onBack, enabled = !busy,
                minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
        }, actions = { if (!stacked) save() }, bottomContent = {
            if (stacked) Row(Modifier.fillMaxWidth().padding(horizontal = BadgerSpacing.lg),
                horizontalArrangement = Arrangement.End) { save() }
        })
    }
}

@Composable
private fun EditorOverlayContent(
    overlay: EditorOverlay?, draft: LocalFieldDraft, editor: ContactLocalFieldsViewModel, dismiss: () -> Unit,
) {
    when (overlay) {
        null -> Unit
        EditorOverlay.Discard -> DiscardEditorDialog(dismiss) { dismiss(); editor.close() }
        is EditorOverlay.CountryCatalog -> CountryPickerDialog(show = true,
            current = draft.text(RegionPart.Country, overlay.valueId), onDismiss = dismiss, onConfirm = { name ->
                editor.change { it.update(RegionPart.Country, overlay.valueId, name) }
                dismiss()
            })
        EditorOverlay.RegionLookup -> draft.gaodeCountry?.let { GaodeDraftPicker(draft, it, editor, dismiss) }
    }
}

@Composable
private fun DiscardEditorDialog(onContinue: () -> Unit, onDiscard: () -> Unit) {
    WindowDialog(show = true, title = "放弃修改？", onDismissRequest = onContinue) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val measurer = rememberTextMeasurer()
            val textWidth = measurer.measure("继续编辑", style = MiuixTheme.textStyles.body1, maxLines = 1).size.width
            val stacked = with(LocalDensity.current) { maxWidth.toPx() <
                (textWidth + (BadgerSpacing.lg * 2).toPx()) * 2 + BadgerSpacing.sm.toPx() }
            if (stacked) Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
                TextButton("继续编辑", onClick = onContinue, modifier = Modifier.fillMaxWidth(), minHeight = BadgerSize.minimumTouchTarget)
                TextButton("放弃修改", onClick = onDiscard, modifier = Modifier.fillMaxWidth(), minHeight = BadgerSize.minimumTouchTarget,
                    colors = destructiveTextButtonColors())
            } else DialogButtonRow(negativeText = "继续编辑", positiveText = "放弃修改", isDestructive = true,
                onNegative = onContinue, onPositive = onDiscard)
        }
    }
}

@Composable
private fun EditorFeedback(state: ContactLocalFieldsState, draft: LocalFieldDraft, startOver: () -> Unit) {
    val latest = state.conflict
    if (state.error == null && latest == null) return
    Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
        state.error?.let {
            Text(it, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (latest != null) {
            if (draft.editor == LocalEditor.Region) {
                EditorNote("最新国家或上层地区\n${displayRegionRecords(latest.country.rows)}")
                EditorNote("最新本地地区\n${displayRegionRecords(latest.region.rows)}")
            } else EditorNote("最新种族\n${latest.species ?: "未设置"}")
            EditorAction("放弃草稿并重新编辑", onClick = startOver)
        }
    }
}

internal fun Modifier.contactForeground(foreground: Boolean): Modifier = if (foreground) this else
    clearAndSetSemantics { hideFromAccessibility() }
        .focusProperties { onEnter = { cancelFocusChange() } }.focusGroup()

private const val TAG = "ContactLocalFieldsEditorTester"
