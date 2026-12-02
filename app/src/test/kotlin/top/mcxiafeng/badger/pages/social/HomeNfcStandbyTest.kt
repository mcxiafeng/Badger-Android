package top.mcxiafeng.badger.pages.social

import android.app.Application
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.cardemulation.CardEmulation
import android.os.Looper
import androidx.activity.ComponentActivity
import com.google.common.truth.Truth.assertThat
import io.mockk.Called
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.nfc.hce.HomeNfcReception

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HomeNfcStandbyTest {
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    private val activity = controller.get()
    private val adapter = mockk<NfcAdapter>(relaxUnitFun = true)
    private val cardEmulation = mockk<CardEmulation>()
    private lateinit var window: HomeNfcReception.Window

    @Before fun open() {
        mockkStatic(NfcAdapter::class, CardEmulation::class)
        every { NfcAdapter.getDefaultAdapter(activity) } returns adapter
        every { adapter.isEnabled } returns true
        every { CardEmulation.getInstance(adapter) } returns cardEmulation
        every { cardEmulation.setPreferredService(activity, any()) } returns true
        every { cardEmulation.unsetPreferredService(activity) } returns true
        window = HomeNfcReception.open("foreground")
    }

    @After fun close() {
        NfcReaderMode.stop(activity)
        HomeNfcRadio.stopHome()
        unmockkStatic(NfcAdapter::class, CardEmulation::class)
        controller.pause().stop().destroy()
    }

    @Test fun readerToCardToReaderReleasesEachModeAndIgnoresStaleCallbacks() {
        val callback = slot<NfcAdapter.ReaderCallback>()
        val flags = slot<Int>()
        every { adapter.enableReaderMode(activity, capture(callback), capture(flags), null) } returns Unit
        val old = start(HomeNfcMode.ExchangeReader)
        assertThat(flags.captured and NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK).isNotEqualTo(0)
        val oldCallback = callback.captured
        val card = start(HomeNfcMode.ShareCard)
        old.close()
        val staleTag = mockk<Tag>()
        oldCallback.onTagDiscovered(staleTag)
        shadowOf(Looper.getMainLooper()).idle()
        verify { staleTag wasNot Called }
        assertThat(HomeNfcRadio.isSharing(window.accountKey)).isTrue()

        start(HomeNfcMode.NdefReader)
        card.close()
        assertThat(HomeNfcRadio.isSharing(window.accountKey)).isFalse()
        assertThat(HomeNfcReception.current(window.accountKey)).isSameInstanceAs(window)
        assertThat(flags.captured and NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK).isEqualTo(0)
        assertThat(flags.captured and NfcAdapter.FLAG_READER_NFC_V).isNotEqualTo(0)
        verifyOrder {
            adapter.disableReaderMode(activity)
            adapter.setDiscoveryTechnology(activity, NfcAdapter.FLAG_READER_DISABLE, NfcAdapter.FLAG_LISTEN_KEEP)
            cardEmulation.setPreferredService(activity, any())
            cardEmulation.unsetPreferredService(activity)
            adapter.resetDiscoveryTechnology(activity)
            adapter.enableReaderMode(activity, any(), flags.captured, null)
        }
        verify(exactly = 1) { adapter.resetDiscoveryTechnology(activity) }
    }

    @Test fun writerTakesPrecedenceRevokesWindowAndRestoresDiscoveryBeforeWriting() {
        val old = start(HomeNfcMode.ShareCard)
        assertThat(NfcReaderMode.start(activity, NfcAdapter.FLAG_READER_NFC_A) {}).isTrue()
        assertThat(HomeNfcReception.current(window.accountKey)).isNull()
        val other = HomeNfcReception.open("new-account")
        assertThat(HomeNfcRadio.start(activity, adapter, other, HomeNfcMode.ExchangeReader)).isNull()
        old.close()
        verifyOrder {
            adapter.resetDiscoveryTechnology(activity)
            adapter.enableReaderMode(activity, any(), NfcAdapter.FLAG_READER_NFC_A, null)
        }
        verify(exactly = 0) { adapter.disableReaderMode(activity) }
    }

    @Test fun failedSendConfigurationIsRolledBackAndCanBeRetried() {
        every { adapter.setDiscoveryTechnology(activity, any(), any()) } throws IllegalStateException("unavailable")
        assertThat(HomeNfcRadio.start(activity, adapter, window, HomeNfcMode.ShareCard)).isNull()
        assertThat(HomeNfcRadio.isSharing(window.accountKey)).isFalse()
        verify { adapter.resetDiscoveryTechnology(activity) }
        every { adapter.setDiscoveryTechnology(activity, any(), any()) } returns Unit
        start(HomeNfcMode.ShareCard)
        assertThat(HomeNfcRadio.isSharing(window.accountKey)).isTrue()
    }

    @Test @Config(sdk = [34]) fun olderSenderInterceptsSystemTagsAndReleasesDispatchBeforeReading() {
        start(HomeNfcMode.ShareCard)
        start(HomeNfcMode.ExchangeReader)
        verifyOrder {
            adapter.enableForegroundDispatch(activity, any(), null, null)
            adapter.disableForegroundDispatch(activity)
            adapter.enableReaderMode(activity, any(), any(), null)
        }
    }

    private fun start(mode: HomeNfcMode) = checkNotNull(HomeNfcRadio.start(activity, adapter, window, mode))
}
