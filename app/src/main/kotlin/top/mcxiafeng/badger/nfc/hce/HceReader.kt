package top.mcxiafeng.badger.nfc.hce

import android.nfc.NdefRecord
import android.nfc.NdefMessage
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.Ndef
import android.util.Log

/** One RF activation, bidirectional application exchange: GET peer profile, then PUT ours. */
object HceReader {
    const val RECEIVE_MODE_WINDOW_MS = 30_000L
    fun startReceiveMode() { HceState.receiveModeUntil = android.os.SystemClock.elapsedRealtime() + RECEIVE_MODE_WINDOW_MS }
    fun cancelReceiveMode() = HceState.clearReceiveMode()
    fun onTagDiscovered(tag: Tag) { try { readTag(tag) } finally { HceState.clearReceiveMode() } }
    fun onTagDiscoveredPassively(tag: Tag) = readTag(tag)

    private fun readTag(tag: Tag) {
        val result = exchangeWithBadger(tag)
        if (result != null) {
            HceState.postExchange(result)
            return
        }
        val url = readNdefViaIsoDep(tag) ?: readNdefUrl(tag)
        if (url != null) HceState.postUrl(url) else Log.d(TAG, "No supported NFC payload")
    }

    /** Returns the remote profile only after the reverse PUT has been acknowledged. */
    private fun exchangeWithBadger(tag: Tag): BadgerExchangePayload? {
        val iso = IsoDep.get(tag) ?: return null
        return try {
            iso.connect()
            iso.timeout = 3500
            val select = transceiveOk(iso, command(0xA4, 0x04, 0x00, BadgerExchangePayload.AID.hex())) ?: return null
            val remoteBytes = transceiveData(iso, byteArrayOf(0x80.toByte(), 0xCA.toByte(), 0x00, 0x00, 0x00)) ?: return null
            val remote = BadgerExchangePayload.deserialize(remoteBytes) ?: return null
            val local = HceState.currentPayload()
            if (local != null) {
                val body = BadgerExchangePayload.serialize(local)
                if (body.size > 240) return null
                val put = byteArrayOf(0x80.toByte(), 0xDA.toByte(), 0x00, 0x00, body.size.toByte()) + body
                if (!isSuccess(iso.transceive(put))) return null
            }
            Log.i(TAG, "Bidirectional exchange complete: remote=${remote.name}, reversePut=${local != null}")
            remote
        } catch (e: Exception) {
            Log.d(TAG, "Badger APDU exchange unavailable", e)
            null
        } finally { try { iso.close() } catch (_: Exception) { } }
    }

    private fun transceiveOk(iso: IsoDep, apdu: ByteArray): ByteArray? {
        val r = iso.transceive(apdu)
        return r.takeIf { isSuccess(it) }
    }
    private fun transceiveData(iso: IsoDep, apdu: ByteArray): ByteArray? {
        val r = iso.transceive(apdu)
        if (!isSuccess(r) || r.size <= 2) return null
        return r.copyOfRange(0, r.size - 2)
    }
    private fun isSuccess(r: ByteArray) = r.size >= 2 && r[r.size-2] == 0x90.toByte() && r[r.size-1] == 0.toByte()
    private fun command(ins: Int, p1: Int, p2: Int, data: ByteArray): ByteArray =
        byteArrayOf(0x00, ins.toByte(), p1.toByte(), p2.toByte(), data.size.toByte()) + data + byteArrayOf(0x00)


    /** Type 4 Tag fallback implemented directly over IsoDep; does not depend on Ndef tech enumeration. */
    private fun readNdefViaIsoDep(tag: Tag): String? {
        val iso = IsoDep.get(tag) ?: return null
        return try {
            iso.connect(); iso.timeout = 3500
            if (!ok(iso.transceive(selectAid("D2760000850101")))) return null
            if (!ok(iso.transceive(selectFile(0xE103)))) return null
            val ccResp = iso.transceive(readBinary(0, 15))
            if (!ok(ccResp)) return null
            val cc = ccResp.copyOfRange(0, ccResp.size - 2)
            if (cc.size < 15) return null
            val ndefFileId = ((cc[9].toInt() and 0xFF) shl 8) or (cc[10].toInt() and 0xFF)
            if (!ok(iso.transceive(selectFile(ndefFileId)))) return null
            val nlenResp = iso.transceive(readBinary(0, 2))
            if (!ok(nlenResp) || nlenResp.size < 4) return null
            val nlen = ((nlenResp[0].toInt() and 0xFF) shl 8) or (nlenResp[1].toInt() and 0xFF)
            if (nlen !in 1..1024) return null
            val bytes = ByteArray(nlen)
            var offset = 0
            while (offset < nlen) {
                val count = minOf(0x3B, nlen - offset)
                val response = iso.transceive(readBinary(offset, count))
                if (!ok(response) || response.size - 2 != count) return null
                response.copyInto(bytes, offset, 0, count)
                offset += count
            }
            NdefMessage(bytes).records.firstNotNullOfOrNull { record ->
                if (record.tnf == NdefRecord.TNF_WELL_KNOWN && record.type.contentEquals(byteArrayOf('U'.code.toByte()))) parseUriRecord(record.payload) else null
            }
        } catch (e: Exception) { Log.d(TAG, "Type 4 NDEF APDU fallback failed", e); null }
        finally { try { iso.close() } catch (_: Exception) { } }
    }

    private fun selectAid(aid: String): ByteArray {
        val data = aid.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, data.size.toByte()) + data + byteArrayOf(0x00)
    }
    private fun selectFile(id: Int) = byteArrayOf(0x00,0xA4.toByte(),0x00,0x0C,0x02,id.shr(8).toByte(),id.toByte())
    private fun readBinary(offset: Int, le: Int) = byteArrayOf(0x00,0xB0.toByte(),offset.shr(8).toByte(),offset.toByte(),le.toByte())
    private fun ok(response: ByteArray) = response.size >= 2 && response[response.size-2] == 0x90.toByte() && response.last() == 0.toByte()

    private fun readNdefUrl(tag: Tag): String? {
        val ndef = Ndef.get(tag) ?: return null
        return try {
            ndef.connect()
            ndef.ndefMessage?.records?.firstNotNullOfOrNull { record ->
                if (record.tnf == NdefRecord.TNF_WELL_KNOWN && record.type.contentEquals(byteArrayOf('U'.code.toByte()))) parseUriRecord(record.payload) else null
            }
        } catch (e: Exception) { Log.d(TAG, "NDEF read failed", e); null }
        finally { try { ndef.close() } catch (_: Exception) { } }
    }
    private fun parseUriRecord(payload: ByteArray): String? {
        if (payload.isEmpty()) return null
        val prefix = URI_PREFIXES.getOrNull(payload[0].toInt() and 0xFF) ?: return null
        return prefix + String(payload, 1, payload.size - 1, Charsets.UTF_8)
    }
    fun isReceiveModeActive() = HceState.isInReceiveMode()
    private fun String.hex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private const val TAG = "HceReader"
    private val URI_PREFIXES = arrayOf("", "http://www.", "https://www.", "http://", "https://", "tel:", "mailto:", "ftp://anonymous:anonymous@", "ftp://ftp.", "ftps://", "sftp://", "smb://", "nfs://", "ftp://", "dav://", "news:", "telnet://", "imap:", "rtsp://", "urn:", "pop:", "sip:", "sips:", "tftp:", "btspp://", "btl2cap://", "btgoep://", "tcpobex://", "irdaobex://", "file://", "urn:epc:id:", "urn:epc:tag:", "urn:epc:pat:", "urn:epc:raw:", "urn:epc:", "urn:nfc:")
}
