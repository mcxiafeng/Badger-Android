package top.mcxiafeng.badger.network

import android.app.Application
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import top.mcxiafeng.badger.utils.HttpUtil

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ContactNetworkResolverTest {

    // ========== extractBiliUid ==========

    @Test
    fun extractBiliUid_validUrl_returnsUid() {
        val result = PlatformNetworkMethods.extractBiliUid("https://space.bilibili.com/12345")
        assertThat(result).isEqualTo("12345")
    }

    @Test
    fun extractBiliUid_httpUrl_returnsUid() {
        val result = PlatformNetworkMethods.extractBiliUid("http://space.bilibili.com/67890")
        assertThat(result).isEqualTo("67890")
    }

    @Test
    fun extractBiliUid_urlWithExtraPath_returnsUid() {
        val result = PlatformNetworkMethods.extractBiliUid("https://space.bilibili.com/12345/favlist")
        assertThat(result).isEqualTo("12345")
    }

    @Test
    fun extractBiliUid_invalidUrl_returnsNull() {
        val result = PlatformNetworkMethods.extractBiliUid("https://www.bilibili.com/video/BV12345")
        assertThat(result).isNull()
    }

    @Test
    fun extractBiliUid_nonNumericId_returnsNull() {
        val result = PlatformNetworkMethods.extractBiliUid("https://space.bilibili.com/abc")
        assertThat(result).isNull()
    }

    @Test
    fun publicCardsMustMatchTheRequestedAccountAndOnlyPersonalGitHubBiosAreUsable() = runTest {
        mockkObject(HttpUtil)
        try {
            val bili = "https://space.bilibili.com/75001"
            val github = "https://github.com/fixture-account"
            val valid = """{"code":0,"data":{"card":{"mid":75001,"name":"示例用户","sign":"随手写的签名"}}}"""
            val user = """{"login":"fixture-account","type":"User","name":"样例","bio":"我是插画师"}"""
            coEvery { HttpUtil.get(any(), headers = any()) } returnsMany listOf(
                valid, valid.replace("75001", "75002"), user, user.replace("User", "Organization"),
                user.replace("fixture-account", "wrong-account"),
            )
            val matched = ContactNetworkResolver.getResultInfo(bili, type = ContactType.Bilibili)
            assertThat(matched?.contactMap?.get("bilibili")).isEqualTo("75001")
            assertThat(ContactNetworkResolver.getResultInfo(bili, type = ContactType.Bilibili)).isNull()
            val personal = ContactNetworkResolver.getResultInfo(github, type = ContactType.GitHub)
            assertThat(personal?.description).isEqualTo("我是插画师")
            repeat(2) {
                assertThat(ContactNetworkResolver.getResultInfo(github, type = ContactType.GitHub)?.description).isEmpty()
            }
        } finally {
            unmockkObject(HttpUtil)
        }
    }

    @Test
    fun profileRequestsDisableRedirectsAndRespectTimeoutWithoutChangingOtherHosts() {
        val base = OkHttpClient.Builder().followRedirects(true).followSslRedirects(true).build()
        val timeoutMs = 4_000L
        fun client(host: String) = HttpUtil.clientFor(Request.Builder().url("https://$host/").build(), timeoutMs, base)

        for (host in listOf("xiaoapi.cn", "qlogo.cn", "q2.qlogo.cn", "api.bilibili.com", "api.github.com")) {
            val restricted = client(host)
            assertThat(restricted.followRedirects).isFalse()
            assertThat(restricted.followSslRedirects).isFalse()
            assertThat(restricted.callTimeoutMillis).isEqualTo(timeoutMs.toInt())
        }
        assertThat(client("qlogo.cn.example.com").followRedirects).isTrue()
        assertThat(client("qm.qq.com").followSslRedirects).isTrue()
    }

    @Test
    fun malformedLinksAndAvatarFailuresDoNotLogInputOrExceptionMessages() = runTest {
        val marker = "sensitive-test-marker"
        // 不支持的协议在构造请求时失败，无需连接服务器。
        val link = "invalid://qm.qq.com/q/$marker"
        ShadowLog.clear()
        assertThat(ContactNetworkResolver.getResultInfo(link, type = ContactType.QQ)).isNull()
        assertThat(HttpUtil.downloadBitmap("invalid://q1.qlogo.cn/g?nk=$marker")).isNull()

        val failures = ShadowLog.getLogsForTag("HttpUtilTester")
        assertThat(failures).isNotEmpty()
        assertThat(failures.all { it.throwable == null }).isTrue()
        val logs = ShadowLog.getLogs().joinToString { "${it.msg} ${it.throwable}" }
        assertThat(logs).doesNotContain(marker)
    }

    // ========== extractQQCodeFromUrl ==========

    @Test
    fun extractQQCodeFromUrl_qzoneUrl_returnsCode() {
        val result = PlatformNetworkMethods.extractQQCodeFromUrl("https://qzone.qq.com/123456789")
        assertThat(result).isEqualTo("123456789")
    }

    @Test
    fun extractQQCodeFromUrl_uinParam_returnsCode() {
        val result = PlatformNetworkMethods.extractQQCodeFromUrl("https://example.com?uin=123456789")
        assertThat(result).isEqualTo("123456789")
    }

    @Test
    fun extractQQCodeFromUrl_trailingDigits_returnsCode() {
        val result = PlatformNetworkMethods.extractQQCodeFromUrl("https://some.qq.com/1234567/")
        assertThat(result).isEqualTo("1234567")
    }

    @Test
    fun extractQQCodeFromUrl_noMatch_returnsNull() {
        val result = PlatformNetworkMethods.extractQQCodeFromUrl("https://example.com/no-qq-here")
        assertThat(result).isNull()
    }

    // ========== extractTwitterUsername ==========

    @Test
    fun extractTwitterUsername_xUrl_returnsUsername() {
        val result = PlatformNetworkMethods.extractTwitterUsername("https://x.com/elonmusk")
        assertThat(result).isEqualTo("elonmusk")
    }

    @Test
    fun extractTwitterUsername_twitterUrl_returnsUsername() {
        val result = PlatformNetworkMethods.extractTwitterUsername("https://twitter.com/elonmusk")
        assertThat(result).isEqualTo("elonmusk")
    }

    @Test
    fun extractTwitterUsername_pureUsername_returnsUsername() {
        val result = PlatformNetworkMethods.extractTwitterUsername("elonmusk")
        assertThat(result).isEqualTo("elonmusk")
    }

    @Test
    fun extractTwitterUsername_tooLong_returnsNull() {
        val result = PlatformNetworkMethods.extractTwitterUsername("a".repeat(16))
        assertThat(result).isNull()
    }

    @Test
    fun extractTwitterUsername_invalidChars_returnsNull() {
        val result = PlatformNetworkMethods.extractTwitterUsername("user-name!")
        assertThat(result).isNull()
    }

    // ========== toContactAndInfo ==========

    @Test
    fun toContactAndInfo_buildsContactAndExtractedInfo() {
        val result = NetworkResolveResult(
            nickname = "张三",
            description = "测试签名",
            avatarUrl = "https://example.com/avatar.jpg",
            contactMap = mutableMapOf("qq" to "123456"),
            type = ContactType.QQ
        )
        val (contact, info) = ContactNetworkResolver.toContactAndInfo(result, "raw_content")

        assertThat(contact.name).isEqualTo("张三")
        assertThat(contact.avatarUrl).isEqualTo("https://example.com/avatar.jpg")
        assertThat(contact.note).isEqualTo("测试签名")
        assertThat(info.name).isEqualTo("张三")
        assertThat(info.platforms).containsEntry("qq", "123456")
    }

    @Test
    fun toContactAndInfo_blankNickname_usesDefaultName() {
        val result = NetworkResolveResult(
            nickname = "",
            description = "",
            avatarUrl = "",
            contactMap = mutableMapOf(),
            type = ContactType.QQ
        )
        val (contact, _) = ContactNetworkResolver.toContactAndInfo(result, "raw")
        assertThat(contact.name).isEqualTo("未知联系人")
    }

    @Test
    fun toContactAndInfo_includesGroupPlatforms() {
        val result = NetworkResolveResult(
            nickname = "测试群",
            description = "",
            avatarUrl = "",
            contactMap = mutableMapOf("qqGroup" to "987654321", "telegramGroup" to "testgroup"),
            type = ContactType.QQGroup
        )
        val (_, info) = ContactNetworkResolver.toContactAndInfo(result, "raw")
        assertThat(info.platforms).containsEntry("qqGroup", "987654321")
        assertThat(info.platforms).containsEntry("telegramGroup", "testgroup")
    }

    @Test
    fun toContactAndInfo_blankValuesExcludedFromPlatforms() {
        val result = NetworkResolveResult(
            nickname = "张三",
            description = "",
            avatarUrl = "",
            contactMap = mutableMapOf("qq" to "", "bilibili" to "   "),
            type = ContactType.QQ
        )
        val (_, info) = ContactNetworkResolver.toContactAndInfo(result, "raw")
        assertThat(info.platforms).doesNotContainKey("qq")
    }
}