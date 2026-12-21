package top.mcxiafeng.badger.data

import android.net.Uri

/**
 * QQ 邮箱 ptlogin 一键登录契约：应用参数、拉起地址与回调解析。参数取自 mail.qq.com 官方登录页与
 * ptlogin 官方脚本。
 *
 * 登录链路：[qqLoginUrl] 拉起手机 QQ / TIM → 用户确认授权 → 客户端按 schemacallback 打开本应用
 * `badgerqq://` 回调（iOS 实测格式为 `<scheme>://(null)授权参数`，故不编码、宽容解析）→
 * [parseCallback] 取出 clientkey 并重构 jump 地址 → OkHttp 静默跟随跳转链取得 sid。
 */
internal object QqMailPtlogin {
    const val APPID = 522005705L
    const val DAID = 4L

    /** 登录成功后的跳转模板（QQ 邮箱官方登录页原值）。 */
    const val S_URL = "https://wx.mail.qq.com/list/readtemplate?name=login_jump.html&target="

    /** 登录链允许落地并读取 sid 的域（含经典版 cgi 域 ssl.mail.qq.com）。 */
    val MAIL_HOSTS = setOf("mail.qq.com", "wx.mail.qq.com", "set.mail.qq.com", "ssl.mail.qq.com")

    /** 本应用注册的授权回调 scheme。 */
    const val CALLBACK_SCHEME = "badgerqq"

    /** 拉起手机 QQ / TIM 的一键登录地址。schemacallback 的值按 iOS 实测不编码，否则客户端不识别。 */
    fun qqLoginUrl(): String {
        val jump = "https://ssl.ptlogin2.qq.com/jump?u1=${Uri.encode(S_URL)}" +
            "&pt_report=1&pt_aid=$APPID&daid=$DAID&keyindex=$KEY_INDEX&ptlang=$PTLANG"
        // 值不编码：客户端以原样字符串打开它，编码后的 scheme 无法启动。
        return "wtloginmqq://ptlogin/qlogin?p=${Uri.encode(jump)}&schemacallback=$CALLBACK_SCHEME://"
    }

    /** 从客户端回调里取授权结果，重构 jump 地址：优先认参数值里的完整 jump；其次用 clientkey+clientuin 拼回。 */
    fun parseCallback(url: Uri): String? {
        val jump = url.queryParameterNames.firstNotNullOfOrNull { name ->
            url.getQueryParameter(name)?.takeIf { it.startsWith(JUMP_PREFIX) }
        }
        if (jump != null) return jump
        // iOS 实测回调形如 badgerqq://(null)clientuin=..&clientkey=..，括号不是合法 host，改按文本解析。
        val params = url.toString().substringAfter("$CALLBACK_SCHEME://", "")
            .removePrefix(NULL_MARK).removePrefix(QUERY_MARK).substringBefore("#")
        val query = Uri.parse("https://$CALLBACK_HOST/?$params")
        val key = query.getQueryParameter(CLIENT_KEY_PARAM)?.takeIf { it.isNotBlank() } ?: return null
        val uin = query.getQueryParameter(CLIENT_UIN_PARAM)?.takeIf { it.isNotBlank() } ?: return null
        return "$JUMP_PREFIX?clientuin=$uin&clientkey=${Uri.encode(key)}" +
            "&u1=${Uri.encode(S_URL)}&pt_report=1&pt_aid=$APPID&daid=$DAID&keyindex=$KEY_INDEX&ptlang=$PTLANG"
    }

    /** 校验 https 授权回调：host/path 精确匹配 + clientkey 非空 + u1（可能双重编码）域在白名单。 */
    fun isHttpsCallback(url: Uri): Boolean {
        if (url.scheme != "https" || url.host != CALLBACK_HOST) return false
        if (url.path != CALLBACK_PATH) return false
        if (url.getQueryParameter(CLIENT_KEY_PARAM).isNullOrBlank()) return false
        return u1Host(url) in MAIL_HOSTS + CALLBACK_HOST
    }

    /** u1 可能被双重 URL 编码，逐层解码后取 host。 */
    private fun u1Host(url: Uri): String? {
        var value = url.getQueryParameter("u1") ?: return null
        repeat(DECODE_PASSES) {
            val decoded = Uri.decode(value)
            if (decoded == value) return@repeat
            value = decoded
        }
        return Uri.parse(value).host
    }

    private const val CALLBACK_HOST = "ssl.ptlogin2.qq.com"
    private const val CALLBACK_PATH = "/jump"
    private const val JUMP_PREFIX = "https://$CALLBACK_HOST$CALLBACK_PATH"
    private const val CLIENT_KEY_PARAM = "clientkey"
    private const val CLIENT_UIN_PARAM = "clientuin"
    private const val KEY_INDEX = 19
    private const val PTLANG = 2052
    private const val NULL_MARK = "(null)"
    private const val QUERY_MARK = "?"
    private const val DECODE_PASSES = 2
}
