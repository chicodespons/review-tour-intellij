package dev.dedycker.reviewtour

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Verifies the kotlinx.serialization compiler plugin and runtime are wired up for JUnit 5 tests. */
class SerializationSmokeTest {

    @Serializable
    private data class Sample(val id: String, val count: Int)

    @Test
    fun `round-trips a serializable class`() {
        val json = Json.encodeToString(Sample.serializer(), Sample("s1", 3))
        assertEquals("""{"id":"s1","count":3}""", json)
        assertEquals(Sample("s1", 3), Json.decodeFromString(Sample.serializer(), json))
    }
}
