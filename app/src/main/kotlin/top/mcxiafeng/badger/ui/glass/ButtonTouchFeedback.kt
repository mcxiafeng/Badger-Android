package top.mcxiafeng.badger.ui.glass

import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.DelegatableNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerTouchFeedback

/** Observed pointer motion never participates in click recognition or consumes a pointer. */
internal class HorizontalTouchFollow(private val scope: CoroutineScope) {
    val translation = Animatable(0f)
    private var origin = 0f
    private var startOffset = 0f
    private var target = 0f
    private var job: Job? = null

    fun start(x: Float) {
        job?.cancel()
        target = translation.value
        origin = x
        startOffset = translation.value
    }

    fun move(x: Float, limit: Float) {
        val next = (startOffset + (x - origin) * BadgerTouchFeedback.DRAG_FOLLOW_FRACTION).coerceIn(-limit, limit)
        animateTo(next)
    }

    fun release() {
        Log.d("GlassButtonPressTester", "Horizontal follow released; returning to origin")
        animateTo(0f)
    }

    private fun animateTo(next: Float) {
        if (target == next && (job?.isActive == true || translation.value == next)) return
        target = next
        job?.cancel()
        job = scope.launch {
            translation.animateTo(next, tween(BadgerMotion.DURATION_TOUCH_FEEDBACK, easing = FastOutSlowInEasing))
        }
    }
}

/**
 * 按钮按压反馈（2026-12-02 从 PersonPage-improve 回迁；2026-12-03 按用户要求修订）：
 * 玻璃开 = 触点光晕 + 按压缩放 + 水平跟手，**内容不再压暗**（halo only）；
 * 玻璃关 = 缩放照常但光晕不画，压暗交给 Miuix 原生按压 indication。
 * [contentDimmed] 由调用方按材质决定：玻璃按钮 false，非玻璃路径仍可用 true。
 */
internal class ButtonTouchFeedback(
    private val scope: CoroutineScope,
    private val contentDimmed: Boolean = false,
) {
    val scale = TouchScaleFeedback(scope)
    val follow = HorizontalTouchFollow(scope)
    val glow = Animatable(0f)
    val contentAlpha = Animatable(1f)
    var touch by mutableStateOf(Offset.Unspecified)
        private set
    private var glowJob: Job? = null
    private var alphaJob: Job? = null

    fun press(point: Offset) {
        touch = point
        follow.start(point.x)
        scale.press()
        animateAppearance(1f)
        Log.d("GlassButtonPressTester", "Button touch: halo only; contentDimmed=$contentDimmed; maxHorizontalDp=${BadgerTouchFeedback.dragFollowLimit.value}")
    }

    fun move(point: Offset, limit: Float) {
        touch = point
        follow.move(point.x, limit)
    }

    fun release() {
        scale.release()
        follow.release()
        animateAppearance(0f)
    }

    private fun animateAppearance(strength: Float) {
        glowJob?.cancel()
        alphaJob?.cancel()
        glowJob = scope.launch { glow.animateTo(strength, tween(BadgerMotion.DURATION_TOUCH_FEEDBACK, easing = FastOutSlowInEasing)) }
        if (contentDimmed) {
            val alpha = if (strength > 0f) BadgerTouchFeedback.PRESSED_CONTENT_ALPHA else 1f
            alphaJob = scope.launch { contentAlpha.animateTo(alpha, tween(BadgerMotion.DURATION_TOUCH_FEEDBACK, easing = FastOutSlowInEasing)) }
        }
    }
}

@Composable
internal fun rememberButtonTouchFeedback(enabled: Boolean): ButtonTouchFeedback? {
    val scope = rememberCoroutineScope()
    // Without the glass material there is no custom press language at all: no halo, no scale
    // and no content dimming. The component's native Miuix indication takes over.
    val material = LocalGlassStyle.current.materialEnabled
    val dimContent = !LocalGlassStyle.current.opticsEnabled
    val feedback = remember(scope, dimContent, material) { ButtonTouchFeedback(scope, contentDimmed = dimContent) }
    return if (enabled && material && !itemOwnsPressFeedback()) feedback else null
}

internal fun Modifier.buttonPressContentAlpha(feedback: ButtonTouchFeedback?): Modifier =
    if (feedback == null) this else graphicsLayer { alpha = feedback.contentAlpha.value }

/**
 * The native clickable retains its interactions, focus, role and callback. Glass mode injects an
 * empty indication so the touch halo is the only press feedback; glass-off leaves the native
 * indication in place — its press mask is the default feedback there (2026-12-03 user spec).
 */
@Composable
internal fun HaloOnlyIndicationScope(enabled: Boolean, content: @Composable () -> Unit) {
    if (enabled) CompositionLocalProvider(LocalIndication provides HaloOnlyIndication, content = content) else content()
}

/**
 * Global indication policy: while the glass material is on, no Miuix native press mask exists
 * anywhere — glass controls use their halo/scale, everything else stays visually quiet. Flat
 * material restores the native indication for every component (2026-12-04 user spec).
 */
@Composable
internal fun GlassIndicationPolicy(enabled: Boolean, content: @Composable () -> Unit) {
    val native = LocalIndication.current
    CompositionLocalProvider(
        LocalIndication provides if (enabled) HaloOnlyIndication else native,
        content = content,
    )
}

/**
 * Buttons inside popups always use the flat (glass-off) press language: the native Miuix mask,
 * no scale, no touch halo. Applied in both material modes so a popup's buttons never inherit the
 * glass treatment from the page or toolbar that opened it (2026-12-04 user spec).
 */
@Composable
internal fun FlatPopupButtonScope(content: @Composable () -> Unit) {
    val style = LocalGlassStyle.current
    LaunchedEffect(style.enabled, style.materialEnabled) {
        Log.d(GLASS_LOG_TAG, "Flat popup buttons; glass=${style.enabled}; material=${style.materialEnabled}; nativeMask=${!style.materialEnabled}")
    }
    // Flat buttons: no glass fill/scale/halo. Glass-on also suppresses native masks inside the
    // popup; glass-off restores them.
    GlassIndicationPolicy(style.materialEnabled) {
        CompositionLocalProvider(
            LocalGlassStyle provides style.copy(glassButtons = false),
            LocalGlassBackdrop provides null,
            content = content,
        )
    }
}

private object HaloOnlyIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = object : Modifier.Node() {}
    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = javaClass.hashCode()
}
