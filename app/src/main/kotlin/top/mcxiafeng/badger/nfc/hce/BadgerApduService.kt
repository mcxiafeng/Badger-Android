package top.mcxiafeng.badger.nfc.hce

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import dagger.hilt.android.AndroidEntryPoint
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

@AndroidEntryPoint(HostApduService::class)
class BadgerApduService : Hilt_BadgerApduService() {
    @Inject lateinit var accounts: AccountStore

    private val generation = AtomicLong()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var apduThread: HandlerThread
    private lateinit var apduHandler: Handler
    private var session: BadgerCardSession? = null
    private var sessionScope: AccountScope? = null
    private var sessionGeneration = -1L

    override fun onCreate() {
        super.onCreate()
        apduThread = HandlerThread("Badger-HCE-APDU").apply { start() }
        apduHandler = Handler(apduThread.looper)
        Log.d(TAG, "HCE 服务启动")
    }

    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray? {
        if (commandApdu == null || commandApdu.size !in 4..MAX_COMMAND_BYTES) {
            return BadgerProtocol.status(BadgerProtocol.WRONG_LENGTH)
        }
        val command = commandApdu.copyOf()
        val token = generation.get()
        val posted = apduHandler.post {
            if (generation.get() != token) return@post
            val result = process(command, token)
            val responseScope = sessionScope
            main.post {
                if (responseScope != null && isCurrent(responseScope, token)) sendResponseApdu(result)
            }
        }
        return if (posted) null else BadgerProtocol.status(BadgerProtocol.CONDITIONS)
    }

    private fun process(command: ByteArray, token: Long): ByteArray = try {
        if (sessionGeneration != token) {
            val current = accounts.current()
            sessionScope = current
            session = newSession(current, token)
            sessionGeneration = token
        }
        checkNotNull(session).process(command).also {
            Log.d(TAG, "处理 APDU ins=${command[1].toInt() and 0xFF} status=${BadgerProtocol.response(it)?.status}")
        }
    } catch (e: Exception) {
        Log.e(TAG, "处理 APDU 失败", e)
        BadgerProtocol.status(BadgerProtocol.CONDITIONS)
    }

    private fun newSession(scope: AccountScope, token: Long) = BadgerCardSession(
        enabled = {
            isCurrent(scope, token) && HcePrefs.isEnabled(applicationContext, scope)
        },
        accepting = { HcePrefs.isAccepting(applicationContext, scope) },
        readProfile = {
            HcePrefs.loadProfile(applicationContext, scope)?.let { BadgerExchangePayload.serialize(it) }
        },
        readNdef = { buildNdef(scope) },
        receive = { id, bytes -> receiveProfile(scope, token, id, bytes) },
        endpointId = UUID.nameUUIDFromBytes("badger-nfc/${accounts.localScope().key}/${scope.key}".encodeToByteArray()),
    )

    private fun receiveProfile(scope: AccountScope, token: Long, id: UUID?, bytes: ByteArray): Int {
        if (!isCurrent(scope, token)) return BadgerProtocol.CONDITIONS
        val profile = BadgerExchangePayload.deserialize(bytes) ?: return BadgerProtocol.DATA_INVALID
        val key = id?.let { "put-$it" } ?: "legacy-${HcePrefs.fingerprint(profile)}"
        val record = HcePrefs.Pending(key, profile, "nfc_hce")
        return when (HcePrefs.receive(applicationContext, scope, record,
            allowNew = HcePrefs.isAccepting(applicationContext, scope))) {
            HcePrefs.Acceptance.ACCEPTED, HcePrefs.Acceptance.DUPLICATE -> BadgerProtocol.OK
            HcePrefs.Acceptance.CONFLICT -> BadgerProtocol.DATA_INVALID
            HcePrefs.Acceptance.UNAVAILABLE -> BadgerProtocol.CONDITIONS
        }
    }

    private fun buildNdef(scope: AccountScope): ByteArray? {
        val url = HcePrefs.loadProfile(applicationContext, scope)?.url?.takeIf(BadgerExchangePayload::isShareUrl) ?: return null
        val message = NdefMessage(NdefRecord.createUri(url)).toByteArray()
        if (message.size > Type4Ndef.MAX_MESSAGE_BYTES) return null
        return byteArrayOf((message.size shr 8).toByte(), message.size.toByte()) + message
    }

    private fun isCurrent(scope: AccountScope, token: Long): Boolean =
        generation.get() == token && accounts.current().key == scope.key

    override fun onDeactivated(reason: Int) {
        generation.incrementAndGet()
        Log.d(TAG, "HCE 连接结束 reason=$reason")
    }

    override fun onDestroy() {
        generation.incrementAndGet()
        apduThread.quitSafely()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "BadgerApduServiceTester"
        const val MAX_COMMAND_BYTES = BadgerProtocol.HEADER_BYTES + BadgerProtocol.MAX_SHORT_DATA + 1
    }
}
