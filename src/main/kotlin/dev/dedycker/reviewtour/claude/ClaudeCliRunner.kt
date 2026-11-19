package dev.dedycker.reviewtour.claude

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.KillableProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.openapi.util.Key
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path

/** Outcome of one headless run. */
data class ClaudeRunResult(
    val exitCode: Int,
    val result: ClaudeEvent.Result?,
    /** From the init event or the result. */
    val sessionId: String?,
    val stderr: String,
    val cancelled: Boolean = false,
) {
    /** Non-zero exit, `is_error`, permission denials or no result at all (technical analysis §9 failure paths). */
    val failed: Boolean
        get() = cancelled || exitCode != 0 || result == null || result.isError || result.permissionDenials.isNotEmpty()

    fun errorMessage(): String = when {
        cancelled -> "Cancelled"
        result?.permissionDenials?.isNotEmpty() == true -> "Claude was not allowed to use: ${result.permissionDenials.distinct().joinToString()}"
        result?.isError == true -> result.result ?: "Claude reported an error (${result.subtype})"
        else -> stderr.lineSequence().lastOrNull { it.isNotBlank() } ?: "claude exited with code $exitCode"
    }
}

/**
 * Runs the `claude` CLI headless (technical analysis §4.2): the prompt goes in on stdin, stream-json
 * comes out line by line. Cancelling the coroutine stops Claude softly (SIGINT, or Ctrl+C on Windows) so
 * it ends the turn cleanly, and kills it if it is still running after [killAfterMillis].
 */
class ClaudeCliRunner(
    private val executable: Path,
    private val workDir: Path,
    private val killAfterMillis: Long = 5_000,
) {

    suspend fun run(args: List<String>, prompt: String, onEvent: (ClaudeEvent) -> Unit = {}): ClaudeRunResult {
        val commandLine = GeneralCommandLine(listOf(executable.toString()) + args)
            .withWorkingDirectory(workDir)
            .withCharset(Charsets.UTF_8)
            .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
        val handler = withContext(Dispatchers.IO) { KillableProcessHandler(commandLine) }
        handler.setShouldKillProcessSoftly(true)

        val done = CompletableDeferred<Int>()
        val stdoutBuffer = StringBuilder()
        val stderr = StringBuilder()
        val fullStdout = StringBuilder()
        var sessionId: String? = null
        var result: ClaudeEvent.Result? = null

        fun handleLine(line: String) {
            if (line.isBlank()) return
            fullStdout.append(line).append('\n')
            val event = StreamJsonParser.parseLine(line) ?: return
            when (event) {
                is ClaudeEvent.Init -> sessionId = event.sessionId ?: sessionId
                is ClaudeEvent.Result -> {
                    result = event
                    sessionId = event.sessionId ?: sessionId
                }
                is ClaudeEvent.Progress -> Unit
            }
            onEvent(event)
        }

        handler.addProcessListener(object : ProcessListener {
            override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
                when (outputType) {
                    ProcessOutputTypes.STDOUT -> synchronized(stdoutBuffer) {
                        stdoutBuffer.append(event.text)
                        var newline = stdoutBuffer.indexOf("\n")
                        while (newline >= 0) {
                            handleLine(stdoutBuffer.substring(0, newline))
                            stdoutBuffer.delete(0, newline + 1)
                            newline = stdoutBuffer.indexOf("\n")
                        }
                    }
                    ProcessOutputTypes.STDERR -> synchronized(stderr) { stderr.append(event.text) }
                }
            }

            override fun processTerminated(event: ProcessEvent) {
                synchronized(stdoutBuffer) {
                    if (stdoutBuffer.isNotBlank()) handleLine(stdoutBuffer.toString())
                    stdoutBuffer.setLength(0)
                }
                done.complete(event.exitCode)
            }
        })
        handler.startNotify()

        withContext(Dispatchers.IO) {
            handler.processInput.use { it.write(prompt.toByteArray(Charsets.UTF_8)) }
        }

        return try {
            val exit = done.await()
            // `--output-format json` prints one object instead of stream lines
            val finalResult = result ?: StreamJsonParser.parseResult(fullStdout.toString())
            ClaudeRunResult(exit, finalResult, finalResult?.sessionId ?: sessionId, stderr.toString())
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Soft stop first (may block on Windows while Ctrl+C is delivered), hard kill as a fallback.
            val stopper = CoroutineScope(Dispatchers.IO)
            stopper.launch { handler.destroyProcess() }
            stopper.launch {
                delay(killAfterMillis)
                if (!handler.isProcessTerminated) handler.killProcess()
            }
            throw e
        }
    }

    companion object {
        private val GIT_READ_COMMANDS = listOf("git diff *", "git log *", "git show *", "git status *", "git rev-parse *", "git ls-files *")
        private val GIT_READ_COMMANDS_FOR_TOURS = listOf("git diff *", "git log *", "git show *", "git rev-parse *", "git merge-base *", "git ls-files *")

        /** `claude -p "/review-tour <scope>"`: only the skill's allowed tools; nothing may prompt. */
        val GENERATE_ARGS = listOf("-p", "--output-format", "stream-json", "--verbose", "--permission-prompts", "none")

        /** Ask Claude: read-only fork of the generation session. */
        fun askArgs(sessionId: String?): List<String> =
            listOf("-p", "--output-format", "json", "--allowedTools", "Read,Grep,Glob", "--permission-mode", "dontAsk") +
                resume(sessionId, fork = true)

        /** Send remarks: edits allowed, plus git read commands and the configured build/test commands. */
        fun remarksArgs(sessionId: String?, buildCommands: List<String>): List<String> {
            val tools = listOf("Read", "Grep", "Glob", "Edit", "Write", "MultiEdit") +
                GIT_READ_COMMANDS.map { "Bash($it)" } + buildCommands.map { "Bash($it)" }
            return listOf("-p", "--output-format", "stream-json", "--verbose", "--permission-mode", "acceptEdits",
                "--permission-prompts", "none", "--allowedTools", tools.joinToString(",")) + resume(sessionId, fork = true)
        }

        /** Follow-up in an existing session (e.g. the fix tour right after the fixes, or fixing an invalid tour). */
        fun continueArgs(sessionId: String, allowedTools: List<String>): List<String> =
            listOf("-p", "--output-format", "stream-json", "--verbose", "--permission-prompts", "none",
                "--allowedTools", allowedTools.joinToString(",")) + resume(sessionId, fork = false)

        /** The skill's tools, for follow-ups that write a tour file. */
        val TOUR_TOOLS = listOf("Read", "Grep", "Glob") + GIT_READ_COMMANDS_FOR_TOURS.map { "Bash($it)" } +
            listOf("Bash(date *)", "Write(.claude/review-tours/**)", "Edit(.claude/review-tours/**)")

        private fun resume(sessionId: String?, fork: Boolean): List<String> =
            if (sessionId.isNullOrBlank()) emptyList() else listOf("--resume", sessionId) + if (fork) listOf("--fork-session") else emptyList()
    }
}
