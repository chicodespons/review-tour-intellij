package dev.dedycker.reviewtour.editor

import com.intellij.openapi.application.EDT
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.command.undo.BasicUndoableAction
import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.LocalFileSystem
import dev.dedycker.reviewtour.ReviewTourBundle.message
import dev.dedycker.reviewtour.ReviewTourService
import dev.dedycker.reviewtour.core.ReviewItem
import dev.dedycker.reviewtour.core.ReviewSession
import dev.dedycker.reviewtour.core.ScopeType
import dev.dedycker.reviewtour.core.Step
import dev.dedycker.reviewtour.core.StepKind
import dev.dedycker.reviewtour.core.StepRevert
import dev.dedycker.reviewtour.core.TextLines
import dev.dedycker.reviewtour.git.GitDiffService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * *Revert this change* (functional analysis FR-16, technical analysis §5 RevertService): after a confirmation,
 * replaces the step's after-lines with its before-lines in the document, as one undoable command. Only for
 * changes in the working tree that are not committed: the *uncommitted* scope and Claude's fixes
 * (snapshot tours). The edit tracker treats the revert and its undo/redo as foreign changes.
 */
@Service(Service.Level.PROJECT)
class RevertService(private val project: Project, private val cs: CoroutineScope) {

    private val service get() = ReviewTourService.getInstance(project)

    /** Why [step] can't be reverted, or `null` when it can. */
    fun disabledReason(session: ReviewSession, step: Step): String? = when {
        session.tour.scope.type !in REVERTIBLE -> message("revert.disabled.scope")
        step.kind != StepKind.CHANGE -> message("revert.disabled.context")
        session.stepState(step.id).reverted -> message("revert.disabled.done")
        session.isFileMissing(step) -> message("step.warning.fileMissing")
        else -> null
    }

    fun revert(stepId: String) {
        val session = service.session ?: return
        val loaded = service.loaded ?: return
        val item = session.items.filterIsInstance<ReviewItem.StepItem>().firstOrNull { it.step.id == stepId } ?: return
        val step = item.step
        if (disabledReason(session, step) != null) return
        cs.launch(Dispatchers.EDT) {
            val root = service.gitRoot ?: return@launch
            val oldPath = loaded.diff.files.firstOrNull { it.path == step.file }?.oldPath ?: step.file
            val (file, before) = withContext(Dispatchers.IO) {
                val git = service.git()
                LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root.resolve(step.file)) to
                    git?.let { GitDiffService(it).content(loaded.revisions.before, oldPath) }
            }
            if (file == null) return@launch
            if (before == null) {
                Messages.showInfoMessage(project, message("revert.newFile", step.file), message("revert.title"))
                return@launch
            }
            val document = FileDocumentManager.getInstance().getDocument(file) ?: return@launch
            val range = session.currentRange(step)
            val current = document.immutableCharSequence.toString()
            val hunks = StepRevert.hunks(step, range, TextLines.split(before), TextLines.split(current))
            val reverted = StepRevert.revertedText(step, range, before, current)
            if (hunks.isEmpty() || reverted == null) {
                Messages.showInfoMessage(project, message("revert.nothing"), message("revert.title"))
                return@launch
            }
            val confirmed = Messages.showOkCancelDialog(
                project,
                message("revert.confirm", item.number, step.title, hunks.size, step.file),
                message("revert.title"),
                message("revert.ok"),
                Messages.getCancelButton(),
                Messages.getWarningIcon(),
            ) == Messages.OK
            if (!confirmed || service.session !== session || document.immutableCharSequence.toString() != current) return@launch
            apply(document, reverted, session.tour.id, step.id, message("revert.command", item.number))
        }
    }

    private fun apply(document: Document, text: String, tourId: String, stepId: String, name: String) {
        val tracker = EditTracker.getInstance(project)
        val undo = UndoManager.getInstance(project)
        WriteCommandAction.writeCommandAction(project).withName(name).run<RuntimeException> {
            // Undo plays the group backwards and redo forwards: the marker next to the change in that
            // direction tells the tracker that the document change that follows is not an own edit.
            undo.undoableActionPerformed(object : BasicUndoableAction(document) {
                override fun undo() = Unit
                override fun redo() {
                    tracker.expectForeignChange(document)
                    setReverted(tourId, stepId, true)
                    refreshAfter(document)
                }
            })
            tracker.untracked { replaceChanged(document, text) }
            setReverted(tourId, stepId, true)
            undo.undoableActionPerformed(object : BasicUndoableAction(document) {
                override fun undo() {
                    tracker.expectForeignChange(document)
                    setReverted(tourId, stepId, false)
                    refreshAfter(document)
                }

                override fun redo() = Unit
            })
        }
        refreshAfter(document)
    }

    private fun setReverted(tourId: String, stepId: String, reverted: Boolean) {
        service.session?.takeIf { it.tour.id == tourId }?.setReverted(stepId, reverted)
    }

    /**
     * After the command (launched, so it runs once the change is done): saves the file and reloads the
     * review, so coverage and ghost lines follow the code.
     */
    private fun refreshAfter(document: Document) {
        cs.launch(Dispatchers.EDT) {
            FileDocumentManager.getInstance().saveDocument(document)
            service.reload()
        }
    }

    companion object {
        /** Scopes whose after version is uncommitted code in the working tree. */
        val REVERTIBLE = setOf(ScopeType.UNCOMMITTED, ScopeType.SNAPSHOT)

        fun getInstance(project: Project): RevertService = project.service()

        /** Replaces only the part of the document that differs, so markers and the caret elsewhere stay. */
        internal fun replaceChanged(document: Document, text: String) {
            val old = document.immutableCharSequence
            var prefix = 0
            val max = minOf(old.length, text.length)
            while (prefix < max && old[prefix] == text[prefix]) prefix++
            var suffix = 0
            while (suffix < max - prefix && old[old.length - 1 - suffix] == text[text.length - 1 - suffix]) suffix++
            document.replaceString(prefix, old.length - suffix, text.substring(prefix, text.length - suffix))
        }
    }
}
