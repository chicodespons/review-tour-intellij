package dev.dedycker.reviewtour.core

import dev.dedycker.reviewtour.core.TestTours.change
import dev.dedycker.reviewtour.core.TestTours.context
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class StepRevertTest {

    private val before = (1..30).joinToString("") { "line$it\n" }

    /** Two separate changes: line 5 replaced, two lines inserted after line 20. */
    private val current = before
        .replace("line5\n", "changed5\n")
        .replace("line20\n", "line20\nnew20a\nnew20b\n")

    @Test
    fun `reverts only the hunks inside the step`() {
        val step = change("s1", "F.kt", 18, 24)
        val reverted = StepRevert.revertedText(step, step.range, before, current)
        assertEquals(before.replace("line5\n", "changed5\n"), reverted)
    }

    @Test
    fun `a hunk overlapping the step edge is reverted entirely`() {
        val step = change("s1", "F.kt", 1, 21)
        assertEquals(before, StepRevert.revertedText(step, step.range, before, current))
    }

    @Test
    fun `a deletion directly next to the step is reverted`() {
        val withDeletion = before.replace("line10\nline11\n", "")
        // After the deletion, line 9 is followed by line12 (now line 10).
        val step = change("s1", "F.kt", 5, 9)
        assertEquals(before, StepRevert.revertedText(step, step.range, before, withDeletion))
    }

    @Test
    fun `nothing to revert`() {
        val step = change("s1", "F.kt", 10, 12)
        assertNull(StepRevert.revertedText(step, step.range, before, current))
        assertNull(StepRevert.revertedText(step, step.range, before, before))
    }

    @Test
    fun `context steps are matched like change steps when asked`() {
        val step = context("c1", "F.kt", 4, 6)
        assertEquals(1, StepRevert.hunks(step, step.range, TextLines.split(before), TextLines.split(current)).size)
    }

    @Test
    fun `keeps the trailing newline of the current file`() {
        val noNewline = current.removeSuffix("\n")
        val step = change("s1", "F.kt", 18, 24)
        assertEquals(before.replace("line5\n", "changed5\n").removeSuffix("\n"), StepRevert.revertedText(step, step.range, before, noNewline))
    }

    @Test
    fun `apply rolls back insertions, deletions and replacements`() {
        val b = listOf("a", "b", "c", "d", "e")
        val c = listOf("a", "X", "c", "e", "f")
        val hunks = LineDiff.hunks("F", b, c)
        assertEquals(b, StepRevert.apply(b, c, hunks))
        assertEquals(listOf("a", "b", "c", "e", "f"), StepRevert.apply(b, c, hunks.filter { it.newStart == 2 }))
    }
}
