package top.mcxiafeng.badger.pages.settings

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.data.repository.SearchSuggestionRepositoryImpl
import top.mcxiafeng.badger.data.repository.TagRepositoryImpl
import top.mcxiafeng.badger.pages.search.SearchSuggestionViewModel
import top.mcxiafeng.badger.testutil.InMemoryDatabaseRule
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class TagManagerJourneyTest {
    @get:Rule(order = 0) val database = InMemoryDatabaseRule(RuntimeEnvironment.getApplication())
    @get:Rule(order = 1) val compose = createComposeRule()
    private lateinit var viewModel: TagManagerSettingsViewModel
    private lateinit var suggestions: SearchSuggestionViewModel
    private var exited = false
    private var backDispatcher: OnBackPressedDispatcher? = null

    @Before
    fun setup() {
        val db = database.db
        runBlocking { db.tagDao().insertTag(Tag(id = 1L, name = "已有标签", source = "ai")) }
        compose.runOnIdle {
            suggestions = SearchSuggestionViewModel(SearchSuggestionRepositoryImpl(
                db.searchHistoryDao(), db.contactViewDao(), db.contactDao()))
            viewModel = TagManagerSettingsViewModel(TagRepositoryImpl(
                db.tagDao(), db.contactTagDao(), db.tagFtsDao(), db.contactDao(), db))
        }
    }

    @After
    fun cleanup() {
        compose.runOnIdle { viewModel.viewModelScope.cancel(); suggestions.viewModelScope.cancel() }
    }

    @Test
    fun realPagePreservesFailedDraftThenSavesAndDeletesOnlyConfirmedTag() {
        showPage()
        compose.onNodeWithContentDescription("新建标签").performClick()
        compose.onNodeWithContentDescription("标签名称").performTextReplacement("已有标签")
        compose.onNodeWithContentDescription("颜色值").performScrollTo().performTextReplacement("#388E3C")
        compose.onNodeWithText("在联系人列表显示").performScrollTo().performClick()
        compose.onNodeWithText("创建").performClick()
        compose.waitUntil(WAIT_TIMEOUT_MS) {
            ShadowLooper.idleMainLooper()
            viewModel.editorError.value != null
        }
        compose.onNodeWithContentDescription("标签名称").assertTextContains("已有标签")
        compose.onNodeWithText("创建").assertIsDisplayed()
        assertThat(viewModel.editorError.value).isEqualTo("已存在同名标签")
        compose.onNode(hasText("已存在同名标签") and
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite) and hasAnyAncestor(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)))
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("标签名称").performTextReplacement("本轮测试标签")
        compose.onNodeWithText("创建").performClick()
        awaitTag("本轮测试标签", exists = true)
        compose.onNodeWithText("创建").assertDoesNotExist()
        val saved = runBlocking { database.db.tagDao().getTagByName("本轮测试标签") }!!
        assertThat(saved.color).isEqualTo(0xFF388E3CL)
        assertThat(saved.showDot).isFalse()
        openDelete("本轮测试标签")
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("删除").assertDoesNotExist()
        assertThat(runBlocking { database.db.tagDao().getTagById(saved.id) }).isNotNull()
        openDelete("本轮测试标签")
        compose.onNodeWithText("删除").performClick()
        awaitTag("本轮测试标签", exists = false)
        assertThat(runBlocking { database.db.tagDao().getTagById(saved.id) }).isNull()
        assertThat(runBlocking { database.db.tagDao().getTagById(1L) }?.name).isEqualTo("已有标签")
    }

    @Test
    fun clearFilterKeepsSearchAndNormalBackLeavesPage() {
        showPage()
        compose.onNodeWithContentDescription("搜索标签").performTextReplacement("已有")
        compose.onNodeWithText("手动").performClick()
        compose.onNodeWithText("清除筛选").performClick()
        assertThat((viewModel.uiState.value as TagManagerUiState.Success).query).isEqualTo("已有")
        compose.onNodeWithText("已有标签").assertIsDisplayed()
        compose.onNodeWithContentDescription("搜索标签").performTextReplacement("不存在")
        compose.onNodeWithText("清除搜索").performClick()
        assertThat((viewModel.uiState.value as TagManagerUiState.Success).query).isEmpty()
        compose.onNodeWithContentDescription("搜索标签").performTextReplacement("已有")
        compose.onNodeWithContentDescription("返回").performClick()
        assertThat(exited).isTrue()
        assertThat((viewModel.uiState.value as TagManagerUiState.Success).query).isEqualTo("已有")
    }

    @Test
    fun restoringWholePageKeepsEditorAndInvalidColorCannotBeSaved() {
        val restoration = StateRestorationTester(compose)
        showPage(restoration)
        compose.onNodeWithText("已有标签").performClick()
        compose.onNodeWithContentDescription("标签名称").performTextReplacement("恢复中的草稿")
        compose.onNodeWithText("在联系人列表显示").performScrollTo().performClick()
        compose.onNodeWithContentDescription("颜色值").performScrollTo().performTextReplacement("#FF12")
        compose.onNodeWithText("保存").assertIsNotEnabled()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithContentDescription("标签名称").assertTextContains("恢复中的草稿")
        compose.onNodeWithContentDescription("颜色值").assertTextContains("#FF12")
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithText("在联系人列表显示").performScrollTo().assertIsOff()
        compose.onNodeWithContentDescription("颜色值").performTextReplacement("#ff112233")
        compose.onNodeWithText("保存").assertIsEnabled().performClick()
        awaitTag("恢复中的草稿", exists = true)
        val tag = runBlocking { database.db.tagDao().getTagById(1L) }!!
        assertThat(tag.color).isEqualTo(0xFF112233L)
        assertThat(tag.showDot).isFalse()
        assertThat(tag.source).isEqualTo("ai")
    }

    @Test
    fun invalidArgbIsNotTruncatedOrSignedAndErrorsAreExposed() {
        showPage()
        compose.onNodeWithText("已有标签").performClick()
        val error = "请输入 6 或 8 位十六进制颜色值"
        listOf("+1234567", "-1234567", "#FF11223344").forEach { input ->
            val field = compose.onNodeWithContentDescription("颜色值").performScrollTo()
            field.performTextReplacement(input)
            field.assertTextContains(input)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, error))
            compose.onNodeWithText("保存").assertIsNotEnabled()
        }
        compose.onNodeWithText(error).assert(SemanticsMatcher.expectValue(
            SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithContentDescription("颜色值").assertDoesNotExist()
        assertThat(runBlocking { database.db.tagDao().getTagById(1L) }?.color).isEqualTo(0xFF1976D2L)
    }

    @Test
    fun restoringBatchColorKeepsDraftAndOnlyUpdatesOriginalSelection() {
        runBlocking { database.db.tagDao().insertTag(Tag(id = 2L, name = "保留颜色")) }
        val restoration = StateRestorationTester(compose)
        showPage(restoration)
        compose.onNodeWithContentDescription("排序与多选").performClick()
        compose.onNodeWithText("多选标签").performClick()
        compose.onNode(hasText("已有标签") and SemanticsMatcher.expectValue(
            SemanticsProperties.Role, Role.Checkbox)).performClick()
        compose.onNodeWithText("修改颜色").performClick()
        compose.onNodeWithContentDescription("颜色值").performScrollTo().performTextReplacement("-1234567")
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithContentDescription("颜色值").assertTextContains("-1234567")
        compose.onNodeWithText("应用").assertIsNotEnabled()
        compose.onNodeWithContentDescription("颜色值").performTextReplacement("FF112233")
        compose.onNodeWithText("应用").performClick()
        compose.waitUntil(WAIT_TIMEOUT_MS) {
            ShadowLooper.idleMainLooper()
            (viewModel.uiState.value as? TagManagerUiState.Success)?.tags
                ?.firstOrNull { it.id == 1L }?.color == 0xFF112233L
        }
        assertThat(runBlocking { database.db.tagDao().getTagById(2L) }?.color).isEqualTo(0xFF1976D2L)
    }

    @Test
    fun swipingCategoriesKeepsSearchAndSelectAllMatchesSettledPage() {
        runBlocking { database.db.tagDao().insertTag(Tag(id = 2L, name = "手动标签")) }
        showPage()
        compose.onNodeWithContentDescription("搜索标签").performTextReplacement("标签")
        val pager = compose.onNodeWithContentDescription("标签分类")
        pager.performTouchInput { swipeLeft() }
        awaitFilter(TagFilterMode.Manual)
        compose.onNodeWithText("手动").assertIsSelected()
        compose.onNode(hasContentDescription("管理标签：手动标签") and
            hasAnyAncestor(hasTestTag("tag_filter_Manual"))).assertIsDisplayed()
        pager.performTouchInput { swipeLeft() }
        awaitFilter(TagFilterMode.Ai)
        compose.onNodeWithText("AI").assertIsSelected()
        pager.performTouchInput { swipeRight() }
        awaitFilter(TagFilterMode.Manual)
        pager.performTouchInput { swipeRight() }
        awaitFilter(TagFilterMode.All)
        compose.onNodeWithText("AI").performClick()
        awaitFilter(TagFilterMode.Ai)
        assertThat((viewModel.uiState.value as TagManagerUiState.Success).query).isEqualTo("标签")
        compose.onNodeWithContentDescription("排序与多选").performClick()
        compose.onNodeWithText("多选标签").performClick()
        compose.onNodeWithText("全选").performClick()
        assertThat((viewModel.uiState.value as TagManagerUiState.Success).selectedIds).containsExactly(1L)
    }

    @Test
    fun rowListPopupShowsActionsAndBackDismissesWithoutLeavingPage() {
        showPage()
        compose.onNodeWithContentDescription("管理标签：已有标签").performClick()
        compose.onNodeWithText("编辑标签").assertIsDisplayed()
        compose.onNodeWithText("合并到其他标签").assertIsDisplayed()
        compose.onNodeWithText("删除标签").assertIsDisplayed()
        compose.onNodeWithText("管理标签").assertDoesNotExist()
        compose.runOnIdle { requireNotNull(backDispatcher).onBackPressed() }
        compose.onNodeWithText("编辑标签").assertDoesNotExist()
        assertThat(exited).isFalse()
        compose.onNodeWithContentDescription("管理标签：已有标签").performClick()
        compose.onNodeWithText("编辑标签").performClick()
        compose.onNodeWithContentDescription("标签名称").assertTextContains("已有标签")
        compose.onNodeWithText("合并到其他标签").assertDoesNotExist()
    }

    @Test
    fun categoryAnimationDisablesBatchSelectionUntilTargetIsVisible() {
        runBlocking { database.db.tagDao().insertTag(Tag(id = 2L, name = "手动标签")) }
        showPage()
        compose.onNodeWithContentDescription("排序与多选").performClick()
        compose.onNodeWithText("多选标签").performClick()
        compose.onNodeWithText("全选").performClick()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText("手动").performClick()
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithText("全选").assertIsNotEnabled()
            compose.onNodeWithText("修改颜色").assertIsNotEnabled()
        } finally {
            compose.mainClock.autoAdvance = true
        }
        awaitFilter(TagFilterMode.Manual)
        compose.onNodeWithText("全选").assertIsEnabled().performClick()
        assertThat((viewModel.uiState.value as TagManagerUiState.Success).selectedIds).containsExactly(2L)
    }

    private fun awaitFilter(mode: TagFilterMode) {
        compose.waitUntil(WAIT_TIMEOUT_MS) {
            ShadowLooper.idleMainLooper()
            (viewModel.uiState.value as? TagManagerUiState.Success)?.filterMode == mode
        }
        compose.waitForIdle()
    }

    private fun showPage(restoration: StateRestorationTester? = null) {
        val content: @Composable () -> Unit = {
            MiuixTheme {
                backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
                TagManagerSettingsPage(onBack = { exited = true }, viewModel = viewModel, searchSuggestions = suggestions)
            }
        }
        if (restoration == null) compose.setContent(content) else restoration.setContent(content)
        awaitTag("已有标签", exists = true)
    }

    private fun openDelete(name: String) {
        compose.onNodeWithContentDescription("管理标签：$name").performScrollTo().performClick()
        compose.onNodeWithText("删除标签").performClick()
        compose.onNodeWithText("删除").assertIsDisplayed()
    }

    private fun awaitTag(name: String, exists: Boolean) {
        compose.waitUntil(WAIT_TIMEOUT_MS) {
            ShadowLooper.idleMainLooper()
            val state = viewModel.uiState.value as? TagManagerUiState.Success
            state != null && !state.isWorking && state.tags.any { it.name == name } == exists
        }
        compose.waitForIdle()
    }

    private companion object {
        const val WAIT_TIMEOUT_MS = 10_000L
    }
}
