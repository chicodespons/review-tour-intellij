package dev.dedycker.reviewtour.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.SimpleListCellRenderer
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.popup.list.GroupedItemsListRenderer
import com.intellij.openapi.ui.popup.ListItemDescriptorAdapter
import com.intellij.util.ui.JBUI
import dev.dedycker.reviewtour.ReviewTourBundle.message
import dev.dedycker.reviewtour.ReviewTourService
import dev.dedycker.reviewtour.ScopeLabels
import dev.dedycker.reviewtour.claude.ClaudeService
import dev.dedycker.reviewtour.core.RemarkType
import dev.dedycker.reviewtour.core.ReviewItem
import dev.dedycker.reviewtour.core.ReviewSession
import dev.dedycker.reviewtour.core.StepKind
import dev.dedycker.reviewtour.core.StepStatus
import dev.dedycker.reviewtour.editor.RevertService
import dev.dedycker.reviewtour.editor.SideBySideDiff
import dev.dedycker.reviewtour.editor.TourNavigator
import dev.dedycker.reviewtour.storage.LoadedTour
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.swing.JComponent
import javax.swing.JProgressBar
import javax.swing.ListSelectionModel

/** Screen 2 (functional analysis §5): header, navigation, step list, step detail and actions. */
class StepPanel(
    private val project: Project,
    private val loaded: LoadedTour,
    private val session: ReviewSession,
    private val ui: ReviewTourService.UiState,
) {
    private val service = ReviewTourService.getInstance(project)

    val component: JComponent = panel {
        header()
        navigation()
        stepList()
        separator()
        when (val item = session.current) {
            is ReviewItem.StepItem -> stepDetail(item)
            is ReviewItem.UncoveredItem -> uncoveredDetail(item)
            null -> Unit
        }
    }.apply { border = JBUI.Borders.empty(8) }

    // ---- header and navigation ---------------------------------------------------------------------

    private fun Panel.header() {
        val summary = session.summary()
        row { label(session.tour.title).bold() }
        row {
            comment(message("step.header", ScopeLabels.label(session.tour.scope), session.stepCount, ScopeLabels.comparison(session.tour.scope)))
        }
        row {
            cell(JProgressBar(0, maxOf(summary.totalSteps, 1)).apply { value = summary.reviewedSteps }).align(AlignX.FILL)
        }
        row { comment(message("step.progress", summary.reviewedSteps, summary.totalSteps)) }
    }

    private fun Panel.navigation() {
        row {
            button(message("action.prev")) { session.previous() }.enabled(session.currentIndex > 0)
            label(position()).bold()
            button(message("action.next")) { session.next() }
            link(message("action.summary")) { session.showSummary() }
        }
    }

    private fun position(): String = when (val item = session.current) {
        is ReviewItem.StepItem -> message("step.position", item.number, session.stepCount)
        is ReviewItem.UncoveredItem -> message("step.position.uncovered", item.number, session.state.uncovered.size)
        null -> ""
    }

    // ---- step list ---------------------------------------------------------------------------------

    private fun Panel.stepList() {
        val list = JBList(session.items).apply {
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            visibleRowCount = minOf(session.items.size, 10).coerceAtLeast(1)
            cellRenderer = GroupedItemsListRenderer(ItemDescriptor())
            selectedIndex = session.currentIndex
            addListSelectionListener { e ->
                if (!e.valueIsAdjusting && selectedIndex >= 0 && selectedIndex != session.currentIndex) session.goTo(selectedIndex)
            }
        }
        row { cell(list).align(Align.FILL) }
    }

    private inner class ItemDescriptor : ListItemDescriptorAdapter<ReviewItem>() {
        private val multipleFlows = session.tour.flows.size > 1

        override fun getTextFor(value: ReviewItem): String = when (value) {
            is ReviewItem.StepItem -> buildString {
                append(glyph(value)).append(' ').append(value.number).append("  ").append(value.step.title)
                if (value.step.kind == StepKind.CONTEXT) append(" · ").append(message("step.kind.context.lower"))
            }
            is ReviewItem.UncoveredItem -> {
                val r = value.hunk.displayRange
                "${if (session.isReviewed(value)) "✓" else "⚠"}  ${value.hunk.file}:${r.start}"
            }
        }

        override fun getTooltipFor(value: ReviewItem): String? = (value as? ReviewItem.StepItem)?.step?.file

        override fun hasSeparatorAboveOf(value: ReviewItem): Boolean = getCaptionAboveOf(value) != null

        override fun getCaptionAboveOf(value: ReviewItem): String? {
            val index = session.items.indexOf(value)
            val previous = session.items.getOrNull(index - 1)
            return when (value) {
                is ReviewItem.StepItem ->
                    if (multipleFlows && (previous !is ReviewItem.StepItem || previous.flow.id != value.flow.id)) value.flow.title else null
                is ReviewItem.UncoveredItem -> if (previous !is ReviewItem.UncoveredItem) message("step.uncovered.caption") else null
            }
        }

        private fun glyph(item: ReviewItem.StepItem): String {
            val state = session.stepState(item.step.id)
            return when {
                item == session.current -> "●"
                session.isFileMissing(item.step) -> "✗"
                state.reverted -> "↺"
                state.editedByUser -> "✎"
                state.stale -> "⚠"
                state.status == StepStatus.REVIEWED -> "✓"
                else -> "○"
            }
        }
    }

    // ---- step detail -------------------------------------------------------------------------------

    private fun Panel.stepDetail(item: ReviewItem.StepItem) {
        val step = item.step
        val state = session.stepState(step.id)
        val range = session.currentRange(step)

        row {
            label(if (step.kind == StepKind.CHANGE) message("step.kind.change") else message("step.kind.context")).bold()
            link("${step.file} · ${range.start}-${range.end}") { TourNavigator.getInstance(project).showCurrent(focusEditor = true) }
        }
        if (session.isFileMissing(step)) warning(message("step.warning.fileMissing"))
        if (state.reverted) row { comment(message("step.reverted")) }
        if (state.stale && !state.editedByUser && !state.reverted) warning(message("step.warning.stale"))
        if (session.hasNoChange(step) && !state.reverted) warning(message("step.warning.noChange"))

        if (step.kind == StepKind.CHANGE) {
            field(message("step.field.what"), step.what)
            field(message("step.field.why"), step.why)
            field(message("step.field.before"), step.before)
        } else {
            field(message("step.field.explanation"), step.explanation)
        }

        row {
            if (step.kind == StepKind.CHANGE) {
                val reviewed = state.status == StepStatus.REVIEWED
                button(if (reviewed) message("action.reviewed.undo") else message("action.reviewed")) { session.toggleReviewed(item) }
            }
            button(message("action.comment")) { openRemarkEditor(step.id) }
            button(message("action.askClaude")) { service.openQuestionEditor(step.id) }
                .enabled(ClaudeService.getInstance(project).running == null)
            button(message("action.sideBySide")) { SideBySideDiff.show(project) }
            if (step.kind == StepKind.CHANGE && !state.reverted) {
                val reason = RevertService.getInstance(project).disabledReason(session, step)
                button(message("action.revert")) { RevertService.getInstance(project).revert(step.id) }
                    .enabled(reason == null)
                    .applyToComponent { toolTipText = reason }
            }
        }

        if (ui.remarkEditorFor == step.id) remarkEditor(step.id)
        if (ui.questionFor == step.id) questionEditor(step.id)
        remarksAndQuestions(step.id)
    }

    private fun Panel.questionEditor(stepId: String) {
        val text = JBTextArea(ui.questionDraft, 2, 30).apply {
            lineWrap = true
            wrapStyleWord = true
            emptyText.text = message("step.question.placeholder")
            document.addDocumentListener(object : com.intellij.ui.DocumentAdapter() {
                override fun textChanged(e: javax.swing.event.DocumentEvent) {
                    this@StepPanel.ui.questionDraft = this@apply.text
                }
            })
        }
        row { cell(text).align(AlignX.FILL) }
        row {
            button(message("action.ask")) {
                if (text.text.isNotBlank()) {
                    val question = text.text
                    ui.questionFor = null
                    ui.questionDraft = ""
                    ClaudeService.getInstance(project).ask(stepId, question)
                }
            }
            button(message("action.cancel")) {
                ui.questionFor = null
                ui.questionDraft = ""
                service.publish()
            }
        }
        javax.swing.SwingUtilities.invokeLater { text.requestFocusInWindow() }
    }

    private fun Panel.uncoveredDetail(item: ReviewItem.UncoveredItem) {
        val range = item.hunk.displayRange
        row {
            label(message("step.uncovered.badge")).bold()
            link("${item.hunk.file} · ${range.start}-${range.end}") { TourNavigator.getInstance(project).showCurrent(focusEditor = true) }
        }
        row { comment(message("step.uncovered.explanation")) }
        row {
            button(if (session.isReviewed(item)) message("action.reviewed.undo") else message("action.reviewed")) { session.toggleReviewed(item) }
            button(message("action.sideBySide")) { SideBySideDiff.show(project) }
        }
    }

    private fun Panel.warning(text: String) {
        row { icon(AllIcons.General.Warning); label(text) }
    }

    private fun Panel.field(title: String, value: String?) {
        if (value.isNullOrBlank()) return
        row { label(title).applyToComponent { font = JBUI.Fonts.smallFont() }.bold() }.topGap(com.intellij.ui.dsl.builder.TopGap.SMALL)
        row { text(StringUtil.escapeXmlEntities(value)) }
    }

    // ---- remarks -----------------------------------------------------------------------------------

    private fun openRemarkEditor(stepId: String) = service.openRemarkEditor(stepId)

    private fun Panel.remarkEditor(stepId: String) {
        val type = ComboBox(RemarkType.entries.toTypedArray()).apply {
            renderer = SimpleListCellRenderer.create("") { remarkTypeLabel(it) }
        }
        val text = JBTextArea(ui.remarkDraft, 3, 30).apply {
            lineWrap = true
            wrapStyleWord = true
            document.addDocumentListener(object : com.intellij.ui.DocumentAdapter() {
                override fun textChanged(e: javax.swing.event.DocumentEvent) {
                    this@StepPanel.ui.remarkDraft = this@apply.text
                }
            })
        }
        row { cell(type) }
        row { cell(text).align(AlignX.FILL) }
        row {
            button(message("action.remark.add")) {
                if (text.text.isNotBlank()) {
                    ui.remarkEditorFor = null
                    ui.remarkDraft = ""
                    session.addRemark(stepId, type.item, text.text, Instant.now().truncatedTo(ChronoUnit.SECONDS).toString())
                }
            }
            button(message("action.cancel")) {
                ui.remarkEditorFor = null
                ui.remarkDraft = ""
                service.publish()
            }
        }
        // Focus the text area once it is shown
        javax.swing.SwingUtilities.invokeLater { text.requestFocusInWindow() }
    }

    private fun Panel.remarksAndQuestions(stepId: String) {
        val state = session.stepState(stepId)
        if (state.remarks.isNotEmpty()) {
            row { label(message("step.remarks")).bold() }.topGap(com.intellij.ui.dsl.builder.TopGap.SMALL)
            state.remarks.forEach { remark ->
                row {
                    text("<b>${remarkTypeLabel(remark.type)}:</b> ${StringUtil.escapeXmlEntities(remark.text)}" +
                        if (remark.sent) " <i>(${message("step.remark.sent")})</i>" else "")
                    if (!remark.sent) link(message("action.remove")) { session.removeRemark(stepId, remark.id) }
                }
            }
        }
        state.questions.forEach { q ->
            row { text("<b>${message("step.question")}:</b> ${StringUtil.escapeXmlEntities(q.question)}") }.topGap(com.intellij.ui.dsl.builder.TopGap.SMALL)
            row { text(StringUtil.escapeXmlEntities(q.answer ?: message("step.question.pending")).replace("\n", "<br>")) }
        }
    }

    companion object {
        fun remarkTypeLabel(type: RemarkType?): String = when (type) {
            RemarkType.COMMENT -> message("remark.comment")
            RemarkType.CHANGE_REQUEST -> message("remark.changeRequest")
            null -> ""
        }
    }
}

