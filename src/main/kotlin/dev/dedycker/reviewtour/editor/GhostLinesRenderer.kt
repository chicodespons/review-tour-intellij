package dev.dedycker.reviewtour.editor

import com.intellij.openapi.editor.EditorCustomElementRenderer
import com.intellij.openapi.editor.Inlay
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.ui.JBColor
import com.intellij.util.ui.GraphicsUtil
import java.awt.Color
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.font.TextAttribute

/**
 * Removed lines painted where they used to be: editor font, struck through, on the deleted-lines background.
 * Not part of the document, so they can't be edited or copied by accident (technical analysis §7).
 */
class GhostLinesRenderer(lines: List<String>, private val background: Color?) : EditorCustomElementRenderer {

    private val lines = lines.map { it.replace("\t", "    ") }

    override fun calcWidthInPixels(inlay: Inlay<*>): Int {
        val editor = inlay.editor
        val metrics = editor.contentComponent.getFontMetrics(editor.colorsScheme.getFont(EditorFontType.PLAIN))
        val textWidth = lines.maxOfOrNull { metrics.stringWidth(it) } ?: 0
        return maxOf(textWidth + metrics.charWidth(' '), editor.scrollingModel.visibleArea.width, 1)
    }

    override fun calcHeightInPixels(inlay: Inlay<*>): Int = inlay.editor.lineHeight * lines.size.coerceAtLeast(1)

    override fun paint(inlay: Inlay<*>, g: Graphics, targetRegion: Rectangle, textAttributes: TextAttributes) {
        val editor = inlay.editor
        val g2 = g.create() as Graphics2D
        try {
            GraphicsUtil.setupAAPainting(g2)
            g2.color = background ?: DELETED_FALLBACK
            g2.fillRect(targetRegion.x, targetRegion.y, targetRegion.width, targetRegion.height)

            val base = editor.colorsScheme.getFont(EditorFontType.PLAIN)
            g2.font = base.deriveFont(mapOf(TextAttribute.STRIKETHROUGH to TextAttribute.STRIKETHROUGH_ON))
            g2.color = JBColor.GRAY
            val ascent = editor.ascent
            // Line up with the document text: start at the editor's text origin.
            val x = editor.contentComponent.insets.left + editor.insets.left
            lines.forEachIndexed { i, line ->
                g2.drawString(line, maxOf(targetRegion.x, x), targetRegion.y + i * editor.lineHeight + ascent)
            }
        } finally {
            g2.dispose()
        }
    }

    private companion object {
        val DELETED_FALLBACK = JBColor(Color(0xFADBD8), Color(0x5A3030))
    }
}
