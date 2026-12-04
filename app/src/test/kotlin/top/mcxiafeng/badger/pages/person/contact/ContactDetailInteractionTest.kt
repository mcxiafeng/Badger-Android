package top.mcxiafeng.badger.pages.person.contact

import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactFieldDisplay
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.ContactWithFields
import top.mcxiafeng.badger.data.repository.CollectionRepository
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.mcxiafeng.badger.data.repository.GaodeDistrict
import top.mcxiafeng.badger.data.repository.GaodeException
import top.mcxiafeng.badger.data.repository.GaodeQueryResult
import top.mcxiafeng.badger.data.repository.GaodeRegionRepository
import top.mcxiafeng.badger.data.repository.TagRepository
import top.mcxiafeng.badger.data.repository.UserProfileTicker
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w411dp-h1000dp-mdpi")
class ContactDetailInteractionTest {
    @get:Rule val composeRule = createComposeRule()
    private lateinit var viewModel: ContactDetailViewModel
    private lateinit var repository: ContactRepository
    private val pickerOwner = object : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
    }

    @Before
    fun setUp() {
        val pickerFactory = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T = checkNotNull(modelClass.cast(
                when (modelClass) {
                    RegionPickerViewModel::class.java -> RegionPickerViewModel(mockk(relaxed = true), mockk())
                    else -> error("Unexpected picker: $modelClass")
                },
            ))
        }
        val pickers = ViewModelProvider(pickerOwner, pickerFactory)
        pickers[RegionPickerViewModel::class.java]
        repository = mockk(relaxed = true)
        val collections = mockk<CollectionRepository>(relaxed = true)
        val tags = mockk<TagRepository>(relaxed = true)
        coEvery { repository.getContactWithFieldsById(CONTACT_ID) } returns ContactWithFields(
            contact = Contact(id = CONTACT_ID, name = "测试联系人"),
            fieldValues = listOf(field("phone", "电话", PHONE), field(null, "公司", "测试公司")),
        )
        coEvery { repository.getContactPlatforms(CONTACT_ID) } returns listOf(
            ContactPlatform(contactId = CONTACT_ID, platformKey = "website", jumpLink = WEBSITE),
        )
        every { collections.getContactCollectionIds(CONTACT_ID) } returns flowOf(emptyList())
        every { tags.observeTagsByContact(CONTACT_ID) } returns flowOf(emptyList())
        viewModel = ContactDetailViewModel(repository, collections, mockk(relaxed = true), tags,
            mockk(relaxed = true), UserProfileTicker())
    }

    @Test
    fun tappingPhoneOpensDialerWithoutShowingToolbarOrDialog() {
        mount()
        composeRule.onNodeWithText("电话").performScrollTo().performClick()
        composeRule.waitForIdle()

        val intent = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertThat(intent?.action).isEqualTo(Intent.ACTION_DIAL)
        assertThat(intent?.dataString).isEqualTo("tel:$PHONE")
        assertNoToolbarOrDialog()
    }

    @Test
    fun tappingPlatformOpensItsLinkWithoutShowingToolbarOrDialog() {
        mount()
        composeRule.onNodeWithText("网站").performScrollTo().performClick()
        composeRule.waitForIdle()

        val intent = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertThat(intent?.action).isEqualTo(Intent.ACTION_VIEW)
        assertThat(intent?.dataString).isEqualTo(WEBSITE)
        assertNoToolbarOrDialog()
    }

    @Test
    fun readOnlyLongPressOffersCopyButNotModifyingActions() {
        mount()
        composeRule.onNodeWithText("电话").performScrollTo().performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("复制").assertIsDisplayed()
        composeRule.onNodeWithText("删除").assertDoesNotExist()
        composeRule.onNodeWithText("同步信息").assertDoesNotExist()
        assertThat(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity).isNull()
    }

    @Test
    fun editModeLongPressKeepsFullFieldToolbar() {
        mount()
        enterEditMode()
        composeRule.onNodeWithText("电话").performScrollTo().performTouchInput { longClick() }
        assertToolbarWithoutLaunch()
    }

    @Test
    fun holdingPlatformShowsToolbarWithoutOpeningLink() {
        mount()
        enterEditMode()
        composeRule.onNodeWithText("网站").performScrollTo().performTouchInput { longClick() }
        assertToolbarWithoutLaunch()
    }

    @Test
    fun nonLaunchableFieldOnlyShowsToolbarAfterLongPress() {
        mount()
        val company = composeRule.onNodeWithText("公司").performScrollTo()
        company.performClick()
        composeRule.waitForIdle()
        assertThat(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity).isNull()
        assertNoToolbarOrDialog()

        enterEditMode()
        company.performTouchInput { longClick() }
        assertToolbarWithoutLaunch()
    }

    @Test
    fun regionPickerOpensGaodeListWithBreadcrumbAndConfirmsOnlyASelectedDistrict() {
        val regions = mockk<GaodeRegionRepository>()
        val beijing = GaodeDistrict("北京市", "110000", "province")
        val chaoyang = GaodeDistrict("朝阳区", "110105", "district")
        coEvery { regions.queryCountry("中国") } returns GaodeQueryResult(CHINA, listOf(beijing))
        coEvery { regions.queryChildren(beijing) } returns listOf(chaoyang)
        coEvery { regions.queryChildren(chaoyang) } returns emptyList()
        val confirmed = mountRegionPicker(regions, current = null)

        composeRule.onNodeWithText("中国").assertIsDisplayed()
        composeRule.onNodeWithText("北京市").assertIsDisplayed()
        composeRule.onNodeWithText(SAVED_REGION).assertDoesNotExist()
        composeRule.onNodeWithText("确定").assertIsNotEnabled()
        coVerify(exactly = 0) { regions.queryCountry(SAVED_REGION) }

        composeRule.onNodeWithText("北京市").performClick()
        composeRule.onNodeWithText("朝阳区").performClick()
        composeRule.onNodeWithText("确定").performClick()
        assertThat(confirmed).containsExactly("朝阳区")

        composeRule.onNodeWithText("中国").performClick()
        composeRule.onNodeWithText("北京市").assertIsDisplayed()
        composeRule.onNodeWithText("确定").assertIsNotEnabled()
        coVerify(exactly = 1) { regions.queryCountry("中国") }
    }

    @Test
    fun regionPickerRestoresSavedDistrictAndCanReturnToItsParent() {
        val regions = mockk<GaodeRegionRepository>()
        val beijing = GaodeDistrict("北京市", "110000", "province")
        val district = GaodeDistrict("朝阳区", "110105", "district")
        val root = GaodeQueryResult(CHINA, listOf(beijing))
        coEvery { regions.queryCountry("中国") } returns root
        coEvery { regions.findSavedPath("中国", "朝阳区") } returns listOf(
            root, GaodeQueryResult(beijing, listOf(district)), GaodeQueryResult(district, emptyList()),
        )
        coEvery { regions.queryChildren(district) } returns emptyList()
        val confirmed = mountRegionPicker(regions, current = "朝阳区")

        composeRule.onNodeWithText("朝阳区").assertIsSelected()
        composeRule.onNodeWithText("确定").performClick()
        assertThat(confirmed).containsExactly("朝阳区")

        composeRule.onNodeWithText("北京市").performClick()
        composeRule.onNodeWithText("北京市").assertIsSelected()
        composeRule.onNodeWithText("朝阳区").assertIsDisplayed()
    }

    @Test
    fun regionPickerAutomaticallyOffersManualInputAfterLookupFailure() {
        val regions = mockk<GaodeRegionRepository>()
        val beijing = GaodeDistrict("北京市", "110000", "province")
        coEvery { regions.queryCountry("中国") } throws GaodeException("无法连接高德") andThen
            GaodeQueryResult(CHINA, listOf(beijing))
        val confirmed = mountRegionPicker(regions)

        composeRule.onNodeWithText("无法连接高德").assertIsDisplayed()
        composeRule.onNodeWithText(SAVED_REGION).assertIsDisplayed().performTextReplacement("本地填写的地区")
        composeRule.onNodeWithText("确定").performClick()
        assertThat(confirmed).containsExactly("本地填写的地区")

        composeRule.onNodeWithText("重试").performClick()
        composeRule.onNodeWithText("本地填写的地区").assertIsDisplayed()
        composeRule.onNodeWithText("中国").performClick()
        composeRule.onNodeWithText("北京市").assertIsDisplayed()
        coVerify(exactly = 2) { regions.queryCountry("中国") }
    }

    @Test
    fun regionPickerOffersManualInputWhenCountryHasNoDistricts() {
        val regions = mockk<GaodeRegionRepository>()
        coEvery { regions.queryCountry("中国") } returns GaodeQueryResult(CHINA, emptyList())
        val confirmed = mountRegionPicker(regions)

        composeRule.onNodeWithText("中国").assertIsDisplayed()
        composeRule.onNodeWithText(SAVED_REGION).assertIsDisplayed()
        composeRule.onNodeWithText("确定").performClick()
        assertThat(confirmed).containsExactly(SAVED_REGION)
    }

    private fun mountRegionPicker(regions: GaodeRegionRepository, current: String? = SAVED_REGION): List<String> {
        coEvery { regions.findSavedPath("中国", SAVED_REGION) } returns emptyList()
        val picker = RegionPickerViewModel(regions, mockk())
        val confirmed = mutableListOf<String>()
        composeRule.setContent {
            MiuixTheme {
                RegionPickerDialog(
                    show = true,
                    current = current,
                    countryName = "中国",
                    onDismiss = {},
                    onConfirm = { name, _ -> confirmed.add(name) },
                    viewModel = picker,
                )
            }
        }
        return confirmed
    }

    @Test
    fun creationTimeFollowsTheLastContactSection() {
        mount()
        composeRule.onNode(hasScrollToIndexAction())
            .performScrollToNode(hasText("创建于", substring = true))

        val footer = composeRule.onNodeWithText("创建于", substring = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        // 阅览态最后一个分区是标签卡（空态提示"暂未添加标签"）
        val lastSection = composeRule.onNodeWithText("暂未添加标签")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertThat(footer.top).isAtLeast(lastSection.bottom)
        composeRule.onAllNodesWithText("创建于", substring = true).assertCountEquals(1)
    }

    @Test
    fun backAndAddPlatformUseTheirOwnNavigationCallbacks() {
        var backCalls = 0
        var addPlatformCalls = 0
        mount(onBack = { backCalls++ }, onAddPlatform = { addPlatformCalls++ })
        composeRule.onNodeWithContentDescription("返回").performClick()
        assertThat(backCalls).isEqualTo(1)
        assertThat(addPlatformCalls).isEqualTo(0)

        // 添加平台是明确的编辑动作：编辑态才出现
        enterEditMode()
        composeRule.onNodeWithText("添加社交平台").performScrollTo().performClick()
        assertThat(backCalls).isEqualTo(1)
        assertThat(addPlatformCalls).isEqualTo(1)
        assertThat(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity).isNull()
    }

    @Test
    fun readModeShowsNoEditingHintsAndEditModeShowsThem() {
        mount()
        // 阅览态：无编辑提示、无相机角标、无笔图标，只有编辑入口按钮
        composeRule.onAllNodesWithText(EDIT_MODE_HINT).assertCountEquals(0)
        composeRule.onNodeWithContentDescription("更换头像").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("编辑姓名").assertDoesNotExist()
        composeRule.onNodeWithText("添加社交平台").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("编辑信息").assertIsDisplayed()
        // 阅览态无编辑顶栏元素
        composeRule.onNodeWithText("编辑信息").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("取消编辑").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("确定").assertDoesNotExist()

        enterEditMode()

        // 编辑态：原有布局不变，各可编辑区域补上提示
        composeRule.onNodeWithContentDescription("更换头像").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("编辑姓名").assertIsDisplayed()
        composeRule.onNode(hasText("性别") and hasText(EDIT_MODE_HINT)).assertExists()
        composeRule.onNode(hasText("网站") and hasText(EDIT_MODE_HINT)).performScrollTo().assertIsDisplayed()
        // 编辑态顶栏：居中"编辑信息"小字 + 左侧取消 + 右侧确定
        composeRule.onNodeWithText("编辑信息").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("取消编辑").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("确定").assertIsDisplayed()
    }

    @Test
    fun editTopBarConfirmFollowsRequiredNameField() {
        mount()
        enterEditMode()
        // 姓名非空（必填信息已填）：确定可用；确定退出编辑而非离开页面
        composeRule.onNodeWithContentDescription("确定").assertIsEnabled()
        composeRule.onNodeWithContentDescription("确定").performClick()
        composeRule.waitForIdle()
        assertThat(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity).isNull()
        composeRule.onNodeWithText("编辑信息").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("编辑信息").assertIsDisplayed()
    }

    @Test
    fun editTopBarConfirmStaysDisabledWhileRequiredNameIsBlank() {
        mount(contactName = "   ")
        enterEditMode()
        // 必填信息未填（姓名仅空白）：确定按钮灰色不可用，点击不退出编辑态
        composeRule.onNodeWithContentDescription("确定").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("确定").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("编辑信息").assertIsDisplayed()
    }

    @Test
    fun editTopBarCancelExitsEditModeWithoutLeavingPage() {
        var backCalls = 0
        mount(onBack = { backCalls++ })
        enterEditMode()
        composeRule.onNodeWithContentDescription("取消编辑").performClick()
        composeRule.waitForIdle()
        // 取消只退出编辑态，不离开详情页
        assertThat(backCalls).isEqualTo(0)
        composeRule.onAllNodesWithText(EDIT_MODE_HINT).assertCountEquals(0)
        composeRule.onNodeWithContentDescription("编辑信息").assertIsDisplayed()
    }

    @Test
    fun tappingPlatformInEditModeOpensEditDialogInsteadOfLink() {
        mount()
        enterEditMode()
        composeRule.onNodeWithText("网站").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertThat(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity).isNull()
        // 编辑平台弹窗出现（与新建共用 AddPlatformWindowDialog EDIT 模式）
        composeRule.onAllNodes(isDialog()).assertCountEquals(1)
    }

    private fun enterEditMode() {
        composeRule.onNodeWithContentDescription("编辑信息").performClick()
        composeRule.waitForIdle()
    }

    private fun mount(onBack: () -> Unit = {}, onAddPlatform: () -> Unit = {}, contactName: String = "测试联系人", contactId: Long = CONTACT_ID) {
        // 姓名变体经 mock 仓库下发（loadContact 从 getContactWithFieldsById 读数据）
        if (contactName != "测试联系人" || contactId != CONTACT_ID) {
            coEvery { repository.getContactWithFieldsById(contactId) } returns ContactWithFields(
                contact = Contact(id = contactId, name = contactName),
                fieldValues = listOf(field("phone", "电话", PHONE), field(null, "公司", "测试公司")),
            )
        }
        composeRule.setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides pickerOwner) {
                MiuixTheme {
                    ContactDetailPage(contactId = contactId, onBack = onBack,
                        onNavigateToAddPlatform = onAddPlatform, viewModel = viewModel)
                }
            }
        }
        composeRule.waitUntil { !viewModel.isLoading.value }
    }

    private fun openMoreMenu() {
        composeRule.onNodeWithContentDescription("更多").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun moreMenuOffersRedDeleteContactAndConfirmsBeforeDeleting() {
        var backCalls = 0
        coEvery { repository.deleteByIds(any()) } returns Unit
        mount(onBack = { backCalls++ })
        openMoreMenu()

        // 删除项存在并排在菜单末尾
        composeRule.onNodeWithText("删除联系人").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        // 先弹确认，不立即删除
        composeRule.onAllNodes(isDialog()).assertCountEquals(1)
        composeRule.onNodeWithText("确定要删除", substring = true).assertIsDisplayed()
        coVerify(exactly = 0) { repository.deleteByIds(any()) }

        // 确认后才真正删除并离开详情页
        composeRule.onAllNodesWithText("删除").onLast().performClick()
        composeRule.waitForIdle()
        coVerify(exactly = 1) { repository.deleteByIds(listOf(CONTACT_ID)) }
        assertThat(backCalls).isEqualTo(1)
    }

    @Test
    fun cancellingDeleteContactConfirmationKeepsContact() {
        coEvery { repository.deleteByIds(any()) } returns Unit
        mount()
        openMoreMenu()
        composeRule.onNodeWithText("删除联系人").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("取消").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodes(isDialog()).assertCountEquals(0)
        coVerify(exactly = 0) { repository.deleteByIds(any()) }
    }

    @Test
    fun myCardMoreMenuHasNoDeleteContact() {
        // MY_CONTACT_ID(-1)：我的名片不可删除，菜单不出现该项
        mount(contactName = "我的名片", contactId = -1L)
        openMoreMenu()
        composeRule.onNodeWithText("附加到已有联系人").assertIsDisplayed()
        composeRule.onNodeWithText("删除联系人").assertDoesNotExist()
    }

    @Test
    fun editModeTopBarKeepsOnlyCancelTitleAndConfirm() {
        mount()
        enterEditMode()
        // 编辑态顶栏只有取消 / 标题 / 确定，不提供更多入口
        composeRule.onNodeWithContentDescription("取消编辑").assertIsDisplayed()
        composeRule.onNodeWithText("编辑信息").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("确定").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("更多").assertDoesNotExist()
    }

    private fun assertNoToolbarOrDialog() {
        composeRule.onNodeWithText("复制").assertDoesNotExist()
        composeRule.onNodeWithText("删除").assertDoesNotExist()
        composeRule.onAllNodes(isDialog()).assertCountEquals(0)
    }

    private fun assertToolbarWithoutLaunch() {
        composeRule.waitForIdle()
        composeRule.onNodeWithText("复制").assertIsDisplayed()
        composeRule.onNodeWithText("删除").assertIsDisplayed()
        assertThat(shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity).isNull()
        composeRule.onAllNodes(isDialog()).assertCountEquals(0)
    }

    private fun field(key: String?, name: String, value: String) = ContactFieldDisplay(
        valueId = if (key == null) 2L else 1L,
        fieldId = if (key == null) null else 1L,
        customFieldId = if (key == null) 1L else null,
        fieldName = name, fieldKey = key, icon = null, fieldType = "text", value = value, sortOrder = 0,
    )

    private companion object {
        const val CONTACT_ID = 42L
        const val PHONE = "13800138000"
        const val WEBSITE = "https://example.com/contact"
        const val SAVED_REGION = "手填的朝阳区"
        val CHINA = GaodeDistrict("中国", "100000", "country")
    }
}
