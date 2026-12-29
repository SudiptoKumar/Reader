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
        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            isFillViewport = true
            addView(editor)
        })
        setContentView(root)
        onBackPressedDispatcher.addCallback(
            this,
            object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = confirmLeave()
            }
        )
        load()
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
        val target = uri ?: return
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
                dirty = false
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
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
            addView(find)
            addView(replace)
        }
        AlertDialog.Builder(this)
            .setTitle("Find and replace")
            .setView(box)
            .setPositiveButton("Replace all") { _, _ ->
                val from = find.text.toString()
                if (from.isEmpty()) return@setPositiveButton
                snapshot()
                val whole = editor.text.toString()
                val count = whole.split(from).size - 1
                applyingHistory = true
                editor.setText(whole.replace(from, replace.text.toString()))
                applyingHistory = false
                dirty = true
                Toast.makeText(this, "Replaced $count", Toast.LENGTH_SHORT).show()
                colourise()
            }
            .setNeutralButton("Find next") { _, _ ->
                val from = find.text.toString()
                if (from.isEmpty()) return@setNeutralButton
                val whole = editor.text.toString()
                var at = whole.indexOf(from, editor.selectionEnd.coerceAtLeast(0))
                if (at < 0) at = whole.indexOf(from)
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
