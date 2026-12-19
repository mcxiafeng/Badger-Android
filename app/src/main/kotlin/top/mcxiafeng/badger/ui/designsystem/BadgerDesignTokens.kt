package top.mcxiafeng.badger.ui.designsystem

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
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
    val contactTagChipVerticalPadding: Dp = 2.dp
}

object BadgerDesignUnits {
    const val PER_DP = 3.5f
    const val SURFACE_CORNER_PX = 73f
    const val MENU_CORNER_PX = 123f
    const val MENU_REFERENCE_DENSITY = 2.625f
}

object BadgerRadius {
    val surface: Dp = (BadgerDesignUnits.SURFACE_CORNER_PX / BadgerDesignUnits.PER_DP).dp

    /** 同一参考密度下将原 139px 菜单圆角缩至 123px，跨设备仍以 dp 缩放。 */
    val menu: Dp = (BadgerDesignUnits.MENU_CORNER_PX / BadgerDesignUnits.MENU_REFERENCE_DENSITY).dp
    val chip: Dp = 8.dp
    val inner: Dp = 12.dp
    val card: Dp = 16.dp
    val large: Dp = 24.dp

    /** Single icon size for every glass control so toolbar and standalone buttons match. */
    val icon: Dp = 24.dp

    val cardCornerRadius = 16.dp
}

object BadgerMotion {
    const val DURATION_FAST = 150
    const val DURATION_BASE = 300
    const val DURATION_SLOW = 500
    const val DURATION_NFC_WAITING = 2_100
    const val DURATION_NFC_PROCESSING = 900
    const val DURATION_NFC_RESULT = 1_800L

    /** Twin Pulse 双向交换：待机呼吸 / 信号波纹 / 连接建立 / 单程数据流 / 方向反转 / 成功 / 失败。 */
    const val DURATION_NFC_BREATH = 2_200
    const val DURATION_NFC_WAVE = 1_200
    const val DURATION_NFC_LINK = 360
    const val DURATION_NFC_TRANSFER = 650
    const val DURATION_NFC_REVERSE = 180
    const val DURATION_NFC_SUCCESS = 480
    const val DURATION_NFC_FAIL = 260

    /** Shared nonlinear touch and selection transitions. */
    const val DURATION_TOUCH_FEEDBACK = 239
    const val DURATION_INDICATOR = 239
    const val DURATION_INDICATOR_GLASS = 100

    /** 弹出层单段时长与单调贝塞尔：进场 easeOutQuint 快速到位再缓收，出场加速离开，不过冲、不回摆。 */
    const val DURATION_POPUP_SEGMENT = 239
    val PopupEnterEasing: Easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val PopupExitEasing: Easing = CubicBezierEasing(0.4f, 0f, 1f, 1f)
}

/** 按压反馈：按住轻微缩小 + 内容微暗，150ms 单段进出，无回弹、无光晕（2026-11-27 动效重做）。 */
object BadgerTouchFeedback {
    val dragFollowLimit: Dp = 5.dp
    const val DRAG_FOLLOW_FRACTION = 0.15f
    const val PRESSED_SCALE = 0.97f
    const val NAV_PRESSED_SCALE = 0.98f
}

object BadgerNavIndicator {
    val iconLabelGap = 2.dp
    const val SOLID_FILL_ALPHA = 0.39f
    const val IDLE_SCALE = 0.91f

    /** 按压时选中框轻微缩小，与其他按钮一致；无速度形变、无到位惯性。 */
    const val PRESSED_SCALE = 0.97f
    const val POINTER_BUFFER_MS = 32f
    const val POINTER_SNAP_DISTANCE = 0.002f
    const val IDLE_FILL_ALPHA = 0.19f
    const val ACTIVE_FILL_ALPHA = 0f

    /** 选中 Tab 图标随变色轻微放大，单段 150ms，不回弹（2026-11-27 动效重做补充）。 */
    const val SELECTED_ICON_SCALE = 1.06f
}

object BadgerAlpha {
    const val LIGHT_NAV_BAR_BLACK_TINT = 0.09f
    const val SOCIAL_CARD_IMAGE_SCRIM_ALPHA = 0.25f
    const val SNACKBAR_SHADOW_ALPHA = 0.1f
    const val AVATAR_TEXT_ALPHA = 0.85f
    const val COVER_GRADIENT_END_ALPHA = 0.72f
    const val DISABLED_FOREGROUND_ALPHA = 0.35f
    const val NESTED_MENU_PARENT_SCRIM_ALPHA = 0.25f
}

object BadgerSize {
    val menuShadowElevation: Dp = 6.dp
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
    val contentMaxWidth: Dp = 720.dp
    val minimumTouchTarget: Dp = 48.dp
    // 字母索引条(SeekBar slider)触摸目标原 28dp 过窄,低于 48dp 无障碍建议。
    // 加宽到 minimumTouchTarget:字母仍居中(IndexLetters align(Center)),视觉字母条不变,
    // 仅触摸/无障碍命中区扩至 48dp。audit 不再报 small-target slider。
    val indexRailWidth: Dp = minimumTouchTarget
    val indexRowHeight: Dp = 14.dp
    val indexSymbolSize: Dp = 12.dp
    val indexPreviewMinSize: Dp = 64.dp
    val floatingActionClearance: Dp = 80.dp

    /** Scrolling this far under the bar takes the top fade and blur to full strength. */
    val topEdgeScrollTravel: Dp = 56.dp
    const val TOP_EFFECT_BOTTOM_PX = 400f
    const val TOP_EFFECT_REFERENCE_DENSITY = 2.625f
    val topEffectBottom: Dp = (TOP_EFFECT_BOTTOM_PX / TOP_EFFECT_REFERENCE_DENSITY).dp
    val contactTagChipTextMaxWidth: Dp = 56.dp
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
    /** 分享/出示二维码深色主题：浅码深底（docs/qr-display.md），底色对齐液态分支的 QR_DARK_BACKGROUND。 */
    val contactShareQrDarkBackground: Color = Color(0xFF242424)
    val contactShareQrDarkForeground: Color = Color.White

    /** Twin Pulse 交换方向色：收到（对方→本机）青绿 / 回传（本机→对方）蓝，深浅主题成对。 */
    val nfcIncomingLight: Color = Color(0xFF0D9488)
    val nfcIncomingDark: Color = Color(0xFF2DD4BF)
    val nfcOutgoingLight: Color = Color(0xFF2563EB)
    val nfcOutgoingDark: Color = Color(0xFF60A5FB)

    /**
     * 气泡面板反色 tooltip 语言：深灰实心底 + 纯白文字，不随主题翻转（浅色页面上同样深底白字）。
     * 取值对齐经典 tooltip 配方 #333333；危险动作在深底上用提亮红，保证 4.5:1 以上对比。
     */
    val tooltipFill: Color = Color(0xFF333333)
    val tooltipContent: Color = Color.White
    val tooltipDestructive: Color = Color(0xFFFF6B6B)
    val tooltipSeparator: Color = Color.White.copy(alpha = 0.28f)
}
