package top.mcxiafeng.badger.pages.settings

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import top.mcxiafeng.badger.data.SearchHistory
import top.mcxiafeng.badger.data.SearchHistoryScope
import top.mcxiafeng.badger.data.Tag
import top.mcxiafeng.badger.pages.search.SearchSuggestionViewModel
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class TagManagerScreenTest {
    @get:Rule val compose = createComposeRule()
    private val suggestions = mockk<SearchSuggestionViewModel>(relaxed = true) {
        every { history(SearchHistoryScope.TAG) } returns MutableStateFlow((1..12).map {
            SearchHistory(scope = SearchHistoryScope.TAG, keyword = "历史标签$it")
        })
    }

    @Test
    fun selectionRowHasOneCheckboxAndClickTogglesOnce() {
        var toggles = 0
        compose.setContent {
            MiuixTheme {
                var checked by remember { mutableStateOf(false) }
                TagManagerRow(tag(1, "同好"), true, checked, true,
                    onClick = { checked = !checked; toggles++ }, onLongClick = {}, onOpen = {})
            }
        }
        val checkbox = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)
        compose.onAllNodes(checkbox).assertCountEquals(1)
        compose.onNode(checkbox).performClick().assertIsOn()
        assertThat(toggles).isEqualTo(1)
    }

    @Test
    fun searchImeKeepsQueryAndSourceFilterCanReturnToAll() {
        var latest = TagManagerUiState.Success(tags = listOf(tag(1, "同好"), tag(2, "摄影", "ai")))
        compose.setContent {
            MiuixTheme {
                var state by remember { mutableStateOf(latest) }
                TagManagerContent(state, { event ->
                    state = when (event) {
                        is TagManagerEvent.ChangeQuery -> state.copy(query = event.query)
                        is TagManagerEvent.ChangeFilter -> state.copy(filterMode = event.mode)
                        else -> state
                    }
                    latest = state
                }, {}, suggestions)
            }
        }
        compose.onNode(hasSetTextAction()).performClick()
        compose.onNodeWithText("历史标签12").performScrollTo().performClick()
        assertThat(latest.query).isEqualTo("历史标签12")
        compose.onNode(hasSetTextAction()).performTextReplacement("摄影")
        compose.onNode(hasSetTextAction()).performImeAction()
        assertThat(latest.query).isEqualTo("摄影")
        compose.onNodeWithText("同好").assertDoesNotExist()
        compose.onNodeWithContentDescription("清除搜索").performClick()
        compose.runOnIdle { assertThat(latest.query).isEmpty() }
        compose.onNodeWithText("手动").performClick()
        compose.onNodeWithText("摄影").assertDoesNotExist()
        compose.onNodeWithText("全部").performClick()
        compose.runOnIdle { assertThat(latest.filterMode).isEqualTo(TagFilterMode.All) }
        compose.onNodeWithText("最近搜索").assertDoesNotExist()
        compose.onNodeWithText("摄影").assertIsDisplayed()
    }

    @Test
    fun emptyListHasOneCreateActionAndNoScrollableContainer() {
        var opened: TagManagerDialog? = null
        compose.setContent {
            MiuixTheme { TagManagerContent(TagManagerUiState.Success(emptyList()), {}, { opened = it }, suggestions) }
        }
        compose.onNodeWithText("还没有标签").assertIsDisplayed()
        compose.onAllNodes(hasScrollToNodeAction()).assertCountEquals(0)
        compose.onNodeWithText("新建标签").performClick()
        assertThat(opened).isInstanceOf(TagManagerDialog.Editor::class.java)
    }

    @Test
    fun editorKeepsInputOnFailureAndSavesColorAndListVisibilityTogether() {
        var saved: Triple<String, Long, Boolean>? = null
        compose.setContent {
            MiuixTheme {
                var error by remember { mutableStateOf<String?>(null) }
                TagManagerEditorDialog(tag(1, "原标签"), false, error, {}) { name, color, dot ->
                    saved = Triple(name, color, dot)
                    error = "保存失败，请重试"
                }
            }
        }
        val nameField = compose.onNodeWithContentDescription("标签名称")
        nameField.performTextReplacement("新名称")
        compose.onNodeWithContentDescription("颜色值").performScrollTo().performTextReplacement("#388E3C")
        compose.onNodeWithText("在联系人列表显示").performScrollTo().performClick()
        compose.onNodeWithText("保存").performClick()
        compose.onNodeWithText("保存失败，请重试").performScrollTo().assertIsDisplayed()
        assertThat(saved).isEqualTo(Triple("新名称", 0xFF388E3CL, false))
        nameField.assert(hasSetTextAction() and hasText("新名称"))
    }

    @Test
    fun blankNameDisablesSubmit() {
        compose.setContent {
            MiuixTheme { TagManagerEditorDialog(null, false, null, {}) { _, _, _ -> error("must not save") } }
        }
        compose.onNodeWithText("创建").assertIsNotEnabled()
    }

    @Test
    fun deleteRequiresConfirmAndNamesItsTargets() {
        var deleted = false
        var canceled = false
        compose.setContent {
            MiuixTheme { TagManagerDeleteDialog(listOf(tag(1, "同好"), tag(2, "摄影")),
                { canceled = true }, { deleted = true }) }
        }
        compose.onNodeWithText("同好").assertIsDisplayed()
        compose.onNodeWithText("摄影").assertIsDisplayed()
        assertThat(deleted).isFalse()
        compose.onNodeWithText("取消").performClick()
        assertThat(canceled).isTrue()
        assertThat(deleted).isFalse()
        compose.onNodeWithText("删除").performClick()
        assertThat(deleted).isTrue()
    }

    @Test
    fun mergeTargetBeyondFirstScreenCanBeReached() {
        var target: Tag? = null
        val candidates = (1L..40L).map { tag(it, "标签$it") }
        compose.setContent {
            MiuixTheme { TagManagerMergePicker(candidates.first(), candidates, {}, { target = it }) }
        }
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("标签40"))
        compose.onNodeWithText("标签40").performClick()
        assertThat(target).isNull()
        compose.onNodeWithText("合并").performClick()
        assertThat(target?.id).isEqualTo(40L)
    }

    @Test
    fun narrowLargeTextKeepsRowMenuSeparateFromName() {
        val longName = "这是一个需要完整展示而不是被行尾操作挤掉的标签名称"
        compose.setContent {
            MiuixTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                    Box(Modifier.width(320.dp).height(600.dp)) {
                        TagManagerRow(tag(1, longName), false, false, true, {}, {}, {})
                    }
                }
            }
        }
        val title = compose.onNodeWithText(longName).fetchSemanticsNode().boundsInRoot
        val more = compose.onNodeWithContentDescription("管理标签：$longName").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        assertThat(title.right).isAtMost(more.left)
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp")
    fun largeFontDeleteKeepsConfirmationReachable() {
        compose.setContent {
            MiuixTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                    TagManagerDeleteDialog((1L..30L).map { tag(it, "较长的标签名称$it") }, {}, {})
                }
            }
        }
        compose.onNodeWithText("删除").assertIsDisplayed()
        compose.onNodeWithText("取消").assertIsDisplayed()
        compose.onNodeWithText("这些标签会从所有联系人上移除，联系人资料保留。删除后无法撤销。")
            .assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp")
    fun largeFontMergeEmptyResultsKeepCancelReachable() {
        compose.setContent {
            MiuixTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                    TagManagerMergePicker(tag(1, "来源"), emptyList(), {}, {})
                }
            }
        }
        compose.onNodeWithText("没有可选的标签").assertIsDisplayed()
        compose.onNodeWithText("取消").assertIsDisplayed()
    }

    @Test
    fun mergeConfirmationReturnsToOriginalQueryWithoutApplying() {
        var target: Tag? = null
        val source = tag(1, "来源")
        compose.setContent {
            MiuixTheme { TagManagerMergePicker(source, listOf(source, tag(2, "目标"), tag(3, "其他")),
                {}, { target = it }) }
        }
        val search = compose.onNodeWithContentDescription("搜索目标标签")
        search.performClick().performTextReplacement("不存在")
        compose.onNodeWithText("没有匹配的标签").assertIsDisplayed()
        compose.onNodeWithContentDescription("清除搜索").performClick()
        compose.onNodeWithText("其他").assertIsDisplayed()
        search.performTextReplacement("目标")
        search.performImeAction()
        compose.onNode(hasText("目标") and !hasSetTextAction()).performClick()
        compose.onNodeWithText("重新选择").performClick()
        compose.onNode(hasSetTextAction() and hasText("目标")).assertExists()
        compose.onNodeWithText("其他").assertDoesNotExist()
        assertThat(target).isNull()
    }

    private fun tag(id: Long, name: String, source: String = "manual") =
        Tag(id = id, name = name, color = 0xFF1976D2L, source = source)
}
