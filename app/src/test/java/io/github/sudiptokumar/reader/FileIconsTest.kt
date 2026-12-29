package io.github.sudiptokumar.reader

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith

/** File lists show the icon-pack preview icon for each type, never a letter tile. */
@RunWith(AndroidJUnit4::class)
class FileIconsTest {

    @Test
    fun mainTypesMapToTheirPackIcons() {
        val cases = mapOf(
            "book.pdf" to "fmt-pdf",
            "report.docx" to "fmt-word",
            "report.doc" to "fmt-word",
            "budget.xlsx" to "fmt-xlsx",
            "budget.xls" to "fmt-xls",
            "data.csv" to "fmt-csv",
            "slides.pptx" to "fmt-pptx",
            "slides.ppt" to "fmt-ppt",
            "notes.md" to "fmt-md",
            "page.html" to "fmt-html",
            "notes.txt" to "fmt-txt",
            "app.py" to "python",
            "app.js" to "javascript",
            "app.ts" to "typescript",
            "Main.kt" to "kotlin",
            "Main.java" to "java",
            "style.css" to "css",
            "data.json" to "json",
            "data.xml" to "xml",
            "config.yaml" to "yaml",
            "photo.jpg" to "image",
            "clip.mp4" to "video",
            "song.mp3" to "audio",
            "book.epub" to "fmt-epub",
            "pack.zip" to "fmt-zip",
            "pack.rar" to "fmt-rar",
            "pack.7z" to "fmt-7z",
            "pack.tar.gz" to "fmt-tar",
            "book.mobi" to "fmt-mobi",
            "art.psd" to "fmt-psd",
            "scan.tiff" to "fmt-tiff",
            "plan.dwg" to "fmt-dwg",
            "model.glb" to "fmt-glb",
            "model.stl" to "3d",
            "plan.dxf" to "drawio",
            "README.md" to "fmt-md",
            "LICENSE" to "license",
            "thing.zzzqq" to "document",
        )
        for ((name, icon) in cases) {
            assertThat(FileIcons.iconNameFor(name, null)).isEqualTo(icon)
            if (!icon.startsWith("fmt-")) assertThat(icon).isIn(ICON_PACK_NAMES)
        }
    }

    @Test
    fun everyMappedIconExistsInThePack() {
        // The whole pack is embedded, and every name the mapper can return is in it
        assertThat(ICON_PACK_NAMES).hasSize(916)
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val names = mutableListOf<String>()
        context.assets.open("file-icons.zip").use { raw ->
            java.util.zip.ZipInputStream(raw).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    names.add(entry.name)
                    entry = zip.nextEntry
                }
            }
        }
        assertThat(names).hasSize(916)
        assertThat(names).contains("pdf.svg")
        assertThat(names).contains("folder-docs.svg")
    }

    @Test
    fun mimeIsTheFallbackWhenTheNameSaysNothing() {
        assertThat(FileIcons.iconNameFor("attachment", "application/pdf")).isEqualTo("fmt-pdf")
        assertThat(FileIcons.iconNameFor("attachment", "text/markdown")).isEqualTo("fmt-md")
        assertThat(FileIcons.iconNameFor("attachment", "image/png")).isEqualTo("image")
        assertThat(FileIcons.iconNameFor("attachment", null)).isEqualTo("document")
        assertThat(FileIcons.iconNameFor("attachment", "application/x-rar-compressed"))
            .isEqualTo("fmt-rar")
        assertThat(FileIcons.iconNameFor("attachment", "application/x-7z-compressed"))
            .isEqualTo("fmt-7z")
    }

    @Test
    fun referenceFormatIconsExistAndRender() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val names = context.assets.list("format-icons")!!.toSet()
        for (icon in listOf("pdf", "word", "pptx", "md", "xlsx", "txt", "html", "csv", "epub",
            "odt", "ods", "odp", "rtf", "zip", "rar", "7z", "tar", "mobi", "psd", "tiff",
            "dwg", "glb")) {
            assertThat(names).contains("$icon.svg")
        }
        for (name in listOf("a.pdf", "a.docx", "a.pptx", "a.md", "a.xlsx", "a.txt",
            "a.html", "a.csv", "a.epub", "a.odt", "a.ods", "a.odp", "a.rtf", "a.zip",
            "a.rar", "a.7z", "a.tar.gz", "a.mobi", "a.psd", "a.tiff", "a.dwg", "a.glb")) {
            assertThat(FileIcons.iconFor(context, name, null)).isNotNull()
        }
    }

    @Test
    fun foldersGetFolderIcons() {
        assertThat(FileIcons.folderIconNameFor("Photos")).isEqualTo("folder-images")
        assertThat(FileIcons.folderIconNameFor("Downloads")).isEqualTo("folder-download")
        assertThat(FileIcons.folderIconNameFor("7th Semester")).isEqualTo("folder-docs")
    }

    @Test
    fun iconsRenderOffline() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertThat(FileIcons.iconFor(context, "book.pdf", null)).isNotNull()
        assertThat(FileIcons.iconFor(context, "thing.zzzqq", null)).isNotNull()
        assertThat(FileIcons.folderIconFor(context, "Photos")).isNotNull()
    }
}
