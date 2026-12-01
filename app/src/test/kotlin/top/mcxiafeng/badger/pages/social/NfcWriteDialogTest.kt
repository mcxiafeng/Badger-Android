package top.mcxiafeng.badger.pages.social

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.pages.social.NfcWriteViewModel.Phase
import top.mcxiafeng.badger.ui.glass.RetainedPopupHost
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class NfcWriteDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun outsideClosesWaitingDialogButInsideDoesNot() {
        val show = mutableStateOf(true)
        var cancellations = 0
        compose.setContent {
            MiuixTheme {
                RetainedPopupHost {
                    if (show.value) {
                        NfcWriteDialog(
                            NfcWriteViewModel.UiState(Phase.Waiting, "https://example.com/qq", "请贴近 NFC 标签"),
                            onDismiss = { cancellations++; show.value = false },
                            onAction = {},
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("NFC 标签写入").assertIsDisplayed().performTouchInput { click(center) }
        compose.runOnIdle { assertThat(cancellations).isEqualTo(0) }
        compose.onNodeWithTag("nfc_write_dialog_window").performTouchInput { click(Offset(2f, center.y)) }
        compose.onNodeWithText("NFC 标签写入").assertDoesNotExist()
        compose.runOnIdle {
            assertThat(cancellations).isEqualTo(1)
            show.value = true
        }
        compose.onNodeWithText("请贴近 NFC 标签").assertIsDisplayed()
    }

    @Test
    fun pressingConfirmationDoesNotDismissTheDialog() {
        var confirmations = 0
        var cancellations = 0
        compose.setContent {
            MiuixTheme {
                NfcWriteDialog(
                    NfcWriteViewModel.UiState(Phase.Confirm, "https://example.com/qq", "此标签已有内容"),
                    onDismiss = { cancellations++ },
                    onAction = { confirmations++ },
                )
            }
        }
        compose.onNodeWithText("确认").assertIsDisplayed().performTouchInput { click(center) }
        compose.runOnIdle {
            assertThat(confirmations).isEqualTo(1)
            assertThat(cancellations).isEqualTo(0)
        }
    }
}
