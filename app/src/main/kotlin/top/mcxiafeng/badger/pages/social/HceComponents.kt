package top.mcxiafeng.badger.pages.social

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.foundation.clickable

private const val TAG = "HceComponentsTester"

/** 圆形动作按钮尺寸（X/√） */
private val HCE_ACTION_BUTTON_SIZE = 44.dp

/** 开关行 NFC 图标尺寸，与接收提示行保持一致 */
private val HCE_ICON_SIZE = 22.dp

/** 开关行图标与文字间距 */
private val HCE_ICON_TEXT_GAP = 12.dp

/**
 * 首页卡模拟控制行：NFC 图标 + 标题/状态 + 开关
 *
 * 开启后本机对任何读卡器表现为一张含当前平台 URL 的 NFC 卡；
 * 整行可点切换（Miuix SwitchPreference，Role.Switch 语义），与设置页开关行同一组件语言。
 */
@Composable
internal fun HceControlCard(
    enabled: Boolean,
    supported: Boolean,
    emulatingUrl: String?,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        SwitchPreference(
            checked = enabled,
            onCheckedChange = {
                Log.d(TAG, "HCE 开关点击: $it")
                onToggle(it)
            },
            title = "碰一碰分享",
            summary = when {
                !supported -> "本机不支持 NFC 卡模拟"
                enabled && emulatingUrl != null -> "模拟中"
                enabled -> "已开启（未选择平台，仅支持互换）"
                else -> "开启后手机变成你的电子名片"
            },
            enabled = supported,
            startAction = {
                Icon(
                    imageVector = Icons.Filled.Nfc,
                    contentDescription = null,
                    tint = if (enabled) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.size(HCE_ICON_SIZE),
                )
            },
        )
    }
}

/**
 * 碰一碰接收操作条：开启接收后出现在开关卡片下方，
 * 提示用户去碰对方手机；30s 窗口或读到结果后消失。
 */
@Composable
internal fun HceReceivingHint(
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        insideMargin = PaddingValues(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.md),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Filled.Nfc,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.primary,
                modifier = Modifier.size(HCE_ICON_SIZE),
            )
            Spacer(Modifier.width(HCE_ICON_TEXT_GAP))
            Text(
                text = "接收中…请与对方手机背靠背贴合",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "取消",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.primary,
                modifier = Modifier
                    .clickable {
                        Log.d(TAG, "取消接收模式")
                        onCancel()
                    }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
            )
        }
    }
}

/**
 * 碰一碰结果 Card Row：收到的名片/URL 以行卡片展示，尾部 X / √ 两个圆形按钮决定是否保存。
 *
 * - 互换结果：显示对方名字/签名 + 平台链接
 * - URL 命中 Scanner 规则：显示解析出的昵称/平台
 * - 未命中：显示"已收到对方分享的链接"（单向传输，无保存按钮）
 */
@Composable
internal fun HceIncomingRow(
    outcome: HceReceiveOutcome,
    saving: Boolean,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (outcome) {
        is HceReceiveOutcome.WaitingInput -> WaitingInputRow(outcome.contact, saving, onSave, onDismiss, modifier)
        is HceReceiveOutcome.NotMatched -> NotMatchedRow(outcome.url, modifier)
    }
}

@Composable
private fun WaitingInputRow(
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
                    text = contact.name.ifBlank { "未知联系人" },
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
private fun NotMatchedRow(
    url: String,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        insideMargin = PaddingValues(horizontal = BadgerSpacing.lg, vertical = BadgerSpacing.md),
    ) {
        Text(
            text = "已收到对方分享的链接（单向传输，非 Badger 名片）",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            lineHeight = 1.4.em,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = url,
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HceRoundButton(
    backgroundColor: Color,
    contentColor: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    androidx.compose.foundation.layout.Box(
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
