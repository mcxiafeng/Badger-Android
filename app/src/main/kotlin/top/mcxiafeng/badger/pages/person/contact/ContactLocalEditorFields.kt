package top.mcxiafeng.badger.pages.person.contact

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import top.mcxiafeng.badger.data.repository.LocalRegionRow
import top.mcxiafeng.badger.ui.components.BadgerTextAction
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.RadioButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun RegionEditor(
    state: ContactLocalFieldsState,
    draft: LocalFieldDraft,
    editor: ContactLocalFieldsViewModel,
    onCatalog: (Long?) -> Unit,
    onLookup: () -> Unit,
) {
    val enabled = !state.busy && !state.unavailable
    RegionGroup(RegionPart.Country, draft, enabled, editor, onCatalog)
    ThinDivider()
    Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
        if (draft.regionDecisionRequired) RegionDecision(draft, enabled, editor::decideRegion)
        if (draft.existingRegion == ExistingRegionChoice.Clear && draft.regionDecisionRequired) {
            EditorNote("保存后清空全部本地地区")
            EditorAction("撤销清空全部本地地区", enabled) { editor.change { it.copy(existingRegion = null) } }
        }
        if (draft.editableRegion) {
            RegionGroup(RegionPart.Region, draft, enabled, editor)
            if (draft.needsNewRegion) EditorNote("填写或选择新地区后可保存。要沿用原值，请选择「保留」",
                Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            RegionLookupAction(draft, state, enabled, onLookup)
        }
    }
}

@Composable
private fun RegionLookupAction(draft: LocalFieldDraft, state: ContactLocalFieldsState, enabled: Boolean, onClick: () -> Unit) {
    val service = draft.gaodeService ?: return
    val configured = state.configuredGaodeServices ?: return
    if (service in configured) {
        EditorAction("查询${service.label}行政区划", enabled, onClick)
        EditorNote("查询会向高德发送所选国家名称或区划编码，并使用服务额度。")
    } else EditorNote("可手动填写，或在「设置 → 高德地图配置」中配置${service.label} Key 后查询。")
}

@Composable
internal fun GaodeDraftPicker(draft: LocalFieldDraft, country: String, editor: ContactLocalFieldsViewModel, dismiss: () -> Unit) {
    val regionId = draft.base.region.rows.singleOrNull()?.value?.id
    val verifiedPath = when {
        draft.path.isNotEmpty() -> draft.path
        draft.country.rows.isEmpty() && draft.region.rows.isEmpty() -> draft.base.verifiedPath
        else -> emptyList()
    }
    RegionPickerDialog(show = true, current = draft.regionInput(regionId), countryName = country, verifiedPath = verifiedPath,
        allowSavedNameLookup = draft.country.rows.isEmpty() && !draft.country.clearAll &&
            draft.region.rows.isEmpty() && !draft.region.clearAll && draft.path.isEmpty(),
        onDismiss = dismiss, onConfirm = { name, path ->
            editor.change { it.update(RegionPart.Region, regionId, name, path) }
            dismiss()
        })
}

@Composable
private fun RegionDecision(draft: LocalFieldDraft, enabled: Boolean, onChoice: (ExistingRegionChoice) -> Unit) {
    val rows = draft.base.region.rows
    val canRefill = rows.any(LocalRegionRow::editable)
    val canClear = rows.all(LocalRegionRow::editable)
    EditorHeading("原本地地区")
    EditorNote(displayRegionRecords(rows, showLocks = true))
    EditorNote("更改国家或上层地区后，选择如何处理原本地地区。")
    if (!canClear) EditorNote(if (canRefill) "有不可编辑的记录，无法清空全部。" else "原有记录不可编辑，可选择保留。")
    Column(Modifier.selectableGroup()) {
        EditorChoice("保留", draft.existingRegion == ExistingRegionChoice.Keep, enabled) { onChoice(ExistingRegionChoice.Keep) }
        if (canRefill) EditorChoice("重填", draft.existingRegion == ExistingRegionChoice.Edit, enabled) { onChoice(ExistingRegionChoice.Edit) }
        if (canClear) EditorChoice("清空", draft.existingRegion == ExistingRegionChoice.Clear, enabled) { onChoice(ExistingRegionChoice.Clear) }
    }
}

@Composable
private fun RegionGroup(
    part: RegionPart, draft: LocalFieldDraft, enabled: Boolean,
    editor: ContactLocalFieldsViewModel, onCatalog: ((Long?) -> Unit)? = null,
) {
    val rows = draft.baseline(part).rows
    val replacing = part == RegionPart.Region && draft.replacingRegion
    val groupLabel = if (replacing) "新本地地区" else part.label
    Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
        when {
            draft.change(part).clearAll -> {
                EditorNote("保存后清空全部${part.label}")
                EditorAction("撤销清空全部${part.label}", enabled) { editor.change { it.undo(part) } }
            }
            rows.isEmpty() && draft.baseline(part).insertDefinition == null -> EditorNote("${part.label}已停用或不可用")
            rows.isEmpty() -> RegionEntry(part, draft, null, groupLabel, enabled, editor, onCatalog)
            else -> {
                rows.forEachIndexed { index, row ->
                    if (!replacing || row.editable) key(row.value.id) {
                        RegionEntry(part, draft, row, regionRecordLabel(groupLabel, index, rows.size), enabled, editor, onCatalog)
                    }
                }
                if (rows.size > 1 && rows.all(LocalRegionRow::editable)) {
                    EditorAction("清空全部${part.label}", enabled) { editor.change { it.clearAll(part) } }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RegionEntry(
    part: RegionPart, draft: LocalFieldDraft, row: LocalRegionRow?, label: String, enabled: Boolean,
    editor: ContactLocalFieldsViewModel, onCatalog: ((Long?) -> Unit)?,
) {
    val id = row?.value?.id
    val original = row?.value?.value
    val replacing = part == RegionPart.Region && draft.replacingRegion
    val value = if (part == RegionPart.Region) draft.regionInput(id) else draft.text(part, id)
    if (row?.editable == false) {
        EditorNote("$label：${displayRegionValue(row.value.value)}（字段停用或不可编辑）")
        return
    }
    if (id != null && draft.isCleared(part, id)) {
        EditorNote("保存后清空$label")
        EditorAction("撤销清空$label", enabled) { editor.change { it.undoClear(part, id) } }
        return
    }
    EditorInput(label, value.orEmpty(), enabled) { input ->
        editor.change { it.update(part, id, input.takeUnless { original == null && it.isEmpty() }) }
    }
    if (!replacing && original != null && (original.isBlank() || value != original)) {
        EditorNote("原文：${displayRegionValue(original)}")
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
        if (onCatalog != null) {
            val action = if (draft.base.country.rows.size <= 1) "国家目录" else "从国家目录选择$label"
            EditorAction(action, enabled) { onCatalog(id) }
        }
        if (id != null && (!replacing || !value.isNullOrEmpty())) {
            EditorAction("清空$label", enabled) { editor.change { it.update(part, id, null) } }
        }
    }
}

@Composable
internal fun SpeciesEditor(draft: LocalFieldDraft, enabled: Boolean, update: (String?) -> Unit) {
    var query by remember { mutableStateOf("") }
    val value = draft.species
    val presets = remember(query) { speciesPresets.filter { it.matches(query) } }
    Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
        EditorInput("种族名称（可自定义）", value.orEmpty(), enabled, update)
        if (value != null) EditorAction("清空种族", enabled) { update(null) }
        else if (draft.base.species != null) EditorAction("撤销清空种族", enabled) { update(draft.base.species) }
        EditorNote(if (value == null && draft.base.species != null) "保存后清空种族 · 仅此设备" else "仅此设备")
    }
    Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
        EditorHeading("预设种族")
        RegionSearchField(query, { query = it }, label = "筛选预设")
        if (presets.isEmpty()) EditorNote("没有匹配的预设")
        Column(Modifier.selectableGroup()) {
            presets.forEach { preset ->
                key(preset.id) { EditorChoice(preset.label, value == preset.label, enabled) { update(preset.label) } }
            }
        }
    }
}

@Composable
private fun EditorInput(label: String, value: String, enabled: Boolean, onChange: (String) -> Unit) {
    EditorHeading(label, Modifier.semantics { hideFromAccessibility() })
    TextField(value = value, onValueChange = onChange, enabled = enabled,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth().heightIn(min = BadgerSize.minimumTouchTarget)
            .semantics { contentDescription = label })
}

@Composable
private fun EditorChoice(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = BadgerSize.minimumTouchTarget)
        .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .padding(horizontal = BadgerSpacing.sm, vertical = BadgerSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, enabled = enabled, onClick = null,
            modifier = Modifier.clearAndSetSemantics { hideFromAccessibility() })
        Text(text, style = MiuixTheme.textStyles.body1,
            color = if (enabled) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.disabledOnSurface)
    }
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
internal fun EditorAction(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    BadgerTextAction(text, onClick = onClick, enabled = enabled, style = MiuixTheme.textStyles.body2)
}

internal fun displayRegionRecords(rows: List<LocalRegionRow>, showLocks: Boolean = false): String =
    rows.mapIndexed { index, row ->
        val value = displayRegionValue(row.value.value)
        val label = if (rows.size > 1) "${index + 1}. $value" else value
        if (showLocks && !row.editable) "$label（不可编辑）" else label
    }.joinToString("\n").ifEmpty { "未设置" }

private fun regionRecordLabel(label: String, index: Int, size: Int) = if (size > 1) "$label ${index + 1}" else label

private fun displayRegionValue(raw: String) = when {
    raw.isEmpty() -> "空字符串"
    raw.isBlank() -> "仅空白字符"
    else -> raw
}

private data class SpeciesPreset(val id: String, val label: String, val aliases: List<String>) {
    fun matches(query: String): Boolean = (aliases + label).any { it.contains(query.trim(), ignoreCase = true) }
}

private val speciesPresets = listOf(
    SpeciesPreset("human", "人类", listOf("人", "智人", "human", "Homo sapiens")),
    SpeciesPreset("dog", "犬", listOf("狗", "家犬", "dog", "domestic dog")),
    SpeciesPreset("cat", "猫", listOf("貓", "家猫", "cat", "housecat", "domestic cat")),
    SpeciesPreset("fox", "狐狸", listOf("狐", "fox")),
    SpeciesPreset("wolf", "狼", listOf("wolf")),
    SpeciesPreset("dragon", "龙", listOf("龍", "dragon")),
    SpeciesPreset("hybrid", "混种", listOf("混合设定", "hybrid")),
)
