package top.mcxiafeng.badger.data

import android.net.Uri
import android.util.Log
import com.google.gson.JsonParser
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import javax.inject.Inject

/** 用客户端授权得到的 jump 地址（带 clientkey）静默完成 ptlogin 跳转链，产出 QQ 邮箱会话。全程不展示网页。 */
class QqMailLoginChain @Inject constructor(
    private val base: OkHttpClient,
) {
    class LoginFailed(message: String) : Exception(message)

    /** 逐跳跟随 jump 之后的 302（跳转上限保护），落地 QQ 邮箱域并取得 sid 时停止。cookie 只留在本次内存实例里。 */
    fun exchange(scopeKey: String, jumpUrl: String): QqMailCredentials {
        val jar = MemoryCookieJar()
        val client = base.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(jar)
            .build()
        var url = jumpUrl.toHttpUrl()
        try {
            repeat(MAX_HOPS) { hop ->
                sidFromUrl(url)?.let { sid ->
                    Log.d(TAG, "登录链完成，共 ${hop + 1} 跳，host=${url.host}")
                    return credentials(scopeKey, jar, sid)
                }
                val request = Request.Builder().url(url).header("Referer", PTLOGIN_REFERER).build()
                client.newCall(request).execute().use { response ->
                    val location = response.header("Location")
                    if (location == null) {
                        // 新版邮箱落地页是 200，会话票据需要按官方 login_jump 脚本的方式兑换：
                        // POST login/login（body 携带 p_uin 与 p_skey），成功后跟随返回的地址。
                        val sid = sidFromCookies(jar)
                        if (sid != null) {
                            Log.d(TAG, "登录链完成，落地页取到会话，host=${url.host}")
                            return credentials(scopeKey, jar, sid)
                        }
                        val next = redeemSession(client, jar)
                        if (next != null) {
                            Log.d(TAG, "会话兑换成功，继续跟随返回地址")
                            url = next.toHttpUrl()
                            return@repeat
                        }
                        // 诊断：只记录 cookie 名与页面摘要，不记录任何票据值。
                        val names = jar.loadForRequest("https://wx.mail.qq.com/".toHttpUrl()).joinToString(",") { it.name }
                        val page = response.body?.string().orEmpty()
                        Log.e(TAG, "落地页无票据：cookies=[$names]")
                        Log.e(TAG, "落地页摘要：${page.replace(Regex("\\s+"), " ").take(600)}")
                        throw LoginFailed("落地页没有会话票据（第 ${hop + 1} 跳，host=${url.host}，code=${response.code}）")
                    }
                    val next = response.request.url.resolve(location)
                        ?: throw LoginFailed("跳转地址无法解析（第 ${hop + 1} 跳，host=${url.host}）")
                    Log.d(TAG, "登录链第 ${hop + 1} 跳：${url.host} → ${next.host}（code=${response.code}）")
                    url = next
                }
            }
        } catch (error: IOException) {
            Log.e(TAG, "登录链网络失败，类型=${error.javaClass.simpleName}")
            throw LoginFailed("登录链网络失败")
        }
        throw LoginFailed("跳转链超出 $MAX_HOPS 跳")
    }

    /** sid 在落地页地址的 query（或 hash）里时直接取。 */
    private fun sidFromUrl(url: HttpUrl): String? {
        if (url.host !in QqMailPtlogin.MAIL_HOSTS) return null
        return url.queryParameter(SID_PARAM) ?: SID_IN_URL.find(url.toString())?.groupValues?.get(1)
    }

    /** 落地页 cookie 里的会话票据：形如「uid&sid」，取 & 后半段；xm_sid 优先，其次老版 sid。 */
    private fun sidFromCookies(jar: MemoryCookieJar): String? {
        val cookies = jar.loadForRequest("https://wx.mail.qq.com/".toHttpUrl())
        val sid = (cookies.firstOrNull { it.name == XM_SID } ?: cookies.firstOrNull { it.name == SID_PARAM })
            ?.value?.substringAfter('&', "")?.trim()
        return sid?.takeIf { it.isNotEmpty() && it.length <= MAX_SID_LENGTH && it.none(Char::isWhitespace) }
    }

    /**
     * 按 wx.mail.qq.com 官方 login_jump 脚本兑换会话：POST login/login，body 携带 p_uin 与 p_skey，
     * 成功时响应 JSON 的 head.location 是带会话的落点；失败（含风控清除票据）返回 null。
     */
    private fun redeemSession(client: OkHttpClient, jar: MemoryCookieJar): String? {
        val cookies = jar.loadForRequest("https://wx.mail.qq.com/".toHttpUrl())
        val pUin = cookies.firstOrNull { it.name == P_UIN }?.value ?: return null
        val pSkey = cookies.firstOrNull { it.name == P_SKEY }?.value ?: return null
        val filter = Uri.encode("{\"timestamp\":${System.currentTimeMillis()},\"nonce\":\"${nonce()}\"}")
        val body = "filter_param=$filter&p_uin=$pUin&p_skey=$pSkey&auth_type=3"
        val url = "https://wx.mail.qq.com/login/login?ss=0&ds=${nonce()}&qq_target=&delegate_url=&return_target=&sid="
        val request = Request.Builder()
            .url(url)
            .header("Content-Type", FORM_CONTENT_TYPE)
            .header("Origin", MAIL_ORIGIN)
            .header("Referer", "$MAIL_ORIGIN/list/readtemplate?name=login_jump.html")
            .post(body.toRequestBody(null))
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                val json = runCatching { JsonParser.parseString(text) }.getOrNull() ?: return null
                val head = json.asJsonObject.getAsJsonObject("head") ?: return null
                if (head.get("ret")?.asInt != 0) {
                    Log.e(TAG, "会话兑换失败：ret=${head.get("ret")}")
                    return null
                }
                head.get("location")?.takeIf { it.isJsonPrimitive }?.asString?.let(::absoluteMailUrl)
            }
        } catch (error: IOException) {
            Log.e(TAG, "会话兑换网络失败，类型=${error.javaClass.simpleName}")
            null
        }
    }

    /** 兑换返回的落点可能是绝对地址、相对路径或带引号的地址（官方脚本用 slice 去引号）。 */
    private fun absoluteMailUrl(location: String): String {
        val trimmed = location.trim().removeSurrounding("\"")
        return when {
            trimmed.startsWith("http") -> trimmed
            trimmed.startsWith("/") -> "$MAIL_ORIGIN$trimmed"
            else -> "$MAIL_ORIGIN/$trimmed"
        }
    }

    /** 16 位数字随机串：ptlogin 脚本用于 filter_param 与 ds 的临时值。 */
    private fun nonce(): String = (1_000_000_000_000_000L..9_999_999_999_999_999L).random().toString()

    private fun credentials(scopeKey: String, jar: MemoryCookieJar, sid: String): QqMailCredentials {
        // 优先取经典版 cgi 域的 cookie；通讯录接口请求 mail.qq.com 时同域 cookie 会随请求带上。
        val cookie = (jar.loadForRequest("https://ssl.mail.qq.com/".toHttpUrl()) +
            jar.loadForRequest("https://mail.qq.com/".toHttpUrl()))
            .distinctBy { it.name + it.domain + it.path }
            .joinToString("; ") { "${it.name}=${it.value}" }
        return QqMailCredentials(scopeKey, cookie, sid)
    }

    /** 只在本次登录链内收集 cookie；不落盘、不共享给其他请求。 */
    private class MemoryCookieJar : CookieJar {
        private val store = mutableListOf<Cookie>()

        @Synchronized
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            store.removeAll { old -> cookies.any { it.name == old.name && it.domain == old.domain && it.path == old.path } }
            store.addAll(cookies)
        }

        @Synchronized
        override fun loadForRequest(url: HttpUrl): List<Cookie> = store.filter { it.matches(url) }
    }

    private companion object {
        const val TAG = "QqMailLoginChainTester"
        const val MAX_HOPS = 12
        const val SID_PARAM = "sid"
        const val XM_SID = "xm_sid"
        const val P_UIN = "p_uin"
        const val P_SKEY = "p_skey"
        const val MAX_SID_LENGTH = 512
        const val NONCE_LENGTH = 16
        const val PTLOGIN_REFERER = "https://xui.ptlogin2.qq.com/"
        const val MAIL_ORIGIN = "https://wx.mail.qq.com"
        const val FORM_CONTENT_TYPE = "application/x-www-form-urlencoded"
        val SID_IN_URL = Regex("[#&?]sid=([^&#\\s]+)")
    }
}
