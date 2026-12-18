package top.mcxiafeng.badger.pages.person.contact

import android.app.Application
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.Runs
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.ContactField
import top.mcxiafeng.badger.data.repository.ContactLocalFields
import top.mcxiafeng.badger.data.repository.ContactLocalIdentity
import top.mcxiafeng.badger.data.repository.LocalRegionPart
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 地区编辑页：右上角用图标保存，页面说明保持最少，返回时保护未保存的修改。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ContactLocalFieldsEditorTest {
    @get:Rule val compose = createComposeRule()

    private val definition = ContactField(id = 3, fieldName = "国家", fieldKey = "country", isSystem = true)
    private val base = ContactLocalFields(
        contactId = CONTACT_ID,
        identity = ContactLocalIdentity(1, null),
        country = LocalRegionPart(listOf(definition), emptyList()),
        region = LocalRegionPart(listOf(definition), emptyList()),
        pathRecord = null,
        verifiedPath = emptyList(),
    )
    private val editor = mockk<ContactLocalFieldsViewModel>()

    @Test
    fun theSaveIconStaysDisabledUntilSomethingChangesAndThenSaves() {
        mount()

        compose.onNodeWithContentDescription("保存").assertHasNoClickAction()
        compose.onNodeWithText("保存").assertDoesNotExist()

        compose.onNodeWithText("选择国家或地区").performClick()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("保存").assertHasNoClickAction()

        compose.runOnIdle { change { it.update(RegionPart.Country, null, "日本") } }
        compose.onNodeWithContentDescription("保存").assertHasClickAction().performClick()
        coVerify(exactly = 1) { editor.save(any()) }
    }

    @Test
    fun thePageShowsNoExplanatoryTextUntilItIsNeeded() {
        mount()

        compose.onNodeWithText("国家或地区").assertIsDisplayed()
        compose.onNodeWithText("省 / 市 / 州").assertIsDisplayed()
        compose.onNodeWithText("可选", substring = true).assertDoesNotExist()
        compose.onNodeWithText("正在检查", substring = true).assertDoesNotExist()
        compose.onNodeWithText("暂未开通", substring = true).assertDoesNotExist()
    }

    @Test
    fun backKeepsUnsavedChangesUnlessTheUserConfirmsLeaving() {
        mount()
        compose.runOnIdle { change { it.update(RegionPart.Country, null, "日本") } }

        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("放弃修改？").assertIsDisplayed()
        compose.onNodeWithText("继续编辑").performClick()
        compose.onNodeWithText("放弃修改？").assertDoesNotExist()
        verify(exactly = 0) { editor.close() }

        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("放弃修改").performClick()
        verify(exactly = 1) { editor.close() }
    }

    private fun change(transform: (LocalFieldDraft) -> LocalFieldDraft) {
        state.value = state.value.copy(draft = transform(checkNotNull(state.value.draft)))
    }

    private val state = MutableStateFlow(
        ContactLocalFieldsState(fields = base, draft = LocalFieldDraft(base), reading = false),
    )

    private fun mount() {
        every { editor.state } returns state
        every { editor.change(any()) } answers {
            val transform = firstArg<(LocalFieldDraft) -> LocalFieldDraft>()
            state.value = state.value.copy(draft = transform(checkNotNull(state.value.draft)))
        }
        every { editor.save(any()) } just Runs
        every { editor.close() } just Runs
        compose.setContent {
            MiuixTheme {
                val current by state.collectAsState()
                ContactLocalFieldsEditor(current, checkNotNull(current.draft), editor, onSaved = {}, onConfigureGaode = {})
            }
        }
    }

    private companion object { const val CONTACT_ID = 1L }
}
