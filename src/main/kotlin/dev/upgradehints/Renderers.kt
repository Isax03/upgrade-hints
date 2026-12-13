package dev.upgradehints

import com.intellij.ui.SimpleListCellRenderer
import javax.swing.JList

/** A list renderer showing [text] of each item; the `SimpleListCellRenderer.create` factories are deprecated. */
fun <T : Any> textRenderer(text: (T) -> String): SimpleListCellRenderer<T> =
    object : SimpleListCellRenderer<T>() {
        override fun customize(list: JList<out T>, value: T?, index: Int, selected: Boolean, hasFocus: Boolean) {
            this.text = value?.let(text) ?: ""
        }
    }
