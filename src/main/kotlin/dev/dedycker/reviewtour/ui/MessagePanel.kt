package dev.dedycker.reviewtour.ui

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
}
