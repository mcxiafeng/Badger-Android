package top.mcxiafeng.badger

import android.app.Application
import androidx.compose.ui.graphics.Color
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
    fun defaultAccentKeepsLegacyLightAndDarkValues() {
        val light = appearanceColors(AppearanceState(), dark = false)
        val dark = appearanceColors(AppearanceState(), dark = true)
        assertThat(light.primary.toArgbLong()).isEqualTo(0xFF6A7BD6L)
        assertThat(dark.primary.toArgbLong()).isEqualTo(0xFFC6CEFFL)
        assertThat(light.onPrimary).isEqualTo(Color.White)
        assertThat(dark.onPrimary.luminance()).isLessThan(0.5f)
    }

    @Test
    fun lightThemeDarkensTooLightCustomAccent() {
        val colors = appearanceColors(AppearanceState(accent = 0xFFF0F0F0L), dark = false)
        assertThat(colors.primary.luminance()).isLessThan(0.3f)
        assertThat(colors.onPrimary).isEqualTo(Color.White)
    }

    @Test
    fun darkThemeLightensCustomAccent() {
        val colors = appearanceColors(AppearanceState(accent = 0xFF000000L), dark = true)
        assertThat(colors.primary.luminance()).isGreaterThan(0.5f)
        assertThat(colors.onPrimary).isEqualTo(Color(0xFF1C1B1F))
    }
}