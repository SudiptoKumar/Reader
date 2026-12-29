package io.github.sudiptokumar.reader

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.Spannable
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * The read.me editor half, fresh in Reader: edit a text, Markdown, code, CSV or
 * HTML file with live colours, formatting and HTML shortcut bars, find and
 * replace, undo and redo, then save back to the same file or save a copy.
 * A file that is not clean UTF-8 is never overwritten; saving a copy is offered
 * instead, so editing cannot corrupt it.
 */
class EditorActivity : ComponentActivity() {

    private lateinit var editor: EditText
    private lateinit var status: TextView
    private lateinit var gutter: TextView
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

    private val saveCopy = registerForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { target ->
        if (target != null) writeTo(target, copy = true)
    }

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
        }
        root.addView(bar(listOf(
            "Save" to { save() },
            "Save copy" to { if (loaded && !tooLarge && !readFailed) saveCopy.launch(name) },
            "Undo" to { undo() },
            "Redo" to { redo() },
            "Find" to { findReplace() },
            "Lines" to { toggleLines() },
            "Wrap" to { toggleWrap() },
            "Font" to { cycleFont() },
            "AMOLED" to { toggleAmoled() },
            "PDF" to { exportPdf() },
        )))
        if (ext in setOf("md", "markdown", "mdx", "txt")) {
            root.addView(bar(listOf(
                "B" to { wrap("**", "**") },
                "I" to { wrap("*", "*") },
                "H" to { linePrefix("## ") },
                "List" to { linePrefix("- ") },
                "Task" to { linePrefix("- [ ] ") },
                "Quote" to { linePrefix("> ") },
                "Code" to { wrap("`", "`") },
                "Link" to { wrap("[", "](url)") },
                "Table" to { insert("\n| A | B |\n|---|---|\n| 1 | 2 |\n") },
                "Line" to { insert("\n---\n") },
            )))
        }
        if (ext in setOf("html", "htm", "xhtml")) {
            root.addView(bar(listOf(
                "div" to { wrap("<div>", "</div>") },
                "p" to { wrap("<p>", "</p>") },
                "a" to { wrap("<a href=\"\">", "</a>") },
                "img" to { insert("<img src=\"\" alt=\"\">") },
                "section" to { wrap("<section>", "</section>") },
                "button" to { wrap("<button>", "</button>") },
                "span" to { wrap("<span>", "</span>") },
                "h1" to { wrap("<h1>", "</h1>") },
                "ul" to { wrap("<ul>\n<li>", "</li>\n</ul>") },
                "Comment" to { wrap("<!-- ", " -->") },
            )))
        }
        status = TextView(this).apply {
            text = name
            setPadding(24, 8, 24, 8)
        }
        root.addView(status)
        editor = EditText(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 14f
            gravity = Gravity.TOP or Gravity.START
            setPadding(24, 16, 24, 16)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            minHeight = 600
        }
        editor.isEnabled = false
        gutter = TextView(this).apply {
            typeface = Typeface.MONOSPACE; textSize = 14f
            setPadding(16, 16, 8, 16); visibility = android.view.View.GONE
        }
        val editRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(gutter)
            addView(editor, LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            isFillViewport = true
            addView(editRow)
        })
        setContentView(root)
        onBackPressedDispatcher.addCallback(
            this,
            object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = confirmLeave()
            }
        )
        load()
        if (getSharedPreferences("editor", MODE_PRIVATE).getBoolean("amoled", false)) {
            editor.setBackgroundColor(Color.BLACK); gutter.setBackgroundColor(Color.BLACK)
            editor.setTextColor(Color.WHITE)
        }
        savedInstanceState?.getString("editor_text")?.let { restored ->
            editor.post {
                if (loaded && !tooLarge) {
                    applyingHistory = true
                    editor.setText(restored)
                    applyingHistory = false
                    dirty = true
                    status.text = "$name  •  unsaved"
                    colourise()
                }
            }
        }
        editor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (applyingHistory) return
                dirty = true
                status.text = "$name  •  unsaved"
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
                saveDraft(now)
                continueList(now)
            }
        })
    }

    private fun bar(items: List<Pair<String, () -> Unit>>): HorizontalScrollView {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((label, action) in items) {
            row.addView(Button(this).apply {
                text = label
                setOnClickListener { action() }
            })
        }
        return HorizontalScrollView(this).apply { addView(row) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (loaded && dirty) {
            outState.putString("editor_text", editor.text.toString())
        }
    }

    private fun load() {
        val target = uri ?: run {
            loaded = true; cleanUtf8 = false
            editor.isEnabled = true
            status.text = "$name  •  new file, Save copy to keep"
            return
        }
        status.text = "$name  •  loading"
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
                    status.text = "$name  •  too large to edit here"
                    return@runOnUiThread
                }
                if (readFailed) {
                    status.text = "$name  •  could not read this file"
                    return@runOnUiThread
                }
                applyingHistory = true
                editor.setText(text)
                applyingHistory = false
                editor.isEnabled = true
                lastSnapshot = text
                loadedHash = text.hashCode()
                dirty = false
                offerDraft(text)
                status.text = if (cleanUtf8) name else
                    "$name  •  not UTF-8, Save copy only"
                colourise()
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
        Thread {
            val ok = runCatching {
                contentResolver.openOutputStream(target, "wt")?.use {
                    it.write(text.toByteArray(Charsets.UTF_8))
                } ?: error("no stream")
                true
            }.getOrDefault(false)
            runOnUiThread {
                if (ok) {
                    dirty = false
                    if (!copy) {
                        loadedHash = text.hashCode(); lastSnapshot = text
                        getSharedPreferences("editor", MODE_PRIVATE).edit()
                            .remove(draftKey()).apply()
                    }
                    status.text = name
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

    private fun snapshot() {
        undoStack.addLast(editor.text.toString())
        if (undoStack.size > 100) undoStack.removeFirst()
        redoStack.clear()
    }

    private fun undo() {
        val previous = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(editor.text.toString())
        applyingHistory = true
        editor.setText(previous)
        editor.setSelection(previous.length.coerceAtMost(editor.text.length))
        applyingHistory = false
        lastSnapshot = previous
        colourise()
    }

    private fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(editor.text.toString())
        applyingHistory = true
        editor.setText(next)
        editor.setSelection(next.length.coerceAtMost(editor.text.length))
        applyingHistory = false
        lastSnapshot = next
        colourise()
    }

    private fun wrap(before: String, after: String) {
        snapshot()
        val start = editor.selectionStart.coerceAtLeast(0)
        val end = editor.selectionEnd.coerceAtLeast(start)
        val selected = editor.text.substring(start, end)
        editor.text.replace(start, end, before + selected + after)
        editor.setSelection(start + before.length, start + before.length + selected.length)
    }

    private fun linePrefix(prefix: String) {
        snapshot()
        val at = editor.selectionStart.coerceAtLeast(0)
        val lineStart = editor.text.lastIndexOf('\n', (at - 1).coerceAtLeast(0)) + 1
        editor.text.insert(lineStart, prefix)
        editor.setSelection(at + prefix.length)
    }

    private fun insert(text: String) {
        snapshot()
        val at = editor.selectionStart.coerceAtLeast(0)
        editor.text.insert(at, text)
        editor.setSelection(at + text.length)
    }

    private fun findReplace() {
        val find = EditText(this).apply { hint = "Find" }
        val replace = EditText(this).apply { hint = "Replace with" }
        val matchCase = android.widget.CheckBox(this).apply { text = "Match case" }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
            addView(find)
            addView(replace)
            addView(matchCase)
            addView(Button(this@EditorActivity).apply {
                text = "Replace one"
                setOnClickListener {
                    val from = find.text.toString()
                    if (from.isEmpty()) return@setOnClickListener
                    val whole = editor.text.toString()
                    var at = whole.indexOf(from, editor.selectionStart.coerceAtLeast(0),
                        ignoreCase = !matchCase.isChecked)
                    if (at < 0) at = whole.indexOf(from,
                        ignoreCase = !matchCase.isChecked)
                    if (at >= 0) {
                        snapshot()
                        editor.text.replace(at, at + from.length, replace.text.toString())
                        editor.setSelection(at + replace.text.length)
                        dirty = true
                    } else Toast.makeText(this@EditorActivity, "Not found",
                        Toast.LENGTH_SHORT).show()
                }
            })
        }
        AlertDialog.Builder(this)
            .setTitle("Find and replace")
            .setView(box)
            .setPositiveButton("Replace all") { _, _ ->
                val from = find.text.toString()
                if (from.isEmpty()) return@setPositiveButton
                snapshot()
                val whole = editor.text.toString()
                val count = if (matchCase.isChecked) whole.split(from).size - 1
                    else Regex(Regex.escape(from), RegexOption.IGNORE_CASE)
                        .findAll(whole).count()
                applyingHistory = true
                editor.setText(
                    if (matchCase.isChecked) whole.replace(from, replace.text.toString())
                    else Regex(Regex.escape(from), RegexOption.IGNORE_CASE)
                        .replace(whole) { replace.text.toString() })
                applyingHistory = false
                dirty = true
                Toast.makeText(this, "Replaced $count", Toast.LENGTH_SHORT).show()
                colourise()
            }
            .setNeutralButton("Find next") { _, _ ->
                val from = find.text.toString()
                if (from.isEmpty()) return@setNeutralButton
                val whole = editor.text.toString()
                var at = whole.indexOf(from, editor.selectionEnd.coerceAtLeast(0),
                    ignoreCase = !matchCase.isChecked)
                if (at < 0) at = whole.indexOf(from, ignoreCase = !matchCase.isChecked)
                if (at >= 0) {
                    editor.requestFocus()
                    editor.setSelection(at, at + from.length)
                } else {
                    Toast.makeText(this, "Not found", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }


    private fun updateGutter() {
        if (!::gutter.isInitialized || gutter.visibility != android.view.View.VISIBLE) return
        val count = editor.text.count { it == '\n' } + 1
        gutter.text = (1..count).joinToString("\n")
    }
    private fun toggleLines() {
        gutter.visibility = if (gutter.visibility == android.view.View.VISIBLE)
            android.view.View.GONE else android.view.View.VISIBLE
        updateGutter()
    }
    private fun toggleWrap() {
        wrapOn = !wrapOn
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
    private fun toggleAmoled() {
        val prefs = getSharedPreferences("editor", MODE_PRIVATE)
        val on = !prefs.getBoolean("amoled", false)
        prefs.edit().putBoolean("amoled", on).apply()
        val bg = if (on) Color.BLACK else Color.TRANSPARENT
        editor.setBackgroundColor(bg); gutter.setBackgroundColor(bg)
        editor.setTextColor(if (on) Color.WHITE else Color.rgb(32,32,32))
        Toast.makeText(this, if (on) "AMOLED on" else "AMOLED off",
            Toast.LENGTH_SHORT).show()
    }
    private fun draftKey(): String {
        val raw = (uri?.toString() ?: name).toByteArray(Charsets.UTF_8)
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(raw)
        return "draft_" + digest.joinToString("") { "%02x".format(it) }.take(32)
    }
    private fun saveDraft(text: String) {
        if (text.length > 200_000) return
        getSharedPreferences("editor", MODE_PRIVATE).edit()
            .putString(draftKey(), text).apply()
    }
    private fun offerDraft(loadedText: String) {
        val draft = getSharedPreferences("editor", MODE_PRIVATE)
            .getString(draftKey(), null) ?: return
        if (draft == loadedText || draft.isBlank()) return
        AlertDialog.Builder(this).setTitle("Draft found")
            .setMessage("Restore unsaved draft?")
            .setPositiveButton("Restore") { _, _ ->
                applyingHistory = true; editor.setText(draft); applyingHistory = false
                dirty = true; status.text = "$name  •  draft restored"; colourise()
            }
            .setNegativeButton("Discard") { _, _ ->
                getSharedPreferences("editor", MODE_PRIVATE).edit()
                    .remove(draftKey()).apply()
            }.show()
    }
    override fun onResume() {
        super.onResume()
        val target = uri ?: return
        if (!loaded || dirty || loadedHash == 0) return
        Thread {
            val text = runCatching {
                contentResolver.openInputStream(target)?.use {
                    String(it.readBytes(), Charsets.UTF_8)
                }
            }.getOrNull() ?: return@Thread
            if (text.hashCode() != loadedHash && !dirty) runOnUiThread {
                if (dirty) return@runOnUiThread
                AlertDialog.Builder(this).setTitle("File changed")
                    .setMessage("This file changed outside Reader. Reload it?")
                    .setPositiveButton("Reload") { _, _ ->
                        applyingHistory = true; editor.setText(text)
                        applyingHistory = false; loadedHash = text.hashCode()
                        lastSnapshot = text; colourise()
                    }
                    .setNegativeButton("Keep mine", null).show()
            }
        }.start()
    }
    private var continuingList = false
    private fun continueList(now: String) {
        if (continuingList || !now.endsWith("\n")) return
        val lines = now.dropLast(1).split("\n")
        val prev = lines.lastOrNull() ?: return
        val prefix = when {
            prev.trimStart().startsWith("- [ ] ") || prev.trimStart().startsWith("- [x] ") ->
                prev.takeWhile { it == ' ' } + "- [ ] "
            prev.trimStart().startsWith("- ") -> prev.takeWhile { it == ' ' } + "- "
            Regex("^\\s*\\d+\\. ").containsMatchIn(prev) -> {
                val n = Regex("(\\d+)\\.").find(prev)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                prev.takeWhile { it == ' ' } + "${n + 1}. "
            }
            else -> return
        }
        if (prev.trim() in setOf("-", "- [ ]")) return
        continuingList = true
        editor.post {
            val at = editor.selectionStart.coerceAtLeast(0)
            editor.text.insert(at, prefix)
            editor.setSelection(at + prefix.length)
            continuingList = false
        }
    }
    private fun exportPdf() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            Toast.makeText(this, "PDF export needs Android 10 or newer",
                Toast.LENGTH_LONG).show(); return
        }
        val text = editor.text.toString()
        Thread {
            val ok = runCatching {
                val doc = android.graphics.pdf.PdfDocument()
                val paint = android.graphics.Paint().apply { textSize = 12f }
                val lines = text.lines().flatMap { it.chunked(95).ifEmpty { listOf("") } }
                lines.chunked(48).forEachIndexed { pageIndex, chunk ->
                    val page = doc.startPage(android.graphics.pdf.PdfDocument.PageInfo
                        .Builder(595, 842, pageIndex + 1).create())
                    chunk.forEachIndexed { i, line ->
                        page.canvas.drawText(line, 40f, 50f + i * 16f, paint)
                    }
                    doc.finishPage(page)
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
    fun replaceOneForTest() = Unit

    /** Live colours: headings, keywords, strings and comments, capped for size. */
    private fun colourise() {
        val text = editor.text ?: return
        if (text.length > 200_000) return
        text.getSpans(0, text.length, ForegroundColorSpan::class.java)
            .forEach { text.removeSpan(it) }
        val dark = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val keyword = if (dark) Color.rgb(196, 181, 253) else Color.rgb(124, 58, 237)
        val string = if (dark) Color.rgb(134, 239, 172) else Color.rgb(21, 128, 61)
        val comment = Color.GRAY
        val heading = if (dark) Color.rgb(127, 193, 245) else Color.rgb(24, 90, 189)
        fun paint(regex: Regex, colour: Int) {
            for (match in regex.findAll(text)) {
                text.setSpan(
                    ForegroundColorSpan(colour), match.range.first, match.range.last + 1,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        paint(Regex("(?m)^#{1,6} .*"), heading)
        paint(
            Regex(
                "\\b(fun|val|var|class|object|import|return|if|else|for|while|def|" +
                    "function|const|let|public|private|void|int|new|try|catch)\\b"
            ),
            keyword
        )
        paint(Regex("\"[^\"\\n]*\"|'[^'\\n]*'"), string)
        paint(Regex("//[^\\n]*|#[^\\n]*|<!--[^\\n]*-->"), comment)
    }

    private fun confirmLeave() {
        if (!dirty) {
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Unsaved changes")
            .setMessage("Save before leaving?")
            .setPositiveButton("Save") { _, _ -> save(thenFinish = true) }
            .setNeutralButton("Discard") { _, _ -> finish() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    companion object {
        const val EXTRA_NAME = "editor_name"
        private const val MAX_EDIT_BYTES = 4 * 1024 * 1024

        fun intent(context: android.content.Context, uri: Uri, name: String): Intent =
            Intent(context, EditorActivity::class.java)
                .setData(uri)
                .putExtra(EXTRA_NAME, name)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }
}
