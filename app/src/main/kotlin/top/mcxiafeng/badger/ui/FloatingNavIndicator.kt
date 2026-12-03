package top.mcxiafeng.badger.ui

import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerTouchFeedback
import top.mcxiafeng.badger.ui.designsystem.BadgerNavIndicator
import top.mcxiafeng.badger.ui.glass.HorizontalTouchFollow
import top.mcxiafeng.badger.ui.glass.TouchScaleFeedback
import top.mcxiafeng.badger.ui.navigation.MainTab
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

private const val TAG = "FloatingNavIndicatorTester"
internal const val DRAG_INDICATOR_SCALE = BadgerNavIndicator.PRESSED_SCALE
private const val HALF_TAB_SLOT = 0.5f
private const val NANOS_PER_SECOND = 1_000_000_000f
private const val NANOS_PER_MILLI = 1_000_000L
private const val MILLIS_PER_SECOND = 1_000f
private const val GLOW_IN_MS = 120
private const val GLOW_OUT_MS = 240

/** Finish the lens/outline fade one frame before the capsule lands, so arrival is already clean. */
private const val OPTICS_FADE_ARRIVAL_MARGIN_MS = 16L
private const val MIN_OPTICS_FADE_MS = 1L

internal enum class IndicatorDeformation { Rest, Pressed, Tapped }

/** Uniform press enlargement and velocity deformation are independent and compose multiplicatively. */
internal fun indicatorMotionScale(base: Offset, slotsPerSecond: Float): Offset {
    val strength = (abs(slotsPerSecond) / BadgerNavIndicator.FULL_DEFORMATION_SLOTS_PER_SECOND).coerceIn(0f, 1f)
    return Offset(base.x * (1f + BadgerNavIndicator.MAX_WIDTH_STRETCH * strength),
        base.y * (1f - BadgerNavIndicator.MAX_HEIGHT_SQUASH * strength))
}

internal fun bufferedIndicatorPosition(position: Float, target: Float, elapsedSeconds: Float): Float {
    val response = 1f - exp(-elapsedSeconds.coerceAtLeast(0f) * MILLIS_PER_SECOND / BadgerNavIndicator.POINTER_BUFFER_MS)
    val next = position + (target - position) * response
    return if (abs(target - next) <= BadgerNavIndicator.POINTER_SNAP_DISTANCE) target else next
}

internal fun indicatorBounds(
    size: Size, position: Float, direction: LayoutDirection, widthScale: Float = 1f, heightScale: Float = widthScale,
): RoundRect {
    val slotWidth = size.width / MainTab.entries.size
    val logicalSlot = position.coerceIn(0f, MainTab.entries.lastIndex.toFloat())
    val slot = if (direction == LayoutDirection.Ltr) logicalSlot else MainTab.entries.lastIndex - logicalSlot
    val width = (slotWidth * BadgerNavIndicator.IDLE_SCALE * widthScale).coerceAtMost(size.width)
    val height = size.height * BadgerNavIndicator.IDLE_SCALE * heightScale
    // Clamp the center independently of scale so neither endpoint shifts while resizing.
    val left = slotWidth * (slot + HALF_TAB_SLOT) - width / 2f
    val top = (size.height - height) / 2f
    return RoundRect(left, top, left + width, top + height, CornerRadius(minOf(width, height) / 2f))
}

/** Touches outside the track resolve to its first or last tab, in either layout direction. */
internal fun pointerTabPosition(x: Float, width: Float, direction: LayoutDirection): Float {
    if (width <= 0f) return 0f
    val physicalSlot = (x.coerceIn(0f, width) / width * MainTab.entries.size - HALF_TAB_SLOT)
        .coerceIn(0f, MainTab.entries.lastIndex.toFloat())
    return if (direction == LayoutDirection.Ltr) physicalSlot else MainTab.entries.lastIndex - physicalSlot
}

/**
 * Floating selection capsule: 32ms buffered pointer follow, 239ms monotonic position motion,
 * 150% press enlargement with a single-leg release, velocity deformation, and a 239ms-per-leg
 * arrival pulse (height +5% / width −5%). The first pulse leg runs together with the travel so
 * the moving squash flows straight into the arrival peak; the second leg recovers afterwards.
 * The glass lens and its outline fade out before the capsule lands; while enlarged, the lens
 * samples its backdrop 5% smaller.
 */
internal class FloatingTabIndicator(
    initialPage: Int, private val scope: CoroutineScope, private val effectsEnabled: Boolean = true,
) {
    var position by mutableFloatStateOf(initialPage.toFloat())
        private set
    var dragPage by mutableStateOf<Int?>(null)
        private set
    val scale = Animatable(Offset(1f, 1f), Offset.VectorConverter)
    val opticalProgress = Animatable(0f)
    val barFeedback = TouchScaleFeedback(scope, BadgerTouchFeedback.NAV_PRESSED_SCALE, BadgerTouchFeedback.NAV_RELEASE_MIN_SCALE)
    val barFollow = HorizontalTouchFollow(scope)
    private var surfacePressed = false
    private var motionActive = false
    private var requestedOptics = false
    private val hasTouch: Boolean get() = surfacePressed || pressedPage != null || dragPage != null

    /** Touch-point halo shown on the bar itself: above the icons, below the selection capsule. */
    val touchGlow = Animatable(0f)
    var glowPoint by mutableStateOf(Offset.Unspecified)
        private set
    private var glowJob: Job? = null

    /** 0 → 1 → 0 pulse: the capsule grows 5% taller and 5% narrower, then recovers. */
    private val settlePulse = Animatable(0f)
    private var inertiaJob: Job? = null
    private var settlePulseSequence = -1
    private var pressedPage by mutableStateOf<Int?>(null)
    private var tapPage by mutableStateOf<Int?>(null)
    private var tapSequence = 0
    private var motionSequence = 0
    private var settleJob: Job? = null
    private var scaleJob: Job? = null
    private var opticsJob: Job? = null
    private var settleTarget: Int? = initialPage
    private var pointerTarget = initialPage.toFloat()
    private var approachingPointer = false
    private var followingPointer = false
    private var positionTarget = initialPage.toFloat()
    private var followAfterArrival = false
    private var positionMotionStartMs = 0L
    private var releaseJob: Job? = null
    var velocity by mutableFloatStateOf(0f)
        private set

    val renderedScale: Offset get() = if (effectsEnabled) indicatorMotionScale(scale.value, velocity) else Offset(1f, 1f)
    val fillAlpha: Float get() = BadgerNavIndicator.IDLE_FILL_ALPHA * (1f - opticalProgress.value)

    /**
     * Demagnification for the capsule's own glass lens (2026-12-04 user spec): while the capsule
     * is enlarged by the press scale it samples its backdrop at 95%, like a diverging lens.
     * Derived from the live scale rather than [opticalProgress], because plain travel also lights
     * the glass but is not the "enlarged state" the effect belongs to.
     */
    val contentShrink: Float
        get() {
            if (!effectsEnabled) return 0f
            val span = BadgerNavIndicator.PRESSED_SCALE - 1f
            if (span <= 0f) return 0f
            val enlargement = ((scale.value.x - 1f) / span).coerceIn(0f, 1f)
            return enlargement * BadgerNavIndicator.PRESSED_SAMPLE_SHRINK
        }

    fun bounds(size: Size, direction: LayoutDirection): RoundRect {
        val rendered = renderedScale
        // 到位形变（2026-12-04 用户要求）：到位时脉冲让胶囊高 +5%、宽 −5%，随后恢复；
        // 与按压/速度缩放复合相乘，脉冲为 0 时无影响。
        val pulse = settlePulse.value
        return indicatorBounds(
            size, position, direction,
            rendered.x * (1f - BadgerNavIndicator.INERTIA_WIDTH_SHRINK * pulse),
            rendered.y * (1f + BadgerNavIndicator.INERTIA_HEIGHT_GROWTH * pulse),
        )
    }

    /** Brighten a soft halo at [point] while the bar is held down. */
    fun glowAt(point: Offset) {
        surfacePressed = true
        barFeedback.press()
        animateOptics(true)
        glowPoint = point
        if (glowJob?.isActive == true && touchGlow.targetValue == 1f) return
        glowJob?.cancel()
        glowJob = scope.launch { touchGlow.animateTo(1f, tween(GLOW_IN_MS, easing = FastOutSlowInEasing)) }
    }

    fun moveGlow(point: Offset) {
        glowPoint = point
    }

    fun glowOff() {
        surfacePressed = false
        barFeedback.release()
        animateOptics(hasTouch || motionActive)
        if (!touchGlow.isRunning && touchGlow.value == 0f) return
        glowJob?.cancel()
        glowJob = scope.launch { touchGlow.animateTo(0f, tween(GLOW_OUT_MS, easing = FastOutSlowInEasing)) }
    }

    val deformation: IndicatorDeformation
        get() = when {
            dragPage != null -> IndicatorDeformation.Pressed
            pressedPage != null -> IndicatorDeformation.Pressed
            tapPage != null -> IndicatorDeformation.Tapped
            else -> IndicatorDeformation.Rest
        }
    val opticsActive: Boolean get() = opticalProgress.isRunning || opticalProgress.value > 0f

    /**
     * Masked content is enlarged while the capsule itself is enlarged/pressed, and only then.
     * Releasing starts the 239ms return-to-normal together with the position settle, so it is
     * finished when the capsule lands (matching the lens/outline fade timing).
     */
    val contentActive: Boolean get() = deformation == IndicatorDeformation.Pressed

    fun press(page: Int, selectedPage: Int, pointerPosition: Float) {
        releaseJob?.cancel()
        tapSequence++
        tapPage = null
        settleTarget = null
        stopSettlePulse()
        pressedPage = page
        pointerTarget = pointerPosition.coerceIn(0f, MainTab.entries.lastIndex.toFloat())
        animatePointerArrival()
        deformTo(deformation)
        Log.d(TAG, "Pointer down; page=$page; selected=$selectedPage; from=$position; absoluteTarget=$pointerTarget; smoothArrival=true; enlargeOnAnyTab=true; deformation=$deformation")
    }

    fun releasePress(page: Int, deferToClick: Boolean = false) {
        if (pressedPage == null) return
        pressedPage = null
        if (dragPage == null && tapPage == null) {
            deformTo(IndicatorDeformation.Rest)
            if (deferToClick) settleAfterClickDispatch(page) else settleTo(page)
        }
        Log.d(TAG, "Pointer released or cancelled; position=$position; deformation=$deformation; deferToClick=$deferToClick")
    }

    private fun settleAfterClickDispatch(page: Int) {
        val sequence = tapSequence
        releaseJob?.cancel()
        releaseJob = scope.launch {
            withFrameNanos { }
            if (sequence == tapSequence && !hasTouch && tapPage == null) {
                Log.d(TAG, "No click claimed release; settling to current page=$page")
                settleTo(page)
            }
        }
    }

    fun beginTap(page: Int): Int {
        releaseJob?.cancel()
        tapPage = page
        tapSequence++
        stopSettlePulse()
        animateScale(1f)
        animateTo(page)
        Log.d(TAG, "Tap transition; page=$page; glassWhileMovingOrTouched=true; durationMs=${BadgerMotion.DURATION_INDICATOR}")
        return tapSequence
    }

    fun finishTap(sequence: Int, page: Int) {
        if (sequence != tapSequence) {
            Log.d(TAG, "Ignored superseded tap transition")
            return
        }
        tapPage = null
        Log.d(TAG, "Tap transition finished; page=$page")
        settleTo(page)
    }

    fun dragTo(pointerPosition: Float) {
        if (dragPage == null) {
            Log.d(TAG, "Drag started; targetScale=$DRAG_INDICATOR_SCALE; smoothArrival=$approachingPointer")
            tapSequence++
            tapPage = null
            stopSettlePulse()
            if (!followingPointer) {
                motionSequence++
                settleJob?.cancel()
                approachingPointer = false
                finishMotion()
            }
            settleTarget = null
            deformTo(IndicatorDeformation.Pressed)
        }
        trackPointer(pointerPosition)
        dragPage = pointerTarget.roundToInt().coerceIn(MainTab.entries.indices)
    }

    fun trackPointer(pointerPosition: Float) {
        pointerTarget = pointerPosition.coerceIn(0f, MainTab.entries.lastIndex.toFloat())
        if (!approachingPointer) followPointer()
        if (dragPage != null) dragPage = pointerTarget.roundToInt().coerceIn(MainTab.entries.indices)
    }

    fun finishDrag(page: Int) {
        if (dragPage == null) return
        dragPage = null
        deformTo(IndicatorDeformation.Rest)
        settleTo(page)
        Log.d(TAG, "Drag finished or cancelled; shrinkOpticsAndPositionParallel=true; page=$page")
    }

    fun settleTo(page: Int) {
        if (dragPage != null || tapPage != null || pressedPage != null || settleTarget == page) return
        animateTo(page)
    }

    private fun deformTo(target: IndicatorDeformation) {
        // 2026-12-04 用户确认的选中框形变：按下放大 150%，松手单段 239ms 回到 100%。
        animateScale(if (target == IndicatorDeformation.Pressed) DRAG_INDICATOR_SCALE else 1f)
        animateOptics(target != IndicatorDeformation.Rest || hasTouch || motionActive)
    }

    private fun animateScale(target: Float) {
        if (!effectsEnabled) return
        scaleJob?.cancel()
        scaleJob = scope.launch {
            scale.animateTo(Offset(target, target),
                tween(BadgerMotion.DURATION_INDICATOR, easing = FastOutSlowInEasing))
            Log.d(TAG, "Scale settled; width=${scale.value.x}; height=${scale.value.y}; contentShrink=$contentShrink; pressedPage=$pressedPage; dragging=${dragPage != null}")
        }
    }

    private fun observeMotion() {
        motionActive = true
        animateOptics(true)
    }

    private fun finishMotion() {
        velocity = 0f
        motionActive = false
        animateOptics(hasTouch)
    }

    private fun animateOptics(active: Boolean, durationMs: Int = BadgerMotion.DURATION_INDICATOR_GLASS) {
        if (!effectsEnabled) return
        val target = if (active) 1f else 0f
        if (requestedOptics == active && (opticsJob?.isActive == true || opticalProgress.value == target)) return
        requestedOptics = active
        opticsJob?.cancel()
        opticsJob = scope.launch {
            Log.d(TAG, "Glass transition; active=$active; motion=$motionActive; touch=$hasTouch; durationMs=$durationMs")
            opticalProgress.animateTo(target, tween(durationMs, easing = FastOutSlowInEasing))
            Log.d(TAG, "Glass transition settled; opacity=${opticalProgress.value}; touch=$hasTouch; motion=$motionActive")
        }
    }

    private fun followPointer() {
        if (followingPointer || position == pointerTarget) return
        val sequence = ++motionSequence
        settleJob?.cancel()
        followingPointer = true
        settleJob = scope.launch {
            var previousFrame = withFrameNanos { it }
            Log.d(TAG, "Buffered follow started; responseMs=${BadgerNavIndicator.POINTER_BUFFER_MS}; from=$position; target=$pointerTarget")
            try {
                do {
                    withFrameNanos { frame ->
                        val elapsed = (frame - previousFrame) / NANOS_PER_SECOND
                        val previous = position
                        position = bufferedIndicatorPosition(previous, pointerTarget, elapsed)
                        velocity = if (elapsed > 0f) (position - previous) / elapsed else 0f
                        previousFrame = frame
                    }
                } while (position != pointerTarget)
            } finally {
                if (sequence == motionSequence) {
                    followingPointer = false
                    finishMotion()
                    Log.d(TAG, "Buffered follow finished; position=$position; velocity=0")
                }
            }
        }
        observeMotion()
    }

    private fun animatePointerArrival() {
        approachingPointer = true
        animatePosition(pointerTarget, followAfter = true)
    }

    private fun animateTo(page: Int) {
        settleTarget = page
        approachingPointer = false
        animatePosition(page.toFloat(), followAfter = false)
    }

    private fun animatePosition(target: Float, followAfter: Boolean) {
        followAfterArrival = followAfter
        if (!followingPointer && positionTarget == target && settleJob?.isActive == true) {
            // The shared timeline may have started as a pointer arrival (no pre-arrival fade),
            // so schedule the fade against the time that is actually left.
            val elapsedMs = (System.nanoTime() / NANOS_PER_MILLI - positionMotionStartMs).coerceAtLeast(0L)
            val remainingMs = (BadgerMotion.DURATION_INDICATOR - elapsedMs).coerceAtLeast(0L)
            if (!followAfter && !hasTouch) {
                schedulePreArrivalOpticsFade(motionSequence, remainingMs)
            }
            if (!followAfter && settlePulseSequence != motionSequence) {
                // The reused timeline may have started as a pointer arrival, so the pulse has to
                // catch up over whatever travel is left and still peak on arrival.
                startSettlePulseApproach(motionSequence, remainingMs.toInt().coerceIn(1, BadgerMotion.DURATION_INDICATOR))
            }
            Log.d(TAG, "Position target reused; target=$target; preserveTimeline=true")
            return
        }
        val sequence = ++motionSequence
        val from = position
        val startVelocity = velocity
        val easing = navPositionEasing(target - from, startVelocity)
        settleJob?.cancel()
        followingPointer = false
        positionTarget = target
        if (from == target) {
            approachingPointer = false
            finishMotion()
            return
        }
        positionMotionStartMs = System.nanoTime() / NANOS_PER_MILLI
        settleJob = scope.launch {
            var peakSpeed = abs(startVelocity)
            var completed = false
            Log.d(TAG, "Position motion; target=$target; from=$from; initialVelocity=$startVelocity; singleOwner=true")
            try {
                animate(from, target, initialVelocity = startVelocity,
                    animationSpec = tween(BadgerMotion.DURATION_INDICATOR, easing = easing)) { value, speed ->
                    position = value
                    velocity = speed
                    peakSpeed = maxOf(peakSpeed, abs(speed))
                }
                completed = true
            } finally {
                if (sequence == motionSequence) finishPositionMotion(target, peakSpeed, completed)
            }
        }
        // 2026-12-04 用户要求：光影描边在选中框到位前就完全消失。淡出排在位移最后一段，
        // 并留一帧余量，保证到位那一帧描边已经是 0；淡出前镜头保持全亮，衔接不跳变。
        if (!followAfterArrival && !hasTouch) {
            schedulePreArrivalOpticsFade(sequence, BadgerMotion.DURATION_INDICATOR.toLong())
        }
        // 2026-12-04 用户要求回弹只有一段：到位形变的第一段与位移同时运行，把“被速度压扁”
        // 的形状直接过渡到“更高更窄”，在到达那一帧正好到峰值，不在中间先恢复一次正常形状。
        if (!followAfterArrival) {
            startSettlePulseApproach(sequence, BadgerMotion.DURATION_INDICATOR)
        }
        observeMotion()
    }

    /**
     * Fade the lens/outline so it reaches zero [OPTICS_FADE_ARRIVAL_MARGIN_MS] before the shared
     * position timeline ends. A reused timeline can be shorter than one fade, so the duration
     * shrinks with the remaining time instead of spilling past arrival.
     */
    private fun schedulePreArrivalOpticsFade(sequence: Int, remainingMs: Long) {
        if (hasTouch) return
        val endMs = (remainingMs - OPTICS_FADE_ARRIVAL_MARGIN_MS).coerceAtLeast(MIN_OPTICS_FADE_MS)
        val fadeMs = minOf(BadgerMotion.DURATION_INDICATOR_GLASS.toLong(), endMs)
        val startMs = (endMs - fadeMs).coerceAtLeast(0L)
        scope.launch {
            delay(startMs)
            if (sequence == motionSequence && !hasTouch && !followingPointer) {
                Log.d(TAG, "Pre-arrival optics fade; startMs=$startMs; fadeMs=$fadeMs; marginMs=$OPTICS_FADE_ARRIVAL_MARGIN_MS")
                animateOptics(false, fadeMs.toInt())
            }
        }
    }

    private fun finishPositionMotion(target: Float, peakSpeed: Float, completed: Boolean) {
        approachingPointer = false
        finishMotion()
        if (!completed) return
        if (followAfterArrival && (pressedPage != null || dragPage != null)) followPointer()
        else if (!followAfterArrival) recoverSettlePulse()
        Log.d(TAG, "Position settled; target=$target; peakSlotsPerSecond=$peakSpeed; effects=$effectsEnabled; durationMs=${BadgerMotion.DURATION_INDICATOR}")
    }

    /**
     * First leg (2026-12-04 user spec): run from the current shape straight to the arrival peak
     * while the capsule is still travelling, so velocity squash → tall/narrow is one continuous
     * motion instead of settling to normal first. The leg ends exactly when the position lands.
     */
    private fun startSettlePulseApproach(sequence: Int, durationMs: Int) {
        if (!effectsEnabled) return
        settlePulseSequence = sequence
        inertiaJob?.cancel()
        inertiaJob = scope.launch {
            Log.d(TAG, "Arrival pulse approach; sequence=$sequence; durationMs=$durationMs; from=${settlePulse.value}")
            settlePulse.animateTo(1f, tween(durationMs, easing = FastOutSlowInEasing))
            Log.d(TAG, "Arrival pulse peak; height=+${BadgerNavIndicator.INERTIA_HEIGHT_GROWTH}; width=-${BadgerNavIndicator.INERTIA_WIDTH_SHRINK}")
        }
    }

    /** Second leg: after landing, recover from the tall/narrow peak to the idle shape. */
    private fun recoverSettlePulse() {
        if (!effectsEnabled) return
        inertiaJob?.cancel()
        inertiaJob = scope.launch {
            settlePulse.animateTo(0f, tween(BadgerMotion.DURATION_INDICATOR, easing = FastOutSlowInEasing))
            settlePulseSequence = -1
            Log.d(TAG, "Arrival pulse finished; height=+${BadgerNavIndicator.INERTIA_HEIGHT_GROWTH}; width=-${BadgerNavIndicator.INERTIA_WIDTH_SHRINK}")
        }
    }

    /** A new touch releases any in-flight arrival pulse smoothly instead of snapping the shape. */
    private fun stopSettlePulse() {
        settlePulseSequence = -1
        if (settlePulse.value == 0f && !settlePulse.isRunning) return
        inertiaJob?.cancel()
        inertiaJob = scope.launch {
            settlePulse.animateTo(0f, tween(BadgerMotion.DURATION_INDICATOR, easing = FastOutSlowInEasing))
        }
    }
}
