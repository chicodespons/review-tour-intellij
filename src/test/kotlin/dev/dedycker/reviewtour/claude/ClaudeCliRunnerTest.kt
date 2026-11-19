package dev.dedycker.reviewtour.claude

import com.intellij.openapi.util.SystemInfo
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path

/** Runs [ClaudeCliRunner] against a fake `claude` script; no real Claude calls (technical analysis §10). */
class ClaudeCliRunnerTest : BasePlatformTestCase() {

    private lateinit var dir: Path

    override fun runInDispatchThread(): Boolean = false

    override fun setUp() {
        super.setUp()
        dir = Files.createTempDirectory("fake-claude").toRealPath()
    }

    override fun tearDown() {
        try {
            dir.toFile().deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

    /** A fake claude that records args and stdin, prints [events] and exits with [exitCode]. */
    private fun fakeClaude(events: List<String>, exitCode: Int = 0, sleepSeconds: Int = 0): Path {
        Files.write(dir.resolve("events.jsonl"), events)
        return if (SystemInfo.isWindows) {
            dir.resolve("claude.cmd").also {
                Files.writeString(it, buildString {
                    append("@echo off\r\n")
                    append("echo %*> \"%~dp0args.txt\"\r\n")
                    append("more > \"%~dp0stdin.txt\"\r\n")
                    if (sleepSeconds > 0) append("ping -n ${sleepSeconds + 1} 127.0.0.1 > nul\r\n")
                    append("type \"%~dp0events.jsonl\"\r\n")
                    append("exit /b $exitCode\r\n")
                })
            }
        } else {
            dir.resolve("claude").also {
                Files.writeString(it, buildString {
                    append("#!/bin/sh\n")
                    append("d=\$(dirname \"\$0\")\n")
                    append("echo \"\$@\" > \"\$d/args.txt\"\n")
                    append("cat > \"\$d/stdin.txt\"\n")
                    if (sleepSeconds > 0) append("sleep $sleepSeconds\n")
                    append("cat \"\$d/events.jsonl\"\n")
                    append("exit $exitCode\n")
                })
                it.toFile().setExecutable(true)
            }
        }
    }

    private val init = """{"type":"system","subtype":"init","session_id":"sess-1"}"""
    private val tool = """{"type":"assistant","message":{"content":[{"type":"tool_use","name":"Read","input":{}}]}}"""
    private val success = """{"type":"result","subtype":"success","is_error":false,"result":".review-tours/t.json (3 steps)","session_id":"sess-1"}"""

    fun testStreamsEventsPassesPromptOnStdinAndArgs() = runBlocking {
        val exe = fakeClaude(listOf(init, tool, success))
        val events = mutableListOf<ClaudeEvent>()

        val result = ClaudeCliRunner(exe, dir).run(ClaudeCliRunner.GENERATE_ARGS, "/review-tour staged") { synchronized(events) { events += it } }

        assertFalse(result.errorMessage(), result.failed)
        assertEquals("sess-1", result.sessionId)
        assertEquals(".review-tours/t.json (3 steps)", result.result?.result)
        assertEquals(listOf(ClaudeEvent.Init("sess-1"), ClaudeEvent.Progress("Read"), result.result), events)
        assertEquals("/review-tour staged", Files.readString(dir.resolve("stdin.txt")).trim())
        // cmd.exe's `echo %*` keeps the quoting of arguments with spaces; the real claude.exe gets plain argv.
        assertEquals(ClaudeCliRunner.GENERATE_ARGS.joinToString(" "), Files.readString(dir.resolve("args.txt")).trim().replace("\"", ""))
    }

    fun testSingleJsonOutput() = runBlocking {
        val exe = fakeClaude(listOf("""{"type":"result","subtype":"success","is_error":false,"result":"Because.","session_id":"s2"}"""))
        val result = ClaudeCliRunner(exe, dir).run(ClaudeCliRunner.askArgs(null), "why?")
        assertEquals("Because.", result.result?.result)
        assertEquals("s2", result.sessionId)
    }

    fun testExtraArgsGoFirstAndFinishedRunsAreReported() = runBlocking {
        val exe = fakeClaude(listOf(success))
        val finished = mutableListOf<ClaudeRunResult>()
        ClaudeCliRunner(exe, dir, extraArgs = listOf("--bare", "--model", "sonnet")) { finished += it }.run(listOf("-p"), "x")
        assertEquals("--bare --model sonnet -p", Files.readString(dir.resolve("args.txt")).trim())
        assertEquals(listOf("sess-1"), finished.map { it.sessionId })
    }

    fun testFailuresAreReported() = runBlocking {
        val denied = """{"type":"result","subtype":"success","is_error":false,"result":"x","session_id":"s","permission_denials":[{"tool_name":"Bash"}]}"""
        val result = ClaudeCliRunner(fakeClaude(listOf(denied)), dir).run(emptyList(), "p")
        assertTrue(result.failed)
        assertEquals("Claude was not allowed to use: Bash", result.errorMessage())

        val crashed = ClaudeCliRunner(fakeClaude(listOf(init), exitCode = 3), dir).run(emptyList(), "p")
        assertTrue(crashed.failed)
        assertEquals(3, crashed.exitCode)
        assertEquals("sess-1", crashed.sessionId)
    }

    fun testCancelStopsTheRun() = runBlocking {
        val exe = fakeClaude(listOf(success), sleepSeconds = 30)
        val started = System.currentTimeMillis()
        val run = async { ClaudeCliRunner(exe, dir, killAfterMillis = 500).run(emptyList(), "p") }
        delay(1_000)
        run.cancel()
        try {
            withTimeout(10_000) { run.await() }
            fail("expected cancellation")
        } catch (_: CancellationException) {
            // expected
        }
        assertTrue(System.currentTimeMillis() - started < 10_000)
    }
}
