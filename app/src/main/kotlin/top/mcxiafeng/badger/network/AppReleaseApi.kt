package top.mcxiafeng.badger.network

import android.util.Log
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.domain.AppReleaseAsset
import top.mcxiafeng.badger.domain.AppReleaseInfo
import top.mcxiafeng.badger.domain.AppUpdateChannels
import top.mcxiafeng.badger.utils.HttpResult
import top.mcxiafeng.badger.utils.HttpUtil
import java.io.IOException

/**
 * Badger-Android 的 GitHub Releases 数据源。
 *
 * 与官网下载页共用同一来源与降级策略：gh-proxy.com 镜像优先（主受众在国内，
 * api.github.com 直连不稳定），失败再降级 GitHub 直连；解析规则防御
 * JsonNull/缺失字段（Gson `getAsJsonArray` 遇 null 会抛 ClassCastException）。
 */
object AppReleaseApi {

    private const val TAG = "AppReleaseApiTester"
    private const val RELEASES_PAGE_SIZE = 30
    private const val RELEASES_API_BASE = "https://api.github.com/repos/mcxiafeng/Badger-Android"
    private const val RELEASES_API_URL =
        "$RELEASES_API_BASE/releases?per_page=$RELEASES_PAGE_SIZE"
    private const val FOXFIRE_TAG_URL = "$RELEASES_API_BASE/releases/tags/${AppUpdateChannels.FOXFIRE}"
    private const val MIRROR_PREFIX = "https://gh-proxy.com/"
    private const val RELEASES_FETCH_TIMEOUT_MS = 15_000
    private const val RELEASES_PAGE_FALLBACK_URL = "https://github.com/mcxiafeng/Badger-Android/releases"
    private const val HTTP_NOT_FOUND = 404

    /**
     * 拉取当前渠道的最新发布；镜像与直连都失败时抛 [IOException]。
     *
     * foxfire 规划为固定 tag `foxfire` 的单条滚动发布——原地每日更新使 created_at 停留在
     * 首次创建时间，列表按 created_at 倒序翻页会随 Trail / Hearth 累积把它挤出首页，
     * 因此优先按 tag 精确拉取；固定 tag 尚未启用（404）时退回列表扫描
     * （当前 foxfire 发布实际使用带日期的 tag，始终位于首页）。Trail / Hearth 发布
     * 都是新建条目，无需按 tag 拉取。
     */
    suspend fun fetchReleases(channel: String): List<AppReleaseInfo> = withContext(Dispatchers.IO) {
        if (channel == AppUpdateChannels.FOXFIRE) {
            val fixedTagRelease = fetchReleaseByTag(FOXFIRE_TAG_URL)
            if (fixedTagRelease != null) {
                Log.d(TAG, "按固定 tag 拉取 foxfire 发布：${fixedTagRelease.tagName}")
                listOf(fixedTagRelease)
            } else {
                Log.d(TAG, "固定 tag foxfire 未启用（404），退回发布列表扫描")
                fetchReleasesList()
            }
        } else {
            fetchReleasesList()
        }
    }

    /** 按 tag 精确拉取单个发布；镜像失败仅降级，直连为权威：404 = 无该 tag，其余失败抛出。 */
    private suspend fun fetchReleaseByTag(tagUrl: String): AppReleaseInfo? {
        try {
            when (val result = HttpUtil.getResult(MIRROR_PREFIX + tagUrl, RELEASES_FETCH_TIMEOUT_MS)) {
                is HttpResult.Success -> return parseRelease(result.body)
                is HttpResult.Failure ->
                    Log.w(TAG, "镜像按 tag 拉取失败 code=${result.code}，降级直连")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "镜像按 tag 拉取异常，降级直连", e)
        }
        return when (val result = HttpUtil.getResult(tagUrl, RELEASES_FETCH_TIMEOUT_MS)) {
            is HttpResult.Success -> parseRelease(result.body)
            is HttpResult.Failure ->
                if (result.code == HTTP_NOT_FOUND) null
                else throw IOException("按 tag 拉取发布失败：HTTP ${result.code}（${result.errorType}）")
        }
    }

    private suspend fun fetchReleasesList(): List<AppReleaseInfo> {
        var lastError: Exception? = null
        for (url in listOf(MIRROR_PREFIX + RELEASES_API_URL, RELEASES_API_URL)) {
            try {
                when (val result = HttpUtil.getResult(url, RELEASES_FETCH_TIMEOUT_MS)) {
                    is HttpResult.Success -> {
                        val releases = parseReleases(result.body)
                        Log.d(TAG, "获取发布列表成功（${releases.size} 条）：$url")
                        return releases
                    }
                    is HttpResult.Failure -> {
                        Log.w(TAG, "获取发布列表失败 code=${result.code} type=${result.errorType}：$url")
                        lastError = IOException("HTTP ${result.code}（${result.errorType}）")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "请求发布列表异常：$url", e)
                lastError = e
            }
        }
        throw IOException("获取发布列表失败：${lastError?.message ?: "网络不可用"}", lastError)
    }

    /** 解析 releases 列表响应；响应非数组或结构非法时抛 [IOException]。 */
    fun parseReleases(json: String): List<AppReleaseInfo> {
        val root = JsonParser.parseString(json)
        if (!root.isJsonArray) throw IOException("发布列表响应不是数组")
        return root.asJsonArray.mapNotNull { element ->
            if (element.isJsonObject) parseReleaseObject(element.asJsonObject) else null
        }
    }

    /** 解析单个发布对象响应（按 tag 拉取）；非对象结构返回 null。 */
    fun parseRelease(json: String): AppReleaseInfo? {
        val root = JsonParser.parseString(json)
        return if (root.isJsonObject) parseReleaseObject(root.asJsonObject) else null
    }

    private fun parseReleaseObject(obj: JsonObject): AppReleaseInfo {
        val assets = obj.get("assets")
            ?.takeIf { it.isJsonArray }
            ?.asJsonArray
            ?.mapNotNull { assetElement -> parseAsset(assetElement) }
            .orEmpty()
        return AppReleaseInfo(
            tagName = obj.optString("tag_name").orEmpty(),
            name = obj.optString("name"),
            isPrerelease = obj.optBoolean("prerelease", false),
            isDraft = obj.optBoolean("draft", false),
            publishedAt = obj.optString("published_at"),
            releasePageUrl = obj.optString("html_url") ?: RELEASES_PAGE_FALLBACK_URL,
            assets = assets,
        )
    }

    private fun parseAsset(element: JsonElement): AppReleaseAsset? {
        if (!element.isJsonObject) return null
        val obj = element.asJsonObject
        val name = obj.optString("name") ?: return null
        val url = obj.optString("browser_download_url") ?: return null
        val sizeElement = obj.get("size")
        if (sizeElement?.isJsonPrimitive != true) return null
        return AppReleaseAsset(
            name = name,
            downloadUrl = url,
            sizeBytes = sizeElement.asLong,
        )
    }

    private fun JsonObject.optString(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString

    private fun JsonObject.optBoolean(key: String, default: Boolean): Boolean =
        get(key)?.takeIf { it.isJsonPrimitive }?.asBoolean ?: default
}
