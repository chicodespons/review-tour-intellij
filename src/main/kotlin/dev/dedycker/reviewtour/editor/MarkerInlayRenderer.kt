package dev.dedycker.reviewtour.editor

import com.intellij.openapi.editor.EditorCustomElementRenderer
import com.intellij.openapi.editor.Inlay
import com.intellij.openapi.editor.colors.EditorColors
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.ui.JBColor
import com.intellij.util.ui.GraphicsUtil
import com.intellij.util.ui.JBUI
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Rectangle

/** "▶ Step 3/9 · Validate the order (change)" shown above the step (technical analysis §7). */
class MarkerInlayRenderer(private val text: String) : EditorCustomElementRenderer {

    override fun calcWidthInPixels(inlay: Inlay<*>): Int {
        val metrics = inlay.editor.contentComponent.getFontMetrics(inlay.editor.colorsScheme.getFont(EditorFontType.BOLD))
        return metrics.stringWidth(text) + JBUI.scale(PADDING * 2)
    }

    override fun calcHeightInPixels(inlay: Inlay<*>): Int = inlay.editor.lineHeight + JBUI.scale(4)

    override fun paint(inlay: Inlay<*>, g: Graphics, targetRegion: Rectangle, textAttributes: TextAttributes) {
        val editor = inlay.editor
        val g2 = g.create() as Graphics2D
        try {
            GraphicsUtil.setupAAPainting(g2)
            val font = editor.colorsScheme.getFont(EditorFontType.BOLD)
            g2.font = font
            val accent = editor.colorsScheme.getColor(EditorColors.SELECTION_BACKGROUND_COLOR) ?: JBColor.BLUE
            val box = Rectangle(targetRegion.x, targetRegion.y + JBUI.scale(1), calcWidthInPixels(inlay), targetRegion.height - JBUI.scale(3))
            val arc = JBUI.scale(8)
            g2.color = accent
            g2.fillRoundRect(box.x, box.y, box.width, box.height, arc, arc)
            g2.color = editor.colorsScheme.defaultForeground
            val metrics = g2.fontMetrics
            g2.drawString(text, box.x + JBUI.scale(PADDING), box.y + (box.height - metrics.height) / 2 + metrics.ascent)
        } finally {
            g2.dispose()
        }
    }

    private companion object {
        const val PADDING = 8
    }
}
