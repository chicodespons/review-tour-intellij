package dev.dedycker.reviewtour.core

import dev.dedycker.reviewtour.core.TestTours.testData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TourJsonTest {

    @Test
    fun `decodes the example tour from the technical analysis`() {
        val tour = TestTours.pizzaTour()

        assertEquals(1, tour.schemaVersion)
        assertEquals("2026-11-18T1402-pizza-order", tour.id)
        assertEquals(ScopeType.UNCOMMITTED, tour.scope.type)
        assertEquals(Scope.WORKTREE, tour.scope.head)
        assertEquals("8c1f0b2e-5d7a-4c3e-9b1f-2a6e4d8c0f13", tour.generator?.sessionId)
        assertEquals(listOf("s1", "s3"), tour.steps.map { it.id })

        val s1 = tour.step("s1")!!
        assertEquals(StepKind.CONTEXT, s1.kind)
        assertNull(s1.what)
        val s3 = tour.step("s3")!!
        assertEquals(StepKind.CHANGE, s3.kind)
        assertEquals(LineRange(42, 50), s3.range)
        assertEquals("private fun validate(o: Order) {", s3.anchor)
    }

    @Test
    fun `tour round-trips through encode and decode`() {
        val tour = TestTours.pizzaTour()
        val decoded = TourJson.decodeTour(TourJson.encodeTour(tour))
        assertEquals(DecodeResult.Ok(tour), decoded)
    }

    @Test
    fun `decodes the example state and round-trips it`() {
        val state = (TourJson.decodeState(testData("tours/pizza-order.state.json")) as DecodeResult.Ok).value

        val s3 = state.steps.getValue("s3")
        assertEquals(StepStatus.REVIEWED, s3.status)
        assertTrue(s3.editedByUser)
        assertEquals(5, s3.anchorOffset)
        assertEquals(RemarkType.CHANGE_REQUEST, s3.remarks.single().type)
        assertEquals("d27a", s3.questions.single().sessionId)
        assertEquals(UncoveredChange("build.gradle.kts", 34, 34, reviewed = true), state.uncovered.single())
        assertNull(state.fixTourId)

        assertEquals(DecodeResult.Ok(state), TourJson.decodeState(TourJson.encodeState(state)))
    }

    @Test
    fun `missing required field reports its JSON path`() {
        val text = testData("tours/pizza-order.json").replace("\"anchor\": \"private fun validate(o: Order) {\",", "")
        val error = assertInstanceOf(DecodeResult.Error::class.java, TourJson.decodeTour(text))

        assertTrue("anchor" in error.message, error.message)
        assertEquals("$.flows[0].steps[1]", error.path)
        assertEquals(28, error.line)
    }

    @Test
    fun `unknown step kind reports path and line`() {
        val text = testData("tours/pizza-order.json").replace("\"kind\": \"change\"", "\"kind\": \"refactor\"")
        val error = assertInstanceOf(DecodeResult.Error::class.java, TourJson.decodeTour(text))

        assertEquals("$.flows[0].steps[1].kind", error.path)
        assertEquals(30, error.line)
    }

    @Test
    fun `malformed JSON reports the line`() {
        val text = "{\n  \"schemaVersion\": 1,\n  \"id\": oops\n}"
        val error = assertInstanceOf(DecodeResult.Error::class.java, TourJson.decodeTour(text))
        assertEquals(3, error.line)
    }

    @Test
    fun `CRLF input decodes and unknown fields are ignored`() {
        val text = testData("tours/pizza-order.json")
            .replace("\"title\": \"Pizza order flow\",", "\"title\": \"Pizza order flow\",\n  \"futureField\": 42,")
            .replace("\n", "\r\n")
        assertInstanceOf(DecodeResult.Ok::class.java, TourJson.decodeTour(text))
    }
}
