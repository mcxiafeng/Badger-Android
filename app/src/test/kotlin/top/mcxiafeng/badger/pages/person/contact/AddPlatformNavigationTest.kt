package top.mcxiafeng.badger.pages.person.contact

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.Contact
import top.mcxiafeng.badger.data.repository.ContactRepository
import top.mcxiafeng.badger.domain.ParsePlatformInputUseCase
import top.mcxiafeng.badger.ui.navigation.Route
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.nav.core.NavController
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.navBackStackOf
import top.yukonga.miuix.kmp.nav.transition.NavTransitions
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, qualifiers = "w411dp-h1000dp-mdpi")
class AddPlatformNavigationTest {
    @get:Rule val composeRule = createComposeRule()
    private val repository = mockk<ContactRepository>()
    private lateinit var viewModel: AddPlatformViewModel
    private val controller = NavController(navBackStackOf(Route.MainTabs, Route.AddPlatform(CONTACT_ID)))
    private val owner = object : NavigationEventDispatcherOwner {
        override val navigationEventDispatcher = NavigationEventDispatcher()
    }
    private val input = DirectNavigationEventInput().also { owner.navigationEventDispatcher.addInput(it) }
    private var navigationBackCount = 0
    private var pageBackCount = 0

    @Before
    fun setUp() {
        coEvery { repository.getContactById(CONTACT_ID) } returns Contact(id = CONTACT_ID, name = "联系人")
        coEvery { repository.getContactPlatformKeys(CONTACT_ID) } returns emptySet()
        viewModel = AddPlatformViewModel(repository, ParsePlatformInputUseCase(), SavedStateHandle())
    }

    @Test
    fun emptyPageLeavesSystemBackToNavigation() {
        mount()
        systemBack()

        assertThat(navigationBackCount).isEqualTo(1)
        assertThat(pageBackCount).isEqualTo(0)
        assertThat(controller.backStack.toList()).containsExactly(Route.MainTabs)
        composeRule.onNodeWithText("来源页面").assertExists()
        composeRule.onNodeWithText("放弃添加？").assertDoesNotExist()
    }

    @Test
    fun systemBackReturnsThroughStepsBeforeLeavingPage() {
        mount()
        composeRule.runOnIdle {
            viewModel.openManual()
            viewModel.selectPlatform("github")
        }
        systemBack()
        assertThat(viewModel.uiState.value.step).isEqualTo(AddPlatformStep.MANUAL)
        assertThat(controller.backStack.size).isEqualTo(2)
        systemBack()
        assertThat(viewModel.uiState.value.step).isEqualTo(AddPlatformStep.AUTOMATIC)
        assertThat(controller.backStack.size).isEqualTo(2)
        assertThat(navigationBackCount).isEqualTo(0)
        assertThat(pageBackCount).isEqualTo(0)
        systemBack()
        assertThat(navigationBackCount).isEqualTo(1)
    }

    @Test
    fun draftRequiresConfirmationAndContinueKeepsInput() {
        mount()
        composeRule.runOnIdle { viewModel.updateInput("QQ:123456") }
        systemBack()
        composeRule.onNodeWithText("放弃添加？").assertExists()
        assertThat(controller.backStack.size).isEqualTo(2)
        composeRule.onNodeWithText("继续填写").performClick()
        composeRule.onNodeWithText("放弃添加？").assertDoesNotExist()
        assertThat(viewModel.uiState.value.input).isEqualTo("QQ:123456")

        systemBack()
        composeRule.onNodeWithText("放弃添加").performClick()
        composeRule.waitForIdle()
        assertThat(controller.backStack.toList()).containsExactly(Route.MainTabs)
        assertThat(pageBackCount).isEqualTo(1)
        assertThat(navigationBackCount).isEqualTo(0)
        coVerify(exactly = 0) { repository.addContactPlatforms(any(), any()) }
    }

    private fun mount() {
        composeRule.setContent {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner) {
                MiuixTheme {
                    NavDisplay(navController = controller, transition = NavTransitions.None,
                        onBack = {
                            navigationBackCount++
                            controller.pop()
                        }) {
                        entry<Route.MainTabs> { Text("来源页面") }
                        entry<Route.AddPlatform> { route ->
                            AddPlatformPage(contactId = route.contactId, viewModel = viewModel,
                                onBack = {
                                    pageBackCount++
                                    controller.pop()
                                })
                        }
                    }
                }
            }
        }
        composeRule.waitUntil { !viewModel.uiState.value.isLoading }
        composeRule.waitForIdle()
    }

    private fun systemBack() {
        composeRule.runOnIdle { input.backCompleted() }
        composeRule.waitForIdle()
    }

    private companion object { const val CONTACT_ID = 42L }
}
