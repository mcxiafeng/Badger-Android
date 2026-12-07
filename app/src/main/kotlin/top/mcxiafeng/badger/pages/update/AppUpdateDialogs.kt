package top.mcxiafeng.badger.pages.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import java.util.Locale
import top.mcxiafeng.badger.domain.AppUpdateInfo
import top.mcxiafeng.badger.ui.components.DialogButtonRow
import top.mcxiafeng.badger.ui.designsystem.BadgerSpacing
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

private const val TAG = "AppUpdateDialogsTester"
private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
private const val MEGABYTE_BYTES = 1024f * 1024f
private const val PERCENT_SCALE = 100f

/**
 * 软件更新模块的 App 级宿主：挂在 App 根组合下，
 * 负责启动自动检查、分发一次性事件（Toast / 安装意图 / 授权跳转）并挂载更新弹窗。
 * 未完成首次引导时不触发自动检查。仅在 App 根使用：更新弹窗与触发它的
 * 关于页共用此处解析的同一 AppUpdateViewModel 实例。
 */
@Composable
fun AppUpdateHost(
    onboardingCompleted: Boolean,
    viewModel: AppUpdateViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(onboardingCompleted) {
        if (onboardingCompleted) viewModel.onAppStarted()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.onAppResumed()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(state.event) {
        val event = state.event ?: return@LaunchedEffect
        when (event) {
            is AppUpdateEvent.ShowToast ->
                Toast.makeText(context, event.message, Toast.LENGTH_SHORT).show()
            is AppUpdateEvent.StartInstall -> launchApkInstall(context, event.apkFile)
            AppUpdateEvent.OpenInstallPermissionSettings -> openInstallPermissionSettings(context)
        }
        viewModel.consumeEvent()
    }

    val update = state.update
    if (state.dialogVisible && update != null) {
        AppUpdateDialog(
            state = state,
            update = update,
            onStartDownload = viewModel::startDownload,
            onCancelDownload = viewModel::cancelDownload,
            onMuteChange = viewModel::setReminderMuted,
            onDismiss = viewModel::dismissDialog,
        )
    }
}

/** 单一更新弹窗，按阶段切换内容（Pattern A：由外层挂载条件控制显隐）。 */
@Composable
private fun AppUpdateDialog(
    state: AppUpdateUiState,
    update: AppUpdateInfo,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onMuteChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    WindowDialog(
        show = true,
        title = "发现新版本",
        summary = "最新版本 ${update.versionName}",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(BadgerSpacing.sm),
        ) {
            when (val phase = state.phase) {
                AppUpdatePhase.Prompt -> {
                    val context = LocalContext.current
                    UpdatePromptContent(
                        update = update,
                        muted = state.muted,
                        onOpenReleaseNotes = { openReleasePage(context, update.releasePageUrl) },
                        onMuteChange = onMuteChange,
                        onDismiss = onDismiss,
                        onStartDownload = onStartDownload,
                    )
                }
                AppUpdatePhase.Downloading -> UpdateDownloadingContent(
                    state = state,
                    onCancelDownload = onCancelDownload,
                )
                is AppUpdatePhase.DownloadFailed -> UpdateFailedContent(
                    message = phase.message,
                    onDismiss = onDismiss,
                    onRetry = onStartDownload,
                )
                AppUpdatePhase.NeedsInstallPermission -> UpdatePermissionContent(onDismiss)
            }
        }
    }
}

/**
 * 发现新版本：更新说明入口 + 不再提醒开关 + 以后再说 / 立即更新。
 * 发布说明原文（全量更新日志）不在弹窗内展开，经「更新说明」跳 GitHub 发布页查看。
 */
@Composable
private fun UpdatePromptContent(
    update: AppUpdateInfo,
    muted: Boolean,
    onOpenReleaseNotes: () -> Unit,
    onMuteChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onStartDownload: () -> Unit,
) {
    ArrowPreference(
        title = "更新说明",
        summary = "在 GitHub 发布页查看 ${update.versionName}",
        onClick = onOpenReleaseNotes,
    )
    CheckboxPreference(
        title = "不再提醒更新",
        checked = muted,
        onCheckedChange = onMuteChange,
    )
    DialogButtonRow(
        negativeText = "以后再说",
        positiveText = "立即更新",
        onNegative = onDismiss,
        onPositive = onStartDownload,
    )
}

/** 下载中：进度条 + 百分比 + 取消。 */
@Composable
private fun UpdateDownloadingContent(state: AppUpdateUiState, onCancelDownload: () -> Unit) {
    LinearProgressIndicator(
        progress = state.downloadProgress,
        modifier = Modifier.fillMaxWidth(),
    )
    Text(
        text = downloadProgressText(state),
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
    TextButton(
        text = "取消下载",
        onClick = onCancelDownload,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** 下载失败：原因 + 以后再说 / 重试。 */
@Composable
private fun UpdateFailedContent(message: String, onDismiss: () -> Unit, onRetry: () -> Unit) {
    Text(
        text = "下载失败：$message",
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
    DialogButtonRow(
        negativeText = "以后再说",
        positiveText = "重试",
        onNegative = onDismiss,
        onPositive = onRetry,
    )
}

/** 缺安装权限：说明 + 以后再说 / 去授权（授权返回后自动续装）。 */
@Composable
private fun UpdatePermissionContent(onDismiss: () -> Unit) {
    val context = LocalContext.current
    Text(
        text = "需要先允许 Badger「安装未知应用」，授权返回后会自动继续",
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
    DialogButtonRow(
        negativeText = "以后再说",
        positiveText = "去授权",
        onNegative = onDismiss,
        onPositive = { openInstallPermissionSettings(context) },
    )
}

private fun downloadProgressText(state: AppUpdateUiState): String {
    val received = formatMegaBytes(state.downloadReceivedBytes)
    if (state.downloadTotalBytes <= 0L) return "已下载 $received"
    val percent = ((state.downloadProgress ?: 0f) * PERCENT_SCALE).toInt()
    return "$percent% · $received / ${formatMegaBytes(state.downloadTotalBytes)}"
}

private fun formatMegaBytes(bytes: Long): String =
    String.format(Locale.getDefault(), "%.1f MB", bytes / MEGABYTE_BYTES)

/** 弹窗内不展开全量更新日志，跳转 GitHub 发布页查看。 */
private fun openReleasePage(context: Context, url: String) {
    Log.d(TAG, "打开更新发布页：$url")
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (error: Exception) {
        Log.e(TAG, "打开更新发布页失败：$url", error)
        Toast.makeText(context, "无法打开更新说明", Toast.LENGTH_SHORT).show()
    }
}

/** 通过既有 FileProvider（cache 路径）把 APK 交给系统安装器确认安装。 */
private fun launchApkInstall(context: Context, apkFile: File) {
    Log.d(TAG, "启动系统安装器：${apkFile.name}")
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, APK_MIME_TYPE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
        )
    } catch (error: ActivityNotFoundException) {
        Log.e(TAG, "未找到系统安装器", error)
        Toast.makeText(context, "无法打开系统安装器", Toast.LENGTH_SHORT).show()
    } catch (error: Exception) {
        Log.e(TAG, "启动安装失败", error)
        Toast.makeText(context, "启动安装失败", Toast.LENGTH_SHORT).show()
    }
}

/** 引导用户到系统"安装未知应用"授权页（按应用授权，Android 8+）。 */
private fun openInstallPermissionSettings(context: Context) {
    Log.d(TAG, "打开安装未知应用授权设置")
    try {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()),
        )
    } catch (error: Exception) {
        Log.e(TAG, "打开安装授权设置失败", error)
        Toast.makeText(context, "无法打开授权设置", Toast.LENGTH_SHORT).show()
    }
}
