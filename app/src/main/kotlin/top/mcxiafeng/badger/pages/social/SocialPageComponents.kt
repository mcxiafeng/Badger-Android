package top.mcxiafeng.badger.pages.social

import android.graphics.Color as AndroidColor
import android.graphics.Bitmap
import androidx.core.graphics.ColorUtils
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import top.mcxiafeng.badger.ui.designsystem.continuousClip as clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import top.mcxiafeng.badger.ui.components.PlatformIconPager
import top.mcxiafeng.badger.ui.components.SkeletonBox
import top.mcxiafeng.badger.ui.components.rememberSkeletonDelayVisible
import top.mcxiafeng.badger.ui.designsystem.BadgerAlpha
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.designsystem.BadgerShapes
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.ListPopupDefaults
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.overlay.OverlayListPopup
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.max

private const val CARD_COMPACT_BIO_FONT_SCALE = 1.5f
private const val CARD_TEXT_SAMPLE_GRID = 8
private const val CARD_TEXT_LOG_TAG = "SocialCardContrastTester"

@Composable
internal fun BlueBusinessCard(
    cardBitmap: Bitmap?,
    profileName: String?,
    profileBio: String?,
    profileLoaded: Boolean,
    tapLabel: String? = null,
    onTap: (() -> Unit)? = null,
    showNfcMark: Boolean = false,
    onMenu: (() -> Unit)? = null,
    exchangeFace: (@Composable () -> Unit)? = null,
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(BadgerSpacing.lg).shadow(
            elevation = BadgerSpacing.lg,
            shape = BadgerShapes.Surface,
            clip = false,
            ambientColor = MiuixTheme.colorScheme.primary.copy(alpha = 0.2f),
            spotColor = MiuixTheme.colorScheme.primary.copy(alpha = 0.3f),
        ),
        cornerRadius = BadgerRadius.surface,
        insideMargin = PaddingValues(0.dp),
    ) {
        if (exchangeFace == null) {
            BusinessCardCover(cardBitmap, profileName, profileBio, profileLoaded, tapLabel, onTap,
                showNfcMark, onMenu)
        } else exchangeFace()
    }
}

@Composable
private fun BusinessCardCover(
    cardBitmap: Bitmap?, name: String?, bio: String?, profileLoaded: Boolean,
    tapLabel: String?, onTap: (() -> Unit)?, showNfcMark: Boolean, onMenu: (() -> Unit)?,
) {
    var cardSize by remember { mutableStateOf(IntSize.Zero) }
    val click = if (onTap == null) Modifier else Modifier.combinedClickable(
        role = Role.Button, onClickLabel = tapLabel, onClick = onTap,
        onLongClickLabel = "打开名片操作", onLongClick = onMenu,
    )
    val compactBio = showNfcMark && LocalDensity.current.fontScale > CARD_COMPACT_BIO_FONT_SCALE
    val bioSemantics = if (compactBio && !bio.isNullOrBlank()) Modifier.semantics { contentDescription = bio }
    else Modifier
    Box(
        Modifier.fillMaxWidth().aspectRatio(BadgerSize.SOCIAL_CARD_ASPECT_RATIO)
            .background(MiuixTheme.colorScheme.primary).onSizeChanged { cardSize = it }
            .then(click).then(bioSemantics).testTag("social_business_card"),
    ) {
        if (cardBitmap != null) {
            Image(
                bitmap = cardBitmap.asImageBitmap(), contentDescription = null,
                modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop,
            )
            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = BadgerAlpha.SOCIAL_CARD_IMAGE_SCRIM_ALPHA)))
        }
        BusinessCardText(
            name = name, bio = if (compactBio) null else bio, profileLoaded = profileLoaded,
            cardBitmap = cardBitmap, cardSize = cardSize,
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(BadgerSpacing.xl),
        )
        if (showNfcMark) {
            BusinessCardNfcMark(cardBitmap, cardSize, Modifier.align(AbsoluteAlignment.TopRight).padding(BadgerSpacing.xl))
        }
    }
}

@Composable
private fun BusinessCardNfcMark(bitmap: Bitmap?, cardSize: IntSize, modifier: Modifier = Modifier) {
    val background = MiuixTheme.colorScheme.primary
    val inset = with(LocalDensity.current) { BadgerSpacing.xl.toPx() }
    var markSize by remember { mutableStateOf(IntSize.Zero) }
    val foreground = remember(bitmap, background, cardSize, markSize, inset) {
        businessCardTextColor(bitmap, background, cardSize, markSize.height, inset, topRightWidthPx = markSize.width)
    }
    Row(
        modifier.testTag("social_card_nfc_mark").onSizeChanged { markSize = it }
            .semantics { stateDescription = "NFC 已开启" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NFC_MARK_ICON_GAP),
    ) {
        Icon(Icons.Filled.Nfc, contentDescription = null, tint = foreground, modifier = Modifier.size(NFC_MARK_ICON_SIZE))
        Text("NFC", style = MiuixTheme.textStyles.footnote1, color = foreground, maxLines = 1)
    }
}

@Composable
internal fun BusinessCardMenu(
    show: Boolean,
    onDismiss: () -> Unit,
    onWrite: (() -> Unit)?,
    onViewProfile: (() -> Unit)?,
    onPickBackground: (() -> Unit)?,
    hasBackground: Boolean,
) {
    OverlayListPopup(
        show = show,
        alignment = PopupPositionProvider.Align.TopStart,
        popupPositionProvider = ListPopupDefaults.ContextMenuPositionProvider,
        onDismissRequest = onDismiss,
    ) {
        ListPopupColumn {
            if (onPickBackground != null) {
                CardMenuItem(if (hasBackground) "更换名片背景" else "设置名片背景") {
                    onDismiss()
                    onPickBackground()
                }
            }
            if (onWrite != null) CardMenuItem("写入 NFC 标签") {
                onDismiss()
                onWrite()
            }
            if (onViewProfile != null) CardMenuItem("查看名片") {
                onDismiss()
                onViewProfile()
            }
        }
    }
}

@Composable
private fun CardMenuItem(label: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().sizeIn(minHeight = BadgerSize.minimumTouchTarget)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = BadgerSpacing.lg),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(label, style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.onSurface)
    }
}

@Composable
internal fun CardTextAction(label: String, onClick: () -> Unit, emphasized: Boolean = false, enabled: Boolean = true) {
    val colors = MiuixTheme.colorScheme
    Box(
        Modifier.sizeIn(minWidth = BadgerSize.minimumTouchTarget, minHeight = BadgerSize.minimumTouchTarget)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = BadgerSpacing.sm),
        contentAlignment = Alignment.Center,
    ) {
        val color = when {
            !enabled -> colors.disabledOnSurface
            emphasized -> colors.primary
            else -> colors.onSurfaceVariantSummary
        }
        Text(label, style = MiuixTheme.textStyles.subtitle, color = color, textAlign = TextAlign.Center)
    }
}

@Composable
private fun BusinessCardText(
    name: String?, bio: String?, cardBitmap: Bitmap?, cardSize: IntSize,
    profileLoaded: Boolean, modifier: Modifier = Modifier,
) {
    if (!profileLoaded) {
        // 资料未到达：延迟窗口内留白，超时才亮骨架，避免快速 Room 查询闪屏
        if (rememberSkeletonDelayVisible()) {
            Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(BadgerSpacing.xs)) {
                SkeletonBox(
                    modifier = Modifier
                        .width(CARD_NAME_SKELETON_WIDTH)
                        .height(CARD_NAME_SKELETON_HEIGHT)
                        .clip(RoundedCornerShape(BadgerRadius.chip)),
                    color = MiuixTheme.colorScheme.onPrimary.copy(alpha = CARD_SKELETON_ALPHA)
                )
                SkeletonBox(
                    modifier = Modifier
                        .width(CARD_BIO_SKELETON_WIDTH)
                        .height(CARD_BIO_SKELETON_HEIGHT)
                        .clip(RoundedCornerShape(BadgerRadius.chip)),
                    color = MiuixTheme.colorScheme.onPrimary.copy(alpha = CARD_SKELETON_ALPHA)
                )
            }
        }
        return
    }
    val background = MiuixTheme.colorScheme.primary
    val inset = with(LocalDensity.current) { BadgerSpacing.xl.toPx() }
    var textSize by remember { mutableStateOf(IntSize.Zero) }
    val foreground = remember(cardBitmap, background, cardSize, textSize, inset) {
        businessCardTextColor(cardBitmap, background, cardSize, textSize.height, inset)
    }
    Column(modifier = modifier.onSizeChanged { textSize = it }, horizontalAlignment = Alignment.Start) {
        Text(
            text = name.orEmpty(),
            modifier = Modifier.testTag("social_business_card_name"),
            style = MiuixTheme.textStyles.title2,
            color = foreground,
            textAlign = TextAlign.Start,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!bio.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(BadgerSpacing.xs))
            Text(
                text = bio,
                modifier = Modifier.testTag("social_business_card_signature"),
                style = MiuixTheme.textStyles.body2,
                color = foreground.copy(alpha = BadgerAlpha.AVATAR_TEXT_ALPHA),
                textAlign = TextAlign.Start,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Only visible photo pixels and the card's own scrim determine the foreground, never onPrimary. */
internal fun businessCardTextColor(
    bitmap: Bitmap?, background: Color, viewport: IntSize, textHeightPx: Int, insetPx: Float,
    topRightWidthPx: Int? = null,
): Color {
    if (bitmap == null) {
        val foreground = contrastingCardText(background.toArgb())
        Log.d(CARD_TEXT_LOG_TAG, "Card text uses actual solid fill; lightText=${foreground == Color.White}")
        return foreground
    }
    if (bitmap.isRecycled) {
        Log.w(CARD_TEXT_LOG_TAG, "Background unavailable for sampling; fixed white fallback")
        return Color.White
    }
    var readable: Bitmap? = null
    return try {
        readable = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
        val source = checkNotNull(readable) { "Cannot read card background pixels" }
        val foreground = contrastingCardText(sampleCardTextBackground(source, background, viewport, textHeightPx, insetPx, topRightWidthPx))
        Log.d(CARD_TEXT_LOG_TAG, "Card text sampled after crop/scrim; lightText=${foreground == Color.White}; viewport=$viewport; textHeightPx=$textHeightPx")
        foreground
    } catch (error: Exception) {
        Log.e(CARD_TEXT_LOG_TAG, "Card contrast sampling failed; fixed white fallback", error)
        Color.White
    } finally {
        // Only the temporary software copy belongs to this calculation; never recycle the displayed image.
        if (readable !== bitmap) readable?.recycle()
    }
}

private fun contrastingCardText(background: Int): Color =
    if (ColorUtils.calculateContrast(AndroidColor.BLACK, background) >=
        ColorUtils.calculateContrast(AndroidColor.WHITE, background)) Color.Black else Color.White

private fun sampleCardTextBackground(
    bitmap: Bitmap, background: Color, viewport: IntSize, textHeightPx: Int, insetPx: Float, topRightWidthPx: Int?,
): Int {
    val width = viewport.width.takeIf { it > 0 } ?: bitmap.width
    val height = viewport.height.takeIf { it > 0 } ?: bitmap.height
    val right = (width - insetPx).coerceAtLeast(insetPx)
    val region = when {
        topRightWidthPx != null -> Rect((right - topRightWidthPx).coerceAtLeast(insetPx), insetPx,
            right, (insetPx + textHeightPx).coerceIn(insetPx, height.toFloat().coerceAtLeast(insetPx)))
        viewport != IntSize.Zero && textHeightPx > 0 ->
            Rect(insetPx, (height - insetPx - textHeightPx).coerceAtLeast(0f), right, height - insetPx)
        else -> Rect(0f, height * 2f / 3f, width.toFloat(), height.toFloat())
    }
    val scale = max(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
    val scrim = Color.Black.copy(alpha = BadgerAlpha.SOCIAL_CARD_IMAGE_SCRIM_ALPHA).toArgb()
    val fill = background.toArgb()
    var red = 0
    var green = 0
    var blue = 0
    repeat(CARD_TEXT_SAMPLE_GRID) { row ->
        repeat(CARD_TEXT_SAMPLE_GRID) { column ->
            val x = region.left + region.width * (column + 0.5f) / CARD_TEXT_SAMPLE_GRID
            val y = region.top + region.height * (row + 0.5f) / CARD_TEXT_SAMPLE_GRID
            val sourceX = ((x - width / 2f) / scale + bitmap.width / 2f).toInt().coerceIn(0, bitmap.width - 1)
            val sourceY = ((y - height / 2f) / scale + bitmap.height / 2f).toInt().coerceIn(0, bitmap.height - 1)
            val pixel = ColorUtils.compositeColors(scrim, ColorUtils.compositeColors(bitmap.getPixel(sourceX, sourceY), fill))
            red += AndroidColor.red(pixel)
            green += AndroidColor.green(pixel)
            blue += AndroidColor.blue(pixel)
        }
    }
    val count = CARD_TEXT_SAMPLE_GRID * CARD_TEXT_SAMPLE_GRID
    return AndroidColor.rgb(red / count, green / count, blue / count)
}

/**
 * 平台选择卡片
 *
 * Pager 轮选交互：选中的平台默认停在卡片中间（居中页），点击侧边图标或左右滑动切换；
 * 居中平台图标以主题色高亮，代表当前选中（二维码/NFC 使用该平台）。
 * 最后一页是"+"添加入口，作为普通页可停留（居中显示，无回弹）；
 * 无平台时该页是唯一内容，自然居中。
 *
 * @param platforms 平台列表 (fieldKey, entry)
 * @param selectedPlatformIndex 当前选中的平台索引
 * @param onSelectPlatform 选择平台回调
 * @param onAddPlatform 添加平台回调（点击"+"时触发）
 */
@Composable
fun PlatformIconsCard(
    platforms: List<Pair<String, *>>,
    selectedPlatformIndex: Int,
    pagerState: PagerState,
    onSelectPlatform: (Int) -> Unit,
    onAddPlatform: () -> Unit
) {
    val pageCount = platforms.size + 1
    val currentSelected by rememberUpdatedState(selectedPlatformIndex)
    val currentOnSelect by rememberUpdatedState(onSelectPlatform)

    // 与上方名片共用 PagerState。仅外部选择不一致时校正，避免打断用户正在进行的翻页。
    LaunchedEffect(selectedPlatformIndex, pageCount) {
        val target = selectedPlatformIndex.coerceIn(0, pageCount - 1)
        if (pagerState.currentPage != target) pagerState.requestScrollToPage(target)
    }
    // 视觉内容跟随 currentPage；二维码/NFC 目标在停稳后更新，不为中途经过的页更新短链。
    LaunchedEffect(pagerState, platforms.size) {
        snapshotFlow { pagerState.settledPage to pagerState.isScrollInProgress }.collect { (page, scrolling) ->
            if (!scrolling && page in platforms.indices && page != currentSelected) {
                Log.d("SocialPageTester", "Platform settled: index=$page")
                currentOnSelect(page)
            }
        }
    }

    val platformKeys = remember(platforms) { platforms.map { it.first } }
    PlatformIconPager(
        platformKeys = platformKeys,
        pagerState = pagerState,
        modifier = Modifier.padding(horizontal = BadgerSpacing.lg),
        pagerModifier = Modifier.testTag("social_platform_pager"),
        onAddPlatform = {
            Log.d("SocialPageTester", "Opened add platform from carousel")
            onAddPlatform()
        },
    )
}

/** 名片卡骨架块在 primary 底色上的覆盖透明度 */
private const val CARD_SKELETON_ALPHA = 0.3f

/** 名片右上角 NFC 角标：图标与 footnote1 文字同排的视觉尺寸 */
private val NFC_MARK_ICON_SIZE = 14.dp
private val NFC_MARK_ICON_GAP = 2.dp

private val CARD_NAME_SKELETON_WIDTH = 120.dp
private val CARD_NAME_SKELETON_HEIGHT = 26.dp
private val CARD_BIO_SKELETON_WIDTH = 180.dp
private val CARD_BIO_SKELETON_HEIGHT = 14.dp

/** 平台卡骨架与真实 PlatformIconPager（40dp 图标行）同构 */
private val PLATFORM_SKELETON_ICON_SIZE = 40.dp
private val PLATFORM_SKELETON_LABEL_WIDTH = 28.dp
private val PLATFORM_SKELETON_LABEL_HEIGHT = 14.dp
private val PLATFORM_SKELETON_ICON_SPACING = 6.dp

/**
 * 平台选择卡片骨架：profile 到达前占住卡片高度，避免平台卡整块缺失后突然插入。
 */
@Composable
internal fun PlatformPagerSkeleton(modifier: Modifier = Modifier) {
    if (!rememberSkeletonDelayVisible()) return
    Card(modifier = modifier.fillMaxWidth(), insideMargin = PaddingValues(vertical = BadgerSpacing.sm)) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(PLATFORM_SKELETON_ICON_SPACING)
        ) {
            SkeletonBox(Modifier.size(PLATFORM_SKELETON_ICON_SIZE).clip(CircleShape))
            SkeletonBox(
                Modifier
                    .width(PLATFORM_SKELETON_LABEL_WIDTH)
                    .height(PLATFORM_SKELETON_LABEL_HEIGHT)
                    .clip(RoundedCornerShape(BadgerRadius.chip))
            )
        }
    }
}
