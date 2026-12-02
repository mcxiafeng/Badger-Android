package top.mcxiafeng.badger.nfc.hce

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.TagLostException
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.nfc.hce.BadgerProtocol.unsigned
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class BadgerNfcProtocolTest {
    private val alice = BadgerExchangePayload("Alice", "Hello", "https://example.com/alice")
    private val endpoint = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private val bob = BadgerExchangePayload("Bob", null, null)
    private val statuses = BadgerProtocol

    @Test
    fun onePublishedCardAnswersSystemUriProbeThenPrivateExchange() {
        val url = "https://example.com/bob"
        val published = bob.copy(url = url)
        var returned: BadgerExchangePayload? = null
        val card = card(profile = published, ndef = Type4Ndef.shareFile(url), receiver = { _, bytes ->
            returned = BadgerExchangePayload.deserialize(bytes)
            statuses.OK
        })
        val standardRead = NdefMessage(readType4(card::process))
        assertThat(standardRead.records.first().toUri().toString()).isEqualTo(url)
        assertThat(Type4Ndef.isBadgerShare(listOf(standardRead))).isTrue()
        assertThat(Type4Ndef.isBadgerShare(listOf(NdefMessage(NdefRecord.createUri(url))))).isFalse()
        assertThat(reader(card::process).exchange()).isEqualTo(HceExchangeResult.Complete(published))
        assertThat(returned).isEqualTo(alice)
    }

    @Test
    fun longSupportedLinkRetainsItsShareMarker() {
        val url = "https://example.com/" + "x".repeat(Type4Ndef.MAX_MESSAGE_BYTES - 22)
        assertThat(Type4Ndef.linkFile(url)).isNotNull()
        assertThat(Type4Ndef.shareFile(url).size).isGreaterThan(Type4Ndef.FILE_CAPACITY)
        val card = card(ndef = Type4Ndef.shareFile(url))
        val standardRead = NdefMessage(readType4(card::process))
        assertThat(standardRead.records.first().toUri().toString()).isEqualTo(url)
        assertThat(Type4Ndef.isBadgerShare(listOf(standardRead))).isTrue()
    }

    @Test
    fun detectedBadgerCanReceiveWithoutReturningAndUnknownTagIsNotSaved() {
        val nameOnly = bob.copy(url = null)
        val card = card(profile = nameOnly, ndef = Type4Ndef.shareFile(null), receiver = { _, _ -> error("No PUT without consent") })
        val standardRead = NdefMessage(readType4(card::process))
        assertThat(Type4Ndef.isBadgerShare(listOf(standardRead))).isTrue()
        assertThat(standardRead.records.none { it.toUri()?.scheme == "https" }).isTrue()
        assertThat(reader(card::process, canReturn = { false }).exchange())
            .isEqualTo(HceExchangeResult.ReceivedOnly(nameOnly))
        val unknown = reader({ command ->
            check(command.contentEquals(BadgerProtocol.selectAid(BadgerProtocol.AID)))
            BadgerProtocol.status(statuses.NOT_FOUND)
        }, stage = { _, _ -> error("Ordinary tag belongs in preview") })
        assertThat(unknown.exchange()).isEqualTo(HceExchangeResult.Unsupported)
    }

    @Test
    fun onlyAnUnsupportedPrivateSelectFallsBackToNdef() {
        val rejected = BadgerProtocol.status(statuses.INS_NOT_SUPPORTED)
        assertThat(reader({ rejected }).exchange()).isEqualTo(HceExchangeResult.Unsupported)
        val protocolError = HceExchangeResult.Failed(HceExchangeResult.Failure.PROTOCOL)
        assertThat(reader({ byteArrayOf(0) }).exchange()).isEqualTo(protocolError)
        assertThat(reader({ BadgerProtocol.status(statuses.WRONG_LENGTH) }).exchange()).isEqualTo(protocolError)
        val privateAid = BadgerProtocol.selectAid(BadgerProtocol.AID)
        assertThat(reader({ if (it.contentEquals(privateAid)) BadgerProtocol.status(statuses.OK) else rejected }).exchange())
            .isEqualTo(protocolError)
    }

    @Test
    fun replyPermissionCanBeRevokedBeforeThePut() {
        var allowReturn = true
        val card = card(receiver = { _, _ -> error("Revoked PUT must not reach card") })
        val result = reader(card::process, canReturn = { allowReturn }, stage = { _, _ ->
            allowReturn = false
            true
        }).exchange()
        assertThat(result).isEqualTo(HceExchangeResult.ReceivedOnly(bob))
    }

    @Test
    fun lostPutAcknowledgementKeepsTheReceivedProfile() {
        val card = card(receiver = { _, _ -> throw TagLostException() })
        val result = reader(card::process).exchange()
        assertThat(result).isEqualTo(HceExchangeResult.ReceivedOnly(bob, HceExchangeResult.Failure.DELIVERY_UNKNOWN))
    }

    @Test
    fun rejectsDevelopmentCommandsAndRequiresReadinessBeforeGet() {
        val card = card(profile = null)
        card.process(BadgerProtocol.selectAid(BadgerProtocol.AID))
        val caps = response(card.process(BadgerProtocol.query(BadgerProtocol.GET_CAPABILITIES))).data
        assertThat(BadgerProtocol.parseCapabilities(caps)?.readable).isFalse()
        assertThat(BadgerProtocol.parseCapabilities(caps)?.canReceive).isTrue()
        assertThat(BadgerProtocol.parseCapabilities(caps)?.endpointId).isEqualTo(endpoint)
        assertThat(response(card.process(byteArrayOf(0x80.toByte(), 0xCB.toByte(), 0, 0, 0))).status)
            .isEqualTo(statuses.WRONG_PARAMETERS)
        assertThat(response(card.process(BadgerProtocol.query(BadgerProtocol.GET_PROFILE))).status).isEqualTo(statuses.CONDITIONS)
    }

    @Test
    fun profileIsStagedBeforePutAndStorageFailurePreventsSend() {
        val card = card(receiver = { _, _ -> error("PUT must not run without staging GET") })
        var staged: BadgerExchangePayload? = null
        val result = reader(card::process, stage = { profile, peerId ->
            assertThat(peerId).isEqualTo(endpoint)
            staged = profile
            false
        }).exchange()
        assertThat(staged).isEqualTo(bob)
        assertThat(result).isEqualTo(HceExchangeResult.Failed(HceExchangeResult.Failure.INBOX))
    }

    @Test
    fun advertisedMleMatchesResponseAndInvalidApdusReturnSpecificStatuses() {
        val card = card(ndef = ndefFile("https://example.com/${"a".repeat(200)}"))
        card.process(BadgerProtocol.selectAid(Type4Ndef.AID))
        card.process(selectType4File(Type4Ndef.CC_FILE_ID))
        val cc = response(card.process(readBinary(0, 15))).data
        card.process(selectType4File(Type4Ndef.NDEF_FILE_ID))
        val read = response(card.process(readBinary(0, 80)))
        assertThat(read.data.size).isEqualTo(BadgerProtocol.u16(cc, 3))
        card.process(BadgerProtocol.selectAid(BadgerProtocol.AID))
        assertThat(response(card.process(byteArrayOf(0, 0xCB.toByte(), 0, 0, 0))).status).isEqualTo(statuses.CLA_NOT_SUPPORTED)
        assertThat(response(card.process(byteArrayOf(0x80.toByte(), 0xCB.toByte(), 0, 1, 0))).status).isEqualTo(statuses.WRONG_PARAMETERS)
        assertThat(response(card.process(byteArrayOf(0x80.toByte(), 0xDA.toByte(), 1, 0, 16))).status).isEqualTo(statuses.WRONG_LENGTH)
        assertThat(response(card.process(BadgerProtocol.put(encode(alice), UUID.randomUUID()))).status).isEqualTo(statuses.CONDITIONS)
    }

    @Test
    fun unicodeProfileFitsAfterJsonEncodingAndKeepsValidName() {
        val large = alice.copy(name = "𠮷\"张".repeat(130), bio = "很长".repeat(150))
        val encoded = checkNotNull(BadgerExchangePayload.serialize(large, 100))
        assertThat(encoded.size).isAtMost(100)
        val parsed = checkNotNull(BadgerExchangePayload.deserialize(encoded))
        assertThat(parsed.name).isNotEmpty()
        assertThat(parsed.url).isEqualTo(alice.url)
        assertThat(BadgerExchangePayload.serialize(large, 10)).isNull()
    }

    private fun card(
        profile: BadgerExchangePayload? = bob,
        accepting: Boolean = true,
        ndef: ByteArray? = null,
        receiver: (UUID, ByteArray) -> Int = { _, _ -> statuses.OK },
        endpointId: UUID = endpoint,
    ) = BadgerCardSession({ true }, { accepting }, { profile?.let(::encode) }, { ndef?.let { Type4Ndef.ReadableFile(it) } }, receiver, endpointId)

    private fun reader(
        transceive: (ByteArray) -> ByteArray,
        canReturn: () -> Boolean = { true },
        stage: (BadgerExchangePayload, UUID) -> Boolean = { _, _ -> true },
    ) = BadgerReaderSession(transceive, 261, alice, stage, canReturn)

    private fun encode(profile: BadgerExchangePayload) = checkNotNull(BadgerExchangePayload.serialize(profile))
    private fun response(bytes: ByteArray) = checkNotNull(BadgerProtocol.response(bytes))

    private fun ndefFile(url: String): ByteArray {
        val bytes = NdefMessage(NdefRecord.createUri(url)).toByteArray()
        return BadgerProtocol.status(bytes.size) + bytes
    }
}
