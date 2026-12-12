package top.mcxiafeng.badger.pages.settings

import android.content.Context
import androidx.lifecycle.viewModelScope
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import top.mcxiafeng.badger.ai.AiTagGenerator
import top.mcxiafeng.badger.ai.AiTagGenerator.AuthorizationTarget
import top.mcxiafeng.badger.ocr.AiOcrConfig
import top.mcxiafeng.badger.testutil.MainDispatcherRule

@OptIn(ExperimentalCoroutinesApi::class)
class AiTagSettingsViewModelTest {
    @get:Rule val main = MainDispatcherRule(UnconfinedTestDispatcher())
    private val context = mockk<Context>()
    private val generator = mockk<AiTagGenerator>()
    private val target = AuthorizationTarget("https://tags.example.invalid", "test-model", "test-id")
    private lateinit var vm: AiTagSettingsViewModel

    @Before
    fun setUp() {
        mockkObject(AiOcrConfig)
        every { AiOcrConfig.isAiTagEnabled(context) } returns true
        every { AiOcrConfig.getTagModel(context) } returns target.model
        every { AiOcrConfig.configuredTagTarget(context) } returns target
        vm = AiTagSettingsViewModel(context, generator)
    }

    @After
    fun tearDown() {
        vm.viewModelScope.cancel()
        unmockkObject(AiOcrConfig)
    }

    @Test
    fun leavingImmediatelyCannotDropConsentRevocation() = runBlocking {
        withTimeout(TEST_TIMEOUT_MS) {
            var granted: AuthorizationTarget? = target
            coEvery { generator.authorizationTarget() } coAnswers { granted }
            every { AiOcrConfig.setAiTagPrivacyAgreed(context, false) } answers {
                granted = null
                true
            }
            refreshAndAwait()
            vm.setConsent(null)
            vm.viewModelScope.cancel()
            verify(exactly = 1) { AiOcrConfig.setAiTagPrivacyAgreed(context, false) }
            assertNull(vm.state.value.authorized)
        }
    }

    @Test
    fun noProbeUntilExplicitTapAndConfigurationChangeDiscardsLateResult() = runBlocking {
        withTimeout(TEST_TIMEOUT_MS) {
            val reply = CompletableDeferred<Unit>()
            coEvery { generator.authorizationTarget() } returns null
            coEvery { generator.testConnection(target) } coAnswers { reply.await() }
            refreshAndAwait()
            vm.testConnection()
            coEvery { generator.authorizationTarget() } returns target
            refreshAndAwait()
            coVerify(exactly = 0) { generator.testConnection(any()) }
            vm.testConnection()
            vm.testConnection()
            vm.state.first { it.testing }
            coEvery { generator.authorizationTarget() } returns null
            refreshAndAwait()
            reply.complete(Unit)
            assertNull(vm.state.value.authorized)
            assertNull(vm.state.value.message)
            assertFalse(vm.state.value.testing)
            coVerify(exactly = 1) { generator.testConnection(target) }
        }
    }

    private suspend fun refreshAndAwait() {
        vm.refresh()
        vm.state.first { !it.checking }
    }

    private companion object { const val TEST_TIMEOUT_MS = 5_000L }
}
