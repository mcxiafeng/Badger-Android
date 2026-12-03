package top.mcxiafeng.badger.ui.glass

import android.graphics.Color as AndroidColor
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.draw
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import top.mcxiafeng.badger.ui.designsystem.BadgerDesignUnits
import top.mcxiafeng.badger.ui.designsystem.SQUIRCLE_EXPONENT
import kotlin.math.ceil
import kotlin.math.hypot

/**
 * Backdrop recording resolution (2026-12-03 resolution of the round-button notch hunt):
 *
 * The historical 0.25x downsample bilinearly stretched the texture back 4x on draw, and that
 * interpolation softened the content edge inside the clip's crisp anti-aliased outline — on
 * round and capsule buttons the softened edge read as a faint notch ring on all four sides
 * (glass off rendered the edge directly, so it looked fine there; zeroing every optical
 * parameter did not remove it; only full-resolution sampling did).
 *
 * 0.5 is the settled compromise: the texture costs 4x less than full resolution, and halving
 * the stretch factor halves the interpolation softness — verified clean on device at 1.0, and
 * 0.5 keeps most of that while leaving the frost's Gaussian a workable area.
 */
private const val SAMPLE_SCALE = 0.5f
private const val DESIGN_UNITS_PER_DP = BadgerDesignUnits.PER_DP
private const val PERCENT_UNITS = 100f

/**
 * Frost is per-recipe now (2026-12-04 user spec): modal dialogs keep the deep 30-unit frost
 * (~8.57dp); buttons, bars and menus return to the shared 5-unit frost (~1.43dp). The selection
 * capsule is not frosted at all. Frost units live in [GlassOpticalParameters.frostUnits] so each
 * surface can carry its own value without a second global.
 */
private const val REFRACTION_UNIT_DP = 18f
private const val DISPERSION_UNIT_DP = 6f

/** Guard against a zero denominator when converting the shrink fraction into a sample multiplier. */
private const val MAX_SAMPLE_SHRINK = 0.5f

/** Sample-offset multiplier for a demagnifying lens: 1 / (1 - shrink), 1.0 when shrink is 0. */
private fun sampleShrinkMultiplier(shrink: Float): Float = 1f / (1f - shrink.coerceIn(0f, MAX_SAMPLE_SHRINK))

/**
 * Recorded-patch margin for one pane's own optical recipe: refraction displacement + dispersion
 * fringe + four frost sigmas of Gaussian tail + demagnification headroom, all in source pixels
 * before the ceil in the caller keeps the patch on whole texels.
 *
 * Sized from the live parameters rather than the global constants so per-pane presets (the
 * bottom bar's refraction 105, the capsule's 72) each get a margin that actually covers them.
 */
private fun sampleMarginPx(panel: RoundRect, opticalParameters: GlassOpticalParameters, density: Float): Float {
    val refraction = REFRACTION_UNIT_DP * opticalParameters.refraction / PERCENT_UNITS * density
    val dispersion = DISPERSION_UNIT_DP * opticalParameters.dispersion / PERCENT_UNITS * density
    val frost = opticalParameters.frostUnits / DESIGN_UNITS_PER_DP * density * 4f
    // Demagnification pushes sample points outward by the same ratio at every distance from the
    // centre; the farthest point is a corner, so the patch needs that much extra around the pane
    // or the lens would read clamped blank pixels along its edges.
    val shrinkHeadroom = hypot(panel.width, panel.height) / 2f *
        (sampleShrinkMultiplier(opticalParameters.sampleShrink) - 1f)
    return refraction + dispersion + frost + shrinkHeadroom
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class GlassOptics {
    private val lens = RuntimeShader(LENS_SHADER)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val source by lazy { RenderNode("Badger glass backdrop") }
    private var gaussian: RenderEffect? = null
    private var gaussianDensity = 0f
    private var gaussianSaturation = 0f
    private var gaussianFrostUnits = 0f
    private var solidColor = Color.Unspecified
    private var effect: RenderEffect? = null
    private var effectSize = Size.Unspecified
    private var effectTopLeft = CornerRadius(-1f)
    private var effectTopRight = CornerRadius(-1f)
    private var effectBottomRight = CornerRadius(-1f)
    private var effectBottomLeft = CornerRadius(-1f)
    private var effectTint = Color.Unspecified
    private var effectDensity = 0f
    private var effectFrosted = false
    private var effectSaturation = 0f
    private var effectParameters = GlassOpticalParameters.Default

    fun draw(
        scope: DrawScope,
        panel: RoundRect,
        backdrop: GlassBackdrop?,
        offset: Offset?,
        underlay: Color,
        tint: Color,
        frosted: Boolean,
        saturation: Float,
        opticalParameters: GlassOpticalParameters,
    ) = with(scope) {
        if (backdrop == null || offset == null) {
            if (frosted) drawSolid(panel, underlay, tint, opticalParameters)
        } else {
            drawBackdrop(panel, backdrop, offset, underlay, tint, frosted, saturation, opticalParameters)
        }
    }

    private fun DrawScope.drawSolid(panel: RoundRect, color: Color, tint: Color, opticalParameters: GlassOpticalParameters) {
        if (solidColor != color) {
            solidColor = color
            val argb = color.toArgb()
            lens.setInputShader("backdrop", LinearGradient(0f, 0f, 1f, 0f, argb, argb, Shader.TileMode.CLAMP))
        }
        setLens(panel, Offset(panel.left + panel.width / 2f, panel.top + panel.height / 2f),
            1f, tint, opticalParameters)
        paint.shader = lens
        drawContext.canvas.nativeCanvas.drawRect(panel.left, panel.top, panel.right, panel.bottom, paint)
    }

    private fun DrawScope.drawBackdrop(
        panel: RoundRect,
        backdrop: GlassBackdrop,
        offset: Offset,
        underlay: Color,
        tint: Color,
        frosted: Boolean,
        saturation: Float,
        opticalParameters: GlassOpticalParameters,
    ) {
        // Limit the Gaussian pass to the lens and its sampling margin. The source stays on the GPU.
        val scale = if (frosted) SAMPLE_SCALE else 1f
        // Blur, refraction and dispersion all read outside the panel, so the recorded patch has
        // to cover them or the lens would sample clamped blank pixels.
        //
        // The margin is computed from THIS pane's live optical parameters, not the compile-time
        // global recipe: the bottom bar runs refraction 105 while the capsule runs 72, and a
        // margin sized for one starved the other — sampling drifted into the CLAMP smear at the
        // texture edge, which read as a notch on every edge the refraction pushes toward (all
        // four on a round button). The frost sigma's tails need about 4x the radius of margin too.
        //
        // The result is rounded UP to a whole number of source pixels, so the patch dimensions
        // land on whole texels at every scale (0.25x: 4px per texel). A fractional margin —
        // 48.39px on a 48dp button — once left a sub-texel phase shift between the recorded
        // content and the sampling grid, which read as a hairline seam against dense content.
        val margin = ceil(sampleMarginPx(panel, opticalParameters, density))
        val origin = Offset(panel.left - margin, panel.top - margin)
        val width = ceil((panel.width + 2 * margin) * scale).toInt()
        val height = ceil((panel.height + 2 * margin) * scale).toInt()
        val currentEffect = backdropEffect(panel, margin, scale, tint, frosted, saturation, opticalParameters)
        recordPatch(backdrop, offset - origin, underlay, width, height, scale)
        source.setRenderEffect(currentEffect)
        val canvas = drawContext.canvas.nativeCanvas
        val saved = canvas.save()
        canvas.translate(origin.x, origin.y)
        canvas.scale(1f / scale, 1f / scale)
        canvas.drawRenderNode(source)
        canvas.restoreToCount(saved)
    }

    private fun DrawScope.recordPatch(
        backdrop: GlassBackdrop,
        offset: Offset,
        underlay: Color,
        width: Int,
        height: Int,
        scale: Float,
    ) {
        source.setPosition(0, 0, width, height)
        val recording = source.beginRecording(width, height)
        try {
            recording.drawColor(if (underlay == Color.Transparent) AndroidColor.TRANSPARENT else underlay.toArgb())
            recording.scale(scale, scale)
            draw(this, layoutDirection, Canvas(recording), Size(width / scale, height / scale),
                drawContext.graphicsLayer) {
                translate(left = offset.x, top = offset.y) { drawLayer(backdrop.layer) }
            }
        } finally {
            source.endRecording()
        }
    }

    private fun DrawScope.frost(saturation: Float, frostUnits: Float): RenderEffect? {
        // Zero sigma must never reach createBlurEffect — native creation throws
        // IllegalArgumentException on device (issuetracker 241546169). No frost means no chain.
        if (frostUnits <= 0f) return null
        if (gaussianDensity != density || gaussianSaturation != saturation ||
            gaussianFrostUnits != frostUnits || gaussian == null) {
            gaussianDensity = density
            gaussianSaturation = saturation
            gaussianFrostUnits = frostUnits
            val sigma = frostUnits / DESIGN_UNITS_PER_DP * density * SAMPLE_SCALE
            // The blur averages the backdrop, which desaturates it; the chained matrix puts the
            // chroma back and lifts each channel so the frosted pane stays glass, not milk.
            val blur = RenderEffect.createBlurEffect(sigma, sigma, Shader.TileMode.CLAMP)
            val restore = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(glassBlurColorMatrix(saturation)))
            gaussian = RenderEffect.createChainEffect(restore, blur)
        }
        return checkNotNull(gaussian)
    }

    private fun DrawScope.backdropEffect(
        panel: RoundRect, margin: Float, scale: Float, tint: Color, frosted: Boolean,
        saturation: Float, opticalParameters: GlassOpticalParameters,
    ): RenderEffect {
        val size = Size(panel.width, panel.height)
        val cached = effect
        if (cached != null && effectSize == size && effectTopLeft == panel.topLeftCornerRadius &&
            effectTopRight == panel.topRightCornerRadius && effectBottomRight == panel.bottomRightCornerRadius &&
            effectBottomLeft == panel.bottomLeftCornerRadius && effectParameters == opticalParameters &&
            effectTint == tint && effectDensity == density && effectFrosted == frosted &&
            effectSaturation == saturation) return cached

        setLens(panel, Offset(margin + panel.width / 2f, margin + panel.height / 2f), scale, tint, opticalParameters)
        val optics = RenderEffect.createRuntimeShaderEffect(lens, "backdrop")
        // The frost chain is skipped entirely when frost is disabled (zero sigma).
        val frostEffect = if (frosted) frost(saturation, opticalParameters.frostUnits) else null
        val result = if (frostEffect != null) RenderEffect.createChainEffect(optics, frostEffect) else optics
        if (effect == null) Log.d(GLASS_LOG_TAG, "GPU backdrop effect enabled; frosted=$frosted; sampleScale=$scale; cornerProfile=G2; optics=$opticalParameters; sampleShrink=${opticalParameters.sampleShrink}; blurSaturation=$saturation")
        effect = result
        effectSize = size
        effectTopLeft = panel.topLeftCornerRadius
        effectTopRight = panel.topRightCornerRadius
        effectBottomRight = panel.bottomRightCornerRadius
        effectBottomLeft = panel.bottomLeftCornerRadius
        effectTint = tint
        effectDensity = density
        effectFrosted = frosted
        effectSaturation = saturation
        effectParameters = opticalParameters
        return result
    }

    private fun DrawScope.setLens(
        panel: RoundRect, center: Offset, scale: Float, tint: Color, opticalParameters: GlassOpticalParameters,
    ) {
        fun radius(corner: CornerRadius) = minOf(corner.x, corner.y, panel.width / 2f, panel.height / 2f).coerceAtLeast(0f)
        val scaledDensity = density * scale
        lens.setFloatUniform("center", center.x * scale, center.y * scale)
        lens.setFloatUniform("halfSize", panel.width * scale / 2f, panel.height * scale / 2f)
        lens.setFloatUniform("corners", radius(panel.topLeftCornerRadius) * scale, radius(panel.topRightCornerRadius) * scale,
            radius(panel.bottomRightCornerRadius) * scale, radius(panel.bottomLeftCornerRadius) * scale)
        lens.setFloatUniform("edgeWidth", opticalParameters.depth / DESIGN_UNITS_PER_DP * scaledDensity)
        lens.setFloatUniform("displacement", REFRACTION_UNIT_DP * opticalParameters.refraction / PERCENT_UNITS * scaledDensity)
        lens.setFloatUniform("dispersion", DISPERSION_UNIT_DP * opticalParameters.dispersion / PERCENT_UNITS * scaledDensity)
        // Demagnification is a screen-relative ratio, so it needs no density scaling.
        lens.setFloatUniform("sampleShrink", sampleShrinkMultiplier(opticalParameters.sampleShrink))
        lens.setColorUniform("veil", tint.toArgb())
    }
}

private const val LENS_SHADER = """
    uniform shader backdrop;
    uniform float2 center;
    uniform float2 halfSize;
    uniform float4 corners;
    uniform float edgeWidth;
    uniform float displacement;
    uniform float dispersion;
    uniform float sampleShrink;
    layout(color) uniform half4 veil;
    const float exponent = $SQUIRCLE_EXPONENT;
    const float invExponent = 1.0 / $SQUIRCLE_EXPONENT;

    // Signed distance to the continuous corner, plus the inward gradient.
    //
    // The corner sits at the origin of `local` space and the glass lies toward larger values, so
    // the arc is (1-u)^n + (1-v)^n = 1: it passes through the two tangent points (1,0) and (0,1)
    // on the straight edges and through the 45-degree point. Replacing the old 2-segment Bezier
    // closest-point search (4 coarse probes + 5 Newton steps per pixel) with this analytic form
    // removes the octagon regression at its root: the Bezier forced zero curvature at every
    // segment end, so one corner produced two humps and a square button read as an octagon.
    // The drawn path and this edge now come from the same superellipse by construction.
    float squircleMagnitude(float2 q, out float2 gradient) {
        float2 qa = max(abs(q), 0.0);
        float value = pow(qa.x, exponent) + pow(qa.y, exponent);
        float magnitude = pow(max(value, 1e-6), invExponent);
        float denominator = max(pow(magnitude, exponent - 1.0), 1e-6);
        gradient = sign(q) * float2(pow(qa.x, exponent - 1.0), pow(qa.y, exponent - 1.0)) / denominator;
        return magnitude;
    }

    float3 g2Edge(float2 point) {
        float2 inset = halfSize - abs(point);
        float radius = point.x >= 0.0 ? (point.y >= 0.0 ? corners.z : corners.y) :
            (point.y >= 0.0 ? corners.w : corners.x);
        if (radius <= 0.0 || inset.x >= radius || inset.y >= radius) {
            float2 normal = inset.x < inset.y ? float2(sign(point.x), 0.0) : float2(0.0, sign(point.y));
            return float3(normal, max(min(inset.x, inset.y), 0.0));
        }
        float2 local = inset / radius;
        // Lens edge profile must agree with the drawn path: BadgerShapes treats every radius at
        // 95% of half the short side or more as a plain arc, so the refraction edge does the same.
        float circularLimit = min(halfSize.x, halfSize.y);
        bool circular = radius >= circularLimit * 0.95;
        float signedDistance;
        float2 inward;
        if (circular) {
            float2 fromCenter = local - 1.0;
            float length = max(length(fromCenter), 1e-6);
            signedDistance = length - 1.0;
            inward = -fromCenter / length;
        } else {
            float2 gradient;
            signedDistance = squircleMagnitude(1.0 - local, gradient) - 1.0;
            // The gradient is taken with respect to q = 1 - local, so it already points toward
            // larger `local`, which is *into* the glass. That is the inward normal we want.
            inward = normalize(gradient);
        }
        float inside = max(-signedDistance, 0.0) * radius;
        // `inward` lives in inset space, where +x means moving away from the nearest vertical
        // edge. Multiplying by sign(point) reproduces the original outward-facing convention the
        // displacement term below was calibrated against.
        return float3(inward * sign(point), inside);
    }

    half4 main(float2 p) {
        float2 point = p - center;
        if (abs(point.x) > halfSize.x || abs(point.y) > halfSize.y) return backdrop.eval(p);
        float3 edge = g2Edge(point);
        float inside = edge.z;
        float2 normal = edge.xy;
        float band = edgeWidth > 0.0 ? 1.0 - smoothstep(0.0, edgeWidth, inside) : 0.0;
        float bend = band * band;
        // Demagnify (2026-12-04, selection capsule enlarged state): push the sample point away
        // from the pane centre by 1/(1-shrink), so the content behind the lens reads 5% smaller.
        float2 shrunk = p + point * (sampleShrink - 1.0);
        float2 lightPath = shrunk - normal * displacement * bend;
        float2 fringe = normal * dispersion * bend;
        half3 color = half3(backdrop.eval(lightPath + fringe).r,
            backdrop.eval(lightPath).g, backdrop.eval(lightPath - fringe).b);
        color = mix(color, veil.rgb, veil.a);
        // No edge highlight pass (2026-12-01): the directional light is now carried by the
        // additive outline in GlassGlow.kt, which also covers the API<33 and flat fallbacks.
        return half4(color, 1.0);
    }
"""
