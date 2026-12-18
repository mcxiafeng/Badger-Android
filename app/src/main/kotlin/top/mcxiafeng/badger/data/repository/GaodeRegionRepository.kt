package top.mcxiafeng.badger.data.repository

import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 高德返回的一个行政区划节点。 */
data class RegionNode(val service: GaodeService, val adcode: String, val name: String, val level: String) {
    /** 已保存路径使用的键。街道等节点与上级共用编码，所以键里带上名称。 */
    val key: String get() = "$adcode:$name"
}

/** 带下级的节点。[children] 为 null 表示下级尚未获取，空列表表示已确认没有下级。 */
data class RegionBranch(val node: RegionNode, val children: List<RegionBranch>?)

/**
 * 高德行政区划接口。只负责请求和解析，不保存任何区划数据：
 * 国内数据来自 [DISTRICT_URL]，海外数据来自 [GLOBAL_DISTRICT_URL]，两者使用各自的 Key。
 *
 * 高德对调用频率有限制，很容易触发，所以所有请求在这里排队，任意两次请求之间至少间隔 [minRequestIntervalMs]；
 * 每次请求尽量多带一级区划，调用方少发请求就能把层级填满。
 */
@Singleton
class GaodeRegionRepository @Inject constructor(
    private val config: GaodeConfig,
    client: OkHttpClient,
) {
    private val gate = Mutex()
    private var lastRequestAtNanos = 0L

    /** 两次请求之间的最小间隔。高德个人开发者的并发配额很低，留出余量。 */
    @VisibleForTesting
    internal var minRequestIntervalMs: Long = MIN_REQUEST_INTERVAL_MS
    // Key 位于查询参数中，禁用重定向和磁盘缓存。
    private val gaodeClient = client.newBuilder()
        .cache(null)
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(QUERY_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    // 整棵国内区划的响应比单次下钻大得多，单独放宽超时。
    private val snapshotClient = gaodeClient.newBuilder()
        .callTimeout(SNAPSHOT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    /** 国内根节点及其下方 [depth] 级区划。 */
    suspend fun fetchDomesticTree(root: RegionNode, depth: Int): RegionBranch {
        val element = request(root.adcode, GaodeService.Domestic, depth, snapshot = true).firstDistrict()
        val branch = element.toDomesticBranch(depth) ?: throw GaodeException(FORMAT_ERROR, smallerRetryMayHelp = true)
        if (branch.node.adcode != root.adcode) throw GaodeException(REGION_NOT_RETURNED, smallerRetryMayHelp = true)
        Log.d(TAG, "已收到国内行政区划，根编码=${root.adcode}，下级数量=${branch.children?.size}")
        return branch
    }

    /**
     * 所选节点之下的两级区划，一次请求取回：国内到市、区县，海外到第三级。
     * 国内不返回街道；已经确认没有下级的条目带空列表，其余条目的下级记为尚未获取。
     */
    suspend fun fetchBranches(node: RegionNode): List<RegionBranch> {
        val candidates = request(node.adcode, node.service, TWO_LEVELS).filterIsInstance<JsonObject>()
        // 保存的国家名称可能与高德返回的不同（例如「中国香港」与「香港特别行政区」），名称对不上时按编码认，但不认街道。
        val match = candidates.firstOrNull { it.districtKey() == node.key }
            ?: candidates.firstOrNull { it.primitive("adcode") == node.adcode && it.primitive("level") != STREET_LEVEL }
            ?: throw GaodeException(REGION_NOT_RETURNED)
        val branches = match.districtObjects().mapNotNull { child ->
            when (node.service) {
                GaodeService.Domestic -> child.toDomesticBranch(NEXT_LEVEL)
                // 响应里可能混入别的地区的节点，只保留编码属于所选节点下级的条目。
                GaodeService.Overseas -> child.toOverseasBranch(NEXT_LEVEL)?.takeIf { it.node.adcode.isDescendantOf(node.adcode) }
            }
        }.distinctBy { it.node.key }
        Log.d(TAG, "已收到下级行政区划，服务=${node.service.name}，数量=${branches.size}，其中带下级的数量=${branches.count { it.children?.isNotEmpty() == true }}")
        return branches
    }

    /**
     * 用名称在海外服务中查找国家。海外接口必须带关键词，没有列出全部国家的入口，
     * 因此依次尝试 [names]（中文名在前、英文名在后）。找不到时返回 null。
     * 返回的节点带着国家之下的第一级区划，之后进入这些区划不需要再查找国家。
     */
    suspend fun findOverseasCountry(names: List<String>): RegionBranch? {
        val service = GaodeService.Overseas
        for (name in names.map(String::trim).filter(String::isNotEmpty).distinct()) {
            val objects = request(name, service, NEXT_LEVEL).filterIsInstance<JsonObject>()
                .filter { it.toRegionNodeOrNull(service)?.adcode?.isOverseasCountry() == true }
                .distinctBy { it.primitive("adcode") }
            val chosen = objects.singleOrNull { it.primitive("name")?.countryNameKey() == name.countryNameKey() }
                ?: objects.singleOrNull()
                ?: continue
            return chosen.toOverseasBranch(NEXT_LEVEL)
        }
        return null
    }

    /** 请求排队：与上一次请求间隔不足时先等待，避免连续请求触发高德的频率限制。 */
    private suspend fun request(
        keywords: String,
        service: GaodeService,
        subdistrict: Int,
        snapshot: Boolean = false,
    ): List<JsonElement> = gate.withLock {
        val waitMillis = minRequestIntervalMs - (System.nanoTime() - lastRequestAtNanos) / NANOS_PER_MILLIS
        if (waitMillis > 0) delay(waitMillis)
        try {
            performRequest(keywords, service, subdistrict, snapshot)
        } finally {
            lastRequestAtNanos = System.nanoTime()
        }
    }

    private suspend fun performRequest(
        keywords: String,
        service: GaodeService,
        subdistrict: Int,
        snapshot: Boolean,
    ): List<JsonElement> = withContext(Dispatchers.IO) {
        val key = config.getApiKey(service)
        if (key.isBlank()) throw GaodeException("请在设置中配置高德${service.label} Key，或手动填写地区")
        val url = when (service) {
            GaodeService.Domestic -> DISTRICT_URL.toHttpUrl().newBuilder()
                .addQueryParameter("key", key)
                .addQueryParameter("keywords", keywords)
                .addQueryParameter("subdistrict", subdistrict.toString())
                // 边界坐标对联系人地区没有用处，整棵树的响应里明确不要。
                .apply { if (snapshot) addQueryParameter("extensions", EXTENSIONS_BASE) }
            // 海外接口默认返回英文名；地区文字要保存进联系人，优先请求中文名。
            GaodeService.Overseas -> GLOBAL_DISTRICT_URL.toHttpUrl().newBuilder()
                .addQueryParameter("key", key)
                .addQueryParameter("keywords", keywords)
                .addQueryParameter("subdistrict", subdistrict.toString())
                .addQueryParameter("langCode", LANGUAGE_CHINESE)
        }.build()
        val client = if (snapshot) snapshotClient else gaodeClient
        Log.d(TAG, "开始查询行政区划，服务=${service.name}")
        try {
            client.newCall(Request.Builder().url(url).build()).await().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "行政区划 HTTP 请求失败，服务=${service.name}，状态=${response.code}")
                    throw httpError(response.code, service)
                }
                parseResponse(response.body?.string().orEmpty(), service, snapshot)
            }
        } catch (e: IOException) {
            ensureActive()
            // IO 异常正文、URL 和响应体都可能包含原始 Key。
            Log.w(TAG, "连接高德服务失败，服务=${service.name}，类型=${e.javaClass.simpleName}")
            // 整棵区划可能因为响应过大而超时，调用方可以改用更小的请求重试。
            throw GaodeException("无法连接高德${service.label}服务，请检查网络后重试", snapshot && e is InterruptedIOException)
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

    private fun parseResponse(body: String, service: GaodeService, snapshot: Boolean = false): List<JsonElement> {
        val root = try {
            JsonParser.parseString(body) as? JsonObject
        } catch (e: JsonParseException) {
            Log.w(TAG, "高德响应无法解析，类型=${e.javaClass.simpleName}")
            throw GaodeException(FORMAT_ERROR, smallerRetryMayHelp = snapshot)
        } ?: throw GaodeException(FORMAT_ERROR, smallerRetryMayHelp = snapshot)
        val status = root.primitive("status") ?: throw GaodeException(FORMAT_ERROR, smallerRetryMayHelp = snapshot)
        if (status != STATUS_SUCCESS) throw serviceError(root.primitive("infocode"), service)
        return root.districtArray()?.toList().orEmpty()
    }

    private fun List<JsonElement>.firstDistrict(): JsonObject =
        firstOrNull() as? JsonObject ?: throw GaodeException(FORMAT_ERROR)

    private fun JsonObject.districtArray(): JsonArray? {
        val districts = get("districts") ?: return null
        if (districts.isJsonNull) return null
        return districts as? JsonArray ?: throw GaodeException(FORMAT_ERROR)
    }

    private fun JsonObject.districtObjects(): List<JsonObject> =
        districtArray()?.mapNotNull { it as? JsonObject }.orEmpty()

    /** 节点的「编码:名称」，用来在响应里认出所查询的那一个节点。 */
    private fun JsonObject.districtKey(): String? {
        val adcode = primitive("adcode") ?: return null
        val name = primitive("name")?.trim() ?: return null
        return "$adcode:$name"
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

    private fun JsonObject.primitive(member: String): String? = get(member)?.takeIf { it.isJsonPrimitive }?.asString

    /** 海外接口文档没有固定 level 的写法，原样保存，不与常量比较。 */
    private fun JsonObject.toRegionNodeOrNull(service: GaodeService): RegionNode? {
        // 名称会写进用换行分隔的路径记录，含换行的名称一律丢弃。
        val name = primitive("name")?.trim()?.takeIf { it.isNotEmpty() && '\n' !in it && '\r' !in it } ?: return null
        val adcode = primitive("adcode")?.takeIf { it.isAdcodeFor(service) } ?: return null
        val level = primitive("level") ?: return null
        return RegionNode(service, adcode, name, level)
    }

    /**
     * 国内节点。[remainingDepth] 是这次还要向下读取的层数：
     * 街道与区县共用编码，联系人地区只记到区县；区县按约定视为最后一级；
     * 本次没有继续读取的节点，下级记为「尚未获取」而不是「没有下级」。
     */
    private fun JsonObject.toDomesticBranch(remainingDepth: Int): RegionBranch? {
        val node = toRegionNodeOrNull(GaodeService.Domestic) ?: return null
        when (node.level) {
            STREET_LEVEL -> return null
            DISTRICT_LEVEL -> return RegionBranch(node, emptyList())
        }
        if (remainingDepth == NO_CHILDREN) return RegionBranch(node, null)
        val children = districtObjects().mapNotNull { it.toDomesticBranch(remainingDepth - 1) }
            .distinctBy { it.node.key }
        return RegionBranch(node, children)
    }

    private fun JsonObject.toOverseasBranch(remainingDepth: Int): RegionBranch? {
        val node = toRegionNodeOrNull(GaodeService.Overseas) ?: return null
        if (remainingDepth == NO_CHILDREN) return RegionBranch(node, null)
        val children = districtObjects().mapNotNull { it.toOverseasBranch(remainingDepth - 1) }
            .filter { it.node.adcode.isDescendantOf(node.adcode) }
            .distinctBy { it.node.key }
        return RegionBranch(node, children)
    }

    private fun String.isAdcodeFor(service: GaodeService): Boolean = when (service) {
        GaodeService.Domestic -> DOMESTIC_ADCODE.matches(this)
        GaodeService.Overseas -> GLOBAL_ADCODE.matches(this)
    }

    /** 海外编码的前三位是国家，其余六位全为 0 的节点就是国家本身。 */
    private fun String.isOverseasCountry(): Boolean = length == GLOBAL_ADCODE_LENGTH && drop(GLOBAL_COUNTRY_LENGTH) == ZERO_SUFFIX

    private fun String.isDescendantOf(parent: String): Boolean {
        val child = globalPrefix()
        val ancestor = parent.globalPrefix()
        return child.length > ancestor.length && child.startsWith(ancestor)
    }

    /** 去掉编码末尾未启用的层级后剩下的部分。 */
    private fun String.globalPrefix(): String = take(GLOBAL_COUNTRY_LENGTH) +
        drop(GLOBAL_COUNTRY_LENGTH).chunked(GLOBAL_LEVEL_LENGTH).dropLastWhile { it == EMPTY_LEVEL }.joinToString("")

    private fun String.countryNameKey(): String = filter(Char::isLetterOrDigit).lowercase(Locale.ROOT)

    companion object {
        private const val DISTRICT_URL = "https://restapi.amap.com/v3/config/district"
        // https://mapsplatform.opnavi.com/api/web-service/guide/administrative
        private const val GLOBAL_DISTRICT_URL = "https://sg-restapi.opnavi.com/v5/district/global"
        private const val EXTENSIONS_BASE = "base"
        private const val LANGUAGE_CHINESE = "zh"
        private const val GLOBAL_ADCODE_LENGTH = 9
        private const val GLOBAL_COUNTRY_LENGTH = 3
        private const val GLOBAL_LEVEL_LENGTH = 2
        private const val EMPTY_LEVEL = "00"
        private const val ZERO_SUFFIX = "000000"
        private const val NEXT_LEVEL = 1
        private const val NO_CHILDREN = 0
        private const val TWO_LEVELS = 2
        private const val NANOS_PER_MILLIS = 1_000_000L
        private const val MIN_REQUEST_INTERVAL_MS = 500L
        private const val INVALID_USER_SIGNATURE = "10007"
        private const val KEY_PLATFORM_MISMATCH = "10009"
        private const val STATUS_SUCCESS = "1"
        private const val STREET_LEVEL = "street"
        private const val DISTRICT_LEVEL = "district"
        private const val QUERY_TIMEOUT_SECONDS = 15L
        private const val SNAPSHOT_TIMEOUT_SECONDS = 30L
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private const val REGION_NOT_RETURNED = "高德没有返回所选地区的区划，请重试或手动填写地区"
        private const val FORMAT_ERROR = "高德返回数据格式异常，请稍后重试或手动填写地区"
        private const val TAG = "GaodeRegionRepositoryTester"
        private val DOMESTIC_ADCODE = Regex("[0-9]{6}")
        private val GLOBAL_ADCODE = Regex("[0-9]{9}")
        private val KEY_ERRORS = setOf(
            "10001", "10002", "10005", "10006", INVALID_USER_SIGNATURE, "10012", "10013", "10041", "20011", "40002",
        )
        private val LIMIT_ERRORS = setOf(
            "10003", "10004", "10010", "10014", "10015", "10019", "10020", "10021", "10029", "10044", "10045", "40000", "40003",
        )
    }
}
