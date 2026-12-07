package top.mcxiafeng.badger.domain

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * CheckAppUpdateUseCase 更新判定测试。
 *
 * 覆盖与官网下载页一致的渠道挑选规则、资产文件名解析、
 * versionCode 严格递增判定与设备 ABI 匹配优先级。
 */
class CheckAppUpdateUseCaseTest {

    private val useCase = CheckAppUpdateUseCase()

    private fun asset(
        name: String,
        size: Long = 100L,
    ) = AppReleaseAsset(
        name = name,
        downloadUrl = "https://example.invalid/$name",
        sizeBytes = size,
    )

    private fun release(
        tag: String,
        prerelease: Boolean = false,
        draft: Boolean = false,
        assets: List<AppReleaseAsset> = emptyList(),
    ) = AppReleaseInfo(
        tagName = tag,
        name = null,
        isPrerelease = prerelease,
        isDraft = draft,
        publishedAt = "2026-12-06T23:35:00Z",
        releasePageUrl = "https://example.invalid/releases/$tag",
        assets = assets,
    )

    private val abis = listOf("arm64-v8a")

    @Test
    fun foxfireChannel_picksFixedTagRelease() {
        val rolling = release(
            tag = "foxfire",
            assets = listOf(asset("Badger-1.0.0-foxfire.20261206-202612061-foxfire-arm64-v8a.apk")),
        )
        val other = release(
            tag = "v1.0.0-trail.20261204",
            prerelease = true,
            assets = listOf(asset("Badger-1.0.0-trail.20261204-202612042-trail-arm64-v8a.apk")),
        )

        val update = useCase(listOf(other, rolling), AppUpdateChannels.FOXFIRE, 202612051, abis)

        assertThat(update).isNotNull()
        assertThat(update!!.versionCode).isEqualTo(202612061)
        assertThat(update.versionName).isEqualTo("1.0.0-foxfire.20261206")
        assertThat(update.channel).isEqualTo("foxfire")
    }

    /** 固定 tag `foxfire` 尚未启用时，实际的 foxfire 发布使用带日期的 tag。 */
    @Test
    fun foxfireChannel_picksDatedTagRelease() {
        val dated = release(
            tag = "v1.0.0-foxfire.20261203",
            prerelease = true,
            assets = listOf(asset("Badger-1.0.0-foxfire.20261203-202612031-foxfire-arm64-v8a.apk")),
        )

        val update = useCase(listOf(dated), AppUpdateChannels.FOXFIRE, 202611011, abis)

        assertThat(update).isNotNull()
        assertThat(update!!.versionCode).isEqualTo(202612031)
        assertThat(update.versionName).isEqualTo("1.0.0-foxfire.20261203")
    }

    @Test
    fun trailChannel_picksTagContainingTrail() {
        val trail = release(
            tag = "v1.0.0-trail.20261205",
            prerelease = true,
            assets = listOf(asset("Badger-1.0.0-trail.20261205-202612052-trail-arm64-v8a.apk")),
        )

        val update = useCase(listOf(trail), AppUpdateChannels.TRAIL, 202611282, abis)

        assertThat(update).isNotNull()
        assertThat(update!!.versionCode).isEqualTo(202612052)
    }

    @Test
    fun hearthChannel_picksStableReleaseAndSkipsPrereleaseTags() {
        val daily = release(
            tag = "foxfire",
            prerelease = true,
            assets = listOf(asset("Badger-1.0.0-foxfire.20261206-202612061-foxfire-arm64-v8a.apk")),
        )
        val weekly = release(
            tag = "1.0.0-trail.20261205",
            prerelease = true,
            assets = listOf(asset("Badger-1.0.0-trail.20261205-202612052-trail-arm64-v8a.apk")),
        )
        val stable = release(
            tag = "1.0.0",
            assets = listOf(asset("Badger-1.0.0-202612043-hearth-arm64-v8a.apk")),
        )

        val update = useCase(listOf(daily, weekly, stable), AppUpdateChannels.HEARTH, 3L, abis)

        assertThat(update).isNotNull()
        assertThat(update!!.versionCode).isEqualTo(202612043)
        assertThat(update.versionName).isEqualTo("1.0.0")
        assertThat(update.channel).isEqualTo("hearth")
    }

    @Test
    fun draftReleases_areExcluded() {
        val draft = release(
            tag = "foxfire",
            draft = true,
            assets = listOf(asset("Badger-1.0.0-foxfire.20261206-202612061-foxfire-arm64-v8a.apk")),
        )

        val update = useCase(listOf(draft), AppUpdateChannels.FOXFIRE, 202612051, abis)

        assertThat(update).isNull()
    }

    @Test
    fun sameOrLowerVersionCode_isNotAnUpdate() {
        val trail = release(
            tag = "1.0.0-trail.20261205",
            prerelease = true,
            assets = listOf(asset("Badger-1.0.0-trail.20261205-202612052-trail-arm64-v8a.apk")),
        )

        assertThat(useCase(listOf(trail), AppUpdateChannels.TRAIL, 202612052, abis)).isNull()
        assertThat(useCase(listOf(trail), AppUpdateChannels.TRAIL, 202612062, abis)).isNull()
    }

    @Test
    fun assetChannelMismatch_isRejected() {
        // hearth 渠道不能被 trail 资产误触发升级
        val stable = release(
            tag = "1.0.0",
            assets = listOf(asset("Badger-1.0.0-202612042-trail-arm64-v8a.apk")),
        )

        val update = useCase(listOf(stable), AppUpdateChannels.HEARTH, 3L, abis)

        assertThat(update).isNull()
    }

    @Test
    fun deviceAbis_pickFirstMatchingAsset() {
        val bothAbiRelease = release(
            tag = "foxfire",
            prerelease = true,
            assets = listOf(
                asset("Badger-1.0.0-foxfire.20261206-202612061-foxfire-arm64-v8a.apk"),
                asset("Badger-1.0.0-foxfire.20261206-202612061-foxfire-armeabi-v7a.apk"),
            ),
        )

        val arm64 = useCase(listOf(bothAbiRelease), AppUpdateChannels.FOXFIRE, 202612051, listOf("arm64-v8a", "armeabi-v7a"))
        val v7a = useCase(listOf(bothAbiRelease), AppUpdateChannels.FOXFIRE, 202612051, listOf("armeabi-v7a", "armeabi"))

        assertThat(arm64!!.apkAssetName).endsWith("arm64-v8a.apk")
        assertThat(v7a!!.apkAssetName).endsWith("armeabi-v7a.apk")
    }

    @Test
    fun noMatchingAbiAsset_returnsNull() {
        val arm64Only = release(
            tag = "foxfire",
            prerelease = true,
            assets = listOf(asset("Badger-1.0.0-foxfire.20261206-202612061-foxfire-arm64-v8a.apk")),
        )

        val update = useCase(listOf(arm64Only), AppUpdateChannels.FOXFIRE, 202612051, listOf("x86_64"))

        assertThat(update).isNull()
    }

    @Test
    fun universalOrMalformedAssetNames_returnNull() {
        val universal = release(
            tag = "foxfire",
            prerelease = true,
            assets = listOf(asset("Badger-1.0.0-foxfire.20261206-202612061-foxfire-universal.apk")),
        )

        val update = useCase(listOf(universal), AppUpdateChannels.FOXFIRE, 202612051, abis)

        assertThat(update).isNull()
        assertThat(CheckAppUpdateUseCase.parseAssetName("Badger-universal.apk")).isNull()
    }

    @Test
    fun denChannel_neverUpdates() {
        val rolling = release(
            tag = "foxfire",
            assets = listOf(asset("Badger-1.0.0-foxfire.20261206-202612061-foxfire-arm64-v8a.apk")),
        )

        val update = useCase(listOf(rolling), AppUpdateChannels.DEN, 3L, abis)

        assertThat(update).isNull()
    }

    @Test
    fun parsedUpdate_carriesReleaseMetadata() {
        val rolling = release(
            tag = "foxfire",
            assets = listOf(asset("Badger-1.0.0-foxfire.20261206-202612061-foxfire-arm64-v8a.apk", size = 27_500_000L)),
        )

        val update = useCase(listOf(rolling), AppUpdateChannels.FOXFIRE, 202612051, abis)

        assertThat(update!!.releasePageUrl).isEqualTo("https://example.invalid/releases/foxfire")
        assertThat(update.apkSizeBytes).isEqualTo(27_500_000L)
        assertThat(update.apkUrl).isEqualTo("https://example.invalid/Badger-1.0.0-foxfire.20261206-202612061-foxfire-arm64-v8a.apk")
    }
}
