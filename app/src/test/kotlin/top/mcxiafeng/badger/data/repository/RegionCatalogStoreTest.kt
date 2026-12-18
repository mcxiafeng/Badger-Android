package top.mcxiafeng.badger.data.repository

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** 高德区划的本机缓存：保存国内 Key 后取回的数据留在本机，之后的选择不再联网。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RegionCatalogStoreTest {
    private val config = mockk<GaodeConfig>()
    private val repo = mockk<GaodeRegionRepository>()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        coEvery { config.getApiKey(any()) } returns ""
    }

    @Test
    fun syncingStoresTheWholeTreeSoBrowsingNeverNeedsTheNetwork() = runTest {
        coEvery { config.getApiKey(GaodeService.Domestic) } returns "domestic-key"
        coEvery { repo.fetchDomesticTree(ChinaRegionRoots.mainland, 3) } returns tree()
        val store = newStore()

        assertThat(store.syncDomestic()).isEqualTo(2)

        assertThat(store.state.value.domesticReady).isTrue()
        val root = store.domesticStartNode("中国")!!
        val rows = store.rows(root)
        assertThat(rows.map { it.node.name }).containsExactly("北京市", "吉林省").inOrder()
        assertThat(rows.map { it.hasChildren }).containsExactly(true, true).inOrder()
        val beijing = rows.first().node
        val districts = store.rows(beijing)
        assertThat(districts.map { it.node.name }).containsExactly("朝阳区", "东城区").inOrder()
        // 区县是最后一级，街道不再出现。
        assertThat(districts.map { it.hasChildren }).containsExactly(false, false)
        coVerify(exactly = 0) { repo.fetchBranches(any()) }
    }

    @Test
    fun childrenAreFetchedOnDemandOnceAndThenServedFromTheCache() = runTest {
        coEvery { config.getApiKey(GaodeService.Domestic) } returns "domestic-key"
        coEvery { repo.fetchDomesticTree(ChinaRegionRoots.mainland, 3) } returns RegionBranch(ChinaRegionRoots.mainland, emptyList())
        val beijing = RegionNode(GaodeService.Domestic, "110000", "北京市", "province")
        val chaoyang = RegionNode(GaodeService.Domestic, "110105", "朝阳区", "district")
        coEvery { repo.fetchBranches(beijing) } returns listOf(RegionBranch(chaoyang, emptyList()))
        val store = newStore()
        store.syncDomestic()

        assertThat(store.rows(beijing).single().node.name).isEqualTo("朝阳区")
        assertThat(store.rows(beijing).single().hasChildren).isFalse()
        // 第二次读取不再联网。
        assertThat(store.rows(beijing).single().node.name).isEqualTo("朝阳区")
        coVerify(exactly = 1) { repo.fetchBranches(beijing) }
    }

    @Test
    fun aTooLargeTreeFallsBackToProvincesWhileKeyErrorsDoNotRetry() = runTest {
        val provinces = RegionBranch(ChinaRegionRoots.mainland, listOf(RegionBranch(node("110000", "北京市", "province"), null)))
        coEvery { repo.fetchDomesticTree(ChinaRegionRoots.mainland, 3) } throws GaodeException("too large", smallerRetryMayHelp = true)
        coEvery { repo.fetchDomesticTree(ChinaRegionRoots.mainland, 1) } returns provinces
        var store = newStore()

        assertThat(store.syncDomestic()).isEqualTo(1)
        // 只取到省一级时，省的下级要等用户选择时再获取。
        assertThat(store.rows(ChinaRegionRoots.mainland).single().hasChildren).isNull()

        coEvery { repo.fetchDomesticTree(ChinaRegionRoots.mainland, 3) } throws GaodeException("bad key")
        store = newStore()
        assertThat(failureOf { store.syncDomestic() }.message).isEqualTo("bad key")
        coVerify(exactly = 1) { repo.fetchDomesticTree(ChinaRegionRoots.mainland, 1) }
    }

    @Test
    fun searchCrossesEveryLoadedLevelAndPutsExactNamesFirst() = runTest {
        coEvery { repo.fetchDomesticTree(ChinaRegionRoots.mainland, 3) } returns tree()
        val store = newStore().also { it.syncDomestic() }

        val results = store.search(ChinaRegionRoots.mainland, "朝阳区")

        // 北京市朝阳区与长春市朝阳区同名，路径把它们区分开。
        assertThat(results.map { path -> path.joinToString("/") { it.name } })
            .containsExactly("北京市/朝阳区", "吉林省/长春市/朝阳区").inOrder()
        assertThat(store.search(ChinaRegionRoots.mainland, "不存在的地名")).isEmpty()
        assertThat(store.search(ChinaRegionRoots.mainland, "   ")).isEmpty()
    }

    @Test
    fun clearingTheDomesticKeyDropsTheCachedTree() = runTest {
        coEvery { config.getApiKey(GaodeService.Domestic) } returns "domestic-key"
        coEvery { repo.fetchDomesticTree(ChinaRegionRoots.mainland, 3) } returns tree()
        val store = newStore().also { it.syncDomestic() }
        coEvery { config.getApiKey(GaodeService.Domestic) } returns ""

        store.onKeyChanged(GaodeService.Domestic)

        assertThat(store.state.value.domesticReady).isFalse()
        assertThat(store.state.value.domesticKeyConfigured).isFalse()
        // 清掉缓存后，查找不会再命中任何区划。
        assertThat(store.search(ChinaRegionRoots.mainland, "北京")).isEmpty()
    }

    @Test
    fun aDamagedCacheFileIsDiscardedInsteadOfCrashing() = runTest {
        cacheFile().writeText("{\"version\":1,\"children\":[{\"parent\":{\"adcode\":null}}]}")
        var store = newStore()
        assertThat(store.state.value.domesticReady).isFalse()
        assertThat(store.search(ChinaRegionRoots.mainland, "北京")).isEmpty()

        cacheFile().writeText("not json at all")
        store = newStore()
        // 缓存在第一次使用时才读取。
        assertThat(store.search(ChinaRegionRoots.mainland, "北京")).isEmpty()
        assertThat(store.state.value.domesticReady).isFalse()

        cacheFile().writeText("{\"version\":99}")
        store = newStore()
        assertThat(store.search(ChinaRegionRoots.mainland, "北京")).isEmpty()
        assertThat(store.state.value.domesticReady).isFalse()
        assertThat(cacheFile().exists()).isFalse()
    }

    @Test
    fun theCacheOutlivesTheStoreThatWroteIt() = runTest {
        coEvery { config.getApiKey(GaodeService.Domestic) } returns "domestic-key"
        coEvery { repo.fetchDomesticTree(ChinaRegionRoots.mainland, 3) } returns tree()
        newStore().syncDomestic()

        val reopened = newStore()

        assertThat(reopened.rows(ChinaRegionRoots.mainland).map { it.node.name }).containsExactly("北京市", "吉林省").inOrder()
        assertThat(reopened.state.value.domesticReady).isTrue()
        assertThat(reopened.domesticStartNode("中国香港")?.name).isEqualTo("中国香港")
        coVerify(exactly = 1) { repo.fetchDomesticTree(any(), any()) }
    }

    @Test
    fun anOverseasCountryIsLookedUpOnceAndRemembered() = runTest {
        val japan = RegionNode(GaodeService.Overseas, "392000000", "日本", "1")
        val tokyo = RegionNode(GaodeService.Overseas, "392010000", "东京都", "2")
        coEvery { repo.findOverseasCountry(listOf("日本", "Japan")) } returns RegionBranch(japan, listOf(RegionBranch(tokyo, null)))
        val store = newStore()

        assertThat(store.overseasCountry("日本", listOf("Japan"))).isEqualTo(japan)
        assertThat(store.overseasCountry("日本", listOf("Japan"))).isEqualTo(japan)
        // 查找国家时带回的第一级已经在本机，进入它不需要再请求。
        assertThat(store.rows(japan).map { it.node.name }).containsExactly("东京都")
        coVerify(exactly = 1) { repo.findOverseasCountry(any()) }
        coVerify(exactly = 0) { repo.fetchBranches(any()) }
        // 海外的国家节点不会与中国的根节点混淆。
        assertThat(store.domesticStartNode("日本")).isNull()
    }

    @Test
    fun automaticSyncOnlyRunsWhenACacheIsMissingOrOutdatedAndAKeyIsSet() = runTest {
        coEvery { config.getApiKey(GaodeService.Domestic) } returns ""
        coEvery { repo.fetchDomesticTree(ChinaRegionRoots.mainland, 3) } returns tree()
        var store = newStore()
        store.ensureDomestic()
        coVerify(exactly = 0) { repo.fetchDomesticTree(any(), any()) }

        coEvery { config.getApiKey(GaodeService.Domestic) } returns "domestic-key"
        store.onKeyChanged(GaodeService.Domestic)
        store.ensureDomestic()
        store.ensureDomestic()
        coVerify(exactly = 1) { repo.fetchDomesticTree(any(), any()) }
    }

    @Test
    fun oneRequestBringsTwoLevelsSoGoingDeeperDoesNotAskAgain() = runTest {
        val shenzhen = node("440300", "深圳市", "city")
        val nanshan = node("440305", "南山区", "district")
        val guangdong = node("440000", "广东省", "province")
        coEvery { repo.fetchBranches(guangdong) } returns listOf(RegionBranch(shenzhen, listOf(RegionBranch(nanshan, emptyList()))))
        val store = newStore()

        assertThat(store.rows(guangdong).single().node.name).isEqualTo("深圳市")
        assertThat(store.rows(shenzhen).single().node.name).isEqualTo("南山区")
        assertThat(store.rows(nanshan)).isEmpty()
        coVerify(exactly = 1) { repo.fetchBranches(any()) }
    }

    @Test
    fun concurrentRequestsForTheSameRegionAreMergedIntoOne() = runTest {
        val beijing = node("110000", "北京市", "province")
        coEvery { repo.fetchBranches(beijing) } coAnswers {
            delay(50)
            listOf(RegionBranch(node("110105", "朝阳区", "district"), emptyList()))
        }
        val store = newStore()

        val results = coroutineScope { (1..3).map { async(Dispatchers.Default) { store.rows(beijing) } }.awaitAll() }

        assertThat(results.flatten().map { it.node.name }).containsExactly("朝阳区", "朝阳区", "朝阳区")
        coVerify(exactly = 1) { repo.fetchBranches(any()) }
    }

    @Test
    fun aFailedRequestIsNotRepeatedWithinTheBackoffWindow() = runTest {
        val beijing = node("110000", "北京市", "province")
        coEvery { repo.fetchBranches(beijing) } throws GaodeException("高德国内查询已达到服务限额，请稍后重试或手动填写地区")
        val store = newStore()

        val first = failureOf { store.rows(beijing) }
        val second = failureOf { store.rows(beijing) }

        // 第二次直接得到同一个提示，没有再打高德。
        assertThat(second).isSameInstanceAs(first)
        coVerify(exactly = 1) { repo.fetchBranches(any()) }
    }

    @Test
    fun aCountryGaodeDoesNotKnowIsNotLookedUpAgainRightAway() = runTest {
        coEvery { repo.findOverseasCountry(any()) } returns null
        val store = newStore()

        assertThat(store.overseasCountry("亚特兰蒂斯", emptyList())).isNull()
        assertThat(store.overseasCountry("亚特兰蒂斯", emptyList())).isNull()
        coVerify(exactly = 1) { repo.findOverseasCountry(any()) }
    }

    private fun newStore() = RegionCatalogStore(context, config, repo)

    private fun cacheFile() = File(context.noBackupFilesDir, "region_catalog.json")

    private suspend fun failureOf(block: suspend () -> Unit): Throwable =
        checkNotNull(runCatching { block() }.exceptionOrNull()) { "应抛出异常" }

    private fun node(adcode: String, name: String, level: String) = RegionNode(GaodeService.Domestic, adcode, name, level)

    private fun tree(): RegionBranch {
        val chaoyang = RegionBranch(node("110105", "朝阳区", "district"), emptyList())
        val dongcheng = RegionBranch(node("110101", "东城区", "district"), emptyList())
        val beijing = RegionBranch(node("110000", "北京市", "province"), listOf(chaoyang, dongcheng))
        val changchun = RegionBranch(node("220100", "长春市", "city"), listOf(RegionBranch(node("220104", "朝阳区", "district"), emptyList())))
        val jilin = RegionBranch(node("220000", "吉林省", "province"), listOf(changchun))
        return RegionBranch(ChinaRegionRoots.mainland, listOf(beijing, jilin))
    }
}
