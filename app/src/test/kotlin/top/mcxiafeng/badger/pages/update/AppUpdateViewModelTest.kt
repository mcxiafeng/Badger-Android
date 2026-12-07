package top.mcxiafeng.badger.pages.update

import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import java.io.File
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import top.mcxiafeng.badger.data.repository.AppUpdateManager
import top.mcxiafeng.badger.data.repository.ApkDownloadEvent
import top.mcxiafeng.badger.domain.AppUpdateEnvironment
import top.mcxiafeng.badger.domain.AppUpdateInfo
import top.mcxiafeng.badger.testutil.MainDispatcherRule

/**
 * AppUpdateViewModel 状态机测试。
 *
 * 覆盖三类核心行为：
 * 1. 自动检查门槛：den 渠道 / 已"不再提醒" / 24 小时节流 三种跳过；
 * 2. 手动检查反馈：发现新版本弹窗、已是最新 Toast、失败 Toast、弹窗打开时防重复；
 * 3. 下载与安装衔接：缺安装权限引导、完整缓存包直装、授权返回续装。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppUpdateViewModelTest {

    @get:Rule
    val dispatcherRule = MainDispatcherRule()

    private lateinit var manager: AppUpdateManager
    private lateinit var viewModel: AppUpdateViewModel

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
        releasePageUrl = "https://example.invalid/releases/1.0.0-trail.20261205",
        apkAssetName = "Badger-1.0.0-trail.20261205-202612052-trail-arm64-v8a.apk",
        apkUrl = "https://example.invalid/app.apk",
        apkSizeBytes = 10L,
    )

    private fun newViewModel(env: AppUpdateEnvironment = environment): AppUpdateViewModel =
        AppUpdateViewModel(manager, env)

    @Before
    fun setup() {
        manager = mockk()
        every { manager.isReminderMuted() } returns false
        every { manager.shouldAutoCheckNow() } returns true
        every { manager.canRequestPackageInstalls() } returns true
        every { manager.findDownloadedApk(any()) } returns null
        every { manager.markAutoChecked() } just Runs
        every { manager.setReminderMuted(any()) } just Runs
    }

    @After
    fun tearDown() {
        if (::viewModel.isInitialized) viewModel.viewModelScope.cancel()
    }

    @Test
    fun onAppStarted_denChannel_skipsCheck() = runTest {
        viewModel = newViewModel(AppUpdateEnvironment("den", 3L, listOf("arm64-v8a")))

        viewModel.onAppStarted()
        advanceUntilIdle()

        coVerify(exactly = 0) { manager.checkForUpdate(any()) }
    }

    @Test
    fun onAppStarted_muted_skipsCheck() = runTest {
        every { manager.isReminderMuted() } returns true
        viewModel = newViewModel()

        viewModel.onAppStarted()
        advanceUntilIdle()

        coVerify(exactly = 0) { manager.checkForUpdate(any()) }
    }

    @Test
    fun onAppStarted_throttled_skipsCheck() = runTest {
        every { manager.shouldAutoCheckNow() } returns false
        viewModel = newViewModel()

        viewModel.onAppStarted()
        advanceUntilIdle()

        coVerify(exactly = 0) { manager.checkForUpdate(any()) }
    }

    @Test
    fun onAppStarted_findsUpdate_showsDialogQuietly() = runTest {
        coEvery { manager.checkForUpdate(environment) } returns update
        viewModel = newViewModel()

        viewModel.onAppStarted()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.dialogVisible).isTrue()
        assertThat(state.update).isEqualTo(update)
        assertThat(state.phase).isEqualTo(AppUpdatePhase.Prompt)
        // 自动检查发现更新只弹窗，不额外 Toast
        assertThat(state.event).isNull()
        coVerify(exactly = 1) { manager.markAutoChecked() }
    }

    @Test
    fun manualCheck_noUpdate_toastsLatest() = runTest {
        coEvery { manager.checkForUpdate(environment) } returns null
        viewModel = newViewModel()

        viewModel.checkForUpdateManually()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.event).isEqualTo(AppUpdateEvent.ShowToast("已是最新版本"))
        assertThat(state.dialogVisible).isFalse()
        assertThat(state.manualChecking).isFalse()
    }

    @Test
    fun manualCheck_failure_toastsErrorAndResetsChecking() = runTest {
        coEvery { manager.checkForUpdate(environment) } throws IOException("网络不可用")
        viewModel = newViewModel()

        viewModel.checkForUpdateManually()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.event).isEqualTo(AppUpdateEvent.ShowToast("检查更新失败，请稍后重试"))
        assertThat(state.manualChecking).isFalse()
        assertThat(state.dialogVisible).isFalse()
    }

    @Test
    fun manualCheck_ignoredWhileDialogVisible() = runTest {
        coEvery { manager.checkForUpdate(environment) } returns update
        viewModel = newViewModel()

        viewModel.checkForUpdateManually()
        advanceUntilIdle()
        viewModel.checkForUpdateManually()
        advanceUntilIdle()

        coVerify(exactly = 1) { manager.checkForUpdate(any()) }
    }

    @Test
    fun setReminderMuted_persistsAndReflectsInState() = runTest {
        viewModel = newViewModel()

        viewModel.setReminderMuted(true)

        coVerify { manager.setReminderMuted(true) }
        assertThat(viewModel.uiState.value.muted).isTrue()
    }

    @Test
    fun startDownload_withoutInstallPermission_entersPermissionPhase() = runTest {
        coEvery { manager.checkForUpdate(environment) } returns update
        every { manager.canRequestPackageInstalls() } returns false
        viewModel = newViewModel()
        viewModel.checkForUpdateManually()
        advanceUntilIdle()

        viewModel.startDownload()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.dialogVisible).isTrue()
        assertThat(state.phase).isEqualTo(AppUpdatePhase.NeedsInstallPermission)
        // 未授权前不触发下载
        coVerify(exactly = 0) { manager.downloadApk(any()) }
    }

    @Test
    fun startDownload_cachedApk_firesInstallDirectly() = runTest {
        val cached = File.createTempFile("badger-apk", ".apk").apply { deleteOnExit() }
        coEvery { manager.checkForUpdate(environment) } returns update
        every { manager.findDownloadedApk(update) } returns cached
        viewModel = newViewModel()
        viewModel.checkForUpdateManually()
        advanceUntilIdle()

        viewModel.startDownload()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.dialogVisible).isFalse()
        val event = state.event
        assertThat(event).isInstanceOf(AppUpdateEvent.StartInstall::class.java)
        assertThat((event as AppUpdateEvent.StartInstall).apkFile).isEqualTo(cached)
        coVerify(exactly = 0) { manager.downloadApk(any()) }
    }

    @Test
    fun startDownload_downloadsWithProgressThenInstalls() = runTest {
        val apk = File.createTempFile("badger-apk", ".apk").apply { deleteOnExit() }
        coEvery { manager.checkForUpdate(environment) } returns update
        coEvery { manager.downloadApk(update) } returns flowOf(
            ApkDownloadEvent.Progress(receivedBytes = 5L, totalBytes = 10L),
            ApkDownloadEvent.Completed(apk),
        )
        viewModel = newViewModel()
        viewModel.checkForUpdateManually()
        advanceUntilIdle()

        viewModel.startDownload()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.downloadProgress).isWithin(0.001f).of(0.5f)
        assertThat(state.downloadTotalBytes).isEqualTo(10L)
        assertThat(state.event).isInstanceOf(AppUpdateEvent.StartInstall::class.java)
        assertThat((state.event as AppUpdateEvent.StartInstall).apkFile).isEqualTo(apk)
    }

    @Test
    fun downloadFailure_showsRetryPhase() = runTest {
        coEvery { manager.checkForUpdate(environment) } returns update
        coEvery { manager.downloadApk(update) } returns flowOf(ApkDownloadEvent.Failed("HTTP 404"))
        viewModel = newViewModel()
        viewModel.checkForUpdateManually()
        advanceUntilIdle()

        viewModel.startDownload()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.phase)
            .isEqualTo(AppUpdatePhase.DownloadFailed("HTTP 404"))
    }

    @Test
    fun onAppResumed_afterPermissionGranted_installsPendingApk() = runTest {
        val cached = File.createTempFile("badger-apk", ".apk").apply { deleteOnExit() }
        coEvery { manager.checkForUpdate(environment) } returns update
        every { manager.findDownloadedApk(update) } returns cached
        every { manager.canRequestPackageInstalls() } returns false
        viewModel = newViewModel()
        viewModel.checkForUpdateManually()
        advanceUntilIdle()

        // 第一次尝试：缓存包就绪但缺安装权限，停留在授权阶段
        viewModel.startDownload()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.phase).isEqualTo(AppUpdatePhase.NeedsInstallPermission)

        // 授权返回后（ON_RESUME）：自动续装
        every { manager.canRequestPackageInstalls() } returns true
        viewModel.onAppResumed()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.dialogVisible).isFalse()
        assertThat(state.event).isInstanceOf(AppUpdateEvent.StartInstall::class.java)
    }

    @Test
    fun cancelDownload_returnsToPromptAndKeepsDialog() = runTest {
        coEvery { manager.checkForUpdate(environment) } returns update
        viewModel = newViewModel()
        viewModel.checkForUpdateManually()
        advanceUntilIdle()

        viewModel.startDownload()
        viewModel.cancelDownload()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.dialogVisible).isTrue()
        assertThat(state.phase).isEqualTo(AppUpdatePhase.Prompt)
        assertThat(state.downloadProgress).isNull()
    }

    @Test
    fun dismissDialog_resetsUpdateState() = runTest {
        coEvery { manager.checkForUpdate(environment) } returns update
        viewModel = newViewModel()
        viewModel.checkForUpdateManually()
        advanceUntilIdle()

        viewModel.dismissDialog()

        val state = viewModel.uiState.value
        assertThat(state.dialogVisible).isFalse()
        assertThat(state.update).isNull()
        assertThat(state.phase).isEqualTo(AppUpdatePhase.Prompt)
    }
}
