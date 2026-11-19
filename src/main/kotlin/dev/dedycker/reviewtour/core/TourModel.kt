package dev.dedycker.reviewtour.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ---------------------------------------------------------------------------------------------
// Tour file (written by Claude) — technical analysis §3
// ---------------------------------------------------------------------------------------------

/** One review tour: `.claude/review-tours/<id>.json`. */
@Serializable
data class Tour(
    val schemaVersion: Int,
    val id: String,
    val title: String,
    /** ISO-8601 UTC timestamp, e.g. `2026-11-18T14:02:11Z`. */
    val createdAt: String,
    val generator: Generator? = null,
    val repository: Repository,
    val scope: Scope,
    val flows: List<Flow>,
) {
    /** All steps of all flows, in tour order. */
    val steps: List<Step> get() = flows.flatMap { it.steps }

    fun step(id: String): Step? = flows.firstNotNullOfOrNull { flow -> flow.steps.firstOrNull { it.id == id } }
}

@Serializable
data class Generator(
    val agent: String,
    val version: String? = null,
    val sessionId: String? = null,
)

@Serializable
data class Repository(
    val root: String,
    val branch: String? = null,
)

/** The two code states being compared. `base`/`head` are resolved SHAs or [WORKTREE]/[INDEX]. */
@Serializable
data class Scope(
    val type: ScopeType,
    val base: String,
    val head: String,
    val baseBranch: String? = null,
    val includeUncommitted: Boolean? = null,
    val parentTourId: String? = null,
) {
    companion object {
        const val WORKTREE = "WORKTREE"
        const val INDEX = "INDEX"
    }
}

@Serializable
enum class ScopeType {
    @SerialName("uncommitted") UNCOMMITTED,
    @SerialName("staged") STAGED,
    @SerialName("commit") COMMIT,
    @SerialName("range") RANGE,
    @SerialName("branch") BRANCH,
    @SerialName("snapshot") SNAPSHOT,
}

@Serializable
data class Flow(
    val id: String,
    val title: String,
    val entry: String? = null,
    val steps: List<Step>,
)

@Serializable
data class Step(
    val id: String,
    val kind: StepKind,
    val title: String,
    /** Repository-relative path with `/` separators, in the after version. */
    val file: String,
    /** Lines in the after version of [file]. */
    val range: LineRange,
    /** Exact text of one line inside [range], used to re-locate the step when lines shift. */
    val anchor: String,
    /** Context steps only. */
    val explanation: String? = null,
    /** Change steps only. */
    val what: String? = null,
    val why: String? = null,
    val before: String? = null,
)

@Serializable
enum class StepKind {
    @SerialName("change") CHANGE,
    @SerialName("context") CONTEXT,
}

/** 1-based, inclusive line range. */
@Serializable
data class LineRange(val start: Int, val end: Int) {
    val length: Int get() = end - start + 1

    operator fun contains(line: Int): Boolean = line in start..end

    fun overlaps(otherStart: Int, otherEnd: Int): Boolean = start <= otherEnd && otherStart <= end

    fun shift(delta: Int): LineRange = LineRange(start + delta, end + delta)

    override fun toString(): String = "$start-$end"
}

// ---------------------------------------------------------------------------------------------
// Review state file (written by the plugin only) — technical analysis §8
// ---------------------------------------------------------------------------------------------

/** Review progress: `.claude/review-tours/<id>.state.json`. */
@Serializable
data class ReviewState(
    val schemaVersion: Int = 1,
    val tourId: String,
    val currentStepId: String? = null,
    val view: ReviewView = ReviewView.INLINE,
    val generationSessionId: String? = null,
    val steps: Map<String, StepState> = emptyMap(),
    val uncovered: List<UncoveredChange> = emptyList(),
    val remarksSentAt: String? = null,
    val fixTourId: String? = null,
)

@Serializable
enum class ReviewView {
    @SerialName("inline") INLINE,
    @SerialName("side_by_side") SIDE_BY_SIDE,
}

@Serializable
data class StepState(
    val status: StepStatus = StepStatus.NOT_REVIEWED,
    /** `sha256:<hex>` of the after-text of [currentRange], see [StepAnchor.hash]. */
    val rangeHash: String? = null,
    val currentRange: LineRange? = null,
    /** 0-based position of the anchor line inside [currentRange] when [rangeHash] was taken; see [StepAnchor.anchorOffset]. */
    val anchorOffset: Int? = null,
    val editedByUser: Boolean = false,
    val reverted: Boolean = false,
    val stale: Boolean = false,
    val remarks: List<Remark> = emptyList(),
    val questions: List<Question> = emptyList(),
)

@Serializable
enum class StepStatus {
    @SerialName("not_reviewed") NOT_REVIEWED,
    @SerialName("reviewed") REVIEWED,
}

@Serializable
data class Remark(
    val id: String,
    val type: RemarkType,
    val text: String,
    val createdAt: String,
    val sent: Boolean = false,
)

@Serializable
enum class RemarkType {
    @SerialName("comment") COMMENT,
    @SerialName("change_request") CHANGE_REQUEST,
}

@Serializable
data class Question(
    val question: String,
    val answer: String? = null,
    val sessionId: String? = null,
)

@Serializable
data class UncoveredChange(
    val file: String,
    val start: Int,
    val end: Int,
    val reviewed: Boolean = false,
)
