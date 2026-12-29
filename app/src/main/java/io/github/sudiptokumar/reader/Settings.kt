package io.github.sudiptokumar.reader

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import androidx.core.os.LocaleListCompat

/**
 * The reader's own preferences, as opposed to [Recents], which is a record of what
 * they opened.
 *
 * Gander has never had a settings screen and does not want one; settings here persist
 * across opens because reading preferences and view modes are not things you want to
 * re-select each time.
 *
 * Not backed up: `allowBackup="false"` in the manifest covers this file along with the
 * recents list, for the reason given there.
 */
object Settings {

    private const val PREFS = "viewer"
    private const val KEY_NIGHT = "night"
    private const val KEY_SORT_ORDER = "folder_sort_order"

    // Named for books, which had it first; renaming it would lose the size already chosen
    private const val KEY_TEXT_SIZE = "book_text_size"
    private const val KEY_DELETE_FOR_GOOD = "delete_for_good"
    private const val KEY_THEME = "theme_mode"
    private const val KEY_PDF_ONE_PAGE = "pdf_one_page"
    private const val KEY_PDF_ROTATION = "pdf_rotation"
    private const val KEY_LANGUAGE = "language"

    /**
     * The sizes the text of a book, a text file or a Markdown file can be set to, as a
     * percentage of the size it opens at. Nine steps, each about a seventh larger than the one
     * before, from a little under the file's own size to two and a half times it. Past that a
     * phone holds three words to a line, and pinching is the better tool.
     */
    val TEXT_SIZES = intArrayOf(80, 90, 100, 115, 130, 150, 175, 200, 250)

    enum class SortOrder(val labelRes: Int) {
        NAME_AZ(R.string.sort_name_az),
        NAME_ZA(R.string.sort_name_za),

        /** By extension, then by name, so a folder's files of one format sit together. Issue #77. */
        TYPE(R.string.sort_type),
        NEWEST(R.string.sort_newest),
        OLDEST(R.string.sort_oldest),
        LARGEST(R.string.sort_largest),
        SMALLEST(R.string.sort_smallest)
    }

    /** Whether PDF pages are drawn turned over. See issue #19 and `pdf.html`. */
    fun night(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_NIGHT, false)

    fun setNight(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit { putBoolean(KEY_NIGHT, on) }
    }

    /**
     * Whether a PDF shows one page at a time, turned by a horizontal drag, rather than
     * the continuous column. Global, as night mode is: it is how the reader reads, and
     * the next document opens the way the last was left. The page itself is still kept
     * per document by [Positions].
     */
    fun pdfOnePage(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_PDF_ONE_PAGE, false)

    fun setPdfOnePage(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit { putBoolean(KEY_PDF_ONE_PAGE, on) }
    }

    /**
     * The quarter turns a PDF is rotated by, 0, 90, 180 or 270, on top of each page's
     * own rotation. Kept with the one-page choice, for the same reason: a sideways
     * scan is usually a run of them from one source, and the menu turns it back.
     */
    fun pdfRotation(context: Context): Int =
        PdfFeatures.normaliseRotation(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_PDF_ROTATION, 0)
        )

    fun setPdfRotation(context: Context, degrees: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit { putInt(KEY_PDF_ROTATION, PdfFeatures.normaliseRotation(degrees)) }
    }

    /**
     * The reader's text size, one of [TEXT_SIZES]. The same for every book, text file and
     * Markdown file, since it suits the reader's eyes and not the file.
     */
    fun textSize(context: Context): Int {
        val kept = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_TEXT_SIZE, 100)
        return if (kept in TEXT_SIZES) kept else 100
    }

    fun setTextSize(context: Context, percent: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit { putInt(KEY_TEXT_SIZE, percent) }
    }

    /**
     * Whether Delete in an added folder asks Android to delete for good rather than move the
     * files to its bin, which keeps them 30 days and which only some gallery apps can empty.
     * Asked for on issue #75. Off unless turned on.
     */
    fun deleteForGood(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DELETE_FOR_GOOD, false)

    fun setDeleteForGood(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit { putBoolean(KEY_DELETE_FOR_GOOD, on) }
    }

    /** App theme: -1 follow system, 1 light, 2 dark. */
    fun themeMode(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_THEME, -1)

    fun setThemeMode(context: Context, mode: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit { putInt(KEY_THEME, mode) }
    }

    /**
     * The app language the reader chose: "" for the phone's own, else "en" or
     * "bn" (values-bn carries the main screens in Bangla, the rest falls back
     * to English). Applied through AppCompat's per-app locales, which Android
     * 13 and later also shows in the phone's own settings for Reader.
     */
    fun language(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LANGUAGE, "").orEmpty()
            .takeIf { it == "en" || it == "bn" } ?: ""

    fun setLanguage(context: Context, tag: String) {
        val chosen = tag.takeIf { it == "en" || it == "bn" } ?: ""
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit { putString(KEY_LANGUAGE, chosen) }
        applyLanguage(chosen)
    }

    /** Puts [tag] ("" for the phone's own) into effect, if it is not already. */
    fun applyLanguage(tag: String) {
        val wanted = if (tag.isEmpty()) {
            LocaleListCompat.getEmptyLocaleList()
        } else {
            LocaleListCompat.forLanguageTags(tag)
        }
        if (AppCompatDelegate.getApplicationLocales() != wanted) {
            AppCompatDelegate.setApplicationLocales(wanted)
        }
    }

    fun sortOrder(context: Context): SortOrder {
        val name = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SORT_ORDER, SortOrder.NAME_AZ.name)
        return runCatching { SortOrder.valueOf(name ?: SortOrder.NAME_AZ.name) }
            .getOrDefault(SortOrder.NAME_AZ)
    }

    /**
     * Shows or hides Reader in the app list. PackageManager is the only truth:
     * no preference copy is kept, so the switch can never disagree with what
     * Android actually shows. It reads the state back through [appIconShown].
     */
    fun setShowAppIcon(context: Context, show: Boolean) {
        context.packageManager.setComponentEnabledSetting(
            launcherAlias(context),
            launcherState(show),
            PackageManager.DONT_KILL_APP,
        )
    }

    /** What the app list actually shows now, for the switch to open on. */
    fun appIconShown(context: Context): Boolean =
        isShown(
            context.packageManager.getComponentEnabledSetting(launcherAlias(context)),
        )

    private fun launcherAlias(context: Context): ComponentName =
        ComponentName(context, LAUNCHER_ALIAS)

    fun setSortOrder(context: Context, order: SortOrder) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit { putString(KEY_SORT_ORDER, order.name) }
    }

    /** The manifest alias that carries the LAUNCHER entry, and nothing else. */
    const val LAUNCHER_ALIAS = "io.github.sudiptokumar.reader.LauncherAlias"

    /** The component state a Show app icon choice asks Android for. */
    fun launcherState(show: Boolean): Int =
        if (show) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }

    /**
     * Whether a component state leaves the icon in the app list. The default
     * state is the manifest one, enabled, so a fresh install shows the icon.
     */
    fun isShown(state: Int): Boolean =
        state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED &&
            state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER &&
            state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED
}
