// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.sudiptokumar.reader

/**
 * Pure logic for the read.me parity rows, kept apart from the screens so it
 * can be unit tested: CRLF save safety (46), HTML close-tag and entities
 * (42), replace-one wrap (43), allow-editing same-file check (45), folder
 * new/updated marks (3), editor size tiers (47) and the update-age and
 * rating prompts (61). Behaviour follows read.me v1.0.7 (GPL-3.0-or-later,
 * Karn approved exact copy); the code here is written for Reader's screens.
 */
internal object ReadMeParity {

    // ---- row 46: CRLF ---------------------------------------------------

    /** The line ending a file mostly uses: "\r\n" when CRLF lines win, else "\n". */
    fun lineEndingOf(text: String): String {
        val crlf = text.split("\r\n").size - 1
        val lf = text.count { it == '\n' } - crlf
        return if (crlf > 0 && crlf >= lf) "\r\n" else "\n"
    }

    /** [text] with every line ending written as [ending], for saving. */
    fun withLineEnding(text: String, ending: String): String {
        val lf = text.replace("\r\n", "\n").replace('\r', '\n')
        return if (ending == "\r\n") lf.replace("\n", "\r\n") else lf
    }

    /** Pasted text folded to LF, so a CRLF paste never doubles endings. */
    fun foldPaste(text: String): String = text.replace("\r\n", "\n").replace('\r', '\n')

    // ---- row 42: HTML shortcuts ------------------------------------------

    private val VOID_TAGS = setOf(
        "area", "base", "br", "col", "embed", "hr", "img", "input", "link",
        "meta", "param", "source", "track", "wbr"
    )

    private val TAG = Regex("""<(/?)([A-Za-z][A-Za-z0-9-]*)((?:[^>"']|"[^"]*"|'[^']*')*?)(/?)>""")

    /**
     * The closing tag for the nearest still-open element before [caret], as
     * "</div>", or null when everything before the caret is closed. Comments
     * and void elements never wait for a close.
     */
    fun closeTagFor(text: String, caret: Int): String? {
        val before = text.substring(0, caret.coerceIn(0, text.length))
        val stack = mutableListOf<String>()
        var at = 0
        while (at < before.length) {
            val comment = before.indexOf("<!--", at)
            val tag = TAG.find(before, at)
            if (comment >= 0 && (tag == null || comment < tag.range.first)) {
                val end = before.indexOf("-->", comment + 4)
                at = if (end < 0) before.length else end + 3
                continue
            }
            if (tag == null) break
            val closing = tag.groupValues[1] == "/"
            val name = tag.groupValues[2].lowercase()
            val selfClosed = tag.groupValues[4] == "/"
            when {
                closing -> {
                    val index = stack.lastIndexOf(name)
                    if (index >= 0) {
                        while (stack.size > index) stack.removeAt(stack.lastIndex)
                    }
                }
                !selfClosed && name !in VOID_TAGS -> stack += name
            }
            at = tag.range.last + 1
        }
        return stack.lastOrNull()?.let { "</$it>" }
    }

    /** The HTML entities the shortcut bar inserts, label to text. */
    val ENTITIES = listOf(
        "&amp;" to "&amp;", "&lt;" to "&lt;", "&gt;" to "&gt;",
        "&quot;" to "&quot;", "&nbsp;" to "&nbsp;", "&copy;" to "&copy;"
    )

    /**
     * Where the caret lands after inserting [inserted] at [at]: inside the
     * first empty attribute ("href=\"\""), else after the opening tag, else
     * at the end of the insert.
     */
    fun caretInInsert(inserted: String, at: Int): Int {
        val emptyAttr = inserted.indexOf("\"\"")
        if (emptyAttr >= 0) return at + emptyAttr + 1
        val openEnd = inserted.indexOf('>')
        return if (openEnd >= 0 && inserted.startsWith("<")) at + openEnd + 1
        else at + inserted.length
    }

    // ---- row 43: replace one wraps ----------------------------------------

    /**
     * The match replace-one takes next: the one at or after [from], wrapping
     * past the last match back to the first, as read.me walks. -1 when none.
     */
    fun nextMatchIndex(matches: List<Int>, from: Int): Int {
        if (matches.isEmpty()) return -1
        val ahead = matches.indexOfFirst { it >= from }
        return if (ahead >= 0) ahead else 0
    }

    // ---- row 45: allow editing, same file ---------------------------------

    /**
     * Whether a re-picked file is the file already open: same display name,
     * and where both sizes are known the same size, and where both content
     * hashes are known the same hash. A name alone never proves it when a
     * size or hash says otherwise.
     */
    fun sameFile(
        openName: String, openSize: Long, openHash: Int?,
        pickedName: String, pickedSize: Long, pickedHash: Int?
    ): Boolean {
        if (!openName.equals(pickedName, ignoreCase = true)) return false
        if (openSize > 0 && pickedSize > 0 && openSize != pickedSize) return false
        if (openHash != null && pickedHash != null && openHash != pickedHash) return false
        return true
    }

    // ---- row 3: folder new/updated marks -----------------------------------

    /**
     * "N" for a file never seen in its folder, "U" for one changed since it
     * was seen, null for one seen as it stands. [seenModified] is the stamp
     * recorded when the folder was last marked seen, 0 for never.
     */
    fun noteMark(modified: Long, seenModified: Long): String? = when {
        modified <= 0L -> null
        seenModified == 0L -> "N"
        modified > seenModified -> "U"
        else -> null
    }

    /** Age words for a mark, short: "2h", "3d", "5w", "4mo", "1y". */
    fun ageWords(modified: Long, now: Long): String {
        val seconds = ((now - modified) / 1000).coerceAtLeast(0)
        return when {
            seconds < 3600 -> "${(seconds / 60).coerceAtLeast(1)}m"
            seconds < 86_400 -> "${seconds / 3600}h"
            seconds < 7 * 86_400 -> "${seconds / 86_400}d"
            seconds < 30 * 86_400 -> "${seconds / (7 * 86_400)}w"
            seconds < 365 * 86_400 -> "${seconds / (30 * 86_400)}mo"
            else -> "${seconds / (365 * 86_400)}y"
        }
    }

    // ---- row 47: editor size tiers ------------------------------------------

    /** read.me tiers: colour up to 2M chars, edit up to 10M, read-only past it. */
    const val COLOUR_MAX_CHARS = 2_000_000
    const val EDIT_MAX_CHARS = 10_000_000
    const val VIRTUAL_BREAK_CHARS = 2000

    fun colourAllowed(chars: Int): Boolean = chars <= COLOUR_MAX_CHARS
    fun editAllowed(chars: Int): Boolean = chars <= EDIT_MAX_CHARS

    /**
     * Long lines broken for display only, every [VIRTUAL_BREAK_CHARS] chars,
     * so one huge line cannot stall layout. The file text is untouched;
     * [unbreak] takes the breaks back out. Breaks are U+200B, which a file
     * may itself hold, so this is for a read-only view, never for saving.
     */
    fun virtualBreaks(text: String): String {
        if (text.lines().none { it.length > VIRTUAL_BREAK_CHARS }) return text
        return text.lines().joinToString("\n") { line ->
            if (line.length <= VIRTUAL_BREAK_CHARS) line
            else line.chunked(VIRTUAL_BREAK_CHARS).joinToString("\u200B")
        }
    }

    // ---- row 61: update age and rating ---------------------------------------

    /** An install older than two months earns the update-age note. */
    fun updateAgeDue(firstSeenMs: Long, nowMs: Long): Boolean =
        firstSeenMs > 0 && nowMs - firstSeenMs > 60L * 86_400_000L

    /** The rating prompt, once, after a week of use and never before. */
    fun ratingDue(firstSeenMs: Long, nowMs: Long, alreadyAsked: Boolean): Boolean =
        !alreadyAsked && firstSeenMs > 0 && nowMs - firstSeenMs > 7L * 86_400_000L
}
