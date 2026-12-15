package top.mcxiafeng.badger.data.repository

import android.content.SharedPreferences
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Test

class GaodeConfigTest {
    @Test
    fun unavailableEncryptionRejectsReadAndWriteWithoutReportingSuccess() = runTest {
        val config = GaodeConfig { throw IllegalStateException("Keystore unavailable") }

        val read = runCatching { config.getApiKey() }
        val write = runCatching { config.setApiKey("candidate-key") }

        assertThat(read.exceptionOrNull()).isInstanceOf(GaodeException::class.java)
        assertThat(read.exceptionOrNull()?.message).contains("无法读取高德 Key")
        assertThat(write.exceptionOrNull()).isInstanceOf(GaodeException::class.java)
        assertThat(write.exceptionOrNull()?.message).contains("无法保存高德 Key")
    }

    @Test
    fun existingDomesticKeyIsPreservedWhenOverseasKeyIsSavedAndCleared() = runTest {
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        val prefs = mockk<SharedPreferences>()
        every { prefs.getString("api_key", "") } returns "legacy-domestic-key"
        every { prefs.getString("overseas_api_key", "") } returns null
        every { prefs.edit() } returns editor
        every { editor.commit() } returns true
        val config = GaodeConfig { prefs }

        assertThat(config.getApiKey()).isEqualTo("legacy-domestic-key")
        assertThat(config.getApiKey(GaodeService.Overseas)).isEmpty()
        config.setApiKey("new-overseas-key", GaodeService.Overseas)
        assertThat(config.getApiKey(GaodeService.Overseas)).isEqualTo("new-overseas-key")
        config.setApiKey("", GaodeService.Overseas)
        assertThat(config.getApiKey(GaodeService.Overseas)).isEmpty()
        assertThat(config.getApiKey()).isEqualTo("legacy-domestic-key")
        verify(exactly = 1) { editor.putString("overseas_api_key", "new-overseas-key") }
        verify(exactly = 1) { editor.remove("overseas_api_key") }
        verify(exactly = 0) { editor.remove("api_key") }
    }

    @Test
    fun failedDiskWriteKeepsLastSavedKey_andRetryCanSucceed() = runTest {
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        val prefs = mockk<SharedPreferences>()
        every { prefs.getString("api_key", "") } returns "previous-key"
        every { prefs.getString("overseas_api_key", "") } returns null
        every { prefs.edit() } returns editor
        every { editor.commit() } returns false andThen true andThen true
        val config = GaodeConfig { prefs }

        val failed = runCatching { config.setApiKey("candidate-key") }
        assertThat(failed.exceptionOrNull()).isInstanceOf(GaodeException::class.java)
        assertThat(config.getApiKey()).isEqualTo("previous-key")

        config.setApiKey("candidate-key")
        assertThat(config.getApiKey()).isEqualTo("candidate-key")
        config.setApiKey("")
        assertThat(config.getApiKey()).isEmpty()
        verify(exactly = 2) { editor.putString("api_key", "candidate-key") }
        verify(exactly = 1) { editor.remove("api_key") }
    }
    @Test
    fun failedDomesticClearCannotBePersistedBySavingOverseas() = runTest {
        val original = mapOf("api_key" to "previous-key")
        val memory = original.toMutableMap()
        val disk = original.toMutableMap()
        val pending = mutableMapOf<String, String?>()
        val prefs = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>()
        var canWrite = false
        every { prefs.getString(any(), any()) } answers { memory[firstArg<String>()] }
        every { prefs.edit() } returns editor
        every { editor.remove(any()) } answers { pending[firstArg<String>()] = null; editor }
        every { editor.putString(any(), any()) } answers { pending[firstArg<String>()] = secondArg(); editor }
        every { editor.commit() } answers {
            pending.forEach { (key, value) -> if (value == null) memory.remove(key) else memory[key] = value }
            pending.clear()
            if (canWrite) { disk.clear(); disk.putAll(memory) }
            canWrite
        }
        val config = GaodeConfig { prefs }
        assertThat(runCatching { config.setApiKey("") }.isFailure).isTrue()
        canWrite = true
        config.setApiKey("overseas-key", GaodeService.Overseas)
        memory.clear()
        memory.putAll(disk)
        val restarted = GaodeConfig { prefs }
        assertThat(restarted.getApiKey()).isEqualTo("previous-key")
        assertThat(restarted.getApiKey(GaodeService.Overseas)).isEqualTo("overseas-key")
    }
}
