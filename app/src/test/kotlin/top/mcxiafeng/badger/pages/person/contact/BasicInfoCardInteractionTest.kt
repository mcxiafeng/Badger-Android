package top.mcxiafeng.badger.pages.person.contact

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class BasicInfoCardInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun eachCellKeepsItsOwnTouchCallbackAndDisabledCellsCannotEdit() {
        val enabled = mutableStateOf(true)
        val edits = mutableListOf<String>()
        compose.setContent {
            MiuixTheme {
                BasicInfoCard(emptyList(), enabled = enabled.value) { key, _ -> edits += key }
            }
        }
        compose.onNodeWithText("性别").performTouchInput { click() }
        compose.onNodeWithText("生日").performTouchInput { click() }
        compose.onNodeWithText("种族").performTouchInput { click() }
        compose.onNodeWithText("地区").performTouchInput { click() }
        compose.runOnIdle {
            assertThat(edits).containsExactly("gender", "birthday", "species", "region").inOrder()
            enabled.value = false
        }
        compose.onNodeWithText("种族").performTouchInput { click() }
        compose.onNodeWithText("地区").performTouchInput { click() }
        compose.runOnIdle { assertThat(edits).containsExactly("gender", "birthday", "species", "region").inOrder() }
    }

    @Test
    fun cancellingAPressDoesNotOpenAnyCell() {
        val edits = mutableListOf<String>()
        compose.setContent {
            MiuixTheme { BasicInfoCard(emptyList()) { key, _ -> edits += key } }
        }
        compose.onNodeWithText("性别").performTouchInput {
            down(center)
            advanceEventTime(HOLD_DURATION_MS)
            cancel()
        }
        compose.runOnIdle { assertThat(edits).isEmpty() }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun regularWidthKeepsFourPositionsAndNarrowLargeTextStacksInReadingOrder() {
        val narrow = mutableStateOf(false)
        compose.setContent {
            val systemDensity = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(systemDensity, if (narrow.value) 2f else 1f)) {
                MiuixTheme {
                    Box(Modifier.width(if (narrow.value) 320.dp else 411.dp)) { BasicInfoCard(emptyList()) }
                }
            }
        }
        val regular = listOf("性别", "生日", "种族", "地区").map { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
        assertThat(regular[0].top).isEqualTo(regular[1].top)
        assertThat(regular[2].top).isEqualTo(regular[3].top)
        assertThat(regular[0].left).isEqualTo(regular[2].left)
        assertThat(regular[1].left).isEqualTo(regular[3].left)
        assertThat(regular[1].left).isGreaterThan(regular[0].left)

        compose.runOnIdle { narrow.value = true }
        val stacked = listOf("性别", "生日", "种族", "地区").map { compose.onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
        assertThat(stacked.map { it.left }.distinct()).hasSize(1)
        assertThat(stacked.map { it.bottom }.zip(stacked.drop(1).map { it.top }).all { (bottom, top) -> bottom <= top }).isTrue()
    }

    private companion object {
        const val HOLD_DURATION_MS = 800L
    }
}
