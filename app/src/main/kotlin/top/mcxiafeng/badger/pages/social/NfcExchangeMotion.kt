package top.mcxiafeng.badger.pages.social

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import top.mcxiafeng.badger.ui.designsystem.BadgerDesignColors
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Twin Pulse 主视觉：两台抽象设备之间的双向数据流。动画只观察状态，永不控制 NFC 通信。 */
@Composable
internal fun NfcExchangeMotion(visual: NfcExchangeVisual, returning: Boolean = false, modifier: Modifier = Modifier) {
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.background.luminance() < scheme.onBackground.luminance()
    val link = remember { Animatable(0f) }
    val flow = remember { Animatable(0f) }
    val reveal = remember { Animatable(0f) }
    var leg by remember { mutableStateOf(NfcLeg.Idle) }

    LaunchedEffect(visual, returning) {
        when (visual) {
            NfcExchangeVisual.Exchanging -> {
                leg = NfcLeg.Idle
                link.snapTo(0f); flow.snapTo(0f); reveal.snapTo(0f)
                link.animateTo(1f, tween(BadgerMotion.DURATION_NFC_LINK, easing = FastOutSlowInEasing))
                leg = NfcLeg.Incoming
                flow.animateTo(1f, tween(BadgerMotion.DURATION_NFC_TRANSFER, easing = LinearEasing))
                if (returning) {
                    leg = NfcLeg.Reversing
                    reveal.animateTo(1f, tween(BadgerMotion.DURATION_NFC_REVERSE, easing = FastOutSlowInEasing))
                    reveal.snapTo(0f)
                    leg = NfcLeg.Outgoing
                    flow.animateTo(0f, tween(BadgerMotion.DURATION_NFC_TRANSFER, easing = LinearEasing))
                }
                leg = NfcLeg.Idle
            }
            NfcExchangeVisual.MutualSuccess, NfcExchangeVisual.IncomingOnly, NfcExchangeVisual.Failed -> {
                leg = NfcLeg.Idle
                link.snapTo(1f)
                reveal.snapTo(0f)
                val duration = if (visual == NfcExchangeVisual.Failed) BadgerMotion.DURATION_NFC_FAIL
                else BadgerMotion.DURATION_NFC_SUCCESS
                reveal.animateTo(1f, tween(duration, easing = FastOutSlowInEasing))
            }
            NfcExchangeVisual.Preparing -> {
                leg = NfcLeg.Idle
                link.snapTo(0f); flow.snapTo(0f); reveal.snapTo(0f)
                reveal.animateTo(1f, tween(BadgerMotion.DURATION_SLOW, easing = FastOutSlowInEasing))
            }
            else -> {
                leg = NfcLeg.Idle
                link.snapTo(0f); flow.snapTo(0f); reveal.snapTo(0f)
            }
        }
    }

    // 常驻循环只在需要呼吸/波纹的状态存在，静止状态不空转动画帧。
    if (visual == NfcExchangeVisual.Waiting || visual == NfcExchangeVisual.Exchanging) {
        val transition = rememberInfiniteTransition(label = "NfcExchangePulse")
        val breath = transition.animateFloat(0f, 1f,
            infiniteRepeatable(tween(BadgerMotion.DURATION_NFC_BREATH, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "NfcExchangeBreath")
        val wave = transition.animateFloat(0f, 1f,
            infiniteRepeatable(tween(BadgerMotion.DURATION_NFC_WAVE, easing = LinearEasing)),
            label = "NfcExchangeWave")
        NfcExchangeMotionCanvas(visual, leg, link, flow, reveal, breath, wave, dark, modifier)
    } else {
        val stillBreath = remember { mutableFloatStateOf(0.5f) }
        val stillWave = remember { mutableFloatStateOf(0f) }
        NfcExchangeMotionCanvas(visual, leg, link, flow, reveal, stillBreath, stillWave, dark, modifier)
    }
}

@Composable
private fun NfcExchangeMotionCanvas(
    visual: NfcExchangeVisual,
    leg: NfcLeg,
    link: Animatable<Float, *>,
    flow: Animatable<Float, *>,
    reveal: Animatable<Float, *>,
    breath: State<Float>,
    wave: State<Float>,
    dark: Boolean,
    modifier: Modifier,
) {
    val scheme = MiuixTheme.colorScheme
    val outline = scheme.onSurfaceVariantSummary
    val primary = scheme.primary
    val errorColor = scheme.error
    val palette = remember(dark, outline, primary, errorColor) {
        NfcMotionPalette(
            outline = outline,
            local = primary,
            incoming = if (dark) BadgerDesignColors.nfcIncomingDark else BadgerDesignColors.nfcIncomingLight,
            outgoing = if (dark) BadgerDesignColors.nfcOutgoingDark else BadgerDesignColors.nfcOutgoingLight,
            success = if (dark) BadgerDesignColors.successDark else BadgerDesignColors.successLight,
            error = errorColor,
        )
    }
    val density = LocalDensity.current
    val check = remember(density) {
        with(density) {
            val unit = 1.dp.toPx()
            val path = Path().apply {
                moveTo(-3.6f * unit, 0f)
                lineTo(-1f * unit, 2.6f * unit)
                lineTo(3.6f * unit, -2.6f * unit)
            }
            val measure = PathMeasure()
            measure.setPath(path, false)
            NfcCheckGeometry(path, measure, measure.length, Path())
        }
    }
    Canvas(modifier.fillMaxWidth().height(EXCHANGE_MOTION_HEIGHT)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val deviceW = EXCHANGE_DEVICE_WIDTH.toPx()
        val deviceH = EXCHANGE_DEVICE_HEIGHT.toPx()
        val inset = EXCHANGE_DEVICE_INSET.toPx()
        val geometry = NfcSceneGeometry(
            peer = Offset(inset + deviceW / 2f, center.y),
            local = Offset(size.width - inset - deviceW / 2f, center.y),
            bandStart = inset + deviceW + EXCHANGE_BAND_GAP.toPx(),
            bandEnd = size.width - inset - deviceW - EXCHANGE_BAND_GAP.toPx(),
            node = center,
        )
        when (visual) {
            NfcExchangeVisual.Notice -> drawNoticeScene(geometry, palette)
            NfcExchangeVisual.Preparing -> drawPreparingScene(geometry, palette, reveal.value)
            NfcExchangeVisual.Waiting -> drawWaitingScene(geometry, palette, breath.value, wave.value)
            NfcExchangeVisual.Exchanging -> drawExchangingScene(
                geometry, palette, leg, link.value, flow.value, reveal.value, breath.value)
            NfcExchangeVisual.MutualSuccess -> drawMutualSuccessScene(geometry, palette, reveal.value, check)
            NfcExchangeVisual.IncomingOnly -> drawIncomingOnlyScene(geometry, palette)
            NfcExchangeVisual.Failed -> drawFailedScene(geometry, palette, reveal.value)
        }
    }
}

private enum class NfcLeg { Idle, Incoming, Reversing, Outgoing }

private class NfcMotionPalette(
    val outline: Color,
    val local: Color,
    val incoming: Color,
    val outgoing: Color,
    val success: Color,
    val error: Color,
)

private class NfcCheckGeometry(val path: Path, val measure: PathMeasure, val length: Float, val destination: Path)

private class NfcSceneGeometry(val peer: Offset, val local: Offset, val bandStart: Float, val bandEnd: Float, val node: Offset)

private fun DrawScope.drawNoticeScene(geometry: NfcSceneGeometry, palette: NfcMotionPalette) {
    drawDevice(geometry.peer, palette, outlineAlpha = 0.35f, screenAlpha = 0f)
    drawDevice(geometry.local, palette, outlineAlpha = 0.35f, screenAlpha = 0f)
}

private fun DrawScope.drawPreparingScene(geometry: NfcSceneGeometry, palette: NfcMotionPalette, reveal: Float) {
    drawDevice(geometry.peer, palette, outlineAlpha = 0.35f, screenAlpha = 0f)
    drawDevice(
        geometry.local, palette,
        outlineAlpha = lerp(0.35f, 1f, reveal.coerceIn(0f, 0.33f) / 0.33f),
        screenAlpha = ((reveal - 0.33f) / 0.34f).coerceIn(0f, 1f) * 0.45f,
    )
    val coreAlpha = ((reveal - 0.67f) / 0.33f).coerceIn(0f, 1f)
    if (coreAlpha > 0f) drawCircle(
        palette.local.copy(alpha = coreAlpha), radius = 2.dp.toPx(),
        center = Offset(geometry.local.x, geometry.local.y),
    )
}

private fun DrawScope.drawWaitingScene(
    geometry: NfcSceneGeometry, palette: NfcMotionPalette, breath: Float, wave: Float,
) {
    val haloRadius = EXCHANGE_DEVICE_HEIGHT.toPx() / 2f + 3.dp.toPx() + breath * 4.dp.toPx()
    drawHalo(geometry.peer, haloRadius, palette.outline, 0.10f + 0.16f * breath)
    drawHalo(geometry.local, haloRadius, palette.outline, 0.10f + 0.16f * breath)
    drawRipple(geometry.peer, wave, palette.outline)
    drawRipple(geometry.local, (wave + 0.5f) % 1f, palette.outline)
    drawDevice(geometry.peer, palette, outlineAlpha = 0.55f + 0.30f * breath, screenAlpha = 0f)
    drawDevice(geometry.local, palette, outlineAlpha = 0.55f + 0.30f * breath, screenAlpha = 0f)
}

private fun DrawScope.drawExchangingScene(
    geometry: NfcSceneGeometry, palette: NfcMotionPalette,
    leg: NfcLeg, link: Float, flow: Float, reveal: Float, breath: Float,
) {
    val y = geometry.node.y
    drawLine(
        color = palette.outline.copy(alpha = 0.35f * link),
        start = Offset(geometry.bandStart, y), end = Offset(geometry.bandEnd, y),
        strokeWidth = 1.dp.toPx(),
    )
    // 连接建立：两侧光环向中间收拢，形成连接节点。
    val convergence = lerp(2.5f, 1.2f, link)
    drawCircle(palette.outline.copy(alpha = 0.55f * (1f - link * 0.5f)), radius = convergence.dp.toPx(),
        center = Offset(lerp(geometry.bandStart, geometry.node.x, link), y))
    drawCircle(palette.outline.copy(alpha = 0.55f * (1f - link * 0.5f)), radius = convergence.dp.toPx(),
        center = Offset(lerp(geometry.bandEnd, geometry.node.x, link), y))
    drawCircle(palette.local.copy(alpha = link * (0.5f + 0.25f * breath)), radius = EXCHANGE_NODE_RADIUS.toPx(), center = geometry.node)
    when (leg) {
        NfcLeg.Incoming -> drawComet(geometry, palette.incoming, head = flow)
        NfcLeg.Outgoing -> drawComet(geometry, palette.outgoing, head = flow)
        NfcLeg.Reversing -> drawCircle(
            palette.local.copy(alpha = 0.5f * (1f - reveal)), radius = EXCHANGE_NODE_RADIUS.toPx() + reveal * 10.dp.toPx(),
            center = geometry.node, style = Stroke(width = 1.dp.toPx()),
        )
        NfcLeg.Idle -> if (link >= 1f) drawLine(
            brush = Brush.horizontalGradient(
                listOf(palette.outline.copy(alpha = 0f), palette.outline.copy(alpha = 0.06f + 0.10f * breath), palette.outline.copy(alpha = 0f))),
            start = Offset(geometry.bandStart, y), end = Offset(geometry.bandEnd, y),
            strokeWidth = 3.dp.toPx(),
        )
    }
    drawDevice(geometry.peer, palette, outlineAlpha = 0.6f, screenAlpha = 0.25f * link)
    drawDevice(geometry.local, palette, outlineAlpha = 0.6f, screenAlpha = 0.25f * link)
}

private fun DrawScope.drawMutualSuccessScene(
    geometry: NfcSceneGeometry, palette: NfcMotionPalette, reveal: Float, check: NfcCheckGeometry,
) {
    val y = geometry.node.y
    drawLine(
        color = palette.outline.copy(alpha = 0.35f), start = Offset(geometry.bandStart, y), end = Offset(geometry.bandEnd, y),
        strokeWidth = 1.dp.toPx(),
    )
    drawCircle(palette.success.copy(alpha = (1f - reveal) * 0.35f), radius = 6.dp.toPx() + reveal * 30.dp.toPx(), center = geometry.node)
    drawDevice(geometry.peer, palette, outlineAlpha = 0.95f, screenAlpha = 0.55f)
    drawDevice(geometry.local, palette, outlineAlpha = 0.95f, screenAlpha = 0.55f)
    drawCircle(palette.success.copy(alpha = 0.9f * reveal), radius = EXCHANGE_NODE_RADIUS.toPx(), center = geometry.node)
    drawCardGlyph(geometry.node, palette.outline.copy(alpha = 0.9f * reveal))
    check.destination.reset()
    check.measure.getSegment(0f, check.length * reveal, check.destination)
    check.destination.translate(geometry.node)
    drawPath(check.destination, color = palette.success, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
}

private fun DrawScope.drawIncomingOnlyScene(geometry: NfcSceneGeometry, palette: NfcMotionPalette) {
    val y = geometry.node.y
    // 单向接收：对方→本机的光流完成定格，回传方向保持未完成，不画双向成功。
    drawLine(
        brush = Brush.horizontalGradient(
            listOf(palette.incoming.copy(alpha = 0f), palette.incoming.copy(alpha = 0.35f))),
        start = Offset(geometry.bandStart, y), end = Offset(geometry.bandEnd, y),
        strokeWidth = 3.dp.toPx(),
    )
    drawCircle(palette.incoming.copy(alpha = 0.9f), radius = 3.dp.toPx(), center = Offset(geometry.bandEnd, y))
    drawDevice(geometry.peer, palette, outlineAlpha = 0.6f, screenAlpha = 0.25f)
    drawDevice(geometry.local, palette, outlineAlpha = 0.95f, screenAlpha = 0.55f)
}

private fun DrawScope.drawFailedScene(geometry: NfcSceneGeometry, palette: NfcMotionPalette, reveal: Float) {
    val y = geometry.node.y
    val gap = reveal * 18.dp.toPx()
    val half = (geometry.bandEnd - geometry.bandStart) / 2f + geometry.bandStart
    val fade = 1f - reveal * 0.55f
    drawLine(palette.error.copy(alpha = 0.5f * fade), Offset(geometry.bandStart, y), Offset(half - gap, y), strokeWidth = 1.dp.toPx())
    drawLine(palette.error.copy(alpha = 0.5f * fade), Offset(half + gap, y), Offset(geometry.bandEnd, y), strokeWidth = 1.dp.toPx())
    drawCircle(palette.error.copy(alpha = 0.8f * (1f - reveal)), radius = EXCHANGE_NODE_RADIUS.toPx(), center = geometry.node)
    drawDevice(geometry.peer, palette, outlineAlpha = 0.45f, screenAlpha = 0f)
    drawDevice(geometry.local, palette, outlineAlpha = 0.45f, screenAlpha = 0f)
}

private fun DrawScope.drawDevice(
    center: Offset, palette: NfcMotionPalette, outlineAlpha: Float, screenAlpha: Float,
) {
    val width = EXCHANGE_DEVICE_WIDTH.toPx()
    val height = EXCHANGE_DEVICE_HEIGHT.toPx()
    val corner = CornerRadius(EXCHANGE_DEVICE_RADIUS.toPx(), EXCHANGE_DEVICE_RADIUS.toPx())
    val topLeft = Offset(center.x - width / 2f, center.y - height / 2f)
    drawRoundRect(
        color = palette.outline.copy(alpha = outlineAlpha),
        topLeft = topLeft, size = Size(width, height), cornerRadius = corner,
        style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round),
    )
    if (screenAlpha > 0f) {
        val inset = 4.dp.toPx()
        drawRoundRect(
            color = palette.local.copy(alpha = screenAlpha),
            topLeft = topLeft + Offset(inset, inset * 1.8f),
            size = Size(width - inset * 2f, height - inset * 2.8f),
            cornerRadius = CornerRadius(corner.x * 0.6f, corner.y * 0.6f),
        )
    }
}

private fun DrawScope.drawHalo(center: Offset, radius: Float, color: Color, alpha: Float) {
    if (alpha <= 0f) return
    drawCircle(color.copy(alpha = alpha), radius = radius, center = center, style = Stroke(width = 1.dp.toPx()))
}

private fun DrawScope.drawRipple(center: Offset, progress: Float, color: Color) {
    if (progress !in 0f..1f) return
    drawCircle(
        color.copy(alpha = (1f - progress) * 0.25f),
        radius = EXCHANGE_DEVICE_WIDTH.toPx() * 0.62f + progress * 26.dp.toPx(),
        center = center, style = Stroke(width = 1.dp.toPx()),
    )
}

private fun DrawScope.drawComet(geometry: NfcSceneGeometry, color: Color, head: Float) {
    val y = geometry.node.y
    repeat(EXCHANGE_TRAIL_DOTS) { index ->
        val t = head - index * EXCHANGE_TRAIL_SPACING
        if (t in 0f..1f) drawCircle(
            color.copy(alpha = 1f - index * 0.22f),
            radius = 2.4.dp.toPx() * (1f - index * 0.15f),
            center = Offset(lerp(geometry.bandStart, geometry.bandEnd, t), y),
        )
    }
}

private fun DrawScope.drawCardGlyph(center: Offset, stroke: Color) {
    val width = 14.dp.toPx()
    val height = 10.dp.toPx()
    drawRoundRect(
        color = stroke,
        topLeft = Offset(center.x - width / 2f, center.y - height / 2f),
        size = Size(width, height),
        cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
        style = Stroke(width = 1.dp.toPx()),
    )
    drawLine(stroke, Offset(center.x - width / 2f + 3.dp.toPx(), center.y + 1.dp.toPx()),
        Offset(center.x + width / 2f - 3.dp.toPx(), center.y + 1.dp.toPx()), strokeWidth = 1.dp.toPx())
}

private val EXCHANGE_MOTION_HEIGHT = 76.dp
private val EXCHANGE_DEVICE_WIDTH = 26.dp
private val EXCHANGE_DEVICE_HEIGHT = 46.dp
private val EXCHANGE_DEVICE_INSET = 34.dp
private val EXCHANGE_BAND_GAP = 6.dp
private val EXCHANGE_DEVICE_RADIUS = 6.dp
private val EXCHANGE_NODE_RADIUS = 4.dp
private const val EXCHANGE_TRAIL_DOTS = 4
private const val EXCHANGE_TRAIL_SPACING = 0.09f
