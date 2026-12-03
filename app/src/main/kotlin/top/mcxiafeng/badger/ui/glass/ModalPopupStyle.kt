package top.mcxiafeng.badger.ui.glass

import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal const val MODAL_POPUP_DIM_ALPHA = 0.50f

/**
 * Dialog panel fill opacity (2026-12-03 user spec, latest): 72%, tied to the theme colour —
 * white in light mode, black in dark mode (history: 39% → 63% → 50% → 72%).
 */
internal const val MODAL_POPUP_WHITE_FILL_ALPHA = 0.72f
internal val LocalModalPopupWindow = staticCompositionLocalOf { false }

internal fun modalPopupDimAlpha(progress: Float): Float =
    MODAL_POPUP_DIM_ALPHA * progress.coerceIn(0f, 1f)

/**
 * Dialog panel fill (2026-12-03 user spec): follows the theme — white in light mode, black in
 * dark mode — at the raised 72% opacity. Flat mode keeps the theme's fully opaque card colour.
 */
internal fun modalPopupFill(style: GlassStyle, cardColor: Color): Color {
    if (!style.materialEnabled) return cardColor.copy(alpha = 1f)
    val base = if (style.dark) Color.Black else Color.White
    return base.copy(alpha = MODAL_POPUP_WHITE_FILL_ALPHA)
}

/**
 * Panel body base. Glass mode takes the elevated container: sampling the window background instead
 * made a light-mode dialog read as an invisible veil over a page of the same color.
 */
internal fun modalPanelBase(style: GlassStyle, cardColor: Color, elevatedColor: Color): Color =
    if (style.materialEnabled) elevatedColor else cardColor

/**
 * One scrim per modal window; button dropdowns keep their own original dimming policy.
 * 2026-12-03 settled: always BLACK at 50% in both themes (white in light mode read as a
 * washed-out page rather than a dimmed one).
 */
@Composable
internal fun ModalPopupDim(motion: PopupMotionState) {
    SideEffect {
        Log.d("ModalPopupStyleTester", "Modal backdrop; scrim=black; alpha=$MODAL_POPUP_DIM_ALPHA; sharedWithPanelMotion=true")
    }
    Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = modalPopupDimAlpha(motion.progress.value)) })
}

/** Glass uses a white tint; flat panels use the theme's fully opaque card surface. */
@Composable
internal fun Modifier.modalPopupSurface(
    radius: Dp,
    backdrop: GlassBackdrop? = LocalGlassBackdrop.current,
    outlineEdges: Set<OutlineEdge> = OutlineEdge.entries.toSet(),
    bounds: DrawScope.() -> RoundRect = {
        RoundRect(0f, 0f, size.width, size.height, CornerRadius(radius.toPx()))
    },
): Modifier {
    val style = LocalGlassStyle.current
    val card = CardDefaults.defaultColors().color
    val fill = modalPopupFill(style, card)
    val body = modalPanelBase(style, card, MiuixTheme.colorScheme.surfaceContainerHigh)
    SideEffect {
        Log.d("ModalPopupStyleTester", "Modal panel; material=${style.materialEnabled}; dark=${style.dark}; fillAlpha=${fill.alpha}; whiteFill=${style.materialEnabled}; bodyAlpha=${body.alpha}; optics=${style.opticsEnabled}")
    }
    return if (style.opticsEnabled) glassSurface(radius, fill, body, backdrop, outlineEdges = outlineEdges,
        opticalParameters = { GlassOpticalParameters.Dialog }, bounds = bounds)
        else solidMaterialSurface(fill, radius, opacity = { 1f }, bounds = bounds)
}
