package dev.dedycker.reviewtour.editor

import dev.dedycker.reviewtour.ReviewTourBundle
import dev.dedycker.reviewtour.core.Hunk
import dev.dedycker.reviewtour.core.ReviewItem
import dev.dedycker.reviewtour.core.ReviewSession
import dev.dedycker.reviewtour.core.StepKind

enum class LineKind { ADDED, MODIFIED, CONTEXT }

/** Lines [start]..[end] (1-based, after version) get a background and gutter bar of [kind]. */
data class LineHighlight(val start: Int, val end: Int, val kind: LineKind)

/**
 * Removed lines shown read-only where they used to be: above after-line [line], or below the last line
 * when [line] lies past the end of the file (deletion at the end).
 */
data class GhostLines(val line: Int, val text: List<String>)

/** Everything drawn for the current item (technical analysis §7). Pure data, computed off the EDT. */
data class Decoration(
    val file: String,
    val markerLine: Int,
    val markerText: String,
    val highlights: List<LineHighlight>,
    val ghosts: List<GhostLines>,
)

/** Decides what to draw for the current review item. No IDE code, so it can be unit-tested. */
object DecorationPlanner {

    /**
     * @param beforeLines before-version lines of a file (by before path); `null` when unknown
     * @param ghostLines whether removed lines are shown inline (setting)
     */
    fun plan(session: ReviewSession, beforeLines: (String) -> List<String>?, ghostLines: Boolean): Decoration? =
        when (val item = session.current) {
            is ReviewItem.StepItem -> planStep(session, item, beforeLines, ghostLines)
            is ReviewItem.UncoveredItem -> Decoration(
                file = item.hunk.file,
                markerLine = item.hunk.displayRange.start,
                markerText = "⚠ " + ReviewTourBundle.message("step.uncovered.caption"),
                highlights = listOfNotNull(highlight(item.hunk)),
                ghosts = if (ghostLines) listOfNotNull(ghost(item.hunk, beforeLines)) else emptyList(),
            )
            null -> null
        }

    private fun planStep(
        session: ReviewSession,
        item: ReviewItem.StepItem,
        beforeLines: (String) -> List<String>?,
        ghostLines: Boolean,
    ): Decoration {
        val step = item.step
        val range = session.currentRange(step)
        val hunks = session.hunksOf(step)
        val kind = if (step.kind == StepKind.CHANGE) ReviewTourBundle.message("step.kind.change.lower") else ReviewTourBundle.message("step.kind.context.lower")
        val highlights = if (step.kind == StepKind.CHANGE && hunks.isNotEmpty()) {
            hunks.mapNotNull(::highlight)
        } else {
            listOf(LineHighlight(range.start, range.end, LineKind.CONTEXT))
        }
        return Decoration(
            file = step.file,
            markerLine = range.start,
            markerText = "▶ " + ReviewTourBundle.message("editor.marker", item.number, session.stepCount, step.title, kind),
            highlights = highlights,
            ghosts = if (ghostLines && step.kind == StepKind.CHANGE) hunks.mapNotNull { ghost(it, beforeLines) } else emptyList(),
        )
    }

    private fun highlight(hunk: Hunk): LineHighlight? {
        if (hunk.isDeletion) return null
        val kind = if (hunk.oldCount == 0) LineKind.ADDED else LineKind.MODIFIED
        return LineHighlight(hunk.newStart, hunk.newStart + hunk.newCount - 1, kind)
    }

    private fun ghost(hunk: Hunk, beforeLines: (String) -> List<String>?): GhostLines? {
        if (hunk.oldCount == 0) return null
        val lines = beforeLines(hunk.oldFile) ?: return null
        val from = (hunk.oldStart - 1).coerceIn(0, lines.size)
        val to = (from + hunk.oldCount).coerceAtMost(lines.size)
        if (from >= to) return null
        val at = if (hunk.isDeletion) hunk.deletionPoint else hunk.newStart
        return GhostLines(at, lines.subList(from, to))
    }
}
