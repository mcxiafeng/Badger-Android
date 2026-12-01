package top.mcxiafeng.badger.pages.social

import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import top.mcxiafeng.badger.nfc.hce.BadgerExchangePayload
import top.mcxiafeng.badger.nfc.hce.HceReader

internal class HomeNfcSend {
    data class Request(val page: Int, val key: String?, val profile: BadgerExchangePayload, val expiresAt: Long, val nfcOn: Boolean) {
        fun matches(page: Int, key: String?, url: String?): Boolean =
            page == this.page && key == this.key && url == profile.url
    }

    var request by mutableStateOf<Request?>(null)
        private set

    fun open(page: Int, key: String?, profile: BadgerExchangePayload, nfcOn: Boolean) {
        request = Request(page, key, profile, SystemClock.elapsedRealtime() + HceReader.SEND_WINDOW_MS, nfcOn)
        Log.d(TAG, "开启本次碰一碰发送，可用链接=${profile.url != null}")
    }

    fun close() {
        if (request == null) return
        request = null
        Log.d(TAG, "结束本次碰一碰发送")
    }

    fun isAuthorized(request: Request, page: Int, key: String?, url: String?): Boolean =
        this.request === request && request.matches(page, key, url) && request.nfcOn &&
            SystemClock.elapsedRealtime() < request.expiresAt

    private companion object {
        const val TAG = "HomeNfcSendTester"
    }
}

@Composable
internal fun rememberHomeNfcSend(available: Boolean, page: Int, key: String?, url: String?, nfcOn: Boolean): HomeNfcSend {
    val share = remember { HomeNfcSend() }
    val request = share.request
    LaunchedEffect(request, nfcOn) {
        if (request != null && request.nfcOn != nfcOn) share.close()
        else if (request != null && nfcOn) {
            delay((request.expiresAt - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            share.close()
        }
    }
    LaunchedEffect(available, page, key, url) {
        if (!available || share.request?.matches(page, key, url) == false) share.close()
    }
    return share
}

internal fun HomeNfcSend.outbound(
    page: Int, key: String?, url: String?, stable: Boolean, pager: PagerState,
): BadgerExchangePayload? {
    val sending = request ?: return null
    return if (stable && !pager.isScrollInProgress && pager.currentPage == page &&
        isAuthorized(sending, page, key, url)
    ) sending.profile else null
}
