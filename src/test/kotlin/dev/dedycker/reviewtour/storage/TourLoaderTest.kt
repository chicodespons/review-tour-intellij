package dev.dedycker.reviewtour.storage

import dev.dedycker.reviewtour.core.Flow
import dev.dedycker.reviewtour.core.IgnorePatterns
import dev.dedycker.reviewtour.core.LineRange
import dev.dedycker.reviewtour.core.Repository
import dev.dedycker.reviewtour.core.Step
import dev.dedycker.reviewtour.core.StepKind
import dev.dedycker.reviewtour.core.Tour
import dev.dedycker.reviewtour.core.TourJson
import dev.dedycker.reviewtour.git.GitDiffService
import dev.dedycker.reviewtour.git.GitTestCase
import dev.dedycker.reviewtour.git.ScopeRequest
import dev.dedycker.reviewtour.git.TestRepo.Companion.numbered
import java.nio.file.Files
import java.nio.file.Path

class TourLoaderTest : GitTestCase() {

    private val toursDir get() = repo.root.resolve(".review-tours")
    private val repository get() = TourRepository(toursDir)
    private val loader get() = TourLoader(repository, resolver, GitDiffService(git, resolver), IgnorePatterns.DEFAULT)

    /** Service.kt: 30 lines; uncommitted change replaces line 12 with two lines. */
    private fun setUpChange() {
        repo.write("Service.kt", numbered(30)).write("Controller.kt", numbered(10, "ctl")).commit("first")
        repo.write("Service.kt", numbered(30).replace("line12\n", "new12a\nnew12b\n"))
    }

    private fun tour(vararg steps: Step) = Tour(
        schemaVersion = 1, id = "2026-11-18T1402-test", title = "Test", createdAt = "2026-11-18T14:02:11Z",
        repository = Repository(repo.root.toString()), scope = resolver.resolve(ScopeRequest.Uncommitted),
        flows = listOf(Flow("f", "Flow", steps = steps.toList())),
    )

    private fun write(tour: Tour): Path {
        Files.createDirectories(toursDir)
        return toursDir.resolve("${tour.id}.json").also { Files.writeString(it, TourJson.encodeTour(tour)) }
    }

    private val contextStep = Step("s1", StepKind.CONTEXT, "Entry", "Controller.kt", LineRange(1, 3), "ctl2", explanation = "Entry point.")
    private val changeStep = Step("s2", StepKind.CHANGE, "Change", "Service.kt", LineRange(10, 15), "line10", what = "w", why = "y")

    fun testLoadsTourWithCoverageAndStoresAnchors() {
        setUpChange()
        val result = loader.load(write(tour(contextStep, changeStep))) as LoadResult.Loaded

        val loaded = result.value
        assertEquals(emptyList<Any>(), loaded.coverage.uncovered)
        assertEquals(1, loaded.coverage.hunksByStep.getValue("s2").size)
        val s2 = loaded.state.steps.getValue("s2")
        assertEquals(LineRange(10, 15), s2.currentRange)
        assertEquals(0, s2.anchorOffset)
        assertNotNull(s2.rangeHash)
        assertEquals(emptySet<String>(), loaded.missingFiles)
    }

    fun testUncoveredHunksAndStepsWithoutChange() {
        setUpChange()
        repo.write("Other.kt", "x\n")
        val step = changeStep.copy(range = LineRange(20, 25), anchor = "line22")

        val loaded = (loader.load(write(tour(step))) as LoadResult.Loaded).value

        assertEquals(listOf("Other.kt", "Service.kt"), loaded.coverage.uncovered.map { it.file }.sorted())
        assertEquals(listOf("s2"), loaded.coverage.stepsWithoutChange)
    }

    fun testInvalidJsonReportsTheLine() {
        Files.createDirectories(toursDir)
        val file = toursDir.resolve("bad.json")
        Files.writeString(file, "{\n  \"schemaVersion\": 1,\n  \"id\": oops\n}")

        val failed = loader.load(file) as LoadResult.Failed
        assertEquals(LoadResult.Reason.INVALID, failed.reason)
        assertTrue(failed.details.single(), failed.details.single().startsWith("line 3"))
    }

    fun testNewTourThatDoesNotMatchTheCodeIsRejected() {
        setUpChange()
        val failed = loader.load(write(tour(changeStep.copy(anchor = "not in the file")))) as LoadResult.Failed

        assertEquals(LoadResult.Reason.INVALID, failed.reason)
        assertTrue(failed.details.single(), failed.details.single().contains("$.flows[0].steps[0].anchor"))
    }

    fun testResumedTourOpensWhenAFileWasDeletedAndReanchorsMovedSteps() {
        setUpChange()
        val file = write(tour(contextStep, changeStep))
        val first = (loader.load(file) as LoadResult.Loaded).value
        repository.writeState(file, first.state)

        repo.delete("Controller.kt")
        repo.write("Service.kt", "// header 1\n// header 2\n" + repo.read("Service.kt"))

        val resumed = (loader.load(file) as LoadResult.Loaded).value
        assertEquals(setOf("Controller.kt"), resumed.missingFiles)
        val s2 = resumed.state.steps.getValue("s2")
        assertEquals(LineRange(12, 17), s2.currentRange)
        assertFalse(s2.stale)
    }

    fun testEditedStepBecomesStale() {
        setUpChange()
        val file = write(tour(changeStep))
        repository.writeState(file, (loader.load(file) as LoadResult.Loaded).value.state)

        repo.write("Service.kt", repo.read("Service.kt").replace("line14", "edited14"))

        val s2 = (loader.load(file) as LoadResult.Loaded).value.state.steps.getValue("s2")
        assertTrue(s2.stale)
        assertEquals(LineRange(10, 15), s2.currentRange)
    }

    fun testOutdatedCommitScope() {
        val sha = repo.write("A.kt", "a\n").commit("first")
        val tour = tour(changeStep).copy(scope = resolver.resolve(ScopeRequest.Commit(sha)).copy(head = "0123456789abcdef0123456789abcdef01234567"))

        val failed = loader.load(write(tour)) as LoadResult.Failed
        assertEquals(LoadResult.Reason.OUTDATED, failed.reason)
    }

    private val rootedLoader get() = TourLoader(repository, resolver, GitDiffService(git, resolver), IgnorePatterns.DEFAULT, repo.root)

    fun testTourOfAnotherExistingFolderBelongsToThatFolder() {
        setUpChange()
        val worktree = Files.createTempDirectory("other-worktree").toRealPath()
        try {
            val tour = tour(contextStep, changeStep).copy(repository = Repository(worktree.toString().replace('\\', '/')))
            val failed = rootedLoader.load(write(tour)) as LoadResult.Failed
            assertEquals(LoadResult.Reason.OTHER_FOLDER, failed.reason)
            assertEquals(worktree, Path.of(failed.details.single()).toRealPath())
        } finally {
            Files.deleteIfExists(worktree)
        }
    }

    fun testTourOfThisFolderOrAMissingFolderOpens() {
        setUpChange()
        val ours = tour(contextStep, changeStep).copy(repository = Repository(repo.root.toString().replace('\\', '/') + "/"))
        assertTrue(rootedLoader.load(write(ours)) is LoadResult.Loaded)
        // A colleague's shared tour: their path doesn't exist on this machine.
        val shared = ours.copy(repository = Repository("/home/someone-else/dev/project"))
        assertTrue(rootedLoader.load(write(shared)) is LoadResult.Loaded)
    }
}
