package io.github.sudiptokumar.reader

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.print.PrintManager
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.format.Formatter
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewCompat
import io.github.sudiptokumar.reader.FileKind.Companion.detect
import com.google.android.material.appbar.MaterialToolbar
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.roundToInt

open class ViewerActivity : AppCompatActivity() {

    companion object {
        /** What goes from the menu when the page says its document could not be shown, or its renderer goes. */
        private val DOCUMENT_ONLY_ACTIONS = listOf(
            R.id.action_search, R.id.action_night_mode, R.id.action_print,
            R.id.action_go_to_page, R.id.action_contents, R.id.action_text_size,
            R.id.action_present, R.id.action_export_image, R.id.action_first_page,
            R.id.action_prev_slide, R.id.action_next_slide, R.id.action_zoom_percent,
            R.id.action_last_page, R.id.action_copy_all,
            R.id.action_pdf_one_page, R.id.action_pdf_rotate_cw, R.id.action_pdf_rotate_ccw,
            R.id.action_pdf_zoom, R.id.action_pdf_properties, R.id.action_pdf_continuous,
            R.id.action_pdf_debug_text_layer, R.id.action_pdf_debug_crash,
        )

        const val EXTRA_PATH = "path"

        /** The document id of the folder Gander listed the file in, for where its provider can't say. */
        const val EXTRA_FOLDER = "folder"

        /**
         * The one part of the cache Gander's FileProvider covers: the files of its own the viewer
         * can share, which are text another app shared and About's pages.
         */
        fun shareableDir(context: Context): File = File(context.cacheDir, "shared").apply { mkdirs() }

        /** The folders in [shareableDir] of the shared texts open now, each in a viewer of its own. */
        private val sharedTextsOpen = mutableSetOf<String>()
        private const val STATE_SHARED_TEXT = "shared_text"
        private const val STATE_COPY_SOURCE = "copy_source"
        private const val STATE_ARCHIVE_FOLDER = "archive_folder"
        private const val STATE_ARCHIVE_CODE_PAGE = "archive_code_page"
        private const val STATE_SIMPLE_VIEW = "simple_view"
        private const val STATE_AS_TEXT = "as_text"
        private const val STATE_HTML_JS = "html_js"
        private const val STATE_SEARCH_OPEN = "search_open"
        private const val STATE_SEARCH_QUERY = "search_query"
        private const val STATE_PRESENTING = "presenting"
        private const val STATE_PDF_DIALOG = "pdf_dialog"
        private const val STATE_PDF_DIALOG_TEXT = "pdf_dialog_text"

        /** The heading a Markdown link named in the file being opened, if any. */
        const val EXTRA_MD_ANCHOR = "md_anchor"

        /**
         * Opens a PDF in the simple view whatever the WebView, so that a phone pdf.js runs on can
         * show it. Read only by a debuggable build: see [pdfRouteHere].
         */
        const val EXTRA_SIMPLE_VIEW = "io.github.sudiptokumar.reader.SIMPLE_VIEW"

        /** The keys a WebView scrolls a document by. */
        private val SCROLL_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_UP,
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MOVE_HOME,
            KeyEvent.KEYCODE_MOVE_END,
        )

        /**
         * This activity again, under the name Gander's own screens open it by.
         *
         * A subclass, InternalViewer, so that it can be declared not exported and nothing outside
         * Gander can start it, which lets the activity tell a file Gander chose from one another app
         * handed it. The exported name is the door for other apps, and through it only a
         * content URI from someone else's provider comes in, the grant that came with it
         * being the whole of what Gander may read. Gander's own URIs and paths are refused
         * there, because each reads with Gander's access rather than the sender's:
         * - a file:// path or the path extra, anything Gander's own storage holds, such as
         *   the Recents file, or /dev/zero, which never ends;
         * - its FileProvider, which covers the cache and the thumbnails of the reader's
         *   documents in it;
         * - ArchiveProvider, which reads whatever archive its URI names: a folder the reader
         *   granted, or a file in Recents.
         * And only a file opened from Gander's own screens goes into Recents, so another app
         * cannot plant an entry there under a name of its choosing.
         *
         * Nothing would leave the phone either way, since nothing can, but another app has
         * no business deciding what Gander shows.
         */
        const val INTERNAL_VIEWER = "io.github.sudiptokumar.reader.InternalViewer"
    }

    private var webView: ScrollProbeWebView? = null

    /** The scroll thumb beside every WebView page but a picture's. See [FastScroll]. */
    private val fastScroll: FastScroll by lazy {
        FastScroll(
            this, { webView },
            grabbed = {
                documentChrome?.grabbed()
                channel.tell(PortCommand.moved())
            },
            released = { event ->
                documentChrome?.touched(event)
                readout.restartIdle()
            },
            dragReadout = { readout.dragged(it) },
        )
    }

    /**
     * Whether the page on show searches its own text over the channel, see [searchesInPage],
     * rather than being searched by Chromium's own find. Decided once the WebView exists.
     */
    private var pageSearches = false

    /**
     * Whether the page on show is the card saying the WebView is too old for the file's format,
     * see [webViewFloorParams], which has no document on it to search, size, turn over or print.
     * Decided once the WebView exists, since each answer asks the package manager.
     */
    private var underFloorCard = false

    /** A video or a track, while one is on show. See [PlayerScreen]. Read by tests. */
    internal var playerScreen: PlayerScreen? = null
        private set

    /** The list of what is in a zip, when this is one. */
    private var archiveBrowser: ArchiveBrowser? = null

    /** Where that list reads the archive; tests swap in one that runs inline. */
    @androidx.annotation.VisibleForTesting
    internal var archiveLoader: java.util.concurrent.Executor? = null

    /** The file the destination picker is currently open for. */
    private var copySource: Uri? = null

    /** Whether the PDF on show asked for a password. See [PortMessage.Locked]. Read by tests. */
    @androidx.annotation.VisibleForTesting
    internal var printLocked = false
        private set

    /** Whether the reader asked for a PDF's simple view, which the viewer is rebuilt to show. */
    private var simpleAsked = false

    /** Whether the reader asked to see a Markdown file or a web page as text: see [setUpShowAsText]. */
    private var asTextAsked = false

    /**
     * Whether the reader asked for a web page file's JavaScript, for this open
     * only and off unless asked: see [setUpHtmlJs]. Never a stored setting, so
     * the next file, and this file next time, open with it off again.
     */
    private var htmlJsAsked = false
    private var fullScreenReading = false
    private val fullScreenBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = setFullScreenReading(false)
    }

    /** The file on show, for a Markdown link to a file beside it: see [openMdLink]. */
    private var documentUri: Uri? = null

    /** Whether the card on show has a button for the simple view, which asks over the channel. */
    private var cardOffersSimple = false

    /** The box offering a tapped link's address, while it is up: see [offerAddress]. */
    private var linkOffer: AlertDialog? = null

    /** Whether the page has put up its card saying the document could not be shown. */
    private var documentFailed = false

    /** The prose page drew a presentation as an outline, whose note offers Open in another app. */
    private var outlineShown = false

    /** Hands the file on show to another app, for that card's button. */
    private var openElsewhere: (() -> Unit)? = null

    /** A PDF's zoom as last reported by its page, point-scale percent (100 = page size). */
    private var pdfZoomPercent = 100
    private var pdfZoomItem: android.view.MenuItem? = null

    /** The text selected in a PDF, for the selection copy bar. */
    private var selectionText = ""
    private var selectionTruncated = false

    /** The PDF on show, for its properties dialog: name, and size once known. */
    private var pdfName = ""
    private var pdfSizeBytes = -1L
    private var propertiesAsked = false
    private var pdfPropertiesFields: List<Pair<String, String>>? = null
    private var restoredSearch: Pair<Boolean, String>? = null

    /**
     * The PDF dialog on show, if any ("zoom", "custom" or "properties"), and
     * the custom zoom's typed text: a rotation or the process being reclaimed
     * puts the same dialog back instead of dropping it. The password dialog
     * is not restored this way; its text is a password and is never saved,
     * and the page asks again on its own when it reloads locked.
     */
    private var pdfDialogOpen: String? = null
    private var pdfDialogText: String? = null
    private var restoredPdfDialog: Pair<String, String?>? = null

    /** The simple view's renderer and the pages it serves, while a PDF is shown there. */
    @Volatile
    private var simplePdf: SimplePdf? = null

    /** The title bar over a document, which goes up out of sight as it is read. See [DocumentChrome]. Read by tests. */
    internal var documentChrome: DocumentChrome? = null
        private set

    /** The double tap of a document's pages or a picture in the WebView. See [DoubleTapZoom]. */
    private var doubleTapZoom: DoubleTapZoom? = null

    /** The photos of the folder a photo was opened from, a swipe apart. Read by tests. */
    internal val photoPager: PhotoPager?
        get() = photos.photoPager

    private val createDocument = CreateTypedDocument()

    /** Writes the open file wherever the reader points the picker. See [SaveCopy]. */
    @androidx.annotation.VisibleForTesting
    internal val copier by lazy { SaveCopy(this) }

    private val saveCopy = registerForActivityResult(createDocument) { dest ->
        val src = copySource
        copySource = null
        if (dest != null && src != null) copier.copy(src, dest)
    }

    /**
     * Decks' Open in the viewer header, and Choose another file on its
     * error panel: the picker Decks launches, with Decks' types. The file
     * picked replaces this viewer, as Decks replaces the deck on show.
     */
    private val openAnotherDocument =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null && !isFinishing) {
                startActivity(
                    Intent()
                        .setClassName(this, INTERNAL_VIEWER)
                        .setData(uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                )
                finish()
            }
        }

    private fun openAnotherFile() {
        openAnotherDocument.launch(
            arrayOf(
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                "application/octet-stream",
                "*/*",
            )
        )
    }

    /**
     * Open document, as PDF Viewer has it: a PDF-only picker, and the picked
     * document replaces this one rather than stacking over it.
     */
    private val openPdf = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { picked ->
        if (picked == null) return@registerForActivityResult
        startActivity(
            Intent().setClassName(this, INTERNAL_VIEWER)
                .setDataAndType(picked, "application/pdf")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
        finish()
    }

    /** A picture, or a folder's photos, with Rotate and Delete. See [FolderPhotos]. */
    private val photos = FolderPhotos(this, object : FolderPhotos.Host {
        override val readout get() = this@ViewerActivity.readout
        override val nightChrome get() = this@ViewerActivity.nightChrome

        override fun <T> offMain(then: (T) -> Unit, ask: (Context) -> T) = this@ViewerActivity.offMain(then, ask)

        override fun touchExplorationOn() = this@ViewerActivity.touchExplorationOn()

        override fun applySystemBarInsets(root: View) = padForSystemBars(root)

        override fun showWeb(container: FrameLayout, uri: Uri, kind: FileKind, name: String, ext: String) =
            this@ViewerActivity.showWeb(container, uri, kind, name, ext)

        override fun dropWeb() = this@ViewerActivity.dropWeb()

        override fun pointActionsAt(toolbar: MaterialToolbar, uri: Uri, name: String, ext: String, mime: String?) =
            this@ViewerActivity.pointActionsAt(toolbar, uri, name, ext, mime)

        override fun copying() = copier.saving
    })

    /**
     * The picker outlives the activity if Android reclaims the process while it is
     * open, and the callback is handed the destination but never the source, so
     * without this the save comes back to a null source and silently does nothing.
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_COPY_SOURCE, copySource?.toString())
        outState.putString(STATE_SHARED_TEXT, sharedText?.parentFile?.name)
        outState.putString(STATE_ARCHIVE_FOLDER, archiveBrowser?.folder)
        outState.putString(STATE_ARCHIVE_CODE_PAGE, archiveBrowser?.codePage)
        playerScreen?.save(outState)
        outState.putBoolean(STATE_SIMPLE_VIEW, simpleAsked)
        outState.putBoolean(STATE_AS_TEXT, asTextAsked)
        outState.putBoolean(STATE_HTML_JS, htmlJsAsked)
        outState.putBoolean(STATE_SEARCH_OPEN, search.isOpen)
        outState.putString(STATE_SEARCH_QUERY, search.queryText())
        outState.putBoolean(STATE_PRESENTING, presenting)
        outState.putString(STATE_PDF_DIALOG, pdfDialogOpen)
        outState.putString(STATE_PDF_DIALOG_TEXT, pdfDialogText)
        photos.save(outState)
    }

    /**
     * Decks is singleTop: a PPTX tapped while it is already on show opens
     * in the same screen instead of a second card. The viewer is remade
     * on the new file in this same task, so Back and Recents see one
     * viewer, as Decks' onNewIntent reopens its one screen.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val uri = intent.data
        if (intent.action == Intent.ACTION_VIEW && uri != null && mayOpenFromOutside(uri)) {
            setIntent(intent)
            recreate()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_viewer)
        padForBarsAndKeyboard(findViewById(R.id.root))
        onBackPressedDispatcher.addCallback(this, search.backCallback)
        // After the search bar's, so it is asked first: what it closes is over the whole page
        onBackPressedDispatcher.addCallback(this, coverBackCallback)
        onBackPressedDispatcher.addCallback(this, photos.pickBackCallback)
        // Last, so it is asked before the others while presenting
        onBackPressedDispatcher.addCallback(this, presentBackCallback)
        onBackPressedDispatcher.addCallback(this, fullScreenBackCallback)
        readout.indicator.setOnClickListener { readout.askForPage() }

        copySource = savedInstanceState?.getString(STATE_COPY_SOURCE)?.let(Uri::parse)
        photos.restore(savedInstanceState)
        simpleAsked = savedInstanceState?.getBoolean(STATE_SIMPLE_VIEW) == true
        asTextAsked = savedInstanceState?.getBoolean(STATE_AS_TEXT) == true
        htmlJsAsked = savedInstanceState?.getBoolean(STATE_HTML_JS) == true
        restoredSearch = savedInstanceState?.let {
            it.getBoolean(STATE_SEARCH_OPEN) to (it.getString(STATE_SEARCH_QUERY) ?: "")
        }
        presentToRestore = savedInstanceState?.getBoolean(STATE_PRESENTING) == true
        restoredPdfDialog = savedInstanceState?.getString(STATE_PDF_DIALOG)?.let {
            it to savedInstanceState.getString(STATE_PDF_DIALOG_TEXT)
        }

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        // The cross it shows while photos are picked ends the picking, and the arrow leaves
        toolbar.setNavigationOnClickListener { if (photos.picking) photos.stopPicking() else finish() }
        val container = findViewById<FrameLayout>(R.id.container)

        // Files arrive via VIEW (data), the share sheet (EXTRA_STREAM), a plain path extra
        // from Gander itself, or as shared text (EXTRA_TEXT). Who sent them decides which
        // of those may be opened: see INTERNAL_VIEWER.
        val fromGander = componentName.className == INTERNAL_VIEWER
        val handed = intent.data
            ?: IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?: intent.getStringExtra(EXTRA_PATH)?.let { Uri.fromFile(File(it)) }
        if (handed != null && !fromGander && !mayOpenFromOutside(handed)) {
            finish()
            return
        }
        // A photo swiped to in a folder's photos is the one to show again, not the one opened
        val swipedTo = FolderPhotos.swipedTo(savedInstanceState)
            ?.takeIf { fromGander && handed != null && inSameTree(it, handed) }
        // The shared-text file is written here, from text the sender handed over, so it
        // is Gander's own URI but never one another app chose.
        val uri = swipedTo ?: handed ?: sharedTextUri(savedInstanceState?.getString(STATE_SHARED_TEXT))
        if (uri == null) {
            finish()
            return
        }

        documentUri = uri
        val name = resolveDisplayName(uri)
        toolbar.title = name
        val ext = FileKind.extOf(name)
        val mime = runCatching { contentResolver.getType(uri) }.getOrNull() ?: intent.type

        // Picker selections carry a persistable grant, and a file in an added folder is kept
        // open by the folder's; both go in Recents. Anything else throws here and is skipped.
        // A file inside a zip is kept out by name: nothing in a zip is written to the phone,
        // and Recents is on the phone. Only from Gander's own screens: another app offering
        // a persistable grant would otherwise get an entry, under a name of its choosing.
        if (fromGander && uri.scheme == "content" && !ArchiveProvider.isEntry(this, uri)) {
            runCatching {
                if (!Recents.inAddedFolder(this, uri)) {
                    runCatching {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        )
                    }.recoverCatching {
                        contentResolver.takePersistableUriPermission(
                            uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    }
                }
                Recents.add(this, uri, name)
            }
        }

        fun show(kind: FileKind) {
            when (kind) {
                FileKind.IMAGE, FileKind.IMAGE_WEB -> {
                    photos.floatOverPicture()
                    when {
                        fromGander && DocumentsContract.isTreeUri(uri) -> photos.showPhotos(container, uri, name, mime)
                        kind == FileKind.IMAGE -> photos.showPicture(container, uri, name, ext)
                        else -> showWeb(container, uri, kind, name, ext)
                    }
                }
                FileKind.PLAYER -> playerScreen = PlayerScreen(
                    this, nightChrome, ::touchExplorationOn, ::padForSystemBars, savedInstanceState,
                    failed = { showWeb(container, uri, FileKind.UNSUPPORTED, name, ext) },
                ).apply { show(container, uri, name, audio = FileKind.isAudio(ext, mime)) }
                FileKind.ARCHIVE -> showArchive(container, uri, name, savedInstanceState)
                else -> showWeb(container, uri, kind, name, ext)
            }
            search.setUp(toolbar, kind, pageSearches, underFloorCard)
            restoredSearch?.let { (open, query) -> if (open) search.restore(query) }
            restoredSearch = null
            setUpActions(toolbar, kind, uri, name, ext, mime)
            if (kind == FileKind.PDF) {
                restoredPdfDialog?.let { (which, text) ->
                    when (which) {
                        "zoom" -> askForPdfZoom()
                        "custom" -> askForCustomPdfZoom(text)
                        // The page sends its properties unprompted as it loads;
                        // propertiesAsked makes that arrival open the dialog.
                        "properties" -> {
                            pdfDialogOpen = "properties"
                            val fields = pdfPropertiesFields
                            if (fields != null) showPdfProperties(fields)
                            else propertiesAsked = true
                        }
                    }
                }
            }
            restoredPdfDialog = null
            // A photo's folder is swiped through instead, and a zip's list has its own way back
            if (fromGander && kind != FileKind.IMAGE && kind != FileKind.IMAGE_WEB && kind != FileKind.ARCHIVE) {
                findNeighbours(toolbar, uri, kind)
            }
            // A document that opens turned over opens with the parts around it dark as well
            if (loadedNight) nightChrome.show(true)
            // What the simple view can't show, under the file's name
            if (kind == FileKind.PDF_SIMPLE) {
                val notesDrawn = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
                toolbar.subtitle =
                    getString(if (notesDrawn) R.string.simple_view_line_notes else R.string.simple_view_line)
            }
        }

        val detected = detect(ext, mime)
        val editableKind = detected == FileKind.TEXT || detected == FileKind.MD ||
            detected == FileKind.HTML ||
            (detected == FileKind.XLSX && ext in setOf("csv", "tsv"))
        if (savedInstanceState == null && editableKind &&
            !ArchiveProvider.isEntry(this, uri) &&
            (intent.action == Intent.ACTION_EDIT || Settings.openInEditMode(this))
        ) {
            startActivity(EditorActivity.intent(this, uri, name))
        }
        setUpShowAsText(toolbar, detected, ext, mime)
        setUpHtmlJs(toolbar, detected)
        if (showsAsText(detected, ext, mime) && asTextAsked) {
            toolbar.subtitle = getString(
                if (detected == FileKind.XLSX) R.string.shown_raw_text else R.string.shown_as_text
            )
            return show(FileKind.TEXT)
        }
        if (detected == FileKind.HTML && htmlJsAsked) {
            toolbar.subtitle = getString(R.string.html_js_on)
        }
        if (detected == FileKind.PDF) {
            // A PDF bound for the simple view goes there once the file is found to be one it can be
            // handed, and to the card saying pdf.js can't run here otherwise
            if (pdfRouteHere() == PdfRoute.SIMPLE) {
                return whetherWhole(uri) { whole -> show(if (whole) FileKind.PDF_SIMPLE else detected) }
            }
            // The card's button for it is offered on the same terms
            if (pdfCardOffersSimple(engineHere(), webViewProviderIsLocked(), Build.VERSION.SDK_INT)) {
                return whetherWhole(uri) { whole ->
                    cardOffersSimple = whole
                    show(detected)
                }
            }
        }
        // A file for the prose page may be Word's single-file XML, which only the Word page reads,
        // whatever it is named or typed as, and a .dot may be a Graphviz graph, which opens as
        // text (issue #58). See wordFileOpensAs.
        if (detected == FileKind.PROSE) {
            return offMain(::show) { app ->
                runCatching {
                    app.contentResolver.openInputStream(uri)?.use { wordFileOpensAs(it, ext) }
                }.getOrNull() ?: detected
            }
        }
        if (detected != FileKind.UNSUPPORTED) return show(detected)
        // What neither the name nor the type places goes by its first bytes. One opened as text
        // has a line under its name saying so. One that can't be read gets the card.
        offMain({ kind: FileKind ->
            if (kind == FileKind.TEXT) toolbar.subtitle = getString(R.string.unknown_shown_as_text)
            show(kind)
        }) { app ->
            runCatching {
                app.contentResolver.openInputStream(uri)?.use { unknownFileOpensAs(it, documentLength(app, uri)) }
            }.getOrNull() ?: detected
        }
    }

    /**
     * Where a PDF goes on this phone: see [pdfRoute]. Asked before the WebView is made, so the
     * engine is read from the user agent a WebView starts with, which is the one it keeps, since
     * Gander never sets its own.
     *
     * A debuggable build also takes [EXTRA_SIMPLE_VIEW], so that the simple view can be checked
     * on a phone pdf.js runs on, which is every phone a test is run on. Never on Android 8, where
     * the renderer isn't walled off from Gander.
     */
    private fun pdfRouteHere(): PdfRoute {
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (debuggable && intent.getBooleanExtra(EXTRA_SIMPLE_VIEW, false) &&
            PdfRenderClient.containedOn(Build.VERSION.SDK_INT)
        ) return PdfRoute.SIMPLE
        return pdfRoute(engineHere(), webViewProviderIsLocked(), Build.VERSION.SDK_INT, simpleAsked)
    }

    /** The engine's major version, as [pdfRouteHere] reads it before there is a WebView. */
    private fun engineHere(): Int? =
        webViewChromiumMajor(runCatching { WebSettings.getDefaultUserAgent(this) }.getOrNull())

    /**
     * Opens the PDF on show again in the simple view, when the reader asks for it on the card
     * saying pdf.js can't run here. Rebuilt rather than swapped in place, because the search,
     * night mode and print the viewer sets up around a page are decided by which view it is.
     */
    private fun askForSimpleView() {
        simpleAsked = true
        recreate()
    }

    /**
     * A tapped link to a website, an email address or a phone number, issue #91: the whole
     * address, with Open, Copy and Cancel. Open hands it to the browser, mail app or dialer,
     * which comes to the front, so nothing in a document leaves the phone unseen. The address is
     * shown in full rather than the link's text, which is how a link that says one site and
     * leads to another gives itself away.
     */
    private fun offerAddress(address: Uri) {
        if (!inFront() || linkOffer?.isShowing == true) return
        val text = address.toString()
        linkOffer = DialogBuilder(nightChrome.dialogs)
            .setTitle(R.string.open_link_title)
            .setMessage(text)
            .setPositiveButton(R.string.open_link) { _, _ -> openAddress(address) }
            .setNeutralButton(R.string.copy_address) { _, _ -> copyAddress(text) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openAddress(address: Uri) {
        val view = Intent(Intent.ACTION_VIEW, address).addCategory(Intent.CATEGORY_BROWSABLE)
        runCatching { startActivity(view) }
            .onFailure { Toast.makeText(this, R.string.no_browser, Toast.LENGTH_SHORT).show() }
    }

    private fun copyAddress(text: String) {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.link_address), text))
        // From Android 13 the phone shows what was copied by itself
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(this, R.string.address_copied, Toast.LENGTH_SHORT).show()
        }
    }

    /** A Markdown file, a web page, or a CSV/TSV sheet, shown as the text it is written in. */
    private fun showsAsText(kind: FileKind, ext: String, mime: String?): Boolean =
        kind.showsAsText ||
            (kind == FileKind.XLSX &&
                (ext in setOf("csv", "tsv") || mime in setOf("text/csv", "text/tab-separated-values")))

    /**
     * Show as text, for a Markdown file, a web page or a CSV/TSV sheet: the text it is drawn
     * from, in the text page, and back again. Rebuilt rather than swapped in place, as for the
     * simple view, because the search, text size and print set up around a page are decided by
     * which page it is. Left in the menu when the drawn page fails, since the text is then the
     * way to read the file.
     */
    private fun setUpShowAsText(toolbar: MaterialToolbar, kind: FileKind, ext: String, mime: String?) {
        val item = toolbar.menu.findItem(R.id.action_show_as_text)
        item.isVisible = showsAsText(kind, ext, mime)
        // A sheet's raw text is the CSV itself, commas and all, and says so
        item.title = getString(
            if (kind == FileKind.XLSX) R.string.show_raw_text else R.string.show_as_text
        )
        item.isChecked = asTextAsked
        item.setOnMenuItemClickListener {
            asTextAsked = !asTextAsked
            recreate()
            true
        }
    }

    /**
     * Allow page JavaScript, for a web page file: off unless the reader asks,
     * for this open only. Rebuilt as Show as text is, since the page's policy
     * is decided before it loads (DocumentServer). The script runs in a
     * sandboxed frame in html.js, never in the viewer's own page.
     */
    private fun setUpHtmlJs(toolbar: MaterialToolbar, kind: FileKind) {
        val item = toolbar.menu.findItem(R.id.action_html_js)
        item.isVisible = kind == FileKind.HTML && !asTextAsked
        item.isChecked = htmlJsAsked
        item.setOnMenuItemClickListener {
            htmlJsAsked = !htmlJsAsked
            recreate()
            true
        }
    }

    /**
     * A link in a Markdown file to another Markdown file beside it, tapped by
     * the reader (md.js sends it over the channel). The path is checked here
     * again, whatever the page said: relative, ending in a Markdown extension,
     * and found by the same walk a picture beside the file is found by, which
     * never goes above the folder that was added. A file opened on its own has
     * no folder to look in, and the link then says so instead of doing nothing.
     * The file opens in a viewer of its own over this one, so Back returns here,
     * at the heading the link named where it named one.
     */
    private fun openMdLink(encodedPath: String) {
        val from = documentUri ?: return
        val href = Uri.decode(encodedPath)
        val path = href.substringBefore('#').substringBefore('?')
        val anchor = href.substringAfter('#', "").takeIf { it.isNotEmpty() }
        val ext = FileKind.extOf(path.substringAfterLast('/'))
        if (ext !in setOf("md", "markdown", "mdx", "mkd")) return
        offMain({ found: Pair<ChildDoc, Uri>? ->
            if (found == null || isFinishing) {
                if (found == null) {
                    Toast.makeText(this, R.string.md_link_not_found, Toast.LENGTH_SHORT).show()
                }
                return@offMain
            }
            val (child, target) = found
            if (FileKind.extOf(child.name) !in setOf("md", "markdown", "mdx", "mkd")) {
                Toast.makeText(this, R.string.md_link_not_found, Toast.LENGTH_SHORT).show()
                return@offMain
            }
            startActivity(
                Intent()
                    .setClassName(this, INTERNAL_VIEWER)
                    .setData(target)
                    .putExtra(EXTRA_FOLDER, intent.getStringExtra(EXTRA_FOLDER))
                    .putExtra(EXTRA_MD_ANCHOR, anchor)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        }) { app ->
            val beside = PicturesBeside(
                app.contentResolver, from, intent.getStringExtra(EXTRA_FOLDER)
            )
            beside.findBeside(path)?.let { child -> child to beside.uriFor(child) }
        }
    }

    /**
     * Tells [then] whether the file can be handed to the simple view's renderer, which is given
     * a whole file opened for reading alone, the way [PdfRenderClient.open] checks it: not a file
     * inside a zip, nor one its provider streams through a pipe.
     */
    private fun whetherWhole(uri: Uri, then: (Boolean) -> Unit) = offMain(then) { app ->
        !ArchiveProvider.isEntry(app, uri) &&
            runCatching { app.contentResolver.openFileDescriptor(uri, "r")?.use(mayHandOver) }
                .getOrNull() == true
    }

    /**
     * Asks [ask] off the main thread and hands its answer to [then] on it, unless the viewer has
     * gone by then.
     */
    private fun <T> offMain(then: (T) -> Unit, ask: (Context) -> T) {
        val app = applicationContext
        val main = Handler(Looper.getMainLooper())
        val worker = documentLoader ?: Executors.newSingleThreadExecutor()
        worker.execute {
            val answer = ask(app)
            main.post { if (!isDestroyed) then(answer) }
        }
        (worker as? java.util.concurrent.ExecutorService)?.shutdown()
    }

    /**
     * The title bar's actions: Night mode, Go to page, Contents, Text size, Rotate, Print,
     * Share, Save a copy, Show in file manager and Delete.
     */
    private fun setUpActions(
        toolbar: MaterialToolbar,
        kind: FileKind,
        uri: Uri,
        name: String,
        ext: String,
        mime: String?
    ) {
        setUpNightMode(toolbar, kind)
        readout.goToPageItem = toolbar.menu.findItem(R.id.action_go_to_page).apply {
            setOnMenuItemClickListener { readout.askForPage(); true }
        }
        readout.contentsItem = toolbar.menu.findItem(R.id.action_contents).apply {
            // A PDF's, a Word document's or a book's, which its page sent: see ContentsList
            setOnMenuItemClickListener { readout.showContentsList(); true }
        }
        readout.textSizeItem = toolbar.menu.findItem(R.id.action_text_size).apply {
            setOnMenuItemClickListener { readout.askForTextSize(); true }
            // Not over a card saying the WebView is too old, which has no text of the file's
            isVisible = kind.sizesText && webView != null && !underFloorCard
        }
        photos.setUpRotate(toolbar)
        setUpPdfActions(toolbar, kind, uri, name)
        setUpPrint(toolbar, kind, uri, name)
        setUpUnionActions(toolbar, kind, uri, name, ext, mime)
        pointActionsAt(toolbar, uri, name, ext, mime)
    }

    /**
     * Share, Save a copy, Show in file manager and Delete, for the file on show, which a swipe
     * through a folder's photos changes.
     */
    private fun pointActionsAt(toolbar: MaterialToolbar, uri: Uri, name: String, ext: String, mime: String?) {
        toolbar.menu.findItem(R.id.action_share).setOnMenuItemClickListener {
            shareFile(uri, ext, mime)
            true
        }
        openElsewhere = { openInAnotherApp(uri, ext, mime) }
        toolbar.menu.findItem(R.id.action_reader_settings).setOnMenuItemClickListener {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_OPEN_SETTINGS, true)
            )
            true
        }
        toolbar.menu.findItem(R.id.action_save_copy).setOnMenuItemClickListener {
            copySource = uri
            createDocument.type = mime
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: "*/*"
            // No picker on the device is the only way this throws, and it leaves
            // the reader on the document rather than on a crash
            runCatching { saveCopy.launch(name) }.onFailure {
                copySource = null
                Toast.makeText(this, R.string.save_copy_failed, Toast.LENGTH_SHORT).show()
            }
            true
        }

        val folder = containingFolder(uri)
        toolbar.menu.findItem(R.id.action_open_folder).apply {
            isVisible = folder != null
            setOnMenuItemClickListener {
                openFolder(folder ?: return@setOnMenuItemClickListener true)
                true
            }
        }

        photos.pointAt(toolbar, uri)
    }

    private fun inFront() = !isFinishing && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    /**
     * Turning a document's pages over for reading in the dark: a PDF's since issue #19,
     * a Word document's since #47, and a .doc, .odt or .rtf's on the prose page.
     *
     * Only where the page is handed the message port, see [PageChannel.handedTo], since that is the
     * whole of how it is told. Without it a document still opens in the right mode from the
     * URL, but a control that could not change it would quietly do nothing.
     */
    private fun setUpNightMode(toolbar: MaterialToolbar, kind: FileKind) {
        val item = toolbar.menu.findItem(R.id.action_night_mode)
        // Not for a card in place of the document, saying the WebView is too old or isn't there:
        // turning a card dark is not a feature
        val blocked = webView == null || underFloorCard
        if (!kind.turnsOver || !PageChannel.handedTo(kind, pageSearches) || blocked) {
            item.isVisible = false
            return
        }
        item.isVisible = true
        item.isChecked = Settings.night(this)
        item.setOnMenuItemClickListener {
            val on = !it.isChecked
            it.isChecked = on
            Settings.setNight(this, on)
            nightChrome.show(on)
            if (channel.isOpen) loadedNight = on
            channel.tell(PortCommand.nightMode(on))
            true
        }
    }

    /**
     * A PDF's own actions: one page at a time, quarter turns, zoom presets and
     * document properties. The mode and rotation are kept in [Settings] and go on the
     * URL at load, so a document reopens as it was left; a tap before the channel
     * exists is replayed when it opens, as night mode's is. The simple view's page is
     * pictures with no text or metadata, so none of this is offered there.
     */
    private fun setUpPdfActions(toolbar: MaterialToolbar, kind: FileKind, uri: Uri, name: String) {
        readout.contentsDrillDown = kind == FileKind.PDF
        val ids = listOf(
            R.id.action_pdf_open, R.id.action_pdf_continuous,
            R.id.action_pdf_one_page, R.id.action_pdf_rotate_cw, R.id.action_pdf_rotate_ccw,
            R.id.action_pdf_zoom, R.id.action_pdf_properties,
            R.id.action_pdf_debug_text_layer, R.id.action_pdf_debug_crash,
        )
        if (kind != FileKind.PDF || webView == null || underFloorCard) {
            ids.forEach { toolbar.menu.findItem(it)?.isVisible = false }
            hideSelectionBar()
            return
        }
        pdfName = name
        // PDF Viewer's menu order is in viewer_menu.xml, by orderInCategory.
        toolbar.menu.findItem(R.id.action_contents)?.title = getString(R.string.pdf_outline)
        toolbar.menu.findItem(R.id.action_pdf_open).apply {
            isVisible = true
            setOnMenuItemClickListener {
                runCatching { openPdf.launch(arrayOf("application/pdf")) }
                true
            }
        }
        fun viewMode(onePage: Boolean) {
            Settings.setPdfOnePage(this@ViewerActivity, onePage)
            loadedPdfOnePage = onePage
            toolbar.menu.findItem(R.id.action_pdf_continuous)?.isChecked = !onePage
            toolbar.menu.findItem(R.id.action_pdf_one_page)?.isChecked = onePage
            channel.tell(PortCommand.pdfOnePage(onePage))
        }
        toolbar.menu.findItem(R.id.action_pdf_continuous).apply {
            isVisible = true
            isChecked = !Settings.pdfOnePage(this@ViewerActivity)
            setOnMenuItemClickListener { viewMode(false); true }
        }
        toolbar.menu.findItem(R.id.action_pdf_one_page).apply {
            isVisible = true
            isChecked = Settings.pdfOnePage(this@ViewerActivity)
            setOnMenuItemClickListener { viewMode(true); true }
        }
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        toolbar.menu.findItem(R.id.action_pdf_debug_text_layer).apply {
            isVisible = debuggable
            setOnMenuItemClickListener { channel.tell(PortCommand.pdfTextLayer()); true }
        }
        toolbar.menu.findItem(R.id.action_pdf_debug_crash).apply {
            isVisible = debuggable
            setOnMenuItemClickListener { webView?.loadUrl("chrome://crash"); true }
        }
        for ((id, clockwise) in listOf(
            R.id.action_pdf_rotate_cw to true, R.id.action_pdf_rotate_ccw to false
        )) {
            toolbar.menu.findItem(id).apply {
                isVisible = true
                setOnMenuItemClickListener {
                    val turned = PdfFeatures.turned(Settings.pdfRotation(this@ViewerActivity), clockwise)
                    Settings.setPdfRotation(this@ViewerActivity, turned)
                    loadedPdfRotation = turned
                    channel.tell(PortCommand.pdfRotation(turned))
                    true
                }
            }
        }
        pdfZoomItem = toolbar.menu.findItem(R.id.action_pdf_zoom).apply {
            isVisible = true
            title = getString(R.string.pdf_zoom_at, pdfZoomPercent)
            setOnMenuItemClickListener { askForPdfZoom(); true }
        }
        toolbar.menu.findItem(R.id.action_pdf_properties).apply {
            isVisible = true
            setOnMenuItemClickListener {
                val known = pdfPropertiesFields
                if (known != null && pdfSizeBytes < 0) {
                    offMain({ total: Long ->
                        pdfSizeBytes = total
                        showPdfProperties(known)
                    }) { app -> documentLength(app, uri) }
                } else if (known != null) {
                    showPdfProperties(known)
                } else {
                    propertiesAsked = true
                    if (pdfSizeBytes < 0) {
                        offMain({ total: Long -> pdfSizeBytes = total }) { app ->
                            documentLength(app, uri)
                        }
                    }
                    channel.tell(PortCommand.pdfProperties())
                }
                true
            }
        }
        setUpSelectionBar()
    }

    /**
     * Zoom as PDF Viewer's menu row has it: minus, the current percentage
     * (tap for a custom one), plus, stepping the presets either way and
     * stopping at the ends. The presets themselves are listed under the row.
     */
    private fun askForPdfZoom() {
        val themed = nightChrome.dialogs
        val dp = resources.displayMetrics.density
        val presets = PdfFeatures.ZOOM_PRESETS
        val labels = presets.map { getString(R.string.scroll_position, it) }
        val list = android.widget.ListView(themed).apply {
            adapter = android.widget.ArrayAdapter(
                themed, android.R.layout.simple_list_item_single_choice, labels
            )
            choiceMode = android.widget.ListView.CHOICE_MODE_SINGLE
            setItemChecked(presets.indexOfFirst { it == pdfZoomPercent }, true)
        }
        val percent = android.widget.Button(themed).apply {
            text = getString(R.string.scroll_position, pdfZoomPercent)
            contentDescription = getString(R.string.pdf_zoom_custom)
            minHeight = (48 * dp).toInt()
        }
        val minus = android.widget.Button(themed).apply {
            text = "\u2212"
            contentDescription = getString(R.string.pdf_zoom_out)
            minHeight = (48 * dp).toInt()
            isEnabled = PdfFeatures.zoomBelow(pdfZoomPercent) != null
        }
        val plus = android.widget.Button(themed).apply {
            text = "+"
            contentDescription = getString(R.string.pdf_zoom_in)
            minHeight = (48 * dp).toInt()
            isEnabled = PdfFeatures.zoomAbove(pdfZoomPercent) != null
        }
        val row = android.widget.LinearLayout(themed).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
            addView(minus)
            addView(percent)
            addView(plus)
        }
        val box = android.widget.LinearLayout(themed).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(row)
            addView(
                list,
                android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    (320 * dp).toInt(),
                )
            )
        }
        val dialog = DialogBuilder(themed)
            .setTitle(R.string.pdf_zoom)
            .setView(box)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        fun step(to: Int?) {
            if (to == null) return
            channel.tell(PortCommand.pdfZoom(to))
            dialog.dismiss()
        }
        minus.setOnClickListener { step(PdfFeatures.zoomBelow(pdfZoomPercent)) }
        plus.setOnClickListener { step(PdfFeatures.zoomAbove(pdfZoomPercent)) }
        percent.setOnClickListener {
            dialog.dismiss()
            askForCustomPdfZoom()
        }
        list.setOnItemClickListener { _, _, which, _ -> step(presets[which]) }
        pdfDialogOpen = "zoom"
        dialog.setOnDismissListener {
            if (pdfDialogOpen == "zoom") pdfDialogOpen = null
        }
        dialog.show()
    }

    private fun askForCustomPdfZoom(restoredText: String? = null) {
        val themed = nightChrome.dialogs
        val entry = android.widget.EditText(themed).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
            hint = getString(R.string.pdf_zoom)
            minHeight = (48 * resources.displayMetrics.density).toInt()
            setText(restoredText ?: pdfZoomPercent.toString())
            setSelection(text.length)
            requestFocus()
        }
        val inset = resources.getDimensionPixelSize(R.dimen.field_box_inset)
        val dialog = DialogBuilder(themed)
            .setTitle(R.string.pdf_zoom)
            .setMessage(
                getString(R.string.pdf_zoom_range, PdfFeatures.ZOOM_LEAST, PdfFeatures.ZOOM_MOST)
            )
            .setView(fieldHolder(themed, entry))
            .setBackgroundInsetTop(inset)
            .setBackgroundInsetBottom(inset)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.window?.setSoftInputMode(
            android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
        )
        pdfDialogOpen = "custom"
        pdfDialogText = entry.text.toString()
        entry.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                pdfDialogText = s?.toString()
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        dialog.setOnDismissListener {
            if (pdfDialogOpen == "custom") {
                pdfDialogOpen = null
                pdfDialogText = null
            }
        }
        dialog.show()
        val go = {
            val percent = PdfFeatures.typedZoom(entry.text.toString())
            if (percent == null) {
                entry.error = getString(
                    R.string.pdf_zoom_out_of_range, PdfFeatures.ZOOM_LEAST, PdfFeatures.ZOOM_MOST
                )
            } else {
                channel.tell(PortCommand.pdfZoom(percent))
                dialog.dismiss()
            }
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { go() }
        entry.setOnEditorActionListener { _, _, _ -> go(); true }
    }

    /**
     * The properties dialog as PDF Viewer has it: file name, file size, pages,
     * then the metadata in its order, a dash where the file says nothing, an
     * unreadable date named as one.
     */
    private fun showPdfProperties(fields: List<Pair<String, String>>) {
        val byKey = fields.toMap()
        val dash = "-"
        val pages = if (readout.pageTotal > 0) readout.pageTotal
            else byKey["Pages"]?.toIntOrNull() ?: 0
        val rows = ArrayList<Pair<String, String>>()
        rows += getString(R.string.pdf_property_file) to pdfName.ifEmpty { dash }
        rows += getString(R.string.pdf_property_size) to
            if (pdfSizeBytes >= 0) Formatter.formatFileSize(this, pdfSizeBytes)
            else getString(R.string.pdf_property_unknown_size)
        rows += getString(R.string.pdf_property_pages) to
            if (pages > 0) pages.toString() else dash
        val named = listOf(
            "Title" to R.string.pdf_property_title,
            "Author" to R.string.pdf_property_author,
            "Subject" to R.string.pdf_property_subject,
            "Keywords" to R.string.pdf_property_keywords,
            "CreationDate" to R.string.pdf_property_created,
            "ModDate" to R.string.pdf_property_modified,
            "Producer" to R.string.pdf_property_producer,
            "Creator" to R.string.pdf_property_creator,
            "PDFFormatVersion" to R.string.pdf_property_version,
        )
        for ((key, label) in named) {
            val value = byKey[key]?.takeIf { it.isNotBlank() }
            val shown = when {
                value == null -> dash
                key.endsWith("Date") -> PdfFeatures.pdfDateWords(
                    value, invalid = getString(R.string.pdf_property_invalid_date)
                )
                else -> value
            }
            rows += getString(label) to shown
        }
        val failed = fields.isEmpty()
        val dialog = DialogBuilder(nightChrome.dialogs)
            .setTitle(
                if (failed) R.string.pdf_properties_failed else R.string.pdf_properties
            )
            .setMessage(
                if (failed) null
                else rows.joinToString("\n\n") { "${it.first}:\n${it.second}" }
            )
            .setPositiveButton(android.R.string.ok, null)
            .create()
        pdfDialogOpen = "properties"
        dialog.setOnDismissListener {
            if (pdfDialogOpen == "properties") pdfDialogOpen = null
        }
        dialog.show()
    }

    private fun setUpSelectionBar() {
        findViewById<View>(R.id.selectionCopy)?.setOnClickListener {
            if (selectionText.isEmpty()) return@setOnClickListener
            val clipboard = getSystemService(ClipboardManager::class.java)
            val copied = runCatching {
                clipboard?.setPrimaryClip(ClipData.newPlainText("Reader", selectionText))
                clipboard != null
            }.getOrDefault(false)
            if (copied) {
                Toast.makeText(
                    this,
                    if (selectionTruncated) R.string.selection_truncated
                    else R.string.selection_copied,
                    Toast.LENGTH_LONG,
                ).show()
            }
            // Copy puts the selection away, as PDF Viewer's does
            channel.tell(PortCommand.clearSelection())
            hideSelectionBar()
        }
        findViewById<View>(R.id.selectionCopyAll)?.setOnClickListener {
            channel.tell(PortCommand.pdfCopyAll())
        }
        findViewById<View>(R.id.selectionClose)?.setOnClickListener {
            channel.tell(PortCommand.clearSelection())
            hideSelectionBar()
        }
    }

    private fun showSelectionBar() {
        val bar = findViewById<View>(R.id.selectionBar) ?: return
        findViewById<TextView>(R.id.selectionTitle)?.text =
            if (selectionTruncated) getString(R.string.selection_truncated)
            else getString(R.string.selection_title)
        bar.visibility = View.VISIBLE
        documentChrome?.selecting(true)
    }

    private fun hideSelectionBar() {
        selectionText = ""
        selectionTruncated = false
        findViewById<View>(R.id.selectionBar)?.visibility = View.GONE
        documentChrome?.selecting(false)
    }

    /**
     * The union-app actions Karn asked for: Edit for text kinds (read.me),
     * Present for slides and PDF (Decks and PDF Viewer), First and Last page,
     * Copy all text, Open in browser for HTML, Export slide as image.
     */
    private fun setUpUnionActions(
        toolbar: MaterialToolbar,
        kind: FileKind,
        uri: Uri,
        name: String,
        ext: String,
        mime: String?
    ) {
        // A deck however it is drawn: .pptx slides, or the slide outline of a
        // legacy PowerPoint or OpenDocument presentation
        val deck = kind == FileKind.PPTX ||
            (kind == FileKind.PROSE && FileKind.isDeckOutline(ext, mime))
        val editable = kind == FileKind.TEXT || kind == FileKind.MD ||
            kind == FileKind.HTML || (kind == FileKind.XLSX && ext in setOf("csv", "tsv"))
        toolbar.menu.findItem(R.id.action_edit).apply {
            isVisible = editable && !ArchiveProvider.isEntry(this@ViewerActivity, uri)
            setOnMenuItemClickListener {
                startActivity(EditorActivity.intent(this@ViewerActivity, uri, name))
                true
            }
        }
        val presentable = deck || kind == FileKind.PDF
        toolbar.menu.findItem(R.id.action_present).apply {
            isVisible = presentable && webView != null
            setOnMenuItemClickListener {
                val start = if (kind == FileKind.PDF)
                    (readout.pageAt - 1).coerceAtLeast(0) else -1
                enterPresent(deck, start)
                true
            }
        }
        toolbar.menu.findItem(R.id.action_export_image).apply {
            isVisible = deck && webView != null
            setOnMenuItemClickListener { exportSlidesDialog(name); true }
        }
        toolbar.menu.findItem(R.id.action_open_another).apply {
            isVisible = deck && webView != null
            setOnMenuItemClickListener { openAnotherFile(); true }
        }
        if (deck && webView != null) setUpDeckControls(toolbar)
        toolbar.menu.findItem(R.id.action_prev_slide).apply {
            isVisible = deck && webView != null
            setOnMenuItemClickListener {
                webView?.evaluateJavascript(
                    "window.vwGoSlide && vwGoSlide(vwCurrentSlide()-1)", null)
                true
            }
        }
        toolbar.menu.findItem(R.id.action_next_slide).apply {
            isVisible = deck && webView != null
            setOnMenuItemClickListener {
                webView?.evaluateJavascript(
                    "window.vwGoSlide && vwGoSlide(vwCurrentSlide()+1)", null)
                true
            }
        }
        toolbar.menu.findItem(R.id.action_zoom_percent).apply {
            // The control bar carries Decks' zoom buttons and percent label
            isVisible = false
            setOnMenuItemClickListener { zoomDialog(); true }
        }
        val paged = kind == FileKind.PDF || kind == FileKind.DOCX || deck
        toolbar.menu.findItem(R.id.action_first_page).apply {
            isVisible = paged
            setOnMenuItemClickListener {
                channel.tell(PortCommand.goToPage(1))
                webView?.evaluateJavascript("window.scrollTo(0,0)", null)
                true
            }
        }
        toolbar.menu.findItem(R.id.action_last_page).apply {
            isVisible = paged
            setOnMenuItemClickListener {
                val total = readout.pageTotal
                if (total > 0) channel.tell(PortCommand.goToPage(total))
                webView?.evaluateJavascript(
                    "window.scrollTo(0,document.body.scrollHeight)", null
                )
                true
            }
        }
        toolbar.menu.findItem(R.id.action_copy_all).apply {
            isVisible = webView != null && kind != FileKind.IMAGE &&
                kind != FileKind.IMAGE_WEB && kind != FileKind.MODEL &&
                kind != FileKind.DRAWING && kind != FileKind.PLAYER &&
                kind != FileKind.UNSUPPORTED
            setOnMenuItemClickListener {
                // A PDF copies its pages' text, as PDF Viewer copies it; the
                // page extracts it, since only it holds every page
                if (kind == FileKind.PDF) channel.tell(PortCommand.pdfCopyAll())
                else copyAllText()
                true
            }
        }
        val codeView = kind == FileKind.TEXT || kind == FileKind.MD || kind == FileKind.HTML
        toolbar.menu.findItem(R.id.action_wrap_code).apply {
            isVisible = codeView
            isChecked = Settings.wrapCodeLines(this@ViewerActivity)
            setOnMenuItemClickListener {
                Settings.setWrapCodeLines(this@ViewerActivity, !it.isChecked)
                recreate()
                true
            }
        }
        toolbar.menu.findItem(R.id.action_code_lines).apply {
            isVisible = kind == FileKind.TEXT
            isChecked = Settings.codeLineNumbers(this@ViewerActivity)
            setOnMenuItemClickListener {
                Settings.setCodeLineNumbers(this@ViewerActivity, !it.isChecked)
                recreate()
                true
            }
        }
        toolbar.menu.findItem(R.id.action_full_screen).apply {
            isVisible = webView != null
            isChecked = fullScreenReading
            setOnMenuItemClickListener {
                setFullScreenReading(!fullScreenReading)
                it.isChecked = fullScreenReading
                true
            }
        }
        toolbar.menu.findItem(R.id.action_html_tabs).apply {
            isVisible = kind == FileKind.HTML
            setOnMenuItemClickListener {
                android.app.AlertDialog.Builder(this@ViewerActivity)
                    .setTitle(R.string.html_tabs)
                    .setItems(arrayOf("Code", "Preview", "Browser")) { _, which ->
                        when (which) {
                            0 -> if (!asTextAsked) {
                                asTextAsked = true
                                recreate()
                            }
                            1 -> if (asTextAsked) {
                                asTextAsked = false
                                recreate()
                            }
                            2 -> toolbar.menu.findItem(R.id.action_open_browser)
                                ?.let { item ->
                                    item.isVisible = true
                                    // Reuse the Browser action exactly as wired
                                    val out = outgoingUri(uri)
                                    if (out != null) {
                                        val view = Intent(Intent.ACTION_VIEW)
                                            .setDataAndType(out, "text/html")
                                            .addCategory(Intent.CATEGORY_BROWSABLE)
                                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        runCatching { startActivity(view) }
                                    }
                                }
                        }
                    }
                    .show()
                true
            }
        }
        toolbar.menu.findItem(R.id.action_open_browser).apply {
            isVisible = kind == FileKind.HTML
            setOnMenuItemClickListener {
                val out = outgoingUri(uri)
                if (out == null) {
                    Toast.makeText(this@ViewerActivity, R.string.no_browser, Toast.LENGTH_SHORT)
                        .show()
                    return@setOnMenuItemClickListener true
                }
                val view = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(out, "text/html")
                    .addCategory(Intent.CATEGORY_BROWSABLE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                runCatching { startActivity(view) }.onFailure {
                    Toast.makeText(this@ViewerActivity, R.string.no_browser, Toast.LENGTH_SHORT)
                        .show()
                }
                true
            }
        }
    }

    /** Whether the deck control bar's poll is running. */
    private var deckControlsOn = false

    /**
     * Decks' viewer header status and bottom controls for a deck: the
     * slide count (or the partial-render warning) under the file name,
     * previous and next slide buttons disabled at the ends, the count
     * between them, and zoom out, the percent and zoom in. The page is
     * asked where it stands, as Present is polled, so scrolling, a pinch
     * and the buttons all keep the bar true.
     */
    private fun setUpDeckControls(toolbar: MaterialToolbar) {
        val bar = findViewById<View>(R.id.deckControls) ?: return
        bar.visibility = View.VISIBLE
        toolbar.subtitle = "Opening local file"
        webView?.evaluateJavascript("window.vwNativeControls = true", null)
        findViewById<View>(R.id.deckPrev)?.setOnClickListener {
            webView?.evaluateJavascript(
                "window.vwGoSlide && vwGoSlide(vwCurrentSlide()-1)", null)
        }
        findViewById<View>(R.id.deckNext)?.setOnClickListener {
            webView?.evaluateJavascript(
                "window.vwGoSlide && vwGoSlide(vwCurrentSlide()+1)", null)
        }
        findViewById<View>(R.id.deckZoomOut)?.setOnClickListener {
            webView?.evaluateJavascript("window.vwZoomStep && vwZoomStep(-10)", null)
        }
        findViewById<View>(R.id.deckZoomIn)?.setOnClickListener {
            webView?.evaluateJavascript("window.vwZoomStep && vwZoomStep(10)", null)
        }
        if (deckControlsOn) return
        deckControlsOn = true
        fun poll() {
            if (!deckControlsOn || isFinishing) return
            val view = webView ?: return
            view.postDelayed({
                if (!deckControlsOn || isFinishing) return@postDelayed
                view.evaluateJavascript(
                    "window.vwDeckState ? vwDeckState() : ''"
                ) { raw ->
                    val state = runCatching {
                        org.json.JSONObject(org.json.JSONArray("[$raw]").getString(0))
                    }.getOrNull()
                    if (state != null && deckControlsOn) {
                        val at = state.optInt("at")
                        val count = state.optInt("count")
                        val zoom = state.optInt("zoom", 100)
                        val missing = state.optInt("missing")
                        zoomPct = zoom
                        findViewById<TextView>(R.id.deckIndicator)?.text =
                            "${minOf(at + 1, maxOf(count, 1))} / $count"
                        // The label counts a pinch too; zoomPct stays
                        // the buttons' value Present and Export restore
                        val label = state.optInt("label", zoom)
                        findViewById<TextView>(R.id.deckZoomLabel)?.text = "$label%"
                        val prevOn = at > 0
                        val nextOn = count > 0 && at < count - 1
                        findViewById<View>(R.id.deckPrev)?.isEnabled = prevOn
                        findViewById<View>(R.id.deckNext)?.isEnabled = nextOn
                        toolbar.menu.findItem(R.id.action_prev_slide)?.isEnabled = prevOn
                        toolbar.menu.findItem(R.id.action_next_slide)?.isEnabled = nextOn
                        if (count > 0) {
                            toolbar.subtitle = if (missing > 0) {
                                "Some slide content could not be rendered"
                            } else {
                                "$count slide${if (count == 1) "" else "s"}"
                            }
                        }
                    }
                    poll()
                }
            }, 400)
        }
        poll()
    }

    /**
     * Present over the whole screen, exactly as Decks presents a deck and
     * PDF Viewer a PDF: no title bar, no status or navigation bar, the
     * screen kept on, a deck turned to sensor landscape and a PDF to the
     * way round its page is. The page clones the slide or page onto its
     * black stage (present.js); this side owns the chrome around it, and
     * puts every bit of it back on exit.
     */
    private fun enterPresent(deck: Boolean, start: Int) {
        val view = webView ?: return
        if (presenting) return
        presenting = true
        presentDeck = deck
        orientationBeforePresent = requestedOrientation
        presentBackCallback.isEnabled = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // A pinch left zoomed in would crop the stage, and a pinch while
        // presenting would cut the slide; Decks does not zoom at all here.
        // The pinch is put back on exit, with the deck's own zoom.
        scaleBeforePresent = @Suppress("DEPRECATION") view.scale
        view.zoomBy(0.02f)
        findViewById<View>(R.id.deckControls)?.visibility = View.GONE
        view.settings.setSupportZoom(false)
        doubleTapZoom?.cancel()
        hideSelectionBar()
        readout.fader.hideNow()
        findViewById<View>(R.id.fastScrollTrack)?.visibility = View.INVISIBLE
        findViewById<View>(R.id.fastScrollThumb)?.visibility = View.INVISIBLE
        val chrome = documentChrome
        if (chrome != null) {
            chrome.presenting(true)
        } else {
            findViewById<View>(R.id.toolbar)?.visibility = View.GONE
            findViewById<View>(R.id.searchBar)?.visibility = View.GONE
            findViewById<View>(R.id.saveProgress)?.visibility = View.GONE
            val bars = WindowCompat.getInsetsController(window, window.decorView)
            bars.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        if (deck) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        view.evaluateJavascript("window.vwPresent ? vwPresent($start) : 0") { raw ->
            if (presenting && (raw == null || raw == "0" || raw == "null")) {
                leavePresent()
                Toast.makeText(this, "Nothing to present", Toast.LENGTH_SHORT).show()
            }
        }
        watchPresent()
    }

    /** The chrome back as it was, once the page says Present has left. */
    private fun leavePresent() {
        if (!presenting) return
        presenting = false
        presentBackCallback.isEnabled = false
        requestedOrientation = orientationBeforePresent
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        webView?.settings?.setSupportZoom(true)
        if (presentDeck) {
            findViewById<View>(R.id.deckControls)?.visibility = View.VISIBLE
            val view = webView
            if (view != null && scaleBeforePresent > 0f) {
                val now = @Suppress("DEPRECATION") view.scale
                if (now > 0f && now != scaleBeforePresent) {
                    view.zoomBy((scaleBeforePresent / now).coerceIn(0.02f, 50f))
                }
            }
            scaleBeforePresent = 0f
        }
        val chrome = documentChrome
        if (chrome != null) {
            chrome.presenting(false)
        } else {
            findViewById<View>(R.id.toolbar)?.visibility = View.VISIBLE
            WindowCompat.getInsetsController(window, window.decorView)
                .show(WindowInsetsCompat.Type.systemBars())
        }
        readout.show()
        fastScroll.sync()
    }

    /**
     * While presenting, ask the page where it stands (polled, no bridge):
     * a PDF turns to its page's way round as pages of another shape are
     * stepped to, and Exit or a double tap there ends it here too.
     */
    private fun watchPresent() {
        val view = webView ?: return
        fun poll() {
            if (!presenting || isFinishing) return
            view.postDelayed({
                if (!presenting || isFinishing) return@postDelayed
                view.evaluateJavascript(
                    "window.vwPresentState ? vwPresentState() : ''"
                ) { raw ->
                    if (!presenting) return@evaluateJavascript
                    val state = runCatching {
                        org.json.JSONObject(
                            org.json.JSONArray("[$raw]").getString(0)
                        )
                    }.getOrNull()
                    if (state == null || !state.optBoolean("active")) {
                        leavePresent()
                        return@evaluateJavascript
                    }
                    if (!presentDeck) {
                        val w = state.optInt("w")
                        val h = state.optInt("h")
                        if (w > 0 && h > 0) {
                            requestedOrientation = if (w > h)
                                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        }
                    }
                    poll()
                }
            }, 400)
        }
        poll()
    }

    /** Row 53: immersive reading, top and navigation bars hidden until toggled back. */
    private fun setFullScreenReading(on: Boolean) {
        fullScreenReading = on
        fullScreenBackCallback.isEnabled = on
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        if (on) {
            findViewById<View>(R.id.toolbar)?.visibility = View.GONE
            bars.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
            Toast.makeText(this, "Full screen on. Back leaves it.", Toast.LENGTH_SHORT)
                .show()
        } else {
            findViewById<View>(R.id.toolbar)?.visibility = View.VISIBLE
            bars.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun copyAllText() {
        val uri = documentUri
        val ext = FileKind.extOf(
            findViewById<MaterialToolbar>(R.id.toolbar)?.title?.toString().orEmpty()
        )
        val textLike = ext in setOf(
            "txt", "md", "markdown", "mdx", "mkd", "csv", "tsv", "html", "htm",
            "json", "xml", "log", "kt", "java", "py", "js", "ts", "css", "sh",
            "c", "cpp", "h", "rs", "go", "rb", "php", "sql", "yaml", "yml", "toml"
        )
        if (uri != null && textLike && !ArchiveProvider.isEntry(this, uri)) {
            Thread {
                val whole = runCatching {
                    contentResolver.openInputStream(uri)?.use { input ->
                        val bytes = input.readBytes()
                        if (bytes.size > 12 * 1024 * 1024) null
                        else String(bytes, Charsets.UTF_8)
                    }
                }.getOrNull()
                runOnUiThread {
                    if (!whole.isNullOrBlank() && !whole.contains('\u0000')) {
                        val clipboard = getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(
                            ClipData.newPlainText("Reader", whole)
                        )
                        Toast.makeText(this, R.string.copied_all, Toast.LENGTH_SHORT)
                            .show()
                    } else {
                        copyDrawnText()
                    }
                }
            }.start()
            return
        }
        copyDrawnText()
    }

    private fun copyDrawnText() {
        webView?.evaluateJavascript(
            "(document.body ? document.body.innerText : '')"
        ) { raw ->
            val text = runCatching {
                org.json.JSONArray("[$raw]").getString(0)
            }.getOrDefault("")
            if (text.isNotBlank()) {
                val clipboard = getSystemService(ClipboardManager::class.java)
                val copied = runCatching {
                    clipboard?.setPrimaryClip(ClipData.newPlainText("Reader", text))
                    clipboard != null
                }.getOrDefault(false)
                if (copied) {
                    Toast.makeText(this, R.string.copied_all, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private var zoomPct = 100
    private fun zoomDialog() {
        val options = arrayOf("50%", "75%", "100%", "125%", "150%", "200%", "300%")
        android.app.AlertDialog.Builder(this).setTitle("Zoom $zoomPct%")
            .setItems(options) { _, which ->
                zoomPct = options[which].removeSuffix("%").toInt()
                webView?.evaluateJavascript("window.vwZoom && vwZoom($zoomPct)", null)
                Toast.makeText(this, "Zoom $zoomPct%", Toast.LENGTH_SHORT).show()
            }.show()
    }

    /**
     * Decks export: its sheet (format cards, chip grid, Select all / Clear
     * selection, "N of M selected"), then the opaque cover while slides
     * are captured, the sheet's bar mirroring it, and the sheet standing
     * again with the result when the cover closes. The same sheet serves
     * a .pptx deck and a legacy PowerPoint or OpenDocument outline, whose
     * slides present.js counts the same way.
     */
    private fun exportSlidesDialog(name: String) {
        val view = webView ?: return
        view.evaluateJavascript("window.vwSlideCount ? vwSlideCount() : 0") { raw ->
            val total = raw?.toIntOrNull() ?: 0
            if (total <= 0) {
                Toast.makeText(this, "No slides found", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }
            lateinit var sheet: ExportSheet
            sheet = ExportSheet(this, total) { fmt, picked ->
                runExport(name, fmt, picked, total, sheet)
            }
            sheet.show()
        }
    }

    internal fun parseSlideRange(spec: String, total: Int): List<Int> {
        val out = sortedSetOf<Int>()
        for (part in spec.split(',')) {
            val bits = part.trim().split('-')
            val a = bits.getOrNull(0)?.trim()?.toIntOrNull() ?: continue
            val b = bits.getOrNull(1)?.trim()?.toIntOrNull() ?: a
            val lo = minOf(a, b).coerceIn(1, total); val hi = maxOf(a, b).coerceIn(1, total)
            for (n in lo..hi) out.add(n - 1)
        }
        return out.toList()
    }

    private fun runExport(
        name: String, fmt: Int, slides: List<Int>, total: Int,
        sheet: ExportSheet,
    ) {
        val view = webView ?: return
        val formatName = listOf("PNG", "JPG", "PDF")[fmt.coerceIn(0, 2)]
        val folder = exportFolderName(name)
        var cancelled = false
        var done = 0
        var restoreSlide = -1
        var restoreZoom = zoomPct
        // The opaque cover stands before the first slide is stood on the
        // export stage, so no slide ever flashes over the sheet, as in
        // Decks; the sheet hides under it and its bar mirrors the cover
        lateinit var overlay: ExportOverlay
        overlay = ExportOverlay(this, onCancel = { cancelled = true }, onClose = {
            sheet.show()
        })
        sheet.setProgress(0, 0, slides.size, "Preparing $formatName export…")
        overlay.show(formatName, slides.size, total)
        sheet.hide()
        val pdf = if (fmt == 2) android.graphics.pdf.PdfDocument() else null
        var pdfPages = 0

        fun finish(ok: Boolean, message: String) {
            view.evaluateJavascript("window.vwExportDone && vwExportDone()", null)
            // The deck back where Export was opened from, slide and zoom,
            // under the cover so restoring it is never seen either
            view.evaluateJavascript("window.vwZoom && vwZoom($restoreZoom)", null)
            if (restoreSlide >= 0) {
                view.evaluateJavascript(
                    "window.vwGoSlide && vwGoSlide($restoreSlide, true)", null)
            }
            sheet.setProgress(if (ok) 1 else 2, done, slides.size, message)
            overlay.finish(ok, message)
        }

        fun stopped(reason: String) {
            pdf?.close()
            finish(false, exportStoppedMessage(fmt, done, reason))
        }

        fun step(index: Int) {
            if (cancelled) {
                pdf?.close()
                finish(false, exportCancelledMessage(fmt, done, folder))
                return
            }
            if (index >= slides.size) {
                if (pdf != null) {
                    Thread {
                        val ok = runCatching {
                            saveDownload(exportPdfName(name), "application/pdf",
                                "Download/Decks") { out -> pdf.writeTo(out) }
                        }.getOrDefault(false)
                        pdf.close()
                        runOnUiThread {
                            if (ok) finish(true, exportDoneMessage(fmt, done, folder))
                            else stopped("Could not save the PDF")
                        }
                    }.start()
                } else finish(done > 0, exportDoneMessage(fmt, done, folder))
                return
            }
            val slide = slides[index]
            val message = "Exporting $formatName · slide ${slide + 1} of $total"
            overlay.update(index + 1, slides.size, message)
            sheet.setProgress(0, index + 1, slides.size, message)

            // Decks finds the rendered slide, waits and looks again if it
            // is not there yet, and gives the capture 15 seconds; a slide
            // that cannot be captured stops the export with the count
            // saved so far, it is never skipped in silence
            val deadline = System.currentTimeMillis() + 15_000
            fun capture() {
                if (cancelled) { step(index); return }
                if (System.currentTimeMillis() > deadline) {
                    stopped("Timed out while capturing the slide")
                    return
                }
                view.evaluateJavascript(
                    "(window.vwExportReady ? 1 : 0) + '|' +" +
                        "(window.vwSlideRect ? vwSlideRect($slide) : '') + '|' +" +
                        "(window.vwSlideText ? vwSlideText($slide) : '[]')"
                ) { combined ->
                    val parts = (combined ?: "").trim('"').split("|", limit = 3)
                    val ready = parts.getOrNull(0) == "1"
                    val rect = parts.getOrNull(1)?.split(",")
                        ?.mapNotNull { it.toDoubleOrNull() }
                    if (!ready || rect == null || rect.size != 6 ||
                        rect[2] <= 0 || rect[3] <= 0 || rect[4] <= 0
                    ) {
                        view.postDelayed({ capture() }, 120)
                        return@evaluateJavascript
                    }
                    val rawText = parts.getOrNull(2)?.let { "\"$it\"" }
                    val (drawWidth, drawHeight) = exportBitmapSize(
                        view.width, view.height, 100)
                    val full = android.graphics.Bitmap.createBitmap(
                        drawWidth, drawHeight, android.graphics.Bitmap.Config.ARGB_8888)
                    android.graphics.Canvas(full).apply {
                        scale(drawWidth.toFloat() / view.width,
                            drawHeight.toFloat() / view.height)
                        view.draw(this)
                    }
                    val sx = drawWidth / rect[4]; val sy = drawHeight / rect[5]
                    val x = (rect[0] * sx).toInt().coerceIn(0, drawWidth - 1)
                    val y = (rect[1] * sy).toInt().coerceIn(0, drawHeight - 1)
                    val w = (rect[2] * sx).toInt().coerceIn(1, drawWidth - x)
                    val h = (rect[3] * sy).toInt().coerceIn(1, drawHeight - y)
                    val bitmap = android.graphics.Bitmap.createBitmap(full, x, y, w, h)
                    Thread {
                        val result = runCatching {
                            when (fmt) {
                                0 -> saveDownload(
                                    "${slide + 1}.png", "image/png",
                                    exportImagePath(name, slide, "png")
                                        .substringBeforeLast('/')) { out ->
                                    bitmap.compress(
                                        android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                                }
                                1 -> saveDownload(
                                    "${slide + 1}.jpg", "image/jpeg",
                                    exportImagePath(name, slide, "jpg")
                                        .substringBeforeLast('/')) { out ->
                                    bitmap.compress(
                                        android.graphics.Bitmap.CompressFormat.JPEG, 92, out)
                                }
                                else -> {
                                    // Decks' page: 960 points wide, the
                                    // slide's picture fitted whole on it
                                    val (pageWidth, pageHeight) =
                                        exportPdfPageSize(bitmap.width, bitmap.height)
                                    val page = pdf!!.startPage(
                                        android.graphics.pdf.PdfDocument.PageInfo
                                            .Builder(pageWidth, pageHeight, ++pdfPages)
                                            .create())
                                    page.canvas.drawBitmap(
                                        bitmap, null,
                                        android.graphics.RectF(
                                            0f, 0f,
                                            pageWidth.toFloat(), pageHeight.toFloat()),
                                        android.graphics.Paint(
                                            android.graphics.Paint.FILTER_BITMAP_FLAG))
                                    drawSelectableText(
                                        page.canvas, pageWidth, pageHeight, rawText)
                                    pdf.finishPage(page)
                                    true
                                }
                            }
                        }
                        if (bitmap !== full) full.recycle()
                        bitmap.recycle()
                        runOnUiThread {
                            val ok = result.getOrDefault(false)
                            if (ok) {
                                done++
                                step(index + 1)
                            } else {
                                stopped(
                                    result.exceptionOrNull()?.message
                                        ?: "Could not save this slide")
                            }
                        }
                    }.start()
                }
            }
            view.evaluateJavascript("window.vwExportShow && vwExportShow($slide)") {
                capture()
            }
        }
        view.evaluateJavascript(
            "(window.vwCurrentSlide ? vwCurrentSlide() : -1) + ',' +" +
                "(window.vwZoomValue ? vwZoomValue() : 100)"
        ) { raw ->
            val parts = (raw ?: "").trim('"').split(',')
            restoreSlide = parts.getOrNull(0)?.toIntOrNull() ?: -1
            restoreZoom = parts.getOrNull(1)?.toIntOrNull() ?: zoomPct
            step(0)
        }
    }

    /**
     * The selectable text over an exported slide's picture, as Decks draws
     * it: one run per word at alpha 1/255, invisible over the picture but
     * selectable, copyable and searchable. present.js gives each word's
     * exact visual box, its effective size and its baseline, all as
     * fractions of the slide; each word's width is fitted exactly with
     * textScaleX so the selection highlight sits on the visible word, not
     * beside it. The trailing-space flag draws a space after the word,
     * unmeasured, so copied text keeps its word breaks.
     */
    private fun drawSelectableText(
        canvas: android.graphics.Canvas,
        pageWidth: Int,
        pageHeight: Int,
        rawText: String?
    ) {
        val json = runCatching {
            org.json.JSONArray("[$rawText]").getString(0)
        }.getOrDefault("[]")
        val words = runCatching { org.json.JSONArray(json) }.getOrNull() ?: return
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            alpha = 1
        }
        for (i in 0 until minOf(words.length(), 1200)) {
            val word = words.optJSONObject(i) ?: continue
            val text = word.optString("t").trim(); if (text.isEmpty()) continue
            val x = (word.optDouble("x") * pageWidth).toFloat()
            val y = (word.optDouble("y") * pageHeight).toFloat()
            val w = (word.optDouble("w") * pageWidth).toFloat()
            val h = (word.optDouble("h") * pageHeight).toFloat()
            val size = (word.optDouble("s") * pageHeight).toFloat()
            if (w <= 0f || h <= 0f || size <= 0f) continue
            // Decks holds the size to 300 on its 960-wide page
            paint.textSize = size.coerceIn(2f, 300f)
            paint.textScaleX = wordWidthScale(paint.measureText(text), w)
            val baselineOffset = (word.optDouble("b") * pageHeight).toFloat()
            val baseline = if (baselineOffset > 0f) {
                y + baselineOffset
            } else {
                val metrics = paint.fontMetrics
                y + h / 2f - (metrics.ascent + metrics.descent) / 2f
            }
            val drawn = if (word.optInt("sp", 0) == 1) "$text " else text
            canvas.drawText(drawn, x, baseline, paint)
            paint.textScaleX = 1f
        }
    }

    /**
     * Writes an export where Decks writes it: Downloads/Decks, or the
     * presentation's folder under it for slide images. MediaStore on
     * Android 10 and newer, the public Downloads folder below it, as
     * Decks does; no storage permission either way.
     */
    private fun saveDownload(
        fileName: String,
        mime: String,
        relativePath: String,
        write: (java.io.OutputStream) -> Unit
    ): Boolean {
        val safeName = safePathPart(fileName, "slide.png")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(android.provider.MediaStore.Downloads.MIME_TYPE, mime)
                put(android.provider.MediaStore.Downloads.RELATIVE_PATH, relativePath)
                // Decks writes it pending, so no other app sees a
                // half-written slide image or PDF while it is saved
                put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
            }
            val target = contentResolver.insert(
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return false
            val written = runCatching {
                contentResolver.openOutputStream(target)?.use { write(it); true }
                    ?: false
            }.getOrDefault(false)
            if (!written) {
                runCatching { contentResolver.delete(target, null, null) }
                return false
            }
            val done = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Downloads.IS_PENDING, 0)
            }
            return runCatching {
                contentResolver.update(target, done, null, null) > 0
            }.getOrDefault(false)
        }
        @Suppress("DEPRECATION")
        val downloads = Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_DOWNLOADS)
        val directory = File(downloads, relativePath.removePrefix("Download/"))
        if (!directory.exists() && !directory.mkdirs()) return false
        return runCatching {
            java.io.FileOutputStream(File(directory, safeName)).use { write(it) }
            true
        }.getOrDefault(false)
    }

    /** Print, through Android's own print screen. Issue #45. */
    private fun setUpPrint(toolbar: MaterialToolbar, kind: FileKind, uri: Uri, name: String) {
        val item = toolbar.menu.findItem(R.id.action_print)
        val route = printRoute(kind)
        // A card saying the WebView is too old or isn't there has no document on it to print
        val blocked = webView == null || underFloorCard
        if (route == null || blocked || !packageManager.hasSystemFeature(PackageManager.FEATURE_PRINTING)) {
            item.isVisible = false
            return
        }
        item.isVisible = true
        item.setOnMenuItemClickListener {
            print(route, uri, name)
            true
        }
    }

    private fun print(route: PrintRoute, uri: Uri, name: String) {
        // A password-locked PDF prints as the file it is, as PDF Viewer prints
        // it: Android's print screen is given the bytes either way
        val job = printJobName(name)
        val adapter = when (route) {
            PrintRoute.FILE -> PdfPrintAdapter(contentResolver, uri, job)
            PrintRoute.PAGE -> webView?.createPrintDocumentAdapter(job)
        }
        val started = adapter != null && runCatching {
            checkNotNull(getSystemService(PrintManager::class.java)).print(job, adapter, null)
        }.isSuccess
        if (!started) Toast.makeText(this, R.string.print_failed, Toast.LENGTH_SHORT).show()
    }

    /**
     * Next file and Previous file, once the folder has been read, for a file from a folder added
     * in Gander. Issue #87. A document gets them in the menu, greyed at either end of the folder,
     * and a video or a track gets the player's own buttons. Nothing is offered for a file alone
     * in its folder, or one another app opened, which comes without its folder.
     */
    private fun findNeighbours(toolbar: MaterialToolbar, uri: Uri, kind: FileKind) {
        if (!DocumentsContract.isTreeUri(uri)) return
        val openedIn = intent.getStringExtra(EXTRA_FOLDER)
        offMain({ found: Neighbours? ->
            if (found == null || !found.any) return@offMain
            val back = found.previous?.let { doc -> { stepTo(uri, doc, forward = false) } }
            val on = found.next?.let { doc -> { stepTo(uri, doc, forward = true) } }
            if (kind == FileKind.PLAYER) {
                playerScreen?.stepsTo(back, on)
                return@offMain
            }
            for ((id, go) in listOf(R.id.action_next_file to on, R.id.action_previous_file to back)) {
                toolbar.menu.findItem(id)?.apply {
                    isVisible = true
                    isEnabled = go != null
                    setOnMenuItemClickListener {
                        go?.invoke()
                        true
                    }
                }
            }
        }) { app -> neighboursOf(app.contentResolver, uri, Settings.sortOrder(app), openedIn) }
    }

    /**
     * Opens [to], from the same folder as [from], in a viewer of its own in place of this one, so it
     * is read, routed and filed in Recents as any file opened from the folder is, and Back still
     * goes to the folder. It slides in from the side it lies on.
     */
    private fun stepTo(from: Uri, to: ChildDoc, forward: Boolean) {
        // A second tap lands before this viewer has gone, and would open a second one over the first
        if (isFinishing) return
        val target = runCatching { DocumentsContract.buildDocumentUriUsingTree(from, to.docId) }.getOrNull() ?: return
        startActivity(
            Intent()
                .setClassName(this, INTERNAL_VIEWER)
                .setData(target)
                .putExtra(EXTRA_FOLDER, intent.getStringExtra(EXTRA_FOLDER))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
        finish()
        // Still honoured for the start and finish just made. Its replacement, overrideActivityTransition,
        // is set by the viewer being opened, which would then have to be told which way it came from.
        @Suppress("DEPRECATION")
        overridePendingTransition(
            if (forward) R.anim.file_next_in else R.anim.file_previous_in,
            if (forward) R.anim.file_next_out else R.anim.file_previous_out,
        )
    }

    /**
     * What the page's card says the document could not be shown: Search, Night mode, Print, Go to
     * page, Contents and Text size go, as they do when the renderer goes, since each would act on a
     * document that is not there. Share, Save a copy and Show in file manager stay, as the file
     * itself is still there to hand on.
     */
    private fun onDocumentFailed() {
        if (documentFailed) return
        documentFailed = true
        search.close()
        takeDocumentControls()
    }

    /** Takes away the menu's document-only items, the page readout and the scroll thumb. */
    private fun takeDocumentControls() {
        val menu = findViewById<MaterialToolbar>(R.id.toolbar).menu
        for (id in DOCUMENT_ONLY_ACTIONS) menu.findItem(id)?.isVisible = false
        readout.pageAt = 0
        readout.pageTotal = 0
        hideSelectionBar()
        readout.fader.hideNow()
        fastScroll.turnOff()
        deckControlsOn = false
        findViewById<View>(R.id.deckControls)?.visibility = View.GONE
    }

    /**
     * Offers the file to the apps that open its type, for a file Gander could not show. Not to
     * Gander itself, for the reason Share gives.
     */
    private fun openInAnotherApp(uri: Uri, ext: String, mime: String?) {
        val outUri = outgoingUri(uri)
        if (outUri == null) {
            Toast.makeText(this, R.string.open_elsewhere_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(outUri, mime ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val chooser = Intent.createChooser(view, getString(R.string.open_elsewhere))
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(this, ViewerActivity::class.java)))
        runCatching { startActivity(chooser) }
            .onFailure { Toast.makeText(this, R.string.open_elsewhere_failed, Toast.LENGTH_SHORT).show() }
    }

    /**
     * [uri] as another app is handed it. Received content:// URIs go out with a read grant passed
     * along; our own file:// URIs (the shared-text temp file) go through the FileProvider.
     */
    private fun outgoingUri(uri: Uri): Uri? =
        if (uri.scheme == "content") uri
        else runCatching {
            FileProvider.getUriForFile(this, "$packageName.fileprovider", File(uri.path!!))
        }.getOrNull()

    private fun shareFile(uri: Uri, ext: String, mime: String?) {
        val shareUri = outgoingUri(uri)
        if (shareUri == null) {
            Toast.makeText(this, R.string.share_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val send = Intent(Intent.ACTION_SEND)
            .setType(mime ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*")
            .putExtra(Intent.EXTRA_STREAM, shareUri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // Not to Gander itself, as the home screen's share is not: a file from a zip or
        // the shared-text file would be turned away at the door (see INTERNAL_VIEWER),
        // which looks like a crash, and any other file is already open right here.
        val chooser = Intent.createChooser(send, getString(R.string.share_file))
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(this, ViewerActivity::class.java)))
        // Some Android versions refuse to delegate a tree-derived grant and
        // throw here rather than at read time
        runCatching { startActivity(chooser) }
            .onFailure { Toast.makeText(this, R.string.share_failed, Toast.LENGTH_SHORT).show() }
    }

    /**
     * The folder this document is in, for the Files app, or null where its provider has no place
     * on the phone's storage, which hides the menu item. The MediaStore lookup is here because it
     * needs a resolver; the rest is provider id string work in StorageUris.kt.
     */
    private fun containingFolder(uri: Uri): Uri? = parentDocUri(
        uri,
        Environment.getExternalStorageDirectory().absolutePath
    ) { mediaUri ->
        contentResolver.query(mediaUri, arrayOf("_data"), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }

    private fun openFolder(folder: Uri) {
        // The system Files app (and most file managers) handle VIEW on a
        // directory document; no grant needed, they have provider access
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(folder, DocumentsContract.Document.MIME_TYPE_DIR)
        runCatching { startActivity(view) }.onFailure {
            Toast.makeText(this, R.string.no_file_manager, Toast.LENGTH_SHORT).show()
        }
    }

    /** Gander's own end of the channel to the page, for every page that is given one. */
    private val channel = PageChannel()

    /** Search in the page on show. See [InPageSearch]. */
    private val search: InPageSearch by lazy {
        InPageSearch(
            this, channel, { webView },
            opened = {
                documentChrome?.searching(true)
                readout.fader.hideNow()
            },
            closed = { documentChrome?.searching(false) },
        )
    }

    /**
     * The night mode the page was loaded with, so a tap made before the channel exists
     * is not lost. setUpNightMode runs in onCreate and the port only arrives on page
     * finished; in between the item is tappable and there is nowhere to send it. The
     * preference is the truth, so the port corrects the page on the way up, the same
     * way openChannel replays a query typed too early.
     */
    private var loadedNight = false

    /** The PDF mode and rotation the page was loaded with, replayed as night mode is. */
    private var loadedPdfOnePage = false
    private var loadedPdfRotation = 0

    /**
     * Back while a book's page has something for it to do first: the place the reader was at
     * before a link took them to a note. And while a sheet has a cell selected, whose bar Back puts away before it leaves.
     * The page says when there is: see [PortMessage.Covered].
     *
     * Switched off as it fires rather than on the page's word that the thing has closed, so
     * a page that never answers cannot hold on to Back.
     */
    private val coverBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            isEnabled = false
            channel.tell(PortCommand.closeOver())
        }
    }

    /**
     * Presenting a deck or a PDF over the whole screen, as Decks and PDF
     * Viewer have it. While it is on, the title bar, the phone's bars, the
     * page pill and the scroll thumb all stay away, and Back stands the
     * Exit and count overlay up or puts it away instead of leaving.
     */
    internal var presenting = false
        private set

    /** Present was on when the process died: back into it once the page is ready. */
    private var presentToRestore = false
    private var presentDeck = false
    private var scaleBeforePresent = 0f
    private var orientationBeforePresent = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    private val presentBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            webView?.evaluateJavascript("window.vwPresentBack && vwPresentBack()", null)
        }
    }

    /**
     * Where a document's length and a PDF's page are looked up before the page loads, which
     * means asking its provider and, for the page, reading the start of the file, and where a
     * WebP or PNG is read for whether it moves. Tests swap in one that runs inline.
     */
    @androidx.annotation.VisibleForTesting
    internal var documentLoader: java.util.concurrent.Executor? = null

    /** The viewer's own parts, dark with a document in night mode. See [NightChrome]. */
    private val nightChrome by lazy { NightChrome(this) }

    /** Where in the document the reader is, and the page or place kept. See [PageReadout]. */
    @androidx.annotation.VisibleForTesting
    internal val readout: PageReadout by lazy {
        PageReadout(
            this, nightChrome, channel, { webView },
            searchOpen = { search.isOpen },
            dragging = { fastScroll.dragging },
            touchExploration = ::touchExplorationOn,
        )
    }

    private val accessibility: AccessibilityManager? by lazy {
        getSystemService(ACCESSIBILITY_SERVICE) as? AccessibilityManager
    }

    private fun touchExplorationOn(): Boolean =
        accessibility?.isTouchExplorationEnabled == true

    /**
     * Hands the page its end of the channel, see [PageChannel], and sends down it what was
     * asked for before it existed.
     */
    private fun openChannel(web: WebView, kind: FileKind) {
        if (!channel.open(web) { said -> heard(said, kind) }) return
        // Anything typed while there was nowhere to send it.
        if (search.pendingQuery.isNotEmpty()) channel.tell(PortCommand.query(search.pendingQuery))
        // And any night mode tapped in the same window. Compared against what the URL
        // carried rather than tracked as a flag, so any number of taps comes out right.
        if (Settings.night(this) != loadedNight) {
            loadedNight = Settings.night(this)
            channel.tell(PortCommand.nightMode(loadedNight))
        }
        if (kind == FileKind.PDF) {
            if (Settings.pdfOnePage(this) != loadedPdfOnePage) {
                loadedPdfOnePage = Settings.pdfOnePage(this)
                channel.tell(PortCommand.pdfOnePage(loadedPdfOnePage))
            }
            if (Settings.pdfRotation(this) != loadedPdfRotation) {
                loadedPdfRotation = Settings.pdfRotation(this)
                channel.tell(PortCommand.pdfRotation(loadedPdfRotation))
            }
        }
        // And the title bar as it is now, which may not be as the URL had it
        documentChrome?.replay()
    }

    /** What the page on show, a [kind], said over the channel. */
    private fun heard(said: PortMessage?, kind: FileKind) {
        when (said) {
            // Only a document that counts pages has pages to report. Any other
            // page saying so is its document talking, and is not given a
            // readout to write in.
            is PortMessage.Page -> if (kind.paged) {
                if (readout.pageTotal == 0) {
                    readout.goToPageItem?.isVisible = !readout.book
                    readout.textSizeItem?.isVisible = readout.book
                }
                readout.pageAt = said.n
                readout.pageTotal = said.of
                readout.showContentsItem()
                readout.setText()
                if (presentToRestore && kind == FileKind.PDF && !presenting) {
                    presentToRestore = false
                    enterPresent(deck = false, start = (said.n - 1).coerceAtLeast(0))
                } else if (!presenting) readout.show()
            }
            is PortMessage.SearchCount ->
                search.counted(said.at, said.total, said.done)
            PortMessage.Locked -> if (kind == FileKind.PDF) printLocked = true
            // A book's place, or where in any document that counts no pages the reader is
            is PortMessage.Place -> if (readout.book || readout.spotKept) {
                readout.docPlace = Positions.Place(said.chapter, said.past)
                // The page works its place out once it has stopped moving, and
                // that may be after the viewer has left the screen and saved
                if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    readout.save()
                }
            }
            // A book's place to go back to, or a sheet's selected cell
            is PortMessage.Covered ->
                if (readout.book || kind == FileKind.XLSX) coverBackCallback.isEnabled = said.on
            is PortMessage.Reflows -> if (readout.book) {
                readout.bookReflows = said.on
                readout.applyTextSize()
            }
            // A PDF's outline, a Word document's headings or a book's own list
            is PortMessage.Contents -> if (
                    kind == FileKind.PDF || kind == FileKind.DOCX ||
                    kind == FileKind.MD || readout.book
                ) {
                readout.listedContents = said.entries
                readout.showContentsItem()
            }
            // Only the card that has the button may ask
            PortMessage.SimpleView -> if (kind == FileKind.PDF && cardOffersSimple) askForSimpleView()
            // Only a Markdown page may ask for the file a link in it names
            is PortMessage.MdLink -> if (kind == FileKind.MD) openMdLink(said.encodedPath)
            PortMessage.BrowserTab -> if (kind == FileKind.HTML) {
                val uri = documentUri
                val out = uri?.let { outgoingUri(it) }
                if (out != null) {
                    val view = Intent(Intent.ACTION_VIEW)
                        .setDataAndType(out, "text/html")
                        .addCategory(Intent.CATEGORY_BROWSABLE)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    runCatching { startActivity(view) }
                        .onFailure {
                            Toast.makeText(this, R.string.no_browser, Toast.LENGTH_SHORT)
                                .show()
                        }
                }
            }
            // Only a PDF shrinks its pages, and zooms its own double tap while they are
            is PortMessage.Shrunk -> if (kind == FileKind.PDF) doubleTapZoom?.leftToPage = said.on
            // A PDF's zoom readout, and the WebView half of a preset zoom it asked for
            is PortMessage.Zoom -> if (kind == FileKind.PDF) {
                pdfZoomPercent = said.percent
                pdfZoomItem?.title = getString(R.string.pdf_zoom_at, said.percent)
            }
            is PortMessage.ZoomBy -> if (kind == FileKind.PDF) {
                webView?.zoomBy(said.permille / 1000f)
            }
            is PortMessage.Selection -> if (kind == FileKind.PDF) {
                selectionText = said.text
                selectionTruncated = said.truncated
                if (said.text.isEmpty()) hideSelectionBar() else showSelectionBar()
            }
            is PortMessage.Properties -> if (kind == FileKind.PDF) {
                pdfPropertiesFields = said.fields
                // No file name of its own: the metadata title stands in the
                // title bar, as PDF Viewer's does
                val title = said.fields.toMap()["Title"]?.takeIf { it.isNotBlank() }
                if (title != null && (pdfName.isEmpty() || pdfName == "file")) {
                    pdfName = title
                    findViewById<MaterialToolbar>(R.id.toolbar)?.title = title
                }
                if (propertiesAsked) {
                    propertiesAsked = false
                    showPdfProperties(said.fields)
                }
            }
            is PortMessage.CopyAll -> if (kind == FileKind.PDF) {
                if (said.text.isNotBlank()) {
                    val clipboard = getSystemService(ClipboardManager::class.java)
                    val copied = runCatching {
                        clipboard?.setPrimaryClip(ClipData.newPlainText("Reader", said.text))
                        clipboard != null
                    }.getOrDefault(false)
                    if (copied) {
                        Toast.makeText(
                            this,
                            if (said.truncated) R.string.selection_truncated
                            else R.string.copied_all,
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
            PortMessage.PasswordCancelled -> if (kind == FileKind.PDF) finish()
            is PortMessage.PdfOutline -> if (kind == FileKind.PDF) {
                readout.pdfOutline = said.has
                readout.showContentsItem()
            }
            PortMessage.Failed -> onDocumentFailed()
            // The outline of a PowerPoint 97-2003 file has the button too. The prose page runs no
            // script of the file's, so only Gander's own code there can have said "outline"
            PortMessage.Outline -> if (kind == FileKind.PROSE) outlineShown = true
            // Only once the card or the outline that has the button is up
            PortMessage.OpenElsewhere -> if (documentFailed || outlineShown) openElsewhere?.invoke()
            PortMessage.ChooseAnother -> if (documentFailed) openAnotherFile()
            // Anything else came from the document rather than from
            // the renderer, and is dropped without a word.
            null -> Unit
        }
    }

    private fun closeChannel() {
        channel.close()
        search.forgetCount()
    }

    /** The file shared text was written to, which goes when the viewer closes. */
    private var sharedText: File? = null

    /**
     * Shared plain text becomes a temp file shown in the text viewer. In a folder of its own, since
     * two texts can be open at once, each to be shared on or saved from its own viewer. [before] is
     * the folder it had when the viewer was made before, which a save under way may still name.
     */
    private fun sharedTextUri(before: String?): Uri? {
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
        return runCatching {
            val shared = shareableDir(this)
            val own = before ?: UUID.randomUUID().toString()
            sharedTextsOpen += own
            // A viewer Android ended without closing leaves its text behind. One it brings back
            // writes its own again.
            shared.listFiles { it.isDirectory && it.name !in sharedTextsOpen }?.forEach { it.deleteRecursively() }
            val f = File(File(shared, own).apply { mkdirs() }, "shared-text.txt")
            f.writeText(text)
            sharedText = f
            Uri.fromFile(f)
        }.getOrNull()
    }

    /**
     * What the exported viewer takes from another app: a content URI on somebody else's
     * provider, read with the grant that came with it. Never a path, and never one of
     * Gander's own providers, all of which are named under its package and read with
     * Gander's access rather than the sender's. Read the way Android reads it to find the
     * provider: the authority decoded, and whatever is before its last @ left off.
     * content://0@... names the same provider, the 0 being the phone's own user, and so
     * does the same with the @ written as %40, whose host is not the provider's, since the
     * host is split out of the authority as written.
     */
    private fun mayOpenFromOutside(uri: Uri): Boolean {
        val authority = uri.authority?.substringAfterLast('@') ?: return false
        return uri.scheme == "content" &&
            !authority.equals(packageName, ignoreCase = true) &&
            !authority.startsWith("$packageName.", ignoreCase = true)
    }

    private fun resolveDisplayName(uri: Uri): String {
        if (uri.scheme == "content") {
            runCatching {
                contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && cursor.moveToFirst()) {
                        cursor.getString(idx)?.let { return it }
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "file"
    }

    /** A zip, listed rather than drawn. See [ArchiveBrowser]. */
    private fun showArchive(container: FrameLayout, uri: Uri, name: String, state: Bundle?) {
        val browser = ArchiveBrowser(
            activity = this,
            toolbar = findViewById(R.id.toolbar),
            // The bar under the toolbar that a save reports on, doing the same job for the
            // list that the home screen's does for a folder
            progress = findViewById(R.id.saveProgress),
            saving = { copier.saving },
            archive = uri,
            archiveName = name,
            restoredFolder = state?.getString(STATE_ARCHIVE_FOLDER),
            restoredCodePage = state?.getString(STATE_ARCHIVE_CODE_PAGE),
            loader = archiveLoader ?: java.util.concurrent.Executors.newSingleThreadExecutor(),
        )
        archiveBrowser = browser
        browser.attach(container)
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun showWeb(container: FrameLayout, uri: Uri, kind: FileKind, name: String, ext: String) {
        // Android throws here when it has no working WebView: while Android System WebView is
        // being updated, or where someone has turned it off
        val web = runCatching { ScrollProbeWebView(this) }.getOrElse {
            showCard(container, R.string.no_webview, R.string.no_webview_detail)
            return
        }
        webView = web
        // No rubber-band stretch on swipe or scroll edges, as PDF Viewer has it
        if (kind == FileKind.PDF || kind == FileKind.PDF_SIMPLE) {
            web.overScrollMode = View.OVER_SCROLL_NEVER
        }
        pageSearches = searchesInPage(kind, webViewChromiumMajor(web.settings.userAgentString))

        with(web.settings) {
            javaScriptEnabled = true
            // Off, which is also the default, and said here so it stays off. Nothing
            // Gander ships reads or writes it, and on a page that renders an untrusted
            // document it is only a place for script that should never have run to leave
            // something behind for the next document to find.
            domStorageEnabled = false
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            useWideViewPort = true
            loadWithOverviewMode = true
            allowFileAccess = false
            allowContentAccess = false
            /*
             * WebView's own floor on rendered text, which is 8 and is not neutral here.
             *
             * It exists so that a web page cannot make body text unreadably small. A
             * document is not a web page: its type sizes are the author's, the reader
             * can pinch, and a floor silently rewrites the smallest of them.
             *
             * For the PDF viewer it is worse than cosmetic, because pdf.js measures it.
             * TextLayer renders a 1px probe and reads back its height, then, finding 8,
             * lays every text span out at eight times the size it wants and scales it
             * back down by 1/8 so the words still land on the picture. That worked, and
             * it left every span in the selection layer with a layout box eight times
             * the glyphs it covers. Chromium's touch selection then resolved a drag to
             * the layer rather than to the words in it, and a selection dragged with a
             * finger stopped tracking: 584 of 600 moves in a row landing in the same
             * place, which is issue #22.
             *
             * At 1 the probe reads 1, pdf.js skips the compensation, and a span's box
             * is the size of its own text again. Measured against pdf.js's own viewer
             * in Chrome, which reads 1 because Chrome has no such floor, and which
             * tracks a finger correctly.
             *
             * Lowered only where something was measured going wrong: for a PDF, and below
             * for a sheet and a book. The floor rewrites the Word and slide viewers' small
             * type too, but nothing has been seen to go wrong there.
             *
             * A sheet as well, for its smallest type. It measures text on a canvas, which no
             * floor reaches, to tell what fits a cell, and 5 point text drawn at the floor's 8 px
             * came out a fifth wider than measured, spilling where Excel's fits. Its zoom is CSS
             * zoom, which the floor leaves alone.
             */
            if (kind == FileKind.PDF || kind == FileKind.XLSX) minimumFontSize = 1
            /*
             * A book for another reason, and measured too. Its page writes its own words
             * smaller as the reader's text size goes up, so that the zoom brings them back
             * to the size the phone asks for: 15 px is written as 6 at 250%. The floor made
             * that 8, and the strip over a chapter came out at 20 px where 15 was meant.
             * Only this floor is lowered. The other still holds at 8 every size a book
             * gives in ems or percent, which is how books give them, and is set here to
             * what it starts at so that the two can be read side by side.
             */
            if (kind == FileKind.EPUB) {
                minimumFontSize = 1
                minimumLogicalFontSize = 8
            }
            readout.phoneTextZoom = textZoom
            // A sheet takes the phone's text size as the zoom it opens at, cells and all, rather
            // than as larger letters in columns the file sized for smaller ones: see the URL below
            if (kind == FileKind.XLSX) textZoom = 100
        }
        readout.book = kind == FileKind.EPUB
        readout.contentsByHeading = kind == FileKind.MD
        readout.spotKept = kind.keepsSpot
        if (readout.book || kind.sizesText) readout.applyTextSize()
        if (readout.book) {
            // Its readout is no page number, so a tap on it has no page to ask for
            readout.indicator.isClickable = false
        }

        // Cookies go for the same reason as DOM storage. Nothing here ever sets one, since
        // every response comes from this app, so the jar could only hold what a document's
        // own script put there.
        CookieManager.getInstance().apply {
            setAcceptCookie(false)
            setAcceptThirdPartyCookies(web, false)
        }

        // Neither of these can change while the document is open, and a ranged load
        // asks for hundreds of pieces, so they are resolved once rather than per request:
        // the type here, and the length before the page loads, below, since that is a
        // round trip to the provider.
        val server = DocumentServer(
            contentResolver,
            WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
                .build(),
            uri, kind, documentMime(ext),
            openedIn = intent.getStringExtra(EXTRA_FOLDER),
            simplePdf = { simplePdf },
            htmlJs = kind == FileKind.HTML && htmlJsAsked,
        )

        web.webViewClient = object : WebViewClientCompat() {
            override fun onPageFinished(view: WebView, url: String) {
                // The viewers that search from inside the page need a way to answer, and a
                // paged document a way to report its pages and hear night mode
                if (PageChannel.handedTo(kind, pageSearches)) openChannel(view, kind)
                // The unknown-format card's View as text turns the page into the text page, which
                // the WebView's own find searches. Only a page served from Gander's own address.
                if (kind == FileKind.UNSUPPORTED && webView === view) {
                    val text = url.toUri().let { it.host == ASSET_HOST && it.path?.endsWith("/text.html") == true }
                    findViewById<MaterialToolbar>(R.id.toolbar).menu.findItem(R.id.action_search)?.isVisible = text
                }
            }

            /**
             * The renderer is a process of its own, and Android is free to kill it
             * when memory runs short. That happens most easily while Gander is in
             * the background and something heavy is starting in front of it, which
             * is exactly what tapping Share and picking a large app looks like.
             *
             * Not overriding this is not the neutral choice. The default returns
             * false, and false tells WebView to kill the whole application rather
             * than leave it holding a WebView it can no longer draw. So a document
             * left open in the background could take Gander down with it, with no
             * crash of ours behind it and nothing on screen to explain it.
             *
             * Returning true keeps the process, and the price is that this WebView
             * is finished: nothing may call into it again, so it is detached and
             * destroyed here and the reader is offered the document back.
             */
            override fun onRenderProcessGone(
                view: WebView,
                detail: android.webkit.RenderProcessGoneDetail
            ): Boolean {
                if (webView === view) dropPage(container, detail.didCrash())
                return true
            }

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? = server.respond(request)

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                if (isViewerPage(request.url)) return false
                // Nothing else is followed in the viewer. A link the reader tapped is offered to
                // them, issue #91; anything else goes nowhere.
                addressToOffer(request.url, request.isForMainFrame, request.hasGesture())
                    ?.let(::offerAddress)
                return true
            }
        }

        // A document gets its title bar out of the way while it is read. Only a document's page
        // is given the channel, which is how it is told what room to leave the bar at its top, so
        // a picture, a model and a card keep the bar above them.
        val floor = webViewFloorParamsFor(kind, web.settings.userAgentString)
        underFloorCard = floor.isNotEmpty()
        // A page handed the channel only to say where the reader is (keepsSpot), on an engine too
        // old to search itself, keeps the bar standing as in 2.13: its WebView's own search can
        // put a hit where a floating bar would cover it.
        val floats = pageSearches || kind.paged || kind.turnsOver
        if (PageChannel.handedTo(kind, pageSearches) && floats && !underFloorCard) {
            documentChrome = DocumentChrome(
                this, nightChrome, ::touchExplorationOn, channel::tell, fastScroll::keepBelowBar,
                ::padForBarsAndKeyboard, ::keepOverDocumentClear,
            ).apply { float() }
        }
        // Only where the page turns the WebView's own double tap off, or both would zoom
        doubleTapZoom = if (kind.zoomedOnDoubleTap) DoubleTapZoom(this, web) else null
        // A tap on a picture hides the title bar and the phone's bars, and the next brings them
        // back, once no second tap has followed to make a double tap
        val pictureTaps = if (kind == FileKind.IMAGE_WEB) {
            GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    photos.tapped()
                    return false
                }
            })
        } else {
            null
        }
        // A tap on a PDF page puts the title bar away or brings it back, as
        // PDF Viewer has it: not while searching, selecting or presenting,
        // and only once no second tap has followed to make a double tap
        val pdfTaps = if (kind == FileKind.PDF) {
            GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    if (!presenting && !search.isOpen && selectionText.isEmpty()) {
                        documentChrome?.toggle()
                    }
                    return false
                }
            })
        } else {
            null
        }
        // Not consumed: the document still takes every touch
        web.setOnTouchListener { _, event ->
            if (!presenting) {
                documentChrome?.touched(event)
                doubleTapZoom?.touched(event)
            }
            pictureTaps?.onTouchEvent(event)
            pdfTaps?.onTouchEvent(event)
            false
        }

        // Any scroll at all is what brings the readout up; the number in it comes from
        // the port. See PageReadout.show for why the two are separate.
        web.setOnScrollChangeListener { _, _, y, _, oldY ->
            if (presenting) return@setOnScrollChangeListener
            readout.show()
            fastScroll.sync()
            documentChrome?.scrolled(y, oldY)
        }
        fastScroll.setUp(web, kind)

        container.addView(web, matchParent())
        if (kind == FileKind.PDF_SIMPLE) {
            simplePdf = SimplePdf(
                this, uri,
                inFront = { lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) },
                locked = { printLocked = true },
                // The page is pictures the renderer draws, so it goes with the renderer
                gone = { crashed -> if (webView === web) dropPage(container, crashed) },
            ).apply { start() }
        }
        // Out on the URL rather than over the port, so a page opens already turned over
        // instead of drawing itself white and then again. It is also the only route that
        // survives process death and the recreate() in showRendererGone, neither of which
        // leaves a port to send anything down.
        val night = if (kind.turnsOver && Settings.night(this)) 1 else 0
        loadedNight = night == 1
        // A PDF's mode and rotation go the same way, so it opens one page at a time or
        // turned as it was left, rather than drawing the column and then changing
        loadedPdfOnePage = kind == FileKind.PDF && Settings.pdfOnePage(this)
        loadedPdfRotation = if (kind == FileKind.PDF) Settings.pdfRotation(this) else 0
        // The page a PDF or a Word document was left at, or the place a book or any other
        // document was, goes the same way, for the same two reasons and one more: a document
        // that opened at the top and then jumped would spend its opening drawing a page nobody
        // asked to see. Issues #25 and #92. Never for a file inside a zip: the position is
        // filed on the phone under a fingerprint of the file, nothing in a zip is written to
        // the phone, and one under a password would leave a fingerprint of what the password
        // was keeping. A PDF's two views file it under the same fingerprint, so the page left
        // in one is the page the other opens at.
        val keepsPosition =
            (kind == FileKind.PDF || kind == FileKind.PDF_SIMPLE || kind == FileKind.EPUB ||
                kind == FileKind.DOCX || kind.keepsSpot) &&
                !ArchiveProvider.isEntry(this, uri)
        readout.positionKey = null
        readout.docPlace = null

        // Both looked up off the main thread, since both ask the provider, and the page's
        // fingerprint reads the start of the file itself. A provider that fetches a file
        // before handing it over, as a cloud one does, answers when it has it, and asked on
        // the main thread that held the whole viewer still for the length of a download. The
        // page waits for the answers, since it would be waiting on the same provider anyway.
        offMain({ (total, key, placeAt, resumeAt): Opening ->
            if (webView !== web) return@offMain
            server.total = total
            if (kind == FileKind.PDF && total > 0) pdfSizeBytes = total
            readout.positionKey = key
            // The load strategy is decided here, not in the page, so the headers we serve
            // and the loader the page picks cannot disagree
            val ranged = if (useRanges(total)) 1 else 0
            // The length goes on the URL too, when the provider gave one, because the
            // Content-Length a page sees is not ours. The WebView adds one of its own,
            // made from what the stream has to hand when it starts, which for a file
            // coming out of a zip through a pipe is nothing: a 1 KB model inside a zip
            // arrived saying it was 0 bytes long. model.js reads it from here instead.
            // Never 0, which is as likely to be a provider that could not tell as a file
            // that is empty, and an empty one says so anyway when there is nothing to read.
            web.loadUrl(
                "https://$ASSET_HOST/assets/viewer/${kind.page}" +
                    "?name=${Uri.encode(name)}&ext=${Uri.encode(ext)}&ranged=$ranged" +
                    (if (total > 0) "&length=$total" else "") +
                    "&night=$night" +
                    (if (loadedPdfOnePage) "&pdfmode=one" else "") +
                    (if (loadedPdfRotation != 0) "&pdfrot=$loadedPdfRotation" else "") +
                    (if (resumeAt > 1) "&resume=$resumeAt" else "") +
                    (placeAt?.let { "&at=${it.chapter}.${it.past}" } ?: "") +
                    // The zoom the phone itself asks for, which a book's page keeps its
                    // own words at whatever size the reader gives the book's, and a sheet
                    // opens zoomed to
                    (if (kind == FileKind.EPUB || kind == FileKind.XLSX) "&type=${readout.phoneTextZoom}" else "") +
                    // The room to leave at the top for the title bar floating over it, and at the
                    // foot for the phone's navigation bar
                    (documentChrome?.let { "&top=${it.heightDp()}&foot=${it.footDp()}" } ?: "") +
                    floor +
                    (if (cardOffersSimple) "&simple=1" else "") +
                    (if (kind == FileKind.HTML && htmlJsAsked) "&js=1" else "") +
                    "&wrap=" + (if (Settings.wrapCodeLines(this)) 1 else 0) +
                    "&lines=" + (if (Settings.codeLineNumbers(this)) 1 else 0) +
                    "&font=" + Settings.fontSet(this) +
                    (if (Settings.themeAtNight(this) == "amoled") "&amoled=1" else "") +
                    (intent.getStringExtra(EXTRA_MD_ANCHOR)
                        ?.takeIf { kind == FileKind.MD && it.isNotEmpty() }
                        ?.let { "&anchor=${Uri.encode(it)}" } ?: "")
            )
        }) { app ->
            val total = documentLength(app, uri)
            val key = if (keepsPosition) {
                Positions.keyFor(app.contentResolver, uri, total)?.let { positionKeyFor(kind, it) }
            } else {
                null
            }
            // A book reopens at its place, which is finer than the page it also files, and the
            // documents that count no pages at the place they give
            val byPlace = kind == FileKind.EPUB || kind.keepsSpot
            Opening(
                total, key,
                placeAt = if (byPlace) key?.let { Positions.place(app, it) } else null,
                resumeAt = if (byPlace) 0 else key?.let { Positions.page(app, it) } ?: 0,
            )
        }
    }

    /**
     * The key a document's position is filed under, given the fingerprint of its bytes. A PDF's
     * and a book's are the fingerprint alone, as they always were. Every other kind adds its
     * own name, since one file can open in two of them, a Markdown file as itself and as text
     * with Show as text, and a place counted in one is not a place in the other.
     */
    private fun positionKeyFor(kind: FileKind, fingerprint: String): String =
        if (kind == FileKind.PDF || kind == FileKind.PDF_SIMPLE || kind == FileKind.EPUB) fingerprint
        else "$fingerprint.${kind.name.lowercase()}"

    /** What a document's page is told before it loads that has to be asked of its provider: see [showWeb]. */
    private data class Opening(val total: Long, val key: String?, val placeAt: Positions.Place?, val resumeAt: Int)

    /**
     * Takes the WebView away, which can no longer show its document, and puts the card saying so
     * in its place: its renderer has gone, or the simple view's has.
     */
    private fun dropPage(container: FrameLayout, didCrash: Boolean) {
        if (webView == null) return
        dropWeb()
        showRendererGone(container, didCrash)
    }

    /** Takes the WebView out and lets it go: its renderer has gone, or a swipe took its picture off screen. */
    private fun dropWeb() {
        val view = webView ?: return
        // A zoom still on its way would go on calling a WebView that has gone
        doubleTapZoom?.cancel()
        doubleTapZoom = null
        webView = null
        underFloorCard = false
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }

    /**
     * Puts a message and a way back where the document was, once its renderer has
     * gone. Reloading is a full restart of the activity rather than a fresh WebView
     * in place, because search holds the WebView it was wired to and a destroyed one
     * cannot answer findAllAsync; going through onCreate again rebuilds both together.
     */
    private fun showRendererGone(container: FrameLayout, didCrash: Boolean) {
        // The simple view's renderer goes with the page it drew for
        simplePdf?.close()
        simplePdf = null
        // Both search surfaces go until there is something to search again, and for
        // PDF so does the channel: its far end was in the renderer that just died, so
        // it can neither be asked anything nor answer. The activity restarts to get a
        // working one, which is where a new channel comes from.
        search.close()
        // Kept before it is forgotten, so Reload comes back to this page rather than the top.
        readout.save()
        val goneBar = findViewById<MaterialToolbar>(R.id.toolbar)
        // Delete goes, whose photos were in the page that has gone, with the picking of several.
        // Ahead of the readout, since ending the picking says again which photo is on screen.
        photos.pageGone(goneBar.menu)
        // Night mode goes with the search item: the channel both of them speak over is
        // closed below, so leaving either on screen offers a control that does nothing, and
        // night mode would go on rewriting the stored preference at a port nothing hears.
        // A book's two speak to the page that has gone as well: Contents would do nothing,
        // and Text size would change the stored size with nothing on screen to show for it.
        // And Print has no document to print until Reload brings it back.
        takeDocumentControls()
        // The line under an unknown file's name says how the page was shown, and the page is
        // gone. Reload reads the file's first bytes again and writes it back. Issue #51.
        goneBar.subtitle = null
        readout.listedContents = emptyList()
        // The page can no longer answer Back either
        coverBackCallback.isEnabled = false
        leavePresent()
        closeChannel()
        // Back above the card, which has nothing to scroll that would bring back a bar gone out of sight
        documentChrome?.land()
        documentChrome = null
        // And a picture's, whose dark strip would be left under the title bar in the card's colours
        photos.landPicture()

        // The card is the app's rather than the document's, so the parts around it go back to
        // the phone's colours along with the page that was dark
        nightChrome.show(false)
        container.removeAllViews()
        showCard(
            container,
            if (didCrash) R.string.render_gone_crashed else R.string.render_gone_reclaimed,
            R.string.render_gone_detail,
        )
    }

    /** A card where the document would be, saying why it isn't, with Reload, which starts the viewer again. */
    private fun showCard(container: FrameLayout, @StringRes title: Int, @StringRes detail: Int) {
        val card = layoutInflater.inflate(R.layout.view_render_gone, container, false)
        card.findViewById<TextView>(R.id.renderGoneTitle).setText(title)
        card.findViewById<TextView>(R.id.renderGoneDetail).setText(detail)
        card.findViewById<View>(R.id.renderGoneReload).setOnClickListener { recreate() }
        container.addView(card)
    }

    /**
     * What the two sources say about the engine, handed to [chromiumMajor] to
     * be read. Only the package lookup is wrapped, because getCurrentWebViewPackage
     * talks to the package manager and a provider in a bad state can throw, and it
     * is only made once the user agent has failed to answer.
     */
    private fun webViewChromiumMajor(userAgent: String?): Int? = chromiumMajor(userAgent) {
        runCatching { WebViewCompat.getCurrentWebViewPackage(this)?.versionName }.getOrNull()
    }

    /** Whether the WebView about to render cannot be swapped for a different one. */
    private fun webViewProviderIsLocked(): Boolean = runCatching {
        WebViewCompat.getCurrentWebViewPackage(this)?.packageName in LOCKED_WEBVIEW_PACKAGES
    }.getOrDefault(false)

    /**
     * The engine's own answers, resolved before [webViewFloorParams] reads them, and
     * only for a format with a floor: no other page needs them, so opening anything
     * else asks nothing.
     */
    private fun webViewFloorParamsFor(kind: FileKind, userAgent: String?): String {
        if (minChromiumMajor(kind) == null) return ""
        return webViewFloorParams(kind, webViewChromiumMajor(userAgent), webViewProviderIsLocked())
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT
    )

    /** The scroll thumb and the page readout [bottom] px up from the screen's foot and [end] px in from its end. */
    private fun keepOverDocumentClear(bottom: Int, end: Int) {
        readout.place(readout.base + bottom)
        fastScroll.keepClear(bottom, end)
    }

    /**
     * The tap highlight goes as the viewer leaves, for the reason MainActivity.onPause gives: a
     * back swipe shows the frame drawn on the way out, and a zip's list, drawn with the home
     * screen's rows, came back with the file just opened still lit.
     */
    override fun onPause() {
        super.onPause()
        window.decorView.isPressed = false
        window.decorView.jumpDrawablesToCurrentState()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        playerScreen?.videoChrome?.focusChanged(hasFocus)
        documentChrome?.focusChanged(hasFocus)
    }

    // A mouse wheel or a touchpad scrolling a document moves its title bar as a finger does. Seen
    // here, before the WebView, which takes them in its own way.
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) documentChrome?.nudged()
        return super.dispatchGenericMotionEvent(event)
    }

    // And so do the keys that scroll it
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode in SCROLL_KEYS) documentChrome?.nudged()
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() {
        super.onStart()
        playerScreen?.started()
        // Delete for good is set in a folder's menu, which may have been changed while this was behind it
        findViewById<MaterialToolbar>(R.id.toolbar)?.menu?.findItem(R.id.action_delete)?.showDelete(this)
    }

    /** A track may play on with the screen off: see [PlayerScreen.stopped]. */
    override fun onStop() {
        playerScreen?.stopped()
        readout.save()
        super.onStop()
    }

    override fun onDestroy() {
        deckControlsOn = false
        playerScreen?.release()
        doubleTapZoom?.cancel()
        webView?.destroy()
        webView = null
        simplePdf?.close()
        simplePdf = null
        // Written again from the intent whenever the viewer is made again, so only a closing one
        // takes it away
        sharedText?.parentFile?.let {
            sharedTextsOpen -= it.name
            if (isFinishing) it.deleteRecursively()
        }
        super.onDestroy()
    }
}

/**
 * The text zoom a book's WebView is given: [phone] is the zoom it came with, [chosen] the
 * reader's size as a percentage of that, and [reflows] whether the chapter on screen is one
 * that takes either. See [PageReadout.applyTextSize].
 */
internal fun readerTextZoom(phone: Int, chosen: Int, reflows: Boolean): Int =
    if (reflows) phone * chosen / 100 else 100

/**
 * How far through a book the reader is, from the stretch of it on screen and how many there
 * are: nothing at the first, all of it at the last, which is the foot of its last chapter.
 */
internal fun bookPercent(at: Int, total: Int): Int =
    if (total < 2) 100 else ((at - 1) * 100f / (total - 1)).roundToInt().coerceIn(0, 100)
