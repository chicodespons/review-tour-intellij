package dev.dedycker.reviewtour.git

import java.nio.file.Files
import java.nio.file.Path

/**
 * Adds entries to `.git/info/exclude`, so plugin files stay out of git without changing anyone's `.gitignore`
 * (functional analysis FR-22, technical analysis §5). Entries are repository-relative gitignore patterns.
 */
class GitExcludeService(private val excludeFile: Path) {

    /** True when [entry] (or the same entry with/without a leading `/`) is already in the exclude file. */
    fun isExcluded(entry: String): Boolean = normalize(entry) in existingEntries()

    /** Appends the missing [entries] under a comment header; returns the entries that were added. */
    fun ensureExcluded(entries: Collection<String>): List<String> {
        val existing = existingEntries()
        val missing = entries.distinct().filter { normalize(it) !in existing }
        if (missing.isEmpty()) return emptyList()

        val current = if (Files.exists(excludeFile)) Files.readString(excludeFile) else ""
        val text = buildString {
            append(current)
            if (current.isNotEmpty() && !current.endsWith('\n')) append('\n')
            if (HEADER !in current) append(HEADER).append('\n')
            missing.forEach { append(it).append('\n') }
        }
        Files.createDirectories(excludeFile.parent)
        Files.writeString(excludeFile, text)
        return missing
    }

    private fun existingEntries(): Set<String> =
        if (Files.exists(excludeFile)) {
            Files.readAllLines(excludeFile).map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith('#') }.map(::normalize).toSet()
        } else {
            emptySet()
        }

    private fun normalize(entry: String): String = entry.trim().removePrefix("/")

    companion object {
        const val HEADER = "# Added by the Review Tour plugin"

        /** The exclude file of the repository [git] runs in (works for linked worktrees too). */
        fun forRepository(git: GitRunner): GitExcludeService = GitExcludeService(git.gitPath("info/exclude"))
    }
}
