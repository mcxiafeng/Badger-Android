package top.mcxiafeng.badger.ui.glass

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.junit4.createComposeRule
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerTouchFeedback

/**
 * 按压反馈（2026-12-02 从 PersonPage-improve 回迁）：按下放大到 PRESSED_SCALE，松手先收缩到
 * RELEASE_MIN_SCALE（谷底）再回弹 1.0，每段 239ms。测试按三段时序断言。
 */
private const val PRESS_SETTLE_MS = BadgerMotion.DURATION_TOUCH_FEEDBACK + 48L
private const val RELEASE_TROUGH_MS = BadgerMotion.DURATION_TOUCH_FEEDBACK + 48L
private const val RELEASE_SETTLE_MS = BadgerMotion.DURATION_TOUCH_FEEDBACK + 64L

/** 松手两段各 239ms；逐帧步长与步数覆盖全程且每帧都可采样到谷底附近。 */
private const val RELEASE_FRAME_MS = 40L
private const val RELEASE_FRAME_STEPS = 15

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class GlassTouchFeedbackTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun pressGrowsToPressedScaleInOneSegment() {
        val feedback = mountFeedback()
        compose.runOnIdle { feedback.press() }
        compose.mainClock.advanceTimeBy(75)
        compose.runOnIdle {
            assertThat(feedback.scale.value).isGreaterThan(1f)
            assertThat(feedback.scale.value).isLessThan(BadgerTouchFeedback.PRESSED_SCALE)
        }
        compose.mainClock.advanceTimeBy(PRESS_SETTLE_MS)
        compose.runOnIdle {
            assertThat(feedback.scale.value).isWithin(0.001f).of(BadgerTouchFeedback.PRESSED_SCALE)
            feedback.release()
        }
        assertTwoLegRelease(feedback, from = BadgerTouchFeedback.PRESSED_SCALE)
    }

    @Test
    fun barPressGrowsToNavScaleAndReleasesThroughTheNavTrough() {
        val feedback = mountFeedback(
            BadgerTouchFeedback.NAV_PRESSED_SCALE,
            BadgerTouchFeedback.NAV_RELEASE_MIN_SCALE,
        )
        compose.runOnIdle { feedback.press() }
        compose.mainClock.advanceTimeBy(PRESS_SETTLE_MS)
        compose.runOnIdle {
            assertThat(feedback.scale.value).isWithin(0.001f).of(BadgerTouchFeedback.NAV_PRESSED_SCALE)
            feedback.release()
        }
        val minimum = trackReleaseMinimum(feedback)
        compose.runOnIdle {
            // 松手两段穿越谷底：采样到的最小值应落到 NAV 谷底附近，且回弹后回到 1.0。
            assertThat(minimum).isAtMost(BadgerTouchFeedback.NAV_RELEASE_MIN_SCALE + 0.05f)
            assertThat(feedback.scale.value).isWithin(0.001f).of(1f)
            assertThat(feedback.scale.isRunning).isFalse()
        }
    }

    @Test
    fun rapidRepressCancelsTheOldRecoveryWithoutSnappingOrLeavingStaleScale() {
        val feedback = mountFeedback()
        compose.runOnIdle { feedback.press() }
        compose.mainClock.advanceTimeBy(48)
        compose.runOnIdle {
            feedback.release()
        }
        compose.mainClock.advanceTimeBy(80)
        compose.runOnIdle {
            val current = feedback.scale.value
            feedback.press()
            assertThat(feedback.scale.value).isEqualTo(current)
        }
        compose.mainClock.advanceTimeBy(PRESS_SETTLE_MS)
        compose.runOnIdle {
            assertThat(feedback.scale.value).isWithin(0.001f).of(BadgerTouchFeedback.PRESSED_SCALE)
            feedback.release()
        }
        compose.mainClock.advanceTimeBy(RELEASE_TROUGH_MS + RELEASE_SETTLE_MS)
        compose.runOnIdle { assertThat(feedback.scale.value).isEqualTo(1f) }
    }

    @Test
    fun shortTapStillPassesThroughTheTroughOnRelease() {
        val feedback = mountFeedback()
        compose.runOnIdle { feedback.press() }
        compose.mainClock.advanceTimeBy(32)
        compose.runOnIdle { feedback.release() }
        val minimum = trackReleaseMinimum(feedback)
        compose.runOnIdle {
            // 松手总是先收缩再回弹，即使按压段被打断。
            assertThat(minimum).isAtMost(BadgerTouchFeedback.RELEASE_MIN_SCALE + 0.05f)
            assertThat(feedback.scale.value).isWithin(0.001f).of(1f)
            assertThat(feedback.scale.isRunning).isFalse()
        }
    }

    @Test
    fun compoundItemOwnsTheScaleInsteadOfMultiplyingItsChildButtonScale() {
        var clicks = 0
        compose.setContent {
            MiuixTheme {
                CompositionLocalProvider(LocalGlassStyle provides GlassStyle(enabled = true)) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(200.dp, 80.dp).itemPressFeedback(true, 12.dp).testTag("itemOwner"),
                            contentAlignment = Alignment.Center) {
                            ItemPressFeedbackScope(true) {
                                IconButton(onClick = { clicks++ }, modifier = Modifier.testTag("itemChild")) { Text("操作") }
                            }
                        }
                    }
                }
            }
        }
        val item = compose.onNodeWithTag("itemOwner")
        val child = compose.onNodeWithTag("itemChild")
        val originalItem = item.fetchSemanticsNode().boundsInRoot
        val originalChild = child.fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        child.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(PRESS_SETTLE_MS)
        compose.runOnIdle {
            // 整项拥有缩放：child 位于 item 的放大层内，随层放大但不二次缩放。
            assertThat(item.fetchSemanticsNode().boundsInRoot.width / originalItem.width)
                .isWithin(0.01f).of(BadgerTouchFeedback.PRESSED_SCALE)
            assertThat(child.fetchSemanticsNode().boundsInRoot.width / originalChild.width)
                .isWithin(0.01f).of(BadgerTouchFeedback.PRESSED_SCALE)
        }
        child.performTouchInput { cancel() }
        compose.mainClock.advanceTimeBy(RELEASE_TROUGH_MS + RELEASE_SETTLE_MS)
        compose.runOnIdle {
            assertThat(clicks).isEqualTo(0)
            assertThat(item.fetchSemanticsNode().boundsInRoot).isEqualTo(originalItem)
        }
    }

    /**
     * 松手两段：谷底段只降不升，回弹段回到 1.0。两段在动画内部连续衔接，测试时钟无法
     * 停在谷底帧，因此用全程采样的最小值断言谷底存在。
     */
    private fun assertTwoLegRelease(feedback: TouchScaleFeedback, from: Float) {
        compose.mainClock.advanceTimeBy(120)
        compose.runOnIdle {
            assertThat(feedback.scale.value).isLessThan(from)
            assertThat(feedback.scale.value).isGreaterThan(BadgerTouchFeedback.RELEASE_MIN_SCALE)
        }
        val minimum = trackReleaseMinimum(feedback)
        compose.runOnIdle {
            assertThat(minimum).isAtMost(BadgerTouchFeedback.RELEASE_MIN_SCALE + 0.05f)
            assertThat(feedback.scale.value).isWithin(0.001f).of(1f)
            assertThat(feedback.scale.isRunning).isFalse()
        }
    }

    /** 逐帧推进到松手动画完全结束，返回途中的最小缩放值。 */
    private fun trackReleaseMinimum(feedback: TouchScaleFeedback): Float {
        var minimum = Float.MAX_VALUE
        repeat(RELEASE_FRAME_STEPS) {
            compose.mainClock.advanceTimeBy(RELEASE_FRAME_MS)
            compose.runOnIdle { minimum = minOf(minimum, feedback.scale.value) }
        }
        return minimum
    }

    private fun mountFeedback(
        pressedScale: Float = BadgerTouchFeedback.PRESSED_SCALE,
        releaseMinScale: Float = BadgerTouchFeedback.RELEASE_MIN_SCALE,
    ): TouchScaleFeedback {
        lateinit var feedback: TouchScaleFeedback
        compose.setContent {
            val scope = rememberCoroutineScope()
            feedback = remember(scope) { TouchScaleFeedback(scope, pressedScale, releaseMinScale) }
        }
        compose.mainClock.autoAdvance = false
        return feedback
    }
}
