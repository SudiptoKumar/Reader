package io.github.sudiptokumar.reader

import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The choices the Export slides dialog makes, kept apart from the dialog so
 * they can be tested without a phone: which slides the tick boxes picked,
 * at what scale they are drawn, and (for JPG) at what quality.
 */
internal data class SlideExportOptions(
    val scalePercent: Int = 100,
    val jpgQuality: Int = 92,
) {
    val scale: Float get() = scalePercent.coerceIn(MIN_SCALE, MAX_SCALE) / 100f
    val quality: Int get() = jpgQuality.coerceIn(1, 100)

    companion object {
        const val MIN_SCALE = 25
        const val MAX_SCALE = 300
        val SCALES = listOf(50, 100, 150, 200, 300)
        val JPG_QUALITIES = listOf(60, 75, 85, 92, 100)
    }
}

/** The 0-based slides whose box is ticked, in slide order. */
internal fun pickedSlides(ticked: List<Boolean>): List<Int> =
    ticked.indices.filter { ticked[it] }

/**
 * How far an export has got, as Decks counts it: the percent is the slide
 * currently being rendered over the slides picked, so the count never runs
 * ahead of the work. [position] is 1-based; 0 is preparing.
 */
internal fun exportPercent(position: Int, total: Int): Int =
    if (total <= 0) 0 else (position.coerceIn(0, total) * 100f / total).roundToInt()

/** The same progress as the fraction of the loading line to fill. */
internal fun exportFraction(position: Int, total: Int): Float =
    if (total <= 0) 0f else position.coerceIn(0, total).toFloat() / total

/**
 * The horizontal fit for one word of selectable PDF text: the word is drawn
 * at its effective size, then stretched or squeezed to its exact visual
 * width, held to Decks' 0.3-3 so a bad measure cannot fling it.
 */
internal fun wordWidthScale(measuredWidth: Float, targetWidth: Float): Float =
    if (measuredWidth <= 0f || targetWidth <= 0f) 1f
    else (targetWidth / measuredWidth).coerceIn(0.3f, 3f)

/**
 * The size a [width] x [height] view is drawn at for [scalePercent], held to
 * [maxPixels] so a 300% export of a tall phone cannot ask for a bitmap the
 * phone will refuse. The aspect is kept when the cap bites.
 */
internal fun exportBitmapSize(
    width: Int,
    height: Int,
    scalePercent: Int,
    maxPixels: Long = 16_000_000L,
): Pair<Int, Int> {
    if (width <= 0 || height <= 0) return 1 to 1
    var scale = scalePercent.coerceIn(
        SlideExportOptions.MIN_SCALE, SlideExportOptions.MAX_SCALE
    ) / 100.0
    val pixels = width.toDouble() * height * scale * scale
    if (pixels > maxPixels) scale *= sqrt(maxPixels / pixels)
    return maxOf(1, (width * scale).roundToInt()) to
        maxOf(1, (height * scale).roundToInt())
}

/**
 * Decks' safePathPart, copied exactly: path characters and controls become
 * underscores, leading dots go, an empty name falls back, and the result is
 * capped at 100 characters.
 */
internal fun safePathPart(value: String?, fallback: String): String {
    var safe = (value ?: "").replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim()
    while (safe.startsWith(".")) safe = safe.substring(1)
    if (safe.isEmpty()) safe = fallback
    return if (safe.length > 100) safe.substring(0, 100) else safe
}

/** The presentation folder under Downloads/Decks, as Decks names it. */
internal fun exportFolderName(documentName: String): String =
    safePathPart(
        documentName.replace(Regex("(?i)\\.(pptx|ppsx|pptm|potx|ppt|pps|pot|odp|otp|fodp)$"), "").trim()
            .ifEmpty { "Presentation" },
        "Presentation",
    )

/** One exported slide image: Downloads/Decks/<Presentation>/<n>.png (or .jpg). */
internal fun exportImagePath(documentName: String, slide: Int, format: String): String =
    "Download/Decks/${exportFolderName(documentName)}/${slide + 1}.$format"

/** The exported PDF: Downloads/Decks/<Presentation>.pdf. */
internal fun exportPdfName(documentName: String): String =
    safePathPart(exportFolderName(documentName), "Presentation") + ".pdf"

/** Decks' PDF page: 960 points wide, as tall as the slide's shape makes it. */
internal fun exportPdfPageSize(bitmapWidth: Int, bitmapHeight: Int): Pair<Int, Int> {
    if (bitmapWidth <= 0 || bitmapHeight <= 0) return 960 to 540
    return 960 to maxOf(1, (960f * bitmapHeight / bitmapWidth).roundToInt())
}

/** Decks' zoom range: applyZoom holds 100 to 250 percent. */
internal fun deckZoomClamp(percent: Int): Int = percent.coerceIn(100, 250)

/** The Select all / Clear selection toggle, as Decks words it. */
internal fun selectAllLabel(picked: Int, total: Int): String =
    if (picked == total && total > 0) "Clear selection" else "Select all"

/** The export button's words, as Decks words them for the picked format. */
internal fun exportStartLabel(format: Int, picked: Int, exporting: Boolean): String = when {
    exporting -> "Exporting…"
    format == 2 -> "Export PDF"
    else -> "Export $picked slide${if (picked == 1) "" else "s"}"
}

/** Decks' done, cancelled and stopped messages, with the partial count kept. */
internal fun exportDoneMessage(format: Int, done: Int, folder: String): String =
    if (format == 2) {
        "Done — PDF with $done full slide${if (done == 1) "" else "s"} and selectable " +
            "text saved to Downloads/Decks/$folder.pdf"
    } else {
        "Done — $done image${if (done == 1) "" else "s"} saved to Downloads/Decks/$folder/"
    }

internal fun exportCancelledMessage(format: Int, done: Int, folder: String): String =
    if (format == 2) "Export cancelled. No PDF was saved."
    else "Export cancelled. $done image${if (done == 1) "" else "s"} saved to Downloads/Decks/$folder/"

internal fun exportStoppedMessage(format: Int, done: Int, reason: String): String =
    if (format == 2) "Export stopped: $reason. No PDF was saved."
    else "Export stopped: $reason. $done image${if (done == 1) "" else "s"} saved."
