package top.mcxiafeng.badger.pages.person.contact

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.ContactField
import top.mcxiafeng.badger.data.ContactFieldDisplay
import top.mcxiafeng.badger.data.ContactFieldValue
import top.mcxiafeng.badger.data.repository.ContactLocalFields
import top.mcxiafeng.badger.data.repository.ContactLocalIdentity
import top.mcxiafeng.badger.data.repository.LocalRegionPart
import top.mcxiafeng.badger.data.repository.LocalRegionRow
import top.mcxiafeng.badger.ui.designsystem.BadgerSize
import top.mcxiafeng.badger.ui.glass.Scaffold
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class BasicInfoCardInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun speciesCellShowsItsFieldValueAndOpensThePickerLikeTheOtherCells() {
        val enabled = mutableStateOf(true)
        val edits = mutableListOf<String>()
        compose.setContent {
            CardHost {
                BasicInfoCard(
                    listOf(speciesDisplay("狐狸")),
                    enabled = enabled.value,
                    // 地区资料仍在读取：地区格不可点，但不影响种族格。
                    localState = ContactLocalFieldsState(reading = true),
                    onCellClick = { key, _ -> edits += key },
                )
            }
        }
        compose.onNodeWithText("狐狸").assertIsDisplayed()
        compose.onNodeWithText("仅此设备").assertDoesNotExist()

        cell("species").performTouchInput { click() }
        cell("region").performTouchInput { click() }
        compose.runOnIdle {
            assertThat(edits).containsExactly("species")
            enabled.value = false
        }
        cell("species").performTouchInput { click() }
        compose.runOnIdle { assertThat(edits).containsExactly("species") }
    }

    private fun showRegionCell(path: List<String> = emptyList()) {
        val definition = countryDefinition()
        val country = LocalRegionPart(listOf(definition), listOf(LocalRegionRow(countryValue(2, "中国"), definition)))
        val region = LocalRegionPart(listOf(definition), listOf(LocalRegionRow(countryValue(3, "深圳市"), definition)))
        compose.setContent {
            CardHost {
                BasicInfoCard(emptyList(), localState = ContactLocalFieldsState(readyLocalState(country, region, path).fields, reading = false))
            }
        }
    }

    @Test
    fun regionCellShowsOnlyTheMostSpecificValue() {
        showRegionCell()
        compose.onNodeWithText("深圳市").assertIsDisplayed()
        compose.onNodeWithText("中国").assertDoesNotExist()
        compose.onNodeWithText("等 2 条").assertDoesNotExist()
    }

    @Test
    fun regionCellShowsTheDistrictPickedFromTheAdministrativePath() {
        showRegionCell(ADMINISTRATIVE_PATH)
        compose.onNodeWithText("深圳市").assertIsDisplayed()
        compose.onNodeWithText("中国 · 北京市").assertDoesNotExist()
        compose.onNodeWithText("等 3 条").assertDoesNotExist()
    }

    @Composable
    private fun CardHost(content: @Composable () -> Unit) {
        MiuixTheme {
            Scaffold(topEffects = false) { insets ->
                Box(Modifier.fillMaxSize().padding(insets)) { content() }
            }
        }
    }

    private fun readyLocalState(
        country: LocalRegionPart,
        region: LocalRegionPart = LocalRegionPart(emptyList(), emptyList()),
        path: List<String> = emptyList(),
    ): ContactLocalFieldsState {
        return ContactLocalFieldsState(
            fields = ContactLocalFields(
                contactId = CONTACT_ID,
                identity = ContactLocalIdentity(1, null),
                country = country,
                region = region,
                pathRecord = null,
                verifiedPath = path,
            ),
            reading = false,
        )
    }

    private fun speciesDisplay(value: String) = ContactFieldDisplay(
        valueId = 7, fieldId = 3, customFieldId = null, fieldName = "种族", fieldKey = "species",
        icon = null, fieldType = null, value = value, sortOrder = 0,
    )

    private fun countryDefinition() = ContactField(id = 3, fieldName = "国家", fieldKey = "country", isSystem = true)

    private fun countryValue(id: Long, text: String) =
        ContactFieldValue(id = id, contactId = CONTACT_ID, fieldId = 3, value = text)

    private fun cell(key: String) = compose.onNode(hasTestTag("basic_info_cell_$key"), useUnmergedTree = true)

    private fun minTouchTarget() = with(compose.density) { BadgerSize.minimumTouchTarget.toPx() }

    private fun assertStackedInReadingOrder() {
        val cells = CELL_KEYS.map { cell(it).fetchSemanticsNode().boundsInRoot }
        assertThat(cells.map { it.left }.distinct()).hasSize(1)
        assertThat(cells.zip(cells.drop(1)).all { (above, below) -> above.bottom <= below.top }).isTrue()
        assertThat(cells.minOf { it.height }).isAtLeast(minTouchTarget())
    }

    private companion object {
        const val CONTACT_ID = 1L
        val CELL_KEYS = listOf("gender", "birthday", "species", "region")
        const val HOLD_DURATION_MS = 800L
        val ADMINISTRATIVE_PATH = listOf("100000:中国", "110000:北京市", "110105:朝阳区")
        const val LARGE_FONT_SCALE = 2f
    }
}
