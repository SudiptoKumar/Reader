package io.github.sudiptokumar.reader

import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/**
 * The PDF viewer's own arithmetic, kept out of ViewerActivity and pdf.mjs so it can be
 * tested without a WebView: zoom presets, quarter turns, the swipe that turns a page in
 * one-page mode, outline levels, and the words of the properties dialog.
 *
 * 100% zoom is the page at its own point size, as PDF Viewer counts it: one
 * point to 1/72 inch. A document still opens at the fitted width, which is
 * some other percentage on every phone and page size; pdf.mjs converts
 * between the fitted width it lays out and this point scale, and the
 * presets, typed zoom and readout all speak the point scale.
 */
internal object PdfFeatures {

    /** Zoom presets, PDF Viewer's own row, in point-scale percent. */
    val ZOOM_PRESETS = intArrayOf(25, 50, 75, 100, 125, 150, 200, 300, 500, 750, 1000)

    const val ZOOM_LEAST = 20
    const val ZOOM_MOST = 1000

    fun clampZoom(percent: Int): Int = percent.coerceIn(ZOOM_LEAST, ZOOM_MOST)

    /** The next preset above [percent], or null at the top, as PDF Viewer's + stops. */
    fun zoomAbove(percent: Int): Int? = ZOOM_PRESETS.firstOrNull { it > percent }

    /**
     * The next preset below [percent], the 20% floor below the smallest preset, or
     * null at the floor, as PDF Viewer's - stops.
     */
    fun zoomBelow(percent: Int): Int? =
        ZOOM_PRESETS.lastOrNull { it < percent }
            ?: ZOOM_LEAST.takeIf { percent > ZOOM_LEAST }

    /** A typed zoom, or null when it is not a whole percentage in range. */
    fun typedZoom(text: String): Int? {
        val n = text.trim().removeSuffix("%").trim().toIntOrNull() ?: return null
        return n.takeIf { it in ZOOM_LEAST..ZOOM_MOST }
    }

    /** A rotation brought back to one of 0, 90, 180, 270. */
    fun normaliseRotation(degrees: Int): Int = ((degrees % 360) + 360) % 360

    /** One quarter turn clockwise ([clockwise]) or counter-clockwise from [degrees]. */
    fun turned(degrees: Int, clockwise: Boolean): Int =
        normaliseRotation(degrees + if (clockwise) 90 else -90)

    /**
     * What a horizontal drag in one-page mode does: -1 for the previous page, 1 for the
     * next, 0 to stay. [dxDp] and [dyDp] are the drag in dp, [millis] how long it took,
     * [at] the page showing (from 1) of [total].
     *
     * PDF Viewer's own test, in dp where its page counts CSS px: more than 60
     * sideways, less than 80 up or down, inside 800ms. At either end there is
     * nowhere to turn to, so the page snaps back.
     */
    fun swipeTurn(dxDp: Float, dyDp: Float, millis: Long, at: Int, total: Int): Int {
        if (total < 2) return 0
        if (abs(dxDp) <= 60f || abs(dyDp) >= 80f || millis !in 0 until 800) return 0
        val turn = if (dxDp < 0) 1 else -1
        return if (at + turn in 1..total) turn else 0
    }

    /**
     * The entries one level under [parent] in a contents list, by their index in
     * [entries]; [parent] -1 is the top level. An entry's children are the entries one
     * depth deeper that follow it before the next entry at its depth or shallower.
     * Depths that skip a level (a list that jumps 0 to 2) still show: a child is any
     * entry deeper than its parent whose own parent chain is not in the list, read as
     * the first deeper depth present under [parent].
     */
    fun outlineChildren(entries: List<ContentsEntry>, parent: Int): List<Int> {
        if (entries.isEmpty()) return emptyList()
        val from: Int
        val until: Int
        val parentDepth: Int
        if (parent < 0) {
            from = 0
            until = entries.size
            parentDepth = -1
        } else {
            if (parent !in entries.indices) return emptyList()
            parentDepth = entries[parent].depth
            from = parent + 1
            var end = entries.size
            for (i in from until entries.size) {
                if (entries[i].depth <= parentDepth) {
                    end = i
                    break
                }
            }
            until = end
        }
        if (from >= until) return emptyList()
        // The child depth is the shallowest depth below the parent in its stretch, so a
        // skipped level does not hide the entries under it
        var childDepth = Int.MAX_VALUE
        for (i in from until until) {
            val d = entries[i].depth
            if (d > parentDepth && d < childDepth) childDepth = d
        }
        if (childDepth == Int.MAX_VALUE) return emptyList()
        val out = ArrayList<Int>()
        for (i in from until until) {
            if (entries[i].depth == childDepth) out += i
        }
        return out
    }

    fun outlineHasChildren(entries: List<ContentsEntry>, index: Int): Boolean =
        outlineChildren(entries, index).isNotEmpty()

    /** Whether [index] sits under [parent] in the outline, at any depth. */
    fun outlineContains(entries: List<ContentsEntry>, parent: Int, index: Int): Boolean {
        if (parent !in entries.indices || index !in entries.indices || index <= parent) {
            return false
        }
        val depth = entries[parent].depth
        for (i in parent + 1..index) {
            if (entries[i].depth <= depth) return false
        }
        return entries[index].depth > depth
    }

    /** Whether any entry sits below the top level, which is when drill-down has levels. */
    fun outlineHasLevels(entries: List<ContentsEntry>): Boolean {
        val top = outlineChildren(entries, -1)
        return top.any { outlineHasChildren(entries, it) }
    }

    /**
     * A PDF date as pdf.js reports it, read as PDF Viewer's Utils.parseDate reads
     * it: fields after the year may be cut short, a missing zone relation means
     * UTC, and an offset past the real-world range is no date at all.
     */
    fun pdfDate(raw: String, zone: TimeZone = TimeZone.getDefault()): Date? {
        var text = raw.trim()
        if (!text.startsWith("D:")) text = "D:$text"
        val m = PDF_DATE.matchEntire(text) ?: return null
        val g = m.groupValues
        fun field(i: Int, fallback: Int) = g[i].toIntOrNull() ?: fallback
        val relation = g[7]
        val offsetHours = field(8, 0)
        val offsetMinutes = field(9, 0)
        if (relation.isEmpty() || relation == "Z") {
            if (offsetHours != 0 || offsetMinutes != 0) return null
        } else {
            if (offsetMinutes > 59) return null
            val magnitude = offsetHours * 100 + offsetMinutes
            if (relation == "-" && magnitude > 1200) return null
            if (relation == "+" && magnitude > 1400) return null
        }
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.isLenient = false
        cal.clear()
        try {
            cal.set(
                field(1, 0), field(2, 1) - 1, field(3, 1),
                field(4, 0), field(5, 0), field(6, 0),
            )
            cal.timeInMillis // forces the strict check, February 31 and its kin
        } catch (e: Exception) {
            return null
        }
        var millis = cal.timeInMillis
        if (relation == "+" || relation == "-") {
            val offset = (offsetHours * 60 + offsetMinutes) * 60_000L
            millis -= if (relation == "+") offset else -offset
        }
        return Date(millis)
    }

    /** [raw] as a localised date and time, or [invalid] when it does not parse. */
    fun pdfDateWords(
        raw: String,
        locale: Locale = Locale.getDefault(),
        invalid: String = "Invalid date",
    ): String {
        val date = pdfDate(raw) ?: return invalid
        return DateFormat.getDateTimeInstance(DateFormat.DEFAULT, DateFormat.LONG, locale)
            .format(date)
    }

    /** A file size in the short form a properties dialog wants: 812 B, 1.4 MB. */
    fun sizeWords(bytes: Long, locale: Locale = Locale.getDefault()): String {
        if (bytes < 0) return ""
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return String.format(locale, "%.1f %s", value, units[unit])
    }

    private val PDF_DATE = Regex(
        """D:(\d{4})(\d{2})?(\d{2})?(\d{2})?(\d{2})?(\d{2})?""" +
            """(?:([Z+\-])(?:(\d{2})'?(?:(\d{2})'?)?)?)?"""
    )
}
