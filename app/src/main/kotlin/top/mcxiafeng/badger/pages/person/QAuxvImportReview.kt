package top.mcxiafeng.badger.pages.person

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Link
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import top.mcxiafeng.badger.data.QqImportAction
import top.mcxiafeng.badger.data.QqImportCounts
import top.mcxiafeng.badger.data.QqImportRow
import top.mcxiafeng.badger.data.QqImportSkipReason
import top.mcxiafeng.badger.data.QqImportTarget
import top.mcxiafeng.badger.ui.components.BadgerTextAction
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.glass.scrollTopFade
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val LINKED_AVATAR_SIZE = 28
private val identityInset = BadgerSize.minimumTouchTarget + BadgerSpacing.md

@Composable
internal fun QqReview(state: QAuxvImportUiState, vm: QAuxvImportViewModel, scroll: LazyListState) {
    val plan = requireNotNull(state.plan)
    val groups = remember(plan) { plan.rows.groupBy { it.entry.group?.key } }
    val expanded = remember(plan) { mutableStateMapOf<Long, Boolean>() }
    QqReviewList(plan.counts, scroll, action = if (state.checking) "正在核对" else "确认导入",
        enabled = !state.checking, onAction = { vm.confirm(plan) },
        option = { QqEnrichmentOption(state) { vm.setEnrichment(plan, it) } }) {
        groups.values.forEachIndexed { index, rows ->
            val name = rows.first().entry.group?.name
            if (name != null || groups.size > 1) item(key = "section-$index") {
                QqSummary("${name ?: "无分组好友"} · ${rows.size} 位", Modifier.padding(top = BadgerSpacing.md))
            }
            itemsIndexed(rows, key = { _, row -> row.entry.uin }) { position, row ->
                QqPanelPart(first = position == 0, last = position == rows.lastIndex) {
                    val uin = row.entry.uin
                    QqPreviewRow(row, state, vm, expanded[uin] == true) {
                        if (expanded.remove(uin) == null) expanded[uin] = true
                        Log.d("QAuxvImportReviewTester", "切换导入变更明细，展开=${uin in expanded}")
                    }
                }
            }
        }
    }
}

// 按扣除系统栏、顶栏和键盘后的实际空间分配计数、勾选行、按钮及好友列表。
private val MinPinnedReviewWidth = BadgerSize.minimumTouchTarget * 6
private val MinPinnedReviewHeight = BadgerSize.minimumTouchTarget * 7
private val MinPinnedActionHeight = BadgerSize.minimumTouchTarget * 2 + BadgerSpacing.lg

@Composable
internal fun QqReviewList(
    counts: QqImportCounts, scroll: LazyListState, action: String, onAction: () -> Unit,
    enabled: Boolean = true, option: (@Composable () -> Unit)? = null, content: LazyListScope.() -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = LocalDensity.current.fontScale
        val pinned = maxWidth >= MinPinnedReviewWidth * scale && maxHeight >= MinPinnedReviewHeight * scale
        val pinAction = maxHeight >= MinPinnedActionHeight * scale
        LaunchedEffect(pinned, pinAction) {
            Log.d("QAuxvImportReviewTester", "固定计数与补全选项=$pinned，固定主操作=$pinAction")
        }
        Column(Modifier.fillMaxSize()) {
            if (pinned) QqImportCountsHeader(counts, Modifier.padding(horizontal = BadgerSpacing.lg))
            LazyColumn(Modifier.weight(1f).scrollTopFade(), state = scroll, contentPadding = qqContentPadding) {
                if (!pinned) item(key = "counts") { QqImportCountsHeader(counts) }
                content()
                if (!pinned && option != null) item(key = "enrichment") { option() }
                if (!pinAction) item(key = "action") { QqImportFooter(action, enabled, onClick = onAction) }
            }
            if (pinAction) QqImportFooter(action, enabled, if (pinned) option else null, onAction)
        }
    }
}

@Composable
private fun QqEnrichmentOption(state: QAuxvImportUiState, onChange: (Boolean) -> Unit) {
    val available = state.plan?.counts?.hasWrites == true
    val enabled = available && !state.checking
    val checked = available && state.enrichmentConsent != null
    Row(Modifier.fillMaxWidth().heightIn(min = BadgerSize.minimumTouchTarget)
        .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
        .padding(top = BadgerSpacing.sm, bottom = BadgerSpacing.xs),
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm), verticalAlignment = Alignment.CenterVertically) {
        QqCheck(if (checked) ToggleableState.On else ToggleableState.Off, enabled)
        Column(Modifier.weight(1f)) {
            Text("联网补全昵称和头像", style = MiuixTheme.textStyles.body1,
                color = if (enabled) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.disabledOnSurface)
            if (available) QqSummary("QQ 号将发送至 xiaoapi.cn 和 qlogo.cn")
        }
    }
}

@Composable
private fun QqImportCountsHeader(counts: QqImportCounts, modifier: Modifier = Modifier) {
    FlowRow(modifier.fillMaxWidth().padding(vertical = BadgerSpacing.sm).semantics(mergeDescendants = true) {
        liveRegion = LiveRegionMode.Polite
    }, horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
        Text("已选 ${counts.selected} 位 QQ 好友", style = MiuixTheme.textStyles.subtitle)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
            QqCount("新增", counts.created)
            QqCount("更新", counts.updated)
            QqCount("跳过", counts.skipped)
        }
    }
}

@Composable
private fun QqCount(label: String, count: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
        QqSummary(label)
        Text(count.toString(), style = MiuixTheme.textStyles.subtitle)
    }
}

@Composable
private fun QqPreviewRow(
    row: QqImportRow, state: QAuxvImportUiState, vm: QAuxvImportViewModel, expanded: Boolean, toggle: () -> Unit,
) {
    val entry = row.entry
    val folder = row.addedCollection?.let(state::collectionLabel)
    val stacked = useStackedQqLayout()
    val target = row.target?.takeIf { row.action == QqImportAction.UPDATE }
    val showLink = row.action == QqImportAction.CREATE || row.linked && row.skipReason != QqImportSkipReason.USER
    val hasActions = showLink || row.action != QqImportAction.SKIP || row.skipReason == QqImportSkipReason.USER
    val bottom = if (hasActions && !expanded) BadgerSpacing.xs else BadgerSpacing.lg
    Column(Modifier.fillMaxWidth().padding(horizontal = BadgerSpacing.lg).padding(top = BadgerSpacing.lg, bottom = bottom)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md),
            verticalAlignment = Alignment.CenterVertically) {
            QqAvatar(entry.displayName)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
                QqPreviewIdentity(row, if (stacked) null else target)
                if (!stacked) QqPreviewAccount(row, target, stacked = false)
            }
        }
        if (stacked) {
            if (target != null) QqLinkedTarget(target, row.linked)
            QqPreviewAccount(row, target, stacked = true)
        }
        Column(if (stacked) Modifier else Modifier.padding(start = identityInset)) {
            row.skipReason?.let { QqSummary(it.label(), Modifier.padding(top = BadgerSpacing.sm)) }
            if (row.action == QqImportAction.CREATE) QqNewContactInfo(row, folder)
            if (hasActions) QqPreviewActions(row, state, vm, showLink, expanded, toggle)
            if (expanded && target != null) QqUpdateDetails(row, folder, stacked)
        }
    }
}

@Composable
private fun QqNewContactInfo(row: QqImportRow, folder: String?) {
    row.addedNickname?.let { QqSummary("QQ 昵称 · $it", Modifier.padding(top = BadgerSpacing.sm)) }
    val extra = remember(row, folder) {
        listOfNotNull(folder, row.addedTags.joinToString("、") { it.name }.ifEmpty { null })
            .joinToString(" · ")
    }
    if (extra.isNotBlank()) QqSummary(extra, Modifier.padding(top = BadgerSpacing.xs))
}

@Composable
private fun QqUpdateDetails(row: QqImportRow, folder: String?, stacked: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
        QqDifference("保留", if (row.linked) "原姓名和平台资料" else "原姓名", stacked)
        row.addedNickname?.let { QqDifference(if (row.linked) "QQ 昵称" else "补入昵称", it, stacked) }
        folder?.let { QqDifference("名片夹", it, stacked) }
        if (row.addedTags.isNotEmpty()) {
            QqDifference("标签", remember(row.addedTags) { row.addedTags.joinToString("、") { it.name } }, stacked)
        }
    }
}

@Composable
private fun QqDifference(label: String, value: String, stacked: Boolean) {
    if (stacked) {
        QqSummary(label)
        Text(value, style = MiuixTheme.textStyles.body2)
    } else {
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
            QqSummary(label, Modifier.weight(1f))
            Text(value, Modifier.weight(2f), style = MiuixTheme.textStyles.body2)
        }
    }
}

@Composable
private fun QqPreviewIdentity(row: QqImportRow, inlineTarget: QqImportTarget?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.sm),
        verticalAlignment = Alignment.CenterVertically) {
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.xs),
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text(row.entry.displayName, style = MiuixTheme.textStyles.subtitle)
            if (inlineTarget != null) QqLinkedTarget(inlineTarget, row.linked)
        }
        QqActionLabel(row.action)
    }
}

@Composable
private fun QqLinkedTarget(target: QqImportTarget, linked: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Link, if (linked) "关联到" else "同号更新", Modifier.size(BadgerSpacing.lg),
            tint = MiuixTheme.colorScheme.primary)
        // 首字会跟随系统字体缩放，头像同步放大到主头像尺寸。
        val avatarSize = with(LocalDensity.current) {
            LINKED_AVATAR_SIZE.sp.toDp().value.roundToInt().coerceIn(LINKED_AVATAR_SIZE, BadgerSize.minimumTouchTarget.value.roundToInt())
        }
        QqAvatar(target.name, target.avatarPath, avatarSize)
        Text(target.name, style = MiuixTheme.textStyles.subtitle)
    }
}

@Composable
private fun QqPreviewAccount(row: QqImportRow, target: QqImportTarget?, stacked: Boolean) {
    val hint = when {
        target == null -> null
        row.linked -> target.platformHint()
        else -> "同 QQ 号"
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(if (stacked) BadgerSpacing.sm else BadgerSpacing.xs)) {
        QqSummary("QQ ${row.entry.uin}")
        if (!hint.isNullOrBlank()) QqSummary(if (stacked) hint else "· $hint")
    }
}

@Composable
private fun QqPreviewActions(
    row: QqImportRow, state: QAuxvImportUiState, vm: QAuxvImportViewModel,
    showLink: Boolean, expanded: Boolean, toggle: () -> Unit,
) {
    val plan = requireNotNull(state.plan)
    val uin = row.entry.uin
    val skipped = row.skipReason == QqImportSkipReason.USER
    val scheme = MiuixTheme.colorScheme
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        if (row.action == QqImportAction.UPDATE) {
            val label = if (expanded) "收起明细" else "变更明细"
            QqRowAction(label, row, enabled = true, toggle, Modifier.semantics {
                stateDescription = if (expanded) "已展开" else "已收起"
            }, expanded)
        }
        if (showLink) {
            val label = if (row.linked) "撤销关联" else "关联已有联系人"
            QqRowAction(label, row, !state.checking,
                { if (row.linked) vm.unlink(plan, row) else vm.linkPicker(plan, row) },
                Modifier.panelAnchor((state.panel as? QqTargetPanel)?.entry?.uin == uin))
        }
        if (skipped || row.action != QqImportAction.SKIP) {
            val label = if (skipped) "恢复导入" else "跳过"
            BadgerTextAction(label, { vm.toggleSkip(plan, row) },
                modifier = Modifier.semantics { contentDescription = "$label ${row.entry.displayName}" },
                style = MiuixTheme.textStyles.body2, color = scheme.onSurfaceVariantSummary, enabled = !state.checking)
        }
    }
}

@Composable
private fun QqRowAction(
    label: String, row: QqImportRow, enabled: Boolean, onClick: () -> Unit, modifier: Modifier, expanded: Boolean? = null,
) {
    val scheme = MiuixTheme.colorScheme
    val color = when {
        !enabled -> scheme.disabledOnSurface
        expanded != null -> scheme.onSurfaceVariantSummary
        else -> scheme.primary
    }
    Button(onClick, modifier.semantics { contentDescription = "$label ${row.entry.displayName}" }, enabled,
        cornerRadius = BadgerRadius.chip, minHeight = BadgerSize.minimumTouchTarget,
        insideMargin = PaddingValues(BadgerSpacing.xs),
        colors = ButtonDefaults.buttonColors(color = Color.Transparent, disabledColor = Color.Transparent)) {
        if (expanded == null && !row.linked) {
            Icon(Icons.Outlined.Link, null, Modifier.size(BadgerSpacing.lg), tint = color)
        }
        Text(label, Modifier.padding(horizontal = BadgerSpacing.xs), style = MiuixTheme.textStyles.body2, color = color)
        if (expanded != null) {
            Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                null, Modifier.size(BadgerSpacing.lg), tint = color)
        }
    }
}

@Composable
internal fun QqActionLabel(action: QqImportAction) {
    val label = when (action) {
        QqImportAction.CREATE -> "新增"
        QqImportAction.UPDATE -> "更新"
        QqImportAction.SKIP -> "跳过"
    }
    Text(label, style = MiuixTheme.textStyles.body2,
        color = if (action == QqImportAction.SKIP) MiuixTheme.colorScheme.onSurfaceVariantSummary else MiuixTheme.colorScheme.primary)
}

internal fun QqImportTarget.platformHint(): String = listOfNotNull(platformName, platformValue).joinToString(" ")

internal fun QqImportSkipReason.label(): String = when (this) {
    QqImportSkipReason.USER -> "本次不导入"
    QqImportSkipReason.UNCHANGED -> "同 QQ 号，资料和归属均无变化"
    QqImportSkipReason.SELF -> "与本人名片的 QQ 号相同"
    QqImportSkipReason.AMBIGUOUS -> "无法唯一确认此 QQ 号的归属"
    QqImportSkipReason.TARGET_UNAVAILABLE -> "关联的联系人已不可用"
}
