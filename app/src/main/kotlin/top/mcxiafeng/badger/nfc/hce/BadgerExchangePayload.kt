package top.mcxiafeng.badger.nfc.hce

import org.json.JSONObject
import android.util.Log

/**
 * Badger 私有 AID 互换协议的载荷
 *
 * 碰一碰双方均为 Badger 时，读卡方 SELECT 私有 AID 后，模拟方一次性返回该 JSON，
 * 双方各自把对方的数据落成待保存联系人，完成名片互换。
 *
 * 协议约束：单条 R-APDU 上限 0xFF 字节（ Le=0x00 时可分页，但名片数据远小于 255，
 * 直接限制序列化结果不超过 255 字节，超长截断平台条目）。
 */
data class BadgerExchangePayload(
    val name: String,
    val bio: String?,
    val url: String?
) {
    companion object {
        private const val TAG = "HcePayloadTester"

        /** 私有 AID 前缀 F0（未注册 IDn 范围，免注册）；BADGR 为应用标识 */
        const val AID = "F04241444701"
        const val MAGIC = "badger1"
        private const val MAX_SERIALIZED_BYTES = 220

        fun serialize(payload: BadgerExchangePayload): ByteArray {
            val json = JSONObject().apply {
                put("magic", MAGIC)
                put("name", payload.name)
                put("bio", payload.bio ?: "")
                put("url", payload.url ?: "")
            }
            var bytes = json.toString().toByteArray(Charsets.UTF_8)
            if (bytes.size > MAX_SERIALIZED_BYTES) {
                // 超长时降级为仅名字，名字永远保留
                val minimal = JSONObject().apply {
                    put("magic", MAGIC)
                    put("name", payload.name.take(48))
                }
                bytes = minimal.toString().toByteArray(Charsets.UTF_8)
                Log.w(TAG, "互换载荷超长，已降级为仅名字(${bytes.size}B)")
            }
            return bytes
        }

        fun deserialize(bytes: ByteArray): BadgerExchangePayload? {
            return try {
                val json = JSONObject(String(bytes, Charsets.UTF_8))
                if (json.optString("magic") != MAGIC) {
                    Log.w(TAG, "互换载荷 magic 不匹配，忽略")
                    return null
                }
                BadgerExchangePayload(
                    name = json.optString("name").ifBlank { return null },
                    bio = json.optString("bio").ifBlank { null },
                    url = json.optString("url").ifBlank { null }
                )
            } catch (e: Exception) {
                Log.e(TAG, "互换载荷解析失败", e)
                null
            }
        }
    }
}
