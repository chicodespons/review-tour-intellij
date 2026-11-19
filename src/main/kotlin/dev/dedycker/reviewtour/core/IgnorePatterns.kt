package dev.dedycker.reviewtour.core

/**
 * Files left out of coverage (technical analysis §6.1). Gitignore-like globs:
 * - a pattern without `/` matches the file name in any directory (`*.lock`);
 * - a pattern with `/` matches the whole repository-relative path from the root (e.g. "build" + slash + `**`);
 * - a pattern ending in `/` matches everything below that directory, at any depth unless anchored (`out/`);
 * - `*` matches within one path segment, `**` across segments, `?` one character.
 */
class IgnorePatterns(val patterns: List<String>) {

    /** These patterns plus [extra]. */
    operator fun plus(extra: List<String>): IgnorePatterns = IgnorePatterns(patterns + extra)

    private val matchers: List<Pair<Boolean, Regex>> = patterns
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith('#') }
        .map { pattern ->
            val body = pattern.removePrefix("/").trimEnd('/')
            val anchored = pattern.startsWith('/') || '/' in body
            if (pattern.endsWith('/')) {
                // Directory pattern: everything below it; unanchored ones match at any depth.
                true to globToRegex((if (anchored) "" else "**/") + "$body/**")
            } else {
                anchored to globToRegex(body)
            }
        }

    fun matches(path: String): Boolean {
        val normalized = RepoPaths.normalize(path)
        val name = normalized.substringAfterLast('/')
        return matchers.any { (anchored, regex) -> regex.matches(if (anchored) normalized else name) }
    }

    companion object {
        val DEFAULT_PATTERNS = listOf("*.lock", "package-lock.json", "build/**", "dist/**", "*.min.*")
        val DEFAULT = IgnorePatterns(DEFAULT_PATTERNS)
        val NONE = IgnorePatterns(emptyList())

        /** Files the plugin itself writes; never part of a review, wherever the project sits in the repo. */
        val PLUGIN_FILES = listOf("**/.claude/review-tours/**", "**/.claude/skills/review-tour/**")

        private fun globToRegex(glob: String): Regex {
            val sb = StringBuilder()
            var i = 0
            while (i < glob.length) {
                val c = glob[i]
                when {
                    glob.startsWith("**/", i) -> { sb.append("(?:.*/)?"); i += 3; continue }
                    glob.startsWith("**", i) -> { sb.append(".*"); i += 2; continue }
                    c == '*' -> sb.append("[^/]*")
                    c == '?' -> sb.append("[^/]")
                    else -> sb.append(Regex.escape(c.toString()))
                }
                i++
            }
            return Regex(sb.toString())
        }
    }
}
