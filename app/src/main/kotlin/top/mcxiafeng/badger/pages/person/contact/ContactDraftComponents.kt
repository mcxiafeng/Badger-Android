package top.mcxiafeng.badger.pages.person.contact

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Person
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.ui.components.Card
import top.mcxiafeng.badger.ui.components.SkeletonBox
import top.mcxiafeng.badger.ui.components.TextField
import top.mcxiafeng.badger.ui.components.rememberSkeletonDelayVisible
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.glass.scrollTopFade
import top.mcxiafeng.badger.ui.glass.springOverscroll
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 名片编辑器正文（新建 / 编辑共用）。
 *
 * 布局与联系人详情页保持一致，保证新建 → 保存 → 查看详情的过程视觉连续：
 * - 顶部：居中的圆形头像占位（取姓名首字，与详情页头像回落规则一致）+ 姓名；
 * - 下方：与详情页同款的 [SectionCard] 卡片，承载姓名 / 备注 / 个人介绍三个文本字段。
 *
 * 头像本身不在编辑器内维护（详情页编辑态点头像进入头像页），此处仅作视觉占位，
 * 让新建页与详情页的头部结构一致。
 */
@Composable
internal fun ContactDraftBody(
    state: ContactDraftUiState, viewModel: CreateContactViewModel, padding: PaddingValues,
) {
    Column(Modifier.fillMaxSize().padding(padding).imePadding().scrollTopFade().springOverscroll()
        .verticalScroll(rememberScrollState())
        .padding(top = BadgerSpacing.scrollContentTopGap, bottom = BadgerSpacing.xl),
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
        // 与详情页一致的居中头部：圆形头像占位 + 姓名预览
        ContactDraftHeader(name = state.draft.name)
        // 与详情页一致的分组卡片
        SectionCard(title = "") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextField(state.draft.name, viewModel::updateName, label = "姓名 / 昵称（必填）",
                    enabled = state.editable, modifier = Modifier.fillMaxWidth())
                Text("${state.draft.name.codePointCount(0, state.draft.name.length)}/$CONTACT_NAME_LIMIT",
                    style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                TextField(state.draft.note, viewModel::updateNote, label = "备注（选填）", singleLine = false,
                    enabled = state.editable, modifier = Modifier.fillMaxWidth())
                Text("${state.draft.note.codePointCount(0, state.draft.note.length)}/$CONTACT_NOTE_LIMIT",
                    style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                TextField(state.draft.bio, viewModel::updateBio, label = "个人介绍（选填，可以写长一些）",
                    singleLine = false, minLines = BIO_MIN_LINES, maxLines = BIO_MAX_LINES,
                    enabled = state.editable, modifier = Modifier.fillMaxWidth())
            }
        }
        if (state.isLoading) ContactDraftLoadingHint()
        state.error?.let { Text(it, color = MiuixTheme.colorScheme.error,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp)) }
        if (!state.isLoading && state.draft.collectionIds.any { id -> state.collections.none { it.id == id } }) {
            Text("所选名片夹已失效，请重新选择", color = MiuixTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 28.dp))
        }
    }
}

/** 编辑器头部：与详情页同构的居中头像占位 + 姓名（空姓名时显示占位图标）。 */
@Composable
private fun ContactDraftHeader(name: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(80.dp).clip(CircleShape)
            .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center) {
            val initial = name.trim().take(1)
            if (initial.isNotEmpty()) {
                Text(initial, style = MiuixTheme.textStyles.title1, color = MiuixTheme.colorScheme.primary)
            } else {
                Icon(Icons.Outlined.Person, contentDescription = null,
                    tint = MiuixTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
            }
        }
        Spacer(Modifier.height(BadgerSpacing.md))
        Text(name.ifBlank { "新联系人" }, style = MiuixTheme.textStyles.title1, fontWeight = FontWeight.Bold,
            color = if (name.isBlank()) MiuixTheme.colorScheme.onSurfaceVariantSummary
            else MiuixTheme.colorScheme.onBackground)
    }
}

/** 介绍文本框行数：内容普遍较长，默认 6 行起步。 */
internal const val BIO_MIN_LINES = 6
internal const val BIO_MAX_LINES = 14

/** 可选资料骨架线高度：与 body1 单行文字高度接近 */
private val DRAFT_SKELETON_HEIGHT = 14.dp

/** 可选资料按 id 异步载入：骨架线占位替代文字提示；延迟显示避免快速查库闪屏 */
@Composable
private fun ContactDraftLoadingHint() {
    if (!rememberSkeletonDelayVisible()) return
    SkeletonBox(
        modifier = Modifier
            .padding(horizontal = 28.dp)
            .fillMaxWidth(0.5f)
            .height(DRAFT_SKELETON_HEIGHT)
            .clip(RoundedCornerShape(BadgerRadius.chip))
    )
}
