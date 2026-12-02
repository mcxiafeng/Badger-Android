package top.mcxiafeng.badger.nfc.hce

import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.Ndef
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object HomeNfcReception {
    private const val TAG = "HomeNfcReceptionTester"
    private const val MAX_RECORDS = 24
    private const val MAX_MESSAGE_BYTES = 16 * 1024
    private const val TEXT_LANGUAGE_LENGTH_MASK = 0x3f
    private const val TEXT_UTF16_FLAG = 0x80

    class Window(
        val accountKey: String,
        val isActive: () -> Boolean,
        val onBadgerShare: (Tag, Window) -> Boolean,
        val outbound: () -> BadgerExchangePayload?,
    )
    class PrivateRead(val window: Window)
    data class RecordPreview(val type: String, val value: String)
    data class Preview(
        val window: Window,
        val records: List<RecordPreview> = emptyList(),
        val truncated: Boolean = false,
        val awaitingNdef: Boolean = false,
        val message: String? = null,
    )

    @Volatile private var active: Window? = null
    @Volatile private var privateRead: PrivateRead? = null
    private val _preview = MutableStateFlow<Preview?>(null)
    val preview = _preview.asStateFlow()

    @Synchronized
    fun open(
        accountKey: String,
        isActive: () -> Boolean = { true },
        onBadgerShare: (Tag, Window) -> Boolean = { _, _ -> false },
        outbound: () -> BadgerExchangePayload? = { null },
    ): Window = Window(accountKey, isActive, onBadgerShare, outbound).also {
        active = it
        privateRead = null
        _preview.value = null
        Log.d(TAG, "首页待机接收已启动")
    }

    @Synchronized
    fun close(window: Window) {
        if (active !== window) return
        active = null
        privateRead = null
        _preview.value = null
        Log.d(TAG, "首页待机接收已停止")
    }

    @Synchronized
    fun closeActive() {
        active?.let(::close)
    }

    @Synchronized
    fun <T> whileCurrent(window: Window, action: () -> T): T? =
        if (isCurrent(window)) action() else null

    @Synchronized
    fun dismiss(preview: Preview) {
        if (_preview.value === preview) {
            _preview.value = null
            Log.d(TAG, "关闭普通标签预览")
        }
    }

    fun current(accountKey: String): Window? = active?.takeIf { it.accountKey == accountKey && it.isActive() }

    private fun isCurrent(window: Window) = active === window && window.isActive()

    fun sharedLink(window: Window): Type4Ndef.ReadableFile? {
        if (!isCurrent(window)) return null
        val publication = window.outbound() ?: return null
        return Type4Ndef.ReadableFile(Type4Ndef.shareFile(publication.url)) {
            isCurrent(window) && window.outbound() === publication
        }
    }

    @Synchronized
    fun beginPrivateRead(window: Window): PrivateRead? {
        if (!isCurrent(window) || privateRead != null || _preview.value != null) return null
        return PrivateRead(window).also { privateRead = it }
    }

    fun isCurrent(read: PrivateRead): Boolean = privateRead === read && isCurrent(read.window)

    @Synchronized
    fun finishPrivateRead(read: PrivateRead, unsupported: Boolean = false) {
        if (privateRead !== read) return
        privateRead = null
        if (unsupported && isCurrent(read.window)) awaitNdef(read.window)
    }

    /** Called on the main thread with the NDEF mode of the reader registration that discovered this tag. */
    @Synchronized
    fun acceptReaderTag(window: Window, tag: Tag, ndefPreview: Boolean) {
        Log.d(TAG, "收到 ReaderCallback tech=${tag.techList.joinToString()} ndefPreview=$ndefPreview busy=${privateRead != null}")
        if (!isCurrent(window) || privateRead != null) return
        val shown = _preview.value
        if (shown != null && !(shown.awaitingNdef && ndefPreview)) return
        when {
            ndefPreview -> {
                val result = cachedPreview(window, tag)
                if (isCurrent(window)) {
                    _preview.value = result
                    Log.d(TAG, "普通标签预览已完成，记录数=${result.records.size}")
                }
            }
            IsoDep.get(tag) != null -> {
                val started = window.onBadgerShare(tag, window)
                Log.d(TAG, "已探测 ISO-DEP，私有读取已启动=$started")
            }
            else -> awaitNdef(window)
        }
    }

    private fun awaitNdef(window: Window) {
        _preview.value = Preview(window, awaitingNdef = true, message = "请移开标签，再贴近手机查看内容")
        Log.d(TAG, "等待标准 NDEF 标签回调")
    }

    private fun cachedPreview(window: Window, tag: Tag): Preview = try {
        val records = mutableListOf<RecordPreview>()
        var remaining = MAX_MESSAGE_BYTES
        var truncated = false
        for (record in Ndef.get(tag)?.cachedNdefMessage?.records.orEmpty()) {
            if (record.tnf == NdefRecord.TNF_EMPTY) continue
            val size = record.payload.size + record.type.size + record.id.size
            if (records.size == MAX_RECORDS || size > remaining) {
                truncated = true
                break
            }
            remaining -= size
            records += previewRecord(record)
        }
        val message = if (records.isEmpty() && !truncated) "标签中没有可预览的内容" else null
        Preview(window, records, truncated, message = message)
    } catch (e: RuntimeException) {
        Log.w(TAG, "普通标签预览读取失败，异常类型=${e.javaClass.simpleName}")
        Preview(window, message = "无法读取标签内容，请重新贴近")
    }

    private fun previewRecord(record: NdefRecord): RecordPreview {
        if (record.tnf == NdefRecord.TNF_WELL_KNOWN && record.type.contentEquals(NdefRecord.RTD_TEXT)) {
            val bytes = record.payload
            val encoding = bytes.firstOrNull()?.toInt() ?: 0
            val start = 1 + (encoding and TEXT_LANGUAGE_LENGTH_MASK)
            if (start <= bytes.size) {
                val charset = if (encoding and TEXT_UTF16_FLAG != 0) Charsets.UTF_16 else Charsets.UTF_8
                return RecordPreview("文本", bytes.copyOfRange(start, bytes.size).toString(charset))
            }
        }
        record.toUri()?.let { return RecordPreview("链接", it.toString()) }
        val type = record.type.decodeToString().filterNot(Char::isISOControl).ifBlank { "未知类型" }
        return RecordPreview(type, Base64.encodeToString(record.payload, Base64.NO_WRAP))
    }
}
