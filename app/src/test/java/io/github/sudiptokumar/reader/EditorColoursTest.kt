package io.github.sudiptokumar.reader

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class EditorColoursTest {

    private fun kinds(text: String, ext: String) =
        EditorColours.tokens(text, ext).map { text.substring(it.start, it.end) to it.kind }

    @Test
    fun `a keyword inside a string or comment is not a keyword`() {
        val text = "val s = \"return fun\" // class x\n/* if else */ val n = 42"
        val tokens = kinds(text, "kt")
        assertThat(tokens).contains("val" to EditorColours.Kind.KEYWORD)
        assertThat(tokens).contains("\"return fun\"" to EditorColours.Kind.STRING)
        assertThat(tokens).contains("// class x" to EditorColours.Kind.COMMENT)
        assertThat(tokens).contains("/* if else */" to EditorColours.Kind.COMMENT)
        assertThat(tokens).contains("42" to EditorColours.Kind.NUMBER)
        assertThat(tokens.map { it.first }).doesNotContain("return")
    }

    @Test
    fun `tokens never overlap and stay in order`() {
        val text = "# Title\n\nSome [link](https://example.com) and `code`.\n\n```kt\nfun f() {}\n```"
        val tokens = EditorColours.tokens(text, "md")
        assertThat(tokens.map { it.start }).isInOrder()
        for (i in 1 until tokens.size) {
            assertThat(tokens[i].start).isAtLeast(tokens[i - 1].end)
        }
        assertThat(kinds(text, "md")).contains("# Title" to EditorColours.Kind.HEADING)
        assertThat(kinds(text, "md")).contains("[link]" to EditorColours.Kind.LINK)
    }

    @Test
    fun `html tags attributes and values`() {
        val tokens = kinds("<p class=\"x\">hi</p><!-- note -->", "html")
        assertThat(tokens).contains("<p" to EditorColours.Kind.TAG)
        assertThat(tokens).contains("class" to EditorColours.Kind.PROPERTY)
        assertThat(tokens).contains("\"x\"" to EditorColours.Kind.STRING)
        assertThat(tokens).contains("<!-- note -->" to EditorColours.Kind.COMMENT)
    }

    @Test
    fun `json keys are properties and hash comments stay in python`() {
        assertThat(kinds("{\"name\": \"x\", \"n\": 1}", "json"))
            .contains("\"name\"" to EditorColours.Kind.PROPERTY)
        assertThat(kinds("# comment\ndef f():\n    return 'x'  # tail", "py"))
            .contains("# comment" to EditorColours.Kind.COMMENT)
        assertThat(kinds("def f():", "py")).contains("def" to EditorColours.Kind.KEYWORD)
    }

    @Test
    fun `types functions annotations and hex numbers`() {
        val tokens = kinds("@Composable fun Screen() { val c = Color.Red; val h = 0xFF }", "kt")
        assertThat(tokens).contains("@Composable" to EditorColours.Kind.TYPE)
        assertThat(tokens).contains("Screen" to EditorColours.Kind.FUNCTION)
        assertThat(tokens).contains("Color" to EditorColours.Kind.TYPE)
        assertThat(tokens).contains("0xFF" to EditorColours.Kind.NUMBER)
    }

    @Test
    fun `an unterminated string stops at the line end`() {
        val tokens = kinds("val s = \"oops\nval t = 1", "kt")
        assertThat(tokens).contains("\"oops" to EditorColours.Kind.STRING)
        assertThat(tokens).contains("1" to EditorColours.Kind.NUMBER)
    }
}
