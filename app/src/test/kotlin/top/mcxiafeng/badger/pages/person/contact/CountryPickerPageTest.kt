package top.mcxiafeng.badger.pages.person.contact

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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

/** 选择国家或地区：中国的四个地区在前、海外在后，每个条目只出现一次，清空和手动输入都在搜索框下方。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CountryPickerPageTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun chinaComesFirstAndOverseasFollowsWithoutAnyEntryTwice() {
        val picked = mutableListOf<String>()
        mount(currentValue = null, onPick = { picked += it }, onClear = null)

        compose.onNodeWithText("中国").assertIsDisplayed()
        // 香港、澳门、台湾是中国的省级行政区，在按行政区划选择时出现，这里不单列。
        compose.onNodeWithText("中国香港").assertDoesNotExist()
        compose.onNodeWithText("中国澳门").assertDoesNotExist()
        compose.onNodeWithText("中国台湾").assertDoesNotExist()
        compose.onNodeWithText("海外").assertIsDisplayed()
        // 不再有置顶的常用项：同一个国家不在页面上出现第二次。
        compose.onNodeWithText("常用").assertDoesNotExist()
        compose.onAllNodesWithText("中国").assertCountEquals(1)
        compose.onNodeWithContentDescription("国家或地区字母索引").assertExists()

        compose.onNodeWithText("中国").performClick()
        assertThat(picked).containsExactly("中国")
    }

    @Test
    fun theCurrentValueIsClearedRightBelowTheSearchField() {
        var cleared = 0
        mount(currentValue = "日本", onPick = {}, onClear = { cleared++ })

        compose.onNodeWithText("当前：日本").assertIsDisplayed()
        compose.onNodeWithText("清空国家或地区").assertIsDisplayed().performClick()
        // 清空不再藏在整张列表的末尾。
        compose.onNodeWithText("清空这条国家或地区").assertDoesNotExist()
        assertThat(cleared).isEqualTo(1)
    }

    @Test
    fun searchingKeepsChinaAndOverseasApart() {
        mount(currentValue = null, onPick = {}, onClear = null)
        val field = compose.onAllNodes(hasSetTextAction())[0]

        field.performTextReplacement("中国")
        // 搜索框里也显示着输入的「中国」，所以只统计可点击的条目。
        compose.onAllNodes(hasText("中国") and !hasSetTextAction()).assertCountEquals(1)
        compose.onNodeWithText("中国香港").assertDoesNotExist()
        compose.onNodeWithText("海外").assertDoesNotExist()

        field.performTextReplacement("美")
        // 只有海外结果时不再多加一个「海外」标题。
        compose.onAllNodes(hasText("美国") and !hasSetTextAction()).assertCountEquals(1)
        compose.onNodeWithText("中国").assertDoesNotExist()
    }

    @Test
    fun anOverseasCountryCanBeFoundByItsEnglishNameAndReportsTheChineseName() {
        val picked = mutableListOf<String>()
        mount(currentValue = null, onPick = { picked += it }, onClear = null)

        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("Japan")
        compose.onNodeWithText("日本").performClick()

        assertThat(picked).containsExactly("日本")
    }

    @Test
    fun aNameThatMatchesNothingCanBeUsedAsTyped() {
        val picked = mutableListOf<String>()
        mount(currentValue = null, onPick = { picked += it }, onClear = null)

        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("亚特兰蒂斯")
        compose.onNodeWithText("使用「亚特兰蒂斯」").assertIsDisplayed().performClick()

        assertThat(picked).containsExactly("亚特兰蒂斯")
    }

    private fun mount(currentValue: String?, onPick: (String) -> Unit, onClear: (() -> Unit)?) {
        compose.setContent {
            MiuixTheme {
                CountryPickerPage(currentValue = currentValue, enabled = true, onPick = onPick, onClear = onClear, onBack = {})
            }
        }
    }
}
