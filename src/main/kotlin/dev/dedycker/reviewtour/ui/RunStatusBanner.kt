package dev.dedycker.reviewtour.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import dev.dedycker.reviewtour.ReviewTourBundle.message
import dev.dedycker.reviewtour.claude.ClaudeService
import java.awt.datatransfer.StringSelection
import javax.swing.JComponent

/**
 * Top of the tool window while Claude runs ("Claude is building the tour… Cancel") or after a run failed
 * (error with Retry and the command to open the session in a terminal, technical analysis §9).
 */
object RunStatusBanner {

    fun create(project: Project): JComponent? {
        val claude = ClaudeService.getInstance(project)
        val running = claude.running
        val error = claude.lastError
        if (running == null && error == null) return null
        return panel {
            if (running != null) {
                row {
                    icon(AnimatedIcon.Default.INSTANCE)
                    label(running.progress)
                    link(message("action.cancel")) { claude.cancel() }
                }
            } else if (error != null) {
                row {
                    icon(AllIcons.General.Error)
                    text(StringUtil.escapeXmlEntities(error.message).replace("\n", "<br>"))
                }
                row {
                    error.retry?.let { retry -> link(message("action.retry")) { retry() } }
                    error.sessionId?.let { id ->
                        link(message("claude.copyResume")) {
                            CopyPasteManager.getInstance().setContents(StringSelection("claude --resume $id"))
                        }.comment(message("claude.copyResume.comment"))
                    }
                    link(message("action.dismiss")) { claude.dismissError() }
                }
            }
        }.apply { border = JBUI.Borders.compound(JBUI.Borders.customLineBottom(JBUI.CurrentTheme.ToolWindow.borderColor()), JBUI.Borders.empty(6, 8)) }
    }
}
