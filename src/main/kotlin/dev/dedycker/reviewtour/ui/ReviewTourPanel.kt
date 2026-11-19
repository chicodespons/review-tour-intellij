package dev.dedycker.reviewtour.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import dev.dedycker.reviewtour.ReviewTourListener
import dev.dedycker.reviewtour.ReviewTourService
import java.awt.BorderLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ScrollPaneConstants

/**
 * Root of the tool window. Re-renders the screen for the current [ReviewTourService.View] on every
 * [ReviewTourListener] event. Screens only render service state and call service/session methods.
 */
class ReviewTourPanel(private val project: Project, parent: Disposable) : JPanel(BorderLayout()), Disposable {

    private val service = ReviewTourService.getInstance(project)

    private var screenDisposable: Disposable? = null

    init {
        Disposer.register(parent, this)
        project.messageBus.connect(this).subscribe(ReviewTourListener.TOPIC, ReviewTourListener { render() })
        render()
    }

    fun render() {
        screenDisposable?.let(Disposer::dispose)
        val disposable = Disposer.newDisposable(this, "Review Tour screen")
        screenDisposable = disposable

        val screen: JComponent = when (val view = service.view) {
            ReviewTourService.View.Start -> StartPanel(project, disposable).component
            is ReviewTourService.View.Loading -> MessagePanel.loading(view.file)
            is ReviewTourService.View.Failed -> MessagePanel.failed(project, view.failure)
            is ReviewTourService.View.Review ->
                if (view.session.isAtSummary) SummaryPanel(project, view.loaded, view.session).component
                else StepPanel(project, view.loaded, view.session, service.ui).component
        }
        removeAll()
        RunStatusBanner.create(project)?.let { add(it, BorderLayout.NORTH) }
        add(
            JBScrollPane(screen).apply {
                border = JBUI.Borders.empty()
                horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
            },
            BorderLayout.CENTER,
        )
        revalidate()
        repaint()
    }

    override fun dispose() = Unit

    companion object {
        /** Shows the tool window (e.g. when a tour is opened from a notification). */
        fun activate(project: Project, focus: Boolean = false) {
            ToolWindowManager.getInstance(project).getToolWindow(ReviewTourToolWindowFactory.ID)?.activate(null, focus)
        }
    }
}
