package dev.dedycker.reviewtour.git

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.util.ExecUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.VcsException
import git4idea.commands.Git
import git4idea.commands.GitBinaryHandler
import git4idea.commands.GitCommand
import git4idea.commands.GitLineHandler
import git4idea.config.GitExecutable
import git4idea.config.GitExecutableManager
import java.nio.file.Files
import java.nio.file.Path

class GitException(message: String) : RuntimeException(message)

data class GitOutput(val exitCode: Int, val stdout: List<String>, val stderr: List<String>) {
    val success: Boolean get() = exitCode == 0
}

/**
 * Runs git in one repository root through Git4Idea, so the IDE's configured git executable (incl. WSL) is used.
 * Blocking: call from a background thread (`Dispatchers.IO`), never from the EDT.
 */
class GitRunner(private val project: Project, val root: Path) {

    private val executable: GitExecutable
        get() = GitExecutableManager.getInstance().getExecutable(project, root)

    fun run(command: GitCommand, args: List<String>, env: Map<String, String> = emptyMap()): GitOutput {
        val handler = GitLineHandler(project, root, command)
        handler.setSilent(true)
        handler.setStdoutSuppressed(true)
        handler.setEnableInteractiveCallbacks(false)
        handler.addParameters(args)
        env.forEach { (key, value) -> handler.addCustomEnvironmentVariable(key, value) }
        val result = Git.getInstance().runCommand(handler)
        return GitOutput(result.exitCode, result.output, result.errorOutput)
    }

    /** Runs [command] and returns stdout lines, or throws [GitException] on a non-zero exit. */
    fun runOrThrow(command: GitCommand, args: List<String>, env: Map<String, String> = emptyMap()): List<String> {
        val out = run(command, args, env)
        if (!out.success) throw GitException("git ${command.name()} ${args.joinToString(" ")} failed: ${out.stderr.joinToString("\n")}")
        return out.stdout
    }

    /** Raw stdout bytes of [command] (e.g. `git show <rev>:<path>`), or `null` when git fails. */
    fun bytes(command: GitCommand, args: List<String>): ByteArray? {
        val handler = GitBinaryHandler(root, executable, command)
        handler.setSilent(true)
        handler.addParameters(args)
        return try {
            handler.run()
        } catch (_: VcsException) {
            null
        }
    }

    /**
     * Runs a git command that Git4Idea has no [GitCommand] for (e.g. `write-tree`), with the same executable.
     * Only local executables are supported; a git inside WSL is rejected with a [GitException].
     */
    fun runPlumbing(args: List<String>, env: Map<String, String> = emptyMap()): GitOutput {
        val exe = executable
        if (exe !is GitExecutable.Local) {
            throw GitException("git ${args.firstOrNull()} needs a local git executable; configured: ${exe.exePath}")
        }
        val commandLine = GeneralCommandLine(listOf(exe.exePath) + args)
            .withWorkingDirectory(root)
            .withEnvironment(env)
            .withCharset(Charsets.UTF_8)
        val out = ExecUtil.execAndGetOutput(commandLine)
        return GitOutput(out.exitCode, out.stdoutLines, out.stderrLines)
    }

    /** A local path in the form the git executable expects (differs for WSL). */
    fun toGitPath(path: Path): String = executable.convertFilePath(path)

    /** Absolute path of a file inside the git directory (`git rev-parse --git-path <name>`). */
    fun gitPath(name: String): Path {
        val out = runOrThrow(GitCommand.REV_PARSE, listOf("--git-path", name)).single().trim()
        val path = executable.convertFilePathBack(out, root)
        return if (path.isAbsolute) path else root.resolve(path).normalize()
    }

    /**
     * Runs [block] with `GIT_INDEX_FILE` pointing to a temporary copy of the index to which all current
     * files (untracked ones included, ignored ones excluded) were added with `git add -A`.
     * The real index, working tree, branches and stash are never touched.
     *
     * In a sparse checkout `--sparse` is added: without it git refuses (non-zero exit) to add untracked
     * files outside the sparse-checkout patterns. Tracked files outside the patterns keep their
     * skip-worktree bit, so they are not seen as deleted. Needs git 2.34 or later.
     */
    fun <T> withWorktreeIndex(block: (env: Map<String, String>) -> T): T {
        val realIndex = gitPath("index")
        val dir = Files.createTempDirectory("review-tour-index")
        val tempIndex = dir.resolve("index")
        try {
            if (Files.exists(realIndex)) Files.copy(realIndex, tempIndex)
            val env = mapOf("GIT_INDEX_FILE" to toGitPath(tempIndex))
            val addArgs = if (isSparseCheckout()) listOf("-A", "--sparse") else listOf("-A")
            runOrThrow(GitCommand.ADD, addArgs, env)
            return block(env)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    /** `core.sparseCheckout` is true (unset or invalid counts as false). */
    fun isSparseCheckout(): Boolean {
        val out = run(GitCommand.CONFIG, listOf("--bool", "core.sparseCheckout"))
        return out.success && out.stdout.firstOrNull()?.trim() == "true"
    }
}
