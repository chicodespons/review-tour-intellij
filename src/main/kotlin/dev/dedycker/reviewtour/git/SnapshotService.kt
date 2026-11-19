package dev.dedycker.reviewtour.git

import git4idea.commands.GitCommand

/**
 * Snapshot commits for the tour of Claude's fixes (technical analysis §9, step 10): `git add -A` into a
 * temporary index, `git write-tree`, `git commit-tree`. Files, the real index, branches and the stash are
 * not touched; the commit is not referenced by any ref.
 */
class SnapshotService(private val git: GitRunner, private val resolver: ScopeResolver = ScopeResolver(git)) {

    /** Creates a commit of all current files (untracked included, ignored excluded) and returns its SHA. */
    fun createSnapshot(message: String = "Review Tour snapshot"): String = git.withWorktreeIndex { env ->
        val writeTree = git.runPlumbing(listOf("write-tree"), env)
        if (!writeTree.success) throw GitException("git write-tree failed: ${writeTree.stderr.joinToString("\n")}")
        val tree = writeTree.stdout.first().trim()

        val parent = resolver.headSha()
        val args = buildList {
            add("--no-gpg-sign")
            add(tree)
            if (parent != null) addAll(listOf("-p", parent))
            addAll(listOf("-m", message))
        }
        git.runOrThrow(GitCommand.COMMIT_TREE, args, env + IDENTITY).first().trim()
    }

    private companion object {
        /** Fixed identity: the snapshot is a throwaway object and must not depend on the user's git config. */
        val IDENTITY = mapOf(
            "GIT_AUTHOR_NAME" to "Review Tour",
            "GIT_AUTHOR_EMAIL" to "review-tour@localhost",
            "GIT_COMMITTER_NAME" to "Review Tour",
            "GIT_COMMITTER_EMAIL" to "review-tour@localhost",
        )
    }
}
