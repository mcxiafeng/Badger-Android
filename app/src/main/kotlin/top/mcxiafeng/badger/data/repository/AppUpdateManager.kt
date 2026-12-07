package top.mcxiafeng.badger.data.repository

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import top.mcxiafeng.badger.data.isAppUpdateReminderMuted
import top.mcxiafeng.badger.data.lastAppUpdateCheckTime
import top.mcxiafeng.badger.data.markAppUpdateAutoChecked
import top.mcxiafeng.badger.data.setAppUpdateReminderMuted
import top.mcxiafeng.badger.domain.AppUpdateEnvironment
import top.mcxiafeng.badger.domain.AppUpdateInfo
import top.mcxiafeng.badger.domain.CheckAppUpdateUseCase
import top.mcxiafeng.badger.network.AppReleaseApi
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException

/** APK 下载过程中的事件；[Progress] 单位为字节，[Failed] 已剔除镜像/直连两路都失败后的最终原因。 */
sealed interface ApkDownloadEvent {
    data class Progress(val receivedBytes: Long, val totalBytes: Long) : ApkDownloadEvent
    data class Completed(val apkFile: File) : ApkDownloadEvent
    data class Failed(val message: String) : ApkDownloadEvent
}

/**
 * 软件更新模块的数据门面：检查更新、下载 APK、更新提醒偏好。
 *
 * 检查与下载均走 gh-proxy.com 镜像优先、GitHub 直连降级的双路策略（与官网一致）；
 * APK 流式下载到应用私有 cache/updates/ 目录，取消与失败都会清理残留半包。
 */
@Singleton
class AppUpdateManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val checkAppUpdateUseCase: CheckAppUpdateUseCase,
) {

    /** 检查当前环境是否存在可执行更新；网络或解析失败抛出异常，由调用方决定反馈方式。 */
    suspend fun checkForUpdate(environment: AppUpdateEnvironment): AppUpdateInfo? =
        withContext(Dispatchers.IO) {
            val releases = AppReleaseApi.fetchReleases(environment.channel)
            val update = checkAppUpdateUseCase(
                releases = releases,
                channel = environment.channel,
                currentVersionCode = environment.versionCode,
                deviceAbis = environment.deviceAbis,
            )
            Log.d(
                TAG,
                "检查更新完成：channel=${environment.channel}，当前 code=${environment.versionCode}，" +
                    "结果=${update?.let { "${it.versionName}(${it.versionCode})" } ?: "无更新"}",
            )
            update
        }

    /** 用户勾选"不再提醒更新"后，自动检查与弹窗提醒一并跳过（手动检查不受影响）。 */
    fun isReminderMuted(): Boolean = isAppUpdateReminderMuted(context)

    fun setReminderMuted(muted: Boolean) {
        setAppUpdateReminderMuted(context, muted)
        Log.d(TAG, "更新提醒开关 -> $muted")
    }

    /** 自动检查 24 小时节流；手动检查不受此限制。 */
    fun shouldAutoCheckNow(): Boolean =
        System.currentTimeMillis() - lastAppUpdateCheckTime(context) >= AUTO_CHECK_INTERVAL_MS

    fun markAutoChecked() = markAppUpdateAutoChecked(context, System.currentTimeMillis())

    /** 是否已获得"安装未知应用"授权（REQUEST_INSTALL_PACKAGES，Android 8+ 按应用授权）。 */
    fun canRequestPackageInstalls(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** 已存在完整缓存包（大小与发布资产一致）时复用，跳过重复下载。 */
    fun findDownloadedApk(update: AppUpdateInfo): File? =
        cachedApkFile(update).takeIf { it.isFile && it.length() == update.apkSizeBytes }

    /**
     * 流式下载更新 APK：镜像优先，失败降级直连；两路都失败以 [ApkDownloadEvent.Failed] 结束。
     * 每次开始前清理目录内历史 APK；取消/失败删除半包。
     */
    fun downloadApk(update: AppUpdateInfo): Flow<ApkDownloadEvent> = flow {
        File(context.cacheDir, UPDATES_DIR_NAME).apply {
            mkdirs()
            deleteStaleApks()
        }
        val target = cachedApkFile(update)
        var lastError: Exception? = null
        for (url in listOf(MIRROR_PREFIX + update.apkUrl, update.apkUrl)) {
            try {
                downloadFrom(url, target) { event -> emit(event) }
                Log.d(TAG, "APK 下载完成：${target.name}（来源 $url）")
                return@flow
            } catch (e: CancellationException) {
                target.delete()
                Log.d(TAG, "APK 下载已取消，清理半包：${target.name}")
                throw e
            } catch (e: Exception) {
                target.delete()
                Log.w(TAG, "APK 下载失败（$url）：${e.message}")
                lastError = e
            }
        }
        emit(ApkDownloadEvent.Failed(lastError?.message ?: "下载失败"))
    }.flowOn(Dispatchers.IO)

    /** 单路下载：8KB 循环读写并按 [DOWNLOAD_PROGRESS_STEP_BYTES] 节流上报进度。 */
    private suspend fun downloadFrom(
        url: String,
        target: File,
        onEvent: suspend (ApkDownloadEvent) -> Unit,
    ) {
        val request = Request.Builder().url(url).build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("下载响应无内容")
            val total = body.contentLength()
            if (total <= 0L) throw IOException("下载响应缺少内容长度")
            var received = 0L
            var lastReported = 0L
            body.byteStream().use { input ->
                target.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        received += read
                        if (received - lastReported >= DOWNLOAD_PROGRESS_STEP_BYTES || received == total) {
                            onEvent(ApkDownloadEvent.Progress(received, total))
                            lastReported = received
                        }
                    }
                    output.flush()
                }
            }
            if (received != total) throw IOException("下载不完整：$received/$total")
            onEvent(ApkDownloadEvent.Completed(target))
        }
    }

    private fun cachedApkFile(update: AppUpdateInfo): File = File(
        File(context.cacheDir, UPDATES_DIR_NAME),
        update.apkAssetName.substringAfterLast('/'),
    )

    private fun File.deleteStaleApks() {
        listFiles { file -> file.isFile && file.name.endsWith(APK_SUFFIX) }?.forEach { file ->
            if (file.delete()) Log.d(TAG, "清理历史更新包：${file.name}")
        }
    }

    companion object {
        private const val TAG = "AppUpdateManagerTester"
        private const val UPDATES_DIR_NAME = "updates"
        private const val APK_SUFFIX = ".apk"
        private const val MIRROR_PREFIX = "https://gh-proxy.com/"
        private const val DOWNLOAD_BUFFER_BYTES = 8 * 1024
        private const val DOWNLOAD_PROGRESS_STEP_BYTES = 256L * 1024
        private const val AUTO_CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
    }
}
