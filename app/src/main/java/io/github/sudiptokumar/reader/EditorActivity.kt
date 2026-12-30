package io.github.sudiptokumar.reader

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.Spannable
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * The read.me editor, same design in Reader: a dark top bar (read, search,
 * contents, save, undo, redo, menu, close), the file name under it, line
 * numbers beside monospace text, a Search and Replace panel with the Aa
 * match-case switch and Replace All, and the formatting bar (B, I, T, list,
 * checkbox, link, undo, redo, more) sitting above the keyboard. TXT,
 * Markdown, code, CSV and HTML all get this same screen; the formatting
 * rules are read.me's own [MarkdownFormatting] and [ListContinuation],
 * copied with their GPL headers. A file that is not clean UTF-8 is never
 * overwritten; saving a copy is offered instead.
 */
class EditorActivity : ComponentActivity() {

    private lateinit var editor: EditText
    private lateinit var status: TextView
    private lateinit var nameView: TextView
    private lateinit var gutter: TextView
    private lateinit var scroll: ScrollView
    private lateinit var searchPanel: LinearLayout
    private lateinit var searchField: EditText
    private lateinit var replaceField: EditText
    private lateinit var matchCount: TextView
    private lateinit var caseChip: TextView
    private lateinit var moreRow: HorizontalScrollView
    private val undoButtons = mutableListOf<ImageButton>()
    private val redoButtons = mutableListOf<ImageButton>()
    private var wrapOn = true
    private var fontIndex = 0
    private var loadedHash = 0
    private var uri: Uri? = null
    private var name: String = "file.txt"
    private var ext: String = "txt"
    private var cleanUtf8: Boolean = true
    private var dirty: Boolean = false
    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var applyingHistory: Boolean = false
    private var loaded: Boolean = false
    private var tooLarge: Boolean = false
    private var readFailed: Boolean = false
    private var lastSnapshot: String = ""
    private var matchCase = false
    private var lineEnding = "\n"
    private var readOnlyLarge = false
    private var finishAfterCopy = false
    private var lastExternalHash = 0
    private lateinit var formatBarView: LinearLayout
    private var matches: List<Int> = emptyList()
    private var matchIndex = -1

    private val saveCopy = registerForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { target ->
        if (target != null) writeTo(target, copy = true, thenFinish = finishAfterCopy)
        finishAfterCopy = false
    }

    // Row 45: allow editing by re-picking the same file for a write grant.
    private val allowEditing = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { picked ->
        if (picked != null) checkAllowEditing(picked)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun colour(id: Int): Int = ContextCompat.getColor(this, id)
    private val dark get() = (resources.configuration.uiMode and
        android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
        android.content.res.Configuration.UI_MODE_NIGHT_YES

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        uri = intent.data
        name = intent.getStringExtra(EXTRA_NAME) ?: "file.txt"
        ext = name.substringAfterLast('.', "txt").lowercase()
        title = name

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(colour(R.color.reader_surface))
        }
        root.addView(topBar())
        root.addView(fileNameRow())
        root.addView(searchPanelView())

        editor = object : EditText(this) {
            override fun onTextContextMenuItem(id: Int): Boolean {
                if (id == android.R.id.paste) {
                    val clip = getSystemService(android.content.ClipboardManager::class.java)
                    val pasted = clip?.primaryClip?.takeIf { it.itemCount > 0 }
                        ?.getItemAt(0)?.coerceToText(this@EditorActivity)?.toString()
                    if (pasted != null && pasted.contains('\r')) {
                        val start = selectionStart.coerceAtLeast(0)
                        val end = selectionEnd.coerceAtLeast(start)
                        text.replace(start, end, ReadMeParity.foldPaste(pasted))
                        return true
                    }
                }
                return super.onTextContextMenuItem(id)
            }

            override fun onSelectionChanged(selStart: Int, selEnd: Int) {
                super.onSelectionChanged(selStart, selEnd)
                if (::gutter.isInitialized) updateGutter()
            }
        }.apply {
            tag = "editor_text"
            contentDescription = "Editor text, $name"
            typeface = runCatching {
                Typeface.createFromAsset(
                    assets,
                    "viewer/fonts/" + when (Settings.fontSet(this@EditorActivity)) {
                        "book" -> "ibm_plex_mono_regular.ttf"
                        else -> "jetbrains_mono_regular.ttf"
                    }
                )
            }.getOrDefault(Typeface.MONOSPACE)
            textSize = 14f * Settings.editTextSize(this@EditorActivity) / 100f
            setLineSpacing(0f, 1.35f)
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = null
            setTextColor(colour(R.color.reader_on_surface))
            setHintTextColor(colour(R.color.reader_on_surface_variant))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            minHeight = dp(600)
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        editor.isEnabled = false
        gutter = TextView(this).apply {
            typeface = Typeface.MONOSPACE; textSize = 14f
            setLineSpacing(0f, 1.35f)
            gravity = Gravity.TOP or Gravity.END
            setPadding(dp(10), dp(14), dp(10), dp(14))
            setTextColor(colour(R.color.reader_on_surface_variant))
            setBackgroundColor(colour(R.color.reader_surface_container_low))
            contentDescription = "Line numbers"
        }
        val editRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(gutter)
            addView(editor, LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            isFillViewport = true
            addView(editRow)
        }
        root.addView(scroll)
        moreRow = moreFormattingRow()
        root.addView(moreRow)
        formatBarView = formattingBar()
        root.addView(formatBarView)
        if (!Settings.showFormattingBar(this)) {
            formatBarView.visibility = View.GONE
            moreRow.visibility = View.GONE
        }
        wrapOn = Settings.wrapCodeLines(this)
        if (!Settings.codeLineNumbers(this)) gutter.visibility = View.GONE
        setContentView(root)

        // The formatting bar rides above the keyboard; the top bar clears
        // the status bar. One listener, so nothing double-counts.
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(0, bars.top, 0, maxOf(bars.bottom, ime.bottom))
            insets
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (searchPanel.visibility == View.VISIBLE) hideSearch()
                    else confirmLeave()
                }
            }
        )
        load()
        if (getSharedPreferences("editor", MODE_PRIVATE).getBoolean("amoled", false) ||
            Settings.amoledActive(this, dark)
        ) {
            applyAmoled(true)
        }
        savedInstanceState?.getString("editor_text")?.let { restored ->
            editor.post {
                if (loaded && !tooLarge) {
                    applyingHistory = true
                    editor.setText(restored)
                    applyingHistory = false
                    dirty = true
                    setStatus("Unsaved")
                    colourise(); updateGutter()
                }
            }
        }
        editor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (applyingHistory) return
                dirty = true
                setStatus("Unsaved")
                val now = s?.toString().orEmpty()
                if (kotlin.math.abs(now.length - lastSnapshot.length) > 24 ||
                    now.endsWith("\n")
                ) {
                    undoStack.addLast(lastSnapshot)
                    if (undoStack.size > 100) undoStack.removeFirst()
                    redoStack.clear()
                    lastSnapshot = now
                }
                colourise()
                updateGutter()
                updateUndoRedo()
                if (searchPanel.visibility == View.VISIBLE) refreshMatches(keepIndex = true)
                saveDraft(now)
                continueList()
            }
        })
        updateUndoRedo()
        updateGutter()
    }

    // ---- chrome -------------------------------------------------------

    private fun iconButton(
        icon: Int, label: String, tint: Int, action: () -> Unit
    ): ImageButton = ImageButton(this).apply {
        setImageResource(icon)
        setColorFilter(tint)
        contentDescription = label
        background = ripple()
        layoutParams = LinearLayout.LayoutParams(dp(46), dp(52))
        setPadding(dp(12), dp(12), dp(12), dp(12))
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        setOnClickListener { action() }
    }

    private fun ripple(): android.graphics.drawable.Drawable {
        val out = android.util.TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, out, true)
        return ContextCompat.getDrawable(this, out.resourceId)!!
    }

    /** The dark top bar: read, search, contents, save, undo, redo, menu, close. */
    private fun topBar(): LinearLayout {
        val barColour = Color.rgb(16, 21, 27) // reader_inverse_surface, both themes
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(barColour)
            tag = "editor_top_bar"
            addView(iconButton(R.drawable.ic_editor_book, "Read", Color.WHITE) {
                confirmLeave()
            })
            addView(View(this@EditorActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(iconButton(R.drawable.ic_search, "Search and replace", Color.WHITE) {
                toggleSearch()
            })
            addView(iconButton(R.drawable.ic_editor_contents, "Contents", Color.WHITE) {
                showContents()
            })
            addView(iconButton(R.drawable.ic_editor_save, "Save", Color.WHITE) { save() })
            addView(iconButton(R.drawable.ic_editor_undo, "Undo", Color.WHITE) { undo() }
                .also { undoButtons += it })
            addView(iconButton(R.drawable.ic_editor_redo, "Redo", Color.WHITE) { redo() }
                .also { redoButtons += it })
            addView(iconButton(R.drawable.ic_editor_more_vert, "More options", Color.WHITE) {}
                .also { btn -> btn.setOnClickListener { showMenu(btn) } })
            addView(iconButton(R.drawable.ic_close, "Close", Color.WHITE) { confirmLeave() })
        }
    }

    private fun fileNameRow(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(colour(R.color.reader_surface_container))
        setPadding(dp(16), dp(7), dp(16), dp(7))
        nameView = TextView(this@EditorActivity).apply {
            text = name
            textSize = 13f
            typeface = Typeface.MONOSPACE
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            setTextColor(colour(R.color.reader_on_surface))
        }
        addView(nameView, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        status = TextView(this@EditorActivity).apply {
            textSize = 12f
            setTextColor(colour(R.color.reader_on_surface_variant))
        }
        addView(status)
    }

    private fun setStatus(text: String) {
        if (::status.isInitialized) status.text = text
    }

    // ---- search and replace ------------------------------------------

    private fun field(hintText: String): EditText = EditText(this).apply {
        hint = hintText
        textSize = 15f
        maxLines = 1
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setTextColor(colour(R.color.reader_on_surface))
        setHintTextColor(colour(R.color.reader_on_surface_variant))
        background = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(colour(R.color.reader_surface_container_high))
        }
        setPadding(dp(12), dp(9), dp(12), dp(9))
    }

    private fun chip(label: String, action: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(9), dp(14), dp(9))
        setTextColor(colour(R.color.reader_on_surface))
        background = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(colour(R.color.reader_surface_container_high))
        }
        isClickable = true
        setOnClickListener { action() }
    }

    private fun searchPanelView(): LinearLayout {
        searchField = field("Search")
        replaceField = field("Replace")
        matchCount = TextView(this).apply {
            textSize = 13f
            gravity = Gravity.CENTER
            minWidth = dp(52)
            setTextColor(colour(R.color.reader_on_surface_variant))
        }
        caseChip = chip("Aa") {
            matchCase = !matchCase
            paintCaseChip()
            refreshMatches()
        }
        caseChip.contentDescription = "Match case"
        paintCaseChip()
        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(searchField, LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(matchCount)
            addView(iconButton(R.drawable.ic_editor_chevron_up, "Previous match",
                colour(R.color.reader_on_surface)) { stepMatch(-1) })
            addView(iconButton(R.drawable.ic_editor_chevron_down, "Next match",
                colour(R.color.reader_on_surface)) { stepMatch(1) })
            addView(caseChip)
            addView(iconButton(R.drawable.ic_close, "Close search",
                colour(R.color.reader_on_surface)) { hideSearch() })
        }
        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
            addView(replaceField, LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(chip("Replace") { replaceOne() }.apply {
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.leftMargin = dp(8); layoutParams = lp
            })
            addView(chip("Replace All") { replaceAll() }.apply {
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.leftMargin = dp(8); layoutParams = lp
                setTextColor(colour(R.color.reader_on_primary))
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(colour(R.color.reader_primary))
                }
            })
        }
        searchField.addTextChangedListener(simpleWatcher { refreshMatches() })
        searchField.setOnEditorActionListener { _, _, _ -> stepMatch(1); true }
        searchPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            tag = "editor_search_panel"
            setBackgroundColor(colour(R.color.reader_surface_container))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(row1)
            addView(row2)
        }
        return searchPanel
    }

    private fun simpleWatcher(after: () -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) = after()
    }

    private fun paintCaseChip() {
        caseChip.setTextColor(
            if (matchCase) colour(R.color.reader_on_primary)
            else colour(R.color.reader_on_surface)
        )
        caseChip.background = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(
                if (matchCase) colour(R.color.reader_primary)
                else colour(R.color.reader_surface_container_high)
            )
        }
    }

    private fun toggleSearch() {
        if (searchPanel.visibility == View.VISIBLE) hideSearch() else {
            searchPanel.visibility = View.VISIBLE
            val selected = editor.text.substring(
                editor.selectionStart.coerceAtLeast(0),
                editor.selectionEnd.coerceAtLeast(editor.selectionStart.coerceAtLeast(0))
            )
            if (selected.isNotEmpty() && !selected.contains('\n')) {
                searchField.setText(selected)
            }
            searchField.requestFocus()
            searchField.setSelection(searchField.text.length)
            refreshMatches()
            showKeyboard(searchField)
        }
    }

    private fun hideSearch() {
        searchPanel.visibility = View.GONE
        clearMatchHighlights()
        editor.requestFocus()
    }

    private fun showKeyboard(view: View) {
        val imm = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        imm?.showSoftInput(view, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
    }

    private fun findAll(query: String): List<Int> {
        if (query.isEmpty()) return emptyList()
        val whole = editor.text.toString()
        val found = mutableListOf<Int>()
        var at = whole.indexOf(query, 0, ignoreCase = !matchCase)
        while (at >= 0 && found.size < 10_000) {
            found += at
            at = whole.indexOf(query, at + query.length.coerceAtLeast(1),
                ignoreCase = !matchCase)
        }
        return found
    }

    private fun refreshMatches(keepIndex: Boolean = false) {
        val query = searchField.text.toString()
        matches = findAll(query)
        if (!keepIndex || matchIndex >= matches.size) {
            matchIndex = if (matches.isEmpty()) -1 else 0
        }
        paintMatches(query)
    }

    private fun paintMatches(query: String) {
        clearMatchHighlights()
        matchCount.text = when {
            query.isEmpty() -> ""
            matches.isEmpty() -> "0 / 0"
            else -> "${matchIndex + 1} / ${matches.size}"
        }
        if (query.isEmpty() || !ReadMeParity.colourAllowed(editor.text.length)) return
        val normal = if (dark) Color.rgb(92, 74, 20) else Color.rgb(255, 236, 170)
        val current = if (dark) Color.rgb(20, 102, 184) else Color.rgb(127, 193, 245)
        // Every match is counted above; only a window around the current one is
        // painted, as find.js paints, so a single letter in a large file does
        // not become half a million spans.
        val from = maxOf(0, matchIndex - 1000)
        val until = minOf(matches.size, from + 2000)
        for (i in from until until) {
            val at = matches[i]
            editor.text.setSpan(
                BackgroundColorSpan(if (i == matchIndex) current else normal),
                at, at + query.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }

    private fun clearMatchHighlights() {
        if (!::editor.isInitialized) return
        editor.text.getSpans(0, editor.text.length, BackgroundColorSpan::class.java)
            .forEach { editor.text.removeSpan(it) }
    }

    private fun stepMatch(direction: Int) {
        if (matches.isEmpty()) {
            Toast.makeText(this, "Not found", Toast.LENGTH_SHORT).show()
            return
        }
        matchIndex = (matchIndex + direction + matches.size) % matches.size
        val query = searchField.text.toString()
        paintMatches(query)
        val at = matches[matchIndex]
        editor.requestFocus()
        editor.setSelection(at, at + query.length)
        scrollToOffset(at)
        // Keep the keyboard up for the search field's sake is read.me's way;
        // focus returning to the editor is what makes the selection visible.
    }

    private fun scrollToOffset(offset: Int) {
        editor.post {
            val layout = editor.layout ?: return@post
            val line = layout.getLineForOffset(offset.coerceIn(0, editor.text.length))
            val y = layout.getLineTop(line) + editor.paddingTop - dp(80)
            scroll.smoothScrollTo(0, y.coerceAtLeast(0))
        }
    }

    private fun replaceOne() {
        val query = searchField.text.toString()
        if (query.isEmpty() || matches.isEmpty()) {
            Toast.makeText(this, "Not found", Toast.LENGTH_SHORT).show()
            return
        }
        if (matchIndex !in matches.indices) matchIndex = 0
        val at = matches[matchIndex]
        snapshot()
        applyingHistory = true
        editor.text.replace(at, at + query.length, replaceField.text.toString())
        applyingHistory = false
        dirty = true
        setStatus("Unsaved")
        lastSnapshot = editor.text.toString()
        colourise(); updateGutter(); updateUndoRedo()
        refreshMatches(keepIndex = true)
        if (matches.isNotEmpty()) {
            matchIndex = ReadMeParity.nextMatchIndex(
                matches, at + replaceField.text.length
            ).coerceAtLeast(0)
            paintMatches(query)
            val next = matches[matchIndex]
            editor.setSelection(next, next + query.length)
            scrollToOffset(next)
        }
    }

    private fun replaceAll() {
        val query = searchField.text.toString()
        if (query.isEmpty()) return
        val found = findAll(query)
        if (found.isEmpty()) {
            Toast.makeText(this, "Not found", Toast.LENGTH_SHORT).show()
            return
        }
        snapshot()
        val replacement = replaceField.text.toString()
        applyingHistory = true
        // Last to first, so earlier offsets stay true.
        for (at in found.asReversed()) {
            editor.text.replace(at, at + query.length, replacement)
        }
        applyingHistory = false
        dirty = true
        setStatus("Unsaved")
        lastSnapshot = editor.text.toString()
        colourise(); updateGutter(); updateUndoRedo()
        refreshMatches()
        Toast.makeText(this, "Replaced ${found.size}", Toast.LENGTH_SHORT).show()
    }

    // ---- formatting bar ----------------------------------------------

    private fun formatTextButton(label: String, bold: Boolean, italic: Boolean,
                                 action: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 17f
            gravity = Gravity.CENTER
            contentDescription = label
            typeface = Typeface.create(Typeface.SERIF, when {
                bold && italic -> Typeface.BOLD_ITALIC
                bold -> Typeface.BOLD
                italic -> Typeface.ITALIC
                else -> Typeface.NORMAL
            })
            setTextColor(colour(R.color.reader_on_surface))
            background = ripple()
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(52))
            isClickable = true
            setOnClickListener { action() }
        }

    private fun formattingBar(): LinearLayout {
        val tint = colour(R.color.reader_on_surface)
        val scrollable = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(formatTextButton("B", bold = true, italic = false) {
                applyFormat(FormatAction.Bold)
            }.apply { contentDescription = "Bold" })
            addView(formatTextButton("I", bold = false, italic = true) {
                applyFormat(FormatAction.Italic)
            }.apply { contentDescription = "Italic" })
            addView(formatTextButton("T", bold = false, italic = false) {
                applyFormat(FormatAction.Heading)
            }.apply { contentDescription = "Heading" })
            addView(iconButton(R.drawable.ic_editor_list, "Bulleted list", tint) {
                applyFormat(FormatAction.BulletList)
            })
            addView(iconButton(R.drawable.ic_editor_checkbox, "Checkbox", tint) {
                applyFormat(FormatAction.Checkbox)
            })
            addView(iconButton(R.drawable.ic_editor_link, "Link", tint) {
                applyFormat(FormatAction.Link)
            })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            tag = "editor_format_bar"
            setBackgroundColor(colour(R.color.reader_surface_container))
            addView(HorizontalScrollView(this@EditorActivity).apply {
                isHorizontalScrollBarEnabled = false
                addView(scrollable)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(iconButton(R.drawable.ic_editor_undo, "Undo", tint) { undo() }
                .also { undoButtons += it })
            addView(iconButton(R.drawable.ic_editor_redo, "Redo", tint) { redo() }
                .also { redoButtons += it })
            addView(iconButton(R.drawable.ic_editor_more_horiz, "More formatting", tint) {
                moreRow.visibility =
                    if (moreRow.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            })
        }
    }

    private fun moreFormattingRow(): HorizontalScrollView {
        val tint = colour(R.color.reader_on_surface)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(iconButton(R.drawable.ic_editor_code, "Inline code", tint) {
                applyFormat(FormatAction.InlineCode)
            })
            addView(iconButton(R.drawable.ic_editor_quote, "Quote", tint) {
                applyFormat(FormatAction.Quote)
            })
            addView(iconButton(R.drawable.ic_editor_table, "Table", tint) {
                applyFormat(FormatAction.Table("Column"))
            })
            addView(formatTextButton("S", bold = false, italic = false) {
                applyFormat(FormatAction.Strikethrough)
            }.apply {
                contentDescription = "Strikethrough"
                paintFlags = paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
            })
            addView(iconButton(R.drawable.ic_editor_divider, "Divider", tint) {
                applyFormat(FormatAction.Divider)
            })
            addView(iconButton(R.drawable.ic_editor_outdent, "Outdent", tint) {
                applyFormat(FormatAction.Outdent)
            })
            addView(iconButton(R.drawable.ic_editor_indent, "Indent", tint) {
                applyFormat(FormatAction.Indent)
            })
            if (ext in setOf("html", "htm", "xhtml")) {
                listOf(
                    "div" to ("<div>" to "</div>"),
                    "p" to ("<p>" to "</p>"),
                    "a" to ("<a href=\"\">" to "</a>"),
                    "section" to ("<section>" to "</section>"),
                    "button" to ("<button>" to "</button>"),
                    "span" to ("<span>" to "</span>"),
                    "h1" to ("<h1>" to "</h1>"),
                    "ul" to ("<ul>\n<li>" to "</li>\n</ul>"),
                    "li" to ("<li>" to "</li>"),
                    "comment" to ("<!-- " to " -->"),
                ).forEach { (label, tags) ->
                    addView(chip(label) { wrap(tags.first, tags.second) }.apply {
                        val lp = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT)
                        lp.leftMargin = dp(6); lp.rightMargin = dp(2)
                        layoutParams = lp
                    })
                }
                addView(chip("close tag") {
                    val close = ReadMeParity.closeTagFor(
                        editor.text.toString(), editor.selectionStart.coerceAtLeast(0)
                    )
                    if (close != null) insert(close)
                    else Toast.makeText(this@EditorActivity, "Nothing to close",
                        Toast.LENGTH_SHORT).show()
                }.apply {
                    val lp = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT)
                    lp.leftMargin = dp(6); layoutParams = lp
                })
                ReadMeParity.ENTITIES.forEach { (label, entity) ->
                    addView(chip(label) { insert(entity) }.apply {
                        val lp = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT)
                        lp.leftMargin = dp(6); layoutParams = lp
                    })
                }
                addView(chip("img") { insert("<img src=\"\" alt=\"\">") }.apply {
                    val lp = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT)
                    lp.leftMargin = dp(6); layoutParams = lp
                })
            }
        }
        return HorizontalScrollView(this).apply {
            visibility = View.GONE
            tag = "editor_more_row"
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(colour(R.color.reader_surface_container))
            addView(row)
        }
    }

    /** One formatting tap is one undo step, read.me's rule. */
    private fun applyFormat(action: FormatAction) {
        if (!loaded || tooLarge || readFailed) return
        val result = MarkdownFormatting.apply(
            editor.text,
            editor.selectionStart.coerceAtLeast(0),
            editor.selectionEnd.coerceAtLeast(0),
            action
        )
        if (result.replacements.isEmpty()) return
        snapshot()
        applyingHistory = true
        for (r in result.replacements.asReversed()) {
            editor.text.replace(r.start, r.end, r.text)
        }
        applyingHistory = false
        editor.requestFocus()
        editor.setSelection(
            result.selectionStart.coerceIn(0, editor.text.length),
            result.selectionEnd.coerceIn(0, editor.text.length)
        )
        afterEdit()
    }

    private fun afterEdit() {
        dirty = true
        setStatus("Unsaved")
        lastSnapshot = editor.text.toString()
        colourise(); updateGutter(); updateUndoRedo()
        saveDraft(editor.text.toString())
    }

    // ---- contents ------------------------------------------------------

    private fun showContents() {
        val text = editor.text.toString()
        val entries = mutableListOf<Pair<String, Int>>()
        var offset = 0
        for (line in text.split('\n')) {
            val md = Regex("^(#{1,6})\\s+(.*)").find(line)
            val html = Regex("<h([1-6])[^>]*>(.*?)</h\\1>", RegexOption.IGNORE_CASE)
                .find(line)
            val code = Regex("^\\s*(?:fun|class|object|def|function)\\s+([A-Za-z_][\\w]*)")
                .find(line)
            when {
                md != null -> entries +=
                    ("  ".repeat(md.groupValues[1].length - 1) + md.groupValues[2]) to offset
                html != null -> entries +=
                    ("  ".repeat(html.groupValues[1].toInt() - 1) +
                        html.groupValues[2].replace(Regex("<[^>]+>"), "")) to offset
                code != null && ext !in setOf("md", "markdown", "txt") ->
                    entries += code.groupValues[1] to offset
            }
            offset += line.length + 1
        }
        if (entries.isEmpty()) {
            Toast.makeText(this, "No headings in this file", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Contents")
            .setItems(entries.map { it.first }.toTypedArray()) { _, which ->
                val at = entries[which].second.coerceIn(0, editor.text.length)
                editor.requestFocus()
                editor.setSelection(at)
                scrollToOffset(at)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---- overflow menu -------------------------------------------------

    private fun showMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add("Save copy")
            menu.add(if (wrapOn) "Wrap: on" else "Wrap: off")
            menu.add(
                if (gutter.visibility == View.VISIBLE) "Line numbers: on"
                else "Line numbers: off"
            )
            menu.add("Font: " + listOf("Monospace", "Sans", "Serif")[fontIndex])
            menu.add("AMOLED")
            menu.add("Export PDF")
            menu.add("Allow editing")
            setOnMenuItemClickListener { item ->
                when {
                    item.title == "Save copy" -> {
                        if (loaded && !tooLarge && !readFailed) saveCopy.launch(name)
                    }
                    item.title.toString().startsWith("Wrap") -> toggleWrap()
                    item.title.toString().startsWith("Line numbers") -> toggleLines()
                    item.title.toString().startsWith("Font") -> cycleFont()
                    item.title == "AMOLED" -> toggleAmoled()
                    item.title == "Export PDF" -> exportPdf()
                    item.title == "Allow editing" -> allowEditing.launch(arrayOf("*/*"))
                }
                true
            }
            show()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (loaded && dirty) {
            outState.putString("editor_text", editor.text.toString())
        }
    }

    // ---- load and save -------------------------------------------------

    private fun load() {
        val target = uri ?: run {
            loaded = true; cleanUtf8 = false
            editor.isEnabled = true
            setStatus("New file")
            return
        }
        setStatus("Loading")
        Thread {
            val bytes = runCatching {
                contentResolver.openInputStream(target)?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > MAX_EDIT_BYTES) { tooLarge = true; break }
                    }
                    out.toByteArray()
                }
            }.getOrNull() ?: run { readFailed = true; ByteArray(0) }
            val decoder = Charset.forName("UTF-8").newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val text = runCatching {
                decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
            }.getOrElse {
                cleanUtf8 = false
                String(bytes, Charsets.UTF_8)
            }
            runOnUiThread {
                loaded = true
                if (tooLarge) {
                    setStatus("Too large to edit")
                    return@runOnUiThread
                }
                if (readFailed) {
                    setStatus("Could not read")
                    return@runOnUiThread
                }
                lineEnding = ReadMeParity.lineEndingOf(text)
                readOnlyLarge = !ReadMeParity.editAllowed(text.length)
                applyingHistory = true
                editor.setText(
                    if (readOnlyLarge) ReadMeParity.virtualBreaks(text) else text
                )
                applyingHistory = false
                editor.isEnabled = !readOnlyLarge
                lastSnapshot = text
                loadedHash = text.hashCode()
                dirty = false
                offerDraft(text)
                setStatus(when {
                    readOnlyLarge -> "Too large to edit, read only"
                    !cleanUtf8 -> "Not UTF-8, Save copy only"
                    else -> ""
                })
                colourise(); updateGutter(); updateUndoRedo()
            }
        }.start()
    }

    private fun save(thenFinish: Boolean = false) {
        if (!loaded || tooLarge || readFailed) return
        val target = uri
        if (target == null || !cleanUtf8) {
            Toast.makeText(this, "Use Save copy for this file", Toast.LENGTH_LONG).show()
            saveCopy.launch(name)
            return
        }
        writeTo(target, copy = false, thenFinish = thenFinish)
    }

    private fun writeTo(target: Uri, copy: Boolean, thenFinish: Boolean = false) {
        if (!loaded || tooLarge || readFailed) return
        val text = editor.text.toString()
        val toWrite = ReadMeParity.withLineEnding(text, lineEnding)
        Thread {
            val ok = runCatching {
                contentResolver.openOutputStream(target, "wt")?.use {
                    it.write(toWrite.toByteArray(Charsets.UTF_8))
                } ?: error("no stream")
                true
            }.getOrDefault(false)
            runOnUiThread {
                if (ok) {
                    dirty = false
                    if (!copy) {
                        loadedHash = text.hashCode(); lastSnapshot = text
                        getSharedPreferences("editor", MODE_PRIVATE).edit()
                            .remove(draftKey()).remove(draftKey() + "_meta").apply()
                    }
                    setStatus("Saved")
                    Toast.makeText(
                        this, if (copy) "Copy saved" else "Saved", Toast.LENGTH_SHORT
                    ).show()
                } else {
                    Toast.makeText(this, "Could not save, try Save copy", Toast.LENGTH_LONG)
                        .show()
                }
                if (ok && thenFinish) finish()
            }
        }.start()
    }

    // ---- undo and redo ---------------------------------------------------

    private fun snapshot() {
        undoStack.addLast(editor.text.toString())
        if (undoStack.size > 100) undoStack.removeFirst()
        redoStack.clear()
        updateUndoRedo()
    }

    private fun undo() {
        val previous = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(editor.text.toString())
        applyingHistory = true
        editor.setText(previous)
        editor.setSelection(previous.length.coerceAtMost(editor.text.length))
        applyingHistory = false
        lastSnapshot = previous
        dirty = true; setStatus("Unsaved")
        colourise(); updateGutter(); updateUndoRedo()
    }

    private fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(editor.text.toString())
        applyingHistory = true
        editor.setText(next)
        editor.setSelection(next.length.coerceAtMost(editor.text.length))
        applyingHistory = false
        lastSnapshot = next
        dirty = true; setStatus("Unsaved")
        colourise(); updateGutter(); updateUndoRedo()
    }

    private fun updateUndoRedo() {
        undoButtons.forEach {
            it.alpha = if (undoStack.isEmpty()) 0.35f else 1f
            it.isEnabled = undoStack.isNotEmpty()
        }
        redoButtons.forEach {
            it.alpha = if (redoStack.isEmpty()) 0.35f else 1f
            it.isEnabled = redoStack.isNotEmpty()
        }
    }

    private fun wrap(before: String, after: String) {
        snapshot()
        val start = editor.selectionStart.coerceAtLeast(0)
        val end = editor.selectionEnd.coerceAtLeast(start)
        val selected = editor.text.substring(start, end)
        applyingHistory = true
        editor.text.replace(start, end, before + selected + after)
        applyingHistory = false
        if (selected.isEmpty() && before.contains("\"\"")) {
            editor.setSelection(ReadMeParity.caretInInsert(before, start))
        } else {
            editor.setSelection(start + before.length, start + before.length + selected.length)
        }
        afterEdit()
    }

    private fun insert(text: String) {
        snapshot()
        val at = editor.selectionStart.coerceAtLeast(0)
        applyingHistory = true
        editor.text.insert(at, text)
        applyingHistory = false
        editor.setSelection(ReadMeParity.caretInInsert(text, at))
        afterEdit()
    }

    // ---- view options ----------------------------------------------------

    private fun updateGutter() {
        if (!::gutter.isInitialized || gutter.visibility != View.VISIBLE) return
        val count = editor.text.count { it == '\n' } + 1
        val width = count.toString().length
        val numbers = (1..count).joinToString("\n") { it.toString().padStart(width) }
        val currentLine = editor.text.substring(
            0, editor.selectionStart.coerceIn(0, editor.text.length)
        ).count { it == '\n' }
        val spanned = android.text.SpannableString(numbers)
        val lineStart = numbers.split("\n").take(currentLine).sumOf { it.length + 1 }
        val lineEnd = (lineStart + width).coerceAtMost(numbers.length)
        if (lineStart < lineEnd) {
            spanned.setSpan(
                ForegroundColorSpan(colour(R.color.reader_primary)),
                lineStart, lineEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            spanned.setSpan(
                android.text.style.StyleSpan(Typeface.BOLD),
                lineStart, lineEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        gutter.text = spanned
    }

    private fun toggleLines() {
        gutter.visibility = if (gutter.visibility == View.VISIBLE)
            View.GONE else View.VISIBLE
        updateGutter()
    }

    private fun toggleWrap() {
        wrapOn = !wrapOn
        Settings.setWrapCodeLines(this, wrapOn)
        editor.setHorizontallyScrolling(!wrapOn)
        Toast.makeText(this, if (wrapOn) "Wrap on" else "Wrap off",
            Toast.LENGTH_SHORT).show()
    }

    private fun cycleFont() {
        fontIndex = (fontIndex + 1) % 3
        editor.typeface = when (fontIndex) {
            1 -> Typeface.SANS_SERIF; 2 -> Typeface.SERIF; else -> Typeface.MONOSPACE
        }
        gutter.typeface = editor.typeface
    }

    private fun applyAmoled(on: Boolean) {
        val bg = if (on) Color.BLACK else Color.TRANSPARENT
        editor.setBackgroundColor(bg)
        // The gutter keeps its themed strip when AMOLED goes off, and its
        // numbers stay readable on black when it goes on.
        gutter.setBackgroundColor(
            if (on) Color.BLACK else colour(R.color.reader_surface_container_low)
        )
        gutter.setTextColor(
            if (on) Color.rgb(189, 189, 189)
            else colour(R.color.reader_on_surface_variant)
        )
        editor.setTextColor(
            if (on) Color.WHITE else colour(R.color.reader_on_surface)
        )
    }

    private fun toggleAmoled() {
        val prefs = getSharedPreferences("editor", MODE_PRIVATE)
        val on = !prefs.getBoolean("amoled", false)
        prefs.edit().putBoolean("amoled", on).apply()
        applyAmoled(on)
        Toast.makeText(this, if (on) "AMOLED on" else "AMOLED off",
            Toast.LENGTH_SHORT).show()
    }

    // ---- drafts and outside changes ---------------------------------------

    private fun draftKey(): String {
        val raw = (uri?.toString() ?: name).toByteArray(Charsets.UTF_8)
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(raw)
        return "draft_" + digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun saveDraft(text: String) {
        if (text.length > 200_000) return
        getSharedPreferences("editor", MODE_PRIVATE).edit()
            .putString(draftKey(), text)
            .putString(draftKey() + "_meta", (uri?.toString() ?: "") + "\n" + name)
            .apply()
    }

    private fun offerDraft(loadedText: String) {
        val draft = getSharedPreferences("editor", MODE_PRIVATE)
            .getString(draftKey(), null) ?: return
        if (draft == loadedText || draft.isBlank()) return
        AlertDialog.Builder(this).setTitle("Draft found")
            .setMessage("Restore unsaved draft?")
            .setPositiveButton("Restore") { _, _ ->
                applyingHistory = true; editor.setText(draft); applyingHistory = false
                dirty = true; setStatus("Draft restored")
                colourise(); updateGutter()
            }
            .setNeutralButton("Save copy") { _, _ ->
                applyingHistory = true; editor.setText(draft); applyingHistory = false
                dirty = true; setStatus("Draft restored")
                colourise(); updateGutter()
                saveCopy.launch(name)
            }
            .setNegativeButton("Discard") { _, _ ->
                getSharedPreferences("editor", MODE_PRIVATE).edit()
                    .remove(draftKey()).remove(draftKey() + "_meta").apply()
            }.show()
    }

    override fun onResume() {
        super.onResume()
        val target = uri ?: return
        if (!loaded || loadedHash == 0) return
        Thread {
            val text = runCatching {
                contentResolver.openInputStream(target)?.use {
                    String(it.readBytes(), Charsets.UTF_8)
                }
            }.getOrNull()
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (text == null) {
                    if (lastExternalHash != -1) {
                        lastExternalHash = -1
                        AlertDialog.Builder(this).setTitle("File deleted")
                            .setMessage(
                                "This file was deleted or can no longer be read. " +
                                    "Your text here is kept as a draft."
                            )
                            .setPositiveButton("Save copy") { _, _ -> saveCopy.launch(name) }
                            .setNegativeButton("Keep editing", null).show()
                    }
                    return@runOnUiThread
                }
                if (text.hashCode() == loadedHash || text.hashCode() == lastExternalHash) {
                    return@runOnUiThread
                }
                lastExternalHash = text.hashCode()
                if (!dirty) {
                    AlertDialog.Builder(this).setTitle("File changed")
                        .setMessage("This file changed outside Reader. Reload it?")
                        .setPositiveButton("Reload") { _, _ ->
                            applyingHistory = true; editor.setText(text)
                            applyingHistory = false; loadedHash = text.hashCode()
                            lineEnding = ReadMeParity.lineEndingOf(text)
                            lastSnapshot = text; colourise(); updateGutter()
                        }
                        .setNegativeButton("Keep mine", null).show()
                } else {
                    AlertDialog.Builder(this).setTitle("File changed")
                        .setMessage(
                            "This file changed outside Reader and you have unsaved " +
                                "changes. Overwrite the outside change with yours?"
                        )
                        .setPositiveButton("Overwrite") { _, _ -> save() }
                        .setNeutralButton("Reload theirs") { _, _ ->
                            applyingHistory = true; editor.setText(text)
                            applyingHistory = false; loadedHash = text.hashCode()
                            dirty = false; lastSnapshot = text
                            colourise(); updateGutter()
                        }
                        .setNegativeButton("Keep mine", null).show()
                }
            }
        }.start()
    }

    /** Row 45: the re-picked file must be this file before its grant is taken. */
    private fun checkAllowEditing(picked: Uri) {
        Thread {
            var pickedName = ""
            var pickedSize = -1L
            runCatching {
                contentResolver.query(
                    picked,
                    arrayOf(
                        android.provider.OpenableColumns.DISPLAY_NAME,
                        android.provider.OpenableColumns.SIZE
                    ),
                    null, null, null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        pickedName = cursor.getString(0).orEmpty()
                        pickedSize = if (cursor.isNull(1)) -1L else cursor.getLong(1)
                    }
                }
            }
            val pickedText = runCatching {
                contentResolver.openInputStream(picked)?.use {
                    String(it.readBytes(), Charsets.UTF_8)
                }
            }.getOrNull()
            val same = ReadMeParity.sameFile(
                name, lastSnapshot.toByteArray(Charsets.UTF_8).size.toLong(),
                lastSnapshot.hashCode(),
                pickedName, pickedSize, pickedText?.hashCode()
            )
            runOnUiThread {
                if (!same) {
                    Toast.makeText(
                        this, "That is not the same file", Toast.LENGTH_LONG
                    ).show()
                    return@runOnUiThread
                }
                runCatching {
                    contentResolver.takePersistableUriPermission(
                        picked,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                }
                uri = picked
                cleanUtf8 = true
                Toast.makeText(this, "Editing allowed for this file", Toast.LENGTH_SHORT)
                    .show()
            }
        }.start()
    }

    /** Enter on a list or quote line writes the next marker, read.me's rule. */
    private var continuingList = false
    private fun continueList() {
        if (continuingList) return
        val cursor = editor.selectionStart
        if (cursor <= 0 || cursor > editor.text.length) return
        if (editor.text[cursor - 1] != '\n') return
        val text = editor.text.toString()
        val lineStart = text.lastIndexOf('\n', cursor - 2) + 1
        val prevLine = text.substring(lineStart, cursor - 1)
        val linesAbove = text.substring(0, lineStart).split('\n').asSequence()
        val action = ListContinuation.onEnter(prevLine, prevLine.length, linesAbove)
            ?: return
        continuingList = true
        editor.post {
            applyingHistory = true
            when (action) {
                is ListContinuation.Action.Continue -> {
                    // The plain newline is already in; add only the prefix.
                    val prefix = action.insertText.removePrefix("\n")
                    val at = editor.selectionStart.coerceAtLeast(0)
                    editor.text.insert(at, prefix)
                    editor.setSelection(at + prefix.length)
                }
                is ListContinuation.Action.EndList -> {
                    // Clear the empty item line and the newline just typed.
                    val from = lineStart + action.deleteStartColumn
                    val to = (lineStart + action.deleteEndColumn + 1)
                        .coerceAtMost(editor.text.length)
                    if (from < to) editor.text.delete(from, to)
                    editor.setSelection(from.coerceAtMost(editor.text.length))
                }
            }
            applyingHistory = false
            continuingList = false
            updateGutter()
        }
    }

    /** Row 56: Markdown/text PDF export with a colour choice. */
    private fun exportPdf() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            Toast.makeText(this, "PDF export needs Android 10 or newer",
                Toast.LENGTH_LONG).show(); return
        }
        AlertDialog.Builder(this)
            .setTitle("Export PDF colours")
            .setItems(arrayOf("Light for print", "Dark", "AMOLED")) { _, which ->
                exportPdfWith(which)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun exportPdfWith(colourChoice: Int) {
        val text = editor.text.toString()
        Thread {
            val ok = runCatching {
                val doc = android.graphics.pdf.PdfDocument()
                val ground = when (colourChoice) {
                    1 -> Color.rgb(22, 27, 34)
                    2 -> Color.BLACK
                    else -> Color.WHITE
                }
                val ink = if (colourChoice == 0) Color.rgb(36, 41, 47) else Color.WHITE
                val paint = android.graphics.Paint().apply {
                    textSize = 12f
                    color = ink
                }
                // Headings larger and bold, fenced code monospace, as rendered.
                data class PdfLine(val text: String, val size: Float, val bold: Boolean,
                    val mono: Boolean)
                val lines = mutableListOf<PdfLine>()
                var inFence = false
                for (raw in text.lines()) {
                    if (raw.trimStart().startsWith("```")) {
                        inFence = !inFence
                        continue
                    }
                    val heading = Regex("^(#{1,6})\\s+(.*)").find(raw)
                    val shown = when {
                        inFence -> raw
                        heading != null -> heading.groupValues[2]
                        else -> raw.replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
                            .replace(Regex("`([^`]+)`"), "$1")
                    }
                    val size = when {
                        heading == null -> 12f
                        heading.groupValues[1].length == 1 -> 20f
                        heading.groupValues[1].length == 2 -> 17f
                        else -> 14f
                    }
                    val width = if (size > 12f) 55 else 95
                    shown.chunked(width).ifEmpty { listOf("") }.forEach {
                        lines += PdfLine(it, size, heading != null, inFence)
                    }
                }
                var pageIndex = 0
                var at = 0
                while (at < lines.size || pageIndex == 0) {
                    val page = doc.startPage(android.graphics.pdf.PdfDocument.PageInfo
                        .Builder(595, 842, pageIndex + 1).create())
                    page.canvas.drawColor(ground)
                    var y = 56f
                    while (at < lines.size && y < 800f) {
                        val line = lines[at]
                        paint.textSize = line.size
                        paint.typeface = when {
                            line.mono -> Typeface.MONOSPACE
                            line.bold -> Typeface.DEFAULT_BOLD
                            else -> Typeface.DEFAULT
                        }
                        page.canvas.drawText(line.text, 40f, y, paint)
                        y += line.size * 1.45f
                        at++
                    }
                    doc.finishPage(page)
                    pageIndex++
                    if (at >= lines.size) break
                }
                val fileName = name.substringBeforeLast('.') + ".pdf"
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/pdf")
                    put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "Download/Reader")
                }
                val target = contentResolver.insert(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("no target")
                contentResolver.openOutputStream(target)?.use { doc.writeTo(it) }
                    ?: error("no stream")
                doc.close(); true
            }.getOrDefault(false)
            runOnUiThread {
                Toast.makeText(this,
                    if (ok) "PDF saved to Downloads/Reader" else "PDF export failed",
                    Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    /** Live colours: headings, keywords, strings and comments, capped for size. */
    private fun colourise() {
        val text = editor.text ?: return
        if (!ReadMeParity.colourAllowed(text.length)) return
        text.getSpans(0, text.length, ForegroundColorSpan::class.java)
            .forEach { text.removeSpan(it) }
        // One tokenising pass, TextMate order: see EditorColours. The palette
        // is the viewer's own highlight colours, light and dark.
        fun rgb(light: Triple<Int, Int, Int>, darkRgb: Triple<Int, Int, Int>): Int {
            val c = if (dark) darkRgb else light
            return Color.rgb(c.first, c.second, c.third)
        }
        val colours = mapOf(
            EditorColours.Kind.KEYWORD to rgb(Triple(124, 58, 237), Triple(196, 181, 253)),
            EditorColours.Kind.STRING to rgb(Triple(21, 128, 61), Triple(134, 239, 172)),
            EditorColours.Kind.COMMENT to Color.GRAY,
            EditorColours.Kind.NUMBER to rgb(Triple(180, 83, 9), Triple(251, 191, 36)),
            EditorColours.Kind.TYPE to rgb(Triple(190, 24, 93), Triple(249, 168, 212)),
            EditorColours.Kind.FUNCTION to rgb(Triple(24, 90, 189), Triple(127, 193, 245)),
            EditorColours.Kind.PROPERTY to rgb(Triple(14, 116, 144), Triple(103, 232, 249)),
            EditorColours.Kind.HEADING to rgb(Triple(24, 90, 189), Triple(127, 193, 245)),
            EditorColours.Kind.LINK to rgb(Triple(9, 105, 218), Triple(68, 147, 248)),
            EditorColours.Kind.TAG to rgb(Triple(24, 90, 189), Triple(127, 193, 245)),
        )
        for (token in EditorColours.tokens(text, ext)) {
            text.setSpan(
                ForegroundColorSpan(colours.getValue(token.kind)),
                token.start, token.end,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        if (searchPanel.visibility == View.VISIBLE) paintMatches(searchField.text.toString())
    }

    private fun confirmLeave() {
        if (!dirty) {
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Unsaved changes")
            .setItems(arrayOf("Save", "Save a copy", "Discard", "Cancel")) { _, which ->
                when (which) {
                    0 -> save(thenFinish = true)
                    1 -> {
                        finishAfterCopy = true
                        saveCopy.launch(name)
                    }
                    2 -> finish()
                }
            }
            .show()
    }

    companion object {
        const val EXTRA_NAME = "editor_name"
        private const val MAX_EDIT_BYTES = 12 * 1024 * 1024

        fun intent(context: android.content.Context, uri: Uri, name: String): Intent =
            Intent(context, EditorActivity::class.java)
                .setData(uri)
                .putExtra(EXTRA_NAME, name)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }
}
