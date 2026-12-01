package top.mcxiafeng.badger.pages.social

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.os.Build
import android.util.Log
import androidx.activity.compose.LocalActivity
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.mcxiafeng.badger.data.account.AccountContext
import top.mcxiafeng.badger.nfc.hce.BadgerExchangePayload
import top.mcxiafeng.badger.nfc.hce.HomeNfcReception
import top.mcxiafeng.badger.nfc.hce.HomeNfcTagReceiver
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

private const val TAG = "HomeNfcStandbyTester"
private const val FOREGROUND_DISPATCH_REQUEST = 310
private val PREVIEW_MAX_HEIGHT = 280.dp

private var activeDispatch: TagDispatch? = null
private var activeListening: ListeningRequest? = null
private data class TagDispatch(val window: HomeNfcReception.Window, val stop: () -> Unit)
private class ListeningRequest(val reset: () -> Unit)
private data class NfcAvailability(val enabled: Boolean, val revision: Int = 0)

internal fun stopHomeNfcStandby() {
    HomeNfcReception.closeActive()
    activeDispatch?.let { stopTagDispatch(it.window) }
    activeListening?.let(::restoreDiscovery)
}

private fun stopTagDispatch(window: HomeNfcReception.Window) {
    val registration = activeDispatch?.takeIf { it.window === window } ?: return
    activeDispatch = null
    registration.stop()
}

@Composable
internal fun HomeNfcStandby(
    enabled: Boolean, onNfcStateChanged: () -> Unit, isActiveNow: () -> Boolean, outbound: () -> BadgerExchangePayload?,
    onBadgerShare: (Tag, HomeNfcReception.Window) -> Boolean, sending: Boolean = false,
) {
    val activity = LocalActivity.current ?: return
    val accountKey = AccountContext.find(LocalContext.current)?.scope?.key ?: return
    if (!enabled) return
    val adapter = remember(activity) { NfcAdapter.getDefaultAdapter(activity) } ?: return
    val currentOutbound by rememberUpdatedState(outbound)
    val currentActive by rememberUpdatedState(isActiveNow)
    val currentShareReader by rememberUpdatedState(onBadgerShare)
    val reader by NfcReaderMode.status.collectAsStateWithLifecycle()
    val availability = observeNfcAvailability(activity, adapter, onNfcStateChanged)
    val preview by HomeNfcReception.preview.collectAsStateWithLifecycle()
    if (!availability.enabled || reader.occupied) return
    if (sending && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
        LifecycleResumeEffect(activity, adapter, reader.revision, availability.revision) {
            val restore = requestHomeNfcListening(activity, adapter)
            onPauseOrDispose { restore() }
        }
    }
    LifecycleResumeEffect(activity, accountKey, reader.revision, availability.revision) {
        val window = HomeNfcReception.open(accountKey, isActive = { currentActive() },
            onBadgerShare = { tag, source -> currentShareReader(tag, source) }) { currentOutbound() }
        activeDispatch?.let { stopTagDispatch(it.window) }
        enableTagDispatch(activity, adapter, window)?.let { dispatch ->
            activeDispatch = TagDispatch(window) { disableTagDispatch(activity, adapter, dispatch) }
        }
        onPauseOrDispose {
            HomeNfcReception.close(window)
            stopTagDispatch(window)
        }
    }
    preview?.takeIf { it.window.accountKey == accountKey }?.let { TagPreviewDialog(it) }
}

@RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
internal fun requestHomeNfcListening(activity: Activity, adapter: NfcAdapter): () -> Unit {
    activeListening?.let(::restoreDiscovery)
    val request = ListeningRequest { adapter.resetDiscoveryTechnology(activity) }
    activeListening = request
    try {
        adapter.setDiscoveryTechnology(activity, NfcAdapter.FLAG_READER_DISABLE, NfcAdapter.FLAG_LISTEN_KEEP)
        Log.d(TAG, "已请求发送期间停止 NFC 轮询并保留监听")
    } catch (error: RuntimeException) {
        Log.w(TAG, "无法请求发送期间停止 NFC 轮询", error)
        restoreDiscovery(request)
    }
    return { restoreDiscovery(request) }
}

private fun restoreDiscovery(request: ListeningRequest) {
    if (activeListening !== request) return
    activeListening = null
    try {
        request.reset()
        Log.d(TAG, "已请求恢复默认 NFC 发现配置")
    } catch (error: RuntimeException) {
        Log.w(TAG, "无法恢复默认 NFC 发现配置", error)
    }
}

@Composable
private fun observeNfcAvailability(activity: Activity, adapter: NfcAdapter, onChanged: () -> Unit): NfcAvailability {
    val notify by rememberUpdatedState(onChanged)
    var availability by remember(adapter) { mutableStateOf(NfcAvailability(adapter.isEnabled)) }
    LifecycleResumeEffect(adapter) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val enabled = adapter.isEnabled
                availability = NfcAvailability(enabled, availability.revision + 1)
                if (!enabled) stopHomeNfcStandby()
                notify()
                Log.d(TAG, "系统 NFC 已开启=$enabled")
            }
        }
        ContextCompat.registerReceiver(activity, receiver, IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED)
        availability = availability.copy(enabled = adapter.isEnabled)
        onPauseOrDispose { activity.unregisterReceiver(receiver) }
    }
    return availability
}

private fun enableTagDispatch(activity: Activity, adapter: NfcAdapter, window: HomeNfcReception.Window): PendingIntent? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && !canDispatchHomeNfcTags { adapter.isTagIntentAllowed }) {
        Log.d(TAG, "系统禁止将 NFC 标签分发到 Badger")
        return null
    }
    val intent = Intent(activity, HomeNfcTagReceiver::class.java).putExtra(HomeNfcReception.EXTRA_WINDOW, window.id)
    val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
    val dispatch = PendingIntent.getBroadcast(activity, FOREGROUND_DISPATCH_REQUEST, intent,
        PendingIntent.FLAG_CANCEL_CURRENT or mutable)
    return try {
        adapter.enableForegroundDispatch(activity, dispatch, null, arrayOf(arrayOf(Ndef::class.java.name)))
        Log.d(TAG, "首页 NDEF 前台分发已开启")
        dispatch
    } catch (e: RuntimeException) {
        dispatch.cancel()
        Log.w(TAG, "首页 NDEF 前台分发不可用", e)
        null
    }
}

internal fun canDispatchHomeNfcTags(isTagIntentAllowed: () -> Boolean): Boolean = try {
    isTagIntentAllowed()
} catch (e: SecurityException) {
    Log.w(TAG, "系统不允许查询 NFC 分发偏好，尝试注册前台分发", e)
    true
} catch (e: RuntimeException) {
    Log.w(TAG, "检查 NFC 分发偏好失败，未注册前台分发", e)
    false
}

private fun disableTagDispatch(activity: Activity, adapter: NfcAdapter, dispatch: PendingIntent) {
    dispatch.cancel()
    try {
        adapter.disableForegroundDispatch(activity)
        Log.d(TAG, "首页 NDEF 前台分发已关闭")
    } catch (e: RuntimeException) {
        Log.w(TAG, "无法主动关闭页面 NFC 分发", e)
    }
}

@Composable
private fun TagPreviewDialog(preview: HomeNfcReception.Preview) {
    val dismiss = { HomeNfcReception.dismiss(preview) }
    WindowDialog(show = true, title = "NFC 标签", onDismissRequest = dismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = PREVIEW_MAX_HEIGHT),
                verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
                items(preview.records) { record ->
                    Text(record.type, style = MiuixTheme.textStyles.subtitle)
                    SelectionContainer { Text(record.value, style = MiuixTheme.textStyles.body2) }
                }
                if (preview.truncated) item { Text("标签内容过长，仅显示可预览的记录") }
            }
            TextButton("关闭", onClick = dismiss, minHeight = BadgerSize.minimumTouchTarget,
                modifier = Modifier.fillMaxWidth())
        }
    }
}
