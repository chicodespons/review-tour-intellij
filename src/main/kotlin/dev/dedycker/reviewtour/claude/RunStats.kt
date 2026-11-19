package dev.dedycker.reviewtour.claude

import java.util.Locale

/**
 * Time and cost of one plugin operation, which can be several Claude runs (e.g. *Send remarks*: the fixes,
 * then the tour of the fixes). Shown after the operation so the reviewer sees what a tour costs.
 */
data class RunStats(
    val millis: Long,
    /** Sum of Claude Code's estimates at list prices, or `null` when no run reported one. */
    val costUsd: Double?,
    val models: List<String>,
) {
    class Collector {
        private var cost: Double? = null
        private val models = LinkedHashSet<String>()

        /** Number of finished runs. */
        @get:Synchronized
        var runs = 0
            private set

        @Synchronized
        fun add(result: ClaudeEvent.Result?) {
            runs++
            if (result == null) return
            result.costUsd?.let { cost = (cost ?: 0.0) + it }
            models += result.models
        }

        @Synchronized
        fun stats(millis: Long) = RunStats(millis, cost, models.toList())
    }

    companion object {
        /** `45s`, `1m 32s`, `12m 5s`. */
        fun formatDuration(millis: Long): String {
            val seconds = (millis + 500) / 1000
            return if (seconds < 60) "${seconds}s" else "${seconds / 60}m ${seconds % 60}s"
        }

        /** `$0.84`, `$0.004` (small amounts keep a significant digit), `$12.30`. */
        fun formatCost(usd: Double): String =
            if (usd > 0 && usd < 0.01) String.format(Locale.ROOT, "$%.3f", usd) else String.format(Locale.ROOT, "$%.2f", usd)

        /** `claude-opus-5-5` → `opus-5-5`, for a compact label. */
        fun shortModel(model: String): String = model.removePrefix("claude-")
    }
}
