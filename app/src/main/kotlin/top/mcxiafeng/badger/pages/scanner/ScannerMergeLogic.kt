package top.mcxiafeng.badger.pages.scanner

import top.mcxiafeng.badger.domain.ParsePlatformInputUseCase.Companion.personalCard
import top.mcxiafeng.badger.network.ContactType
import top.mcxiafeng.badger.ocr.ALIAS_TO_KEY_MAP
import top.mcxiafeng.badger.ocr.ExtractedContactInfo
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import top.mcxiafeng.badger.ocr.PLATFORM_FIELDS

/**
 * 从 resolveStates 和 ocrExtractedInfo 合并名字的纯函数逻辑。
 *
 * 优先级：网络昵称（按 infoPriority）→ OCR 名字 → 本地解析名字 → "未知联系人"
 */
fun computeMergedName(
    resolveStates: Map<String, QrResolveState>,
    ocrResolveStates: Map<String, QrResolveState>,
    ocrExtractedInfo: ExtractedContactInfo?,
    infoPriority: List<ContactType>
): String {
    val allResults = resolveStates.values.mapNotNull { it.networkResult } +
            ocrResolveStates.values.mapNotNull { it.networkResult }
    return infoPriority.firstNotNullOfOrNull { type ->
        allResults.firstOrNull { it.type == type && it.nickname.isNotBlank() }?.nickname
    } ?: allResults.firstOrNull { it.nickname.isNotBlank() }?.nickname
    ?: ocrExtractedInfo?.name?.ifBlank { null }
    ?: resolveStates.values.mapNotNull { it.extractedInfo?.name?.ifBlank { null } }.firstOrNull()
    ?: "未知联系人"
}

internal fun computeMergedAvatar(
    codes: Map<String, QrResolveState>,
    ocr: Map<String, QrResolveState>,
    info: ExtractedContactInfo?,
    priority: List<ContactType>,
): String? {
    val results = (codes.values + ocr.values).mapNotNull { it.networkResult }
    return priority.firstNotNullOfOrNull { type ->
        results.firstOrNull { it.type == type && it.avatarUrl.isNotBlank() }?.avatarUrl
    } ?: results.firstOrNull { it.avatarUrl.isNotBlank() }?.avatarUrl ?: info?.avatarUrl
}

internal fun scanSelection(
    contents: List<String>, states: Map<String, QrResolveState>, excluded: Set<String> = emptySet(),
): List<Pair<String, ExtractedContactInfo>> = contents.map { content ->
    // 每个码在开始异步解析之前已有可保存的本地结果。
    val state = states.getValue(content)
    val info = requireNotNull(state.extractedInfo)
    content to info.copy(avatarUrl = info.avatarUrl ?: state.avatarUrl?.ifBlank { null }, platforms = info.platforms - excluded)
}

/** 取消勾选后，字段和从该账号得到的昵称、头像一起退出保存范围。 */
internal fun selectedPhotoInfo(
    fields: List<SelectableField>,
    checked: Set<String>,
    codes: Map<String, QrResolveState>,
    ocr: Map<String, QrResolveState>,
    local: ExtractedContactInfo?,
    priority: List<ContactType>,
    rawText: String,
): ExtractedContactInfo {
    val selected = fields.filter { it.key in checked }
    val sources = selected.mapNotNull { it.sourceCode }.toSet()
    val selectedText = local?.takeIf { selected.any { field -> field.sourceCode == null } }
    // 本机提取账号后，保留其原始名片地址，不能借用其他码的原文。
    val cardSource = selected.firstNotNullOfOrNull { field ->
        field.sourceCode?.takeIf { personalCard(it) == (stripFieldKeySuffix(field.key) to field.value) }
    }
    val info = ExtractedContactInfo(
        platforms = selected.associate { it.key to it.value },
        rawText = cardSource ?: rawText.takeIf { it in sources } ?: sources.firstOrNull().orEmpty(),
    )
    val results = (codes.values + ocr.values).mapNotNull { it.networkResult }
        .matchingEntries(buildPlatformEntries(info))
    val includedCodes = codes.filter { (key, state) ->
        key in sources && (state.networkResult == null || state.networkResult in results)
    }
    val includedOcr = ocr.filterValues { it.networkResult in results }
    return info.copy(
        name = computeMergedName(includedCodes, includedOcr, selectedText, priority),
        avatarUrl = computeMergedAvatar(includedCodes, includedOcr, selectedText, priority),
    )
}

/**
 * 从 resolveStates 和 ocrExtractedInfo 合并字段列表的纯函数逻辑。
 *
 * 收集顺序：网络解析结果 → QR 本地解析结果 → OCR 结果
 * 然后按优先级排序 + 同 key:value 去重
 */
fun computeMergedFields(
    resolveStates: Map<String, QrResolveState>,
    ocrResolveStates: Map<String, QrResolveState>,
    ocrExtractedInfo: ExtractedContactInfo?,
    fieldOrder: Map<String, Int>
): List<SelectableField> {
    val fields = mutableListOf<SelectableField>()

    for ((code, state) in resolveStates) {
        if (state.extractedInfo?.platforms.isNullOrEmpty()) fields.addResolved(state, code)
    }
    for ((key, state) in ocrResolveStates) {
        if (key !in ocrExtractedInfo?.platforms.orEmpty()) fields.addResolved(state, null)
    }
    for ((code, state) in resolveStates) state.extractedInfo?.let { fields.addExtracted(it, code) }
    ocrExtractedInfo?.let { fields.addExtracted(it, null) }

    // 按优先级排序 → 去重
    val sorted = fields.sortedBy { fieldOrder[stripFieldKeySuffix(it.key)] ?: Int.MAX_VALUE }
    val seen = mutableSetOf<Pair<String, String>>()
    val seenValues = mutableSetOf<String>()
    val counts = mutableMapOf<String, Int>()
    return sorted.mapNotNull { field ->
        val base = stripFieldKeySuffix(field.key)
        val account = if (field.value.isWebLink()) scanPlatformEntry(base, field.value).value else null
        if (field.value in seenValues || !seen.add(base to (account ?: field.value))) return@mapNotNull null
        seenValues.add(field.value)
        val index = counts.getOrDefault(base, 0)
        counts[base] = index + 1
        field.copy(key = if (index == 0) base else "${base}_$index")
    }
}

private fun MutableList<SelectableField>.addResolved(state: QrResolveState, source: String?) {
    val result = state.networkResult ?: return
    val def = PLATFORM_FIELDS.firstOrNull { it.contactType == result.type } ?: return
    val value = result.contactMap[def.fieldKey] ?: return
    add(SelectableField(def.fieldKey, def.displayName, value, source))
}

private fun MutableList<SelectableField>.addExtracted(info: ExtractedContactInfo, source: String?) {
    info.phone?.split(",", "，", ";", " ")?.filter { it.isNotBlank() }?.forEach {
        add(SelectableField("phone", "电话", it.trim(), source))
    }
    info.email?.let { add(SelectableField("email", "邮箱", it, source)) }
    for ((key, value) in info.platforms) {
        val base = stripFieldKeySuffix(key)
        add(SelectableField(base, FIELD_DEF_MAP[base]?.displayName ?: base, value, source))
    }
    if (source != null) return
    for (item in info.otherInfo) {
        val colon = item.indexOfAny(charArrayOf(':', '：'))
        if (colon <= 0) continue
        val key = ALIAS_TO_KEY_MAP[item.substring(0, colon).trim().lowercase()] ?: continue
        val value = item.substring(colon + 1).trim()
        if (value.isNotBlank()) add(SelectableField(key, FIELD_DEF_MAP[key]?.displayName ?: key, value))
    }
}
