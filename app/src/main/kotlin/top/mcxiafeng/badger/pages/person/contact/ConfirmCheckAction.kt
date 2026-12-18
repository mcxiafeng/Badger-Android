package top.mcxiafeng.badger.pages.person.contact

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val ICON_SIZE = 20.dp
private val PROGRESS_STROKE_WIDTH = 2.dp
private const val PROGRESS_TRACK_ALPHA = 0.3f

/**
 * 页面右上角的提交对勾：有可提交的内容时用主题色点亮并平滑过渡，没有时停用。
 * Miuix 的图标按钮停用时只是不可点，不带停用语义，所以这里补上，读屏才能知道它暂不可用。
 * [busy] 期间在同一位置显示进度。
 */
@Composable
internal fun ConfirmCheckAction(enabled: Boolean, busy: Boolean = false, description: String = "保存", onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled && !busy,
        minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget) {
        if (busy) {
            CircularProgressIndicator(size = ICON_SIZE, strokeWidth = PROGRESS_STROKE_WIDTH,
                colors = ProgressIndicatorDefaults.progressIndicatorColors(
                    foregroundColor = MiuixTheme.colorScheme.primary,
                    backgroundColor = MiuixTheme.colorScheme.primary.copy(alpha = PROGRESS_TRACK_ALPHA),
                ))
        } else {
            val tint by animateColorAsState(
                if (enabled) MiuixTheme.colorScheme.primary else LocalContentColor.current,
                animationSpec = tween(BadgerMotion.DURATION_FAST), label = "check icon tint",
            )
            Icon(Icons.Default.Check, contentDescription = description, tint = tint,
                modifier = with(Modifier.size(ICON_SIZE)) { if (enabled) this else semantics { disabled() } })
        }
    }
}
