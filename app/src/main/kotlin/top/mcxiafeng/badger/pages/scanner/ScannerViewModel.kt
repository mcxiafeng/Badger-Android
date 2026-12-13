package top.mcxiafeng.badger.pages.scanner

import android.util.Log
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.BadgerApplication
import top.mcxiafeng.badger.ai.AiTagException
import top.mcxiafeng.badger.ai.AiTagGenerator
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.DuplicateCheckResult
import top.mcxiafeng.badger.data.MergeChoice
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.data.ensureCollectionId
import top.mcxiafeng.badger.di.IoDispatcher
import top.mcxiafeng.badger.data.repository.CollectionRepository
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.mcxiafeng.badger.data.repository.FieldRepository
import top.mcxiafeng.badger.data.repository.TagRepository
import top.mcxiafeng.badger.ocr.ExtractedContactInfo
import org.opencv.OpenCV
import com.king.wechat.qrcode.WeChatQRCodeDetector

/**
 * 扫描页面的 ViewModel
 *
 * 承接扫描结果的保存/合并/附加编排（原在 ScannerPage Composable 内直调仓库），
 * 并为结果弹窗提供只读数据口（查重、联系人搜索、标签列表），UI 层不直接访问 Repository。
 */
@HiltViewModel
class ScannerViewModel @Inject constructor(
    private val contactRepository: ContactRepository,
    private val fieldRepository: FieldRepository,
    private val collectionRepository: CollectionRepository,
    private val tagRepository: TagRepository,
    private val aiTagGenerator: AiTagGenerator,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    // ========== 结果弹窗只读数据口 ==========

    /** 联系人选择器搜索 */
    fun searchContacts(query: String): Flow<List<Contact>> = contactRepository.searchContacts(query)

    /** 「本次扫描标记」配置面板的标签列表 */
    fun observeAllTags(): Flow<List<Tag>> = tagRepository.observeAllTags()

    suspend fun upsertTag(name: String, color: Long, source: String = "manual"): Long =
        tagRepository.upsertTag(name, color, source)

    suspend fun checkDuplicate(
        newContactName: String,
        fieldValues: Map<String, String>,
        customFieldValues: Map<Long, String> = emptyMap()
    ): DuplicateCheckResult = withContext(ioDispatcher) {
        contactRepository.checkDuplicate(newContactName, fieldValues, customFieldValues)
    }

    suspend fun fieldValueMap(contactId: Long): Map<String, String> = withContext(ioDispatcher) {
        fieldRepository.getFieldValueMapByContact(contactId)
    }

    // ========== 保存编排 ==========

    /**
     * 保存扫描结果：合并到已有联系人或新建一批联系人，随后应用标记 Tag；
     * 全新联系人批次再后台 AI 贴标签。UI 在调用后立即重置扫描状态（fire-and-forget）。
     *
     * @param sourceType 必须在 UI 重置状态前取好（qrCodeContents 非空为 "scan"，否则 "photo"）
     */
    fun saveScanResults(
        selectedItems: List<Pair<String, ExtractedContactInfo>>,
        existingContact: Contact?,
        conflictResolutions: Map<String, MergeChoice>,
        markerConfig: ScanMarkerConfig,
        targetCollectionId: Long?,
        sourceType: String
    ) {
        val firstInfo = selectedItems.firstOrNull()?.second ?: return
        val isNewContactBatch = existingContact == null
        Log.d(TAG, "保存扫描结果: items=${selectedItems.size}, merge=${!isNewContactBatch}, sourceType=$sourceType")
        viewModelScope.launch(ioDispatcher) {
            val savedContactIds = mutableListOf<Long>()
            if (existingContact != null) {
                val entries = buildMergeEntries(contactRepository, fieldRepository, existingContact.id, firstInfo)
                val newName = if (firstInfo.name != null && firstInfo.name != existingContact.name) firstInfo.name else null
                val resolvedEntries = entries.map { entry ->
                    val resolution = conflictResolutions[entry.fieldKey]
                    if (resolution != null) entry.copy(selectedValue = resolution) else entry
                }
                val duplicateKeys = entries.filter { it.existingValue != null && it.existingValue == it.newValue }
                    .map { it.fieldKey }.toSet()
                mergeFieldsToContact(
                    contactRepository = contactRepository,
                    fieldRepository = fieldRepository,
                    collectionRepository = collectionRepository,
                    existingContact = existingContact,
                    newInfo = firstInfo,
                    mergeEntries = resolvedEntries,
                    collectionId = ensureCollectionId(collectionRepository, targetCollectionId),
                    sourceType = sourceType,
                    qrCodeContent = selectedItems.firstOrNull()?.first,
                    ocrResult = null,
                    chosenName = newName,
                    duplicateFieldKeys = duplicateKeys
                )
                savedContactIds += existingContact.id
            } else {
                selectedItems.forEach { (qrContent, info) ->
                    val contact = Contact(
                        name = info.name ?: "未知联系人",
                        avatarUrl = info.avatarUrl
                    )
                    savedContactIds += saveScannedContact(
                        contactRepository, fieldRepository, collectionRepository,
                        contact, info, sourceType, qrContent, null, targetCollectionId
                    )
                }
            }
            applyMarkerTag(savedContactIds, markerConfig)
            if (isNewContactBatch) runAiTagging(savedContactIds)
        }
    }

    /**
     * 附加扫描字段到已有联系人（无可附加字段时仅 bump updateTime），
     * 完成后（含标记 Tag）在主线程回调 [onFinished] 供 UI 提示并重置。
     */
    fun attachToExisting(
        contact: Contact,
        info: ExtractedContactInfo,
        markerConfig: ScanMarkerConfig,
        onFinished: () -> Unit
    ) {
        Log.d(TAG, "附加到已有联系人: contact=${contact.name}, platforms=${info.platforms}")
        viewModelScope.launch(ioDispatcher) {
            if (info.platforms.isNotEmpty() || info.phone != null || info.email != null) {
                val fieldKeys = info.toFieldValues().keys.toList()
                attachToExistingContact(
                    contactRepository = contactRepository,
                    fieldRepository = fieldRepository,
                    collectionRepository = collectionRepository,
                    existingContact = contact,
                    info = info,
                    selectedFields = fieldKeys,
                    customFields = emptyMap(),
                    networkResult = null
                )
            } else {
                // 没平台字段可附加:仅更新 contact.updateTime(原 addStyleOnly 的副作用)
                contactRepository.updateContact(
                    (contactRepository.getContactById(contact.id) ?: contact)
                        .copy(updateTime = System.currentTimeMillis())
                )
            }
            applyMarkerTag(listOf(contact.id), markerConfig)
            withContext(Dispatchers.Main) { onFinished() }
        }
    }

    private suspend fun applyMarkerTag(contactIds: List<Long>, markerConfig: ScanMarkerConfig) {
        if (!markerConfig.enabled || markerConfig.tagId == null) return
        contactIds.forEach { cid ->
            try {
                tagRepository.addTagToContact(cid, markerConfig.tagId)
                Log.d(TAG, "应用本次扫描标记 tagId=${markerConfig.tagId} -> contactId=$cid")
            } catch (e: Exception) {
                Log.e(TAG, "应用标记 Tag 失败 cid=$cid", e)
            }
        }
    }

    /** 全新联系人批次：后台逐个 AI 贴标签，失败降级本地匹配，静默不打扰用户。 */
    private fun runAiTagging(contactIds: List<Long>) {
        contactIds.forEach { cid ->
            viewModelScope.launch(ioDispatcher) {
                try {
                    val bio = contactRepository.getContactById(cid)?.bio
                    if (bio.isNullOrBlank()) {
                        Log.d(TAG, "后台 AI 打标跳过: contactId=$cid 无 bio")
                        return@launch
                    }
                    val existingTags = tagRepository.getAllTagsOnce()
                    val candidates = try {
                        aiTagGenerator.suggest(bio, existingTags)
                    } catch (e: AiTagException) {
                        Log.w(TAG, "后台 AI 失败,降级 fallbackLocal: cid=$cid, ${e.message}")
                        aiTagGenerator.fallbackLocal(bio, existingTags)
                    }
                    candidates.forEach { c ->
                        val tagId = if (c.matchedExisting && c.existingTagId != null) {
                            c.existingTagId
                        } else {
                            tagRepository.upsertTag(c.name, c.color, source = "ai")
                        }
                        tagRepository.addTagToContact(cid, tagId)
                    }
                    Log.d(TAG, "后台 AI 打标完成: contactId=$cid, candidates=${candidates.size}")
                } catch (e: Exception) {
                    // [修复防御]: 后台静默失败,不打扰用户
                    Log.e(TAG, "后台 AI 打标失败: contactId=$cid", e)
                }
            }
        }
    }

    // ========== 扫描库就绪兜底 ==========

    companion object {
        private const val TAG = "ScannerViewModelTester"
        private val initMutex = Mutex()
        @Volatile
        private var openCvInitialized = false

        /**
         * 暴露给单测用的探针：判断 OpenCV/WeChatQRCode 是否已初始化。
         * 生产代码请勿依赖此方法。
         */
        internal fun isOpenCvInitialized(): Boolean = openCvInitialized
    }

    /**
     * OpenCV/WeChatQRCode 幂等兜底初始化：页面进入时调用。
     * Application 已后台预热，此处兜底预热失败或未完成的场景。
     */
    suspend fun ensureScannerReady() {
        if (openCvInitialized) return
        initMutex.withLock {
            if (openCvInitialized) return@withLock
            try {
                OpenCV.initOpenCV()
                WeChatQRCodeDetector.init(BadgerApplication.getInstance())
                Log.d(TAG, "WeChatQRCode 懒加载完成（OpenCV 由 Application 兜底）")
            } catch (e: IllegalStateException) {
                Log.w(TAG, "WeChatQRCode 懒加载跳过（Application 未就绪，可能是测试环境）", e)
            } catch (e: UnsatisfiedLinkError) {
                // Robolectric 等没有 native lib 的环境下 System.loadLibrary 会抛此异常
                Log.w(TAG, "WeChatQRCode 懒加载跳过（native 库未加载，可能是测试环境）", e)
            }
            openCvInitialized = true
        }
    }
}
