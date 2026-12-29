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
            "book.pdf" to "pdf",
            "report.docx" to "word",
            "report.doc" to "word",
            "budget.xlsx" to "table",
            "budget.xls" to "table",
            "data.csv" to "table",
            "slides.pptx" to "powerpoint",
            "slides.ppt" to "powerpoint",
            "notes.md" to "markdown",
            "page.html" to "html",
            "notes.txt" to "document",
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
            "book.epub" to "epub",
            "pack.zip" to "zip",
            "model.stl" to "3d",
            "plan.dxf" to "drawio",
            "README.md" to "readme",
            "LICENSE" to "license",
            "thing.zzzqq" to "document",
        )
        for ((name, icon) in cases) {
            assertThat(FileIcons.iconNameFor(name, null)).isEqualTo(icon)
            assertThat(icon).isIn(ICON_PACK_NAMES)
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
        assertThat(FileIcons.iconNameFor("attachment", "application/pdf")).isEqualTo("pdf")
        assertThat(FileIcons.iconNameFor("attachment", "text/markdown")).isEqualTo("markdown")
        assertThat(FileIcons.iconNameFor("attachment", "image/png")).isEqualTo("image")
        assertThat(FileIcons.iconNameFor("attachment", null)).isEqualTo("document")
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
