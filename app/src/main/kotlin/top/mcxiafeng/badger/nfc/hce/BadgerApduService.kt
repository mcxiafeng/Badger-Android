package top.mcxiafeng.badger.nfc.hce

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import java.util.Arrays

/**
 * Badger HCE endpoint. A single RF session is still Reader -> Card at the NFC layer,
 * but the application protocol is bidirectional: Reader GETs this profile, then PUTs
 * its own profile to this service. The Card persists the received profile before 9000.
 */
class BadgerApduService : HostApduService() {
    private var privateAidSelected = false
    private var appSelected = false
    private var ccSelected = false
    private var ndefSelected = false
    private lateinit var apduThread: HandlerThread
    private lateinit var apduHandler: Handler

    override fun onCreate() {
        super.onCreate()
        apduThread = HandlerThread("Badger-HCE-APDU").apply { start() }
        apduHandler = Handler(apduThread.looper)
        restoreProfile()
    }

    private fun restoreProfile() {
        val profile = HcePrefs.loadProfile(applicationContext)
        HceState.setEmulatedProfile(profile?.url, profile?.name, profile?.bio)
        HcePrefs.loadPendingIncoming(applicationContext)?.let(HceState::postExchange)
        Log.d(TAG, "HCE profile restored: enabled=${HcePrefs.isEnabled(applicationContext)}, ready=${profile != null}")
    }

    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray? {
        if (commandApdu == null || commandApdu.size < 4) return SW_WRONG_LENGTH
        val copy = commandApdu.copyOf()
        apduHandler.post { sendResponseApdu(handleCommandApdu(copy)) }
        return null
    }

    private fun handleCommandApdu(apdu: ByteArray): ByteArray {
        Log.d(TAG, "APDU ${apdu.toHex()}")
        if (isSelectAid(apdu, BadgerExchangePayload.AID)) {
            resetNdefSelection()
            privateAidSelected = HcePrefs.isEnabled(applicationContext) && HceState.hasEmulatedProfile()
            return if (privateAidSelected) SW_OK else SW_NOT_FOUND
        }
        if (isSelectAid(apdu, NDEF_AID)) {
            privateAidSelected = false
            appSelected = HcePrefs.isEnabled(applicationContext) && HceState.hasEmulatedProfile()
            ccSelected = false
            ndefSelected = false
            return if (appSelected) SW_OK else SW_NOT_FOUND
        }

        if (privateAidSelected) return processPrivateCommand(apdu)
        if (!appSelected) return SW_NOT_FOUND

        if (isSelectFile(apdu)) {
            if (apdu.size < 7 || (apdu[4].toInt() and 0xFF) != 2) return SW_WRONG_LENGTH
            val fileId = u16(apdu[5], apdu[6])
            ccSelected = fileId == CC_FILE_ID
            ndefSelected = fileId == NDEF_FILE_ID
            return if (ccSelected || ndefSelected) SW_OK else SW_NOT_FOUND
        }
        if (isReadBinary(apdu)) {
            if (apdu.size < 5) return SW_WRONG_LENGTH
            val offset = u16(apdu[2], apdu[3])
            val le = (apdu[4].toInt() and 0xFF).let { if (it == 0) 256 else it }
            val file = when { ccSelected -> CC_FILE; ndefSelected -> buildNdefFile(); else -> return SW_CONDITIONS }
            if (offset >= file.size) return SW_OFFSET
            val end = minOf(file.size, offset + le)
            val boundedEnd = minOf(end, offset + 59)
            return Arrays.copyOfRange(file, offset, boundedEnd) + SW_OK
        }
        return SW_INS_NOT_SUPPORTED
    }

    private fun processPrivateCommand(apdu: ByteArray): ByteArray {
        if (!HcePrefs.isEnabled(applicationContext)) return SW_CONDITIONS
        if (apdu.size < 4) return SW_WRONG_LENGTH
        return when (apdu[1].toInt() and 0xFF) {
            INS_GET_PROFILE -> {
                val profile = currentPayload() ?: return SW_CONDITIONS
                val data = BadgerExchangePayload.serialize(profile)
                if (data.size > MAX_APDU_DATA) SW_WRONG_LENGTH else data + SW_OK
            }
            INS_PUT_PROFILE -> {
                if (apdu.size < 5) return SW_WRONG_LENGTH
                val lc = apdu[4].toInt() and 0xFF
                if (lc == 0 || apdu.size != 5 + lc || lc > MAX_APDU_DATA) return SW_WRONG_LENGTH
                val payload = BadgerExchangePayload.deserialize(apdu.copyOfRange(5, 5 + lc)) ?: return SW_DATA_INVALID
                if (payload.name.isBlank()) return SW_DATA_INVALID
                // commit before acknowledging; a killed process must not lose a successful transfer.
                if (!HcePrefs.savePendingIncoming(applicationContext, payload)) return SW_CONDITIONS
                HceState.postExchange(payload)
                SW_OK
            }
            else -> SW_INS_NOT_SUPPORTED
        }
    }

    override fun onDeactivated(reason: Int) {
        Log.d(TAG, "onDeactivated reason=$reason")
        if (::apduHandler.isInitialized) apduHandler.post {
            privateAidSelected = false
            resetNdefSelection()
        }
    }

    override fun onDestroy() {
        if (::apduThread.isInitialized) apduThread.quitSafely()
        super.onDestroy()
    }

    private fun resetNdefSelection() { appSelected = false; ccSelected = false; ndefSelected = false }

    private fun currentPayload(): BadgerExchangePayload? {
        if (!HcePrefs.isEnabled(applicationContext)) return null
        val url = HceState.emulatedUrl
        val name = HceState.emulatedName
        if (url == null && name.isNullOrBlank()) return null
        return BadgerExchangePayload(name.orEmpty(), HceState.emulatedBio, url)
    }

    private fun buildNdefFile(): ByteArray {
        val url = HceState.emulatedUrl ?: return byteArrayOf(0, 0)
        val ndef = NdefMessage(NdefRecord.createUri(url)).toByteArray()
        if (ndef.size > MAX_NDEF_BYTES) return byteArrayOf(0, 0)
        return byteArrayOf((ndef.size shr 8).toByte(), ndef.size.toByte()) + ndef
    }

    private fun isSelectAid(a: ByteArray, aid: String): Boolean {
        if (a.size < 5) return false
        if (a[0] != 0.toByte() || a[1] != 0xA4.toByte() || a[2] != 0x04.toByte()) return false
        val lc = a[4].toInt() and 0xFF
        val bytes = aid.hexToBytes()
        return lc == bytes.size && a.size >= 5 + lc && a.copyOfRange(5, 5 + lc).contentEquals(bytes)
    }
    private fun isSelectFile(a: ByteArray) = a.size >= 4 && a[0] == 0.toByte() && a[1] == 0xA4.toByte() && a[2] == 0.toByte() && a[3] == 0x0C.toByte()
    private fun isReadBinary(a: ByteArray) = a.size >= 4 && a[0] == 0.toByte() && a[1] == 0xB0.toByte()
    private fun u16(a: Byte, b: Byte) = ((a.toInt() and 0xFF) shl 8) or (b.toInt() and 0xFF)
    private fun String.hexToBytes() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.toHex() = joinToString("") { "%02X".format(it) }

    companion object {
        private const val TAG = "BadgerApduService"
        private const val NDEF_AID = "D2760000850101"
        private const val CC_FILE_ID = 0xE103
        private const val NDEF_FILE_ID = 0xE104
        private const val INS_GET_PROFILE = 0xCA
        private const val INS_PUT_PROFILE = 0xDA
        private const val MAX_APDU_DATA = 240
        private const val MAX_NDEF_BYTES = 1022
        private val SW_OK = byteArrayOf(0x90.toByte(), 0x00)
        private val SW_NOT_FOUND = byteArrayOf(0x6A.toByte(), 0x82.toByte())
        private val SW_WRONG_LENGTH = byteArrayOf(0x67, 0x00)
        private val SW_CONDITIONS = byteArrayOf(0x69, 0x85.toByte())
        private val SW_OFFSET = byteArrayOf(0x6B, 0x00)
        private val SW_INS_NOT_SUPPORTED = byteArrayOf(0x6D, 0x00)
        private val SW_DATA_INVALID = byteArrayOf(0x6A, 0x80.toByte())
        private val CC_FILE = byteArrayOf(0x00,0x0F,0x20,0x00,0x3B,0x00,0x34,0x04,0x06,0xE1.toByte(),0x04,0x04,0x00,0x00,0xFF.toByte())
    }
}
