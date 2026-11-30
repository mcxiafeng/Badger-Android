package top.mcxiafeng.badger.nfc.hce

import android.net.Uri
import android.util.Log
import org.json.JSONException
import org.json.JSONObject

/** Public fields exchanged over the private AID. */
data class BadgerExchangePayload(val name: String, val bio: String?, val url: String?) {
    companion object {
        private const val TAG = "HcePayloadTester"
        const val AID = BadgerProtocol.AID
        const val MAGIC = BadgerProtocol.MAGIC

        fun serialize(payload: BadgerExchangePayload, maxBytes: Int = BadgerProtocol.MAX_PROFILE_BYTES): ByteArray? {
            val url = payload.url?.takeIf(::isShareUrl)
            if (payload.name.isBlank() && url == null) return null
            val full = encode(payload.name, payload.bio, url)
            if (full.size <= maxBytes) return full

            Log.d(TAG, "名片超过 $maxBytes 字节，缩减可选内容")
            return fitName(payload.name, url, maxBytes) ?: fitName(payload.name, null, maxBytes)
        }

        private fun fitName(name: String, url: String?, maxBytes: Int): ByteArray? {
            val codePoints = name.codePoints().limit(maxBytes.toLong().coerceAtLeast(0)).toArray()
            for (length in codePoints.size downTo 0) {
                val prefix = String(codePoints, 0, length).trimEnd()
                if (prefix.isBlank() && url == null) return null
                val encoded = encode(prefix, null, url)
                if (encoded.size <= maxBytes) return encoded
            }
            return null
        }

        private fun encode(name: String, bio: String?, url: String?): ByteArray = JSONObject().apply {
            put("magic", MAGIC)
            put("name", name)
            if (!bio.isNullOrBlank()) put("bio", bio)
            if (!url.isNullOrBlank()) put("url", url)
        }.toString().encodeToByteArray()

        fun deserialize(bytes: ByteArray): BadgerExchangePayload? = try {
            val json = JSONObject(bytes.decodeToString(throwOnInvalidSequence = true))
            val name = json.optString("name")
            val url = json.optString("url").takeIf(::isShareUrl)
            if (json.optString("magic") == MAGIC && (name.isNotBlank() || url != null)) {
                BadgerExchangePayload(name, json.optString("bio").ifBlank { null }, url)
            } else null
        } catch (e: JSONException) {
            Log.d(TAG, "名片 JSON 格式无效", e)
            null
        } catch (e: CharacterCodingException) {
            Log.d(TAG, "名片编码无效", e)
            null
        }

        fun isShareUrl(value: String): Boolean {
            val uri = Uri.parse(value)
            return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
        }
    }
}
