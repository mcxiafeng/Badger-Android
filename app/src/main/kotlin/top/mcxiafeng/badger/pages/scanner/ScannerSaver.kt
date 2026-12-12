package top.mcxiafeng.badger.pages.scanner

import android.util.Log
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import top.mcxiafeng.badger.network.adapter.PlatformAdapterRegistry
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.repository.CollectionRepository
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.mcxiafeng.badger.data.repository.FieldRepository
import top.mcxiafeng.badger.data.FieldMergeEntry
import top.mcxiafeng.badger.data.MergeChoice
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.data.ensureCollectionId
import top.mcxiafeng.badger.domain.ParsePlatformInputUseCase.Companion.personalCard
import top.mcxiafeng.badger.ocr.ExtractedContactInfo
import top.mcxiafeng.badger.ocr.FIELD_DEF_MAP
import top.mcxiafeng.badger.ocr.PLATFORM_FIELD_KEYS
import top.mcxiafeng.badger.ocr.buildPlatformLink

private const val TAG = "ScannerSaverTester"

/** 只在联系人、所选字段和扫描来源均已写入后返回本次写入的平台。 */
internal data class SavedScan(val contactId: Long, val entries: Map<String, PlatformEntry>)

internal suspend fun saveScannedContact(
    contactRepository: ContactRepository,
    fieldRepository: FieldRepository,
    collectionRepository: CollectionRepository,
    contact: Contact,
    info: ExtractedContactInfo,
    sourceType: String,
    qrCodeContent: String?,
    ocrResult: String?,
    collectionId: Long? = null
): SavedScan {
    val effectiveCollectionId = ensureCollectionId(collectionRepository, collectionId)
    val contactId = contactRepository.insertContact(contact)
    val platformEntries = contactRepository.writeScanPlatforms(contactId, info, emptySet())
    val fieldMap = buildFieldMap(fieldRepository, info)
    if (fieldMap.isNotEmpty()) {
        fieldRepository.saveContactFieldValues(contactId, fieldMap)
    }
    collectionRepository.addContactToCollection(
        contactId = contactId,
        collectionId = effectiveCollectionId,
        sourceType = sourceType,
        rawData = info.rawText,
        ocrText = ocrResult,
        qrCodeContent = qrCodeContent
    )
    return SavedScan(contactId, platformEntries)
}

private suspend fun ContactRepository.writeScanPlatforms(
    contactId: Long,
    info: ExtractedContactInfo,
    excluded: Set<String>,
): Map<String, PlatformEntry> {
    val entries = buildPlatformEntries(info) - excluded
    for ((key, entry) in entries) {
        currentCoroutineContext().ensureActive()
        updateContactPlatform(contactId, key, entry)
    }
    Log.d(TAG, "本次写入平台数=${entries.size}")
    return entries
}

/**
 * 从 fieldKey 中剥离去重后缀（如 "qq_1" → "qq"，"phone_2" → "phone"）
 */
internal fun stripFieldKeySuffix(key: String): String {
    val idx = key.lastIndexOf('_')
    if (idx <= 0) return key
    val suffix = key.substring(idx + 1)
    return if (suffix.all { it.isDigit() }) key.substring(0, idx) else key
}

/** 平台按联系人和平台键唯一；普通字段才允许追加第二个值。 */
internal fun canAppendScanField(key: String) = stripFieldKeySuffix(key) !in PLATFORM_FIELD_KEYS

/**
 * 从 ExtractedContactInfo 中构建 Contact.platforms 映射
 *
 * 仅处理社交平台字段（PLATFORM_FIELD_KEYS），将扁平值转为 PlatformEntry：
 * - value = 扫描提取的 ID/账号
 * - jumpLink = 通过 buildPlatformLink 自动生成（AUTO/NO_LINK）
 * - LINK_ONLY 平台不生成 jumpLink（需用户手动粘贴链接）
 */
internal fun buildPlatformEntries(info: ExtractedContactInfo): Map<String, PlatformEntry> {
    val result = mutableMapOf<String, PlatformEntry>()
    for ((key, value) in info.platforms) {
        val baseKey = stripFieldKeySuffix(key)
        if (baseKey !in PLATFORM_FIELD_KEYS) continue
        if (value.isBlank()) continue
        // 同一 fieldKey 多值时，只保留第一个
        if (baseKey in result) continue
        val original = info.rawText.takeIf { personalCard(it) == (baseKey to value) }
        result[baseKey] = scanPlatformEntry(baseKey, original ?: value)
    }
    return result
}

/** 只从注册表中的规范个人主页模板提取明确账号。短链和其他地址原样本地保存。 */
internal fun scanPlatformEntry(key: String, value: String): PlatformEntry {
    personalCard(value)?.takeIf { it.first == key }?.let { (_, account) ->
        val jump = if (value.isWebLink()) value else buildPlatformLink(key, account)
        return PlatformEntry(jumpLink = jump, originalLink = value, value = account)
    }
    val def = FIELD_DEF_MAP[key]
    val template = def?.linkTemplate
    if (!value.isWebLink() || template == null) {
        return PlatformEntry(jumpLink = buildPlatformLink(key, value), value = value)
    }
    val link = PlatformEntry(jumpLink = value, originalLink = value)
    val policy = PlatformAdapterRegistry.getAdapter(def.contactType)?.automaticProfile ?: return link
    val url = value.toHttpUrlOrNull() ?: return link
    val pattern = template.replace("%s", ACCOUNT_SLOT).toHttpUrlOrNull() ?: return link
    if (url.host != pattern.host || url.username.isNotEmpty() || url.password.isNotEmpty()) return link
    val parameter = pattern.queryParameterNames.singleOrNull { pattern.queryParameter(it) == ACCOUNT_SLOT }
    val account = if (parameter != null) {
        if (url.encodedPath != pattern.encodedPath) return link
        url.queryParameterValues(parameter).singleOrNull()
    } else {
        val parts = url.pathSegments.dropLastWhile { it.isBlank() }
        if (parts.dropLast(1) != pattern.pathSegments.dropLast(1)) return link
        parts.lastOrNull()
    }
    return link.copy(value = account?.takeIf(policy.accepts))
}

private const val ACCOUNT_SLOT = "account-slot"

/**
 * 将平台数据合并到已有 Contact.platforms 中
 */
internal fun mergePlatformEntries(
    existing: Map<String, PlatformEntry>?,
    newEntries: Map<String, PlatformEntry>
): Map<String, PlatformEntry> {
    val merged = (existing?.toMutableMap() ?: mutableMapOf())
    for ((key, entry) in newEntries) {
        if (key !in merged) {
            merged[key] = entry
        }
    }
    return merged
}

/**
 * 将 [ExtractedContactInfo] 中的字段值映射为 fieldId → value 列表
 *
 * 支持同平台多值：如 qq_1 和 qq 都映射到同一个 fieldId，生成独立记录。
 */
internal suspend fun buildFieldMap(
    fieldRepository: FieldRepository,
    info: ExtractedContactInfo,
    filterKeys: Set<String>? = null
): List<Pair<Long, String>> {
    val result = mutableListOf<Pair<Long, String>>()
    val fields = fieldRepository.getAllEnabledFields().first()
    val fieldKeyToId = fields.associate { it.fieldKey to it.id }
    val fieldValues = info.toFieldValues()
    for ((key, value) in fieldValues) {
        val baseKey = stripFieldKeySuffix(key)
        if (baseKey in PLATFORM_FIELD_KEYS) continue
        if (filterKeys != null && baseKey !in filterKeys && key !in filterKeys) continue
        val fieldId = fieldKeyToId[baseKey] ?: continue
        result.add(fieldId to value)
    }
    return result
}

internal fun scanFieldIdentity(key: String, value: String): String {
    val base = stripFieldKeySuffix(key)
    if (base !in PLATFORM_FIELD_KEYS) return value
    return scanPlatformEntry(base, value).value ?: value
}

/** 平台来自平台表，电话等普通字段还要保留同一联系人下的第二个及后续值。 */
internal suspend fun FieldRepository.scanStoredValues(contactId: Long): Map<String, Set<String>> {
    val stored = getFieldValueMapByContact(contactId).mapValuesTo(mutableMapOf()) { linkedSetOf(it.value) }
    val keys = getAllEnabledFields().first().associate { it.id to it.fieldKey }
    for (row in getFieldValuesByContactOnce(contactId)) {
        val key = keys[row.fieldId] ?: continue
        if (key !in PLATFORM_FIELD_KEYS) stored.getOrPut(key) { linkedSetOf() }.add(row.value)
    }
    return stored
}

/**
 * 构建字段合并对比列表
 *
 * 将新扫描结果与已有联系人的字段逐一对比，生成合并条目列表。
 */
internal suspend fun buildMergeEntries(
    fieldRepository: FieldRepository,
    existingContactId: Long,
    newInfo: ExtractedContactInfo
): List<FieldMergeEntry> {
    val existingMap = fieldRepository.scanStoredValues(existingContactId)
    val newMap = newInfo.toFieldValues()
    val enabledFields = fieldRepository.getAllEnabledFields().first()
    val fieldNameMap = enabledFields.associate { it.fieldKey to it.fieldName }

    val entries = newMap.mapNotNull { (key, newValue) ->
        val base = stripFieldKeySuffix(key)
        val previous = existingMap[base].orEmpty()
        if (scanFieldIdentity(key, newValue) in previous) return@mapNotNull null
        FieldMergeEntry(
            fieldKey = key,
            fieldName = fieldNameMap[base] ?: base,
            existingValue = previous.firstOrNull(),
            newValue = newValue,
            selectedValue = if (previous.isNotEmpty() && !canAppendScanField(key)) MergeChoice.KEEP else MergeChoice.APPEND
        )
    }
    Log.d(TAG, "生成合并条目，数量=${entries.size}")
    return entries
}

/**
 * 按用户选择合并字段到已有联系人
 *
 * 根据合并条目中用户的选择：
 * - KEEP：不做任何操作
 * - REPLACE：替换已有字段值为新值
 * - APPEND：追加新值（同一字段多个值）
 * 并新增一条 ScanResult 记录。
 */
internal suspend fun mergeFieldsToContact(
    contactRepository: ContactRepository,
    fieldRepository: FieldRepository,
    collectionRepository: CollectionRepository,
    existingContact: Contact,
    newInfo: ExtractedContactInfo,
    mergeEntries: List<FieldMergeEntry>,
    collectionId: Long,
    sourceType: String,
    qrCodeContent: String?,
    ocrResult: String?,
    chosenName: String? = null,
): SavedScan {
    fieldRepository.mergeScanValues(existingContact.id, mergeEntries)
    // contact_platforms 每个平台只有一项。已有账号只接受明确替换，不能把 APPEND 写入普通字段。
    val existingKeys = contactRepository.getContactPlatformKeys(existingContact.id)
    val selected = mergeEntries.filter { entry ->
        val base = stripFieldKeySuffix(entry.fieldKey)
        base in PLATFORM_FIELD_KEYS && when (entry.selectedValue) {
            MergeChoice.KEEP -> false
            MergeChoice.REPLACE -> true
            MergeChoice.APPEND -> base !in existingKeys
        }
    }.associate { it.fieldKey to newInfo.platforms.getValue(it.fieldKey) }
    val entries = contactRepository.writeScanPlatforms(existingContact.id, newInfo.copy(platforms = selected), emptySet())
    val freshContact = contactRepository.getContactById(existingContact.id) ?: existingContact
    val updatedName = if (freshContact.name == existingContact.name) chosenName ?: freshContact.name else freshContact.name
    contactRepository.updateContact(
        freshContact.copy(name = updatedName, updateTime = System.currentTimeMillis())
    )

    // 新增 ScanResult 记录
    collectionRepository.addContactToCollection(
        contactId = existingContact.id,
        collectionId = collectionId,
        sourceType = sourceType,
        rawData = newInfo.rawText,
        ocrText = ocrResult,
        qrCodeContent = qrCodeContent
    )
    return SavedScan(existingContact.id, entries)
}

private suspend fun FieldRepository.mergeScanValues(contactId: Long, entries: List<FieldMergeEntry>) {
    val fieldIds = getAllEnabledFields().first().associate { it.fieldKey to it.id }
    for (entry in entries) {
        currentCoroutineContext().ensureActive()
        if (entry.selectedValue == MergeChoice.KEEP) continue
        val base = stripFieldKeySuffix(entry.fieldKey)
        if (base in PLATFORM_FIELD_KEYS) continue
        val fieldId = fieldIds[base] ?: continue
        val newValue = entry.newValue ?: continue
        val target = if (entry.selectedValue == MergeChoice.REPLACE) {
            getFieldValuesByContactOnce(contactId).find { it.fieldId == fieldId }
        } else null
        if (target == null) saveContactFieldValues(contactId, mapOf(fieldId to newValue))
        else updateFieldValue(target.copy(value = newValue, updateTime = System.currentTimeMillis()))
        Log.d(TAG, "处理合并字段，选择=${entry.selectedValue}")
    }
}

/**
 * 将扫描到的联系方式附加到已有联系人
 *
 * 根据用户在 AttachFieldDialog 中勾选的字段，逐一保存到已有联系人。
 * 同值跳过、异值更新、空值新增。
 */
internal suspend fun attachToExistingContact(
    contactRepository: ContactRepository,
    fieldRepository: FieldRepository,
    collectionRepository: CollectionRepository,
    existingContact: Contact,
    info: ExtractedContactInfo,
    selectedFields: List<String>,
    customFields: Map<Int, String>,
): SavedScan {
    val selected = selectedFields.toSet()
    val entries = contactRepository.writeScanPlatforms(
        existingContact.id, info.copy(platforms = info.platforms.filterKeys { it in selected }),
        contactRepository.getContactPlatformKeys(existingContact.id)
    )
    val freshContact = contactRepository.getContactById(existingContact.id) ?: existingContact
    contactRepository.updateContact(freshContact.copy(updateTime = System.currentTimeMillis()))

    // 按用户勾选保存系统字段值：同值跳过，不同值一律新增（允许同字段多值）
    val fields = buildFieldMap(fieldRepository, info, filterKeys = selected)
    if (fields.isNotEmpty()) {
        val existing = fieldRepository.getFieldValuesByContactOnce(existingContact.id)
        val additions = fields.filterNot { (id, value) -> existing.any { it.fieldId == id && it.value == value } }
        if (additions.isNotEmpty()) fieldRepository.saveContactFieldValues(existingContact.id, additions)
    }

    if (customFields.isNotEmpty()) {
        val customFieldMap = mutableMapOf<Long, String>()
        val customFieldDefs = fieldRepository.getAllEnabledCustomFields().first()
        for ((index, value) in customFields) {
            val matchedField = customFieldDefs.find { it.fieldName == value.split(":").getOrNull(0)?.trim() }
            if (matchedField != null) {
                customFieldMap[matchedField.id] = value
            }
        }
        if (customFieldMap.isNotEmpty()) {
            fieldRepository.saveContactCustomFieldValues(existingContact.id, customFieldMap)
        }
    }

    val collectionId = ensureCollectionId(collectionRepository, null)
    collectionRepository.addContactToCollection(
        contactId = existingContact.id,
        collectionId = collectionId,
        sourceType = "scan",
        rawData = info.rawText,
        ocrText = null,
        qrCodeContent = null
    )
    return SavedScan(existingContact.id, entries)
}
