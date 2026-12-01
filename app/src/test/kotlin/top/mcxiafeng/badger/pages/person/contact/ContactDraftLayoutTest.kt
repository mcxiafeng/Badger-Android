package top.mcxiafeng.badger.pages.person.contact

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 名片编辑器（新建/编辑）布局：与详情页同构的居中头部 + 基础信息 + 分组卡片 + 标签。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ContactDraftLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun draftBodyShowsDetailStyleHeaderAndFormCards() {
        val state = ContactDraftUiState(draft = ContactDraft(), isLoading = false)
        compose.setContent {
            MiuixTheme {
                ContactDraftBody(state, mockViewModel(), androidx.compose.foundation.layout.PaddingValues())
            }
        }
        // 与详情页一致的居中头部：空姓名时显示占位文案
        compose.onNodeWithText("新联系人").assertIsDisplayed()
        // 与详情页同款基础信息 2x2 格（含标签，便于滚动定位）
        compose.onNodeWithText("性别").assertIsDisplayed()
        compose.onNodeWithText("生日").assertIsDisplayed()
        // 字段仍在分组卡片内（先滚动再断言可见）
        compose.onNodeWithText("姓名 / 昵称（必填）").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("备注（选填）").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("个人介绍（选填，可以写长一些）").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun draftBodyShowsTagsSectionLikeTheDetailPage() {
        val state = ContactDraftUiState(draft = ContactDraft(), isLoading = false)
        compose.setContent {
            MiuixTheme {
                ContactDraftBody(state, mockViewModel(), androidx.compose.foundation.layout.PaddingValues())
            }
        }
        compose.onNodeWithText("标签").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("添加标签").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun draftHeaderUsesNameInitialLikeTheDetailPage() {
        val state = ContactDraftUiState(draft = ContactDraft(name = "张三"), isLoading = false)
        compose.setContent {
            MiuixTheme {
                ContactDraftBody(state, mockViewModel(), androidx.compose.foundation.layout.PaddingValues())
            }
        }
        // 头像回落取姓名首字（独立文本节点），姓名同时出现在头部标题与输入框
        compose.onAllNodesWithText("张").assertCountEquals(1)
        compose.onAllNodesWithText("张三").assertCountEquals(2)
    }

    private fun mockViewModel(): CreateContactViewModel = io.mockk.mockk(relaxed = true)
}
