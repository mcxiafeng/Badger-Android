package top.mcxiafeng.badger.pages.person.contact

import top.mcxiafeng.badger.data.repository.LocalRegionEdit
import androidx.compose.ui.test.onNodeWithContentDescription
import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.ContactField
import top.mcxiafeng.badger.data.ContactFieldValue
import top.mcxiafeng.badger.data.repository.ContactLocalFields
import top.mcxiafeng.badger.data.repository.ContactLocalIdentity
import top.mcxiafeng.badger.data.repository.RegionCatalogState
import top.mcxiafeng.badger.data.repository.LocalRegionPart
import top.mcxiafeng.badger.data.repository.LocalRegionRow
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 地区编辑页：国家的选择、待新增与清空都要在页面上看得见、退得回。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RegionEditorTest {
    @get:Rule val compose = createComposeRule()

    private val definition = ContactField(id = 3, fieldName = "国家", fieldKey = "country", isSystem = true)

    @Test
    fun aCountryChosenForAContactWithoutOneIsShownAsPendingAndCanBeUndone() {
        val host = mount(countryRows = emptyList())

        compose.onNodeWithText("选择国家或地区").assertIsDisplayed()
        compose.onNodeWithText("撤销选择").assertDoesNotExist()

        host.update { it.update(RegionPart.Country, null, "日本") }

        compose.onNodeWithText("日本").assertIsDisplayed()
        compose.onNodeWithText("保存后新增").assertIsDisplayed()
        compose.onNodeWithText("撤销选择").performClick()
        compose.onNodeWithText("选择国家或地区").assertIsDisplayed()
        compose.onNodeWithText("日本").assertDoesNotExist()
    }

    @Test
    fun theRegionHeadingAppearsOnce() {
        mount(countryRows = emptyList())

        compose.onAllNodesWithText("省 / 市 / 州").assertCountEquals(1)
        compose.onNodeWithText("国家或地区").assertIsDisplayed()
    }

    @Test
    fun replacingAnExistingCountryShowsTheNewValueAndTheOriginal() {
        val host = mount(countryRows = listOf(row(7, "中国")))

        host.update { it.update(RegionPart.Country, 7, "日本") }

        compose.onNodeWithText("日本").assertIsDisplayed()
        compose.onNodeWithText("原值：中国").assertIsDisplayed()
    }

    @Test
    fun clearingTheOnlyCountryCanBeUndoneWithoutLeavingThePage() {
        val host = mount(countryRows = listOf(row(7, "中国")))

        host.update { it.update(RegionPart.Country, 7, null) }

        compose.onNodeWithText("保存后清空").assertIsDisplayed()
        compose.onNodeWithText("撤销清空中国").performClick()
        compose.onNodeWithText("中国").assertIsDisplayed()
        compose.onNodeWithText("保存后清空").assertDoesNotExist()
    }

    private fun row(id: Long, value: String): LocalRegionRow {
        val entry = ContactFieldValue(id = id, contactId = CONTACT_ID, fieldId = definition.id, value = value)
        return LocalRegionRow(entry, definition)
    }

    /** 用真实的 ViewModel 类型承接草稿改动，避免在界面测试里驱动协程。 */
    @Test
    fun clearingARegionHappensInsideTheFieldAndCanBeUndoneThere() {
        val host = mount(countryRows = emptyList(), regionRows = listOf(row(8, "朝阳区")))
        val field = compose.onAllNodes(hasSetTextAction())[0].fetchSemanticsNode().boundsInRoot
        val clear = compose.onNodeWithContentDescription("清空").fetchSemanticsNode().boundsInRoot

        // 清空按钮在输入框内部，输入框下方没有单独的「清空××」文字行。
        assertThat(Math.abs(clear.center.y - field.center.y)).isAtMost(2 * compose.density.density)
        compose.onNodeWithText("清空朝阳区").assertDoesNotExist()

        compose.onNodeWithContentDescription("清空").performClick()
        assertThat(checkNotNull(host.state.value.draft).region).isEqualTo(LocalRegionEdit(mapOf(8L to null)))
        compose.onNodeWithContentDescription("撤销清空").assertIsDisplayed()

        compose.onNodeWithContentDescription("撤销清空").performClick()
        assertThat(checkNotNull(host.state.value.draft).region).isEqualTo(LocalRegionEdit())
        compose.onNodeWithContentDescription("清空").assertIsDisplayed()
    }

    @Test
    fun theLookupEntrySharesTheHeadingRowWithoutExtraNotes() {
        mount(countryRows = listOf(row(7, "中国")), regionRows = listOf(row(8, "朝阳区")),
            catalog = RegionCatalogState(domesticKeyConfigured = true))
        val dp = compose.density.density
        val heading = compose.onNodeWithText("省 / 市 / 州").fetchSemanticsNode().boundsInRoot
        val entry = compose.onNodeWithText("按行政区划选择").fetchSemanticsNode().boundsInRoot

        // 入口与标题在同一行，右对齐，排版高度只有一行文字。
        assertThat(Math.abs(entry.center.y - heading.center.y)).isAtMost(2 * dp)
        // 入口的 48dp 触控区不占版面空间：输入框仍然紧跟在标题行下方。
        val field = compose.onAllNodes(hasSetTextAction())[0].fetchSemanticsNode().boundsInRoot
        assertThat(field.top - heading.bottom).isAtMost(10 * dp)
        assertThat(entry.right).isGreaterThan(heading.right)
        compose.onNodeWithText("会联网", substring = true).assertDoesNotExist()
    }

    @Test
    fun withoutAnyKeyTheEntryOpensGaodeSettingsInsteadOfExplaining() {
        var opened = 0
        mount(countryRows = listOf(row(7, "中国")), regionRows = listOf(row(8, "朝阳区")), catalog = RegionCatalogState(),
            onConfigure = { opened++ })

        compose.onNodeWithText("按行政区划选择").assertDoesNotExist()
        compose.onNodeWithText("会联网", substring = true).assertDoesNotExist()
        compose.onNodeWithText("配置高德地图 Key").performClick()
        assertThat(opened).isEqualTo(1)
    }

    @Test
    fun withAConfiguredKeyTheEntryOpensTheDistrictPicker() {
        var opened = 0
        mount(countryRows = listOf(row(7, "中国")), regionRows = listOf(row(8, "朝阳区")),
            catalog = RegionCatalogState(domesticKeyConfigured = true), onLookup = { opened++ })

        compose.onNodeWithText("配置高德地图 Key").assertDoesNotExist()
        compose.onNodeWithText("按行政区划选择").performClick()
        assertThat(opened).isEqualTo(1)
    }

    private fun mount(countryRows: List<LocalRegionRow>, regionRows: List<LocalRegionRow> = emptyList()): Host {
        return mount(countryRows, regionRows, null)
    }

    private fun mount(
        countryRows: List<LocalRegionRow>,
        regionRows: List<LocalRegionRow>,
        catalog: RegionCatalogState?,
        onLookup: () -> Unit = {},
        onConfigure: () -> Unit = {},
    ): Host {
        val base = ContactLocalFields(
            contactId = CONTACT_ID,
            identity = ContactLocalIdentity(1, null),
            country = LocalRegionPart(listOf(definition), countryRows),
            region = LocalRegionPart(listOf(definition), regionRows),
            pathRecord = null,
            verifiedPath = emptyList(),
        )
        val state = MutableStateFlow(
            ContactLocalFieldsState(fields = base, draft = LocalFieldDraft(base), reading = false, catalog = catalog),
        )
        val editor = mockk<ContactLocalFieldsViewModel>()
        every { editor.state } returns state
        every { editor.change(any()) } answers {
            val transform = firstArg<(LocalFieldDraft) -> LocalFieldDraft>()
            state.value = state.value.copy(draft = transform(checkNotNull(state.value.draft)))
        }
        compose.setContent {
            MiuixTheme {
                val current by state.collectAsState()
                Scaffold(topEffects = false) { insets ->
                    Box(Modifier.fillMaxSize().padding(insets)) {
                        RegionEditor(current, checkNotNull(current.draft), editor, remember { FocusRequester() },
                            onCatalog = {}, onLookup = onLookup, onConfigure = onConfigure)
                    }
                }
            }
        }
        return Host(state)
    }

    /** 持有编辑页状态的测试宿主，可以直接读写草稿。 */
    private class Host(val state: MutableStateFlow<ContactLocalFieldsState>) {
        fun update(transform: (LocalFieldDraft) -> LocalFieldDraft) {
            state.value = state.value.copy(draft = transform(checkNotNull(state.value.draft)))
        }
    }

    private companion object { const val CONTACT_ID = 1L }
}
