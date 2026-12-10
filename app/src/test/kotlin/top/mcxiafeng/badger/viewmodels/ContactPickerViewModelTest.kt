package top.mcxiafeng.badger.viewmodels

import androidx.lifecycle.ViewModelStore
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.mcxiafeng.badger.pages.person.contact.ContactPickerViewModel
import top.mcxiafeng.badger.testutil.MainDispatcherRule

/** 验证弹窗选人搜索经 ViewModel 流转：UI 不再直访仓库（架构红线）。 */
@OptIn(ExperimentalCoroutinesApi::class)
class ContactPickerViewModelTest {
    @get:Rule val dispatcherRule = MainDispatcherRule()
    private lateinit var repository: ContactRepository
    private val store = ViewModelStore()

    @Before fun setup() {
        repository = mockk(relaxed = true)
        every { repository.searchContacts(any()) } returns flowOf(emptyList())
    }

    @After fun close() { store.clear() }
    private fun viewModel() = ContactPickerViewModel(repository).also { store.put("picker", it) }

    @Test fun blankQuery_showsAllContacts() = runTest {
        val all = listOf(Contact(id = 1L, name = "张三"), Contact(id = 2L, name = "李四"))
        every { repository.searchContacts("") } returns flowOf(all)

        val vm = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.contacts.collect {} }
        runCurrent()

        assertThat(vm.contacts.value).isEqualTo(all)
    }

    @Test fun queryUpdate_requeriesRepositoryWithKeyword() = runTest {
        val matched = listOf(Contact(id = 3L, name = "王五"))
        every { repository.searchContacts("王") } returns flowOf(matched)

        val vm = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.contacts.collect {} }
        runCurrent()
        vm.updateQuery("王")
        runCurrent()

        assertThat(vm.contacts.value).isEqualTo(matched)
        assertThat(vm.query.value).isEqualTo("王")
    }
}
