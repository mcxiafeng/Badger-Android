package top.mcxiafeng.badger.viewmodels

import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.ai.AiTagException
import top.mcxiafeng.badger.ai.AiTagGenerator
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.MergeChoice
import top.mcxiafeng.badger.pages.scanner.ScanMarkerConfig
import top.mcxiafeng.badger.data.repository.CollectionRepository
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.mcxiafeng.badger.data.repository.FieldRepository
import top.mcxiafeng.badger.data.repository.TagRepository
import top.mcxiafeng.badger.ocr.ExtractedContactInfo
import top.mcxiafeng.badger.pages.scanner.ScannerViewModel
import top.mcxiafeng.badger.testutil.MainDispatcherRule
import top.mcxiafeng.badger.testutil.TestDataProvider

/**
 * ScannerViewModel 单测：保存/合并/附加编排与标记 Tag、后台 AI 贴标签。
 *
 * 必须用 RobolectricTestRunner：ensureScannerReady() 依赖 BadgerApplication.getInstance()。
 * Robolectric 下没有 native 库，OpenCV/WeChatQRCode 初始化走 catch 分支，不应导致失败。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ScannerViewModelTest {

    @get:Rule
    val dispatcherRule = MainDispatcherRule()

    private lateinit var contactRepository: ContactRepository
    private lateinit var fieldRepository: FieldRepository
    private lateinit var collectionRepository: CollectionRepository
    private lateinit var tagRepository: TagRepository
    private lateinit var aiTagGenerator: AiTagGenerator
    private lateinit var viewModel: ScannerViewModel

    @Before
    fun setup() {
        contactRepository = mockk(relaxed = true)
        fieldRepository = mockk(relaxed = true)
        collectionRepository = mockk(relaxed = true)
        tagRepository = mockk(relaxed = true)
        aiTagGenerator = mockk(relaxed = true)
        coEvery { fieldRepository.getAllEnabledFields() } returns flowOf(
            listOf(
                TestDataProvider.testContactField(id = 1, fieldKey = "phone"),
                TestDataProvider.testContactField(id = 2, fieldKey = "email")
            )
        )
        coEvery { collectionRepository.getAllCollectionsOnce() } returns listOf(
            TestDataProvider.testCardCollection(id = 9)
        )
        viewModel = ScannerViewModel(
            contactRepository, fieldRepository, collectionRepository,
            tagRepository, aiTagGenerator, dispatcherRule.testDispatcher
        )
    }

    @Test
    fun saveScanResults_newContacts_savesEachAndRecordsScanSource() = runTest {
        coEvery { contactRepository.insertContact(any()) } returnsMany listOf(1L, 2L)
        val items = listOf(
            "13800138000" to ExtractedContactInfo(name = "张三", phone = "13800138000"),
            "test@test.com" to ExtractedContactInfo(name = "李四", email = "test@test.com")
        )

        viewModel.saveScanResults(items, existingContact = null, conflictResolutions = emptyMap(),
            markerConfig = ScanMarkerConfig(), targetCollectionId = null, sourceType = "scan")
        advanceUntilIdle()

        coVerify { contactRepository.insertContact(match { it.name == "张三" }) }
        coVerify { contactRepository.insertContact(match { it.name == "李四" }) }
        coVerify { fieldRepository.saveContactFieldValues(1L, any<List<Pair<Long, String>>>()) }
        coVerify { collectionRepository.addContactToCollection(any(), any(), "scan", any(), any(), any()) }
        coVerify { collectionRepository.addContactToCollection(contactId = 2L, collectionId = 9L, sourceType = "scan", rawData = any(), ocrText = any(), qrCodeContent = "test@test.com") }
    }

    @Test
    fun saveScanResults_markerTagEnabled_appliesToEverySavedContact() = runTest {
        coEvery { contactRepository.insertContact(any()) } returnsMany listOf(1L, 2L)
        val marker = ScanMarkerConfig(tagId = 7L, tagName = "会议", tagColor = 0xFF1976D2L)

        viewModel.saveScanResults(
            listOf("qr1" to ExtractedContactInfo(name = "张三"), "qr2" to ExtractedContactInfo(name = "李四")),
            null, emptyMap(), marker, targetCollectionId = null, sourceType = "scan")
        advanceUntilIdle()

        coVerify { tagRepository.addTagToContact(1L, 7L) }
        coVerify { tagRepository.addTagToContact(2L, 7L) }
    }

    @Test
    fun saveScanResults_mergeIntoExisting_appliesResolutionAndMarkerTag() = runTest {
        val existing = TestDataProvider.testContact(id = 5, name = "旧名字")
        coEvery { contactRepository.getContactById(5L) } returns existing
        coEvery { fieldRepository.getFieldValueMapByContact(5L) } returns mapOf("phone" to "13800138000")
        coEvery { fieldRepository.getFieldValuesByContactOnce(5L) } returns emptyList()
        coEvery { contactRepository.getContactPlatformKeys(5L) } returns emptySet()
        val marker = ScanMarkerConfig(tagId = 7L, tagName = "会议", tagColor = 0xFF1976D2L)

        viewModel.saveScanResults(
            listOf("qr" to ExtractedContactInfo(name = "新名字", phone = "13900139000")),
            existingContact = existing,
            conflictResolutions = mapOf("phone" to MergeChoice.REPLACE),
            markerConfig = marker, targetCollectionId = null, sourceType = "scan")
        advanceUntilIdle()

        // REPLACE 命中已有值 → 更新；名字随扫描结果更新；标记 Tag 应用到已有联系人
        coVerify { fieldRepository.saveContactFieldValues(5L, match<Map<Long, String>> { it[1L] == "13900139000" }) }
        coVerify { contactRepository.updateContact(match { it.id == 5L && it.name == "新名字" }) }
        coVerify { tagRepository.addTagToContact(5L, 7L) }
    }

    @Test
    fun attachToExisting_withPlatform_writesPlatformEntryAndFinishes() = runTest {
        val existing = TestDataProvider.testContact(id = 5, name = "张三")
        coEvery { contactRepository.getContactById(5L) } returns existing
        coEvery { contactRepository.getContactPlatformKeys(5L) } returns emptySet()
        var finished = false

        viewModel.attachToExisting(existing, ExtractedContactInfo(platforms = mapOf("qq" to "123456")),
            ScanMarkerConfig()) { finished = true }
        advanceUntilIdle()

        coVerify { contactRepository.updateContactPlatform(5L, "qq", any()) }
        coVerify { collectionRepository.addContactToCollection(contactId = 5L, collectionId = 9L, sourceType = "scan", rawData = any(), ocrText = any(), qrCodeContent = any()) }
        assertThat(finished).isTrue()
    }

    @Test
    fun attachToExisting_withoutFields_bumpsUpdateTimeOnly() = runTest {
        val existing = TestDataProvider.testContact(id = 5, name = "张三")
        coEvery { contactRepository.getContactById(5L) } returns existing
        var finished = false

        viewModel.attachToExisting(existing, ExtractedContactInfo(name = "张三"),
            ScanMarkerConfig()) { finished = true }
        advanceUntilIdle()

        coVerify { contactRepository.updateContact(match { it.id == 5L }) }
        coVerify(exactly = 0) { contactRepository.updateContactPlatform(any(), any(), any()) }
        assertThat(finished).isTrue()
    }

    @Test
    fun saveScanResults_newContacts_runsAiTaggingWithLocalFallback() = runTest {
        coEvery { contactRepository.insertContact(any()) } returns 1L
        coEvery { contactRepository.getContactById(1L) } returns Contact(name = "张三", bio = "喜欢摄影")
        coEvery { tagRepository.getAllTagsOnce() } returns emptyList()
        coEvery { aiTagGenerator.suggest(any(), any()) } throws AiTagException("网络失败")
        coEvery { aiTagGenerator.fallbackLocal(any(), any()) } returns listOf(
            AiTagGenerator.TagCandidate(name = "摄影", color = 0xFF1976D2L, matchedExisting = true, existingTagId = 3L)
        )

        viewModel.saveScanResults(
            listOf("qr" to ExtractedContactInfo(name = "张三")), null, emptyMap(),
            ScanMarkerConfig(), targetCollectionId = null, sourceType = "photo")
        advanceUntilIdle()

        coVerify { tagRepository.addTagToContact(1L, 3L) }
        coVerify(exactly = 0) { tagRepository.upsertTag(any(), any(), source = "ai") }
    }

    @Test
    fun saveScanResults_newContactWithoutBio_skipsAiTagging() = runTest {
        coEvery { contactRepository.insertContact(any()) } returns 1L
        coEvery { contactRepository.getContactById(1L) } returns Contact(name = "张三")

        viewModel.saveScanResults(
            listOf("qr" to ExtractedContactInfo(name = "张三")), null, emptyMap(),
            ScanMarkerConfig(), targetCollectionId = null, sourceType = "photo")
        advanceUntilIdle()

        coVerify(exactly = 0) { aiTagGenerator.suggest(any(), any()) }
    }

    // ========== ensureScannerReady 幂等性 ==========
    // Robolectric 无 native 库，初始化走 catch 分支；关键是不崩溃且二次调用直接返回。

    @Test
    fun ensureScannerReady_testEnv_swallowsNativeLoadFailureAndIsIdempotent() = runTest {
        viewModel.ensureScannerReady()
        viewModel.ensureScannerReady()
        advanceUntilIdle()
        assertThat(ScannerViewModel.isOpenCvInitialized()).isTrue()
    }
}
