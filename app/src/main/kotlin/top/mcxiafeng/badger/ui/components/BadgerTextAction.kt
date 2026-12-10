package top.mcxiafeng.badger.ui.components

import android.util.Log
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerShapes
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.designsystem.continuousClip
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val textFeedbackShape = BadgerShapes.rounded(BadgerRadius.chip)

/** 热区接收输入；按压、悬停与焦点反馈只画在文字附近。 */
@Composable
internal fun BadgerTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = MiuixTheme.textStyles.body1,
    color: Color = MiuixTheme.colorScheme.primary,
    enabled: Boolean = true,
) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .clickable(interactionSource = interactions, indication = null, enabled = enabled, role = Role.Button) {
                Log.d("BadgerTextActionTester", "执行文字操作")
                onClick()
            }
            .sizeIn(minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            modifier = Modifier.continuousClip(textFeedbackShape)
                .indication(interactions, LocalIndication.current)
                .padding(BadgerSpacing.xs),
            style = style,
            color = if (enabled) color else MiuixTheme.colorScheme.disabledOnSurface,
            textAlign = TextAlign.Center,
        )
    }
}
