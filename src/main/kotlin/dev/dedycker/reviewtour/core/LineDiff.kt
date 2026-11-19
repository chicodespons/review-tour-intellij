package dev.dedycker.reviewtour.core

/**
 * Line diff of two versions of one file, for the reviewer's own edits (functional analysis FR-17). Hunks use
 * git's numbering: 1-based, and a side with count 0 starts at the line *before* the change.
 *
 * Edits during a review are local, so the common prefix and suffix are cut first and only the middle goes
 * through an LCS; a middle too large for that becomes one replaced block.
 */
object LineDiff {

    private enum class Op { EQUAL, DELETE, INSERT }

    private const val MAX_LCS_CELLS = 4_000_000L

    /** The changed regions of [path], as hunks with git numbering. */
    fun hunks(path: String, before: List<String>, after: List<String>): List<Hunk> {
        val result = mutableListOf<Hunk>()
        var oldLine = 1
        var newLine = 1
        var i = 0
        val ops = ops(before, after)
        while (i < ops.size) {
            if (ops[i] == Op.EQUAL) {
                oldLine++; newLine++; i++
                continue
            }
            val oldStart = oldLine
            val newStart = newLine
            while (i < ops.size && ops[i] != Op.EQUAL) {
                if (ops[i] == Op.DELETE) oldLine++ else newLine++
                i++
            }
            val oldCount = oldLine - oldStart
            val newCount = newLine - newStart
            result += Hunk(
                file = path,
                oldStart = if (oldCount == 0) oldStart - 1 else oldStart, oldCount = oldCount,
                newStart = if (newCount == 0) newStart - 1 else newStart, newCount = newCount,
            )
        }
        return result
    }

    /** A unified diff (`--- a/`, `+++ b/`, hunks with [context] lines), or "" when nothing changed. */
    fun unified(path: String, before: List<String>, after: List<String>, context: Int = 3): String {
        val ops = ops(before, after)
        if (ops.none { it != Op.EQUAL }) return ""
        // Keep every change and the equal lines within [context] of one.
        val keep = BooleanArray(ops.size)
        var lastChange = Int.MIN_VALUE / 2
        for (i in ops.indices) {
            if (ops[i] != Op.EQUAL) lastChange = i
            if (i - lastChange <= context) keep[i] = true
        }
        var nextChange = Int.MAX_VALUE / 2
        for (i in ops.indices.reversed()) {
            if (ops[i] != Op.EQUAL) nextChange = i
            if (nextChange - i <= context) keep[i] = true
        }

        val out = StringBuilder("--- a/").append(path).append("\n+++ b/").append(path).append('\n')
        var oldLine = 1
        var newLine = 1
        var i = 0
        while (i < ops.size) {
            if (!keep[i]) {
                if (ops[i] != Op.INSERT) oldLine++
                if (ops[i] != Op.DELETE) newLine++
                i++
                continue
            }
            val oldStart = oldLine
            val newStart = newLine
            val body = StringBuilder()
            while (i < ops.size && keep[i]) {
                when (ops[i]) {
                    Op.EQUAL -> { body.append(' ').append(before[oldLine - 1]).append('\n'); oldLine++; newLine++ }
                    Op.DELETE -> { body.append('-').append(before[oldLine - 1]).append('\n'); oldLine++ }
                    Op.INSERT -> { body.append('+').append(after[newLine - 1]).append('\n'); newLine++ }
                }
                i++
            }
            val oldCount = oldLine - oldStart
            val newCount = newLine - newStart
            out.append("@@ -").append(if (oldCount == 0) oldStart - 1 else oldStart).append(',').append(oldCount)
                .append(" +").append(if (newCount == 0) newStart - 1 else newStart).append(',').append(newCount).append(" @@\n")
                .append(body)
        }
        return out.toString()
    }

    private fun ops(before: List<String>, after: List<String>): List<Op> {
        var prefix = 0
        while (prefix < before.size && prefix < after.size && before[prefix] == after[prefix]) prefix++
        var suffix = 0
        while (suffix < before.size - prefix && suffix < after.size - prefix &&
            before[before.size - 1 - suffix] == after[after.size - 1 - suffix]
        ) suffix++

        val a = before.subList(prefix, before.size - suffix)
        val b = after.subList(prefix, after.size - suffix)
        val middle = if (a.size.toLong() * b.size > MAX_LCS_CELLS) {
            List(a.size) { Op.DELETE } + List(b.size) { Op.INSERT }
        } else {
            lcsOps(a, b)
        }
        return List(prefix) { Op.EQUAL } + middle + List(suffix) { Op.EQUAL }
    }

    /** Classic LCS table; deletions before insertions inside a changed block. */
    private fun lcsOps(a: List<String>, b: List<String>): List<Op> {
        val n = a.size
        val m = b.size
        val width = m + 1
        val table = IntArray((n + 1) * width)
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                table[i * width + j] = if (a[i] == b[j]) table[(i + 1) * width + j + 1] + 1
                else maxOf(table[(i + 1) * width + j], table[i * width + j + 1])
            }
        }
        val ops = ArrayList<Op>(n + m)
        var i = 0
        var j = 0
        while (i < n || j < m) {
            when {
                i < n && j < m && a[i] == b[j] -> { ops += Op.EQUAL; i++; j++ }
                j >= m || (i < n && table[(i + 1) * width + j] >= table[i * width + j + 1]) -> { ops += Op.DELETE; i++ }
                else -> { ops += Op.INSERT; j++ }
            }
        }
        return ops
    }
}
