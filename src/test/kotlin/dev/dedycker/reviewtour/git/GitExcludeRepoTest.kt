package dev.dedycker.reviewtour.git

import dev.dedycker.reviewtour.claude.SkillInstaller

class GitExcludeRepoTest : GitTestCase() {

    fun testInstalledSkillAndToursAreIgnoredByGit() {
        repo.write("A.kt", "a\n").commit("first")
        val installer = SkillInstaller(repo.root, repo.root, GitExcludeService.forRepository(git))

        installer.install()
        repo.write(".claude/review-tours/2026-11-18T1402-x.json", "{}\n")
        repo.write(".claude/settings.json", "{}\n")

        assertEquals("?? .claude/settings.json", repo.git("status", "--porcelain", "--untracked-files=all"))
        assertTrue(repo.read(".git/info/exclude").contains(GitExcludeService.HEADER))
    }
}
