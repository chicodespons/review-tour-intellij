package dev.dedycker.reviewtour.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class JsonPathLocatorTest {

    private val tour = TestTours.testData("tours/pizza-order.json")

    @ParameterizedTest(name = "{0} -> line {1}")
    @CsvSource(
        "$, 1",
        "$.schemaVersion, 2",
        "$.scope.head, 11",
        "$.flows[0], 14",
        "$.flows[0].steps[0].kind, 21",
        "$.flows[0].steps[1], 28",
        "$.flows[0].steps[1].kind, 30",
        "$.flows[0].steps[1].range.end, 33",
        // Missing key: deepest existing parent
        "$.flows[0].steps[1].nope, 28",
        "$.flows[0].steps[7], 18",
    )
    fun `finds the line of a path`(path: String, line: Int) {
        assertEquals(line, JsonPathLocator.lineOf(tour, path))
    }

    @org.junit.jupiter.api.Test
    fun `handles escaped quotes and returns null for nonsense`() {
        val text = "{\n  \"a\": \"x\\\"}\",\n  \"b\": [1, {\"c\": 2}]\n}"
        assertEquals(3, JsonPathLocator.lineOf(text, "$.b[1].c"))
        assertNull(JsonPathLocator.lineOf(text, "flows"))
        assertNull(JsonPathLocator.lineOf("{\"a\": ", "$.a.b"))
    }
}
