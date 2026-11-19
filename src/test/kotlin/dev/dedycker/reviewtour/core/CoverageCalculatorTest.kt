package dev.dedycker.reviewtour.core

import dev.dedycker.reviewtour.core.TestTours.change
import dev.dedycker.reviewtour.core.TestTours.context
import dev.dedycker.reviewtour.core.TestTours.hunk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class CoverageCalculatorTest {

    private val calculator = CoverageCalculator(IgnorePatterns.NONE)

    @ParameterizedTest(name = "{0}")
    @MethodSource("singleHunkCases")
    fun `matches one hunk against a step on lines 10-20`(case: String, hunk: Hunk, expectCovered: Boolean) {
        val result = calculator.calculate(listOf(change("s", "A.kt", 10, 20)), listOf(hunk))

        assertEquals(if (expectCovered) listOf(hunk) else emptyList<Hunk>(), result.hunksByStep.getValue("s"), case)
        assertEquals(if (expectCovered) emptyList<Hunk>() else listOf(hunk), result.uncovered, case)
        assertEquals(if (expectCovered) emptyList<String>() else listOf("s"), result.stepsWithoutChange, case)
    }

    @Test
    fun `context steps never cover hunks`() {
        val result = calculator.calculate(listOf(context("c", "A.kt", 1, 50)), listOf(hunk("A.kt", 5, 2)))
        assertEquals(listOf(hunk("A.kt", 5, 2)), result.uncovered)
        assertEquals(emptyMap<String, List<Hunk>>(), result.hunksByStep)
        assertEquals(emptyList<String>(), result.stepsWithoutChange)
    }

    @Test
    fun `matches per file and reports uncovered hunks and steps without change`() {
        val steps = listOf(
            change("s1", "Controller.kt", 18, 27),
            change("s2", "Service.kt", 42, 50),
            change("s3", "Service.kt", 60, 70),
            change("s4", "Repo.kt", 5, 9), // no hunk in its range
        )
        val hunks = listOf(
            hunk("Service.kt", 65, 1),
            hunk("Service.kt", 44, 3),
            hunk("Controller.kt", 20, 1),
            hunk("Repo.kt", 30, 2), // outside s4
            hunk("Service.kt", 100, 1), // outside every step
            hunk("build.gradle.kts", 34, 1), // file without steps
        )
        val result = calculator.calculate(steps, hunks)

        assertEquals(listOf(hunk("Controller.kt", 20, 1)), result.hunksByStep["s1"])
        assertEquals(listOf(hunk("Service.kt", 44, 3)), result.hunksByStep["s2"])
        assertEquals(listOf(hunk("Service.kt", 65, 1)), result.hunksByStep["s3"])
        assertEquals(listOf("s4"), result.stepsWithoutChange)
        assertEquals(
            listOf(hunk("Repo.kt", 30, 2), hunk("Service.kt", 100, 1), hunk("build.gradle.kts", 34, 1)).sortedBy { it.file },
            result.uncovered.sortedBy { it.file },
        )
    }

    @Test
    fun `a hunk spanning two steps is covered by both`() {
        val steps = listOf(change("a", "A.kt", 1, 10), change("b", "A.kt", 11, 20))
        val h = hunk("A.kt", 8, 6)
        val result = calculator.calculate(steps, listOf(h))
        assertEquals(listOf(h), result.hunksByStep["a"])
        assertEquals(listOf(h), result.hunksByStep["b"])
        assertEquals(emptyList<Hunk>(), result.uncovered)
    }

    @Test
    fun `a long step covers many hunks while nested steps still match`() {
        val steps = listOf(change("outer", "A.kt", 1, 100), change("inner", "A.kt", 40, 45))
        val hunks = listOf(hunk("A.kt", 5, 1), hunk("A.kt", 42, 1), hunk("A.kt", 90, 2))
        val result = calculator.calculate(steps, hunks)
        assertEquals(hunks, result.hunksByStep["outer"])
        assertEquals(listOf(hunk("A.kt", 42, 1)), result.hunksByStep["inner"])
    }

    @Test
    fun `current ranges override the tour ranges`() {
        val result = calculator.calculate(
            listOf(change("s", "A.kt", 10, 20)),
            listOf(hunk("A.kt", 32, 1)),
            currentRanges = mapOf("s" to LineRange(30, 40)),
        )
        assertEquals(listOf(hunk("A.kt", 32, 1)), result.hunksByStep["s"])
    }

    @Test
    fun `ignored files are left out of coverage`() {
        val result = CoverageCalculator().calculate(
            emptyList(),
            listOf(hunk("yarn.lock", 1, 3), hunk("build/gen/X.kt", 1, 1), hunk("src/A.kt", 1, 1)),
        )
        assertEquals(listOf(hunk("src/A.kt", 1, 1)), result.uncovered)
        assertEquals(listOf(hunk("yarn.lock", 1, 3), hunk("build/gen/X.kt", 1, 1)), result.ignored)
    }

    @Test
    fun `windows separators in step files are normalised`() {
        val result = calculator.calculate(listOf(change("s", "src\\A.kt", 1, 5)), listOf(hunk("src/A.kt", 2, 1)))
        assertEquals(emptyList<Hunk>(), result.uncovered)
    }

    @Test
    fun `display range of a deletion is the line above it`() {
        assertEquals(LineRange(7, 7), hunk("A.kt", 7, 0).displayRange)
        assertEquals(LineRange(1, 1), hunk("A.kt", 0, 0).displayRange)
        assertEquals(LineRange(7, 9), hunk("A.kt", 7, 3).displayRange)
    }

    companion object {
        private fun case(name: String, hunk: Hunk, covered: Boolean) = Arguments.of(name, hunk, covered)

        @JvmStatic
        fun singleHunkCases(): List<Arguments> = listOf(
            case("inside", hunk("A.kt", 12, 3), true),
            case("overlaps start", hunk("A.kt", 8, 3), true),
            case("overlaps end", hunk("A.kt", 20, 5), true),
            case("encloses step", hunk("A.kt", 5, 30), true),
            case("ends just before start", hunk("A.kt", 7, 3), false),
            case("starts just after end", hunk("A.kt", 21, 2), false),
            case("other file", hunk("B.kt", 12, 3), false),
            // Pure deletions: git's newStart is the line before the removed code; deletion point = newStart + 1.
            case("deletion inside", hunk("A.kt", 14, 0), true),
            case("deletion directly after end (point 21)", hunk("A.kt", 20, 0), true),
            case("deletion at start (point 10)", hunk("A.kt", 9, 0), true),
            case("deletion one line above start (point 9)", hunk("A.kt", 8, 0), true),
            case("deletion two lines above start (point 8)", hunk("A.kt", 7, 0), false),
            case("deletion two lines below end (point 22)", hunk("A.kt", 21, 0), false),
        )
    }
}
