package dev.dedycker.reviewtour.editor

import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.ScrollType
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import dev.dedycker.reviewtour.ReviewTourListener
import dev.dedycker.reviewtour.ReviewTourService
import dev.dedycker.reviewtour.core.TextLines
import dev.dedycker.reviewtour.git.GitDiffService
import dev.dedycker.reviewtour.git.Revision
import dev.dedycker.reviewtour.settings.ReviewTourSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Opens the file of the current review item, scrolls its lines into view and decorates it (technical
 * analysis §7 "Open and scroll"). Follows the session: whenever the current item changes, the editor
 * follows. For scopes whose after version is not the working copy, the file opens read-only as
 * `Name @ abc1234`.
 */
@Service(Service.Level.PROJECT)
class TourNavigator(private val project: Project, private val cs: CoroutineScope) {

    private val service get() = ReviewTourService.getInstance(project)
    private var lastShown: Pair<String, Int>? = null
    private var job: Job? = null

    /** Per open tour: diff service (caches commit content) and read-only after files. */
    private var tourId: String? = null
    private var diffs: GitDiffService? = null
    private val revisionFiles = ConcurrentHashMap<String, VirtualFile>()

    internal fun onStateChanged() {
        val session = service.session
        val loaded = service.loaded
        if (session == null || loaded == null) {
            lastShown = null
            resetCaches(null)
            TourEditorDecorator.getInstance(project).clear()
            return
        }
        if (tourId != loaded.tour.id) resetCaches(loaded.tour.id)
        val key = loaded.tour.id to session.currentIndex
        val moved = key != lastShown
        lastShown = key
        show(navigate = moved, focusEditor = false)
    }

    /** Opens the current item's file at its lines and decorates it. */
    fun showCurrent(focusEditor: Boolean) = show(navigate = true, focusEditor = focusEditor)

    private fun show(navigate: Boolean, focusEditor: Boolean) {
        val session = service.session ?: return
        val loaded = service.loaded ?: return
        val showGhosts = ReviewTourSettings.getInstance().state.showGhostLines
        job?.cancel()
        job = cs.launch(Dispatchers.EDT) {
            val decoration = withContext(Dispatchers.IO) {
                DecorationPlanner.plan(session, { path -> beforeLines(loaded.revisions.before, path) }, showGhosts)
            }
            if (decoration == null) {
                TourEditorDecorator.getInstance(project).clear()
                return@launch
            }
            val file = withContext(Dispatchers.IO) { afterFile(loaded.revisions.after, decoration.file) }
            if (file == null) {
                TourEditorDecorator.getInstance(project).clear()
                return@launch
            }
            val editor = if (navigate) open(file, decoration.markerLine, focusEditor) else visibleEditor(file)
            if (editor != null) TourEditorDecorator.getInstance(project).decorate(editor, decoration)
        }
    }

    private fun open(file: VirtualFile, line: Int, focus: Boolean): Editor? {
        val descriptor = OpenFileDescriptor(project, file, (line - 1).coerceAtLeast(0), 0)
        val editor = FileEditorManager.getInstance(project).openTextEditor(descriptor, focus) ?: return null
        editor.scrollingModel.scrollToCaret(ScrollType.CENTER)
        return editor
    }

    private fun visibleEditor(file: VirtualFile): Editor? =
        FileEditorManager.getInstance(project).selectedTextEditor?.takeIf { it.virtualFile == file }

    private fun diffs(): GitDiffService? = diffs ?: service.git()?.let { GitDiffService(it) }?.also { diffs = it }

    private fun beforeLines(before: Revision, path: String): List<String>? = diffs()?.content(before, path)?.let(TextLines::split)

    /** The after version of [path]: the real file for the working tree, else a read-only copy. Blocking. */
    fun afterFile(after: Revision, path: String): VirtualFile? {
        val root = service.gitRoot ?: return null
        if (after == Revision.WorkTree) {
            return LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root.resolve(path))
        }
        val label = when (after) {
            is Revision.Commit -> after.sha.take(7)
            Revision.Index -> "index"
            Revision.WorkTree -> error("unreachable")
        }
        revisionFiles["$label:$path"]?.let { return it }
        val text = diffs()?.content(after, path) ?: return null
        val name = path.substringAfterLast('/')
        val file = LightVirtualFile("$name @ $label", FileTypeManager.getInstance().getFileTypeByFileName(name), text.replace("\r\n", "\n"))
        file.isWritable = false
        revisionFiles["$label:$path"] = file
        return file
    }

    private fun resetCaches(id: String?) {
        tourId = id
        diffs = null
        revisionFiles.clear()
    }

    companion object {
        fun getInstance(project: Project): TourNavigator = project.service()
    }
}

/** Registered in plugin.xml so the navigator follows the review without being created up front. */
class TourNavigatorListener(private val project: Project) : ReviewTourListener {
    override fun stateChanged() = TourNavigator.getInstance(project).onStateChanged()
}
