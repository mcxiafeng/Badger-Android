package top.mcxiafeng.badger.pages.person.contact

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Person
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.data.ContactFieldDisplay
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import top.mcxiafeng.badger.ui.components.Card
import top.mcxiafeng.badger.ui.components.ImageCropDialog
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
 * 名片编辑器正文（新建 / 编辑共用），布局与联系人详情页同构：
 * 顶部居中可点编辑的头像 + 姓名；2x2 基础信息格；分组卡片承载姓名/备注/介绍；标签卡。
 *
 * [avatarBitmap] 为页面级内存位图（已裁剪未落盘），新建时随保存写入；
 * [availableTags] 来自标签仓库，供标签卡展示已选标签。
 */
@Composable
internal fun ContactDraftBody(
    state: ContactDraftUiState, viewModel: CreateContactViewModel, padding: PaddingValues,
    avatarBitmap: Bitmap? = null,
    onAvatarClick: () -> Unit = {},
    availableTags: List<Tag> = emptyList(),
    onTagsClick: () -> Unit = {},
    onBasicInfoCellClick: (fieldKey: String, currentValue: String?) -> Unit = { _, _ -> },
    onAddPlatformClick: () -> Unit = {},
    onPlatformClick: (fieldKey: String, entry: PlatformEntry) -> Unit = { _, _ -> },
    onPlatformDelete: (fieldKey: String) -> Unit = {},
) {
    Column(Modifier.fillMaxSize().padding(padding).imePadding().scrollTopFade().springOverscroll()
        .verticalScroll(rememberScrollState())
        .padding(top = BadgerSpacing.scrollContentTopGap, bottom = BadgerSpacing.xl),
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
        ContactDraftHeader(
            name = state.draft.name, avatarBitmap = avatarBitmap,
            editable = state.editable, onAvatarClick = onAvatarClick,
        )
        // 基础信息 2x2：与详情页同一组件、同一 fieldKey，草稿值直接映射为字段展示行。
        // 名片编辑器本身就是编辑场景：格子显示右侧"点击编辑"，按压只保留遮罩、不缩放。
        BasicInfoCard(
            fields = draftBasicInfoFields(state.draft),
            enabled = state.editable,
            editMode = true,
            onCellClick = onBasicInfoCellClick,
        )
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
        // 社交平台卡：与详情页同款行结构，点击行编辑、点击"添加"新增
        ContactDraftPlatformsCard(
            platforms = state.draft.platforms,
            editable = state.editable,
            onAddClick = onAddPlatformClick,
            onPlatformClick = onPlatformClick,
            onPlatformDelete = onPlatformDelete,
        )
        // 标签卡：与详情页同一组件
        ContactTagsCard(
            tags = draftTags(state, availableTags),
            onTagsClick = onTagsClick,
            onAiTagsClick = {},
            editMode = state.editable,
        )
        if (state.isLoading) ContactDraftLoadingHint()
        state.error?.let { Text(it, color = MiuixTheme.colorScheme.error,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp)) }
        if (!state.isLoading && state.draft.collectionIds.any { id -> state.collections.none { it.id == id } }) {
            Text("所选名片夹已失效，请重新选择", color = MiuixTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 28.dp))
        }
    }
}

/**
 * 草稿社交平台卡：与详情页“社交平台”区块同构（同款行 + ThinDivider），
 * 行点击编辑、末行“添加社交平台”新增。删除通过长按菜单在草稿页不做，
 * 改为点击行在编辑弹窗内处理，保持新建流程简单。
 */
@Composable
private fun ContactDraftPlatformsCard(
    platforms: Map<String, PlatformEntry>,
    editable: Boolean,
    onAddClick: () -> Unit,
    onPlatformClick: (fieldKey: String, entry: PlatformEntry) -> Unit,
    onPlatformDelete: (fieldKey: String) -> Unit,
) {
    if (platforms.isEmpty() && !editable) return
    SectionCard(title = "社交平台") {
        val entries = platforms.entries.toList()
        val totalRows = entries.size + if (editable) 1 else 0
        entries.forEachIndexed { index, (fieldKey, entry) ->
            val displayName = FIELD_DEF_MAP[fieldKey]?.displayName ?: fieldKey
            val summary = buildString {
                if (!entry.displayName.isNullOrBlank()) {
                    append(entry.displayName)
                    if (!entry.value.isNullOrBlank()) append("（${entry.value}）")
                } else if (!entry.value.isNullOrBlank()) append(entry.value)
                else append(entry.jumpLink)
            }
            LongPressArrowPreference(
                title = displayName,
                summary = summary,
                onClick = { onPlatformClick(fieldKey, entry) },
                onLongClick = { onPlatformDelete(fieldKey) },
            )
            if (index < totalRows - 1) ThinDivider()
        }
        if (editable) {
            LongPressArrowPreference(
                title = "添加社交平台",
                summary = "添加对方的社交账号",
                onClick = onAddClick,
                onLongClick = { },
            )
        }
    }
}

/** 草稿基础信息 → [BasicInfoCard] 需要的字段展示行（未填写的字段不产生条目，显示"未设置"）。 */private fun draftBasicInfoFields(draft: ContactDraft): List<ContactFieldDisplay> =
    listOf("gender" to "性别", "birthday" to "生日", "country" to "国家", "region" to "地区")
        .mapIndexedNotNull { index, (key, label) ->
            val value = draft.basicInfoValue(key) ?: return@mapIndexedNotNull null
            ContactFieldDisplay(valueId = -(index + 1L), fieldId = null, customFieldId = null,
                fieldName = label, fieldKey = key, icon = null, fieldType = "text",
                value = value, sortOrder = index)
        }

/** 草稿标签 id → 标签实体（供 [ContactTagsCard] 展示）。 */
private fun draftTags(state: ContactDraftUiState, available: List<Tag>): List<Tag> =
    state.draft.tagIds.mapNotNull { id -> available.firstOrNull { it.id == id } }

/** 编辑器头部：与详情页同构的居中头像（编辑态可点更换）+ 姓名。 */
@Composable
private fun ContactDraftHeader(
    name: String, avatarBitmap: Bitmap?, editable: Boolean, onAvatarClick: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(80.dp).then(if (editable) Modifier.clickable { onAvatarClick() } else Modifier)) {
            if (avatarBitmap != null) {
                Image(avatarBitmap.asImageBitmap(), contentDescription = "头像",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(80.dp).clip(CircleShape))
            } else {
                Box(Modifier.size(80.dp).clip(CircleShape)
                    .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center) {
                    val initial = name.trim().take(1)
                    if (initial.isNotEmpty()) {
                        Text(initial, style = MiuixTheme.textStyles.title1,
                            color = MiuixTheme.colorScheme.primary)
                    } else {
                        Icon(Icons.Outlined.Person, contentDescription = null,
                            tint = MiuixTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
                    }
                }
            }
            // 与详情页编辑态一致的相机角标，提示头像可更换
            if (editable) {
                Box(Modifier.align(Alignment.BottomEnd).size(24.dp).clip(CircleShape)
                    .background(MiuixTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.CameraAlt, contentDescription = "更换头像",
                        tint = MiuixTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
                }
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
