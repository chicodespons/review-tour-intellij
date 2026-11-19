package dev.dedycker.reviewtour.git

import dev.dedycker.reviewtour.core.Hunk
import dev.dedycker.reviewtour.git.TestRepo.Companion.lines
import dev.dedycker.reviewtour.git.TestRepo.Companion.numbered

class GitDiffServiceTest : GitTestCase() {

    private val service by lazy { GitDiffService(git, resolver) }

    private fun diff(request: ScopeRequest) = service.diff(resolver.resolve(request))

    fun testUncommittedChangesIncludeUntrackedFilesAsAdditions() {
        repo.write("A.kt", numbered(10)).commit("first")
        repo.write("A.kt", numbered(10).replace("line3\n", "changed3\n").replace("line8\n", ""))
        repo.write("src/New.kt", lines("a", "b", "c"))
        repo.write("ignored.log", "x\n").write(".gitignore", "*.log\n")

        val result = diff(ScopeRequest.Uncommitted)

        assertEquals(
            listOf(
                Hunk(".gitignore", 0, 0, 1, 1),
                Hunk("A.kt", 3, 1, 3, 1),
                Hunk("A.kt", 8, 1, 7, 0), // deletion: newStart = line before the removed code
                Hunk("src/New.kt", 0, 0, 1, 3),
            ),
            result.hunks.sortedWith(compareBy({ it.file }, { it.oldStart })),
        )
        assertEquals(
            listOf(
                FileChange(".gitignore", null, ChangeStatus.ADDED),
                FileChange("A.kt", "A.kt", ChangeStatus.MODIFIED),
                FileChange("src/New.kt", null, ChangeStatus.ADDED),
            ),
            result.files.sortedBy { it.path },
        )
    }

    fun testUncommittedDiffDoesNotTouchTheRealIndex() {
        repo.write("A.kt", "a\n").commit("first")
        repo.write("A.kt", "b\n").write("New.kt", "n\n")
        val statusBefore = repo.git("status", "--porcelain")

        diff(ScopeRequest.Uncommitted)

        assertEquals(statusBefore, repo.git("status", "--porcelain"))
        assertTrue(statusBefore.contains("?? New.kt"))
        assertEquals("", repo.git("diff", "--cached", "--name-only"))
    }

    fun testStagedOnlyShowsTheIndex() {
        repo.write("A.kt", numbered(5)).write("B.kt", numbered(5)).commit("first")
        repo.write("A.kt", numbered(5).replace("line2", "staged2"))
        repo.git("add", "A.kt")
        repo.write("B.kt", numbered(5).replace("line4", "unstaged4"))

        val result = diff(ScopeRequest.Staged)

        assertEquals(listOf(Hunk("A.kt", 2, 1, 2, 1)), result.hunks)
    }

    fun testCommitAndRange() {
        repo.write("A.kt", numbered(5)).commit("c1")
        val c2 = repo.write("A.kt", numbered(5).replace("line1", "x1")).commit("c2")
        val c3 = repo.write("B.kt", lines("b")).commit("c3")

        assertEquals(listOf(Hunk("B.kt", 0, 0, 1, 1)), diff(ScopeRequest.Commit(c3)).hunks)
        assertEquals(
            listOf(Hunk("A.kt", 1, 1, 1, 1), Hunk("B.kt", 0, 0, 1, 1)),
            diff(ScopeRequest.Range(c2, c3)).hunks,
        )
    }

    fun testBranchWithAndWithoutUncommittedChanges() {
        repo.write("A.kt", numbered(5)).commit("base")
        repo.git("checkout", "-q", "-b", "feature")
        repo.write("A.kt", numbered(5).replace("line5", "feature5")).commit("feature")
        repo.write("Wip.kt", "wip\n")

        assertEquals(listOf("A.kt"), diff(ScopeRequest.Branch("main")).hunks.map { it.file })
        assertEquals(listOf("A.kt", "Wip.kt"), diff(ScopeRequest.Branch("main", includeUncommitted = true)).hunks.map { it.file })
    }

    fun testRenameKeepsTheBeforePath() {
        repo.write("old/Name.kt", numbered(20)).commit("first")
        java.nio.file.Files.createDirectories(repo.root.resolve("new"))
        repo.git("mv", "old/Name.kt", "new/Name.kt")
        repo.write("new/Name.kt", numbered(20).replace("line10", "renamed10"))

        val result = diff(ScopeRequest.Uncommitted)

        assertEquals(listOf(FileChange("new/Name.kt", "old/Name.kt", ChangeStatus.RENAMED)), result.files)
        assertEquals(listOf(Hunk("new/Name.kt", 10, 1, 10, 1, oldFile = "old/Name.kt")), result.hunks)
    }

    fun testDeletedFileIsReportedUnderItsOldPath() {
        repo.write("A.kt", lines("a", "b")).commit("first")
        repo.delete("A.kt")

        val result = diff(ScopeRequest.Uncommitted)

        assertEquals(listOf(FileChange("A.kt", "A.kt", ChangeStatus.DELETED)), result.files)
        assertEquals(listOf(Hunk("A.kt", 1, 2, 0, 0)), result.hunks)
    }

    fun testBinaryFilesHaveNoHunks() {
        repo.write("A.kt", "a\n").commit("first")
        repo.writeBytes("img.png", byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0, 1, 2, 3, 0))

        val result = diff(ScopeRequest.Uncommitted)

        assertEquals(listOf("img.png"), result.binaryFiles)
        assertEquals(emptyList<Hunk>(), result.hunks)
    }

    fun testPathsWithSpacesAndNonAscii() {
        repo.write("a.txt", "a\n").commit("first")
        repo.write("dir with space/Ünïcode file.kt", lines("x"))

        assertEquals(listOf("dir with space/Ünïcode file.kt"), diff(ScopeRequest.Uncommitted).hunks.map { it.file })
        assertEquals(listOf("dir with space/Ünïcode file.kt"), service.untrackedFiles())
    }

    fun testContentAtRevisions() {
        val head = repo.write("A.kt", "committed\n").commit("first")
        repo.write("A.kt", "staged\n")
        repo.git("add", "A.kt")
        repo.write("A.kt", "worktree\n")

        assertEquals("committed\n", service.content(Revision.Commit(head), "A.kt"))
        assertEquals("staged\n", service.content(Revision.Index, "A.kt"))
        assertEquals("worktree\n", service.content(Revision.WorkTree, "A.kt"))
        assertNull(service.content(Revision.Commit(head), "Missing.kt"))
        assertNull(service.content(Revision.Index, "Missing.kt"))
        assertNull(service.content(Revision.WorkTree, "Missing.kt"))
    }

    fun testHunksMatchTheContentLines() {
        repo.write("A.kt", numbered(30)).commit("first")
        repo.write("A.kt", numbered(30).replace("line12\n", "new12a\nnew12b\n"))

        val hunk = diff(ScopeRequest.Uncommitted).hunks.single()
        val after = service.content(Revision.WorkTree, "A.kt")!!.lines()
        assertEquals(listOf("new12a", "new12b"), after.subList(hunk.newStart - 1, hunk.newStart - 1 + hunk.newCount))
    }
}
