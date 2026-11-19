package dev.dedycker.reviewtour.storage

import dev.dedycker.reviewtour.core.AnchorStatus
import dev.dedycker.reviewtour.core.AfterContentProvider
import dev.dedycker.reviewtour.core.CoverageCalculator
import dev.dedycker.reviewtour.core.CoverageResult
import dev.dedycker.reviewtour.core.DecodeResult
import dev.dedycker.reviewtour.core.IgnorePatterns
import dev.dedycker.reviewtour.core.JsonPathLocator
import dev.dedycker.reviewtour.core.LineRange
import dev.dedycker.reviewtour.core.ReviewState
import dev.dedycker.reviewtour.core.StepAnchor
import dev.dedycker.reviewtour.core.StepState
import dev.dedycker.reviewtour.core.TextLines
import dev.dedycker.reviewtour.core.Tour
import dev.dedycker.reviewtour.core.TourJson
import dev.dedycker.reviewtour.core.TourValidator
import dev.dedycker.reviewtour.git.GitDiffService
import dev.dedycker.reviewtour.git.Revision
import dev.dedycker.reviewtour.git.Revisions
import dev.dedycker.reviewtour.git.ScopeDiff
import dev.dedycker.reviewtour.git.ScopeResolver
import dev.dedycker.reviewtour.core.RepoRoots
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/** Everything needed to start reviewing a tour. */
data class LoadedTour(
    val file: Path,
    val tour: Tour,
    val state: ReviewState,
    val revisions: Revisions,
    val diff: ScopeDiff,
    val coverage: CoverageResult,
    val missingFiles: Set<String>,
)

sealed interface LoadResult {
    data class Loaded(val value: LoadedTour) : LoadResult

    /** The tour can't be reviewed; [details] are lines such as `line 31, $.flows[0].steps[1].kind: ...`. */
    data class Failed(val file: Path, val reason: Reason, val message: String, val details: List<String> = emptyList()) : LoadResult

    /** [OTHER_FOLDER]: the tour was made in another checkout (e.g. a git worktree); [details] holds its folder. */
    enum class Reason { INVALID, OUTDATED, GIT_ERROR, OTHER_FOLDER }
}

/**
 * Opens a tour file: decode → validate → diff the scope → re-anchor steps → coverage
 * (technical analysis §3, §6). Blocking; run on a background thread.
 */
class TourLoader(
    private val repository: TourRepository,
    private val resolver: ScopeResolver,
    private val diffs: GitDiffService,
    private val ignore: IgnorePatterns,
    /** This window's repository root; a tour whose root is another existing folder belongs to that folder. */
    private val gitRoot: Path? = null,
    private val windows: Boolean = File.separatorChar == '\\',
) {

    fun load(file: Path): LoadResult {
        val text = runCatching { Files.readString(file) }.getOrElse {
            return LoadResult.Failed(file, LoadResult.Reason.INVALID, "Cannot read ${file.fileName}: ${it.message}")
        }
        val tour = when (val decoded = TourJson.decodeTour(text)) {
            is DecodeResult.Error -> return LoadResult.Failed(
                file, LoadResult.Reason.INVALID, "The tour file is not valid",
                listOf(listOfNotNull(decoded.line?.let { "line $it" }, decoded.path, decoded.message).joinToString(", ")),
            )
            is DecodeResult.Ok -> decoded.value
        }

        otherFolder(tour)?.let { folder ->
            return LoadResult.Failed(file, LoadResult.Reason.OTHER_FOLDER, "This tour belongs to $folder", listOf(folder))
        }

        if (resolver.isOutdated(tour.scope)) {
            return LoadResult.Failed(file, LoadResult.Reason.OUTDATED, "The commits of this tour no longer exist (rebased or deleted)")
        }

        val savedState = repository.readState(file)
        val revisions = resolver.revisions(tour.scope)
        val contentCache = HashMap<String, List<String>?>()
        val afterLines = AfterContentProvider { path -> contentCache.getOrPut(path) { diffs.content(revisions.after, path)?.let(TextLines::split) } }

        val errors = TourValidator(afterLines).validate(tour, checkContent = savedState == null)
        if (errors.isNotEmpty()) {
            return LoadResult.Failed(
                file, LoadResult.Reason.INVALID, "The tour does not match the code",
                errors.map { e -> listOfNotNull(JsonPathLocator.lineOf(text, e.path)?.let { "line $it" }, e.toString()).joinToString(", ") },
            )
        }

        val diff = runCatching { diffs.diff(tour.scope) }.getOrElse {
            return LoadResult.Failed(file, LoadResult.Reason.GIT_ERROR, "git failed: ${it.message}")
        }

        val missing = tour.steps.map { it.file }.filter { afterLines.lines(it) == null }.toSet()
        val state = anchor(tour, savedState ?: ReviewState(tourId = tour.id, generationSessionId = tour.generator?.sessionId), afterLines, revisions, missing)
        val ranges = state.steps.mapNotNull { (id, s) -> s.currentRange?.let { id to it } }.toMap()
        val coverage = CoverageCalculator(ignore + IgnorePatterns.PLUGIN_FILES).calculate(tour.steps, diff.hunks, ranges)

        return LoadResult.Loaded(LoadedTour(file, tour, state, revisions, diff, coverage, missing))
    }

    /**
     * The tour's repository folder when it is another folder on this machine (functional analysis §9: Claude
     * worked in a separate worktree). A root that doesn't exist here (a tour shared by a colleague) is fine.
     */
    private fun otherFolder(tour: Tour): String? {
        val ours = gitRoot ?: return null
        val theirs = tour.repository.root.takeIf { it.isNotBlank() } ?: return null
        if (RepoRoots.same(theirs, ours.toString(), windows)) return null
        // On Windows the normalized form also turns Git Bash paths (/c/dev/x) into real ones (c:/dev/x).
        val folder = runCatching { Path.of(if (windows) RepoRoots.normalize(theirs, true) else theirs) }.getOrNull() ?: return null
        return if (Files.isDirectory(folder) && !Files.isSameFile(folder, ours)) folder.toString() else null
    }

    /**
     * First open: store hash and anchor offset per step. Later opens of a working-tree scope: re-locate each
     * step by its anchor (technical analysis §6.3). Commit, index and branch scopes are immutable.
     */
    private fun anchor(tour: Tour, state: ReviewState, lines: AfterContentProvider, revisions: Revisions, missing: Set<String>): ReviewState {
        val mutable = revisions.after == Revision.WorkTree
        val steps = state.steps.toMutableMap()
        for (step in tour.steps) {
            if (step.file in missing) continue
            val content = lines.lines(step.file) ?: continue
            val saved = steps[step.id] ?: StepState()
            val storedHash = saved.rangeHash
            val range = saved.currentRange ?: step.range
            if (storedHash == null) {
                steps[step.id] = saved.copy(
                    currentRange = range,
                    rangeHash = StepAnchor.hash(content, range),
                    anchorOffset = StepAnchor.anchorOffset(content, range, step.anchor),
                )
            } else if (mutable) {
                val result = StepAnchor.locate(content, range, step.anchor, storedHash, saved.anchorOffset)
                steps[step.id] = saved.copy(
                    currentRange = result.range,
                    stale = result.status == AnchorStatus.STALE,
                    anchorOffset = if (result.status == AnchorStatus.STALE) saved.anchorOffset else StepAnchor.anchorOffset(content, result.range, step.anchor),
                )
            }
        }
        return state.copy(steps = steps)
    }

    companion object {
        /** Range clipped to the file, for steps whose re-anchored range runs past the end. */
        fun clip(range: LineRange, lineCount: Int): LineRange =
            LineRange(range.start.coerceIn(1, maxOf(lineCount, 1)), range.end.coerceIn(1, maxOf(lineCount, 1)))
    }
}
