package top.mcxiafeng.badger.pages.scanner

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import top.mcxiafeng.badger.domain.ParsePlatformInputUseCase
import top.mcxiafeng.badger.ocr.AiOcrConfig
import top.mcxiafeng.badger.ocr.AiOcrService
import top.mcxiafeng.badger.ocr.AiOcrServiceResult
import top.mcxiafeng.badger.ocr.ExtractedContactInfo

private const val TAG = "ScannerPhotoTester"

internal data class ScannerPhotoResult(
    val codes: List<String>,
    val info: ExtractedContactInfo? = null,
    val error: String? = null,
)

/** 相册和多码拍照复用同一条授权链。只把已授权的本次图文交给 AI。 */
internal suspend fun processScannerPhoto(
    context: Context,
    bitmap: Bitmap,
    parseInput: ParsePlatformInputUseCase,
): ScannerPhotoResult {
    var codes = emptyList<String>()
    var text = ""
    return try {
        currentCoroutineContext().ensureActive()
        if (!AiOcrConfig.isAiOcrEnabled(context)) {
            Log.d(TAG, "未启用文字识别，仅识别本机二维码")
            codes = detectQrCodesFromBitmap(context, bitmap)
            currentCoroutineContext().ensureActive()
            return ScannerPhotoResult(codes)
        }
        val bounds = detectQrCodesWithBounds(bitmap)
        codes = bounds.map { it.content }
        currentCoroutineContext().ensureActive()
        text = recognizeMaskedText(bitmap, bounds)
        currentCoroutineContext().ensureActive()
        val result = recognizeAuthorizedPhoto(context, bitmap, text) ?: run {
            Log.d(TAG, "拍照仅使用本机文字和二维码，码数=${codes.size}")
            return ScannerPhotoResult(codes, localPhotoText(text, parseInput))
        }
        when (result) {
            is AiOcrServiceResult.Success -> {
                Log.d(TAG, "拍照文字识别完成，码数=${codes.size}")
                ScannerPhotoResult(codes, result.data.toExtractedContactInfo(result.rawText))
            }
            is AiOcrServiceResult.Error -> {
                Log.e(TAG, "文字识别服务返回错误，保留本机结果")
                ScannerPhotoResult(codes, localPhotoText(text, parseInput), result.message)
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        currentCoroutineContext().ensureActive()
        Log.e(TAG, "处理拍照结果失败，异常=${error.javaClass.simpleName}")
        ScannerPhotoResult(codes, localPhotoText(text, parseInput))
    }
}

/** 主动提交图片只使用 OCR 自身的授权，识别出的平台还需单独通过 ScannerPreview 校验。 */
internal suspend fun recognizeAuthorizedPhoto(context: Context, bitmap: Bitmap, text: String): AiOcrServiceResult? {
    fun authorized() = AiOcrConfig.isAiOcrEnabled(context) && AiOcrConfig.isPrivacyAgreed(context) &&
        AiOcrConfig.isConfigured(context)
    currentCoroutineContext().ensureActive()
    if (!authorized()) return null
    val result = when {
        AiOcrConfig.hasVisionModel(context) -> AiOcrService.recognizeImageWithFallback(context, bitmap)
        text.isNotBlank() -> AiOcrService.recognizeFromTextWithFallback(context, text)
        else -> AiOcrServiceResult.Error("未识别到文字")
    }
    currentCoroutineContext().ensureActive()
    return result.takeIf { authorized() }
}

internal fun localPhotoText(text: String, parseInput: ParsePlatformInputUseCase): ExtractedContactInfo? {
    if (text.isBlank()) return null
    if (text.contains("BEGIN:VCARD")) return parseLocalContent(text)
    val fields = linkedMapOf<String, String>()
    for (line in text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }) {
        for ((key, value) in localScanInfo(line, parseInput).toFieldValues()) {
            var index = 0
            var field = key
            while (field in fields && fields[field] != value) field = "${key}_${++index}"
            fields[field] = value
        }
    }
    if (fields.isEmpty()) return null
    Log.d(TAG, "本机文字提取字段数=${fields.size}")
    return ExtractedContactInfo(phone = fields.remove("phone"), email = fields.remove("email"),
        rawText = text, platforms = fields)
}

/** ML Kit 任务可能晚于弹窗取消才结束，临时遮罩在任务结束后释放，原始预览由 UI 持有。 */
private suspend fun recognizeMaskedText(bitmap: Bitmap, bounds: List<QrCodeWithBounds>): String =
    suspendCancellableCoroutine { continuation ->
        val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        var masked = bitmap
        fun release() {
            try {
                recognizer.close()
            } finally {
                if (masked !== bitmap) masked.recycle()
            }
        }
        try {
            masked = maskQrRegions(bitmap, bounds)
            recognizer.process(InputImage.fromBitmap(masked, 0)).addOnCompleteListener { task ->
                try {
                    if (!continuation.isActive) return@addOnCompleteListener
                    if (task.isCanceled) {
                        continuation.cancel(CancellationException("OCR cancelled"))
                    } else if (task.isSuccessful) {
                        Log.d(TAG, "本机文字识别完成，文本块数=${task.result.textBlocks.size}")
                        continuation.resume(task.result.text)
                    } else {
                        Log.e(TAG, "本机文字识别失败，异常=${task.exception?.javaClass?.simpleName}")
                        continuation.resume("")
                    }
                } finally {
                    release()
                }
            }
        } catch (error: Exception) {
            release()
            throw error
        }
    }
