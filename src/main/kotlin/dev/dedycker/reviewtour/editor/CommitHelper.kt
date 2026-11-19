package dev.dedycker.reviewtour.editor

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.VcsDataKeys
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.ChangeListManager
import com.intellij.openapi.vcs.changes.VcsDirtyScopeManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.ToolWindowManager
import dev.dedycker.reviewtour.ReviewTourBundle.message
import dev.dedycker.reviewtour.ReviewTourService
import dev.dedycker.reviewtour.core.CommitRules
import dev.dedycker.reviewtour.storage.TourFileWatcher
import java.awt.datatransfer.StringSelection
import java.nio.file.Path

/**
 * *Commit…* (functional analysis FR-19, technical analysis §5 CommitHelper): opens IntelliJ's commit with the
 * reviewed files included and the suggested message filled in. No push, no PR. The commit UI is partly
 * internal API, so the helper stays small: the message goes into the changelist comment (which the commit
 * UI shows) and onto the clipboard, and without the commit action it just opens the Commit tool window.
 */
object CommitHelper {

    /** The commit for the open review, or `null` when Commit is not offered or not enabled. */
    data class Plan(val message: String, val paths: Set<String>?)

    fun availability(project: Project): CommitRules.Availability {
        val service = ReviewTourService.getInstance(project)
        val session = service.session ?: return CommitRules.Availability.HIDDEN
        val changed = CommitRules.changedDuringReview(session.state, EditTracker.getInstance(project).hasOwnEdits())
        return CommitRules.availability(session.tour.scope.type, session.summary(), changed)
    }

    fun plan(project: Project): Plan? {
        if (availability(project) != CommitRules.Availability.ENABLED) return null
        val service = ReviewTourService.getInstance(project)
        val session = service.session ?: return null
        val loaded = service.loaded ?: return null
        val ownFiles = EditTracker.getInstance(project).ownEdits().map { it.file }.toSet()
        val message = CommitRules.message(session.tour, session.state, ownFiles)
        val paths: Set<String>? = when {
            CommitRules.commitsTheTour(session.tour.scope.type) ->
                loaded.diff.files.flatMap { listOfNotNull(it.path, it.oldPath) }.toSet() + ownFiles
            // Claude's fixes may touch any file: let the commit UI show all local changes.
            session.state.remarksSentAt != null -> null
            else -> ownFiles
        }
        return Plan(message, paths)
    }

    /** Opens the commit for the open review (EDT). */
    fun commit(project: Project) {
        val plan = plan(project) ?: return
        val root = ReviewTourService.getInstance(project).gitRoot ?: return
        FileDocumentManager.getInstance().saveAllDocuments()
        VcsDirtyScopeManager.getInstance(project).markEverythingDirty()
        val changes = ChangeListManager.getInstance(project)
        changes.invokeAfterUpdate(true) { open(project, root, plan) }
    }

    private fun open(project: Project, root: Path, plan: Plan) {
        if (project.isDisposed) return
        val clm = ChangeListManager.getInstance(project)
        val wanted = plan.paths?.map { root.resolve(it).normalize() }?.toSet()
        fun selected(path: String?) = path != null && (wanted == null || Path.of(path).normalize() in wanted)

        val changes: List<Change> = clm.allChanges.filter { change ->
            selected(change.afterRevision?.file?.path) || selected(change.beforeRevision?.file?.path)
        }
        val unversioned: List<VirtualFile> = clm.unversionedFilesPaths.filter { selected(it.path) }.mapNotNull { it.virtualFile }
        val files = (changes.mapNotNull { it.virtualFile } + unversioned).distinct()

        clm.editComment(clm.defaultChangeList.name, plan.message)
        CopyPasteManager.getInstance().setContents(StringSelection(plan.message))

        val action = ActionManager.getInstance().getAction(COMMIT_FILES_ACTION)
        if (action != null && (changes.isNotEmpty() || unversioned.isNotEmpty())) {
            val context = SimpleDataContext.builder()
                .add(CommonDataKeys.PROJECT, project)
                .add(VcsDataKeys.CHANGES, changes.toTypedArray())
                .add(CommonDataKeys.VIRTUAL_FILE_ARRAY, files.toTypedArray())
                .build()
            val event = AnActionEvent.createEvent(context, action.templatePresentation.clone(), ActionPlaces.UNKNOWN, ActionUiKind.NONE, null)
            ActionUtil.performAction(action, event)
        } else {
            ToolWindowManager.getInstance(project).getToolWindow(COMMIT_TOOL_WINDOW)?.activate(null)
        }
        NotificationGroupManager.getInstance().getNotificationGroup(TourFileWatcher.NOTIFICATION_GROUP)
            .createNotification(message("commit.copied.title"), message("commit.copied", changes.size + unversioned.size), NotificationType.INFORMATION)
            .notify(project)
    }

    private const val COMMIT_FILES_ACTION = "CheckinFiles"
    private const val COMMIT_TOOL_WINDOW = "Commit"
}
