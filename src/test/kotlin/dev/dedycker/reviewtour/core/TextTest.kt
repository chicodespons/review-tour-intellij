package dev.dedycker.reviewtour.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TextTest {

    @Test
    fun `split handles LF, CRLF, CR and trailing newline`() {
        assertEquals(listOf("a", "b"), TextLines.split("a\nb\n"))
        assertEquals(listOf("a", "b"), TextLines.split("a\r\nb"))
        assertEquals(listOf("a", "", "b"), TextLines.split("a\r\rb"))
        assertEquals(listOf(""), TextLines.split("\n"))
        assertEquals(emptyList<String>(), TextLines.split(""))
    }

    @Test
    fun `repo paths`() {
        assertEquals("src/A.kt", RepoPaths.normalize(".\\src\\A.kt"))
        assertEquals(true, RepoPaths.isRepoRelative("src/A.kt"))
        assertEquals(false, RepoPaths.isRepoRelative("C:/src/A.kt"))
        assertEquals(false, RepoPaths.isRepoRelative("src/../../A.kt"))
        assertEquals(false, RepoPaths.isRepoRelative(""))
    }
}
