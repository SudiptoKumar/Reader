package io.github.sudiptokumar.reader

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.webkit.MimeTypeMap
import androidx.core.content.ContextCompat

/**
 * The default system icon for a file type, as Android itself would show it:
 * the icon of the app a VIEW intent for that type would open, Reader aside.
 * A type no other app claims, or one Android has no name for, gets a clean
 * generic document icon. Never a letter tile.
 */
internal object FileIcons {

    private val cache = mutableMapOf<String, Drawable?>()

    /** The type to ask Android about: the provider's, unless it says nothing useful. */
    fun mimeFor(name: String, mime: String?): String? {
        val given = mime?.lowercase()?.substringBefore(';')?.trim()
        if (!given.isNullOrEmpty() && given != "application/octet-stream" && given != "*/*") {
            return given
        }
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    }

    fun iconFor(context: Context, name: String, mime: String?): Drawable {
        val type = mimeFor(name, mime)
        val found = type?.let { cache.getOrPut(it) { resolve(context, it) } }
        // A fresh instance per row: a cached drawable shared between ImageViews
        // carries its bounds and state with it.
        return found?.constantState?.newDrawable()?.mutate()
            ?: ContextCompat.getDrawable(context, R.drawable.ic_file_generic)!!
    }

    private fun resolve(context: Context, mime: String): Drawable? = runCatching {
        val intent = Intent(Intent.ACTION_VIEW)
            .addCategory(Intent.CATEGORY_DEFAULT)
            .setType(mime)
        context.packageManager
            .queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .firstOrNull { it.activityInfo.packageName != context.packageName }
            ?.loadIcon(context.packageManager)
    }.getOrNull()
}
