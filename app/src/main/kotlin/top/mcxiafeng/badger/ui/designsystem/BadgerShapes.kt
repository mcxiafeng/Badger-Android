package top.mcxiafeng.badger.ui.designsystem

import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip as nativeClip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Where the 45-degree point of a corner sits, as a fraction of the corner radius measured inward
 * from the rect corner. Used only by [nativeDialogClipGuard] as a conservative inset.
 */
internal const val G2_CORNER_MIDPOINT = 0.29289323f

/**
 * Continuous-corner exponent. `|x|^n + |y|^n = 1` describes the corner: n = 2 is a plain circle,
 * n = 4 is the iOS *app-icon* squircle. The previous 2-segment Bezier could not hold this shape —
 * it forced zero curvature at every segment end, so lowering its control point produced two humps
 * per corner (four corners = eight isolated bulges, which is why round buttons read as octagons).
 * A real superellipse has zero curvature at the tangent points and peaks once at the diagonal.
 *
 * n = 3 is chosen deliberately over 4: the bow grows quickly with the exponent (n=2.5 → 7.2% of
 * the radius, n=3 → 12.2%, n=4 → 18.9%). At n=4 a 36dp capsule corner bulges 6.8dp, which reads
 * as a blob rather than a corner; n=3 keeps it at 4.4dp, the strength iOS uses for controls.
 */
internal const val SQUIRCLE_EXPONENT = 3f

/** Cubic segments per corner. Eight keeps the curvature profile smooth to well under a pixel. */
private const val SQUIRCLE_SEGMENTS = 8

/** Dense sampling used to resample the curve evenly by arc length. */
private const val SQUIRCLE_DENSE_SAMPLES = 512

/**
 * Rounding at or above this share of the short side counts as an arc. Anything that is very close
 * to a capsule gets the true arc treatment, because a squircle there bulges far enough to escape
 * the shape it is supposed to sit inside — the 26dp colour slider track, inset by 0.5dp, sits at
 * 0.96 and was the case that exposed it. The lens shader's `radius >= min(halfSize) - 1` check
 * uses the same intent in pixel space, so the drawn path and the refraction edge agree.
 */
private const val ARC_RADIUS_RATIO = 0.95f

@Immutable
internal data class G2CornerCubic(val start: Offset, val control1: Offset, val control2: Offset, val end: Offset)

/**
 * The shared continuous corner, normalized to (0,0)..(1,1) with the curve running from (1,0) to
 * (0,1). Both ends are exactly tangent to the straight edges, so the corner joins a card's side
 * without a visible seam.
 */
internal object G2CornerGeometry {
    val segments: List<G2CornerCubic> = buildSquircle()

    private fun buildSquircle(): List<G2CornerCubic> {
        val exponent = SQUIRCLE_EXPONENT.toDouble()
        val dense = List(SQUIRCLE_DENSE_SAMPLES + 1) { index ->
            // Parametrization sweeps from (1,0) to (0,1) as t runs from pi/2 down to 0.
            val t = (1.0 - index.toDouble() / SQUIRCLE_DENSE_SAMPLES) * PI / 2.0
            val u = cos(t).coerceAtLeast(0.0).pow(2.0 / exponent)
            val v = sin(t).coerceAtLeast(0.0).pow(2.0 / exponent)
            Offset((1.0 - u).toFloat(), (1.0 - v).toFloat())
        }
        val accumulated = DoubleArray(dense.size)
        for (index in 1 until dense.size) {
            accumulated[index] = accumulated[index - 1] +
                (dense[index] - dense[index - 1]).getDistance().toDouble()
        }
        val total = accumulated.last().takeIf { it > 0.0 } ?: 1.0

        fun pointAtLength(length: Double): Offset {
            var low = 0
            var high = dense.lastIndex
            while (low + 1 < high) {
                val middle = (low + high) / 2
                if (accumulated[middle] < length) low = middle else high = middle
            }
            val span = accumulated[high] - accumulated[low]
            val fraction = if (span > 1e-12) ((length - accumulated[low]) / span).toFloat() else 0f
            return lerp(dense[low], dense[high], fraction)
        }

        val points = List(SQUIRCLE_SEGMENTS + 1) { index ->
            pointAtLength(total * index / SQUIRCLE_SEGMENTS)
        }
        // Take the tangent analytically from the superellipse rather than from neighbouring
        // samples. A central difference at the joint is contaminated by the resampling error and
        // points slightly off the curve, which used to push a segment's second handle to the far
        // side of the edge — an S-shaped hook whose curvature spike is what made corners read as
        // eight separate facets. For 1 - local = (u, v) with u^n + v^n = 1, the tangent is
        // (v^(n-1), -u^(n-1)) travelling from (1,0) toward (0,1).
        fun tangentAtPoint(point: Offset): Offset {
            val u = (1f - point.x).coerceAtLeast(0f).toDouble()
            val v = (1f - point.y).coerceAtLeast(0f).toDouble()
            val power = (SQUIRCLE_EXPONENT - 1f).toDouble()
            // Travelling from (1,0) toward (0,1), u increases while v decreases, so the tangent
            // is (-v^(n-1), +u^(n-1)). Flipping either sign sends the handle outside the shape and
            // puts an S-hook at the edge, which is what produced the visible faceting.
            val dx = -v.pow(power).toFloat()
            val dy = u.pow(power).toFloat()
            val length = sqrt(dx * dx + dy * dy)
            return if (length > 1e-6f) Offset(dx / length, dy / length) else Offset(-1f, 0f)
        }

        return List(SQUIRCLE_SEGMENTS) { index ->
            val start = points[index]
            val end = points[index + 1]
            val chord = (end - start).getDistance() / 3f
            G2CornerCubic(
                start = start,
                control1 = start + tangentAtPoint(start) * chord,
                control2 = end - tangentAtPoint(end) * chord,
                end = end,
            )
        }
    }
}

/** Content uses one design radius; controls can retain their own radius while sharing the G2 profile. */
internal object BadgerShapes {
    val Surface: Shape = G2RoundedCornerShape(CornerSize(BadgerRadius.surface))
    val Capsule: Shape = G2RoundedCornerShape(CornerSize(50))
    fun rounded(radius: Dp): Shape = if (radius == BadgerRadius.surface) Surface else G2RoundedCornerShape(CornerSize(radius))
    fun corners(topStart: Dp, topEnd: Dp, bottomEnd: Dp, bottomStart: Dp): Shape = G2RoundedCornerShape(
        CornerSize(topStart), CornerSize(topEnd), CornerSize(bottomEnd), CornerSize(bottomStart))
}

@Immutable
private data class G2RoundedCornerShape(
    private val topStart: CornerSize,
    private val topEnd: CornerSize = topStart,
    private val bottomEnd: CornerSize = topStart,
    private val bottomStart: CornerSize = topStart,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        fun radius(corner: CornerSize) = CornerRadius(corner.toPx(size, density).coerceAtLeast(0f))
        val rtl = layoutDirection == LayoutDirection.Rtl
        val bounds = RoundRect(0f, 0f, size.width, size.height,
            radius(if (rtl) topEnd else topStart), radius(if (rtl) topStart else topEnd),
            radius(if (rtl) bottomStart else bottomEnd), radius(if (rtl) bottomEnd else bottomStart))
        return Outline.Generic(Path().apply { addG2RoundRect(bounds) })
    }
}

/** Keep visual corner clipping independent of the rectangular accessibility/touch target. */
internal fun Modifier.continuousClip(shape: Shape): Modifier {
    if (shape !is G2RoundedCornerShape) return nativeClip(shape)
    return drawWithCache {
        val path = (shape.createOutline(size, layoutDirection, this) as Outline.Generic).path
        onDrawWithContent {
            val scope = this
            clipPath(path) { scope.drawContent() }
        }
    }
}

private enum class Corner { TopRight, BottomRight, BottomLeft, TopLeft }

/** Shared by content clipping, glass outlines, shadow outlines and the moving accent mask. */
internal fun Path.addG2RoundRect(bounds: RoundRect) {
    if (bounds.width <= 0f || bounds.height <= 0f) return
    fun radius(corner: CornerRadius) = CornerRadius(
        minOf(minOf(corner.x, corner.y), bounds.width / 2f, bounds.height / 2f).coerceAtLeast(0f))
    val topLeft = radius(bounds.topLeftCornerRadius)
    val topRight = radius(bounds.topRightCornerRadius)
    val bottomRight = radius(bounds.bottomRightCornerRadius)
    val bottomLeft = radius(bounds.bottomLeftCornerRadius)

    val shortSide = minOf(bounds.width, bounds.height)
    val circularLimit = shortSide / 2f
    val arcThreshold = circularLimit * ARC_RADIUS_RATIO
    fun isArc(corner: CornerRadius) =
        corner.x >= arcThreshold && corner.y >= arcThreshold

    // Circles, pills and the bottom bar must stay true arcs. A squircle profile would bow them
    // outward into the polygonal look the continuous corner was meant to fix in the first place.
    if (isArc(topLeft) && isArc(topRight) && isArc(bottomRight) && isArc(bottomLeft)) {
        addRoundRect(RoundRect(bounds.left, bounds.top, bounds.right, bounds.bottom,
            topLeft, topRight, bottomRight, bottomLeft))
        return
    }

    moveTo(bounds.left + topLeft.x, bounds.top)
    lineTo(bounds.right - topRight.x, bounds.top)
    addCorner(bounds, topRight, Corner.TopRight)
    lineTo(bounds.right, bounds.bottom - bottomRight.y)
    addCorner(bounds, bottomRight, Corner.BottomRight)
    lineTo(bounds.left + bottomLeft.x, bounds.bottom)
    addCorner(bounds, bottomLeft, Corner.BottomLeft)
    lineTo(bounds.left, bounds.top + topLeft.y)
    addCorner(bounds, topLeft, Corner.TopLeft)
    close()
}

private fun Path.addCorner(bounds: RoundRect, radius: CornerRadius, corner: Corner) {
    fun transform(point: Offset): Offset = when (corner) {
        Corner.TopRight -> Offset(bounds.right - point.x * radius.x, bounds.top + point.y * radius.y)
        Corner.BottomRight -> Offset(bounds.right - point.y * radius.x, bounds.bottom - point.x * radius.y)
        Corner.BottomLeft -> Offset(bounds.left + point.x * radius.x, bounds.bottom - point.y * radius.y)
        Corner.TopLeft -> Offset(bounds.left + point.y * radius.x, bounds.top + point.x * radius.y)
    }
    G2CornerGeometry.segments.forEach { segment ->
        val first = transform(segment.control1)
        val second = transform(segment.control2)
        val end = transform(segment.end)
        cubicTo(first.x, first.y, second.x, second.y, end.x, end.y)
    }
}
