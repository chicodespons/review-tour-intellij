package dev.dedycker.reviewtour.claude

import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * Finds the `claude` executable: setting → PATH → common install paths (technical analysis §4.2).
 * Pure; environment and file checks are injectable for tests.
 */
class ClaudeLocator(
    private val windows: Boolean = File.separatorChar == '\\',
    private val env: (String) -> String? = System::getenv,
    private val home: Path = Path.of(System.getProperty("user.home")),
    private val isExecutable: (Path) -> Boolean = { Files.isRegularFile(it) && (windows || Files.isExecutable(it)) },
) {
    fun locate(configured: String?): Path? {
        configured?.trim()?.takeIf { it.isNotEmpty() }?.let { path ->
            return Path.of(path).takeIf(isExecutable)
        }
        val names = if (windows) listOf("claude.exe", "claude.cmd", "claude") else listOf("claude")
        val pathDirs = env("PATH").orEmpty().split(File.pathSeparatorChar).filter { it.isNotBlank() }.map { Path.of(it.trim('"')) }
        val common = buildList {
            add(home.resolve(".local/bin"))
            add(home.resolve(".claude/local"))
            add(home.resolve(".npm-global/bin"))
            if (windows) {
                env("APPDATA")?.let { add(Path.of(it, "npm")) }
            } else {
                add(Path.of("/usr/local/bin"))
                add(Path.of("/opt/homebrew/bin"))
            }
        }
        return (pathDirs + common).asSequence()
            .flatMap { dir -> names.asSequence().map { runCatching { dir.resolve(it) }.getOrNull() } }
            .filterNotNull()
            .firstOrNull(isExecutable)
    }
}
