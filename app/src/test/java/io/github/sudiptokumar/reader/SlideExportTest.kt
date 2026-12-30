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
    fun exportPercentIsTheSlideBeingRendered() {
        assertThat(exportPercent(0, 25)).isEqualTo(0)
        assertThat(exportPercent(1, 25)).isEqualTo(4)
        assertThat(exportPercent(12, 25)).isEqualTo(48)
        assertThat(exportPercent(25, 25)).isEqualTo(100)
        // Never ahead of the work, and never past the end
        assertThat(exportPercent(30, 25)).isEqualTo(100)
        assertThat(exportPercent(1, 0)).isEqualTo(0)
        assertThat(exportFraction(1, 4)).isEqualTo(0.25f)
        assertThat(exportFraction(4, 4)).isEqualTo(1f)
        assertThat(exportFraction(9, 4)).isEqualTo(1f)
        assertThat(exportFraction(1, 0)).isEqualTo(0f)
    }

    @Test
    fun wordWidthFitIsExactWithinDecksClamp() {
        assertThat(wordWidthScale(50f, 50f)).isEqualTo(1f)
        assertThat(wordWidthScale(50f, 75f)).isEqualTo(1.5f)
        assertThat(wordWidthScale(50f, 25f)).isEqualTo(0.5f)
        assertThat(wordWidthScale(50f, 500f)).isEqualTo(3f)
        assertThat(wordWidthScale(50f, 5f)).isEqualTo(0.3f)
        assertThat(wordWidthScale(0f, 50f)).isEqualTo(1f)
        assertThat(wordWidthScale(50f, 0f)).isEqualTo(1f)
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

    @Test
    fun safePathPartIsDecksExact() {
        assertThat(safePathPart("a/b\\c:d*e?f\"g<h>i|j", "Presentation"))
            .isEqualTo("a_b_c_d_e_f_g_h_i_j")
        assertThat(safePathPart("...hidden", "Presentation")).isEqualTo("hidden")
        assertThat(safePathPart("   ", "Presentation")).isEqualTo("Presentation")
        assertThat(safePathPart(null, "Presentation")).isEqualTo("Presentation")
        assertThat(safePathPart("x".repeat(150), "Presentation")).hasLength(100)
    }

    @Test
    fun exportPathsAreDecksDownloadsLayout() {
        assertThat(exportImagePath("My Deck.pptx", 0, "png"))
            .isEqualTo("Download/Decks/My Deck/1.png")
        assertThat(exportImagePath("My Deck.pptx", 11, "jpg"))
            .isEqualTo("Download/Decks/My Deck/12.jpg")
        assertThat(exportPdfName("My Deck.pptx")).isEqualTo("My Deck.pdf")
        assertThat(exportFolderName(".pptx")).isEqualTo("Presentation")
        assertThat(exportFolderName("a/b.pptx")).isEqualTo("a_b")
    }

    @Test
    fun pdfPageIs960PointsWide() {
        assertThat(exportPdfPageSize(1920, 1080)).isEqualTo(960 to 540)
        assertThat(exportPdfPageSize(1000, 750)).isEqualTo(960 to 720)
        assertThat(exportPdfPageSize(0, 0)).isEqualTo(960 to 540)
    }

    @Test
    fun deckZoomHoldsDecksRange() {
        assertThat(deckZoomClamp(50)).isEqualTo(100)
        assertThat(deckZoomClamp(110)).isEqualTo(110)
        assertThat(deckZoomClamp(300)).isEqualTo(250)
    }

    @Test
    fun sheetWordsAreDecksWords() {
        assertThat(selectAllLabel(3, 3)).isEqualTo("Clear selection")
        assertThat(selectAllLabel(2, 3)).isEqualTo("Select all")
        assertThat(exportStartLabel(0, 1, false)).isEqualTo("Export 1 slide")
        assertThat(exportStartLabel(1, 4, false)).isEqualTo("Export 4 slides")
        assertThat(exportStartLabel(2, 4, false)).isEqualTo("Export PDF")
        assertThat(exportStartLabel(0, 4, true)).isEqualTo("Exporting…")
    }

    @Test
    fun exportMessagesKeepThePartialCount() {
        assertThat(exportDoneMessage(0, 2, "Deck"))
            .isEqualTo("Done — 2 images saved to Downloads/Decks/Deck/")
        assertThat(exportDoneMessage(2, 1, "Deck")).isEqualTo(
            "Done — PDF with 1 full slide and selectable text saved to Downloads/Decks/Deck.pdf")
        assertThat(exportCancelledMessage(1, 1, "Deck"))
            .isEqualTo("Export cancelled. 1 image saved to Downloads/Decks/Deck/")
        assertThat(exportCancelledMessage(2, 3, "Deck"))
            .isEqualTo("Export cancelled. No PDF was saved.")
        assertThat(exportStoppedMessage(0, 2, "Timed out while capturing the slide"))
            .isEqualTo("Export stopped: Timed out while capturing the slide. 2 images saved.")
        assertThat(exportStoppedMessage(2, 2, "boom"))
            .isEqualTo("Export stopped: boom. No PDF was saved.")
    }
}
