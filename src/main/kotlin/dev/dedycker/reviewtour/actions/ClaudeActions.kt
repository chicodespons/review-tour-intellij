package dev.dedycker.reviewtour.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import dev.dedycker.reviewtour.ReviewTourService
import dev.dedycker.reviewtour.claude.ClaudeService
import dev.dedycker.reviewtour.core.ReviewItem
import dev.dedycker.reviewtour.core.ReviewSession
import dev.dedycker.reviewtour.editor.EditTracker
import dev.dedycker.reviewtour.ui.ReviewTourPanel

/** Opens the tool window on the Start screen to pick a scope and generate a tour. */
class GenerateTourAction : AnAction(), DumbAware {
    override fun getActionUpdateThread() = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabled = e.project != null && e.project?.let { ClaudeService.getInstance(it).running } == null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val service = ReviewTourService.getInstance(project)
        if (service.session != null) service.closeReview()
        ReviewTourPanel.activate(project, focus = true)
    }
}

/** Ctrl+Alt+Q: ask Claude about the current step. */
class AskClaudeAction : ReviewAction() {
    override fun isEnabled(session: ReviewSession) = session.current is ReviewItem.StepItem

    override fun perform(project: Project, session: ReviewSession) {
        val step = (session.current as? ReviewItem.StepItem)?.step ?: return
        ReviewTourPanel.activate(project, focus = true)
        ReviewTourService.getInstance(project).openQuestionEditor(step.id)
    }
}

/** Sends all unsent remarks to Claude in one batch (FR-14). */
class SendRemarksAction : ReviewAction() {
    override fun isEnabled(session: ReviewSession) = session.unsentRemarks().isNotEmpty()

    override fun perform(project: Project, session: ReviewSession) =
        ClaudeService.getInstance(project).sendRemarks(EditTracker.getInstance(project).ownEditsDiff())
}
