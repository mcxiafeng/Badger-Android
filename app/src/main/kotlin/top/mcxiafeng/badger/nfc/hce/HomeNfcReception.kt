package top.mcxiafeng.badger.nfc.hce

import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.Ndef
import android.util.Base64
import android.util.Log
import androidx.core.content.IntentCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

internal object HomeNfcReception {
    const val EXTRA_WINDOW = "top.mcxiafeng.badger.nfc.HOME_WINDOW"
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
        val id: String = UUID.randomUUID().toString(),
    )
    data class RecordPreview(val type: String, val value: String)
    data class Preview(val window: Window, val records: List<RecordPreview>, val truncated: Boolean)

    @Volatile private var active: Window? = null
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
            _preview.value = null
            Log.d(TAG, "首页待机接收已启动")
        }

    @Synchronized
    fun close(window: Window) {
        if (active !== window) return
        active = null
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
        if (_preview.value === preview) _preview.value = null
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

    fun acceptTagIntent(intent: Intent) {
        if (intent.action !in TAG_ACTIONS) return
        try {
            val window = active?.takeIf { it.id == intent.getStringExtra(EXTRA_WINDOW) && it.isActive() }
            if (window == null) {
                Log.d(TAG, "忽略已失效的首页 NFC 分发")
                return
            }
            val tag = IntentCompat.getParcelableExtra(intent, NfcAdapter.EXTRA_TAG, Tag::class.java)
            val messages = IntentCompat.getParcelableArrayExtra(intent, NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)
                ?.filterIsInstance<NdefMessage>().orEmpty().ifEmpty {
                    listOfNotNull(tag?.let(Ndef::get)?.cachedNdefMessage)
                }
            val hasBadgerShare = Type4Ndef.isBadgerShare(messages)
            val hasIsoDep = messages.isNotEmpty() && tag?.let(IsoDep::get) != null
            Log.d(TAG, "收到系统 NFC 分发 action=${intent.action} tag=${tag != null} ndef=${messages.size} badger=$hasBadgerShare isoDep=$hasIsoDep")
            if (messages.isEmpty()) return
            if (tag != null && hasBadgerShare && hasIsoDep && isCurrent(window)) {
                val started = window.onBadgerShare(tag, window)
                Log.d(TAG, "Badger 私有读卡已启动=$started")
                if (started) return
            }
            publish(window, messages)
        } catch (e: RuntimeException) {
            Log.w(TAG, "处理系统 NFC 分发失败", e)
        }
    }

    @Synchronized
    private fun publish(window: Window, messages: List<NdefMessage>) {
        if (!isCurrent(window) || _preview.value != null) return
        val records = mutableListOf<RecordPreview>()
        var remaining = MAX_MESSAGE_BYTES
        for (record in messages.asSequence().flatMap { it.records.asSequence() }) {
            val size = record.payload.size + record.type.size + record.id.size
            if (records.size == MAX_RECORDS || size > remaining) {
                _preview.value = Preview(window, records, truncated = true)
                return
            }
            remaining -= size
            records += previewRecord(record)
        }
        if (records.isNotEmpty()) {
            _preview.value = Preview(window, records, truncated = false)
            Log.d(TAG, "显示 NFC 标签内容，记录数=${records.size}")
        }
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

    private val TAG_ACTIONS = setOf(
        NfcAdapter.ACTION_NDEF_DISCOVERED, NfcAdapter.ACTION_TECH_DISCOVERED, NfcAdapter.ACTION_TAG_DISCOVERED,
    )
}
