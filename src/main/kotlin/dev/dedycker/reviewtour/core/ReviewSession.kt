package dev.dedycker.reviewtour.core

/** One stop in the review: a tour step, or a hunk no step covers ("Not covered by the tour"). */
sealed interface ReviewItem {
    data class StepItem(val step: Step, val flow: Flow, val number: Int) : ReviewItem
    data class UncoveredItem(val hunk: Hunk, val number: Int) : ReviewItem
}

/** Counts for the summary screen (functional analysis §7, FR-18). */
data class ReviewSummary(
    val reviewedSteps: Int,
    val totalSteps: Int,
    val remarks: Int,
    val editsByYou: Int,
    val uncovered: Int,
    val uncoveredReviewed: Int,
    val staleSteps: Int,
    val stepsWithoutChange: Int,
) {
    val allReviewed: Boolean get() = reviewedSteps == totalSteps && uncoveredReviewed == uncovered
}

/**
 * The review of one tour: current position, per-step state, remarks and coverage. Pure state + logic;
 * the IDE service wraps it, persists [state] and publishes changes (technical analysis §5).
 *
 * Navigation runs over [items]: all steps in flow order, then the uncovered hunks. Moving past the last
 * item opens the summary ([isAtSummary]).
 */
class ReviewSession(
    val tour: Tour,
    initialState: ReviewState,
    val coverage: CoverageResult? = null,
    /** Steps whose file does not exist in the after version. */
    val missingFiles: Set<String> = emptySet(),
) {
    var state: ReviewState = syncUncovered(initialState)
        private set

    val items: List<ReviewItem> = buildList {
        var n = 0
        tour.flows.forEach { flow -> flow.steps.forEach { add(ReviewItem.StepItem(it, flow, ++n)) } }
        coverage?.uncovered?.forEachIndexed { i, hunk -> add(ReviewItem.UncoveredItem(hunk, i + 1)) }
    }

    val stepCount: Int get() = tour.steps.size

    /** Index into [items]; `items.size` means the summary. */
    var currentIndex: Int = items.indexOfFirst { it is ReviewItem.StepItem && it.step.id == initialState.currentStepId }
        .takeIf { it >= 0 } ?: 0
        private set

    val current: ReviewItem? get() = items.getOrNull(currentIndex)
    val isAtSummary: Boolean get() = currentIndex >= items.size

    private val listeners = mutableListOf<() -> Unit>()

    /** Called after every change of position or state. */
    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    // ---- navigation ------------------------------------------------------------------------------

    /**
     * Moves on. Context steps have no *Mark as reviewed* action (functional analysis §6), so leaving one
     * with Next counts it as reviewed.
     */
    fun next() {
        val item = current
        if (item is ReviewItem.StepItem && item.step.kind == StepKind.CONTEXT) {
            updateStep(item.step.id) { it.copy(status = StepStatus.REVIEWED) }
        }
        moveTo(nextNavigable(currentIndex, +1) ?: items.size)
    }

    fun previous() {
        val from = if (isAtSummary) items.size else currentIndex
        nextNavigable(from, -1)?.let(::moveTo)
    }

    fun goTo(index: Int) = moveTo(index.coerceIn(0, items.size))

    fun goToStep(stepId: String) {
        items.indexOfFirst { it is ReviewItem.StepItem && it.step.id == stepId }.takeIf { it >= 0 }?.let(::moveTo)
    }

    fun showSummary() = moveTo(items.size)

    /** Next index in [direction] that isn't a step with a missing file (those are skipped, FA §9). */
    private fun nextNavigable(from: Int, direction: Int): Int? {
        var i = from + direction
        while (i in items.indices) {
            val item = items[i]
            if (!(item is ReviewItem.StepItem && item.step.file in missingFiles)) return i
            i += direction
        }
        return null
    }

    private fun moveTo(index: Int) {
        currentIndex = index
        val id = (current as? ReviewItem.StepItem)?.step?.id
        if (id != null) state = state.copy(currentStepId = id)
        changed()
    }

    // ---- step state ------------------------------------------------------------------------------

    fun stepState(stepId: String): StepState = state.steps[stepId] ?: StepState()

    fun isReviewed(item: ReviewItem): Boolean = when (item) {
        is ReviewItem.StepItem -> stepState(item.step.id).status == StepStatus.REVIEWED
        is ReviewItem.UncoveredItem -> uncoveredState(item.hunk)?.reviewed == true
    }

    /** Mark as reviewed ✓ (FR-10): toggles; marking jumps to the next item, un-marking stays. */
    fun toggleReviewed(item: ReviewItem? = current) {
        when (item) {
            is ReviewItem.StepItem -> {
                val reviewed = stepState(item.step.id).status == StepStatus.REVIEWED
                updateStep(item.step.id) { it.copy(status = if (reviewed) StepStatus.NOT_REVIEWED else StepStatus.REVIEWED) }
                if (!reviewed && item == current) next() else changed()
            }
            is ReviewItem.UncoveredItem -> {
                val reviewed = uncoveredState(item.hunk)?.reviewed == true
                state = state.copy(uncovered = state.uncovered.map { if (it.matches(item.hunk)) it.copy(reviewed = !reviewed) else it })
                if (!reviewed && item == current) next() else changed()
            }
            null -> Unit
        }
    }

    fun addRemark(stepId: String, type: RemarkType, text: String, createdAt: String): Remark {
        val existing = state.steps.values.flatMap { it.remarks }.mapNotNull { it.id.removePrefix("r").toIntOrNull() }
        val remark = Remark("r${(existing.maxOrNull() ?: 0) + 1}", type, text.trim(), createdAt)
        updateStep(stepId) { it.copy(remarks = it.remarks + remark) }
        changed()
        return remark
    }

    fun removeRemark(stepId: String, remarkId: String) {
        updateStep(stepId) { s -> s.copy(remarks = s.remarks.filterNot { it.id == remarkId }) }
        changed()
    }

    /** Adds a question (answer pending); returns its index for [answerQuestion]. */
    fun addQuestion(stepId: String, question: Question): Int {
        val index = stepState(stepId).questions.size
        updateStep(stepId) { it.copy(questions = it.questions + question) }
        changed()
        return index
    }

    fun answerQuestion(stepId: String, index: Int, answer: String, sessionId: String?) {
        updateStep(stepId) { s ->
            s.copy(questions = s.questions.mapIndexed { i, q -> if (i == index) q.copy(answer = answer, sessionId = sessionId) else q })
        }
        changed()
    }

    /** Applies a re-anchoring result (technical analysis §6.3) to the stored state of [stepId]. */
    fun updateAnchor(stepId: String, range: LineRange, hash: String?, anchorOffset: Int?, stale: Boolean) {
        updateStep(stepId) { it.copy(currentRange = range, rangeHash = hash ?: it.rangeHash, anchorOffset = anchorOffset ?: it.anchorOffset, stale = stale) }
        changed()
    }

    fun markEditedByUser(stepId: String) {
        if (stepState(stepId).editedByUser) return
        updateStep(stepId) { it.copy(editedByUser = true) }
        changed()
    }

    /** FR-16: the step's change was rolled back (or the rollback undone). */
    fun setReverted(stepId: String, reverted: Boolean) {
        if (stepState(stepId).reverted == reverted) return
        updateStep(stepId) { it.copy(reverted = reverted) }
        changed()
    }

    /** Range to show for a step: the re-anchored one if known, else the tour's. */
    fun currentRange(step: Step): LineRange = stepState(step.id).currentRange ?: step.range

    fun hunksOf(step: Step): List<Hunk> = coverage?.hunksByStep?.get(step.id).orEmpty()

    fun hasNoChange(step: Step): Boolean = coverage != null && step.kind == StepKind.CHANGE && step.id in coverage.stepsWithoutChange

    fun isFileMissing(step: Step): Boolean = step.file in missingFiles

    fun remarks(): List<Pair<Step, Remark>> = tour.steps.flatMap { step -> stepState(step.id).remarks.map { step to it } }

    fun unsentRemarks(): List<Pair<Step, Remark>> = remarks().filterNot { it.second.sent }

    fun markRemarksSent(sentAt: String, fixTourId: String?) {
        state = state.copy(
            remarksSentAt = sentAt,
            fixTourId = fixTourId,
            steps = state.steps.mapValues { (_, s) -> s.copy(remarks = s.remarks.map { it.copy(sent = true) }) },
        )
        changed()
    }

    fun summary(): ReviewSummary {
        val stepStates = tour.steps.map { stepState(it.id) }
        return ReviewSummary(
            reviewedSteps = stepStates.count { it.status == StepStatus.REVIEWED },
            totalSteps = stepCount,
            remarks = stepStates.sumOf { it.remarks.size },
            editsByYou = stepStates.count { it.editedByUser },
            uncovered = state.uncovered.size,
            uncoveredReviewed = state.uncovered.count { it.reviewed },
            staleSteps = stepStates.count { it.stale && !it.editedByUser },
            stepsWithoutChange = coverage?.stepsWithoutChange?.size ?: 0,
        )
    }

    // ---- internals -------------------------------------------------------------------------------

    private fun updateStep(stepId: String, f: (StepState) -> StepState) {
        state = state.copy(steps = state.steps + (stepId to f(stepState(stepId))))
    }

    private fun uncoveredState(hunk: Hunk): UncoveredChange? = state.uncovered.firstOrNull { it.matches(hunk) }

    private fun UncoveredChange.matches(hunk: Hunk): Boolean =
        file == hunk.file && start == hunk.displayRange.start && end == hunk.displayRange.end

    /** Keeps `state.uncovered` in line with the current coverage, preserving reviewed flags. */
    private fun syncUncovered(state: ReviewState): ReviewState {
        val uncovered = coverage?.uncovered ?: return state
        return state.copy(
            uncovered = uncovered.map { hunk ->
                val range = hunk.displayRange
                val previous = state.uncovered.firstOrNull { it.file == hunk.file && it.start == range.start && it.end == range.end }
                UncoveredChange(hunk.file, range.start, range.end, previous?.reviewed ?: false)
            },
        )
    }

    private fun changed() = listeners.forEach { it() }
}
