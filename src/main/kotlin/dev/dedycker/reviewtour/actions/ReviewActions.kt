package dev.dedycker.reviewtour.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import dev.dedycker.reviewtour.ReviewTourService
import dev.dedycker.reviewtour.core.ReviewItem
import dev.dedycker.reviewtour.core.ReviewSession
import dev.dedycker.reviewtour.core.StepKind
import dev.dedycker.reviewtour.core.CommitRules
import dev.dedycker.reviewtour.editor.CommitHelper
import dev.dedycker.reviewtour.editor.RevertService
import dev.dedycker.reviewtour.ui.ReviewTourPanel

/** Base for actions that work on the open review; disabled (and invisible in menus) without one. */
abstract class ReviewAction : AnAction(), DumbAware {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
        val session = e.project?.let { ReviewTourService.getInstance(it).session }
        e.presentation.isEnabled = session != null && isEnabled(session)
    }

    final override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val session = ReviewTourService.getInstance(project).session ?: return
        perform(project, session)
    }

    protected open fun isEnabled(session: ReviewSession): Boolean = true

    protected abstract fun perform(project: Project, session: ReviewSession)
}

/** Alt+↓ (functional analysis §6). */
class NextStepAction : ReviewAction() {
    override fun isEnabled(session: ReviewSession) = !session.isAtSummary
    override fun perform(project: Project, session: ReviewSession) = session.next()
}

/** Alt+↑ */
class PrevStepAction : ReviewAction() {
    override fun isEnabled(session: ReviewSession) = session.currentIndex > 0
    override fun perform(project: Project, session: ReviewSession) = session.previous()
}

/** Ctrl+Alt+Enter: mark as reviewed and move on; toggles. Not for context steps. */
class MarkReviewedAction : ReviewAction() {
    override fun isEnabled(session: ReviewSession) = when (val item = session.current) {
        is ReviewItem.StepItem -> item.step.kind == StepKind.CHANGE
        is ReviewItem.UncoveredItem -> true
        null -> false
    }

    override fun perform(project: Project, session: ReviewSession) = session.toggleReviewed()
}

/** Ctrl+Alt+M: open the remark editor under the current step. */
class AddRemarkAction : ReviewAction() {
    override fun isEnabled(session: ReviewSession) = session.current is ReviewItem.StepItem

    override fun perform(project: Project, session: ReviewSession) {
        val step = (session.current as? ReviewItem.StepItem)?.step ?: return
        ReviewTourPanel.activate(project, focus = true)
        ReviewTourService.getInstance(project).openRemarkEditor(step.id)
    }
}

/** FR-16: roll back the current step's change, after a confirmation (no default shortcut). */
class RevertStepAction : ReviewAction() {
    override fun isEnabled(session: ReviewSession): Boolean = false

    override fun update(e: AnActionEvent) {
        val project = e.project
        val session = project?.let { ReviewTourService.getInstance(it).session }
        val step = (session?.current as? ReviewItem.StepItem)?.step
        e.presentation.isEnabled = step != null && RevertService.getInstance(project).disabledReason(session, step) == null
    }

    override fun perform(project: Project, session: ReviewSession) {
        val step = (session.current as? ReviewItem.StepItem)?.step ?: return
        RevertService.getInstance(project).revert(step.id)
    }
}

/** FR-19: open IntelliJ's commit with the reviewed files and the suggested message (no push, no PR). */
class CommitReviewedAction : ReviewAction() {
    override fun update(e: AnActionEvent) {
        val project = e.project
        val available = project?.let { CommitHelper.availability(it) } ?: CommitRules.Availability.HIDDEN
        e.presentation.isVisible = available != CommitRules.Availability.HIDDEN
        e.presentation.isEnabled = available == CommitRules.Availability.ENABLED
    }

    override fun perform(project: Project, session: ReviewSession) = CommitHelper.commit(project)
}

/** Ctrl+Alt+D: IntelliJ's side-by-side diff for the current item. */
class ShowSideBySideAction : ReviewAction() {
    override fun isEnabled(session: ReviewSession) = session.current != null
    override fun perform(project: Project, session: ReviewSession) = dev.dedycker.reviewtour.editor.SideBySideDiff.show(project)
}
