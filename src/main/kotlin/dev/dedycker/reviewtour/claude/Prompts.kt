package dev.dedycker.reviewtour.claude

import dev.dedycker.reviewtour.core.Hunk
import dev.dedycker.reviewtour.core.LineRange
import dev.dedycker.reviewtour.core.Remark
import dev.dedycker.reviewtour.core.RemarkType
import dev.dedycker.reviewtour.core.Step
import dev.dedycker.reviewtour.core.StepKind

/** Arguments and prompts for the headless Claude Code runs (technical analysis §4.2). Pure. */
object Prompts {

    /** Resolved scope as passed to `/review-tour [scope]`. */
    sealed interface ScopeArgument {
        data object Uncommitted : ScopeArgument
        data object Staged : ScopeArgument
        data class Commit(val sha: String) : ScopeArgument
        data class Range(val firstSha: String, val lastSha: String) : ScopeArgument
        data class Branch(val baseBranch: String, val includeUncommitted: Boolean) : ScopeArgument
        data class Snapshot(val sha: String, val parentTourId: String) : ScopeArgument
    }

    fun reviewTourCommand(scope: ScopeArgument): String = when (scope) {
        ScopeArgument.Uncommitted -> "/review-tour"
        ScopeArgument.Staged -> "/review-tour staged"
        is ScopeArgument.Commit -> "/review-tour commit ${scope.sha}"
        is ScopeArgument.Range -> "/review-tour range ${scope.firstSha}..${scope.lastSha}"
        is ScopeArgument.Branch -> "/review-tour branch ${scope.baseBranch}" + if (scope.includeUncommitted) " --include-uncommitted" else ""
        is ScopeArgument.Snapshot -> "/review-tour snapshot ${scope.sha} ${scope.parentTourId}"
    }

    /** Unified-diff-like text of [hunks], built from before/after lines (1-based numbering as in git). */
    fun diffText(file: String, hunks: List<Hunk>, before: List<String>, after: List<String>): String = buildString {
        append("--- a/").append(hunks.firstOrNull()?.oldFile ?: file).append('\n')
        append("+++ b/").append(file).append('\n')
        for (h in hunks) {
            append("@@ -${h.oldStart},${h.oldCount} +${h.newStart},${h.newCount} @@\n")
            before.drop(h.oldStart - 1).take(h.oldCount).forEach { append('-').append(it).append('\n') }
            after.drop(h.newStart - 1).take(h.newCount).forEach { append('+').append(it).append('\n') }
        }
    }

    /** Prompt for *Ask Claude* on one step: question first, then the step context. */
    fun askPrompt(step: Step, range: LineRange, diff: String?, question: String): String = buildString {
        append("A reviewer is walking through the review tour you made and has a question about one step.\n")
        append("Answer in English, briefly and concretely. Do not change any files.\n\n")
        append("Question: ").append(question.trim()).append("\n\n")
        append("Step: ").append(step.title).append(" (").append(step.kind.name.lowercase()).append(")\n")
        append("File: ").append(step.file).append(" lines ").append(range.start).append('-').append(range.end).append('\n')
        append("Anchor: ").append(step.anchor).append('\n')
        if (step.kind == StepKind.CHANGE) {
            step.what?.let { append("What: ").append(it).append('\n') }
            step.why?.let { append("Why: ").append(it).append('\n') }
            step.before?.let { append("Before: ").append(it).append('\n') }
        } else {
            step.explanation?.let { append("Explanation: ").append(it).append('\n') }
        }
        if (!diff.isNullOrBlank()) append("\nDiff of this step:\n```diff\n").append(diff.trimEnd()).append("\n```\n")
    }

    /** One remark with the step it belongs to, for [remarksPrompt]. */
    data class RemarkContext(val stepNumber: Int, val step: Step, val range: LineRange, val remark: Remark)

    /** Prompt for *Send remarks to Claude* (technical analysis §4.2 "Remarks prompt"). */
    fun remarksPrompt(remarks: List<RemarkContext>, ownEditsDiff: String?): String = buildString {
        append("A reviewer went through the review tour of your change and has these remarks:\n\n")
        for (r in remarks) {
            val type = if (r.remark.type == RemarkType.CHANGE_REQUEST) "change request" else "comment"
            append("- Step ").append(r.stepNumber).append(" · ").append(r.step.title).append(" · ")
                .append(r.step.file).append(':').append(r.range.start).append('-').append(r.range.end)
                .append(" · ").append(type).append(": ").append(r.remark.text.trim().replace("\n", "\n  ")).append('\n')
        }
        if (!ownEditsDiff.isNullOrBlank()) {
            append("\nThe reviewer also edited the code during the review:\n```diff\n").append(ownEditsDiff.trimEnd()).append("\n```\n")
        }
        append("\nApply the change requests, answer the comments in the final message, do not touch unrelated code. ")
        append("Decide yourself whether running tests or a build is useful for these changes; if you run them, report the result.\n")
    }

    /** Sent back once when a generated tour fails validation (technical analysis §11 "Regenerate"). */
    fun fixTourPrompt(tourFile: String, errors: List<String>): String = buildString {
        append("The review tour you wrote to ").append(tourFile).append(" does not pass validation:\n\n")
        errors.forEach { append("- ").append(it).append('\n') }
        append("\nFix the tour file so it matches the code and the schema in .claude/review-tours/schema.json. ")
        append("Only edit the tour file; never edit code. Reply with one line: the tour path and the step count.\n")
    }

    /** Extracts the tour path from Claude's one-line reply, e.g. `.claude/review-tours/2026-…-x.json (9 steps)`. */
    fun tourPathFromReply(reply: String?): String? =
        reply?.let { Regex("""(\.claude/review-tours/[^\s`'"()]+\.json)""").find(it)?.groupValues?.get(1) }
}
