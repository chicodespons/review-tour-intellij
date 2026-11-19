package dev.dedycker.reviewtour.core

/**
 * *Commit…* on the summary (functional analysis §7, FR-19): when it is offered, when it is enabled, and the
 * suggested commit message. The message is built from the tour Claude wrote (title + what changed), so no
 * extra Claude run is needed. Pure.
 */
object CommitRules {

    enum class Availability { HIDDEN, NOT_ALL_REVIEWED, ENABLED }

    /** Scopes whose changes are not committed yet: Commit is always offered for them. */
    private val UNCOMMITTED_SCOPES = setOf(ScopeType.UNCOMMITTED, ScopeType.STAGED, ScopeType.SNAPSHOT)

    /**
     * Code changed during the review: own edits, reverts or Claude's fixes. For commit, range and branch
     * scopes only these changes can be committed, so Commit is offered only when there are some.
     */
    fun changedDuringReview(state: ReviewState, hasOwnEdits: Boolean): Boolean =
        hasOwnEdits || state.remarksSentAt != null || state.steps.values.any { it.reverted }

    fun availability(scope: ScopeType, summary: ReviewSummary, changedDuringReview: Boolean): Availability = when {
        scope !in UNCOMMITTED_SCOPES && !changedDuringReview -> Availability.HIDDEN
        !summary.allReviewed -> Availability.NOT_ALL_REVIEWED
        else -> Availability.ENABLED
    }

    /** True when the commit is the tour's own change (not only what changed during the review). */
    fun commitsTheTour(scope: ScopeType): Boolean = scope in UNCOMMITTED_SCOPES

    /**
     * The suggested message, in English (FR-23):
     * - tour of uncommitted code: the tour title, then what each change step changed (reverted steps left out);
     * - commit, range and branch tours: what changed during the review (change requests, own edits).
     */
    fun message(tour: Tour, state: ReviewState, ownEditFiles: Collection<String>): String {
        val (subject, bullets) = if (commitsTheTour(tour.scope.type)) {
            tour.title to tour.steps
                .filter { it.kind == StepKind.CHANGE && state.steps[it.id]?.reverted != true }
                .mapNotNull { it.what?.trim()?.takeIf(String::isNotEmpty) }
        } else {
            val requests = tour.steps.flatMap { step -> state.steps[step.id]?.remarks.orEmpty() }
                .filter { it.type == RemarkType.CHANGE_REQUEST }
                .map { it.text.trim() }
            val reverted = tour.steps.filter { state.steps[it.id]?.reverted == true }.map { "Revert: ${it.title}" }
            "Apply review changes: ${tour.title}" to (requests + reverted + ownEditFiles.sorted().map { "Update $it" })
        }
        return buildString {
            append(subject.trim().lineSequence().first())
            val distinct = bullets.map { it.replace(Regex("\\s+"), " ") }.distinct()
            if (distinct.isNotEmpty()) {
                append("\n\n")
                distinct.forEach { append(wrap("- $it", WIDTH, "  ")).append('\n') }
            }
        }.trimEnd()
    }

    private const val WIDTH = 72

    /** Word-wraps [text] at [width]; continuation lines start with [indent]. */
    internal fun wrap(text: String, width: Int, indent: String): String {
        val lines = mutableListOf<String>()
        var line = StringBuilder()
        for (word in text.split(' ')) {
            if (line.isNotEmpty() && line.length + 1 + word.length > width) {
                lines += line.toString()
                line = StringBuilder(indent)
            }
            if (line.isNotEmpty() && !line.endsWith(" ")) line.append(' ')
            line.append(word)
        }
        lines += line.toString()
        return lines.joinToString("\n")
    }
}
