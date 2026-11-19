package dev.dedycker.reviewtour.git

import dev.dedycker.reviewtour.core.Hunk
import java.io.ByteArrayOutputStream

enum class ChangeStatus { ADDED, DELETED, MODIFIED, RENAMED }

/**
 * One file in a diff. [path] is the after path (the before path for deleted files),
 * [oldPath] the before path (`null` for added files).
 */
data class FileChange(
    val path: String,
    val oldPath: String?,
    val status: ChangeStatus,
    val binary: Boolean = false,
)

data class ScopeDiff(val files: List<FileChange>, val hunks: List<Hunk>) {
    val binaryFiles: List<String> get() = files.filter { it.binary }.map { it.path }
}

/** Parses `git diff --unified=0 --no-color -M --src-prefix=a/ --dst-prefix=b/` output. Pure Kotlin. */
object UnifiedDiffParser {

    private val HUNK_HEADER = Regex("""^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@""")
    private val BINARY = Regex("""^Binary files (.+) and (.+) differ$""")

    fun parse(lines: List<String>): ScopeDiff {
        val files = mutableListOf<FileChange>()
        val hunks = mutableListOf<Hunk>()

        var current: Builder? = null
        var remainingOld = 0
        var remainingNew = 0

        fun finish() {
            current?.build()?.let { files += it }
            current = null
        }

        for (line in lines) {
            if (remainingOld > 0 || remainingNew > 0) {
                when {
                    line.startsWith('-') -> remainingOld--
                    line.startsWith('+') -> remainingNew--
                }
                continue
            }
            val file = current
            when {
                line.startsWith("diff --git ") -> {
                    finish()
                    current = Builder().also { it.parseHeader(line.removePrefix("diff --git ")) }
                }
                file == null || line.startsWith("\\") -> Unit
                line.startsWith("new file mode") -> file.status = ChangeStatus.ADDED
                line.startsWith("deleted file mode") -> file.status = ChangeStatus.DELETED
                line.startsWith("rename from ") -> { file.oldPath = unquote(line.removePrefix("rename from ")); file.status = ChangeStatus.RENAMED }
                line.startsWith("rename to ") -> { file.newPath = unquote(line.removePrefix("rename to ")); file.status = ChangeStatus.RENAMED }
                line.startsWith("--- ") -> file.oldPath = stripPrefix(line.removePrefix("--- "), "a/")
                line.startsWith("+++ ") -> file.newPath = stripPrefix(line.removePrefix("+++ "), "b/")
                BINARY.matches(line) -> {
                    val m = BINARY.find(line)!!
                    file.binary = true
                    stripPrefix(m.groupValues[1], "a/").let { if (it == null) file.status = ChangeStatus.ADDED else file.oldPath = it }
                    stripPrefix(m.groupValues[2], "b/").let { if (it == null) file.status = ChangeStatus.DELETED else file.newPath = it }
                }
                line.startsWith("@@ ") -> {
                    val m = HUNK_HEADER.find(line) ?: continue
                    val oldStart = m.groupValues[1].toInt()
                    val oldCount = m.groupValues[2].ifEmpty { "1" }.toInt()
                    val newStart = m.groupValues[3].toInt()
                    val newCount = m.groupValues[4].ifEmpty { "1" }.toInt()
                    val after = file.newPath ?: file.oldPath ?: continue
                    val before = file.oldPath ?: after
                    hunks += Hunk(after, oldStart, oldCount, newStart, newCount, oldFile = before)
                    remainingOld = oldCount
                    remainingNew = newCount
                }
            }
        }
        finish()
        return ScopeDiff(files, hunks)
    }

    private class Builder {
        var oldPath: String? = null
        var newPath: String? = null
        var status = ChangeStatus.MODIFIED
        var binary = false
        private var headerOld: String? = null
        private var headerNew: String? = null

        /** Fallback paths from `a/<old> b/<new>` for diffs without ---/+++ lines (mode-only, pure renames). */
        fun parseHeader(rest: String) {
            val (a, b) = if (rest.startsWith('"')) {
                val first = readQuoted(rest)
                first.first to rest.substring(first.second).trimStart().let { if (it.startsWith('"')) readQuoted(it).first else it }
            } else {
                val half = (rest.length - 1) / 2
                if (rest.length % 2 == 1 && rest[half] == ' ' && rest.substring(2, half) == rest.substring(half + 3)) {
                    rest.substring(0, half) to rest.substring(half + 1)
                } else {
                    val split = rest.indexOf(" b/")
                    if (split < 0) return
                    rest.substring(0, split) to rest.substring(split + 1)
                }
            }
            headerOld = a.removePrefix("a/")
            headerNew = b.removePrefix("b/")
        }

        fun build(): FileChange? {
            val old = if (status == ChangeStatus.ADDED) null else oldPath ?: headerOld
            val new = if (status == ChangeStatus.DELETED) null else newPath ?: headerNew
            val path = new ?: old ?: return null
            return FileChange(path, old, status, binary)
        }
    }

    /** `a/foo` → `foo`; `/dev/null` → null; handles C-quoted paths. */
    private fun stripPrefix(raw: String, prefix: String): String? {
        val value = unquote(raw.trimEnd('\t'))
        if (value == "/dev/null") return null
        return value.removePrefix(prefix)
    }

    internal fun unquote(raw: String): String = if (raw.startsWith('"')) readQuoted(raw).first else raw

    /** Reads a C-quoted string starting at index 0; returns the value and the index after the closing quote. */
    private fun readQuoted(s: String): Pair<String, Int> {
        val bytes = ByteArrayOutputStream()
        var i = 1
        while (i < s.length && s[i] != '"') {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                val n = s[i + 1]
                if (n in '0'..'7' && i + 3 < s.length) {
                    bytes.write(s.substring(i + 1, i + 4).toInt(8))
                    i += 4
                    continue
                }
                bytes.write(
                    when (n) {
                        't' -> '\t'.code; 'n' -> '\n'.code; 'r' -> '\r'.code
                        'a' -> 7; 'b' -> 8; 'f' -> 12; 'v' -> 11
                        else -> n.code
                    },
                )
                i += 2
            } else {
                bytes.write(c.toString().toByteArray(Charsets.UTF_8))
                i++
            }
        }
        return bytes.toString(Charsets.UTF_8) to (i + 1)
    }
}
