package top.mcxiafeng.badger.pages.person.contact

import android.util.Log
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.data.ContactFieldDisplay
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.network.adapter.PlatformAdapterRegistry
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import top.mcxiafeng.badger.ocr.LaunchAction
import top.mcxiafeng.badger.ocr.buildLaunchAction
import top.mcxiafeng.badger.ui.components.LaunchActionButtons
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.starSelectedColor
import top.mcxiafeng.badger.ui.glass.FloatingToolbar
import top.mcxiafeng.badger.ui.glass.GlassActionGroup
import top.mcxiafeng.badger.ui.glass.GlassBackButton
import top.mcxiafeng.badger.ui.glass.GlassButtonScope
import top.mcxiafeng.badger.ui.glass.IconButton
import top.mcxiafeng.badger.ui.glass.OverlayListPopup
import top.mcxiafeng.badger.ui.glass.SaveIconButton
import top.mcxiafeng.badger.ui.glass.TopAppBar
import top.yukonga.miuix.kmp.basic.DropdownDefaults
import top.yukonga.miuix.kmp.basic.DropdownImpl
import top.mcxiafeng.badger.ui.glass.ListPopupColumn
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ListPopupDefaults
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 详情页顶栏更多菜单的一项。[danger] 为 true 时文字使用错误红
 * （当前仅"删除联系人"，危险操作需要在展开菜单里一眼可辨）。
 */
internal data class ContactDetailMoreMenuItem(
    val label: String,
    val danger: Boolean = false,
)

/**
 * 详情页顶栏：阅览 / 编辑两态整行切换。
 *
 * - 阅览态：返回 / 名片夹星标 / 编辑按钮 / 更多菜单；
 * - 编辑态（同新建待办页顶栏设计）：左上角取消（叉号，退出编辑）、
 *   中间居中小字"编辑信息"、右侧确定（[SaveIconButton] 圆形按钮）。
 *   未填必填信息（姓名为空）时确定按钮为中性灰不可用，填好后切换为
 *   强调色提示可确定。
 *
 * 两态以 [AnimatedContent] 239ms 淡入淡出切换（与待办页多选模式一致）。
 * 菜单项由调用方按 [moreMenuItems] 提供，选择回调按索引交回页面处理。
 */
@Composable
internal fun ContactDetailTopBar(
    editMode: Boolean,
    hasCollections: Boolean,
    /** 编辑态必填信息是否已填（当前契约：姓名非空）。为 false 时确定按钮置灰不可用。 */
    requiredFieldsReady: Boolean,
    scrollBehavior: ScrollBehavior,
    moreMenuItems: List<ContactDetailMoreMenuItem>,
    showMoreMenu: Boolean,
    onShowMoreMenuChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onEnterEdit: () -> Unit,
    onExitEdit: () -> Unit,
    onCollectionClick: () -> Unit,
    onMoreItemSelected: (index: Int) -> Unit,
) {
    // 沉浸:TopAppBar 完全透明,覆盖在头图上视觉上浮在头图
    AnimatedContent(
        targetState = editMode,
        transitionSpec = {
            (fadeIn(tween(BadgerMotion.DURATION_TOUCH_FEEDBACK, easing = FastOutSlowInEasing)))
                .togetherWith(fadeOut(tween(BadgerMotion.DURATION_TOUCH_FEEDBACK, easing = FastOutSlowInEasing)))
        },
        label = "ContactDetailTopBarMode",
    ) { editing ->
        if (editing) {
            ContactDetailEditTopBar(
                requiredFieldsReady = requiredFieldsReady,
                scrollBehavior = scrollBehavior,
                moreMenuItems = moreMenuItems,
                showMoreMenu = showMoreMenu,
                onShowMoreMenuChange = onShowMoreMenuChange,
                onCancelEdit = onExitEdit,
                onConfirmEdit = onExitEdit,
                onMoreItemSelected = onMoreItemSelected,
            )
        } else {
            ContactDetailReadTopBar(
                hasCollections = hasCollections,
                scrollBehavior = scrollBehavior,
                moreMenuItems = moreMenuItems,
                showMoreMenu = showMoreMenu,
                onShowMoreMenuChange = onShowMoreMenuChange,
                onBack = onBack,
                onEnterEdit = onEnterEdit,
                onCollectionClick = onCollectionClick,
                onMoreItemSelected = onMoreItemSelected,
            )
        }
    }
}

/**
 * 编辑态顶栏（参照新建待办页）：左上角取消（叉号）退出编辑，
 * 中间居中"编辑信息"小字，右侧确定按钮在必填信息未填时置灰不可用。
 * 更多菜单与阅览态一致（含红色"删除联系人"），危险操作在两态下都可直达。
 */
@Composable
private fun ContactDetailEditTopBar(
    requiredFieldsReady: Boolean,
    scrollBehavior: ScrollBehavior,
    moreMenuItems: List<ContactDetailMoreMenuItem>,
    showMoreMenu: Boolean,
    onShowMoreMenuChange: (Boolean) -> Unit,
    onCancelEdit: () -> Unit,
    onConfirmEdit: () -> Unit,
    onMoreItemSelected: (index: Int) -> Unit,
) {
    TopAppBar(
        title = EDIT_TOP_BAR_TITLE,
        scrollBehavior = scrollBehavior,
        navigationIcon = {
            GlassActionGroup {
                IconButton(onClick = {
                    Log.d("ContactDetailToolbarsTester", "顶栏取消按钮退出编辑")
                    onCancelEdit()
                }) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "取消编辑",
                    )
                }
            }
        },
        actions = {
            ContactDetailMoreMenu(
                items = moreMenuItems,
                show = showMoreMenu,
                onShowChange = onShowMoreMenuChange,
                onItemSelected = onMoreItemSelected,
            )
            // 与新建待办页保存按钮同一玻璃样式：必填未填时中性灰不可用，
            // 填好后强调色可确定。
            GlassButtonScope {
                SaveIconButton(
                    ready = requiredFieldsReady,
                    enabled = requiredFieldsReady,
                    onClick = {
                        Log.d("ContactDetailToolbarsTester", "顶栏确定按钮退出编辑; ready=$requiredFieldsReady")
                        onConfirmEdit()
                    },
                    contentDescription = "确定",
                )
            }
        },
    )
}

/**
 * 顶栏更多菜单（阅览/编辑两态共用）。[ContactDetailMoreMenuItem.danger] 的条目
 * 文字使用错误红，通过 [DropdownDefaults.dropdownColors] 的 contentColor 生效；
 * 其余条目保持主题默认文字色。
 */
@Composable
private fun ContactDetailMoreMenu(
    items: List<ContactDetailMoreMenuItem>,
    show: Boolean,
    onShowChange: (Boolean) -> Unit,
    onItemSelected: (index: Int) -> Unit,
) {
    Box {
        IconButton(onClick = { onShowChange(true) }) {
            Icon(Icons.Default.MoreVert, contentDescription = "更多")
        }
        OverlayListPopup(
            show = show,
            alignment = PopupPositionProvider.Align.TopEnd,
            popupPositionProvider = ListPopupDefaults.ContextMenuPositionProvider,
            onDismissRequest = { onShowChange(false) },
        ) {
            ListPopupColumn {
                items.forEachIndexed { index, item ->
                    DropdownImpl(
                        text = item.label,
                        optionSize = items.size,
                        isSelected = false,
                        index = index,
                        dropdownColors = if (item.danger) {
                            DropdownDefaults.dropdownColors(
                                contentColor = MiuixTheme.colorScheme.error,
                                selectedContentColor = MiuixTheme.colorScheme.error,
                            )
                        } else {
                            DropdownDefaults.dropdownColors()
                        },
                        onSelectedIndexChange = { selectedIdx ->
                            onShowChange(false)
                            onItemSelected(selectedIdx)
                        },
                    )
                }
            }
        }
    }
}

/** 阅览态顶栏：返回 / 名片夹星标 / 编辑入口 / 更多菜单。 */
@Composable
private fun ContactDetailReadTopBar(
    hasCollections: Boolean,
    scrollBehavior: ScrollBehavior,
    moreMenuItems: List<ContactDetailMoreMenuItem>,
    showMoreMenu: Boolean,
    onShowMoreMenuChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onEnterEdit: () -> Unit,
    onCollectionClick: () -> Unit,
    onMoreItemSelected: (index: Int) -> Unit,
) {
    TopAppBar(
        title = "",
        scrollBehavior = scrollBehavior,
        navigationIcon = {
            GlassBackButton(onBack = onBack)
        },
        actions = {
            GlassActionGroup {
                // Collection membership keeps its existing accent indication.
                IconButton(onClick = onCollectionClick) {
                    Icon(
                        imageVector = Icons.Default.Star,
                        contentDescription = "添加到名片夹",
                        // 已加入名片夹：星标用比强调色饱和度/明度更高的选中色，
                        // 与未加入时的普通前景色形成明显档差。
                        tint = if (hasCollections) starSelectedColor()
                        else LocalContentColor.current,
                    )
                }
                // 右上角编辑按钮进入编辑模式（不跳页）
                IconButton(onClick = {
                    Log.d("ContactDetailToolbarsTester", "顶栏编辑按钮进入编辑模式")
                    onEnterEdit()
                }) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "编辑名片",
                        tint = MiuixTheme.colorScheme.onSurface,
                    )
                }
                ContactDetailMoreMenu(
                    items = moreMenuItems,
                    show = showMoreMenu,
                    onShowChange = onShowMoreMenuChange,
                    onItemSelected = onMoreItemSelected,
                )
            }
        },
    )
}

/** 编辑态顶栏中间的居中小字标题（"编辑信息"）。 */
private const val EDIT_TOP_BAR_TITLE = "编辑信息"

/** 长按字段后，在详情页内提供操作，不再重复打开只读详情弹窗。
 *  联系方式/自定义字段不在编辑器内维护，长按提供复制；同步/删除属于修改，
 *  仅在详情页编辑态开放（[editable] = true）。
 *  平台信息的长按操作已改为行内 ListPopup（见 [PlatformInfoRow]），不再使用悬浮工具栏。 */
@Composable
internal fun ContactDetailFloatingToolbars(
    showFieldToolbar: Boolean,
    selectedField: ContactFieldDisplay?,
    onFieldCopy: () -> Unit,
    onFieldSync: () -> Unit,
    onFieldDelete: () -> Unit,
    onDismissActions: () -> Unit = {},
    editable: Boolean = true,
) {
    if (showFieldToolbar && selectedField != null) {
        ContactDetailActionToolbar(
            fieldKey = selectedField.fieldKey, value = selectedField.value,
            allowSync = editable,
            allowDelete = editable,
            onCopy = onFieldCopy,
            onSync = onFieldSync, onDelete = onFieldDelete,
            onDismiss = onDismissActions,
        )
    }
}

@Composable
private fun ContactDetailActionToolbar(
    fieldKey: String?,
    value: String,
    jumpLink: String = "",
    allowSync: Boolean = true,
    allowDelete: Boolean = true,
    onCopy: () -> Unit,
    onSync: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val launchAction = remember(fieldKey, value, jumpLink) {
        fieldKey?.let { buildLaunchAction(it, value, jumpLink) } ?: LaunchAction.None
    }
    val canSync = remember(fieldKey, allowSync) {
        val contactType = FIELD_DEF_MAP[fieldKey]?.contactType
        allowSync && contactType?.let { PlatformAdapterRegistry.getAdapter(it)?.canSync } == true
    }
    FloatingToolbar(cornerRadius = BadgerRadius.surface) {
        Column(Modifier.width(IntrinsicSize.Max)) {
            Row(
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                ToolbarAction(Icons.Default.ContentCopy, "复制", onCopy)
                if (canSync) ToolbarAction(Icons.Default.Person, "同步信息", onSync)
                if (allowDelete) ToolbarAction(Icons.Default.Delete, "删除", onDelete, MiuixTheme.colorScheme.error)
            }
            if (launchAction != LaunchAction.None) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    LaunchActionButtons(launchAction = launchAction, onDismiss = onDismiss)
                }
            }
        }
    }
}

/**
 * 社交平台信息行：长按弹出 ListPopup（复制 / 编辑 / 同步信息 / 删除），
 * 替代原先长按后浮在页面底部的悬浮工具栏，操作菜单锚定在本行右下，
 * 不再占用页面底部整排按钮。
 *
 * 单击仍走 [onClick]（直接跳转平台），长按才进入操作菜单；
 * 菜单只保留复制/编辑/同步/删除，跳转由单击完成，避免与单击语义重复。
 *
 * [hint] 非空时在标题旁显示"点击编辑"小字；[editable] 为 false（阅览态）时
 * 菜单只保留"复制"这一查看型操作，编辑/同步/删除属于修改，仅在编辑态开放。
 */
@Composable
internal fun PlatformInfoRow(
    fieldKey: String,
    entry: PlatformEntry,
    displayName: String,
    summary: String,
    selectedPlatformKey: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDismissRequest: () -> Unit,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onSync: () -> Unit,
    onDelete: () -> Unit,
    hint: String? = null,
    editable: Boolean = true,
) {
    val allowSync = entry.jumpLink.isNotBlank()
    val canSync = remember(fieldKey, allowSync) {
        val contactType = FIELD_DEF_MAP[fieldKey]?.contactType
        allowSync && contactType?.let { PlatformAdapterRegistry.getAdapter(it)?.canSync } == true
    }
    val labels = remember(canSync, editable) {
        buildList {
            add("复制")
            if (editable) {
                add("编辑")
                if (canSync) add("同步信息")
                add("删除")
            }
        }
    }
    Box {
        LongPressArrowPreference(
            title = displayName,
            summary = summary,
            hint = hint,
            onClick = onClick,
            onLongClick = onLongClick,
        )
        OverlayListPopup(
            show = selectedPlatformKey == fieldKey,
            alignment = PopupPositionProvider.Align.TopEnd,
            popupPositionProvider = ListPopupDefaults.ContextMenuPositionProvider,
            onDismissRequest = onDismissRequest,
        ) {
            ListPopupColumn {
                labels.forEachIndexed { index, text ->
                    DropdownImpl(
                        text = text,
                        optionSize = labels.size,
                        isSelected = false,
                        index = index,
                        onSelectedIndexChange = { selectedIdx ->
                            when (labels[selectedIdx]) {
                                "复制" -> onCopy()
                                "编辑" -> onEdit()
                                "同步信息" -> onSync()
                                "删除" -> onDelete()
                            }
                        }
                    )
                }
            }
        }
    }
}
