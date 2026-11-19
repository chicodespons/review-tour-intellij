package dev.dedycker.reviewtour.git

import dev.dedycker.reviewtour.core.Scope
import dev.dedycker.reviewtour.core.ScopeType

class ScopeResolverTest : GitTestCase() {

    fun testUncommittedAndStagedUseHead() {
        val head = repo.write("a.txt", "a\n").commit("first")

        assertEquals(Scope(ScopeType.UNCOMMITTED, head, Scope.WORKTREE), resolver.resolve(ScopeRequest.Uncommitted))
        assertEquals(Scope(ScopeType.STAGED, head, Scope.INDEX), resolver.resolve(ScopeRequest.Staged))
    }

    fun testUncommittedWithoutCommitsUsesEmptyTree() {
        assertEquals(ScopeResolver.EMPTY_TREE_SHA1, resolver.resolve(ScopeRequest.Uncommitted).base)
    }

    fun testCommitUsesParentOrEmptyTree() {
        val first = repo.write("a.txt", "a\n").commit("first")
        val second = repo.write("a.txt", "b\n").commit("second")

        assertEquals(Scope(ScopeType.COMMIT, first, second), resolver.resolve(ScopeRequest.Commit(second.take(7))))
        assertEquals(Scope(ScopeType.COMMIT, ScopeResolver.EMPTY_TREE_SHA1, first), resolver.resolve(ScopeRequest.Commit(first)))
        assertEquals(second, resolver.resolve(ScopeRequest.Commit("HEAD")).head)
    }

    fun testRangeIncludesFirstAndLast() {
        val c1 = repo.write("a.txt", "1\n").commit("c1")
        val c2 = repo.write("a.txt", "2\n").commit("c2")
        repo.write("a.txt", "3\n").commit("c3")
        val c4 = repo.write("a.txt", "4\n").commit("c4")

        assertEquals(Scope(ScopeType.RANGE, c1, c4), resolver.resolve(ScopeRequest.Range(c2, c4)))
    }

    fun testRangeRejectsReversedCommits() {
        val c1 = repo.write("a.txt", "1\n").commit("c1")
        val c2 = repo.write("a.txt", "2\n").commit("c2")

        assertThrows(ScopeResolutionException::class.java) { resolver.resolve(ScopeRequest.Range(c2, c1)) }
    }

    fun testBranchUsesMergeBase() {
        val base = repo.write("a.txt", "a\n").commit("base")
        repo.git("checkout", "-q", "-b", "feature")
        val feature = repo.write("b.txt", "b\n").commit("feature work")
        repo.git("checkout", "-q", "main")
        repo.write("c.txt", "c\n").commit("main moves on")
        repo.git("checkout", "-q", "feature")

        assertEquals(
            Scope(ScopeType.BRANCH, base, feature, baseBranch = "main", includeUncommitted = false),
            resolver.resolve(ScopeRequest.Branch("main")),
        )
        assertEquals(Scope.WORKTREE, resolver.resolve(ScopeRequest.Branch("main", includeUncommitted = true)).head)
        assertEquals("feature", resolver.currentBranch())
    }

    fun testSnapshot() {
        val sha = repo.write("a.txt", "a\n").commit("first")
        assertEquals(
            Scope(ScopeType.SNAPSHOT, sha, Scope.WORKTREE, parentTourId = "t1"),
            resolver.resolve(ScopeRequest.Snapshot(sha, "t1")),
        )
    }

    fun testUnknownRevisionsAreRejected() {
        repo.write("a.txt", "a\n").commit("first")
        assertThrows(ScopeResolutionException::class.java) { resolver.resolve(ScopeRequest.Commit("does-not-exist")) }
        assertThrows(ScopeResolutionException::class.java) { resolver.resolve(ScopeRequest.Branch("nope")) }
        assertThrows(ScopeResolutionException::class.java) { resolver.resolve(ScopeRequest.Commit("--all")) }
    }

    fun testRevisions() {
        val head = repo.write("a.txt", "a\n").commit("first")
        assertEquals(Revisions(Revision.Commit(head), Revision.WorkTree), resolver.revisions(resolver.resolve(ScopeRequest.Uncommitted)))
        assertEquals(Revisions(Revision.Commit(head), Revision.Index), resolver.revisions(resolver.resolve(ScopeRequest.Staged)))
        assertEquals(
            Revisions(Revision.Commit(ScopeResolver.EMPTY_TREE_SHA1), Revision.Commit(head)),
            resolver.revisions(resolver.resolve(ScopeRequest.Commit(head))),
        )
    }

    fun testOutdatedWhenCommitsNoLongerResolve() {
        val first = repo.write("a.txt", "a\n").commit("first")
        val scope = resolver.resolve(ScopeRequest.Commit(first))
        assertFalse(resolver.isOutdated(scope))
        assertFalse(resolver.isOutdated(resolver.resolve(ScopeRequest.Uncommitted)))
        assertTrue(resolver.isOutdated(scope.copy(head = "0123456789abcdef0123456789abcdef01234567")))
    }
}
