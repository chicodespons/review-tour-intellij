package dev.dedycker.reviewtour.claude

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Path

class ClaudeLocatorTest {

    private val home = Path.of("/home/me")

    private fun locator(windows: Boolean, path: String, existing: Set<Path>, appData: String? = null) = ClaudeLocator(
        windows = windows,
        env = { name -> when (name) { "PATH" -> path; "APPDATA" -> appData; else -> null } },
        home = home,
        isExecutable = { it in existing },
    )

    @Test
    fun `configured path wins when it exists`() {
        val configured = Path.of("/opt/claude/bin/claude")
        assertEquals(configured, locator(false, "", setOf(configured)).locate(configured.toString()))
        assertNull(locator(false, "", emptySet()).locate("/missing/claude"))
    }

    @Test
    fun `searches PATH before common install locations`() {
        val onPath = Path.of("/usr/bin/claude")
        val local = home.resolve(".local/bin/claude")
        val sep = File.pathSeparator
        assertEquals(onPath, locator(false, "/bin$sep/usr/bin", setOf(onPath, local)).locate(""))
        assertEquals(local, locator(false, "/bin", setOf(local)).locate(null))
        assertNull(locator(false, "/bin", emptySet()).locate(null))
    }

    @Test
    fun `windows looks for exe and cmd, including npm under APPDATA`() {
        val exe = home.resolve(".local/bin/claude.exe")
        assertEquals(exe, locator(true, "", setOf(exe)).locate(null))
        val npm = Path.of("/appdata/npm/claude.cmd")
        assertEquals(npm, locator(true, "", setOf(npm), appData = "/appdata").locate(null))
    }
}
