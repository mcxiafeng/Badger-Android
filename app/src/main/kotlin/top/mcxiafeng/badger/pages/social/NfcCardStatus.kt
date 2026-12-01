package top.mcxiafeng.badger.pages.social

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import top.mcxiafeng.badger.ui.designsystem.BadgerDesignColors
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class NfcCardStatus { Waiting, Processing, Complete, Notice, Failed }

private val StatusSize = 56.dp
private val GlyphSize = 24.dp
private val RingStroke = 1.dp
private const val CENTER_RADIUS_FRACTION = 0.56f
private const val RING_OPACITY = 0.28f
private const val CENTER_OPACITY = 0.10f

@Composable
internal fun NfcStatusMark(status: NfcCardStatus) {
    val colors = MiuixTheme.colorScheme
    Box(Modifier.size(StatusSize), contentAlignment = Alignment.Center) {
        if (status == NfcCardStatus.Waiting || status == NfcCardStatus.Processing) {
            NfcStatusRings(status, colors.primary, Modifier.matchParentSize())
        }
        Crossfade(status, animationSpec = tween(BadgerMotion.DURATION_FAST), label = "NfcStatusMark") { target ->
            val tone = when (target) {
                NfcCardStatus.Complete -> if (colors.background.luminance() < colors.onBackground.luminance()) {
                    BadgerDesignColors.successDark
                } else BadgerDesignColors.successLight
                NfcCardStatus.Failed -> colors.error
                else -> colors.primary
            }
            val glyph = when (target) {
                NfcCardStatus.Complete -> Icons.Filled.Check
                NfcCardStatus.Failed -> Icons.Outlined.ErrorOutline
                else -> Icons.Filled.Nfc
            }
            Box(Modifier.size(StatusSize), contentAlignment = Alignment.Center) {
                Canvas(Modifier.matchParentSize()) {
                    drawCircle(tone.copy(alpha = CENTER_OPACITY), radius = size.minDimension * CENTER_RADIUS_FRACTION / 2f)
                }
                Icon(glyph, contentDescription = null, tint = tone, modifier = Modifier.size(GlyphSize))
            }
        }
    }
}

@Composable
private fun NfcStatusRings(status: NfcCardStatus, color: Color, modifier: Modifier) {
    val duration = if (status == NfcCardStatus.Processing) BadgerMotion.DURATION_NFC_PROCESSING
    else BadgerMotion.DURATION_NFC_WAITING
    val transition = rememberInfiniteTransition(label = "NfcStatusRings")
    val travel by transition.animateFloat(0f, 1f,
        infiniteRepeatable(tween(duration, easing = LinearEasing)), label = "NfcRingTravel")
    Canvas(modifier) {
        val stroke = RingStroke.toPx()
        val outer = (size.minDimension - stroke) / 2f
        val inner = outer * CENTER_RADIUS_FRACTION
        fun ring(progress: Float) = drawCircle(
            color.copy(alpha = (1f - progress) * RING_OPACITY),
            radius = inner + (outer - inner) * progress,
            style = Stroke(stroke),
        )
        ring(travel)
        ring((travel + 0.5f) % 1f)
    }
}

@Composable
internal fun ReturnAfterNfcSuccess(enabled: Boolean, delayMs: Long, onReturn: () -> Unit) {
    val returnToCard by rememberUpdatedState(onReturn)
    LaunchedEffect(enabled, delayMs) {
        if (enabled) {
            delay(delayMs)
            returnToCard()
        }
    }
}
