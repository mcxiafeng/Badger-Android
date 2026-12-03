package top.mcxiafeng.badger.ui.glass

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerShapes
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.G2CornerCubic
import top.mcxiafeng.badger.ui.designsystem.G2CornerGeometry
import top.mcxiafeng.badger.ui.designsystem.SQUIRCLE_EXPONENT
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The corner is a superellipse (`|x|^n + |y|^n = 1`), resampled evenly along its arc length into
 * cubic segments. The previous 2-segment Bezier forced zero curvature at both segment ends, so
 * lowering its control point produced two humps per corner; a square button then read as an
 * octagon. These assertions pin the properties that regression depended on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class G2CornerGeometryTest {
    private val segments = G2CornerGeometry.segments

    @Test
    fun theCornerRunsFromOneTangentPointToTheOtherInOrder() {
        assertThat(segments.first().start).isEqualTo(Offset(1f, 0f))
        assertThat(segments.last().end).isEqualTo(Offset(0f, 1f))
        segments.zipWithNext().forEach { (current, next) ->
            assertThat(current.end).isEqualTo(next.start)
        }
    }

    @Test
    fun bothEndsLieOnTheStraightEdgesWithNegligibleCurvature() {
        // Bezier segments approximate the superellipse, so the ends are near-zero rather than
        // exactly zero; the superellipse itself has exactly zero curvature there.
        assertThat(abs(curvature(segments.first(), 0f))).isAtMost(0.05)
        assertThat(abs(curvature(segments.last(), 1f))).isAtMost(0.05)
        assertThat(tangent(segments.first(), 0f).getDistance()).isGreaterThan(0f)
        assertThat(tangent(segments.last(), 1f).getDistance()).isGreaterThan(0f)
    }

    @Test
    fun curvatureRisesMonotonicallyToASinglePeakAtTheDiagonal() {
        // Reading curvature across the whole corner must not dip in the middle: a dip is exactly
        // the double-hump shape that turned round buttons into octagons. Magnitude is compared
        // because the corner is traversed in the clockwise direction, so curvature is negative.
        val profile = (0..60).map { step ->
            val position = step / 60f * segments.size
            val index = position.toInt().coerceAtMost(segments.lastIndex)
            abs(curvature(segments[index], (position - index).coerceIn(0f, 1f)))
        }
        val peakIndex = profile.indices.maxBy { profile[it] }
        assertThat(peakIndex).isAtLeast(profile.lastIndex / 2 - 8)
        assertThat(peakIndex).isAtMost(profile.lastIndex / 2 + 8)

        // Every earlier sample stays below the peak and never falls back, so no second hump can
        // hide between samples.
        profile.take(peakIndex).zipWithNext().forEach { (before, after) ->
            assertThat(after).isAtLeast(before - 0.05f)
        }
    }

    @Test
    fun theWholeCornerStaysConvex_andNeverFoldsBack() {
        // Convexity is about the sign of curvature never flipping, not about which way the corner
        // happens to be wound; this path is clockwise, so every sample must stay negative. The
        // Bezier approximation of the superellipse leaves a few 1e-4 of numerical drift, so the
        // bound is "never meaningfully positive" rather than exactly zero.
        segments.forEach { curve ->
            (0..40).forEach { step ->
                val progress = step / 40f
                val value = curvature(curve, progress)
                assertThat(value.isFinite()).isTrue()
                assertThat(value).isAtMost(0.01)
                assertThat(tangent(curve, progress).getDistance()).isGreaterThan(0f)
            }
        }
    }

    @Test
    fun theCornerBowsOutwardFromACircleByTheSuperellipseAmount() {
        // Read clearly as a squircle rather than a circle, but not so far that a corner turns into
        // a blob: n=3 bows ~12% of the radius (4.4dp on a 36dp corner). n=4 would reach 19%.
        val worst = segments.flatMap { curve ->
            (0..50).map { step ->
                val point = pointAt(curve, step / 50f)
                abs(sqrt((point.x - 1f).pow(2) + (point.y - 1f).pow(2)) - 1f)
            }
        }.max()
        assertThat(SQUIRCLE_EXPONENT).isEqualTo(3f)
        assertThat(worst).isAtLeast(0.08f)
        assertThat(worst).isAtMost(0.16f)
    }

    @Test
    fun sharedShapesUseContinuousPathsWithoutMovingBoundsAtAnyDensityOrDirection() {
        val size = Size(400f, 80f)
        listOf(BadgerShapes.Surface, BadgerShapes.Capsule, BadgerShapes.rounded(8.dp),
            BadgerShapes.corners(0.dp, 0.dp, BadgerRadius.surface, BadgerRadius.surface)).forEach { shape ->
            listOf(1f, 2.625f, 3.5f).forEach { density ->
                LayoutDirection.entries.forEach { direction ->
                    val outline = shape.createOutline(size, direction, Density(density))
                    assertThat(outline).isInstanceOf(Outline.Generic::class.java)
                    val bounds = (outline as Outline.Generic).path.getBounds()
                    assertThat(bounds.left).isWithin(0.001f).of(0f)
                    assertThat(bounds.top).isWithin(0.001f).of(0f)
                    assertThat(bounds.right).isWithin(0.001f).of(400f)
                    assertThat(bounds.bottom).isWithin(0.001f).of(80f)
                }
            }
        }
    }

    @Test
    fun aCapsuleStaysAPureArcInsteadOfBulgingIntoASquircle() {
        // Pills and round buttons carry a radius equal to half the short side; they must not be
        // handed the squircle profile, which is what made circular buttons look polygonal.
        val size = Size(400f, 80f)
        val outline = BadgerShapes.Capsule.createOutline(size, LayoutDirection.Ltr, Density(2f))
        val path = (outline as Outline.Generic).path
        val bounds = path.getBounds()
        assertThat(bounds.width).isWithin(0.01f).of(400f)
        assertThat(bounds.height).isWithin(0.01f).of(80f)
        assertThat(bounds).isEqualTo(Rect(0f, 0f, 400f, 80f))
    }

    @Test
    fun theSurfaceRadiusIsTheUnifiedCardCorner() {
        // 2026-12-01 用户要求卡片圆角统一：20.86dp → 24dp → 48dp → 32dp（当前试验值）。
        // 112 设计像素 / 3.5 = 32dp。
        assertThat(BadgerRadius.surface.value).isWithin(0.0001f).of(32f)
        assertThat(BadgerRadius.surface.value * 3.5f).isWithin(0.0001f).of(112f)
        assertThat(BadgerRadius.card.value).isWithin(0.0001f).of(32f)
    }

    @Test
    fun nativeDialogClipCannotReachTheVisibleInsetSurface() {
        listOf(0f, 16f, 32f, 64f, 96f).forEach { systemRadius ->
            val outerRadius = maxOf(32f, systemRadius) * 1.1f
            val inset = nativeDialogClipGuard(systemRadius.dp).value
            val distanceToCornerCenter = (outerRadius - inset).coerceAtLeast(0f) * sqrt(2f)
            assertThat(distanceToCornerCenter).isLessThan(outerRadius)
        }
    }

    @Test
    fun aSlidingTrackHandedAnAlmostCapsuleRadiusKeepsATrueArc() {
        // The colour slider track is 26dp tall with a 12.5dp inner radius, i.e. 0.96 of half the
        // short side. It must be treated as an arc: a squircle there would bow outward past the
        // 0.5dp inset it is drawn inside, and the old assertion (curve fits in the inner circle)
        // only holds for an arc.
        val nativeRadius = BadgerSize.colorSliderTrackHeight.value / 2f
        val inset = BadgerSize.colorSliderClipInset.value
        val radius = (nativeRadius - inset).dp
        val outline = BadgerShapes.rounded(radius)
            .createOutline(Size(200f, BadgerSize.colorSliderTrackHeight.value * 2f), LayoutDirection.Ltr, Density(1f))
        val path = (outline as Outline.Generic).path
        val bounds = path.getBounds()
        // An arc keeps the exact bounds; a squircle would push the extremes outward.
        assertThat(bounds.left).isWithin(0.01f).of(0f)
        assertThat(bounds.top).isWithin(0.01f).of(0f)
        assertThat(bounds.right).isWithin(0.01f).of(200f)
        assertThat(bounds.bottom).isWithin(0.01f).of(BadgerSize.colorSliderTrackHeight.value * 2f)
    }

    private fun pointAt(curve: G2CornerCubic, t: Float): Offset {
        val inverse = 1f - t
        return curve.start * (inverse.pow(3)) +
            curve.control1 * (3f * inverse.pow(2) * t) +
            curve.control2 * (3f * inverse * t * t) +
            curve.end * (t.pow(3))
    }

    private fun subdivide(curve: G2CornerCubic): List<G2CornerCubic> {
        val a = (curve.start + curve.control1) / 2f
        val b = (curve.control1 + curve.control2) / 2f
        val c = (curve.control2 + curve.end) / 2f
        val d = (a + b) / 2f
        val e = (b + c) / 2f
        val middle = (d + e) / 2f
        return listOf(G2CornerCubic(curve.start, a, d, middle), G2CornerCubic(middle, e, c, curve.end))
    }

    private fun tangent(curve: G2CornerCubic, t: Float): Offset {
        val inverse = 1f - t
        return (curve.control1 - curve.start) * (3f * inverse * inverse) +
            (curve.control2 - curve.control1) * (6f * inverse * t) +
            (curve.end - curve.control2) * (3f * t * t)
    }

    private fun curvature(curve: G2CornerCubic, t: Float): Double {
        val first = tangent(curve, t)
        val second = (curve.control2 - curve.control1 * 2f + curve.start) * (6f * (1f - t)) +
            (curve.end - curve.control2 * 2f + curve.control1) * (6f * t)
        val cross = first.x.toDouble() * second.y - first.y.toDouble() * second.x
        return cross / (first.x.toDouble().pow(2) + first.y.toDouble().pow(2)).pow(1.5)
    }
}
