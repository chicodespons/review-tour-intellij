package dev.dedycker.reviewtour.git

import dev.dedycker.reviewtour.core.RepoPaths
import dev.dedycker.reviewtour.core.Scope
import git4idea.commands.GitCommand
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

/**
 * Hunks and file content for a scope (technical analysis §6.1).
 *
 * Scopes whose after side is the working tree (uncommitted, branch incl. uncommitted, snapshot) are diffed
 * through a temporary index that holds all current files, so new untracked files show up as full additions
 * and files that only exist in a snapshot are not reported as deleted. The real index is never touched.
 */
class GitDiffService(private val git: GitRunner, private val resolver: ScopeResolver = ScopeResolver(git)) {

    /** Content of commits never changes, so it's cached per (sha, path). */
    private val commitContent = ConcurrentHashMap<String, Any>()
    private object Missing

    fun diff(scope: Scope): ScopeDiff {
        val revisions = resolver.revisions(scope)
        val base = revisions.before.sha
        val lines = when (val after = revisions.after) {
            is Revision.Commit -> git.runOrThrow(GitCommand.DIFF, DIFF_OPTIONS + listOf(base, after.sha, "--"))
            Revision.Index -> git.runOrThrow(GitCommand.DIFF, DIFF_OPTIONS + listOf("--cached", base, "--"))
            Revision.WorkTree -> git.withWorktreeIndex { env ->
                git.runOrThrow(GitCommand.DIFF, DIFF_OPTIONS + listOf("--cached", base, "--"), env)
            }
        }
        return UnifiedDiffParser.parse(lines)
    }

    /** Text of [path] at [revision]; `null` when the file does not exist there. Line endings are kept as stored. */
    fun content(revision: Revision, path: String): String? {
        val file = RepoPaths.normalize(path)
        return when (revision) {
            is Revision.Commit -> {
                val cached = commitContent.getOrPut("${revision.sha}:$file") { show("${revision.sha}:$file") ?: Missing }
                cached as? String
            }
            Revision.Index -> show(":$file")
            Revision.WorkTree -> git.root.resolve(file).takeIf { Files.isRegularFile(it) }?.let { String(Files.readAllBytes(it), Charsets.UTF_8) }
        }
    }

    /** New files not ignored by git (`git ls-files --others --exclude-standard`). */
    fun untrackedFiles(): List<String> =
        git.runOrThrow(GitCommand.LS_FILES, listOf("--others", "--exclude-standard"))
            .filter { it.isNotEmpty() }
            .map { UnifiedDiffParser.unquote(it) }

    private fun show(spec: String): String? =
        git.bytes(GitCommand.SHOW, listOf(spec))?.toString(Charsets.UTF_8)

    companion object {
        private val DIFF_OPTIONS = listOf(
            "--unified=0", "--no-color", "--no-ext-diff", "--no-textconv", "-M",
            "--src-prefix=a/", "--dst-prefix=b/",
        )
    }
}
