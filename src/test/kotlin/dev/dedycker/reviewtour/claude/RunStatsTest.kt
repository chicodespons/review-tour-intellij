package dev.dedycker.reviewtour.claude

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class RunStatsTest {

    private fun result(cost: Double?, vararg models: String) =
        ClaudeEvent.Result("success", false, "ok", "s", emptyList(), cost, models.toList())

    @Test
    fun `sums cost and collects models over several runs`() {
        val collector = RunStats.Collector()
        collector.add(result(0.50, "claude-opus-5-5"))
        collector.add(result(0.25, "claude-opus-5-5", "claude-haiku-5-5"))
        collector.add(null)
        val stats = collector.stats(92_000)
        assertEquals(3, collector.runs)
        assertEquals(0.75, stats.costUsd!!, 1e-9)
        assertEquals(listOf("claude-opus-5-5", "claude-haiku-5-5"), stats.models)
    }

    @Test
    fun `no cost when no run reported one`() {
        val collector = RunStats.Collector()
        collector.add(result(null))
        assertNull(collector.stats(1).costUsd)
    }

    @Test
    fun formatting() {
        assertEquals("0s", RunStats.formatDuration(400))
        assertEquals("45s", RunStats.formatDuration(45_000))
        assertEquals("1m 32s", RunStats.formatDuration(91_600))
        assertEquals("12m 5s", RunStats.formatDuration(725_000))
        assertEquals("$0.84", RunStats.formatCost(0.8412))
        assertEquals("$0.005", RunStats.formatCost(0.004914))
        assertEquals("$12.30", RunStats.formatCost(12.3))
        assertEquals("$0.00", RunStats.formatCost(0.0))
        assertEquals("opus-5-5", RunStats.shortModel("claude-opus-5-5"))
    }
}
