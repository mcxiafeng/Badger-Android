package top.mcxiafeng.badger.data.repository

import android.app.Application
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.net.SocketTimeoutException

/** 高德请求层：请求形状、服务与 Key 的隔离、响应解析，以及任何失败都不泄漏 Key。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class GaodeRegionRepositoryTest {
    private val config = mockk<GaodeConfig>()
    private val requests = mutableListOf<Request>()

    @Before
    fun setUp() {
        coEvery { config.getApiKey(GaodeService.Domestic) } returns TEST_KEY
        coEvery { config.getApiKey(GaodeService.Overseas) } returns OVERSEAS_KEY
        ShadowLog.clear()
    }

    @Test
    fun requestsAreSpacedOutSoRapidTapsCannotExceedTheRateLimit() = runTest {
        val stamps = mutableListOf<Long>()
        val repo = GaodeRegionRepository(config, client { chain ->
            val request = chain.request()
            requests.add(request)
            stamps += System.nanoTime()
            response(request, """{"status":"1","districts":[{"name":"北京市","adcode":"110000","level":"province"}]}""")
        }).also { it.minRequestIntervalMs = REQUEST_GAP_MS }
        val beijing = RegionNode(GaodeService.Domestic, "110000", "北京市", "province")

        // 连续三次进入同一个地区，请求排队发出，不会同时打到高德。
        coroutineScope { repeat(3) { async(Dispatchers.Default) { repo.fetchBranches(beijing) } } }

        assertThat(stamps).hasSize(3)
        stamps.zipWithNext().forEach { (first, second) -> assertThat(second - first).isAtLeast(REQUEST_GAP_MS * NANOS_PER_MILLIS) }
    }

    @Test
    fun domesticSnapshotAsksForTheWholeTreeAndDropsStreetsAndBrokenEntries() = runTest {
        val repo = repository { CHINA_TREE }

        val tree = repo.fetchDomesticTree(ChinaRegionRoots.mainland, 3)

        val request = requests.single()
        assertThat(request.url.host).isEqualTo("restapi.amap.com")
        assertThat(request.url.encodedPath).isEqualTo("/v3/config/district")
        assertThat(request.url.queryParameterNames).containsExactly("key", "keywords", "subdistrict", "extensions")
        assertThat(request.url.queryParameter("key")).isEqualTo(TEST_KEY)
        assertThat(request.url.queryParameter("keywords")).isEqualTo("100000")
        assertThat(request.url.queryParameter("subdistrict")).isEqualTo("3")
        assertThat(request.url.queryParameter("extensions")).isEqualTo("base")
        coVerify(exactly = 0) { config.getApiKey(GaodeService.Overseas) }

        assertThat(tree.node.name).isEqualTo("中国")
        val beijing = tree.children!!.single { it.node.name == "北京市" }
        // 空名称的条目丢弃，同一条目重复出现时只保留一次。
        assertThat(beijing.children!!.map { it.node.name }).containsExactly("朝阳区", "东城区").inOrder()
        // 区县按约定是最后一级，它下面的街道不进入结果。
        assertThat(beijing.children!![0].children).isEmpty()
        val guangdong = tree.children!!.single { it.node.name == "广东省" }
        // 下级全是街道的城市，下级为空列表：已确认没有可选的下级。
        assertThat(guangdong.children!!.single { it.node.name == "东莞市" }.children).isEmpty()
        assertThat(guangdong.children!!.single { it.node.name == "深圳市" }.children!!.map { it.node.name })
            .containsExactly("南山区")
    }

    @Test
    fun nodesBeyondTheRequestedDepthAreMarkedAsNotLoadedRatherThanChildless() = runTest {
        val repo = repository { CHINA_TREE }

        val shallow = repo.fetchDomesticTree(ChinaRegionRoots.mainland, 1)

        assertThat(shallow.children!!.map { it.node.name }).containsExactly("北京市", "广东省").inOrder()
        assertThat(shallow.children!!.map { it.children }).containsExactly(null, null)
    }

    @Test
    fun fetchingChildrenUsesTheNodeCodeAndRejectsAResponseForAnotherRegion() = runTest {
        val repo = repository { request ->
            when (request.url.queryParameter("keywords")) {
                "110000" -> """{"status":"1","districts":[{"name":"北京市","adcode":"110000","level":"province","districts":[
                    {"name":"朝阳区","adcode":"110105","level":"district"}]}]}"""
                "441900" -> """{"status":"1","districts":[{"name":"东莞市","adcode":"441900","level":"city","districts":[
                    {"name":"东城街道","adcode":"441900","level":"street"}]}]}"""
                else -> """{"status":"1","districts":[{"name":"朝阳区","adcode":"220104","level":"district"}]}"""
            }
        }
        val beijing = RegionNode(GaodeService.Domestic, "110000", "北京市", "province")
        val dongguan = RegionNode(GaodeService.Domestic, "441900", "东莞市", "city")

        val districts = repo.fetchBranches(beijing)
        assertThat(districts.map { it.node.name }).containsExactly("朝阳区")
        // 区县随响应一起被确认为最后一级。
        assertThat(districts.single().children).isEmpty()
        assertThat(repo.fetchBranches(dongguan)).isEmpty()
        assertThat(requests.map { it.url.queryParameter("keywords") }).containsExactly("110000", "441900").inOrder()
        requests.forEach { request ->
            // 一次请求带回两级，进入下一级时不必再请求。
            assertThat(request.url.queryParameter("subdistrict")).isEqualTo("2")
            assertThat(request.url.queryParameter("extensions")).isNull()
            assertThat(request.url.queryParameter("key")).isEqualTo(TEST_KEY)
        }
        val failure = failureOf { repo.fetchBranches(RegionNode(GaodeService.Domestic, "110105", "朝阳区", "district")) }
        assertThat(failure).isInstanceOf(GaodeException::class.java)
        assertThat(failure.message).contains("没有返回所选地区的区划")
    }

    @Test
    fun aRegionWhoseSavedNameDiffersFromGaodeIsMatchedByItsCode() = runTest {
        val repo = repository {
            """{"status":"1","districts":[{"name":"香港特别行政区","adcode":"810000","level":"province","districts":[""" +
                """{"name":"中西区","adcode":"810001","level":"district"}]}]}"""
        }

        // 保存的国家名是「中国香港」，高德返回的节点叫「香港特别行政区」；国内区划同步之前也能按编码取到下级。
        val children = repo.fetchBranches(ChinaRegionRoots.byName("中国香港")!!)

        assertThat(children.map { it.node.name }).containsExactly("中西区")
        assertThat(requests.single().url.queryParameter("keywords")).isEqualTo("810000")
    }

    @Test
    fun overseasLookupUsesItsOwnKeyAsksForChineseNamesAndKeepsOnlyCountries() = runTest {
        val repo = repository { request ->
            when (request.url.queryParameter("keywords")) {
                "日本" -> OVERSEAS_JAPAN
                else -> """{"status":1,"districts":[]}"""
            }
        }

        val japan = repo.findOverseasCountry(listOf("日本", "Japan"))!!

        // 文档没有固定 level 的写法，编码也可能是数字：只按编码位数判断是不是国家。
        assertThat(japan.node.adcode).isEqualTo("392000000")
        assertThat(japan.node.name).isEqualTo("日本")
        assertThat(japan.node.service).isEqualTo(GaodeService.Overseas)
        // 同一次请求带回国家之下的第一级；不在这个国家下的节点被排除。
        assertThat(japan.children?.map { it.node.name }).containsExactly("Tokyo")
        val request = requests.single()
        assertThat(request.url.host).isEqualTo("sg-restapi.opnavi.com")
        assertThat(request.url.encodedPath).isEqualTo("/v5/district/global")
        assertThat(request.url.queryParameterNames).containsExactly("key", "keywords", "subdistrict", "langCode")
        assertThat(request.url.queryParameter("key")).isEqualTo(OVERSEAS_KEY)
        assertThat(request.url.queryParameter("langCode")).isEqualTo("zh")
        assertThat(request.url.queryParameter("subdistrict")).isEqualTo("1")
        coVerify(exactly = 0) { config.getApiKey(GaodeService.Domestic) }
    }

    @Test
    fun overseasLookupFallsBackToTheEnglishNameAndAcceptsASingleCountryMatch() = runTest {
        val repo = repository { request ->
            if (request.url.queryParameter("keywords") == "Canada") OVERSEAS_CANADA else """{"status":"1","districts":[]}"""
        }

        val canada = repo.findOverseasCountry(listOf("加拿大", "Canada"))

        assertThat(canada?.node?.adcode).isEqualTo("124000000")
        assertThat(requests.map { it.url.queryParameter("keywords") }).containsExactly("加拿大", "Canada").inOrder()
    }

    @Test
    fun overseasChildrenStayUnderTheirOwnCountry() = runTest {
        val repo = repository { OVERSEAS_TOKYO }
        val tokyo = RegionNode(GaodeService.Overseas, "392010000", "Tokyo", "2")

        val children = repo.fetchBranches(tokyo)

        // 嵌在响应里但不属于东京的节点不会被当成的它的下级。
        assertThat(children.map { it.node.name }).containsExactly("Machida City")
        assertThat(requests.single().url.queryParameter("keywords")).isEqualTo("392010000")
        assertThat(requests.single().url.queryParameter("key")).isEqualTo(OVERSEAS_KEY)
    }

    @Test
    fun aMissingOverseasKeyOrDeniedPermissionNeverFallsBackToTheDomesticKey() = runTest {
        val repo = repository { """{"status":"0","infocode":"20011","info":"$OVERSEAS_KEY"}""" }
        coEvery { config.getApiKey(GaodeService.Overseas) } returns ""

        val missing = failureOf { repo.findOverseasCountry(listOf("日本")) }
        assertThat(missing).isInstanceOf(GaodeException::class.java)
        assertThat(missing.message).contains("配置高德海外 Key")
        assertThat(requests).isEmpty()

        coEvery { config.getApiKey(GaodeService.Overseas) } returns OVERSEAS_KEY
        val denied = failureOf { repo.findOverseasCountry(listOf("日本")) }
        assertThat(denied).isInstanceOf(GaodeException::class.java)
        assertThat(denied.message).contains("未开通海外行政区划权限")
        assertThat(denied.message).doesNotContain(OVERSEAS_KEY)
        coVerify(exactly = 0) { config.getApiKey(GaodeService.Domestic) }
        assertThat(ShadowLog.getLogs().joinToString { "${it.msg} ${it.throwable}" }).doesNotContain(OVERSEAS_KEY)
    }

    @Test
    fun failuresNeverExposeTheKeyAndAlwaysLeaveAMessage() = runTest {
        val timeout = repository(Interceptor { throw SocketTimeoutException(it.request().url.toString()) })
        val malformed = repository { """["$TEST_KEY"]""" }
        val httpError = repository(status = 502) { TEST_KEY }
        val providerError = repository { """{"status":"0","info":"$TEST_KEY","infocode":"10001"}""" }

        for (repo in listOf(timeout, malformed, httpError, providerError)) {
            val failure = failureOf { repo.fetchDomesticTree(ChinaRegionRoots.mainland, 3) }
            assertThat(failure).isInstanceOf(GaodeException::class.java)
            assertThat(failure.message).doesNotContain(TEST_KEY)
        }
        assertThat(ShadowLog.getLogsForTag("GaodeRegionRepositoryTester")).isNotEmpty()
        assertThat(ShadowLog.getLogs().joinToString { "${it.msg} ${it.throwable}" }).doesNotContain(TEST_KEY)
    }

    @Test
    fun onlyFailuresThatMayComeFromALargeResponseSuggestASmallerRetry() = runTest {
        val timeout = repository(Interceptor { throw SocketTimeoutException(it.request().url.toString()) })
        val keyError = repository { """{"status":"0","infocode":10001}""" }

        val tooLarge = failureOf { timeout.fetchDomesticTree(ChinaRegionRoots.mainland, 3) }
        assertThat((tooLarge as GaodeException).smallerRetryMayHelp).isTrue()
        val invalidKey = failureOf { keyError.fetchDomesticTree(ChinaRegionRoots.mainland, 3) }
        assertThat((invalidKey as GaodeException).smallerRetryMayHelp).isFalse()
        // 普通下钻请求超时后，换更小的请求没有意义。
        val single = failureOf { timeout.fetchBranches(RegionNode(GaodeService.Domestic, "110000", "北京市", "province")) }
        assertThat(single).isInstanceOf(GaodeException::class.java)
        assertThat((single as GaodeException).smallerRetryMayHelp).isFalse()
    }

    @Test
    fun providerErrorsLogOnlyKnownCodesAndExplainHowToFixTheKey() = runTest {
        val platform = repository { """{"status":"0","info":"$TEST_KEY","infocode":10009}""" }
        val signature = repository { """{"status":0,"infocode":10007,"info":"$OVERSEAS_KEY"}""" }
        val unknownCode = repository { """{"status":"0","info":"$TEST_KEY","infocode":"$TEST_KEY"}""" }

        val mismatch = failureOf { platform.fetchDomesticTree(ChinaRegionRoots.mainland, 3) }
        assertThat(mismatch).isInstanceOf(GaodeException::class.java)
        assertThat(mismatch.message).contains("Web 服务")
        val signed = failureOf { signature.findOverseasCountry(listOf("日本")) }
        assertThat(signed).isInstanceOf(GaodeException::class.java)
        assertThat(signed.message).contains("无需数字签名")
        assertThat(signed.message).doesNotContain(OVERSEAS_KEY)
        assertThat(failureOf { unknownCode.fetchDomesticTree(ChinaRegionRoots.mainland, 3) }).isInstanceOf(GaodeException::class.java)

        val logs = ShadowLog.getLogs().joinToString { "${it.msg} ${it.throwable}" }
        assertThat(logs).contains("infocode=10009")
        assertThat(logs).contains("infocode=unknown")
        assertThat(logs).doesNotContain(TEST_KEY)
        assertThat(logs).doesNotContain(OVERSEAS_KEY)
    }

    @Test
    fun brokenResponsesBecomeReadableErrorsInsteadOfLibraryExceptions() = runTest {
        val repo = repository { fixture }
        for (body in listOf("""{"status": []}""", """{"info": "OK"}""", "[]", """{"status":"1","districts":[{"name":[],"adcode":"100000","level":"country"}]}""")) {
            fixture = body
            val failure = failureOf { repo.fetchDomesticTree(ChinaRegionRoots.mainland, 3) }
            assertThat(failure).isInstanceOf(GaodeException::class.java)
            assertThat(failure.message).contains("格式异常")
        }
    }

    private suspend fun failureOf(block: suspend () -> Unit): Throwable =
        checkNotNull(runCatching { block() }.exceptionOrNull()) { "应抛出异常" }

    private var fixture: String = ""

    private fun repository(body: (Request) -> String): GaodeRegionRepository = repository(200, body)

    private fun repository(status: Int, body: (Request) -> String): GaodeRegionRepository =
        gaode(client { chain ->
            val request = chain.request()
            requests.add(request)
            response(request, body(request), status)
        })

    private fun repository(interceptor: Interceptor): GaodeRegionRepository = gaode(client { chain ->
        requests.add(chain.request())
        interceptor.intercept(chain)
    })

    private fun client(interceptor: Interceptor): OkHttpClient = OkHttpClient.Builder().addInterceptor(interceptor).build()

    /** 测试里不等待请求之间的间隔。 */
    private fun gaode(client: OkHttpClient): GaodeRegionRepository =
        GaodeRegionRepository(config, client).also { it.minRequestIntervalMs = 0L }

    private fun response(request: Request, body: String, status: Int = 200): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(status)
        .message("Fixture response")
        .body(body.toResponseBody())
        .build()

    private companion object {
        const val TEST_KEY = "synthetic-key-for-redaction-test"
        const val OVERSEAS_KEY = "synthetic-overseas-key"
        const val REQUEST_GAP_MS = 200L
        const val NANOS_PER_MILLIS = 1_000_000L

        val CHINA_TREE = """
            {"status":"1","info":"OK","infocode":"10000","districts":[{"citycode":[],"adcode":"100000","name":"中国","center":"116.4,39.9","level":"country","districts":[
              {"adcode":"110000","name":"北京市","level":"province","districts":[
                {"adcode":"110105","name":"朝阳区","level":"district","districts":[{"adcode":"110105","name":"六里屯街道","level":"street"}]},
                {"adcode":"110101","name":"东城区","level":"district","districts":[]},
                {"adcode":"110101","name":"东城区","level":"district","districts":[]},
                {"adcode":"110102","name":"","level":"district"}
              ]},
              {"adcode":"440000","name":"广东省","level":"province","districts":[
                {"adcode":"441900","name":"东莞市","level":"city","districts":[
                  {"adcode":"441900","name":"东城街道","level":"street"},{"adcode":"441900","name":"南城街道","level":"street"}]},
                {"adcode":"440300","name":"深圳市","level":"city","districts":[{"adcode":"440305","name":"南山区","level":"district","districts":[]}]}
              ]}
            ]}]}
        """.trimIndent()

        val OVERSEAS_JAPAN = """
            {"status":1,"districts":[
              {"name":"Japan","adcode":"392010000","level":2,"districts":[{"name":"Shinjuku","adcode":"392010300","level":3}]},
              {"name":"日本","adcode":392000000,"level":"1","districts":[
                {"name":"Tokyo","adcode":"392010000","level":2},
                {"name":"Ontario","adcode":"124010000","level":2}
              ]},
              {"name":"Canada","adcode":"124000000","level":1}
            ]}
        """.trimIndent()

        const val OVERSEAS_CANADA = """{"status":"1","districts":[{"name":"Canada","adcode":"124000000","level":1}]}"""

        val OVERSEAS_TOKYO = """
            {"status":"1","districts":[
              {"name":"Tokyo","adcode":"392020000","level":"level2"},
              {"name":"Tokyo","adcode":"392010000","level":"level2","districts":[
                {"name":"Machida City","adcode":"392010300","level":"level3"},
                {"name":"Wrong prefecture","adcode":"392020300","level":"level3"}
              ]}
            ]}
        """.trimIndent()
    }
}
