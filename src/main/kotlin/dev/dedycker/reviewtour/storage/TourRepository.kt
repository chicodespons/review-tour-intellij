package dev.dedycker.reviewtour.storage

import dev.dedycker.reviewtour.core.DecodeResult
import dev.dedycker.reviewtour.core.ReviewState
import dev.dedycker.reviewtour.core.StepStatus
import dev.dedycker.reviewtour.core.Tour
import dev.dedycker.reviewtour.core.TourJson
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/** One entry of *Recent tours* (functional analysis §4). */
data class TourSummary(
    val file: Path,
    val tour: Tour,
    val reviewedSteps: Int,
) {
    val totalSteps: Int get() = tour.steps.size
    val done: Boolean get() = totalSteps > 0 && reviewedSteps == totalSteps
}

/**
 * Reads and writes tour and state files in `.claude/review-tours/` (technical analysis §3, §8).
 * Plain file I/O; callers run it off the EDT and refresh the VFS when needed.
 */
class TourRepository(val toursDir: Path) {

    fun isTourFile(path: Path): Boolean =
        path.extension == "json" && !path.name.endsWith(STATE_SUFFIX) && path.name != SCHEMA_FILE

    fun stateFile(tourFile: Path): Path = tourFile.resolveSibling(tourFile.name.removeSuffix(".json") + STATE_SUFFIX)

    fun tourFile(tourId: String): Path = toursDir.resolve("$tourId.json")

    fun readTour(tourFile: Path): DecodeResult<Tour> = TourJson.decodeTour(Files.readString(tourFile))

    /** The saved state, or `null` when there is none (or it can't be read; a broken state starts over). */
    fun readState(tourFile: Path): ReviewState? {
        val file = stateFile(tourFile)
        if (!Files.exists(file)) return null
        return (TourJson.decodeState(Files.readString(file)) as? DecodeResult.Ok)?.value
    }

    /** Atomic write via temp file + rename. */
    fun writeState(tourFile: Path, state: ReviewState) {
        val file = stateFile(tourFile)
        Files.createDirectories(file.parent)
        val temp = Files.createTempFile(file.parent, ".${file.name}", ".tmp")
        try {
            Files.writeString(temp, TourJson.encodeState(state))
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    /** All readable tours, newest first by `createdAt`, with progress from their state files. */
    fun recentTours(): List<TourSummary> {
        if (!Files.isDirectory(toursDir)) return emptyList()
        return toursDir.listDirectoryEntries("*.json")
            .filter { it.isRegularFile() && isTourFile(it) }
            .mapNotNull { file ->
                val tour = (runCatching { readTour(file) }.getOrNull() as? DecodeResult.Ok)?.value ?: return@mapNotNull null
                val state = runCatching { readState(file) }.getOrNull()
                val reviewed = tour.steps.count { state?.steps?.get(it.id)?.status == StepStatus.REVIEWED }
                TourSummary(file, tour, reviewed)
            }
            .sortedByDescending { runCatching { Instant.parse(it.tour.createdAt) }.getOrDefault(Instant.EPOCH) }
    }

    /** Deletes tours (and their state) created before [cutoff]; returns the deleted tour files. */
    fun deleteOlderThan(cutoff: Instant): List<Path> =
        recentTours().filter { runCatching { Instant.parse(it.tour.createdAt) }.getOrNull()?.isBefore(cutoff) == true }
            .map { summary ->
                Files.deleteIfExists(stateFile(summary.file))
                Files.deleteIfExists(summary.file)
                summary.file
            }

    companion object {
        const val STATE_SUFFIX = ".state.json"
        const val SCHEMA_FILE = "schema.json"
    }
}
