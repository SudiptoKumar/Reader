package io.github.sudiptokumar.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat
import com.caverock.androidsvg.SVG

/**
 * File preview icons come from the icon pack Karn supplied (916 SVG files in
 * assets/file-icons.zip), replacing the system-icon approach of 1.0.2. Every icon
 * in the pack is embedded; [iconNameFor] maps a file to the best one by name,
 * extension, then type, with a document fallback. Rendering is offline with
 * AndroidSVG, which runs no script and fetches nothing; rendered bitmaps are
 * cached by icon name for the process.
 */
internal object FileIcons {

    private val cache = mutableMapOf<String, Drawable?>()

    /** Rendered at 96px: rows show about 40dp, so this stays sharp on dense screens. */
    private const val RENDER_PX = 96

    fun iconFor(context: Context, name: String, mime: String?): Drawable =
        drawableFor(context, iconNameFor(name, mime))

    fun folderIconFor(context: Context, name: String): Drawable =
        drawableFor(context, folderIconNameFor(name))

    private fun drawableFor(context: Context, icon: String): Drawable {
        val found = if (cache.containsKey(icon)) cache[icon] else render(context, icon)
            .also {
                if (cache.size >= 128) cache.remove(cache.keys.first())
                cache[icon] = it
            }
        return found?.constantState?.newDrawable()?.mutate()
            ?: ContextCompat.getDrawable(context, R.drawable.ic_file_generic)!!
    }

    private var packBytes: ByteArray? = null

    private fun render(context: Context, icon: String): Drawable? = runCatching {
        if (icon.startsWith("fmt-")) {
            val svg = context.assets.open("format-icons/${icon.removePrefix("fmt-")}.svg")
                .use { SVG.getFromInputStream(it) }
            svg.documentWidth = RENDER_PX.toFloat()
            svg.documentHeight = RENDER_PX.toFloat()
            val bitmap = Bitmap.createBitmap(RENDER_PX, RENDER_PX, Bitmap.Config.ARGB_8888)
            svg.renderToCanvas(Canvas(bitmap))
            return@runCatching BitmapDrawable(context.resources, bitmap)
        }
        val bytes = packBytes ?: context.assets.open("file-icons.zip")
            .use { it.readBytes() }.also { packBytes = it }
        var found: SVG? = null
        java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == "$icon.svg") {
                    found = SVG.getFromInputStream(zip)
                    break
                }
                entry = zip.nextEntry
            }
        }
        val svg = found ?: return@runCatching null
        svg.documentWidth = RENDER_PX.toFloat()
        svg.documentHeight = RENDER_PX.toFloat()
        val bitmap = Bitmap.createBitmap(RENDER_PX, RENDER_PX, Bitmap.Config.ARGB_8888)
        svg.renderToCanvas(Canvas(bitmap))
        BitmapDrawable(context.resources, bitmap)
    }.getOrNull()

    /** The pack icon for a folder, by what its name says is inside. */
    fun folderIconNameFor(name: String): String {
        val lower = name.lowercase()
        val named = "folder-" + lower.replace(' ', '-')
        if (named in ICON_PACK_NAMES) return named
        return when {
            listOf("image", "photo", "picture", "screenshot", "camera", "dcim")
                .any { it in lower } -> "folder-images"
            listOf("video", "movie", "film").any { it in lower } -> "folder-video"
            listOf("audio", "music", "song").any { it in lower } -> "folder-audio"
            listOf("download").any { it in lower } -> "folder-download"
            listOf("archive", "backup", "zip").any { it in lower } -> "folder-archive"
            listOf("markdown", "notes").any { it in lower } -> "folder-markdown"
            listOf("pdf").any { it in lower } -> "folder-pdf"
            else -> "folder-docs"
        }
    }

    /** The pack icon for a file: special name, extension, direct pack name, then type. */
    fun iconNameFor(name: String, mime: String?): String {
        val lower = name.lowercase()
        val ext = listOf("tar.gz", "tar.bz2", "tar.xz")
            .firstOrNull { lower.endsWith(".$it") }
            ?: lower.substringAfterLast('.', "")
        REFERENCE_ICONS[ext]?.let { return "fmt-$it" }
        SPECIAL_NAMES[lower]?.let { return it }
        EXT_ICONS[ext]?.let { return it }
        if (ext in ICON_PACK_NAMES) return ext
        val type = mime?.lowercase()?.substringBefore(';')?.trim().orEmpty()
        return when {
            type == "application/pdf" -> "fmt-pdf"
            type.startsWith("image/") -> "image"
            type.startsWith("video/") -> "video"
            type.startsWith("audio/") -> "audio"
            type == "text/markdown" || type == "text/x-markdown" -> "fmt-md"
            type == "text/html" -> "fmt-html"
            type == "application/json" -> "json"
            type == "application/xml" || type == "text/xml" -> "xml"
            type.contains("wordprocessing") || type == "application/msword" -> "fmt-word"
            type == "text/csv" -> "fmt-csv"
            type.contains("spreadsheet") || type == "application/vnd.ms-excel" -> "fmt-xlsx"
            type.contains("presentation") || type == "application/vnd.ms-powerpoint" ->
                "fmt-pptx"
            type == "application/epub+zip" -> "fmt-epub"
            type.contains("rar") -> "fmt-rar"
            type.contains("7z") -> "fmt-7z"
            type.contains("zip") || type.contains("compressed") || type.contains("archive") ->
                "fmt-zip"
            type.contains("tar") || type.contains("gzip") || type.contains("bzip") ||
                type.contains("xz") -> "fmt-tar"
            type.contains("mobipocket") || type.contains("amazon.ebook") -> "fmt-mobi"
            type.contains("photoshop") -> "fmt-psd"
            type == "image/tiff" -> "fmt-tiff"
            type.contains("dwg") || type.contains("acad") -> "fmt-dwg"
            type == "model/gltf-binary" -> "fmt-glb"
            else -> "document"
        }
    }

    /**
     * Karn reference formats (1.1.1): recognizable document-page icons in
     * assets/format-icons, overriding the pack for main formats. Excel is
     * the green sheet-grid page and PowerPoint the orange slide-chart page,
     * with no tiny extension label or band in the artwork; the grid and
     * chart fill the page instead.
     */
    private val REFERENCE_ICONS = mapOf(
        "pdf" to "pdf",
        "doc" to "word", "docx" to "word", "docm" to "word", "dot" to "word",
        "dotx" to "word",
        "ppt" to "ppt", "pptx" to "pptx", "pps" to "pps", "ppsx" to "pps",
        "pptm" to "pptx", "pot" to "ppt", "potx" to "pptx",
        "md" to "md", "markdown" to "md", "mdx" to "md", "mkd" to "md",
        "xls" to "xls", "xlsx" to "xlsx", "xlsm" to "xlsm", "xlsb" to "xlsx",
        "xlt" to "xls", "xltx" to "xlsx",
        "txt" to "txt", "text" to "txt", "log" to "log",
        "html" to "html", "htm" to "htm", "xhtml" to "html",
        "csv" to "csv", "tsv" to "tsv",
        "epub" to "epub",
        "odt" to "odt", "ott" to "odt", "fodt" to "odt",
        "ods" to "ods", "fods" to "ods",
        "odp" to "odp",
        "rtf" to "rtf",
        "zip" to "zip",
        "rar" to "rar", "cbr" to "rar",
        "7z" to "7z", "cb7" to "7z",
        "tar" to "tar", "tgz" to "tar", "tbz" to "tar", "tbz2" to "tar",
        "txz" to "tar", "tar.gz" to "tar", "tar.bz2" to "tar", "tar.xz" to "tar",
        "gz" to "tar", "bz2" to "tar", "xz" to "tar",
        "mobi" to "mobi", "azw" to "mobi", "azw3" to "mobi", "prc" to "mobi",
        "psd" to "psd",
        "tif" to "tiff", "tiff" to "tiff",
        "dwg" to "dwg",
        "glb" to "glb",
    )

    private val SPECIAL_NAMES = mapOf(
        "readme" to "readme", "readme.md" to "readme", "readme.txt" to "readme",
        "license" to "license", "license.md" to "license", "license.txt" to "license",
        "licence" to "license", "copying" to "license",
        "dockerfile" to "docker", ".gitignore" to "git", ".gitattributes" to "git",
        ".gitmodules" to "git", "makefile" to "makefile", "cmakelists.txt" to "cmake",
        "gemfile" to "gemfile", "authors" to "authors", "changelog" to "changelog",
        "changelog.md" to "changelog", "contributing" to "contributing",
        "contributing.md" to "contributing",
    )

    private val EXT_ICONS: Map<String, String> = buildMap<String, String> {
        fun add(icon: String, vararg exts: String) { exts.forEach { put(it, icon) } }
        add("pdf", "pdf")
        add("word", "doc", "docx", "docm", "dot", "dotx", "odt", "ott", "fodt", "rtf", "pages")
        add(
            "table", "xls", "xlsx", "xlsm", "xlsb", "xltx", "xlt", "csv", "tsv", "ods", "fods",
            "numbers",
        )
        add("powerpoint", "ppt", "pptx", "pps", "ppsx", "pptm", "pot", "potx", "odp", "key")
        add("markdown", "md", "markdown", "mdx", "mkd")
        add("html", "html", "htm", "xhtml", "mhtml")
        add("document", "txt", "text", "log", "nfo", "asc")
        add("json", "json", "jsonc", "json5", "geojson", "ipynb")
        add("xml", "xml", "xsd", "xsl", "plist", "rss", "atom", "opml")
        add("yaml", "yaml", "yml")
        add("toml", "toml")
        add(
            "image", "jpg", "jpeg", "png", "webp", "bmp", "heic", "heif", "gif", "svg", "avif",
            "ico", "tif", "tiff", "raw", "dng", "psd", "ai", "sketch", "fig",
        )
        add(
            "video", "mp4", "m4v", "mov", "mkv", "webm", "3gp", "3g2", "m2ts", "mts", "avi",
            "flv", "wmv", "mpg", "mpeg",
        )
        add(
            "audio", "mp3", "m4a", "aac", "flac", "wav", "ogg", "oga", "opus", "amr", "wma",
            "aiff", "mid", "midi", "m3u", "m3u8",
        )
        add("epub", "epub", "mobi", "azw", "azw3", "fb2", "cbz", "cbr")
        add(
            "zip", "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "zst", "tgz", "iso", "dmg",
            "apk", "aab", "jar", "war", "ear", "deb", "rpm", "msi", "exe",
        )
        add("3d", "stl", "obj", "fbx", "gltf", "glb", "blend", "3ds", "ply", "dae")
        add("drawio", "dxf", "dwg", "drawio", "vsd", "vsdx")
        add("python", "py", "pyw", "pyx")
        add("javascript", "js", "mjs", "cjs")
        add("typescript", "ts", "cts")
        add("react", "jsx", "tsx")
        add("java", "java", "class")
        add("kotlin", "kt", "kts")
        add("css", "css", "scss", "sass", "less", "styl")
        add("c", "c", "h")
        add("cpp", "cpp", "cc", "cxx", "hpp", "hh")
        add("csharp", "cs", "csx")
        add("rust", "rs")
        add("go", "go")
        add("ruby", "rb", "rake", "gemspec")
        add("php", "php")
        add("database", "sql", "db", "sqlite", "sqlite3", "mdb", "accdb")
        add("swift", "swift")
        add("dart", "dart")
        add("console", "sh", "bash", "zsh", "fish", "bat", "cmd", "ps1")
        add("vue", "vue")
        add("git", "gitignore", "gitattributes")
        add("certificate", "pem", "crt", "cer", "der", "p12", "pfx")
        add("email", "eml", "msg", "mbox")
        add("font", "ttf", "otf", "woff", "woff2", "eot")
        add("document", "srt", "vtt", "ass", "ini", "cfg", "conf", "properties", "env", "tex")
        add("assembly", "asm", "s")
        add("lua", "lua")
        add("perl", "pl", "pm")
        add("haskell", "hs", "lhs")
        add("scala", "scala", "sc")
        add("clojure", "clj", "cljs", "cljc", "edn")
        add("erlang", "erl", "hrl")
        add("elixir", "ex", "exs")
        add("julia", "jl")
        add("gradle", "gradle")
        add("cmake", "cmake")
    }
}
