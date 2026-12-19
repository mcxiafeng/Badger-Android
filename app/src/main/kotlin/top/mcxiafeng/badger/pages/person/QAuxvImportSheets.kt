package top.mcxiafeng.badger.pages.person

import android.util.Log
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Link
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import top.mcxiafeng.badger.data.QAuxvFriendEntry
import top.mcxiafeng.badger.data.QqImportTarget
import top.mcxiafeng.badger.data.QqTargetBlock
import top.mcxiafeng.badger.ui.components.BadgerSearchField
import top.mcxiafeng.badger.ui.components.BadgerTextAction
import top.mcxiafeng.badger.ui.components.BadgerTextActionEntry
import top.mcxiafeng.badger.ui.components.DialogButtonRow
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerShapes
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.designsystem.continuousClip
import top.mcxiafeng.badger.ui.glass.LocalAppDarkTheme
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowBottomSheet

private const val SHEET_TAG = "QAuxvImportSheetsTester"
private const val SHEET_AVATAR_SIZE = 40
private const val CHOICES_PER_BLOCK = 12
private const val CHOICE_TINT = 0.14f
private val ChoiceBorder = 1.dp
private val ChoiceShape = BadgerShapes.rounded(BadgerRadius.inner + BadgerSpacing.contactTagChipVerticalPadding)
private val SheetSide = BadgerSpacing.lg + BadgerSpacing.xs
private val MinPinnedSheetHeight = 224.dp

@Composable
internal fun Modifier.panelAnchor(open: Boolean): Modifier {
    val requester = remember { FocusRequester() }
    var wasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(open) {
        if (!open && wasOpen) requester.requestFocus()
        wasOpen = open
    }
    return focusRequester(requester)
}

@Composable
internal fun QqImportSheet(screen: State<QAuxvImportUiState>, vm: QAuxvImportViewModel) {
    val state = screen.value
    var exiting by remember(state.draft?.source?.batchId) { mutableStateOf<QqImportPanel?>(null) }
    SideEffect { if (state.panel != null) exiting = state.panel }
    val panel = state.panel ?: exiting
    val dismiss: () -> Unit = { if (panel != null && vm.state.value.panel === panel) vm.back() }
    WindowBottomSheet(show = state.panel != null, onDismissRequest = dismiss,
        insideMargin = DpSize(SheetSide, 0.dp), onDismissFinished = { exiting = null }) {
        QqSheetNavigationBar()
        // 在弹层组合内订阅页面状态，勾选和搜索后的点击绑定到当前显示的那次面板快照。
        val current = screen.value
        when (val shown = current.panel ?: exiting) {
            is QqAssignmentPanel -> QqAssignmentSheet(shown, current, vm, dismiss)
            is QqTargetPanel -> QqTargetSheet(shown, vm, dismiss)
            null -> Unit
        }
    }
}

/** 面板拥有独立的窗口，只同步该窗口的导航栏图标，不改宿主页面。 */
@Composable
private fun QqSheetNavigationBar() {
    val view = LocalView.current
    val dark = LocalAppDarkTheme.current
    LaunchedEffect(view, dark) {
        val window = (view.parent as? DialogWindowProvider)?.window
        if (window == null) {
            Log.d(SHEET_TAG, "导入面板窗口不可用，保留系统导航栏样式")
            return@LaunchedEffect
        }
        WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !dark
        Log.d(SHEET_TAG, "导入面板导航栏图标跟随主题，深色模式=$dark")
    }
}

/** Miuix 已消费 IME。可用高度不足时让标题和操作也随内容滚动，保留搜索框及最后一项的空间。 */
@Composable
private fun QqSheetLayout(
    title: String,
    dismiss: () -> Unit,
    query: String? = null,
    onScroll: (() -> Unit)? = null,
    actions: @Composable () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    val scroll = rememberLazyListState()
    BoxWithConstraints(Modifier.fillMaxWidth().semantics { paneTitle = title }
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).navigationBarsPadding()) {
        val pinned = maxHeight >= MinPinnedSheetHeight * LocalDensity.current.fontScale
        LaunchedEffect(pinned) { Log.d(SHEET_TAG, "面板=$title，固定首尾=$pinned") }
        LaunchedEffect(query) {
            if (query != null) scroll.scrollToItem(if (query.isBlank()) 0 else if (pinned) 1 else 2)
        }
        // 列表一旦开始滚动即关闭气泡，避免锚点跟随滞后。
        if (onScroll != null) LaunchedEffect(scroll) {
            snapshotFlow { scroll.isScrollInProgress }.collect { if (it) onScroll() }
        }
        Column(Modifier.fillMaxWidth()) {
            if (pinned) QqSheetHeading(title, dismiss)
            LazyColumn(Modifier.weight(1f, fill = false), state = scroll) {
                if (!pinned) item(key = "heading") { QqSheetHeading(title, dismiss) }
                content()
                if (!pinned) item(key = "actions") { QqSheetActions(actions) }
            }
            if (pinned) QqSheetActions(actions)
        }
    }
}

@Composable
private fun QqSheetHeading(title: String, dismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = BadgerSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MiuixTheme.textStyles.title3,
            fontWeight = FontWeight.SemiBold)
        IconButton(onClick = dismiss, minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) {
            Icon(Icons.Default.Close, "关闭")
        }
    }
}

@Composable
private fun QqSheetActions(actions: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = BadgerSpacing.lg), verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
        HorizontalDivider()
        actions()
    }
}

@Composable
private fun QqAssignmentSheet(
    panel: QqAssignmentPanel, state: QAuxvImportUiState, vm: QAuxvImportViewModel, dismiss: () -> Unit,
) {
    val options = state.options
    val title = if (panel.bulk) "批量设置" else "名片夹与标签"
    // 长按名片夹/标签弹出气泡菜单：气泡画在弹层自身布局里（非子窗口），
    // 避免真机上子窗口触发宿主内边距重派发导致面板布局跳动。
    // 宿主 Box 只占内容高度（fillMaxWidth），气泡覆盖层用 matchParentSize 跟随面板实际尺寸，不把面板撑成全屏。
    var deleting by remember { mutableStateOf<QqManageTarget?>(null) }
    var bubble by remember { mutableStateOf<QqBubbleAnchor?>(null) }
    var containerCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Box(Modifier.fillMaxWidth().onGloballyPositioned { containerCoordinates = it }) {
        QqSheetLayout(title, dismiss, onScroll = { bubble = null }, actions = {
            DialogButtonRow(positiveText = "应用", onNegative = dismiss,
                positiveEnabled = !panel.loading && panel.error == null, onPositive = { vm.applyAssignment(panel) })
        }) {
            item { QqSummary(panel.description) }
            when {
                panel.loading -> item { QqSummary("正在读取名片夹与标签") }
                else -> {
                    if (panel.error != null && panel.editor == null) item { QqNotice(panel.error) }
                    collectionChoices(panel, state, vm,
                        onCreate = { vm.openCreator(panel, QqManageKind.COLLECTION) },
                        onManage = { bubble = it })
                    item { QqSectionLabel(if (panel.bulk) "添加标签 · 可多选" else "标签 · 可多选") }
                    choiceBlocks(options.tags.size + 1, multiple = true) { index ->
                        val tag = options.tags.getOrNull(index)
                        if (tag == null) {
                            QqCreateChoice("新建标签", enabled = !panel.working) { vm.openCreator(panel, QqManageKind.TAG) }
                        } else {
                            val ids = panel.value.tagIds
                            val checked = tag.id in ids
                            QqChoice(tag.name, checked, multiple = true,
                                onManage = if (panel.working) null else { coords ->
                                    bubble = QqBubbleAnchor(QqManageTarget(tag.id, tag.name, QqManageKind.TAG), coords)
                                }) {
                                val next = panel.value.copy(tagIds = if (checked) ids - tag.id else ids + tag.id)
                                vm.editAssignment(panel, panel.copy(value = next))
                            }
                        }
                    }
                    item {
                        val scope = when {
                            panel.bulk -> "只添加勾选的标签，保留原有标签。"
                            null in panel.keys -> "只对选中的无分组好友生效。"
                            else -> "只对组内选中的好友生效。"
                        }
                        QqSummary(scope, Modifier.padding(vertical = BadgerSpacing.md))
                    }
                }
            }
        }
        bubble?.let { anchor ->
            Box(Modifier.matchParentSize()) {
                QqBubbleOverlay(
                    anchorBounds = { anchor.boundsIn(containerCoordinates) },
                    onDismiss = { bubble = null },
                    actions = listOf(
                        BadgerTextActionEntry(label = "重命名", onClick = { vm.openRenamer(panel, anchor.target) }),
                        BadgerTextActionEntry(label = "删除", destructive = true, onClick = { deleting = anchor.target }),
                    ),
                )
            }
        }
    }
    panel.editor?.let { edit ->
        QqNameEditorDialog(edit.kind, edit.initial, busy = panel.working, error = panel.error,
            onDismiss = { vm.closeEditor(panel) },
            onConfirm = { name ->
                when {
                    edit.id == null && edit.kind == QqManageKind.COLLECTION -> vm.createCollection(panel, name)
                    edit.id == null -> vm.createTag(panel, name)
                    edit.kind == QqManageKind.COLLECTION -> vm.renameCollection(panel, edit.id, name)
                    else -> vm.renameTag(panel, edit.id, name)
                }
            })
    }
    deleting?.let { target ->
        QqDeleteConfirmDialog(target,
            onDismiss = { deleting = null },
            onConfirm = {
                deleting = null
                if (target.kind == QqManageKind.COLLECTION) vm.deleteCollection(panel, target.id)
                else vm.deleteTag(panel, target.id)
            })
    }
}

private fun LazyListScope.collectionChoices(
    panel: QqAssignmentPanel, state: QAuxvImportUiState, vm: QAuxvImportViewModel,
    onCreate: () -> Unit, onManage: (QqBubbleAnchor) -> Unit,
) {
    val options = state.options
    item { QqSectionLabel("名片夹") }
    val fixed = if (panel.bulk) listOf(QQ_KEEP_FOLDER, QQ_NO_FOLDER) else listOf(QQ_NO_FOLDER)
    choiceBlocks(fixed.size + options.collections.size + 1, multiple = false) { index ->
        if (index < fixed.size) {
            val keep = panel.bulk && index == 0
            val selected = if (keep) panel.keepCollection else !panel.keepCollection && panel.value.collectionId == null
            QqChoice(fixed[index], selected, multiple = false) {
                vm.editAssignment(panel, panel.copy(keepCollection = keep, value = panel.value.copy(collectionId = null)))
            }
        } else {
            val collection = options.collections.getOrNull(index - fixed.size)
            if (collection == null) {
                QqCreateChoice("新建名片夹", enabled = !panel.working, onCreate)
            } else {
                val selected = !panel.keepCollection && panel.value.collectionId == collection.id
                QqChoice(state.collectionLabel(collection), selected, multiple = false,
                    onManage = if (panel.working) null else { coords ->
                        val target = QqManageTarget(collection.id, state.collectionLabel(collection), QqManageKind.COLLECTION)
                        onManage(QqBubbleAnchor(target, coords))
                    }) {
                    vm.editAssignment(panel, panel.copy(value = panel.value.copy(collectionId = collection.id)))
                }
            }
        }
    }
}

/** 限制每个 FlowRow 的组合量，小列表自然换行，大列表按块惰性加载。 */
private fun LazyListScope.choiceBlocks(count: Int, multiple: Boolean, choice: @Composable (Int) -> Unit) {
    items(count = (count + CHOICES_PER_BLOCK - 1) / CHOICES_PER_BLOCK) { block ->
        val start = block * CHOICES_PER_BLOCK
        val group = if (multiple) Modifier else Modifier.selectableGroup()
        FlowRow(group.fillMaxWidth().padding(top = BadgerSpacing.xs),
            horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
            for (index in start until minOf(count, start + CHOICES_PER_BLOCK)) choice(index)
        }
    }
}

@Composable
private fun QqSectionLabel(label: String) {
    Text(label, Modifier.padding(top = BadgerSpacing.md).semantics { heading() }, style = MiuixTheme.textStyles.subtitle,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

@Composable
private fun QqChoice(
    name: String, selected: Boolean, multiple: Boolean,
    onManage: ((LayoutCoordinates) -> Unit)? = null, onClick: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val fill by animateColorAsState(if (selected) colors.primary.copy(alpha = CHOICE_TINT) else colors.primary.copy(alpha = 0f),
        tween(BadgerMotion.DURATION_FAST), label = "QqChoiceFill")
    val border by animateColorAsState(if (selected) colors.primary else colors.outline,
        tween(BadgerMotion.DURATION_FAST), label = "QqChoiceBorder")
    val ink by animateColorAsState(if (selected) colors.primary else colors.onSurface,
        tween(BadgerMotion.DURATION_FAST), label = "QqChoiceText")
    val checked = selected
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val tracked = if (onManage != null) Modifier.onGloballyPositioned { coordinates = it } else Modifier
    val select = if (onManage != null) {
        // 长按弹出气泡菜单；点击保持原有选择语义，选中态经 semantics 保留。
        Modifier.combinedClickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = LocalIndication.current,
            role = if (multiple) Role.Checkbox else Role.RadioButton,
            onLongClickLabel = "修改或删除",
            onLongClick = { coordinates?.let(onManage) },
            onClick = onClick,
        ).semantics {
            if (multiple) this[SemanticsProperties.ToggleableState] = if (checked) ToggleableState.On else ToggleableState.Off
            else this.selected = checked
        }
    } else if (multiple) Modifier.toggleable(selected, role = Role.Checkbox) { onClick() }
        else Modifier.selectable(selected, role = Role.RadioButton, onClick = onClick)
    Row(Modifier.continuousClip(ChoiceShape).background(fill).border(ChoiceBorder, border, ChoiceShape).then(select)
        .then(tracked)
        .sizeIn(minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget)
        .padding(horizontal = BadgerSpacing.md, vertical = BadgerSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.xs, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        if (multiple) Icon(if (selected) Icons.Default.Check else Icons.Default.RadioButtonUnchecked, null,
            Modifier.size(BadgerSpacing.lg), tint = if (selected) ink else colors.onSurfaceVariantSummary)
        Text(name, style = MiuixTheme.textStyles.body2, color = ink,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun QqCreateChoice(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    Row(Modifier.continuousClip(ChoiceShape).background(colors.primary.copy(alpha = 0f))
        .border(ChoiceBorder, colors.primary, ChoiceShape)
        .clickable(enabled = enabled, role = Role.Button, onClickLabel = text) { onClick() }
        .sizeIn(minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget)
        .padding(horizontal = BadgerSpacing.md, vertical = BadgerSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.xs, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Add, null, Modifier.size(BadgerSpacing.lg), tint = colors.primary)
        Text(text, style = MiuixTheme.textStyles.body2, color = colors.primary)
    }
}

@Composable
private fun QqTargetSheet(panel: QqTargetPanel, vm: QAuxvImportViewModel, dismiss: () -> Unit) {
    val focus = LocalFocusManager.current
    QqSheetLayout("关联已有联系人", dismiss, query = panel.query, actions = {
        TextButton("取消", dismiss, Modifier.fillMaxWidth(), minHeight = BadgerSize.minimumTouchTarget)
    }) {
        item(key = "friend") { QqSourceCard(panel.entry) }
        item(key = "search") {
            BadgerSearchField(panel.query, { vm.search(panel, it) }, onSearch = { focus.clearFocus() }, label = "搜索已有联系人")
        }
        itemsIndexed(panel.items, key = { _, target -> target.contactId }) { index, target ->
            if (index > 0) HorizontalDivider()
            QqTargetRow(target, enabled = !panel.loading && target.block == null) {
                focus.clearFocus()
                vm.link(panel, target)
            }
        }
        item(key = "status") {
            when {
                panel.loading -> QqSummary("正在查找联系人")
                panel.error != null -> {
                    QqNotice(panel.error)
                    BadgerTextAction("重试", { vm.moreTargets(panel) })
                }
                panel.nextOffset != null -> BadgerTextAction("加载更多", { vm.moreTargets(panel) })
                panel.items.isEmpty() -> QqSummary(if (panel.query.isBlank()) "暂无已有联系人" else "没有匹配的联系人，请换个关键词")
            }
        }
    }
}

@Composable
private fun QqSourceCard(entry: QAuxvFriendEntry) {
    val account = remember(entry) {
        val nick = entry.rawNick?.takeUnless { it.isBlank() || it == entry.displayName }
        listOfNotNull("QQ ${entry.uin}", nick).joinToString(" · ")
    }
    val stacked = useStackedQqLayout()
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}
        .background(MiuixTheme.colorScheme.surface, BadgerShapes.rounded(BadgerRadius.card)).padding(BadgerSpacing.md),
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
        Row(horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md), verticalAlignment = Alignment.CenterVertically) {
            QqAvatar(entry.displayName, size = SHEET_AVATAR_SIZE)
            Column(Modifier.weight(1f)) {
                Text(entry.displayName, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold)
                if (!stacked) QqSummary(account)
            }
        }
        if (stacked) QqSummary(account)
    }
    Row(Modifier.padding(top = BadgerSpacing.md), horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Link, null, Modifier.size(BadgerSpacing.lg), tint = MiuixTheme.colorScheme.primary)
        QqSummary("保留原姓名和平台资料")
    }
}

@Composable
private fun QqTargetRow(target: QqImportTarget, enabled: Boolean, onClick: () -> Unit) {
    val hint = when (target.block) {
        QqTargetBlock.HAS_QQ -> "已有 QQ 账号"
        QqTargetBlock.RESERVED -> "本批已有其他好友关联"
        null -> target.platformHint()
    }
    Row(Modifier.fillMaxWidth().heightIn(min = BadgerSize.minimumTouchTarget)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(vertical = BadgerSpacing.sm, horizontal = BadgerSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md), verticalAlignment = Alignment.CenterVertically) {
        QqAvatar(target.name, target.avatarPath, size = SHEET_AVATAR_SIZE)
        Column(Modifier.weight(1f)) {
            Text(target.name, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold,
                color = if (enabled) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.onSurfaceVariantSummary)
            if (hint.isNotBlank()) QqSummary(hint)
        }
        if (enabled) QqChevron()
    }
}
