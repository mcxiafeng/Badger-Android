package top.mcxiafeng.badger.pages.settings

import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.Runs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import top.mcxiafeng.badger.data.repository.GaodeConfig
import top.mcxiafeng.badger.data.repository.GaodeException
import top.mcxiafeng.badger.data.repository.GaodeRegionRepository
import top.mcxiafeng.badger.data.repository.GaodeService
import top.mcxiafeng.badger.data.repository.RegionCatalogState
import top.mcxiafeng.badger.data.repository.RegionCatalogStore
import top.mcxiafeng.badger.data.repository.RegionBranch
import top.mcxiafeng.badger.data.repository.RegionNode
import top.mcxiafeng.badger.testutil.MainDispatcherRule

/** 高德设置：保存国内 Key 时获取行政区划，保存海外 Key 时验证能否查询，失败时 Key 仍已保存。 */
@OptIn(ExperimentalCoroutinesApi::class)
class GaodeSettingsViewModelTest {
    @get:Rule val dispatcherRule = MainDispatcherRule()

    private val config = mockk<GaodeConfig>(relaxed = true)
    private val repo = mockk<GaodeRegionRepository>()
    private val catalog = mockk<RegionCatalogStore>()
    private val catalogState = MutableStateFlow(RegionCatalogState())
    private lateinit var viewModel: GaodeSettingsViewModel

    @Before
    fun setUp() = runTest {
        every { catalog.state } returns catalogState
        coEvery { catalog.onKeyChanged(any()) } just Runs
        coEvery { catalog.ensureDomestic() } just Runs
        coEvery { config.getApiKey(GaodeService.Domestic) } returns "old-key"
        viewModel = GaodeSettingsViewModel(config, repo, catalog)
        advanceUntilIdle()
    }

    @Test
    fun savingTheDomesticKeyFetchesTheDivisionsAndReportsHowManyProvincesArrived() = runTest {
        coEvery { catalog.syncDomestic() } returns 34
        viewModel.onKeyChanged(GaodeService.Domestic, " domestic-key ")

        viewModel.saveKey(GaodeService.Domestic)
        advanceUntilIdle()

        coVerify(exactly = 1) { config.setApiKey("domestic-key", GaodeService.Domestic) }
        coVerify(exactly = 1) { catalog.onKeyChanged(GaodeService.Domestic) }
        val state = viewModel.state.value.getValue(GaodeService.Domestic)
        assertThat(state.message).isEqualTo("已获取 34 个省级行政区")
        assertThat(state.hasError).isFalse()
        assertThat(state.busy).isFalse()
        assertThat(state.dirty).isFalse()
        coVerify(exactly = 0) { repo.findOverseasCountry(any()) }
    }

    @Test
    fun aFailedFetchKeepsTheSavedKeyAndCanBeRetried() = runTest {
        coEvery { catalog.syncDomestic() } throws GaodeException("无法连接高德国内服务，请检查网络后重试")
        viewModel.onKeyChanged(GaodeService.Domestic, "new-key")
        viewModel.saveKey(GaodeService.Domestic)
        advanceUntilIdle()

        coVerify(exactly = 1) { config.setApiKey("new-key", GaodeService.Domestic) }
        val failed = viewModel.state.value.getValue(GaodeService.Domestic)
        assertThat(failed.message).isEqualTo("无法连接高德国内服务，请检查网络后重试")
        assertThat(failed.hasError).isTrue()
        assertThat(failed.apiKey).isEqualTo("new-key")

        coEvery { catalog.syncDomestic() } returns 34
        viewModel.resyncDomestic()
        advanceUntilIdle()
        assertThat(viewModel.state.value.getValue(GaodeService.Domestic).message).isEqualTo("已获取 34 个省级行政区")
        assertThat(viewModel.state.value.getValue(GaodeService.Domestic).hasError).isFalse()
    }

    @Test
    fun savingTheOverseasKeyOnlyVerifiesThatItCanQuery() = runTest {
        coEvery { repo.findOverseasCountry(listOf("日本")) } returns RegionBranch(RegionNode(GaodeService.Overseas, "392000000", "日本", "1"), null)
        viewModel.onKeyChanged(GaodeService.Overseas, "overseas-key")

        viewModel.saveKey(GaodeService.Overseas)
        advanceUntilIdle()

        coVerify(exactly = 1) { config.setApiKey("overseas-key", GaodeService.Overseas) }
        coVerify(exactly = 0) { config.setApiKey(any(), GaodeService.Domestic) }
        assertThat(viewModel.state.value.getValue(GaodeService.Overseas).message).isEqualTo("已验证，可以搜索海外国家或地区")
        coVerify(exactly = 0) { catalog.syncDomestic() }
    }

    @Test
    fun anOverseasKeyWithoutPermissionIsReportedAsAFailure() = runTest {
        coEvery { repo.findOverseasCountry(listOf("日本")) } returns null
        viewModel.onKeyChanged(GaodeService.Overseas, "overseas-key")

        viewModel.saveKey(GaodeService.Overseas)
        advanceUntilIdle()

        val state = viewModel.state.value.getValue(GaodeService.Overseas)
        assertThat(state.hasError).isTrue()
        assertThat(state.message).contains("确认已开通海外行政区划权限")
    }

    @Test
    fun clearingAKeyDropsItsCacheWithoutPraisingTheRemoval() = runTest {
        viewModel.onKeyChanged(GaodeService.Domestic, "")

        viewModel.saveKey(GaodeService.Domestic)
        advanceUntilIdle()

        coVerify(exactly = 1) { config.setApiKey("", GaodeService.Domestic) }
        coVerify(exactly = 1) { catalog.onKeyChanged(GaodeService.Domestic) }
        val state = viewModel.state.value.getValue(GaodeService.Domestic)
        assertThat(state.message).isNull()
        assertThat(state.dirty).isFalse()
        coVerify(exactly = 0) { catalog.syncDomestic() }
    }

    @Test
    fun aCatalogSavedByAnotherEntryShowsUpAsReady() = runTest {
        assertThat(viewModel.state.value.getValue(GaodeService.Domestic).catalogReady).isFalse()

        catalogState.value = RegionCatalogState(domesticSyncedAt = 1L)
        advanceUntilIdle()

        assertThat(viewModel.state.value.getValue(GaodeService.Domestic).catalogReady).isTrue()
    }
}
