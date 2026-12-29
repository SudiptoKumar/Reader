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
