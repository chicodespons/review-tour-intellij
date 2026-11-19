package dev.dedycker.reviewtour.claude

import dev.dedycker.reviewtour.git.GitExcludeService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class SkillInstallerTest {

    @TempDir
    lateinit var temp: Path

    private val repo get() = temp.resolve("repo")
    private val home get() = temp.resolve("home")
    private val excludeFile get() = repo.resolve(".git/info/exclude")

    private class FakeBundle(var skill: String = skillMd(1, "v1"), var schema: String = "{\"v\":1}") : BundledSkillSource {
        override fun skill() = skill
        override fun schema() = schema
    }

    private val bundle = FakeBundle()

    private fun installer(projectRoot: Path = repo, gitRoot: Path? = repo) =
        SkillInstaller(projectRoot, gitRoot, gitRoot?.let { GitExcludeService(it.resolve(".git/info/exclude")) }, home, bundle)

    private fun read(path: Path) = Files.readString(path)

    @Test
    fun `fresh install writes skill and schema and excludes both folders`() {
        val result = installer().install()

        assertEquals(repo.resolve(".claude/skills/review-tour/SKILL.md"), result.skillFile)
        assertEquals(InstallAction.CREATED, result.skillAction)
        assertEquals(repo.resolve(".claude/review-tours/schema.json"), result.schemaFile)
        assertEquals(InstallAction.CREATED, result.schemaAction)
        assertEquals(bundle.skill, read(result.skillFile))
        assertEquals(bundle.schema, read(result.schemaFile))
        assertEquals(listOf("/.claude/review-tours/", "/.claude/skills/review-tour/"), result.excluded)
    }

    @Test
    fun `second install changes nothing`() {
        installer().install()
        val excludeBefore = read(excludeFile)

        val result = installer().install()

        assertEquals(InstallAction.UNCHANGED, result.skillAction)
        assertEquals(InstallAction.UNCHANGED, result.schemaAction)
        assertEquals(emptyList<String>(), result.excluded)
        assertEquals(excludeBefore, read(excludeFile))
    }

    @Test
    fun `newer bundled skill replaces the installed one, same version keeps local edits`() {
        val skillFile = installer().install().skillFile

        Files.writeString(skillFile, skillMd(1, "edited by the user"))
        assertEquals(InstallAction.UNCHANGED, installer().install().skillAction)
        assertEquals(skillMd(1, "edited by the user"), read(skillFile))

        bundle.skill = skillMd(2, "v2")
        assertEquals(InstallAction.UPDATED, installer().install().skillAction)
        assertEquals(skillMd(2, "v2"), read(skillFile))
    }

    @Test
    fun `installed skill from a newer plugin is kept`() {
        val skillFile = installer().install().skillFile
        Files.writeString(skillFile, skillMd(5, "future"))

        assertEquals(InstallAction.KEPT_NEWER, installer().install().skillAction)
        assertEquals(skillMd(5, "future"), read(skillFile))
    }

    @Test
    fun `skill without version marker is replaced`() {
        val skillFile = installer().install().skillFile
        Files.writeString(skillFile, "# my own notes")

        assertEquals(InstallAction.UPDATED, installer().install().skillAction)
    }

    @Test
    fun `schema is rewritten whenever it differs`() {
        val result = installer().install()
        Files.writeString(result.schemaFile, "tampered")

        assertEquals(InstallAction.UPDATED, installer().install().schemaAction)
        assertEquals(bundle.schema, read(result.schemaFile))
    }

    @Test
    fun `user location installs under the home folder and only excludes tours`() {
        val result = installer().install(SkillLocation.USER)

        assertEquals(home.resolve(".claude/skills/review-tour/SKILL.md"), result.skillFile)
        assertEquals(repo.resolve(".claude/review-tours/schema.json"), result.schemaFile)
        assertEquals(listOf("/.claude/review-tours/"), result.excluded)
        assertFalse(Files.exists(repo.resolve(".claude/skills")))
    }

    @Test
    fun `shared tours are not excluded`() {
        assertEquals(listOf("/.claude/skills/review-tour/"), installer().install(shareTours = true).excluded)
    }

    @Test
    fun `project in a subfolder of the repository gets prefixed entries`() {
        val result = installer(projectRoot = repo.resolve("services/orders")).install()

        assertEquals(listOf("/services/orders/.claude/review-tours/", "/services/orders/.claude/skills/review-tour/"), result.excluded)
    }

    @Test
    fun `no git repository means no exclude entries`() {
        assertEquals(emptyList<String>(), installer(gitRoot = null).install().excluded)
    }

    companion object {
        fun skillMd(version: Int, body: String) = "---\nname: review-tour\n---\n<!-- review-tour-skill-version: $version -->\n$body\n"
    }
}
