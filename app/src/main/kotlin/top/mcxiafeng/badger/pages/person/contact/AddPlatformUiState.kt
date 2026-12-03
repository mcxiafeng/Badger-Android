package top.mcxiafeng.badger.pages.person.contact

import androidx.compose.runtime.Immutable
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import top.mcxiafeng.badger.ocr.LinkSource
import top.mcxiafeng.badger.ocr.PlatformFieldDef

internal enum class AddPlatformStep { AUTOMATIC, MANUAL, FORM }

/**
 * 平台条目是否还差联网获取：跳转链接/私有协议由账号拼出的平台（注册表中有链接模板），
 * 粘贴的链接还没提出账号时需要先「开始获取」；微信/网站等无链接模板平台直接保存即可。
 */
internal fun platformEntryNeedsFetch(fieldKey: String, entry: PlatformEntry): Boolean {
    if (!entry.value.isNullOrBlank()) return false
    val def = FIELD_DEF_MAP[fieldKey] ?: return false
    if (def.linkSource == LinkSource.NO_LINK || def.linkTemplate == null) return false
    val link = entry.originalLink?.takeIf(String::isNotBlank) ?: entry.jumpLink
    return link.startsWith("http")
}

@Immutable
internal data class PlatformCandidate(
    val lineNumber: Int,
    val fieldKey: String?,
    val entry: PlatformEntry?,
    val message: String? = null
)

@Immutable
internal data class PlatformListItem(
    val definition: PlatformFieldDef,
    val initial: String,
    val isAdded: Boolean
)

@Immutable
internal data class AddPlatformUiState(
    val step: AddPlatformStep = AddPlatformStep.AUTOMATIC,
    val input: String = "",
    val candidates: List<PlatformCandidate> = emptyList(),
    val query: String = "",
    val platforms: List<PlatformListItem> = emptyList(),
    val selectedKey: String = "",
    val customName: String = "",
    val account: String = "",
    val auxiliaryAccount: String = "",
    val displayName: String = "",
    val pending: Map<String, PlatformEntry> = emptyMap(),
    val error: String? = null,
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val isSaved: Boolean = false,
    val isFetchingProfiles: Boolean = false
) {
    val additions: Map<String, PlatformEntry>
        get() = pending + candidates.filter { it.entry != null && it.message == null }
            .associate { requireNotNull(it.fieldKey) to requireNotNull(it.entry) }

    /** 链接尚未识别出账号；昵称、头像补全由引导确认步骤独立处理。 */
    val needsProfileFetch: Boolean
        get() = candidates.any { it.fieldKey != null && it.entry != null && it.message == null &&
            platformEntryNeedsFetch(it.fieldKey, it.entry) } ||
            pending.any { (key, entry) -> platformEntryNeedsFetch(key, entry) }

    val hasDraft: Boolean
        get() = input.isNotBlank() || pending.isNotEmpty() || account.isNotBlank() ||
            auxiliaryAccount.isNotBlank() || displayName.isNotBlank() || customName.isNotBlank()
}
