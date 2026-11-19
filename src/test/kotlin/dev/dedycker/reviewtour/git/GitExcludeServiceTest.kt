package dev.dedycker.reviewtour.git

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class GitExcludeServiceTest {

    @TempDir
    lateinit var gitDir: Path

    private val excludeFile get() = gitDir.resolve("info/exclude")
    private val service get() = GitExcludeService(excludeFile)

    @Test
    fun `creates the file and directory when missing`() {
        assertEquals(listOf("/.review-tours/"), service.ensureExcluded(listOf("/.review-tours/")))
        assertEquals("${GitExcludeService.HEADER}\n/.review-tours/\n", Files.readString(excludeFile))
    }

    @Test
    fun `appends to existing content without a trailing newline and is idempotent`() {
        Files.createDirectories(excludeFile.parent)
        Files.writeString(excludeFile, "# git ls-files --others --exclude-from=.git/info/exclude\n*.swp")

        service.ensureExcluded(listOf("/a/", "/b/"))
        service.ensureExcluded(listOf("/a/", "/b/", "/c/"))

        assertEquals(
            "# git ls-files --others --exclude-from=.git/info/exclude\n*.swp\n" +
                "${GitExcludeService.HEADER}\n/a/\n/b/\n/c/\n",
            Files.readString(excludeFile),
        )
    }

    @Test
    fun `entries with or without a leading slash are the same`() {
        Files.createDirectories(excludeFile.parent)
        Files.writeString(excludeFile, ".review-tours/\n")

        assertTrue(service.isExcluded("/.review-tours/"))
        assertEquals(emptyList<String>(), service.ensureExcluded(listOf("/.review-tours/")))
        assertFalse(service.isExcluded("/.claude/skills/review-tour/"))
    }
}
