package io.github.sudiptokumar.reader

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.TextView
import androidx.annotation.AttrRes
import androidx.annotation.ColorInt
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.app.AppCompatDialog
import androidx.core.text.TextDirectionHeuristicsCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.color.MaterialColors
import java.util.Locale

/**
 * A document's contents list, issue #79, full screen over the viewer: a PDF's outline, a Word
 * document's headings and a book's own list, one screen for all three. Tapping an entry closes it
 * and hands its number in the list to the page, which goes there.
 *
 * Native rather than drawn in the page. pdf.html and docx.html lay out at 980 px and are zoomed to
 * fit, so a panel there would come up magnified with the pages whenever the reader had pinched in,
 * and a book's panel of its own made two different lists behind one menu item. The titles are the
 * document's words and are only ever set as text.
 */
internal object ContentsList {

    /** How far in a level is set, and how many levels are, past which entries line up. */
    private const val STEP_DP = 16
    private const val EDGE_DP = 16
    private const val DEEPEST_SHOWN = 4

    /**
     * Shows [entries] over the viewer, built on [themed], which is dark over a page in night mode
     * (see [NightChrome.dialogs]). [here] is the place the reader is at: a page, or for a book
     * ([byChapter]) a chapter in reading order from one. The entry it falls in is marked and
     * scrolled to. An entry whose place is past [last] goes nowhere. A page is shown beside each
     * entry unless [byChapter]. [go] is handed the entry tapped, by its index in [entries].
     */
    fun show(
        themed: Context,
        entries: List<ContentsEntry>,
        here: Int,
        last: Int,
        byChapter: Boolean,
        drillDown: Boolean = false,
        go: (Int) -> Unit,
    ): AppCompatDialog {
        val at = current(entries, here, firstOfTies = byChapter)
        val dialog = AppCompatDialog(themed, R.style.Theme_Reader)
        // As DialogBuilder does, and for its reason: a dialog left to the process's night mode
        // turns the app's colours to day under a page in night mode on a light phone
        val night = themed.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        dialog.delegate.localNightMode = if (night == Configuration.UI_MODE_NIGHT_YES) {
            AppCompatDelegate.MODE_NIGHT_YES
        } else {
            AppCompatDelegate.MODE_NIGHT_NO
        }
        dialog.setContentView(R.layout.contents_screen)
        dialog.setTitle(R.string.contents)
        val window = dialog.window!!
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        val root = dialog.findViewById<View>(R.id.contents_root)!!
        val list = dialog.findViewById<ListView>(R.id.contents_list)!!
        val bar = dialog.findViewById<MaterialToolbar>(R.id.contents_bar)!!
        root.setBackgroundColor(color(dialog.context, com.google.android.material.R.attr.colorSurface))

        // Drawn under the status and navigation bars on every Android, as the viewer is from 15,
        // with the title bar and the list's foot kept clear of them
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val listBottom = list.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.updatePadding(left = bars.left, top = bars.top, right = bars.right)
            list.updatePadding(bottom = listBottom + bars.bottom)
            WindowInsetsCompat.CONSUMED
        }

        // A PDF outline with levels opens one level at a time: the chevron beside an
        // entry opens the level under it, the title bar names that entry, and Back
        // (the arrow or the phone's) climbs back out. Tapping the entry itself still
        // goes to its page, so a chapter heading is never a dead end. A list with no
        // levels, a book's and a Word document's, stays the flat list it was.
        val levels = drillDown && PdfFeatures.outlineHasLevels(entries)
        val stack = mutableListOf(-1)
        // Row 20: a flat heading tree folds and unfolds; collapse/expand all
        // in the bar. An entry folds the deeper entries under it.
        val folded = mutableSetOf<Int>()
        fun hasChildren(index: Int): Boolean =
            index + 1 < entries.size && entries[index + 1].depth > entries[index].depth
        fun visible(): List<Int> {
            if (levels) return PdfFeatures.outlineChildren(entries, stack.last())
            val shown = mutableListOf<Int>()
            var hideBelowDepth = Int.MAX_VALUE
            entries.forEachIndexed { index, entry ->
                if (entry.depth > hideBelowDepth) return@forEachIndexed
                hideBelowDepth = Int.MAX_VALUE
                shown += index
                if (index in folded) hideBelowDepth = entry.depth
            }
            return shown
        }
        fun render() {
            val shown = visible()
            // The entry the reader is in, or the ancestor of it on this level
            val marked = if (at in shown) at else shown.firstOrNull {
                at >= 0 && PdfFeatures.outlineContains(entries, it, at)
            } ?: -1
            bar.title = if (stack.last() < 0) {
                dialog.context.getString(R.string.contents)
            } else {
                entries[stack.last()].title
            }
            list.adapter = Rows(
                dialog.context, entries, shown, marked, last, byChapter,
                flat = !levels,
                drill = if (levels) { entry ->
                    stack += entry
                    render()
                } else { entry ->
                    if (!folded.remove(entry)) folded += entry
                    render()
                },
                foldable = if (levels) emptySet()
                else entries.indices.filter { hasChildren(it) }.toSet(),
                folded = folded.toSet(),
            )
            val markedAt = shown.indexOf(marked)
            if (markedAt >= 0) {
                list.post { list.setSelectionFromTop(markedAt, list.height / 3) }
            }
        }
        fun back(): Boolean {
            if (stack.size <= 1) return false
            stack.removeAt(stack.lastIndex)
            render()
            return true
        }
        if (!levels && entries.any { hasChildren(entries.indexOf(it)) }) {
            bar.menu.add("Collapse all").setOnMenuItemClickListener {
                folded += entries.indices.filter { hasChildren(it) }
                render()
                true
            }
            bar.menu.add("Expand all").setOnMenuItemClickListener {
                folded.clear()
                render()
                true
            }
        }
        bar.setNavigationOnClickListener { if (!back()) dialog.dismiss() }
        dialog.setOnKeyListener { _, key, event ->
            key == android.view.KeyEvent.KEYCODE_BACK &&
                event.action == android.view.KeyEvent.ACTION_UP && back()
        }
        list.setOnItemClickListener { _, _, position, _ ->
            val entry = visible().getOrNull(position) ?: return@setOnItemClickListener
            dialog.dismiss()
            go(entry)
        }
        render()
        dialog.show()
        if (at >= 0 && !levels) {
            // A third of the way down, so the entries before it show as well. After layout,
            // which is when the list has a height to take a third of.
            list.post { list.setSelectionFromTop(at, list.height / 3) }
        }
        return dialog
    }

    /**
     * The entry the reader is in at [here]: one on the latest place not past it. Of several on
     * that place, a page takes the last, the most particular, and a chapter the first, since a
     * book says only which chapter is on screen and not how far into it. -1 before the first
     * entry. By place rather than by the list's order, which a document need not keep.
     */
    fun current(entries: List<ContentsEntry>, here: Int, firstOfTies: Boolean = false): Int {
        var best = -1
        var bestPlace = 0
        entries.forEachIndexed { i, e ->
            val later = if (firstOfTies) e.place > bestPlace else e.place >= bestPlace
            if (e.place in 1..here && later) {
                best = i
                bestPlace = e.place
            }
        }
        return best
    }

    @ColorInt
    private fun color(context: Context, @AttrRes attr: Int) =
        MaterialColors.getColor(context, attr, ContentsList::class.java.simpleName)

    private class Rows(
        private val context: Context,
        private val entries: List<ContentsEntry>,
        /** The entries on show, by index in [entries]: all of them flat, or one level. */
        private val shown: List<Int>,
        /** The entry on show the reader is in, by index in [entries], or -1. */
        private val here: Int,
        private val last: Int,
        private val byChapter: Boolean,
        private val flat: Boolean,
        private val drill: ((Int) -> Unit)?,
        private val foldable: Set<Int> = emptySet(),
        private val folded: Set<Int> = emptySet(),
    ) : BaseAdapter() {

        private val density = context.resources.displayMetrics.density
        private val accent = color(context, androidx.appcompat.R.attr.colorPrimary)
        private val plain = color(context, com.google.android.material.R.attr.colorOnSurface)
        private val quiet = color(context, com.google.android.material.R.attr.colorOnSurfaceVariant)

        override fun getCount() = shown.size

        override fun getItem(position: Int) = entries[shown[position]]

        override fun getItemId(position: Int) = shown[position].toLong()

        override fun areAllItemsEnabled() = false

        override fun isEnabled(position: Int) = goesSomewhere(entries[shown[position]])

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView ?: LayoutInflater.from(context).inflate(R.layout.row_contents, parent, false)
            val entry = shown[position]
            val e = entries[entry]
            val title = row.findViewById<TextView>(R.id.contents_title)
            val page = row.findViewById<TextView>(R.id.contents_page)
            val chevron = row.findViewById<TextView>(R.id.contents_drill)
            // One level at a time needs no indent: the level is the screen
            val depth = if (flat) e.depth.coerceAtMost(DEEPEST_SHOWN) else 0
            val start = ((EDGE_DP + STEP_DP * depth) * density).toInt()
            row.setPaddingRelative(start, row.paddingTop, row.paddingEnd, row.paddingBottom)

            title.text = e.title
            // As the book's own list read them (#54): its way, and from that the side it is set
            // in from and the side its page is on, and its language, which picks the letters
            // a script shared by several languages is drawn in
            val rtl = e.dir == "rtl" ||
                (e.dir == "auto" && TextDirectionHeuristicsCompat.FIRSTSTRONG_LTR.isRtl(e.title, 0, e.title.length))
            row.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            title.textDirection = when (e.dir) {
                "rtl" -> View.TEXT_DIRECTION_RTL
                "ltr" -> View.TEXT_DIRECTION_LTR
                else -> View.TEXT_DIRECTION_FIRST_STRONG
            }
            title.textLocale = if (e.lang.isEmpty()) Locale.getDefault() else Locale.forLanguageTag(e.lang)
            val isHere = entry == here
            title.typeface = if (isHere) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            title.setTextColor(if (isHere) accent else if (goesSomewhere(e)) plain else quiet)
            ViewCompat.setStateDescription(row, if (isHere) context.getString(R.string.contents_here) else null)

            // A book's place is a chapter's number in its reading order, which nobody reads by
            if (goesSomewhere(e) && !byChapter) {
                page.text = context.getString(R.string.contents_page, e.place)
                page.contentDescription = context.getString(R.string.contents_page_spoken, e.place)
                page.visibility = View.VISIBLE
            } else {
                page.visibility = View.GONE
            }
            if (drill != null &&
                (PdfFeatures.outlineHasChildren(entries, entry) || entry in foldable)
            ) {
                chevron.visibility = View.VISIBLE
                chevron.text = if (entry in foldable && entry !in folded) "▾" else "›"
                chevron.contentDescription =
                    context.getString(R.string.contents_open_level, e.title)
                chevron.setOnClickListener { drill(entry) }
            } else {
                chevron.visibility = View.GONE
                chevron.setOnClickListener(null)
            }
            return row
        }

        // A place past the document's end is the list's mistake, and listed as nowhere
        private fun goesSomewhere(e: ContentsEntry) = e.place in 1..last
    }
}
