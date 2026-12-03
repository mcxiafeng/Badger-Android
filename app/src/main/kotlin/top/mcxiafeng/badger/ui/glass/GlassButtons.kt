package top.mcxiafeng.badger.ui.glass

import android.util.Log
import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton as MaterialIconButtonBase
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerShapes
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.designsystem.continuousClip as clip
import top.yukonga.miuix.kmp.basic.Button as MiuixButton
import top.yukonga.miuix.kmp.basic.ButtonColors
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.FloatingActionButton as MiuixFloatingActionButton
import top.yukonga.miuix.kmp.basic.FloatingActionButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton as MiuixIconButton
import top.yukonga.miuix.kmp.basic.IconButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButtonColors
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val GlassIconRadius = 24.dp

/** Half of the 60dp target, so the floating lens keeps its round outline. */
private val FloatingActionRadius = 30.dp

@Composable
private fun Modifier.continuousButton(
    enabled: Boolean = true,
    radius: Dp = GlassButtonTarget,
    floating: Boolean = true,
): Modifier = buttonGlass(radius, enabled, floating = floating).clip(BadgerShapes.rounded(radius))

@Composable
internal fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    cornerRadius: Dp = GlassButtonTarget,
    minWidth: Dp = GlassButtonTarget,
    minHeight: Dp = GlassButtonTarget,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    insideMargin: PaddingValues = ButtonDefaults.InsideMargin,
    interactionSource: MutableInteractionSource? = null,
    indication: Indication? = LocalIndication.current,
    content: @Composable RowScope.() -> Unit,
) {
    val style = LocalGlassStyle.current
    val glass = style.buttonsEnabled
    // 2026-12-03: 缩放/光晕跟"玻璃材质"开关走（用户的"玻璃效果"即此开关），不是按钮形态开关。
    val material = style.materialEnabled
    // Content buttons keep the accent fill in flat mode; only floating chrome flattens to the surface.
    val styledColors = if (glass) ButtonColors(
        Color.Transparent, Color.Transparent, glassButtonForeground(floating = false), colors.disabledContentColor,
    ) else colors
    val feedback = rememberButtonTouchFeedback(glass && enabled)
    MiuixButton(onClick,
        modifier.glassPressFeedback(glass && enabled, cornerRadius, feedback,
            motionEnabled = glass && material, haloEnabled = glass && material)
            .continuousButton(enabled, cornerRadius, floating = false),
        enabled, 0.dp, minWidth, minHeight, styledColors, insideMargin, interactionSource,
        if (material) null else indication) {
        Row(Modifier.buttonPressContentAlpha(feedback), verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

@Composable
internal fun TextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    cornerRadius: Dp = GlassButtonTarget,
    minWidth: Dp = GlassButtonTarget,
    minHeight: Dp = GlassButtonTarget,
    colors: TextButtonColors = ButtonDefaults.textButtonColors(),
    insideMargin: PaddingValues = ButtonDefaults.InsideMargin,
    textStyle: TextStyle? = null,
    interactionSource: MutableInteractionSource? = null,
    indication: Indication? = LocalIndication.current,
) {
    val buttonColors = remember(colors) {
        ButtonColors(colors.color, colors.disabledColor, colors.textColor, colors.disabledTextColor)
    }
    Button(onClick = onClick, modifier = modifier, enabled = enabled, cornerRadius = cornerRadius,
        minWidth = minWidth, minHeight = minHeight, colors = buttonColors, insideMargin = insideMargin,
        interactionSource = interactionSource, indication = indication) {
        Text(text, style = textStyle ?: MiuixTheme.textStyles.button)
    }
}

/**
 * Accepts either an [icon] with [contentDescription] or a trailing content lambda so existing
 * call sites keep their custom artwork. Glass mode unifies the target to 48dp with a circular fill.
 */
@Composable
internal fun IconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    holdDownState: Boolean = false,
    backgroundColor: Color = Color.Unspecified,
    cornerRadius: Dp = Dp.Unspecified,
    minHeight: Dp = Dp.Unspecified,
    minWidth: Dp = Dp.Unspecified,
    icon: ImageVector? = null,
    contentDescription: String? = null,
    iconSize: Dp = GlassButtonIcon,
    content: (@Composable () -> Unit)? = null,
) {
    val glass = LocalGlassStyle.current.buttonsEnabled
    val grouped = LocalGroupedActions.current
    val unified = glass || grouped
    val radius = if (cornerRadius != Dp.Unspecified) cornerRadius
    else if (unified) GlassIconRadius else IconButtonDefaults.CornerRadius
    val resolvedMinWidth = if (minWidth != Dp.Unspecified) minWidth
    else if (unified) GlassButtonTarget else IconButtonDefaults.MinWidth
    val resolvedMinHeight = if (minHeight != Dp.Unspecified) minHeight
    else if (unified) GlassButtonTarget else IconButtonDefaults.MinHeight
    val feedback = rememberButtonTouchFeedback(enabled && (glass || grouped))
    // 2026-12-03: 缩放/光晕跟"玻璃材质"开关走——材质开 = 光晕 + 缩放；材质关 = 无光晕
    // 无缩放，Miuix 原生按压遮罩接管。
    val material = LocalGlassStyle.current.materialEnabled
    // MiuixIconButton remembers its clickable modifier; recreate it when the indication mode
    // changes so toggling the material cannot leave a stale native mask or halo-only clickable.
    key(material && (glass || grouped)) {
        HaloOnlyIndicationScope(material) {
            MiuixIconButton(
                onClick,
                // Grouped toolbar buttons are lit by the group capsule's own halo only; drawing
                // another halo inside each round child reads as a circular mask on top of it.
                modifier.glassPressFeedback(enabled && glass && !grouped, radius, feedback,
                    motionEnabled = material && !grouped, haloEnabled = material && !grouped)
                    .continuousButton(enabled, radius),
                enabled, holdDownState, if (glass) Color.Transparent else backgroundColor,
                0.dp, resolvedMinHeight, resolvedMinWidth,
            ) {
                Box(Modifier.buttonPressContentAlpha(feedback), contentAlignment = Alignment.Center) {
                    GlassButtonContent(enabled) {
                        if (content != null) content()
                        else if (icon != null) Icon(icon, contentDescription, modifier = Modifier.size(iconSize))
                    }
                }
            }
        }
    }
}

@Composable
internal fun FloatingActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    containerColor: Color = MiuixTheme.colorScheme.primary,
    shadowElevation: Dp = FloatingActionButtonDefaults.ShadowElevation,
    minWidth: Dp = FloatingActionButtonDefaults.MinWidth,
    minHeight: Dp = FloatingActionButtonDefaults.MinHeight,
    icon: ImageVector? = null,
    contentDescription: String? = null,
    content: (@Composable () -> Unit)? = null,
) {
    val glass = LocalGlassStyle.current.buttonsEnabled
    // Glass mode drops the Miuix drop shadow: the lens already carries its own rim and glow, and an
    // opaque shadow ring is what made the floating buttons read as flat cards.
    val elevation = if (glass) 0.dp else shadowElevation
    val feedback = rememberButtonTouchFeedback(glass)
    // 2026-12-03: 缩放/光晕跟"玻璃材质"开关走；材质关 = 无光晕无缩放，原生遮罩接管。
    val material = LocalGlassStyle.current.materialEnabled
    HaloOnlyIndicationScope(material) {
        MiuixFloatingActionButton(onClick,
            modifier.glassPressFeedback(glass, FloatingActionRadius, feedback,
                motionEnabled = material, haloEnabled = material)
                .continuousButton(true, FloatingActionRadius),
            shape, if (glass) Color.Transparent else containerColor, elevation, minWidth, minHeight) {
            Box(Modifier.buttonPressContentAlpha(feedback), contentAlignment = Alignment.Center) {
                GlassButtonContent(content = {
                    if (content != null) content()
                    else if (icon != null) Icon(icon, contentDescription, modifier = Modifier.size(GlassButtonIcon))
                })
            }
        }
    }
}

@Composable
internal fun GlassButtonContent(enabled: Boolean = true, content: @Composable () -> Unit) {
    if (LocalGlassStyle.current.buttonsEnabled) {
        val color = if (enabled) glassButtonForeground() else MiuixTheme.colorScheme.disabledOnSurface
        CompositionLocalProvider(LocalContentColor provides color, content = content)
    } else {
        content()
    }
}

private const val BLACK_WHITE_CONTRAST_CROSSOVER = 0.179f

@Composable
internal fun glassButtonForeground(
    classic: Color = MiuixTheme.colorScheme.onSurface,
    underlay: Color = LocalGlassUnderlay.current,
    floating: Boolean = true,
): Color {
    val style = LocalGlassStyle.current
    if (!style.buttonsEnabled) return classic
    val colors = MiuixTheme.colorScheme
    // Flat floating chrome carries the theme accent on the card-colored surface.
    if (floating && !style.materialEnabled) return colors.primary
    val background = if (underlay == Color.Unspecified) colors.surface else underlay
    val approximateFill = style.buttonFill().compositeOver(background)
    return if (approximateFill.luminance() > BLACK_WHITE_CONTRAST_CROSSOVER) Color.Black else Color.White
}

@Composable
internal fun GlassActionText(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = MiuixTheme.textStyles.body1,
    color: Color = MiuixTheme.colorScheme.primary,
    classicPadding: PaddingValues = PaddingValues(),
) {
    val padding = if (LocalGlassStyle.current.buttonsEnabled) {
        PaddingValues(horizontal = BadgerSpacing.sm, vertical = BadgerSpacing.xs)
    } else {
        classicPadding
    }
    val glass = LocalGlassStyle.current.buttonsEnabled
    // 2026-12-03: 缩放/光晕跟"玻璃材质"开关走（enabled 侧 buttonsEnabled 保持原行为）。
    val material = LocalGlassStyle.current.materialEnabled
    val feedback = rememberButtonTouchFeedback(glass)
    Text(text, modifier.glassPressFeedback(glass, GlassButtonTarget, feedback,
        motionEnabled = material, haloEnabled = material)
        .clickable(role = Role.Button, onClick = {
            Log.d("GlassButtonsTester", "Text-only action invoked; glassFeedback=$glass")
            onClick()
        }, interactionSource = remember { MutableInteractionSource() },
            indication = if (material) null else LocalIndication.current)
        .buttonPressContentAlpha(feedback).padding(padding),
        style = style, color = color)
}

/** Material layout compatibility with a halo-only glass action and the same button semantics. */
@Composable
internal fun MaterialIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    if (!LocalGlassStyle.current.buttonsEnabled) {
        MaterialIconButtonBase(onClick, modifier, enabled, content = content)
        return
    }
    val feedback = rememberButtonTouchFeedback(enabled)
    Box(modifier.widthIn(min = GlassButtonTarget).heightIn(min = GlassButtonTarget)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick,
            interactionSource = remember { MutableInteractionSource() },
            indication = if (LocalGlassStyle.current.materialEnabled) null else LocalIndication.current)
        .glassPressFeedback(enabled, GlassIconRadius, feedback,
            motionEnabled = LocalGlassStyle.current.materialEnabled, haloEnabled = LocalGlassStyle.current.materialEnabled)
        .continuousButton(enabled, GlassIconRadius),
        contentAlignment = Alignment.Center) {
        Box(Modifier.buttonPressContentAlpha(feedback), contentAlignment = Alignment.Center, content = { content() })
    }
}
