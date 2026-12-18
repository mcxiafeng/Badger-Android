package top.mcxiafeng.badger.pages.person.contact

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion

/** 被覆盖的页面向左让出的宽度比例，以及它保留的不透明度，与全局导航转场一致。 */
private const val COVERED_PARALLAX_DIVISOR = 4
private const val COVERED_ALPHA = 0.9f

/**
 * 同一页面内几个层级之间的切换转场，视觉与全局导航一致：
 * 进入更深一层时，新页面从右侧整幅滑入，被覆盖的页面向左让出 1/4 并轻微变淡；返回时反向。
 *
 * [contentKey] 只按层级类型区分内容：层级内部的状态更新不会重新触发转场；
 * 退出中的那一侧拿到的仍是切换前的层级对象，不会因为状态清空而在转场途中变空。
 */
@Composable
internal fun <T> PageLayerSwitch(
    target: T,
    depth: (T) -> Int,
    modifier: Modifier = Modifier,
    contentKey: (T) -> Any? = { it },
    content: @Composable (T) -> Unit,
) {
    AnimatedContent(
        targetState = target,
        contentKey = contentKey,
        modifier = modifier.clipToBounds(),
        label = "page layer",
        transitionSpec = {
            val forward = depth(targetState) > depth(initialState)
            val move = tween<IntOffset>(BadgerMotion.DURATION_BASE, easing = FastOutSlowInEasing)
            val fade = tween<Float>(BadgerMotion.DURATION_BASE, easing = FastOutSlowInEasing)
            if (forward) {
                (slideInHorizontally(move) { it } + fadeIn(fade)) togetherWith
                    (slideOutHorizontally(move) { -it / COVERED_PARALLAX_DIVISOR } + fadeOut(fade, targetAlpha = COVERED_ALPHA))
            } else {
                (slideInHorizontally(move) { -it / COVERED_PARALLAX_DIVISOR } + fadeIn(fade, initialAlpha = COVERED_ALPHA)) togetherWith
                    (slideOutHorizontally(move) { it } + fadeOut(fade))
            }
        },
    ) { layer ->
        // 更深的层级始终画在上面：进入时盖住下一层，返回时也从上面滑走。
        Box(Modifier.fillMaxSize().zIndex(depth(layer).toFloat())) { content(layer) }
    }
}
