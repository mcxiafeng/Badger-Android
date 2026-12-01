package top.mcxiafeng.badger.nfc.hce

import java.nio.ByteBuffer
import java.util.UUID

internal object BadgerProtocol {
    const val AID = "F04241444701"
    const val MAGIC = "badger1"
    const val MAJOR = 1
    const val MINOR = 0
    const val MAX_PROFILE_BYTES = 220
    const val EXCHANGE_ID_BYTES = 16
    const val HEADER_BYTES = 5
    const val MAX_SHORT_DATA = 255
    const val MAX_SHORT_RESPONSE = 256
    const val CLA = 0x80
    const val SELECT = 0xA4
    const val GET_CAPABILITIES = 0xCB
    const val GET_PROFILE = 0xCA
    const val PUT_PROFILE = 0xDA
    const val EXCHANGE_P1 = 1
    const val OK = 0x9000
    const val WRONG_LENGTH = 0x6700
    const val CONDITIONS = 0x6985
    const val DATA_INVALID = 0x6A80
    const val NOT_FOUND = 0x6A82
    const val WRONG_PARAMETERS = 0x6A86
    const val WRONG_OFFSET = 0x6B00
    const val INS_NOT_SUPPORTED = 0x6D00
    const val CLA_NOT_SUPPORTED = 0x6E00

    private const val CAN_READ = 1
    private const val CAN_RECEIVE = 2
    private const val CAPABILITY_BYTES = 13
    private val magic = MAGIC.encodeToByteArray()

    data class Capabilities(val readable: Boolean, val canReceive: Boolean, val maxProfileBytes: Int, val endpointId: UUID)

    fun capabilities(profileReady: Boolean, canReceive: Boolean, endpointId: UUID): ByteArray = magic + byteArrayOf(
        MAJOR.toByte(), MINOR.toByte(), (CAN_READ or if (canReceive) CAN_RECEIVE else 0).toByte(),
        if (profileReady) 1 else 0, (MAX_PROFILE_BYTES shr 8).toByte(), MAX_PROFILE_BYTES.toByte(),
    ) + encodeId(endpointId)

    fun parseCapabilities(bytes: ByteArray): Capabilities? {
        if (bytes.size != CAPABILITY_BYTES + EXCHANGE_ID_BYTES ||
            !bytes.copyOfRange(0, magic.size).contentEquals(magic) || bytes[7].unsigned() != MAJOR) return null
        val flags = bytes[9].unsigned()
        val ready = bytes[10].unsigned()
        val maximum = u16(bytes, 11)
        if (ready !in 0..1 || maximum == 0) return null
        return Capabilities(ready == 1 && flags and CAN_READ != 0, flags and CAN_RECEIVE != 0,
            maximum, decodeId(bytes, CAPABILITY_BYTES))
    }

    fun query(ins: Int): ByteArray = byteArrayOf(CLA.toByte(), ins.toByte(),
        if (ins == GET_CAPABILITIES) EXCHANGE_P1.toByte() else 0, 0, 0)

    fun selectAid(aid: String): ByteArray {
        val data = aid.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return byteArrayOf(0, SELECT.toByte(), 4, 0, data.size.toByte()) + data + byteArrayOf(0)
    }

    fun put(profile: ByteArray, id: UUID): ByteArray {
        val data = encodeId(id) + profile
        require(profile.size in 1..MAX_PROFILE_BYTES)
        return byteArrayOf(CLA.toByte(), PUT_PROFILE.toByte(), EXCHANGE_P1.toByte(), 0, data.size.toByte()) + data
    }

    fun validatePrivate(command: ByteArray): Int {
        if (command.size < 4) return WRONG_LENGTH
        if (command[0].unsigned() != CLA) return CLA_NOT_SUPPORTED
        val ins = command[1].unsigned()
        val expectedP1 = when (ins) {
            GET_PROFILE -> 0
            GET_CAPABILITIES, PUT_PROFILE -> EXCHANGE_P1
            else -> return INS_NOT_SUPPORTED
        }
        if (command[2].unsigned() != expectedP1 || command[3].unsigned() != 0) return WRONG_PARAMETERS
        if (command.size < HEADER_BYTES) return WRONG_LENGTH
        val length = command[4].unsigned()
        return if (ins == PUT_PROFILE) {
            if (length in (EXCHANGE_ID_BYTES + 1)..(EXCHANGE_ID_BYTES + MAX_PROFILE_BYTES) &&
                command.size == HEADER_BYTES + length) OK else WRONG_LENGTH
        } else if (length == 0 && command.size == HEADER_BYTES) OK else WRONG_LENGTH
    }

    fun decodeId(bytes: ByteArray, offset: Int = HEADER_BYTES): UUID = ByteBuffer.wrap(bytes, offset, EXCHANGE_ID_BYTES).let {
        UUID(it.long, it.long)
    }

    private fun encodeId(id: UUID): ByteArray = ByteBuffer.allocate(EXCHANGE_ID_BYTES)
        .putLong(id.mostSignificantBits).putLong(id.leastSignificantBits).array()

    data class Response(val status: Int, val data: ByteArray)

    fun response(bytes: ByteArray): Response? {
        if (bytes.size < 2) return null
        val end = bytes.size - 2
        return Response(u16(bytes, end), bytes.copyOf(end))
    }

    fun status(value: Int): ByteArray = byteArrayOf((value shr 8).toByte(), value.toByte())
    fun u16(bytes: ByteArray, offset: Int): Int = (bytes[offset].unsigned() shl 8) or bytes[offset + 1].unsigned()
    fun Byte.unsigned(): Int = toInt() and 0xFF
}
