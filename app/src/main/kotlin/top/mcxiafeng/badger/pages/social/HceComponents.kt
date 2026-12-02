package top.mcxiafeng.badger.pages.social

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import top.mcxiafeng.badger.pages.social.HceViewModel.ExchangePhase
import top.mcxiafeng.badger.pages.social.HomeNfcSend.Phase
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val TAG = "HceComponentsTester"

@Composable
internal fun HceExchangeFace(state: HceViewModel.HceUiState, active: Boolean, onClose: () -> Unit) {
    val done = state.exchangePhase == ExchangePhase.Complete
    val status = when {
        state.receiving -> NfcCardStatus.Processing
        done -> NfcCardStatus.Complete
        state.retrySuggested -> NfcCardStatus.Failed
        else -> NfcCardStatus.Notice
    }
    val title = if (state.receiving) "正在交换名片" else state.message.orEmpty()
    NfcCardFace("nfc_exchange_face", content = {
        NfcStatusMark(status)
        Text(title, style = MiuixTheme.textStyles.title3, textAlign = TextAlign.Center)
        if (state.receiving) Text("请保持贴靠", style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }, actions = if (!state.receiving && !done) ({ CardTextAction("返回名片", onClose) }) else null)
    ReturnAfterNfcSuccess(active && done, BadgerMotion.DURATION_NFC_RESULT, onClose)
}

@Composable
internal fun HceSendFace(
    phase: Phase, hasLink: Boolean, nfcOn: Boolean, accepting: Boolean,
    onEnableNfc: () -> Unit, onRetry: () -> Unit, onBack: () -> Unit,
) {
    val (title, status) = when {
        !nfcOn -> "请先开启系统 NFC" to NfcCardStatus.Notice
        phase == Phase.Preparing -> "正在准备发送" to NfcCardStatus.Processing
        phase == Phase.Waiting -> "等待对方贴近" to NfcCardStatus.Waiting
        else -> "无法启动 NFC 发送" to NfcCardStatus.Failed
    }
    NfcCardFace("nfc_send_face", content = {
        NfcStatusMark(status)
        Text(title, style = MiuixTheme.textStyles.title3, textAlign = TextAlign.Center)
        val detail = when {
            !nfcOn -> "开启后回到首页，点名片即可发送"
            phase == Phase.Preparing -> "请对方打开 Badger，停在首页即可。"
            phase == Phase.Failed -> null
            else -> {
                val howToReceive = if (hasLink) "对方停在 Badger 首页即可，也可用系统 NFC 读取链接。"
                    else "这张名片需用 Badger 接收，请对方打开 Badger 并停在首页。"
                "$howToReceive\n双方都在发送时，请让一台返回接收，再分开贴近。"
            }
        }
        if (detail != null) Text(detail, style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary, textAlign = TextAlign.Center)
    }, actions = {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (!nfcOn) CardTextAction("开启 NFC", onEnableNfc, emphasized = true)
            else if (phase == Phase.Failed) CardTextAction("重试发送", onRetry, emphasized = true)
            CardTextAction(if (nfcOn && accepting) "返回接收" else "返回首页", onBack)
        }
    })
}

@Composable
internal fun HceIncomingRow(
    contact: HceIncomingContact,
    saving: Boolean,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        insideMargin = PaddingValues(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.md),
    ) {
        Column {
            Text("收到的名片", style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            Text(
                text = contact.name.ifBlank { "收到的链接" },
                style = MiuixTheme.textStyles.subtitle,
            )
            contact.bio?.takeIf(String::isNotBlank)?.let { IncomingCardDetail(it) }
            contact.url?.let {
                Text(it, style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                CardTextAction("忽略", onClick = {
                    Log.d(TAG, "忽略收到的名片")
                    onDismiss()
                }, enabled = !saving)
                CardTextAction("存为联系人", onClick = {
                    Log.d(TAG, "保存收到的名片")
                    onSave()
                }, emphasized = true, enabled = !saving)
            }
        }
    }
}

@Composable
private fun IncomingCardDetail(text: String) {
    Spacer(Modifier.height(BadgerSpacing.xs))
    Text(text, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun HceIncomingFeedback(message: String, modifier: Modifier = Modifier) {
    Text(message, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = modifier.padding(bottom = BadgerSpacing.cardGap).semantics { liveRegion = LiveRegionMode.Polite })
}
