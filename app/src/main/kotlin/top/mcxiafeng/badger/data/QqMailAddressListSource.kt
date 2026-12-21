package top.mcxiafeng.badger.data

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.util.UUID
import javax.inject.Inject

/** 用登录页交付的 QQ 邮箱会话在线拉取通讯录，并走与文件导入相同的解析链。凭据只在本次调用内使用。 */
class QqMailAddressListSource @Inject constructor(
    private val client: OkHttpClient,
    private val scope: AccountScope,
    private val accountStore: AccountStore,
) {
    suspend fun fetch(credentials: QqMailCredentials): QqSourceBatch {
        val jobContext = currentCoroutineContext()
        val checkActive: () -> Unit = {
            jobContext.ensureActive()
            if (scope.key != accountStore.current().key) throw QqImportFileException(QqImportFileError.SCOPE_CHANGED)
        }
        try {
            return runInterruptible(Dispatchers.IO) {
                checkActive()
                val text = download(credentials, checkActive)
                checkActive()
                val parsed = parse(text, checkActive)
                checkActive()
                QqSourceBatch(scope.key, UUID.randomUUID().toString(), SOURCE_NAME, parsed.entries, parsed.report)
            }
        } catch (error: CancellationException) {
            Log.d(TAG, "Address list fetch cancelled")
            throw error
        } catch (error: Exception) {
            jobContext.ensureActive()
            // 请求异常和解析器消息都可能包含 cookie 或响应内容，只记录类别。
            val failure = when (error) {
                is QqImportFileException -> error
                is CharacterCodingException -> QqImportFileException(QqImportFileError.INVALID_FORMAT)
                is IOException -> QqImportFileException(QqImportFileError.MAIL_FETCH_FAILED)
                else -> QqImportFileException(QqImportFileError.INVALID_FORMAT)
            }
            Log.e(TAG, "Address list fetch failed (${failure.reason}, ${error.javaClass.simpleName})")
            throw failure
        }
    }

    /** 接口形态来自 wx.mail.qq.com 网页邮箱抓包：POST 表单，会话 cookie 加 body 内的 sid。 */
    private fun download(credentials: QqMailCredentials, checkActive: () -> Unit): String {
        if (credentials.scopeKey != scope.key) throw QqImportFileException(QqImportFileError.SCOPE_CHANGED)
        val sid = credentials.sid.takeIf { it.isNotEmpty() && it.length <= MAX_SID_LENGTH && it.none(Char::isWhitespace) }
            ?: throw QqImportFileException(QqImportFileError.INVALID_FORMAT)
        val body = "sort_type=1&sort_direction=1&skip_qqfriend=0&include_mailcontactgroup=1" +
            "&language=zh&r=${System.nanoTime()}&sid=$sid"
        val request = Request.Builder()
            .url(ADDRESS_LIST_URL)
            .header("Cookie", credentials.cookie)
            .header("Origin", MAIL_ORIGIN)
            .header("Referer", "$MAIL_ORIGIN/")
            .header("Content-Type", FORM_CONTENT_TYPE)
            .post(body.toRequestBody(null))
            .build()
        Log.d(TAG, "Requesting QQ mail address list")
        // 不跟随重定向：通讯录接口应直接返回 JSON；重定向只会把登录 cookie 带往其他域。
        client.newBuilder().followRedirects(false).followSslRedirects(false).build()
            .newCall(request).execute().use { response ->
                if (response.code != HTTP_OK) throw QqImportFileException(QqImportFileError.MAIL_LIST_UNAVAILABLE)
                val text = response.body?.byteStream()?.use { it.readLimitedUtf8(checkActive) }
                    ?: throw QqImportFileException(QqImportFileError.MAIL_LIST_UNAVAILABLE)
                // 会话失效时邮箱返回登录页 HTML 而不是通讯录 JSON。
                if (!text.trimStart().startsWith('{')) {
                    Log.d(TAG, "通讯录响应不是 JSON，登录态可能已失效")
                    throw QqImportFileException(QqImportFileError.MAIL_LIST_UNAVAILABLE)
                }
                return text
            }
    }

    private fun parse(text: String, checkActive: () -> Unit): QAuxvFriendImporter.Parsed {
        try {
            return QAuxvFriendImporter.parseValidated(text, checkActive)
        } catch (error: CancellationException) {
            throw error
        } catch (error: RuntimeException) {
            Log.e(TAG, "Invalid address list response (${error.javaClass.simpleName})")
            throw QqImportFileException(QqImportFileError.INVALID_FORMAT)
        }
    }

    private companion object {
        const val TAG = "QqMailAddressListSourceTester"
        const val SOURCE_NAME = "QQ 邮箱通讯录"
        const val HTTP_OK = 200
        const val MAX_SID_LENGTH = 512
        const val ADDRESS_LIST_URL = "https://wx.mail.qq.com/addr/addrlist"
        const val MAIL_ORIGIN = "https://wx.mail.qq.com"
        const val FORM_CONTENT_TYPE = "application/x-www-form-urlencoded"
    }
}
