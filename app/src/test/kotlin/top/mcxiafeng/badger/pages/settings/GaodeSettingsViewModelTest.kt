package top.mcxiafeng.badger.pages.settings

import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import top.mcxiafeng.badger.data.repository.GaodeConfig
import top.mcxiafeng.badger.data.repository.GaodeException
import top.mcxiafeng.badger.data.repository.GaodeRegionRepository
import top.mcxiafeng.badger.data.repository.GaodeService.Domestic
import top.mcxiafeng.badger.data.repository.GaodeService.Overseas
import top.mcxiafeng.badger.testutil.MainDispatcherRule

@OptIn(ExperimentalCoroutinesApi::class)
class GaodeSettingsViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val config = mockk<GaodeConfig>()
    private val repository = mockk<GaodeRegionRepository>()
    private lateinit var vm: GaodeSettingsViewModel

    @After
    fun tearDown() {
        if (::vm.isInitialized) vm.viewModelScope.cancel()
    }

    @Test
    fun cancelRetrySaveAndRemoveOnlyAffectTheEditedServiceAndNeverSendAProbe() = runTest {
        coEvery { config.getApiKey(Domestic) } returns "old-domestic"
        coEvery { config.getApiKey(Overseas) } returns "" andThen "" andThen "" andThen "new-foreign"
        coEvery { config.setApiKey("new-foreign", Overseas) } throws IllegalStateException("new-foreign") andThen Unit
        coEvery { config.setApiKey("", Overseas) } returns Unit
        vm = GaodeSettingsViewModel(config, repository)
        advanceUntilIdle()
        val foreign = vm.stateFor(Overseas)
        assertThat(foreign.value.configured).isFalse()
        vm.editKey(Overseas)
        advanceUntilIdle()
        vm.onKeyChanged("discarded")
        vm.dismissEditor()
        assertThat(vm.editor.value).isNull()
        vm.editKey(Overseas)
        advanceUntilIdle()
        assertThat(vm.editor.value?.draft).isEmpty()
        vm.onKeyChanged(" new-foreign ")
        vm.saveKey()
        advanceUntilIdle()
        assertThat(vm.editor.value?.draft).isEqualTo(" new-foreign ")
        assertThat(vm.editor.value?.error).doesNotContain("new-foreign")
        assertThat(vm.editor.value.toString()).doesNotContain("new-foreign")
        assertThat(foreign.value.configured).isFalse()
        vm.saveKey()
        advanceUntilIdle()
        assertThat(vm.editor.value).isNull()
        assertThat(foreign.value.configured).isTrue()
        assertThat(foreign.value.message).isNull()
        vm.editKey(Overseas)
        advanceUntilIdle()
        vm.onKeyChanged("")
        assertThat(vm.editor.value?.removing).isTrue()
        vm.saveKey()
        advanceUntilIdle()
        assertThat(foreign.value.configured).isFalse()
        assertThat(vm.stateFor(Domestic).value.configured).isTrue()
        coVerify(exactly = 0) { config.setApiKey(any(), Domestic) }
        coVerify(exactly = 0) { repository.verifyService(any()) }
    }

    @Test
    fun delayedDomesticSuccessCannotReplaceOverseasDenialAndRetryStaysLocalToThatRow() = runTest {
        coEvery { config.getApiKey(any()) } returns "configured"
        val domesticResponse = CompletableDeferred<Int>()
        coEvery { repository.verifyService(Domestic) } coAnswers { domesticResponse.await() }
        coEvery { repository.verifyService(Overseas) } throws GaodeException("海外权限未开通") andThen 47
        vm = GaodeSettingsViewModel(config, repository)
        advanceUntilIdle()
        val domestic = vm.stateFor(Domestic)
        val overseas = vm.stateFor(Overseas)
        vm.testConnection(Domestic)
        vm.testConnection(Domestic)
        vm.testConnection(Overseas)
        advanceUntilIdle()
        assertThat(domestic.value.busy).isTrue()
        assertThat(overseas.value.hasError).isTrue()
        domesticResponse.complete(34)
        advanceUntilIdle()
        assertThat(domestic.value.message).contains("中国的 34")
        assertThat(overseas.value.message).isEqualTo("海外权限未开通")
        vm.testConnection(Overseas)
        advanceUntilIdle()
        assertThat(overseas.value.message).contains("日本的 47")
        assertThat(overseas.value.hasError).isFalse()
        assertThat(domestic.value.message).contains("中国的 34")
        coVerify(exactly = 1) { repository.verifyService(Domestic) }
        coVerify(exactly = 2) { repository.verifyService(Overseas) }
    }
}
