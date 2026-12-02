package top.mcxiafeng.badger.pages.social

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.util.Log
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

private const val TAG = "HomeNfcStandbyTester"
private val PREVIEW_MAX_HEIGHT = 280.dp
private data class NfcAvailability(val enabled: Boolean, val revision: Int = 0)

@Composable
internal fun HomeNfcStandby(
    enabled: Boolean, onNfcStateChanged: () -> Unit, isActiveNow: () -> Boolean, outbound: () -> BadgerExchangePayload?,
    onBadgerShare: (Tag, HomeNfcReception.Window) -> Boolean, sending: Boolean, accepting: Boolean,
    onModeFailure: () -> Unit, onSendPrepared: (Boolean) -> Unit,
) {
    if (!enabled) return
    val activity = LocalActivity.current ?: return
    val accountKey = AccountContext.find(LocalContext.current)?.scope?.key ?: return
    val adapter = remember(activity) { NfcAdapter.getDefaultAdapter(activity) }
    if (adapter == null) {
        LaunchedEffect(sending) { if (sending) onSendPrepared(false) else onModeFailure() }
        return
    }
    val writer by NfcReaderMode.status.collectAsStateWithLifecycle()
    val availability = observeNfcAvailability(activity, adapter, onNfcStateChanged)
    if (!availability.enabled || writer.occupied) {
        if (sending) LaunchedEffect(Unit) { onSendPrepared(false) }
        return
    }
    val window = rememberHomeWindow(activity, accountKey, writer.revision, availability.revision,
        isActiveNow, outbound, onBadgerShare) ?: return
    val preview by HomeNfcReception.preview.collectAsStateWithLifecycle()
    val currentPreview = preview?.takeIf { it.window === window }
    val mode = when {
        sending -> HomeNfcMode.ShareCard
        currentPreview != null || !accepting -> HomeNfcMode.NdefReader
        else -> HomeNfcMode.ExchangeReader
    }
    DisposableEffect(window, mode) {
        val lease = HomeNfcRadio.start(activity, adapter, window, mode)
        if (HomeNfcReception.current(accountKey) === window) {
            if (sending) onSendPrepared(lease != null)
            else if (lease == null) {
                currentPreview?.let(HomeNfcReception::dismiss)
                onModeFailure()
            }
        }
        onDispose { lease?.close() }
    }
    if (!sending && currentPreview != null) TagPreviewDialog(currentPreview)
}

@Composable
private fun rememberHomeWindow(
    activity: Activity, accountKey: String, writerRevision: Long, adapterRevision: Int,
    isActiveNow: () -> Boolean, outbound: () -> BadgerExchangePayload?, onShare: (Tag, HomeNfcReception.Window) -> Boolean,
): HomeNfcReception.Window? {
    val currentActive by rememberUpdatedState(isActiveNow)
    val currentOutbound by rememberUpdatedState(outbound)
    val currentShare by rememberUpdatedState(onShare)
    var window by remember(activity, accountKey) { mutableStateOf<HomeNfcReception.Window?>(null) }
    LifecycleResumeEffect(activity, accountKey, writerRevision to adapterRevision) {
        val opened = HomeNfcReception.open(accountKey, isActive = { currentActive() },
            onBadgerShare = { tag, source -> currentShare(tag, source) }) {
            if (HomeNfcRadio.isSharing(accountKey)) currentOutbound() else null
        }
        window = opened
        onPauseOrDispose {
            HomeNfcReception.close(opened)
            HomeNfcRadio.closeWindow(opened)
            window = null
        }
    }
    return window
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
                if (!enabled) HomeNfcRadio.stopHome()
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

@Composable
private fun TagPreviewDialog(preview: HomeNfcReception.Preview) {
    val dismiss = { HomeNfcReception.dismiss(preview) }
    WindowDialog(show = true, title = "NFC 标签", onDismissRequest = dismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = PREVIEW_MAX_HEIGHT),
                verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
                preview.message?.let { item { Text(it, style = MiuixTheme.textStyles.body2) } }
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
