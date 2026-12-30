package io.github.sudiptokumar.reader

/**
 * The wire between ViewerActivity and the viewer pages.
 *
 * One HTML5 message channel carries every word spoken in either direction, and
 * it is deliberately not addJavascriptInterface: that call reflects a Java
 * object into script running on an untrusted document and lets it call methods
 * on it. This passes strings, in the same direction the query parameters on the
 * URL already go. Nothing on either side is evaluated.
 *
 * That makes the parsing the whole of the security boundary, which is why it
 * lives in its own file with its own tests. A document that can reach this can
 * say anything, so everything it says is read as a small fixed shape or
 * dropped. There is no error path on purpose: an unreadable message is not
 * worth reporting to a page that may have sent it deliberately.
 *
 * Outbound, in [PortCommand], is one letter of verb then arbitrary payload.
 * Inbound is space separated and read here.
 */

/** What ViewerActivity sends. One letter, then the rest is payload. */
internal object PortCommand {
    /** Set the query. Arbitrary text, never parsed as anything but text. */
    fun query(q: String) = "q$q"

    fun next() = "n"

    fun prev() = "p"

    fun clear() = "c"

    /** Go to a page, one based. Bounds are checked again inside the page. */
    fun goToPage(n: Int) = "g$n"

    /**
     * Turn the pages over, or back. The channel is named for search because search is
     * what it was opened for, not because that is all it carries.
     */
    fun nightMode(on: Boolean) = if (on) "i1" else "i0"

    /**
     * How tall the title bar over a document is, in dp, which the page keeps clear at its
     * top. See [DocumentChrome].
     */
    fun barHeight(dp: String) = "t$dp"

    /**
     * How much of the title bar over a document has gone up out of sight, in dp: 0 while all of
     * it is on screen.
     */
    fun barGone(dp: String) = "b$dp"

    /**
     * How much of the foot of the screen the phone's navigation bar takes, in dp, which the page
     * keeps what it holds there clear of: 0 while its buttons are hidden. See [DocumentChrome].
     */
    fun footRoom(dp: String) = "f$dp"

    /**
     * Go to entry [n] of the contents list the page sent, counting from nought in its order. The
     * page checks the number against its list again. See [ContentsList].
     */
    fun contentsEntry(n: Int) = "e$n"

    /** Back, for a page that has said it has something to do first. See [PortMessage.Covered]. */
    fun closeOver() = "x"

    /**
     * The reader has taken the scroll thumb, or searched with the WebView's own find, either of
     * which moves the page from outside it, where the page would see no touch of its own. A place
     * reopened at stops being held then. See spot.js.
     */
    fun moved() = "u"

    /** One page at a time in a PDF, or the continuous column. */
    fun pdfOnePage(on: Boolean) = if (on) "m1" else "m0"

    /** Rotate a PDF's pages by [degrees] in all: 0, 90, 180 or 270. */
    fun pdfRotation(degrees: Int) = "r${PdfFeatures.normaliseRotation(degrees)}"

    /** Zoom a PDF to [percent] of its fitted width, which is 100%. */
    fun pdfZoom(percent: Int) = "z${PdfFeatures.clampZoom(percent)}"

    /** Send the PDF's document properties: see [PortMessage.Properties]. */
    fun pdfProperties() = "d"

    /** Clear the text selection in the page: the selection bar's close button. */
    fun clearSelection() = "k"

    /** Match case in find-in-page (read.me row 35), on or off. */
    fun matchCase(on: Boolean) = if (on) "A1" else "A0"
    /** Send the whole document's text, page by page: see [PortMessage.CopyAll]. */
    fun pdfCopyAll() = "a"

    /** Show or hide the text layer in red: PDF Viewer's debug toggle. */
    fun pdfTextLayer() = "y"
}

/** What a page sends back, once it has been read and found sound. */
internal sealed interface PortMessage {

    /**
     * Which page is under the middle of the screen. Tagged, because the search
     * message is three bare numbers and the two would otherwise be the same
     * shape.
     */
    data class Page(val n: Int, val of: Int) : PortMessage

    /**
     * The search counter. [at] counts from one and is zero when there is
     * nothing to be at, so the readout never says "1 of 0". [done] is false
     * while the index is still being built.
     */
    data class SearchCount(val at: Int, val total: Int, val done: Boolean) : PortMessage

    /** The PDF asked for a password, which Android's printing has no way to give it. */
    data object Locked : PortMessage

    /**
     * Where in a book the top of the screen is: the chapter by its number in the reading
     * order, from nought, and how many of its letters and pictures are [past]. Finer than
     * [Page], and what the book reopens at. See [Positions.Place].
     */
    data class Place(val chapter: Int, val past: Int) : PortMessage

    /**
     * The page has something for Back to do before it leaves the viewer, or no longer has: the
     * address of a link open over the document, or a place to go back to after a link inside the
     * book.
     */
    data class Covered(val on: Boolean) : PortMessage

    /**
     * Whether the chapter on screen is laid out afresh for the screen, and so takes the
     * reader's text size. A page of a fixed size does not: see [PageReadout.applyTextSize].
     */
    data class Reflows(val on: Boolean) : PortMessage

    /** The reader asked on the card for the PDF's simple view. See [ViewerActivity.askForSimpleView]. */
    data object SimpleView : PortMessage

    /**
     * The page put up its card saying the document could not be shown, in place of the
     * document, so the actions that work on a document have nothing left to work on. See
     * vwError in app.js.
     */
    data object Failed : PortMessage

    /**
     * The reader tapped Open in another app on that card, or on the note over a presentation
     * drawn as an outline.
     */
    data object OpenElsewhere : PortMessage

    /** The reader tapped Choose another file on that card, as Decks' error panel offers. */
    data object ChooseAnother : PortMessage

    /** The prose page drew a PowerPoint 97-2003 file as an outline, under a note that offers [OpenElsewhere]. */
    data object Outline : PortMessage

    /**
     * Whether a PDF's pages are pinched smaller than the screen's width, which the page draws
     * itself since the WebView zooms out no further. While they are, a double tap is the page's,
     * back to the fitted width: see [DoubleTapZoom.leftToPage].
     */
    data class Shrunk(val on: Boolean) : PortMessage

    /**
     * A document's contents list, a PDF's outline, a Word document's headings or a book's own list,
     * for the viewer to show: see [ContentsList]. The one message that carries the document's
     * words, as plain text that is only ever shown.
     */
    data class Contents(val entries: List<ContentsEntry>) : PortMessage

    /**
     * How large a PDF's pages are shown, as a percentage of the fitted width, which is
     * 100. For the zoom item's readout; the page measures it, since the WebView's zoom
     * is not visible from here.
     */
    data class Zoom(val percent: Int) : PortMessage

    /**
     * The WebView part of a zoom the page was asked for, as a factor in thousandths:
     * the page shrinks its column itself below the fitted width and asks here for the
     * magnification above it, which only the WebView can do. See pdfZoom in pdf.mjs.
     */
    data class ZoomBy(val permille: Int) : PortMessage

    /**
     * The text selected in a PDF, for the selection copy bar, or empty when the
     * selection has gone. [truncated] when it was longer than the message carries;
     * the system copy still takes the whole of it.
     */
    data class Selection(val text: String, val truncated: Boolean) : PortMessage

    /**
     * A PDF's document properties, key to value in the order sent, as pdf.js read them
     * from the file. Plain text, only ever shown. See parseProperties.
     */
    data class Properties(val fields: List<Pair<String, String>>) : PortMessage

    /**
     * The whole PDF's text for Copy all, pages separated by a blank line, as
     * PDF Viewer copies it. [truncated] when longer than the message carries.
     */
    data class CopyAll(val text: String, val truncated: Boolean) : PortMessage

    /** The reader cancelled the PDF password prompt: the viewer leaves. */
    data object PasswordCancelled : PortMessage

    /** Whether the PDF has an outline, said before its entries are resolved. */
    data class PdfOutline(val has: Boolean) : PortMessage

    /**
     * The reader tapped a link in a Markdown file to another Markdown file beside it,
     * as the relative path the file wrote, percent-encoded by md.js so it is one word
     * on the wire. The app checks it again before opening anything: see
     * ViewerActivity.openMdLink.
     */
    data class MdLink(val encodedPath: String) : PortMessage

    /** The Browser tab of an HTML file (row 32): open this file in a browser. */
    data object BrowserTab : PortMessage
}

/**
 * One line of a document's contents list. [depth] counts from nought at the top level. [place] is
 * where the entry goes, from one: a page of a PDF or a Word document, or a chapter of a book in
 * reading order. It is nought for an entry that goes nowhere, which is listed and cannot be tapped.
 * [dir] is which way the title reads, "auto", "ltr" or "rtl", and [lang] its language tag, empty
 * for none: a book's labels say both (#54).
 */
internal data class ContentsEntry(
    val depth: Int,
    val place: Int,
    val title: String,
    val dir: String = "auto",
    val lang: String = "",
)

private val CONTENTS_DIRS = setOf("auto", "ltr", "rtl")
private val CONTENTS_LANG = Regex("[A-Za-z0-9-]{1,35}")

/** The most entries, and the longest title, app.js sends. A message past either is dropped. */
internal const val CONTENTS_MOST = 5000
internal const val CONTENTS_TITLE_MOST = 300

/**
 * "contents", then a line for each entry of "<depth> <place> <dir> <lang> <title>", lang "-" for
 * none. A tap goes back to the
 * page as the entry's number in the list, which the page checks against the list it sent.
 */
private fun parseContents(data: String): PortMessage? {
    // Long enough for the most entries at their longest, each letter two chars at worst
    if (data.length > CONTENTS_MOST * (CONTENTS_TITLE_MOST * 2 + 16)) return null
    val lines = data.split('\n')
    if (lines.size - 1 > CONTENTS_MOST) return null
    val entries = ArrayList<ContentsEntry>(lines.size - 1)
    for (line in lines.subList(1, lines.size)) {
        val parts = line.split(' ', limit = 5)
        if (parts.size != 5) return null
        val depth = parts[0].toIntOrNull() ?: return null
        val place = parts[1].toIntOrNull() ?: return null
        val dir = parts[2].takeIf { it in CONTENTS_DIRS } ?: return null
        val lang = when {
            parts[3] == "-" -> ""
            CONTENTS_LANG.matches(parts[3]) -> parts[3]
            else -> return null
        }
        val title = parts[4]
        if (depth < 0 || place < 0 || title.isBlank()) return null
        if (title.codePointCount(0, title.length) > CONTENTS_TITLE_MOST) return null
        entries += ContentsEntry(depth, place, title, dir, lang)
    }
    // A list with nowhere in it to go is no list
    if (entries.none { it.place > 0 }) return null
    return PortMessage.Contents(entries)
}

/** The most selected text the copy bar carries, and the longest property value. */
internal const val SELECTION_MOST = 50_000
internal const val COPY_ALL_MOST = 10_000_000
internal const val PROPERTY_VALUE_MOST = 500
internal const val PROPERTIES_MOST = 24

private val PROPERTY_KEY = Regex("[A-Za-z][A-Za-z0-9]{0,39}")

/**
 * "sel <truncated>", then the selected text as it stands, newlines and all. The text is
 * the document's words and is only ever put on the clipboard or counted, never shown as
 * markup. Empty text after the header is the selection going away.
 */
private fun parseCopyAll(data: String): PortMessage? {
    val nl = data.indexOf('\n')
    if (nl < 0) return null
    val truncated = when (data.substring(0, nl)) {
        "copyall 0" -> false
        "copyall 1" -> true
        else -> return null
    }
    val text = data.substring(nl + 1)
    if (text.length > COPY_ALL_MOST) return null
    if (text.isEmpty() && truncated) return null
    return PortMessage.CopyAll(text, truncated)
}

private fun parseSelection(data: String): PortMessage? {
    val nl = data.indexOf('\n')
    if (nl < 0) return null
    val truncated = when (data.substring(0, nl)) {
        "sel 0" -> false
        "sel 1" -> true
        else -> return null
    }
    val text = data.substring(nl + 1)
    if (text.length > SELECTION_MOST) return null
    if (text.isEmpty() && truncated) return null
    return PortMessage.Selection(text, truncated)
}

/**
 * "props", then a line per field of "<key>\t<value>", the keys pdf.js names its
 * metadata with. A value with a tab or newline in it was flattened by the page before
 * sending, so a line that does not split in two is not one of ours.
 */
private fun parseProperties(data: String): PortMessage? {
    val lines = data.split('\n')
    if (lines.size - 1 > PROPERTIES_MOST) return null
    val fields = ArrayList<Pair<String, String>>(lines.size - 1)
    for (line in lines.subList(1, lines.size)) {
        val tab = line.indexOf('\t')
        if (tab <= 0) return null
        val key = line.substring(0, tab)
        val value = line.substring(tab + 1)
        if (!PROPERTY_KEY.matches(key)) return null
        if (value.isBlank() || value.length > PROPERTY_VALUE_MOST) return null
        if (fields.any { it.first == key }) return null
        fields += key to value
    }
    return PortMessage.Properties(fields)
}

/**
 * Reads one message off the port, or null for anything that is not one.
 *
 * Null covers a message of the wrong length, a field that is not an integer,
 * and a set of integers that could not describe a real document: a page before
 * the first or after the last, a place before a book's first chapter, or a
 * negative count. The caller drops those silently.
 */
internal fun parsePortMessage(data: String?): PortMessage? {
    // Whole messages, each one exact, so nothing a page says by accident reads as one
    when (data) {
        "locked" -> return PortMessage.Locked
        "cover 1" -> return PortMessage.Covered(true)
        "cover 0" -> return PortMessage.Covered(false)
        "reflow 1" -> return PortMessage.Reflows(true)
        "reflow 0" -> return PortMessage.Reflows(false)
        "simple" -> return PortMessage.SimpleView
        "failed" -> return PortMessage.Failed
        "elsewhere" -> return PortMessage.OpenElsewhere
        "choose" -> return PortMessage.ChooseAnother
        "outline" -> return PortMessage.Outline
        "browser" -> return PortMessage.BrowserTab
        "shrunk 1" -> return PortMessage.Shrunk(true)
        "shrunk 0" -> return PortMessage.Shrunk(false)
        "pwcancel" -> return PortMessage.PasswordCancelled
        "pdfoutline 1" -> return PortMessage.PdfOutline(true)
        "pdfoutline 0" -> return PortMessage.PdfOutline(false)
    }
    if (data != null && data.startsWith("contents\n")) return parseContents(data)
    if (data != null && data.startsWith("sel ")) return parseSelection(data)
    if (data != null && data.startsWith("copyall ")) return parseCopyAll(data)
    if (data != null && (data == "props" || data.startsWith("props\n"))) {
        return parseProperties(data)
    }
    if (data != null && data.startsWith("mdlink ")) {
        val path = data.substring(7)
        // One percent-encoded relative path, nothing else: no spaces, no controls,
        // and no longer than a path a file would write.
        if (path.isEmpty() || path.length > 2048 ||
            path.any { it <= ' ' || it == '\u007f' }
        ) return null
        return PortMessage.MdLink(path)
    }
    if (data != null && data.startsWith("zoom ")) {
        val percent = data.substring(5).toIntOrNull() ?: return null
        // A pinch can pass the presets either way; the readout still has to say so
        if (percent !in 10..2000) return null
        return PortMessage.Zoom(percent)
    }
    if (data != null && data.startsWith("zoomby ")) {
        val permille = data.substring(7).toIntOrNull() ?: return null
        // From a hundredth of the size to thirty times it: reaching 1000% on
        // the point scale from a fitted A4 page on a narrow phone is over
        // twenty times the fitted width, and nothing beyond that is asked.
        if (permille !in 10..30000) return null
        return PortMessage.ZoomBy(permille)
    }
    val said = data?.split(" ") ?: return null
    if (said.size != 3) return null

    if (said[0] == "at") {
        val chapter = said[1].toIntOrNull() ?: return null
        val past = said[2].toIntOrNull() ?: return null
        if (chapter < 0 || past < 0) return null
        return PortMessage.Place(chapter, past)
    }

    if (said[0] == "page") {
        val n = said[1].toIntOrNull() ?: return null
        val of = said[2].toIntOrNull() ?: return null
        if (n < 1 || of < 1 || n > of) return null
        return PortMessage.Page(n, of)
    }

    val at = said[0].toIntOrNull() ?: return null
    val total = said[1].toIntOrNull() ?: return null
    if (at < 0 || total < 0) return null
    return PortMessage.SearchCount(at, total, said[2] == "1")
}
