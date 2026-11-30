package top.mcxiafeng.badger.nfc.hce

import android.content.Context
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.nfc.hce.BadgerProtocol.unsigned
import java.io.IOException
import java.util.UUID

internal object HceReader {
    const val RECEIVE_MODE_WINDOW_MS = 30_000L
    private const val APDU_TIMEOUT_MS = 3_500
    private const val TAG = "HceReaderTester"
    private val connection = Mutex()

    suspend fun exchange(context: Context, scope: AccountScope, tag: Tag, retry: Boolean): HceExchangeResult =
        connection.withLock { readTag(context, scope, tag, retry) }

    private suspend fun readTag(context: Context, scope: AccountScope, tag: Tag, retry: Boolean): HceExchangeResult =
        withContext(Dispatchers.IO) {
            val iso = IsoDep.get(tag) ?: return@withContext HceExchangeResult.Unsupported()
            var prepared: UUID? = null
            var putStarted = false
            try {
                iso.connect()
                iso.timeout = APDU_TIMEOUT_MS
                val reader = BadgerReaderSession(
                    transceive = { command ->
                        ensureActive()
                        if (command[0].unsigned() == BadgerProtocol.CLA && command[1].unsigned() == BadgerProtocol.PUT_PROFILE) {
                            putStarted = true
                        }
                        iso.transceive(command)
                    },
                    maxCommandBytes = iso.maxTransceiveLength,
                    local = HcePrefs.loadProfile(context, scope),
                    pending = HcePrefs.outgoing(context, scope),
                    retry = retry,
                    rememberPut = { record ->
                        ensureActive()
                        HcePrefs.saveOutgoing(context, scope, record).also { if (it) prepared = record.id }
                    },
                    forgetPut = { HcePrefs.clearOutgoing(context, scope, it) },
                    stageIncoming = { profile, peer, source ->
                        ensureActive()
                        val item = HcePrefs.Pending("read-${UUID.randomUUID()}", profile, source, peer)
                        HcePrefs.receive(context, scope, item) == HcePrefs.Acceptance.ACCEPTED
                    },
                )
                reader.exchange().also { Log.d(TAG, "读卡结束，结果=${it.javaClass.simpleName}") }
            } catch (e: IOException) {
                connectionFailed(e)
            } catch (e: SecurityException) {
                connectionFailed(e)
            } finally {
                if (!putStarted) prepared?.let { HcePrefs.clearOutgoing(context, scope, it) }
                try {
                    iso.close()
                } catch (e: IOException) {
                    Log.d(TAG, "关闭 IsoDep 时标签已失效", e)
                } catch (e: SecurityException) {
                    Log.d(TAG, "关闭 IsoDep 时访问已失效", e)
                }
            }
        }

    private fun connectionFailed(e: Exception): HceExchangeResult.Failed {
        Log.d(TAG, "无法打开 IsoDep", e)
        return HceExchangeResult.Failed(HceExchangeResult.Failure.COMMUNICATION)
    }
}
