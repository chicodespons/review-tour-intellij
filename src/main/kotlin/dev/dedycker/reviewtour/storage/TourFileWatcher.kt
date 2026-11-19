package dev.dedycker.reviewtour.storage

import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import dev.dedycker.reviewtour.ReviewTourBundle.message
import dev.dedycker.reviewtour.ReviewTourService
import dev.dedycker.reviewtour.ScopeLabels
import dev.dedycker.reviewtour.core.DecodeResult
import dev.dedycker.reviewtour.ui.ReviewTourPanel
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * Detects new or changed tour files in `.claude/review-tours/` (FR-05) and offers to open them with a
 * balloon. Tours the plugin is generating itself are opened directly instead ([suppress]).
 */
class TourFileWatcher(private val project: Project) : BulkFileListener {

    override fun after(events: List<VFileEvent>) {
        if (project.isDisposed) return
        val service = ReviewTourService.getInstance(project)
        val dir = service.repository.toursDir
        val tours = events.filter { it is VFileCreateEvent || it is VFileContentChangeEvent || it is VFileMoveEvent }
            .mapNotNull { event -> event.path.let { runCatching { Path.of(it) }.getOrNull() } }
            .filter { it.parent == dir && service.repository.isTourFile(it) }
            .distinct()
        if (tours.isEmpty()) return
        ApplicationManager.getApplication().executeOnPooledThread { tours.forEach { onTourFile(service, it) } }
    }

    private fun onTourFile(service: ReviewTourService, file: Path) {
        if (project in suppressed) return
        if (service.loaded?.file == file) return
        val tour = (runCatching { service.repository.readTour(file) }.getOrNull() as? DecodeResult.Ok)?.value
        val content = if (tour != null) {
            message("notification.newTour.content", tour.title, tour.steps.size, ScopeLabels.label(tour.scope))
        } else {
            file.fileName.toString()
        }
        NotificationGroupManager.getInstance().getNotificationGroup(NOTIFICATION_GROUP)
            .createNotification(message("notification.newTour.title"), content, NotificationType.INFORMATION)
            .addAction(NotificationAction.createSimpleExpiring(message("action.open")) {
                ReviewTourPanel.activate(project)
                service.openTour(file)
            })
            .notify(project)
    }

    companion object {
        const val NOTIFICATION_GROUP = "Review Tour"

        private val suppressed: MutableSet<Project> = ConcurrentHashMap.newKeySet()

        /** No balloons while a plugin-started run writes tours; the plugin opens them itself. */
        fun suppress(project: Project, on: Boolean) {
            if (on) suppressed += project else suppressed -= project
        }
    }
}
