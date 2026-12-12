package top.mcxiafeng.badger.data.repository

import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import dagger.hilt.android.scopes.ViewModelScoped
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
import java.io.IOException
import java.net.HttpURLConnection
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@ViewModelScoped
class GaodeRegionRepository @Inject constructor(
    private val config: GaodeConfig,
    client: OkHttpClient,
) {
    // 高德要求 Key 位于查询参数中。响应不落盘，拒绝跨地址转发和自动重试。
    private val gaodeClient = client.newBuilder()
        .cache(null)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(QUERY_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    suspend fun queryCountry(country: String): GaodeQueryResult = withContext(Dispatchers.Default) {
        val query = GaodeCountryQuery.fromCatalog(country) ?: throw GaodeException("该国家或地区可手动填写")
        val root = queryRoot(query, NEXT_LEVEL) ?: throw GaodeException(COUNTRY_NOT_FOUND)
        root.toQueryResult(query.service).also {
            Log.d(TAG, "已收到国家行政区划，服务=${query.service.name}，下级数量=${it.children.size}")
        }
    }

    /** 走实际业务查询。只有匹配到目标国家且返回可用的下一层区划，才能确认该服务可用。 */
    internal suspend fun verifyService(service: GaodeService): Int {
        val result = queryCountry(service.testCountry)
        val count = result.children.count { it.service == service && it.level == PROVINCE_LEVEL }
        if (result.top?.service != service || result.top.level != COUNTRY_LEVEL || count == 0) {
            Log.w(TAG, "服务检验未取得有效的下级区划，服务=${service.name}")
            throw GaodeException("未查到${service.testCountry}的下级区划，暂时无法验证，请稍后重试")
        }
        Log.d(TAG, "行政区划查询验证通过，服务=${service.name}，数量=$count")
        return count
    }

    private suspend fun queryRoot(query: GaodeCountryQuery, depth: Int): JsonObject? {
        val roots = request(query.service, query.keyword, depth)
        if (roots.isEmpty()) return null
        return roots.singleOrNull { node ->
            node.toDistrictOrNull(query.service)?.let(query.matches) == true
        } ?: throw GaodeException(COUNTRY_NOT_FOUND)
    }

    /** 旧地区只有名称。拉取公开区划目录，在本机精确匹配完整路径。 */
    internal suspend fun findSavedPath(country: String, region: String): List<GaodeQueryResult> =
        withContext(Dispatchers.Default) {
            if (region.isBlank()) return@withContext emptyList()
            val query = GaodeCountryQuery.fromCatalog(country) ?: return@withContext emptyList()
            val root = queryRoot(query, SAVED_PATH_DEPTH) ?: return@withContext emptyList()
            val matches = mutableListOf<List<GaodeQueryResult>>()
            collectMatchingPaths(root, region, listOf(root.toQueryResult(query.service)), matches)
            Log.d(TAG, "旧地区路径匹配数=${matches.size}，服务=${query.service.name}")
            matches.singleOrNull().orEmpty()
        }

    private fun collectMatchingPaths(
        node: JsonObject,
        name: String,
        path: List<GaodeQueryResult>,
        matches: MutableList<List<GaodeQueryResult>>,
    ) {
        val parent = path.last().top ?: return
        for (child in node.districtObjects()) {
            val district = child.toDistrictOrNull(parent.service)?.takeIf(parent::accepts) ?: continue
            val next = path + child.toQueryResult(parent.service)
            if (district.name == name || next.drop(1).joinToString("") { it.top?.name.orEmpty() } == name) {
                matches.add(next)
            }
            if (matches.size > 1) return
            if (next.size <= SAVED_PATH_DEPTH) collectMatchingPaths(child, name, next, matches)
            if (matches.size > 1) return
        }
    }

    suspend fun queryChildren(district: GaodeDistrict): List<GaodeDistrict> {
        val service = district.service
        if (!service.acceptsCode(district.adcode)) throw GaodeException(FORMAT_ERROR)
        if (district.isLeaf) return emptyList()
        val node = request(service, district.adcode, NEXT_LEVEL).singleOrNull {
            it.toDistrictOrNull(service)?.adcode == district.adcode
        } ?: throw GaodeException("高德没有返回所选地区的区划，请重试或手动填写")
        return node.toQueryResult(service).children.also {
            Log.d(TAG, "已收到下级行政区划，服务=${service.name}，数量=${it.size}")
        }
    }

    private suspend fun request(service: GaodeService, keyword: String, depth: Int): List<JsonObject> =
        withContext(Dispatchers.IO) {
            val key = config.getApiKey(service)
            if (key.isBlank()) {
                Log.d(TAG, "缺少对应服务凭据，跳过查询，服务=${service.name}")
                throw GaodeException("请在设置中配置高德${service.label} Key，或手动填写地区")
            }
            val url = service.endpoint.toHttpUrl().newBuilder()
                .addQueryParameter("key", key)
                .addQueryParameter("keywords", keyword)
                .addQueryParameter("subdistrict", depth.toString())
                .build()
            Log.d(TAG, "开始查询行政区划，服务=${service.name}")
            try {
                ensureActive()
                gaodeClient.newCall(Request.Builder().url(url).build()).await().use { response ->
                    if (!response.isSuccessful) {
                        Log.w(TAG, "行政区划请求失败，服务=${service.name}，状态=${response.code}")
                        throw httpError(response.code, service)
                    }
                    val body = response.body ?: throw GaodeException(FORMAT_ERROR)
                    if (body.source().request(MAX_RESPONSE_BYTES + 1)) throw GaodeException(FORMAT_ERROR)
                    parseResponse(body.string(), service)
                }
            } catch (e: IOException) {
                ensureActive()
                // 异常正文、URL 和响应都可能包含原始 Key 或地区信息。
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
        parseResponse(body, service).firstOrNull()?.toQueryResult(service) ?: GaodeQueryResult(null, emptyList())

    private fun parseResponse(body: String, service: GaodeService): List<JsonObject> {
        val root = try {
            JsonParser.parseString(body) as? JsonObject
        } catch (e: JsonParseException) {
            Log.w(TAG, "高德响应无法解析，类型=${e.javaClass.simpleName}")
            throw GaodeException(FORMAT_ERROR)
        } ?: throw GaodeException(FORMAT_ERROR)
        val status = root.get("status").readPrimitive() ?: throw GaodeException(FORMAT_ERROR)
        val code = root.get("infocode").readPrimitive()
        if (status != STATUS_SUCCESS || (root.has("infocode") && code != INFO_OK)) throw serviceError(code, service)
        return root.districtObjects()
    }

    private fun JsonObject.districtObjects(): List<JsonObject> {
        val districts = get("districts") ?: return emptyList()
        if (districts.isJsonNull) return emptyList()
        if (districts !is JsonArray) throw GaodeException(FORMAT_ERROR)
        return districts.mapNotNull { it as? JsonObject }
    }

    private fun JsonObject.toQueryResult(service: GaodeService): GaodeQueryResult {
        val top = toDistrictOrNull(service) ?: throw GaodeException(FORMAT_ERROR)
        val children = districtObjects().mapNotNull { it.toDistrictOrNull(service) }
            .filter(top::accepts)
            .distinctBy { it.pathKey }
        return GaodeQueryResult(top, children)
    }

    private fun JsonElement?.readPrimitive(): String? = this?.takeIf { it.isJsonPrimitive }?.asString

    private fun JsonObject.toDistrictOrNull(service: GaodeService): GaodeDistrict? {
        val name = get("name")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.trim()
            ?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) } ?: return null
        val code = get("adcode").readPrimitive()?.takeIf(service::acceptsCode) ?: return null
        val level = get("level").readPrimitive()?.takeIf(String::isNotBlank) ?: return null
        val normalized = if (service == GaodeService.Overseas) {
            when (level.lowercase().removePrefix("level").trim()) {
                "1", COUNTRY_LEVEL -> COUNTRY_LEVEL
                "2", PROVINCE_LEVEL, "state" -> PROVINCE_LEVEL
                "3", "city" -> "city"
                "4", "district", "county" -> "district"
                else -> return null
            }
        } else level
        return GaodeDistrict(name, code, normalized, service)
    }

    private fun httpError(code: Int, service: GaodeService) = when (code) {
        HttpURLConnection.HTTP_UNAUTHORIZED, HttpURLConnection.HTTP_FORBIDDEN -> permissionError(service)
        HTTP_TOO_MANY_REQUESTS -> limitError(service)
        else -> GaodeException("高德${service.label}服务暂时不可用，请稍后重试")
    }

    private fun serviceError(code: String?, service: GaodeService): GaodeException {
        val known = code?.takeIf { it in AUTH_ERRORS || it in QUOTA_ERRORS }
        Log.w(TAG, "行政区划查询失败，服务=${service.name}，infocode=${known ?: "unknown"}")
        return when (known) {
            INVALID_KEY, DELETED_KEY -> {
                val name = if (service == GaodeService.Overseas) "高德海外" else "高德"
                GaodeException("$name Key 无效或已过期，请检查配置")
            }
            INVALID_PLATFORM -> GaodeException("请使用高德 Web 服务类型的 Key")
            INVALID_SIGNATURE -> GaodeException("高德数字签名校验失败，请检查 Web 服务 Key 的签名设置")
            INVALID_IP -> GaodeException("高德拒绝了当前网络的请求，请检查 IP 白名单")
            in AUTH_ERRORS -> permissionError(service)
            in QUOTA_ERRORS -> limitError(service)
            else -> GaodeException("高德${service.label}查询失败，请重试或手动填写地区")
        }
    }

    private fun permissionError(service: GaodeService) = when (service) {
        GaodeService.Domestic -> GaodeException("高德 Key 无效或没有国内区划服务权限，请检查配置")
        GaodeService.Overseas -> GaodeException("高德海外 Key 无效或未开通海外行政区划权限，请核对 Key 和工单授权")
    }

    private fun limitError(service: GaodeService) =
        GaodeException("高德${service.label}查询已达限额，请检查服务额度或稍后重试")

    companion object {
        private const val NEXT_LEVEL = 1
        private const val SAVED_PATH_DEPTH = 3
        private const val STATUS_SUCCESS = "1"
        private const val INFO_OK = "10000"
        private const val INVALID_KEY = "10001"
        private const val DELETED_KEY = "10013"
        private const val INVALID_IP = "10005"
        private const val INVALID_SIGNATURE = "10007"
        private const val INVALID_PLATFORM = "10009"
        private const val COUNTRY_LEVEL = "country"
        private const val PROVINCE_LEVEL = "province"
        private const val QUERY_TIMEOUT_SECONDS = 15L
        private const val MAX_RESPONSE_BYTES = 8L * 1024 * 1024
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private const val COUNTRY_NOT_FOUND = "高德未返回唯一匹配的国家或地区，请重试或手动填写"
        private const val FORMAT_ERROR = "高德返回数据格式异常，请稍后重试或手动填写地区"
        private const val TAG = "GaodeRegionRepositoryTester"
        // https://mapsplatform.opnavi.com/api/web-service/tools/info
        private val AUTH_ERRORS = setOf(
            INVALID_KEY, "10002", INVALID_IP, "10006", INVALID_SIGNATURE, INVALID_PLATFORM,
            "10012", DELETED_KEY, "10041", "20011", "40002",
        )
        private val QUOTA_ERRORS = setOf(
            "10003", "10004", "10010", "10014", "10015", "10019", "10020", "10021",
            "10029", "10044", "10045", "40000", "40003",
        )
    }
}
