package dev.dedycker.reviewtour.editor

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diff.DiffColors
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.colors.EditorColors
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.event.EditorMouseEvent
import com.intellij.openapi.editor.event.EditorMouseListener
import com.intellij.openapi.editor.markup.ActiveGutterRenderer
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.HighlighterTargetArea
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.ui.JBColor
import dev.dedycker.reviewtour.ui.ReviewTourPanel
import java.awt.Color
import java.awt.Graphics
import java.awt.Rectangle
import java.awt.event.MouseEvent

/**
 * Highlights, inline marker and ghost lines for the current step (technical analysis §7). Only the current
 * item is decorated; everything is removed when the item changes, the review closes or the editor goes away.
 */
@Service(Service.Level.PROJECT)
class TourEditorDecorator(private val project: Project) : Disposable {

    private var current: Disposable? = null

    /** Replaces the decorations with [decoration] in [editor]. EDT only. */
    fun decorate(editor: Editor, decoration: Decoration) {
        clear()
        if (editor.isDisposed) return
        val disposable = Disposer.newDisposable(this, "Review Tour decorations")
        current = disposable
        val document = editor.document
        val lineCount = document.lineCount

        for (highlight in decoration.highlights) {
            val start = (highlight.start - 1).coerceIn(0, maxOf(lineCount - 1, 0))
            val end = (highlight.end - 1).coerceIn(start, maxOf(lineCount - 1, 0))
            if (lineCount == 0) break
            val color = background(editor, highlight.kind)
            val highlighter = editor.markupModel.addRangeHighlighter(
                document.getLineStartOffset(start), document.getLineEndOffset(end),
                HighlighterLayer.SELECTION - 1,
                TextAttributes().apply { backgroundColor = color },
                HighlighterTargetArea.LINES_IN_RANGE,
            )
            highlighter.lineMarkerRenderer = GutterBar(barColor(editor, highlight.kind))
            Disposer.register(disposable) { if (highlighter.isValid) highlighter.dispose() }
        }

        val markerOffset = if (lineCount == 0) 0 else document.getLineStartOffset((decoration.markerLine - 1).coerceIn(0, lineCount - 1))
        val marker = editor.inlayModel.addBlockElement(markerOffset, false, true, MARKER_PRIORITY, MarkerInlayRenderer(decoration.markerText))
        if (marker != null) Disposer.register(disposable, marker)

        val deleted = background(editor, null)
        for (ghost in decoration.ghosts) {
            val pastEnd = ghost.line > lineCount
            val line = (ghost.line - 1).coerceIn(0, maxOf(lineCount - 1, 0))
            val offset = if (lineCount == 0) 0 else if (pastEnd) document.getLineEndOffset(line) else document.getLineStartOffset(line)
            val inlay = editor.inlayModel.addBlockElement(offset, pastEnd, !pastEnd, GHOST_PRIORITY, GhostLinesRenderer(ghost.text, deleted))
            if (inlay != null) Disposer.register(disposable, inlay)
        }

        editor.addEditorMouseListener(object : EditorMouseListener {
            override fun mouseClicked(event: EditorMouseEvent) {
                if (marker != null && event.inlay == marker) ReviewTourPanel.activate(project, focus = true)
            }
        }, disposable)
    }

    fun clear() {
        current?.let(Disposer::dispose)
        current = null
    }

    override fun dispose() = clear()

    private fun background(editor: Editor, kind: LineKind?): Color? {
        val key = when (kind) {
            LineKind.ADDED -> DiffColors.DIFF_INSERTED
            LineKind.MODIFIED -> DiffColors.DIFF_MODIFIED
            LineKind.CONTEXT -> CONTEXT_STEP
            null -> DiffColors.DIFF_DELETED
        }
        return editor.colorsScheme.getAttributes(key)?.backgroundColor
            ?: if (kind == LineKind.CONTEXT) CONTEXT_FALLBACK else null
    }

    private fun barColor(editor: Editor, kind: LineKind): Color =
        when (kind) {
            LineKind.CONTEXT -> JBColor.GRAY
            else -> editor.colorsScheme.getAttributes(if (kind == LineKind.ADDED) DiffColors.DIFF_INSERTED else DiffColors.DIFF_MODIFIED)
                ?.let { it.errorStripeColor ?: it.backgroundColor?.darker() } ?: JBColor.GREEN
        }

    /** Bar in the gutter; clicking it brings the step into focus in the tool window. */
    private inner class GutterBar(private val color: Color) : ActiveGutterRenderer {
        override fun paint(editor: Editor, g: Graphics, r: Rectangle) {
            g.color = color
            g.fillRect(r.x, r.y, com.intellij.util.ui.JBUI.scale(3), r.height)
        }

        override fun canDoAction(editor: Editor, e: MouseEvent): Boolean = true

        override fun doAction(editor: Editor, e: MouseEvent) {
            ReviewTourPanel.activate(project, focus = true)
            e.consume()
        }

        override fun getAccessibleName(): String = dev.dedycker.reviewtour.ReviewTourBundle.message("plugin.name")
    }

    companion object {
        /** Neutral background for context steps; configurable in the colour scheme. */
        val CONTEXT_STEP: TextAttributesKey = TextAttributesKey.createTextAttributesKey("REVIEW_TOUR_CONTEXT_STEP", EditorColors.FOLDED_TEXT_ATTRIBUTES)
        private val CONTEXT_FALLBACK = JBColor(Color(0xEDEFF2), Color(0x393B40))
        private const val MARKER_PRIORITY = 1000
        private const val GHOST_PRIORITY = 900

        fun getInstance(project: Project): TourEditorDecorator = project.service()
    }
}
