package io.github.sudiptokumar.reader

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.ContextCompat

/**
 * The default system icon for a file type, as Android itself would show it:
 * the icon of the app a VIEW intent for that type would open, Reader aside.
 * A type no other app claims, or one Android has no name for, gets a clean
 * generic document icon. Never a letter tile.
 *
 * Icons are cached by type for the process: installing a new handler mid
 * session shows after the next launch, which is a fair trade for not asking
 * the package manager on every row of a scrolling list.
 */
internal object FileIcons {

    /** Type to icon, with null kept: an unclaimed type must not re-query per row. */
    private val cache = mutableMapOf<String, Drawable?>()

    private val MIME_SHAPE = Regex("[a-z0-9!#$&^_.+-]+/[a-z0-9!#$&^_.+-]+")

    /** The type to ask Android about: the provider's, unless it says nothing useful. */
    fun mimeFor(name: String, mime: String?): String? {
        val given = mime?.lowercase()?.substringBefore(';')?.trim()
        if (!given.isNullOrEmpty() && given != "application/octet-stream" &&
            MIME_SHAPE.matches(given)
        ) {
            return given
        }
        return when (val ext = name.substringAfterLast('.', "").lowercase()) {
            // Named here rather than left to MimeTypeMap, whose table has
            // differed between Android versions for exactly this type.
            "md", "markdown" -> "text/markdown"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        }
    }

    fun iconFor(context: Context, name: String, mime: String?): Drawable {
        val type = mimeFor(name, mime)
        val found = type?.let {
            if (cache.containsKey(it)) cache[it] else resolve(context, it).also { icon -> cache[it] = icon }
        }
        // A fresh instance per row: a cached drawable shared between ImageViews
        // carries its bounds and state with it.
        return found?.constantState?.newDrawable()?.mutate()
            ?: ContextCompat.getDrawable(context, R.drawable.ic_file_generic)!!
    }

    private fun resolve(context: Context, mime: String): Drawable? = runCatching {
        val intent = Intent(Intent.ACTION_VIEW)
            .addCategory(Intent.CATEGORY_DEFAULT)
            .setDataAndType(Uri.parse("content://reader.file/file"), mime)
        context.packageManager
            .queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .firstOrNull { it.activityInfo.packageName != context.packageName }
            ?.loadIcon(context.packageManager)
    }.getOrNull()
}
