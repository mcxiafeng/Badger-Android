package top.mcxiafeng.badger.nfc.hce

import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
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
        val trace = ApduTrace()
        val scope = accounts.current()
        val window = HomeNfcReception.current(scope.key)
        trace.arrived(commandApdu, window)
        if (commandApdu == null || commandApdu.size !in COMMAND_HEADER_BYTES..MAX_COMMAND_BYTES) {
            return trace.syncStatus(BadgerProtocol.WRONG_LENGTH)
        }
        if (window == null) return trace.syncStatus(BadgerProtocol.NOT_FOUND)
        val command = commandApdu.copyOf()
        val token = generation.get()
        val posted = apduHandler.post {
            val reason = staleReason(scope, token, window)
            if (reason != null) trace.dropped(reason) else dispatchApdu(command, scope, token, window, trace)
        }
        return if (posted) null else trace.syncStatus(BadgerProtocol.CONDITIONS, "工作队列已关闭")
    }

    private fun dispatchApdu(
        command: ByteArray, scope: AccountScope, token: Long, window: HomeNfcReception.Window, trace: ApduTrace,
    ) {
        val readsProfile = command[0].unsigned() == BadgerProtocol.CLA && command[1].unsigned() == BadgerProtocol.GET_PROFILE
        val publication = if (readsProfile) window.outbound() else null
        val result = process(command, scope, token, window)
        val canReply = session?.responseValidator()
        val posted = main.post {
            val reason = staleReason(scope, token, window)
            if (reason != null) {
                trace.dropped(reason)
                return@post
            }
            val profileCurrent = !readsProfile || (publication != null && window.outbound() === publication)
            val authorized = profileCurrent && canReply?.invoke() != false
            val response = if (authorized) result else BadgerProtocol.status(BadgerProtocol.CONDITIONS)
            sendResponseApdu(response)
            trace.completed("异步发送", response, if (authorized) null else "发送授权无效")
        }
        if (!posted) trace.dropped("主线程队列已关闭")
    }

    private fun process(command: ByteArray, scope: AccountScope, token: Long, window: HomeNfcReception.Window): ByteArray = try {
        if (sessionGeneration != token || sessionWindow !== window) {
            sessionWindow = window
            session = newSession(scope, token, window)
            sessionGeneration = token
        }
        checkNotNull(session).process(command)
    } catch (_: Exception) {
        Log.e(TAG, "处理 APDU 异常")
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
        staleReason(scope, token, window) == null

    private fun staleReason(scope: AccountScope, token: Long, window: HomeNfcReception.Window): String? = when {
        generation.get() != token -> "连接已撤销"
        accounts.current().key != scope.key -> "账号已失效"
        HomeNfcReception.current(scope.key) !== window -> "窗口已失效"
        else -> null
    }

    override fun onDeactivated(reason: Int) {
        generation.incrementAndGet()
        Log.d(TAG, "HCE 连接结束 reason=$reason")
    }

    override fun onDestroy() {
        generation.incrementAndGet()
        apduThread.quitSafely()
        super.onDestroy()
    }

    private class ApduTrace {
        private val started = SystemClock.elapsedRealtime()

        fun arrived(command: ByteArray?, window: HomeNfcReception.Window?) {
            val header = if (command != null && command.size >= COMMAND_HEADER_BYTES) {
                command.toHexString(0, COMMAND_HEADER_BYTES, HexFormat.UpperCase)
            } else "-"
            val authorized = window?.outbound?.invoke() != null
            Log.d(TAG, "APDU 到达 header=$header aid=${selectedAid(command)} window=${window != null} outbound=$authorized")
        }

        private fun selectedAid(command: ByteArray?): String {
            if (command == null || command.size < COMMAND_HEADER_BYTES || command[0].unsigned() != 0 ||
                command[1].unsigned() != BadgerProtocol.SELECT || command[2].unsigned() != SELECT_BY_NAME) return "-"
            fun matches(aid: ByteArray): Boolean {
                val end = BadgerProtocol.HEADER_BYTES + aid.size
                return command.size in end..(end + 1) && command[COMMAND_HEADER_BYTES].unsigned() == aid.size &&
                    aid.indices.all { command[BadgerProtocol.HEADER_BYTES + it] == aid[it] }
            }
            return when {
                matches(PRIVATE_AID) -> "Badger"
                matches(NDEF_AID) -> "NDEF"
                else -> "other"
            }
        }

        fun syncStatus(status: Int, reason: String? = null): ByteArray = BadgerProtocol.status(status).also {
            completed("同步返回", it, reason)
        }

        fun completed(action: String, response: ByteArray, reason: String?) {
            val sw = response.toHexString(response.size - Short.SIZE_BYTES, response.size, HexFormat.UpperCase)
            val detail = reason?.let { " reason=$it" }.orEmpty()
            Log.d(TAG, "APDU $action sw=$sw elapsedMs=${SystemClock.elapsedRealtime() - started}$detail")
        }

        fun dropped(reason: String) {
            Log.d(TAG, "APDU 异步放弃 reason=$reason elapsedMs=${SystemClock.elapsedRealtime() - started}")
        }
    }

    private companion object {
        const val TAG = "BadgerApduServiceTester"
        const val COMMAND_HEADER_BYTES = 4
        const val SELECT_BY_NAME = 0x04
        const val MAX_COMMAND_BYTES = BadgerProtocol.HEADER_BYTES + BadgerProtocol.MAX_SHORT_DATA + 1
        val PRIVATE_AID = BadgerProtocol.AID.hexToByteArray()
        val NDEF_AID = Type4Ndef.AID.hexToByteArray()
    }
}
