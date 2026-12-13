package dev.upgradehints.hints

import dev.upgradehints.UpgradeHintsBundle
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
        removeStale(editor)

        editor.document.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                state.alarm.cancelAllRequests()
                state.alarm.addRequest({ refresh(editor) }, DEBOUNCE_MS)
            }
        }, disposable)

        refresh(editor)
    }

    fun detach(editor: Editor) {
        editors.remove(editor)?.let { state ->
            if (!editor.isDisposed) clear(state)
            Disposer.dispose(state.disposable)
        }
    }

    /**
     * Removes hints this plugin left in the editor before, such as those of a previous version after the
     * plugin was updated without a restart. They are recognised by class name, since the old classes come
     * from another class loader.
     */
    private fun removeStale(editor: Editor) {
        editor.inlayModel.getAfterLineEndElementsInRange(0, editor.document.textLength)
            .filter { it.renderer.javaClass.name == UpgradeHintRenderer::class.java.name }
            .forEach { Disposer.dispose(it) }
        editor.markupModel.allHighlighters
            .filter { (it.errorStripeTooltip as? String)?.contains(STRIPE_MARKER) == true }
            .forEach { it.dispose() }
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
        val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return
        val document = editor.document
        val text = document.immutableCharSequence
        val stamp = document.modificationStamp

        AppExecutorUtil.getAppExecutorService().execute {
            val analysis = Hints.analyze(file, file.name, text)
            paint(editor, stamp, analysis)

            val metadata = MetadataService.getInstance()
            val missing = analysis.keys().filter { metadata.getCached(it) == null }
            if (missing.isNotEmpty()) {
                val futures = missing.map { metadata.fetch(it) }
                CompletableFuture.allOf(*futures.toTypedArray()).whenComplete { _, _ ->
                    paint(editor, stamp, analysis)
                }
            }
        }
    }

    private fun paint(editor: Editor, stamp: Long, analysis: Analysis) {
        val lookup = analysis.lookup()
        val hints = analysis.declarations.mapNotNull { Hints.compute(it, lookup) }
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
            if (!hint.upgrades.currentExists) text += "  " + UpgradeHintsBundle.message("hint.current.not.found")

            val lineEnd = document.getLineEndOffset(line)
            editor.inlayModel.addAfterLineEndElement(lineEnd, true, UpgradeHintRenderer(text, color))
                ?.let { state.inlays += it }

            val span = hint.declaration.versionSpan
            val highlighter = editor.markupModel.addRangeHighlighter(
                span.start, span.end, HighlighterLayer.LAST, null, HighlighterTargetArea.EXACT_RANGE,
            )
            highlighter.setErrorStripeMarkColor(color)
            highlighter.errorStripeTooltip = "${hint.declaration.label}:$STRIPE_MARKER" + UpgradeHintsBundle.message("stripe.tooltip", type.displayName, version)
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

    /** Takes the hints away when the project closes or the plugin is unloaded. */
    override fun dispose() {
        val states = editors.entries.toList()
        editors.clear()
        val removeAll = Runnable {
            states.filterNot { it.key.isDisposed }.forEach { clear(it.value) }
        }
        val app = ApplicationManager.getApplication()
        if (app.isDispatchThread) removeAll.run() else app.invokeAndWait(removeAll)
    }

    companion object {
        private const val DEBOUNCE_MS = 500

        /** Marks our scrollbar tooltips (a narrow no-break space) so stale ones can be found. */
        private const val STRIPE_MARKER = "\u202F"

        fun getInstance(project: Project): UpgradeHintsManager = project.service()

        fun refreshAllProjects() {
            ProjectManager.getInstance().openProjects
                .filterNot { it.isDisposed }
                .forEach { getInstance(it).refreshAll() }
        }
    }
}
