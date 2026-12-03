package top.mcxiafeng.badger.pages.setupguide

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.lifecycle.SavedStateHandle
import top.mcxiafeng.badger.domain.ResolvePlatformEntryUseCase
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import top.mcxiafeng.badger.network.ContactNetworkResolver
import top.mcxiafeng.badger.network.ContactType
import top.mcxiafeng.badger.network.NetworkResolveResult
import kotlinx.coroutines.flow.flowOf
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.ContactPlatform
import top.mcxiafeng.badger.data.MY_CONTACT_ID
import top.mcxiafeng.badger.data.repository.ContactRepository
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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import top.mcxiafeng.badger.data.PlatformEntry
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SetupGuideScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun emptyPlatformStepCanContinueAndBackReturnsWithoutExtraSteps() {
        var complete = false
        var add = false
        compose.setContent {
            MiuixTheme {
                var state by remember { mutableStateOf(SetupGuideUiState(isLoaded = true)) }
                SetupGuideScreen(state,
                    onBack = { state = state.copy(step = SetupStep.entries[state.step.ordinal - 1]) },
                    onNext = {
                        if (state.step == SetupStep.Profile) complete = true
                        else state = state.copy(step = SetupStep.entries[state.step.ordinal + 1])
                    }, onRetry = {}) { step ->
                    when (step) {
                        SetupStep.Welcome -> Text("Badger")
                        SetupStep.Platforms -> SetupStepPlatforms(state, { add = true }, {}, { _, _ -> })
                        SetupStep.Profile -> SetupStepProfile(state,
                            { state = state.copy(nameInput = it) }, {}, {})
                    }
                }
            }
        }
        compose.onNodeWithText("开始").performClick()
        compose.onNodeWithText("添加平台").performClick()
        assertThat(add).isTrue()
        compose.onNodeWithText("暂不添加").performClick()
        compose.onNodeWithText("确认你的名片").assertIsDisplayed()
        compose.onNodeWithContentDescription("上一步").performClick()
        compose.onNodeWithText("添加社交账号").assertIsDisplayed()
        compose.onNodeWithText("暂不添加").performClick()
        compose.onNodeWithText("开始使用").performClick()
        assertThat(complete).isTrue()
        compose.onNodeWithText("导航栏").assertDoesNotExist()
        compose.onNodeWithText("设置完成").assertDoesNotExist()
    }

    @Test
    fun firstPlatformPlaceholderHasPersistentLabelAndManualTypingReplacesIt() {
        var entered = ""
        compose.setContent {
            MiuixTheme {
                var state by remember { mutableStateOf(SetupGuideUiState(isLoaded = true,
                    step = SetupStep.Profile, platforms = listOf(
                        SetupPlatform("github", PlatformEntry(displayName = "Octocat", jumpLink = ""))))) }
                SetupStepProfile(state, {
                    entered = it
                    state = state.copy(nameInput = it)
                }, {}, {})
            }
        }
        compose.onNode(hasText("Octocat") and hasAnyAncestor(hasTestTag("setup_name")), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("setup_name").performTextInput("我的昵称")
        assertThat(entered).isEqualTo("我的昵称")
        compose.onNodeWithText("昵称").assertIsDisplayed()
        compose.onNodeWithTag("setup_name").assertTextContains("我的昵称")
        compose.onNode(hasText("Octocat") and hasAnyAncestor(hasTestTag("setup_name")), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun compactViewportWithLargeFontKeepsSubmitOutsideScrollingContent() {
        compose.setContent {
            MiuixTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                    Box(Modifier.width(320.dp).height(360.dp)) {
                        val state = SetupGuideUiState(isLoaded = true, step = SetupStep.Profile)
                        SetupGuideScreen(state, {}, {}, {}) {
                            SetupStepProfile(state, {}, {}, {})
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("开始使用").assertIsDisplayed()
        compose.onNodeWithText("开始使用").performClick()
        val footer = compose.onNodeWithText("开始使用").fetchSemanticsNode().boundsInRoot
        val header = compose.onNodeWithContentDescription("上一步").fetchSemanticsNode().boundsInRoot
        assertThat(footer.top).isGreaterThan(header.bottom)
    }

    @Test
    fun realRouteUsesSystemBackAndCompletesOnlyAfterSavingPlatformSuggestion() {
        val repository = mockk<ContactRepository>()
        val assets = mockk<SetupGuideAssets>()
        val resolver = mockk<ResolvePlatformEntryUseCase>()
        every { resolver.canFetchProfile(any()) } returns false
        every { repository.observeContactById(MY_CONTACT_ID) } returns flowOf(Contact(id = MY_CONTACT_ID, name = "用户"))
        every { repository.observeContactPlatforms(MY_CONTACT_ID) } returns flowOf(listOf(
            ContactPlatform(id = 1, contactId = MY_CONTACT_ID, platformKey = "github", value = "account", displayName = "Octocat")))
        coEvery { assets.loadAvatar(any(), any()) } returns null
        every { assets.complete() } returns Unit
        var savedName: String? = null
        coEvery { repository.updateContactIdentity(any(), any(), any(), any()) } coAnswers {
            savedName = secondArg()
        }
        var completed = false
        var dispatcher: OnBackPressedDispatcher? = null
        compose.setContent {
            MiuixTheme {
                dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
                val vm = remember { SetupGuideViewModel(repository, assets, SavedStateHandle(), resolver) }
                SetupGuideRoute(onComplete = { completed = true }, onNavigateToAddPlatform = {}, viewModel = vm)
            }
        }
        compose.onNodeWithText("开始").performClick()
        compose.onNodeWithText("继续").performClick()
        compose.onNodeWithText("确认你的名片").performTouchInput { swipeLeft() }
        assertThat(completed).isFalse()
        compose.runOnIdle { requireNotNull(dispatcher).onBackPressed() }
        compose.onNodeWithText("添加社交账号").assertIsDisplayed()
        compose.onNodeWithText("继续").performClick()
        compose.onNodeWithText("开始使用").performClick()
        compose.waitUntil { completed }
        assertThat(savedName).isEqualTo("Octocat")
        verify(exactly = 1) { assets.complete() }
    }

    @Test
    fun realRouteAutofillsOriginalNicknameFieldWithoutExtraStatusUi() {
        mockkObject(ContactNetworkResolver)
        try {
            val gate = CompletableDeferred<NetworkResolveResult?>()
            coEvery { ContactNetworkResolver.getResultInfo(any(), any(), ContactType.GitHub) } coAnswers { gate.await() }
            val repository = mockk<ContactRepository>()
            val assets = mockk<SetupGuideAssets>()
            val platforms = MutableStateFlow(listOf(ContactPlatform(id = 1, contactId = MY_CONTACT_ID,
                platformKey = "github", value = "octocat", jumpLink = "https://github.com/octocat")))
            every { repository.observeContactById(MY_CONTACT_ID) } returns flowOf(Contact(id = MY_CONTACT_ID, name = "用户"))
            every { repository.observeContactPlatforms(MY_CONTACT_ID) } returns platforms
            coEvery { repository.enrichContactPlatform(any(), any(), any(), any()) } coAnswers {
                platforms.value = listOf(platforms.value.single().copy(displayName = arg<PlatformEntry>(3).displayName))
                platforms.value.single()
            }
            coEvery { assets.loadAvatar(any(), any()) } returns null
            every { assets.complete() } returns Unit
            var savedName: String? = null
            coEvery { repository.updateContactIdentity(any(), any(), any(), any()) } coAnswers { savedName = secondArg() }
            var completed = false
            compose.setContent {
                MiuixTheme {
                    val vm = remember { SetupGuideViewModel(repository, assets, SavedStateHandle(), ResolvePlatformEntryUseCase()) }
                    SetupGuideRoute({ completed = true }, {}, vm)
                }
            }
            compose.onNodeWithText("开始").performClick()
            compose.onNodeWithText("继续").performClick()
            compose.onNodeWithText("octocat").assertDoesNotExist()
            compose.onNodeWithText("正在获取昵称和头像…").assertDoesNotExist()
            compose.onNodeWithText("开始使用").assertIsDisplayed().assertIsEnabled()
            compose.runOnIdle { gate.complete(NetworkResolveResult("Octocat", "", "",
                mutableMapOf("github" to "octocat"), ContactType.GitHub)) }
            compose.waitUntil(timeoutMillis = 10_000) {
                ShadowLooper.idleMainLooper()
                platforms.value.single().displayName == "Octocat"
            }
            compose.onNodeWithTag("setup_name").performScrollTo()
            compose.onNode(hasText("Octocat") and hasAnyAncestor(hasTestTag("setup_name")), useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("已获取昵称，头像暂不可用").assertDoesNotExist()
            compose.onNodeWithText("开始使用").performClick()
            compose.waitUntil { completed }
            assertThat(savedName).isEqualTo("Octocat")
        } finally {
            unmockkObject(ContactNetworkResolver)
        }
    }

    @Test
    fun savingDisablesSubmitAndBack() {
        compose.setContent {
            MiuixTheme {
                val state = SetupGuideUiState(isLoaded = true, step = SetupStep.Profile, isSaving = true)
                SetupGuideScreen(state, {}, {}, {}) { SetupStepProfile(state, {}, {}, {}) }
            }
        }
        compose.onNodeWithText("正在保存…").assertIsNotEnabled()
        compose.onNodeWithContentDescription("上一步").assertIsNotEnabled()
        compose.onNodeWithTag("setup_name").assertIsNotEnabled()
    }
}
