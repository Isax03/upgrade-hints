package dev.upgradehints.hints

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.editor.Inlay
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.HighlighterTargetArea
import com.intellij.openapi.editor.markup.RangeHighlighter
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.Disposer
import com.intellij.util.Alarm
import com.intellij.util.concurrency.AppExecutorUtil
import dev.upgradehints.model.Declaration
import dev.upgradehints.parse.DependencyFiles
import dev.upgradehints.repo.MetadataService
import dev.upgradehints.settings.UpgradeHintsSettings
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps the upgrade hints of every open dependency file up to date.
 *
 * A refresh parses the document, paints what the cache already knows, fetches what it does not,
 * and paints again when the fetches are done. Paints are dropped if the document changed in between:
 * the edit has scheduled a newer refresh.
 */
@Service(Service.Level.PROJECT)
class UpgradeHintsManager(private val project: Project) : Disposable {

    private class EditorState(val disposable: Disposable, val alarm: Alarm) {
        val inlays = mutableListOf<Inlay<*>>()
        val highlighters = mutableListOf<RangeHighlighter>()
    }

    private val editors = ConcurrentHashMap<Editor, EditorState>()

    fun attach(editor: Editor) {
        ApplicationManager.getApplication().assertIsDispatchThread()
        if (editor.isDisposed || editor.editorKind != EditorKind.MAIN_EDITOR || editors.containsKey(editor)) return
        val fileName = fileName(editor) ?: return
        if (!DependencyFiles.isDependencyFile(fileName)) return

        val disposable = Disposer.newDisposable("UpgradeHints editor")
        Disposer.register(this, disposable)
        val state = EditorState(disposable, Alarm(Alarm.ThreadToUse.SWING_THREAD, disposable))
        editors[editor] = state

        editor.document.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                state.alarm.cancelAllRequests()
                state.alarm.addRequest({ refresh(editor) }, DEBOUNCE_MS)
            }
        }, disposable)

        refresh(editor)
    }

    fun detach(editor: Editor) {
        editors.remove(editor)?.let { Disposer.dispose(it.disposable) }
    }

    fun refreshAll() {
        editors.keys.toList().forEach { refresh(it) }
    }

    private fun refresh(editor: Editor) {
        val state = editors[editor] ?: return
        if (editor.isDisposed) {
            detach(editor)
            return
        }
        if (!UpgradeHintsSettings.getInstance().state.enabled) {
            clear(state)
            return
        }
        val fileName = fileName(editor) ?: return
        val document = editor.document
        val text = document.immutableCharSequence
        val stamp = document.modificationStamp

        AppExecutorUtil.getAppExecutorService().execute {
            val declarations = Hints.declarations(fileName, text)
            paint(editor, stamp, declarations)

            val metadata = MetadataService.getInstance()
            val missing = declarations.flatMap { it.coordinates }.distinct().filter { metadata.getCached(it) == null }
            if (missing.isNotEmpty()) {
                val futures = missing.map { metadata.fetch(it) }
                CompletableFuture.allOf(*futures.toTypedArray()).whenComplete { _, _ ->
                    paint(editor, stamp, declarations)
                }
            }
        }
    }

    private fun paint(editor: Editor, stamp: Long, declarations: List<Declaration>) {
        val metadata = MetadataService.getInstance()
        val hints = declarations.mapNotNull { Hints.compute(it, metadata::getCached) }
        ApplicationManager.getApplication().invokeLater({
            val state = editors[editor] ?: return@invokeLater
            if (editor.isDisposed || editor.document.modificationStamp != stamp) return@invokeLater
            clear(state)
            show(editor, state, hints)
        }, project.disposed)
    }

    private fun show(editor: Editor, state: EditorState, hints: List<Hint>) {
        val settings = UpgradeHintsSettings.getInstance()
        val document = editor.document
        // At most one hint per line: the first declaration on it wins.
        val byLine = LinkedHashMap<Int, Hint>()
        for (hint in hints) {
            val span = hint.declaration.versionSpan
            if (span.end > document.textLength) continue
            byLine.putIfAbsent(document.getLineNumber(span.start), hint)
        }
        for ((line, hint) in byLine) {
            val (type, version) = hint.upgrades.best ?: continue
            val color = UpgradeColors.of(type)
            var text = settings.format(version)
            if (!hint.upgrades.currentExists) text += "  (current version not found)"

            val lineEnd = document.getLineEndOffset(line)
            editor.inlayModel.addAfterLineEndElement(lineEnd, true, UpgradeHintRenderer(text, color))
                ?.let { state.inlays += it }

            val span = hint.declaration.versionSpan
            val highlighter = editor.markupModel.addRangeHighlighter(
                span.start, span.end, HighlighterLayer.LAST, null, HighlighterTargetArea.EXACT_RANGE,
            )
            highlighter.setErrorStripeMarkColor(color)
            highlighter.errorStripeTooltip = "${hint.declaration.label}: ${type.label} upgrade to $version"
            state.highlighters += highlighter
        }
    }

    private fun clear(state: EditorState) {
        state.inlays.forEach { Disposer.dispose(it) }
        state.inlays.clear()
        state.highlighters.forEach { it.dispose() }
        state.highlighters.clear()
    }

    private fun fileName(editor: Editor): String? = FileDocumentManager.getInstance().getFile(editor.document)?.name

    override fun dispose() {
        editors.clear()
    }

    companion object {
        private const val DEBOUNCE_MS = 500

        fun getInstance(project: Project): UpgradeHintsManager = project.service()

        fun refreshAllProjects() {
            ProjectManager.getInstance().openProjects
                .filterNot { it.isDisposed }
                .forEach { getInstance(it).refreshAll() }
        }
    }
}
