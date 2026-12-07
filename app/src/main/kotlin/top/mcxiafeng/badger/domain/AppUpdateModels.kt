package top.mcxiafeng.badger.domain

import androidx.compose.runtime.Immutable

/**
 * 软件更新模块的渠道常量。
 *
 * 渠道值与 `app/build.gradle.kts` 中各 buildType 注入的 `BuildConfig.CHANNEL` 一致；
 * Den 为日常开发构建，不参与更新分发，更新检查对其直接返回无更新。
 */
object AppUpdateChannels {
    const val DEN = "den"
    const val FOXFIRE = "foxfire"
    const val TRAIL = "trail"
    const val HEARTH = "hearth"
}

/**
 * GitHub 上的一个发布（draft/pre-release 标记、tag 与资产列表）。
 * 由 network 层解析产出，供更新判定消费；发布说明原文经发布页查看，不在端上携带。
 */
data class AppReleaseInfo(
    val tagName: String,
    val name: String?,
    val isPrerelease: Boolean,
    val isDraft: Boolean,
    val publishedAt: String?,
    val releasePageUrl: String,
    val assets: List<AppReleaseAsset>,
)

/** 发布内的一个资产（按 ABI 拆分的 APK）。 */
data class AppReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
)

/**
 * 当前安装包的更新环境快照。
 *
 * 由 DI 从 BuildConfig / Build.SUPPORTED_ABIS 生成，注入 ViewModel；
 * 单测可以自行构造非 Den 渠道的环境来覆盖更新判定逻辑。
 */
@Immutable
data class AppUpdateEnvironment(
    val channel: String,
    val versionCode: Long,
    val deviceAbis: List<String>,
)

/**
 * 一次可执行的应用更新（同渠道、更高 versionCode、匹配设备 ABI）。
 *
 * [versionName]/[versionCode]/[channel] 均从发布资产文件名
 * `Badger-<版本名>-<code>-<渠道>-<abi>.apk` 解析而来，与官网下载页共用同一套解析规则。
 */
@Immutable
data class AppUpdateInfo(
    val versionName: String,
    val versionCode: Long,
    val channel: String,
    val publishedAt: String?,
    val releasePageUrl: String,
    val apkAssetName: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
)
