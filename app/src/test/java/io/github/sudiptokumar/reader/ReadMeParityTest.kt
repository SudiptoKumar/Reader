// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.sudiptokumar.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** read.me parity rows: the pure decisions behind the screens. */
class ReadMeParityTest {

    @Test
    fun `row 46 CRLF is detected preserved and paste folded`() {
        assertEquals("\r\n", ReadMeParity.lineEndingOf("a\r\nb\r\n"))
        assertEquals("\n", ReadMeParity.lineEndingOf("a\nb\n"))
        assertEquals("a\r\nb\r\n", ReadMeParity.withLineEnding("a\nb\n", "\r\n"))
        assertEquals("a\nb\n", ReadMeParity.withLineEnding("a\r\nb\r\n", "\n"))
        assertEquals("a\nb", ReadMeParity.foldPaste("a\r\nb"))
    }

    @Test
    fun `row 42 close tag finds nearest open and skips void and comments`() {
        assertEquals("</span>", ReadMeParity.closeTagFor("<div><span>x", 12))
        assertEquals("</div>", ReadMeParity.closeTagFor("<div><br><img src=\"a\">", 23))
        assertEquals("</div>", ReadMeParity.closeTagFor("<!-- <span> --><div>", 21))
        assertNull(ReadMeParity.closeTagFor("<div></div>", 11))
        assertEquals(9, ReadMeParity.caretInInsert("<a href=\"\">", 0))
    }

    @Test
    fun `row 43 replace one wraps past the last match`() {
        assertEquals(1, ReadMeParity.nextMatchIndex(listOf(0, 10, 20), 5))
        assertEquals(0, ReadMeParity.nextMatchIndex(listOf(0, 10, 20), 25))
        assertEquals(-1, ReadMeParity.nextMatchIndex(emptyList(), 0))
    }

    @Test
    fun `row 45 same file needs name and agreeing size and hash`() {
        assertTrue(ReadMeParity.sameFile("a.md", 10, 7, "a.md", 10, 7))
        assertFalse(ReadMeParity.sameFile("a.md", 10, 7, "b.md", 10, 7))
        assertFalse(ReadMeParity.sameFile("a.md", 10, 7, "a.md", 11, 7))
        assertFalse(ReadMeParity.sameFile("a.md", 10, 7, "a.md", 10, 8))
    }

    @Test
    fun `row 3 marks new updated and seen`() {
        assertEquals("N", ReadMeParity.noteMark(100, 0))
        assertEquals("U", ReadMeParity.noteMark(200, 100))
        assertNull(ReadMeParity.noteMark(100, 100))
        assertEquals("2h", ReadMeParity.ageWords(0, 2 * 3600_000L))
        assertEquals("3d", ReadMeParity.ageWords(0, 3 * 86_400_000L))
    }

    @Test
    fun `row 47 size tiers and virtual breaks`() {
        assertTrue(ReadMeParity.colourAllowed(2_000_000))
        assertFalse(ReadMeParity.colourAllowed(2_000_001))
        assertTrue(ReadMeParity.editAllowed(10_000_000))
        assertFalse(ReadMeParity.editAllowed(10_000_001))
        val long = "x".repeat(4500)
        assertTrue(ReadMeParity.virtualBreaks(long).contains("\u200B"))
        assertEquals("short", ReadMeParity.virtualBreaks("short"))
    }

    @Test
    fun `row 61 prompts wait for their age`() {
        val day = 86_400_000L
        assertFalse(ReadMeParity.updateAgeDue(1, 30 * day))
        assertTrue(ReadMeParity.updateAgeDue(1, 61 * day))
        assertFalse(ReadMeParity.ratingDue(1, 3 * day, alreadyAsked = false))
        assertTrue(ReadMeParity.ratingDue(1, 8 * day, alreadyAsked = false))
        assertFalse(ReadMeParity.ratingDue(1, 8 * day, alreadyAsked = true))
    }
}
