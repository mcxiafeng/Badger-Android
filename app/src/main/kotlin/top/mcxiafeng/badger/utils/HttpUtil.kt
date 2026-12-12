package top.mcxiafeng.badger.utils

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import top.mcxiafeng.badger.BadgerApplication
import top.mcxiafeng.badger.di.DatabaseEntryPoint
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object HttpUtil {

    private const val TAG = "HttpUtilTester"
    private const val DEFAULT_TIMEOUT = 10_000L
    private const val MAX_QQ_RESPONSE_BYTES = 2L * 1024 * 1024
    private const val MAX_QQ_AVATAR_SIDE = 1024
    private val qqHosts = setOf("xiaoapi.cn", "qlogo.cn")
    private val profileApiHosts = setOf("api.github.com", "api.bilibili.com")

    private fun Request.isQqService(): Boolean {
        val host = url.host.trimEnd('.')
        return qqHosts.any { host == it || host.endsWith(".$it") }
    }

    internal fun clientFor(
        request: Request,
        timeoutMs: Long,
        base: OkHttpClient = EntryPointAccessors.fromApplication(
            BadgerApplication.getInstance(), DatabaseEntryPoint::class.java
        ).okHttpClient()
    ): OkHttpClient {
        val restrictRedirects = request.isQqService() || request.url.host in profileApiHosts
        if (!restrictRedirects && timeoutMs == DEFAULT_TIMEOUT) return base
        return base.newBuilder()
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .apply {
                if (restrictRedirects) {
                    // 号码只交给明确指定的服务，收到重定向就按请求失败处理。
                    Log.d(TAG, "平台资料或头像请求已禁用自动重定向")
                    followRedirects(false)
                    followSslRedirects(false)
                    callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                }
            }
            .build()
    }

    private fun ok(request: Request, timeoutMs: Long): Response? {
        return try {
            clientFor(request, timeoutMs).newCall(request).execute()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SocketTimeoutException) {
            Log.w(TAG, "HTTP 请求超时，方法=${request.method}")
            null
        } catch (e: Exception) {
            Log.e(TAG, "HTTP 请求失败，方法=${request.method}，异常=${e.javaClass.simpleName}")
            null
        }
    }

    private fun translateNoResponse(): HttpResult.Failure =
        HttpResult.Failure(
            code = 0,
            body = null,
            errorType = HttpResult.ErrorType.TIMEOUT
        )

    private fun Response.toFailure(): HttpResult.Failure {
        val raw = try { body?.string() } catch (_: Exception) { null }
        val type = when {
            code == 401 || code == 403 -> HttpResult.ErrorType.AUTH
            code == 429 -> HttpResult.ErrorType.RATE_LIMIT
            code in 500..599 -> HttpResult.ErrorType.SERVER
            code in 400..499 -> HttpResult.ErrorType.OTHER
            else -> HttpResult.ErrorType.UNKNOWN
        }
        return HttpResult.Failure(code = code, body = raw, errorType = type)
    }

    // ---------------- Result 版（结构化错误）----------------

    suspend fun postResult(
        urlStr: String,
        body: String,
        contentType: String = "application/json; charset=UTF-8",
        timeoutMs: Int = DEFAULT_TIMEOUT.toInt(),
        headers: Map<String, String>? = null
    ): HttpResult = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(urlStr)
            .post(body.toRequestBody(contentType.toMediaType()))
            .apply { headers?.forEach { (k, v) -> header(k, v) } }
            .build()
        ok(request, timeoutMs.toLong())?.use { resp ->
            val raw = resp.body?.string()
            if (resp.isSuccessful) HttpResult.Success(raw ?: "")
            else resp.toFailure()
        } ?: translateNoResponse()
    }

    suspend fun getResult(
        urlStr: String,
        timeoutMs: Int = DEFAULT_TIMEOUT.toInt(),
        headers: Map<String, String>? = null
    ): HttpResult = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(urlStr)
            .apply { headers?.forEach { (k, v) -> header(k, v) } }
            .build()
        ok(request, timeoutMs.toLong())?.use { resp ->
            val raw = resp.body?.string()
            if (resp.isSuccessful) HttpResult.Success(raw ?: "")
            else resp.toFailure()
        } ?: translateNoResponse()
    }

    suspend fun patchResult(
        urlStr: String,
        body: String,
        contentType: String = "application/json; charset=UTF-8",
        timeoutMs: Int = DEFAULT_TIMEOUT.toInt(),
        headers: Map<String, String>? = null
    ): HttpResult = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(urlStr)
            .patch(body.toRequestBody(contentType.toMediaType()))
            .apply { headers?.forEach { (k, v) -> header(k, v) } }
            .build()
        ok(request, timeoutMs.toLong())?.use { resp ->
            val raw = resp.body?.string()
            if (resp.isSuccessful) HttpResult.Success(raw ?: "")
            else resp.toFailure()
        } ?: translateNoResponse()
    }

    suspend fun putResult(
        urlStr: String,
        body: String,
        contentType: String = "application/json; charset=UTF-8",
        timeoutMs: Int = DEFAULT_TIMEOUT.toInt(),
        headers: Map<String, String>? = null
    ): HttpResult = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(urlStr)
            .put(body.toRequestBody(contentType.toMediaType()))
            .apply { headers?.forEach { (k, v) -> header(k, v) } }
            .build()
        ok(request, timeoutMs.toLong())?.use { resp ->
            val raw = resp.body?.string()
            if (resp.isSuccessful) HttpResult.Success(raw ?: "")
            else resp.toFailure()
        } ?: translateNoResponse()
    }

    /**
     * 便捷包装：失败时 throw [HttpException] 带 [HttpResult.ErrorType]，
     * 适合只关心"成功拿到 body / 拿到错误异常"的调用方。
     */
    suspend fun postOrThrow(
        urlStr: String,
        body: String,
        contentType: String = "application/json; charset=UTF-8",
        timeoutMs: Int = DEFAULT_TIMEOUT.toInt(),
        headers: Map<String, String>? = null
    ): String {
        return when (val r = postResult(urlStr, body, contentType, timeoutMs, headers)) {
            is HttpResult.Success -> r.body
            is HttpResult.Failure -> throw HttpException(
                code = r.code,
                errorType = r.errorType,
                responseBody = r.body,
                message = "POST $urlStr → ${r.code} (${r.errorType})"
            )
        }
    }

    // ---------------- 老接口（向后兼容）----------------

    suspend fun get(
        urlStr: String,
        timeoutMs: Int = DEFAULT_TIMEOUT.toInt(),
        headers: Map<String, String>? = null
    ): String? = readGet(urlStr, timeoutMs.toLong(), headers) { body, _ -> body.string() }

    private suspend fun <T> readGet(
        urlStr: String,
        timeoutMs: Long,
        headers: Map<String, String>?,
        read: (ResponseBody, Boolean) -> T?
    ): T? {
        return try {
            val call = withContext(Dispatchers.IO) {
                val request = Request.Builder().url(urlStr).apply {
                    headers?.forEach { (k, v) -> header(k, v) }
                }.build()
                clientFor(request, timeoutMs).newCall(request)
            }
            val qq = call.request().isQqService()
            call.readBody { body ->
                if (qq && body.exceedsQqLimit()) null else read(body, qq)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Log.e(TAG, "GET 失败，目标=${SafeLog.unknown(urlStr)}，异常=${e.javaClass.simpleName}")
            null
        }
    }

    private fun ResponseBody.exceedsQqLimit(): Boolean {
        // Content-Length 可能缺失，分块传输和解压后的实际数据也要受限。
        val oversized = contentLength() > MAX_QQ_RESPONSE_BYTES || source().request(MAX_QQ_RESPONSE_BYTES + 1)
        if (oversized) Log.w(TAG, "QQ 资料或头像响应超过大小限制")
        return oversized
    }

    /** 读完响应体再恢复协程，使取消也能中断下载中的请求。 */
    private suspend fun <T> Call.readBody(read: (ResponseBody) -> T?): T? = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                val value = try {
                    response.use {
                        if (!continuation.isActive) return
                        if (!it.isSuccessful) {
                            Log.w(TAG, "GET 请求失败，HTTP 状态=${it.code}")
                            return@use null
                        }
                        it.body?.let(read)
                    }
                } catch (e: Exception) {
                    continuation.resumeWith(Result.failure(e))
                    return
                }
                continuation.resume(value) { _, undelivered, _ -> (undelivered as? Bitmap)?.recycle() }
            }
        })
    }

    suspend fun post(
        urlStr: String,
        body: String,
        contentType: String = "application/json; charset=UTF-8",
        timeoutMs: Int = DEFAULT_TIMEOUT.toInt(),
        headers: Map<String, String>? = null
    ): String? = withContext(Dispatchers.IO) {
        try {
            val requestBody = body.toRequestBody(contentType.toMediaType())
            val request = Request.Builder().url(urlStr).post(requestBody).apply {
                headers?.forEach { (k, v) -> header(k, v) }
            }.build()
            clientFor(request, timeoutMs.toLong()).newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    response.body?.string()
                } else {
                    Log.w("HttpUtil", "POST $urlStr → ${response.code}")
                    null
                }
            }
        } catch (e: Exception) {
            Log.e("HttpUtil", "POST $urlStr failed", e)
            null
        }
    }

    suspend fun getFinalRedirectUrl(
        urlStr: String,
        timeoutMs: Int = DEFAULT_TIMEOUT.toInt()
    ): String? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url(urlStr).head().build()
            clientFor(request, timeoutMs.toLong()).newCall(request).execute().use { response ->
                response.request.url.toString()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ensureActive()
            Log.e(TAG, "解析重定向失败，目标=${SafeLog.unknown(urlStr)}，异常=${e.javaClass.simpleName}")
            null
        }
    }

    fun buildUrl(baseUrl: String, params: Map<String, String>): String {
        if (params.isEmpty()) return baseUrl
        val encoded = params.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        return if (baseUrl.contains("?")) "$baseUrl&$encoded" else "$baseUrl?$encoded"
    }

    suspend fun patch(
        urlStr: String,
        body: String,
        contentType: String = "application/json; charset=UTF-8",
        timeoutMs: Int = DEFAULT_TIMEOUT.toInt(),
        headers: Map<String, String>? = null
    ): String? = withContext(Dispatchers.IO) {
        try {
            val requestBody = body.toRequestBody(contentType.toMediaType())
            val request = Request.Builder().url(urlStr).patch(requestBody).apply {
                headers?.forEach { (k, v) -> header(k, v) }
            }.build()
            clientFor(request, timeoutMs.toLong()).newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    response.body?.string()
                } else {
                    Log.w("HttpUtil", "PATCH $urlStr → ${response.code}")
                    null
                }
            }
        } catch (e: Exception) {
            Log.e("HttpUtil", "PATCH $urlStr failed", e)
            null
        }
    }

    suspend fun put(
        urlStr: String,
        body: String,
        contentType: String = "application/json; charset=UTF-8",
        timeoutMs: Int = DEFAULT_TIMEOUT.toInt(),
        headers: Map<String, String>? = null
    ): String? = withContext(Dispatchers.IO) {
        try {
            val requestBody = body.toRequestBody(contentType.toMediaType())
            val request = Request.Builder().url(urlStr).put(requestBody).apply {
                headers?.forEach { (k, v) -> header(k, v) }
            }.build()
            clientFor(request, timeoutMs.toLong()).newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    response.body?.string()
                } else {
                    Log.w("HttpUtil", "PUT $urlStr → ${response.code}")
                    null
                }
            }
        } catch (e: Exception) {
            Log.e("HttpUtil", "PUT $urlStr failed", e)
            null
        }
    }

    suspend fun downloadBitmap(
        urlStr: String,
        headers: Map<String, String>? = null,
        timeoutMs: Long = DEFAULT_TIMEOUT
    ): Bitmap? = readGet(urlStr, timeoutMs, headers) { body, qq ->
        if (qq && !body.hasValidQqAvatarBounds()) return@readGet null
        body.byteStream().use { stream -> BitmapFactory.decodeStream(stream) }
    }

    private fun ResponseBody.hasValidQqAvatarBounds(): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        source().peek().inputStream().use { BitmapFactory.decodeStream(it, null, bounds) }
        val valid = bounds.outWidth in 1..MAX_QQ_AVATAR_SIDE && bounds.outHeight in 1..MAX_QQ_AVATAR_SIDE
        if (!valid) Log.w(TAG, "QQ 头像尺寸无效或超过限制")
        return valid
    }
}