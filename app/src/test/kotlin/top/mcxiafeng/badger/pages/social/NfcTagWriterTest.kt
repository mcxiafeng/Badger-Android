package top.mcxiafeng.badger.pages.social

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class NfcTagWriterTest {
    private val writer = NfcTagWriter()
    private val url = "https://example.com/qq"
    private val tag = mockk<Tag> { every { id } returns byteArrayOf(1) }
    private val ndef = mockk<Ndef>(relaxed = true)
    private val target = NfcTagWriter.Target(listOf(1.toByte()))
    private val message get() = NdefMessage(NdefRecord.createUri(url))

    @Before fun setUp() {
        mockkStatic(Ndef::class, NdefFormatable::class)
        every { Ndef.get(tag) } returns ndef
        every { ndef.isWritable } returns true
        every { ndef.maxSize } returns 512
        every { ndef.cachedNdefMessage } returns null
    }

    @After fun tearDown() { unmockkStatic(Ndef::class, NdefFormatable::class) }

    @Test
    fun blankNdefWritesOnceAndSuccessRequiresLiveReadBack() = runTest {
        every { ndef.ndefMessage } returnsMany listOf(null, message)
        val result = writer.process(tag, url, null, false) { true }
        assertThat(result).isEqualTo(NfcTagWriter.Result.Verified)
        verifyOrder { ndef.connect(); ndef.ndefMessage; ndef.writeNdefMessage(message); ndef.ndefMessage; ndef.close() }
        verify(exactly = 1) { ndef.writeNdefMessage(any()) }
    }

    @Test
    fun existingDataCallsForConfirmationAndRejectsDifferentTag() = runTest {
        val previous = NdefMessage(NdefRecord.createUri("https://example.com/old"))
        every { ndef.ndefMessage } returns previous
        val result = writer.process(tag, url, null, false) { true }
        assertThat(result).isEqualTo(NfcTagWriter.Result.Confirm(target.copy(previous = previous)))
        val other = mockk<Tag> { every { id } returns byteArrayOf(2) }
        val differentResult = writer.process(other, url, (result as NfcTagWriter.Result.Confirm).target, false) { true }
        assertThat(differentResult).isEqualTo(NfcTagWriter.Result.Failure("请贴回原来的标签"))
        verify(exactly = 0) { ndef.writeNdefMessage(any()) }
    }

    @Test
    fun formattingNeedsConfirmationAndFreshReadBack() = runTest {
        val tech = mockk<NdefFormatable>(relaxed = true)
        every { Ndef.get(tag) } returns null
        every { NdefFormatable.get(tag) } returns tech
        val expected = target.copy(format = true)
        assertThat(writer.process(tag, url, null, false) { true }).isEqualTo(NfcTagWriter.Result.Confirm(expected))
        verify(exactly = 0) { tech.format(any()) }
        assertThat(writer.process(tag, url, expected, false) { true }).isEqualTo(NfcTagWriter.Result.Verify(expected))
        verify(exactly = 1) { tech.format(message) }
        every { Ndef.get(tag) } returns ndef
        every { ndef.ndefMessage } returns message
        assertThat(writer.process(tag, url, expected, true) { error("核对只读取标签") }).isEqualTo(NfcTagWriter.Result.Verified)
    }

    @Test
    fun aTagWithoutIdentityIsNeverWritten() = runTest {
        val unidentified = mockk<Tag> { every { id } returns byteArrayOf() }
        val result = writer.process(unidentified, url, null, false) { error("不得发出写入") }
        assertThat(result).isEqualTo(NfcTagWriter.Result.Failure("无法确认标签身份"))
        verify(exactly = 0) { ndef.writeNdefMessage(any()) }
    }

    @Test
    fun missingReadBackIsUncertainAndCapacityFailureDoesNotWrite() = runTest {
        every { ndef.ndefMessage } returns null
        assertThat(writer.process(tag, url, null, false) { true }).isEqualTo(NfcTagWriter.Result.Verify(target))
        every { ndef.maxSize } returns 1
        assertThat(writer.process(tag, url, null, false) { true }).isEqualTo(NfcTagWriter.Result.Failure("标签容量不足"))
        verify(exactly = 1) { ndef.writeNdefMessage(any()) }
    }
}
