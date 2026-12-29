package io.github.sudiptokumar.reader

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.edit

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
    private const val KEY_SHOW_APP_ICON = "show_app_icon"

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

    fun sortOrder(context: Context): SortOrder {
        val name = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SORT_ORDER, SortOrder.NAME_AZ.name)
        return runCatching { SortOrder.valueOf(name ?: SortOrder.NAME_AZ.name) }
            .getOrDefault(SortOrder.NAME_AZ)
    }

    /**
     * Whether Reader shows in the app list. On unless turned off in Settings.
     * The stored choice and the alias state are kept in step by [setShowAppIcon];
     * the alias state alone is the truth Android acts on, so the switch reads
     * that back through [appIconShown] rather than trusting the preference.
     */
    fun showAppIcon(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SHOW_APP_ICON, true)

    fun setShowAppIcon(context: Context, show: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit { putBoolean(KEY_SHOW_APP_ICON, show) }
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
