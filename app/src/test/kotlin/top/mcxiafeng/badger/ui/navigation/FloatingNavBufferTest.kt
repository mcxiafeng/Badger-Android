package top.mcxiafeng.badger.ui.navigation

import android.app.Application
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.ui.FloatingTabIndicator
import top.mcxiafeng.badger.ui.indicatorBounds
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerNavIndicator
import top.mcxiafeng.badger.ui.designsystem.BadgerTouchFeedback
import kotlin.math.abs

private const val SETTLE_MS = BadgerMotion.DURATION_INDICATOR + BadgerMotion.DURATION_INDICATOR_GLASS + 64L

/** 释放后等待窗：条面 150ms 单段回收 + 指示器/页面 239ms 回位都要完成。 */
private const val BAR_RELEASE_MS = BadgerMotion.DURATION_INDICATOR + 64L

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FloatingNavBufferTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun pointerUpdatesAreBufferedAndReversalsStayBetweenTheVisiblePositionAndTarget() {
        val indicator = mountIndicator()
        compose.runOnIdle { indicator.dragTo(3f); assertThat(indicator.position).isEqualTo(0f) }
        compose.mainClock.advanceTimeBy(80)
        var previous = 0f
        compose.runOnIdle {
            previous = indicator.position
            assertThat(previous).isGreaterThan(0f)
            assertThat(previous).isLessThan(3f)
            indicator.dragTo(-1f)
            assertThat(indicator.position).isEqualTo(previous)
        }
        repeat(20) {
            compose.mainClock.advanceTimeByFrame()
            compose.runOnIdle {
                assertThat(indicator.position).isAtLeast(0f)
                assertThat(indicator.position).isAtMost(previous)
                previous = indicator.position
            }
        }
        compose.runOnIdle {
            assertThat(indicator.position).isEqualTo(0f)
            assertThat(indicator.velocity).isEqualTo(0f)
        }
    }

    @Test
    fun alternatingSmallPointerJitterIsAttenuatedWhileDragging() {
        val indicator = mountIndicator()
        compose.runOnIdle { indicator.dragTo(1f) }
        compose.mainClock.advanceTimeBy(320)
        compose.runOnIdle { assertThat(indicator.position).isEqualTo(1f) }
        repeat(12) { index ->
            compose.runOnIdle { indicator.dragTo(if (index % 2 == 0) 1.06f else 0.94f) }
            compose.mainClock.advanceTimeByFrame()
            compose.runOnIdle { assertThat(abs(indicator.position - 1f)).isLessThan(0.04f) }
        }
        compose.runOnIdle { indicator.dragTo(1f) }
        compose.mainClock.advanceTimeBy(320)
        compose.runOnIdle {
            assertThat(indicator.position).isEqualTo(1f)
            assertThat(indicator.velocity).isEqualTo(0f)
        }
    }

    @Test
    fun glassFinishesIn100msWhileShapeContinuesIts239msNonlinearTransition() {
        val indicator = mountIndicator()
        compose.runOnIdle { indicator.press(0, 0, 0f) }
        compose.mainClock.advanceTimeBy(80)
        compose.runOnIdle {
            assertThat(indicator.opticalProgress.value).isGreaterThan(0f)
            assertThat(indicator.opticalProgress.value).isLessThan(1f)
        }
        compose.mainClock.advanceTimeBy(48)
        compose.runOnIdle {
            assertThat(indicator.opticalProgress.value).isEqualTo(1f)
            // 放大段中途：值在 1.0 与 1.5 之间。
            assertThat(indicator.scale.value.x).isGreaterThan(1f)
            assertThat(indicator.scale.value.x).isLessThan(BadgerNavIndicator.PRESSED_SCALE)
        }
        compose.mainClock.advanceTimeBy(160)
        compose.runOnIdle {
            assertThat(indicator.scale.value)
                .isEqualTo(Offset(BadgerNavIndicator.PRESSED_SCALE, BadgerNavIndicator.PRESSED_SCALE))
            indicator.releasePress(0)
        }
        compose.mainClock.advanceTimeBy(48)
        compose.runOnIdle {
            val before = indicator.scale.value
            indicator.press(0, 0, 0f)
            assertThat(indicator.scale.value).isEqualTo(before)
        }
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        compose.runOnIdle {
            assertThat(indicator.scale.value)
                .isEqualTo(Offset(BadgerNavIndicator.PRESSED_SCALE, BadgerNavIndicator.PRESSED_SCALE))
            assertThat(indicator.opticalProgress.value).isEqualTo(1f)
            indicator.releasePress(0)
        }
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        assertIdle(indicator, 0f)
    }

    @Test
    fun releaseAndCancelReplaceBufferedFollowingWithThe239msSettle() {
        val indicator = mountIndicator()
        compose.runOnIdle { indicator.dragTo(2f) }
        compose.mainClock.advanceTimeBy(64)
        compose.runOnIdle {
            val beforeRelease = indicator.position
            assertThat(beforeRelease).isGreaterThan(0f)
            assertThat(beforeRelease).isLessThan(2f)
            indicator.finishDrag(2)
            assertThat(indicator.position).isEqualTo(beforeRelease)
        }
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        assertIdle(indicator, 2f)
        compose.runOnIdle { indicator.dragTo(0.5f) }
        compose.mainClock.advanceTimeBy(64)
        compose.runOnIdle { indicator.finishDrag(2) }
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        assertIdle(indicator, 2f)
    }

    @Test
    fun clickGlassFadesOutBeforeTheCapsuleLands() {
        val indicator = mountIndicator()
        var sequence = 0
        compose.runOnIdle { sequence = indicator.beginTap(3) }
        compose.mainClock.advanceTimeBy(112L)
        compose.runOnIdle {
            // 位移前段镜头已基本全亮，填充让位给玻璃（淡入 100ms 在帧边界收尾）。
            assertThat(indicator.opticalProgress.value).isAtLeast(0.99f)
            assertThat(indicator.fillAlpha).isAtMost(BadgerNavIndicator.IDLE_FILL_ALPHA * 0.01f)
            assertThat(indicator.position).isLessThan(3f)
            assertThat(indicator.scale.value).isEqualTo(Offset(1f, 1f))
        }
        // 淡出在位移最后 100ms 内提前启动，并留一帧余量；到位那一帧已是黑色静止遮罩。
        compose.mainClock.advanceTimeBy(BadgerMotion.DURATION_INDICATOR - 112L)
        compose.runOnIdle {
            assertThat(indicator.opticalProgress.value).isEqualTo(0f)
            assertThat(indicator.fillAlpha).isEqualTo(BadgerNavIndicator.IDLE_FILL_ALPHA)
            indicator.finishTap(sequence, 3)
        }
        // 帧对齐让位移的最后一帧落在 239ms 之后，补一帧再断言完全静止。
        compose.mainClock.advanceTimeBy(32L)
        assertIdle(indicator, 3f)
    }

    @Test
    fun arrivalPulseGrowsHeightAndShrinksWidthFivePercentThenRecovers() {
        val indicator = mountIndicator()
        var sequence = 0
        compose.runOnIdle { sequence = indicator.beginTap(3) }
        val track = Size(400f, 100f)
        val idle = indicatorBounds(track, 3f, LayoutDirection.Ltr)
        var narrowest = Float.MAX_VALUE
        var tallest = 0f
        // 位移 239ms + 到位两段各 239ms；50 帧覆盖全程且每帧都采样。
        repeat(50) { index ->
            compose.mainClock.advanceTimeBy(16)
            compose.runOnIdle {
                val bounds = indicator.bounds(track, LayoutDirection.Ltr)
                if (index == 15) {
                    // 到位附近应已经处于“更高更窄”的峰值，而不是先回到正常形状再变形。
                    assertThat(bounds.width / idle.width)
                        .isWithin(0.02f).of(1f - BadgerNavIndicator.INERTIA_WIDTH_SHRINK)
                    assertThat(bounds.height / idle.height)
                        .isWithin(0.02f).of(1f + BadgerNavIndicator.INERTIA_HEIGHT_GROWTH)
                }
                narrowest = minOf(narrowest, bounds.width / idle.width)
                tallest = maxOf(tallest, bounds.height / idle.height)
            }
        }
        compose.runOnIdle {
            assertThat(narrowest).isWithin(0.01f).of(1f - BadgerNavIndicator.INERTIA_WIDTH_SHRINK)
            assertThat(tallest).isWithin(0.01f).of(1f + BadgerNavIndicator.INERTIA_HEIGHT_GROWTH)
            indicator.finishTap(sequence, 3)
        }
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        compose.runOnIdle {
            val bounds = indicator.bounds(track, LayoutDirection.Ltr)
            assertThat(bounds.width).isWithin(0.01f).of(idle.width)
            assertThat(bounds.height).isWithin(0.01f).of(idle.height)
        }
        assertIdle(indicator, 3f)
    }

    @Test
    fun maskedContentStaysEnlargedWhilePressedEvenAfterTheFrameStops() {
        val indicator = mountIndicator()
        compose.runOnIdle { indicator.press(0, 0, 0f) }
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle {
            // Pressing the already-centered tab: the capsule stops but stays enlarged/pressed.
            assertThat(indicator.position).isEqualTo(0f)
            assertThat(indicator.contentActive).isTrue()
            indicator.releasePress(0)
        }
        compose.runOnIdle { assertThat(indicator.contentActive).isFalse() }
    }

    @Test
    fun holdingAnotherTabEnlargesAndReleaseKeepsSelectionAndIndependentTiming() {
        val indicator = mountIndicator(withNavigation = true)
        val target = compose.onNodeWithText(MainTab.MY_PAGE.label)
        target.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        compose.runOnIdle {
            assertThat(indicator.dragPage).isNull()
            assertThat(indicator.position).isEqualTo(3f)
            assertThat(indicator.renderedScale)
                .isEqualTo(Offset(BadgerNavIndicator.PRESSED_SCALE, BadgerNavIndicator.PRESSED_SCALE))
            assertThat(indicator.barFeedback.scale.value).isWithin(0.001f).of(BadgerTouchFeedback.NAV_PRESSED_SCALE)
            assertThat(indicator.opticalProgress.value).isEqualTo(1f)
        }
        target.performTouchInput { up() }
        compose.mainClock.advanceTimeBy(80)
        compose.runOnIdle {
            // 松手单段回缩：选中框从 150% 向 100% 收缩（底栏自身的放大另有 barFeedback）。
            assertThat(indicator.scale.value.x).isLessThan(BadgerNavIndicator.PRESSED_SCALE)
            assertThat(indicator.scale.value.x).isGreaterThan(1f)
            assertThat(indicator.fillAlpha / BadgerNavIndicator.IDLE_FILL_ALPHA).isWithin(0.001f).of(1f - indicator.opticalProgress.value)
        }
        // 底栏松手两段在动画内部连续衔接，测试时钟停不到谷底帧；逐帧采样最小值断言谷底。
        var barMinimum = Float.MAX_VALUE
        repeat(15) {
            compose.mainClock.advanceTimeBy(40)
            compose.runOnIdle { barMinimum = minOf(barMinimum, indicator.barFeedback.scale.value) }
        }
        compose.runOnIdle { assertThat(barMinimum).isAtMost(BadgerTouchFeedback.NAV_RELEASE_MIN_SCALE + 0.05f) }
        compose.mainClock.advanceTimeBy(BAR_RELEASE_MS)
        target.assertIsSelected()
        assertIdle(indicator, 3f)
        compose.runOnIdle { assertThat(indicator.barFeedback.scale.value).isEqualTo(1f) }
    }

    @Test
    fun barSurfacePressActivatesGlassAndWholeBarGrowsWithoutMovingSelection() {
        val indicator = mountIndicator()
        compose.runOnIdle { indicator.glowAt(Offset(50f, 20f)) }
        compose.mainClock.advanceTimeBy(128)
        compose.runOnIdle {
            assertThat(indicator.opticalProgress.value).isEqualTo(1f)
            assertThat(indicator.position).isEqualTo(0f)
            assertThat(indicator.touchGlow.value).isGreaterThan(0f)
        }
        compose.mainClock.advanceTimeBy(BadgerMotion.DURATION_TOUCH_FEEDBACK + 48L)
        compose.runOnIdle {
            assertThat(indicator.barFeedback.scale.value).isWithin(0.01f).of(BadgerTouchFeedback.NAV_PRESSED_SCALE)
            indicator.glowOff()
        }
        // 底栏松手两段：谷底 95% → 回弹 100%，各 239ms；触点光晕 240ms 淡出。
        compose.mainClock.advanceTimeBy(BadgerMotion.DURATION_TOUCH_FEEDBACK + 48L)
        compose.runOnIdle {
            assertThat(indicator.barFeedback.scale.value).isWithin(0.01f).of(BadgerTouchFeedback.NAV_RELEASE_MIN_SCALE)
        }
        compose.mainClock.advanceTimeBy(BadgerMotion.DURATION_TOUCH_FEEDBACK + 64L)
        compose.runOnIdle { assertThat(indicator.barFeedback.scale.value).isEqualTo(1f) }
        assertIdle(indicator, 0f)
    }

    private fun mountIndicator(withNavigation: Boolean = false): FloatingTabIndicator {
        lateinit var indicator: FloatingTabIndicator
        compose.setContent {
            val scope = rememberCoroutineScope()
            indicator = remember { FloatingTabIndicator(0, scope) }
            if (withNavigation) NavigationFixture(indicator)
        }
        compose.mainClock.autoAdvance = false
        return indicator
    }

    private fun assertIdle(indicator: FloatingTabIndicator, position: Float) = compose.runOnIdle {
        assertThat(indicator.position).isEqualTo(position)
        assertThat(indicator.dragPage).isNull()
        assertThat(indicator.velocity).isEqualTo(0f)
        assertThat(indicator.renderedScale).isEqualTo(Offset(1f, 1f))
        assertThat(indicator.opticsActive).isFalse()
        assertThat(indicator.fillAlpha).isEqualTo(BadgerNavIndicator.IDLE_FILL_ALPHA)
    }
}
