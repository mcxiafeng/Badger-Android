package top.mcxiafeng.badger.nfc.hce

import android.content.Context
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.util.Log
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.mcxiafeng.badger.data.account.AccountScope
import top.mcxiafeng.badger.nfc.hce.BadgerProtocol.unsigned

internal object HceReader {
    const val SEND_WINDOW_MS = 30_000L
    private const val APDU_TIMEOUT_MS = 3_500
    private const val TAG = "HceReaderTester"
    private val connection = Mutex()

    suspend fun receiveShare(
        context: Context, scope: AccountScope, tag: Tag, local: BadgerExchangePayload?,
        window: HomeNfcReception.Window, isCurrent: () -> Boolean, canReturn: () -> Boolean,
    ): HceExchangeResult = connection.withLock {
        withContext(Dispatchers.IO) {
            fun requireCurrent() {
                ensureActive()
                if (!isCurrent()) throw CancellationException("首页 NFC 会话已退出")
            }
            requireCurrent()
            val iso = IsoDep.get(tag)
            if (iso == null) {
                Log.d(TAG, "系统分发的标签无法建立 ISO-DEP 会话")
                return@withContext HceExchangeResult.Unsupported
            }
            try {
                iso.connect()
                iso.timeout = APDU_TIMEOUT_MS
                Log.d(TAG, "已连接 ISO-DEP，开始交换名片")
                BadgerReaderSession(
                    transceive = { command ->
                        requireCurrent()
                        if (command[1].unsigned() == BadgerProtocol.PUT_PROFILE && !canReturn()) {
                            BadgerProtocol.status(BadgerProtocol.CONDITIONS)
                        } else iso.transceive(command)
                    },
                    maxCommandBytes = iso.maxTransceiveLength,
                    local = local,
                    stageIncoming = { profile, peer ->
                        requireCurrent()
                        val item = HcePrefs.Pending("read-${UUID.randomUUID()}", profile, "nfc_hce", peer)
                        HomeNfcReception.whileCurrent(window) {
                            isCurrent() && HcePrefs.receive(context, scope, item) in
                                setOf(HcePrefs.Acceptance.ACCEPTED, HcePrefs.Acceptance.DUPLICATE)
                        } == true
                    },
                    canReturn = canReturn,
                ).exchange()
            } catch (e: IOException) {
                connectionFailed(e)
            } catch (e: SecurityException) {
                connectionFailed(e)
            } finally {
                close(iso)
            }
        }
    }

    private fun close(iso: IsoDep) {
        try {
            iso.close()
        } catch (e: IOException) {
            Log.d(TAG, "关闭 ISO-DEP 时标签已断开，异常类型=${e.javaClass.simpleName}")
        } catch (e: SecurityException) {
            Log.d(TAG, "关闭 ISO-DEP 时标签失效，异常类型=${e.javaClass.simpleName}")
        }
    }

    private fun connectionFailed(e: Exception): HceExchangeResult {
        Log.d(TAG, "无法打开 ISO-DEP，异常类型=${e.javaClass.simpleName}")
        return HceExchangeResult.Failed(HceExchangeResult.Failure.COMMUNICATION)
    }
}
