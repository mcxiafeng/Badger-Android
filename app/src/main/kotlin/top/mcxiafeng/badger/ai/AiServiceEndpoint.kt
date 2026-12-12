package top.mcxiafeng.badger.ai

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.RequestBody
import top.mcxiafeng.badger.ai.AiTagGenerator.AuthorizationTarget
import java.security.MessageDigest
import java.util.UUID

/** 一次配置快照。账号、完整请求地址、模型和密钥均参与校验，绝不把路径或凭据带进展示层。 */
internal class AiServiceEndpoint private constructor(
    val scopeKey: String,
    private val url: HttpUrl,
    private val apiKey: String,
    val target: AuthorizationTarget,
) {
    fun request(body: RequestBody): Request = builder().post(body).build()

    fun modelsRequest(path: String): Request {
        val base = url.encodedPath.removeSuffix(path.trim()).trimEnd('/')
        return builder().url(url.newBuilder().encodedPath("$base/models").build()).build()
    }

    private fun builder() = Request.Builder().url(url).header("Authorization", "Bearer $apiKey")

    /** 每次同意都使用新的随机数，撤销前捕获的任务不能因重新授权而恢复。 */
    fun newGrant(): String {
        val nonce = UUID.randomUUID().toString()
        return "$nonce\n${digest(nonce, target.fingerprint)}"
    }

    fun authorizedBy(grant: String): AiServiceEndpoint? {
        val nonce = grant.substringBefore('\n')
        if (!NONCE.matches(nonce)) return null
        val proof = digest(nonce, target.fingerprint)
        if (grant != "$nonce\n$proof") return null
        return AiServiceEndpoint(scopeKey, url, apiKey, target.copy(fingerprint = proof))
    }

    companion object {
        private val NONCE = Regex("[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}")
        private val MODEL = Regex("[a-zA-Z0-9][a-zA-Z0-9._:/@+-]{0,127}")
        private val HEADER_VALUE = Regex("[!-~]+")

        fun configured(
            scopeKey: String, endpoint: String, model: String, apiKey: String, purpose: String = "ai-tags-v2",
        ): AiServiceEndpoint? {
            if (scopeKey.isBlank() || !HEADER_VALUE.matches(apiKey) || !MODEL.matches(model)) return null
            if (!endpoint.startsWith("https://", ignoreCase = true) || endpoint.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
            val authority = endpoint.substringAfter("://").substringBefore('/')
            if (authority.isBlank() || '@' in authority) return null
            val url = endpoint.toHttpUrlOrNull() ?: return null
            if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
            if (url.query != null || url.fragment != null) return null
            val origin = url.newBuilder().encodedPath("/").build().toString().trimEnd('/')
            val identity = digest(purpose, scopeKey, url.toString(), model, apiKey)
            return AiServiceEndpoint(scopeKey, url, apiKey, AuthorizationTarget(origin, model, identity))
        }

        private fun digest(vararg values: String): String {
            val input = values.joinToString("") { "${it.length}:$it" }
            return MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }
    }
}
