package top.mcxiafeng.badger.ui.components

import android.app.Application
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class BadgerColorPickerTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun presetSelectionEmitsItsColorReformatsInputAndShowsSelection() {
        val state = BadgerColorHexState(Color(BadgerColorPresets.first().argb))
        compose.setContent {
            MiuixTheme {
                BadgerColorPicker(state = state, presets = BadgerColorPresets)
            }
        }
        compose.onNodeWithContentDescription("蓝色").assertIsSelected()
        compose.onNodeWithContentDescription("红色").performClick()
        compose.runOnIdle {
            assertThat(state.color).isEqualTo(Color(0xFFD32F2FL))
            assertThat(state.input).isEqualTo("#D32F2F")
            assertThat(state.isValid).isTrue()
        }
        compose.onNodeWithContentDescription("红色").assertIsSelected()
    }

    @Test
    fun hexInputOnlyChangesColorWhenParseableAndExposesErrors() {
        val state = BadgerColorHexState(Color(0xFF1976D2L))
        compose.setContent {
            MiuixTheme {
                BadgerColorPicker(state = state)
            }
        }
        val field = compose.onNodeWithContentDescription("颜色值")
        field.performTextReplacement("#12")
        compose.runOnIdle {
            assertThat(state.color).isEqualTo(Color(0xFF1976D2L))
            assertThat(state.isValid).isFalse()
        }
        compose.onNodeWithText(HEX_INPUT_ERROR).assertIsDisplayed()
        field.performTextReplacement("#00838f")
        compose.runOnIdle {
            assertThat(state.color).isEqualTo(Color(0xFF00838FL))
            assertThat(state.input).isEqualTo("#00838f")
            assertThat(state.isValid).isTrue()
        }
        compose.onNodeWithText(HEX_INPUT_ERROR).assertDoesNotExist()
    }

    @Test
    fun hexStateParsesSixDigitsAsOpaqueAndKeepsAlphaInEightDigits() {
        assertThat(parseBadgerHex("#1976D2")).isEqualTo(0xFF1976D2L)
        assertThat(parseBadgerHex("ff112233")).isEqualTo(0xFF112233L)
        assertThat(parseBadgerHex("#80112233")).isEqualTo(0x80112233L)
        assertThat(parseBadgerHex("#12")).isNull()
        assertThat(parseBadgerHex("+1234567")).isNull()
        assertThat(parseBadgerHex("-1234567")).isNull()
        assertThat(parseBadgerHex("#FF11223344")).isNull()
        assertThat(formatBadgerHex(Color(0xFF1976D2L))).isEqualTo("#1976D2")
        assertThat(formatBadgerHex(Color(0x80112233L))).isEqualTo("#80112233")
    }
}