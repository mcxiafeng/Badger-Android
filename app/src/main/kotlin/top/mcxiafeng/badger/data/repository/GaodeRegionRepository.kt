package top.mcxiafeng.badger.data.repository

import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import top.mcxiafeng.badger.utils.CountryCatalog
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 国内街道没有独立 adcode，使用父区县的编码。 */
data class GaodeDistrict(
    val name: String,
    val adcode: String,
    val level: String,
    val service: GaodeService = GaodeService.Domestic,
) {
    internal val pathKey: String get() = "$adcode:$name"
}

data class GaodeQueryResult(val top: GaodeDistrict?, val children: List<GaodeDistrict>)

@Singleton
class GaodeRegionRepository @Inject constructor(
    private val config: GaodeConfig,
    client: OkHttpClient,
) {
    // Key 位于查询参数中，禁用重定向和磁盘缓存。
    private val gaodeClient = client.newBuilder()
        .cache(null)
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(QUERY_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    suspend fun queryCountry(country: String): GaodeQueryResult {
        val service = GaodeService.forCatalogCountry(country)
            ?: throw GaodeException("该国家或地区可手动填写")
        val result = when (service) {
            GaodeService.Domestic -> queryDomesticCountry(country)
            GaodeService.Overseas -> queryOverseasCountry(country)
        }
        Log.d(TAG, "已收到国家行政区划，服务=${service.name}，下级数量=${result.children.size}")
        return result
    }

    private suspend fun queryDomesticCountry(country: String): GaodeQueryResult {
        val service = GaodeService.Domestic
        val code = checkNotNull(CountryCatalog.domesticAdcode(country))
        val result = request(code, service).firstDistrict().toQueryResult(service)
        if (result.top?.adcode != code) throw GaodeException(COUNTRY_NOT_FOUND)
        return result
    }

    private suspend fun queryOverseasCountry(country: String): GaodeQueryResult {
        val locale = CountryCatalog.overseasSearchLocale(country)
        val englishName = locale?.getDisplayCountry(Locale.ENGLISH)
        val keyword = englishName?.takeIf { it.isNotBlank() } ?: country
        val acceptedNames = listOfNotNull(country, englishName, locale?.getDisplayCountry(Locale.SIMPLIFIED_CHINESE))
            .map { it.countryNameKey() }
        val service = GaodeService.Overseas
        // 文档未固定 level 的 JSON 字面值。按九位编码的层级分段和国家名称核对根节点。
        val matches = request(keyword, service).mapNotNull { element ->
            val node = element as? JsonObject ?: return@mapNotNull null
            val district = node.toDistrictOrNull(service) ?: return@mapNotNull null
            node.takeIf {
                district.adcode.globalPrefix().length == GLOBAL_COUNTRY_PREFIX_LENGTH &&
                    district.name.countryNameKey() in acceptedNames
            }
        }
        if (matches.size != 1) {
            Log.w(TAG, "海外行政区划未返回唯一的国家根节点，匹配数=${matches.size}")
            throw GaodeException(COUNTRY_NOT_FOUND)
        }
        return matches.single().toQueryResult(service)
    }

    /** 旧国内地区只有名称。拉取公开区划目录，在本机精确匹配完整路径。 */
    internal suspend fun findSavedPath(country: String, region: String): List<GaodeQueryResult> = withContext(Dispatchers.Default) {
        val code = CountryCatalog.domesticAdcode(country) ?: return@withContext emptyList()
        val service = GaodeService.Domestic
        val root = request(code, service, depth = SAVED_PATH_DEPTH).firstDistrict() ?: return@withContext emptyList()
        val result = root.toQueryResult(service)
        if (result.top?.adcode != code) throw GaodeException(COUNTRY_NOT_FOUND)
        val matches = mutableListOf<List<GaodeQueryResult>>()
        collectMatchingPaths(root, region, listOf(result), matches)
        Log.d(TAG, "旧地区路径匹配数=${matches.size}")
        matches.singleOrNull().orEmpty()
    }

    private fun collectMatchingPaths(
        node: JsonObject,
        name: String,
        path: List<GaodeQueryResult>,
        matches: MutableList<List<GaodeQueryResult>>,
    ) {
        for (child in node.districtObjects()) {
            if (child.toDistrictOrNull(GaodeService.Domestic) == null) continue
            val result = child.toQueryResult(GaodeService.Domestic)
            val next = path + result
            if (result.top?.name == name || next.drop(1).joinToString("") { it.top?.name.orEmpty() } == name) {
                matches.add(next)
            }
            if (matches.size > 1) return
            if (next.size <= SAVED_PATH_DEPTH) collectMatchingPaths(child, name, next, matches)
            if (matches.size > 1) return
        }
    }

    suspend fun queryChildren(district: GaodeDistrict): List<GaodeDistrict> {
        val service = district.service
        if (!district.adcode.isAdcodeFor(service)) throw GaodeException(FORMAT_ERROR)
        if (service == GaodeService.Domestic && district.level == STREET_LEVEL) return emptyList()
        if (service == GaodeService.Overseas && district.adcode.globalPrefix() == district.adcode) return emptyList()
        val nodes = request(district.adcode, service)
        val node = if (service == GaodeService.Domestic) nodes.firstDistrict() else nodes
            .filterIsInstance<JsonObject>()
            .singleOrNull { it.toDistrictOrNull(service)?.adcode == district.adcode }
        val result = node.toQueryResult(service)
        if (result.top?.adcode != district.adcode) {
            Log.w(TAG, "下级查询返回的区划编码与请求不符，服务=${service.name}")
            throw GaodeException("高德没有返回所选地区的区划，请重试或手动填写")
        }
        return result.children.also { Log.d(TAG, "已收到下级行政区划，服务=${service.name}，数量=${it.size}") }
    }

    private suspend fun request(keywords: String, service: GaodeService, depth: Int = NEXT_LEVEL): List<JsonElement> =
        withContext(Dispatchers.IO) {
            val key = config.getApiKey(service)
            if (key.isBlank()) throw GaodeException("请在设置中配置高德${service.label} Key，或手动填写地区")
            val endpoint = when (service) {
                GaodeService.Domestic -> DISTRICT_URL
                GaodeService.Overseas -> GLOBAL_DISTRICT_URL
            }
            // 海外接口参数表与示例中的语言参数名称不同，沿用服务端默认语言。
            val url = endpoint.toHttpUrl().newBuilder()
                .addQueryParameter("key", key)
                .addQueryParameter("keywords", keywords)
                .addQueryParameter("subdistrict", depth.toString())
                .build()
            Log.d(TAG, "开始查询行政区划，服务=${service.name}")
            try {
                gaodeClient.newCall(Request.Builder().url(url).build()).await().use { response ->
                    if (!response.isSuccessful) {
                        Log.w(TAG, "行政区划 HTTP 请求失败，服务=${service.name}，状态=${response.code}")
                        throw httpError(response.code, service)
                    }
                    parseResponse(response.body?.string().orEmpty(), service)
                }
            } catch (e: IOException) {
                ensureActive()
                // IO 异常正文、URL 和响应体都可能包含原始 Key。
                Log.w(TAG, "连接高德服务失败，服务=${service.name}，类型=${e.javaClass.simpleName}")
                throw GaodeException("无法连接高德${service.label}服务，请检查网络后重试")
            }
        }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                continuation.resume(response) { _, value, _ -> value.close() }
            }
        })
    }

    internal fun parseDistricts(body: String, service: GaodeService = GaodeService.Domestic): GaodeQueryResult =
        parseResponse(body, service).firstDistrict().toQueryResult(service)

    private fun parseResponse(body: String, service: GaodeService): List<JsonElement> {
        val root = try {
            JsonParser.parseString(body) as? JsonObject
        } catch (e: JsonParseException) {
            Log.w(TAG, "高德响应无法解析，类型=${e.javaClass.simpleName}")
            throw GaodeException(FORMAT_ERROR)
        } ?: throw GaodeException(FORMAT_ERROR)
        val status = root.get("status").readPrimitive() ?: throw GaodeException(FORMAT_ERROR)
        if (status != STATUS_SUCCESS) throw serviceError(root.get("infocode").readPrimitive(), service)
        return root.districtArray()?.toList().orEmpty()
    }

    private fun List<JsonElement>.firstDistrict(): JsonObject? {
        val first = firstOrNull() ?: return null
        return first as? JsonObject ?: throw GaodeException(FORMAT_ERROR)
    }

    private fun JsonObject.districtArray(): JsonArray? {
        val districts = get("districts") ?: return null
        if (districts.isJsonNull) return null
        return districts as? JsonArray ?: throw GaodeException(FORMAT_ERROR)
    }

    private fun JsonObject.districtObjects(): List<JsonObject> =
        districtArray()?.mapNotNull { it as? JsonObject }.orEmpty()

    private fun JsonObject?.toQueryResult(service: GaodeService): GaodeQueryResult {
        if (this == null) return GaodeQueryResult(null, emptyList())
        val top = toDistrictOrNull(service) ?: throw GaodeException(FORMAT_ERROR)
        val children = districtObjects().mapNotNull { it.toDistrictOrNull(service) }
            .filter { service == GaodeService.Domestic || it.adcode.isGlobalDescendantOf(top.adcode) }
            .distinctBy { it.pathKey }
        return GaodeQueryResult(top, children)
    }

    private fun httpError(code: Int, service: GaodeService): GaodeException = when (code) {
        HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> keyError(service)
        HTTP_TOO_MANY_REQUESTS -> limitError(service)
        else -> GaodeException("高德${service.label}服务暂时不可用，请重试或手动填写地区")
    }

    private fun serviceError(code: String?, service: GaodeService): GaodeException {
        val safeCode = code?.takeIf { it in KEY_ERRORS || it in LIMIT_ERRORS || it == KEY_PLATFORM_MISMATCH }
        Log.w(TAG, "行政区划接口返回业务错误，服务=${service.name}，infocode=${safeCode ?: "unknown"}")
        return when (safeCode) {
            KEY_PLATFORM_MISMATCH -> GaodeException("请使用高德${service.label} Web 服务类型的 Key")
            INVALID_USER_SIGNATURE -> GaodeException("高德${service.label}数字签名校验失败，请使用无需数字签名的 Web 服务 Key")
            in KEY_ERRORS -> keyError(service)
            in LIMIT_ERRORS -> limitError(service)
            else -> GaodeException("高德${service.label}查询失败，请重试或手动填写地区")
        }
    }

    private fun keyError(service: GaodeService): GaodeException = if (service == GaodeService.Overseas) {
        GaodeException("高德海外 Key 无效或未开通海外行政区划权限，请检查配置或手动填写地区")
    } else {
        GaodeException("高德 Key 无效或没有国内区划服务权限，请检查配置或手动填写地区")
    }

    private fun limitError(service: GaodeService) =
        GaodeException("高德${service.label}查询已达到服务限额，请稍后重试或手动填写地区")

    private fun JsonElement?.readPrimitive(): String? = this?.takeIf { it.isJsonPrimitive }?.asString

    private fun JsonObject.toDistrictOrNull(service: GaodeService): GaodeDistrict? {
        val name = get("name")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.trim()
            ?.takeIf { it.isNotBlank() && '\n' !in it && '\r' !in it } ?: return null
        val level = get("level").readPrimitive() ?: return null
        val adcode = get("adcode").readPrimitive()?.takeIf { it.isAdcodeFor(service) } ?: return null
        return GaodeDistrict(name, adcode, level, service)
    }

    private fun String.isAdcodeFor(service: GaodeService): Boolean = when (service) {
        GaodeService.Domestic -> DOMESTIC_ADCODE.matches(this)
        GaodeService.Overseas -> GLOBAL_ADCODE.matches(this)
    }

    private fun String.isGlobalDescendantOf(parent: String): Boolean {
        val parentPrefix = parent.globalPrefix()
        val childPrefix = globalPrefix()
        return childPrefix.length > parentPrefix.length && childPrefix.startsWith(parentPrefix)
    }

    private fun String.globalPrefix(): String = drop(GLOBAL_COUNTRY_PREFIX_LENGTH)
        .chunked(GLOBAL_SUBDIVISION_LENGTH)
        .dropLastWhile { it == EMPTY_GLOBAL_SUBDIVISION }
        .joinToString(separator = "", prefix = take(GLOBAL_COUNTRY_PREFIX_LENGTH))

    private fun String.countryNameKey(): String = filter(Char::isLetterOrDigit).lowercase(Locale.ROOT)

    companion object {
        private const val DISTRICT_URL = "https://restapi.amap.com/v3/config/district"
        // https://mapsplatform.opnavi.com/api/web-service/guide/administrative
        private const val GLOBAL_DISTRICT_URL = "https://sg-restapi.opnavi.com/v5/district/global"
        private const val GLOBAL_COUNTRY_PREFIX_LENGTH = 3
        private const val GLOBAL_SUBDIVISION_LENGTH = 2
        private const val EMPTY_GLOBAL_SUBDIVISION = "00"
        private const val NEXT_LEVEL = 1
        private const val SAVED_PATH_DEPTH = 3
        private const val INVALID_USER_SIGNATURE = "10007"
        private const val KEY_PLATFORM_MISMATCH = "10009"
        private const val STATUS_SUCCESS = "1"
        private const val STREET_LEVEL = "street"
        private const val QUERY_TIMEOUT_SECONDS = 15L
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private const val COUNTRY_NOT_FOUND = "高德没有返回该国家或地区的区划，请手动填写"
        private const val FORMAT_ERROR = "高德返回数据格式异常，请稍后重试或手动填写地区"
        private const val TAG = "GaodeRegionRepositoryTester"
        private val DOMESTIC_ADCODE = Regex("[0-9]{6}")
        private val GLOBAL_ADCODE = Regex("[0-9]{9}")
        private val KEY_ERRORS = setOf("10001", "10002", "10005", "10006", INVALID_USER_SIGNATURE, "10012", "10013", "10041", "20011", "40002")
        private val LIMIT_ERRORS = setOf("10003", "10004", "10010", "10014", "10015", "10019", "10020", "10021", "10029", "10044", "10045", "40000", "40003")
    }
}
