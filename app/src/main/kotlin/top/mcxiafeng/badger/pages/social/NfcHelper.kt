package top.mcxiafeng.badger.pages.social

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.NfcManager
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * NFC 标签写入工具类
 *
 * 使用 ReaderMode（而非 ForegroundDispatch）检测 NFC 标签，
 * 避免 Android 12+ 的 BAL (Background Activity Launch) 限制导致 Tag 数据丢失。
 *
 * 使用方式：
 * 1. 调用 [startWriting] 启动写入模式（自动启用 ReaderMode）
 * 2. 当设备检测到 NFC 标签时，通过 ReaderMode 回调直接获取 Tag，[writeResult] 会更新
 * 3. 调用 [stopWriting] 结束写入模式
 */
// Application context 生命周期等同于应用进程，不会造成 Activity 泄漏
@SuppressLint("StaticFieldLeak")
object NfcHelper {

    private const val TAG = "NfcHelper"

    data class WriteResult(val success: Boolean, val message: String)

    // --- NFC 写入状态 ---

    @Volatile private var _pendingUri: String? = null
    val isWriting: Boolean get() = _pendingUri != null

    private val _writeResult = MutableStateFlow<WriteResult?>(null)
    val writeResult: StateFlow<WriteResult?> = _writeResult.asStateFlow()

    private val generation = AtomicLong()
    private val writeLock = Any()

    // --- NFC 硬件检测 ---

    fun isNfcSupported(context: Context): Boolean {
        val manager = context.getSystemService(Context.NFC_SERVICE) as? NfcManager
        return manager?.defaultAdapter != null
    }

    fun openNfcSettings(context: Context) {
        val intent = Intent(Settings.ACTION_NFC_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    // --- 写入控制 ---

    fun startWriting(activity: Activity, uri: String) {
        val token = generation.incrementAndGet()
        val writing = AtomicBoolean()
        _pendingUri = uri
        _writeResult.value = null
        val flags = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS
        val started = NfcReaderMode.start(activity, NfcReaderMode.Owner.WRITE, flags) { tag ->
            if (token == generation.get() && writing.compareAndSet(false, true)) {
                val result = synchronized(writeLock) {
                    if (token != generation.get()) return@start
                    writeTag(tag, uri)
                }
                if (token == generation.get()) _writeResult.value = result
                if (!result.success) writing.set(false)
            }
        }
        if (!started) {
            _pendingUri = null
            _writeResult.value = WriteResult(false, "无法启动标签写入，请检查 NFC 状态")
        }
        Log.d(TAG, "实体标签 ReaderMode 启动=$started")
    }

    private fun writeTag(tag: Tag, uri: String): WriteResult = try {
        val success = writeUriToTag(tag, uri)
        Log.d(TAG, "实体标签写入成功=$success")
        WriteResult(success, if (success) "NFC 标签写入成功" else "写入失败，标签可能不支持或已损坏")
    } catch (e: Exception) {
        Log.e(TAG, "写入 NFC 标签失败", e)
        WriteResult(false, "NFC 标签写入失败")
    }

    fun stopWriting(activity: Activity, immediate: Boolean = false) {
        val wasWriting = _pendingUri != null
        generation.incrementAndGet()
        _pendingUri = null
        _writeResult.value = null
        val delay = if (wasWriting && !immediate) NfcReaderMode.WRITE_RELEASE_DELAY_MS else 0L
        NfcReaderMode.stop(activity, NfcReaderMode.Owner.WRITE, delay)
    }

    // --- 底层写入 ---

    private fun writeUriToTag(tag: Tag, uri: String): Boolean {
        val ndefRecord = NdefRecord.createUri(uri)
        val ndefMessage = NdefMessage(ndefRecord)
        val bytes = ndefMessage.toByteArray()

        // 优先尝试已格式化的 Ndef 标签
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            ndef.connect()
            return try {
                if (!ndef.isWritable) {
                    Log.w(TAG, "Ndef 标签不可写")
                    false
                } else if (ndef.maxSize < bytes.size) {
                    Log.w(TAG, "Ndef 标签容量不足: max=${ndef.maxSize}, need=$bytes.size")
                    false
                } else {
                    ndef.writeNdefMessage(ndefMessage)
                    Log.d(TAG, "Ndef 标签写入成功")
                    true
                }
            } finally {
                try { ndef.close() } catch (e: Exception) { Log.e(TAG, "close NDEF tag failed", e) }
            }
        }

        // 尝试格式化空白标签
        val formatable = NdefFormatable.get(tag)
        if (formatable != null) {
            formatable.connect()
            return try {
                formatable.format(ndefMessage)
                Log.d(TAG, "NdefFormatable 标签格式化并写入成功")
                true
            } finally {
                try { formatable.close() } catch (e: Exception) { Log.e(TAG, "close NdefFormatable tag failed", e) }
            }
        }

        Log.w(TAG, "标签不支持 Ndef 或 NdefFormatable: ${tag.techList.toList()}")
        return false
    }
}
