package top.mcxiafeng.badger.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion

/**
 * 弹出层动效的时长与曲线定义在 [BadgerMotion]（designsystem 令牌），
 * 进出场两段各恰好在 DURATION_POPUP_SEGMENT 完成，过冲回摆（果冻感）被曲线排除。
 */
internal fun popupMotionSpec(entering: Boolean): TweenSpec<Float> = tween(
    durationMillis = BadgerMotion.DURATION_POPUP_SEGMENT,
    easing = if (entering) BadgerMotion.PopupEnterEasing else BadgerMotion.PopupExitEasing,
)

@Stable
internal class PopupMotionState {
    val progress = Animatable(0f)
    var visible by mutableStateOf(true)
        internal set
}
