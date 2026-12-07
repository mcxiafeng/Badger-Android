package top.mcxiafeng.badger.domain

import javax.inject.Inject

/**
 * 应用更新判定 UseCase。
 *
 * 输入发布列表与当前安装环境，输出"是否存在可执行更新"，纯函数无副作用：
 * 1. 按渠道规则挑选目标发布（foxfire tag 为固定 `foxfire` 或含 `-foxfire.`、trail 含 `-trail.`、
 *    hearth 为非预发布且 tag 不含 foxfire/trail；draft 一律排除）；
 * 2. 按设备 ABI 优先级匹配发布资产，从资产文件名解析 versionCode；
 * 3. 仅当资产渠道与当前渠道一致且 versionCode 严格大于当前值时判定为有更新。
 */
class CheckAppUpdateUseCase @Inject constructor() {

    operator fun invoke(
        releases: List<AppReleaseInfo>,
        channel: String,
        currentVersionCode: Long,
        deviceAbis: List<String>,
    ): AppUpdateInfo? {
        if (channel == AppUpdateChannels.DEN) return null
        val release = selectReleaseForChannel(releases, channel) ?: return null
        for (abi in deviceAbis) {
            val update = release.assets.firstNotNullOfOrNull { asset ->
                buildUpdate(asset, release, channel, abi, currentVersionCode)
            }
            if (update != null) return update
        }
        return null
    }

    /** 渠道挑选规则：列表按 created_at 倒序，取第一个匹配即最新。 */
    private fun selectReleaseForChannel(
        releases: List<AppReleaseInfo>,
        channel: String,
    ): AppReleaseInfo? = releases.firstOrNull { release ->
        !release.isDraft && when (channel) {
            // foxfire 规划为固定 tag 的单条滚动发布；历史及当前实际使用带日期的 tag
            AppUpdateChannels.FOXFIRE ->
                release.tagName == AppUpdateChannels.FOXFIRE || release.tagName.contains("-foxfire.")
            AppUpdateChannels.TRAIL -> release.tagName.contains("-trail.")
            AppUpdateChannels.HEARTH -> !release.isPrerelease &&
                !release.tagName.contains(AppUpdateChannels.FOXFIRE) &&
                !release.tagName.contains(AppUpdateChannels.TRAIL)
            else -> false
        }
    }

    private fun buildUpdate(
        asset: AppReleaseAsset,
        release: AppReleaseInfo,
        channel: String,
        abi: String,
        currentVersionCode: Long,
    ): AppUpdateInfo? {
        val parsed = parseAssetName(asset.name) ?: return null
        if (parsed.channel != channel || parsed.abi != abi) return null
        if (parsed.versionCode <= currentVersionCode) return null
        return AppUpdateInfo(
            versionName = parsed.versionName,
            versionCode = parsed.versionCode,
            channel = parsed.channel,
            publishedAt = release.publishedAt,
            releasePageUrl = release.releasePageUrl,
            apkAssetName = asset.name,
            apkUrl = asset.downloadUrl,
            apkSizeBytes = asset.sizeBytes,
        )
    }

    /** 发布资产文件名的解析结果。 */
    data class ParsedAssetName(
        val versionName: String,
        val versionCode: Long,
        val channel: String,
        val abi: String,
    )

    companion object {
        // Badger-<版本名>-<9~12位versionCode>-<渠道>-<abi>.apk；版本名本身可含连字符（如 1.0.0-foxfire.20261206）
        private val ASSET_NAME_REGEX =
            Regex("""^Badger-(.+)-(\d{9,12})-([a-z]+)-(arm64-v8a|armeabi-v7a|x86_64)\.apk$""")

        /** 解析发布资产文件名；格式不符（如 universal 包）返回 null。 */
        fun parseAssetName(name: String): ParsedAssetName? {
            val match = ASSET_NAME_REGEX.matchEntire(name) ?: return null
            val versionCode = match.groupValues[2].toLongOrNull() ?: return null
            return ParsedAssetName(
                versionName = match.groupValues[1],
                versionCode = versionCode,
                channel = match.groupValues[3],
                abi = match.groupValues[4],
            )
        }
    }
}
