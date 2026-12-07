package top.mcxiafeng.badger.pages.update

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.google.common.truth.Truth.assertThat
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.mcxiafeng.badger.data.repository.AppUpdateManager
import top.mcxiafeng.badger.domain.AppUpdateEnvironment
import top.mcxiafeng.badger.domain.AppUpdateInfo
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 更新弹窗 UI 测试。
 *
 * 渲染 AppUpdateHost（手动检查路径，绕开启动延迟），覆盖：
 * 1. 发现新版本弹窗的内容（说明 + 不再提醒开关 + 按钮）与「以后再说」关闭后状态复位；
 * 2. 「不再提醒更新」开关勾选立即持久化；
 * 3. 缺安装权限时点击「立即更新」进入去授权阶段。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AppUpdateDialogsTest {

    @get:Rule
    val compose = createComposeRule()

    private val environment = AppUpdateEnvironment(
        channel = "trail",
        versionCode = 202612042,
        deviceAbis = listOf("arm64-v8a"),
    )

    private val update = AppUpdateInfo(
        versionName = "1.0.0-trail.20261205",
        versionCode = 202612052,
        channel = "trail",
        publishedAt = "2026-12-05T09:30:00Z",
        releasePageUrl = "https://example.invalid/releases",
        apkAssetName = "Badger-1.0.0-trail.20261205-202612052-trail-arm64-v8a.apk",
        apkUrl = "https://example.invalid/app.apk",
        apkSizeBytes = 1024L,
    )

    private fun createViewModel(manager: AppUpdateManager): AppUpdateViewModel =
        AppUpdateViewModel(manager, environment)

    private fun showUpdateDialog(manager: AppUpdateManager): AppUpdateViewModel {
        val viewModel = createViewModel(manager)
        compose.setContent { MiuixTheme { AppUpdateHost(onboardingCompleted = true, viewModel = viewModel) } }
        viewModel.checkForUpdateManually()
        compose.waitForIdle()
        return viewModel
    }

    private fun newManager(): AppUpdateManager {
        val manager = mockk<AppUpdateManager>()
        every { manager.isReminderMuted() } returns false
        every { manager.shouldAutoCheckNow() } returns true
        every { manager.canRequestPackageInstalls() } returns true
        every { manager.findDownloadedApk(any()) } returns null
        every { manager.markAutoChecked() } just Runs
        every { manager.setReminderMuted(any()) } just Runs
        coEvery { manager.checkForUpdate(any()) } returns update
        return manager
    }

    @Test
    fun updateDialog_showsPromptContentAndDismissResets() {
        val manager = newManager()
        val viewModel = showUpdateDialog(manager)

        compose.onNodeWithText("发现新版本").assertIsDisplayed()
        compose.onNodeWithText("最新版本 1.0.0-trail.20261205").assertExists()
        compose.onNodeWithText("更新说明").assertExists()
        compose.onNodeWithText("在 GitHub 发布页查看 1.0.0-trail.20261205").assertExists()
        compose.onNodeWithText("不再提醒更新").assertExists()
        // 发布说明原文不在弹窗内展开（避免全量更新日志字墙）
        compose.onNodeWithText("每周测试版更新说明").assertDoesNotExist()
        compose.onNodeWithText("立即更新").assertExists()

        compose.onNodeWithText("以后再说").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("发现新版本").assertDoesNotExist()
        assertThat(viewModel.uiState.value.dialogVisible).isFalse()
        assertThat(viewModel.uiState.value.update).isNull()
    }

    @Test
    fun updateDialog_muteToggle_persistsImmediately() {
        val manager = newManager()
        showUpdateDialog(manager)

        compose.onNodeWithText("不再提醒更新").performClick()
        compose.waitForIdle()

        coVerify { manager.setReminderMuted(true) }
    }

    @Test
    fun updateDialog_missingInstallPermission_entersGrantPhase() {
        val manager = newManager()
        every { manager.canRequestPackageInstalls() } returns false
        val viewModel = showUpdateDialog(manager)

        compose.onNodeWithText("立即更新").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("需要先允许 Badger「安装未知应用」，授权返回后会自动继续").assertExists()
        compose.onNodeWithText("去授权").assertExists()
        assertThat(viewModel.uiState.value.phase).isEqualTo(AppUpdatePhase.NeedsInstallPermission)

        // 以后再说仍可正常关闭
        compose.onNodeWithText("以后再说").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("发现新版本").assertDoesNotExist()
    }
}
