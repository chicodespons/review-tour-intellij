package dev.dedycker.reviewtour.git

import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * Platform test on a temporary git repository. Runs off the EDT because Git4Idea refuses to run git on it.
 */
abstract class GitTestCase : BasePlatformTestCase() {
    protected lateinit var repo: TestRepo
    protected lateinit var git: GitRunner
    protected lateinit var resolver: ScopeResolver

    override fun runInDispatchThread(): Boolean = false

    override fun setUp() {
        super.setUp()
        repo = TestRepo.create()
        git = GitRunner(project, repo.root)
        resolver = ScopeResolver(git)
    }

    override fun tearDown() {
        try {
            repo.dispose()
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }
}
