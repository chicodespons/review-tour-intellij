package dev.dedycker.reviewtour.editor

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffManager
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.diff.util.Side
import com.intellij.openapi.application.EDT
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Pair
import dev.dedycker.reviewtour.ReviewTourBundle.message
import dev.dedycker.reviewtour.ReviewTourService
import dev.dedycker.reviewtour.core.ReviewItem
import dev.dedycker.reviewtour.git.GitDiffService
import dev.dedycker.reviewtour.git.Revision
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * IntelliJ's own diff window for the current item, scoped to the review scope and scrolled to the step
 * (technical analysis §7 "Side-by-side"). For the working tree the right side is the real file, so it
 * stays editable.
 */
object SideBySideDiff {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.EDT)

    fun show(project: Project) {
        val service = ReviewTourService.getInstance(project)
        val session = service.session ?: return
        val loaded = service.loaded ?: return
        val (path, oldPath, line) = when (val item = session.current) {
            is ReviewItem.StepItem -> Triple(item.step.file, session.hunksOf(item.step).firstOrNull()?.oldFile ?: item.step.file, session.currentRange(item.step).start)
            is ReviewItem.UncoveredItem -> Triple(item.hunk.file, item.hunk.oldFile, item.hunk.displayRange.start)
            null -> return
        }
        scope.launch {
            val (beforeText, afterFile) = withContext(Dispatchers.IO) {
                val git = service.git() ?: return@withContext null to null
                GitDiffService(git).content(loaded.revisions.before, oldPath).orEmpty() to
                    TourNavigator.getInstance(project).afterFile(loaded.revisions.after, path)
            }
            val factory = DiffContentFactory.getInstance()
            val fileType = FileTypeManager.getInstance().getFileTypeByFileName(path.substringAfterLast('/'))
            val before = factory.create(project, beforeText?.replace("\r\n", "\n").orEmpty(), fileType)
            val after = if (afterFile != null) factory.create(project, afterFile) else factory.create(project, "", fileType)
            val request = SimpleDiffRequest(
                path.substringAfterLast('/'),
                before, after,
                message("diff.before", loaded.tour.scope.base.take(7)),
                message("diff.after", label(loaded.revisions.after)),
            )
            request.putUserData(DiffUserDataKeys.SCROLL_TO_LINE, Pair.create(Side.RIGHT, (line - 1).coerceAtLeast(0)))
            DiffManager.getInstance().showDiff(project, request)
        }
    }

    private fun label(after: Revision): String = when (after) {
        is Revision.Commit -> after.sha.take(7)
        Revision.Index -> message("scope.side.index")
        Revision.WorkTree -> message("scope.side.worktree")
    }
}
