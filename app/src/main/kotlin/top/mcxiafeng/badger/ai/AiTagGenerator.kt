package top.mcxiafeng.badger.ai

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import top.mcxiafeng.badger.ai.AiTagRequestBuilder.MAX_TAGS
import top.mcxiafeng.badger.ai.AiTagRequestBuilder.ParsedTag
import top.mcxiafeng.badger.ai.AiTagResponse.MAX_RESPONSE_BYTES
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.ocr.AiOcrConfig
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 固定在创建时的账号。手动入口可本地匹配，自动任务必须携带入队时核对过的授权。 */
class AiTagGenerator internal constructor(
    private val readService: () -> AiServiceEndpoint?,
    private val newCall: (Request) -> Call,
) {
    constructor(context: Context) : this({ AiOcrConfig.authorizedTagService(context) }, AiServiceTransport::newCall)

    data class TagCandidate(
        val name: String,
        val color: Long,
        val matchedExisting: Boolean,
        val existingTagId: Long? = null,
        val confidence: Float = DEFAULT_CONFIDENCE,
    ) {
        override fun toString() = "TagCandidate(matchedExisting=$matchedExisting)"
    }

    /** fingerprint 同时标识账号、配置和本次授权。仅供比较，不能用于重建密钥或替代授权检查。 */
    @ConsistentCopyVisibility
    data class AuthorizationTarget internal constructor(
        val origin: String,
        val model: String,
        val fingerprint: String,
    ) {
        override fun toString() = "AuthorizationTarget(redacted)"
    }

    suspend fun authorizationTarget(): AuthorizationTarget? = withContext(Dispatchers.IO) {
        readService()?.target
    }

    /** 手动详情页兼容入口。未授权时只查本地，云端失败由调用方决定是否改用本地。 */
    suspend fun suggest(bio: String, existingTags: List<Tag>): List<TagCandidate> {
        val target = authorizationTarget() ?: return withContext(Dispatchers.Default) { fallbackLocal(bio, existingTags) }
        return suggestAuthorized(bio, existingTags, target)
    }

    /** 只调用当前授权的标签模型一次。撤销、配置变化、响应不可信时禁止换服务或降级自动写入。 */
    suspend fun suggestAuthorized(
        bio: String,
        existingTags: List<Tag>,
        target: AuthorizationTarget,
    ): List<TagCandidate> = withContext(Dispatchers.IO) {
        val service = requireService(target)
        val evidence = AiTagEvidence(bio)
        if (!evidence.hasEvidence) {
            Log.d(TAG, "无可用自介证据，跳过请求")
            return@withContext emptyList()
        }
        val job = coroutineContext.job
        val observation = AiOcrConfig.observeAiTagRevocations { if (it == service.scopeKey) job.cancel() }
        try {
            val snapshot = existingTags.toList()
            val body = tagBody(target.model, bio, snapshot)
            val call = newCall(service.request(body))
            requireService(target)
            ensureActive()
            Log.d(TAG, "开始请求已授权的标签服务")
            val parsed = AiTagResponse.parseResponse(AiServiceTransport.readAnswer(call, MAX_RESPONSE_BYTES))
            val candidates = match(evidence, snapshot, parsed.asSequence())
            ensureActive()
            requireService(target)
            Log.d(TAG, "标签请求完成，候选数=${candidates.size}")
            candidates
        } catch (e: CancellationException) {
            Log.d(TAG, "标签请求已取消")
            throw e
        } catch (e: Exception) {
            ensureActive()
            Log.e(TAG, "标签请求失败，类型=${e.javaClass.simpleName}")
            throw e as? AiTagException ?: AiTagException("无法连接标签服务，请检查配置或网络")
        } finally {
            observation.close()
        }
    }

    /** 仅由用户点击测试连接触发，固定合成输入，完全不读取联系人或已有标签。 */
    internal suspend fun testConnection(target: AuthorizationTarget) {
        suggestAuthorized("我喜欢摄影。", emptyList(), target)
    }

    private fun requireService(target: AuthorizationTarget): AiServiceEndpoint = readService()?.takeIf { it.target == target }
        ?: throw AiTagException("标签授权已失效，请在 AI 配置中重新确认")

    fun fallbackLocal(bio: String, existingTags: List<Tag>): List<TagCandidate> {
        val evidence = AiTagEvidence(bio)
        if (!evidence.hasEvidence) return emptyList()
        val parsed = existingTags.asSequence().filter { it.id > 0 }.map { ParsedTag(it.name, LOCAL_CONFIDENCE) }
        return match(evidence, existingTags, parsed).also { Log.d(TAG, "本地匹配完成，候选数=${it.size}") }
    }

    private fun match(evidence: AiTagEvidence, tags: List<Tag>, parsed: Sequence<ParsedTag>): List<TagCandidate> {
        val existing = mutableMapOf<String, Tag>()
        tags.forEach { tag ->
            if (tag.id > 0) existing.putIfAbsent(AiTagEvidence.key(tag.name), tag)
        }
        return parsed.mapNotNull { item ->
            if (item.confidence <= 0f) return@mapNotNull null
            val name = evidence.supportedName(item.name) ?: return@mapNotNull null
            val stored = existing[AiTagEvidence.key(name)]
            if (stored != null && evidence.supportedName(stored.name) == null) return@mapNotNull null
            TagCandidate(
                name = stored?.name ?: name,
                color = stored?.color ?: NEW_TAG_PALETTE[(item.confidence * NEW_TAG_PALETTE.lastIndex).toInt()],
                matchedExisting = stored != null,
                existingTagId = stored?.id,
                confidence = item.confidence,
            )
        }.distinctBy { AiTagEvidence.key(it.name) }.take(MAX_TAGS).toList()
    }

    private fun tagBody(model: String, bio: String, tags: List<Tag>): RequestBody {
        // 超限时整次拒绝，禁止只发标签库前几项或自动拆分成多次请求。
        if (tags.sumOf { it.name.length.toLong() + JSON_ITEM_OVERHEAD } > MAX_REQUEST_BYTES) throw requestTooLarge()
        val payload = AiTagRequestBuilder.buildRequestBody(model, bio, tags.map { it.name }).encodeToByteArray()
        if (payload.size > MAX_REQUEST_BYTES) throw requestTooLarge()
        return AiServiceTransport.body(payload)
    }

    private fun requestTooLarge() = AiTagException("介绍或标签库过大，本次未发送")

    private companion object {
        const val TAG = "AiTagGeneratorTester"
        const val DEFAULT_CONFIDENCE = 0.5f
        const val LOCAL_CONFIDENCE = 0.7f
        const val MAX_REQUEST_BYTES = 256 * 1024
        const val JSON_ITEM_OVERHEAD = 2L
        val NEW_TAG_PALETTE = longArrayOf(0xFF1976D2L, 0xFF388E3CL, 0xFFE64A19L, 0xFF7B1FA2L, 0xFFF57C00L)
    }
}

/** 标签与 OCR 共用一次性 HTTPS 传输。禁止自动跳转、重放或缓存用户输入。 */
internal object AiServiceTransport {
    private const val TAG = "AiServiceTransportTester"
    private const val TIMEOUT_SECONDS = 60L
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private val client by lazy {
        OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    fun newCall(request: Request) = client.newCall(request)

    fun body(payload: ByteArray): RequestBody = object : RequestBody() {
        override fun isOneShot() = true
        override fun contentType() = JSON
        override fun contentLength() = payload.size.toLong()
        override fun writeTo(sink: BufferedSink) { sink.write(payload) }
    }

    /** 保持取消处理器直到读完响应体，取消期间到达的响应同样关闭。 */
    suspend fun readAnswer(request: Call, maxBytes: Long): String = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { request.cancel() }
        if (!continuation.isActive) return@suspendCancellableCoroutine
        request.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use {
                        if (!continuation.isActive) return
                        if (!it.isSuccessful) {
                            Log.e(TAG, "AI 服务请求失败，HTTP 状态=${it.code}")
                            throw IOException("AI service rejected request")
                        }
                        val source = checkNotNull(it.body).source()
                        if (source.request(maxBytes + 1)) throw IOException("AI response exceeds limit")
                        source.readByteArray().decodeToString(throwOnInvalidSequence = true)
                    }
                } catch (e: Exception) {
                    continuation.resumeWithException(e)
                    return
                }
                continuation.resume(result)
            }
        })
    }
}
