package top.mcxiafeng.badger.domain

import android.util.Log
import kotlinx.coroutines.flow.first
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.data.repository.CollectionRepository
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.mcxiafeng.badger.data.repository.FieldRepository
import top.mcxiafeng.badger.ocr.ExtractedContactInfo
import top.mcxiafeng.badger.pages.scanner.buildPlatformEntries
import top.mcxiafeng.badger.pages.scanner.stripFieldKeySuffix
import javax.inject.Inject

/**
 * 保存扫描联系人 UseCase
 *
 * 编排流程：插入联系人 → 保存平台条目 → 解析字段 ID → 保存字段值 → 添加到名片夹
 */
class SaveScannedContactUseCase @Inject constructor(
    private val contactRepository: ContactRepository,
    private val fieldRepository: FieldRepository,
    private val collectionRepository: CollectionRepository
) {
    suspend operator fun invoke(
        contact: Contact,
        extractedInfo: ExtractedContactInfo,
        collectionId: Long,
        sourceType: String,
        rawData: String? = null,
        ocrText: String? = null,
        qrCodeContent: String? = null
    ) {
        save(contact, extractedInfo, collectionId, sourceType, rawData, ocrText, qrCodeContent,
            contactRepository::updateContactPlatform)
    }

    internal suspend fun save(
        contact: Contact,
        extractedInfo: ExtractedContactInfo,
        collectionId: Long,
        sourceType: String,
        rawData: String?,
        ocrText: String? = null,
        qrCodeContent: String? = null,
        writePlatform: suspend (Long, String, PlatformEntry) -> Unit,
    ): Long {
        val contactId = contactRepository.insertContact(contact)

        // 平台条目写入 contact_platforms（与扫码链路 ScannerSaver 一致；
        // 此前缺失导致 HCE 碰一碰收到的联系人丢失网站等平台条目）
        val platformEntries = buildPlatformEntries(extractedInfo)
        for ((key, entry) in platformEntries) {
            writePlatform(contactId, key, entry)
        }
        Log.d(TAG, "保存联系人平台条目: contactId=$contactId, keys=${platformEntries.keys}")

        // 保存联系方式字段值（支持同平台多值）
        val fieldMap = mutableListOf<Pair<Long, String>>()
        val fieldValues = extractedInfo.toFieldValues()
        val enabledFields = fieldRepository.getAllEnabledFields().first()
        val fieldKeyToId = enabledFields.associate { it.fieldKey to it.id }
        for ((key, value) in fieldValues) {
            val baseKey = stripFieldKeySuffix(key)
            val fieldId = fieldKeyToId[baseKey] ?: continue
            fieldMap.add(fieldId to value)
        }

        if (fieldMap.isNotEmpty()) {
            fieldRepository.saveContactFieldValues(contactId, fieldMap)
        }

        collectionRepository.addContactToCollection(
            contactId = contactId,
            collectionId = collectionId,
            sourceType = sourceType,
            rawData = rawData,
            ocrText = ocrText,
            qrCodeContent = qrCodeContent
        )
        return contactId
    }

    private companion object {
        const val TAG = "SaveScannedContactUseCaseTester"
    }
}
