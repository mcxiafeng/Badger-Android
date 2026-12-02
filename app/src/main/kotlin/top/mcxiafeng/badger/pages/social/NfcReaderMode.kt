package top.mcxiafeng.badger.pages.social

import android.app.Activity
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

internal object NfcReaderMode {
    private const val TAG = "NfcReaderModeTester"
    const val WRITE_RELEASE_DELAY_MS = 3_000L
    data class Status(val occupied: Boolean = false, val revision: Long = 0L)

    private val _status = MutableStateFlow(Status())
    val status = _status.asStateFlow()

    private data class Lease(val activity: WeakReference<Activity>, val token: Long)

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var current: Lease? = null
    private var nextToken = 0L
    private var releaseTask: Runnable? = null

    fun start(activity: Activity, flags: Int, onTag: (Tag) -> Unit): Boolean {
        val lifecycle = (activity as? LifecycleOwner)?.lifecycle ?: return false
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return false
        val existing = current
        if (existing != null && releaseTask == null) return false
        existing?.let(::release)
        val adapter = NfcAdapter.getDefaultAdapter(activity)?.takeIf { it.isEnabled } ?: return false
        val lease = Lease(WeakReference(activity), ++nextToken)
        return try {
            HomeNfcRadio.stopHome()
            current = lease
            _status.value = Status(occupied = true, revision = lease.token)
            adapter.enableReaderMode(activity, { tag ->
                if (current?.token == lease.token) onTag(tag)
            }, flags, null)
            Log.d(TAG, "已启动实体标签写入 ReaderMode")
            true
        } catch (e: RuntimeException) {
            release(lease)
            Log.e(TAG, "ReaderMode 启动失败", e)
            false
        }
    }

    fun stop(activity: Activity, delayMs: Long = 0L) {
        val lease = current?.takeIf { it.activity.get() === activity } ?: return
        releaseTask?.let(main::removeCallbacks)
        if (delayMs == 0L) release(lease) else {
            val task = Runnable { if (current?.token == lease.token) release(lease) }
            releaseTask = task
            main.postDelayed(task, delayMs)
        }
    }

    private fun release(lease: Lease) {
        releaseTask?.let(main::removeCallbacks)
        releaseTask = null
        current = null
        try {
            lease.activity.get()?.let { NfcAdapter.getDefaultAdapter(it)?.disableReaderMode(it) }
            Log.d(TAG, "已释放实体标签写入 ReaderMode")
        } catch (e: RuntimeException) {
            Log.e(TAG, "ReaderMode 释放失败", e)
        } finally {
            _status.value = Status(occupied = false, revision = lease.token)
        }
    }
}
