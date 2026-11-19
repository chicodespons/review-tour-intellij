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
import dev.dedycker.reviewtour.claude.RunStats
import java.awt.datatransfer.StringSelection
import javax.swing.JComponent

/**
 * Top of the tool window while Claude runs ("Claude is building the tour… Cancel"), after a run failed
 * (error with Retry and the command to open the session in a terminal, technical analysis §9), and after
 * a run finished: how long it took, Claude Code's cost estimate and the model.
 */
object RunStatusBanner {

    /** "Tour generated in 1m 32s · ≈ $0.84 · opus-5-5". */
    private fun statsText(finished: ClaudeService.Finished): String {
        val stats = finished.stats
        val what = when {
            !finished.succeeded -> message("claude.stats.stopped")
            finished.kind == ClaudeService.Kind.GENERATE -> message("claude.stats.generate")
            finished.kind == ClaudeService.Kind.ASK -> message("claude.stats.ask")
            else -> message("claude.stats.remarks")
        }
        return listOfNotNull(
            "$what ${RunStats.formatDuration(stats.millis)}",
            stats.costUsd?.let { "≈ " + RunStats.formatCost(it) },
            stats.models.takeIf { it.isNotEmpty() }?.joinToString(", ") { RunStats.shortModel(it) },
        ).joinToString(" · ")
    }

    fun create(project: Project): JComponent? {
        val claude = ClaudeService.getInstance(project)
        val running = claude.running
        val error = claude.lastError
        val finished = claude.lastFinished
        if (running == null && error == null && finished == null) return null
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
            if (running == null && finished != null) {
                row {
                    if (error == null) icon(if (finished.succeeded) AllIcons.General.InspectionsOK else AllIcons.General.Information)
                    label(statsText(finished))
                        .applyToComponent { toolTipText = message("claude.stats.tooltip") }
                    if (error == null) link(message("action.dismiss")) { claude.dismissFinished() }
                }
            }
        }.apply { border = JBUI.Borders.compound(JBUI.Borders.customLineBottom(JBUI.CurrentTheme.ToolWindow.borderColor()), JBUI.Borders.empty(6, 8)) }
    }
}
