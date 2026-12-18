package top.mcxiafeng.badger

import android.app.Application
import androidx.compose.ui.graphics.Color
import top.yukonga.miuix.kmp.color.api.toHsv
import androidx.compose.ui.graphics.luminance
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.AppearanceState
import top.mcxiafeng.badger.pages.settings.toArgbLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppThemeTest {
    @Test
    fun defaultAccentKeepsItsHueAndTheLegacyDarkValue() {
        val light = appearanceColors(AppearanceState(), dark = false)
        val dark = appearanceColors(AppearanceState(), dark = true)
        // 深色主题沿用旧版取值；浅色主题为了文字对比度把默认强调色压暗，色相保持不变。
        assertThat(dark.primary.toArgbLong()).isEqualTo(0xFFC6CEFFL)
        val legacy = Color(0xFF6A7BD6L)
        assertThat(light.primary.toArgbLong()).isNotEqualTo(0xFF6A7BD6L)
        assertThat(hueDegrees(light.primary)).isWithin(1.5f).of(hueDegrees(legacy))
        assertThat(light.onPrimary).isEqualTo(Color.White)
        assertThat(dark.onPrimary.luminance()).isLessThan(0.5f)
    }

    @Test
    fun lightAccentTextMeetsContrastOnWhiteAndLightGraySurfaces() {
        val white = Color.White
        val lightSurface = Color(0xFFF7F7F7)
        // 默认强调色与各种自定义强调色（含原本很亮的）都要达到 WCAG AA 的 4.5:1。
        val accents = listOf(0xFF6A7BD6L, 0xFFF0F0F0L, 0xFFFFFF00L, 0xFF00B0FFL, 0xFFFF00AAL, 0xFF000000L)
        for (accent in accents) {
            val text = appearanceColors(AppearanceState(accent = accent), dark = false).primary
            assertThat(contrastRatio(text, white)).isAtLeast(4.5f)
            assertThat(contrastRatio(text, lightSurface)).isAtLeast(4.5f)
        }
    }

    @Test
    fun lightThemeDarkensTooLightCustomAccent() {
        val colors = appearanceColors(AppearanceState(accent = 0xFFF0F0F0L), dark = false)
        assertThat(colors.primary.luminance()).isAtMost(0.167f)
        assertThat(colors.onPrimary).isEqualTo(Color.White)
    }

    @Test
    fun darkThemeLightensCustomAccent() {
        val colors = appearanceColors(AppearanceState(accent = 0xFF000000L), dark = true)
        assertThat(colors.primary.luminance()).isGreaterThan(0.5f)
        assertThat(colors.onPrimary).isEqualTo(Color(0xFF1C1B1F))
    }

    /** WCAG 对比度：两个颜色中较亮者的（亮度 + 0.05）除以较暗者的（亮度 + 0.05）。 */
    private fun contrastRatio(a: Color, b: Color): Float {
        val first = a.luminance() + 0.05f
        val second = b.luminance() + 0.05f
        return maxOf(first, second) / minOf(first, second)
    }

    /** 色相角（0–360 度），与主题压暗强调色时用的是同一套换算。 */
    private fun hueDegrees(color: Color): Float = color.toHsv().h
}
