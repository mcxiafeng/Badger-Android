package top.mcxiafeng.badger.nfc.hce

import android.util.Log
import java.io.IOException
import java.util.UUID
import top.mcxiafeng.badger.nfc.hce.BadgerProtocol.unsigned
import top.mcxiafeng.badger.nfc.hce.HceExchangeResult.Failure

internal class BadgerReaderSession(
    private val transceive: (ByteArray) -> ByteArray,
    private val maxCommandBytes: Int,
    private val local: BadgerExchangePayload?,
    private val stageIncoming: (BadgerExchangePayload, UUID) -> Boolean,
    private val canReturn: () -> Boolean = { true },
) {
    fun exchange(): HceExchangeResult = try {
        exchangeProfile()
    } catch (e: IOException) {
        Log.d(TAG, "NFC 通信中断，异常类型=${e.javaClass.simpleName}")
        HceExchangeResult.Failed(Failure.COMMUNICATION)
    } catch (e: SecurityException) {
        Log.d(TAG, "NFC 标签已失效，异常类型=${e.javaClass.simpleName}")
        HceExchangeResult.Failed(Failure.COMMUNICATION)
    }

    private fun exchangeProfile(): HceExchangeResult {
        val selected = send(BadgerProtocol.selectAid(BadgerProtocol.AID))
        if (selected == null || selected.data.size > BadgerProtocol.MAX_SHORT_RESPONSE) {
            return HceExchangeResult.Failed(Failure.PROTOCOL)
        }
        if (selected.status in UNSUPPORTED_SELECT) {
            Log.d(TAG, "标签不支持 Badger 应用，转入普通标签预览")
            return HceExchangeResult.Unsupported
        }
        if (selected.status != BadgerProtocol.OK) return HceExchangeResult.Failed(Failure.PROTOCOL)

        val capabilities = send(BadgerProtocol.query(BadgerProtocol.GET_CAPABILITIES))
            ?.takeIf { it.status == BadgerProtocol.OK }?.data?.let(BadgerProtocol::parseCapabilities)
            ?: return HceExchangeResult.Failed(Failure.PROTOCOL)
        if (!capabilities.readable) return HceExchangeResult.Failed(Failure.NO_PROFILE)
        val response = send(BadgerProtocol.query(BadgerProtocol.GET_PROFILE))
        if (response?.status == BadgerProtocol.CONDITIONS) return HceExchangeResult.Failed(Failure.NO_PROFILE)
        val profile = response?.takeIf { it.status == BadgerProtocol.OK && it.data.size <= BadgerProtocol.MAX_PROFILE_BYTES }
            ?.data?.let(BadgerExchangePayload::deserialize) ?: return HceExchangeResult.Failed(Failure.PROTOCOL)
        if (!stageIncoming(profile, capabilities.endpointId)) return HceExchangeResult.Failed(Failure.INBOX)
        if (local == null || !capabilities.canReceive || !canReturn()) return HceExchangeResult.ReceivedOnly(profile)
        return returnProfile(profile, local, capabilities.maxProfileBytes)
    }

    private fun returnProfile(profile: BadgerExchangePayload, local: BadgerExchangePayload, peerLimit: Int): HceExchangeResult {
        val limit = minOf(peerLimit, BadgerProtocol.MAX_PROFILE_BYTES,
            maxCommandBytes - BadgerProtocol.HEADER_BYTES - BadgerProtocol.EXCHANGE_ID_BYTES)
        val body = BadgerExchangePayload.serialize(local, limit)
            ?: return HceExchangeResult.ReceivedOnly(profile, Failure.NO_PROFILE)
        val response = try {
            send(BadgerProtocol.put(body, UUID.randomUUID()))
        } catch (e: IOException) {
            Log.d(TAG, "回传未收到回执，异常类型=${e.javaClass.simpleName}")
            null
        } catch (e: SecurityException) {
            Log.d(TAG, "回传时标签已失效，异常类型=${e.javaClass.simpleName}")
            null
        }
        return when {
            response == null -> HceExchangeResult.ReceivedOnly(profile, Failure.DELIVERY_UNKNOWN)
            response.status != BadgerProtocol.OK -> HceExchangeResult.ReceivedOnly(profile, Failure.REJECTED)
            response.data.isNotEmpty() -> HceExchangeResult.ReceivedOnly(profile, Failure.DELIVERY_UNKNOWN)
            else -> HceExchangeResult.Complete(profile)
        }
    }

    private fun send(command: ByteArray): BadgerProtocol.Response? {
        val instruction = command[1].unsigned().toString(16)
        Log.d(TAG, "发送 Badger 私有交换 APDU ins=$instruction")
        return BadgerProtocol.response(transceive(command)).also { response ->
            Log.d(TAG, "收到 Badger 私有交换 APDU 响应 ins=$instruction status=${response?.status?.toString(16)}")
        }
    }

    private companion object {
        const val TAG = "BadgerReaderSessionTester"
        const val FUNCTION_NOT_SUPPORTED = 0x6A81
        val UNSUPPORTED_SELECT = setOf(BadgerProtocol.NOT_FOUND, FUNCTION_NOT_SUPPORTED,
            BadgerProtocol.INS_NOT_SUPPORTED, BadgerProtocol.CLA_NOT_SUPPORTED)
    }
}
