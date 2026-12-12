package top.mcxiafeng.badger.ai

import android.util.Log
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.coroutines.CancellationException
import top.mcxiafeng.badger.ai.AiTagRequestBuilder.ParsedTag
import java.math.BigDecimal

/** 调用方可安全展示固定错误消息。不要附带服务商响应、原始解析异常或请求参数。 */
class AiTagException(message: String) : RuntimeException(message)

/** 外层允许供应商元数据，内层只接受约定的字段和类型，拒绝截断、歧义及拼接的输出。 */
internal object AiTagResponse {
    const val MAX_RESPONSE_BYTES = 64 * 1024L
    private const val TAG = "AiTagResponseTester"

    fun parseResponse(response: String): List<ParsedTag> {
        val content = document(response) {
            var answer: String? = null
            fields { key ->
                when (key) {
                    "error" -> nextNull()
                    "choices" -> {
                        beginArray()
                        answer = readChoice()
                        endArray()
                    }
                    else -> skipValue()
                }
            }
            requireNotNull(answer)
        }
        return parseContent(content)
    }

    private fun JsonReader.readChoice(): String {
        var content: String? = null
        fields { key ->
            when (key) {
                "finish_reason" -> require(string() == "stop")
                "message" -> fields { field ->
                    when (field) {
                        "role" -> require(string() == "assistant")
                        "content" -> content = string()
                        "refusal", "tool_calls", "function_call" -> nextNull()
                        else -> skipValue()
                    }
                }
                else -> skipValue()
            }
        }
        return requireNotNull(content)
    }

    fun parseContent(content: String): List<ParsedTag> = document(content) {
        beginObject()
        require(nextName() == "tags")
        beginArray()
        val tags = mutableListOf<ParsedTag>()
        while (hasNext()) {
            var name: String? = null
            var confidence: Float? = null
            fields { key ->
                when (key) {
                    "name" -> name = string()
                    "confidence" -> {
                        require(peek() == JsonToken.NUMBER)
                        val value = nextString().toBigDecimal()
                        require(value in BigDecimal.ZERO..BigDecimal.ONE)
                        confidence = value.toFloat()
                    }
                    else -> error("Unexpected tag field")
                }
            }
            tags += ParsedTag(requireNotNull(name), requireNotNull(confidence))
        }
        endArray()
        endObject()
        tags
    }

    private inline fun JsonReader.fields(read: (String) -> Unit) {
        val seen = mutableSetOf<String>()
        beginObject()
        while (hasNext()) {
            val key = nextName()
            require(seen.add(key))
            read(key)
        }
        endObject()
    }

    private fun JsonReader.string(): String {
        require(peek() == JsonToken.STRING)
        return nextString()
    }

    private inline fun <T> document(text: String, read: JsonReader.() -> T): T = try {
        require(text.length <= MAX_RESPONSE_BYTES)
        JsonReader(text.reader()).use { reader ->
            reader.setStrictness(Strictness.STRICT)
            reader.read().also { require(reader.peek() == JsonToken.END_DOCUMENT) }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "标签响应不符合约定，类型=${e.javaClass.simpleName}")
        throw AiTagException("标签服务返回的内容无效")
    }
}
