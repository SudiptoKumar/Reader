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
 * 100% zoom is the fitted width, the width a PDF opens at in Reader. That is the only
 * definition the reader can check against the screen; a percentage of the PDF's own
 * points would open at some other number on every phone.
 */
internal object PdfFeatures {

    /** Zoom presets, as a percentage of the fitted width. 25% is pdf.mjs's shrink floor. */
    val ZOOM_PRESETS = intArrayOf(25, 50, 75, 100, 125, 150, 200, 300, 400, 500)

    const val ZOOM_LEAST = 25
    const val ZOOM_MOST = 500

    fun clampZoom(percent: Int): Int = percent.coerceIn(ZOOM_LEAST, ZOOM_MOST)

    /** The next preset above [percent], or the largest when there is none. */
    fun zoomAbove(percent: Int): Int =
        ZOOM_PRESETS.firstOrNull { it > percent } ?: ZOOM_PRESETS.last()

    /** The next preset below [percent], or the smallest when there is none. */
    fun zoomBelow(percent: Int): Int =
        ZOOM_PRESETS.lastOrNull { it < percent } ?: ZOOM_PRESETS.first()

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
     * A drag that is mostly vertical is a scroll down a tall page, not a page turn, and
     * a short quick flick turns the page on less travel than a slow drag, as a flick
     * expects. At either end there is nowhere to turn to, so the page snaps back.
     */
    fun swipeTurn(dxDp: Float, dyDp: Float, millis: Long, at: Int, total: Int): Int {
        if (total < 2) return 0
        if (abs(dxDp) <= abs(dyDp)) return 0
        val far = abs(dxDp) >= 56f
        val flick = millis in 1..300 && abs(dxDp) >= 24f
        if (!far && !flick) return 0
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
     * A PDF date as pdf.js reports it ("D:20240131120000+05'30'", with any tail cut
     * short), as a moment, or null when it does not read as one. The zone tail, when
     * present, is honoured; without one the time is read as the phone's own.
     */
    fun pdfDate(raw: String, zone: TimeZone = TimeZone.getDefault()): Date? {
        val m = PDF_DATE.matchEntire(raw.trim()) ?: return null
        val (year, month, day, hour, minute, second, sign, zoneHour, zoneMinute) =
            m.destructured
        val cal = Calendar.getInstance(if (sign == "Z") TimeZone.getTimeZone("UTC") else zone)
        cal.isLenient = false
        cal.clear()
        try {
            cal.set(
                year.toInt(), month.toInt() - 1, day.toInt(),
                hour.ifEmpty { "0" }.toInt(),
                minute.ifEmpty { "0" }.toInt(),
                second.ifEmpty { "0" }.toInt(),
            )
            cal.timeInMillis // forces the strict check
        } catch (e: Exception) {
            return null
        }
        var millis = cal.timeInMillis
        if (sign.isNotEmpty() && sign != "Z") {
            // The written time is in its own zone; move it to the same moment in ours
            val offset = (zoneHour.toInt() * 60 + zoneMinute.ifEmpty { "0" }.toInt()) * 60_000L
            val signed = if (sign.startsWith("+")) offset else -offset
            millis = millis - signed + zone.getOffset(millis)
        }
        return Date(millis)
    }

    /** [raw] as a localised date and time, or the raw words when they do not parse. */
    fun pdfDateWords(raw: String, locale: Locale = Locale.getDefault()): String {
        val date = pdfDate(raw) ?: return raw
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale)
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
        """D:(\d{4})(\d{2})(\d{2})(?:(\d{2})(?:(\d{2})(?:(\d{2}))?)?)?""" +
            """(Z|[+-](\d{2})'(?:(\d{2})')?)?"""
    )
}
