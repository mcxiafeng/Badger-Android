package top.mcxiafeng.badger.pages.person

import android.util.Log
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import top.mcxiafeng.badger.ui.designsystem.continuousClip as clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.PersonContactSection
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.data.UserProfile
import top.mcxiafeng.badger.ui.components.BadgerTextAction
import top.mcxiafeng.badger.ui.components.ContactAvatar
import top.mcxiafeng.badger.ui.components.ContactSuggestionRow
import top.mcxiafeng.badger.ui.components.SuggestionSectionHeader
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerShapes
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.overlay.OverlayListPopup
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.DropdownImpl
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.ListPopupDefaults
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val MAX_TAG_CHIPS = 2
private val TAG_DOT_SIZE = 8.dp

/**
 * 列表姓名最多两行，超出省略：BasicComponent 的 title 参数内部是无 maxLines 的 Text，
 * 超长姓名会把单行列表项撑成三行以上。
 */
private const val PERSON_NAME_MAX_LINES = 2
private const val TAG = "PersonComponentsTester"

@Composable
internal fun MyProfileHeader(profile: UserProfile?, onClick: (() -> Unit)?) {
    BasicComponent(title = "我的名片", summary = profile?.name?.let { "查看和编辑 $it 的信息" } ?: "查看和编辑个人信息",
        startAction = { ContactAvatar(name = profile?.name ?: "用户", avatarPath = profile?.avatarPath, size = 40) },
        modifier = Modifier.padding(bottom = BadgerSpacing.xl), onClick = onClick)
}

@Composable
internal fun PersonContactItem(
    contact: Contact, tags: List<Tag>, selection: PersonSelectionState, onClick: () -> Unit, onShare: () -> Unit,
    onSelect: () -> Unit, onMenuOpen: () -> Unit, onDelete: (() -> Unit)? = null,
) {
    val isSelected = contact.id in selection.ids
    val selectionTint by animateColorAsState(
        if (isSelected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
        animationSpec = tween(BadgerMotion.DURATION_FAST), label = "contactSelectedTint",
    )
    var showMenu by remember(selection.enabled) { mutableStateOf(false) }
    Box {
        BasicComponent(
            startAction = { ContactAvatar(name = contact.name, avatarUrl = contact.avatarUrl, avatarPath = contact.avatarPath) },
            endActions = {
                if (selection.enabled) Icon(
                    imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = selectionTint,
                    modifier = Modifier.size(BadgerSpacing.xl),
                ) else PersonTagChips(tags)
            },
            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                if (selection.enabled) selected = isSelected
            }.combinedClickable(
                enabled = !selection.selectingAll && !selection.applying && !selection.deleting,
                onClick = onClick,
                onLongClickLabel = "打开联系人操作菜单",
                onLongClick = if (selection.enabled) null else { {
                    onMenuOpen()
                    showMenu = true
                } },
            ),
        ) {
            // 复刻 BasicComponent 默认标题样式（headline1 字号 + Medium 字重 + onBackground 标题色），补上 maxLines。
            Text(
                text = contact.name,
                fontSize = MiuixTheme.textStyles.headline1.fontSize,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onBackground,
                maxLines = PERSON_NAME_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { layout ->
                    if (layout.hasVisualOverflow) {
                        Log.d(TAG, "列表姓名超长已省略，id=${contact.id} len=${contact.name.length}")
                    }
                },
            )
        }
        if (!selection.enabled) PersonContactMenu(showMenu, onDismiss = { showMenu = false },
            onSelect = onSelect, onShare = onShare, onDelete = onDelete)
    }
}

@Composable
private fun PersonContactMenu(
    show: Boolean, onDismiss: () -> Unit, onSelect: () -> Unit, onShare: () -> Unit, onDelete: (() -> Unit)?,
) {
    OverlayListPopup(
        show = show,
        alignment = PopupPositionProvider.Align.TopStart,
        popupPositionProvider = ListPopupDefaults.ContextMenuPositionProvider,
        onDismissRequest = onDismiss,
    ) {
        val options = buildList {
            add("多选此联系人" to onSelect)
            add("分享" to onShare)
            if (onDelete != null) add("删除" to onDelete)
        }
        ListPopupColumn {
            options.forEachIndexed { index, (label, action) ->
                DropdownImpl(text = label, optionSize = options.size, isSelected = false, index = index,
                    onSelectedIndexChange = {
                        onDismiss()
                        action()
                    })
            }
        }
    }
}

@Composable
private fun PersonTagChips(tags: List<Tag>) {
    if (tags.isEmpty()) return
    Row(
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (tags.size > MAX_TAG_CHIPS) {
            val hiddenCount = tags.size - 1
            PersonTagChip(tags.first(), Modifier.weight(1f, fill = false))
            Text(
                "+$hiddenCount",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                modifier = Modifier.clearAndSetSemantics { contentDescription = "另有 $hiddenCount 个标签" },
            )
        } else {
            // Share the trailing slot when both names are long; short chips keep their natural width.
            tags.forEach { PersonTagChip(it, Modifier.weight(1f, fill = false)) }
        }
    }
}

@Composable
private fun PersonTagChip(tag: Tag, modifier: Modifier) {
    val cs = MiuixTheme.colorScheme
    val dotColor = Color(tag.color).let { if (it.alpha == 0f) cs.primary else it }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.xs),
        modifier = modifier
            .clip(BadgerShapes.Capsule)
            .background(cs.surfaceVariant)
            .padding(horizontal = BadgerSpacing.sm, vertical = BadgerSpacing.contactTagChipVerticalPadding),
    ) {
        Box(Modifier.size(TAG_DOT_SIZE).clip(CircleShape).background(dotColor))
        Text(
            tag.name,
            style = MiuixTheme.textStyles.footnote2,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = BadgerSize.contactTagChipTextMaxWidth),
        )
    }
}

@Composable
internal fun PersonSectionHeader(section: PersonContactSection) {
    Row(Modifier.fillMaxWidth().padding(start = BadgerSpacing.lg, top = BadgerSpacing.md, bottom = BadgerSpacing.xs),
        verticalAlignment = Alignment.CenterVertically) {
        if (section.groupId != 0L) {
            Box(Modifier.size(TAG_DOT_SIZE).clip(CircleShape).background(Color(section.groupColor)))
            Spacer(Modifier.width(BadgerSpacing.sm))
        }
        Text(if (section.groupId == 0L) "匹配名字（${section.count}）" else "标签「${section.groupName}」（${section.count}）",
            style = MiuixTheme.textStyles.subtitle, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

@Composable
internal fun PersonLetterHeader(letter: String) {
    Text(letter, style = MiuixTheme.textStyles.subtitle, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(start = BadgerSpacing.lg, top = BadgerSpacing.sm, bottom = BadgerSpacing.xs))
}

@Composable
internal fun PersonLoadStatus(onRetry: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(BadgerSpacing.xl), contentAlignment = Alignment.Center) {
        BadgerTextAction("加载失败，点击重试", onClick = onRetry, style = MiuixTheme.textStyles.main)
    }
}

@Composable
internal fun PersonEmptyState(onAddContact: (() -> Unit)?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(if (onAddContact == null) "未找到联系人" else "还没有联系人", style = MiuixTheme.textStyles.body1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        if (onAddContact != null) {
            Spacer(Modifier.height(BadgerSpacing.sm))
            BadgerTextAction("添加联系人", onClick = onAddContact, style = MiuixTheme.textStyles.main)
        }
    }
}

/** Nonzero placeholder height prevents the lazy layout from composing every unloaded position. */
@Composable
internal fun PersonPlaceholder() { Spacer(Modifier.fillMaxWidth().height(BadgerSize.minimumTouchTarget + BadgerSpacing.xl)) }

internal fun LazyListScope.contactSuggestionSection(
    sectionKey: String, title: String, contacts: List<Contact>, onContactClick: (Long) -> Unit,
    highlightQuery: String = "",
) {
    if (contacts.isEmpty()) return
    item(key = "${sectionKey}_header", contentType = "suggestion_header") { SuggestionSectionHeader(title) }
    items(contacts, key = { "${sectionKey}_${it.id}" }, contentType = { "contact" }) { contact ->
        ContactSuggestionRow(contact, highlightQuery, onContactClick)
    }
}
