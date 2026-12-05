package top.mcxiafeng.badger.pages.settings

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.ui.components.BadgerColorHexState
import top.mcxiafeng.badger.ui.components.BadgerColorPicker
import top.mcxiafeng.badger.ui.components.BadgerColorPresets
import top.mcxiafeng.badger.ui.components.DialogButtonRow
import top.mcxiafeng.badger.ui.components.TextEditingWindowDialog
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.designsystem.continuousClip
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
internal fun TagManagerEditorDialog(
    tag: Tag?, busy: Boolean, error: String?, onDismiss: () -> Unit,
    onSave: (String, Long, Boolean) -> Unit,
) {
    var name by rememberSaveable(tag?.id) { mutableStateOf(tag?.name.orEmpty()) }
    val color = rememberSaveable(tag?.id, saver = BadgerColorHexState.Saver) {
        BadgerColorHexState(Color(tag?.color ?: TAG_DEFAULT_COLOR))
    }
    var customExpanded by rememberSaveable(tag?.id) { mutableStateOf(false) }
    var showDot by rememberSaveable(tag?.id) { mutableStateOf(tag?.showDot ?: true) }
    val dismiss = { if (!busy) onDismiss() }
    BackHandler(enabled = busy) {}
    TextEditingWindowDialog(show = true, title = if (tag == null) "新建标签" else "编辑标签",
        onDismissRequest = dismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.lg)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
                TextField(value = name, onValueChange = { name = it }, label = "标签名称",
                    singleLine = true, enabled = !busy, cornerRadius = BadgerRadius.surface,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "标签名称" })
                TagManagerColors(color, customExpanded, { customExpanded = it }, enabled = !busy)
                TagManagerDotSwitch(showDot, !busy) { showDot = it }
                if (error != null) Text(error, color = MiuixTheme.colorScheme.error,
                    style = MiuixTheme.textStyles.body2,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            DialogButtonRow(positiveText = if (busy) "保存中…" else if (tag == null) "创建" else "保存",
                positiveEnabled = name.isNotBlank() && color.isValid && !busy,
                onNegative = dismiss, onPositive = { onSave(name.trim(), color.color.toArgbLong(), showDot) })
        }
    }
}

@Composable
private fun TagManagerDotSwitch(checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = BadgerSize.minimumTouchTarget)
        .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
        Text("显示色点", style = MiuixTheme.textStyles.body1, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled,
            modifier = Modifier.clearAndSetSemantics {})
    }
}

@Composable
internal fun TagManagerDeleteDialog(tags: List<Tag>, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    WindowDialog(show = true, title = if (tags.size == 1) "删除标签" else "删除 ${tags.size} 个标签",
        onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.lg)) {
            LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = BadgerSize.avatarPageSize),
                verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
                item {
                    Text("这些标签会从所有联系人上移除，联系人资料保留。删除后无法撤销。",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
                items(tags, key = { it.id }) { tag ->
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
                        TagManagerColorDot(tag.color)
                        Text(tag.name, style = MiuixTheme.textStyles.body1)
                    }
                }
            }
            DialogButtonRow(positiveText = "删除", isDestructive = true,
                onNegative = onDismiss, onPositive = onConfirm)
        }
    }
}

@Composable
internal fun TagManagerMergePicker(
    source: Tag, tags: List<Tag>, onDismiss: () -> Unit, onPick: (Tag) -> Unit,
) {
    var query by rememberSaveable(source.id) { mutableStateOf("") }
    var selected by remember(source.id) { mutableStateOf<Tag?>(null) }
    selected?.let { target ->
        TagManagerMergeConfirmation(source, target, onDismiss = {
            selected = null
            Log.d("TagManagerDialogsTester", "Return to merge target selection")
        }, onConfirm = { onPick(target) })
        return
    }
    val candidates = remember(tags, source.id, query) {
        tags.filter { it.id != source.id && it.name.contains(query.trim(), ignoreCase = true) }
    }
    TextEditingWindowDialog(show = true, title = "合并到其他标签", onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
            TextField(value = query, onValueChange = { query = it }, label = "搜索目标标签",
                singleLine = true, modifier = Modifier.fillMaxWidth(), cornerRadius = BadgerRadius.surface)
            if (candidates.isEmpty()) Text("没有可选的标签", style = MiuixTheme.textStyles.body2,
                modifier = Modifier.weight(1f, fill = false).padding(vertical = BadgerSpacing.lg))
            else LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = BadgerSize.avatarPageSize)) {
                item {
                    Text("将「${source.name}」合并到", style = MiuixTheme.textStyles.body2,
                        modifier = Modifier.padding(BadgerSpacing.lg))
                }
                items(candidates, key = { it.id }) { tag ->
                    BasicComponent(title = tag.name, startAction = { TagManagerColorDot(tag.color) },
                        onClick = {
                            selected = tag
                            Log.d("TagManagerDialogsTester", "Selected merge target id=${tag.id}")
                        })
                }
            }
            TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun TagManagerMergeConfirmation(
    source: Tag, target: Tag, onDismiss: () -> Unit, onConfirm: () -> Unit,
) {
    WindowDialog(show = true, title = "确认合并", onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.lg)) {
            Text("将「${source.name}」合并到「${target.name}」。联系人会改用目标标签，原标签将被删除，无法撤销。",
                style = MiuixTheme.textStyles.body1,
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()))
            DialogButtonRow(negativeText = "重新选择", positiveText = "合并",
                onNegative = onDismiss, onPositive = onConfirm)
        }
    }
}

@Composable
internal fun TagManagerColorDialog(onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val color = rememberSaveable(saver = BadgerColorHexState.Saver) { BadgerColorHexState(Color(TAG_DEFAULT_COLOR)) }
    var customExpanded by rememberSaveable { mutableStateOf(false) }
    TextEditingWindowDialog(show = true, title = "修改标签颜色", onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.lg)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                TagManagerColors(color, customExpanded, { customExpanded = it })
            }
            DialogButtonRow(positiveText = "应用", positiveEnabled = color.isValid,
                onNegative = onDismiss, onPositive = { onPick(color.color.toArgbLong()) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagManagerColors(
    draft: BadgerColorHexState,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("标签颜色", style = MiuixTheme.textStyles.body2, modifier = Modifier.weight(1f))
            TextButton(text = if (expanded) "收起自定义颜色" else "自定义颜色", enabled = enabled,
                onClick = {
                    onExpandedChange(!expanded)
                    Log.d("TagManagerDialogsTester", "Custom color expanded=${!expanded}")
                })
        }
        FlowRow(Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
            BadgerColorPresets.forEach { (name, value) ->
                TagManagerSwatch(name, value, draft.color.toArgbLong() == value, enabled) {
                    draft.select(Color(value))
                    onExpandedChange(false)
                }
            }
        }
        if (expanded) BadgerColorPicker(state = draft, enabled = enabled)
    }
}

@Composable
private fun TagManagerSwatch(name: String, value: Long, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val color = remember(value) { Color(value) }
    val foreground = remember(color) { if (color.luminance() > COLOR_LIGHT_THRESHOLD) Color.Black else Color.White }
    Box(Modifier.size(BadgerSize.minimumTouchTarget).continuousClip(CircleShape).background(color)
        .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
        if (selected) Icon(Icons.Default.Check, null, tint = foreground)
    }
}

private const val TAG_DEFAULT_COLOR = 0xFF1976D2L
// 黑白对比度相等时的相对亮度；选择对比度更高的勾号前景。
private const val COLOR_LIGHT_THRESHOLD = 0.179f
