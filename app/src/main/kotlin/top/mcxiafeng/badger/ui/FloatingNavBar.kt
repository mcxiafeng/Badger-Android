package top.mcxiafeng.badger.ui

import android.util.Log
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.mcxiafeng.badger.ui.designsystem.BadgerNavIndicator
import top.mcxiafeng.badger.ui.designsystem.BadgerShapes
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.designsystem.BadgerTouchFeedback
import top.mcxiafeng.badger.ui.designsystem.addG2RoundRect
import top.mcxiafeng.badger.ui.glass.GLASS_OUTLINE_MID_ALPHA
import top.mcxiafeng.badger.ui.glass.GlassGlowOutset
import top.mcxiafeng.badger.ui.glass.GlassOpticalParameters
import top.mcxiafeng.badger.ui.glass.GlassOutlineWidth
import top.mcxiafeng.badger.ui.glass.GlassStyle
import top.mcxiafeng.badger.ui.glass.LocalGlassStyle
import top.mcxiafeng.badger.ui.glass.glassSurface
import top.mcxiafeng.badger.ui.glass.recordGlassBackdrop
import top.mcxiafeng.badger.ui.glass.rememberGlassBackdrop
import top.mcxiafeng.badger.ui.navigation.MainTab
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

private const val TAG = "FloatingNavBarTester"
private const val TOUCH_GLOW_VISIBLE_MIN = 0.01f
/** Masked content finishes its shrink a frame before the capsule lands, like the lens outline. */
private const val MASK_RECOVERY_LEAD_MS = 16

/** Flat mode keeps the floating bar lifted with one soft omnidirectional shadow (2026-12-04). */
private val FlatBarShadowElevation = 10.dp
private const val FLAT_BAR_SHADOW_AMBIENT_ALPHA = 0.14f
private const val FLAT_BAR_SHADOW_SPOT_ALPHA = 0.22f

private val BarMinHeight = 72.dp
private val TabIconSize = 22.dp

/** Keep the visible capsule edges aligned with the todo rows' outer padding. */
private val BarEndTrim = 0.dp

/** 主页面内容和浮动操作按钮需要预留的高度，系统栏由 Scaffold 避让。 */
val LocalFloatingBarBottomPadding = staticCompositionLocalOf { 0.dp }

internal val FloatingNavBarMinBottomPadding = BarMinHeight + BadgerSpacing.lg + BadgerSpacing.md

@Composable
internal fun FloatingNavBar(
    modifier: Modifier = Modifier,
    pagerState: PagerState? = null,
    indicatorState: FloatingTabIndicator? = null,
) {
    val scope = rememberCoroutineScope()
    val direction = LocalLayoutDirection.current
    val currentPage = pagerState?.currentPage ?: MainTab.MY_CARD.ordinal
    val style = LocalGlassStyle.current
    val animated = style.materialEnabled
    val indicator = indicatorState ?: remember(pagerState, animated) { FloatingTabIndicator(currentPage, scope, effectsEnabled = animated) }
    val backdrop = rememberGlassBackdrop(Color.Transparent)
    LaunchedEffect(animated) {
        Log.d(TAG, "Floating bar barPressFeedback=$animated; positionTracking=true; outline=false; solidAccentAlpha=${BadgerNavIndicator.SOLID_FILL_ALPHA}; sideMarginDp=${BadgerSpacing.xl.value}")
    }
    SideEffect { indicator.settleTo(currentPage) }
    LaunchedEffect(backdrop) {
        Log.d(TAG, "Bar shadow=0; indicator source=barAndIcons; indicatorIdle=${BadgerNavIndicator.IDLE_FILL_ALPHA}; activeFill=0; pressedScale=${BadgerNavIndicator.PRESSED_SCALE}; pointerBufferMs=${BadgerNavIndicator.POINTER_BUFFER_MS}; idleScale=91%; accentClip=indicatorBounds; deformation=none; endpointCenters=idleTabCenters; durationMs=${BadgerMotion.DURATION_INDICATOR}; barLens=${GlassOpticalParameters.BottomBar}")
    }
    LaunchedEffect(Unit) {
        Log.d(TAG, "Bar pointer light removed; outlineAlphaMid=$GLASS_OUTLINE_MID_ALPHA; outlineWidthDp=${GlassOutlineWidth.value}; blendMode=Plus")
    }
    val gestures = if (pagerState == null) Modifier else Modifier
        .observeTabPress(pagerState, indicator, direction)
        .selectTabByDrag(pagerState, indicator, direction)
    val feedback = Modifier.observeBarFollow(indicator).graphicsLayer {
        scaleX = if (animated) indicator.barFeedback.scale.value else 1f
        scaleY = scaleX
        translationX = indicator.barFollow.translation.value
    }

    BoxWithConstraints(modifier.padding(start = BadgerSpacing.xl, end = BadgerSpacing.xl)
        .indicatorClearance().fillMaxWidth().then(feedback)) {
        val inset = with(LocalDensity.current) {
            navTrackInsetPx(constraints.maxWidth, ceil(BadgerSize.minimumTouchTarget.toPx()).toInt(),
                BadgerSpacing.xs.roundToPx()).toDp()
        }
        LaunchedEffect(inset) { Log.d(TAG, "Centered tab cluster; trackInsetDp=${inset.value}; barEndTrimDp=${BarEndTrim.value}; iconLabelGapDp=${BadgerNavIndicator.iconLabelGap.value}") }
        // Flat material has no glass lens, so the floating bar gets a visible all-direction shadow.
        // It sits OUTSIDE the backdrop recording layer, otherwise the recording clips it away.
        val flatShadow = if (animated) Modifier else Modifier.shadow(
            elevation = FlatBarShadowElevation,
            shape = BadgerShapes.Capsule,
            clip = false,
            ambientColor = Color.Black.copy(alpha = FLAT_BAR_SHADOW_AMBIENT_ALPHA),
            spotColor = Color.Black.copy(alpha = FLAT_BAR_SHADOW_SPOT_ALPHA),
        )
        // The source includes the bar and its icons; the selection is a separate, later overlay.
        val recording = if (backdrop == null) Modifier else Modifier.recordGlassBackdrop(backdrop)
        FloatingNavTabs(pagerState, indicator,
            Modifier.then(flatShadow).then(recording).navBarSurface(BarEndTrim), gestures, scope, inset)
        Box(Modifier.matchParentSize().padding(horizontal = inset, vertical = BadgerSpacing.xs).slidingTabIndicator(indicator, backdrop))
        // 2026-12-04 user spec: the selection capsule is a mask. Inside its shape the tab content
        // is already 13% larger and accent-coloured; outside it stays exactly as drawn underneath.
        if (animated) {
            Box(Modifier.matchParentSize().padding(horizontal = inset, vertical = BadgerSpacing.xs)) {
                FloatingNavAccentMask(indicator, direction)
            }
        }
    }
}

/** Remove the base tab glyphs inside the capsule so only the accent copy remains visible there. */
private fun Modifier.tabContentExclusion(indicator: FloatingTabIndicator, direction: LayoutDirection): Modifier =
    drawWithContent {
        val path = Path().apply { addG2RoundRect(indicator.bounds(size, direction)) }
        clipPath(path, clipOp = ClipOp.Difference) { this@drawWithContent.drawContent() }
    }

/** Accent/magnified copy of the tab row, clipped to the selection capsule's live bounds. */
@Composable
private fun FloatingNavAccentMask(indicator: FloatingTabIndicator, direction: LayoutDirection) {
    val accent = MiuixTheme.colorScheme.primary
    // Release starts the shrink immediately; it completes a frame before the capsule lands.
    val active = indicator.contentActive
    val contentScale by animateFloatAsState(
        if (active) BadgerNavIndicator.ACTIVE_CONTENT_SCALE else 1f,
        tween(
            if (active) BadgerMotion.DURATION_INDICATOR else BadgerMotion.DURATION_INDICATOR - MASK_RECOVERY_LEAD_MS,
            easing = FastOutSlowInEasing,
        ),
        label = "navMaskContentScale",
    )
    Row(
        modifier = Modifier.fillMaxSize()
            .clearAndSetSemantics { }
            .drawWithContent {
                val path = Path().apply { addG2RoundRect(indicator.bounds(size, direction)) }
                clipPath(path) { this@drawWithContent.drawContent() }
            },
    ) {
        MainTab.entries.forEach { tab ->
            FloatingNavTabContent(
                tab = tab,
                tint = accent,
                contentScale = contentScale,
                modifier = Modifier.weight(1f).fillMaxHeight().padding(BadgerSpacing.xs),
            )
        }
    }
}

internal fun navTrackInsetPx(width: Int, minimumTarget: Int, desiredInset: Int): Int =
    minOf(desiredInset, ((width - minimumTarget * MainTab.entries.size) / 2).coerceAtLeast(0))

private fun Modifier.indicatorClearance(): Modifier = layout { measurable, constraints ->
    val minimumTop = BadgerSpacing.md.roundToPx()
    val minimumBottom = BadgerSpacing.lg.roundToPx()
    val content = measurable.measure(constraints.offset(vertical = -minimumTop - minimumBottom))
    val trackHeight = (content.height - BadgerSpacing.xs.roundToPx() * 2).coerceAtLeast(0)
    // The capsule enlarges to 150% on press, so the clearance follows idle × press × bar feedback.
    val largestHeight = trackHeight * BadgerNavIndicator.IDLE_SCALE *
        BadgerNavIndicator.PRESSED_SCALE * BadgerTouchFeedback.NAV_PRESSED_SCALE
    val overflow = ceil(((largestHeight - content.height) / 2f).coerceAtLeast(0f) + GlassGlowOutset.toPx()).toInt()
    val top = maxOf(minimumTop, overflow)
    val bottom = maxOf(minimumBottom, overflow)
    layout(content.width, constraints.constrainHeight(content.height + top + bottom)) { content.placeRelative(0, top) }
}

@Composable
private fun FloatingNavTabs(
    pagerState: PagerState?, indicator: FloatingTabIndicator, surface: Modifier,
    gestures: Modifier, scope: CoroutineScope, horizontalInset: Dp,
) {
    val currentPage = pagerState?.currentPage ?: MainTab.MY_CARD.ordinal
    val animated = LocalGlassStyle.current.materialEnabled
    val direction = LocalLayoutDirection.current
    LaunchedEffect(indicator, animated) {
        Log.d(TAG, "Tab content mask=$animated; scale=${BadgerNavIndicator.ACTIVE_CONTENT_SCALE}; insideAccent=true")
    }
    val touch = if (animated) Modifier.tabTouchGlow(indicator, horizontalInset)
        .observeBarTouch(indicator, horizontalInset) else Modifier
    // With the mask active, the base glyphs are removed inside the capsule and the single accent
    // copy is drawn on top of the indicator; otherwise base + accent would ghost each other.
    val contentExclusion = if (animated) Modifier.tabContentExclusion(indicator, direction) else Modifier
    Row(Modifier.fillMaxWidth().heightIn(min = BarMinHeight).height(IntrinsicSize.Min)
        .then(surface).then(touch)
        .padding(horizontal = horizontalInset, vertical = BadgerSpacing.xs)
        .then(contentExclusion)
        .selectableGroup().then(gestures)) {
        MainTab.entries.forEach { tab ->
            val onClick: (() -> Unit)? = pagerState?.let { pager ->
                { selectTab(pager, indicator, tab.ordinal, scope, animated) }
            }
            FloatingNavTab(tab, tab.ordinal == currentPage, onClick)
        }
    }
}

private fun selectTab(pager: PagerState, indicator: FloatingTabIndicator, page: Int, scope: CoroutineScope, animated: Boolean) {
    Log.d(TAG, "点按切换主标签 ${MainTab.entries[page].name}; material=$animated; positionTracking=true")
    if (page == pager.currentPage && !pager.isScrollInProgress) return
    val sequence = indicator.beginTap(page)
    scope.launch {
        try {
            pager.animateScrollToPage(page, animationSpec = tween(BadgerMotion.DURATION_INDICATOR, easing = FastOutSlowInEasing))
        } finally {
            indicator.finishTap(sequence, pager.currentPage)
        }
    }
}

/**
 * Bottom bar fill opacity, owned by the bar rather than the shared [GLASS_FILL_ALPHA]: the wide
 * capsule still read too heavy at the shared 39%, so glass mode renders it at 15% in both light
 * and dark themes while every other glass surface keeps the shared value (2026-12-01 request).
 */
internal const val NAV_BAR_FILL_ALPHA = 0.15f

/** Both themes draw the same neutral tint; only the base colour flips with the theme. */
internal fun navBarTint(style: GlassStyle): Color =
    (if (style.dark) Color.White else Color.Black).copy(alpha = NAV_BAR_FILL_ALPHA)

/** Bar capsule bounds, trimmed horizontally so both ends meet the idle selection edges. */
private fun barBounds(size: Size, trimPx: Float): RoundRect {
    val width = (size.width - trimPx * 2f).coerceAtLeast(0f)
    return RoundRect(trimPx, 0f, trimPx + width, size.height, CornerRadius(minOf(width, size.height) / 2f))
}

@Composable
private fun Modifier.navBarSurface(horizontalTrim: Dp): Modifier {
    val style = LocalGlassStyle.current
    val colors = MiuixTheme.colorScheme
    val tint = navBarTint(style)
    LaunchedEffect(style.dark, tint, style.materialEnabled) {
        Log.d(TAG, "Bar surface tint; dark=${style.dark}; alpha=${tint.alpha}; pressScale=${BadgerTouchFeedback.NAV_PRESSED_SCALE}; flatShadowDp=${if (style.materialEnabled) 0f else FlatBarShadowElevation.value}")
    }
    return if (style.enabled) {
        // The bar carries its own stronger lens (2026-12-02): it is the largest glass surface on
        // screen and floats over scrolling content, so it takes the extra depth and bend alone —
        // the smaller long capsules keep the global recipe.
        glassSurface(BarMinHeight, tint, colors.surface,
            bounds = { barBounds(size, horizontalTrim.toPx()) },
            opticalParameters = { GlassOpticalParameters.BottomBar })
    } else {
        // Classic bar keeps its opaque card fill but no longer draws a hairline outline.
        drawWithCache {
            val path = Path().apply { addG2RoundRect(barBounds(size, horizontalTrim.toPx())) }
            val fill = colors.surfaceContainer
            onDrawBehind { drawPath(path, fill) }
        }
    }
}

/**
 * The complete capsule observes touches without consuming child clicks or drag gestures. Pointer
 * positions arrive in the padded tab-track space, so shift them onto the bar before feeding the
 * touch glow.
 */
private fun Modifier.observeBarTouch(indicator: FloatingTabIndicator, trackInset: Dp): Modifier =
    pointerInput(indicator, trackInset) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val inset = Offset(trackInset.toPx(), BadgerSpacing.xs.toPx())
            indicator.glowAt(down.position - inset)
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    indicator.moveGlow(change.position - inset)
                    if (!change.pressed) break
                }
            } finally {
                indicator.glowOff()
            }
        }
    }

/**
 * Touch halo on the bar surface: above the icons, below the selection overlay, clipped to the
 * capsule. The glow point arrives in the padded tab-track space, so shift it onto the bar.
 */
private fun Modifier.tabTouchGlow(indicator: FloatingTabIndicator, trackInset: Dp): Modifier = drawWithContent {
    drawContent()
    val strength = indicator.touchGlow.value
    val rawPoint = indicator.glowPoint
    if (strength > TOUCH_GLOW_VISIBLE_MIN && rawPoint != Offset.Unspecified) {
        val point = rawPoint + Offset(trackInset.toPx(), BadgerSpacing.xs.toPx())
        val path = Path().apply { addG2RoundRect(barBounds(size, BarEndTrim.toPx())) }
        clipPath(path) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = strength * BadgerNavIndicator.TOUCH_GLOW_ALPHA),
                        Color.Transparent,
                    ),
                    center = point,
                    radius = size.height * BadgerNavIndicator.TOUCH_GLOW_RADIUS_FACTOR,
                ),
                blendMode = BlendMode.Plus,
            )
        }
    }
}

@Composable
private fun RowScope.FloatingNavTab(
    tab: MainTab,
    selected: Boolean,
    onClick: (() -> Unit)?,
) {
    val colors = MiuixTheme.colorScheme
    val material = LocalGlassStyle.current.materialEnabled
    // Glass material leaves the base row neutral: accent/enlargement come from the clipped mask.
    // Flat material keeps the plain Miuix selected colour and no scaling.
    val baseTint by animateColorAsState(
        if (!material && selected) colors.primary else colors.onSurfaceVariantSummary,
        tween(BadgerMotion.DURATION_INDICATOR, easing = FastOutSlowInEasing),
        label = "navTabTint",
    )
    val selection = if (onClick == null) Modifier else {
        val interactions = remember { MutableInteractionSource() }
        val focused by interactions.collectIsFocusedAsState()
        Modifier.selectable(
            selected = selected,
            interactionSource = interactions,
            // The bar owns its press language; a rectangular per-slot Miuix mask is never desired.
            indication = null,
            role = Role.Tab,
            onClick = onClick,
        ).then(if (focused) Modifier.border(Dp.Hairline, colors.primary, BadgerShapes.Capsule) else Modifier)
    }
    FloatingNavTabContent(
        tab = tab,
        tint = baseTint,
        contentScale = 1f,
        modifier = Modifier.weight(1f).fillMaxHeight().then(selection).padding(BadgerSpacing.xs),
    )
}

@Composable
private fun FloatingNavTabContent(
    tab: MainTab,
    tint: Color,
    contentScale: Float,
    modifier: Modifier,
) {
    Column(
        modifier = modifier.graphicsLayer {
            scaleX = contentScale
            scaleY = contentScale
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(BadgerNavIndicator.iconLabelGap, Alignment.CenterVertically),
    ) {
        Icon(tab.icon, contentDescription = null, tint = tint, modifier = Modifier.size(TabIconSize))
        Text(tab.label, style = MiuixTheme.textStyles.footnote1, textAlign = TextAlign.Center, color = tint)
    }
}

/** Observe before the graphics transform so the follow never feeds back into pointer coordinates. */
private fun Modifier.observeBarFollow(indicator: FloatingTabIndicator): Modifier = pointerInput(indicator) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        indicator.barFollow.start(down.position.x)
        var following = false
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                if (abs(change.position.x - down.position.x) > viewConfiguration.touchSlop) following = true
                if (following) indicator.barFollow.move(change.position.x, BadgerTouchFeedback.dragFollowLimit.toPx())
            }
        } finally {
            indicator.barFollow.release()
        }
    }
}

private fun Modifier.observeTabPress(
    pager: PagerState, indicator: FloatingTabIndicator, direction: LayoutDirection,
): Modifier = pointerInput(pager, indicator, direction) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val position = pointerTabPosition(down.position.x, size.width.toFloat(), direction)
        val page = position.roundToInt().coerceIn(MainTab.entries.indices)
        indicator.press(page, pager.currentPage, position)
        var released = false
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    released = true
                    if (indicator.dragPage != null) indicator.trackPointer(pointerTabPosition(change.position.x, size.width.toFloat(), direction))
                    break
                }
                indicator.trackPointer(pointerTabPosition(change.position.x, size.width.toFloat(), direction))
            }
        } finally {
            indicator.releasePress(pager.currentPage, deferToClick = released)
        }
    }
}

private fun Modifier.selectTabByDrag(
    pagerState: PagerState,
    indicator: FloatingTabIndicator,
    layoutDirection: LayoutDirection,
): Modifier = pointerInput(pagerState, indicator, layoutDirection) {
    try {
        detectHorizontalDragGestures(
            onHorizontalDrag = { change, _ ->
                indicator.dragTo(pointerTabPosition(change.position.x, size.width.toFloat(), layoutDirection))
            },
            onDragEnd = {
                val page = indicator.dragPage ?: return@detectHorizontalDragGestures
                Log.d(TAG, "拖动切换主标签 ${MainTab.entries[page].name}")
                pagerState.requestScrollToPage(page)
                indicator.finishDrag(page)
            },
            onDragCancel = { indicator.finishDrag(pagerState.currentPage) },
        )
    } finally {
        indicator.finishDrag(pagerState.currentPage)
    }
}

private val ClassicBarHeight = 64.dp
private val ClassicIconSize = 26.dp
private val ClassicIconGap = 2.dp
private val ClassicLabelSize = 12.sp
private const val CLASSIC_PRESSED_ALPHA = 0.6f

@Composable
fun RowScope.NavBarItem(
    title: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val isPressed by interactions.collectIsPressedAsState()
    val colors = MiuixTheme.colorScheme
    val baseTint by animateColorAsState(
        if (selected) colors.primary else colors.onSurfaceVariantSummary,
        tween(BadgerMotion.DURATION_FAST, easing = FastOutSlowInEasing),
        label = "classicNavTint",
    )
    val tint = if (isPressed) baseTint.copy(alpha = CLASSIC_PRESSED_ALPHA) else baseTint

    Column(
        modifier = Modifier
            .height(ClassicBarHeight)
            .weight(1f)
            .selectable(selected = selected, interactionSource = interactions, indication = null,
                role = Role.Tab, onClick = {
                    Log.d(TAG, "点按经典主标签 $title")
                    onClick()
                })
            .padding(horizontal = BadgerSpacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Image(
            imageVector = icon,
            contentDescription = title,
            modifier = Modifier.size(ClassicIconSize),
            colorFilter = ColorFilter.tint(tint),
        )
        Spacer(modifier = Modifier.height(ClassicIconGap))
        Text(
            text = title,
            color = tint,
            textAlign = TextAlign.Center,
            fontSize = ClassicLabelSize,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}
