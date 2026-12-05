package top.mcxiafeng.badger.data

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.account.AccountContext
import top.mcxiafeng.badger.data.account.AccountScope

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AppearancePreferencesTest {
    private lateinit var context: Context
    private lateinit var stored: SharedPreferences
    private lateinit var preferences: AppearancePreferences

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        stored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        assertThat(stored.edit().clear().commit()).isTrue()
        preferences = AppearancePreferences(context)
    }

    @Test
    fun defaultsBeforeFirstSelection() = runTest {
        assertThat(preferences.read()).isEqualTo(AppearanceState())
        assertThat(preferences.changes.first()).isEqualTo(AppearanceState())
    }

    @Test
    fun persistsBothChoicesAcrossInstancesAndAccounts() = runTest {
        preferences.setMode(AppearanceMode.Dark)
        preferences.setAccent(FOREST)
        val remote = AccountScope.remote("server", "user", "epoch", "账号", "https://example.test")
        val anotherAccount = AppearancePreferences(AccountContext(context, remote))
        assertThat(anotherAccount.read()).isEqualTo(
            AppearanceState(AppearanceMode.Dark, FOREST),
        )
        anotherAccount.setMode(AppearanceMode.Light)
        assertThat(AppearancePreferences(context).read()).isEqualTo(
            AppearanceState(AppearanceMode.Light, FOREST),
        )
        // 保持迁移来源的文件名和键名兼容；强调色新值以 #RRGGBB 存储。
        assertThat(stored.getString(KEY_MODE, null)).isEqualTo("Light")
        assertThat(stored.getString(KEY_ACCENT, null)).isEqualTo("#3E8A66")
    }

    @Test
    fun observesOtherWritersAndPreferenceRemoval() = runTest {
        preferences.changes.test {
            assertThat(awaitItem()).isEqualTo(AppearanceState())
            val writer = AppearancePreferences(context)
            writer.setMode(AppearanceMode.Dark)
            shadowOf(Looper.getMainLooper()).idle()
            assertThat(awaitItem()).isEqualTo(AppearanceState(mode = AppearanceMode.Dark))
            writer.setAccent(ROSE)
            shadowOf(Looper.getMainLooper()).idle()
            assertThat(awaitItem()).isEqualTo(AppearanceState(AppearanceMode.Dark, ROSE))
            assertThat(stored.edit().remove(KEY_MODE).remove(KEY_ACCENT).commit()).isTrue()
            shadowOf(Looper.getMainLooper()).idle()
            assertThat(awaitItem()).isEqualTo(AppearanceState())
            cancelAndIgnoreRemainingEvents()
        }
        preferences.setAccent(OCEAN)
        assertThat(preferences.changes.first()).isEqualTo(AppearanceState(accent = OCEAN))
    }

    @Test
    fun migratesLegacyEnumNamesAndFallsBackPerUnknownOption() {
        // 旧版枚举名映射到对应浅色值。
        assertThat(stored.edit().putString(KEY_MODE, "Dark").putString(KEY_ACCENT, "Amber").commit()).isTrue()
        assertThat(preferences.read()).isEqualTo(AppearanceState(AppearanceMode.Dark, AMBER))
        assertThat(stored.edit().putString(KEY_MODE, "future-mode").commit()).isTrue()
        assertThat(preferences.read()).isEqualTo(AppearanceState(accent = AMBER))
        assertThat(stored.edit().putString(KEY_MODE, "Light").putString(KEY_ACCENT, "future-accent").commit()).isTrue()
        assertThat(preferences.read()).isEqualTo(AppearanceState(mode = AppearanceMode.Light))
    }

    @Test
    fun persistsCustomAccentAndRejectsMalformedHex() = runTest {
        preferences.setAccent(0xFF123456L)
        assertThat(stored.getString(KEY_ACCENT, null)).isEqualTo("#123456")
        assertThat(preferences.read()).isEqualTo(AppearanceState(accent = 0xFF123456L))
        assertThat(stored.edit().putString(KEY_ACCENT, "#GGGGGG").commit()).isTrue()
        assertThat(preferences.read()).isEqualTo(AppearanceState())
        assertThat(stored.edit().putString(KEY_ACCENT, "#1234567").commit()).isTrue()
        assertThat(preferences.read()).isEqualTo(AppearanceState())
    }

    @Test
    fun corruptValueTypesDoNotDiscardTheOtherChoice() {
        assertThat(stored.edit().putBoolean(KEY_MODE, true).putString(KEY_ACCENT, "Rose").commit()).isTrue()
        assertThat(preferences.read()).isEqualTo(AppearanceState(accent = ROSE))
        assertThat(stored.edit().putString(KEY_MODE, "Dark").putBoolean(KEY_ACCENT, true).commit()).isTrue()
        assertThat(preferences.read()).isEqualTo(AppearanceState(mode = AppearanceMode.Dark))
    }

    private companion object {
        const val PREFS_NAME = "badger_appearance"
        const val KEY_MODE = "color_mode"
        const val KEY_ACCENT = "accent"

        const val FOREST = 0xFF3E8A66L
        const val OCEAN = 0xFF2F86A8L
        const val ROSE = 0xFFC0506FL
        const val AMBER = 0xFFAD6B1EL
    }
}