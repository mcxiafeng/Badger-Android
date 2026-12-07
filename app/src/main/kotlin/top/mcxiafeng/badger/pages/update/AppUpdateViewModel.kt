package top.mcxiafeng.badger.pages.update

import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import top.mcxiafeng.badger.data.repository.AppUpdateManager
import top.mcxiafeng.badger.data.repository.ApkDownloadEvent
import top.mcxiafeng.badger.domain.AppUpdateChannels
import top.mcxiafeng.badger.domain.AppUpdateEnvironment
import top.mcxiafeng.badger.domain.AppUpdateInfo

/** 更新弹窗所处阶段；单一弹窗内按阶段切换内容，避免交替弹两个弹窗。 */
@Immutable
sealed interface AppUpdatePhase {
    data object Prompt : AppUpdatePhase
    data object Downloading : AppUpdatePhase
    data class DownloadFailed(val message: String) : AppUpdatePhase
    data object NeedsInstallPermission : AppUpdatePhase
}

/** 一次性 UI 事件；消费后必须调 [AppUpdateViewModel.consumeEvent] 复位。 */
@Immutable
sealed interface AppUpdateEvent {
    data class ShowToast(val message: String) : AppUpdateEvent
    data class StartInstall(val apkFile: File) : AppUpdateEvent
    data object OpenInstallPermissionSettings : AppUpdateEvent
}

@Immutable
data class AppUpdateUiState(
    val event: AppUpdateEvent? = null,
    val update: AppUpdateInfo? = null,
    val dialogVisible: Boolean = false,
    val phase: AppUpdatePhase = AppUpdatePhase.Prompt,
    /** null = 总长度未知或尚未开始下载。 */
    val downloadProgress: Float? = null,
    val downloadReceivedBytes: Long = 0L,
    val downloadTotalBytes: Long = 0L,
    val muted: Boolean = false,
    /** 关于页"检查更新"行的检查中状态。 */
    val manualChecking: Boolean = false,
)

/**
 * 软件更新 ViewModel。
 *
 * 同一 Activity 作用域内在 App 根（自动检查 + 弹窗宿主）与关于页（手动检查）间共享实例。
 * 自动检查策略：den 渠道跳过、已"不再提醒"跳过（不做网络请求）、24 小时节流；
 * 手动检查不受上述限制，始终展示结果。
 */
@HiltViewModel
class AppUpdateViewModel @Inject constructor(
    private val appUpdateManager: AppUpdateManager,
    private val environment: AppUpdateEnvironment,
) : ViewModel() {

    private val _uiState =
        MutableStateFlow(AppUpdateUiState(muted = appUpdateManager.isReminderMuted()))
    val uiState: StateFlow<AppUpdateUiState> = _uiState.asStateFlow()

    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    private var pendingApk: File? = null

    /** App 主界面就绪后的自动检查入口（引导完成后才会被调用）。 */
    fun onAppStarted() {
        if (environment.channel == AppUpdateChannels.DEN) {
            Log.d(TAG, "自动检查跳过：den 为开发渠道")
            return
        }
        if (_uiState.value.muted) {
            Log.d(TAG, "自动检查跳过：用户已选择不再提醒更新")
            return
        }
        if (!appUpdateManager.shouldAutoCheckNow()) {
            Log.d(TAG, "自动检查跳过：24 小时内已检查过")
            return
        }
        Log.d(TAG, "自动检查将在 ${AUTO_CHECK_DELAY_MS}ms 后启动（channel=${environment.channel}）")
        viewModelScope.launch {
            delay(AUTO_CHECK_DELAY_MS)
            launchCheck(quiet = true)
        }
    }

    /** 关于页"检查更新"行的手动检查。 */
    fun checkForUpdateManually() {
        if (_uiState.value.dialogVisible) {
            Log.d(TAG, "手动检查忽略：更新弹窗已打开")
            return
        }
        if (checkJob?.isActive == true) {
            Log.d(TAG, "手动检查忽略：已有检查进行中")
            return
        }
        launchCheck(quiet = false)
    }

    private fun launchCheck(quiet: Boolean) {
        _uiState.update { it.copy(manualChecking = true) }
        checkJob = viewModelScope.launch {
            try {
                val update = appUpdateManager.checkForUpdate(environment)
                // 手动检查同样推进 24h 自动检查节流窗口：用户刚看过结果，当日无需再自动弹窗
                appUpdateManager.markAutoChecked()
                if (update == null) {
                    if (!quiet) {
                        _uiState.update { it.copy(event = AppUpdateEvent.ShowToast("已是最新版本")) }
                    }
                    Log.d(TAG, "检查结束：无可用更新（quiet=$quiet）")
                } else {
                    Log.d(TAG, "检查结束：发现新版本 ${update.versionName}（${update.versionCode}）")
                    pendingApk = null
                    _uiState.update {
                        it.copy(
                            update = update,
                            dialogVisible = true,
                            phase = AppUpdatePhase.Prompt,
                            downloadProgress = null,
                            downloadReceivedBytes = 0L,
                            downloadTotalBytes = update.apkSizeBytes,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "检查更新失败（quiet=$quiet）", e)
                if (!quiet) {
                    _uiState.update { it.copy(event = AppUpdateEvent.ShowToast("检查更新失败，请稍后重试")) }
                }
            } finally {
                _uiState.update { it.copy(manualChecking = false) }
            }
        }
    }

    /** 弹窗内"不再提醒更新"开关；立即持久化。 */
    fun setReminderMuted(muted: Boolean) {
        appUpdateManager.setReminderMuted(muted)
        _uiState.update { it.copy(muted = muted) }
    }

    /** "立即更新"：优先复用完整缓存包，其次校验安装权限，然后开始下载。 */
    fun startDownload() {
        val update = _uiState.value.update ?: return
        if (downloadJob?.isActive == true) return
        val cached = appUpdateManager.findDownloadedApk(update)
        if (cached != null) {
            Log.d(TAG, "命中完整缓存包，直接安装：${cached.name}")
            proceedInstall(cached)
            return
        }
        if (!appUpdateManager.canRequestPackageInstalls()) {
            Log.d(TAG, "缺少安装未知应用权限，先引导授权")
            _uiState.update { it.copy(phase = AppUpdatePhase.NeedsInstallPermission) }
            return
        }
        _uiState.update {
            it.copy(
                phase = AppUpdatePhase.Downloading,
                downloadProgress = null,
                downloadReceivedBytes = 0L,
                downloadTotalBytes = update.apkSizeBytes,
            )
        }
        downloadJob = viewModelScope.launch {
            try {
                appUpdateManager.downloadApk(update).collect { event ->
                    when (event) {
                        is ApkDownloadEvent.Progress -> _uiState.update {
                            it.copy(
                                downloadProgress = if (event.totalBytes > 0) {
                                    event.receivedBytes.toFloat() / event.totalBytes
                                } else {
                                    null
                                },
                                downloadReceivedBytes = event.receivedBytes,
                                downloadTotalBytes = event.totalBytes,
                            )
                        }
                        is ApkDownloadEvent.Completed -> proceedInstall(event.apkFile)
                        is ApkDownloadEvent.Failed ->
                            _uiState.update { it.copy(phase = AppUpdatePhase.DownloadFailed(event.message)) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    private fun proceedInstall(apkFile: File) {
        if (!appUpdateManager.canRequestPackageInstalls()) {
            pendingApk = apkFile
            Log.d(TAG, "下载完成但缺少安装权限，等待授权")
            _uiState.update { it.copy(phase = AppUpdatePhase.NeedsInstallPermission) }
            return
        }
        pendingApk = apkFile
        Log.d(TAG, "发起安装：${apkFile.name}")
        _uiState.update {
            it.copy(dialogVisible = false, event = AppUpdateEvent.StartInstall(apkFile))
        }
    }

    /** 前台恢复：授权返回后自动续装（先安装权限、后下载的两段式流程在此衔接）。 */
    fun onAppResumed() {
        val state = _uiState.value
        if (state.phase !is AppUpdatePhase.NeedsInstallPermission) return
        if (!appUpdateManager.canRequestPackageInstalls()) {
            Log.d(TAG, "恢复时尚未授权安装，继续等待")
            return
        }
        Log.d(TAG, "安装授权已获得，继续更新流程")
        val apk = pendingApk
        if (apk != null && apk.isFile) {
            proceedInstall(apk)
        } else {
            startDownload()
        }
    }

    /** 下载中"取消下载"：回到发现新版本阶段，弹窗保持。 */
    fun cancelDownload() {
        downloadJob?.cancel()
        _uiState.update { it.copy(phase = AppUpdatePhase.Prompt, downloadProgress = null) }
        Log.d(TAG, "用户取消下载")
    }

    /** 关闭弹窗；若在下载中则同时取消下载。 */
    fun dismissDialog() {
        downloadJob?.cancel()
        _uiState.update {
            it.copy(update = null, dialogVisible = false, phase = AppUpdatePhase.Prompt, downloadProgress = null)
        }
        Log.d(TAG, "关闭更新弹窗")
    }

    fun consumeEvent() {
        _uiState.update { it.copy(event = null) }
    }

    private companion object {
        private const val TAG = "AppUpdateViewModelTester"

        /** 自动检查延迟到启动高峰（引导、头像、同步）之后执行。 */
        private const val AUTO_CHECK_DELAY_MS = 3_000L
    }
}
