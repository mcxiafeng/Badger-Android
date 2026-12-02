package top.mcxiafeng.badger.pages.social

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.performSemanticsAction
import top.mcxiafeng.badger.ui.designsystem.BadgerAlpha
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.ThemeController
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.PlatformEntry
import top.mcxiafeng.badger.data.UserProfile
import top.mcxiafeng.badger.domain.PlatformProfile
import top.mcxiafeng.badger.pages.social.HceViewModel.ExchangePhase
import top.mcxiafeng.badger.ui.designsystem.BadgerMotion
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w411dp-h891dp-mdpi")
class SocialCardInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val selections = mutableListOf<Int>()
    private var addNavigationCount = 0
    private val platforms = listOf(
        "qq" to PlatformEntry(value = "123", displayName = "QQ昵称"),
        "bilibili" to PlatformEntry(value = "456", displayName = "B站昵称")
    )

    @Test
    fun swipeUpdatesCardThroughPlatformsAndAddWithoutLeakingPreviousSignature() {
        mountScreen(platformCount = 2)
        assertCard("QQ昵称", "QQ签名")

        swipePage(left = true)
        assertCard("B站昵称", "B站签名")
        swipePage(left = true)
        assertCard("添加", null)
        swipePage(left = false)
        assertCard("B站昵称", "B站签名")
        swipePage(left = false)
        assertCard("QQ昵称", "QQ签名")
        composeRule.runOnIdle {
            assertThat(selections).doesNotContain(2)
            assertThat(selections).containsAtLeast(1, 0)
        }
    }

    @Test
    fun singlePlatformCanRestOnAddAndSwipeBackWithoutSnapLoop() {
        mountScreen(platformCount = 1)
        swipePage(left = true)
        assertCard("添加", null)
        composeRule.waitForIdle()
        assertCard("添加", null)
        swipePage(left = false)
        assertCard("QQ昵称", "QQ签名")
        composeRule.runOnIdle { assertThat(selections).isEmpty() }
    }

    @Test
    fun emptyPlatformListDisplaysOnlyAddCardAndCannotChangePlatform() {
        mountScreen(platformCount = 0)
        assertCard("添加", null)
        swipePage(left = true)
        swipePage(left = false)
        assertCard("添加", null)
        composeRule.runOnIdle { assertThat(selections).isEmpty() }
    }

    @Test
    fun addCardRequestsAddPlatformPage() {
        mountScreen(platformCount = 0)
        composeRule.onNodeWithTag("social_business_card").performClick()
        composeRule.runOnIdle { assertThat(addNavigationCount).isEqualTo(1) }
    }

    @Test
    fun nfcMarkAppearsAtTopRightOnlyWhileNfcIsOn() {
        var state by mutableStateOf(HceViewModel.HceUiState(supported = true))
        composeRule.setContent {
            MiuixTheme {
                SocialScreen(uiState = shareableCard(), hceState = state)
            }
        }
        val mark = composeRule.onNodeWithText("碰一碰", useUnmergedTree = true)
        mark.assertDoesNotExist()
        composeRule.runOnIdle { state = state.copy(nfcOn = true) }
        mark.assertIsDisplayed()
        val cover = composeRule.onNodeWithTag("social_business_card").fetchSemanticsNode().boundsInRoot
        val markBounds = mark.fetchSemanticsNode().boundsInRoot
        val inset = with(composeRule.density) { 24.dp.toPx() }
        assertThat(markBounds.top - cover.top).isWithin(1f).of(inset)
        assertThat(cover.right - markBounds.right).isWithin(1f).of(inset)
        composeRule.runOnIdle { state = state.copy(nfcOn = false) }
        mark.assertDoesNotExist()
    }

    @Test
    fun exchangeFailureReturnsToCardAndAnotherTapStartsPreparing() {
        var state by mutableStateOf(HceViewModel.HceUiState(supported = true, nfcOn = true))
        var back = {}
        composeRule.setContent {
            val dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            back = { dispatcher.onBackPressed() }
            MiuixTheme {
                SocialScreen(uiState = shareableCard(), hceState = state,
                    onHceClearMessage = { state = state.copy(exchangePhase = ExchangePhase.Idle, message = null) })
            }
        }
        val cover = composeRule.onNodeWithTag("social_business_card")
        val original = cover.fetchSemanticsNode().boundsInRoot
        cover.performClick()
        composeRule.onNodeWithText("正在准备发送").assertIsDisplayed()
        assertThat(composeRule.onNodeWithTag("nfc_send_face").fetchSemanticsNode().boundsInRoot).isEqualTo(original)
        composeRule.runOnIdle { back() }
        composeRule.runOnIdle { state = state.copy(message = "回传送达未确认", retrySuggested = true) }
        composeRule.onNodeWithText("回传送达未确认").assertIsDisplayed()
        composeRule.onNodeWithText("返回名片").performClick()
        cover.performClick()
        composeRule.onNodeWithTag("nfc_send_face").assertIsDisplayed()
    }

    @Test
    fun completedExchangeReturnsToCardAndKeepsIncomingReceipt() {
        val incoming = HceIncomingContact("receipt-id", "对方名片", null, null)
        var state by mutableStateOf(HceViewModel.HceUiState(supported = true, nfcOn = true,
            exchangePhase = ExchangePhase.Complete, message = "名片已发送", contact = incoming))
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MiuixTheme {
                SocialScreen(uiState = shareableCard(), hceState = state,
                    onHceClearMessage = { state = state.copy(exchangePhase = ExchangePhase.Idle, message = null) })
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText("名片已发送").assertIsDisplayed()
        composeRule.onNodeWithText("返回名片").assertDoesNotExist()
        composeRule.mainClock.advanceTimeBy(BadgerMotion.DURATION_NFC_RESULT + 100L)
        composeRule.onNodeWithTag("social_business_card").assertIsDisplayed()
        composeRule.onNodeWithText("对方名片").assertExists()
    }

    @Test
    fun writeVerificationStaysOpenAndOnlyConfirmedWriteAutoReturns() {
        val link = "https://example.com/profile"
        var state by mutableStateOf(NfcWriteViewModel.UiState(NfcWriteViewModel.Phase.Verify, link))
        var returns = 0
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MiuixTheme {
                NfcWriteCardContent("QQ", link, state, onBack = { returns++ }, onAction = {
                    state = state.copy(phase = NfcWriteViewModel.Phase.Done)
                })
            }
        }
        val duration = NfcReaderMode.WRITE_RELEASE_DELAY_MS
        composeRule.mainClock.advanceTimeBy(duration + 100L)
        composeRule.onNodeWithText("核对标签").assertIsDisplayed()
        composeRule.runOnIdle { assertThat(returns).isEqualTo(0) }
        composeRule.mainClock.autoAdvance = true
        composeRule.onNodeWithText("核对标签").performClick()
        composeRule.onNodeWithText("标签内容已确认").assertIsDisplayed()
        composeRule.onNodeWithText("写下一张").assertDoesNotExist()
        composeRule.runOnIdle { assertThat(returns).isEqualTo(0) }
        composeRule.mainClock.autoAdvance = false
        composeRule.mainClock.advanceTimeBy(duration + 100L)
        composeRule.runOnIdle { assertThat(returns).isEqualTo(1) }
    }

    @Test
    fun floatingQrUsesSelectedPlatformEvenWhenEarlierPlatformHasNoQr() {
        val card = shareableCard().copy(
            platforms = listOf("wechat" to PlatformEntry(displayName = "无二维码的平台")) + shareableCard().platforms +
                ("bilibili" to PlatformEntry(jumpLink = "https://example.com/bilibili")),
            selectedPlatformIndex = 1,
        )
        composeRule.setContent {
            MiuixTheme {
                SocialScreen(uiState = card,
                    hceState = HceViewModel.HceUiState(supported = true, nfcOn = true),
                )
            }
        }
        composeRule.onNodeWithContentDescription("出示二维码").performClick()
        composeRule.onNodeWithTag("qr_share_platform_pager").assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasContentDescription("QQ二维码")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun floatingQrOpensShareAndLongPressOpensTheBackgroundPicker() {
        var pickCount = 0
        var back = {}
        composeRule.setContent {
            val dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            back = { dispatcher.onBackPressed() }
            MiuixTheme {
                SocialScreen(uiState = shareableCard(), onPickCardBackground = { pickCount++ })
            }
        }

        composeRule.onNodeWithContentDescription("放大二维码").assertDoesNotExist()
        composeRule.onNodeWithTag("social_card_qr").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("出示二维码").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("qr_share_platform_pager").assertIsDisplayed()
        composeRule.runOnIdle { back() }
        composeRule.onNodeWithTag("social_business_card").performTouchInput { longClick() }
        composeRule.onNodeWithText("设置名片背景").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("设置名片背景").assertDoesNotExist()
        composeRule.runOnIdle { assertThat(pickCount).isEqualTo(1) }
    }

    @Test
    fun tappingCardStaysPreparingUntilConfiguredAndCanReturnToReceive() {
        composeRule.setContent {
            MiuixTheme {
                SocialScreen(uiState = shareableCard(),
                    hceState = HceViewModel.HceUiState(supported = true, nfcOn = true, enabled = false))
            }
        }
        val card = composeRule.onNodeWithTag("social_business_card")
        card.performClick()
        composeRule.onNodeWithText("正在准备发送").assertIsDisplayed()
        composeRule.onNodeWithText("等待对方贴近").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("出示二维码").assertIsDisplayed()
        composeRule.onNodeWithText("返回接收").performClick()
        card.assertIsDisplayed()
        card.performClick()
        composeRule.onNodeWithText("正在准备发送").assertIsDisplayed()
        swipePage(left = true)
        swipePage(left = false)
        card.assertIsDisplayed()
        composeRule.onNodeWithTag("nfc_send_face").assertDoesNotExist()
    }

    @Test
    fun waitingExplainsHowToReceiveWithAndWithoutALinkAndOffersReturn() {
        var hasLink by mutableStateOf(true)
        var returns = 0
        composeRule.setContent {
            MiuixTheme {
                HceSendFace(HomeNfcSend.Phase.Waiting, hasLink, nfcOn = true, accepting = true,
                    onEnableNfc = {}, onRetry = {}, onBack = { returns++ })
            }
        }
        composeRule.onNodeWithText("等待对方贴近").assertIsDisplayed()
        composeRule.onNodeWithText("停在 Badger 首页", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("系统 NFC 读取链接", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("让一台返回接收", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("返回接收").performClick()
        composeRule.runOnIdle { hasLink = false }
        composeRule.onNodeWithText("打开 Badger 并停在首页", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("系统 NFC 读取链接", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("返回接收").performClick()
        composeRule.runOnIdle { assertThat(returns).isEqualTo(2) }
    }

    @Test
    fun failedSendOffersRetryAndReturnEvenWhenReceivingIsDisabled() {
        var retries = 0
        var returns = 0
        composeRule.setContent {
            MiuixTheme {
                HceSendFace(HomeNfcSend.Phase.Failed, hasLink = false, nfcOn = true, accepting = false,
                    onEnableNfc = {}, onRetry = { retries++ }, onBack = { returns++ })
            }
        }
        composeRule.onNodeWithText("无法启动 NFC 发送").assertIsDisplayed()
        composeRule.onNodeWithText("等待对方贴近").assertDoesNotExist()
        composeRule.onNodeWithText("重试发送").performClick()
        composeRule.onNodeWithText("返回首页").performClick()
        composeRule.runOnIdle {
            assertThat(retries).isEqualTo(1)
            assertThat(returns).isEqualTo(1)
        }
    }

    @Test
    fun accountWithoutHttpsCanUseItsQrInstead() {
        val card = shareableCard().copy(platforms = listOf("qq" to PlatformEntry(value = "123456789")))
        composeRule.setContent {
            MiuixTheme {
                SocialScreen(uiState = card,
                    hceState = HceViewModel.HceUiState(supported = true, nfcOn = true))
            }
        }
        composeRule.onNodeWithTag("social_business_card").performClick()
        composeRule.onNodeWithText("正在准备发送").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("出示二维码").performClick()
        composeRule.onNodeWithTag("qr_share_platform_pager").assertIsDisplayed()
    }

    @Test
    fun longPressKeepsWritingAndProfileActions() {
        var opens = 0
        var writeKey: String? = null
        composeRule.setContent {
            MiuixTheme {
                SocialScreen(uiState = shareableCard(),
                    hceState = HceViewModel.HceUiState(supported = true, nfcOn = true),
                    onOpenNfcWrite = { writeKey = it },
                    onNavigateToProfile = { opens++ })
            }
        }
        val card = composeRule.onNodeWithTag("social_business_card")
        card.performTouchInput { longClick() }
        composeRule.onNodeWithText("与旧版 Badger 互换").assertDoesNotExist()
        composeRule.onNodeWithText("写入 NFC 标签").assertIsDisplayed().performClick()
        card.performTouchInput { longClick() }
        composeRule.onNodeWithText("查看名片").assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertThat(writeKey).isEqualTo("qq")
            assertThat(opens).isEqualTo(1)
        }
    }

    @Test
    fun ignoringIncomingCardDismissesOnlyThatReceipt() {
        val incoming = HceIncomingContact("receipt-id", "对方名片", null, null)
        var state by mutableStateOf(HceViewModel.HceUiState(contact = incoming))
        var ignored: String? = null
        composeRule.setContent {
            MiuixTheme {
                SocialScreen(uiState = shareableCard(), hceState = state, onHceDismiss = {
                    ignored = it
                    state = state.copy(contact = null)
                })
            }
        }
        composeRule.onNodeWithText("忽略").performScrollTo().performClick()
        composeRule.onNodeWithText("对方名片").assertDoesNotExist()
        composeRule.onNodeWithTag("social_business_card").assertIsDisplayed()
        composeRule.runOnIdle { assertThat(ignored).isEqualTo(incoming.id) }
    }

    @Test
    fun nameOnlyCardCanExchangeAndKeepsSeparateAddPlatformEntry() {
        var additions = 0
        composeRule.setContent {
            MiuixTheme {
                SocialScreen(
                    uiState = SocialUiState(profile = UserProfile(name = "我的名字", bio = "我的简介")),
                    hceState = HceViewModel.HceUiState(supported = true, nfcOn = true),

                    onNavigateToAddPlatform = { additions++ },
                )
            }
        }
        assertCard("我的名字", "我的简介")
        composeRule.onNodeWithTag("social_business_card").performClick()
        composeRule.onNodeWithText("正在准备发送").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("添加平台").performClick()
        composeRule.runOnIdle {
            assertThat(additions).isEqualTo(1)
        }
    }

    @Test
    fun unsupportedDeviceKeepsPreviewAndQrWithoutLegacyControls() {
        var opens = 0
        composeRule.setContent { MiuixTheme { SocialScreen(uiState = shareableCard(), onNavigateToProfile = { opens++ }) } }
        composeRule.onNodeWithTag("social_business_card").performClick()
        composeRule.onNodeWithText("查看名片").performClick()
        composeRule.runOnIdle { assertThat(opens).isEqualTo(1) }
        composeRule.onNodeWithText("碰一碰").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("出示二维码").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("更多名片操作").assertDoesNotExist()
        composeRule.onNodeWithText("写入 NFC 标签").assertDoesNotExist()
    }

    @Test
    fun narrowLargeFontKeepsWriteConfirmationAndIncomingSaveReachable() {
        val incoming = HceIncomingContact("receipt-id", "对方名片", "简介", null)
        var state by mutableStateOf(HceViewModel.HceUiState(supported = true, nfcOn = true, contact = incoming))
        var saved: String? = null
        var writing by mutableStateOf(false)
        val link = "https://example.com/profile/very-long-public-address-for-this-platform"
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                MiuixTheme {
                    Box(Modifier.width(320.dp).fillMaxHeight()) {
                        SocialScreen(uiState = shareableCard(), hceState = state,
                            onNavigateToProfile = {},
                            onOpenNfcWrite = { writing = true },
                            writeFace = if (writing) { _ ->
                                NfcWriteCardContent("QQ", link,
                                    NfcWriteViewModel.UiState(NfcWriteViewModel.Phase.Confirm,
                                        text = "此标签已有内容，确认后将替换原内容"),
                                    onBack = { writing = false }, onAction = {})
                            } else null,
                            onHceSave = { receipt ->
                                saved = receipt
                                state = state.copy(contact = null, incomingMessage = "联系人已保存")
                            },
                        )
                    }
                }
            }
        }
        composeRule.onNodeWithTag("social_business_card").performTouchInput { longClick() }
        composeRule.onNodeWithText("写入 NFC 标签").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("nfc_exchange_face").assertDoesNotExist()
        composeRule.onNodeWithText(link).assertIsDisplayed()
        composeRule.onNodeWithText("此标签已有内容，确认后将替换原内容").assertIsDisplayed()
        composeRule.onNodeWithText("确认更改").assertIsDisplayed()
        composeRule.onNodeWithText("返回名片").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("存为联系人").performScrollTo().performClick()
        composeRule.onNodeWithText("联系人已保存").assertExists()
        composeRule.onNodeWithTag("social_business_card").assertIsDisplayed()
        composeRule.onNodeWithText("对方名片").assertDoesNotExist()
        composeRule.runOnIdle { assertThat(saved).isEqualTo(incoming.id) }
    }

    private fun shareableCard() = SocialUiState(
        profile = UserProfile(name = "我的名片"),
        platforms = listOf("qq" to PlatformEntry(jumpLink = "https://example.com/profile")),
    )

    @Test
    fun writingReplacesOnlyTheCardAndBackRestoresItAtTheSameSize() {
        val state = HceViewModel.HceUiState(supported = true, nfcOn = true)
        var writing by mutableStateOf(false)
        var back = {}
        composeRule.setContent {
            val dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            back = { dispatcher.onBackPressed() }
            val close = { writing = false }
            MiuixTheme {
                SocialScreen(
                    uiState = shareableCard(), hceState = state,
                    onNavigateToProfile = {},
                    onOpenNfcWrite = { writing = true },
                    onCloseNfcWrite = close,
                    writeFace = if (writing) { _ ->
                        NfcWriteCardContent("QQ", "https://example.com/profile",
                            NfcWriteViewModel.UiState(NfcWriteViewModel.Phase.Waiting), close, onAction = {})
                    } else null,
                )
            }
        }
        val cover = composeRule.onNodeWithTag("social_business_card")
        val original = cover.fetchSemanticsNode().boundsInRoot
        cover.performTouchInput { longClick() }
        composeRule.onNodeWithText("写入 NFC 标签").performClick()
        composeRule.onNodeWithText("首页").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("出示二维码").assertIsDisplayed()
        composeRule.onNodeWithTag("nfc_exchange_face").assertDoesNotExist()
        assertThat(composeRule.onNodeWithTag("nfc_write_face").fetchSemanticsNode().boundsInRoot).isEqualTo(original)

        composeRule.runOnIdle { back() }
        assertThat(cover.fetchSemanticsNode().boundsInRoot).isEqualTo(original)
        cover.performTouchInput { longClick() }
        composeRule.onNodeWithText("写入 NFC 标签").performClick()
        composeRule.onNodeWithText("取消").assertDoesNotExist()
        composeRule.runOnIdle { back() }
        cover.assertIsDisplayed()
    }

    @Test
    fun titleAndSignatureStayAtBottomLeftWithAndWithoutBackgroundImage() {
        var cover by mutableStateOf<Bitmap?>(null)
        composeRule.setContent {
            MiuixTheme {
                Scaffold {
                    BlueBusinessCard(
                        cardBitmap = cover,
                        profileName = "QQ昵称",
                        profileBio = "QQ签名",
                        profileLoaded = true,
                    )
                }
            }
        }
        assertBottomLeft()
        composeRule.runOnIdle { cover = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888) }
        assertBottomLeft()
    }

    @Test
    fun photoTextFillStaysIndependentOfLightAndDarkModeWhileThePhotoCanChange() {
        var dark by mutableStateOf(false)
        var cover by mutableStateOf(Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.WHITE)
        })
        composeRule.setContent {
            val controller = remember(dark) {
                ThemeController(colorSchemeMode = if (dark) ColorSchemeMode.Dark else ColorSchemeMode.Light)
            }
            MiuixTheme(controller = controller) {
                BlueBusinessCard(
                    cardBitmap = cover,
                    profileName = "名片名字",
                    profileBio = "名片签名",
                    profileLoaded = true,
                )
            }
        }
        assertTextFill(Color.Black)
        composeRule.runOnIdle { dark = true }
        assertTextFill(Color.Black)
        composeRule.runOnIdle {
            cover = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(AndroidColor.BLACK) }
        }
        assertTextFill(Color.White)
        composeRule.runOnIdle { dark = false }
        assertTextFill(Color.White)
    }

    private fun assertTextFill(expected: Color) {
        composeRule.waitForIdle()
        mapOf("social_business_card_name" to expected,
            "social_business_card_signature" to expected.copy(alpha = BadgerAlpha.AVATAR_TEXT_ALPHA)).forEach { (tag, fill) ->
            composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                    val layouts = mutableListOf<TextLayoutResult>()
                    assertThat(action(layouts)).isTrue()
                    assertThat(layouts.single().layoutInput.style.color).isEqualTo(fill)
                }
        }
    }

    private fun mountScreen(platformCount: Int) {
        composeRule.setContent {
            var state by remember {
                mutableStateOf(SocialUiState(
                    profile = UserProfile(name = "全局名字", bio = "全局简介"),
                    platforms = platforms.take(platformCount),
                    platformProfiles = mapOf(
                        "qq" to PlatformProfile("QQ昵称", "QQ签名"),
                        "bilibili" to PlatformProfile("B站昵称", "B站签名")
                    )
                ))
            }
            MiuixTheme {
                Box(Modifier.fillMaxSize()) {
                    SocialScreen(
                        uiState = state,
                        onNavigateToAddPlatform = { addNavigationCount++ },
                        onSelectPlatform = { index ->
                            selections += index
                            state = state.copy(selectedPlatformIndex = index)
                        }
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun swipePage(left: Boolean) {
        val distance = with(composeRule.density) { 132.dp.toPx() }
        composeRule.onNodeWithTag("social_platform_pager").performTouchInput {
            swipe(center, center.copy(x = center.x + if (left) -distance else distance), 600L)
        }
        composeRule.waitForIdle()
    }

    private fun assertCard(name: String, signature: String?) {
        composeRule.onNodeWithTag("social_business_card_name", useUnmergedTree = true).assertTextEquals(name)
        val signatureNode = composeRule.onNodeWithTag("social_business_card_signature", useUnmergedTree = true)
        if (signature == null) signatureNode.assertDoesNotExist() else signatureNode.assertTextEquals(signature)
    }

    private fun assertBottomLeft() {
        composeRule.waitForIdle()
        val card = composeRule.onNodeWithTag("social_business_card").fetchSemanticsNode().boundsInRoot
        assertThat(card.width).isWithin(1f).of(card.height * 5f / 3f)
        val title = composeRule.onNodeWithTag("social_business_card_name", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val signature = composeRule.onNodeWithTag("social_business_card_signature", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val inset = with(composeRule.density) { 24.dp.toPx() }
        assertThat(title.left - card.left).isWithin(1f).of(inset)
        assertThat(card.bottom - signature.bottom).isWithin(1f).of(inset)
        assertThat(signature.left).isEqualTo(title.left)
        assertThat(signature.top).isAtLeast(title.bottom)
    }
}
