package io.github.sudiptokumar.reader

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith

/** File lists show the default system icon for each type, never a letter tile. */
@RunWith(AndroidJUnit4::class)
class FileIconsTest {

    @Test
    fun theTypeAskedAboutComesFromTheNameWhenTheProviderSaysNothingUseful() {
        assertThat(FileIcons.mimeFor("notes.md", null)).isEqualTo("text/markdown")
        assertThat(FileIcons.mimeFor("notes.md", "application/octet-stream"))
            .isEqualTo("text/markdown")
        assertThat(FileIcons.mimeFor("slides.pptx", "*/*"))
            .isEqualTo("application/vnd.openxmlformats-officedocument.presentationml.presentation")
        assertThat(FileIcons.mimeFor("book.pdf", "")).isEqualTo("application/pdf")
    }

    @Test
    fun aRealProviderTypeWinsAndIsNormalised() {
        assertThat(FileIcons.mimeFor("attachment", "Text/Markdown; charset=utf-8"))
            .isEqualTo("text/markdown")
        assertThat(FileIcons.mimeFor("song", "audio/mpeg")).isEqualTo("audio/mpeg")
    }

    @Test
    fun anUnknownTypeStillGetsAnIcon() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertThat(FileIcons.mimeFor("thing.zzzqq", null)).isNull()
        assertThat(FileIcons.iconFor(context, "thing.zzzqq", null)).isNotNull()
        assertThat(FileIcons.iconFor(context, "notes.md", null)).isNotNull()
    }
}
