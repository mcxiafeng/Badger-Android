package top.mcxiafeng.badger.pages.social

import android.app.Application
import android.nfc.NfcAdapter
import androidx.activity.ComponentActivity
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HomeNfcStandbyTest {
    @Test
    fun unavailableNfcPreferenceQueryStillAllowsForegroundRegistration() {
        val canRegister = canDispatchHomeNfcTags { throw SecurityException("WRITE_SECURE_SETTINGS permission required") }
        assertThat(canRegister).isTrue()
    }

    @Test
    fun explicitNfcPreferenceDenialStillBlocksForegroundRegistration() {
        assertThat(canDispatchHomeNfcTags { false }).isFalse()
        assertThat(canDispatchHomeNfcTags { true }).isTrue()
    }

    @Test
    fun readerModeRestoresDiscoveryBeforeTakingOver() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val adapter = mockk<NfcAdapter>(relaxUnitFun = true)
        mockkStatic(NfcAdapter::class)
        try {
            every { NfcAdapter.getDefaultAdapter(activity) } returns adapter
            every { adapter.isEnabled } returns true
            val dispose = requestHomeNfcListening(activity, adapter)

            assertThat(NfcReaderMode.start(activity, NfcAdapter.FLAG_READER_NFC_A) {}).isTrue()
            dispose()

            verifyOrder {
                adapter.setDiscoveryTechnology(activity, NfcAdapter.FLAG_READER_DISABLE, NfcAdapter.FLAG_LISTEN_KEEP)
                adapter.resetDiscoveryTechnology(activity)
                adapter.enableReaderMode(activity, any(), NfcAdapter.FLAG_READER_NFC_A, null)
            }
            verify(exactly = 1) { adapter.resetDiscoveryTechnology(activity) }
        } finally {
            NfcReaderMode.stop(activity)
            stopHomeNfcStandby()
            unmockkStatic(NfcAdapter::class)
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun oldCleanupDoesNotRestoreOverTheNewListeningRequest() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val adapter = mockk<NfcAdapter>(relaxUnitFun = true)
        try {
            val old = requestHomeNfcListening(activity, adapter)
            val current = requestHomeNfcListening(activity, adapter)
            old()
            verify(exactly = 1) { adapter.resetDiscoveryTechnology(activity) }

            current()
            current()
            verify(exactly = 2) { adapter.resetDiscoveryTechnology(activity) }
        } finally {
            stopHomeNfcStandby()
            controller.pause().stop().destroy()
        }
    }
}
