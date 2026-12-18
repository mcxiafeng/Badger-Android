package top.mcxiafeng.badger.pages.person.contact

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.hilt.navigation.compose.hiltViewModel
import top.mcxiafeng.badger.ui.components.DialogButtonRow
import top.mcxiafeng.badger.ui.components.destructiveTextButtonColors
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.mcxiafeng.badger.ui.glass.TopAppBar
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/** [Discard] 是叠在编辑页上的弹窗；国家目录和行政区划选择是比编辑页更深一层的页面。 */
private sealed interface EditorOverlay {
    data object Discard : EditorOverlay
    data class CountryCatalog(val valueId: Long?) : EditorOverlay
    data class DistrictPicker(val country: String) : EditorOverlay
}

@Composable
internal fun ContactLocalFieldsEditor(
    state: ContactLocalFieldsState,
    draft: LocalFieldDraft,
    editor: ContactLocalFieldsViewModel,
    onSaved: () -> Unit,
    onConfigureGaode: () -> Unit,
) {
    var overlay by remember { mutableStateOf<EditorOverlay?>(null) }
    val current = overlay
    val countryRowFocus = remember { FocusRequester() }
    var returnFocusToCountry by remember { mutableStateOf(false) }
    LaunchedEffect(current) {
        when {
            current is EditorOverlay.CountryCatalog -> returnFocusToCountry = true
            returnFocusToCountry -> {
                returnFocusToCountry = false
                runCatching { countryRowFocus.requestFocus() }
                    .onFailure { Log.w(TAG, "国家或地区行的焦点恢复失败", it) }
            }
        }
    }
    val page = current as? EditorOverlay.CountryCatalog ?: current as? EditorOverlay.DistrictPicker
    val bodyScroll = rememberScrollState()
    LaunchedEffect(state.error) { if (state.error != null) bodyScroll.scrollTo(0) }
    val keyboard = LocalSoftwareKeyboardController.current
    val openOverlay: (EditorOverlay) -> Unit = {
        keyboard?.hide()
        overlay = it
        Log.d(TAG, "已打开地区编辑子层，type=${it.javaClass.simpleName}")
    }
    // 保存事务期间拦截返回，避免用户以为取消了但数据库仍提交。
    val leave: () -> Unit = {
        if (!state.busy) {
            if (draft.dirty) openOverlay(EditorOverlay.Discard) else editor.close()
        }
    }
    BackHandler(enabled = current == null, onBack = leave)
    // 国家目录和行政区划选择是更深一层，进入与返回带转场；子页打开时返回键由子页自己处理。
    PageLayerSwitch(page, depth = { if (it == null) EDITOR_DEPTH else SUBPAGE_DEPTH }, contentKey = { it?.javaClass }) { showing ->
        when (showing) {
            is EditorOverlay.CountryCatalog -> CountryCatalogLayer(showing.valueId, state, draft, editor) { overlay = null }
            is EditorOverlay.DistrictPicker -> DistrictPickerLayer(showing.country, draft, editor) { overlay = null }
            EditorOverlay.Discard, null -> EditorPage(state, draft, editor, countryRowFocus, bodyScroll, leave, onSaved, openOverlay, onConfigureGaode)
        }
    }
    if (current == EditorOverlay.Discard) {
        DiscardEditorDialog(onContinue = { overlay = null }) { overlay = null; editor.close() }
    }
}

@Composable
private fun EditorPage(
    state: ContactLocalFieldsState,
    draft: LocalFieldDraft,
    editor: ContactLocalFieldsViewModel,
    countryRowFocus: FocusRequester,
    bodyScroll: ScrollState,
    onLeave: () -> Unit,
    onSaved: () -> Unit,
    openOverlay: (EditorOverlay) -> Unit,
    onConfigureGaode: () -> Unit,
) {
    Scaffold(modifier = Modifier.contactForeground(true), topEffects = false, topBar = {
        EditorTopBar(state.busy, draft.dirty && draft.valid && state.conflict == null && !state.unavailable, onLeave) {
            // The current EditText callback already supplied the composing text to the draft.
            // Keep input focus on a failed save so the user can make corrections in place.
            Log.d(TAG, "已请求保存国家与地区")
            editor.save(onSaved)
        }
    }) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding()
            .verticalScroll(bodyScroll).padding(horizontal = BadgerSpacing.lg)
            .padding(top = BadgerSpacing.scrollContentTopGap, bottom = BadgerSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(BadgerSpacing.lg)) {
            EditorFeedback(state, draft, editor::startOver)
            RegionEditor(state, draft, editor, countryRowFocus,
                onCatalog = { openOverlay(EditorOverlay.CountryCatalog(it)) },
                onLookup = { draft.lookupCountry?.let { openOverlay(EditorOverlay.DistrictPicker(it)) } },
                onConfigure = onConfigureGaode)
        }
    }
}

/** 国家或地区目录页：选择或清空只更新草稿，返回后回到编辑页。 */
@Composable
private fun CountryCatalogLayer(
    valueId: Long?,
    state: ContactLocalFieldsState,
    draft: LocalFieldDraft,
    editor: ContactLocalFieldsViewModel,
    dismiss: () -> Unit,
) {
    val pick: (String?) -> Unit = { value ->
        editor.change { it.update(RegionPart.Country, valueId, value) }
        dismiss()
    }
    CountryPickerPage(
        currentValue = draft.text(RegionPart.Country, valueId),
        enabled = !state.busy && !state.unavailable,
        onPick = pick,
        onClear = if (valueId != null) ({ pick(null) }) else null,
        onBack = dismiss,
    )
}

/** 行政区划选择页：对勾把选中的地区写进草稿，返回箭头不改动草稿。 */
@Composable
private fun DistrictPickerLayer(country: String, draft: LocalFieldDraft, editor: ContactLocalFieldsViewModel, dismiss: () -> Unit) {
    val viewModel: RegionPickerViewModel = hiltViewModel()
    val state by viewModel.state.collectAsState()
    val regionId = draft.base.region.rows.singleOrNull()?.value?.id
    val verifiedPath = when {
        draft.path.isNotEmpty() -> draft.path
        draft.country.rows.isEmpty() && draft.region.rows.isEmpty() -> draft.base.verifiedPath
        else -> emptyList()
    }
    LaunchedEffect(viewModel) { viewModel.load(country, draft.regionInput(regionId), verifiedPath) }
    DisposableEffect(viewModel) { onDispose { viewModel.reset() } }
    val selection = state.selection
    DistrictPickerPage(
        state = state,
        onQueryChange = viewModel::search,
        onPick = viewModel::pick,
        onBackTo = viewModel::backTo,
        onPickResult = viewModel::pickResult,
        onRetry = viewModel::retry,
        onBack = dismiss,
        onConfirm = {
            selection?.let { picked -> editor.change { it.update(RegionPart.Region, regionId, picked.name, picked.path) } }
            dismiss()
        },
    )
}

/**
 * 顶栏右侧用对勾图标保存，只有做了改动且内容合法时才可点，避免「没改也能点保存」让人误以为已经保存了国家选择。
 * 图标不占标题的宽度，窄屏和大字号下不再需要把保存按钮挪到第二行。
 */
@Composable
private fun EditorTopBar(busy: Boolean, canSave: Boolean, onBack: () -> Unit, onSave: () -> Unit) {
    TopAppBar(title = "编辑地区", navigationIcon = {
        IconButton(onClick = onBack, enabled = !busy,
            minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
        }
    }, actions = {
        ConfirmCheckAction(enabled = canSave, busy = busy, description = "保存", onClick = onSave)
    })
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
    val reason = draft.validationReason
    if (state.error == null && latest == null && reason == null) return
    Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
        reason?.let {
            Text(it, style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        state.error?.let {
            Text(it, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (latest != null) {
            EditorNote("最新国家或地区\n${displayRegionRecords(latest.country.rows)}")
            EditorNote("最新省 / 市 / 州\n${displayRegionRecords(latest.region.rows)}")
            EditorAction("放弃草稿并重新编辑", onClick = startOver)
        }
    }
}

internal fun Modifier.contactForeground(foreground: Boolean): Modifier = if (foreground) this else
    clearAndSetSemantics { hideFromAccessibility() }
        .focusProperties { onEnter = { cancelFocusChange() } }.focusGroup()

private const val EDITOR_DEPTH = 0
private const val SUBPAGE_DEPTH = 1
private const val TAG = "ContactLocalFieldsEditorTester"
