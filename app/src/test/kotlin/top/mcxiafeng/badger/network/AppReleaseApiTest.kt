package top.mcxiafeng.badger.network

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

/**
 * AppReleaseApi 解析层测试。
 *
 * 覆盖 GitHub releases API 响应的结构化解析与已知陷阱：
 * - `assets` 可能为 null（Gson `getAsJsonArray` 遇 JsonNull 抛 ClassCastException）；
 * - 响应整体必须是数组，否则视为非法数据。
 */
class AppReleaseApiTest {

    @Test
    fun parseReleases_extractsCoreFields() {
        val json = """
            [
              {
                "tag_name": "foxfire",
                "name": "Badger 1.0.0-foxfire.20261206",
                "draft": false,
                "prerelease": true,
                "published_at": "2026-12-06T23:35:00Z",
                "html_url": "https://github.com/mcxiafeng/Badger-Android/releases/tag/foxfire",
                "body": "每日更新说明",
                "assets": [
                  {
                    "name": "Badger-1.0.0-foxfire.20261206-202612061-foxfire-arm64-v8a.apk",
                    "browser_download_url": "https://github.com/mcxiafeng/Badger-Android/releases/download/foxfire/Badger-1.0.0-foxfire.20261206-202612061-foxfire-arm64-v8a.apk",
                    "size": 12345678
                  },
                  {
                    "name": "Badger-1.0.0-foxfire.20261206-202612061-foxfire-arm64-v8a.apk",
                    "browser_download_url": "https://example.invalid/dup.apk",
                    "size": 0
                  }
                ]
              }
            ]
        """.trimIndent()

        val releases = AppReleaseApi.parseReleases(json)

        assertThat(releases).hasSize(1)
        val release = releases[0]
        assertThat(release.tagName).isEqualTo("foxfire")
        assertThat(release.isPrerelease).isTrue()
        assertThat(release.isDraft).isFalse()
        assertThat(release.publishedAt).isEqualTo("2026-12-06T23:35:00Z")
        assertThat(release.assets).hasSize(2)
        val asset = release.assets[0]
        assertThat(asset.name).isEqualTo("Badger-1.0.0-foxfire.20261206-202612061-foxfire-arm64-v8a.apk")
        assertThat(asset.sizeBytes).isEqualTo(12345678L)
        assertThat(asset.downloadUrl).contains("releases/download")
    }

    @Test
    fun parseReleases_toleratesNullBodyAssetsAndMissingFields() {
        val json = """[{"tag_name": "1.0.0-trail.20261204", "prerelease": true, "body": null, "assets": null}]"""

        val releases = AppReleaseApi.parseReleases(json)

        assertThat(releases).hasSize(1)
        val release = releases[0]
        assertThat(release.tagName).isEqualTo("1.0.0-trail.20261204")
        assertThat(release.assets).isEmpty()
        assertThat(release.isDraft).isFalse()
        assertThat(release.publishedAt).isNull()
        assertThat(release.releasePageUrl).isNotEmpty()
    }

    @Test
    fun parseReleases_skipsNonObjectEntries() {
        val json = """["not-an-object", 42, {"tag_name": "foxfire"}]"""

        val releases = AppReleaseApi.parseReleases(json)

        assertThat(releases).hasSize(1)
        assertThat(releases[0].tagName).isEqualTo("foxfire")
    }

    @Test
    fun parseRelease_singleObject_extractsFoxfireRollingRelease() {
        val json = """
            {
              "tag_name": "foxfire",
              "prerelease": true,
              "draft": false,
              "published_at": "2026-11-28T23:35:00Z",
              "html_url": "https://github.com/mcxiafeng/Badger-Android/releases/tag/foxfire",
              "body": null,
              "assets": [
                {
                  "name": "Badger-1.0.0-foxfire.20261206-202612061-foxfire-arm64-v8a.apk",
                  "browser_download_url": "https://example.invalid/foxfire-arm64.apk",
                  "size": 27500000
                }
              ]
            }
        """.trimIndent()

        val release = AppReleaseApi.parseRelease(json)

        assertThat(release).isNotNull()
        assertThat(release!!.tagName).isEqualTo("foxfire")
        assertThat(release.isPrerelease).isTrue()
        assertThat(release.assets).hasSize(1)
        assertThat(release.assets[0].sizeBytes).isEqualTo(27_500_000L)
    }

    @Test
    fun parseRelease_nonObjectJson_returnsNull() {
        assertThat(AppReleaseApi.parseRelease("[]")).isNull()
        assertThat(AppReleaseApi.parseRelease("null")).isNull()
        assertThat(AppReleaseApi.parseRelease("\"rate limited\"")).isNull()
    }

    @Test
    fun parseReleases_nonArrayJson_throws() {
        assertThrows(IOException::class.java) { AppReleaseApi.parseReleases("""{"message": "rate limited"}""") }
    }
}
