package top.mcxiafeng.badger.pages.social

import android.app.Activity
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.nfc.NfcAdapter
import android.nfc.cardemulation.CardEmulation
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import top.mcxiafeng.badger.nfc.hce.BadgerApduService
import top.mcxiafeng.badger.nfc.hce.HomeNfcReception
import top.mcxiafeng.badger.nfc.hce.HomeNfcTagReceiver

internal enum class HomeNfcMode { ExchangeReader, NdefReader, ShareCard }

/** All acquisitions and releases run on the activity thread. Binder readers only enqueue callbacks. */
internal class HomeNfcRadio private constructor(
    private val activity: Activity,
    private val adapter: NfcAdapter,
    private val window: HomeNfcReception.Window,
    private val mode: HomeNfcMode,
) {
    private var dispatch: PendingIntent? = null
    private var preferredService: CardEmulation? = null
    private var discoveryRequested = false
    private var readerRequested = false

    fun close() {
        if (active !== this) return
        active = null
        if (readerRequested) cleanup("关闭首页读卡") { adapter.disableReaderMode(activity) }
        preferredService?.let { service -> cleanup("撤销前台 HCE 优先") {
            Log.d(TAG, "撤销前台 HCE 优先 accepted=${service.unsetPreferredService(activity)}")
        } }
        dispatch?.let { intent ->
            cleanup("关闭发送期间的标签分发") { adapter.disableForegroundDispatch(activity) }
            intent.cancel()
        }
        if (discoveryRequested && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            cleanup("恢复默认 NFC 发现配置") { adapter.resetDiscoveryTechnology(activity) }
        }
        Log.d(TAG, "已释放首页 NFC 模式 mode=$mode")
    }

    private fun startReader() {
        val ndefPreview = mode == HomeNfcMode.NdefReader
        val flags = if (ndefPreview) TAG_TECHNOLOGIES else TAG_TECHNOLOGIES or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK
        readerRequested = true
        adapter.enableReaderMode(activity, { tag ->
            main.post {
                if (active === this && HomeNfcReception.current(window.accountKey) === window) {
                    HomeNfcReception.acceptReaderTag(window, tag, ndefPreview)
                } else Log.d(TAG, "忽略已释放的读卡回调 mode=$mode")
            }
        }, flags, null)
    }

    private fun startSharing() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            discoveryRequested = true
            adapter.setDiscoveryTechnology(activity, NfcAdapter.FLAG_READER_DISABLE, NfcAdapter.FLAG_LISTEN_KEEP)
        } else {
            // Earlier releases keep polling while emulating a card. Consume local tag intents while sending.
            val intent = Intent(activity, HomeNfcTagReceiver::class.java)
            val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            dispatch = PendingIntent.getBroadcast(activity, DISPATCH_REQUEST, intent, PendingIntent.FLAG_CANCEL_CURRENT or mutable)
            adapter.enableForegroundDispatch(activity, dispatch, null, null)
        }
        try {
            val service = CardEmulation.getInstance(adapter)
            val preferred = service.setPreferredService(activity, ComponentName(activity, BadgerApduService::class.java))
            if (preferred) preferredService = service
            Log.d(TAG, "前台 HCE 服务优先请求 accepted=$preferred")
        } catch (error: RuntimeException) {
            Log.w(TAG, "无法设置前台 HCE 服务优先，使用系统 AID 路由", error)
        }
    }

    private inline fun cleanup(action: String, block: () -> Unit) {
        try {
            block()
        } catch (error: RuntimeException) {
            Log.w(TAG, action, error)
        }
    }

    companion object {
        private const val TAG = "HomeNfcRadioTester"
        private const val DISPATCH_REQUEST = 310
        private const val TAG_TECHNOLOGIES = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V or NfcAdapter.FLAG_READER_NFC_BARCODE
        private val main = Handler(Looper.getMainLooper())
        @Volatile private var active: HomeNfcRadio? = null

        fun start(activity: Activity, adapter: NfcAdapter, window: HomeNfcReception.Window, mode: HomeNfcMode): HomeNfcRadio? {
            if (NfcReaderMode.status.value.occupied || HomeNfcReception.current(window.accountKey) !== window) return null
            active?.close()
            val lease = HomeNfcRadio(activity, adapter, window, mode)
            active = lease
            return try {
                if (mode == HomeNfcMode.ShareCard) lease.startSharing() else lease.startReader()
                Log.d(TAG, "已请求首页 NFC 模式 mode=$mode")
                lease
            } catch (error: RuntimeException) {
                Log.e(TAG, "无法启用首页 NFC 模式 mode=$mode", error)
                lease.close()
                null
            }
        }

        fun closeWindow(window: HomeNfcReception.Window) {
            active?.takeIf { it.window === window }?.close()
        }

        fun stopHome() {
            HomeNfcReception.closeActive()
            active?.close()
        }

        fun isSharing(accountKey: String): Boolean = active?.let { lease ->
            lease.mode == HomeNfcMode.ShareCard && HomeNfcReception.current(accountKey) === lease.window
        } == true
    }
}
