package io.github.sudiptokumar.reader

/**
 * The editor's syntax colours, tokenised the way a TextMate grammar reads a
 * file: one pass, left to right, and the first rule that matches at a place
 * owns it, so a keyword inside a string or a comment is never coloured as a
 * keyword and spans never overlap. read.me colours its editor with TextMate
 * grammars; this is the same reading order for the file kinds Reader edits
 * (Markdown, HTML/XML, CSS, JSON/YAML/TOML/INI, and code), kept pure so it
 * can be tested without a screen. EditorActivity paints the tokens.
 */
internal object EditorColours {

    enum class Kind { KEYWORD, STRING, COMMENT, NUMBER, TYPE, FUNCTION, PROPERTY, HEADING, LINK, TAG }

    data class Token(val start: Int, val end: Int, val kind: Kind)

    private val KEYWORDS = setOf(
        // Kotlin / Java / C family / JS / TS
        "fun", "val", "var", "class", "object", "interface", "import", "package",
        "return", "if", "else", "for", "while", "do", "when", "switch", "case",
        "break", "continue", "function", "const", "let", "public", "private",
        "protected", "static", "void", "int", "long", "float", "double", "bool",
        "boolean", "char", "new", "try", "catch", "finally", "throw", "throws",
        "extends", "implements", "abstract", "final", "override", "suspend",
        "async", "await", "yield", "typeof", "instanceof", "in", "of", "is",
        "as", "null", "true", "false", "this", "super", "enum", "struct",
        "namespace", "using", "template", "typename", "virtual", "inline",
        "export", "default", "from", "delete", "void", "unsigned", "signed",
        // Python / Ruby / shell-ish
        "def", "lambda", "pass", "with", "global", "nonlocal", "assert",
        "elif", "None", "True", "False", "and", "or", "not", "end", "then",
        "fi", "done", "esac", "echo",
        // Go / Rust / Swift
        "func", "go", "defer", "chan", "map", "range", "fn", "mut", "impl",
        "trait", "pub", "mod", "match", "guard", "protocol", "extension",
        // SQL
        "SELECT", "FROM", "WHERE", "INSERT", "UPDATE", "DELETE", "CREATE",
        "TABLE", "JOIN", "GROUP", "ORDER", "BY", "LIMIT",
    )

    private val MARKDOWN = setOf("md", "markdown", "mdown", "mkd")
    private val MARKUP = setOf("html", "htm", "xhtml", "xml", "vue", "svg")
    private val STYLE = setOf("css", "scss", "less", "sass")
    private val DATA = setOf("json", "jsonc", "yaml", "yml", "toml", "ini", "cfg", "conf", "properties")
    private val HASH_COMMENT = setOf(
        "py", "rb", "sh", "bash", "zsh", "pl", "pm", "r", "jl", "ex", "exs",
        "yaml", "yml", "toml", "ini", "cfg", "conf", "properties", "ps1",
    )
    private val DASH_COMMENT = setOf("sql", "lua", "hs", "elm")

    /** The tokens of [text] read as a file with extension [ext], in order. */
    fun tokens(text: CharSequence, ext: String): List<Token> {
        val e = ext.lowercase()
        val out = ArrayList<Token>()
        val n = text.length
        var i = 0
        var lineStart = true
        while (i < n) {
            val c = text[i]
            if (c == '\n') {
                lineStart = true
                i++
                continue
            }
            val rest = { len: Int -> if (i + len <= n) text.subSequence(i, i + len).toString() else "" }
            when {
                // Comments own everything to their end, strings included.
                rest(2) == "//" && e !in HASH_COMMENT && e !in MARKDOWN -> {
                    val end = lineEnd(text, i)
                    out += Token(i, end, Kind.COMMENT)
                    i = end
                }
                rest(2) == "/*" && e !in MARKDOWN -> {
                    val close = indexOf(text, "*/", i + 2)
                    val end = if (close < 0) n else close + 2
                    out += Token(i, end, Kind.COMMENT)
                    i = end
                }
                rest(4) == "<!--" -> {
                    val close = indexOf(text, "-->", i + 4)
                    val end = if (close < 0) n else close + 3
                    out += Token(i, end, Kind.COMMENT)
                    i = end
                }
                c == '#' && (e in HASH_COMMENT || (e in DATA && lineStart)) -> {
                    val end = lineEnd(text, i)
                    out += Token(i, end, Kind.COMMENT)
                    i = end
                }
                rest(2) == "--" && e in DASH_COMMENT -> {
                    val end = lineEnd(text, i)
                    out += Token(i, end, Kind.COMMENT)
                    i = end
                }
                // Markdown structure, line by line.
                e in MARKDOWN && lineStart && c == '#' -> {
                    val end = lineEnd(text, i)
                    out += Token(i, end, Kind.HEADING)
                    i = end
                }
                e in MARKDOWN && lineStart && c == '>' -> {
                    val end = lineEnd(text, i)
                    out += Token(i, end, Kind.COMMENT)
                    i = end
                }
                e in MARKDOWN && rest(3) == "```" -> {
                    val end = lineEnd(text, i)
                    out += Token(i, end, Kind.KEYWORD)
                    i = end
                }
                // Strings, template and triple-quoted included; an unterminated
                // one stops at the line's end, as grammars recover.
                c == '"' || c == '\'' || c == '`' -> {
                    val end = stringEnd(text, i, c)
                    val kind = if (e in DATA && nextNonSpaceIs(text, end, ':')) {
                        Kind.PROPERTY
                    } else {
                        Kind.STRING
                    }
                    out += Token(i, end, kind)
                    i = end
                }
                // Markup tags and their attribute names.
                e in MARKUP && c == '<' && i + 1 < n &&
                    (text[i + 1].isLetter() || text[i + 1] == '/' || text[i + 1] == '!') -> {
                    var j = i + 1
                    if (j < n && text[j] == '/') j++
                    while (j < n && (text[j].isLetterOrDigit() || text[j] == '-')) j++
                    out += Token(i, j, Kind.TAG)
                    i = tagRest(text, j, out)
                }
                // Annotations and decorators.
                c == '@' && i + 1 < n && text[i + 1].isLetter() -> {
                    var j = i + 1
                    while (j < n && (text[j].isLetterOrDigit() || text[j] == '_')) j++
                    out += Token(i, j, Kind.TYPE)
                    i = j
                }
                c.isDigit() && (i == 0 || !text[i - 1].isLetterOrDigit()) -> {
                    var j = i
                    if (rest(2) == "0x" || rest(2) == "0X") {
                        j = i + 2
                        while (j < n && (text[j].isDigit() || text[j] in 'a'..'f' || text[j] in 'A'..'F' || text[j] == '_')) j++
                    } else {
                        while (j < n && (text[j].isDigit() || text[j] == '_' ||
                                (text[j] == '.' && j + 1 < n && text[j + 1].isDigit()))
                        ) j++
                        if (j < n && (text[j] == 'e' || text[j] == 'E')) {
                            var k = j + 1
                            if (k < n && (text[k] == '+' || text[k] == '-')) k++
                            if (k < n && text[k].isDigit()) {
                                while (k < n && text[k].isDigit()) k++
                                j = k
                            }
                        }
                    }
                    out += Token(i, j, Kind.NUMBER)
                    i = j
                }
                c.isLetter() || c == '_' || c == '$' -> {
                    var j = i
                    while (j < n && (text[j].isLetterOrDigit() || text[j] == '_' || text[j] == '$')) j++
                    val word = text.subSequence(i, j).toString()
                    val kind = when {
                        word in KEYWORDS -> Kind.KEYWORD
                        (e in DATA || e in STYLE) && nextNonSpaceIs(text, j, ':') -> Kind.PROPERTY
                        nextNonSpaceIs(text, j, '(') -> Kind.FUNCTION
                        word.first().isUpperCase() && word.any { it.isLowerCase() } -> Kind.TYPE
                        else -> null
                    }
                    if (kind != null) out += Token(i, j, kind)
                    i = j
                }
                // Markdown link text and inline code.
                e in MARKDOWN && c == '[' -> {
                    val close = indexOf(text, "]", i + 1)
                    if (close > i && close + 1 < n && text[close + 1] == '(') {
                        val paren = indexOf(text, ")", close + 2)
                        if (paren > close) {
                            out += Token(i, close + 1, Kind.LINK)
                            out += Token(close + 1, paren + 1, Kind.STRING)
                            i = paren + 1
                        } else {
                            i++
                        }
                    } else {
                        i++
                    }
                }
                e in MARKDOWN && c == '`' -> {
                    val close = indexOf(text, "`", i + 1)
                    if (close > i) {
                        out += Token(i, close + 1, Kind.STRING)
                        i = close + 1
                    } else {
                        i++
                    }
                }
                else -> i++
            }
            if (i > 0 && text[i - 1] != '\n' && c != ' ' && c != '\t') lineStart = false
            if (c == ' ' || c == '\t') {
                // Leading blanks keep the line a line start for headings and keys.
            } else if (c != '\n') {
                lineStart = false
            }
        }
        return out
    }

    private fun lineEnd(text: CharSequence, from: Int): Int {
        var j = from
        while (j < text.length && text[j] != '\n') j++
        return j
    }

    private fun indexOf(text: CharSequence, needle: String, from: Int): Int {
        var j = from
        while (j + needle.length <= text.length) {
            var k = 0
            while (k < needle.length && text[j + k] == needle[k]) k++
            if (k == needle.length) return j
            j++
        }
        return -1
    }

    private fun stringEnd(text: CharSequence, from: Int, quote: Char): Int {
        val n = text.length
        // Triple-quoted, as Python and Kotlin raw strings have it.
        if (from + 2 < n && text[from + 1] == quote && text[from + 2] == quote) {
            val close = indexOf(text, "$quote$quote$quote", from + 3)
            return if (close < 0) n else close + 3
        }
        var j = from + 1
        while (j < n) {
            val c = text[j]
            if (c == '\\' && quote != '`') {
                j += 2
                continue
            }
            if (c == quote) return j + 1
            if (c == '\n' && quote != '`') return j
            j++
        }
        return n
    }

    private fun nextNonSpaceIs(text: CharSequence, from: Int, wanted: Char): Boolean {
        var j = from
        while (j < text.length && (text[j] == ' ' || text[j] == '\t')) j++
        return j < text.length && text[j] == wanted
    }

    /** Inside a tag after its name: attribute names, string values, to the closing >. */
    private fun tagRest(text: CharSequence, from: Int, out: MutableList<Token>): Int {
        val n = text.length
        var j = from
        while (j < n && text[j] != '>') {
            val c = text[j]
            when {
                c == '"' || c == '\'' -> {
                    val end = stringEnd(text, j, c)
                    out += Token(j, end, Kind.STRING)
                    j = end
                }
                c.isLetter() || c == '_' -> {
                    var k = j
                    while (k < n && (text[k].isLetterOrDigit() || text[k] == '-' ||
                            text[k] == '_' || text[k] == ':' || text[k] == '.')
                    ) k++
                    if (nextNonSpaceIs(text, k, '=')) out += Token(j, k, Kind.PROPERTY)
                    j = k
                }
                else -> j++
            }
        }
        if (j < n) {
            out += Token(j, j + 1, Kind.TAG)
            j++
        }
        return j
    }
}
