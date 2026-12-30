// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.sudiptokumar.reader

import android.content.Context
import androidx.core.content.edit
import java.security.MessageDigest

/**
 * read.me row 3: which folder files have been seen, so a folder can mark a
 * file N (new) or U (updated) with its age, and Mark all seen clears them.
 * One stamp per file, the modified time it was seen at, keyed by a hash of
 * its URI so no file name is kept. Opening a file marks it seen; listing a
 * folder does not, or the marks would clear themselves before being read.
 */
internal object NoteMarks {

    private const val PREFS = "note_marks"

    private fun key(uri: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(uri.toByteArray(Charsets.UTF_8))
        return "seen_" + digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    fun seenModified(context: Context, uri: String): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(key(uri), 0L)

    fun markSeen(context: Context, uri: String, modified: Long) {
        if (modified <= 0L) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit { putLong(key(uri), modified) }
    }

    fun markAllSeen(context: Context, files: List<Pair<String, Long>>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            files.forEach { (uri, modified) ->
                if (modified > 0L) putLong(key(uri), modified)
            }
        }
    }

    /** The mark for one folder file, "N", "U" or null, with age for the row. */
    fun markFor(context: Context, uri: String, modified: Long): String? =
        ReadMeParity.noteMark(modified, seenModified(context, uri))
}
