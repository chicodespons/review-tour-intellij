package dev.dedycker.reviewtour.git

import dev.dedycker.reviewtour.core.Scope
import dev.dedycker.reviewtour.core.ScopeType
import git4idea.commands.GitCommand

/** What the user picked in the scope selector or passed to `/review-tour [scope]`. */
sealed interface ScopeRequest {
    data object Uncommitted : ScopeRequest
    data object Staged : ScopeRequest
    data class Commit(val rev: String) : ScopeRequest

    /** Several commits: [first] and [last] are both included. */
    data class Range(val first: String, val last: String) : ScopeRequest
    data class Branch(val baseBranch: String, val includeUncommitted: Boolean = false) : ScopeRequest
    data class Snapshot(val snapshotSha: String, val parentTourId: String) : ScopeRequest
}

/** A code state to read content from. */
sealed interface Revision {
    data class Commit(val sha: String) : Revision
    data object Index : Revision
    data object WorkTree : Revision
}

data class Revisions(val before: Revision.Commit, val after: Revision)

class ScopeResolutionException(message: String) : RuntimeException(message)

/**
 * Turns a scope into resolved SHAs and before/after revisions, and checks whether a stored scope still
 * resolves (technical analysis §3 scope types, §6.1).
 */
class ScopeResolver(private val git: GitRunner) {

    fun resolve(request: ScopeRequest): Scope = when (request) {
        ScopeRequest.Uncommitted -> Scope(ScopeType.UNCOMMITTED, headOrEmptyTree(), Scope.WORKTREE)
        ScopeRequest.Staged -> Scope(ScopeType.STAGED, headOrEmptyTree(), Scope.INDEX)
        is ScopeRequest.Commit -> {
            val sha = requireCommit(request.rev)
            Scope(ScopeType.COMMIT, parentOrEmptyTree(sha), sha)
        }
        is ScopeRequest.Range -> {
            val first = requireCommit(request.first)
            val last = requireCommit(request.last)
            if (!isAncestor(first, last)) {
                throw ScopeResolutionException("${request.first} is not an ancestor of ${request.last}")
            }
            Scope(ScopeType.RANGE, parentOrEmptyTree(first), last)
        }
        is ScopeRequest.Branch -> {
            val base = requireCommit(request.baseBranch)
            val head = headSha() ?: throw ScopeResolutionException("the repository has no commits yet")
            val mergeBase = git.run(GitCommand.MERGE_BASE, listOf(base, head)).takeIf { it.success }?.stdout?.firstOrNull()?.trim()
                ?: throw ScopeResolutionException("no common ancestor between ${request.baseBranch} and HEAD")
            Scope(
                type = ScopeType.BRANCH,
                base = mergeBase,
                head = if (request.includeUncommitted) Scope.WORKTREE else head,
                baseBranch = request.baseBranch,
                includeUncommitted = request.includeUncommitted,
            )
        }
        is ScopeRequest.Snapshot ->
            Scope(ScopeType.SNAPSHOT, requireCommit(request.snapshotSha), Scope.WORKTREE, parentTourId = request.parentTourId)
    }

    fun revisions(scope: Scope): Revisions {
        val after = when (scope.head) {
            Scope.WORKTREE -> Revision.WorkTree
            Scope.INDEX -> Revision.Index
            else -> Revision.Commit(scope.head)
        }
        return Revisions(Revision.Commit(scope.base), after)
    }

    /** True when the scope's base or head commit no longer resolves (rebase, deleted branch, gc). */
    fun isOutdated(scope: Scope): Boolean {
        val shas = listOf(scope.base, scope.head).filter { it != Scope.WORKTREE && it != Scope.INDEX && it !in EMPTY_TREES }
        return shas.any { resolveCommit(it) == null }
    }

    fun headSha(): String? = resolveCommit("HEAD")

    /** Current branch name, or `null` for a detached HEAD. */
    fun currentBranch(): String? =
        git.run(GitCommand.REV_PARSE, listOf("--abbrev-ref", "HEAD")).takeIf { it.success }
            ?.stdout?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() && it != "HEAD" }

    /** Full SHA of [rev] if it names a commit. */
    fun resolveCommit(rev: String): String? =
        git.run(GitCommand.REV_PARSE, listOf("--verify", "--quiet", "--end-of-options", "$rev^{commit}"))
            .takeIf { it.success }?.stdout?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    fun emptyTree(): String {
        val format = git.run(GitCommand.REV_PARSE, listOf("--show-object-format")).stdout.firstOrNull()?.trim()
        return if (format == "sha256") EMPTY_TREE_SHA256 else EMPTY_TREE_SHA1
    }

    private fun requireCommit(rev: String): String =
        resolveCommit(rev) ?: throw ScopeResolutionException("'$rev' is not a commit in this repository")

    private fun headOrEmptyTree(): String = headSha() ?: emptyTree()

    private fun parentOrEmptyTree(sha: String): String = resolveCommit("$sha^") ?: emptyTree()

    private fun isAncestor(ancestor: String, descendant: String): Boolean =
        git.run(GitCommand.MERGE_BASE, listOf("--is-ancestor", ancestor, descendant)).success

    companion object {
        const val EMPTY_TREE_SHA1 = "4b825dc642cb6eb9a060e54bf8d69288fbee4904"
        const val EMPTY_TREE_SHA256 = "6ef19b41225c5369f1c104d45d8d85efa9b057b53b14b4b9b939dd74decc5321"
        private val EMPTY_TREES = setOf(EMPTY_TREE_SHA1, EMPTY_TREE_SHA256)
    }
}
