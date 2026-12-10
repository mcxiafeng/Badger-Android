package top.mcxiafeng.badger.pages.todo

import android.app.Application
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.LetterCount
import top.mcxiafeng.badger.data.PersonContactRow
import top.mcxiafeng.badger.data.PersonContactSection
import top.mcxiafeng.badger.data.repository.CollectionRepository
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.mcxiafeng.badger.data.repository.TagRepository
import top.mcxiafeng.badger.data.repository.UserProfileRepository
import top.mcxiafeng.badger.pages.person.PersonViewModel
import top.mcxiafeng.badger.ui.glass.RetainedPopupHost
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class TodoContactPickerPageTest {
    @get:Rule val compose = createComposeRule()
    private val contacts = mockk<ContactRepository>()
    private var confirmed: List<Long>? = null
    private var cancels = 0

    @Test fun startingFromTheDraftKeepsExistingPicksCheckedAndTogglesThemOff() {
        mount(selected = listOf(1L), rows = true)
        compose.onNodeWithContentDescription("取消").assertIsDisplayed()
        compose.onNodeWithContentDescription("确定").assertIsDisplayed()
        compose.onNodeWithText("选择联系人").assertIsDisplayed()
        awaitRow("陈晨").performClick()
        awaitRow("林岚").performClick()
        compose.onNodeWithContentDescription("确定").performClick()
        compose.runOnIdle { assertThat(confirmed).containsExactly(2L).inOrder() }
    }

    @Test fun confirmingWithNoChangesReturnsTheOriginalDraftSelection() {
        mount(selected = listOf(1L, 3L), rows = true)
        compose.onNodeWithContentDescription("确定").performClick()
        compose.runOnIdle { assertThat(confirmed).containsExactly(1L, 3L) }
    }

    @Test fun searchAndClearKeepPicksOutsideTheFilteredRows() {
        mount(selected = listOf(1L), rows = true)
        awaitRow("陈晨").assertIsOn()
        compose.onNode(hasSetTextAction()).performTextReplacement("林")
        compose.waitUntil(WAIT_TIMEOUT_MS) { compose.onAllNodesWithText("陈晨").fetchSemanticsNodes().isEmpty() }
        awaitRow("林岚").assertIsOff().performClick()
        awaitText("已选 2 人").assertIsDisplayed()
        compose.onNodeWithContentDescription("清除搜索").performClick()
        awaitRow("陈晨").assertIsOn()
        awaitRow("林岚").assertIsOn()
        compose.onNodeWithContentDescription("确定").performClick()
        compose.runOnIdle { assertThat(confirmed).containsExactly(1L, 2L).inOrder() }
    }

    @Test @Config(sdk = [26], application = Application::class) fun hardwareKeyboardCanActivateTheCollapsedSearchOnAndroidEight() {
        mount(selected = emptyList(), rows = false)
        awaitText("还没有联系人")
        val focusedSearch = hasContentDescription("搜索姓名、账号或标签") and isFocused()
        // Empty picker traversal includes the two toolbar actions and the search input.
        for (step in 1..4) {
            compose.onRoot().performKeyInput { pressKey(Key.Tab) }
            if (compose.onAllNodes(focusedSearch).fetchSemanticsNodes().isNotEmpty()) break
        }
        compose.onNode(focusedSearch).performKeyInput { pressKey(Key.Enter) }
        compose.onNode(hasSetTextAction()).assertIsFocused().performTextReplacement("林")
        awaitText("未找到联系人").assertIsDisplayed()
    }

    @Test fun removingTheLastPickConfirmsAnEmptySelection() {
        mount(selected = listOf(2L), rows = true)
        awaitRow("林岚").assertIsOn().performClick()
        awaitText("已选 0 人").assertIsDisplayed()
        compose.onNodeWithContentDescription("确定").performClick()
        compose.runOnIdle { assertThat(confirmed).isEqualTo(emptyList<Long>()) }
    }

    @Test fun cancellingNeverAppliesAnything() {
        mount(selected = listOf(1L), rows = true)
        awaitRow("林岚").performClick()
        compose.onNodeWithContentDescription("取消").performClick()
        compose.runOnIdle {
            assertThat(cancels).isEqualTo(1)
            assertThat(confirmed).isNull()
        }
    }

    @Test fun emptyResultShowsThePlainEmptyCopyInsteadOfAScrollableList() {
        mount(selected = emptyList(), rows = false)
        awaitText("还没有联系人")
        compose.onNodeWithText("还没有联系人").assertIsDisplayed()
        // The search field is a list item, so it must survive the empty branch on its own.
        compose.onNodeWithText("搜索姓名、账号或标签").assertIsDisplayed()
        compose.onAllNodesWithText("陈晨").assertCountEquals(0)
        compose.onNodeWithContentDescription("确定").assertIsDisplayed()
    }

    @Test fun searchUsesBothPageMarginsAndRailReclaimsSpaceAfterScrolling() {
        val sample = ROWS.first()
        val entries = (1L..80L).map { id -> sample.copy(contact = sample.contact.copy(id = id, name = "联系人$id")) }
        mount(emptyList(), rows = true, entries = entries)
        awaitRow("联系人1")
        val search = compose.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
        val page = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val rail = compose.onNodeWithContentDescription("联系人字母索引")
        val before = rail.fetchSemanticsNode().boundsInRoot
        assertThat(search.left - page.left).isWithin(1f).of(page.right - search.right)
        assertThat(before.top).isAtLeast(search.bottom)
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(20)
        assertThat(rail.fetchSemanticsNode().boundsInRoot.top).isLessThan(before.top)
    }

    private fun mount(selected: List<Long>, rows: Boolean, entries: List<PersonContactRow> = ROWS) {
        every { contacts.personPagingSource(any()) } answers {
            val query = firstArg<String>()
            PickerSource(if (rows) entries.filter { query in it.contact.name } else emptyList())
        }
        every { contacts.observePersonSections(any()) } returns flowOf(emptyList<PersonContactSection>())
        every { contacts.getLetterIndex() } returns flowOf(listOf(LetterCount("#", if (rows) entries.size else 0)))
        every { contacts.observeContactById(any()) } returns flowOf(null)
        every { contacts.searchContacts(any()) } returns flowOf(emptyList())
        val profile = mockk<UserProfileRepository>(relaxed = true).also {
            every { it.getUserProfile() } returns flowOf(null)
        }
        val viewModel = PersonViewModel(contacts, profile, mockk<TagRepository>(relaxed = true), mockk<CollectionRepository>(relaxed = true))
        compose.setContent {
            MiuixTheme {
                RetainedPopupHost {
                    TodoContactPickerPage(selected = selected, onCancel = { cancels++ },
                        onConfirm = { confirmed = it }, viewModel = viewModel)
                }
            }
        }
    }

    private fun awaitRow(name: String) = awaitText(name)

    private fun awaitText(text: String): SemanticsNodeInteraction {
        compose.waitUntil(WAIT_TIMEOUT_MS) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
        return compose.onNodeWithText(text)
    }

    private class PickerSource(private val rows: List<PersonContactRow>) : PagingSource<Int, PersonContactRow>() {
        // PersonViewModel's shared PagingConfig sets jumpThreshold.
        override val jumpingSupported = true
        override fun getRefreshKey(state: PagingState<Int, PersonContactRow>) = 0
        override suspend fun load(params: LoadParams<Int>): LoadResult<Int, PersonContactRow> =
            LoadResult.Page(rows, null, null, itemsBefore = 0, itemsAfter = 0)
    }

    private companion object {
        const val WAIT_TIMEOUT_MS = 5_000L
        val ROWS = listOf(
            PersonContactRow(Contact(id = 1, name = "陈晨", pinyinInitial = "C"), "C", "", 0, "", 0),
            PersonContactRow(Contact(id = 2, name = "林岚", pinyinInitial = "L"), "L", "", 0, "", 0),
            PersonContactRow(Contact(id = 3, name = "周舟", pinyinInitial = "Z"), "Z", "", 0, "", 0),
        )
    }
}
