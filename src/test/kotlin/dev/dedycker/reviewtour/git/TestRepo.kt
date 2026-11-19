package dev.dedycker.reviewtour.git

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** A throwaway git repository driven by the plain `git` CLI, independent of the code under test. */
class TestRepo private constructor(val root: Path) {

    fun git(vararg args: String): String {
        val process = ProcessBuilder(listOf("git") + args)
            .directory(root.toFile())
            .redirectErrorStream(true)
            .apply {
                environment()["GIT_CONFIG_NOSYSTEM"] = "1"
                environment()["GIT_AUTHOR_DATE"] = "2026-11-18T12:00:00Z"
                environment()["GIT_COMMITTER_DATE"] = "2026-11-18T12:00:00Z"
            }
            .start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(30, TimeUnit.SECONDS)) { "git ${args.joinToString(" ")} timed out" }
        check(process.exitValue() == 0) { "git ${args.joinToString(" ")} failed:\n$output" }
        return output.trim()
    }

    fun write(path: String, content: String): TestRepo {
        val file = root.resolve(path)
        Files.createDirectories(file.parent)
        Files.writeString(file, content)
        return this
    }

    fun writeBytes(path: String, bytes: ByteArray): TestRepo {
        val file = root.resolve(path)
        Files.createDirectories(file.parent)
        Files.write(file, bytes)
        return this
    }

    fun delete(path: String): TestRepo {
        Files.delete(root.resolve(path))
        return this
    }

    fun read(path: String): String = Files.readString(root.resolve(path))

    /** Stages everything and commits; returns the full SHA. */
    fun commit(message: String): String {
        git("add", "-A")
        git("commit", "-q", "-m", message)
        return git("rev-parse", "HEAD")
    }

    fun dispose() {
        root.toFile().deleteRecursively()
    }

    companion object {
        fun create(): TestRepo {
            val repo = TestRepo(Files.createTempDirectory("review-tour-repo").toRealPath())
            repo.git("init", "-q", "-b", "main")
            repo.git("config", "user.name", "Test")
            repo.git("config", "user.email", "test@example.com")
            repo.git("config", "core.autocrlf", "false")
            repo.git("config", "commit.gpgsign", "false")
            return repo
        }

        fun lines(vararg lines: String): String = lines.joinToString("\n", postfix = "\n")

        /** `line1\n…lineN\n` */
        fun numbered(count: Int, prefix: String = "line"): String = (1..count).joinToString("\n", postfix = "\n") { "$prefix$it" }
    }
}
