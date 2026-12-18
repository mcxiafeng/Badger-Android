package top.mcxiafeng.badger.pages.person.contact

import android.app.Application
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.repository.GaodeException
import top.mcxiafeng.badger.data.repository.GaodeService
import top.mcxiafeng.badger.data.repository.RegionCatalogStore
import top.mcxiafeng.badger.data.repository.RegionNode
import top.mcxiafeng.badger.data.repository.RegionRow

/** 按行政区划逐级选择：定位、下钻、返回、搜索，以及写回联系人的地区文字。 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RegionPickerViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val catalog = mockk<RegionCatalogStore>()
    private lateinit var viewModel: RegionPickerViewModel

    private val china = node("100000", "中国", "country")
    private val beijing = node("110000", "北京市", "province")
    private val jilin = node("220000", "吉林省", "province")
    private val chaoyang = node("110105", "朝阳区", "district")

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        coEvery { catalog.domesticStartNode("中国") } returns china
        coEvery { catalog.rows(china) } returns listOf(RegionRow(beijing, true), RegionRow(jilin, true))
        coEvery { catalog.rows(beijing) } returns listOf(RegionRow(chaoyang, false))
        coEvery { catalog.rows(chaoyang) } returns emptyList()
        coEvery { catalog.search(china, "朝阳区") } returns listOf(listOf(beijing, chaoyang))
        viewModel = RegionPickerViewModel(catalog)
    }

    @After
    fun tearDown() {
        viewModel.reset()
        Dispatchers.resetMain()
    }

    @Test
    fun opensAtTheCountryWithoutSelectingAnything() = runTest(dispatcher) {
        viewModel.load("中国", currentRegion = null, verifiedPath = emptyList())
        advanceUntilIdle()

        val state = viewModel.state.value
        assertThat(state.loading).isFalse()
        assertThat(state.path).containsExactly(china).inOrder()
        assertThat(state.rows.map { it.node }).containsExactly(beijing, jilin).inOrder()
        // 国家本身不是地区：没有选到国家之下的一级时，没有可提交的内容。
        assertThat(state.selection).isNull()
    }

    @Test
    fun pickingARowMovesIntoItAndMakesItTheSelection() = runTest(dispatcher) {
        viewModel.load("中国", currentRegion = null, verifiedPath = emptyList())
        advanceUntilIdle()

        viewModel.pick(RegionRow(beijing, true))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertThat(state.path).containsExactly(china, beijing).inOrder()
        assertThat(state.rows.map { it.node }).containsExactly(chaoyang)
        // 国内地区只保存最末一级的名称，路径从国家根节点开始。
        assertThat(state.selection).isEqualTo(RegionSelection("北京市", listOf("100000:中国", "110000:北京市")))
    }

    @Test
    fun returningToAnEarlierLevelClearsTheDeeperSelection() = runTest(dispatcher) {
        viewModel.load("中国", currentRegion = null, verifiedPath = emptyList())
        advanceUntilIdle()
        viewModel.pick(RegionRow(beijing, true))
        advanceUntilIdle()

        // 最后一级就是当前位置，点了不做处理。
        viewModel.backTo(1)
        assertThat(viewModel.state.value.path).containsExactly(china, beijing).inOrder()
        viewModel.backTo(0)
        advanceUntilIdle()

        assertThat(viewModel.state.value.path).containsExactly(china)
        assertThat(viewModel.state.value.rows.map { it.node }).containsExactly(beijing, jilin).inOrder()
        assertThat(viewModel.state.value.selection).isNull()
    }

    @Test
    fun aSavedPathIsRestoredByItsCodesWithoutSearching() = runTest(dispatcher) {
        viewModel.load("中国", currentRegion = "朝阳区", verifiedPath = listOf("100000:中国", "110000:北京市", "110105:朝阳区"))
        advanceUntilIdle()

        assertThat(viewModel.state.value.path).containsExactly(china, beijing, chaoyang).inOrder()
        assertThat(viewModel.state.value.selection?.name).isEqualTo("朝阳区")
        coVerify(exactly = 0) { catalog.search(any(), any()) }
    }

    @Test
    fun withoutASavedPathTheSavedRegionNameLocatesAUniqueDistrict() = runTest(dispatcher) {
        // 已保存路径的中途有一级对不上时，退回按地区名称查找。
        viewModel.load("中国", currentRegion = "朝阳区", verifiedPath = listOf("100000:中国", "999999:已撤销的省", "110105:朝阳区"))
        advanceUntilIdle()

        assertThat(viewModel.state.value.path).containsExactly(china, beijing, chaoyang).inOrder()
    }

    @Test
    fun aSearchResultOpensItsOwnLevelSoTheUserCanGoDeeper() = runTest(dispatcher) {
        val shenzhen = node("440300", "深圳市", "city")
        val nanshan = node("440305", "南山区", "district")
        coEvery { catalog.search(china, "南山") } returns listOf(listOf(shenzhen, nanshan))
        coEvery { catalog.rows(shenzhen) } returns listOf(RegionRow(nanshan, false))
        coEvery { catalog.rows(nanshan) } returns emptyList()
        viewModel.load("中国", currentRegion = null, verifiedPath = emptyList())
        advanceUntilIdle()

        viewModel.search("南山")
        advanceUntilIdle()
        assertThat(viewModel.state.value.results.single().map { it.name }).containsExactly("深圳市", "南山区").inOrder()

        viewModel.pickResult(listOf(shenzhen, nanshan))
        advanceUntilIdle()

        assertThat(viewModel.state.value.query).isEmpty()
        assertThat(viewModel.state.value.path).containsExactly(china, shenzhen, nanshan).inOrder()
        assertThat(viewModel.state.value.selection?.name).isEqualTo("南山区")
        assertThat(viewModel.state.value.rows).isEmpty()
    }

    @Test
    fun anOverseasSelectionKeepsEveryLevelBelowTheCountryInTheRegionText() = runTest(dispatcher) {
        val japan = RegionNode(GaodeService.Overseas, "392000000", "日本", "1")
        val tokyo = RegionNode(GaodeService.Overseas, "392010000", "东京都", "level2")
        val machida = RegionNode(GaodeService.Overseas, "392010300", "町田市", "level3")
        coEvery { catalog.domesticStartNode("日本") } returns null
        coEvery { catalog.overseasCountry("日本", listOf("Japan")) } returns japan
        coEvery { catalog.rows(japan) } returns listOf(RegionRow(tokyo, true))
        coEvery { catalog.rows(tokyo) } returns listOf(RegionRow(machida, false))
        coEvery { catalog.rows(machida) } returns emptyList()

        viewModel.load("日本", currentRegion = null, verifiedPath = emptyList())
        advanceUntilIdle()
        viewModel.pick(RegionRow(tokyo, true))
        advanceUntilIdle()
        assertThat(viewModel.state.value.selection?.name).isEqualTo("东京都")
        viewModel.pick(RegionRow(machida, false))
        advanceUntilIdle()

        // 海外地区文字带上国家之下的每一级，用「 · 」连接；海外不保存路径。
        assertThat(viewModel.state.value.selection).isEqualTo(RegionSelection("东京都 · 町田市", emptyList()))
    }

    @Test
    fun aFailedLoadShowsTheMessageAndRetryRecovers() = runTest(dispatcher) {
        coEvery { catalog.rows(china) } throws GaodeException("无法连接高德国内服务") andThen
            listOf(RegionRow(beijing, true), RegionRow(jilin, true))
        viewModel.load("中国", currentRegion = null, verifiedPath = emptyList())
        advanceUntilIdle()

        assertThat(viewModel.state.value.errorMsg).isEqualTo("无法连接高德国内服务")
        assertThat(viewModel.state.value.loading).isFalse()
        assertThat(viewModel.state.value.selection).isNull()

        viewModel.retry()
        advanceUntilIdle()

        assertThat(viewModel.state.value.errorMsg).isNull()
        assertThat(viewModel.state.value.rows).hasSize(2)
    }

    @Test
    fun aCountryThatGaodeDoesNotKnowEndsWithAManualFallbackMessage() = runTest(dispatcher) {
        coEvery { catalog.domesticStartNode("自由填写的地方") } returns null
        coEvery { catalog.overseasCountry("自由填写的地方", emptyList()) } returns null

        viewModel.load("自由填写的地方", currentRegion = null, verifiedPath = emptyList())
        advanceUntilIdle()

        assertThat(viewModel.state.value.path).isEmpty()
        assertThat(viewModel.state.value.errorMsg).contains("没有找到「自由填写的地方」的行政区划")
    }

    @Test
    fun afterAChildFailsToLoadTheCurrentLevelCanBeRestoredFromThePath() = runTest(dispatcher) {
        coEvery { catalog.rows(chaoyang) } throws GaodeException("无法连接高德国内服务")
        viewModel.load("中国", currentRegion = null, verifiedPath = emptyList())
        advanceUntilIdle()
        viewModel.pick(RegionRow(beijing, true))
        advanceUntilIdle()
        viewModel.pick(RegionRow(chaoyang, false))
        advanceUntilIdle()

        // 失败后停在下钻前的那一级：不能提交，但这一级的列表还在。
        assertThat(viewModel.state.value.errorMsg).isEqualTo("无法连接高德国内服务")
        assertThat(viewModel.state.value.path).containsExactly(china, beijing).inOrder()
        assertThat(viewModel.state.value.selection).isNull()

        // 点路径里的最后一级可以收起错误提示，恢复这一级。
        viewModel.backTo(1)
        assertThat(viewModel.state.value.errorMsg).isNull()
        assertThat(viewModel.state.value.selection?.name).isEqualTo("北京市")
    }

    @Test
    fun retryAfterAChildFailureLoadsThatSameChild() = runTest(dispatcher) {
        coEvery { catalog.rows(chaoyang) } throws GaodeException("无法连接高德国内服务")
        viewModel.load("中国", currentRegion = null, verifiedPath = emptyList())
        advanceUntilIdle()
        viewModel.pick(RegionRow(beijing, true))
        advanceUntilIdle()
        viewModel.pick(RegionRow(chaoyang, false))
        advanceUntilIdle()

        coEvery { catalog.rows(chaoyang) } returns emptyList()
        viewModel.retry()
        advanceUntilIdle()

        assertThat(viewModel.state.value.errorMsg).isNull()
        assertThat(viewModel.state.value.selection?.name).isEqualTo("朝阳区")
    }

    @Test
    fun aLateResponseForAClosedCountryCannotReplaceTheNewOne() = runTest(dispatcher) {
        val japan = RegionNode(GaodeService.Overseas, "392000000", "日本", "1")
        val pending = CompletableDeferred<List<RegionRow>>()
        coEvery { catalog.rows(china) } coAnswers { pending.await() }
        coEvery { catalog.domesticStartNode("日本") } returns null
        coEvery { catalog.overseasCountry("日本", listOf("Japan")) } returns japan
        coEvery { catalog.rows(japan) } returns emptyList()

        viewModel.load("中国", currentRegion = null, verifiedPath = emptyList())
        runCurrent()
        viewModel.reset()
        viewModel.load("日本", currentRegion = null, verifiedPath = emptyList())
        advanceUntilIdle()
        pending.complete(listOf(RegionRow(beijing, true)))
        advanceUntilIdle()

        assertThat(viewModel.state.value.path).containsExactly(japan)
        assertThat(viewModel.state.value.loading).isFalse()
    }

    @Test
    fun aSearchTypedWhileTheCountryIsStillLoadingRunsOnceTheRootIsKnown() = runTest(dispatcher) {
        val pending = CompletableDeferred<List<RegionRow>>()
        coEvery { catalog.rows(china) } coAnswers { pending.await() }
        viewModel.load("中国", currentRegion = null, verifiedPath = emptyList())
        runCurrent()

        viewModel.search("朝阳区")
        runCurrent()
        assertThat(viewModel.state.value.results).isEmpty()
        pending.complete(listOf(RegionRow(beijing, true), RegionRow(jilin, true)))
        advanceUntilIdle()

        assertThat(viewModel.state.value.results.single().map { it.name }).containsExactly("北京市", "朝阳区").inOrder()
    }

    private fun node(adcode: String, name: String, level: String) = RegionNode(GaodeService.Domestic, adcode, name, level)
}
