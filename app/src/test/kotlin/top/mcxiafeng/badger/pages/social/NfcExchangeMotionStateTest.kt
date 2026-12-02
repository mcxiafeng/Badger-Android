package top.mcxiafeng.badger.pages.social

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import top.mcxiafeng.badger.pages.social.HceViewModel.ExchangeOutcome
import top.mcxiafeng.badger.pages.social.HceViewModel.ExchangePhase

/** Twin Pulse 视觉状态映射：只认真实状态，双向成功与单向接收必须区分。 */
class NfcExchangeMotionStateTest {

    @Test
    fun sendFaceVisualCoversAllPhases() {
        assertThat(sendFaceVisual(HomeNfcSend.Phase.Preparing, nfcOn = false)).isEqualTo(NfcExchangeVisual.Notice)
        assertThat(sendFaceVisual(HomeNfcSend.Phase.Preparing, nfcOn = true)).isEqualTo(NfcExchangeVisual.Preparing)
        assertThat(sendFaceVisual(HomeNfcSend.Phase.Waiting, nfcOn = true)).isEqualTo(NfcExchangeVisual.Waiting)
        assertThat(sendFaceVisual(HomeNfcSend.Phase.Failed, nfcOn = true)).isEqualTo(NfcExchangeVisual.Failed)
    }

    @Test
    fun exchangeFaceVisualDistinguishesMutualFromIncomingOnly() {
        assertThat(exchangeFaceVisual(state())).isEqualTo(NfcExchangeVisual.Notice)
        assertThat(exchangeFaceVisual(state(phase = ExchangePhase.Exchanging))).isEqualTo(NfcExchangeVisual.Exchanging)
        assertThat(exchangeFaceVisual(state(retrySuggested = true))).isEqualTo(NfcExchangeVisual.Failed)
        assertThat(exchangeFaceVisual(state(phase = ExchangePhase.Complete, outcome = ExchangeOutcome.Mutual)))
            .isEqualTo(NfcExchangeVisual.MutualSuccess)
        assertThat(exchangeFaceVisual(state(phase = ExchangePhase.Complete, outcome = ExchangeOutcome.IncomingOnly)))
            .isEqualTo(NfcExchangeVisual.IncomingOnly)
    }

    @Test
    fun receivingTakesPriorityOverStaleFailureFlags() {
        assertThat(
            exchangeFaceVisual(
                state(phase = ExchangePhase.Exchanging, retrySuggested = true)
            )
        ).isEqualTo(NfcExchangeVisual.Exchanging)
    }

    private fun state(
        phase: ExchangePhase = ExchangePhase.Idle,
        outcome: ExchangeOutcome? = null,
        retrySuggested: Boolean = false,
    ) = HceViewModel.HceUiState(exchangePhase = phase, outcome = outcome, retrySuggested = retrySuggested)
}
