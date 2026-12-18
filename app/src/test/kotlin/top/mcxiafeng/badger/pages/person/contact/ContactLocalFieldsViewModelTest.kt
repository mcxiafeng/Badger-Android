package top.mcxiafeng.badger.pages.person.contact

import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import top.mcxiafeng.badger.data.repository.ContactEditAccountChanged
import top.mcxiafeng.badger.data.repository.ContactLocalEdit
import top.mcxiafeng.badger.data.repository.ContactLocalFields
import top.mcxiafeng.badger.data.repository.ContactLocalFieldsRepository
import top.mcxiafeng.badger.data.repository.ContactLocalIdentity
import top.mcxiafeng.badger.data.repository.RegionCatalogState
import top.mcxiafeng.badger.data.repository.RegionCatalogStore
import top.mcxiafeng.badger.data.repository.LocalFieldsSaveResult
import top.mcxiafeng.badger.data.repository.LocalRegionEdit
import top.mcxiafeng.badger.data.repository.LocalRegionPart
import kotlinx.coroutines.flow.MutableStateFlow
import top.mcxiafeng.badger.testutil.MainDispatcherRule

@OptIn(ExperimentalCoroutinesApi::class)
class ContactLocalFieldsViewModelTest {
    @get:Rule val dispatcherRule = MainDispatcherRule()

    private val repository = mockk<ContactLocalFieldsRepository>()
    private val catalog = mockk<RegionCatalogStore>(relaxed = true)
    private val emptyPart = LocalRegionPart(emptyList(), emptyList())
    private val original = ContactLocalFields(
        contactId = CONTACT_ID,
        identity = ContactLocalIdentity(1L, null),
        country = emptyPart,
        region = emptyPart,
        pathRecord = null,
        verifiedPath = emptyList(),
    )
    private lateinit var viewModel: ContactLocalFieldsViewModel

    @Before
    fun setUp() {
        every { repository.isActive() } returns true
        coEvery { repository.read(CONTACT_ID) } returns original
        every { catalog.state } returns MutableStateFlow(RegionCatalogState())
        viewModel = ContactLocalFieldsViewModel(repository, catalog)
    }

    @Test
    fun openingBeforeTheFieldsAreReadEntersTheEditorOnceTheyArrive() = runTest {
        viewModel.open(CONTACT_ID)
        assertThat(viewModel.state.value.draft).isNull()

        advanceUntilIdle()

        assertThat(viewModel.state.value.draft).isNotNull()
        assertThat(viewModel.state.value.draft?.dirty).isFalse()
    }

    @Test
    fun savingWithoutChangesOnlyClosesTheEditor() = runTest {
        viewModel.open(CONTACT_ID)
        advanceUntilIdle()

        viewModel.save {}

        assertThat(viewModel.state.value.draft).isNull()
        coVerify(exactly = 0) { repository.save(any(), any()) }
    }

    @Test
    fun choosingACountryAndSavingWritesTheWholeCountryAndRegionEdit() = runTest {
        viewModel.open(CONTACT_ID)
        advanceUntilIdle()
        viewModel.change { it.update(RegionPart.Country, null, "日本") }
        val expected = ContactLocalEdit(LocalRegionEdit(mapOf(null to "日本")), LocalRegionEdit(), emptyList())
        coEvery { repository.save(original, expected) } returns LocalFieldsSaveResult.Saved(original)
        var refreshed = false

        viewModel.save { refreshed = true }
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.save(original, expected) }
        assertThat(refreshed).isTrue()
        assertThat(viewModel.state.value.draft).isNull()
        assertThat(viewModel.state.value.busy).isFalse()
    }

    @Test
    fun failedSaveKeepsTheDraftSoTheUserCanRetry() = runTest {
        viewModel.open(CONTACT_ID)
        advanceUntilIdle()
        viewModel.change { it.update(RegionPart.Country, null, "日本") }
        coEvery { repository.save(original, any()) } throws IllegalStateException("database unavailable")
        var refreshed = false

        viewModel.save { refreshed = true }
        advanceUntilIdle()

        assertThat(refreshed).isFalse()
        assertThat(viewModel.state.value.draft?.country).isEqualTo(LocalRegionEdit(mapOf(null to "日本")))
        assertThat(viewModel.state.value.error).isEqualTo("保存失败，请重试。")
        assertThat(viewModel.state.value.busy).isFalse()
    }

    @Test
    fun accountChangeDuringSaveDoesNotReportSuccess() = runTest {
        viewModel.open(CONTACT_ID)
        advanceUntilIdle()
        viewModel.change { it.update(RegionPart.Country, null, "日本") }
        coEvery { repository.save(original, any()) } throws ContactEditAccountChanged()

        viewModel.save {}
        advanceUntilIdle()

        assertThat(viewModel.state.value.notice).isEqualTo("账号已切换，本次未保存")
        assertThat(viewModel.state.value.draft).isNull()
        assertThat(viewModel.state.value.busy).isFalse()
    }

    @Test
    fun reloadingAnotherContactKeepsTheGaodeCatalogState() = runTest {
        val catalogState = MutableStateFlow(RegionCatalogState(domesticKeyConfigured = true))
        every { catalog.state } returns catalogState
        val viewModel = ContactLocalFieldsViewModel(repository, catalog)
        coEvery { repository.read(any()) } returns original
        advanceUntilIdle()

        viewModel.load(CONTACT_ID + 1)
        advanceUntilIdle()

        // catalog 只靠 init 里的 collect 赋值，而稳定的 StateFlow 不会重新发射；
        // 切换联系人重置状态时丢掉它，「按行政区划选择」的入口就不会再出现。
        assertThat(viewModel.state.value.catalog).isEqualTo(RegionCatalogState(domesticKeyConfigured = true))
    }

    private companion object { const val CONTACT_ID = 11L }
}
