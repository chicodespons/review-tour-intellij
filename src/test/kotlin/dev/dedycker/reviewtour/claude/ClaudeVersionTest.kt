package dev.dedycker.reviewtour.claude

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ClaudeVersionTest {

    @Test
    fun `parses the version line`() {
        assertEquals(ClaudeVersion(listOf(2, 1, 328)), ClaudeVersion.parse("2.1.328 (Claude Code)\n"))
        assertEquals(ClaudeVersion(listOf(10, 0, 1)), ClaudeVersion.parse("claude 10.0.1"))
        assertNull(ClaudeVersion.parse("command not found"))
        assertNull(ClaudeVersion.parse(null))
    }

    @Test
    fun `compares numerically`() {
        fun v(text: String) = ClaudeVersion.parse(text)!!
        assertTrue(v("2.1.300") < v("2.1.328"))
        assertTrue(v("2.1.99") < v("2.1.300"))
        assertTrue(v("2.10.0") > v("2.9.999"))
        assertTrue(v("3.0.0") > ClaudeVersion.MINIMUM)
        assertTrue(v("2.0.999") < ClaudeVersion.MINIMUM)
        assertEquals(0, v("2.1.300").compareTo(ClaudeVersion.MINIMUM))
    }
}
