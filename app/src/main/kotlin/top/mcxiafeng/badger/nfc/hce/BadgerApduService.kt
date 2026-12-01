package top.mcxiafeng.badger.nfc.hce

import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import dagger.hilt.android.AndroidEntryPoint
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.data.account.AccountStore
import top.mcxiafeng.badger.nfc.hce.BadgerProtocol.unsigned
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
    private var sessionWindow: HomeNfcReception.Window? = null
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
        val scope = accounts.current()
        val window = HomeNfcReception.current(scope.key) ?: return BadgerProtocol.status(BadgerProtocol.NOT_FOUND)
        val command = commandApdu.copyOf()
        val token = generation.get()
        val posted = apduHandler.post {
            if (!isCurrent(scope, token, window)) return@post
            dispatchApdu(command, scope, token, window)
        }
        return if (posted) null else BadgerProtocol.status(BadgerProtocol.CONDITIONS)
    }

    private fun dispatchApdu(command: ByteArray, scope: AccountScope, token: Long, window: HomeNfcReception.Window) {
        val readsProfile = command[0].unsigned() == BadgerProtocol.CLA && command[1].unsigned() == BadgerProtocol.GET_PROFILE
        val publication = if (readsProfile) window.outbound() else null
        val result = process(command, scope, token, window)
        val canReply = session?.responseValidator()
        main.post {
            if (!isCurrent(scope, token, window)) return@post
            val profileCurrent = !readsProfile || (publication != null && window.outbound() === publication)
            val response = if (profileCurrent && canReply?.invoke() != false) result
            else BadgerProtocol.status(BadgerProtocol.CONDITIONS)
            sendResponseApdu(response)
        }
    }

    private fun process(command: ByteArray, scope: AccountScope, token: Long, window: HomeNfcReception.Window): ByteArray = try {
        if (sessionGeneration != token || sessionWindow !== window) {
            sessionWindow = window
            session = newSession(scope, token, window)
            sessionGeneration = token
        }
        checkNotNull(session).process(command).also {
            Log.d(TAG, "处理 APDU ins=${command[1].toInt() and 0xFF} status=${BadgerProtocol.response(it)?.status}")
        }
    } catch (e: Exception) {
        Log.e(TAG, "处理 APDU 失败", e)
        BadgerProtocol.status(BadgerProtocol.CONDITIONS)
    }

    private fun newSession(scope: AccountScope, token: Long, window: HomeNfcReception.Window): BadgerCardSession {
        fun accepting() = HcePrefs.isAccepting(applicationContext, scope)
        return BadgerCardSession(
            enabled = { isCurrent(scope, token, window) },
            privateEnabled = { accepting() || window.outbound() != null },
            accepting = ::accepting,
            readProfile = { window.outbound()?.let(BadgerExchangePayload::serialize) },
            readNdef = { HomeNfcReception.sharedLink(window) },
            receive = { id, bytes -> receiveProfile(scope, token, window, id, bytes) },
            endpointId = UUID.nameUUIDFromBytes("badger-nfc/${accounts.localScope().key}/${scope.key}".encodeToByteArray()),
        )
    }

    private fun receiveProfile(
        scope: AccountScope, token: Long, window: HomeNfcReception.Window, id: UUID, bytes: ByteArray,
    ): Int {
        if (!isCurrent(scope, token, window)) return BadgerProtocol.CONDITIONS
        val profile = BadgerExchangePayload.deserialize(bytes) ?: return BadgerProtocol.DATA_INVALID
        val key = "put-$id"
        val record = HcePrefs.Pending(key, profile, "nfc_hce")
        return HomeNfcReception.whileCurrent(window) {
            if (!isCurrent(scope, token, window)) return@whileCurrent BadgerProtocol.CONDITIONS
            when (HcePrefs.receive(applicationContext, scope, record,
                allowNew = HcePrefs.isAccepting(applicationContext, scope))) {
                HcePrefs.Acceptance.ACCEPTED, HcePrefs.Acceptance.DUPLICATE -> BadgerProtocol.OK
                HcePrefs.Acceptance.CONFLICT -> BadgerProtocol.DATA_INVALID
                HcePrefs.Acceptance.UNAVAILABLE -> BadgerProtocol.CONDITIONS
            }
        } ?: BadgerProtocol.CONDITIONS
    }

    private fun isCurrent(scope: AccountScope, token: Long, window: HomeNfcReception.Window): Boolean =
        generation.get() == token && accounts.current().key == scope.key && HomeNfcReception.current(scope.key) === window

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
