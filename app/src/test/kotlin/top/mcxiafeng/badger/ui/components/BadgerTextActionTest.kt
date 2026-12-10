package top.mcxiafeng.badger.ui.components

import android.app.Application
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalTestApi::class)
class BadgerTextActionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun adjacentActionsOwnTheirTouchEdgesAndDisabledActionIgnoresTaps() {
        val clicks = mutableListOf<String>()
        compose.setContent {
            MiuixTheme {
                Row {
                    BadgerTextAction("甲", { clicks.add("甲") })
                    BadgerTextAction("乙", { clicks.add("乙") })
                    BadgerTextAction("丙", { clicks.add("丙") }, enabled = false)
                }
            }
        }

        val left = compose.onNodeWithText("甲")
        val right = compose.onNodeWithText("乙")
        for (action in listOf(left, right)) {
            action.assertWidthIsAtLeast(MinimumTarget).assertHeightIsAtLeast(MinimumTarget)
        }
        assertThat(left.fetchSemanticsNode().boundsInRoot.right)
            .isEqualTo(right.fetchSemanticsNode().boundsInRoot.left)
        left.performTouchInput { click(Offset(width - EdgeInsetPx, centerY)) }
        compose.runOnIdle { assertThat(clicks).containsExactly("甲") }
        right.performTouchInput { click(Offset(EdgeInsetPx, centerY)) }
        compose.runOnIdle { assertThat(clicks).containsExactly("甲", "乙").inOrder() }
        compose.onNodeWithText("丙").assertIsNotEnabled().performTouchInput { click(center) }
        compose.runOnIdle { assertThat(clicks).containsExactly("甲", "乙").inOrder() }
    }

    @Test
    fun hoverPressAndKeyboardFocusReachTheSameCompactIndicationBounds() {
        val areas = mutableMapOf<String, MutableSet<Rect>>()
        val probe = RecordingIndication { interaction, bounds ->
            val kind = when (interaction) {
                is HoverInteraction.Enter -> "hover"
                is PressInteraction.Press -> "press"
                is FocusInteraction.Focus -> "focus"
                else -> return@RecordingIndication
            }
            areas.getOrPut(kind) { mutableSetOf() }.add(bounds)
        }
        compose.setContent {
            MiuixTheme {
                CompositionLocalProvider(LocalIndication provides probe) {
                    BadgerTextAction("选", {})
                }
            }
        }

        val action = compose.onNodeWithText("选")
        val hit = action.fetchSemanticsNode().boundsInRoot
        action.performMouseInput { moveTo(Offset(EdgeInsetPx, centerY)) }
        action.performTouchInput { click(Offset(EdgeInsetPx, centerY)) }
        compose.onRoot().performKeyInput { pressKey(Key.Tab) }
        action.assertIsFocused()
        compose.runOnIdle {
            assertThat(areas.keys).containsExactly("hover", "press", "focus")
            val compact = areas.values.flatten().distinct().single()
            assertThat(compact.contains(hit.center)).isTrue()
            assertThat(compact.width).isLessThan(hit.width)
            assertThat(compact.height).isLessThan(hit.height)
            assertThat(compact.left).isGreaterThan(hit.left + EdgeInsetPx)
        }
    }

    private companion object {
        val MinimumTarget = 48.dp
        const val EdgeInsetPx = 1f
    }
}

// Read the indication node's own viewport at event time; no rendered frame or bitmap required.
private data class RecordingIndication(val record: (Interaction, Rect) -> Unit) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        object : Modifier.Node(), DrawModifierNode {
            override fun onAttach() {
                coroutineScope.launch {
                    interactionSource.interactions.collect { record(it, requireLayoutCoordinates().boundsInRoot()) }
                }
            }

            override fun ContentDrawScope.draw() = drawContent()
        }
}
