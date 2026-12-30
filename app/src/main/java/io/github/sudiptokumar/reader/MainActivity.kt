package io.github.sudiptokumar.reader

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    /**
     * What one pass over a location produced: the rows to draw, and whether this is a
     * first run and so wants the welcome block in place of the list.
     *
     * The flag is carried rather than inferred from an empty list. "This folder is empty"
     * and "nothing has ever been opened" both produce no rows and only the second one
     * replaces the screen.
     */
    private data class Screen(val rows: List<Row>, val welcome: Boolean = false) {
        /** Whether any row is a photo that can be picked to delete. */
        val canPick get() = rows.any { it is Row.Item && it.pickKey != null }
    }

    private data class Crumb(val treeUri: Uri, val docId: String, val label: String)

    private val stack = ArrayDeque<Crumb>()
    private val activeFilters = mutableSetOf<String>()

    /**
     * What the folder's search holds, issue #80, and null while its bar is closed. It narrows the
     * folder on screen only: going into another folder closes it, since what was typed was a
     * name in this one.
     */
    private var query: String? = null
    private val adapter = RowAdapter()
    private lateinit var toolbar: MaterialToolbar
    private lateinit var lockup: View
    private lateinit var homeHeader: View
    private lateinit var homeTools: View
    private lateinit var progress: LinearProgressIndicator
    private lateinit var list: RecyclerView
    private lateinit var welcome: View
    private lateinit var fab: ExtendedFloatingActionButton
    private lateinit var searchBar: View
    private lateinit var searchInput: EditText
    private lateinit var searchClose: View

    /**
     * The row, or every recent file, taken off the screen whose removal waits for its Undo bar to go, issue #39.
     *
     * Nothing is given back until then, because a released grant has no inverse: Android
     * takes a grant only from the picker, so an Undo made after it would have nothing to
     * restore. The row is only hidden meanwhile. The removal goes through when the bar
     * does, when another removal takes its place, or when this screen stops, since a bar
     * that has gone can no longer be answered.
     */
    private var pending: Pending? = null
    private var undoBar: Snackbar? = null

    /** The rows' URIs, which are what hides them, and what removing them does. */
    private class Pending(val uris: Set<String>, val commit: () -> Unit)

    /**
     * The photos, videos and audio picked to delete together in the folder on screen, by address,
     * and null while a tap on a row opens it. Picking starts by holding one's row, or from Select
     * files in the menu, and then a tap picks one or lets it go. Android's one prompt covers them
     * all, where deleting in the viewer brings it up for each photo. Issue #75.
     */
    private var picked: MutableSet<String>? = null

    /** The folder whose rows were last found to hold photos that can be picked, which is where Select photos is offered. */
    private var pickableIn: Crumb? = null

    /** Android's prompt to move photos to its trash. See PhotoTrash.kt. */
    private val bin = TrashPrompt(this, object : TrashPrompt.Worker {
        override fun <T> offMain(then: (T) -> Unit, ask: (Context) -> T) {
            val app = applicationContext
            loader.execute {
                val answer = ask(app)
                main.post { if (!isDestroyed) then(answer) }
            }
        }
    }, ::trashed) { busy -> progress.visibility = if (busy) View.VISIBLE else View.GONE }

    /**
     * Where the rows are built.
     *
     * Reading a granted folder is a query to another app's DocumentsProvider, and so is
     * asking a tree for its display name. Either can be slow enough to freeze the screen: a
     * folder of a few thousand files, or a provider on an SD card or a cloud account.
     *
     * Single threaded on purpose: one folder is being looked at at a time, and it keeps
     * treeLabels below confined to one thread without a lock.
     */
    @androidx.annotation.VisibleForTesting
    internal var loader: java.util.concurrent.ExecutorService =
        Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** The update check's fetch, swapped by tests so no test touches the network. */
    internal var updateFetcher: () -> ReleaseInfo = { UpdateCheck.fetchLatest() }

    /**
     * Bumped by every render. A load that finishes after another has been asked for is
     * dropped rather than drawn, since only the last describes where the reader is.
     */
    private var renderToken = 0

    /**
     * Whether a render that was to read the folder afresh was overtaken before it drew. The next
     * one reads it instead, or a letter typed straight after returning from a document would
     * narrow the listing from before it.
     */
    private var readOwed = false

    /**
     * Display names for granted trees, which cost a query each and never change while
     * the grant lasts. Read and written only on [loader], so it needs no synchronising.
     */
    private val treeLabels = mutableMapOf<String, String>()

    /**
     * The folder last read and what was in it, so that each letter typed in a search narrows the
     * rows without asking the provider for the whole folder again. Only [render] with `reread`
     * false uses it; every other render reads the folder afresh. Confined to [loader], like
     * [treeLabels].
     */
    private var listed: Pair<Crumb, List<ChildDoc>>? = null

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            // Out of picking photos first, which leaves the reader in the folder, then out of
            // a search, which leaves the whole folder
            if (picked != null) return stopPicking()
            if (query != null) {
                closeSearch()
                return render(reread = false)
            }
            if (stack.isEmpty()) {
                // Confirm before exit (row 60): first Back asks, second leaves.
                val now = System.currentTimeMillis()
                if (Settings.confirmExit(this@MainActivity) && now - lastBackAt > 2000) {
                    lastBackAt = now
                    Toast.makeText(
                        this@MainActivity, R.string.confirm_exit_hint, Toast.LENGTH_SHORT
                    ).show()
                    return
                }
                finish()
                return
            }
            stack.removeLast()
            if (stack.isEmpty()) {
                activeFilters.clear()
            }
            render()
        }
    }

    private val openDocument =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) openInViewer(uri)
        }

    private var newFileName = "untitled.md"
    private val createFile =
        registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
            if (uri != null) {
                runCatching {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                }
                startActivity(EditorActivity.intent(this, uri, newFileName))
            }
        }

    private val saveDraftCopy =
        registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
            val draft = pendingOrphanDraft
            pendingOrphanDraft = null
            if (uri != null && draft != null) {
                val (key, text) = draft
                Thread {
                    runCatching {
                        contentResolver.openOutputStream(uri, "wt")?.use {
                            it.write(text.toByteArray(Charsets.UTF_8))
                        }
                    }
                }.start()
                getSharedPreferences("editor", MODE_PRIVATE).edit()
                    .remove(key).remove(key + "_meta").apply()
            }
        }
    private var pendingOrphanDraft: Pair<String, String>? = null
    private var lastBackAt = 0L
    private var promptsShown = false

    private val openTree =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                runCatching {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                }.recoverCatching {
                    contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                render()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        if (Settings.amoledActive(
                this,
                resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                    Configuration.UI_MODE_NIGHT_YES
            )
        ) {
            window.decorView.setBackgroundColor(android.graphics.Color.BLACK)
            findViewById<View>(R.id.root).setBackgroundColor(android.graphics.Color.BLACK)
        }
        padForSystemBars(findViewById(R.id.root))

        toolbar = findViewById(R.id.toolbar)
        lockup = findViewById(R.id.lockup)
        homeHeader = findViewById(R.id.homeHeader)
        homeTools = findViewById(R.id.homeTools)
        findViewById<View>(R.id.themeButton).setOnClickListener {
            val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            val dark = night != Configuration.UI_MODE_NIGHT_YES
            Settings.setThemeMode(this, if (dark) 2 else 1)
            AppCompatDelegate.setDefaultNightMode(
                if (dark) AppCompatDelegate.MODE_NIGHT_YES
                else AppCompatDelegate.MODE_NIGHT_NO
            )
        }
        findViewById<View>(R.id.settingsButton).setOnClickListener { showAbout() }
        toolbar.setNavigationOnClickListener { backCallback.handleOnBackPressed() }
        // render() rewrites the title and navigation icon on every resume and on
        // every folder change, but never touches the menu, so inflating once here
        // survives all of it.
        toolbar.inflateMenu(R.menu.main_menu)
        // Set once, like the inflate: the installer cannot change while this process
        // lives, because any reinstall or update kills the process first. The item reads
        // Switch to Google Play unless Play installed this copy, so only Play's own copy
        // is asked to rate.
        if (installedFromPlay()) toolbar.menu.findItem(R.id.action_play).setTitle(R.string.rate_app)
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_search -> { openSearch(); true }
                R.id.action_sort -> { showSortDialog(); true }
                R.id.action_filter -> { showFilterDialog(); true }
                R.id.action_select -> { pick(emptySet()); true }
                R.id.action_delete -> { askToTrash(); true }
                R.id.action_delete_for_good -> {
                    Settings.setDeleteForGood(this, !Settings.deleteForGood(this))
                    drawBar()
                    true
                }
                R.id.action_play -> { openPlayListing(); true }
                R.id.action_share_app -> { shareReader(); true }
                R.id.action_about -> { showAbout(); true }
                R.id.action_new_file -> { askNewFile(); true }
                R.id.action_mark_all_seen -> { markAllSeenHere(); true }
                else -> false
            }
        }
        progress = findViewById(R.id.loadProgress)
        list = findViewById(R.id.list)
        list.layoutManager = rowGrid(this, adapter)
        list.adapter = adapter
        adapter.onPick = { key, held ->
            val picking = picked
            if (picking == null) {
                if (held) pick(setOf(key))
            } else {
                if (!picking.remove(key)) picking += key
                adapter.pick(picking)
                drawBar()
            }
        }
        ItemTouchHelper(SwipeToRemove(this, adapter)).attachToRecyclerView(list)

        // Built once here rather than on every render: the nine kinds Gander opens do not
        // change while it is running, and the block itself is shown or hidden, not rebuilt.
        welcome = findViewById(R.id.welcome)
        fillFormatGrid(findViewById(R.id.formatGrid))

        // The FAB and the header bar are the same action; the welcome block's outlined
        // button is what the "+ Add a folder" row does once there is a list to put it in.
        fab = findViewById(R.id.openFab)
        val openFile = View.OnClickListener { openDocument.launch(arrayOf("*/*")) }
        fab.setOnClickListener(openFile)
        findViewById<View>(R.id.chooseFileBar).setOnClickListener(openFile)
        findViewById<View>(R.id.addFolderButton).setOnClickListener { openTree.launch(null) }

        setUpSearch()
        restoreStack(savedInstanceState)
        restoreFilters(savedInstanceState)
        savedInstanceState?.getString(STATE_QUERY)?.let { saved ->
            query = saved
            searchInput.setText(saved)
        }
        picked = savedInstanceState?.getStringArrayList(STATE_PICKED)?.let(::LinkedHashSet)
        adapter.pick(picked)
        bin.restore(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, backCallback)
        // Only a fresh start honours the viewer's Settings request. On recreation
        // (rotation, theme or font change) Android hands back the original intent,
        // so without the savedInstanceState guard the dialog would resurrect after
        // the reader had already closed it.
        if (savedInstanceState == null) {
            openSettingsIfAsked(intent)
        } else {
            intent.removeExtra(EXTRA_OPEN_SETTINGS)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openSettingsIfAsked(intent)
    }

    /** Shows Settings once for a viewer request, then consumes the extra. */
    private fun openSettingsIfAsked(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)) return
        intent.removeExtra(EXTRA_OPEN_SETTINGS)
        showAbout()
    }

    /**
     * Keeps the reader where they were browsing across a configuration change.
     *
     * This activity is recreated on a rotation, a font size change, a theme change and a
     * multi-window resize, and [stack] is an ordinary field that would be lost with it, which
     * would drop the reader back to the root.
     *
     * Three parallel lists rather than a Parcelable Crumb: a crumb is a URI and two
     * strings, and this needs no new type, no @Parcelize plugin, and none of the
     * getParcelableArrayList deprecation dance.
     *
     * The rows are not saved with it. They come from a provider that may have changed
     * while the activity was gone, so onResume re-reads the folder rather than restoring
     * a stale listing of it.
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(STATE_TREE_URIS, ArrayList(stack.map { it.treeUri.toString() }))
        outState.putStringArrayList(STATE_DOC_IDS, ArrayList(stack.map { it.docId }))
        outState.putStringArrayList(STATE_LABELS, ArrayList(stack.map { it.label }))
        outState.putStringArrayList(STATE_ACTIVE_FILTERS, ArrayList(activeFilters))
        query?.let { outState.putString(STATE_QUERY, it) }
        picked?.let { outState.putStringArrayList(STATE_PICKED, ArrayList(it)) }
        bin.save(outState)
    }

    private fun restoreFilters(state: Bundle?) {
        val saved = state?.getStringArrayList(STATE_ACTIVE_FILTERS) ?: return
        activeFilters.clear()
        activeFilters.addAll(saved)
    }

    private fun restoreStack(state: Bundle?) {
        val uris = state?.getStringArrayList(STATE_TREE_URIS) ?: return
        val docIds = state.getStringArrayList(STATE_DOC_IDS) ?: return
        val labels = state.getStringArrayList(STATE_LABELS) ?: return
        uris.indices.forEach { i ->
            stack.addLast(Crumb(uris[i].toUri(), docIds[i], labels[i]))
        }
    }

    override fun onResume() {
        super.onResume()
        render()
        showStartPrompts()
    }

    /**
     * Takes any tap highlight off before this screen leaves.
     *
     * A tap that opens a document starts a ripple, and the viewer covers this screen while it
     * is still fading. A back swipe then shows this screen as it was last drawn on the way out,
     * so the row that was tapped came back lit for a moment. The back arrow never showed it,
     * because it waits for this screen to draw again first.
     *
     * Here rather than on the way back in: clearing it in onStart was tried on a phone and
     * changed nothing, because the swipe shows frames drawn before onStart runs. Both lines are
     * needed. Unpressing starts the ripple's fade, and the fade is what would be drawn; the jump
     * ends it on the spot.
     *
     * The cost is that a tap which leaves the screen shows its highlight for a frame or two
     * rather than through the transition. The next screen sliding in is feedback enough.
     */
    override fun onPause() {
        super.onPause()
        window.decorView.isPressed = false
        window.decorView.jumpDrawablesToCurrentState()
    }

    /** A removal waiting on its Undo bar goes through, since nobody is here to answer it. */
    override fun onStop() {
        super.onStop()
        finishRemoving()
        undoBar?.dismiss()
    }

    private fun openInViewer(uri: Uri, folder: String? = null) {
        // By the viewer's internal name, which is what lets it trust the URI and file it
        // in Recents. See ViewerActivity.INTERNAL_VIEWER.
        startActivity(
            Intent()
                .setClassName(this, ViewerActivity.INTERNAL_VIEWER)
                .setData(uri)
                .putExtra(ViewerActivity.EXTRA_FOLDER, folder)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    }

    /**
     * The app's Settings and About surface, behind the gear: the version, one
     * description line, the supported-formats icon grid, the Show app icon
     * switch, the licence line, and who made it. The Made by row opens the
     * author's page; no link text is shown.
     */
    /**
     * About's supported-formats grid: every tile is the real icon a file of
     * that type gets in a list (the PDF tile is the red Acrobat page), over a
     * short label. Four equal columns and a tile count that divides by four,
     * so no cell is empty; each label is one centred line inside its cell,
     * so nothing clips. TalkBack hears one sentence for the whole grid.
     */
    private fun fillAboutFormatGrid(grid: GridLayout) {
        SUPPORTED_FORMATS.forEach { format ->
            val tile = layoutInflater.inflate(R.layout.view_about_format_tile, grid, false)
            tile.findViewById<ImageView>(R.id.formatIcon)
                .setImageDrawable(FileIcons.iconFor(this, format.sample, null))
            tile.findViewById<TextView>(R.id.formatLabel).text = format.label
            tile.tag = format.label
            // Column weight only: a row weight stretches the six rows to fill
            // whatever height the dialog offers, opening huge gaps.
            tile.layoutParams = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)
            ).apply { width = 0 }
            grid.addView(tile)
        }
        grid.contentDescription = getString(R.string.what_it_opens)
        ViewCompat.setScreenReaderFocusable(grid, true)
    }

    private fun showAbout() {
        val view = layoutInflater.inflate(R.layout.dialog_about, null)

        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }
            .getOrNull().orEmpty()
        view.findViewById<TextView>(R.id.aboutVersion).text =
            getString(R.string.about_version, version)

        fillAboutFormatGrid(view.findViewById(R.id.aboutFormatGrid))

        val iconSwitch = view.findViewById<MaterialSwitch>(R.id.showAppIconSwitch)
        iconSwitch.isChecked = Settings.appIconShown(this)
        iconSwitch.setOnCheckedChangeListener { _, show ->
            Settings.setShowAppIcon(this, show)
        }

        val languageNames = listOf(
            "" to getString(R.string.language_system),
            "en" to getString(R.string.language_english),
            "bn" to getString(R.string.language_bangla),
            "de" to getString(R.string.language_german),
            "es" to getString(R.string.language_spanish),
            "fr" to getString(R.string.language_french),
            "hi" to getString(R.string.language_hindi),
            "it" to getString(R.string.language_italian),
            "uk" to getString(R.string.language_ukrainian),
            "zh-CN" to getString(R.string.language_chinese),
        )
        view.findViewById<TextView>(R.id.languageValue).text =
            languageNames.firstOrNull { it.first == Settings.language(this) }?.second
        view.findViewById<View>(R.id.languageRow).setOnClickListener {
            val current = languageNames.indexOfFirst { it.first == Settings.language(this) }
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.language)
                .setSingleChoiceItems(
                    languageNames.map { it.second }.toTypedArray(), current
                ) { dialog, which ->
                    dialog.dismiss()
                    // Recreates the screens in the chosen language
                    Settings.setLanguage(this, languageNames[which].first)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }

        wireUpdateCheck(view, version)
        addReadMeSettings(view)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.about_reader)
            .setView(view)
            .setPositiveButton(R.string.about_close, null)
            .show()
    }

    /**
     * Check for updates: tap-only GitHub Releases check. Download opens the
     * APK asset in the browser, so Android's installer asks before installing.
     */
    private fun wireUpdateCheck(view: View, currentVersion: String) {
        val status = view.findViewById<TextView>(R.id.updateStatus)
        val notes = view.findViewById<TextView>(R.id.updateNotes)
        val check = view.findViewById<View>(R.id.updateCheckButton)
        val download = view.findViewById<View>(R.id.updateDownloadButton)
        status.text = getString(R.string.update_disclosure, currentVersion)
        check.setOnClickListener {
            check.isEnabled = false
            download.visibility = View.GONE
            notes.visibility = View.GONE
            status.text = getString(R.string.update_checking)
            loader.execute {
                val result = runCatching { updateFetcher() }
                main.post {
                    check.isEnabled = true
                    result.onSuccess { release ->
                        if (UpdateCheck.isNewer(release.version, currentVersion)) {
                            status.text =
                                getString(R.string.update_available, release.version)
                            if (release.notes.isNotEmpty()) {
                                notes.text = release.notes
                                notes.visibility = View.VISIBLE
                            }
                            val target = release.apkUrl ?: release.pageUrl
                            download.visibility = View.VISIBLE
                            download.setOnClickListener { openUrl(target) }
                        } else {
                            status.text =
                                getString(R.string.update_current, currentVersion)
                        }
                    }.onFailure {
                        status.text = getString(R.string.update_failed)
                    }
                }
            }
        }
    }

    /** Row 4: create a Markdown or text file and edit it. */
    private fun askNewFile() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.new_file)
            .setItems(
                arrayOf(
                    getString(R.string.new_markdown_file),
                    getString(R.string.new_text_file)
                )
            ) { _, which ->
                newFileName = if (which == 0) "untitled.md" else "untitled.txt"
                createFile.launch(newFileName)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Row 3: every file in the folder on screen counts as seen as it stands. */
    private fun markAllSeenHere() {
        val here = stack.lastOrNull() ?: return
        loader.execute {
            val children = childrenOf(contentResolver, here.treeUri, here.docId).orEmpty()
            val files = children.filter { it.mime != MIME_DIR }.map { child ->
                DocumentsContract.buildDocumentUriUsingTree(here.treeUri, child.docId)
                    .toString() to child.modified
            }
            NoteMarks.markAllSeen(this, files)
            main.post { if (!isDestroyed) render() }
        }
    }

    /**
     * Rows 7 and 61, once per start: an orphan draft whose file is gone is
     * offered as a copy, an old install gets the update-age note, and after
     * a week the rating prompt shows once.
     */
    private fun showStartPrompts() {
        if (promptsShown) return
        promptsShown = true
        val prefs = getSharedPreferences("editor", MODE_PRIVATE)
        val orphan = prefs.all.entries.firstOrNull { (key, value) ->
            key.startsWith("draft_") && !key.endsWith("_meta") && value is String &&
                value.isNotBlank()
        }
        if (orphan != null) {
            val meta = prefs.getString(orphan.key + "_meta", null)
            val uriText = meta?.substringBefore("\n").orEmpty()
            val name = meta?.substringAfter("\n", "draft.txt") ?: "draft.txt"
            val reachable = uriText.isNotEmpty() && runCatching {
                contentResolver.openInputStream(uriText.toUri())?.use { true } ?: false
            }.getOrDefault(false)
            if (!reachable && uriText.isNotEmpty()) {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.draft_orphan_title)
                    .setMessage(getString(R.string.draft_orphan_message, name))
                    .setPositiveButton("Save copy") { _, _ ->
                        pendingOrphanDraft = orphan.key to (orphan.value as String)
                        saveDraftCopy.launch(name)
                    }
                    .setNegativeButton("Discard") { _, _ ->
                        prefs.edit().remove(orphan.key)
                            .remove(orphan.key + "_meta").apply()
                    }
                    .setNeutralButton(android.R.string.cancel, null)
                    .show()
                return
            }
        }
        val first = Settings.firstSeenMs(this)
        val now = System.currentTimeMillis()
        when {
            ReadMeParity.ratingDue(first, now, Settings.ratingAsked(this)) -> {
                Settings.setRatingAsked(this)
                MaterialAlertDialogBuilder(this)
                    .setMessage(R.string.rating_prompt)
                    .setPositiveButton(R.string.rate_app) { _, _ -> openPlayListing() }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            ReadMeParity.updateAgeDue(first, now) ->
                Toast.makeText(this, R.string.update_age_note, Toast.LENGTH_LONG).show()
        }
    }

    /** The read.me settings rows under About, then the Developer row. No licence rows, no shown URLs. */
    private fun addReadMeSettings(view: View) {
        val root = view.findViewById<android.widget.LinearLayout>(R.id.aboutRoot) ?: return
        fun addRow(line: View) = root.addView(line)
        val density = resources.displayMetrics.density
        fun row(label: String, value: String?, action: () -> Unit) {
            val line = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding((24 * density).toInt(), (12 * density).toInt(),
                    (24 * density).toInt(), (12 * density).toInt())
                isClickable = true
                setOnClickListener { action() }
                contentDescription = label
            }
            line.addView(TextView(this).apply {
                text = label
                textSize = 16f
            }, android.widget.LinearLayout.LayoutParams(0,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (value != null) line.addView(TextView(this).apply {
                text = value
                textSize = 14f
            })
            addRow(line)
        }
        fun switchRow(label: String, on: Boolean, set: (Boolean) -> Unit) {
            val line = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding((24 * density).toInt(), (8 * density).toInt(),
                    (24 * density).toInt(), (8 * density).toInt())
            }
            line.addView(TextView(this).apply {
                text = label
                textSize = 16f
            }, android.widget.LinearLayout.LayoutParams(0,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            line.addView(MaterialSwitch(this).apply {
                isChecked = on
                contentDescription = label
                setOnCheckedChangeListener { _, checked -> set(checked) }
            })
            addRow(line)
        }
        switchRow(getString(R.string.wrap_code_lines), Settings.wrapCodeLines(this)) {
            Settings.setWrapCodeLines(this, it)
        }
        switchRow(getString(R.string.code_line_numbers), Settings.codeLineNumbers(this)) {
            Settings.setCodeLineNumbers(this, it)
        }
        switchRow(getString(R.string.open_in_edit_mode), Settings.openInEditMode(this)) {
            Settings.setOpenInEditMode(this, it)
        }
        switchRow(getString(R.string.show_formatting_bar), Settings.showFormattingBar(this)) {
            Settings.setShowFormattingBar(this, it)
        }
        switchRow(getString(R.string.confirm_exit), Settings.confirmExit(this)) {
            Settings.setConfirmExit(this, it)
            render(reread = false)
        }
        switchRow(
            getString(R.string.folders_markdown_only),
            Settings.foldersMarkdownOnly(this)
        ) { Settings.setFoldersMarkdownOnly(this, it) }
        row(getString(R.string.edit_text_size), "${Settings.editTextSize(this)}%") {
            val sizes = Settings.TEXT_SIZES
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.edit_text_size)
                .setSingleChoiceItems(
                    sizes.map { "$it%" }.toTypedArray(),
                    sizes.indexOf(Settings.editTextSize(this))
                ) { dialog, which ->
                    Settings.setEditTextSize(this, sizes[which])
                    dialog.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        row(getString(R.string.font_set), Settings.fontSet(this)) {
            val sets = Settings.FONT_SETS
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.font_set)
                .setSingleChoiceItems(
                    arrayOf("Classic", "Book", "Modern"),
                    sets.indexOf(Settings.fontSet(this))
                ) { dialog, which ->
                    Settings.setFontSet(this, sets[which])
                    dialog.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        row("Theme", listOf("System", "Light", "Dark", "AMOLED")[
            listOf(-1, 1, 2, 3).indexOf(Settings.themeMode(this)).coerceAtLeast(0)
        ]) {
            val modes = listOf(-1, 1, 2, 3)
            MaterialAlertDialogBuilder(this)
                .setTitle("Theme")
                .setSingleChoiceItems(
                    arrayOf("System", "Light", "Dark", "AMOLED"),
                    modes.indexOf(Settings.themeMode(this))
                ) { dialog, which ->
                    Settings.setThemeMode(this, modes[which])
                    AppCompatDelegate.setDefaultNightMode(
                        when (modes[which]) {
                            1 -> AppCompatDelegate.MODE_NIGHT_NO
                            2, 3 -> AppCompatDelegate.MODE_NIGHT_YES
                            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                        }
                    )
                    dialog.dismiss()
                    recreate()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        row(getString(R.string.theme_at_night),
            Settings.themeAtNight(this).ifEmpty { "System" }) {
            val choices = listOf("", "dark", "amoled")
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.theme_at_night)
                .setSingleChoiceItems(
                    arrayOf("System", "Dark", "AMOLED"),
                    choices.indexOf(Settings.themeAtNight(this))
                ) { dialog, which ->
                    Settings.setThemeAtNight(this, choices[which])
                    dialog.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        // Developer: the GitHub mark and the author's name. Tapping opens
        // the author's GitHub page; no URL is shown.
        addRow(TextView(this).apply {
            text = getString(R.string.developer)
            textSize = 14f
            setPadding((24 * density).toInt(), (20 * density).toInt(),
                (24 * density).toInt(), (4 * density).toInt())
        })
        val developerRow = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding((24 * density).toInt(), (12 * density).toInt(),
                (24 * density).toInt(), (12 * density).toInt())
            isClickable = true
            contentDescription = getString(R.string.developer_github)
            setOnClickListener { openUrl("https://github.com/SudiptoKumar") }
        }
        developerRow.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.ic_github)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, android.widget.LinearLayout.LayoutParams(
            (24 * density).toInt(), (24 * density).toInt()))
        developerRow.addView(TextView(this).apply {
            text = getString(R.string.developer_name)
            textSize = 16f
            setPadding((14 * density).toInt(), 0, 0, 0)
        })
        addRow(developerRow)
    }

    /**
     * Hands a URL to whichever browser the user has. Gander never fetches
     * anything itself, and without the INTERNET permission it could not.
     */
    private fun openUrl(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
            .onFailure { Toast.makeText(this, R.string.no_browser, Toast.LENGTH_SHORT).show() }
    }

    /**
     * Whether Google Play is this install's installer of record, the only case where Rate
     * can go anywhere: Play takes ratings from nobody else, so a copy from GitHub or
     * F-Droid is offered Switch to Google Play in that place instead. Asking about our own
     * package needs no permission and no <queries> entry.
     */
    private fun installedFromPlay(): Boolean = runCatching {
        val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            packageManager.getInstallSourceInfo(packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            packageManager.getInstallerPackageName(packageName)
        }
        installer == PLAY_STORE
    }.getOrDefault(false)

    /**
     * Gander's listing, sent to the Play Store app by name so another store that also
     * answers market:// links cannot catch it, and to the browser if Play will not take it.
     */
    private fun openPlayListing() {
        val market = Intent(Intent.ACTION_VIEW, "market://details?id=$packageName".toUri())
            .setPackage(PLAY_STORE)
        runCatching { startActivity(market) }
            .onFailure { openUrl(getString(R.string.url_play_listing, packageName)) }
    }

    /**
     * A line and a link through the system share sheet, as the viewer shares a file.
     * Gander leaves itself out of the sheet: it accepts shared text, and opening its own
     * link as a document helps nobody.
     */
    private fun shareReader() {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.app_name))
            .putExtra(Intent.EXTRA_TEXT, getString(R.string.share_app_text, getString(R.string.url_site)))
        val chooser = Intent.createChooser(send, getString(R.string.share_app))
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(this, ViewerActivity::class.java)))
        runCatching { startActivity(chooser) }
    }

    /**
     * Redraws the screen for wherever the reader is now.
     *
     * The toolbar changes at once and the list follows, because the title is known here
     * and the rows are not: they come from a provider that may be slow. Nothing is
     * cleared in the meantime, so returning from a document leaves the old list on
     * screen until the new one is ready rather than blinking through empty.
     */
    private fun render(reread: Boolean = true, fromTop: Boolean = false) {
        val here = stack.lastOrNull()
        backCallback.isEnabled = here != null || Settings.confirmExit(this)
        drawBar()

        val token = ++renderToken
        // Delayed rather than shown at once. Most folders come back in a few
        // milliseconds, and a bar that appears and vanishes inside one frame reads as a
        // flicker rather than as progress.
        val announce = Runnable {
            if (token == renderToken && !isDestroyed) progress.visibility = View.VISIBLE
        }
        main.postDelayed(announce, RENDER_PROGRESS_DELAY_MS)
        // Read here, on the main thread, which is the only one that changes it
        val hidden = pending?.uris.orEmpty()
        val filters = activeFilters.toSet()
        val named = query.orEmpty()
        val read = reread || readOwed
        readOwed = read

        loader.execute {
            // Checked here as well as after, because loader is a single thread: without
            // this, tapping into a folder and straight back out makes the second read
            // wait for the whole of the first, which on the slow provider this exists
            // for is the wait it was meant to remove.
            if (token != renderToken) return@execute
            val screen = if (here == null) homeRows(hidden) else folderRows(here, filters, named, read)
            main.post {
                main.removeCallbacks(announce)
                if (token != renderToken || isDestroyed) return@post
                readOwed = false
                progress.visibility = View.GONE
                // Inside the token guard, so a slow load that finishes after the reader has
                // moved on cannot put the welcome block back over a folder they are in.
                welcome.visibility = if (screen.welcome) View.VISIBLE else View.GONE
                list.visibility = if (screen.welcome) View.GONE else View.VISIBLE
                adapter.submit(screen.rows)
                // A search narrows from the top of the list, where its first match is
                if (fromTop) list.scrollToPosition(0)
                pickableIn = here.takeIf { screen.canPick }
                // A photo picked and since gone from the folder is picked no longer, and with
                // no photo left to pick there is nothing to go on picking
                picked?.retainAll(adapter.pickable)
                if (pickableIn == null) picked = null
                adapter.pick(picked)
                // Open a file stands down while photos are picked, when a tap on it would leave them
                if (screen.welcome || picked != null || here == null) fab.hide() else fab.show()
                drawBar()
            }
        }
    }

    /**
     * The title bar for where the reader is: the wordmark at home, a folder's name inside one,
     * and while photos are picked, how many, with a cross that ends the picking and the bin
     * that deletes them.
     */
    private fun drawBar() {
        val here = stack.lastOrNull()
        val picking = picked
        // At the root the wordmark is the title, centred; inside a folder the title is the
        // folder's name, where Android puts it, beside the back arrow. A mark is an identity
        // and a folder name is a location, so these are two kinds of content sharing a slot
        // rather than one element that moves.
        toolbar.title = when {
            picking == null -> here?.label.orEmpty()
            picking.isEmpty() -> getString(selectWord())
            else -> resources.getQuantityString(R.plurals.photos_selected, picking.size, picking.size)
        }
        lockup.visibility = if (here == null) View.VISIBLE else View.GONE
        homeHeader.visibility = if (here == null) View.VISIBLE else View.GONE
        homeTools.visibility = if (here == null) View.VISIBLE else View.GONE
        toolbar.navigationIcon =
            if (here == null) null
            else androidx.appcompat.content.res.AppCompatResources.getDrawable(
                this, if (picking != null) R.drawable.ic_close else R.drawable.ic_back
            )
        toolbar.navigationContentDescription =
            getString(if (picking != null) R.string.stop_selecting else R.string.back)

        val inFolder = here != null
        // The search bar stays up while photos are picked, so the reader can see what narrowed
        // the rows, but it cannot be changed then: a picked photo the new name hid would either
        // be deleted unseen or quietly unpicked. Its close button keeps its room, so the box
        // doesn't stretch to the edge as picking starts.
        searchBar.visibility = if (inFolder && query != null) View.VISIBLE else View.GONE
        searchInput.isEnabled = picking == null
        searchClose.visibility = if (picking == null) View.VISIBLE else View.INVISIBLE
        toolbar.menu.findItem(R.id.action_search)?.isVisible = inFolder && picking == null && query == null
        toolbar.menu.findItem(R.id.action_sort)?.isVisible = inFolder && picking == null
        toolbar.menu.findItem(R.id.action_filter)?.isVisible = inFolder && picking == null
        toolbar.menu.findItem(R.id.action_select)?.apply {
            isVisible = inFolder && picking == null && pickableIn == here
            setTitle(selectWord())
        }
        toolbar.menu.findItem(R.id.action_delete_for_good)?.apply {
            isVisible = inFolder && pickableIn == here
            isChecked = Settings.deleteForGood(this@MainActivity)
        }
        toolbar.menu.findItem(R.id.action_delete)?.apply {
            isVisible = picking != null
            // It has nothing to ask about until a photo is picked
            isEnabled = !picking.isNullOrEmpty()
            showDelete(this@MainActivity)
        }
        // New file lives in a folder's overflow only: at home it was the one
        // visible overflow item, its 3-dot peeking out behind the gear button.
        toolbar.menu.findItem(R.id.action_new_file)?.isVisible = inFolder && picking == null
        toolbar.menu.findItem(R.id.action_mark_all_seen)?.isVisible =
            inFolder && picking == null
        toolbar.menu.findItem(R.id.action_play)?.isVisible = false
        toolbar.menu.findItem(R.id.action_share_app)?.isVisible = false
        toolbar.menu.findItem(R.id.action_about)?.isVisible = false

        val filterSummary = if (inFolder && activeFilters.isNotEmpty()) {
            SUPPORTED_FILTER_TYPES
                .map { it.badge }
                .filter { it in activeFilters }
                .joinToString(", ")
        } else {
            null
        }
        toolbar.subtitle = if (filterSummary != null) getString(R.string.filter_subtitle, filterSummary) else null
    }

    /** Select photos where only photos can be picked here, and Select files where videos or audio can too. */
    private fun selectWord(): Int =
        if (allPictures(adapter.pickable.map { it.toUri() })) R.string.select_photos else R.string.select_files

    /** Starts picking photos to delete together, with [start] picked. */
    private fun pick(start: Set<String>) {
        hideKeyboard()
        picked = LinkedHashSet(start)
        adapter.pick(picked)
        fab.hide()
        drawBar()
    }

    private fun stopPicking() {
        picked = null
        adapter.pick(null)
        fab.show()
        drawBar()
    }

    /** Asks Android to move the photos picked to its trash, which it does after a yes in its own prompt. */
    private fun askToTrash() {
        val photos = picked?.toList().orEmpty()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        bin.ask(photos.map { it.toUri() }) {
            // Left, or with other photos picked, while the prompt was got ready
            !isFinishing && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && picked?.toList() == photos
        }
    }

    /** After a yes in Android's prompt, the photos that left the folder leave the list, and the picking is over. */
    private fun trashed(gone: List<Uri>, stayed: List<Uri>, forGood: Boolean) {
        val word = trashWord(this, gone.size, stayed.size, allPictures(gone + stayed), forGood)
        Toast.makeText(this, word, Toast.LENGTH_SHORT).show()
        if (gone.isEmpty()) return
        picked = null
        adapter.pick(null)
        render()
    }

    /**
     * Asks before a row goes, and calls [kept] if the answer is no. Removing a recent file or a
     * folder gives back Gander's access to it, and Android has no inverse for that, so once the
     * Undo bar has gone the way back is the system picker. The row is swiped away over a bin,
     * so the question says the file or folder itself stays where it is.
     */
    private fun askToRemove(
        title: Int,
        message: String,
        kept: () -> Unit,
        yes: Int = R.string.remove,
        remove: () -> Unit
    ) {
        var removing = false
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(yes) { _, _ ->
                removing = true
                remove()
            }
            .setNegativeButton(android.R.string.cancel, null)
            // Cancel, Back and a tap outside alike
            .setOnDismissListener { if (!removing) kept() }
            .create()
        dialog.show()
        // Tinted after show(): getButton returns null until the dialog is laid
        // out. Both buttons are set rather than only the destructive one,
        // because Gander's own primary is a burnt red: an error-coloured Remove
        // beside an untouched Cancel measures dE 4.6 on the light palette, near
        // enough to the 2.3 a person can notice that it marks nothing and only
        // makes Cancel look dangerous too. Standing the dismissive button down
        // to a neutral is what leaves the red meaning one thing.
        listOf(
            AlertDialog.BUTTON_POSITIVE to
                androidx.appcompat.R.attr.colorError,
            AlertDialog.BUTTON_NEGATIVE to
                com.google.android.material.R.attr.colorOnSurfaceVariant
        ).forEach { (which, attr) ->
            dialog.getButton(which).let {
                it.setTextColor(MaterialColors.getColor(it, attr))
            }
        }
    }

    /**
     * Hides the rows for [uris] and offers Undo, doing [commit] only once the offer has gone.
     * See [pending].
     */
    private fun removeLater(uris: Set<String>, commit: () -> Unit) {
        // One at a time: the bar for this one takes the last one's place
        finishRemoving()
        val removal = Pending(uris, commit)
        pending = removal
        render()
        undoBar = Snackbar.make(list, R.string.removed, Snackbar.LENGTH_LONG)
            // Above the Open a file button rather than over it. The button is up while the bar
            // is, since a row being removed still counts in homeRows' first run test.
            .setAnchorView(fab)
            .setAction(R.string.undo) {
                if (pending === removal) {
                    pending = null
                    render()
                }
            }
            .addCallback(object : Snackbar.Callback() {
                override fun onDismissed(bar: Snackbar, event: Int) {
                    if (event != DISMISS_EVENT_ACTION && pending === removal) {
                        finishRemoving()
                        render()
                    }
                }
            })
            .also { it.show() }
    }

    /** The button that removes all of [entries], the recent files on screen, at once. Issue #108. */
    private fun clearRecents(entries: List<Recents.Entry>) =
        Row.Action(getString(R.string.clear_recents), getString(R.string.clear_recents_spoken)) {
            askToRemove(
                R.string.clear_recents_title,
                getString(R.string.clear_recents_message),
                kept = {},
                yes = R.string.clear_recents
            ) {
                val uris = entries.map { it.uri }.toSet()
                removeLater(uris) {
                    val gone = Recents.removeAll(this, uris)
                    // A folder's list still shows its files' thumbnails
                    gone.filter { Recents.folderOf(it.toUri()) == null }.forEach { Thumbs.evict(this, it) }
                }
            }
        }

    /** Carries out the removal waiting on an Undo bar, if one is. */
    private fun finishRemoving() {
        val removal = pending ?: return
        pending = null
        removal.commit()
    }

    /** The home screen, without the rows for [hidden], whose removal waits on its Undo bar. */
    private fun homeRows(hidden: Set<String>): Screen {
        val recents = Recents.all(this)
        // Labelled first, then sorted. sortedBy runs its selector on every comparison,
        // so naming the tree inside it cost a provider query per comparison rather than
        // one per folder.
        val roots = contentResolver.persistedUriPermissions
            .filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
            .map { it to treeLabel(it.uri) }
            .sortedBy { (_, label) -> label.lowercase() }

        // Nothing opened and nothing granted is a first run, and a first run gets the
        // welcome block in place of the list rather than two empty headings above three
        // paragraphs about what this is. Once either has happened the reader knows, and
        // the ordinary list comes back for good. A row waiting on its Undo bar still
        // counts, so undoing the last one never has to bring the list back.
        if (recents.isEmpty() && roots.isEmpty()) return Screen(emptyList(), welcome = true)
        // A folder waiting on its Undo bar takes its files' rows out with it. Its URI is the
        // tree's alone, where a file's goes on to name the file.
        val hiddenFolder = hidden.singleOrNull()?.toUri()?.takeIf { it.pathSegments.size == 2 }?.let(Recents::folderOf)
        val shownRecents = recents.filter {
            it.uri !in hidden && (hiddenFolder == null || Recents.folderOf(it.uri.toUri()) != hiddenFolder)
        }
        val shownRoots = roots.filter { (perm, _) -> perm.uri.toString() !in hidden }

        val rows = mutableListOf<Row>()
        rows += Row.Header(
            getString(R.string.recent_files),
            // One file is swiped away as quickly
            if (shownRecents.size > 1) clearRecents(shownRecents) else null
        )
        if (shownRecents.isEmpty()) {
            rows += Row.Hint(getString(R.string.no_recents_hint))
        } else {
            shownRecents.forEach { r ->
                val (badge, color) = badgeFor(r.name, null)
                val ext = r.name.substringAfterLast('.', "").lowercase()
                val uri = r.uri.toUri()
                val kind = FileKind.detect(ext, null)
                rows += Row.Item(
                    badge, color, r.name,
                    DateUtils.getRelativeTimeSpanString(r.time).toString(),
                    onClick = { openInViewer(uri) },
                    onRemove = { kept ->
                        // A folder's file stays open through the folder, so it loses nothing
                        val inFolder = Recents.folderOf(uri) != null
                        askToRemove(
                            R.string.remove_recent_title,
                            getString(
                                if (inFolder) R.string.remove_recent_in_folder_message else R.string.remove_recent_message,
                                r.name
                            ),
                            kept
                        ) {
                            removeLater(setOf(r.uri)) {
                                Recents.remove(this, r.uri)
                                // The folder's list still shows its thumbnail
                                if (!inFolder) Thumbs.evict(this, r.uri)
                            }
                        }
                    },
                    thumb = if (Thumbs.supported(kind, ext)) Row.Thumb(uri, kind) else null
                )
            }
        }
        rows += Row.Header(getString(R.string.folders))
        if (shownRoots.isEmpty()) rows += Row.Hint(getString(R.string.no_folders_hint))
        shownRoots.forEach { (perm, label) ->
            rows += Row.Item(
                FOLDER_BADGE, DIR_COLOR, label, null,
                onClick = {
                    enter(Crumb(perm.uri, DocumentsContract.getTreeDocumentId(perm.uri), label))
                },
                onRemove = { kept ->
                    askToRemove(
                        R.string.remove_folder_title,
                        getString(R.string.remove_folder_message, label),
                        kept
                    ) {
                        removeLater(setOf(perm.uri.toString())) {
                            // Write as well as read: a build that could rename files took both
                            // for a folder, and giving back only the read half left the write
                            // half behind, out of sight, since the list shows read grants only.
                            // Releasing a half that is not held changes nothing.
                            runCatching {
                                contentResolver.releasePersistableUriPermission(
                                    perm.uri,
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                )
                            }
                            Thumbs.forgetFolder(this, perm.uri)
                            Recents.forgetFolder(this, perm.uri)
                        }
                    }
                }
            )
        }
        rows += Row.Item(ADD_BADGE, ADD_COLOR, getString(R.string.add_folder), null,
            onClick = { openTree.launch(null) })
        return Screen(rows)
    }

    private fun folderRows(crumb: Crumb, filters: Set<String>, named: String, reread: Boolean): Screen {
        // A folder its provider can't read says so, and isn't kept, so the next look asks again
        val children = listed?.takeIf { !reread && it.first == crumb }?.second
            ?: childrenOf(contentResolver, crumb.treeUri, crumb.docId)?.also { listed = crumb to it }
            ?: return Screen(listOf(Row.Hint(getString(R.string.folder_unreadable)))).also { listed = null }

        val sortOrder = Settings.sortOrder(this)
        val (allDirs, files) = orderChildren(children, sortOrder)
        val folded = foldForSearch(named)
        val dirs = allDirs.filter { nameMatches(it.name, folded) }

        val mdOnly = Settings.foldersMarkdownOnly(this)
        val filteredFiles = files.filter { f ->
            nameMatches(f.name, folded) &&
                (filters.isEmpty() || badgeFor(f.name, f.mime).first in filters) &&
                (!mdOnly || FileKind.extOf(f.name) in setOf("md", "markdown", "mdx", "mkd"))
        }

        val rows = mutableListOf<Row>()
        dirs.forEach { d ->
            rows += Row.Item(FOLDER_BADGE, DIR_COLOR, d.name, null, onClick = {
                enter(Crumb(crumb.treeUri, d.docId, d.name))
            })
        }
        filteredFiles.forEach { f ->
            val (badge, color) = badgeFor(f.name, f.mime)
            val ext = f.name.substringAfterLast('.', "").lowercase()
            val kind = FileKind.detect(ext, f.mime)
            val fileUri = DocumentsContract.buildDocumentUriUsingTree(crumb.treeUri, f.docId)
            val mark = NoteMarks.markFor(this, fileUri.toString(), f.modified)
            val subtitle = listOfNotNull(
                mark?.let {
                    it + " · " + ReadMeParity.ageWords(f.modified, System.currentTimeMillis())
                },
                Formatter.formatShortFileSize(this, f.size).takeIf { f.size > 0 },
                DateUtils.getRelativeTimeSpanString(f.modified).toString()
                    .takeIf { f.modified > 0 }
            ).joinToString(" · ").ifEmpty { null }
            rows += Row.Item(
                badge, color, f.name, subtitle,
                onClick = {
                    NoteMarks.markSeen(this, fileUri.toString(), f.modified)
                    openInViewer(fileUri, crumb.docId)
                },
                thumb = if (Thumbs.supported(kind, ext, f.mime)) Row.Thumb(fileUri, kind, f.modified) else null,
                // A photo, video or audio file Android can move to its bin, which is what picking is for
                pickKey = fileUri.toString().takeIf { binnedAs(f.name, f.mime) != null && mayTrash(fileUri) },
                mime = f.mime
            )
        }
        if (rows.isEmpty()) {
            val emptyMsg = when {
                named.isNotEmpty() -> getString(R.string.search_empty, named)
                filters.isNotEmpty() -> getString(R.string.filter_empty)
                else -> getString(R.string.empty_folder)
            }
            rows += Row.Hint(emptyMsg)
        }
        return Screen(rows)
    }

    /**
     * Cached: the name of a granted tree costs a query and does not change. A provider that can't
     * answer, as a cloud app not yet signed in, leaves its id to go by, which isn't kept, so the
     * next look asks again.
     */
    private fun treeLabel(uri: Uri): String {
        treeLabels[uri.toString()]?.let { return it }
        val id = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return "Folder"
        val name = runCatching {
            contentResolver.query(
                DocumentsContract.buildDocumentUriUsingTree(uri, id),
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
        if (name != null) treeLabels[uri.toString()] = name
        return name ?: id.substringAfterLast(':').ifEmpty { id }
    }

    /**
     * Draws the nine tiles of the welcome grid as real format icons: eight of
     * the kinds [badgeFor] returns, and an archive icon for ETC.
     *
     * The grid is filled here rather than declared nine times in the layout so that the
     * first screen cannot end up naming a different set of things from the rows underneath
     * it. The tint is the same call the adapter makes on a real row.
     */
    private fun fillFormatGrid(grid: ViewGroup) {
        WELCOME_BADGES.forEach { (label, _) ->
            val tile = layoutInflater.inflate(R.layout.view_welcome_tile, grid, false) as ImageView
            tile.setImageDrawable(FileIcons.iconFor(this, welcomeSample(label), null))
            tile.tag = label
            grid.addView(tile)
        }
        // One description for all nine, and screenReaderFocusable is what makes the grid a
        // single stop rather than a container TalkBack walks into.
        grid.contentDescription = getString(R.string.what_it_opens)
        ViewCompat.setScreenReaderFocusable(grid, true)
    }

    /** Goes into a folder, leaving any search behind in the one it was typed in. */
    private fun enter(crumb: Crumb) {
        closeSearch()
        stack.addLast(crumb)
        render()
    }

    /** Wires the folder's search bar, which [drawBar] shows while [query] is not null. */
    private fun setUpSearch() {
        searchBar = findViewById(R.id.folderSearchBar)
        searchInput = findViewById(R.id.folderSearchInput)
        searchClose = findViewById(R.id.folderSearchClose)
        searchInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val typed = s?.toString().orEmpty()
                // Closing the bar empties the box, and restoring one fills it, neither of which is typing
                if (query == null || typed == query) return
                query = typed
                render(reread = false, fromTop = true)
            }
        })
        // The rows narrow as each letter is typed, so the keyboard's search key only puts it away
        searchInput.setOnEditorActionListener { _, _, _ -> hideKeyboard(); true }
        searchClose.setOnClickListener {
            closeSearch()
            render(reread = false)
        }
    }

    private fun openSearch() {
        query = ""
        drawBar()
        searchInput.requestFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
    }

    /** Closes the search bar and forgets what was in it. The caller redraws. */
    private fun closeSearch() {
        if (query == null) return
        hideKeyboard()
        query = null
        searchInput.text.clear()
        searchInput.clearFocus()
    }

    private fun hideKeyboard() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(searchInput.windowToken, 0)
    }

    private fun showSortDialog() {
        val orders = Settings.SortOrder.values()
        val current = Settings.sortOrder(this)
        val items = orders.map { getString(it.labelRes) }.toTypedArray()
        val checkedItem = orders.indexOf(current).coerceAtLeast(0)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.sort_by)
            .setSingleChoiceItems(items, checkedItem) { dialog, which ->
                Settings.setSortOrder(this, orders[which])
                render()
                dialog.dismiss()
            }
            .show()
    }

    private fun showFilterDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_filter, null)
        val container = view.findViewById<ViewGroup>(R.id.filterItemsContainer)
        val resetBtn = view.findViewById<View>(R.id.resetFilterButton)

        val tempSelected = activeFilters.toMutableSet()
        val checkBoxes = mutableListOf<MaterialCheckBox>()

        SUPPORTED_FILTER_TYPES.forEach { item ->
            val row = layoutInflater.inflate(R.layout.dialog_filter_item, container, false)
            val badge = row.findViewById<ImageView>(R.id.filterBadge)
            val title = row.findViewById<TextView>(R.id.filterTitle)
            val checkbox = row.findViewById<MaterialCheckBox>(R.id.filterCheckbox)

            // The real format icon, as in a file list: PDF is the red Acrobat page
            badge.setImageDrawable(FileIcons.iconFor(this, item.sample, null))
            badge.tag = item.badge
            title.setText(item.labelRes)
            checkbox.isChecked = item.badge in tempSelected
            checkBoxes += checkbox

            row.setOnClickListener {
                checkbox.isChecked = !checkbox.isChecked
                if (checkbox.isChecked) {
                    tempSelected += item.badge
                } else {
                    tempSelected -= item.badge
                }
            }

            container.addView(row)
        }

        resetBtn.setOnClickListener {
            tempSelected.clear()
            checkBoxes.forEach { it.isChecked = false }
        }

        MaterialAlertDialogBuilder(this)
            .setView(view)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                activeFilters.clear()
                activeFilters.addAll(tempSelected)
                render()
            }
            .show()
    }

    override fun onDestroy() {
        // Anything already queued still runs to completion and the thread ends with it,
        // rather than outliving the activity it was drawing.
        loader.shutdown()
        super.onDestroy()
    }

    companion object {
        /** Set by the viewer menu, so a hidden icon can be turned back on from a file. */
        const val EXTRA_OPEN_SETTINGS = "io.github.sudiptokumar.reader.OPEN_SETTINGS"

        /** Google Play's package: the installer Rate depends on, and the app it opens. */
        const val PLAY_STORE = "com.android.vending"

        /** How long a folder may take to read before the screen says anything about it. */
        const val RENDER_PROGRESS_DELAY_MS = 150L

        /** Where the reader had browsed to, kept across a configuration change. */
        const val STATE_TREE_URIS = "stack.treeUris"
        const val STATE_DOC_IDS = "stack.docIds"
        const val STATE_LABELS = "stack.labels"
        const val STATE_ACTIVE_FILTERS = "active_filters"
        const val STATE_PICKED = "picked"
        const val STATE_QUERY = "folder_query"
    }
}
