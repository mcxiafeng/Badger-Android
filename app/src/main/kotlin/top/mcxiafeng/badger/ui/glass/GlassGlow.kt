package top.mcxiafeng.badger.ui.glass

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.ui.designsystem.addG2RoundRect
import kotlin.math.roundToInt

/**
 * Inner outline for every glass pane (2026-12-01, replacing the removed rim and edge glow).
 *
 * The brief: light passes through the glass, so the top and bottom edges both catch white light,
 * the source is fixed at 0 degrees, the colour is always white, and no darkening is mixed in.
 * Only the direction varies, which a vertical gradient expresses directly.
 *
 * Additive blending is what makes it read as light rather than paint: [BlendMode.Plus] lifts the
 * receiving pixel toward white instead of interpolating to it, so the line stays visible in the
 * light theme too — the stroke sits inside the pane, against the pane's own tint rather than the
 * near-white page behind it.
 *
 * A pure white source under Lighten, Screen or ColorDodge resolves to the same
 * `lerp(pixel, white, alpha)` as plain SrcOver, and Lighten additionally forces an off-screen
 * layer below API 29, so those modes would cost more and look identical.
 */
/**
 * Width of the outline's crisp core. Restored to 1dp (2026-12-03): the notch hunt settled on
 * the sampling scale (0.25 → 0.5, see GlassOptics.SAMPLE_SCALE) as the notch's source — the
 * hairline stroke itself was innocent. The layered-strokes "blur" was retired separately
 * (GlassOutlineBlurRadius = 0: a Stroke holds a hard inner edge, so stacked strokes do not
 * blur); the hairline draws as one clean pass.
 */
internal val GlassOutlineWidth = 1.dp

/** The stroke is drawn inside the clip, so only its inner half survives the outline pass. */
private const val STROKE_TO_VISIBLE_WIDTH = 2f

/**
 * Vertical gradient stops for the directional part of the outline. The light source is fixed at
 * 0 degrees, so the top and bottom edges catch it and the vertical middle does not.
 */
private const val GLASS_OUTLINE_EDGE_ALPHA = 0.34f

/**
 * Floor of the vertical gradient (2026-12-03, third pass): the midpoint's history — 0.09 read
 * as a cut at the capsule ends, 0.19 closed the capsule but on round buttons the quiet sides
 * still read like bites. Raised to 0.26: the top/bottom arcs stay clearly brighter (1.3x) but
 * the side arcs hold enough light that the pane reads as lit all around, dimmer left and right,
 * never "missing".
 */
internal const val GLASS_OUTLINE_MID_ALPHA = 0.26f

/**
 * The vertical gradient only makes sense while the pane is clearly wider than it is tall, like the
 * bottom bar, a grouped toolbar or a dialog. On a square-ish pane such as a round icon button the
 * "top" and "bottom" are just two small arcs, and both side vertices — 3 o'clock and 9 o'clock —
 * sit at the gradient midpoint. Two dim arcs at 90 and 270 degrees is exactly what reads as a
 * bite taken out of each side, so those shapes get a flat outline at the edge value instead.
 *
 * 1.4 means a pane is "wide" when its width is at least 1.4x its height; a capsule-shaped pill
 * qualifies, a circle does not.
 */
private const val DIRECTIONAL_ASPECT_RATIO = 1.4f

/**
 * Width of the soft edge light that rides inside the pane's edges, beneath the hairline — now
 * restored to 3dp (2026-12-03): the notch was the sampling scale, not the band, so the band
 * is back. Kept at 3dp since the 4dp version read as a visible stroke outline on round buttons.
 */
internal val GlassEdgeLightWidth = 3.dp

/**
 * Gaussian blur radius for the outline pass. Currently DISABLED (zero):
 *
 * The layered-strokes approach turned out not to blur at all. A Stroke has uniform alpha across
 * its width, so stacking wider and fainter strokes yields a stack of hard inner edges, not a
 * falloff — the last pass's inner edge was a crisp line wider than any real blur. See
 * [withOutlineBlur]. Set back to a real blur mechanism before raising this again.
 */
internal val GlassOutlineBlurRadius = 0.dp

/**
 * Stroke count in the layered Gaussian: the core plus this many widening falloff strokes. More
 * is smoother; three extra passes already hold the falloff, and each is one cheap draw call.
 */
private const val GLASS_OUTLINE_BLUR_STROKES = 4

/**
 * Clearance the floating bar reserves around its capsule: the outline's drawn width plus the
 * blur halo, so the reservation follows the visible extent of the pass.
 */
internal val GlassGlowOutset = GlassOutlineWidth / 2 + GlassOutlineBlurRadius

/**
 * Peak alpha of the edge-light band at the outline, fading to nothing where the band ends.
 * Additive like the hairline, so it brightens rather than paints.
 */
private const val GLASS_EDGE_LIGHT_ALPHA = 0.12f

private const val OPAQUE_ALPHA = 255

/**
 * Paint the pane's inner outline. Call inside the panel clip so the outer half of the stroke is
 * trimmed away and only the hairline on the glass side remains.
 *
 * [edges] selects which sides carry the light. A sheet docked to a screen edge — like the QR
 * panel's flat side — passes only its rounded sides, so no glow rides along the screen edge.
 * The whole pass — edge-light band first, hairline on top — draws through [withOutlineBlur], so
 * the result is a glow rather than a stroked shape: no edge of either layer keeps a hard
 * silhouette.
 */
internal fun DrawScope.drawGlassOutline(path: Path, panel: RoundRect, edges: Set<OutlineEdge> = OutlineEdge.entries.toSet()) {
    if (edges.isEmpty()) return
    withOutlineBlur { weight, spread ->
        drawGlassEdgeLight(panel, edges, weight, spread)
        // 2026-12-03: every pane now carries the bottom bar's directional light — top and bottom
        // strong, left and right quiet — including round ones. The vertical gradient spans the
        // pane's own height, so on a round button the 12/6 o'clock arcs stay bright and the 3/9
        // o'clock side vertices sit near the quiet midpoint, matching the bar's look.
        val brush = Brush.verticalGradient(
            colorStops = arrayOf(
                0f to Color.White.copy(alpha = if (OutlineEdge.Top in edges) GLASS_OUTLINE_EDGE_ALPHA * weight else 0f),
                0.5f to Color.White.copy(alpha = GLASS_OUTLINE_MID_ALPHA * weight),
                1f to Color.White.copy(alpha = if (OutlineEdge.Bottom in edges) GLASS_OUTLINE_EDGE_ALPHA * weight else 0f),
            ),
            startY = panel.top,
            endY = panel.bottom,
        )
        drawPath(
            path = path,
            brush = brush,
            // Each pass widens by the blur step, so the stack of faint wide strokes builds the
            // Gaussian falloff around the one crisp core stroke.
            style = Stroke(width = (GlassOutlineWidth.toPx() + spread) * STROKE_TO_VISIBLE_WIDTH),
            blendMode = BlendMode.Plus,
        )
    }
}

/**
 * Run the outline pass as a Gaussian-blurred glow.
 *
 * The RenderNode route needs raw-native drawing calls to record into (routing Compose draws back
 * through this scope recurses infinitely and overflows the stack), so the blur is done the
 * layer-free way instead: several additive strokes of increasing width with Gaussian-weighted
 * alphas. A stack of broad, faint strokes around a bright core reproduces the same falloff a
 * real Gaussian blur of one stroke would produce, without any offscreen layer.
 *
 * [GLASS_OUTLINE_BLUR_STROKES] entries, widths stepped by [GlassOutlineBlurRadius], weights from
 * the normalized Gaussian sampled at each stroke's centre.
 */
private inline fun DrawScope.withOutlineBlur(pass: DrawScope.(weight: Float, spread: Float) -> Unit) {
    val step = GlassOutlineBlurRadius.toPx()
    // Blur disabled: a single full-strength pass. Without this guard the Gaussian below
    // evaluates 0/0 = NaN for the zeroth sample, NaN propagates into every alpha, and the
    // whole outline pass silently disappears (the "no light at all" regression).
    if (step <= 0f) {
        pass(1f, 0f)
        return
    }
    var total = 0f
    val weights = FloatArray(GLASS_OUTLINE_BLUR_STROKES) { index ->
        val x = index * step
        // Gaussian of sigma = one step, sampled at each stroke's centre.
        val w = kotlin.math.exp(-(x * x) / (2f * step * step))
        total += w
        w
    }
    for (index in 0 until GLASS_OUTLINE_BLUR_STROKES) {
        pass(weights[index] / total, index * step)
    }
}

/**
 * A soft additive glow just inside the outline: brightest at the hairline, dying out over
 * [GlassEdgeLightWidth]. Drawn before the hairline and blurred together with it, so the two read
 * as one light with a soft core rather than two separate shapes.
 *
 * On a wide pane this is two straight bands; on a round pane it is one ring stroked along the
 * panel outline with a vertical gradient — the ring stays quiet at 9/3 o'clock where the
 * gradient dips, carrying the same top/bottom light as the wide panes.
 */
private fun DrawScope.drawGlassEdgeLight(panel: RoundRect, edges: Set<OutlineEdge>, weight: Float, spread: Float) {
    val band = GlassEdgeLightWidth.toPx()
    if (band <= 0f || panel.height <= 0f || weight <= 0f) return
    // The edge-light band participates in the same Gaussian stack: each pass widens by the
    // spread and dims by the weight, so the band's boundary never holds a hard edge either.
    if (panel.width >= panel.height * DIRECTIONAL_ASPECT_RATIO) {
        // Two straight strips anchored at the top and bottom edges. Widening presses the strip's
        // start past the pane edge; the clip trims that, and the visible falloff stays anchored.
        // A side excluded from [edges] skips its strip entirely — docked sheets keep their flat
        // screen edge unlit.
        val widened = band + spread
        if (OutlineEdge.Top in edges) {
            drawRect(
                brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0f to Color.White.copy(alpha = GLASS_EDGE_LIGHT_ALPHA * weight),
                        1f to Color.Transparent,
                    ),
                    startY = panel.top,
                    endY = panel.top + widened,
                ),
                topLeft = Offset(panel.left, panel.top),
                size = Size(panel.width, widened),
                blendMode = BlendMode.Plus,
            )
        }
        if (OutlineEdge.Bottom in edges) {
            drawRect(
                brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0f to Color.Transparent,
                        1f to Color.White.copy(alpha = GLASS_EDGE_LIGHT_ALPHA * weight),
                    ),
                    startY = panel.bottom - widened,
                    endY = panel.bottom,
                ),
                topLeft = Offset(panel.left, panel.bottom - widened),
                size = Size(panel.width, widened),
                blendMode = BlendMode.Plus,
            )
        }
    } else {
        // One ring along the outline: the vertical gradient peaks at the top and bottom of the
        // ring and dips toward the vertical centre, keeping the light directional.
        //
        // The dip used to reach fully transparent, which left ~90° arcs at 3/9 o'clock with no
        // band at all — on a round button that read as bites taken out of the sides (the
        // 2026-12-03 "notch on round/capsule buttons" report). The midpoint now floors at the
        // hairline's own midpoint ratio, so the light is quieter there but never absent.
        val midAlpha = GLASS_EDGE_LIGHT_ALPHA * (GLASS_OUTLINE_MID_ALPHA / GLASS_OUTLINE_EDGE_ALPHA) * weight
        drawPath(
            path = Path().apply { addG2RoundRect(panel) },
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0f to Color.White.copy(alpha = if (OutlineEdge.Top in edges) GLASS_EDGE_LIGHT_ALPHA * weight else 0f),
                    0.5f to Color.White.copy(alpha = midAlpha),
                    1f to Color.White.copy(alpha = if (OutlineEdge.Bottom in edges) GLASS_EDGE_LIGHT_ALPHA * weight else 0f),
                ),
                startY = panel.top,
                endY = panel.bottom,
            ),
            style = Stroke(width = (band + spread) * STROKE_TO_VISIBLE_WIDTH),
            blendMode = BlendMode.Plus,
        )
    }
}

/** Fade the optical pass while preserving the untinted source pixels. */
internal inline fun DrawScope.withGlassOpacity(panel: RoundRect, alpha: Float, draw: DrawScope.() -> Unit) {
    val canvas = drawContext.canvas.nativeCanvas
    // The save-layer margin only has to cover the outline now; the old edge glow needed 3.5dp.
    val margin = GlassOutlineWidth.toPx()
    val checkpoint = if (alpha < 1f) {
        canvas.saveLayerAlpha(panel.left - margin, panel.top - margin, panel.right + margin,
            panel.bottom + margin, (alpha * OPAQUE_ALPHA).roundToInt())
    } else {
        canvas.save()
    }
    try {
        draw()
    } finally {
        canvas.restoreToCount(checkpoint)
    }
}
