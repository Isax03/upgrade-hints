package dev.upgradehints.hints

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity

/** Attaches the hints to each dependency file editor as it opens. */
class UpgradeHintsEditorListener : EditorFactoryListener {
    override fun editorCreated(event: EditorFactoryEvent) {
        val project = event.editor.project ?: return
        if (project.isDisposed) return
        UpgradeHintsManager.getInstance(project).attach(event.editor)
    }

    override fun editorReleased(event: EditorFactoryEvent) {
        val project = event.editor.project ?: return
        if (project.isDisposed) return
        UpgradeHintsManager.getInstance(project).detach(event.editor)
    }
}

/** Picks up editors that were already open when the plugin was installed or enabled. */
class UpgradeHintsStartup : ProjectActivity {
    override suspend fun execute(project: Project) {
        ApplicationManager.getApplication().invokeLater({
            val manager = UpgradeHintsManager.getInstance(project)
            EditorFactory.getInstance().allEditors
                .filter { it.project == project }
                .forEach { manager.attach(it) }
        }, project.disposed)
    }
}
