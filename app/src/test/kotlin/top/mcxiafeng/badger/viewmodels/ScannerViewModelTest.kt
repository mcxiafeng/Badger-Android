package top.mcxiafeng.badger.viewmodels

import android.content.Context
import android.graphics.Bitmap
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.ContactFieldValue
import top.mcxiafeng.badger.data.DuplicateCheckResult
import top.mcxiafeng.badger.data.MergeChoice
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.data.repository.CollectionRepository
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.mcxiafeng.badger.data.repository.FieldRepository
import top.mcxiafeng.badger.data.repository.TagRepository
import top.mcxiafeng.badger.domain.ContactProfileCompletion
import top.mcxiafeng.badger.domain.ParsePlatformInputUseCase
import top.mcxiafeng.badger.network.ContactNetworkResolver
import top.mcxiafeng.badger.network.ContactType
import top.mcxiafeng.badger.network.NetworkResolveResult
import top.mcxiafeng.badger.ocr.AiOcrConfig
import top.mcxiafeng.badger.ocr.AiOcrResult
import top.mcxiafeng.badger.ocr.AiOcrService
import top.mcxiafeng.badger.ocr.AiOcrServiceResult
import top.mcxiafeng.badger.ocr.ExtractedContactInfo
import top.mcxiafeng.badger.pages.scanner.QrImagePreprocessor
import top.mcxiafeng.badger.pages.scanner.ScanMarkerConfig
import top.mcxiafeng.badger.pages.scanner.ScannerViewModel
import top.mcxiafeng.badger.pages.scanner.buildPlatformEntries
import top.mcxiafeng.badger.pages.scanner.canAppendScanField
import top.mcxiafeng.badger.pages.scanner.computeMergedFields
import top.mcxiafeng.badger.pages.scanner.localPhotoText
import top.mcxiafeng.badger.pages.scanner.processScannerPhoto
import top.mcxiafeng.badger.pages.scanner.recognizeAuthorizedPhoto
import top.mcxiafeng.badger.pages.scanner.scanSelection
import top.mcxiafeng.badger.pages.scanner.selectedPhotoInfo
import top.mcxiafeng.badger.testutil.MainDispatcherRule
import top.mcxiafeng.badger.testutil.TestDataProvider

/** 预览权限、保存/合并/附加编排、扫描标记与补全通知。所有平台查询均使用测试替身。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ScannerViewModelTest {
    @get:Rule
    val dispatcherRule = MainDispatcherRule()

    private lateinit var contactRepository: ContactRepository
    private lateinit var fieldRepository: FieldRepository
    private lateinit var collectionRepository: CollectionRepository
    private lateinit var tagRepository: TagRepository
    private lateinit var completion: ContactProfileCompletion
    private val enabled = MutableStateFlow(false)
    private val parser = ParsePlatformInputUseCase()
    private lateinit var viewModel: ScannerViewModel

    @Before
    fun setup() {
        contactRepository = mockk(relaxed = true)
        fieldRepository = mockk(relaxed = true)
        collectionRepository = mockk(relaxed = true)
        tagRepository = mockk(relaxed = true)
        completion = mockk(relaxUnitFun = true)
        every { completion.enabled } returns enabled
        mockkObject(ContactNetworkResolver)
        coEvery { ContactNetworkResolver.getResultInfo(any(), any(), any()) } returns null
        coEvery { fieldRepository.getAllEnabledFields() } returns flowOf(
            listOf(
                TestDataProvider.testContactField(id = 1, fieldKey = "phone"),
                TestDataProvider.testContactField(id = 2, fieldKey = "email"),
                TestDataProvider.testContactField(id = 3, fieldKey = "github")
            )
        )
        coEvery { collectionRepository.getAllCollectionsOnce() } returns listOf(
            TestDataProvider.testCardCollection(id = 9)
        )
        viewModel = ScannerViewModel(
            contactRepository, fieldRepository, collectionRepository,
            tagRepository, completion, parser, mockk(), dispatcherRule.testDispatcher
        )
    }

    @After
    fun tearDown() = unmockkObject(ContactNetworkResolver)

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
        coVerify { collectionRepository.addContactToCollection(2L, 9L, "scan", any(), any(), "test@test.com") }
        coVerify { completion.afterSave(1L, emptyMap(), true, emptyList()) }
        coVerify { completion.afterSave(2L, emptyMap(), true, emptyList()) }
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
            listOf("qr" to ExtractedContactInfo(name = "新名字", phone = "13900139000",
                platforms = mapOf("github" to "synthetic-a", "wechat" to "keep-local"))),
            existingContact = existing,
            conflictResolutions = mapOf("phone" to MergeChoice.REPLACE, "wechat" to MergeChoice.KEEP),
            markerConfig = marker, targetCollectionId = null, sourceType = "scan")
        advanceUntilIdle()

        coVerify { fieldRepository.saveContactFieldValues(5L, match<Map<Long, String>> { it[1L] == "13900139000" }) }
        coVerify { contactRepository.updateContact(match { it.id == 5L && it.name == "旧名字" }) }
        val entries = mapOf("github" to PlatformEntry(value = "synthetic-a", jumpLink = "https://github.com/synthetic-a"))
        coVerifyOrder {
            contactRepository.updateContactPlatform(5L, "github", entries.getValue("github"))
            collectionRepository.addContactToCollection(5L, 9L, "scan", any(), null, "qr")
            tagRepository.addTagToContact(5L, 7L)
            completion.afterSave(5L, entries, false, emptyList())
        }
        coVerify(exactly = 0) { contactRepository.updateContactPlatform(5L, "wechat", any()) }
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

        val written = mapOf("qq" to PlatformEntry(value = "123456", jumpLink = "https://tool.gljlw.com/qq/?qq=123456"))
        coVerifyOrder {
            contactRepository.updateContactPlatform(5L, "qq", written.getValue("qq"))
            collectionRepository.addContactToCollection(5L, 9L, "scan", any(), null, null)
            completion.afterSave(5L, written, false, emptyList())
        }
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
        coVerify(exactly = 0) { completion.afterSave(any(), any(), any(), any()) }
        assertThat(finished).isTrue()
    }

    @Test
    fun disabledPreview_keepsLocalQrOcrAndLinks_withoutAnyNetworkRequest() = runTest {
        val link = "https://github.com/synthetic-a?ref=private"
        val other = "https://example.invalid/path?token=private"
        val text = localPhotoText("B站：123456\n13900001234\ntest@example.invalid", parser)
        val preview = viewModel.createPreview(listOf("567890", link, other), text, false)
        viewModel.resolvePreview(preview)

        assertThat(preview.fieldValues()).containsExactly("qq", "567890", "github", link,
            "website", other, "bilibili", "123456", "phone", "13900001234", "email", "test@example.invalid")
        val info = scanSelection(listOf(link), preview.codes).single().second
        assertThat(buildPlatformEntries(info)["github"]).isEqualTo(
            PlatformEntry(jumpLink = link, originalLink = link, value = "synthetic-a"))
        assertThat(preview.resolved()).isEmpty()
        coVerify(exactly = 0) { ContactNetworkResolver.getResultInfo(any(), any(), any()) }
    }

    @Test
    fun explicitOcr_hasSeparateConsent_andItsResultDoesNotEnableProfileLookups() = runTest {
        val context = mockk<Context>()
        val bitmap = mockk<Bitmap>()
        val result = AiOcrServiceResult.Success(AiOcrResult(github = "synthetic-a"), "synthetic")
        mockkObject(AiOcrConfig, AiOcrService)
        try {
            every { AiOcrConfig.isAiOcrEnabled(context) } returns true
            every { AiOcrConfig.isPrivacyAgreed(context) } returns false
            every { AiOcrConfig.isConfigured(context) } returns true
            every { AiOcrConfig.hasVisionModel(context) } returns false
            coEvery { AiOcrService.recognizeFromTextWithFallback(context, any()) } returns result
            coEvery { AiOcrService.recognizeImageWithFallback(context, bitmap) } returns result
            assertThat(recognizeAuthorizedPhoto(context, bitmap, "synthetic")).isNull()
            coVerify(exactly = 0) { AiOcrService.recognizeFromTextWithFallback(any(), any()) }
            coVerify(exactly = 0) { AiOcrService.recognizeImageWithFallback(any(), any()) }

            every { AiOcrConfig.isPrivacyAgreed(context) } returns true
            assertThat(recognizeAuthorizedPhoto(context, bitmap, "synthetic")).isEqualTo(result)
            every { AiOcrConfig.hasVisionModel(context) } returns true
            assertThat(recognizeAuthorizedPhoto(context, bitmap, "synthetic")).isEqualTo(result)
            coVerify(exactly = 1) { AiOcrService.recognizeFromTextWithFallback(context, "synthetic") }
            coVerify(exactly = 1) { AiOcrService.recognizeImageWithFallback(context, bitmap) }
            val preview = viewModel.createPreview(emptyList(), result.data.toExtractedContactInfo(result.rawText), false)
            viewModel.resolvePreview(preview)
            assertThat(preview.fieldValues()).containsExactly("github", "synthetic-a")
            coVerify(exactly = 0) { ContactNetworkResolver.getResultInfo(any(), any(), any()) }
        } finally {
            unmockkObject(AiOcrConfig, AiOcrService)
        }
    }

    @Test
    fun enabledPreview_limitsTargets_andReusesOnlyThisAccountsResultAfterEachWrite() = runTest {
        enabled.value = true
        val first = "https://github.com/synthetic-a?token=private"
        val second = "https://github.com/synthetic-b"
        val profile = github("synthetic-a")
        coEvery { ContactNetworkResolver.getResultInfo("https://github.com/synthetic-a", any(), ContactType.GitHub) } returns profile
        coEvery { ContactNetworkResolver.getResultInfo(second, any(), ContactType.GitHub) } returns github("other")
        val unsupported = listOf("https://example.invalid/?x=123456", "https://b23.tv/short", "13900001234",
            "https://github.com.example.invalid/synthetic-a", "https://t.me/synthetic", "https://qm.qq.com/q/short?token=123456")
        val ocr = ExtractedContactInfo(platforms = mapOf("github" to "synthetic-a", "qq" to "13900001234"))
        val preview = viewModel.createPreview(listOf(first, second) + unsupported, ocr, false)
        viewModel.resolvePreview(preview)
        assertThat(preview.codes.getValue(first).displayName).isEqualTo(profile.nickname)
        assertThat(preview.codes.getValue(first).avatarUrl).isEqualTo(profile.avatarUrl)
        assertThat(preview.codes.getValue(second).networkResult).isNull()
        assertThat(preview.resolved()).containsExactly(profile)
        coVerify(exactly = 2) { ContactNetworkResolver.getResultInfo(any(), any(), any()) }

        coEvery { contactRepository.insertContact(any()) } returnsMany listOf(1L, 2L)
        val items = scanSelection(listOf(first, second), preview.codes)
        viewModel.saveScanResults(items, null, emptyMap(), ScanMarkerConfig(), null, "scan", preview.resolved())
        advanceUntilIdle()
        val firstEntries = buildPlatformEntries(items.first().second)
        val secondEntries = buildPlatformEntries(items.last().second)
        coVerifyOrder {
            collectionRepository.addContactToCollection(1L, 9L, "scan", first, null, first)
            completion.afterSave(1L, firstEntries, true, listOf(profile))
            collectionRepository.addContactToCollection(2L, 9L, "scan", second, null, second)
            completion.afterSave(2L, secondEntries, true, emptyList())
        }
        assertThat(viewModel.createPreview(listOf(first), null, false).resolved()).isEmpty()
    }

    @Test
    fun photoPreview_preservesCanonicalLinksAndCachedProfilesAcrossMultiplePlatforms() = runTest {
        enabled.value = true
        val link = "https://space.bilibili.com/56789?share=synthetic"
        val local = ExtractedContactInfo(platforms = mapOf("bilibili" to "56789", "qq" to "678901"))
        val bili = NetworkResolveResult("合成B站", "", "https://i0.hdslb.com/face.png",
            mutableMapOf("bilibili" to "56789"), ContactType.Bilibili)
        val qq = NetworkResolveResult("合成QQ", "", "https://avatars.qlogo.cn/synthetic.png",
            mutableMapOf("qq" to "678901"), ContactType.QQ)
        coEvery { ContactNetworkResolver.getResultInfo("https://space.bilibili.com/56789", any(), ContactType.Bilibili) } returns bili
        coEvery { ContactNetworkResolver.getResultInfo("https://tool.gljlw.com/qq/?qq=678901", any(), ContactType.QQ) } returns qq
        val preview = viewModel.createPreview(listOf(link), local, false)
        viewModel.resolvePreview(preview)
        val fields = computeMergedFields(preview.codes, preview.ocr, local, emptyMap())
        assertThat(fields.map { it.value }).containsExactly(link, "678901")
        val info = selectedPhotoInfo(fields, setOf("qq", "bilibili"), preview.codes, preview.ocr,
            local, listOf(ContactType.QQ), link)
        assertThat(info.name).isEqualTo(qq.nickname)
        assertThat(info.avatarUrl).isEqualTo(qq.avatarUrl)
        val entries = buildPlatformEntries(info)
        assertThat(entries.getValue("bilibili").originalLink).isEqualTo(link)
        assertThat(entries.getValue("bilibili").value).isEqualTo("56789")
        coEvery { contactRepository.insertContact(any()) } returns 1L
        viewModel.saveScanResults(listOf("__merged__" to info), null, emptyMap(), ScanMarkerConfig(), null, "photo", preview.resolved())
        advanceUntilIdle()
        coVerify(exactly = 2) { ContactNetworkResolver.getResultInfo(any(), any(), any()) }
        coVerify(exactly = 1) { completion.afterSave(1L, entries, true, match { it.size == 2 && it.containsAll(listOf(bili, qq)) }) }
    }

    @Test
    fun explicitProfileImport_keepsTheOriginalUrlResolverWhenAutomaticPreviewIsOff() = runTest {
        val url = "https://u.wechat.com/synthetic"
        val result = NetworkResolveResult("本人", "", "", mutableMapOf("wechat" to "synthetic"), ContactType.WeChat)
        coEvery { ContactNetworkResolver.getResultInfo(url, any(), null) } returns result
        val preview = viewModel.createPreview(listOf(url), null, true)
        viewModel.resolvePreview(preview)
        assertThat(scanSelection(listOf(url), preview.codes).single().second.platforms).containsExactly("wechat", "synthetic")
        coVerify(exactly = 1) { ContactNetworkResolver.getResultInfo(url, any(), null) }
        coVerify(exactly = 0) { completion.afterSave(any(), any(), any(), any()) }
    }

    @Test
    fun photoPreview_selectedAccountsOnly_keepManualNameAndExcludedFieldsOutOfAttachment() = runTest {
        enabled.value = true
        val profile = github("synthetic-a")
        coEvery { ContactNetworkResolver.getResultInfo(any(), any(), ContactType.GitHub) } returns profile
        val local = ExtractedContactInfo(name = "本机名字", platforms = mapOf("github" to "synthetic-a", "wechat" to "local"))
        val preview = viewModel.createPreview(emptyList(), local, false)
        viewModel.resolvePreview(preview)
        val fields = computeMergedFields(preview.codes, preview.ocr, local, emptyMap())
        val info = selectedPhotoInfo(fields, setOf("wechat"), preview.codes, preview.ocr, local, emptyList(), "")
        assertThat(info.name).isEqualTo("本机名字")
        assertThat(info.avatarUrl).isNull()
        assertThat(info.platforms).containsExactly("wechat", "local")
        val existing = TestDataProvider.testContact(id = 5, name = "手改姓名")
        coEvery { contactRepository.getContactById(5L) } returns existing
        coEvery { contactRepository.getContactPlatformKeys(5L) } returns setOf("qq")
        viewModel.attachToExisting(existing, info, ScanMarkerConfig(), preview.resolved()) {}
        advanceUntilIdle()
        val entries = buildPlatformEntries(info)
        coVerify { completion.afterSave(5L, entries, false, emptyList()) }
        coVerify { contactRepository.updateContact(match { it.name == "手改姓名" }) }
    }

    @Test
    fun mergePreview_neverReplacesManualNameAndOnlyReusesTheWrittenAccount() = runTest {
        enabled.value = true
        val profile = github("synthetic-a")
        val existing = TestDataProvider.testContact(id = 5L, name = "手改姓名")
        val info = ExtractedContactInfo(name = profile.nickname, platforms = mapOf("github" to "synthetic-a"))
        val entries = buildPlatformEntries(info)
        coEvery { contactRepository.getContactById(5L) } returns existing
        coEvery { contactRepository.getContactPlatformKeys(5L) } returns setOf("wechat")
        coEvery { fieldRepository.getFieldValueMapByContact(5L) } returns mapOf("wechat" to "private")
        viewModel.saveScanResults(listOf("code" to info), existing, emptyMap(), ScanMarkerConfig(), null,
            "scan", listOf(github("another"), profile))
        advanceUntilIdle()
        coVerify { contactRepository.updateContact(match { it.id == 5L && it.name == "手改姓名" }) }
        coVerify(exactly = 1) { completion.afterSave(5L, entries, false, listOf(profile)) }
    }

    @Test
    fun photoSelection_excludesNameAndRawTextFromUncheckedVcard() {
        val vcard = "BEGIN:VCARD\nFN:另一人\nTEL:13900001234\nEND:VCARD"
        val github = "https://github.com/synthetic-a"
        val preview = viewModel.createPreview(listOf(vcard, github), null, false)
        val fields = computeMergedFields(preview.codes, preview.ocr, null, emptyMap())
        val info = selectedPhotoInfo(fields, setOf("github"), preview.codes, preview.ocr, null, emptyList(), vcard)
        assertThat(info.name).isEqualTo("未知联系人")
        assertThat(info.rawText).doesNotContain("另一人")
        assertThat(info.toFieldValues()).containsExactly("github", github)
        val kept = selectedPhotoInfo(fields, setOf("phone"), preview.codes, preview.ocr, null, emptyList(), vcard)
        assertThat(kept.name).isEqualTo("另一人")
    }

    @Test
    fun twoPhones_matchTheRightRowAndAppendOnlyTheNewValueInEitherOrder() = runTest {
        val existing = TestDataProvider.testContact(id = 5, name = "未知联系人")
        val old = "13900001234"
        val fresh = "13800005678"
        coEvery { contactRepository.checkDuplicate(any(), any(), any()) } coAnswers {
            val hit = secondArg<Map<String, String>>()["phone"] == old
            DuplicateCheckResult(hit, existing.takeIf { hit }, if (hit) 1f else 0f, if (hit) listOf("phone") else emptyList())
        }
        coEvery { fieldRepository.getFieldValueMapByContact(5L) } returns mapOf("phone" to old)
        coEvery { fieldRepository.getFieldValuesByContactOnce(5L) } returns listOf(
            ContactFieldValue(contactId = 5L, fieldId = 1L, value = old))
        coEvery { contactRepository.getContactById(5L) } returns existing
        coEvery { contactRepository.getContactPlatformKeys(5L) } returns emptySet()
        for (order in listOf(listOf(fresh, old), listOf(old, fresh))) {
            val preview = viewModel.createPreview(order, null, false)
            val fields = computeMergedFields(preview.codes, preview.ocr, null, emptyMap())
            assertThat(preview.fieldValues()).containsExactly("phone", order[0], "phone_1", order[1])
            val duplicates = viewModel.findDuplicates(null, preview.fieldValues())
            assertThat(duplicates.keys).containsExactly(fields.single { it.value == old }.key)
            assertThat(duplicates.hasMergeableFields).isTrue()
            assertThat(duplicates.conflicts).isEmpty()
            val selected = preview.fieldValues().keys - duplicates.keys
            val info = selectedPhotoInfo(fields, selected, preview.codes, preview.ocr, null, emptyList(), order.first())
            viewModel.saveScanResults(listOf("qr" to info), duplicates.contact, emptyMap(), ScanMarkerConfig(), null, "scan")
        }
        advanceUntilIdle()
        coVerify(exactly = 2) { fieldRepository.saveContactFieldValues(5L, mapOf(1L to fresh)) }
        coVerify(exactly = 0) { fieldRepository.saveContactFieldValues(5L, mapOf(1L to old)) }
        coVerify(exactly = 0) { fieldRepository.updateFieldValue(any()) }
    }

    @Test
    fun platformConflict_onlyExplicitReplaceWritesPlatformAndNeverDuplicatesToFieldValues() = runTest {
        assertThat(canAppendScanField("github")).isFalse()
        assertThat(canAppendScanField("qq_1")).isFalse()
        assertThat(canAppendScanField("phone_1")).isTrue()
        val existing = TestDataProvider.testContact(id = 5, name = "原姓名")
        val info = ExtractedContactInfo(platforms = mapOf("github" to "synthetic-a"))
        val entries = buildPlatformEntries(info)
        coEvery { contactRepository.getContactById(5L) } returns existing
        coEvery { contactRepository.getContactPlatformKeys(5L) } returns setOf("github")
        coEvery { fieldRepository.getFieldValueMapByContact(5L) } returns mapOf("github" to "previous")
        coEvery { fieldRepository.getFieldValuesByContactOnce(5L) } returns emptyList()
        coEvery { contactRepository.checkDuplicate("", mapOf("github" to "previous"), emptyMap()) } returns
            DuplicateCheckResult(true, existing, 1f, listOf("github"))
        val preview = viewModel.createPreview(listOf("https://github.com/previous?source=test"), null, false)
        assertThat(viewModel.findDuplicates(null, preview.fieldValues()).keys).containsExactly("github")
        coEvery { contactRepository.insertContact(any()) } returns 6L
        viewModel.saveScanResults(listOf("qr" to info), null, emptyMap(), ScanMarkerConfig(), null, "scan")
        viewModel.attachToExisting(existing, info, ScanMarkerConfig()) {}
        for (choice in listOf(MergeChoice.KEEP, MergeChoice.APPEND)) {
            viewModel.saveScanResults(listOf("qr" to info), existing, mapOf("github" to choice), ScanMarkerConfig(), null, "scan")
        }
        advanceUntilIdle()
        coVerify(exactly = 0) { contactRepository.updateContactPlatform(5L, any(), any()) }
        viewModel.saveScanResults(listOf("qr" to info), existing, mapOf("github" to MergeChoice.REPLACE),
            ScanMarkerConfig(), null, "scan")
        advanceUntilIdle()
        coVerify(exactly = 1) { contactRepository.updateContactPlatform(5L, "github", entries.getValue("github")) }
        coVerify(exactly = 1) { contactRepository.updateContactPlatform(6L, "github", entries.getValue("github")) }
        coVerify(exactly = 1) { completion.afterSave(5L, entries, false, emptyList()) }
        coVerify(exactly = 0) { fieldRepository.saveContactFieldValues(any(), any<Map<Long, String>>()) }
        coVerify(exactly = 0) { fieldRepository.saveContactFieldValues(any(), any<List<Pair<Long, String>>>()) }
        coVerify(exactly = 0) { fieldRepository.updateFieldValue(any()) }
    }

    @Test
    fun personalLinks_keepOriginalAndResolveJustOneValidatedAccount() = runTest {
        enabled.value = true
        val number = "12345678"
        val card = "mqq://card/show_pslcard?uin=$number&card_type=person"
        val zone = "https://qzone.qq.com/$number"
        val ignored = listOf(card.replace("person", "group"), "$card&uin=22222222", "$card&uid=22222222",
            "https://qzone.qq.com.example.invalid/$number", "$zone?uin=22222222", "https://qun.qq.com/$number",
            "https://qzone.qq.com@evil.invalid/$number", "mqq://card.example.invalid/show_pslcard?uin=$number&card_type=person")
        val preview = viewModel.createPreview(listOf(card, zone) + ignored, null, false)
        viewModel.resolvePreview(preview)
        for ((raw, info) in scanSelection(listOf(card, zone), preview.codes)) {
            val entry = buildPlatformEntries(info).getValue("qq")
            assertThat(entry.value).isEqualTo(number)
            assertThat(entry.originalLink).isEqualTo(raw)
            assertThat(entry.jumpLink).startsWith("https://")
        }
        for ((_, info) in scanSelection(ignored, preview.codes)) {
            assertThat(buildPlatformEntries(info)["qq"]?.value).isNull()
        }
        coVerify(exactly = 1) { ContactNetworkResolver.getResultInfo(any(), any(), any()) }
        coVerify { ContactNetworkResolver.getResultInfo("https://tool.gljlw.com/qq/?qq=$number", any(), ContactType.QQ) }
    }

    @Test
    fun photoScaling_neverRoundsAnEdgeToZero_andDetectionFailureOrCancellationIsHandledInBothModes() = runTest {
        for ((width, height) in listOf(1 to 2000, 2000 to 1)) {
            val source = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                val scaled = QrImagePreprocessor.fitToMax(source, 1000)
                try {
                    assertThat(scaled.width).isEqualTo(if (width == 1) 1 else 1000)
                    assertThat(scaled.height).isEqualTo(if (height == 1) 1 else 1000)
                } finally {
                    if (scaled !== source) scaled.recycle()
                }
            } finally {
                source.recycle()
            }
        }
        val context = mockk<Context>()
        val input = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        mockkObject(AiOcrConfig, QrImagePreprocessor)
        try {
            for (ocr in listOf(false, true)) {
                every { AiOcrConfig.isAiOcrEnabled(context) } returns ocr
                every { QrImagePreprocessor.fitToMax(input, any()) } throws IllegalArgumentException("synthetic scale failure")
                assertThat(processScannerPhoto(context, input, parser).codes).isEmpty()
                every { QrImagePreprocessor.fitToMax(input, any()) } throws CancellationException()
                val failure = runCatching { processScannerPhoto(context, input, parser) }.exceptionOrNull()
                assertThat(failure).isInstanceOf(CancellationException::class.java)
                assertThat(input.isRecycled).isFalse()
            }
        } finally {
            unmockkObject(AiOcrConfig, QrImagePreprocessor)
            input.recycle()
        }
    }

    @Test
    fun previewRevocation_discardsInFlightResult() = runTest {
        enabled.value = true
        val reply = CompletableDeferred<NetworkResolveResult>()
        coEvery { ContactNetworkResolver.getResultInfo(any(), any(), any()) } coAnswers { reply.await() }
        val preview = viewModel.createPreview(listOf("https://github.com/synthetic-a"), null, false)
        val job = launch { viewModel.resolvePreview(preview) }
        runCurrent()
        coVerify(exactly = 1) { ContactNetworkResolver.getResultInfo(any(), any(), ContactType.GitHub) }
        enabled.value = false
        reply.complete(github("synthetic-a"))
        job.join()
        assertThat(preview.codes.values.single().networkResult).isNull()
        assertThat(preview.resolved()).isEmpty()
    }

    @Test
    fun cancelledScanWrite_doesNotNotifyOrStartAnotherSave() = runTest {
        coEvery { contactRepository.insertContact(any()) } returns 1L
        coEvery { collectionRepository.addContactToCollection(any(), any(), any(), any(), any(), any()) } throws CancellationException()
        val info = ExtractedContactInfo(platforms = mapOf("github" to "synthetic-a"))
        viewModel.saveScanResults(listOf("first" to info, "next" to info), null, emptyMap(), ScanMarkerConfig(), null, "scan")
        advanceUntilIdle()
        coVerify(exactly = 1) { contactRepository.insertContact(any()) }
        coVerify(exactly = 0) { completion.afterSave(any(), any(), any(), any()) }
    }

    @Test
    fun failedCompletion_keepsLaterItemsAndAttachCallback() = runTest {
        coEvery { completion.afterSave(any(), any(), any(), any()) } throws IllegalStateException("synthetic")
        coEvery { contactRepository.insertContact(any()) } returnsMany listOf(1L, 2L)
        val info = ExtractedContactInfo(platforms = mapOf("github" to "synthetic-a", "bilibili" to "7890"))
        val existing = TestDataProvider.testContact(id = 5, name = "本机姓名")
        coEvery { contactRepository.getContactById(5L) } returns existing
        coEvery { contactRepository.getContactPlatformKeys(5L) } returns setOf("github")
        var finished = false
        viewModel.saveScanResults(listOf("first" to info, "next" to info), null, emptyMap(), ScanMarkerConfig(), null, "photo")
        viewModel.attachToExisting(existing, info, ScanMarkerConfig()) { finished = true }
        advanceUntilIdle()
        val entries = buildPlatformEntries(info)
        coVerify { completion.afterSave(1L, entries, true, emptyList()) }
        coVerify { completion.afterSave(2L, entries, true, emptyList()) }
        coVerify { completion.afterSave(5L, entries - "github", false, emptyList()) }
        coVerify(exactly = 0) { tagRepository.upsertTag(any(), any(), source = "ai") }
        assertThat(finished).isTrue()
    }

    private fun github(account: String) = NetworkResolveResult(
        "合成昵称", "自我介绍：合成测试", "https://avatars.githubusercontent.com/u/42",
        mutableMapOf("github" to account), ContactType.GitHub,
    )

    @Test
    fun ensureScannerReady_testEnv_swallowsNativeLoadFailureAndIsIdempotent() = runTest {
        viewModel.ensureScannerReady()
        viewModel.ensureScannerReady()
        advanceUntilIdle()
        assertThat(ScannerViewModel.isOpenCvInitialized()).isTrue()
    }
}
