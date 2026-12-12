package top.mcxiafeng.badger.network

import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.domain.LoadPlatformProfileUseCase
import top.mcxiafeng.badger.domain.ResolvePlatformEntryUseCase
import top.mcxiafeng.badger.utils.HttpUtil

class QqProfileLookupTest {
    private val resolver = ResolvePlatformEntryUseCase()
    private val account = PlatformEntry(value = QQ)

    @Before
    fun setUp() {
        mockkObject(HttpUtil)
        coEvery { HttpUtil.get(any()) } returns PROFILE_RESPONSE
    }

    @After
    fun tearDown() {
        unmockkObject(HttpUtil)
    }

    @Test
    fun importUsesOnlyExplicitNumberAndFetchesAllFieldsOnce() = runTest {
        val input = account.copy(originalLink = QM_FRIEND_LINK, jumpLink = QM_FRIEND_LINK,
            displayName = "已有备注", avatarUrl = FALLBACK_AVATAR)
        val profile = checkNotNull(resolver.resolveProfile("qq", input))

        assertThat(profile.entry).isEqualTo(account.copy(displayName = "测试\"昵称\"", avatarUrl = PROFILE_AVATAR))
        assertThat(profile.signature).isEqualTo("空间简介")
        coVerify(exactly = 1) { HttpUtil.get(PROFILE_URL) }
        coVerify(exactly = 1) { HttpUtil.get(any()) }
    }

    @Test
    fun invalidOrMissingNumberNeverFallsBackToLookingUpTheLink() = runTest {
        for (value in listOf(null, "012345", "1234", "123456789012", "１２３４５", "$QQ&extra=1", QQ_LINK)) {
            assertThat(resolver.resolveProfile("qq", PlatformEntry(value = value, originalLink = QM_FRIEND_LINK))).isNull()
        }
        coVerify(exactly = 0) { HttpUtil.get(any()) }
    }

    @Test
    fun conflictingAccountOrAvatarIdentifierRejectsTheWholeProfile() = runTest {
        for (response in listOf(
            PROFILE_RESPONSE.replace("\"qq\": \"$QQ\"", "\"qq\": 987654321"),
            PROFILE_RESPONSE.replace("\"user_info\":", "\"uin\": \"987654321\", \"user_info\":"),
            PROFILE_RESPONSE.replace("dst_uin=$QQ", "dst_uin=$QQ&dst_uin=987654321"),
            PROFILE_RESPONSE.replace("dst_uin=$QQ", "nk=987654321")
        )) {
            coEvery { HttpUtil.get(PROFILE_URL) } returns response
            assertThat(resolver.resolveProfile("qq", account)).isNull()
        }
    }

    @Test
    fun importKeepsRealAvatarAloneAndFiltersGeneratedNickname() = runTest {
        coEvery { HttpUtil.get(PROFILE_URL) } returns
            """{"code":200,"data":{"user_info":{"qq":$QQ,"name":"QQ用户$QQ","head_url":"$PROFILE_AVATAR"}}}"""
        val profile = checkNotNull(resolver.resolveProfile("qq", account))
        assertThat(profile.entry).isEqualTo(account.copy(avatarUrl = PROFILE_AVATAR))
        assertThat(profile.signature).isNull()

        coEvery { HttpUtil.get(PROFILE_URL) } returns
            """{"code":200,"data":{"user_info":{"name":"$QQ","head_url":"$FALLBACK_AVATAR"}}}"""
        assertThat(resolver.resolveProfile("qq", account)).isNull()
    }

    @Test
    fun cancellationIsPropagatedInsteadOfReturningFallback() = runTest {
        coEvery { HttpUtil.get(PROFILE_URL) } throws CancellationException("cancelled")
        val failure = runCatching { resolver.resolveProfile("qq", account) }.exceptionOrNull()
        assertThat(failure).isInstanceOf(CancellationException::class.java)
    }

    @Test
    fun scannedQqLink_usesProfileNameDescriptionAndHttpsAvatar() = runTest {
        val result = checkNotNull(ContactNetworkResolver.getResultInfo(QQ_LINK))

        assertThat(result.nickname).isEqualTo("测试\"昵称\"")
        assertThat(result.description).isEqualTo("空间简介")
        assertThat(result.avatarUrl).isEqualTo(PROFILE_AVATAR)
        assertThat(result.contactMap).containsExactly("qq", QQ)
        coVerify(exactly = 1) { HttpUtil.get(PROFILE_URL) }
    }

    @Test
    fun addingQqLink_usesProfileNameAndAvatar() = runTest {
        val result = LinkResolver.resolve("qq", QQ_LINK)

        assertThat(result.value).isEqualTo(QQ)
        assertThat(result.displayName).isEqualTo("测试\"昵称\"")
        assertThat(result.avatarUrl).isEqualTo(PROFILE_AVATAR)
        assertThat(result.errorMessage).isNull()
        coVerify(exactly = 1) { HttpUtil.get(PROFILE_URL) }
    }

    @Test
    fun qmFriendLink_withConditionalJsJump_extractsUinFromTheOriginalPage() = runTest {
        // qm.qq.com 页面 200 返回且 rawuin 就写在 HTML 里，但 JS 跳转条件不成立时
        // 解析器不能拿条件分支里的中转页（office.qq.com，常 502）当作提取对象
        coEvery { HttpUtil.getFinalRedirectUrl(any(), any()) } returns QM_FRIEND_LINK
        coEvery { HttpUtil.get(QM_FRIEND_LINK) } returns QM_JUMP_PAGE

        val result = LinkResolver.resolve("qq", QM_FRIEND_LINK)

        assertThat(result.value).isEqualTo(QQ)
        assertThat(result.errorMessage).isNull()
        coVerify(exactly = 0) { HttpUtil.get(match { it.contains("office.qq.com") }) }
    }

    @Test
    fun qmFriendLink_whenRedirectTargetAlsoFails_fallsBackToOriginalPageExtraction() = runTest {
        coEvery { HttpUtil.getFinalRedirectUrl(any(), any()) } returns null
        coEvery { HttpUtil.get(QM_FRIEND_LINK) } returns QM_JUMP_PAGE

        val result = LinkResolver.resolve("qq", QM_FRIEND_LINK)

        assertThat(result.value).isEqualTo(QQ)
        assertThat(result.errorMessage).isNull()
    }

    @Test
    fun unavailableProfile_retainsAccountAndAvatarWithoutInventingNickname() = runTest {
        val responses = listOf(null, PROFILE_RESPONSE.replace("\"code\": 200", "\"code\": 503"), "{", """{"code":200,"data":{"user_info":null}}""")
        for (response in responses) {
            coEvery { HttpUtil.get(any()) } returns response

            val result = checkNotNull(ContactNetworkResolver.getResultInfo(QQ_LINK))

            assertThat(result.contactMap).containsExactly("qq", QQ)
            assertThat(result.nickname).isEmpty()
            assertThat(result.description).isEmpty()
            assertThat(result.avatarUrl).isEqualTo(FALLBACK_AVATAR)
            assertThat(resolver.resolveProfile("qq", account)).isNull()
        }
    }

    @Test
    fun unsafeAvatar_keepsAvailableProfileFieldsAndUsesFallback() = runTest {
        coEvery { HttpUtil.get(any()) } returns PROFILE_RESPONSE.replace("q2.qlogo.cn", "q2.qlogo.cn.example.com")

        val result = checkNotNull(ContactNetworkResolver.getResultInfo(QQ_LINK))

        assertThat(result.nickname).isEqualTo("测试\"昵称\"")
        assertThat(result.description).isEqualTo("空间简介")
        assertThat(result.avatarUrl).isEqualTo(FALLBACK_AVATAR)
    }

    @Test
    fun unavailableNicknameDoesNotBecomeSuccessfulPlatformProfile() = runTest {
        coEvery { HttpUtil.get(any()) } returns null
        val result = LoadPlatformProfileUseCase()("qq", PlatformEntry(value = QQ, jumpLink = QQ_LINK))
        assertThat(result).isNull()
        assertThat(resolver("qq", account)).isEqualTo(account.copy(avatarUrl = FALLBACK_AVATAR))
    }

    @Test
    fun platformProfileUsesRealQqNicknameAndPreservesIndependentSignature() = runTest {
        val result = checkNotNull(LoadPlatformProfileUseCase()("qq", PlatformEntry(value = QQ, jumpLink = QQ_LINK)))
        assertThat(result.name).isEqualTo("测试\"昵称\"")
        assertThat(result.signature).isEqualTo("空间简介")
    }

    @Test
    fun signatureOnlyResponseDoesNotInventAPersonsName() = runTest {
        coEvery { HttpUtil.get(any()) } returns """{"code":200,"data":{"user_info":{"qzone_desc":"空间简介"}}}"""
        val result = checkNotNull(LoadPlatformProfileUseCase()("qq", PlatformEntry(value = QQ, jumpLink = QQ_LINK)))
        assertThat(result.name).isNull()
        assertThat(result.signature).isEqualTo("空间简介")
        val profile = checkNotNull(resolver.resolveProfile("qq", account))
        assertThat(profile.entry).isEqualTo(account)
        assertThat(profile.signature).isEqualTo("空间简介")
    }

    private companion object {
        const val QQ = "123456789"
        const val QQ_LINK = "https://qzone.qq.com/$QQ"
        const val QM_FRIEND_LINK = "https://qm.qq.com/cgi-bin/qm/qr?k=testkey"
        val QM_JUMP_PAGE = """
            <!DOCTYPE html>
            <html><head><title>正在跳转</title>
            <script type="text/javascript">
                var rawuin =  $QQ ;
                if (location.search.indexOf('from=tim') > -1) {
                    location.href = 'http://office.qq.com/mobile/jump.html' + location.search;
                }
            </script></head></html>
        """.trimIndent()
        const val PROFILE_URL = "https://xiaoapi.cn/v1/qzone_info.php?qq=$QQ"
        const val PROFILE_AVATAR = "https://q2.qlogo.cn/headimg_dl?dst_uin=$QQ&spec=640"
        const val FALLBACK_AVATAR = "https://q1.qlogo.cn/g?b=qq&nk=$QQ&s=100"
        val PROFILE_RESPONSE = """
            {
                "code": 200,
                "data": {
                    "user_info": {
                        "qq": "$QQ",
                        "name": "测试\"昵称\"",
                        "head_url": "http://q2.qlogo.cn/headimg_dl?dst_uin=$QQ&spec=640",
                        "qzone_desc": "空间简介"
                    },
                    "qzone_info": { "pic_count": 30 },
                    "vip_info": { "level": 7 }
                }
            }
        """.trimIndent()
    }
}
