package dev.dedycker.reviewtour.core

import java.util.PriorityQueue

/**
 * One hunk of `git diff --unified=0`, using git's numbering.
 *
 * For a pure deletion ([newCount] == 0) git reports [newStart] as the after-line *before* the removed
 * code (0 when it was at the top of the file).
 *
 * @param file after-side path (repository-relative, `/` separators)
 * @param oldFile before-side path; differs from [file] for renames
 */
data class Hunk(
    val file: String,
    val oldStart: Int,
    val oldCount: Int,
    val newStart: Int,
    val newCount: Int,
    val oldFile: String = file,
) {
    val isDeletion: Boolean get() = newCount == 0

    /** For a pure deletion: the after-line that now sits where the removed code used to be. */
    val deletionPoint: Int get() = newStart + 1

    /** After-side lines to show for this hunk; a deletion shows the line just above the removed code. */
    val displayRange: LineRange
        get() = if (isDeletion) {
            val line = maxOf(newStart, 1)
            LineRange(line, line)
        } else {
            LineRange(newStart, newStart + newCount - 1)
        }
}

data class CoverageResult(
    /** Hunks per change-step id, in file/line order. Every change step has an entry (possibly empty). */
    val hunksByStep: Map<String, List<Hunk>>,
    /** Hunks no change step covers: "Not covered by the tour". */
    val uncovered: List<Hunk>,
    /** Change steps that cover no hunk: "No change found here", in tour order. */
    val stepsWithoutChange: List<String>,
    /** Hunks dropped because their file matches an ignore pattern. */
    val ignored: List<Hunk>,
)

/**
 * Matches hunks to change steps (technical analysis §6.2):
 * - a change step covers a hunk when their after-ranges overlap;
 * - a pure deletion is covered when its deletion point lies inside the step range or directly at its edge (±1 line);
 * - context steps never cover hunks.
 *
 * Per file, hunks and steps are sorted and matched with a sweep, O(n log n).
 */
class CoverageCalculator(private val ignore: IgnorePatterns = IgnorePatterns.DEFAULT) {

    /**
     * @param currentRanges optional current range per step id (after re-anchoring); falls back to [Step.range].
     */
    fun calculate(
        steps: List<Step>,
        hunks: List<Hunk>,
        currentRanges: Map<String, LineRange> = emptyMap(),
    ): CoverageResult {
        val (ignored, relevant) = hunks.partition { ignore.matches(it.file) }
        val changeSteps = steps.filter { it.kind == StepKind.CHANGE }
            .map { StepSpan(it.id, RepoPaths.normalize(it.file), currentRanges[it.id] ?: it.range) }

        val covered = HashMap<String, MutableList<Hunk>>()
        val uncovered = mutableListOf<Hunk>()

        val stepsByFile = changeSteps.groupBy { it.file }
        relevant.groupBy { RepoPaths.normalize(it.file) }.toSortedMap().forEach { (file, fileHunks) ->
            sweep(stepsByFile[file].orEmpty(), fileHunks, covered, uncovered)
        }

        return CoverageResult(
            hunksByStep = changeSteps.associate { it.id to covered[it.id].orEmpty() },
            uncovered = uncovered,
            stepsWithoutChange = changeSteps.filter { covered[it.id].isNullOrEmpty() }.map { it.id },
            ignored = ignored,
        )
    }

    private class StepSpan(val id: String, val file: String, val range: LineRange) {
        // Widened by one line on each side so deletions at the edge are found by the sweep.
        val lo: Int get() = range.start - 1
        val hi: Int get() = range.end + 1
    }

    private val Hunk.lo: Int get() = if (isDeletion) deletionPoint else newStart
    private val Hunk.hi: Int get() = if (isDeletion) deletionPoint else newStart + newCount - 1

    private fun covers(step: StepSpan, hunk: Hunk): Boolean =
        if (hunk.isDeletion) hunk.deletionPoint in step.lo..step.hi
        else step.range.overlaps(hunk.lo, hunk.hi)

    private fun sweep(
        steps: List<StepSpan>,
        hunks: List<Hunk>,
        covered: MutableMap<String, MutableList<Hunk>>,
        uncovered: MutableList<Hunk>,
    ) {
        val sortedSteps = steps.sortedBy { it.lo }
        val active = PriorityQueue<StepSpan>(compareBy { it.hi })
        var next = 0
        for (hunk in hunks.sortedWith(compareBy({ it.lo }, { it.hi }))) {
            while (next < sortedSteps.size && sortedSteps[next].lo <= hunk.hi) active += sortedSteps[next++]
            // Hunks are sorted by lo, so a step ending before this hunk can't reach any later one.
            while (active.isNotEmpty() && active.peek().hi < hunk.lo) active.poll()

            var any = false
            for (step in active) {
                if (covers(step, hunk)) {
                    covered.getOrPut(step.id) { mutableListOf() } += hunk
                    any = true
                }
            }
            if (!any) uncovered += hunk
        }
    }
}
