package dev.dedycker.reviewtour.core

/** One edit by the reviewer during the review: a changed region of [file], inside step [stepId] if any. */
data class OwnEdit(
    val file: String,
    /** Lines in the current file (a deletion shows as the line where the code used to be). */
    val range: LineRange,
    val stepId: String?,
    /** The changed region, or `null` when only the step flag is known (e.g. after an IDE restart). */
    val hunk: Hunk?,
)

/**
 * The reviewer's own edits during one review (functional analysis FR-17, technical analysis §5 EditTracker).
 * Pure: the IDE adapter feeds it document changes as line numbers and asks for the edits and their diff.
 *
 * - Before the first own edit of a file it keeps the file's text; own edits are the diff to that text.
 * - Step ranges follow every edit ([shift]), so an edit marks the step it falls into even before the
 *   debounced re-anchoring catches up.
 */
class OwnEditTracker(
    private val tour: Tour,
    ranges: Map<String, LineRange>,
    /** Only when the steps' line numbers are the working files' (the after version is the working tree). */
    private val stepsFollowWorkingFiles: Boolean,
) {
    private val baselines = LinkedHashMap<String, List<String>>()
    private val live = ranges.toMutableMap()

    val editedFiles: Set<String> get() = baselines.keys

    fun liveRange(stepId: String): LineRange? = live[stepId]

    fun setRange(stepId: String, range: LineRange) {
        live[stepId] = range
    }

    /** Called before a change of [path]. Returns `true` for the first own edit of the file. */
    fun beforeChange(path: String, currentLines: () -> List<String>): Boolean {
        if (path in baselines) return false
        baselines[path] = currentLines()
        return true
    }

    /**
     * Called after a change that replaced lines [start]..[oldEnd] of [path] by [start]..[newEnd] (1-based,
     * the lines the old and new text touch). Returns the ids of the steps the change falls into.
     */
    fun changed(path: String, start: Int, oldEnd: Int, newEnd: Int): List<String> {
        if (!stepsFollowWorkingFiles) return emptyList()
        val touched = mutableListOf<String>()
        for (step in tour.steps) {
            if (step.file != path) continue
            val range = live[step.id] ?: step.range
            if (range.overlaps(start, oldEnd)) touched += step.id
            live[step.id] = shift(range, start, oldEnd, newEnd)
        }
        return touched
    }

    /**
     * A change of [path] from [old] to [new] that the reviewer didn't make (the plugin's revert, a reload from
     * disk): step ranges follow it, and the file's text before the first own edit gets the same change, so
     * it doesn't show as an own edit. A part that overlaps an own edit stays visible as an edit.
     */
    fun foreignChange(path: String, old: List<String>, new: List<String>) {
        val changes = LineDiff.hunks(path, old, new).sortedByDescending { it.oldStart }
        if (changes.isEmpty()) return
        if (stepsFollowWorkingFiles) {
            for (h in changes) {
                val start = if (h.oldCount == 0) h.oldStart + 1 else h.oldStart
                for (step in tour.steps.filter { it.file == path }) {
                    live[step.id] = shift(live[step.id] ?: step.range, start, start + h.oldCount - 1, start + h.newCount - 1)
                }
            }
        }
        val base = baselines[path] ?: return
        val drift = LineDiff.hunks(path, base, old)
        val rebased = base.toMutableList()
        for (h in changes) {
            val newLines = if (h.newCount == 0) emptyList() else new.subList(h.newStart - 1, h.newStart - 1 + h.newCount)
            if (h.oldCount == 0) {
                val after = if (h.oldStart == 0) 0 else toBase(drift, h.oldStart) ?: continue
                rebased.addAll(after, newLines)
            } else {
                val from = toBase(drift, h.oldStart) ?: continue
                val to = toBase(drift, h.oldStart + h.oldCount - 1) ?: continue
                if (to - from != h.oldCount - 1) continue
                repeat(h.oldCount) { rebased.removeAt(from - 1) }
                rebased.addAll(from - 1, newLines)
            }
        }
        baselines[path] = rebased
    }

    /** Line [line] of the current file in the baseline, or `null` inside an own edit ([drift]: baseline → current). */
    private fun toBase(drift: List<Hunk>, line: Int): Int? {
        var offset = 0
        for (d in drift) {
            if (d.newCount > 0 && line in d.newStart until d.newStart + d.newCount) return null
            if (line > d.newStart + d.newCount - 1) offset += d.newCount - d.oldCount
        }
        return line - offset
    }

    /**
     * The edits: the diff of every edited file against its text before the first edit, plus the steps in
     * [editedSteps] whose file has no such text (edited in an earlier IDE session).
     */
    fun edits(currentLines: (String) -> List<String>?, editedSteps: Collection<String>): List<OwnEdit> {
        val result = mutableListOf<OwnEdit>()
        for ((path, before) in baselines) {
            for (hunk in LineDiff.hunks(path, before, currentLines(path).orEmpty())) {
                val range = hunk.displayRange
                result += OwnEdit(path, range, stepAt(path, range), hunk)
            }
        }
        for (stepId in editedSteps) {
            val step = tour.step(stepId) ?: continue
            if (step.file in baselines) continue
            result += OwnEdit(step.file, live[step.id] ?: step.range, step.id, null)
        }
        return result
    }

    /** All own edits as one unified diff, or `null` when there are none. */
    fun diff(currentLines: (String) -> List<String>?): String? =
        baselines.map { (path, before) -> LineDiff.unified(path, before, currentLines(path).orEmpty()) }
            .filter { it.isNotEmpty() }
            .joinToString("")
            .ifEmpty { null }

    private fun stepAt(path: String, range: LineRange): String? =
        if (!stepsFollowWorkingFiles) null
        else tour.steps.firstOrNull { it.file == path && (live[it.id] ?: it.range).overlaps(range.start, range.end) }?.id

    companion object {
        /**
         * [range] after an edit that replaced lines [start]..[oldEnd] by [start]..[newEnd]: unchanged above
         * the edit, moved below it, stretched or shrunk when the edit falls inside it.
         */
        fun shift(range: LineRange, start: Int, oldEnd: Int, newEnd: Int): LineRange {
            val delta = newEnd - oldEnd
            return when {
                range.end < start -> range
                range.start > oldEnd -> range.shift(delta)
                else -> {
                    val newStart = if (range.start <= start) range.start else maxOf(start, range.start + delta)
                    val newEndLine = if (range.end >= oldEnd) range.end + delta else minOf(range.end, newEnd)
                    LineRange(newStart, maxOf(newStart, newEndLine))
                }
            }
        }
    }
}
