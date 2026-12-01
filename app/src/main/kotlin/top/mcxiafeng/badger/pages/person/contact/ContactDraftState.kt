package top.mcxiafeng.badger.pages.person.contact

import androidx.compose.runtime.Immutable
import top.mcxiafeng.badger.data.CardCollection
import top.mcxiafeng.badger.data.PlatformEntry

internal const val CONTACT_NAME_LIMIT = 15
internal const val CONTACT_NOTE_LIMIT = 150

/**
 * 名片草稿。除文本三件套（姓名/备注/介绍）外，新建页与详情页同构地承载
 * 基础信息（性别/生日/国家/地区）、标签与头像，让新建 → 保存 → 查看详情无缝衔接。
 *
 * 头像不进入 Binder：草稿只记录「已裁剪但尚未落盘」的内存位图标记由 UI 层持有，
 * 这里保存最终写入的 avatarPath 字符串（新建时为空，保存阶段写入）。
 * [collectionIds] 仅承载路由传入的目标名片夹（新建时落入，编辑模式不使用）。
 */
@Immutable
data class ContactDraft(
    val name: String = "",
    val note: String = "",
    val bio: String = "",
    val collectionIds: Set<Long> = emptySet(),
    /** 基础信息：性别 / 生日 / 国家 / 地区（选填，与详情页同名 fieldKey）。 */
    val gender: String = "",
    val birthday: String = "",
    val country: String = "",
    val region: String = "",
    /** 标签 id 集合（选填）。 */
    val tagIds: Set<Long> = emptySet(),
    /** 社交平台（选填，fieldKey → 平台条目），与详情页"社交平台"卡同源。 */
    val platforms: Map<String, PlatformEntry> = emptyMap(),
) {
    val hasChanges: Boolean get() = name.isNotEmpty() || note.isNotEmpty() || bio.isNotEmpty() ||
        collectionIds.isNotEmpty() || gender.isNotEmpty() || birthday.isNotEmpty() ||
        country.isNotEmpty() || region.isNotEmpty() || tagIds.isNotEmpty() || platforms.isNotEmpty()

    val canSave: Boolean get() = name.isNotBlank() &&
        name.codePointCount(0, name.length) <= CONTACT_NAME_LIMIT &&
        note.codePointCount(0, note.length) <= CONTACT_NOTE_LIMIT

    /** 详情页基础信息格的展示值（未设置为 null，与 [BasicInfoCard] 的空占位一致）。 */
    fun basicInfoValue(fieldKey: String): String? {
        val raw = when (fieldKey) {
            "gender" -> gender
            "birthday" -> birthday
            "country" -> country
            "region" -> region
            else -> ""
        }
        return raw.takeIf { it.isNotBlank() }
    }
}

@Immutable
data class ContactDraftUiState(
    val draft: ContactDraft = ContactDraft(),
    val collections: List<CardCollection> = emptyList(),
    val isLoading: Boolean = true,
    val targetInitialized: Boolean = false,
    val editInitialized: Boolean = false,
    val dirty: Boolean = false,
    val isSaving: Boolean = false,
    val accountChanged: Boolean = false,
    val savedContactId: Long? = null,
    val error: String? = null,
) {
    val editable: Boolean get() = !isSaving && !accountChanged && savedContactId == null
    val canSave: Boolean get() = editable && !isLoading && targetInitialized && draft.canSave &&
        draft.collectionIds.all { id -> collections.any { it.id == id } }
}
