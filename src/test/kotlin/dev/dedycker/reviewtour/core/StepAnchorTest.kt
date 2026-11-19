package dev.dedycker.reviewtour.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class StepAnchorTest {

    @Test
    fun `hash is sha256 of the range joined with LF`() {
        val lines = listOf("a", "b", "c")
        // sha256("b\nc")
        assertEquals("sha256:" + sha256("b\nc"), StepAnchor.hash(lines, LineRange(2, 3)))
        assertNull(StepAnchor.hash(lines, LineRange(3, 4)))
        assertNull(StepAnchor.hash(lines, LineRange(0, 1)))
        assertNotEquals(StepAnchor.hash(lines, LineRange(1, 2)), StepAnchor.hash(lines, LineRange(2, 3)))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("locateCases")
    fun locate(case: String, current: List<String>, expected: AnchorResult) {
        assertEquals(expected, StepAnchor.locate(current, STEP_RANGE, ANCHOR, STORED_HASH), case)
    }

    @Test
    fun `anchorOffset finds the anchor inside the range`() {
        assertEquals(0, StepAnchor.anchorOffset(ORIGINAL, STEP_RANGE, ANCHOR))
        assertEquals(2, StepAnchor.anchorOffset(ORIGINAL, LineRange(2, 5), ANCHOR))
        assertEquals(1, StepAnchor.anchorOffset(ORIGINAL, LineRange(5, 7), "require(o.toppings.size <= 8)"))
        assertNull(StepAnchor.anchorOffset(ORIGINAL, LineRange(5, 7), ANCHOR))
        assertNull(StepAnchor.anchorOffset(ORIGINAL, LineRange(7, 9), "}"))
        assertNull(StepAnchor.anchorOffset(ORIGINAL, STEP_RANGE, " "))
    }

    @Test
    fun `stale step is placed around the anchor when its offset is known`() {
        val current = ORIGINAL.replace(5, "        require(o.toppings.size <= MAX)").insertAt(0, "import x", "import y", "import z")
        val offset = StepAnchor.anchorOffset(ORIGINAL, STEP_RANGE, ANCHOR)
        assertEquals(
            AnchorResult(AnchorStatus.STALE, LineRange(7, 10)),
            StepAnchor.locate(current, STEP_RANGE, ANCHOR, STORED_HASH, offset),
        )
        // Anchor 2 lines into a range that later moved and changed
        val shiftedCurrent = ORIGINAL.replace(4, "        changed").insertAt(0, "import x")
        assertEquals(
            AnchorResult(AnchorStatus.STALE, LineRange(3, 6)),
            StepAnchor.locate(shiftedCurrent, LineRange(2, 5), ANCHOR, StepAnchor.hash(ORIGINAL, LineRange(2, 5))!!, anchorOffset = 2),
        )
        // Without the offset the anchor (line 7) is still inside the old range, so the range stays put.
        assertEquals(
            AnchorResult(AnchorStatus.STALE, STEP_RANGE),
            StepAnchor.locate(current, STEP_RANGE, ANCHOR, STORED_HASH),
        )
    }

    @Test
    fun `findAnchorLine prefers a unique exact match over trimmed ones`() {
        val lines = listOf("  fun a() {", "fun a() {", "    fun a() {")
        assertEquals(2, StepAnchor.findAnchorLine(lines, "fun a() {"))
    }

    @Test
    fun `findAnchorLine falls back to a unique trimmed match`() {
        assertEquals(2, StepAnchor.findAnchorLine(listOf("x", "\tfun a() {  ", "y"), "fun a() {"))
        assertNull(StepAnchor.findAnchorLine(listOf(" fun a() {", "  fun a() {"), "fun a() {"))
        assertNull(StepAnchor.findAnchorLine(listOf("", " "), " "))
    }

    @Test
    fun `lineMatches ignores surrounding whitespace only`() {
        assertTrue(StepAnchor.lineMatches("    val x = 1", "val x = 1"))
        assertEquals(false, StepAnchor.lineMatches("val x = 2", "val x = 1"))
    }

    companion object {
        private const val ANCHOR = "private fun validate(o: Order) {"

        /** Original file: step on lines 4-7, anchor on line 4. */
        private val ORIGINAL = listOf(
            "class OrderService {",
            "    fun create(order: Order) {",
            "    }",
            "    $ANCHOR",
            "        require(o.size in Size.entries)",
            "        require(o.toppings.size <= 8)",
            "    }",
            "}",
        )
        private val STEP_RANGE = LineRange(4, 7)
        private val STORED_HASH = StepAnchor.hash(ORIGINAL, STEP_RANGE)!!

        private fun sha256(text: String): String =
            java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

        private fun case(name: String, current: List<String>, status: AnchorStatus, range: LineRange) =
            Arguments.of(name, current, AnchorResult(status, range))

        private fun List<String>.insertAt(index: Int, vararg lines: String) = toMutableList().apply { addAll(index, lines.toList()) }
        private fun List<String>.replace(index: Int, line: String) = toMutableList().apply { this[index] = line }

        @JvmStatic
        fun locateCases(): List<Arguments> = listOf(
            case("unchanged", ORIGINAL, AnchorStatus.UNCHANGED, STEP_RANGE),
            case("edit outside the range", ORIGINAL.replace(1, "    fun create(order: Order, user: User) {"), AnchorStatus.UNCHANGED, STEP_RANGE),
            case("two lines inserted above", ORIGINAL.insertAt(1, "// a", "// b"), AnchorStatus.MOVED, LineRange(6, 9)),
            case("lines removed above", ORIGINAL.drop(3), AnchorStatus.MOVED, LineRange(1, 4)),
            case(
                "body changed, anchor in place",
                ORIGINAL.replace(5, "        require(o.toppings.size <= MAX_TOPPINGS)"),
                AnchorStatus.STALE, STEP_RANGE,
            ),
            case(
                "anchor line moved up out of the range and changed below",
                ORIGINAL.drop(2).replace(4, "        changed"),
                AnchorStatus.STALE, LineRange(2, 5),
            ),
            case("anchor removed", ORIGINAL.replace(3, "    private fun check(o: Order) {"), AnchorStatus.STALE, STEP_RANGE),
            case(
                "anchor ambiguous",
                ORIGINAL.insertAt(1, "    $ANCHOR", "    }"),
                AnchorStatus.STALE, STEP_RANGE,
            ),
            case("file shortened below the range", ORIGINAL.take(5), AnchorStatus.STALE, STEP_RANGE),
        )
    }
}
