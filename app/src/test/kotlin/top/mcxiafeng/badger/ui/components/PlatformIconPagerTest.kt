package top.mcxiafeng.badger.ui.components

import android.app.Application
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.test.junit4.createComposeRule
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.ui.glass.GlassStyle
import top.mcxiafeng.badger.ui.glass.LocalGlassStyle
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PlatformIconPagerTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun flatMaterialKeepsTheNativePressIndicationOnThePlatformIcon() {
        val counter = CountingIndication()
        compose.setContent {
            MiuixTheme {
                val pagerState = rememberPagerState { 2 }
                CompositionLocalProvider(
                    LocalGlassStyle provides GlassStyle(enabled = true, materialEnabled = false),
                    LocalIndication provides counter,
                ) {
                    PlatformIconPager(platformKeys = listOf("qq"), pagerState = pagerState)
                }
            }
        }
        compose.waitForIdle()
        assertThat(counter.created).isAtLeast(1)
    }

    @Test
    fun glassMaterialSuppressesTheNativePressIndication() {
        val counter = CountingIndication()
        compose.setContent {
            MiuixTheme {
                val pagerState = rememberPagerState { 2 }
                CompositionLocalProvider(
                    LocalGlassStyle provides GlassStyle(enabled = true, materialEnabled = true),
                    LocalIndication provides counter,
                ) {
                    PlatformIconPager(platformKeys = listOf("qq"), pagerState = pagerState)
                }
            }
        }
        compose.waitForIdle()
        assertThat(counter.created).isEqualTo(0)
    }

    private class CountingIndication : IndicationNodeFactory {
        var created = 0
        override fun create(interactionSource: InteractionSource): DelegatableNode {
            created++
            return object : androidx.compose.ui.Modifier.Node() {}
        }
        override fun equals(other: Any?): Boolean = other === this
        override fun hashCode(): Int = javaClass.hashCode()
    }
}
