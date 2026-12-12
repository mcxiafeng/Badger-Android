package top.mcxiafeng.badger.pages.person

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import top.mcxiafeng.badger.data.repository.QqPreviewContact
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w320dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PersonQqFriendPreviewTest {
    @get:Rule val compose = createComposeRule()
    private val initialScale = RuntimeEnvironment.getFontScale()
    private val available = MutableStateFlow(true)
    private var selection by mutableStateOf(PersonSelectionState(enabled = true))
    private val action get() = compose.onNodeWithText("预览加 QQ 好友")
    private val title get() = compose.onNodeWithText("加 QQ 好友预览")
    private val close get() = compose.onNodeWithContentDescription("关闭 QQ 预览")

    @After fun restoreScale() { RuntimeEnvironment.setFontScale(initialScale) }

    private fun mount(rows: List<QqPreviewContact>) {
        val selected = PersonSelectionState(enabled = true, ids = rows.map { it.id }.toSet())
        val model = mockk<PersonViewModel> {
            every { qqPreviewAvailable } returns available
            every { canPreviewQqFriends(selected) } returns true
            coEvery { loadQqFriendPreview(selected) } returns QqFriendPreviewState.Ready(rows)
        }
        compose.setContent {
            MiuixTheme { PersonSelectionActionBar(model, selection, rememberSelectionActionsVisibility(true)) }
        }
        action.assertIsNotEnabled()
        compose.runOnIdle { selection = selected }
        action.assertIsDisplayed().performClick()
        title.assertIsDisplayed()
    }

    @Test fun largeTextKeepsLastMissingAccountAndCloseReachableAndSelectionChangeDismisses() {
        // WindowBottomSheet 有自己的 Android 窗口，字号应覆盖整个测试应用。
        RuntimeEnvironment.setFontScale(2f)
        val rows = (1L..12L).map { id ->
            QqPreviewContact(id, "测试联系人的完整名称$id", if (id == 12L) emptyList() else listOf("9000$id"))
        }
        mount(rows)
        close.assertWidthIsAtLeast(BadgerSize.minimumTouchTarget).assertHeightIsAtLeast(BadgerSize.minimumTouchTarget)
        assertThat(title.fetchSemanticsNode().boundsInRoot.right).isAtMost(close.fetchSemanticsNode().boundsInRoot.left)
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("暂无可用的 QQ 号"))
        compose.onNodeWithText("暂无可用的 QQ 号").assertIsDisplayed()
        close.assertIsDisplayed().assertHasClickAction().performSemanticsAction(SemanticsActions.OnClick) {
            assertThat(it()).isTrue()
        }
        title.assertDoesNotExist()
        compose.onNodeWithText("暂无可用的 QQ 号").assertDoesNotExist()
        action.performClick()
        title.assertIsDisplayed()
        val account = compose.onNodeWithText("QQ 号 90001").assertIsDisplayed()
        compose.runOnIdle { selection = selection.copy(ids = setOf(99L)) }
        title.assertDoesNotExist()
        account.assertDoesNotExist()
        compose.onNodeWithText(rows.first().name!!).assertDoesNotExist()
    }

    @Test fun revokingAccessRemovesPrivateRowsAndReenablingDoesNotReopenTheSheet() {
        mount(listOf(QqPreviewContact(1L, "测试联系人", listOf("90001"))))
        val account = compose.onNodeWithText("QQ 号 90001").assertIsDisplayed()
        compose.runOnIdle { available.value = false }
        account.assertDoesNotExist()
        compose.onNodeWithText("测试联系人").assertDoesNotExist()
        title.assertDoesNotExist()
        action.assertDoesNotExist()
        compose.runOnIdle { available.value = true }
        action.assertIsDisplayed()
        title.assertDoesNotExist()
        account.assertDoesNotExist()
        action.performClick()
        account.assertIsDisplayed()
        compose.waitForIdle()
        close.assertIsDisplayed().assertHasClickAction().performClick()
        compose.waitForIdle()
        title.assertDoesNotExist()
        account.assertDoesNotExist()
    }
}
