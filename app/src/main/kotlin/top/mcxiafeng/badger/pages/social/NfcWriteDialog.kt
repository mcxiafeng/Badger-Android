package top.mcxiafeng.badger.pages.social

import android.util.Log
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Link
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.pages.social.NfcWriteViewModel.Phase
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.glass.PopupWindow
import top.mcxiafeng.badger.ui.glass.RetainedPopup
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val TAG = "NfcWriteDialogTester"
private val NfcHorizontalMargin = 32.dp

@Composable
internal fun NfcWriteDialog(state: NfcWriteViewModel.UiState, onDismiss: () -> Unit, onAction: (() -> Unit)?) {
    RetainedPopup(show = true) { motion ->
        val close = { if (motion.visible) onDismiss() }
        PopupWindow(motion, onDismissRequest = close) {
            var origin by remember { mutableStateOf(Offset.Zero) }
            var panelBounds by remember { mutableStateOf<Rect?>(null) }
            val dismiss by rememberUpdatedState(close)
            Box(
                Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }
                    .pointerInput(Unit) {
                        detectTapGestures { position ->
                            if (panelBounds?.contains(position + origin) == false) {
                                Log.d(TAG, "点击面板外部，结束本次写卡")
                                dismiss()
                            }
                        }
                    }
                    .testTag("nfc_write_dialog_window"),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.fillMaxWidth().padding(horizontal = NfcHorizontalMargin)) {
                    Card(
                        modifier = Modifier.fillMaxWidth().onGloballyPositioned { panelBounds = it.boundsInRoot() }
                            .graphicsLayer { alpha = motion.progress.value.coerceIn(0f, 1f) }
                            .testTag("nfc_write_dialog_panel"),
                        cornerRadius = BadgerRadius.surface,
                        insideMargin = PaddingValues(BadgerSpacing.xl),
                    ) {
                        NfcWriteDialogContent(state, close, onAction)
                    }
                }
            }
        }
    }
}

@Composable
private fun NfcWriteDialogContent(state: NfcWriteViewModel.UiState, onDismiss: () -> Unit, onAction: (() -> Unit)?) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(BadgerSpacing.md),
    ) {
        Text("NFC 标签写入", style = MiuixTheme.textStyles.title3)
        when (state.phase) {
            Phase.Working -> CircularProgressIndicator(Modifier.size(BadgerSize.minimumTouchTarget))
            Phase.Waiting, Phase.Done -> Icon(Icons.Default.Link, contentDescription = null,
                tint = MiuixTheme.colorScheme.primary, modifier = Modifier.size(BadgerSize.minimumTouchTarget))
            else -> Unit
        }
        val prompt = if (state.phase == Phase.Waiting) state.text else null
        Text(prompt ?: nfcWritePhaseTitle(state.phase), style = MiuixTheme.textStyles.title4, textAlign = TextAlign.Center)
        state.text?.takeIf { prompt == null }?.let {
            Text(it, style = MiuixTheme.textStyles.body2, textAlign = TextAlign.Center)
        }
        state.url?.let {
            Text(it, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center)
        }
        NfcWriteDialogActions(state.phase, onDismiss, onAction)
    }
}

@Composable
private fun NfcWriteDialogActions(phase: Phase, onDismiss: () -> Unit, onAction: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(BadgerSpacing.md)) {
        TextButton("关闭", onClick = onDismiss, modifier = Modifier.weight(1f), minHeight = BadgerSize.minimumTouchTarget)
        val action = nfcWriteActionLabel(phase)
        if (onAction != null && action != null) {
            TextButton(action, onClick = onAction, modifier = Modifier.weight(1f), minHeight = BadgerSize.minimumTouchTarget,
                colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
}
