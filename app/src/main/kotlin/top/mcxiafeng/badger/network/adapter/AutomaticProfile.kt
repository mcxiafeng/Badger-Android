package top.mcxiafeng.badger.network.adapter

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 自动补全只使用确定的个人账号与 HTTPS 头像。普通签名没有写入自介的资格。 */
class AutomaticProfile(
    val accepts: (String) -> Boolean,
    private val avatarDomain: String,
    val hasIntroduction: Boolean = false,
    private val fallback: ((String) -> String)? = null,
    private val alternateLink: ((String) -> String?)? = null,
) {
    /** 模板之外的个人名片格式只在对应平台声明。 */
    fun linkedAccount(raw: String): String? = alternateLink?.invoke(raw)?.takeIf(accepts)

    fun avatar(account: String, raw: String?): String? {
        if (raw.isNullOrBlank() || raw == fallback?.invoke(account)) return null
        val url = raw.toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.port != HttpUrl.defaultPort(url.scheme)) return null
        if (url.host != avatarDomain && !url.host.endsWith(".$avatarDomain")) return null
        return url.toString()
    }
}
