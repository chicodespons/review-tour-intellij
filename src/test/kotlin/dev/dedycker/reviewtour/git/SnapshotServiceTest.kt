package dev.dedycker.reviewtour.git

import dev.dedycker.reviewtour.core.Hunk
import dev.dedycker.reviewtour.git.TestRepo.Companion.numbered

class SnapshotServiceTest : GitTestCase() {

    private val snapshots by lazy { SnapshotService(git, resolver) }
    private val diffs by lazy { GitDiffService(git, resolver) }

    fun testSnapshotHoldsAllCurrentFilesWithoutTouchingTheRepo() {
        val head = repo.write("A.kt", numbered(5)).write(".gitignore", "*.log\n").commit("first")
        repo.write("A.kt", numbered(5).replace("line2", "edited2"))
        repo.write("Untracked.kt", "u\n").write("debug.log", "ignored\n")
        repo.write("Staged.kt", "s\n")
        repo.git("add", "Staged.kt")
        val statusBefore = repo.git("status", "--porcelain")

        val sha = snapshots.createSnapshot()

        // Contents
        assertEquals(setOf(".gitignore", "A.kt", "Staged.kt", "Untracked.kt"), repo.git("ls-tree", "-r", "--name-only", sha).lines().toSet())
        assertEquals(numbered(5).replace("line2", "edited2"), repo.git("show", "$sha:A.kt") + "\n")
        assertEquals(head, repo.git("rev-parse", "$sha^"))
        // Nothing else changed
        assertEquals(head, repo.git("rev-parse", "HEAD"))
        assertEquals("main", repo.git("rev-parse", "--abbrev-ref", "HEAD"))
        assertEquals(statusBefore, repo.git("status", "--porcelain"))
        assertEquals("", repo.git("stash", "list"))
        assertEquals("refs/heads/main", repo.git("for-each-ref", "--format=%(refname)"))
    }

    fun testSnapshotDiffShowsOnlyLaterChanges() {
        repo.write("A.kt", numbered(10)).commit("first")
        repo.write("A.kt", numbered(10).replace("line1\n", "before-snapshot1\n"))
        repo.write("Untracked.kt", "u\n")

        val sha = snapshots.createSnapshot()
        val scope = resolver.resolve(ScopeRequest.Snapshot(sha, "parent-tour"))
        assertEquals(emptyList<Hunk>(), diffs.diff(scope).hunks)

        // "Claude's fixes" after the snapshot
        repo.write("A.kt", numbered(10).replace("line1\n", "before-snapshot1\n").replace("line7", "fix7"))
        repo.write("Fix.kt", "f\n")

        assertEquals(
            listOf(Hunk("A.kt", 7, 1, 7, 1), Hunk("Fix.kt", 0, 0, 1, 1)),
            diffs.diff(scope).hunks,
        )
    }

    fun testSnapshotInSparseCheckoutWithUntrackedFilesOutsideThePatterns() {
        val head = repo.write("in/A.kt", numbered(5)).write("out/B.kt", "b\n").commit("first")
        repo.git("sparse-checkout", "set", "--no-cone", "/in/")
        assertFalse("out/B.kt must be removed by the sparse checkout", java.nio.file.Files.exists(repo.root.resolve("out/B.kt")))
        repo.write("in/A.kt", numbered(5).replace("line2", "edited2"))
        repo.write("out/Local.cmd", "local\n") // untracked, outside the sparse-checkout patterns
        val statusBefore = repo.git("status", "--porcelain")

        val sha = snapshots.createSnapshot()

        // B.kt is not on disk but not treated as deleted; the untracked file outside the patterns is included
        assertEquals(setOf("in/A.kt", "out/B.kt", "out/Local.cmd"), repo.git("ls-tree", "-r", "--name-only", sha).lines().toSet())
        assertEquals("b", repo.git("show", "$sha:out/B.kt"))
        assertEquals(head, repo.git("rev-parse", "$sha^"))
        assertEquals(statusBefore, repo.git("status", "--porcelain"))
    }

    fun testSnapshotInRepositoryWithoutCommits() {
        repo.write("A.kt", "a\n")
        val sha = snapshots.createSnapshot()
        assertEquals("A.kt", repo.git("ls-tree", "-r", "--name-only", sha))
        assertEquals("1", repo.git("rev-list", "--count", sha))
    }
}
