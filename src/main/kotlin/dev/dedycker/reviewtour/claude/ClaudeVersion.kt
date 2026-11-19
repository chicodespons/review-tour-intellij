package dev.dedycker.reviewtour.claude

/**
 * A Claude Code version as printed by `claude --version` (e.g. `2.1.328 (Claude Code)`). The plugin checks it
 * against [MINIMUM] before a run, because it relies on recent CLI flags and stream-json fields
 * (technical analysis §12: minimum Claude Code version checked with `claude --version`).
 */
data class ClaudeVersion(val parts: List<Int>) : Comparable<ClaudeVersion> {

    override fun compareTo(other: ClaudeVersion): Int {
        for (i in 0 until maxOf(parts.size, other.parts.size)) {
            val diff = parts.getOrElse(i) { 0 } - other.parts.getOrElse(i) { 0 }
            if (diff != 0) return diff
        }
        return 0
    }

    override fun toString(): String = parts.joinToString(".")

    companion object {
        /** `--permission-prompts none` and the stream-json result fields the plugin reads. */
        val MINIMUM = ClaudeVersion(listOf(2, 1, 300))

        private val VERSION = Regex("""(\d+)\.(\d+)\.(\d+)""")

        /** The first `x.y.z` in [output], or `null` when there is none. */
        fun parse(output: String?): ClaudeVersion? =
            output?.let(VERSION::find)?.groupValues?.drop(1)?.map(String::toInt)?.let(::ClaudeVersion)
    }
}
