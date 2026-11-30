package top.mcxiafeng.badger.ui.components

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class TextEditingToolbarTest {
    @get:Rule val compose = createComposeRule()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val clipboard get() = context.getSystemService(ClipboardManager::class.java)

    @Test
    fun copySelectAllAndTypingUseTheFocusedField() {
        var value = TextFieldValue("alpha beta")
        editor(value, onChange = { value = it })
        openToolbar()
        val copy = context.getString(android.R.string.copy)
        val selectAll = context.getString(android.R.string.selectAll)
        compose.onNodeWithText(copy).performTouchInput { click() }
        compose.waitUntil { clipboard.primaryClip?.getItemAt(0)?.text == "alpha" }
        compose.onNodeWithTag("editor").assertIsFocused()
        openToolbar()
        compose.onNodeWithText(selectAll).performTouchInput { click() }
        compose.runOnIdle { assertThat(value.selection).isEqualTo(TextRange(0, value.text.length)) }
        compose.onNodeWithTag("editor").performTextInput("gamma")
        compose.runOnIdle { assertThat(value.text).isEqualTo("gamma") }
    }

    @Test
    fun obscuredFieldOffersPasteWithoutCopyOrCut() {
        clipboard.setPrimaryClip(ClipData.newPlainText("test", "new"))
        var value = TextFieldValue("old")
        editor(value, password = true, onChange = { value = it })
        openToolbar()
        compose.onNodeWithText(context.getString(android.R.string.copy)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(android.R.string.cut)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(android.R.string.paste)).performTouchInput { click() }
        compose.runOnIdle { assertThat(value.text).isEqualTo("oldnew") }
        compose.onNodeWithTag("editor").assertIsFocused()
    }

    @Test
    fun deviceCompatibilityIsScopedToOplusBrandsFromAndroid16() {
        val sdk = Build.VERSION_CODES.BAKLAVA
        assertThat(needsTextEditingToolbar(sdk, "OPPO", "realme")).isTrue()
        assertThat(needsTextEditingToolbar(sdk, "OnePlus", "oneplus")).isTrue()
        assertThat(needsTextEditingToolbar(sdk, "other", "realme")).isTrue()
        assertThat(needsTextEditingToolbar(sdk - 1, "OPPO", "oppo")).isFalse()
        assertThat(needsTextEditingToolbar(sdk, "Google", "google")).isFalse()
    }

    @Test
    fun menuFitsAboveSelectionOrMovesBelowWhenNeeded() {
        val viewport = IntSize(300, 500)
        val menu = IntSize(180, 50)
        val anchor = IntRect(10, 20, 10, 20)
        assertThat(textEditingPopupPosition(Rect(35f, 100f, 85f, 120f), anchor, viewport, menu, 8))
            .isEqualTo(IntOffset(0, 62))
        assertThat(textEditingPopupPosition(Rect(225f, 5f, 285f, 25f), anchor, viewport, menu, 8))
            .isEqualTo(IntOffset(120, 53))
    }

    @Test
    fun keyboardTopCapsTheMenuWithoutSubtractingTheImeTwice() {
        val selection = Rect(20f, 290f, 40f, 310f)
        val anchor = IntRect.Zero
        val menu = IntSize(150, 60)
        assertThat(textEditingPopupPosition(selection, anchor, IntSize(300, 500), menu, 8, keyboardTop = 250))
            .isEqualTo(IntOffset(0, 190))
        assertThat(textEditingPopupPosition(selection, anchor, IntSize(300, 240), menu, 8, keyboardTop = 250))
            .isEqualTo(IntOffset(0, 180))
    }

    @Suppress("DEPRECATION")
    private fun editor(initial: TextFieldValue, password: Boolean = false, onChange: (TextFieldValue) -> Unit) {
        compose.setContent {
            MiuixTheme {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ProvideTextEditingToolbar(enabled = true) {
                        var value by remember { mutableStateOf(initial) }
                        BasicTextField(
                            value = value,
                            onValueChange = { value = it; onChange(it) },
                            modifier = Modifier.width(200.dp).testTag("editor"),
                            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                        )
                    }
                }
            }
        }
    }

    private fun openToolbar() {
        compose.onNodeWithTag("editor").performTouchInput { longClick(centerLeft.copy(x = 4f)) }
    }
}
