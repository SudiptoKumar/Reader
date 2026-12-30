package io.github.sudiptokumar.reader

import com.google.common.truth.Truth.assertThat
import java.util.Locale
import java.util.TimeZone
import org.junit.Test

/** The PDF viewer's arithmetic: zoom, turns, swipe, outline levels, properties words. */
class PdfFeaturesTest {

    @Test
    fun zoomPresetsStepEitherWayAndStopAtTheEnds() {
        assertThat(PdfFeatures.zoomAbove(100)).isEqualTo(125)
        assertThat(PdfFeatures.zoomAbove(110)).isEqualTo(125)
        assertThat(PdfFeatures.zoomAbove(500)).isEqualTo(750)
        assertThat(PdfFeatures.zoomAbove(1000)).isNull()
        assertThat(PdfFeatures.zoomBelow(100)).isEqualTo(75)
        assertThat(PdfFeatures.zoomBelow(90)).isEqualTo(75)
        assertThat(PdfFeatures.zoomBelow(25)).isEqualTo(20)
        assertThat(PdfFeatures.zoomBelow(20)).isNull()
        assertThat(PdfFeatures.clampZoom(1)).isEqualTo(20)
        assertThat(PdfFeatures.clampZoom(9999)).isEqualTo(1000)
    }

    @Test
    fun aTypedZoomMustBeAWholePercentageInRange() {
        assertThat(PdfFeatures.typedZoom("150")).isEqualTo(150)
        assertThat(PdfFeatures.typedZoom(" 150% ")).isEqualTo(150)
        assertThat(PdfFeatures.typedZoom("19")).isNull()
        assertThat(PdfFeatures.typedZoom("20")).isEqualTo(20)
        assertThat(PdfFeatures.typedZoom("1000")).isEqualTo(1000)
        assertThat(PdfFeatures.typedZoom("1001")).isNull()
        assertThat(PdfFeatures.typedZoom("12.5")).isNull()
        assertThat(PdfFeatures.typedZoom("big")).isNull()
        assertThat(PdfFeatures.typedZoom("")).isNull()
    }

    @Test
    fun quarterTurnsWrapEitherWay() {
        assertThat(PdfFeatures.turned(0, clockwise = true)).isEqualTo(90)
        assertThat(PdfFeatures.turned(270, clockwise = true)).isEqualTo(0)
        assertThat(PdfFeatures.turned(0, clockwise = false)).isEqualTo(270)
        assertThat(PdfFeatures.turned(90, clockwise = false)).isEqualTo(0)
        assertThat(PdfFeatures.normaliseRotation(-90)).isEqualTo(270)
        assertThat(PdfFeatures.normaliseRotation(450)).isEqualTo(90)
    }

    @Test
    fun aLongSidewaysDragTurnsThePage() {
        assertThat(PdfFeatures.swipeTurn(-80f, 10f, 600, at = 2, total = 6)).isEqualTo(1)
        assertThat(PdfFeatures.swipeTurn(80f, 10f, 600, at = 2, total = 6)).isEqualTo(-1)
        assertThat(PdfFeatures.swipeTurn(-30f, 5f, 600, at = 2, total = 6)).isEqualTo(0)
    }

    @Test
    fun aShortOrSlowDragDoesNotTurn() {
        // PDF Viewer's test: past 60 sideways, under 80 up or down, inside 800ms
        assertThat(PdfFeatures.swipeTurn(-60f, 5f, 200, at = 2, total = 6)).isEqualTo(0)
        assertThat(PdfFeatures.swipeTurn(-61f, 79f, 799, at = 2, total = 6)).isEqualTo(1)
        assertThat(PdfFeatures.swipeTurn(-80f, 80f, 200, at = 2, total = 6)).isEqualTo(0)
        assertThat(PdfFeatures.swipeTurn(-80f, 5f, 800, at = 2, total = 6)).isEqualTo(0)
    }

    @Test
    fun aMostlyVerticalDragIsAScrollNotATurn() {
        assertThat(PdfFeatures.swipeTurn(-80f, 90f, 200, at = 2, total = 6)).isEqualTo(0)
        assertThat(PdfFeatures.swipeTurn(-80f, 80f, 200, at = 2, total = 6)).isEqualTo(0)
    }

    @Test
    fun thereIsNoTurnPastEitherEnd() {
        assertThat(PdfFeatures.swipeTurn(80f, 0f, 200, at = 1, total = 6)).isEqualTo(0)
        assertThat(PdfFeatures.swipeTurn(-80f, 0f, 200, at = 6, total = 6)).isEqualTo(0)
        assertThat(PdfFeatures.swipeTurn(-80f, 0f, 200, at = 1, total = 1)).isEqualTo(0)
    }

    private val outline = listOf(
        ContentsEntry(0, 1, "Front matter"),
        ContentsEntry(0, 2, "Chapter 1"),
        ContentsEntry(1, 2, "Section 1.1"),
        ContentsEntry(2, 3, "Deep"),
        ContentsEntry(1, 4, "Section 1.2"),
        ContentsEntry(0, 5, "Chapter 2"),
    )

    @Test
    fun outlineLevelsAreTheEntriesOneDepthDown() {
        assertThat(PdfFeatures.outlineChildren(outline, -1)).containsExactly(0, 1, 5).inOrder()
        assertThat(PdfFeatures.outlineChildren(outline, 1)).containsExactly(2, 4).inOrder()
        assertThat(PdfFeatures.outlineChildren(outline, 2)).containsExactly(3)
        assertThat(PdfFeatures.outlineChildren(outline, 0)).isEmpty()
        assertThat(PdfFeatures.outlineChildren(outline, 5)).isEmpty()
        assertThat(PdfFeatures.outlineChildren(outline, 99)).isEmpty()
        assertThat(PdfFeatures.outlineHasLevels(outline)).isTrue()
        assertThat(
            PdfFeatures.outlineHasLevels(listOf(ContentsEntry(0, 1, "Only")))
        ).isFalse()
    }

    @Test
    fun aSkippedDepthStillShowsUnderItsParent() {
        val skipped = listOf(
            ContentsEntry(0, 1, "Chapter"),
            ContentsEntry(2, 2, "Jumped"),
            ContentsEntry(0, 3, "Next"),
        )
        assertThat(PdfFeatures.outlineChildren(skipped, 0)).containsExactly(1)
        assertThat(PdfFeatures.outlineHasChildren(skipped, 0)).isTrue()
    }

    @Test
    fun outlineContainsKnowsAncestors() {
        assertThat(PdfFeatures.outlineContains(outline, 1, 3)).isTrue()
        assertThat(PdfFeatures.outlineContains(outline, 2, 3)).isTrue()
        assertThat(PdfFeatures.outlineContains(outline, 1, 5)).isFalse()
        assertThat(PdfFeatures.outlineContains(outline, 3, 3)).isFalse()
        assertThat(PdfFeatures.outlineContains(outline, 0, 1)).isFalse()
    }

    @Test
    fun pdfDatesParseWithAndWithoutAZone() {
        val utc = TimeZone.getTimeZone("UTC")
        val plain = PdfFeatures.pdfDate("D:20240131120000", utc)!!
        assertThat(plain.time).isEqualTo(
            PdfFeatures.pdfDate("D:20240131120000Z", utc)!!.time
        )
        // 12:00 at +05:30 is 06:30 UTC
        val zoned = PdfFeatures.pdfDate("D:20240131120000+05'30'", utc)!!
        assertThat(plain.time - zoned.time).isEqualTo(5 * 3600_000L + 30 * 60_000L)
        val west = PdfFeatures.pdfDate("D:20240131120000-02'00'", utc)!!
        assertThat(west.time - plain.time).isEqualTo(2 * 3600_000L)
        assertThat(PdfFeatures.pdfDate("D:20240131", utc)).isNotNull()
    }

    @Test
    fun pdfDatesThatDoNotReadAreLeftAlone() {
        assertThat(PdfFeatures.pdfDate("yesterday")).isNull()
        assertThat(PdfFeatures.pdfDate("D:20241340000000")).isNull()
        assertThat(PdfFeatures.pdfDateWords("yesterday")).isEqualTo("Invalid date")
        assertThat(PdfFeatures.pdfDate("D:2024")).isNotNull()
        assertThat(PdfFeatures.pdfDate("20240131120000")).isNotNull()
        assertThat(PdfFeatures.pdfDate("D:20240131120000+15'00'")).isNull()
        assertThat(PdfFeatures.pdfDateWords("D:20240131120000", Locale.US))
            .contains("2024")
    }

    @Test
    fun sizesReadShort() {
        assertThat(PdfFeatures.sizeWords(812, Locale.US)).isEqualTo("812 B")
        assertThat(PdfFeatures.sizeWords(1024, Locale.US)).isEqualTo("1.0 KB")
        assertThat(PdfFeatures.sizeWords(1_468_006, Locale.US)).isEqualTo("1.4 MB")
        assertThat(PdfFeatures.sizeWords(-1, Locale.US)).isEqualTo("")
    }
}
