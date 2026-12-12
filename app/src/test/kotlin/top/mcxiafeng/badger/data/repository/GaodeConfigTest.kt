package top.mcxiafeng.badger.data.repository

import android.content.SharedPreferences
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Test
import top.mcxiafeng.badger.data.account.AccountContext
import top.mcxiafeng.badger.data.account.AccountScope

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
    fun failedDiskWriteKeepsLastSavedKey_andRetryCanSucceed() = runTest {
        val prefs = fakeStorage(mutableMapOf("api_key" to "previous-key"))
        val editor = prefs.edit()
        every { editor.commit() } returns false andThen true
        val config = GaodeConfig { prefs }
        val reader = GaodeConfig { prefs }

        val failed = runCatching { config.setApiKey("candidate-key") }
        assertThat(failed.exceptionOrNull()).isInstanceOf(GaodeException::class.java)
        assertThat(config.getApiKey()).isEqualTo("previous-key")
        config.setApiKey("other-key", GaodeService.Overseas)
        assertThat(reader.getApiKey()).isEqualTo("previous-key")

        config.setApiKey("candidate-key")
        assertThat(reader.getApiKey()).isEqualTo("candidate-key")
        config.setApiKey("")
        assertThat(reader.getApiKey()).isEmpty()
        assertThat(reader.getApiKey(GaodeService.Overseas)).isEqualTo("other-key")
        verify(exactly = 2) { editor.putString("api_key", "candidate-key") }
        verify(exactly = 1) { editor.remove("api_key") }
    }

    @Test
    fun oldDomesticKeyStaysLocalAndEachServiceSurvivesReopeningIndependently() = runTest {
        val files = mutableMapOf("gaode_credentials" to mutableMapOf("api_key" to "legacy-local"))
        fun open(scope: AccountScope) = GaodeConfig {
            val name = AccountContext.resolvePrefsName(scope, GaodeConfig.ENCRYPTED_PREFS_NAME)
            fakeStorage(files.getOrPut(name) { mutableMapOf() })
        }
        val local = AccountScope.local("test")
        val remote = AccountScope.remote("server", "user", "one", "alias", "https://example.org")
        val nextEpoch = AccountScope.remote("server", "user", "two", "alias", "https://example.org")
        assertThat(open(local).getApiKey()).isEqualTo("legacy-local")
        assertThat(open(local).getApiKey(GaodeService.Overseas)).isEmpty()
        assertThat(open(remote).getApiKey()).isEmpty()
        open(remote).setApiKey("remote-domestic", GaodeService.Domestic)
        open(remote).setApiKey("remote-overseas", GaodeService.Overseas)
        assertThat(open(remote).getApiKey(GaodeService.Overseas)).isEqualTo("remote-overseas")
        assertThat(open(nextEpoch).getApiKey(GaodeService.Overseas)).isEmpty()
        open(remote).setApiKey("", GaodeService.Overseas)
        assertThat(open(remote).getApiKey(GaodeService.Overseas)).isEmpty()
        assertThat(open(remote).getApiKey()).isEqualTo("remote-domestic")
        assertThat(files["gaode_credentials"]).containsExactly("api_key", "legacy-local")
    }

    /** 模拟加密偏好在磁盘提交失败前已经改写进程内值的情形。 */
    private fun fakeStorage(values: MutableMap<String, String>): SharedPreferences {
        val prefs = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>()
        every { prefs.getString(any(), "") } answers { values[firstArg<String>()].orEmpty() }
        every { prefs.edit() } returns editor
        every { editor.putString(any(), any()) } answers {
            values[firstArg<String>()] = secondArg<String>()
            editor
        }
        every { editor.remove(any()) } answers {
            values.remove(firstArg<String>())
            editor
        }
        every { editor.commit() } returns true
        return prefs
    }
}
