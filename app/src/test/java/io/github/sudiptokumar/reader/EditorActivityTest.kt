package io.github.sudiptokumar.reader

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.io.FileOutputStream
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The read.me editor screen in Reader: dark top bar, file name, line
 * numbers, Search and Replace with Aa and Replace All, and the formatting
 * bar above where the keyboard sits. The same screen for every text kind.
 */
@RunWith(AndroidJUnit4::class)
class EditorActivityTest {

    @get:Rule val closing = ClosesActivities()

    private fun launch(name: String = "notes.md"): EditorActivity {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val intent = Intent(context, EditorActivity::class.java)
            .putExtra(EditorActivity.EXTRA_NAME, name)
        return closing.build(EditorActivity::class.java, intent)
            .setup().get()
    }

    private fun views(root: View): List<View> {
        val out = mutableListOf(root)
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) out += views(root.getChildAt(i))
        }
        return out
    }

    private fun EditorActivity.all() = views(window.decorView)

    private fun EditorActivity.byDescription(label: String): View =
        all().first { it.contentDescription == label }

    private fun EditorActivity.editor(): EditText =
        all().first { it.tag == "editor_text" } as EditText

    @Test
    fun topBarHasReadSearchContentsSaveUndoRedoMenuClose() {
        val activity = launch()
        for (label in listOf(
            "Read", "Search and replace", "Contents", "Save",
            "Undo", "Redo", "More options", "Close"
        )) {
            assertThat(activity.all().any { it.contentDescription == label }).isTrue()
        }
        assertThat(activity.all().any { it.tag == "editor_top_bar" }).isTrue()
        assertThat(activity.all().any { it.tag == "editor_format_bar" }).isTrue()
        // The file name sits under the bar.
        assertThat(
            activity.all().filterIsInstance<TextView>().any { it.text == "notes.md" }
        ).isTrue()
    }

    @Test
    fun lineNumbersShowBesideTheText() {
        val activity = launch("data.csv")
        activity.editor().setText("a,b\n1,2\n3,4")
        val gutter = activity.byDescription("Line numbers") as TextView
        assertThat(gutter.visibility).isEqualTo(View.VISIBLE)
        assertThat(gutter.text.toString()).contains("3")
    }

    @Test
    fun formattingBarBoldListCheckboxLinkAndUndo() {
        val activity = launch()
        val editor = activity.editor()
        editor.setText("hello world")
        editor.requestFocus()
        editor.setSelection(0, 5)
        activity.byDescription("Bold").performClick()
        assertThat(editor.text.toString()).isEqualTo("**hello** world")

        editor.setSelection(editor.text.length)
        activity.byDescription("Checkbox").performClick()
        assertThat(editor.text.toString()).contains("- [ ] ")

        activity.byDescription("Undo").performClick()
        assertThat(editor.text.toString()).doesNotContain("- [ ]")
        activity.byDescription("Redo").performClick()
        assertThat(editor.text.toString()).contains("- [ ]")
    }

    @Test
    fun searchPanelReplaceAllHonoursMatchCase() {
        val activity = launch("code.kt")
        val editor = activity.editor()
        editor.setText("Cat cat CAT")
        activity.byDescription("Search and replace").performClick()
        val panel = activity.all().first { it.tag == "editor_search_panel" }
        assertThat(panel.visibility).isEqualTo(View.VISIBLE)

        val fields = views(panel).filterIsInstance<EditText>()
        fields[0].setText("cat")
        fields[1].setText("dog")
        views(panel).filterIsInstance<TextView>()
            .first { it.text == "Replace All" }.performClick()
        // Case-insensitive by default: all three go.
        assertThat(editor.text.toString()).isEqualTo("dog dog dog")

        editor.setText("Cat cat CAT")
        views(panel).first { it.contentDescription == "Match case" }.performClick()
        views(panel).filterIsInstance<TextView>()
            .first { it.text == "Replace All" }.performClick()
        assertThat(editor.text.toString()).isEqualTo("Cat dog CAT")
    }

    @Test
    fun moreRowOpensWithTheRestOfTheFormatting() {
        val activity = launch("page.html")
        activity.byDescription("More formatting").performClick()
        val more = activity.all().first { it.tag == "editor_more_row" }
        assertThat(more.visibility).isEqualTo(View.VISIBLE)
        for (label in listOf("Inline code", "Quote", "Table", "Strikethrough",
            "Divider", "Outdent", "Indent")) {
            assertThat(views(more).any { it.contentDescription == label }).isTrue()
        }
        // HTML keeps its tag shortcuts in the same row.
        assertThat(
            views(more).filterIsInstance<TextView>().any { it.text == "div" }
        ).isTrue()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w411dp-h891dp-night")
    fun screenshotDark() = screenshot("editor-dark.png")

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w411dp-h891dp-notnight")
    fun screenshotLight() = screenshot("editor-light.png")

    private fun screenshot(fileName: String) {
        val activity = launch("notes.md")
        activity.editor().setText(
            "# Trip notes\n\nPack **light** and bring the *blue* bag.\n\n" +
                "- [ ] Passport\n- [x] Tickets\n- Charger\n\n" +
                "## Day one\n\nTrain at 9, then the old town.\n" +
                "See [the map](https://example.org) before leaving.\n"
        )
        activity.byDescription("Search and replace").performClick()
        val panel = activity.all().first { it.tag == "editor_search_panel" }
        views(panel).filterIsInstance<EditText>()[0].setText("the")
        val root = activity.window.decorView
        root.measure(
            View.MeasureSpec.makeMeasureSpec(411 * 3, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(891 * 3, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
        val bitmap = Bitmap.createBitmap(
            root.measuredWidth, root.measuredHeight, Bitmap.Config.ARGB_8888
        )
        root.draw(Canvas(bitmap))
        val out = File("../screenshots", fileName)
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertThat(out.length()).isGreaterThan(0)
    }
}
