package top.mcxiafeng.badger.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.SearchHistory
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 建议行头像尺寸：与弹窗选择器头像一致（36dp） */
private const val SUGGESTION_AVATAR_SIZE = 36

/** [BadgerSearchField] 的就地历史面板，与全屏列表共用标题和历史行。 */
@Composable
internal fun SearchHistorySection(
    history: List<SearchHistory>,
    onKeywordClick: (String) -> Unit,
    onDeleteEntry: (Long) -> Unit,
    onClearAll: () -> Unit,
) {
    if (history.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        SearchHistoryHeader(onClearAll)
        history.forEach { entry -> SearchHistoryRow(entry, onKeywordClick, onDeleteEntry) }
    }
}

internal fun LazyListScope.searchHistorySection(
    history: List<SearchHistory>,
    onKeywordClick: (String) -> Unit,
    onDeleteEntry: (Long) -> Unit,
    onClearAll: () -> Unit,
) {
    if (history.isEmpty()) return
    item(key = "history_header", contentType = "suggestion_header") { SearchHistoryHeader(onClearAll) }
    items(history, key = { "history_${it.id}" }, contentType = { "history" }) { entry ->
        SearchHistoryRow(entry, onKeywordClick, onDeleteEntry)
    }
}

@Composable
private fun SearchHistoryHeader(onClearAll: () -> Unit) {
    SuggestionSectionHeader(title = "最近搜索", actionText = "清空", onAction = onClearAll)
}

@Composable
private fun SearchHistoryRow(entry: SearchHistory, onKeywordClick: (String) -> Unit, onDeleteEntry: (Long) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = BadgerSize.minimumTouchTarget)
            .clickable(onClickLabel = "搜索${entry.keyword}") { onKeywordClick(entry.keyword) }
            .padding(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md),
    ) {
        Icon(Icons.Default.Search, null, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Text(entry.keyword, Modifier.weight(1f), style = MiuixTheme.textStyles.body1, maxLines = 1)
        IconButton(
            onClick = { onDeleteEntry(entry.id) },
            minWidth = BadgerSize.minimumTouchTarget,
            minHeight = BadgerSize.minimumTouchTarget,
        ) { Icon(Icons.Default.Close, "删除该条搜索记录") }
    }
}

@Composable
internal fun ContactSuggestionRow(contact: Contact, highlightQuery: String, onContactClick: (Long) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = BadgerSize.minimumTouchTarget)
            .clickable(onClickLabel = "查看${contact.name}") { onContactClick(contact.id) }
            .padding(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md),
    ) {
        ContactAvatar(
            name = contact.name,
            avatarUrl = contact.avatarUrl,
            avatarPath = contact.avatarPath,
            size = SUGGESTION_AVATAR_SIZE,
        )
        Text(highlightedName(contact.name, highlightQuery), Modifier.weight(1f),
            style = MiuixTheme.textStyles.body1, maxLines = 1)
    }
}

@Composable
internal fun SuggestionSectionHeader(title: String, actionText: String? = null, onAction: () -> Unit = {}) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .padding(start = BadgerSpacing.lg, end = BadgerSpacing.md, top = BadgerSpacing.md, bottom = BadgerSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        if (actionText != null) {
            BadgerTextAction(actionText, onAction, style = MiuixTheme.textStyles.footnote1)
        }
    }
}

/** 名称中查询词首次出现处（忽略大小写）加粗，便于快速扫描匹配结果 */
private fun highlightedName(name: String, query: String): AnnotatedString {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return AnnotatedString(name)
    val index = name.indexOf(trimmed, ignoreCase = true)
    if (index < 0) return AnnotatedString(name)
    return buildAnnotatedString {
        append(name.substring(0, index))
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
            append(name.substring(index, index + trimmed.length))
        }
        append(name.substring(index + trimmed.length))
    }
}
