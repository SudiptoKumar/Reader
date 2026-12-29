package io.github.sudiptokumar.reader

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SlideExportTest {

    @Test
    fun tickedSlidesArePickedInOrder() {
        assertThat(pickedSlides(listOf(true, false, true, true))).containsExactly(0, 2, 3)
        assertThat(pickedSlides(listOf(false, false))).isEmpty()
        assertThat(pickedSlides(emptyList())).isEmpty()
        assertThat(pickedSlides(listOf(true, true, true))).containsExactly(0, 1, 2)
    }

    @Test
    fun scaleAndQualityAreHeldToTheirRanges() {
        assertThat(SlideExportOptions(100, 92).scale).isEqualTo(1f)
        assertThat(SlideExportOptions(50, 60).scale).isEqualTo(0.5f)
        assertThat(SlideExportOptions(10_000, 10_000).scale).isEqualTo(3f)
        assertThat(SlideExportOptions(10_000, 10_000).quality).isEqualTo(100)
        assertThat(SlideExportOptions(0, 0).quality).isEqualTo(1)
    }

    @Test
    fun bitmapSizeFollowsTheScale() {
        assertThat(exportBitmapSize(1000, 500, 100)).isEqualTo(1000 to 500)
        assertThat(exportBitmapSize(1000, 500, 50)).isEqualTo(500 to 250)
        assertThat(exportBitmapSize(1000, 500, 200)).isEqualTo(2000 to 1000)
        assertThat(exportBitmapSize(0, 500, 100)).isEqualTo(1 to 1)
    }

    @Test
    fun bitmapSizeIsCappedKeepingAspect() {
        val (w, h) = exportBitmapSize(4000, 4000, 300)
        assertThat(w.toLong() * h).isAtMost(16_100_000L)
        assertThat(w).isEqualTo(h)
    }

    @Test
    fun anOdpIsADeckOutline() {
        for (ext in listOf("odp", "otp", "fodp")) {
            assertThat(FileKind.detect(ext, null)).isEqualTo(FileKind.PROSE)
            assertThat(FileKind.isDeckOutline(ext, null)).isTrue()
        }
        assertThat(
            FileKind.detect("", "application/vnd.oasis.opendocument.presentation")
        ).isEqualTo(FileKind.PROSE)
        assertThat(
            FileKind.isDeckOutline("", "application/vnd.oasis.opendocument.presentation")
        ).isTrue()
        // Legacy PowerPoint is still a deck outline, a Word file is not
        assertThat(FileKind.isDeckOutline("ppt", null)).isTrue()
        assertThat(FileKind.isDeckOutline("doc", null)).isFalse()
        assertThat(FileKind.isDeckOutline("odt", null)).isFalse()
    }
}
