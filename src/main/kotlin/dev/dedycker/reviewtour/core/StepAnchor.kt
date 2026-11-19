package dev.dedycker.reviewtour.core

import java.security.MessageDigest
import kotlin.math.abs

enum class AnchorStatus {
    /** The range still has the stored hash. */
    UNCHANGED,

    /** Lines shifted; the content of the step is unchanged at [AnchorResult.range]. */
    MOVED,

    /** The step's code changed, or the anchor can't be found unambiguously. */
    STALE,
}

data class AnchorResult(val status: AnchorStatus, val range: LineRange)

/**
 * Re-locates a step by its anchor and decides whether it is stale (technical analysis §6.3).
 */
object StepAnchor {

    /** `sha256:<hex>` of the lines in [range] joined with `\n`; `null` when the range is not inside [lines]. */
    fun hash(lines: List<String>, range: LineRange): String? {
        if (range.start < 1 || range.end < range.start || range.end > lines.size) return null
        val text = lines.subList(range.start - 1, range.end).joinToString("\n")
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return "sha256:" + digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * 0-based position of the anchor inside [range] (exact match first, then trimmed), to store next to the
     * hash and pass to [locate] later; `null` when the anchor is not in the range.
     */
    fun anchorOffset(lines: List<String>, range: LineRange, anchor: String): Int? {
        if (anchor.isBlank() || range.start < 1 || range.end > lines.size || range.end < range.start) return null
        val inRange = lines.subList(range.start - 1, range.end)
        return inRange.indexOf(anchor).takeIf { it >= 0 }
            ?: inRange.indexOfFirst { lineMatches(it, anchor) }.takeIf { it >= 0 }
    }

    /** A line matches the anchor exactly, or after trimming whitespace on both. */
    fun lineMatches(line: String, anchor: String): Boolean =
        line == anchor || (anchor.isNotBlank() && line.trim() == anchor.trim())

    /**
     * 1-based line of [anchor] in [lines]: a unique exact match first, then a unique trimmed match.
     * `null` when not found or ambiguous.
     */
    fun findAnchorLine(lines: List<String>, anchor: String): Int? {
        if (anchor.isBlank()) return null
        val exact = lines.indices.filter { lines[it] == anchor }
        if (exact.size == 1) return exact.single() + 1
        if (exact.size > 1) return null
        val trimmed = anchor.trim()
        val loose = lines.indices.filter { lines[it].trim() == trimmed }
        return if (loose.size == 1) loose.single() + 1 else null
    }

    /**
     * @param lines current after-content of the step's file
     * @param lastRange last known range of the step
     * @param storedHash hash stored when the step was first opened
     * @param anchorOffset 0-based position of the anchor line inside the range when [storedHash] was taken,
     *   if known; used to place the range of a stale step
     *
     * - hash of [lastRange] unchanged → [AnchorStatus.UNCHANGED];
     * - else find the anchor; if found once, try every same-sized window containing it: a window with
     *   the stored hash → [AnchorStatus.MOVED] (closest to [lastRange] wins);
     * - anchor found but no window matches → [AnchorStatus.STALE], with the range placed around the
     *   anchor at [anchorOffset], or (offset unknown) [lastRange] shifted just enough to contain it;
     * - anchor missing or ambiguous → [AnchorStatus.STALE] at [lastRange].
     */
    fun locate(
        lines: List<String>,
        lastRange: LineRange,
        anchor: String,
        storedHash: String,
        anchorOffset: Int? = null,
    ): AnchorResult {
        if (hash(lines, lastRange) == storedHash) return AnchorResult(AnchorStatus.UNCHANGED, lastRange)

        val anchorLine = findAnchorLine(lines, anchor) ?: return AnchorResult(AnchorStatus.STALE, lastRange)

        val length = lastRange.length
        val moved = (0 until length)
            .map { offset -> LineRange(anchorLine - offset, anchorLine - offset + length - 1) }
            .filter { hash(lines, it) == storedHash }
            .minByOrNull { abs(it.start - lastRange.start) }
        if (moved != null) return AnchorResult(AnchorStatus.MOVED, moved)

        val shifted = when {
            anchorOffset != null && anchorOffset in 0 until length -> lastRange.shift(anchorLine - anchorOffset - lastRange.start)
            anchorLine < lastRange.start -> lastRange.shift(anchorLine - lastRange.start)
            anchorLine > lastRange.end -> lastRange.shift(anchorLine - lastRange.end)
            else -> lastRange
        }
        return AnchorResult(AnchorStatus.STALE, shifted)
    }
}
