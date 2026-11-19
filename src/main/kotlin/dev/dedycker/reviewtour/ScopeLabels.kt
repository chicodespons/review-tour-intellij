package dev.dedycker.reviewtour

import dev.dedycker.reviewtour.core.Scope
import dev.dedycker.reviewtour.core.ScopeType

/** Human-readable scope descriptions for the UI. */
object ScopeLabels {
    fun label(scope: Scope): String = when (scope.type) {
        ScopeType.UNCOMMITTED -> ReviewTourBundle.message("scope.uncommitted")
        ScopeType.STAGED -> ReviewTourBundle.message("scope.staged")
        ScopeType.COMMIT -> ReviewTourBundle.message("scope.commit.label", scope.head.take(7))
        ScopeType.RANGE -> ReviewTourBundle.message("scope.range.label", scope.base.take(7), scope.head.take(7))
        ScopeType.BRANCH -> ReviewTourBundle.message("scope.branch.label", scope.baseBranch ?: scope.base.take(7))
        ScopeType.SNAPSHOT -> ReviewTourBundle.message("scope.snapshot")
    }

    /** "last commit vs your files"-style explanation of which two states are compared. */
    fun comparison(scope: Scope): String {
        val after = when (scope.head) {
            Scope.WORKTREE -> ReviewTourBundle.message("scope.side.worktree")
            Scope.INDEX -> ReviewTourBundle.message("scope.side.index")
            else -> scope.head.take(7)
        }
        return "${scope.base.take(7)} → $after"
    }
}
