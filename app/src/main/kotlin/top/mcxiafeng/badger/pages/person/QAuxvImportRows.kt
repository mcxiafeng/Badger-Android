package top.mcxiafeng.badger.pages.person

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.data.QAuxvFriendEntry
import top.mcxiafeng.badger.data.QqImportDraft
import top.mcxiafeng.badger.data.QqSourceReport
import top.mcxiafeng.badger.network.PlatformNetworkMethods
import top.mcxiafeng.badger.ui.components.BadgerTextAction
import top.mcxiafeng.badger.ui.components.ContactAvatar
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerShapes
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.designsystem.continuousClip
import top.mcxiafeng.badger.ui.glass.scrollTopFade
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.CheckboxDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val MUTUAL_FRIEND_STATUS = 4
private const val FRIEND_AVATAR_SIZE = 48
private val MinInlineWidth = 224.dp
private val MinPinnedToolsWidth = 280.dp
private val MinPinnedToolsHeight = 288.dp // 选择栏、预览操作及至少两行好友
private val CheckRingWidth = 1.5.dp
private val MemberTextStart = BadgerSpacing.lg + FRIEND_AVATAR_SIZE.dp + BadgerSpacing.md

/** 窄窗放大文字后，标题和号码需要独占一行，不能与两侧操作继续挤占宽度。 */
@Composable
internal fun useStackedQqLayout(): Boolean =
    LocalWindowInfo.current.containerDpSize.width < MinInlineWidth * LocalDensity.current.fontScale

internal val qqContentPadding = PaddingValues(
    start = BadgerSpacing.lg, end = BadgerSpacing.lg,
    top = BadgerSpacing.scrollContentTopGap, bottom = BadgerSpacing.md,
)

@Composable
internal fun QqSelection(state: QAuxvImportUiState, vm: QAuxvImportViewModel, scroll: LazyListState) {
    val draft = requireNotNull(state.draft)
    val groups = remember(draft.source) { draft.source.entries.groupBy { it.group?.key } }
    val named = groups.keys.any { it != null }
    val count = draft.selectedUins.size
    LaunchedEffect(state.notice) { if (state.notice != null) scroll.scrollToItem(0) }
    val report = remember(draft.source.report) { draft.source.report.selectionSummary() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = LocalDensity.current.fontScale
        val pinned = maxWidth >= MinPinnedToolsWidth * scale && maxHeight >= MinPinnedToolsHeight * scale
        LaunchedEffect(pinned) { Log.d("QAuxvImportRowsTester", "选择栏固定=$pinned") }
        Column(Modifier.fillMaxSize()) {
            if (pinned) Box(Modifier.padding(horizontal = BadgerSpacing.lg)) {
                QqSelectionTools(state, draft, vm, named)
            }
            LazyColumn(Modifier.weight(1f).scrollTopFade(), state = scroll, contentPadding = qqContentPadding) {
                if (!pinned) item(key = "tools") { QqSelectionTools(state, draft, vm, named) }
                item(key = "source") {
                    state.notice?.let { QqNotice(it) }
                    val mailGroups = draft.source.report.mailGroupCount
                    QqSummary(if (mailGroups == null) draft.source.fileName else "QQ 邮箱 · $mailGroups 个分组")
                    if (report.isNotEmpty()) QqSummary(report)
                }
                groups.values.forEachIndexed { index, members ->
                    friendSection(index, members, state, vm, named)
                }
            }
            QqImportFooter(if (state.checking) "正在预览" else "预览导入（$count）", count > 0 && !state.checking,
                onClick = { vm.preview(draft) })
        }
    }
}

private fun QqSourceReport.selectionSummary(): String = buildList {
    if (duplicateRows > 0) add("合并 $duplicateRows 条重复记录")
    val excluded = buildList {
        if (conflictingUins > 0) add("$conflictingUins 个冲突号码")
        if (invalidRows > 0) add("$invalidRows 条无效记录")
    }
    if (excluded.isNotEmpty()) add("排除 ${excluded.joinToString("、")}")
    if (ungroupedFriends > 0) add("$ungroupedFriends 位未匹配到分组，已列入无分组好友")
}.joinToString("，")

@Composable
private fun QqSelectionTools(state: QAuxvImportUiState, draft: QqImportDraft, vm: QAuxvImportViewModel, named: Boolean) {
    val count = draft.selectedUins.size
    val total = draft.source.entries.size
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Box(Modifier.heightIn(min = BadgerSize.minimumTouchTarget), contentAlignment = Alignment.CenterStart) {
            Text("已选 $count / $total", Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MiuixTheme.textStyles.subtitle)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm)) {
            if (named) {
                BadgerTextAction("批量设置", { vm.assignments(draft, null, bulk = true) },
                    modifier = Modifier.panelAnchor((state.panel as? QqAssignmentPanel)?.bulk == true),
                    style = MiuixTheme.textStyles.body2, enabled = count > 0 && !state.checking)
            }
            BadgerTextAction(if (count == total) "全不选" else "全选", { vm.toggleGroup(draft) },
                style = MiuixTheme.textStyles.body2, enabled = !state.checking)
        }
    }
}

private fun LazyListScope.friendSection(
    index: Int,
    members: List<QAuxvFriendEntry>,
    state: QAuxvImportUiState,
    vm: QAuxvImportViewModel,
    named: Boolean,
) {
    val draft = requireNotNull(state.draft)
    val group = members.first().group
    val expanded = group == null || group.key in state.expanded
    item(key = "section-$index") {
        QqPanelPart(first = true, last = !expanded || group == null) {
            if (group != null) {
                val count = members.count { it.uin in draft.selectedUins }
                QqGroupHeading(group.name, expanded, count, members.size, !state.checking,
                    expand = { vm.expand(draft, group.key) }, select = { vm.toggleGroup(draft, group.key) })
            } else if (named) {
                Text("无分组好友", Modifier.padding(start = BadgerSpacing.lg, top = BadgerSpacing.md),
                    style = MiuixTheme.textStyles.title4, fontWeight = FontWeight.SemiBold)
            }
            QqAssignmentLink(state, draft, group?.key, group?.name ?: "无分组好友") {
                vm.assignments(draft, group?.key, bulk = false)
            }
        }
    }
    if (expanded) itemsIndexed(members, key = { _, entry -> entry.uin }) { position, entry ->
        val divider = if (position == 0) PaddingValues() else PaddingValues(start = MemberTextStart, end = BadgerSpacing.lg)
        QqPanelPart(first = group == null && position == 0, last = position == members.lastIndex, divider = divider) {
            QqSelectionRow(entry, entry.uin in draft.selectedUins, !state.checking) { vm.toggle(draft, entry.uin) }
        }
    }
}

@Composable
private fun QqGroupHeading(
    name: String, expanded: Boolean, count: Int, total: Int, enabled: Boolean, expand: () -> Unit, select: () -> Unit,
) {
    val state = when (count) {
        0 -> ToggleableState.Off
        total -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }
    Row(Modifier.fillMaxWidth().padding(start = BadgerSpacing.sm, end = BadgerSpacing.lg),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min = BadgerSize.minimumTouchTarget)
            .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = if (expanded) "收起" else "展开", onClick = expand),
            horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
            QqChevron(expanded)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm), itemVerticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MiuixTheme.textStyles.title4, fontWeight = FontWeight.SemiBold)
                Text("已选 $count/$total", style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
        Box(Modifier.size(BadgerSize.minimumTouchTarget)
            .semantics {
                contentDescription = "选择${name}的好友"
                stateDescription = when (state) {
                    ToggleableState.On -> "已全选"
                    ToggleableState.Off -> "未选中"
                    ToggleableState.Indeterminate -> "已选 $count 位，共 $total 位"
                }
            }
            .triStateToggleable(state, enabled = enabled, role = Role.Checkbox, onClick = select),
            contentAlignment = Alignment.CenterEnd) { QqCheck(state, enabled) }
    }
}

@Composable
private fun QqAssignmentLink(
    state: QAuxvImportUiState, draft: QqImportDraft, key: String?, groupName: String, onClick: () -> Unit,
) {
    val assignment = draft.assignments[key]
    val panel = state.panel as? QqAssignmentPanel
    val description = remember(assignment, state.options) {
        val folder = assignment?.collectionId?.let { id ->
            state.options.collections.find { it.id == id }?.let(state::collectionLabel) ?: "名片夹已失效"
        }
        val ids = assignment?.tagIds.orEmpty()
        val tags = if (ids.isEmpty()) null else {
            val names = state.options.tags.filter { it.id in ids }.associate { it.id to it.name }
            ids.joinToString("、") { names[it] ?: "标签已失效" }
        }
        listOfNotNull(folder, tags).joinToString(" · ")
    }
    val onlyTags = assignment?.collectionId == null && description.isNotEmpty()
    Row(Modifier.fillMaxWidth().heightIn(min = BadgerSize.minimumTouchTarget)
        .panelAnchor(panel != null && !panel.bulk && key in panel.keys)
        .semantics { contentDescription = "$groupName 名片夹与标签 $description".trimEnd() }
        .clickable(enabled = !state.checking, role = Role.Button, onClickLabel = "设置名片夹与标签", onClick = onClick)
        .padding(start = if (key == null) BadgerSpacing.lg else BadgerSpacing.xl + BadgerSpacing.lg, end = BadgerSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (onlyTags) Icons.AutoMirrored.Outlined.Label else Icons.Outlined.FolderOpen, null,
            Modifier.size(BadgerSpacing.lg), tint = MiuixTheme.colorScheme.primary)
        Text(description.ifEmpty { "名片夹与标签" }, Modifier.weight(1f, fill = false),
            style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.primary)
        QqChevron()
    }
}

@Composable
private fun QqSelectionRow(entry: QAuxvFriendEntry, checked: Boolean, enabled: Boolean, toggle: () -> Unit) {
    val stacked = useStackedQqLayout()
    Column(Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = { toggle() })
        .padding(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.md)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md),
            verticalAlignment = Alignment.CenterVertically) {
            QqAvatar(entry.displayName, url = PlatformNetworkMethods.qqFallbackAvatarUrl(entry.uin.toString()))
            Column(Modifier.weight(1f)) {
                Text(entry.displayName, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold)
                if (!stacked) QqSelectionAccount(entry)
            }
            QqCheck(if (checked) ToggleableState.On else ToggleableState.Off, enabled)
        }
        if (stacked) QqSelectionAccount(entry)
    }
}

@Composable
private fun QqSelectionAccount(entry: QAuxvFriendEntry) {
    QqSummary("QQ ${entry.uin}")
    if (entry.status > 0 && entry.status != MUTUAL_FRIEND_STATUS) QqSummary(entry.statusLabel)
}

@Composable
internal fun QqCheck(state: ToggleableState, enabled: Boolean = true) {
    val colors = MiuixTheme.colorScheme
    val outline = if (enabled && state == ToggleableState.Off) {
        Modifier.border(CheckRingWidth, colors.onSurfaceVariantSummary, CircleShape)
    } else Modifier
    Checkbox(state, onClick = null, enabled = enabled, modifier = outline.clearAndSetSemantics {},
        colors = CheckboxDefaults.checkboxColors(uncheckedBackgroundColor = colors.surfaceContainer))
}

@Composable
internal fun QqAvatar(name: String, path: String? = null, url: String? = null, size: Int = FRIEND_AVATAR_SIZE) {
    val safeName = if (name.hashCode() == Int.MIN_VALUE) name.take(1) else name
    ContactAvatar(name = safeName, avatarPath = path?.takeIf { it.startsWith('/') }, avatarUrl = url, size = size,
        modifier = Modifier.clearAndSetSemantics {})
}

@Composable
internal fun QqChevron(expanded: Boolean = false) {
    Icon(if (expanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowRight, null,
        Modifier.size(BadgerRadius.icon), tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

/** Shape only the exposed ends of each section, keeping every member independently lazy. */
@Composable
internal fun QqPanelPart(
    first: Boolean,
    last: Boolean,
    divider: PaddingValues = PaddingValues(horizontal = BadgerSpacing.lg),
    content: @Composable () -> Unit,
) {
    val top = if (first) BadgerRadius.card else 0.dp
    val bottom = if (last) BadgerRadius.card else 0.dp
    val shape = remember(top, bottom) { BadgerShapes.corners(top, top, bottom, bottom) }
    Column(Modifier.fillMaxWidth().padding(top = if (first) BadgerSpacing.cardGap else 0.dp)
        .continuousClip(shape).background(MiuixTheme.colorScheme.surfaceContainer)) {
        if (!first) HorizontalDivider(Modifier.padding(divider))
        content()
    }
}

@Composable
internal fun QqSummary(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}
