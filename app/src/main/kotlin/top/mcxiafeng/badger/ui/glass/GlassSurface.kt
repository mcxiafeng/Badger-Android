package top.mcxiafeng.badger.ui.glass

import android.graphics.ColorMatrix
import android.os.Build
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.addG2RoundRect
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal const val GLASS_LOG_TAG = "GlassSurfaceTester"

/**
 * One fill opacity for every glass surface. 2026-12-01 the user first asked for a single value
 * (the four-tier ladder chrome 19 / dark menu 29 / light menu 9 / button 50 was collapsed), then
 * lowered that shared value from 50% to 39% after judging 50% too opaque on device. Only opacity
 * is unified — each call site keeps its own base colour for the user's later re-specification.
 */
internal const val GLASS_FILL_ALPHA = 0.39f
internal const val CHROME_TINT_ALPHA = GLASS_FILL_ALPHA
internal const val MENU_TINT_ALPHA = GLASS_FILL_ALPHA
internal const val LIGHT_MENU_TINT_ALPHA = GLASS_FILL_ALPHA
internal const val BUTTON_TINT_ALPHA = GLASS_FILL_ALPHA

/**
 * Saturation restored after every Gaussian pass. Averaging desaturates, so a blur without this
 * chain reads as milk over colorful content (2026-11-27 material redo, per iOS-material recipes
 * calibrated against system screenshots; two liquid-glass skills converge on 1.45–1.70).
 */
internal const val GLASS_BLUR_SATURATION_LIGHT = 1.7f
internal const val GLASS_BLUR_SATURATION_DARK = 1.55f

internal fun glassBlurSaturation(dark: Boolean): Float =
    if (dark) GLASS_BLUR_SATURATION_DARK else GLASS_BLUR_SATURATION_LIGHT

/**
 * The single color matrix chained after every Gaussian: saturation restore plus a gentle
 * per-channel lift (R 1.05 / G 1.02 / B 1.06) so the pane stays crystal instead of dulling —
 * the golden-glass recipe; the slight blue bias reads as glass, not as a filter. Built from
 * Android's own setSaturation row structure (0.213/0.715/0.072) with each row scaled by its lift.
 */
internal fun glassBlurColorMatrix(saturation: Float): ColorMatrix {
    val invSat = 1f - saturation
    val r = SATURATION_LUMINANCE_RED * invSat
    val g = SATURATION_LUMINANCE_GREEN * invSat
    val b = SATURATION_LUMINANCE_BLUE * invSat
    return ColorMatrix(floatArrayOf(
        (r + saturation) * GLASS_LIFT_RED, g * GLASS_LIFT_RED, b * GLASS_LIFT_RED, 0f, 0f,
        r * GLASS_LIFT_GREEN, (g + saturation) * GLASS_LIFT_GREEN, b * GLASS_LIFT_GREEN, 0f, 0f,
        r * GLASS_LIFT_BLUE, g * GLASS_LIFT_BLUE, (b + saturation) * GLASS_LIFT_BLUE, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    ))
}

private const val SATURATION_LUMINANCE_RED = 0.213f
private const val SATURATION_LUMINANCE_GREEN = 0.715f
private const val SATURATION_LUMINANCE_BLUE = 0.072f
private const val GLASS_LIFT_RED = 1.05f
private const val GLASS_LIFT_GREEN = 1.02f
private const val GLASS_LIFT_BLUE = 1.06f
/**
 * The button-expanded menu's own corner (2026-12-03 user spec: back to 32dp, matching the card
 * surface; a one-step 24dp experiment was judged too small on device).
 */
internal val GlassMenuRadius = 32.dp

@Stable
internal data class GlassStyle(
    val enabled: Boolean = false,
    val dark: Boolean = false,
    val glassButtons: Boolean = true,
    val materialEnabled: Boolean = true,
    val floatingNavigation: Boolean = true,
) {
    /** Styling/interaction stay enabled independently of the optical material and navigation shape. */
    val buttonsEnabled: Boolean get() = enabled && glassButtons
    val opticsEnabled: Boolean get() = enabled && materialEnabled
    /** Flat mode swaps the retained glass window for Miuix's own dialog and list popup. */
    val flatMode: Boolean get() = enabled && !materialEnabled

    private val neutralTint: Color get() = if (dark) Color.White else Color.Black
    val chromeTint: Color get() = neutralTint.copy(alpha = CHROME_TINT_ALPHA)
    val menuTint: Color get() = neutralTint.copy(alpha = if (dark) MENU_TINT_ALPHA else LIGHT_MENU_TINT_ALPHA)

    /** Shared button fill: neutral gray until content is valid, then the active accent. */
    @Composable
    fun buttonFill(ready: Boolean = true): Color {
        val colors = MiuixTheme.colorScheme
        if (!enabled) return colors.primary
        val base = if (ready) colors.primary else if (materialEnabled) neutralTint else colors.surfaceVariant
        return base.copy(alpha = if (materialEnabled) BUTTON_TINT_ALPHA else 1f)
    }

    /**
     * Floating chrome fill (icon buttons, toolbars, FAB, menus, the floating nav bar): flat mode
     * flattens onto the theme's opaque card surface instead of the accent, with primary content.
     */
    @Composable
    fun floatingFill(ready: Boolean = true): Color {
        val colors = MiuixTheme.colorScheme
        if (!enabled) return colors.primary
        if (materialEnabled) {
            val base = if (ready) colors.primary else neutralTint
            return base.copy(alpha = BUTTON_TINT_ALPHA)
        }
        return if (ready) colors.surfaceContainer else colors.surfaceVariant
    }
}

internal val LocalAppDarkTheme = staticCompositionLocalOf { false }
internal val LocalGlassStyle = staticCompositionLocalOf { GlassStyle() }
internal val LocalGlassBackdrop = staticCompositionLocalOf<GlassBackdrop?> { null }
internal val LocalMenuBackdrop = staticCompositionLocalOf<GlassBackdrop?> { null }
internal val LocalGlassUnderlay = staticCompositionLocalOf { Color.Unspecified }

@Stable
internal class GlassBackdrop(val layer: GraphicsLayer, val color: Color) {
    val origin = mutableStateOf(Offset.Unspecified)
}

internal fun LayoutCoordinates.glassOrigin(): Offset = localToScreen(Offset.Zero).let {
    if (it == Offset.Unspecified) localToWindow(Offset.Zero) else it
}

@Composable
internal fun rememberGlassBackdrop(color: Color, enabled: Boolean = LocalGlassStyle.current.opticsEnabled): GlassBackdrop? {
    if (!enabled) return null
    val layer = rememberGraphicsLayer()
    return remember(layer, color) { GlassBackdrop(layer, color) }
}

/** Keep the source in the GPU display list and draw it before any glass that samples it. */
@Composable
internal fun GlassBackdropContent(backdrop: GlassBackdrop?, content: @Composable () -> Unit) {
    val modifier = if (backdrop == null) Modifier else Modifier.recordGlassBackdrop(backdrop)
    Box(modifier, propagateMinConstraints = true) { content() }
}

internal fun Modifier.recordGlassBackdrop(backdrop: GlassBackdrop): Modifier = this
    .onGloballyPositioned { backdrop.origin.value = it.glassOrigin() }
    .drawWithContent {
        if (!drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
            drawContent()
        } else {
            backdrop.layer.record {
                drawRect(backdrop.color)
                this@drawWithContent.drawContent()
            }
            drawLayer(backdrop.layer)
        }
    }

@Composable
internal fun Modifier.buttonGlass(
    radius: Dp,
    ready: Boolean = true,
    underlay: Color = LocalGlassUnderlay.current,
    floating: Boolean = true,
    opticalParameters: () -> GlassOpticalParameters = { GlassOpticalParameters.Icon },
    bounds: DrawScope.() -> RoundRect = {
        RoundRect(Offset.Zero.x, Offset.Zero.y, size.width, size.height, CornerRadius(radius.toPx()))
    },
): Modifier {
    val style = LocalGlassStyle.current
    if (!style.buttonsEnabled) return this
    val colors = MiuixTheme.colorScheme
    val fill = if (floating) style.floatingFill(ready) else style.buttonFill(ready)
    return glassSurface(
        radius = radius,
        tint = fill,
        underlay = if (underlay == Color.Unspecified) colors.surface else underlay,
        solidColor = fill,
        opticalParameters = opticalParameters,
        bounds = bounds,
    )
}

@Composable
internal fun Modifier.buttonGlassOrBackground(
    radius: Dp,
    color: Color,
    underlay: Color = LocalGlassUnderlay.current,
    ready: Boolean = true,
): Modifier =
    if (LocalGlassStyle.current.buttonsEnabled) buttonGlass(radius, ready, underlay) else background(color)

/** Which edges of a pane carry the light outline; sheets docked to a screen edge skip that edge. */
internal enum class OutlineEdge { Top, Bottom, Left, Right }

@Composable
internal fun Modifier.glassSurface(
    radius: Dp,
    tint: Color,
    underlay: Color,
    backdrop: GlassBackdrop? = LocalGlassBackdrop.current,
    frosted: Boolean = true,
    opacity: () -> Float = { 1f },
    opticalParameters: () -> GlassOpticalParameters = { GlassOpticalParameters.Default },
    solidColor: Color = Color.Unspecified,
    outlineEdges: Set<OutlineEdge> = OutlineEdge.entries.toSet(),
    bounds: DrawScope.() -> RoundRect = {
        RoundRect(Offset.Zero.x, Offset.Zero.y, size.width, size.height, CornerRadius(radius.toPx()))
    },
): Modifier {
    if (!LocalGlassStyle.current.materialEnabled) {
        // Flat panels keep the theme's current light/dark card surface; no tint compositing, no optics.
        val fill = if (solidColor == Color.Unspecified) MiuixTheme.colorScheme.surfaceContainer
        else solidColor.copy(alpha = 1f)
        return solidMaterialSurface(fill, radius, opacity, bounds)
    }
    val origin = remember { mutableStateOf(Offset.Unspecified) }
    val position = if (backdrop == null) Modifier else Modifier.onGloballyPositioned { origin.value = it.glassOrigin() }
    val saturation = glassBlurSaturation(LocalAppDarkTheme.current)
    return this.then(position).drawWithCache {
        val path = Path()
        val renderer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) GlassOptics() else null
        onDrawWithContent {
            val panel = bounds()
            val alpha = opacity().coerceIn(0f, 1f)
            if (panel.width > 0f && panel.height > 0f && alpha > 0f) {
                val sourceOffset = backdrop?.sourceOffset(origin.value)
                path.rewind()
                path.addG2RoundRect(panel)
                withGlassOpacity(panel, alpha) {
                    clipPath(path) {
                        if (renderer != null && drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                            renderer.draw(this, panel, backdrop, sourceOffset, underlay, tint, frosted, saturation, opticalParameters())
                        } else {
                            drawFallback(backdrop, sourceOffset, underlay, tint, frosted)
                        }
                        // One additive white hairline lights the pane's own top and bottom edges.
                        // Drawn last and inside the clip so only the glass-side half survives.
                        drawGlassOutline(path, panel, outlineEdges)
                    }
                }
            }
            drawContent()
        }
    }
}

internal fun GlassBackdrop.sourceOffset(targetOrigin: Offset): Offset? {
    val sourceOrigin = origin.value
    return if (sourceOrigin == Offset.Unspecified || targetOrigin == Offset.Unspecified || layer.size == IntSize.Zero) {
        null
    } else {
        sourceOrigin - targetOrigin
    }
}

private fun DrawScope.drawFallback(
    backdrop: GlassBackdrop?,
    offset: Offset?,
    underlay: Color,
    tint: Color,
    frosted: Boolean,
) {
    if (frosted) drawRect(underlay)
    if (backdrop != null && offset != null && drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
        translate(left = offset.x, top = offset.y) { drawLayer(backdrop.layer) }
    }
    if (tint.alpha > 0f) drawRect(tint)
}

internal fun logGlassStyle(style: GlassStyle) {
    Log.d(GLASS_LOG_TAG, "Glass styling=${style.enabled}; material=${style.materialEnabled}; floatingNavigation=${style.floatingNavigation}; dark=${style.dark}; runtimeShader=${style.opticsEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU}")
}
