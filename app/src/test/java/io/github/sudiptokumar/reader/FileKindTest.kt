package io.github.sudiptokumar.reader

import io.github.sudiptokumar.reader.FileKind.ARCHIVE
import io.github.sudiptokumar.reader.FileKind.DOCX
import io.github.sudiptokumar.reader.FileKind.DRAWING
import io.github.sudiptokumar.reader.FileKind.EPUB
import io.github.sudiptokumar.reader.FileKind.HTML
import io.github.sudiptokumar.reader.FileKind.IMAGE
import io.github.sudiptokumar.reader.FileKind.IMAGE_WEB
import io.github.sudiptokumar.reader.FileKind.MD
import io.github.sudiptokumar.reader.FileKind.MOBI
import io.github.sudiptokumar.reader.FileKind.MODEL
import io.github.sudiptokumar.reader.FileKind.PDF
import io.github.sudiptokumar.reader.FileKind.PDF_SIMPLE
import io.github.sudiptokumar.reader.FileKind.PLAYER
import io.github.sudiptokumar.reader.FileKind.PPTX
import io.github.sudiptokumar.reader.FileKind.RASTER
import io.github.sudiptokumar.reader.FileKind.PROSE
import io.github.sudiptokumar.reader.FileKind.TEXT
import io.github.sudiptokumar.reader.FileKind.UNSUPPORTED
import io.github.sudiptokumar.reader.FileKind.XLSX
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Test

/**
 * The format registry, pinned extension by extension.
 *
 * [EXPECTED] is written out in full rather than derived from the sets in
 * [FileKind], because a test that reads the same data as the code under test
 * agrees with it whatever either one says. Adding a format means adding a line
 * here, and that is the point: the table is the reviewable record of what
 * Gander claims to open.
 */
class FileKindTest {

    private companion object {
        /** Every extension the app routes, and where it goes. */
        val EXPECTED: Map<String, FileKind> = mapOf(
            // Photos, drawn by the native tiling view
            "jpg" to IMAGE, "jpeg" to IMAGE, "png" to IMAGE, "webp" to IMAGE,
            "bmp" to IMAGE, "heic" to IMAGE, "heif" to IMAGE,

            // Images the WebView decodes better than the region decoder does
            "gif" to IMAGE_WEB, "svg" to IMAGE_WEB, "avif" to IMAGE_WEB,
            "ico" to IMAGE_WEB,

            "pdf" to PDF,

            // Video
            "mp4" to PLAYER, "m4v" to PLAYER, "mov" to PLAYER, "mkv" to PLAYER,
            "webm" to PLAYER, "3gp" to PLAYER, "3g2" to PLAYER, "m2ts" to PLAYER,
            "mts" to PLAYER, "avi" to PLAYER, "flv" to PLAYER,

            // Audio
            "mp3" to PLAYER, "m4a" to PLAYER, "aac" to PLAYER, "flac" to PLAYER,
            "wav" to PLAYER, "ogg" to PLAYER, "oga" to PLAYER, "opus" to PLAYER,
            "amr" to PLAYER,

            "docx" to DOCX,

            // Word's relatives: the same package with the main part declared otherwise
            "docm" to DOCX, "dotx" to DOCX,

            // Read by Gander's own readers, issues #4 and #13; the page asks the bytes
            "odt" to PROSE, "ott" to PROSE, "fodt" to PROSE, "rtf" to PROSE,
            "doc" to PROSE, "dot" to PROSE,
            "ppt" to PROSE, "pps" to PROSE, "pot" to PROSE,

            // Spreadsheets
            "xlsx" to XLSX, "xls" to XLSX, "xlsm" to XLSX, "xlsb" to XLSX,
            "xltx" to XLSX, "csv" to XLSX, "ods" to XLSX,

            "pptx" to PPTX, "ppsx" to PPTX, "pptm" to PPTX, "potx" to PPTX,

            "md" to MD, "markdown" to MD,

            // A web page, drawn without its scripts, issue #93
            "html" to HTML, "htm" to HTML,

            // Text and code
            "txt" to TEXT, "log" to TEXT, "json" to TEXT, "xml" to TEXT,
            "yaml" to TEXT, "yml" to TEXT, "kt" to TEXT, "java" to TEXT,
            "py" to TEXT, "js" to TEXT, "ts" to TEXT, "css" to TEXT, "sh" to TEXT, "zsh" to TEXT,
            "bash" to TEXT, "c" to TEXT, "cpp" to TEXT, "h" to TEXT,
            "hpp" to TEXT, "rs" to TEXT, "go" to TEXT, "rb" to TEXT,
            "php" to TEXT, "sql" to TEXT, "swift" to TEXT, "dart" to TEXT,
            "gradle" to TEXT, "properties" to TEXT, "toml" to TEXT,
            "ini" to TEXT, "cfg" to TEXT, "conf" to TEXT, "tex" to TEXT,
            "r" to TEXT,

            // Text under other names: subtitles, a playlist, a download's notes
            "srt" to TEXT, "vtt" to TEXT, "m3u" to TEXT, "nfo" to TEXT,

            // Hardware description languages: Verilog, SystemVerilog, VHDL
            "v" to TEXT, "vh" to TEXT, "sv" to TEXT, "svh" to TEXT,
            "vhd" to TEXT, "vhdl" to TEXT,

            // A Graphviz graph, issue #58. A .dot goes to PROSE by its name and is told by its
            // bytes in the viewer: see ReadsAsTextTest.
            "gv" to TEXT,

            // Listed rather than drawn, issue #30
            "zip" to ARCHIVE,
            "rar" to ARCHIVE, "cbr" to ARCHIVE, "7z" to ARCHIVE, "cb7" to ARCHIVE,
            "tar" to ARCHIVE, "tgz" to ARCHIVE, "tbz" to ARCHIVE, "tbz2" to ARCHIVE,
            "txz" to ARCHIVE, "tar.gz" to ARCHIVE, "tar.bz2" to ARCHIVE,
            "tar.xz" to ARCHIVE, "gz" to ARCHIVE, "bz2" to ARCHIVE, "xz" to ARCHIVE,

            // A 3D model, the file a 3D printer's slicer takes
            "stl" to MODEL, "glb" to MODEL,

            // A CAD drawing, the file CAD programs, laser cutters and CNC machines exchange
            "dxf" to DRAWING, "dwg" to DRAWING,

            // A book, issue #50
            "epub" to EPUB,
            "jfif" to IMAGE,
            "pjpeg" to IMAGE,
            "pjp" to IMAGE,
            "apng" to IMAGE,
            "cur" to UNSUPPORTED,
            "jxl" to UNSUPPORTED,
            "tif" to RASTER,
            "tiff" to RASTER,
            "psd" to RASTER,
            "mobi" to MOBI, "azw" to MOBI, "azw3" to MOBI, "prc" to MOBI,
            "wmv" to UNSUPPORTED,
            "mpg" to UNSUPPORTED,
            "mpeg" to UNSUPPORTED,
            "ogv" to PLAYER,
            "f4v" to UNSUPPORTED,
            "wma" to UNSUPPORTED,
            "aiff" to UNSUPPORTED,
            "aif" to UNSUPPORTED,
            "mid" to UNSUPPORTED,
            "midi" to UNSUPPORTED,
            "mka" to PLAYER,
            "caf" to UNSUPPORTED,
            "xlt" to XLSX,
            "tsv" to XLSX,
            "fods" to XLSX,
            "mdx" to MD,
            "mkd" to MD,
            "xhtml" to HTML,
            "mhtml" to UNSUPPORTED,
            "mht" to UNSUPPORTED,
            "cbz" to ARCHIVE,
            "jar" to ARCHIVE,
            "apk" to ARCHIVE,
            "epubx" to ARCHIVE,
            "jsx" to TEXT,
            "tsx" to TEXT,
            "mjs" to TEXT,
            "cjs" to TEXT,
            "scss" to TEXT,
            "sass" to TEXT,
            "less" to TEXT,
            "vue" to TEXT,
            "svelte" to TEXT,
            "astro" to TEXT,
            "cs" to TEXT,
            "fs" to TEXT,
            "vb" to TEXT,
            "lua" to TEXT,
            "pl" to TEXT,
            "pm" to TEXT,
            "hs" to TEXT,
            "lhs" to TEXT,
            "scala" to TEXT,
            "sc" to TEXT,
            "clj" to TEXT,
            "cljs" to TEXT,
            "erl" to TEXT,
            "hrl" to TEXT,
            "ex" to TEXT,
            "exs" to TEXT,
            "jl" to TEXT,
            "asm" to TEXT,
            "s" to TEXT,
            "ps1" to TEXT,
            "bat" to TEXT,
            "cmd" to TEXT,
            "fish" to TEXT,
            "jsonc" to TEXT,
            "json5" to TEXT,
            "geojson" to TEXT,
            "xsd" to TEXT,
            "plist" to TEXT,
            "rss" to TEXT,
            "atom" to TEXT,
            "opml" to TEXT,
            "env" to TEXT,
            "gitignore" to TEXT,
            "gitattributes" to TEXT,
            "dockerfile" to TEXT,
            "makefile" to TEXT,
            "cmake" to TEXT,
            "ass" to TEXT,
            "ssa" to TEXT,
            "eml" to TEXT,
            "mbox" to TEXT,
            "ics" to TEXT,
            "vcf" to TEXT,
            "url" to TEXT,
            "webloc" to TEXT,
            "reg" to TEXT,
            "inf" to TEXT,
            "diff" to TEXT,
            "patch" to TEXT,
        )

        const val MIME_DOCX =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        const val MIME_XLSX =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        const val MIME_PPTX =
            "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        const val MIME_ODS = "application/vnd.oasis.opendocument.spreadsheet"
        const val MIME_DOCM = "application/vnd.ms-word.document.macroEnabled.12"
        const val MIME_PPTM = "application/vnd.ms-powerpoint.presentation.macroEnabled.12"
    }

    @Test
    fun everyKnownExtensionRoutesToItsKind() {
        EXPECTED.forEach { (ext, kind) ->
            assertThat(FileKind.detect(ext, null)).isEqualTo(kind)
        }
    }

    /**
     * Every kind is some extension's but two: UNSUPPORTED, which is what nothing else is, and a
     * PDF's simple view, which the viewer picks by the phone and the file, never by a name. See
     * pdfRoute.
     */
    @Test
    fun everyKindButTheTwoChosenOtherwiseIsReachableFromSomeExtension() {
        val reached = EXPECTED.values.toSet()
        val unreachable = FileKind.entries.toSet() - reached
        assertThat(unreachable).containsExactly(PDF_SIMPLE)
    }

    // ---------------------------------------------------------------
    // The ordering rules inside detect(), each of which is load bearing
    // ---------------------------------------------------------------

    /**
     * A web page that arrives with no extension, as one shared from a browser or a mail app can,
     * goes by its type, which the text branch would otherwise take for its text/ prefix.
     */
    @Test
    fun aWebPageByTypeAloneIsDrawnRatherThanShownAsText() {
        assertThat(FileKind.detect("", "text/html")).isEqualTo(HTML)
        assertThat(FileKind.detect("", "TEXT/HTML")).isEqualTo(HTML)
        assertThat(FileKind.detect("", "text/plain")).isEqualTo(TEXT)
    }

    /** As a README shared with no extension can be. A text file's own extension still wins. */
    @Test
    fun markdownByTypeAloneIsDrawnRatherThanShownAsText() {
        assertThat(FileKind.detect("", "text/markdown")).isEqualTo(MD)
        assertThat(FileKind.detect("", "text/x-markdown")).isEqualTo(MD)
        assertThat(FileKind.detect("txt", "text/markdown")).isEqualTo(TEXT)
    }

    /**
     * .ts is TypeScript far more often than it is a transport stream, so it
     * reads as text unless the provider positively says otherwise. That branch
     * is first in the when, ahead of every extension set.
     */
    @Test
    fun tsIsTypeScriptUnlessTheProviderCallsItVideo() {
        assertThat(FileKind.detect("ts", null)).isEqualTo(TEXT)
        assertThat(FileKind.detect("ts", "text/plain")).isEqualTo(TEXT)
        assertThat(FileKind.detect("ts", "video/mp2t")).isEqualTo(PLAYER)
    }

    /**
     * The extension is trusted over the MIME type throughout. A provider that
     * mislabels a text file as a PDF does not get to send it to the PDF
     * renderer, which would fail where the text viewer succeeds.
     */
    @Test
    fun theExtensionBeatsTheMimeType() {
        assertThat(FileKind.detect("txt", "application/pdf")).isEqualTo(TEXT)
        assertThat(FileKind.detect("pdf", "text/plain")).isEqualTo(PDF)
        assertThat(FileKind.detect("png", "application/octet-stream")).isEqualTo(IMAGE)
    }

    // ---------------------------------------------------------------
    // The MIME fallbacks, which are all that is left when a share sheet
    // hands over a name with no extension on it
    // ---------------------------------------------------------------

    @Test
    fun mimeTypesRouteWhenThereIsNoExtension() {
        val byMime = mapOf(
            "application/pdf" to PDF,
            "video/mp4" to PLAYER,
            "audio/mpeg" to PLAYER,
            MIME_DOCX to DOCX,
            MIME_DOCM to DOCX,
            "application/vnd.openxmlformats-officedocument.wordprocessingml.template" to DOCX,
            "application/vnd.oasis.opendocument.text" to PROSE,
            "application/msword" to PROSE,
            "application/vnd.ms-powerpoint" to PROSE,
            "application/rtf" to PROSE,
            "text/rtf" to PROSE,
            MIME_XLSX to XLSX,
            "application/vnd.openxmlformats-officedocument.spreadsheetml.template" to XLSX,
            "application/vnd.ms-excel" to XLSX,
            "text/csv" to XLSX,
            MIME_ODS to XLSX,
            MIME_PPTX to PPTX,
            "application/vnd.openxmlformats-officedocument.presentationml.slideshow" to PPTX,
            MIME_PPTM to PPTX,
            "application/vnd.openxmlformats-officedocument.presentationml.template" to PPTX,
            "image/png" to IMAGE_WEB,
            "text/plain" to TEXT,
            "application/json" to TEXT,
            "application/xml" to TEXT,
            "application/x-subrip" to TEXT,
            "text/vtt" to TEXT,
            "text/x-nfo" to TEXT,
            "application/zip" to ARCHIVE,
            "application/x-zip-compressed" to ARCHIVE,
            "model/stl" to MODEL,
            "model/x.stl-binary" to MODEL,
            "model/x.stl-ascii" to MODEL,
            "application/sla" to MODEL,
            "application/vnd.ms-pki.stl" to MODEL,
            "image/vnd.dxf" to DRAWING,
            "image/x-dxf" to DRAWING,
            "application/dxf" to DRAWING,
            "application/x-dxf" to DRAWING,
            "image/vnd.dwg" to DRAWING,
            "application/acad" to DRAWING,
            "model/gltf-binary" to MODEL,
            "application/x-mobipocket-ebook" to MOBI,
            "application/vnd.amazon.ebook" to MOBI,
            "image/vnd.adobe.photoshop" to RASTER,
            "image/tiff" to RASTER,
            "application/vnd.rar" to ARCHIVE,
            "application/x-rar-compressed" to ARCHIVE,
            "application/x-7z-compressed" to ARCHIVE,
            "application/x-tar" to ARCHIVE,
            "application/gzip" to ARCHIVE,
            "application/x-bzip2" to ARCHIVE,
            "application/x-xz" to ARCHIVE,
        )
        byMime.forEach { (mime, kind) ->
            assertThat(FileKind.detect("", mime)).isEqualTo(kind)
        }
    }

    /**
     * A DXF is a drawing whatever it is labelled. Its registered type is an image's, which the
     * picture branch would take for a picture it cannot draw, and a file manager sends one as
     * binary, since Android names no type for a .dxf. A DWG, AutoCAD's own format, goes to the
     * same page, which shows its header and preview picture.
     */
    @Test
    fun aDxfIsADrawingWhateverItIsLabelled() {
        assertThat(FileKind.detect("dxf", "application/octet-stream")).isEqualTo(DRAWING)
        assertThat(FileKind.detect("DXF".lowercase(), "text/plain")).isEqualTo(DRAWING)
        assertThat(FileKind.detect("", "Image/VND.DXF")).isEqualTo(DRAWING)
        assertThat(FileKind.detect("dwg", null)).isEqualTo(DRAWING)
        assertThat(FileKind.detect("", "image/vnd.dwg")).isEqualTo(DRAWING)
    }

    /**
     * An STL is a model whatever it is labelled, and a text one is often labelled text. Only
     * the STL types are taken for one: model/ also covers formats nothing here draws.
     */
    @Test
    fun anStlIsAModelWhateverItIsLabelled() {
        assertThat(FileKind.detect("stl", "text/plain")).isEqualTo(MODEL)
        assertThat(FileKind.detect("stl", "application/octet-stream")).isEqualTo(MODEL)
        assertThat(FileKind.detect("", "Model/STL")).isEqualTo(MODEL)
        assertThat(FileKind.detect("", "model/obj")).isEqualTo(UNSUPPORTED)
        assertThat(FileKind.detect("obj", null)).isEqualTo(TEXT)
        assertThat(FileKind.detect("3mf", null)).isEqualTo(UNSUPPORTED)
    }

    /**
     * Android 10 and later report every type in lower case, while the registered spelling
     * of the macro-enabled Office types has capitals in it, and an app can pass that on as
     * it was given. Either has to reach the same viewer, and so does any other type in a
     * case nobody expected.
     */
    @Test
    fun aTypeRoutesWhateverItsCase() {
        assertThat(FileKind.detect("", MIME_DOCM)).isEqualTo(DOCX)
        assertThat(FileKind.detect("", MIME_DOCM.lowercase())).isEqualTo(DOCX)
        assertThat(FileKind.detect("", MIME_PPTM)).isEqualTo(PPTX)
        assertThat(FileKind.detect("", MIME_PPTM.lowercase())).isEqualTo(PPTX)
        assertThat(FileKind.detect("", "Application/PDF")).isEqualTo(PDF)
    }

    /**
     * An .m3u is labelled audio by Android, and by name it is text all the same, because
     * the extension is asked before the type, as everywhere else. The last case is a type
     * that is not a playlist's at all, so that nothing but the extension can decide it.
     */
    @Test
    fun anM3uIsTextWhateverItIsLabelled() {
        assertThat(FileKind.detect("m3u", "audio/x-mpegurl")).isEqualTo(TEXT)
        assertThat(FileKind.detect("m3u", "audio/mpegurl")).isEqualTo(TEXT)
        assertThat(FileKind.detect("m3u", "audio/mpeg")).isEqualTo(TEXT)
    }

    /**
     * With no name to go on, a playlist's type still says audio. The player can only fail
     * on one, since its tracks are paths and links Gander cannot follow, so the two playlist
     * types are taken out ahead of the audio branch, and nothing else that says audio is.
     */
    @Test
    fun aPlaylistWithNoExtensionIsTextAndOtherAudioIsNot() {
        assertThat(FileKind.detect("", "audio/x-mpegurl")).isEqualTo(TEXT)
        assertThat(FileKind.detect("", "audio/mpegurl")).isEqualTo(TEXT)
        assertThat(FileKind.detect("", "AUDIO/X-MPEGURL")).isEqualTo(TEXT)
        assertThat(FileKind.detect("", "audio/mpeg")).isEqualTo(PLAYER)
        assertThat(FileKind.detect("", "audio/x-wav")).isEqualTo(PLAYER)
    }

    /**
     * An image arriving by MIME alone goes to the WebView rather than the
     * tiling view, because the tiling view needs a region decoder and this
     * could be any of the formats only Chromium reads.
     */
    @Test
    fun imagesByMimeGoToTheWebViewer() {
        assertThat(FileKind.detect("", "image/jpeg")).isEqualTo(IMAGE_WEB)
        assertThat(FileKind.detect("", "image/svg+xml")).isEqualTo(IMAGE_WEB)
    }

    /**
     * Word, Excel and PowerPoint files are zips underneath, and so are .epub, .apk and .jar.
     * Only a file called .zip, or sent as one, is listed as an archive: the rest open as what
     * they are, a book included, or not at all.
     */
    @Test
    fun onlyAZipIsTakenForAnArchive() {
        assertThat(FileKind.detect("docx", "application/zip")).isEqualTo(DOCX)
        assertThat(FileKind.detect("", "application/epub+zip")).isEqualTo(EPUB)
        // A book sent as a plain zip but named as a book is still a book: the name comes first
        assertThat(FileKind.detect("epub", "application/zip")).isEqualTo(EPUB)
        // Zip-based packages open as archives to browse inside (1.1.0)
        assertThat(FileKind.detect("apk", null)).isEqualTo(ARCHIVE)
        assertThat(FileKind.detect("jar", null)).isEqualTo(ARCHIVE)
    }

    @Test
    fun anythingElseIsUnsupported() {
        assertThat(FileKind.detect("", null)).isEqualTo(UNSUPPORTED)
        assertThat(FileKind.detect("xyz", null)).isEqualTo(UNSUPPORTED)
        assertThat(FileKind.detect("xyzpdq", null)).isEqualTo(UNSUPPORTED)
        assertThat(FileKind.detect("", "application/octet-stream")).isEqualTo(UNSUPPORTED)
    }

    /** A PowerPoint 97-2003 file, which the file list badges as slides though the prose page draws it. */
    @Test
    fun aLegacyDeckIsKnownByItsNameOrByItsTypeAlone() {
        for (ext in listOf("ppt", "pps", "pot")) {
            assertThat(FileKind.isLegacyDeck(ext, null)).isTrue()
        }
        assertThat(FileKind.isLegacyDeck("", "application/vnd.ms-powerpoint")).isTrue()
        assertThat(FileKind.isLegacyDeck("", "Application/VND.MS-PowerPoint")).isTrue()
        // A prose format's name outranks the type, as it does in detect()
        assertThat(FileKind.isLegacyDeck("doc", "application/vnd.ms-powerpoint")).isFalse()
        assertThat(FileKind.isLegacyDeck("doc", null)).isFalse()
        assertThat(FileKind.isLegacyDeck("pptx", null)).isFalse()
    }

    // ---------------------------------------------------------------

    @Test
    fun isAudioSeparatesAudioFromVideoWithinPlayer() {
        listOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "oga", "opus", "amr")
            .forEach { assertThat(FileKind.isAudio(it, null)).isTrue() }
        listOf("mp4", "mkv", "webm", "avi", "pdf", "")
            .forEach { assertThat(FileKind.isAudio(it, null)).isFalse() }
    }

    /**
     * detect() expects an already lowercased extension, and every caller
     * lowercases before it. Pinned as a precondition rather than fixed here,
     * because the fix belongs in one place and this test would hide it.
     */
    @Test
    fun detectExpectsTheExtensionAlreadyLowercased() {
        assertThat(FileKind.detect("PDF", null)).isEqualTo(UNSUPPORTED)
        assertThat(FileKind.detect("pdf", null)).isEqualTo(PDF)
    }

    /** The kinds a native view draws carry no page at all. */
    @Test
    fun nativeKindsNameNoPage() {
        assertThat(IMAGE.page).isEmpty()
        assertThat(PLAYER.page).isEmpty()
        assertThat(ARCHIVE.page).isEmpty()
    }

    /** The three whose pages report themselves and take Go to page, a PDF in either view. */
    @Test
    fun onlyPdfWordAndBooksArePaged() {
        assertThat(FileKind.entries.filter { it.paged }).containsExactly(PDF, PDF_SIMPLE, DOCX, EPUB)
    }

    /**
     * Night mode is for documents that keep their own colours: paper, and a sheet (#87). A book's
     * page follows the phone's theme and has none.
     */
    @Test
    fun onlyPdfWordProcessorAndSheetFilesTurnOverAtNight() {
        assertThat(FileKind.entries.filter { it.turnsOver }).containsExactly(PDF, PDF_SIMPLE, DOCX, PROSE, XLSX)
    }

    /**
     * Every page laid out wider than the phone and zoomed out to fit it: pages and pictures. Books,
     * text and Markdown are laid out at the phone's own width, and a sheet zooms itself.
     */
    @Test
    fun pagesAndPicturesInTheWebViewHaveTheAppsDoubleTap() {
        assertThat(FileKind.entries.filter { it.zoomedOnDoubleTap })
            .containsExactly(PDF, PDF_SIMPLE, DOCX, PROSE, PPTX, IMAGE_WEB, RASTER)
    }

    /**
     * The two halves of that double tap. A page whose kind the app zooms must turn Chromium's
     * own off, or both zoom, and no other page may, or its double tap would do nothing.
     */
    @Test
    fun aPageTurnsChromiumsDoubleTapOffExactlyWhereTheAppZoomsItsOwn() {
        FileKind.entries.filter { it.page.isNotEmpty() }.forEach { kind ->
            val css = File("src/main/assets/viewer/${kind.page}").readText()
            val off = "html { touch-action: manipulation; }" in css
            assertThat("${kind.page} turns it off: $off")
                .isEqualTo("${kind.page} turns it off: ${kind.zoomedOnDoubleTap}")
        }
    }
}
