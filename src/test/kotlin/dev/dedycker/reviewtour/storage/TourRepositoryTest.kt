package dev.dedycker.reviewtour.storage

import dev.dedycker.reviewtour.core.DecodeResult
import dev.dedycker.reviewtour.core.ReviewState
import dev.dedycker.reviewtour.core.StepState
import dev.dedycker.reviewtour.core.StepStatus
import dev.dedycker.reviewtour.core.TestTours
import dev.dedycker.reviewtour.core.TourJson
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

class TourRepositoryTest {

    @TempDir
    lateinit var dir: Path

    private val repo get() = TourRepository(dir)

    private fun writeTour(id: String, createdAt: String): Path {
        val tour = TestTours.pizzaTour().copy(id = id, createdAt = createdAt)
        val file = dir.resolve("$id.json")
        Files.writeString(file, TourJson.encodeTour(tour))
        return file
    }

    @Test
    fun `recognises tour, state and schema files`() {
        assertTrue(repo.isTourFile(dir.resolve("2026-11-18T1402-a.json")))
        assertFalse(repo.isTourFile(dir.resolve("2026-11-18T1402-a.state.json")))
        assertFalse(repo.isTourFile(dir.resolve("schema.json")))
        assertFalse(repo.isTourFile(dir.resolve("notes.md")))
        assertEquals(dir.resolve("x.state.json"), repo.stateFile(dir.resolve("x.json")))
    }

    @Test
    fun `state round-trips and missing or broken state is null`() {
        val file = writeTour("2026-11-18T1402-a", "2026-11-18T14:02:11Z")
        assertNull(repo.readState(file))

        val state = ReviewState(tourId = "2026-11-18T1402-a", currentStepId = "s3", steps = mapOf("s3" to StepState(StepStatus.REVIEWED)))
        repo.writeState(file, state)
        assertEquals(state, repo.readState(file))
        assertEquals(listOf("2026-11-18T1402-a.json", "2026-11-18T1402-a.state.json"), Files.list(dir).map { it.fileName.toString() }.sorted().toList())

        Files.writeString(repo.stateFile(file), "{ broken")
        assertNull(repo.readState(file))
    }

    @Test
    fun `recent tours are sorted newest first with progress and skip unreadable files`() {
        val older = writeTour("2026-11-17T0900-old", "2026-11-17T09:00:00Z")
        writeTour("2026-11-18T1402-new", "2026-11-18T14:02:11Z")
        Files.writeString(dir.resolve("2026-11-18T1500-bad.json"), "not json")
        Files.writeString(dir.resolve("schema.json"), "{}")
        repo.writeState(older, ReviewState(tourId = "x", steps = mapOf("s1" to StepState(StepStatus.REVIEWED), "s3" to StepState(StepStatus.REVIEWED))))

        val recent = repo.recentTours()

        assertEquals(listOf("2026-11-18T1402-new", "2026-11-17T0900-old"), recent.map { it.tour.id })
        assertEquals(listOf(0, 2), recent.map { it.reviewedSteps })
        assertTrue(recent[1].done)
        assertInstanceOf(DecodeResult.Error::class.java, repo.readTour(dir.resolve("2026-11-18T1500-bad.json")))
    }

    @Test
    fun `old tours are deleted with their state`() {
        val old = writeTour("2026-10-01T0900-old", "2026-10-01T09:00:00Z")
        repo.writeState(old, ReviewState(tourId = "x"))
        val recent = writeTour("2026-11-18T1402-new", "2026-11-18T14:02:11Z")

        assertEquals(listOf(old), repo.deleteOlderThan(Instant.parse("2026-10-19T00:00:00Z")))
        assertFalse(Files.exists(old))
        assertFalse(Files.exists(repo.stateFile(old)))
        assertTrue(Files.exists(recent))
    }

    @Test
    fun `missing directory has no tours`() {
        assertEquals(emptyList<TourSummary>(), TourRepository(dir.resolve("nope")).recentTours())
    }
}
