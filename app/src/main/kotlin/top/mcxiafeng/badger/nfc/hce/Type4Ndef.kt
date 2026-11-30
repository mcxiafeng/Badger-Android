package top.mcxiafeng.badger.nfc.hce

import top.mcxiafeng.badger.nfc.hce.BadgerProtocol.unsigned

internal object Type4Ndef {
    const val AID = "D2760000850101"
    const val CC_FILE_ID = 0xE103
    const val NDEF_FILE_ID = 0xE104
    const val READ_BINARY = 0xB0
    const val MAX_READ_BYTES = 59
    const val MAX_COMMAND_BYTES = 59
    const val FILE_CAPACITY = 1024
    const val NLEN_BYTES = 2
    const val MAX_MESSAGE_BYTES = FILE_CAPACITY - NLEN_BYTES
    private const val CC_BYTES = 15
    private const val CC_HEADER_BYTES = 7
    private const val MIN_MLE = 15
    private const val MAX_CC_BYTES = 1024
    private const val NDEF_FILE_CONTROL_TLV = 0x04
    private const val NDEF_FILE_CONTROL_LENGTH = 6
    private const val END_TLV = 0xFE

    val capabilityContainer: ByteArray
        get() = byteArrayOf(
            0, CC_BYTES.toByte(), 0x20,
            0, MAX_READ_BYTES.toByte(), 0, MAX_COMMAND_BYTES.toByte(),
            NDEF_FILE_CONTROL_TLV.toByte(), NDEF_FILE_CONTROL_LENGTH.toByte(),
            (NDEF_FILE_ID shr 8).toByte(), NDEF_FILE_ID.toByte(),
            (FILE_CAPACITY shr 8).toByte(), FILE_CAPACITY.toByte(), 0, 0xFF.toByte(),
        )

    fun selectFile(id: Int): ByteArray = byteArrayOf(0, BadgerProtocol.SELECT.toByte(), 0, 0x0C, 2, (id shr 8).toByte(), id.toByte())

    fun readBinary(offset: Int, length: Int): ByteArray = byteArrayOf(
        0, READ_BINARY.toByte(), (offset shr 8).toByte(), offset.toByte(), length.toByte(),
    )

    fun readMessage(transceive: (ByteArray) -> ByteArray): ByteArray? {
        fun send(command: ByteArray) = BadgerProtocol.response(transceive(command))?.takeIf { it.status == BadgerProtocol.OK }
        fun read(offset: Int, count: Int) = send(readBinary(offset, count))?.data?.takeIf { it.size == count }

        if (send(BadgerProtocol.selectAid(AID)) == null || send(selectFile(CC_FILE_ID)) == null) return null
        val first = read(0, CC_BYTES) ?: return null
        val ccLength = BadgerProtocol.u16(first, 0)
        val mle = BadgerProtocol.u16(first, 3).coerceAtMost(BadgerProtocol.MAX_SHORT_RESPONSE)
        if (ccLength !in CC_BYTES..MAX_CC_BYTES || mle < MIN_MLE || first[2].unsigned() shr 4 != 2) return null
        val extra = readFile(CC_BYTES, ccLength - CC_BYTES, mle, ::read) ?: return null
        val ccData = first.copyOfRange(CC_HEADER_BYTES, first.size) + extra
        val file = findReadableFile(ccData) ?: return null
        if (send(selectFile(file.first)) == null) return null
        val nlen = BadgerProtocol.u16(read(0, NLEN_BYTES) ?: return null, 0)
        val maximum = minOf(file.second - NLEN_BYTES, MAX_MESSAGE_BYTES)
        if (nlen !in 1..maximum) return null
        return readFile(NLEN_BYTES, nlen, mle, ::read)
    }

    private fun findReadableFile(tlvs: ByteArray): Pair<Int, Int>? {
        var offset = 0
        while (offset < tlvs.size) {
            val type = tlvs[offset++].unsigned()
            if (type == 0) continue
            if (type == END_TLV || offset == tlvs.size) return null
            val length = tlvs[offset++].unsigned()
            if (length > tlvs.size - offset) return null
            if (type == NDEF_FILE_CONTROL_TLV && length == NDEF_FILE_CONTROL_LENGTH && tlvs[offset + 4].unsigned() == 0) {
                return BadgerProtocol.u16(tlvs, offset) to BadgerProtocol.u16(tlvs, offset + 2)
            }
            offset += length
        }
        return null
    }

    private fun readFile(start: Int, length: Int, mle: Int, read: (Int, Int) -> ByteArray?): ByteArray? {
        val bytes = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val count = minOf(mle, length - offset)
            val part = read(start + offset, count) ?: return null
            part.copyInto(bytes, offset)
            offset += count
        }
        return bytes
    }
}
