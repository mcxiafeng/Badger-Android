package top.mcxiafeng.badger.pages.person

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import top.mcxiafeng.badger.ui.components.ActionBubblePointerExtent
import top.mcxiafeng.badger.ui.components.BadgerActionBubble
import top.mcxiafeng.badger.ui.components.BadgerTextActionEntry
import top.mcxiafeng.badger.ui.components.BubblePointer
import top.mcxiafeng.badger.ui.components.DialogButtonRow
import top.mcxiafeng.badger.ui.components.TextEditingWindowDialog
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import kotlin.math.roundToInt

/** 归属面板内长按名片夹/标签后的操作对象。 */
internal data class QqManageTarget(
    val id: Long,
    val name: String,
    val kind: QqManageKind,
)

internal enum class QqManageKind(val noun: String) { COLLECTION("名片夹"), TAG("标签") }

/** 名称编辑对话框目标；id 为 null 表示新建。挂在面板状态上，保存成功由 ViewModel 关闭。 */
internal data class QqEditTarget(val kind: QqManageKind, val id: Long?, val initial: String?)

/** 气泡锚点：长按的 chip 及其布局坐标，坐标系随宿主容器换算。 */
internal class QqBubbleAnchor(val target: QqManageTarget, val coordinates: LayoutCoordinates)

/** chip 相对宿主容器的边界；任一侧离开组合即视为锚点失效。 */
internal fun QqBubbleAnchor.boundsIn(container: LayoutCoordinates?): Rect? {
    val host = container?.takeIf { it.isAttached } ?: return null
    if (!coordinates.isAttached) return null
    // 同一弹层窗口内用组合根坐标互相换算。
    val origin = host.positionInRoot()
    val bounds = coordinates.boundsInRoot()
    return Rect(bounds.left - origin.x, bounds.top - origin.y, bounds.right - origin.x, bounds.bottom - origin.y)
}

/**
 * 长按名片夹/标签后的气泡菜单：反色 tooltip 面板悬浮在 chip 上方（小三角尾巴指向 chip），
 * 空间不足时落到下方（尾巴转朝上）。直接画在弹层自身布局里，不创建子窗口，避免真机上
 * 子窗口触发宿主内边距重派发导致面板跳动；点外部或返回关闭。
 * 动作经共享 [BadgerActionBubble] 渲染：深灰实心底白字、无描边、239ms 锚点侧进场；
 * 面板阴影由气泡组件随进场层自带，尾巴方向由测量结果回填（ui-spec 弹层规范）。
 */
@Composable
internal fun QqBubbleOverlay(
    anchorBounds: () -> Rect?,
    onDismiss: () -> Unit,
    actions: List<BadgerTextActionEntry>,
) {
    val bounds = anchorBounds()
    if (bounds == null || actions.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    BackHandler(onBack = onDismiss)
    // 指针规格由测量回填：方向（锚点在面板下方/上方）与锚点中心相对面板的水平比例。
    var pointer by remember { mutableStateOf<BubblePointer?>(null) }
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            detectTapGestures { onDismiss() }
        }
    ) {
        Layout(content = {
            BadgerActionBubble(
                actions = actions.map { entry ->
                    entry.copy(onClick = {
                        onDismiss()
                        entry.onClick()
                    })
                },
                shadowElevation = BadgerSize.menuShadowElevation,
                pointer = { pointer },
            )
        }) { measurables, constraints ->
            val bubble = measurables.first().measure(constraints.copy(minWidth = 0, minHeight = 0))
            val margin = BadgerSpacing.sm.roundToPx()
            val anchor = anchorBounds() ?: return@Layout layout(0, 0) {}
            val x = (anchor.center.x.roundToInt() - bubble.width / 2)
                .coerceIn(0, (constraints.maxWidth - bubble.width).coerceAtLeast(0))
            // 指针净延伸量叠进锚点间隙：上方放置时多让出 extent，下方放置时同样多让出。
            val extent = ActionBubblePointerExtent.roundToPx()
            val above = anchor.top.roundToInt() - bubble.height - margin - extent
            val below = (anchor.bottom.roundToInt() + margin + extent)
                .coerceAtMost((constraints.maxHeight - bubble.height).coerceAtLeast(0))
            val panelAbove = above >= 0
            val y = if (panelAbove) above else below.coerceAtLeast(0)
            // 面板定位后回填指针规格；BubblePointer 结构相等，重复测量不会循环。
            pointer = BubblePointer(
                belowAnchor = panelAbove,
                anchorFraction = if (bubble.width > 0) {
                    ((anchor.center.x - x) / bubble.width).coerceIn(0f, 1f)
                } else {
                    0.5f
                },
            )
            layout(constraints.maxWidth, constraints.maxHeight) { bubble.placeRelative(x, y) }
        }
    }
}

/** 新建/重命名共用输入对话框。busy 期间禁止关闭，空名禁用确认，错误内联展示。 */
@Composable
internal fun QqNameEditorDialog(
    kind: QqManageKind,
    initial: String?,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val rename = initial != null
    var name by rememberSaveable(kind, initial) { mutableStateOf(initial.orEmpty()) }
    val dismiss = { if (!busy) onDismiss() }
    BackHandler(enabled = busy) {}
    val requester = remember { FocusRequester() }
    TextEditingWindowDialog(show = true, title = if (rename) "重命名${kind.noun}" else "新建${kind.noun}",
        onDismissRequest = dismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.lg)) {
            TextField(value = name, onValueChange = { name = it }, label = "${kind.noun}名称",
                singleLine = true, enabled = !busy, cornerRadius = BadgerRadius.surface,
                modifier = Modifier.fillMaxWidth().focusRequester(requester)
                    .semantics { contentDescription = "${kind.noun}名称" })
            if (error != null) Text(error, color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.body2,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            DialogButtonRow(positiveText = if (busy) "保存中…" else if (rename) "保存" else "创建",
                positiveEnabled = name.isNotBlank() && !busy, onNegative = dismiss,
                onPositive = { onConfirm(name.trim()) })
        }
    }
    if (!rename) LaunchedEffect(Unit) { runCatching { requester.requestFocus() } }
}

/** 删除确认：危险操作红色确认，文案明确影响范围。 */
@Composable
internal fun QqDeleteConfirmDialog(target: QqManageTarget, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val summary = if (target.kind == QqManageKind.COLLECTION) {
        "确定删除「${target.name}」吗？其中的联系人不会被删除。"
    } else {
        "删除标签「${target.name}」？它将从所有联系人上移除。"
    }
    WindowDialog(show = true, title = "删除${target.kind.noun}", summary = summary, onDismissRequest = onDismiss) {
        DialogButtonRow(positiveText = "删除", isDestructive = true, onNegative = onDismiss, onPositive = onConfirm)
    }
}
