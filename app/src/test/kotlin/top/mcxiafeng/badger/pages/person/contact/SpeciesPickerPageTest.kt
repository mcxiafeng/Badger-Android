package top.mcxiafeng.badger.pages.person.contact

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTextInput
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 种族选择页：拼音分组列表、点选即保存，搜索可以直接得到自定义值。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SpeciesPickerPageTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun entriesAreListedWithAnAlphabetIndexAndPickingOneReportsItImmediately() {
        val picked = mutableListOf<String>()
        mount(currentValue = null, onPick = { picked += it })

        compose.onNodeWithContentDescription("种族字母索引").assertExists()
        compose.onNodeWithText("清空种族").assertDoesNotExist()

        compose.onNodeWithText("北极狐").performClick()
        assertThat(picked).containsExactly("北极狐")
    }

    @Test
    fun searchingNarrowsTheListAndCreatesACustomValueWhenNothingMatches() {
        val picked = mutableListOf<String>()
        mount(currentValue = null, onPick = { picked += it })
        val field = compose.onAllNodes(hasSetTextAction())[0]

        field.performTextInput("北")
        compose.onNodeWithText("北极狐").assertExists()
        compose.onNodeWithText("狐狸").assertDoesNotExist()
        compose.onNodeWithContentDescription("种族字母索引").assertDoesNotExist()

        field.performTextReplacement("九尾狐")
        compose.onNodeWithText("没有找到匹配的种族").assertDoesNotExist()
        compose.onNodeWithText("使用「九尾狐」").performClick()
        assertThat(picked).containsExactly("九尾狐")
    }

    @Test
    fun aSearchTermThatAlreadyNamesAPresetDoesNotCreateADuplicate() {
        mount(currentValue = null, onPick = {})

        compose.onAllNodes(hasSetTextAction())[0].performTextInput("狗")

        compose.onNodeWithText("犬").assertExists()
        compose.onNodeWithText("使用「狗」").assertDoesNotExist()
    }

    @Test
    fun pureLettersOnlyBecomeACustomValueAfterTheSearchKey() {
        mount(currentValue = null, onPick = {})
        val field = compose.onAllNodes(hasSetTextAction())[0]

        field.performTextInput("zzz")
        compose.onNodeWithText("使用「zzz」").assertDoesNotExist()
        compose.onNodeWithText("按键盘上的搜索键", substring = true).assertExists()

        field.performImeAction()
        compose.onNodeWithText("使用「zzz」").assertExists()
    }

    @Test
    fun theCurrentValueStaysVisibleWithItsClearAction() {
        var cleared = false
        mount(currentValue = "九尾狐", onPick = {}, onClear = { cleared = true })

        compose.onNodeWithText("当前：九尾狐").assertIsDisplayed()
        compose.onNodeWithText("清空种族").performClick()
        assertThat(cleared).isTrue()
    }

    @Test
    fun searchingTheCurrentValueDoesNotOfferToCreateItAgain() {
        mount(currentValue = "九尾狐", onPick = {})

        compose.onAllNodes(hasSetTextAction())[0].performTextInput("九尾狐")

        compose.onNodeWithText("「九尾狐」就是当前选中的种族").assertExists()
        compose.onNodeWithText("使用「九尾狐」").assertDoesNotExist()
    }

    @Test
    fun nothingCanBeSavedWhileASaveIsInProgress() {
        val picked = mutableListOf<String>()
        compose.setContent {
            MiuixTheme {
                SpeciesPickerPage(currentValue = null, saving = true, onPick = { picked += it }, onClear = {}, onBack = {})
            }
        }

        compose.onNodeWithText("北极狐").performClick()
        assertThat(picked).isEmpty()
    }

    @Test
    fun theSystemBackKeyOnlyClosesThePicker() {
        var backed = false
        lateinit var dispatcher: OnBackPressedDispatcher
        compose.setContent {
            MiuixTheme {
                dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                BackHandler { fail("返回不应越过选择页") }
                SpeciesPickerPage(currentValue = null, saving = false, onPick = {}, onClear = {}, onBack = { backed = true })
            }
        }

        compose.onAllNodes(hasSetTextAction())[0].performTextInput("狐狸")
        compose.runOnIdle { dispatcher.onBackPressed() }

        assertThat(backed).isTrue()
    }

    private fun mount(currentValue: String?, onPick: (String) -> Unit, onClear: () -> Unit = {}) {
        compose.setContent {
            MiuixTheme {
                SpeciesPickerPage(currentValue = currentValue, saving = false, onPick = onPick, onClear = onClear, onBack = {})
            }
        }
    }
}
