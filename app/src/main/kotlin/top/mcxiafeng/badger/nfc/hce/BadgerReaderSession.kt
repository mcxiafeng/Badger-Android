package top.mcxiafeng.badger.nfc.hce

import android.nfc.FormatException
import android.nfc.NdefMessage
import android.nfc.TagLostException
import android.util.Log
import java.io.IOException
import java.util.UUID

internal class BadgerReaderSession(
    private val transceive: (ByteArray) -> ByteArray,
    private val maxCommandBytes: Int,
    private val local: BadgerExchangePayload?,
    private val pending: HcePrefs.Outgoing?,
    private val retry: Boolean,
    private val rememberPut: (HcePrefs.Outgoing) -> Boolean,
    private val forgetPut: (UUID) -> Boolean,
    private val stageIncoming: (BadgerExchangePayload, UUID?, String) -> Boolean,
) {
    private class InvalidResponse : IOException()
    private data class Peer(val legacy: Boolean, val readable: Boolean, val writable: Boolean, val maxBytes: Int, val endpointId: UUID? = null)

    fun exchange(): HceExchangeResult = try {
        val selected = send(BadgerProtocol.selectAid(BadgerProtocol.AID))
        when (selected.status) {
            BadgerProtocol.OK -> discoverPeer()
            BadgerProtocol.NOT_FOUND -> if (retry) failed(HceExchangeResult.Failure.DIFFERENT_PEER) else readPublic()
            else -> failed(HceExchangeResult.Failure.PROTOCOL)
        }
    } catch (e: InvalidResponse) {
        Log.d(TAG, "APDU 响应不完整")
        failed(HceExchangeResult.Failure.PROTOCOL)
    } catch (e: IOException) {
        communicationFailure(e)
    } catch (e: SecurityException) {
        communicationFailure(e)
    }

    private fun discoverPeer(): HceExchangeResult {
        val extended = send(BadgerProtocol.query(BadgerProtocol.GET_CAPABILITIES, BadgerProtocol.CAPABILITIES_WITH_ENDPOINT))
        val response = if (extended.status == BadgerProtocol.WRONG_PARAMETERS) {
            send(BadgerProtocol.query(BadgerProtocol.GET_CAPABILITIES))
        } else extended
        if (response.status == BadgerProtocol.INS_NOT_SUPPORTED) {
            if (retry) return failed(HceExchangeResult.Failure.DIFFERENT_PEER)
            return exchangeProfiles(Peer(true, true, true, BadgerProtocol.LEGACY_MAX_PROFILE_BYTES))
        }
        if (response.status != BadgerProtocol.OK) return failed(HceExchangeResult.Failure.PROTOCOL)
        val capabilities = BadgerProtocol.parseCapabilities(response.data) ?: return failed(HceExchangeResult.Failure.PROTOCOL)
        if (capabilities.major != BadgerProtocol.MAJOR) {
            return if (retry) failed(HceExchangeResult.Failure.DIFFERENT_PEER) else readPublic(incompatibleVersion = true)
        }
        return exchangeProfiles(Peer(false, capabilities.canProvide && capabilities.profileReady,
            capabilities.canReceive, capabilities.maxProfileBytes, capabilities.endpointId))
    }

    private fun exchangeProfiles(peer: Peer): HceExchangeResult {
        if (retry) return retryPut(peer)
        val profile = if (peer.readable) readProfile(peer) else null
        if (profile != null && !stageIncoming(profile, peer.endpointId, "nfc_hce")) {
            return failed(HceExchangeResult.Failure.INBOX)
        }
        if (!peer.writable || local == null) return withProfile(profile, null)
        if (pending != null) return withProfile(profile, HceExchangeResult.Failure.RETRY_PENDING)
        val body = if (peer.legacy && local.name.isBlank()) null else BadgerExchangePayload.serialize(local, putBudget(peer))
        if (body == null) return withProfile(profile, HceExchangeResult.Failure.NO_PROFILE)
        val id = if (peer.legacy) null else UUID.randomUUID()
        if (id != null && peer.endpointId != null && !rememberPut(HcePrefs.Outgoing(id, body, peer.endpointId))) {
            return withProfile(profile, HceExchangeResult.Failure.STORAGE)
        }
        return putProfile(profile, body, id)
    }

    private fun retryPut(peer: Peer): HceExchangeResult {
        val record = pending?.takeIf { it.peerId != null && it.peerId == peer.endpointId }
            ?: return failed(HceExchangeResult.Failure.DIFFERENT_PEER)
        if (record.profileBytes.size > putBudget(peer)) return failed(HceExchangeResult.Failure.REJECTED)
        return putProfile(null, record.profileBytes, record.id)
    }

    private fun putBudget(peer: Peer): Int {
        val idBytes = if (peer.legacy) 0 else BadgerProtocol.EXCHANGE_ID_BYTES
        val protocolLimit = if (peer.legacy) BadgerProtocol.LEGACY_MAX_PROFILE_BYTES else BadgerProtocol.MAX_PROFILE_BYTES
        return minOf(peer.maxBytes, protocolLimit, maxCommandBytes - BadgerProtocol.HEADER_BYTES - idBytes,
            BadgerProtocol.MAX_SHORT_DATA - idBytes)
    }

    private fun readProfile(peer: Peer): BadgerExchangePayload? {
        val result = send(BadgerProtocol.query(BadgerProtocol.GET_PROFILE))
        if (result.status == BadgerProtocol.CONDITIONS) return null
        val limit = if (peer.legacy) BadgerProtocol.LEGACY_MAX_PROFILE_BYTES else BadgerProtocol.MAX_PROFILE_BYTES
        if (result.status != BadgerProtocol.OK || result.data.size > minOf(peer.maxBytes, limit)) throw InvalidResponse()
        return BadgerExchangePayload.deserialize(result.data)?.takeIf { !peer.legacy || it.name.isNotBlank() }
            ?: throw InvalidResponse()
    }

    private fun putProfile(profile: BadgerExchangePayload?, body: ByteArray, id: UUID?): HceExchangeResult {
        val response = try {
            send(BadgerProtocol.put(body, id))
        } catch (e: IOException) {
            Log.d(TAG, "PUT 回执未收到，原因=${e.javaClass.simpleName}")
            return withProfile(profile, HceExchangeResult.Failure.DELIVERY_UNKNOWN)
        } catch (e: SecurityException) {
            Log.d(TAG, "PUT 回执未收到，标签已失效", e)
            return withProfile(profile, HceExchangeResult.Failure.DELIVERY_UNKNOWN)
        }
        if (response.status == BadgerProtocol.OK && response.data.isNotEmpty()) {
            return withProfile(profile, HceExchangeResult.Failure.DELIVERY_UNKNOWN)
        }
        if (id != null && (response.status == BadgerProtocol.OK || !retry)) forgetPut(id)
        if (response.status != BadgerProtocol.OK) return withProfile(profile, HceExchangeResult.Failure.REJECTED)
        return profile?.let(HceExchangeResult::Complete) ?: HceExchangeResult.SentOnly
    }

    private fun readPublic(incompatibleVersion: Boolean = false): HceExchangeResult {
        val bytes = Type4Ndef.readMessage(transceive) ?: return HceExchangeResult.Unsupported(incompatibleVersion)
        return try {
            val uri = NdefMessage(bytes).records.firstNotNullOfOrNull { it.toUri()?.toString() }
            if (uri == null || !BadgerExchangePayload.isShareUrl(uri)) {
                HceExchangeResult.Unsupported(incompatibleVersion)
            } else if (stageIncoming(BadgerExchangePayload("", null, uri), null, "nfc_ndef")) {
                HceExchangeResult.PublicLink(uri)
            } else failed(HceExchangeResult.Failure.INBOX)
        } catch (e: FormatException) {
            Log.d(TAG, "NDEF 内容格式无效", e)
            failed(HceExchangeResult.Failure.PROTOCOL)
        }
    }

    private fun communicationFailure(e: Exception): HceExchangeResult {
        Log.d(TAG, "NFC I/O 中断，tagLost=${e is TagLostException}", e)
        return failed(HceExchangeResult.Failure.COMMUNICATION)
    }

    private fun send(command: ByteArray): BadgerProtocol.Response =
        BadgerProtocol.response(transceive(command)) ?: throw InvalidResponse()

    private fun withProfile(profile: BadgerExchangePayload?, failure: HceExchangeResult.Failure?): HceExchangeResult =
        if (profile != null) HceExchangeResult.ReceivedOnly(profile, failure)
        else failed(failure ?: HceExchangeResult.Failure.NO_PROFILE)

    private fun failed(reason: HceExchangeResult.Failure) = HceExchangeResult.Failed(reason)

    private companion object { const val TAG = "BadgerReaderSessionTester" }
}
