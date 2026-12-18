package top.mcxiafeng.badger.pages.person.contact

import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Icon
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.size
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import top.mcxiafeng.badger.data.repository.LocalRegionRow
import top.mcxiafeng.badger.ui.components.BadgerTextAction
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val REGION_EDITOR_TAG = "RegionEditorTester"
private const val BLANK_VALUE_LABEL = "（空白）"
private const val LOOKUP_ENTRY_LABEL = "按行政区划选择"
private const val CONFIGURE_ENTRY_LABEL = "配置高德地图 Key"
private val FIELD_ICON_SIZE = 20.dp

/**
 * 地区编辑页正文。
 *
 * 国家或地区从目录中选择（点击行进入可搜索的目录页）；省 / 市 / 州手动填写，或按行政区划逐级选择。
 * 这里的改动都只写入草稿，点顶栏「保存」才提交。
 */
@Composable
internal fun RegionEditor(
    state: ContactLocalFieldsState,
    draft: LocalFieldDraft,
    editor: ContactLocalFieldsViewModel,
    countryFocus: FocusRequester,
    onCatalog: (Long?) -> Unit,
    onLookup: () -> Unit,
    onConfigure: () -> Unit,
) {
    val enabled = !state.busy && !state.unavailable
    Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.lg)) {
        CountryGroup(draft, enabled, editor, countryFocus, onCatalog)
        if (draft.countryChangedWithExistingRegion) {
            EditorNote("国家或地区已更改，省 / 市 / 州没有随之更改。", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        LocalRegionGroup(draft, state, enabled, editor, onLookup, onConfigure)
    }
}

/** 国家或地区：每条已保存的值一行，点击进入目录页替换；没有值时提供「选择」入口。 */
@Composable
private fun CountryGroup(
    draft: LocalFieldDraft,
    enabled: Boolean,
    editor: ContactLocalFieldsViewModel,
    countryFocus: FocusRequester,
    onCatalog: (Long?) -> Unit,
) {
    val rows = draft.base.country.rows
    val editableRows = rows.filter(LocalRegionRow::editable)
    val clearedRows = editableRows.filter { draft.isCleared(RegionPart.Country, it.value.id) }
    // 一个 FocusRequester 只能挂在一个节点上：优先挂到第一条可编辑且未被清空的行，没有这样的行时挂到撤销动作上。
    val focusRow = editableRows.firstOrNull { it !in clearedRows }?.value?.id
    Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
        EditorHeading(RegionPart.Country.label)
        when {
            draft.country.clearAll -> {
                EditorNote("保存后清空全部国家或地区")
                EditorAction("撤销清空全部国家或地区", enabled, modifier = Modifier.focusRequester(countryFocus)) {
                    editor.change { it.undo(RegionPart.Country) }
                }
            }
            rows.isEmpty() && draft.base.country.insertDefinition == null -> EditorNote("国家或地区已停用或不可用")
            else -> {
                Card {
                    CountryRows(draft, rows, clearedRows.map { it.value.id }.toSet(), focusRow, enabled, countryFocus, onCatalog)
                }
                CountryActions(draft, editableRows.size == rows.size, clearedRows, focusRow == null, enabled, editor, countryFocus)
            }
        }
    }
}

@Composable
private fun CountryRows(
    draft: LocalFieldDraft,
    rows: List<LocalRegionRow>,
    clearedIds: Set<Long>,
    focusRow: Long?,
    enabled: Boolean,
    countryFocus: FocusRequester,
    onCatalog: (Long?) -> Unit,
) {
    rows.forEach { row ->
        key(row.value.id) {
            val id = row.value.id
            val original = row.value.value
            val value = draft.text(RegionPart.Country, id) ?: original
            val focusModifier = if (id == focusRow) Modifier.focusRequester(countryFocus) else Modifier
            when {
                !row.editable -> BasicComponent(title = displayRegionValue(original))
                id in clearedIds -> BasicComponent(title = displayRegionValue(original), summary = "保存后清空")
                else -> {
                    // 换了国家后，行里的新旧值用淡入淡出交接，而不是文字突然跳变。
                    val shown = CountryRowLabel(displayRegionValue(value), originalSummary(original).takeIf { value != original })
                    Crossfade(targetState = shown, animationSpec = tween(BadgerMotion.DURATION_BASE), label = "country row") { row ->
                        ArrowPreference(
                            title = row.title,
                            summary = row.summary,
                            enabled = enabled,
                            modifier = focusModifier,
                            onClick = {
                                Log.d(REGION_EDITOR_TAG, "打开国家或地区目录，valueId=$id")
                                onCatalog(id)
                            },
                        )
                    }
                }
            }
        }
    }
    if (rows.isEmpty()) {
        // 还没有国家的联系人：选好之后行里直接显示所选值，而不是继续显示「选择国家或地区」。
        val pending = draft.country.rows[null]
        ArrowPreference(
            title = pending?.let(::displayRegionValue) ?: "选择国家或地区",
            summary = "保存后新增".takeIf { pending != null },
            enabled = enabled,
            modifier = Modifier.focusRequester(countryFocus),
            onClick = {
                Log.d(REGION_EDITOR_TAG, "打开国家或地区目录，新增一条")
                onCatalog(null)
            },
        )
    }
}

@Composable
private fun CountryActions(
    draft: LocalFieldDraft,
    allEditable: Boolean,
    clearedRows: List<LocalRegionRow>,
    actionTakesFocus: Boolean,
    enabled: Boolean,
    editor: ContactLocalFieldsViewModel,
    countryFocus: FocusRequester,
) {
    // 所有行都被清空时，把焦点交给这里的第一个撤销动作。
    val pendingUndo = draft.base.country.rows.isEmpty() && draft.country.rows[null] != null
    val focusModifier = Modifier.focusRequester(countryFocus)
    val pendingModifier = if (actionTakesFocus) focusModifier else Modifier
    val firstClearedModifier = if (actionTakesFocus && !pendingUndo) focusModifier else Modifier
    FlowRow(horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
        AnimatedVisibility(visible = pendingUndo, enter = fadeIn(tween(BadgerMotion.DURATION_FAST)) +
            expandVertically(tween(BadgerMotion.DURATION_FAST)), exit = fadeOut(tween(BadgerMotion.DURATION_FAST)) +
            shrinkVertically(tween(BadgerMotion.DURATION_FAST))) {
            EditorAction("撤销选择", enabled, modifier = pendingModifier) { editor.change { it.undo(RegionPart.Country) } }
        }
        clearedRows.forEachIndexed { index, row ->
            EditorAction("撤销清空${displayRegionValue(row.value.value)}", enabled,
                modifier = if (index == 0) firstClearedModifier else Modifier) {
                editor.change { it.undoClear(RegionPart.Country, row.value.id) }
            }
        }
        if (draft.base.country.rows.size > 1 && allEditable) {
            EditorAction("清空全部国家或地区", enabled) { editor.change { it.clearAll(RegionPart.Country) } }
        }
    }
}

/** 省 / 市 / 州：直接填写，保留导入带来的多行数据与逐条清空、撤销。 */
@Composable
private fun LocalRegionGroup(
    draft: LocalFieldDraft,
    state: ContactLocalFieldsState,
    enabled: Boolean,
    editor: ContactLocalFieldsViewModel,
    onLookup: () -> Unit,
    onConfigure: () -> Unit,
) {
    val rows = draft.base.region.rows
    Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
        // 「按行政区划选择」放在标题行右端，不单独占一行，避免文字上下留白过大。
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            EditorHeading(RegionPart.Region.label)
            Spacer(Modifier.weight(1f))
            RegionLookupEntry(draft, state, enabled, onLookup, onConfigure)
        }
        when {
            draft.region.clearAll -> {
                EditorNote("保存后清空全部")
                EditorAction("撤销清空全部", enabled) { editor.change { it.undo(RegionPart.Region) } }
            }
            rows.isEmpty() && draft.base.region.insertDefinition == null -> EditorNote("已停用或不可用")
            rows.isEmpty() -> LocalRegionEntry(draft, null, enabled, editor)
            else -> {
                rows.forEach { row -> key(row.value.id) { LocalRegionEntry(draft, row, enabled, editor) } }
                if (rows.size > 1 && rows.all(LocalRegionRow::editable)) {
                    EditorAction("清空全部", enabled) { editor.change { it.clearAll(RegionPart.Region) } }
                }
            }
        }
    }
}

@Composable
private fun LocalRegionEntry(
    draft: LocalFieldDraft,
    row: LocalRegionRow?,
    enabled: Boolean,
    editor: ContactLocalFieldsViewModel,
) {
    val id = row?.value?.id
    val original = row?.value?.value
    val value = draft.regionInput(id)
    if (row?.editable == false) {
        EditorNote("${displayRegionValue(original)}（不可编辑）")
        return
    }
    // 清空与撤销都放在输入框右侧，输入框下方不再有单独的文字行。
    val cleared = id != null && draft.isCleared(RegionPart.Region, id)
    val trailing: (@Composable () -> Unit)? = when {
        cleared -> ({
            FieldIconButton(Icons.Default.Restore, "撤销清空") { editor.change { it.undoClear(RegionPart.Region, id) } }
        })
        id != null -> ({
            FieldIconButton(Icons.Default.Close, "清空") { editor.change { it.update(RegionPart.Region, id, null) } }
        })
        else -> null
    }
    RegionTextField(
        label = RegionPart.Region.label,
        value = value.orEmpty(),
        enabled = enabled,
        placeholder = "保存后清空${displayRegionValue(original)}".takeIf { cleared },
        trailing = trailing,
    ) { input ->
        editor.change { it.update(RegionPart.Region, id, input.takeUnless { original == null && it.isEmpty() }) }
    }
    if (!cleared && original != null && (original.isBlank() || value != original)) EditorNote(originalSummary(original))
}

/** 输入框右侧的图标按钮，触控区不小于 48dp。 */
@Composable
private fun FieldIconButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) {
        Icon(icon, contentDescription = description, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.size(FIELD_ICON_SIZE))
    }
}

/**
 * 标题行右端的入口。配置了任一高德 Key（或本机已有国内区划）时是「按行政区划选择」；
 * 什么都没配置时直接给出「配置高德地图 Key」，点了进入设置页，不再只留一句说明。
 */
@Composable
private fun RegionLookupEntry(
    draft: LocalFieldDraft,
    state: ContactLocalFieldsState,
    enabled: Boolean,
    onLookup: () -> Unit,
    onConfigure: () -> Unit,
) {
    val country = draft.lookupCountry ?: return
    val catalog = state.catalog ?: return
    val lookupAvailable = catalog.domesticKeyConfigured || catalog.overseasKeyConfigured || catalog.domesticReady
    val label = if (lookupAvailable) LOOKUP_ENTRY_LABEL else CONFIGURE_ENTRY_LABEL
    // 标题行的入口文字只在两种说法之间切换，量一次高度就够，不必每次重组都重新测量。
    val style = MiuixTheme.textStyles.body2
    val measurer = rememberTextMeasurer()
    val lineHeight = remember(label) { measurer.measure(label, style = style).size.height }
    Text(
        text = label,
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.primary,
        // 排版高度只有一行文字，48dp 的触控区以文字为中心向上下延伸，不占版面空间。
        modifier = Modifier.layout { measurable, constraints ->
            val touchArea = measurable.measure(constraints)
            layout(touchArea.width, lineHeight) {
                touchArea.placeRelative(0, -(touchArea.height - lineHeight) / 2)
            }
        }.height(BadgerSize.minimumTouchTarget).clickable(enabled = enabled, role = Role.Button,
            onClickLabel = label, onClick = {
                Log.d(REGION_EDITOR_TAG, if (lookupAvailable) "打开行政区划选择，国家=$country" else "打开高德地图配置")
                if (lookupAvailable) onLookup() else onConfigure()
            }).wrapContentSize(Alignment.Center),
    )
}

@Composable
private fun RegionTextField(
    label: String,
    value: String,
    enabled: Boolean,
    placeholder: String?,
    trailing: (@Composable () -> Unit)?,
    onChange: (String) -> Unit,
) {
    TextField(value = value, onValueChange = onChange, enabled = enabled,
        label = placeholder.orEmpty(), useLabelAsPlaceholder = true, trailingIcon = trailing,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth().heightIn(min = BadgerSize.minimumTouchTarget)
            .semantics { contentDescription = label })
}

@Composable
private fun EditorHeading(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.semantics { heading() }, style = MiuixTheme.textStyles.subtitle)
}

@Composable
internal fun EditorNote(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

@Composable
internal fun EditorAction(
    text: String, enabled: Boolean = true, color: Color = MiuixTheme.colorScheme.primary,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    BadgerTextAction(text, onClick = onClick, modifier = modifier, enabled = enabled, color = color,
        style = MiuixTheme.textStyles.body2)
}

internal fun displayRegionRecords(rows: List<LocalRegionRow>, showLocks: Boolean = false): String =
    rows.mapIndexed { index, row ->
        val value = displayRegionValue(row.value.value)
        val label = if (rows.size > 1) "${index + 1}. $value" else value
        if (showLocks && !row.editable) "$label（不可编辑）" else label
    }.joinToString("\n").ifEmpty { "未设置" }

/** 国家行当前显示的标题与副标题。 */
private data class CountryRowLabel(val title: String, val summary: String?)

/** 库里的原文可能为空或只含空白：统一显示为「（空白）」，不向用户暴露「空字符串」这类说法。 */
internal fun displayRegionValue(raw: String?): String = if (raw.isNullOrBlank()) BLANK_VALUE_LABEL else raw

private fun originalSummary(original: String): String =
    if (original.isBlank()) "原值为空白" else "原值：$original"
