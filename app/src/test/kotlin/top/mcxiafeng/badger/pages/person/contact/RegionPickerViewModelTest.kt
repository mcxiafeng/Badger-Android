package top.mcxiafeng.badger.pages.person.contact

import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Before
import org.junit.Test
import top.mcxiafeng.badger.data.repository.FieldRepository
import top.mcxiafeng.badger.data.repository.GaodeDistrict
import top.mcxiafeng.badger.data.repository.GaodeException
import top.mcxiafeng.badger.data.repository.GaodeQueryResult
import top.mcxiafeng.badger.data.repository.GaodeRegionRepository
import top.mcxiafeng.badger.data.repository.GaodeService

@OptIn(ExperimentalCoroutinesApi::class)
class RegionPickerViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val repo = mockk<GaodeRegionRepository>()
    private val fields = mockk<FieldRepository>()
    private lateinit var viewModel: RegionPickerViewModel

    private val china = GaodeDistrict("中国", "100000", "country")
    private val beijing = GaodeDistrict("北京市", "110000", "province")
    private val jilin = GaodeDistrict("吉林省", "220000", "province")
    private val chaoyang = GaodeDistrict("朝阳区", "110105", "district")

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        viewModel = RegionPickerViewModel(repo, fields)
        coEvery { repo.queryCountry("中国") } returns GaodeQueryResult(china, listOf(beijing, jilin))
    }

    @After
    fun tearDown() {
        viewModel.reset()
        Dispatchers.resetMain()
    }

    @Test
    fun rootCannotBeConfirmed_andBreadcrumbRestoresChildrenWithoutFetching() = runTest(dispatcher) {
        coEvery { repo.queryChildren(beijing) } returns listOf(chaoyang)
        coEvery { repo.queryChildren(chaoyang) } returns emptyList()
        viewModel.loadInitial("中国")
        advanceUntilIdle()
        assertThat(viewModel.state.value.selectedRegion).isNull()

        viewModel.pickChild(beijing)
        advanceUntilIdle()
        viewModel.pickChild(chaoyang)
        advanceUntilIdle()
        assertThat(viewModel.state.value.path).containsExactly(china, beijing, chaoyang).inOrder()
        assertThat(viewModel.state.value.selectedRegion).isEqualTo("朝阳区")
        assertThat(viewModel.state.value.selectedDomesticPath)
            .containsExactly("100000:中国", "110000:北京市", "110105:朝阳区").inOrder()

        viewModel.goBackTo(1)
        assertThat(viewModel.state.value.path).containsExactly(china, beijing).inOrder()
        assertThat(viewModel.state.value.children).containsExactly(chaoyang)
        viewModel.goBackTo(0)
        assertThat(viewModel.state.value.children).containsExactly(beijing, jilin)
        assertThat(viewModel.state.value.selectedRegion).isNull()
        coVerify(exactly = 1) { repo.queryCountry("中国") }
        coVerify(exactly = 1) { repo.queryChildren(beijing) }
    }

    @Test
    fun reopeningWithStoredCodesRestoresTheExactDistrictWithoutSearchingByName() = runTest(dispatcher) {
        val changchun = GaodeDistrict("长春市", "220100", "city")
        val homonym = GaodeDistrict("朝阳区", "220104", "district")
        coEvery { fields.getContactRegionPath(42L) } returns listOf(china, jilin, changchun, homonym).map { it.pathKey }
        coEvery { repo.queryChildren(jilin) } returns listOf(changchun)
        coEvery { repo.queryChildren(changchun) } returns listOf(homonym)
        coEvery { repo.queryChildren(homonym) } returns emptyList()

        viewModel.loadInitial("中国", "朝阳区", 42L)
        advanceUntilIdle()

        assertThat(viewModel.state.value.path).containsExactly(china, jilin, changchun, homonym).inOrder()
        assertThat(viewModel.state.value.selectedRegion).isEqualTo("朝阳区")
        coVerify(exactly = 0) { repo.findSavedPath(any(), any()) }
    }

    @Test
    fun overseasSelectionUsesReadablePlaceNamesWithoutSavingProviderCodes() = runTest(dispatcher) {
        val overseas = GaodeService.Overseas
        val japan = GaodeDistrict("Japan", "392000000", "country", overseas)
        val tokyo = GaodeDistrict("Tokyo", "392010000", "province", overseas)
        val machida = GaodeDistrict("Machida City", "392010300", "city", overseas)
        coEvery { repo.queryCountry("日本") } returns GaodeQueryResult(japan, listOf(tokyo))
        coEvery { repo.queryChildren(tokyo) } returns listOf(machida)
        coEvery { repo.queryChildren(machida) } returns emptyList()

        viewModel.loadInitial("日本", "原有地区", 42L, listOf(japan.pathKey, tokyo.pathKey))
        advanceUntilIdle()
        assertThat(viewModel.state.value.selectedRegion).isNull()
        coVerify(exactly = 0) { fields.getContactRegionPath(any()) }
        coVerify(exactly = 0) { repo.findSavedPath(any(), any()) }
        viewModel.pickChild(tokyo)
        advanceUntilIdle()
        viewModel.pickChild(machida)
        advanceUntilIdle()

        assertThat(viewModel.state.value.selectedRegion).isEqualTo("Tokyo · Machida City")
        assertThat(viewModel.state.value.selectedDomesticPath).isEmpty()
    }

    @Test
    fun childFailureDisablesConfirmation_andRetryLoadsThatSameChild() = runTest(dispatcher) {
        coEvery { repo.queryChildren(beijing) } returns listOf(chaoyang)
        coEvery { repo.queryChildren(chaoyang) } throws GaodeException("网络错误") andThen emptyList()
        viewModel.loadInitial("中国")
        advanceUntilIdle()
        viewModel.pickChild(beijing)
        advanceUntilIdle()
        viewModel.pickChild(chaoyang)
        assertThat(viewModel.state.value.selectedRegion).isNull()
        advanceUntilIdle()
        assertThat(viewModel.state.value.errorMsg).isEqualTo("网络错误")
        assertThat(viewModel.state.value.path).containsExactly(china, beijing).inOrder()
        assertThat(viewModel.state.value.selectedRegion).isNull()

        viewModel.retry()
        advanceUntilIdle()
        assertThat(viewModel.state.value.selectedRegion).isEqualTo("朝阳区")
        coVerify(exactly = 2) { repo.queryChildren(chaoyang) }
    }

    @Test
    fun selectingCurrentBreadcrumbAfterChildFailureRestoresItsList() = runTest(dispatcher) {
        coEvery { repo.queryChildren(beijing) } throws GaodeException("网络错误")
        viewModel.loadInitial("中国")
        advanceUntilIdle()
        viewModel.pickChild(beijing)
        advanceUntilIdle()
        assertThat(viewModel.state.value.errorMsg).isNotNull()

        viewModel.goBackTo(0)

        assertThat(viewModel.state.value.errorMsg).isNull()
        assertThat(viewModel.state.value.children).containsExactly(beijing, jilin)
        coVerify(exactly = 1) { repo.queryCountry("中国") }
    }

    @Test
    fun rootFailureCanBeRetried() = runTest(dispatcher) {
        coEvery { repo.queryCountry("中国") } throws GaodeException("网络错误") andThen
            GaodeQueryResult(china, listOf(beijing))
        viewModel.loadInitial("中国")
        advanceUntilIdle()
        assertThat(viewModel.state.value.errorMsg).isEqualTo("网络错误")

        viewModel.retry()
        advanceUntilIdle()
        assertThat(viewModel.state.value.errorMsg).isNull()
        assertThat(viewModel.state.value.children).containsExactly(beijing)
    }

    @Test
    fun responseFromClosedPickerCannotReplaceNewCountry() = runTest(dispatcher) {
        val oldRequestStarted = CompletableDeferred<Unit>()
        val oldResponse = CompletableDeferred<GaodeQueryResult>()
        coEvery { repo.queryCountry("中国") } coAnswers {
            oldRequestStarted.complete(Unit)
            withContext(NonCancellable) { oldResponse.await() }
        }
        val japan = GaodeDistrict("日本", "392000000", "country", GaodeService.Overseas)
        val tokyo = GaodeDistrict("东京都", "392010000", "province", GaodeService.Overseas)
        coEvery { repo.queryCountry("日本") } returns GaodeQueryResult(japan, listOf(tokyo))

        viewModel.loadInitial("中国")
        runCurrent()
        assertThat(oldRequestStarted.isCompleted).isTrue()
        viewModel.reset()
        viewModel.loadInitial("日本")
        advanceUntilIdle()
        oldResponse.complete(GaodeQueryResult(china, listOf(beijing)))
        advanceUntilIdle()

        assertThat(viewModel.state.value.path).containsExactly(japan)
        assertThat(viewModel.state.value.children).containsExactly(tokyo)
        assertThat(viewModel.state.value.loading).isFalse()
    }
}
