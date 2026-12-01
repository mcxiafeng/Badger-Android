package top.mcxiafeng.badger.nfc.hce

import android.nfc.NdefMessage
import android.nfc.NdefRecord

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
    private const val MAX_SHARE_FILE_CAPACITY = 1088
    private const val MAX_SHARE_MESSAGE_BYTES = MAX_SHARE_FILE_CAPACITY - NLEN_BYTES
    private const val CC_BYTES = 15
    private const val NDEF_FILE_CONTROL_TLV = 0x04
    private const val NDEF_FILE_CONTROL_LENGTH = 6

    class ReadableFile(val bytes: ByteArray, val isCurrent: () -> Boolean = { true }) {
        fun capabilityContainer(): ByteArray = Type4Ndef.capabilityContainer(maxOf(FILE_CAPACITY, bytes.size))
    }

    private fun capabilityContainer(fileCapacity: Int): ByteArray = byteArrayOf(
        0, CC_BYTES.toByte(), 0x20,
        0, MAX_READ_BYTES.toByte(), 0, MAX_COMMAND_BYTES.toByte(),
        NDEF_FILE_CONTROL_TLV.toByte(), NDEF_FILE_CONTROL_LENGTH.toByte(),
        (NDEF_FILE_ID shr 8).toByte(), NDEF_FILE_ID.toByte(),
        (fileCapacity shr 8).toByte(), fileCapacity.toByte(), 0, 0xFF.toByte(),
    )

    private const val SHARE_DOMAIN = "badger.mcxiafeng.top"
    private const val SHARE_TYPE = "card"
    private val shareRecord = NdefRecord.createExternal(SHARE_DOMAIN, SHARE_TYPE, byteArrayOf(1))

    fun linkFile(url: String): ByteArray? = uriRecord(url)?.let { encode(arrayOf(it)) }

    fun shareFile(url: String?): ByteArray = url?.let(::uriRecord)?.let { encode(arrayOf(it, shareRecord), MAX_SHARE_MESSAGE_BYTES) }
        ?: checkNotNull(encode(arrayOf(shareRecord)))

    fun isBadgerShare(messages: List<NdefMessage>): Boolean = messages.any { message ->
        message.records.any { it == shareRecord }
    }

    private fun uriRecord(url: String): NdefRecord? = url.takeIf(BadgerExchangePayload::isShareUrl)
        ?.let(NdefRecord::createUri)

    private fun encode(records: Array<NdefRecord>, maximum: Int = MAX_MESSAGE_BYTES): ByteArray? {
        val message = NdefMessage(records).toByteArray()
        if (message.size > maximum) return null
        return BadgerProtocol.status(message.size) + message
    }
}
