package dev.upgradehints.hints

import com.intellij.ide.ui.UISettings
import com.intellij.openapi.editor.EditorCustomElementRenderer
import com.intellij.openapi.editor.Inlay
import com.intellij.openapi.editor.colors.EditorFontType
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.ui.JBColor
import dev.upgradehints.model.UpdateType
import java.awt.Color
import java.awt.Graphics
import java.awt.Rectangle

object UpgradeColors {
    private val MAJOR = JBColor(Color(0x0028A3), Color(0x578EFF))
    private val MINOR = JBColor(Color(0xA37B00), Color(0xFFC757))
    private val PATCH = JBColor(Color(0x00A329), Color(0x57FF73))
    private val PRERELEASE = JBColor(Color(0xA3007A), Color(0xFF57E3))

    fun of(type: UpdateType): JBColor = when (type) {
        UpdateType.MAJOR -> MAJOR
        UpdateType.MINOR -> MINOR
        UpdateType.PATCH -> PATCH
        UpdateType.PRERELEASE -> PRERELEASE
    }
}

/** Draws the upgrade text after the end of a line, in the editor font, colored by kind of upgrade. */
class UpgradeHintRenderer(val text: String, private val color: Color) : EditorCustomElementRenderer {

    override fun calcWidthInPixels(inlay: Inlay<*>): Int {
        val editor = inlay.editor
        val metrics = editor.contentComponent.getFontMetrics(editor.colorsScheme.getFont(EditorFontType.ITALIC))
        return metrics.stringWidth(PADDING + text)
    }

    override fun paint(inlay: Inlay<*>, g: Graphics, targetRegion: Rectangle, textAttributes: TextAttributes) {
        val editor = inlay.editor
        UISettings.setupAntialiasing(g)
        g.font = editor.colorsScheme.getFont(EditorFontType.ITALIC)
        g.color = color
        g.drawString(PADDING + text, targetRegion.x, targetRegion.y + editor.ascent)
    }

    private companion object {
        const val PADDING = "   "
    }
}
