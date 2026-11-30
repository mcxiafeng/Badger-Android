package top.mcxiafeng.badger.pages.social

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.foundation.clickable

private const val TAG = "HceComponentsTester"

/** 圆形动作按钮尺寸（X/√） */
private val HCE_ACTION_BUTTON_SIZE = 48.dp

/** 开关行 NFC 图标尺寸，与接收提示行保持一致 */
private val HCE_ICON_SIZE = 22.dp

/** 开关行图标与文字间距 */
private val HCE_ICON_TEXT_GAP = 12.dp

@Composable
internal fun HceControlCard(
    state: HceViewModel.HceUiState,
    emulatingUrl: String?,
    onToggle: (Boolean) -> Unit,
    onAccepting: (Boolean) -> Unit,
    onStart: () -> Unit,
    onDiscardRetry: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        SwitchPreference(
            checked = state.enabled,
            onCheckedChange = onToggle,
            title = "碰一碰分享",
            summary = when {
                !state.enabled -> "开启后可供对方读取"
                emulatingUrl != null -> "等待对方读取当前平台链接或交换名片"
                else -> "已就绪。选择带链接的平台可向普通手机分享"
            },
            startAction = { Icon(Icons.Filled.Nfc, contentDescription = null, modifier = Modifier.size(HCE_ICON_SIZE)) },
        )
        if (state.enabled) {
            SwitchPreference(
                checked = state.accepting,
                onCheckedChange = onAccepting,
                title = "等待时接收名片",
                enabled = !state.receiving,
            )
        }
        if (state.enabled || state.message != null) {
            HceExchangeActions(state, onStart, onDiscardRetry, onCancel)
        }
    }
}

@Composable
private fun HceExchangeActions(
    state: HceViewModel.HceUiState,
    onStart: () -> Unit,
    onDiscardRetry: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(Modifier.padding(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.md)) {
        val message = if (state.receiving) "请贴近已开启碰一碰分享的手机" else state.message
        if (message != null) {
            Text(message, style = MiuixTheme.textStyles.body2,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (state.receiving) {
            TextButton(text = "取消", onClick = onCancel)
        } else if (state.enabled) {
            TextButton(text = if (state.retryAvailable) "重试上次发送" else "发起交换", onClick = onStart)
            if (state.retryAvailable) TextButton(text = "放弃重试", onClick = onDiscardRetry)
        }
    }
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = contact.name.ifBlank { "收到的链接" },
                    style = MiuixTheme.textStyles.subtitle,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!contact.bio.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = contact.bio,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (contact.url != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = contact.url,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(HCE_ICON_TEXT_GAP))
            // X：不保存
            HceRoundButton(
                backgroundColor = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                contentColor = MiuixTheme.colorScheme.onSurface,
                icon = Icons.Filled.Close,
                contentDescription = "不保存",
                enabled = !saving,
                onClick = {
                    Log.d(TAG, "结果条 X 点击：不保存")
                    onDismiss()
                },
            )
            Spacer(Modifier.width(10.dp))
            // √：保存联系人
            HceRoundButton(
                backgroundColor = MiuixTheme.colorScheme.primary,
                contentColor = Color.White,
                icon = Icons.Filled.Check,
                contentDescription = "保存",
                enabled = !saving,
                onClick = {
                    Log.d(TAG, "结果条 √ 点击：保存")
                    onSave()
                },
            )
        }
    }
}

@Composable
private fun HceRoundButton(
    backgroundColor: Color,
    contentColor: Color,
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(HCE_ACTION_BUTTON_SIZE)
            .background(backgroundColor, CircleShape)
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = contentColor,
            modifier = Modifier.size(22.dp),
        )
    }
}
