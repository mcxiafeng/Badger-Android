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
    fun capabilityWireLayoutAndProfileReadinessAreIndependent() {
        val card = card(profile = null)
        assertThat(response(card.process(BadgerProtocol.selectAid(BadgerProtocol.AID))).status).isEqualTo(statuses.OK)
        val caps = response(card.process(BadgerProtocol.query(BadgerProtocol.GET_CAPABILITIES)))
        assertThat(caps.data.toList()).isEqualTo("badger1".encodeToByteArray().toList() + listOf<Byte>(1, 0, 3, 0, 0, 0xDC.toByte()))
        assertThat(BadgerProtocol.parseCapabilities(caps.data)?.canReceive).isTrue()
        assertThat(response(card.process(BadgerProtocol.query(BadgerProtocol.GET_PROFILE))).status).isEqualTo(statuses.CONDITIONS)
    }

    @Test
    fun exchangeGetsAndPutsInOneCommandSequence() {
        val ins = mutableListOf<Int>()
        val received = mutableListOf<Pair<UUID?, BadgerExchangePayload?>>()
        val card = card(receiver = { id, data ->
            received += id to BadgerExchangePayload.deserialize(data)
            statuses.OK
        })
        val result = reader({ command -> ins += command[1].unsigned(); card.process(command) }).exchange()
        assertThat(result).isEqualTo(HceExchangeResult.Complete(bob))
        assertThat(ins).containsExactly(0xA4, 0xCB, 0xCA, 0xDA).inOrder()
        assertThat(received.single().first).isNotNull()
        assertThat(received.single().second).isEqualTo(alice)
    }

    @Test
    fun missingProfileSendsOnlyAndReadOnlyCardNeverReceivesPut() {
        val noProfile = card(profile = null)
        assertThat(reader(noProfile::process).exchange()).isEqualTo(HceExchangeResult.SentOnly)
        val readOnly = card(accepting = false, receiver = { _, _ -> error("PUT must be skipped") })
        assertThat(reader(readOnly::process).exchange()).isEqualTo(HceExchangeResult.ReceivedOnly(bob))
        val noLocal = card(receiver = { _, _ -> error("PUT must be skipped") })
        assertThat(reader(noLocal::process, local = null).exchange()).isEqualTo(HceExchangeResult.ReceivedOnly(bob))
    }

    @Test
    fun explicitUnsupportedInstructionUsesLegacyPutAndOldReaderCanStillWrite() {
        var receivedLegacy = false
        val card = card(receiver = { id, _ -> receivedLegacy = id == null; statuses.OK })
        val result = reader({ command ->
            if (command[1].unsigned() == BadgerProtocol.GET_CAPABILITIES) BadgerProtocol.status(statuses.INS_NOT_SUPPORTED)
            else card.process(command)
        }).exchange()
        assertThat(result).isEqualTo(HceExchangeResult.Complete(bob))
        assertThat(receivedLegacy).isTrue()
        val oldReader = card()
        oldReader.process(BadgerProtocol.selectAid(BadgerProtocol.AID))
        val oldPut = BadgerProtocol.put(encode(alice), null)
        assertThat(response(oldReader.process(oldPut)).status).isEqualTo(statuses.OK)
    }

    @Test
    fun explicitPrivateRejectionFallsBackButTagLossDoesNot() {
        val url = "https://example.com/public"
        val card = card(ndef = ndefFile(url))
        val io = { command: ByteArray ->
            if (command.contentEquals(BadgerProtocol.selectAid(BadgerProtocol.AID))) BadgerProtocol.status(statuses.NOT_FOUND)
            else card.process(command)
        }
        assertThat(reader(io).exchange()).isEqualTo(HceExchangeResult.PublicLink(url))
        var count = 0
        assertThat(reader({ count++; throw TagLostException() }).exchange())
            .isEqualTo(HceExchangeResult.Failed(HceExchangeResult.Failure.COMMUNICATION))
        assertThat(count).isEqualTo(1)
    }

    @Test
    fun unknownMajorDoesNotPerformPrivateGetOrPut() {
        val url = "https://example.com/public"
        val card = card(ndef = ndefFile(url))
        val result = reader({ command ->
            when (command[1].unsigned()) {
                BadgerProtocol.GET_CAPABILITIES -> BadgerProtocol.capabilities(true, true).also { it[7] = 2 } + BadgerProtocol.status(statuses.OK)
                BadgerProtocol.GET_PROFILE, BadgerProtocol.PUT_PROFILE -> error("Private exchange must stop")
                else -> card.process(command)
            }
        }).exchange()
        assertThat(result).isEqualTo(HceExchangeResult.PublicLink(url))
    }

    @Test
    fun putLossRetainsGetAndRetrySendsExactlyTheSameBody() {
        val commands = mutableListOf<List<Byte>>()
        var pending: HcePrefs.Outgoing? = null
        val first = card()
        val result = reader({ command ->
            val reply = first.process(command)
            if (command[1].unsigned() == BadgerProtocol.PUT_PROFILE) {
                commands.add(command.toList())
                throw TagLostException()
            }
            reply
        }, remember = { pending = it; true }).exchange()
        assertThat(result).isEqualTo(HceExchangeResult.ReceivedOnly(bob, HceExchangeResult.Failure.DELIVERY_UNKNOWN))
        val second = card(accepting = false)
        val retry = reader({ command ->
            check(command[1].unsigned() != BadgerProtocol.GET_PROFILE)
            if (command[1].unsigned() == BadgerProtocol.PUT_PROFILE) commands.add(command.toList())
            second.process(command)
        }, local = alice.copy(name = "Edited"), pending = checkNotNull(pending), retry = true,
            forget = { pending = null; true }, stage = { _, _, _ -> error("Retry must not reopen the inbox") }).exchange()
        assertThat(retry).isEqualTo(HceExchangeResult.SentOnly)
        assertThat(commands.size).isEqualTo(2)
        assertThat(commands[1]).isEqualTo(commands[0])
        assertThat(pending).isNull()
    }

    @Test
    fun profileIsStagedBeforePutAndStorageFailurePreventsSend() {
        val card = card(receiver = { _, _ -> error("PUT must not run without staging GET") })
        var staged: BadgerExchangePayload? = null
        val result = reader(card::process, stage = { profile, peerId, _ ->
            assertThat(peerId).isEqualTo(endpoint)
            staged = profile
            false
        }).exchange()
        assertThat(staged).isEqualTo(bob)
        assertThat(result).isEqualTo(HceExchangeResult.Failed(HceExchangeResult.Failure.INBOX))
    }

    @Test
    fun anotherDeviceCannotReceiveAReplayedPutOrStageAPhantomCard() {
        val pending = HcePrefs.Outgoing(UUID.randomUUID(), encode(alice), endpoint)
        val other = card(endpointId = UUID.randomUUID(), receiver = { _, _ ->
            error("PUT must never be replayed to another endpoint")
        })
        assertThat(reader(other::process, pending = pending, retry = true,
            stage = { _, _, _ -> error("Wrong endpoint must be rejected before GET") }).exchange())
            .isEqualTo(HceExchangeResult.Failed(HceExchangeResult.Failure.DIFFERENT_PEER))
    }

    @Test
    fun readBinaryUsesPeerMleAndStartsAfterTheLengthHeader() {
        val file = ndefFile("https://example.com/${"abcd".repeat(70)}")
        val card = card(ndef = file)
        var selectedNdef = false
        val offsets = mutableListOf<Int>()
        val bytes = Type4Ndef.readMessage { command ->
            val reply = card.process(command)
            if (command.contentEquals(Type4Ndef.selectFile(Type4Ndef.NDEF_FILE_ID))) selectedNdef = true
            if (command[1].unsigned() == Type4Ndef.READ_BINARY && !selectedNdef && BadgerProtocol.u16(command, 2) == 0) {
                reply[4] = 15
            } else if (command[1].unsigned() == Type4Ndef.READ_BINARY && selectedNdef) {
                offsets += BadgerProtocol.u16(command, 2)
                assertThat(command[4].unsigned()).isAtMost(15)
            }
            reply
        }
        assertThat(bytes).isEqualTo(file.copyOfRange(2, file.size))
        assertThat(offsets.take(3)).containsExactly(0, 2, 17).inOrder()
    }

    @Test
    fun advertisedMleMatchesResponseAndInvalidApdusReturnSpecificStatuses() {
        val card = card(ndef = ndefFile("https://example.com/${"a".repeat(200)}"))
        card.process(BadgerProtocol.selectAid(Type4Ndef.AID))
        card.process(Type4Ndef.selectFile(Type4Ndef.CC_FILE_ID))
        val cc = response(card.process(Type4Ndef.readBinary(0, 15))).data
        card.process(Type4Ndef.selectFile(Type4Ndef.NDEF_FILE_ID))
        val read = response(card.process(Type4Ndef.readBinary(0, 80)))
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
        receiver: (UUID?, ByteArray) -> Int = { _, _ -> statuses.OK },
        endpointId: UUID = endpoint,
    ) = BadgerCardSession({ true }, { accepting }, { profile?.let(::encode) }, { ndef }, receiver, endpointId)

    private fun reader(
        transceive: (ByteArray) -> ByteArray,
        local: BadgerExchangePayload? = alice,
        pending: HcePrefs.Outgoing? = null,
        retry: Boolean = false,
        remember: (HcePrefs.Outgoing) -> Boolean = { true },
        forget: (UUID) -> Boolean = { true },
        stage: (BadgerExchangePayload, UUID?, String) -> Boolean = { _, _, _ -> true },
    ) = BadgerReaderSession(transceive, 261, local, pending, retry, remember, forget, stage)

    private fun encode(profile: BadgerExchangePayload) = checkNotNull(BadgerExchangePayload.serialize(profile))
    private fun response(bytes: ByteArray) = checkNotNull(BadgerProtocol.response(bytes))

    private fun ndefFile(url: String): ByteArray {
        val bytes = NdefMessage(NdefRecord.createUri(url)).toByteArray()
        return BadgerProtocol.status(bytes.size) + bytes
    }
}
