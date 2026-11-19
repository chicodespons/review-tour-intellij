package dev.dedycker.reviewtour.claude

import dev.dedycker.reviewtour.claude.Prompts.ScopeArgument
import dev.dedycker.reviewtour.core.Hunk
import dev.dedycker.reviewtour.core.LineRange
import dev.dedycker.reviewtour.core.Remark
import dev.dedycker.reviewtour.core.RemarkType
import dev.dedycker.reviewtour.core.TestTours
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PromptsTest {

    @Test
    fun `review-tour commands for every scope`() {
        assertEquals("/review-tour", Prompts.reviewTourCommand(ScopeArgument.Uncommitted))
        assertEquals("/review-tour staged", Prompts.reviewTourCommand(ScopeArgument.Staged))
        assertEquals("/review-tour commit abc", Prompts.reviewTourCommand(ScopeArgument.Commit("abc")))
        assertEquals("/review-tour range a..b", Prompts.reviewTourCommand(ScopeArgument.Range("a", "b")))
        assertEquals("/review-tour branch main", Prompts.reviewTourCommand(ScopeArgument.Branch("main", false)))
        assertEquals("/review-tour branch main --include-uncommitted", Prompts.reviewTourCommand(ScopeArgument.Branch("main", true)))
        assertEquals("/review-tour snapshot sha t1", Prompts.reviewTourCommand(ScopeArgument.Snapshot("sha", "t1")))
    }

    @Test
    fun `diff text from hunks and content`() {
        val before = listOf("a", "b", "c", "d")
        val after = listOf("a", "B", "c", "d", "e")
        val text = Prompts.diffText("F.kt", listOf(Hunk("F.kt", 2, 1, 2, 1), Hunk("F.kt", 4, 0, 5, 1)), before, after)
        assertEquals("--- a/F.kt\n+++ b/F.kt\n@@ -2,1 +2,1 @@\n-b\n+B\n@@ -4,0 +5,1 @@\n+e\n", text)
    }

    @Test
    fun `ask prompt carries question and step context`() {
        val step = TestTours.pizzaTour().step("s3")!!
        val prompt = Prompts.askPrompt(step, LineRange(42, 50), "@@ -1 +1 @@\n-a\n+b", "why a new class here?")
        assertTrue(prompt.contains("Question: why a new class here?"))
        assertTrue(prompt.contains("File: src/main/kotlin/order/OrderService.kt lines 42-50"))
        assertTrue(prompt.contains("Why: Invalid orders reached pricing"))
        assertTrue(prompt.contains("```diff\n@@ -1 +1 @@"))
    }

    @Test
    fun `remarks prompt lists remarks and ends with the instruction`() {
        val tour = TestTours.pizzaTour()
        val prompt = Prompts.remarksPrompt(
            listOf(
                Prompts.RemarkContext(3, tour.step("s3")!!, LineRange(42, 50), Remark("r1", RemarkType.CHANGE_REQUEST, "take the max from config", "t")),
                Prompts.RemarkContext(1, tour.step("s1")!!, LineRange(18, 27), Remark("r2", RemarkType.COMMENT, "is this\ntransactional?", "t")),
            ),
            ownEditsDiff = null,
        )
        assertTrue(prompt.contains("- Step 3 · Validate the order · src/main/kotlin/order/OrderService.kt:42-50 · change request: take the max from config"))
        assertTrue(prompt.contains("comment: is this\n  transactional?"))
        assertTrue(prompt.trimEnd().endsWith("if you run them, report the result."))
    }

    @Test
    fun `tour path from the one-line reply`() {
        assertEquals(".review-tours/2026-11-18T1402-pizza-order.json",
            Prompts.tourPathFromReply("`.review-tours/2026-11-18T1402-pizza-order.json` (9 steps)"))
        assertNull(Prompts.tourPathFromReply("Done."))
        assertNull(Prompts.tourPathFromReply(null))
    }

    @Test
    fun `run arguments`() {
        assertEquals(
            listOf("-p", "--output-format", "json", "--allowedTools", "Read,Grep,Glob", "--permission-mode", "dontAsk", "--resume", "s1", "--fork-session"),
            ClaudeCliRunner.askArgs("s1"),
        )
        val remarks = ClaudeCliRunner.remarksArgs(null, listOf("./gradlew *"))
        assertTrue(remarks.containsAll(listOf("--permission-mode", "acceptEdits")))
        val tools = remarks[remarks.indexOf("--allowedTools") + 1].split(",")
        assertTrue(tools.containsAll(listOf("Bash(./gradlew *)", "PowerShell(./gradlew *)")))
        assertTrue("--resume" !in remarks)
    }
}
