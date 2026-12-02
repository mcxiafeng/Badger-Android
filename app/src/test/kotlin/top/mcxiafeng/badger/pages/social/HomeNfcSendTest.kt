package top.mcxiafeng.badger.pages.social

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.nfc.hce.BadgerExchangePayload

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HomeNfcSendTest {
    private var now = 0L
    private val send = HomeNfcSend { now }
    private val profile = BadgerExchangePayload("名片", null, "https://example.com/card")

    private fun open(): HomeNfcSend.Request {
        send.open(0, "qq", profile, nfcOn = true)
        return checkNotNull(send.request)
    }

    private fun outbound(request: HomeNfcSend.Request) = send.outbound(request, 0, "qq", profile.url, stable = true)

    @Test
    fun retryRequiresItsOwnPreparationAndOldCallbacksCannotAuthorizeIt() {
        val first = open()
        assertThat(outbound(first)).isNull()
        send.onPrepared(first, false)
        send.onPrepared(first, true)
        assertThat(send.attempt?.phase).isEqualTo(HomeNfcSend.Phase.Failed)
        assertThat(outbound(first)).isNull()

        send.retry(first)
        val retry = checkNotNull(send.request)
        assertThat(retry).isNotSameInstanceAs(first)
        send.onPrepared(first, true)
        assertThat(send.attempt?.phase).isEqualTo(HomeNfcSend.Phase.Preparing)
        assertThat(outbound(retry)).isNull()
        send.onPrepared(retry, true)
        assertThat(outbound(retry)).isEqualTo(profile)
        assertThat(outbound(first)).isNull()
        assertThat(send.outbound(retry, 1, "qq", profile.url, stable = true)).isNull()
        assertThat(send.outbound(retry, 0, "qq", null, stable = true)).isNull()
        assertThat(send.outbound(retry, 0, "qq", profile.url, stable = false)).isNull()
        send.onPrepared(retry, false)
        assertThat(outbound(retry)).isNull()
    }

    @Test
    fun expiryAndCancellationBlockLateResultsBeforeAnotherTap() {
        val first = open()
        send.onPrepared(first, true)
        now = first.expiresAt
        assertThat(outbound(first)).isNull()
        send.onPrepared(first, true)
        assertThat(outbound(first)).isNull()

        val next = open()
        now = next.expiresAt
        send.onPrepared(next, true)
        assertThat(send.attempt?.phase).isEqualTo(HomeNfcSend.Phase.Preparing)
        send.close()
        send.onPrepared(next, true)
        assertThat(send.request).isNull()
        assertThat(outbound(next)).isNull()
    }
}
