package top.mcxiafeng.badger.domain

import android.content.Context
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import top.mcxiafeng.badger.network.ShortLinkService
import top.mcxiafeng.badger.utils.HttpUtil

class PrepareNfcWriteUseCaseTest {
    private val context = mockk<Context>()
    private val target = "https://example.com/platform"
    private val shortLink = "https://example.com/tag"
    private val prepare = PrepareNfcWriteUseCase()

    @Before fun setUp() = mockkObject(ShortLinkService, HttpUtil)
    @After fun tearDown() = unmockkObject(ShortLinkService, HttpUtil)

    @Test
    fun disabledShortLinkWritesPlatformUrlEvenIfPreviouslyConfigured() = runTest {
        every { ShortLinkService.isEnabled(context) } returns false
        every { ShortLinkService.getShortUrl(context) } returns shortLink
        assertThat(prepare(context, target) { error(it) }).isEqualTo(target)
        coVerify(exactly = 0) { ShortLinkService.updateLinkDestination(any(), any()) }
    }

    @Test
    fun failedRedirectUpdatePreventsWritingShortLinkForWrongPlatform() = runTest {
        every { ShortLinkService.isEnabled(context) } returns true
        every { ShortLinkService.getShortUrl(context) } returns shortLink
        every { ShortLinkService.isConfigured(context) } returns true
        every { ShortLinkService.isCustomEnabled(context) } returns false
        every { ShortLinkService.getLinkId(context) } returns "configured-link"
        every { ShortLinkService.getApiKey(context) } returns "test-key"
        coEvery { HttpUtil.post(any(), match { target in it }, headers = any()) } returns null
        val errors = mutableListOf<String>()
        assertThat(prepare(context, target) { errors += it }).isNull()
        assertThat(errors).containsExactly("短链接目标更新失败，请重试")
    }
}
