package top.mcxiafeng.badger.pages.search

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.navigation.Route
import top.mcxiafeng.badger.ui.navigation.SearchEntryButton
import top.mcxiafeng.badger.ui.navigation.SearchNavDisplay
import top.mcxiafeng.badger.ui.navigation.openTabSearch
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.nav.core.rememberNavController
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchPageMotionTest {
    @get:Rule val compose = createComposeRule()
    private var page: LayoutCoordinates? = null
    private var backgroundTaps = 0

    @Test fun searchFadesInPlaceOverDimmedHomeWithoutLeakingTouches() {
        mountSearch()
        val launcher = compose.onNodeWithContentDescription("搜索待办")
        val viewport = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val background = compose.onNodeWithText("背景操作").fetchSemanticsNode().boundsInRoot.center

        compose.mainClock.autoAdvance = false
        launcher.performTouchInput { click() }
        val entering = sampleMotion(viewport, background)
        assertTrue("进场中页面应原位淡入而非缩放位移：$entering", entering.isNotEmpty() && entering.all { it == viewport })
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(viewport, page?.boundsInRoot()) }

        val cancel = compose.onNodeWithText("取消")
            .assertWidthIsAtLeast(BadgerSize.minimumTouchTarget)
            .assertHeightIsAtLeast(BadgerSize.minimumTouchTarget)
        val editor = compose.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
        assertTrue(cancel.fetchSemanticsNode().boundsInRoot.left >= editor.right)
        compose.onRoot().performTouchInput { click(background) }
        compose.runOnIdle { assertEquals(0, backgroundTaps) }

        compose.mainClock.autoAdvance = false
        cancel.performClick()
        val exiting = sampleMotion(viewport, background)
        assertTrue("退场中页面应原位淡出：$exiting", exiting.isNotEmpty() && exiting.all { it == viewport })
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onRoot().performTouchInput { click(background) }
        compose.runOnIdle { assertEquals(1, backgroundTaps) }
    }

    private fun mountSearch() = compose.setContent {
        MiuixTheme {
            val nav = rememberNavController<Route>(Route.MainTabs)
            SearchNavDisplay(navController = nav) { searchTransition ->
                entry<Route.MainTabs> {
                    Box(Modifier.fillMaxSize()) {
                        SearchEntryButton("搜索待办", { nav.openTabSearch(Route.TodoSearch) },
                            Modifier.align(Alignment.TopEnd))
                        TextButton("背景操作", { backgroundTaps++ }, Modifier.align(Alignment.BottomStart))
                    }
                }
                entry<Route.TodoSearch>(transition = searchTransition) {
                    Box(Modifier.fillMaxSize().onGloballyPositioned { page = it }) {
                        SearchPage("搜索待办", "请输入", "", {}, {}, { nav.pop() }) { _, _ -> }
                    }
                }
            }
        }
    }

    private fun sampleMotion(viewport: Rect, button: Offset): List<Rect> = buildList {
        var tappedDuringTransition = false
        repeat(SAMPLE_COUNT) {
            compose.mainClock.advanceTimeByFrame()
            val bounds = compose.runOnIdle { page?.takeIf { it.isAttached }?.boundsInRoot() } ?: return@repeat
            add(bounds)
            if (!tappedDuringTransition) {
                compose.onRoot().performTouchInput { click(button) }
                compose.runOnIdle { assertEquals(0, backgroundTaps) }
                tappedDuringTransition = true
            }
        }
    }

    private companion object {
        const val SAMPLE_COUNT = 40
    }
}
