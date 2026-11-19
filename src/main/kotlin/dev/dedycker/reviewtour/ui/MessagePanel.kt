package dev.dedycker.reviewtour.ui

import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import dev.dedycker.reviewtour.ReviewTourBundle.message
import dev.dedycker.reviewtour.ReviewTourService
import dev.dedycker.reviewtour.claude.ClaudeService
import dev.dedycker.reviewtour.storage.LoadResult
import java.nio.file.Path
import javax.swing.JComponent

/** Loading and error screens (functional analysis §9: invalid tour → error with line and field). */
object MessagePanel {

    fun loading(file: Path): JComponent = panel {
        row { label(message("loading.tour", file.fileName.toString())) }
    }.apply { border = JBUI.Borders.empty(8) }

    fun failed(project: Project, failure: LoadResult.Failed): JComponent {
        val service = ReviewTourService.getInstance(project)
        if (failure.reason == LoadResult.Reason.OTHER_FOLDER) return otherFolder(service, failure)
        return panel {
            row { label(failure.message).bold() }
            row { comment(failure.file.fileName.toString()) }
            failure.details.forEach { detail ->
                row { text(StringUtil.escapeXmlEntities(detail)) }
            }
            row {
                button(message("action.back")) { service.closeReview() }
                button(message("action.retry")) { service.reload() }
                if (failure.reason != LoadResult.Reason.GIT_ERROR) {
                    button(message("action.regenerate")) { ClaudeService.getInstance(project).regenerate(failure) }
                        .enabled(ClaudeService.getInstance(project).running == null)
                }
            }
        }.apply { border = JBUI.Borders.empty(8) }
    }

    /** Functional analysis §9: "This tour belongs to <folder>" with an *Open project* button. */
    private fun otherFolder(service: ReviewTourService, failure: LoadResult.Failed): JComponent {
        val folder = failure.details.first()
        return panel {
            row { label(message("tour.otherFolder", folder)).bold() }
            row { comment(message("tour.otherFolder.comment")) }
            row {
                button(message("action.back")) { service.closeReview() }
                button(message("action.openProject")) {
                    service.closeReview()
                    ProjectUtil.openOrImport(Path.of(folder), null, true)
                }
            }
        }.apply { border = JBUI.Borders.empty(8) }
    }
}
