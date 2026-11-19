package dev.dedycker.reviewtour.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.JBColor
import com.intellij.ui.RoundedLineBorder
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.dsl.builder.TopGap
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import dev.dedycker.reviewtour.ReviewTourBundle.message
import dev.dedycker.reviewtour.ReviewTourService
import dev.dedycker.reviewtour.ScopeLabels
import dev.dedycker.reviewtour.core.ReviewItem
import dev.dedycker.reviewtour.core.ReviewSession
import dev.dedycker.reviewtour.storage.LoadedTour
import java.awt.BorderLayout
import java.awt.FlowLayout
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingConstants

/** Screen 3 (functional analysis §7): tiles, lists of remarks / uncovered changes / warnings, exits. */
class SummaryPanel(
    private val project: Project,
    private val loaded: LoadedTour,
    private val session: ReviewSession,
) {
    private val service = ReviewTourService.getInstance(project)
    private val summary = session.summary()

    val component: JComponent = panel {
        row {
            label(if (summary.allReviewed) message("summary.title.complete", session.tour.title) else message("summary.title", session.tour.title)).bold()
        }
        row { comment(message("step.header", ScopeLabels.label(session.tour.scope), session.stepCount, ScopeLabels.comparison(session.tour.scope))) }
        row { cell(tiles()) }
        remarks()
        uncovered()
        warnings()
        row {
            val unsent = session.unsentRemarks().size
            val claude = dev.dedycker.reviewtour.claude.ClaudeService.getInstance(project)
            button(message("action.sendRemarks", unsent)) { claude.sendRemarks() }
                .enabled(unsent > 0 && claude.running == null)
                .comment(if (unsent > 0) message("summary.sendRemarks.comment") else null)
            button(message("action.backToSteps")) { session.goTo(0) }
            button(message("action.closeReview")) { service.closeReview() }
        }.topGap(TopGap.MEDIUM)
    }.apply { border = JBUI.Borders.empty(8) }

    private fun tiles(): JComponent = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), JBUI.scale(4))).apply {
        isOpaque = false
        add(tile("${summary.reviewedSteps} / ${summary.totalSteps}", message("summary.tile.reviewed"), if (summary.reviewedSteps == summary.totalSteps) JBColor.GREEN.darker() else null))
        add(tile(summary.remarks.toString(), message("summary.tile.remarks"), null))
        add(tile(summary.editsByYou.toString(), message("summary.tile.edits"), null))
        add(tile(summary.uncovered.toString(), message("summary.tile.uncovered"), if (summary.uncoveredReviewed < summary.uncovered) JBColor.ORANGE else null))
        add(tile(summary.staleSteps.toString(), message("summary.tile.stale"), if (summary.staleSteps > 0) JBColor.ORANGE else null))
    }

    private fun tile(value: String, caption: String, accent: java.awt.Color?): JComponent = JPanel(BorderLayout()).apply {
        isOpaque = false
        border = JBUI.Borders.compound(RoundedLineBorder(accent ?: JBColor.border(), JBUI.scale(8), 1), JBUI.Borders.empty(6, 10))
        add(JLabel(value, SwingConstants.CENTER).apply { font = JBFont.h2().asBold() }, BorderLayout.CENTER)
        add(JLabel(caption, SwingConstants.CENTER).apply { font = JBUI.Fonts.smallFont(); foreground = JBColor.GRAY }, BorderLayout.SOUTH)
    }

    private fun Panel.remarks() {
        val remarks = session.remarks()
        if (remarks.isEmpty()) return
        row { label(message("summary.remarks", remarks.size)).bold() }.topGap(TopGap.MEDIUM)
        remarks.forEach { (step, remark) ->
            val number = session.items.filterIsInstance<ReviewItem.StepItem>().first { it.step.id == step.id }.number
            row {
                link(message("summary.remark.line", number, step.title, StepPanel.remarkTypeLabel(remark.type).lowercase(), remark.text)) { session.goToStep(step.id) }
            }
        }
    }

    private fun Panel.uncovered() {
        val items = session.items.withIndex().filter { it.value is ReviewItem.UncoveredItem }
        if (items.isEmpty()) return
        row { label(message("summary.uncovered", items.size)).bold() }.topGap(TopGap.MEDIUM)
        items.forEach { (index, item) ->
            val hunk = (item as ReviewItem.UncoveredItem).hunk
            row {
                link("⚠ ${hunk.file}:${hunk.displayRange.start}") { session.goTo(index) }
                if (session.isReviewed(item)) comment("✓ " + message("summary.reviewed"))
                else link(message("action.reviewed")) { session.toggleReviewed(item) }
            }
        }
    }

    private fun Panel.warnings() {
        val steps = session.items.filterIsInstance<ReviewItem.StepItem>()
        val notReviewed = steps.filter { !session.isReviewed(it) }
        val stale = steps.filter { session.stepState(it.step.id).let { s -> s.stale && !s.editedByUser } }
        val noChange = steps.filter { session.hasNoChange(it.step) }
        if (notReviewed.isEmpty() && stale.isEmpty() && noChange.isEmpty()) return
        row { label(message("summary.attention")).bold() }.topGap(TopGap.MEDIUM)
        notReviewed.forEach { item -> row { link(message("summary.notReviewed", item.number, item.step.title)) { session.goToStep(item.step.id) } } }
        stale.forEach { item -> row { link(message("summary.stale", item.number, item.step.title)) { session.goToStep(item.step.id) } } }
        noChange.forEach { item -> row { link(message("summary.noChange", item.number, item.step.title)) { session.goToStep(item.step.id) } } }
    }

    @Suppress("unused")
    private fun escape(text: String) = StringUtil.escapeXmlEntities(text)
}

