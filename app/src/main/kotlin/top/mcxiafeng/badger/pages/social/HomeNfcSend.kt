package top.mcxiafeng.badger.pages.social

import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import top.mcxiafeng.badger.nfc.hce.BadgerExchangePayload
import top.mcxiafeng.badger.nfc.hce.HceReader

internal class HomeNfcSend(private val now: () -> Long = SystemClock::elapsedRealtime) {
    enum class Phase { Preparing, Waiting, Failed }

    // Identity belongs to a single tap, including retries for the same card in the same millisecond.
    class Request(val page: Int, val key: String?, val profile: BadgerExchangePayload, val expiresAt: Long, val nfcOn: Boolean)
    data class Attempt(val request: Request, val phase: Phase)

    var attempt by mutableStateOf<Attempt?>(null)
        private set
    val request: Request? get() = attempt?.request

    fun open(page: Int, key: String?, profile: BadgerExchangePayload, nfcOn: Boolean) {
        attempt = Attempt(Request(page, key, profile, now() + HceReader.SEND_WINDOW_MS, nfcOn), Phase.Preparing)
        Log.d(TAG, "开启本次碰一碰发送，可用链接=${profile.url != null}")
    }

    fun onPrepared(expected: Request, success: Boolean) {
        val current = attempt ?: return
        if (current.request !== expected || current.phase == Phase.Failed || !expected.nfcOn || now() >= expected.expiresAt) return
        val phase = if (success) Phase.Waiting else Phase.Failed
        attempt = current.copy(phase = phase)
        Log.d(TAG, "本机发送模式申请结果=$phase")
    }

    fun retry(expected: Request) {
        val current = attempt ?: return
        if (current.request === expected && current.phase == Phase.Failed && now() < expected.expiresAt) {
            open(expected.page, expected.key, expected.profile.copy(), expected.nfcOn)
        }
    }

    fun close() {
        if (attempt == null) return
        attempt = null
        Log.d(TAG, "结束本次碰一碰发送")
    }

    fun outbound(expected: Request?, page: Int, key: String?, url: String?, stable: Boolean): BadgerExchangePayload? {
        val current = attempt ?: return null
        val sending = current.request
        return sending.profile.takeIf {
            stable && sending === expected && current.phase == Phase.Waiting && now() < sending.expiresAt &&
                page == sending.page && key == sending.key && url == sending.profile.url
        }
    }

    private companion object {
        const val TAG = "HomeNfcSendTester"
    }
}

@Composable
internal fun rememberHomeNfcSend(available: Boolean, page: Int, key: String?, url: String?, nfcOn: Boolean): HomeNfcSend {
    val share = remember(available, page, key, url, nfcOn) { HomeNfcSend() }
    DisposableEffect(share) {
        onDispose { share.close() }
    }
    val request = share.request
    LaunchedEffect(request) {
        if (request != null && request.nfcOn) {
            delay((request.expiresAt - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            if (share.request === request) share.close()
        }
    }
    return share
}
