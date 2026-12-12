package top.mcxiafeng.badger.pages.scanner

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.king.wechat.qrcode.WeChatQRCodeDetector
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.opencv.OpenCV
import top.mcxiafeng.badger.BadgerApplication
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.DuplicateCheckResult
import top.mcxiafeng.badger.data.MergeChoice
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.data.account.AccountScopedContext
import top.mcxiafeng.badger.data.ensureCollectionId
import top.mcxiafeng.badger.data.repository.CollectionRepository
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.mcxiafeng.badger.data.repository.FieldRepository
import top.mcxiafeng.badger.data.repository.TagRepository
import top.mcxiafeng.badger.di.IoDispatcher
import top.mcxiafeng.badger.domain.ContactProfileCompletion
import top.mcxiafeng.badger.domain.ParsePlatformInputUseCase
import top.mcxiafeng.badger.network.NetworkResolveResult
import top.mcxiafeng.badger.ocr.AiOcrConfig
import top.mcxiafeng.badger.ocr.ExtractedContactInfo
import top.mcxiafeng.badger.ocr.PLATFORM_FIELD_KEYS
import javax.inject.Inject

@HiltViewModel
class ScannerViewModel @Inject constructor(
    private val contactRepository: ContactRepository,
    private val fieldRepository: FieldRepository,
    private val collectionRepository: CollectionRepository,
    private val tagRepository: TagRepository,
    private val completion: ContactProfileCompletion,
    private val parseInput: ParsePlatformInputUseCase,
    @param:AccountScopedContext private val accountContext: Context,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {
    val profileCompletionEnabled get() = completion.enabled
    val aiOcrEnabled get() = AiOcrConfig.isAiOcrEnabled(accountContext)

    internal fun createPreview(
        contents: List<String>, ocrInfo: ExtractedContactInfo?, importToProfile: Boolean,
    ) = ScannerPreview(contents, ocrInfo, parseInput, completion.enabled, importToProfile)

    // 预览跟随弹窗协程，关闭即可取消。保存使用 viewModelScope，不受弹窗关闭影响。
    internal suspend fun resolvePreview(preview: ScannerPreview) = preview.resolve(ioDispatcher)

    /** 仅在用户确认拍照或选图后调用。OCR 上传授权与联系人资料补全相互独立。 */
    internal suspend fun processPhoto(bitmap: Bitmap): ScannerPhotoResult =
        withContext(ioDispatcher) { processScannerPhoto(accountContext, bitmap, parseInput) }

    fun searchContacts(query: String): Flow<List<Contact>> = contactRepository.searchContacts(query)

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

    internal suspend fun findDuplicates(name: String?, fields: Map<String, String>): ScanDuplicates {
        if (fields.isEmpty()) return ScanDuplicates()
        val identifiers = fields.mapValues { (key, value) -> scanFieldIdentity(key, value) }
        // 仓库接收基本字段名，每轮对每类字段只查一个值，避免 phone_1 被当作数据库字段名。
        val rounds = identifiers.entries.groupBy { it.key.removePrefix(stripFieldKeySuffix(it.key)) }
        val existing = rounds.values.firstNotNullOfOrNull { round ->
            val query = round.associate { stripFieldKeySuffix(it.key) to it.value }
            checkDuplicate(name.orEmpty(), query).existingContact
        } ?: return ScanDuplicates()
        val previous = fieldRepository.scanStoredValues(existing.id)
        val duplicateKeys = identifiers.filter { (key, value) -> value in previous[stripFieldKeySuffix(key)].orEmpty() }.keys
        val matchedTypes = duplicateKeys.mapTo(mutableSetOf(), ::stripFieldKeySuffix)
        val conflicts = identifiers.mapNotNull { (key, value) ->
            val base = stripFieldKeySuffix(key)
            val old = previous[base]?.firstOrNull() ?: return@mapNotNull null
            // 同类电话或邮箱已有精确匹配时，其余所选新值可直接追加。
            if (key in duplicateKeys || (base in matchedTypes && base !in PLATFORM_FIELD_KEYS)) null
            else key to ConflictFieldInfo(old, value)
        }.toMap()
        Log.d(TAG, "扫描查重，重复数=${duplicateKeys.size}，冲突数=${conflicts.size}")
        return ScanDuplicates(existing, duplicateKeys, conflicts, fields.size > duplicateKeys.size)
    }

    /** 每项独立完成写入、扫描标记和补全入队。sourceType 与预览快照在弹窗关闭前传入。 */
    fun saveScanResults(
        selectedItems: List<Pair<String, ExtractedContactInfo>>,
        existingContact: Contact?,
        conflictResolutions: Map<String, MergeChoice>,
        markerConfig: ScanMarkerConfig,
        targetCollectionId: Long?,
        sourceType: String,
        resolved: List<NetworkResolveResult> = emptyList(),
    ) {
        if (selectedItems.isEmpty()) return
        Log.d(TAG, "保存扫描结果，数量=${selectedItems.size}，合并=${existingContact != null}")
        viewModelScope.launch(ioDispatcher) {
            // 合并对话框对应单个目标，拍照多码在确认前已合为一项。
            val items = if (existingContact == null) selectedItems else selectedItems.take(1)
            for ((qrContent, info) in items) {
                currentCoroutineContext().ensureActive()
                val saved = if (existingContact == null) {
                    val contact = Contact(name = info.name?.ifBlank { null } ?: UNKNOWN_CONTACT, avatarUrl = info.avatarUrl)
                    saveScannedContact(
                        contactRepository, fieldRepository, collectionRepository,
                        contact, info, sourceType, qrContent, null, targetCollectionId
                    )
                } else {
                    mergeScan(existingContact, info, qrContent, conflictResolutions, targetCollectionId, sourceType)
                }
                applyMarkerTag(saved.contactId, markerConfig)
                completeSavedScan(saved, existingContact == null, resolved)
            }
        }
    }

    private suspend fun mergeScan(
        existing: Contact, info: ExtractedContactInfo, qrContent: String,
        choices: Map<String, MergeChoice>, collectionId: Long?, sourceType: String,
    ): SavedScan {
        val fields = buildMergeEntries(fieldRepository, existing.id, info).map { entry ->
            choices[entry.fieldKey]?.let { entry.copy(selectedValue = it) } ?: entry
        }
        // 平台昵称、vCard 姓名和 OCR 结果都只能补空，不能覆盖已有姓名。
        val chosenName = info.name?.takeIf { name ->
            (existing.name.isBlank() || existing.name == UNKNOWN_CONTACT) && name.isNotBlank() && name != UNKNOWN_CONTACT
        }
        return mergeFieldsToContact(
            contactRepository, fieldRepository, collectionRepository, existing, info, fields,
            ensureCollectionId(collectionRepository, collectionId), sourceType, qrContent, null, chosenName
        )
    }

    /** 无内容时仅更新时间与扫描标记，不触发首次询问或资料补全。 */
    fun attachToExisting(
        contact: Contact,
        info: ExtractedContactInfo,
        markerConfig: ScanMarkerConfig,
        resolved: List<NetworkResolveResult> = emptyList(),
        onFinished: () -> Unit
    ) {
        val fieldKeys = info.toFieldValues().filterValues { it.isNotBlank() }.keys.toList()
        Log.d(TAG, "附加到已有联系人，字段数=${fieldKeys.size}")
        viewModelScope.launch(ioDispatcher) {
            val saved = if (fieldKeys.isNotEmpty()) {
                attachToExistingContact(
                    contactRepository, fieldRepository, collectionRepository, contact, info, fieldKeys, emptyMap()
                )
            } else {
                val latest = contactRepository.getContactById(contact.id) ?: contact
                contactRepository.updateContact(latest.copy(updateTime = System.currentTimeMillis()))
                null
            }
            applyMarkerTag(contact.id, markerConfig)
            if (saved != null) completeSavedScan(saved, newContact = false, resolved)
            withContext(Dispatchers.Main) { onFinished() }
        }
    }

    private suspend fun applyMarkerTag(contactId: Long, markerConfig: ScanMarkerConfig) {
        val tagId = markerConfig.tagId ?: return
        currentCoroutineContext().ensureActive()
        try {
            tagRepository.addTagToContact(contactId, tagId)
            Log.d(TAG, "已应用本次扫描标记")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e(TAG, "应用扫描标记失败，异常=${error.javaClass.simpleName}")
        }
    }

    private suspend fun completeSavedScan(saved: SavedScan, newContact: Boolean, resolved: List<NetworkResolveResult>) {
        currentCoroutineContext().ensureActive()
        try {
            val matches = if (completion.enabled.value) resolved.matchingEntries(saved.entries) else emptyList()
            // 首次询问由服务负责，关闭开关只限制预览外发，不截断保存后的通知。
            completion.afterSave(saved.contactId, saved.entries, newContact, matches)
            Log.d(TAG, "扫描已保存，提交平台数=${saved.entries.size}，复用预览数=${matches.size}")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            Log.e(TAG, "扫描已保存，提交补全失败，异常=${error.javaClass.simpleName}")
        }
    }

    companion object {
        private const val TAG = "ScannerViewModelTester"
        private const val UNKNOWN_CONTACT = "未知联系人"
        private val initMutex = Mutex()
        @Volatile
        private var openCvInitialized = false

        /** 仅供单测验证 OpenCV/WeChatQRCode 的幂等初始化。 */
        internal fun isOpenCvInitialized(): Boolean = openCvInitialized
    }

    /** Application 已后台预热，此处兜底预热失败或未完成的场景。 */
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
