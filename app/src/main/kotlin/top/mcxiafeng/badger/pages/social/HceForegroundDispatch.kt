package top.mcxiafeng.badger.pages.social

import android.app.Activity
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import java.lang.ref.WeakReference

internal object NfcReaderMode {
    private const val TAG = "NfcReaderModeTester"
    const val WRITE_RELEASE_DELAY_MS = 3_000L
    enum class Owner { EXCHANGE, WRITE }

    private data class Lease(val activity: WeakReference<Activity>, val owner: Owner, val token: Long)

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var current: Lease? = null
    private var nextToken = 0L
    private var releaseTask: Runnable? = null

    fun start(activity: Activity, owner: Owner, flags: Int, onTag: (Tag) -> Unit): Boolean {
        val lifecycle = (activity as? LifecycleOwner)?.lifecycle ?: return false
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return false
        val existing = current
        if (existing != null && releaseTask == null) return false
        existing?.let(::release)
        val adapter = NfcAdapter.getDefaultAdapter(activity)?.takeIf { it.isEnabled } ?: return false
        val lease = Lease(WeakReference(activity), owner, ++nextToken)
        return try {
            current = lease
            adapter.enableReaderMode(activity, { tag ->
                if (current?.token == lease.token) onTag(tag)
            }, flags, null)
            Log.d(TAG, "ReaderMode 已启动 owner=$owner")
            true
        } catch (e: RuntimeException) {
            release(lease)
            Log.e(TAG, "ReaderMode 启动失败", e)
            false
        }
    }

    fun stop(activity: Activity, owner: Owner, delayMs: Long = 0L) {
        val lease = current?.takeIf { it.activity.get() === activity && it.owner == owner } ?: return
        releaseTask?.let(main::removeCallbacks)
        if (delayMs == 0L) release(lease) else {
            val task = Runnable { if (current?.token == lease.token) release(lease) }
            releaseTask = task
            main.postDelayed(task, delayMs)
        }
    }

    fun stopAll(activity: Activity) {
        current?.takeIf { it.activity.get() === activity }?.let(::release)
    }

    private fun release(lease: Lease) {
        releaseTask?.let(main::removeCallbacks)
        releaseTask = null
        current = null
        val activity = lease.activity.get() ?: return
        try {
            NfcAdapter.getDefaultAdapter(activity)?.disableReaderMode(activity)
            Log.d(TAG, "ReaderMode 已释放 owner=${lease.owner}")
        } catch (e: RuntimeException) {
            Log.e(TAG, "ReaderMode 释放失败", e)
        }
    }
}

@Composable
internal fun rememberHceHandler(): HceActivityHandler {
    val activity = LocalActivity.current
    return remember(activity) {
        object : HceActivityHandler {
            override fun enableReaderMode(onTagDiscovered: (Tag) -> Unit): Boolean {
                val host = activity ?: return false
                val flags = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK or
                    NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS
                return NfcReaderMode.start(host, NfcReaderMode.Owner.EXCHANGE, flags, onTagDiscovered)
            }

            override fun disableReaderMode() {
                activity?.let { NfcReaderMode.stop(it, NfcReaderMode.Owner.EXCHANGE) }
            }
        }
    }
}
