package dev.dedycker.reviewtour.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBList
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import dev.dedycker.reviewtour.ReviewTourBundle.message
import dev.dedycker.reviewtour.ReviewTourService
import dev.dedycker.reviewtour.storage.TourSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.ListSelectionModel

/** Screen 1 (functional analysis §4): choose a scope, generate a tour, or resume a recent one. */
class StartPanel(private val project: Project, parent: Disposable) {

    private val service = ReviewTourService.getInstance(project)
    private val recentModel = DefaultListModel<TourSummary>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.EDT)

    private val recentList = JBList(recentModel).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        emptyText.text = message("start.recent.empty")
        cellRenderer = object : ColoredListCellRenderer<TourSummary>() {
            override fun customizeCellRenderer(list: JList<out TourSummary>, value: TourSummary, index: Int, selected: Boolean, hasFocus: Boolean) {
                append(value.tour.title)
                append("  ")
                append(service.describe(value), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                border = JBUI.Borders.empty(3, 0)
            }
        }
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val index = locationToIndex(e.point)
                if (index >= 0 && getCellBounds(index, index)?.contains(e.point) == true) service.openTour(recentModel[index].file)
            }
        })
    }

    val component: JComponent = panel {
        GeneratePanel(project, parent).build(this)
        group(message("start.recent")) {
            row { cell(recentList).align(Align.FILL) }
        }
    }.apply { border = JBUI.Borders.empty(8) }

    init {
        Disposer.register(parent) { scope.cancel() }
        scope.launch {
            val tours = withContext(Dispatchers.IO) { service.recentTours() }
            recentModel.clear()
            tours.forEach(recentModel::addElement)
        }
    }
}
