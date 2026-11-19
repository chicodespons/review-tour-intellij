package dev.dedycker.reviewtour.core

import java.time.Instant

/** A semantic error in a decoded tour, with the JSON path of the offending field. */
data class ValidationError(val path: String, val message: String) {
    override fun toString(): String = "$path: $message"
}

/** Supplies the after-version lines of a repository-relative file; `null` when the file does not exist. */
fun interface AfterContentProvider {
    fun lines(file: String): List<String>?
}

/**
 * Checks the rules the JSON schema can't express (technical analysis §3): files exist in the after
 * version, ranges lie inside the file, the anchor occurs in the range, ids are unique, change steps
 * have `what` and `why`, context steps have `explanation`. Also checks scope consistency (§3 scope types).
 */
class TourValidator(private val afterContent: AfterContentProvider) {

    /**
     * @param checkContent also check files, ranges and anchors against the after content. Off when resuming
     *   a review, where a file may legitimately have disappeared since the tour was made.
     */
    fun validate(tour: Tour, checkContent: Boolean = true): List<ValidationError> {
        val errors = mutableListOf<ValidationError>()
        val err = { path: String, message: String -> errors += ValidationError(path, message) }

        if (tour.schemaVersion != SUPPORTED_SCHEMA_VERSION) {
            err("$.schemaVersion", "unsupported schema version ${tour.schemaVersion}, expected $SUPPORTED_SCHEMA_VERSION")
        }
        if (tour.id.isBlank()) err("$.id", "must not be blank")
        if (tour.title.isBlank()) err("$.title", "must not be blank")
        if (runCatching { Instant.parse(tour.createdAt) }.isFailure) {
            err("$.createdAt", "must be an ISO-8601 UTC timestamp, e.g. 2026-11-18T14:02:11Z")
        }
        validateScope(tour.scope, err)

        if (tour.flows.isEmpty()) err("$.flows", "must contain at least one flow")

        val flowIds = mutableSetOf<String>()
        val stepIds = mutableSetOf<String>()
        val contentCache = HashMap<String, List<String>?>()
        tour.flows.forEachIndexed { fi, flow ->
            val fp = "$.flows[$fi]"
            when {
                flow.id.isBlank() -> err("$fp.id", "must not be blank")
                !flowIds.add(flow.id) -> err("$fp.id", "duplicate flow id '${flow.id}'")
            }
            if (flow.title.isBlank()) err("$fp.title", "must not be blank")
            if (flow.steps.isEmpty()) err("$fp.steps", "must contain at least one step")
            flow.steps.forEachIndexed { si, step ->
                validateStep(step, "$fp.steps[$si]", stepIds, contentCache.takeIf { checkContent }, err)
            }
        }
        return errors
    }

    private fun validateScope(scope: Scope, err: (String, String) -> Unit) {
        if (scope.base.isBlank()) err("$.scope.base", "must not be blank")
        if (scope.head.isBlank()) err("$.scope.head", "must not be blank")
        val expectedHead = when (scope.type) {
            ScopeType.UNCOMMITTED, ScopeType.SNAPSHOT -> Scope.WORKTREE
            ScopeType.STAGED -> Scope.INDEX
            else -> null
        }
        if (expectedHead != null && scope.head != expectedHead) {
            err("$.scope.head", "must be $expectedHead for scope type ${scope.type.serialName()}")
        }
        if (scope.type in setOf(ScopeType.COMMIT, ScopeType.RANGE) && scope.head in setOf(Scope.WORKTREE, Scope.INDEX)) {
            err("$.scope.head", "must be a commit SHA for scope type ${scope.type.serialName()}")
        }
        if (scope.type == ScopeType.BRANCH && scope.baseBranch.isNullOrBlank()) {
            err("$.scope.baseBranch", "required for scope type branch")
        }
        if (scope.type == ScopeType.SNAPSHOT && scope.parentTourId.isNullOrBlank()) {
            err("$.scope.parentTourId", "required for scope type snapshot")
        }
    }

    private fun validateStep(
        step: Step,
        p: String,
        stepIds: MutableSet<String>,
        contentCache: MutableMap<String, List<String>?>?,
        err: (String, String) -> Unit,
    ) {
        when {
            step.id.isBlank() -> err("$p.id", "must not be blank")
            !stepIds.add(step.id) -> err("$p.id", "duplicate step id '${step.id}'")
        }
        if (step.title.isBlank()) err("$p.title", "must not be blank")

        when (step.kind) {
            StepKind.CHANGE -> {
                if (step.what.isNullOrBlank()) err("$p.what", "required for change steps")
                if (step.why.isNullOrBlank()) err("$p.why", "required for change steps")
            }
            StepKind.CONTEXT -> {
                if (step.explanation.isNullOrBlank()) err("$p.explanation", "required for context steps")
            }
        }

        if (step.anchor.isBlank()) err("$p.anchor", "must not be blank")

        var rangeOk = true
        if (step.range.start < 1) {
            err("$p.range.start", "must be >= 1")
            rangeOk = false
        }
        if (step.range.end < step.range.start) {
            err("$p.range.end", "must be >= range.start")
            rangeOk = false
        }

        if (!RepoPaths.isRepoRelative(step.file)) {
            err("$p.file", "must be a repository-relative path with '/' separators: '${step.file}'")
            return
        }
        if (contentCache == null) return
        val lines = contentCache.getOrPut(step.file) { afterContent.lines(step.file) }
        if (lines == null) {
            err("$p.file", "file not found in the after version: '${step.file}'")
            return
        }
        if (!rangeOk) return
        if (step.range.end > lines.size) {
            err("$p.range", "range ${step.range} is outside the file (${lines.size} lines)")
            return
        }
        if (step.anchor.isNotBlank()) {
            val inRange = lines.subList(step.range.start - 1, step.range.end)
            if (inRange.none { StepAnchor.lineMatches(it, step.anchor) }) {
                err("$p.anchor", "anchor does not occur in range ${step.range} of '${step.file}'")
            }
        }
    }

    companion object {
        const val SUPPORTED_SCHEMA_VERSION = 1
    }
}

internal fun ScopeType.serialName(): String = name.lowercase()
