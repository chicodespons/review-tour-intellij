package dev.dedycker.reviewtour.core

/** Line handling shared by core components: always LF, 1-based line numbers in callers. */
object TextLines {
    fun normalizeLineEndings(text: String): String = text.replace("\r\n", "\n").replace('\r', '\n')

    /** Splits [text] into lines without terminators. A trailing newline does not produce an extra empty line. */
    fun split(text: String): List<String> {
        val normalized = normalizeLineEndings(text)
        if (normalized.isEmpty()) return emptyList()
        val parts = normalized.split('\n')
        return if (normalized.endsWith('\n')) parts.dropLast(1) else parts
    }
}

object RepoPaths {
    /** Normalises a repository-relative path to `/` separators without a leading `./`. */
    fun normalize(path: String): String = path.replace('\\', '/').removePrefix("./")

    /** True when [path] is relative, uses `/` and does not escape the repository. */
    fun isRepoRelative(path: String): Boolean =
        path.isNotBlank() &&
            '\\' !in path &&
            !path.startsWith('/') &&
            !Regex("^[A-Za-z]:").containsMatchIn(path) &&
            path.split('/').none { it == ".." }
}
