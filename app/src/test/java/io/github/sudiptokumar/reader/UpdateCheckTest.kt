package io.github.sudiptokumar.reader

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The tap-only GitHub update check: parsing and version comparison, mocked. */
@RunWith(RobolectricTestRunner::class)
class UpdateCheckTest {

    private fun releaseJson(tag: String) = """
        {
          "tag_name": "$tag",
          "html_url": "https://github.com/SudiptoKumar/Reader/releases/tag/$tag",
          "body": "## Reader $tag\n- Faster folders\n- New icons\n- A third line\n- A fourth line",
          "assets": [
            {"name": "source.zip", "browser_download_url": "https://example.invalid/source.zip"},
            {"name": "Reader-$tag.apk",
             "browser_download_url": "https://example.invalid/Reader-$tag.apk"}
          ]
        }
    """.trimIndent()

    @Test
    fun aNewerReleaseParsesWithApkAndShortNotes() {
        val release = UpdateCheck.parse(releaseJson("v1.5.0"))
        assertThat(release.version).isEqualTo("1.5.0")
        assertThat(release.apkUrl).isEqualTo("https://example.invalid/Reader-v1.5.0.apk")
        assertThat(release.notes).contains("Faster folders")
        assertThat(release.notes).doesNotContain("fourth")
        assertThat(UpdateCheck.isNewer(release.version, "1.4.1")).isTrue()
    }

    @Test
    fun theSameOrOlderVersionIsNotAnUpdate() {
        assertThat(UpdateCheck.isNewer("1.4.1", "1.4.1")).isFalse()
        assertThat(UpdateCheck.isNewer("v1.4.0", "1.4.1")).isFalse()
        assertThat(UpdateCheck.isNewer("1.4.10", "1.4.9")).isTrue()
        assertThat(UpdateCheck.isNewer("2.0", "1.9.9")).isTrue()
    }

    @Test
    fun aReleaseWithoutAnApkFallsBackToThePage() {
        val release = UpdateCheck.parse(
            """{"tag_name":"v1.5.0","html_url":"https://example.invalid/r","assets":[]}"""
        )
        assertThat(release.apkUrl).isNull()
        assertThat(release.pageUrl).isEqualTo("https://example.invalid/r")
    }

    @Test
    fun aMalformedReplyIsAnErrorNotACrash() {
        assertThat(runCatching { UpdateCheck.parse("not json") }.isFailure).isTrue()
        assertThat(runCatching { UpdateCheck.parse("{}") }.isFailure).isTrue()
    }
}
