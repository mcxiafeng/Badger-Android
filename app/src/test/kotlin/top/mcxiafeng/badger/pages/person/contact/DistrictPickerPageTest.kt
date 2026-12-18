package top.mcxiafeng.badger.pages.person.contact

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.repository.GaodeException
import top.mcxiafeng.badger.data.repository.GaodeService
import top.mcxiafeng.badger.data.repository.RegionNode
import top.mcxiafeng.badger.data.repository.RegionRow
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 按行政区划选择页：路径行常驻，条目可以进入，搜索结果显示路径，右上角对勾只在选中地区后可用。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DistrictPickerPageTest {
    @get:Rule val compose = createComposeRule()

    private val china = node("100000", "中国", "country")
    private val beijing = node("110000", "北京市", "province")
    private val jilin = node("220000", "吉林省", "province")
    private val chaoyang = node("110105", "朝阳区", "district")

    @Test
    fun theCheckStaysUnavailableWhileOnlyTheCountryIsOpen() {
        mount(RegionPickerState(path = listOf(china), rows = listOf(RegionRow(beijing, true))))

        compose.onNodeWithText("中国").assertIsDisplayed()
        compose.onNodeWithText("北京市").assertIsDisplayed()
        compose.onNodeWithContentDescription("选择这一地区").assertHasNoClickAction()
    }

    @Test
    fun thePathStaysAboveTheListAndEarlierLevelsReturnToThem() {
        val visited = mutableListOf<Int>()
        mount(RegionPickerState(path = listOf(china, beijing), rows = listOf(RegionRow(chaoyang, false))), onBackTo = { visited += it })

        compose.onNodeWithText("中国").assertHasClickAction().performClick()
        assertThat(visited).containsExactly(0)
        // 面包屑的每一级都可以点；点最后一级（当前位置）由 RegionPickerViewModel.backTo 忽略，不会改变选择。
        compose.onNodeWithText("北京市").assertHasClickAction().performClick()
        assertThat(visited).containsExactly(0, 1).inOrder()
    }

    @Test
    fun everyRowCanBeEnteredOrSelectedWithOneTap() {
        val picked = mutableListOf<String>()
        mount(
            RegionPickerState(path = listOf(china, beijing), rows = listOf(RegionRow(chaoyang, false), RegionRow(jilin, true))),
            onPick = { picked += it.node.name },
        )

        compose.onNodeWithText("朝阳区").assertHasClickAction().performClick()
        compose.onNodeWithText("吉林省").assertHasClickAction().performClick()

        assertThat(picked).containsExactly("朝阳区", "吉林省").inOrder()
    }

    @Test
    fun searchResultsShowThePathAboveTheMatch() {
        val chosen = mutableListOf<List<RegionNode>>()
        mount(
            RegionPickerState(path = listOf(china), query = "朝阳", results = listOf(listOf(beijing, chaoyang))),
            onPickResult = { chosen += it },
        )

        // 搜索时路径行让位给结果；结果里带上命中位置之上的各级，用来区分同名地区。
        compose.onNodeWithText("中国").assertDoesNotExist()
        compose.onNodeWithText("朝阳区").assertHasClickAction().performClick()
        compose.onNodeWithText("北京市").assertIsDisplayed()
        compose.onNodeWithText("没有找到匹配的行政区划").assertDoesNotExist()
        assertThat(chosen).containsExactly(listOf(beijing, chaoyang))
    }

    @Test
    fun anEmptySearchIsExplainedInOneLine() {
        mount(RegionPickerState(path = listOf(china), query = "不存在的地名", results = emptyList()))

        compose.onNodeWithText("没有找到匹配的行政区划").assertIsDisplayed()
    }

    @Test
    fun theLastLevelAndTheConfirmAndBackActionsAreClear() {
        var confirmed = 0
        var backed = 0
        mount(
            RegionPickerState(path = listOf(china, beijing, chaoyang), rows = emptyList()),
            onConfirm = { confirmed++ },
            onBack = { backed++ },
        )

        compose.onNodeWithText("已是最后一级").assertIsDisplayed()
        compose.onNodeWithContentDescription("选择这一地区").assertHasClickAction().performClick()
        compose.onNodeWithContentDescription("返回").assertHasClickAction().performClick()
        assertThat(confirmed).isEqualTo(1)
        assertThat(backed).isEqualTo(1)
        // 页面里没有「取消」「确定」这类额外的按钮。
        compose.onAllNodesWithText("确定").assertCountEquals(0)
    }

    @Test
    fun aFailedLookupIsExplainedAndCanBeRetried() {
        var retries = 0
        mount(RegionPickerState(errorMsg = GaodeException("没有找到「某国」的行政区划，可手动填写").message), onRetry = { retries++ })

        compose.onNodeWithText("没有找到「某国」的行政区划，可手动填写").assertIsDisplayed()
        compose.onNodeWithText("重试").assertHasClickAction().performClick()
        assertThat(retries).isEqualTo(1)
    }

    private fun node(adcode: String, name: String, level: String) = RegionNode(GaodeService.Domestic, adcode, name, level)

    private fun mount(
        state: RegionPickerState,
        onBackTo: (Int) -> Unit = {},
        onPick: (RegionRow) -> Unit = {},
        onPickResult: (List<RegionNode>) -> Unit = {},
        onRetry: () -> Unit = {},
        onConfirm: () -> Unit = {},
        onBack: () -> Unit = {},
    ) {
        compose.setContent {
            MiuixTheme {
                DistrictPickerPage(
                    state = state,
                    onQueryChange = {},
                    onPick = onPick,
                    onBackTo = onBackTo,
                    onPickResult = onPickResult,
                    onRetry = onRetry,
                    onBack = onBack,
                    onConfirm = onConfirm,
                )
            }
        }
    }
}
