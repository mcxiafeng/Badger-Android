package top.mcxiafeng.badger.data

import android.app.Application
import android.net.Uri
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class QqMailPtloginTest {
    private val jumpPrefix = "https://ssl.ptlogin2.qq.com/jump?"

    @Test fun oneKeyLoginCarriesAnUnencodedAppCallbackScheme() {
        val url = QqMailPtlogin.qqLoginUrl()
        assertThat(url).startsWith("wtloginmqq://ptlogin/qlogin?p=")
        // iOS 实测：schemacallback 的值不编码客户端才识别，编码后无法启动对应应用。
        assertThat(url).endsWith("&schemacallback=${QqMailPtlogin.CALLBACK_SCHEME}://")
        val jump = Uri.parse(Uri.decode(url.substringAfter("p=").substringBeforeLast("&schemacallback=")))
        assertThat(jump.host).isEqualTo("ssl.ptlogin2.qq.com")
        assertThat(jump.path).isEqualTo("/jump")
        assertThat(jump.getQueryParameter("pt_aid")).isEqualTo("522005705")
        assertThat(jump.getQueryParameter("daid")).isEqualTo("4")
        assertThat(jump.getQueryParameter("u1")).isEqualTo(QqMailPtlogin.S_URL)
    }

    @Test fun callbackWithTheFullJumpAddressIsUsedAsIs() {
        val jump = jumpPrefix + "clientuin=1&clientkey=abc&u1=https%3A%2F%2Fwx.mail.qq.com%2F"
        val embedded = Uri.parse("${QqMailPtlogin.CALLBACK_SCHEME}://callback?p=${Uri.encode(jump)}")
        assertThat(QqMailPtlogin.parseCallback(embedded)).isEqualTo(jump)
    }

    @Test fun iosStyleNullCallbackIsParsedBackIntoAJumpAddress() {
        // iOS 实测回调形如 <scheme>://(null)clientuin=..&clientkey=..。
        val callback = Uri.parse("${QqMailPtlogin.CALLBACK_SCHEME}://(null)clientuin=2821097371&clientkey=xyz")
        val built = QqMailPtlogin.parseCallback(callback)
        assertThat(built).isNotNull()
        val parsed = Uri.parse(built)
        assertThat(parsed.host).isEqualTo("ssl.ptlogin2.qq.com")
        assertThat(parsed.path).isEqualTo("/jump")
        assertThat(parsed.getQueryParameter("clientuin")).isEqualTo("2821097371")
        assertThat(parsed.getQueryParameter("clientkey")).isEqualTo("xyz")
        assertThat(parsed.getQueryParameter("u1")).isEqualTo(QqMailPtlogin.S_URL)
    }

    @Test fun callbackWithoutUsableAuthorizationIsRejected() {
        assertThat(QqMailPtlogin.parseCallback(Uri.parse("${QqMailPtlogin.CALLBACK_SCHEME}://callback"))).isNull()
        assertThat(QqMailPtlogin.parseCallback(Uri.parse("${QqMailPtlogin.CALLBACK_SCHEME}://callback?other=1"))).isNull()
        assertThat(QqMailPtlogin.parseCallback(Uri.parse("${QqMailPtlogin.CALLBACK_SCHEME}://callback?clientkey=k"))).isNull()
        assertThat(QqMailPtlogin.parseCallback(Uri.parse("${QqMailPtlogin.CALLBACK_SCHEME}://callback?clientuin=1"))).isNull()
    }
}
