package top.mcxiafeng.badger

import android.util.Log
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import top.mcxiafeng.badger.data.AppearanceMode
import top.mcxiafeng.badger.data.AppearanceState
import top.mcxiafeng.badger.pages.settings.AppearanceViewModel
import top.mcxiafeng.badger.ui.components.ProvideTextEditingToolbar
import top.mcxiafeng.badger.ui.designsystem.BadgerRadius
import top.mcxiafeng.badger.ui.glass.LocalAppDarkTheme
import top.yukonga.miuix.kmp.color.api.toHsv
import top.yukonga.miuix.kmp.color.space.Hsv
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import kotlin.math.max

private const val TAG = "AppThemeTester"
private const val LIGHT_ACCENT_CONTAINER_BLEND = 0.94f
private const val DARK_ACCENT_CONTAINER_BLEND = 0.78f
private const val DISABLED_ACCENT_BLEND = 0.60f

/** 自定义强调色的深色变体：沿用同一色相，降低饱和度并抬高明度，得到浅色强调。 */
private const val DARK_ACCENT_SATURATION_SCALE = 0.45f
private const val DARK_ACCENT_MIN_VALUE = 0.9f

/**
 * 浅色主题下强调色同时用作小号文字，亮度过高会失去对比，按需压暗到该上限。
 * 上限按 WCAG 的 4.5:1 反推：白色背景上文字亮度需不超过 0.183，
 * 应用最浅的灰色表面 #F7F7F7（亮度 0.93）上需不超过 (0.93 + 0.05) / 4.5 − 0.05 ≈ 0.168。
 */
private const val LIGHT_ACCENT_MAX_LUMINANCE = 0.167f
private const val LIGHT_ACCENT_SEARCH_STEPS = 12

/** 超过该亮度视为浅色强调，前景改用深色，避免白字与浅底对比不足。 */
private const val DARK_FOREGROUND_LUMINANCE_THRESHOLD = 0.35f
private val DARK_ACCENT_FOREGROUND = Color(0xFF1C1B1F)

/** 旧版预设的深色值，保证已选预设的用户升级后外观不变。 */
private val LEGACY_DARK_ACCENTS = mapOf(
    0xFF6A7BD6L to 0xFFC6CEFFL,
    0xFF3E8A66L to 0xFFAEE3C4L,
    0xFF2F86A8L to 0xFFACE0F5L,
    0xFFC0506FL to 0xFFFFC2D4L,
    0xFFAD6B1EL to 0xFFFFD39AL,
)

/** 正式入口通过 Hilt 观察外观；预览和独立 UI 宿主可直接使用默认主题。 */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val owner = LocalViewModelStoreOwner.current
    val appearance = if (!LocalInspectionMode.current && owner is MainActivity) {
        val viewModel: AppearanceViewModel = hiltViewModel(owner)
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        state.appearance
    } else {
        AppearanceState()
    }
    AppTheme(appearance, content)
}

@Composable
internal fun AppTheme(appearance: AppearanceState, content: @Composable () -> Unit) {
    val controller = remember(appearance) {
        ThemeController(
            colorSchemeMode = when (appearance.mode) {
                AppearanceMode.System -> ColorSchemeMode.System
                AppearanceMode.Light -> ColorSchemeMode.Light
                AppearanceMode.Dark -> ColorSchemeMode.Dark
            },
            lightColors = appearanceColors(appearance, dark = false),
            darkColors = appearanceColors(appearance, dark = true),
        )
    }
    LaunchedEffect(appearance) {
        Log.d(TAG, "应用全局外观：${appearance.mode}/${appearance.accent}; cornerProfile=G2; contentRadiusDp=${BadgerRadius.surface.value}; rectangularTouchTargets=true")
    }
    val dark = when (appearance.mode) {
        AppearanceMode.System -> isSystemInDarkTheme()
        AppearanceMode.Light -> false
        AppearanceMode.Dark -> true
    }
    SyncSystemBarAppearance(dark)
    MiuixTheme(controller = controller) {
        CompositionLocalProvider(
            LocalContentColor provides MiuixTheme.colorScheme.onBackground,
            LocalAppDarkTheme provides dark,
        ) {
            ProvideTextEditingToolbar(content = content)
        }
    }
}

/** ComponentActivity 的 auto 样式以系统为准，此处补齐应用内强制深浅模式。 */
@Composable
private fun SyncSystemBarAppearance(dark: Boolean) {
    val activity = LocalActivity.current ?: return
    val view = LocalView.current
    if (view.isInEditMode) return
    LaunchedEffect(activity, view, dark) {
        val controller = WindowCompat.getInsetsController(activity.window, view)
        controller.isAppearanceLightStatusBars = !dark
        controller.isAppearanceLightNavigationBars = !dark
        Log.d(TAG, "系统栏图标已跟随应用主题：dark=$dark")
    }
}

/** 保留 Miuix 中性表面与正文，仅覆盖强调色角色，供导航、表单及其他主题组件共用。 */
internal fun appearanceColors(state: AppearanceState, dark: Boolean): Colors {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val accent = Color(state.accent)
    val primary = when {
        dark -> LEGACY_DARK_ACCENTS[state.accent]?.let { Color(it) } ?: accent.forDarkTheme()
        else -> accent.forLightTheme()
    }
    val onPrimary = if (primary.luminance() > DARK_FOREGROUND_LUMINANCE_THRESHOLD) DARK_ACCENT_FOREGROUND else Color.White
    val container = lerp(primary, base.surface, if (dark) DARK_ACCENT_CONTAINER_BLEND else LIGHT_ACCENT_CONTAINER_BLEND)
    val disabled = lerp(primary, base.surface, DISABLED_ACCENT_BLEND)
    return base.copy(
        primary = primary,
        onPrimary = onPrimary,
        primaryVariant = primary,
        onPrimaryVariant = onPrimary,
        primaryContainer = container,
        onPrimaryContainer = primary,
        disabledPrimary = disabled,
        disabledPrimaryButton = disabled,
        disabledPrimarySlider = disabled,
        disabledOnPrimary = base.disabledOnSurface,
        disabledOnPrimaryButton = base.disabledOnSurface,
        tertiaryContainer = container,
        onTertiaryContainer = primary,
        tertiaryContainerVariant = container,
        sliderKeyPoint = primary,
        sliderKeyPointForeground = onPrimary,
        sliderBackground = container,
    )
}

private fun Color.forDarkTheme(): Color {
    val hsv = toHsv()
    val saturation = (hsv.s / 100f) * DARK_ACCENT_SATURATION_SCALE
    val value = max(hsv.v / 100f, DARK_ACCENT_MIN_VALUE)
    return Hsv(hsv.h, saturation * 100f, value * 100f).toColor()
}

/** 浅色主题把过亮强调色压暗到可读范围，保持原色相与饱和度。 */
private fun Color.forLightTheme(): Color {
    if (luminance() <= LIGHT_ACCENT_MAX_LUMINANCE) return this
    val hsv = toHsv()
    var low = 0f
    var high = hsv.v / 100f
    repeat(LIGHT_ACCENT_SEARCH_STEPS) {
        val mid = (low + high) / 2f
        val candidate = Hsv(hsv.h, hsv.s, mid * 100f).toColor()
        if (candidate.luminance() > LIGHT_ACCENT_MAX_LUMINANCE) high = mid else low = mid
    }
    return Hsv(hsv.h, hsv.s, low * 100f).toColor()
}
