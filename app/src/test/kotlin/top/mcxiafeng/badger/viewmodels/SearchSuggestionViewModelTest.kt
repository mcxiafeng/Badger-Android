package top.mcxiafeng.badger.viewmodels

import androidx.lifecycle.ViewModelStore
import com.google.common.truth.Truth.assertThat
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.SearchHistory
import top.mcxiafeng.badger.data.SearchHistoryScope
import top.mcxiafeng.badger.data.repository.SearchSuggestionRepository
import top.mcxiafeng.badger.pages.search.SearchSuggestionViewModel
import top.mcxiafeng.badger.testutil.MainDispatcherRule

@OptIn(ExperimentalCoroutinesApi::class)
class SearchSuggestionViewModelTest {
    @get:Rule val dispatcherRule = MainDispatcherRule()
    private lateinit var repository: SearchSuggestionRepository
    private val store = ViewModelStore()

    @Before fun setup() {
        repository = mockk(relaxed = true)
        every { repository.observeHistory(any()) } returns flowOf(emptyList())
        every { repository.observeRecentViewed(any()) } returns flowOf(emptyList())
        every { repository.observeRecentAdded(any()) } returns flowOf(emptyList())
    }

    @After fun close() { store.clear() }
    private fun viewModel() = SearchSuggestionViewModel(repository).also { store.put("suggestions", it) }

    @Test fun history_sameScope_sharesOneFlowInstance() = runTest {
        val vm = viewModel()
        assertThat(vm.history(SearchHistoryScope.CONTACT)).isSameInstanceAs(vm.history(SearchHistoryScope.CONTACT))
        assertThat(vm.history(SearchHistoryScope.TODO)).isNotSameInstanceAs(vm.history(SearchHistoryScope.CONTACT))
    }

    @Test fun history_emitsRepositoryRows() = runTest {
        val rows = listOf(SearchHistory(id = 1L, scope = SearchHistoryScope.CONTACT, keyword = "张三"))
        every { repository.observeHistory(SearchHistoryScope.CONTACT) } returns flowOf(rows)

        val vm = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.history(SearchHistoryScope.CONTACT).collect {} }
        runCurrent()

        assertThat(vm.history(SearchHistoryScope.CONTACT).value).isEqualTo(rows)
    }

    @Test fun recentContactsPublishesAllThreeSectionsTogether() = runTest {
        val viewed = listOf(Contact(id = 1L, name = "张三"))
        val added = listOf(Contact(id = 2L, name = "李四"))
        val history = listOf(SearchHistory(id = 1L, scope = SearchHistoryScope.CONTACT, keyword = "摄影"))
        val pendingAdded = MutableSharedFlow<List<Contact>>(replay = 1)
        every { repository.observeHistory(SearchHistoryScope.CONTACT) } returns flowOf(history)
        every { repository.observeRecentViewed(any()) } returns flowOf(viewed)
        every { repository.observeRecentAdded(any()) } returns pendingAdded

        val vm = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.recentContacts.collect {} }
        runCurrent()
        assertThat(vm.recentContacts.value.history).isEmpty()
        assertThat(vm.recentContacts.value.viewed).isEmpty()

        pendingAdded.emit(added)
        runCurrent()
        assertThat(vm.recentContacts.value.history).isEqualTo(history)
        assertThat(vm.recentContacts.value.viewed).isEqualTo(viewed)
        assertThat(vm.recentContacts.value.added).isEqualTo(added)
    }

    @Test fun updateInstantQuery_debouncesAndQueriesRepository() = runTest {
        val matches = listOf(Contact(id = 1L, name = "张伟"))
        coEvery { repository.instantMatches("张三", any()) } returns matches

        val vm = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.instantMatches.collect {} }
        vm.updateInstantQuery("张")
        vm.updateInstantQuery("张三")

        // 未到 120ms 防抖窗口：仓库尚未被查询
        coVerify(exactly = 0) { repository.instantMatches(any(), any()) }
        advanceTimeBy(200L)

        assertThat(vm.instantMatches.value.query).isEqualTo("张三")
        assertThat(vm.instantMatches.value.contacts).isEqualTo(matches)
        coVerify(atLeast = 1) { repository.instantMatches("张三", any()) }
    }

    @Test fun updateInstantQuery_blankClearsImmediatelyWithoutQuery() = runTest {
        coEvery { repository.instantMatches(any(), any()) } returns emptyList()

        val vm = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.instantMatches.collect {} }
        vm.updateInstantQuery("张三")
        advanceTimeBy(200L)
        coVerify(atLeast = 1) { repository.instantMatches(any(), any()) }

        vm.updateInstantQuery("")
        advanceTimeBy(50L)

        assertThat(vm.instantMatches.value.query).isEmpty()
        assertThat(vm.instantMatches.value.contacts).isEmpty()
        // 空输入走快速清空路径，不触发新的仓库查询
        coVerify(exactly = 1) { repository.instantMatches(any(), any()) }
    }

    @Test fun recordQuery_delegatesToRepository() = runTest {
        coEvery { repository.recordQuery(any(), any()) } just Runs

        viewModel().recordQuery(SearchHistoryScope.CONTACT, "张三")
        advanceUntilIdle()

        coVerify { repository.recordQuery(SearchHistoryScope.CONTACT, "张三") }
    }

    @Test fun clearHistory_delegatesToRepository() = runTest {
        coEvery { repository.clearHistory(any()) } just Runs

        viewModel().clearHistory(SearchHistoryScope.TODO)
        advanceUntilIdle()

        coVerify { repository.clearHistory(SearchHistoryScope.TODO) }
    }
}
