package top.mcxiafeng.badger.ocr

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.Strictness
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.ai.AiServiceTransport
import top.mcxiafeng.badger.ocr.AiOcrConfig.OcrService

/** 图片和文字分别校验发送范围。测试连接和获取模型列表只接受设置页的显式操作。 */
object AiOcrService {
    private const val TAG = "AiOcrServiceTester"
    private const val MAX_EXTRA_MODELS = 2
    private const val MAX_RESPONSE_BYTES = 512 * 1024L
    private const val NO_CONSENT = "请先在 AI 配置中允许拍照识别"
    private const val INVALID_CONFIG = "请检查 HTTPS 服务地址、密钥和模型"
    private val gson = GsonBuilder().setStrictness(Strictness.STRICT).create()

    suspend fun recognizeImage(context: Context, bitmap: Bitmap) = image(context, bitmap, allowFallback = false)

    suspend fun recognizeFromText(context: Context, ocrText: String) = text(context, ocrText, allowFallback = false)

    suspend fun recognizeImageWithFallback(context: Context, bitmap: Bitmap) = image(context, bitmap, allowFallback = true)

    suspend fun recognizeFromTextWithFallback(context: Context, ocrText: String) = text(context, ocrText, allowFallback = true)

    private suspend fun image(context: Context, bitmap: Bitmap, allowFallback: Boolean) =
        recognize(context, vision = true, allowFallback) { model ->
            AiOcrRequestBuilder.buildVisionRequestBody(model, AiOcrRequestBuilder.bitmapToBase64(bitmap))
        }

    private suspend fun text(context: Context, ocrText: String, allowFallback: Boolean) =
        recognize(context, vision = false, allowFallback) { model ->
            require(ocrText.isNotBlank())
            AiOcrRequestBuilder.buildTextRequestBody(model, ocrText)
        }

    private suspend fun recognize(
        context: Context,
        vision: Boolean,
        allowFallback: Boolean,
        body: (String) -> String,
    ): AiOcrServiceResult = withContext(Dispatchers.IO) {
        val service = AiOcrConfig.authorizedOcrService(context)?.takeIf { it.vision == vision }
            ?: return@withContext AiOcrServiceResult.Error(NO_CONSENT)
        val model = service.endpoint.target.model
        Log.d(TAG, "开始处理已授权的识别任务，图片模式=$vision")
        val result = attempt(context, service, model, body)
        if (result is AiOcrServiceResult.Success || !allowFallback || !service.fallback) return@withContext result
        if (!current(context, service)) return@withContext AiOcrServiceResult.Error(NO_CONSENT)
        val available = models(service).first
        val alternatives = available.drop(available.indexOfFirst { it.id == model } + 1)
            .filter { it.id != model && (!vision || it.supportsVision) }
        for (next in alternatives.take(MAX_EXTRA_MODELS)) {
            if (!current(context, service)) return@withContext AiOcrServiceResult.Error(NO_CONSENT)
            Log.d(TAG, "在已授权的同一服务尝试备用模型")
            val retry = attempt(context, service, next.id, body)
            if (retry is AiOcrServiceResult.Success) return@withContext retry
        }
        result
    }

    private suspend fun current(context: Context, service: OcrService): Boolean {
        currentCoroutineContext().ensureActive()
        return AiOcrConfig.authorizedOcrService(context)?.endpoint?.target == service.endpoint.target
    }

    private suspend fun attempt(
        context: Context,
        service: OcrService,
        model: String,
        body: (String) -> String,
    ): AiOcrServiceResult {
        return try {
            val payload = body(model)
            if (!current(context, service)) return AiOcrServiceResult.Error(NO_CONSENT)
            val content = requestContent(service, payload)
            if (!current(context, service)) return AiOcrServiceResult.Error(NO_CONSENT)
            val cleaned = AiOcrRequestBuilder.extractJsonBlock(content)
            val data = requireNotNull(gson.fromJson(cleaned, AiOcrResult::class.java))
            Log.d(TAG, "识别结果解析完成")
            AiOcrServiceResult.Success(data, cleaned)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Log.e(TAG, "识别请求或结果解析失败，类型=${e.javaClass.simpleName}")
            AiOcrServiceResult.Error("识别失败，请检查服务配置或网络")
        }
    }

    private suspend fun requestContent(service: OcrService, payload: String): String {
        val request = service.endpoint.request(AiServiceTransport.body(payload.encodeToByteArray()))
        val response = AiServiceTransport.readAnswer(AiServiceTransport.newCall(request), MAX_RESPONSE_BYTES)
        val json = gson.fromJson(response, JsonObject::class.java)
        require(!json.has("error"))
        val choices = json["choices"]
        require(choices?.isJsonArray == true)
        val content = choices.asJsonArray.single().asJsonObject["message"].asJsonObject["content"]
        require(content?.isJsonPrimitive == true && content.asJsonPrimitive.isString && content.asString.isNotBlank())
        return content.asString
    }

    suspend fun testApi(context: Context): Result<String> = withContext(Dispatchers.IO) {
        try {
            val service = AiOcrConfig.configuredOcrService(context)
                ?: return@withContext Result.failure(IllegalArgumentException(INVALID_CONFIG))
            requestContent(service, AiOcrRequestBuilder.buildTestRequestBody(service.endpoint.target.model))
            ensureActive()
            require(AiOcrConfig.configuredOcrService(context)?.endpoint?.target == service.endpoint.target)
            Log.d(TAG, "识别服务连接成功")
            Result.success("连接成功")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ensureActive()
            Log.e(TAG, "识别连接检查失败，类型=${e.javaClass.simpleName}")
            Result.failure(IllegalStateException("请检查服务配置或网络"))
        }
    }

    suspend fun fetchModels(context: Context): Pair<List<ModelInfo>, String?> = withContext(Dispatchers.IO) {
        val service = AiOcrConfig.configuredOcrService(context, listModels = true)
            ?: return@withContext emptyList<ModelInfo>() to INVALID_CONFIG
        models(service)
    }

    private suspend fun models(service: OcrService): Pair<List<ModelInfo>, String?> = try {
        val request = service.endpoint.modelsRequest(service.path)
        val result = AiServiceTransport.readAnswer(AiServiceTransport.newCall(request), MAX_RESPONSE_BYTES)
        val json = gson.fromJson(result, JsonObject::class.java)
        require(!json.has("error") && json["data"]?.isJsonArray == true)
        val models = json["data"].asJsonArray.mapNotNull {
            val id = it.asJsonObject["id"]?.takeIf { value -> value.isJsonPrimitive && value.asJsonPrimitive.isString }
                ?.asString?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            ModelInfo(id, AiOcrRequestBuilder.isVisionModel(id))
        }.distinctBy { it.id }.sortedBy { it.id }
        Log.d(TAG, "模型列表已读取，数量=${models.size}")
        models to if (models.isEmpty()) "未获取到模型列表" else null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        Log.e(TAG, "模型列表读取失败，类型=${e.javaClass.simpleName}")
        emptyList<ModelInfo>() to "无法获取模型，请检查服务配置或网络"
    }
}
