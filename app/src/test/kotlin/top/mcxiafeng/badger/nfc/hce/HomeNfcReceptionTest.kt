package top.mcxiafeng.badger.nfc.hce

import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Bundle
import java.util.UUID
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HomeNfcReceptionTest {
    @Test
    fun previewOnlyAcceptsTheCurrentHomeWindowAndKeepsAllRecordTypes() {
        val old = HomeNfcReception.open("previous-account")
        val current = HomeNfcReception.open("current-account")
        try {
            HomeNfcReception.acceptTagIntent(tagIntent(old.id))
            assertThat(HomeNfcReception.preview.value).isNull()
            assertThat(HomeNfcReception.current(old.accountKey)).isNull()
            HomeNfcReception.close(old)
            assertThat(HomeNfcReception.current(current.accountKey)).isSameInstanceAs(current)

            HomeNfcReception.acceptTagIntent(tagIntent(current.id))
            val preview = checkNotNull(HomeNfcReception.preview.value)
            assertThat(preview.records).containsExactly(
                HomeNfcReception.RecordPreview("链接", "https://example.com"),
                HomeNfcReception.RecordPreview("文本", "活动名片"),
                HomeNfcReception.RecordPreview("application/vnd.example", "AQI="),
            ).inOrder()
            HomeNfcReception.dismiss(preview)
            assertThat(HomeNfcReception.preview.value).isNull()
        } finally {
            HomeNfcReception.close(current)
        }
        HomeNfcReception.acceptTagIntent(tagIntent(current.id))
        assertThat(HomeNfcReception.preview.value).isNull()
        assertThat(HomeNfcReception.whileCurrent<String>(current) { error("关闭窗口后不得提交数据") }).isNull()
    }

    @Test
    fun systemReaderCanReadTemporaryUrlWithReplyOffAndCannotContinueAfterRevocation() {
        val url = "https://example.com/current"
        var outbound: BadgerExchangePayload? = null
        val window = HomeNfcReception.open("share-account") { outbound }
        val card = BadgerCardSession({ HomeNfcReception.current(window.accountKey) === window }, { true },
            { null }, { HomeNfcReception.sharedLink(window) }, { _, _ -> BadgerProtocol.OK }, UUID.randomUUID())
        try {
            val select = BadgerProtocol.selectAid(Type4Ndef.AID)
            assertThat(status(card.process(select))).isEqualTo(BadgerProtocol.NOT_FOUND)
            outbound = BadgerExchangePayload("名片", null, url)
            val payload = checkNotNull(readType4(card::process))
            val message = NdefMessage(payload)
            assertThat(message.records.first().toUri().toString()).isEqualTo(url)
            assertThat(Type4Ndef.isBadgerShare(listOf(message))).isTrue()
            val pendingReply = checkNotNull(card.responseValidator())
            assertThat(pendingReply()).isTrue()

            outbound = null
            assertThat(pendingReply()).isFalse()
            assertThat(status(card.process(readBinary(0, 2)))).isEqualTo(BadgerProtocol.CONDITIONS)
            assertThat(status(card.process(BadgerProtocol.selectAid(BadgerProtocol.AID)))).isEqualTo(BadgerProtocol.OK)
            assertThat(HomeNfcReception.current(window.accountKey)).isSameInstanceAs(window)
        } finally {
            HomeNfcReception.close(window)
        }
    }

    @Test
    fun publishedLinkCannotOutliveItsSelectionOrAccountWindow() {
        val first = BadgerExchangePayload("名片", null, "https://example.com/first")
        var outbound: BadgerExchangePayload? = first
        val window = HomeNfcReception.open("passive-account") { outbound }
        try {
            val published = checkNotNull(HomeNfcReception.sharedLink(window))
            outbound = null
            assertThat(published.isCurrent()).isFalse()
            assertThat(HomeNfcReception.sharedLink(window)).isNull()
            outbound = first.copy(url = "https://example.com/second")
            assertThat(published.isCurrent()).isFalse()
            outbound = first.copy()
            assertThat(published.isCurrent()).isFalse()
            val current = checkNotNull(HomeNfcReception.sharedLink(window))
            assertThat(current.isCurrent()).isTrue()
            val next = HomeNfcReception.open("new-account") { outbound }
            try {
                assertThat(current.isCurrent()).isFalse()
                assertThat(HomeNfcReception.sharedLink(window)).isNull()
            } finally {
                HomeNfcReception.close(next)
            }
        } finally {
            HomeNfcReception.close(window)
        }
    }

    @Test
    fun leavingHomeRevokesTheWindowBeforeItsLifecycleCleanup() {
        val outbound = BadgerExchangePayload("名片", null, "https://example.com/link")
        var home = true
        val window = HomeNfcReception.open("active-route", isActive = { home }) { outbound }
        try {
            val link = checkNotNull(HomeNfcReception.sharedLink(window))
            home = false
            assertThat(HomeNfcReception.current(window.accountKey)).isNull()
            assertThat(HomeNfcReception.whileCurrent(window) { "would store contact" }).isNull()
            assertThat(link.isCurrent()).isFalse()
        } finally {
            HomeNfcReception.close(window)
        }
    }

    @Test
    fun onlyBadgerAnnouncementWithIsoDepStartsPrivateExchange() {
        val tag = isoDepTag()
        val shares = mutableListOf<Tag>()
        val window = HomeNfcReception.open("share-receiver", onBadgerShare = { received, _ ->
            shares += received
            true
        })
        try {
            HomeNfcReception.acceptTagIntent(tagIntent(window.id).putExtra(NfcAdapter.EXTRA_TAG, tag))
            assertThat(shares).isEmpty()
            HomeNfcReception.dismiss(checkNotNull(HomeNfcReception.preview.value))

            val publication = Type4Ndef.shareFile("https://example.com/card")
            val message = NdefMessage(publication.copyOfRange(Type4Ndef.NLEN_BYTES, publication.size))
            val intent = Intent(NfcAdapter.ACTION_TECH_DISCOVERED)
                .putExtra(HomeNfcReception.EXTRA_WINDOW, window.id)
                .putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(message))
            HomeNfcReception.acceptTagIntent(intent)
            assertThat(shares).isEmpty()
            HomeNfcReception.dismiss(checkNotNull(HomeNfcReception.preview.value))

            HomeNfcReception.acceptTagIntent(intent.putExtra(NfcAdapter.EXTRA_TAG, tag))
            assertThat(shares).containsExactly(tag)
            assertThat(HomeNfcReception.preview.value).isNull()
        } finally {
            HomeNfcReception.close(window)
        }
    }

    private fun isoDepTag(): Tag = ReflectionHelpers.callStaticMethod(
        Tag::class.java, "createMockTag",
        ClassParameter.from(ByteArray::class.java, byteArrayOf()),
        ClassParameter.from(IntArray::class.java, intArrayOf(ISO_DEP_TECH)),
        ClassParameter.from(Array<Bundle>::class.java, arrayOf(Bundle())),
    )

    private companion object {
        const val ISO_DEP_TECH = 3
    }

    private fun status(response: ByteArray) = checkNotNull(BadgerProtocol.response(response)).status

    private fun tagIntent(windowId: String) = Intent(NfcAdapter.ACTION_NDEF_DISCOVERED)
        .putExtra(HomeNfcReception.EXTRA_WINDOW, windowId)
        .putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(NdefMessage(arrayOf(
            NdefRecord.createUri("https://example.com"),
            NdefRecord.createTextRecord("zh", "活动名片"),
            NdefRecord.createMime("application/vnd.example", byteArrayOf(1, 2)),
        ))))
}

internal fun readType4(transceive: (ByteArray) -> ByteArray): ByteArray {
    fun command(apdu: ByteArray): ByteArray = checkNotNull(BadgerProtocol.response(transceive(apdu))).let {
        check(it.status == BadgerProtocol.OK)
        it.data
    }
    command(BadgerProtocol.selectAid(Type4Ndef.AID))
    command(selectType4File(Type4Ndef.CC_FILE_ID))
    val cc = command(readBinary(0, 15))
    command(selectType4File(Type4Ndef.NDEF_FILE_ID))
    val length = BadgerProtocol.u16(command(readBinary(0, 2)), 0)
    check(length <= BadgerProtocol.u16(cc, 11) - 2)
    val maxRead = BadgerProtocol.u16(cc, 3)
    return ByteArray(length).also { bytes ->
        for (offset in 0 until length step maxRead) {
            command(readBinary(offset + 2, minOf(length - offset, maxRead))).copyInto(bytes, offset)
        }
    }
}

internal fun selectType4File(id: Int) = byteArrayOf(0, 0xA4.toByte(), 0, 0x0C, 2, (id shr 8).toByte(), id.toByte())
internal fun readBinary(offset: Int, length: Int) = byteArrayOf(
    0, 0xB0.toByte(), (offset shr 8).toByte(), offset.toByte(), length.toByte(),
)
