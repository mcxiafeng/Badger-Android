package top.mcxiafeng.badger.ui.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Badger 设计 token（移植自 dev 分支 shared/ui/designsystem/BadgerDesignTokens）。
 * 与 [docs/ui-spec.md] 的视觉语义保持一致；后续服务器相关页面移植共用。
 */
object BadgerSpacing {
    val xs: Dp = 4.dp
    val sm: Dp = 8.dp
    val md: Dp = 12.dp
    val lg: Dp = 16.dp
    val xl: Dp = 24.dp

    val cardPadding: Dp = 16.dp
    val cardGap: Dp = 12.dp
    val coverAvatarGap: Dp = 12.dp
    val scrollContentTopGap: Dp = 3.dp
    val settingsContentTopOffset: Dp = 5.dp
    val menuAnchorGap: Dp = 8.dp
}

object BadgerDesignUnits {
    const val PER_DP = 3.5f

    /** 2026-12-01 卡片圆角逐轮调整：≈20.86 → 24 → 48 → 32dp（当前）；112px / 3.5 = 32dp。 */
    const val SURFACE_CORNER_PX = 112f

    /** 2026-12-03 对话框圆角从 ≈46.86dp 调到 60dp；157.5px / 2.625 = 60dp。 */
    const val MENU_CORNER_PX = 157.5f
    const val MENU_REFERENCE_DENSITY = 2.625f
}

object BadgerRadius {
    /** 所有卡片的统一圆角（2026-12-01 试验值 32dp，经 24/48 两轮后收敛）。 */
    val surface: Dp = (BadgerDesignUnits.SURFACE_CORNER_PX / BadgerDesignUnits.PER_DP).dp

    /** 对话框圆角（2026-12-03 从 ≈46.86dp 调到 60dp）。 */
    val menu: Dp = (BadgerDesignUnits.MENU_CORNER_PX / BadgerDesignUnits.MENU_REFERENCE_DENSITY).dp
    val chip: Dp = 8.dp
    val inner: Dp = 12.dp

    /** 卡片圆角与 surface 统一（2026-12-01 试验值 32dp，前一版 48dp）。 */
    val card: Dp = 32.dp
    val large: Dp = 24.dp

    /** Single icon size for every glass control so toolbar and standalone buttons match. */
    val icon: Dp = 24.dp

    /** 卡片圆角与 surface 统一（2026-12-01 试验值 32dp，前一版 48dp）。 */
    val cardCornerRadius = 32.dp
}

object BadgerMotion {
    const val DURATION_FAST = 150
    const val DURATION_BASE = 300
    const val DURATION_SLOW = 500

    /** Shared nonlinear touch and selection transitions. */
    const val DURATION_TOUCH_FEEDBACK = 239
    const val DURATION_INDICATOR = 239
    const val DURATION_INDICATOR_GLASS = 100
}

/**
 * 按压反馈（2026-12-02 从 PersonPage-improve 分支回迁，用户点名要求该版本）：
 * 按下放大到 115%，松手先收缩到 90% 再回弹到 100%，每段 239ms；触点位置 20% 白加法光晕，
 * 跟随手指移动并随按压淡出。按钮重新启用水平跟手（±5dp、15% 跟随率）。
 */
object BadgerTouchFeedback {
    val dragFollowLimit: Dp = 5.dp
    const val DRAG_FOLLOW_FRACTION = 0.15f
    const val PRESSED_CONTENT_ALPHA = 0.50f
    const val PRESSED_SCALE = 1.15f
    const val RELEASE_MIN_SCALE = 0.90f
    /** 底栏缩放（2026-12-04 用户要求）：按下 +5%，松手谷底 −5%（原 +5/−5 已是此值，从历史 105/95 确认）。 */
    const val NAV_PRESSED_SCALE = 1.05f
    const val NAV_RELEASE_MIN_SCALE = 0.95f

    /** 整项列表按压的浅白高亮（2026-12-03 恢复：触点光晕只用于圆形/胶囊按钮，整项保持高亮）。 */
    const val ITEM_HIGHLIGHT_ALPHA = 0.10f
    const val GLOW_VISIBLE_MIN = 0.01f

    /** 触点光晕：加法混合白斑，半径取按钮高度的 1.25 倍，跟随触点。 */
    const val GLOW_ALPHA = BadgerNavIndicator.TOUCH_GLOW_ALPHA
    const val GLOW_RADIUS_FACTOR = BadgerNavIndicator.TOUCH_GLOW_RADIUS_FACTOR
}

object BadgerNavIndicator {
    val iconLabelGap = 2.dp
    /** 2026-12-01 跟随全局填充统一为 39%（先由 39% 提到 50%，实机偏实后再降回）。 */
    const val SOLID_FILL_ALPHA = 0.39f
    const val IDLE_SCALE = 0.91f

    /** 选中框按压放大（2026-12-02 从 PersonPage-improve 回迁动效）：按下 150%，松手单段回到 100%。 */
    const val PRESSED_SCALE = 1.50f

    /**
     * 选中框放大状态下的镜头采样缩小（2026-12-04 用户要求）：胶囊按到 150% 时，
     * 玻璃镜头采样的内容同步缩小 5%，读数如发散透镜；回到静止比例时归零。
     */
    const val PRESSED_SAMPLE_SHRINK = 0.05f

    const val POINTER_BUFFER_MS = 32f
    const val POINTER_SNAP_DISTANCE = 0.002f
    /** 选中框静止黑遮罩（2026-12-02：39% 实机仍偏重，降回 29%）。 */
    const val IDLE_FILL_ALPHA = 0.29f
    const val ACTIVE_FILL_ALPHA = 0f

    /** 底栏触点光晕（2026-12-02 回迁）：浅浅一层，裁切在底栏胶囊内，位于图标之上、选中框之下。 */
    const val TOUCH_GLOW_ALPHA = 0.20f
    const val TOUCH_GLOW_RADIUS_FACTOR = 1.25f

    /** 速度形变：拖动越快胶囊越宽越扁（2026-12-03 调到 ±30%，原 ±20/25%）。 */
    const val MAX_WIDTH_STRETCH = 0.30f
    const val MAX_HEIGHT_SQUASH = 0.30f
    const val FULL_DEFORMATION_SLOTS_PER_SECOND = 12f

    /**
     * 到位形变（2026-12-04 用户重新要求）：选中框到位时先变高 5%、变窄 5%，再 239ms 恢复
     * 原状；无速度阈值——每次到位都播放，与位置动画首尾相接。
     */
    const val INERTIA_WIDTH_SHRINK = 0.05f
    const val INERTIA_HEIGHT_GROWTH = 0.05f

    /**
     * Scale of the accent copy of the tab row that is clipped to the selection capsule
     * (2026-12-04 user spec, 13% after tuning): inside the frame the icon/label are larger and
     * accent-coloured; outside the frame the base row stays at its original size and colour.
     */
    const val ACTIVE_CONTENT_SCALE = 1.13f
}

object BadgerAlpha {
    /** 已不再用于底栏（2026-12-01 底栏填充走全局 39%），保留给需要 9% 黑遮罩的其他场景。 */
    const val LIGHT_NAV_BAR_BLACK_TINT = 0.09f
    const val SOCIAL_CARD_IMAGE_SCRIM_ALPHA = 0.25f
    const val SNACKBAR_SHADOW_ALPHA = 0.1f
    const val AVATAR_TEXT_ALPHA = 0.85f
    const val COVER_GRADIENT_END_ALPHA = 0.72f
    const val MENU_SHADOW_AMBIENT_ALPHA = 0.12f
    const val MENU_SHADOW_SPOT_ALPHA = 0.18f
}

object BadgerSize {
    val menuShadowElevation: Dp = 6.dp
    val menuShadowOutset: Dp = 12.dp
    val dialogExpandedWidth: Dp = 840.dp
    val dialogExpandedHeight: Dp = 480.dp
    const val DIALOG_LARGE_HEIGHT_FRACTION = 2f / 3f
    const val DIALOG_ENTER_SCALE = 0.8f
    const val SOCIAL_CARD_ASPECT_RATIO = 5f / 3f
    const val COLOR_PALETTE_ROWS = 7
    const val COLOR_PALETTE_HUE_COLUMNS = 12
    const val COLOR_PICKER_CHANNELS = 4
    val colorSliderTrackHeight: Dp = 26.dp
    val colorSliderClipInset: Dp = 0.5.dp
    val colorPaletteGridHeight: Dp = 180.dp
    val colorPalettePreviewHeight: Dp = 26.dp
    val colorPaletteIndicatorRadius: Dp = 10.dp
    val switchTrackWidth: Dp = 49.dp
    val switchTrackHeight: Dp = 28.dp
    val snackbarShadowRadius: Dp = 10.dp
    val snackbarActionMinimum: Dp = 26.dp
    val snackbarDismissSize: Dp = 20.dp
    val snackbarActionTextSize = 15.sp
    val inputFocusBorderWidth: Dp = 2.dp
    val dialogClipSafetyPadding: Dp = 2.dp
    val floatingToolbarDividerWidth: Dp = 0.75.dp
    val contentMaxWidth: Dp = 720.dp
    val minimumTouchTarget: Dp = 48.dp
    val indexRailWidth: Dp = 28.dp
    val indexRowHeight: Dp = 14.dp
    val indexSymbolSize: Dp = 12.dp
    val indexPreviewMinSize: Dp = 64.dp
    val floatingActionClearance: Dp = 80.dp
    /** Peak Gaussian radius of the top fade, in dp. Larger smears rows into a flat wash. */
    val topProgressiveBlurRadius: Dp = 20.dp

    /** Scrolling this far under the bar takes the top fade and blur to full strength. */
    val topEdgeScrollTravel: Dp = 56.dp
    const val TOP_EFFECT_BOTTOM_PX = 400f
    const val TOP_EFFECT_REFERENCE_DENSITY = 2.625f
    val topEffectBottom: Dp = (TOP_EFFECT_BOTTOM_PX / TOP_EFFECT_REFERENCE_DENSITY).dp
    val contactShareQrMaxSize: Dp = 288.dp
    const val contactShareQrHeightFraction = 0.60f
    val coverHeight: Dp = 148.dp
    val coverAvatarSize: Dp = 56.dp
    val coverSmallAvatarSize: Dp = 40.dp
    val coverIconSize: Dp = 64.dp

    /** 头像页大图预览直径（联系人详情点头像进入的整页） */
    val avatarPageSize: Dp = 280.dp
}

/**
 * 设计系统扩展色（Miuix colorScheme 没有成功/警告语义）。
 * Light/Dark 取值与 dev 分支 BadgerDesignColors 一致；需要时按色板扩展其余字段。
 */
object BadgerDesignColors {
    val successLight: Color = Color(0xFF16A34A)
    val successDark: Color = Color(0xFF22C55E)
    val contactShareQrDarkBackground: Color = Color(0xFFE0E0E0)
}
