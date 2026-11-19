package dev.dedycker.reviewtour.core

/**
 * *Revert this change* (functional analysis FR-16, technical analysis §5 RevertService): rolls back only the
 * hunks a step covers to the before version. The hunks are computed from the before content and the
 * current file, so the reviewer's edits and moved lines count. Pure; the IDE applies the result as one
 * undoable command.
 */
object StepRevert {

    /** The hunks of [current] vs [before] that [step] covers at [range] (coverage rule of §6.2). */
    fun hunks(step: Step, range: LineRange, before: List<String>, current: List<String>): List<Hunk> {
        val all = LineDiff.hunks(step.file, before, current)
        return CoverageCalculator(IgnorePatterns.NONE)
            .calculate(listOf(step.copy(kind = StepKind.CHANGE)), all, mapOf(step.id to range))
            .hunksByStep[step.id].orEmpty()
    }

    /** [current] with [hunks] (git numbering, from [LineDiff.hunks] of [before] vs [current]) rolled back. */
    fun apply(before: List<String>, current: List<String>, hunks: List<Hunk>): List<String> {
        val result = current.toMutableList()
        for (hunk in hunks.sortedByDescending { it.newStart }) {
            val from = if (hunk.oldCount == 0) 0 else hunk.oldStart - 1
            val oldLines = before.subList(from, from + hunk.oldCount)
            // A side with count 0 starts at the line before the change.
            val at = if (hunk.newCount == 0) hunk.newStart else hunk.newStart - 1
            repeat(hunk.newCount) { result.removeAt(at) }
            result.addAll(at, oldLines)
        }
        return result
    }

    /**
     * The text of the file after reverting [step], or `null` when the step covers no change. Keeps the
     * current text's trailing newline.
     */
    fun revertedText(step: Step, range: LineRange, beforeText: String, currentText: String): String? {
        val before = TextLines.split(beforeText)
        val current = TextLines.split(currentText)
        val hunks = hunks(step, range, before, current)
        if (hunks.isEmpty()) return null
        val lines = apply(before, current, hunks)
        val trailing = if (currentText.endsWith("\n") || (currentText.isEmpty() && beforeText.endsWith("\n"))) "\n" else ""
        return if (lines.isEmpty()) "" else lines.joinToString("\n") + trailing
    }
}
