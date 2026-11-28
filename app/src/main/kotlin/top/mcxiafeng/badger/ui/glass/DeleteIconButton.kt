package top.mcxiafeng.badger.ui.glass

import android.util.Log
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 圆形删除按钮（master 实心方案）：48dp 触摸目标，未就绪时中性 surfaceVariant、就绪后 error 红，
 * 填充色与图标色按 239ms 触感节奏过渡；按压缩放 0.97/150ms，无光晕无回弹。
 * 对外参数与原玻璃版完全一致，调用点无需改动。
 */
@Composable
internal fun DeleteIconButton(
    ready: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "删除",
) {
    val fill = if (ready) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.surfaceVariant
    val animatedFill by animateColorAsState(
        targetValue = fill,
        animationSpec = tween(BadgerMotion.DURATION_TOUCH_FEEDBACK, easing = FastOutSlowInEasing),
        label = "DeleteButtonFill",
    )
    val iconTint = if (ready) MiuixTheme.colorScheme.onError else MiuixTheme.colorScheme.onSurface
    val animatedIcon by animateColorAsState(
        targetValue = iconTint,
        animationSpec = tween(BadgerMotion.DURATION_TOUCH_FEEDBACK, easing = FastOutSlowInEasing),
        label = "DeleteButtonIconTint",
    )
    val interactions = remember { MutableInteractionSource() }
    val scope = rememberCoroutineScope()
    val feedback = remember { TouchScaleFeedback(scope) }
    LaunchedEffect(interactions) {
        interactions.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> feedback.press()
                is PressInteraction.Release, is PressInteraction.Cancel -> feedback.release()
            }
        }
    }
    LaunchedEffect(ready, enabled) {
        Log.d("DeleteIconButtonTester", "Delete button state; ready=$ready; enabled=$enabled")
    }
    Box(
        modifier.size(BadgerSize.minimumTouchTarget)
            .graphicsLayer {
                scaleX = feedback.scale.value
                scaleY = feedback.scale.value
            }
            .clickable(
                interactionSource = interactions,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .background(animatedFill, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Default.Delete,
            contentDescription,
            modifier = Modifier.size(BadgerRadius.icon),
            tint = animatedIcon,
        )
    }
}
