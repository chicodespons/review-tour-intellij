package dev.dedycker.reviewtour.editor

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileDocumentManagerListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import dev.dedycker.reviewtour.ReviewTourListener
import dev.dedycker.reviewtour.ReviewTourService
import dev.dedycker.reviewtour.core.AnchorStatus
import dev.dedycker.reviewtour.core.IgnorePatterns
import dev.dedycker.reviewtour.core.OwnEdit
import dev.dedycker.reviewtour.core.OwnEditTracker
import dev.dedycker.reviewtour.core.StepAnchor
import dev.dedycker.reviewtour.core.TextLines
import dev.dedycker.reviewtour.git.Revision
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.nio.file.Files

/**
 * Notices the reviewer's own edits during a review (technical analysis §5 EditTracker, §6.3):
 * - a change inside a step marks it *edited by you* (a reverted step stays reverted);
 * - 300 ms after typing stops, the steps of the edited files are re-anchored;
 * - [ownEdits] / [ownEditsDiff] for the summary and the remarks prompt.
 *
 * Ignores documents reloaded from disk (Claude's fixes, git, other tools) and the plugin's own edits
 * ([untracked], e.g. *Revert this change*). Own edits are kept in memory for the open IDE session; after a
 * restart only the step flags remain.
 */
@Service(Service.Level.PROJECT)
class EditTracker(private val project: Project, private val cs: CoroutineScope) : Disposable {

    private val service get() = ReviewTourService.getInstance(project)

    private var tourId: String? = null
    private var tracker: OwnEditTracker? = null
    private val reloading = HashSet<Document>()
    private var suppressed = 0
    private var pending: Pending? = null
    private val dirtyFiles = LinkedHashSet<String>()
    private var reanchorJob: Job? = null
    private var newFileEdited = false

    private class Pending(val document: Document, val path: String, val start: Int, val oldEnd: Int)

    init {
        EditorFactory.getInstance().eventMulticaster.addDocumentListener(object : DocumentListener {
            override fun beforeDocumentChange(event: DocumentEvent) = before(event)
            override fun documentChanged(event: DocumentEvent) = after(event)
        }, this)
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(FileDocumentManagerListener.TOPIC, object : FileDocumentManagerListener {
            override fun beforeFileContentReload(file: VirtualFile, document: Document) {
                reloading += document
            }

            override fun fileContentReloaded(file: VirtualFile, document: Document) {
                reloading -= document
            }
        })
    }

    /** Runs [block] without counting its document changes as own edits (the plugin's own changes). */
    fun <T> untracked(block: () -> T): T {
        suppressed++
        try {
            return block()
        } finally {
            suppressed--
        }
    }

    /** Follows the open review: a different tour starts with no own edits. */
    internal fun onStateChanged() {
        val session = service.session
        val loaded = service.loaded
        if (session == null || loaded == null) {
            reset(null)
            return
        }
        if (tourId == loaded.tour.id) return
        reset(loaded.tour.id)
        val ranges = loaded.tour.steps.associate { it.id to session.currentRange(it) }
        tracker = OwnEditTracker(loaded.tour, ranges, loaded.revisions.after == Revision.WorkTree)
    }

    private fun reset(id: String?) {
        tourId = id
        tracker = null
        dirtyFiles.clear()
        reanchorJob?.cancel()
    }

    /** Own edits of the open review, for the summary (EDT). */
    fun ownEdits(): List<OwnEdit> {
        val session = service.session ?: return emptyList()
        val tracker = tracker ?: return emptyList()
        val edited = session.tour.steps.filter { session.stepState(it.id).editedByUser }.map { it.id }
        return tracker.edits(::currentLines, edited)
    }

    /** Own edits as a unified diff for the remarks prompt, or `null` (EDT). */
    fun ownEditsDiff(): String? = tracker?.diff(::currentLines)

    /** True when the reviewer changed code during this review. */
    fun hasOwnEdits(): Boolean = ownEdits().isNotEmpty()

    // ---- document events -------------------------------------------------------------------------

    private fun before(event: DocumentEvent) {
        pending = null
        val tracker = tracker ?: return
        if (suppressed > 0 || event.document in reloading) return
        val path = trackedPath(event.document) ?: return
        val document = event.document
        if (tracker.beforeChange(path) { TextLines.split(document.immutableCharSequence.toString()) }) newFileEdited = true
        pending = Pending(document, path, line(document, event.offset), line(document, event.offset + event.oldLength))
    }

    private fun after(event: DocumentEvent) {
        val change = pending?.takeIf { it.document === event.document } ?: return
        pending = null
        val tracker = tracker ?: return
        val session = service.session ?: return
        val touched = tracker.changed(change.path, change.start, change.oldEnd, line(event.document, event.offset + event.newLength))
        touched.filterNot { session.stepState(it).reverted }.forEach(session::markEditedByUser)
        dirtyFiles += change.path
        scheduleReanchor()
    }

    private fun scheduleReanchor() {
        reanchorJob?.cancel()
        reanchorJob = cs.launch(Dispatchers.EDT) {
            delay(REANCHOR_DELAY_MS)
            reanchor()
        }
    }

    /** Technical analysis §6.3: after document changes, re-hash and re-anchor the steps of the edited files. */
    private fun reanchor() {
        val session = service.session ?: return
        val loaded = service.loaded ?: return
        val tracker = tracker ?: return
        val files = dirtyFiles.toList()
        dirtyFiles.clear()
        if (loaded.revisions.after == Revision.WorkTree) {
            for (path in files) {
                val lines = currentLines(path) ?: continue
                for (step in session.tour.steps.filter { it.file == path }) {
                    val state = session.stepState(step.id)
                    val hash = state.rangeHash ?: continue
                    val last = tracker.liveRange(step.id) ?: session.currentRange(step)
                    val result = StepAnchor.locate(lines, last, step.anchor, hash, state.anchorOffset)
                    val stale = result.status == AnchorStatus.STALE
                    val offset = if (stale) state.anchorOffset else StepAnchor.anchorOffset(lines, result.range, step.anchor)
                    tracker.setRange(step.id, result.range)
                    if (result.range != state.currentRange || stale != state.stale || offset != state.anchorOffset) {
                        session.updateAnchor(step.id, result.range, null, offset, stale)
                    }
                }
            }
        }
        if (newFileEdited) {
            newFileEdited = false
            service.publish()
        }
    }

    // ---- helpers ---------------------------------------------------------------------------------

    /** Repository-relative path of a project file under review, or `null` for anything not tracked. */
    private fun trackedPath(document: Document): String? {
        val file = FileDocumentManager.getInstance().getFile(document) ?: return null
        if (!file.isInLocalFileSystem) return null
        val root = service.gitRoot ?: return null
        val path = runCatching { root.relativize(file.toNioPath()) }.getOrNull() ?: return null
        val relative = path.joinToString("/")
        if (relative.isEmpty() || relative.startsWith("..")) return null
        if ((IgnorePatterns.NONE + IgnorePatterns.PLUGIN_FILES).matches(relative)) return null
        return relative
    }

    /** The file as it is now: the open document (unsaved edits count), else the disk; `null` if deleted. */
    private fun currentLines(path: String): List<String>? {
        val nio = service.gitRoot?.resolve(path) ?: return null
        val file = LocalFileSystem.getInstance().findFileByNioFile(nio)
        file?.let { FileDocumentManager.getInstance().getCachedDocument(it) }?.let { return TextLines.split(it.immutableCharSequence.toString()) }
        return if (Files.isRegularFile(nio)) TextLines.split(Files.readString(nio)) else null
    }

    private fun line(document: Document, offset: Int): Int = document.getLineNumber(offset.coerceIn(0, document.textLength)) + 1

    override fun dispose() = Unit

    companion object {
        const val REANCHOR_DELAY_MS = 300L

        fun getInstance(project: Project): EditTracker = project.service()
    }
}

/** Registered in plugin.xml so the tracker follows the review. */
class EditTrackerListener(private val project: Project) : ReviewTourListener {
    override fun stateChanged() = EditTracker.getInstance(project).onStateChanged()
}
