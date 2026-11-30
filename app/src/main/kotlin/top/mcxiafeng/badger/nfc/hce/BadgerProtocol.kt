package top.mcxiafeng.badger.nfc.hce

import java.nio.ByteBuffer
import java.util.UUID

internal object BadgerProtocol {
    const val AID = "F04241444701"
    const val MAGIC = "badger1"
    const val MAJOR = 1
    const val MINOR = 0
    const val MAX_PROFILE_BYTES = 220
    const val LEGACY_MAX_PROFILE_BYTES = 240
    const val EXCHANGE_ID_BYTES = 16
    const val HEADER_BYTES = 5
    const val MAX_SHORT_DATA = 255
    const val MAX_SHORT_RESPONSE = 256
    const val CLA = 0x80
    const val SELECT = 0xA4
    const val GET_CAPABILITIES = 0xCB
    const val GET_PROFILE = 0xCA
    const val PUT_PROFILE = 0xDA
    const val LEGACY_P1 = 0
    const val V1_P1 = 1
    const val CAPABILITIES_WITH_ENDPOINT = 1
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

    data class Capabilities(
        val major: Int,
        val canProvide: Boolean,
        val canReceive: Boolean,
        val profileReady: Boolean,
        val maxProfileBytes: Int,
        val endpointId: UUID?,
    )

    fun capabilities(profileReady: Boolean, canReceive: Boolean, endpointId: UUID? = null): ByteArray = magic + byteArrayOf(
        MAJOR.toByte(), MINOR.toByte(), (CAN_READ or if (canReceive) CAN_RECEIVE else 0).toByte(),
        if (profileReady) 1 else 0, (MAX_PROFILE_BYTES shr 8).toByte(), MAX_PROFILE_BYTES.toByte(),
    ) + (endpointId?.let(::encodeId) ?: byteArrayOf())

    fun parseCapabilities(bytes: ByteArray): Capabilities? {
        if (bytes.size < CAPABILITY_BYTES || !bytes.copyOfRange(0, magic.size).contentEquals(magic)) return null
        val major = bytes[7].unsigned()
        val flags = bytes[9].unsigned()
        val ready = bytes[10].unsigned()
        val maximum = u16(bytes, 11)
        if (major == MAJOR && (ready !in 0..1 || maximum == 0)) return null
        val endpoint = if (bytes.size >= CAPABILITY_BYTES + EXCHANGE_ID_BYTES) decodeId(bytes, CAPABILITY_BYTES) else null
        return Capabilities(major, flags and CAN_READ != 0, flags and CAN_RECEIVE != 0, ready == 1, maximum, endpoint)
    }

    fun query(ins: Int, p1: Int = 0): ByteArray = byteArrayOf(CLA.toByte(), ins.toByte(), p1.toByte(), 0, 0)

    fun selectAid(aid: String): ByteArray {
        val data = aid.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return byteArrayOf(0, SELECT.toByte(), 4, 0, data.size.toByte()) + data + byteArrayOf(0)
    }

    fun put(profile: ByteArray, id: UUID?): ByteArray {
        val data = if (id == null) profile else encodeId(id) + profile
        require(data.size in 1..MAX_SHORT_DATA)
        val p1 = if (id == null) LEGACY_P1 else V1_P1
        return byteArrayOf(CLA.toByte(), PUT_PROFILE.toByte(), p1.toByte(), 0, data.size.toByte()) + data
    }

    fun validatePrivate(command: ByteArray): Int {
        if (command.size < 4) return WRONG_LENGTH
        if (command[0].unsigned() != CLA) return CLA_NOT_SUPPORTED
        val ins = command[1].unsigned()
        val p1 = command[2].unsigned()
        val supportedP1 = p1 == LEGACY_P1 || (ins == PUT_PROFILE && p1 == V1_P1) ||
            (ins == GET_CAPABILITIES && p1 == CAPABILITIES_WITH_ENDPOINT)
        if (command[3].unsigned() != 0 || !supportedP1) {
            return WRONG_PARAMETERS
        }
        return when (ins) {
            GET_CAPABILITIES, GET_PROFILE -> if (command.size == HEADER_BYTES && command[4].unsigned() == 0) OK else WRONG_LENGTH
            PUT_PROFILE -> validatePut(command, p1)
            else -> INS_NOT_SUPPORTED
        }
    }

    private fun validatePut(command: ByteArray, p1: Int): Int {
        if (command.size <= HEADER_BYTES) return WRONG_LENGTH
        val length = command[4].unsigned()
        val min = if (p1 == V1_P1) EXCHANGE_ID_BYTES + 1 else 1
        val max = if (p1 == V1_P1) EXCHANGE_ID_BYTES + MAX_PROFILE_BYTES else LEGACY_MAX_PROFILE_BYTES
        return if (length in min..max && command.size == HEADER_BYTES + length) OK else WRONG_LENGTH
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
