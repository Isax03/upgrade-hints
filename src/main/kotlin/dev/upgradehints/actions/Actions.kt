package dev.upgradehints.actions

import dev.upgradehints.UpgradeHintsBundle
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.vfs.VirtualFile
import dev.upgradehints.hints.Hint
import dev.upgradehints.hints.Hints
import dev.upgradehints.hints.UpgradeHintsManager
import dev.upgradehints.model.UpdateType
import dev.upgradehints.parse.DependencyFiles
import dev.upgradehints.settings.UpgradeHintsSettings

class ToggleUpgradeHintsAction : ToggleAction() {
    override fun update(e: AnActionEvent) {
        super.update(e)
        e.presentation.text = UpgradeHintsBundle.message("action.toggle.text")
        e.presentation.description = UpgradeHintsBundle.message("action.toggle.description")
    }

    override fun isSelected(e: AnActionEvent): Boolean = UpgradeHintsSettings.getInstance().state.enabled

    override fun setSelected(e: AnActionEvent, state: Boolean) {
        UpgradeHintsSettings.getInstance().state.enabled = state
        UpgradeHintsManager.refreshAllProjects()
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT
}

/**
 * Upgrades every dependency of the current file at once, after asking how far to go.
 * Only versions whose metadata is already loaded are touched, which is all the ones showing a hint.
 */
class UpgradeAllAction : AnAction() {
    private enum class Scope(val order: List<UpdateType>) {
        LATEST(listOf(UpdateType.MAJOR, UpdateType.MINOR, UpdateType.PATCH)),
        SAFE(listOf(UpdateType.MINOR, UpdateType.PATCH)),
        PATCH(listOf(UpdateType.PATCH)),
        ;

        val label: String get() = UpgradeHintsBundle.message("action.upgrade.all.scope.${name.lowercase()}")
    }

    override fun update(e: AnActionEvent) {
        e.presentation.text = UpgradeHintsBundle.message("action.upgrade.all.text")
        e.presentation.description = UpgradeHintsBundle.message("action.upgrade.all.description")
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE)
        e.presentation.isEnabledAndVisible =
            e.project != null && e.getData(CommonDataKeys.EDITOR) != null && file != null && DependencyFiles.isDependencyFile(file.name)
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return
        val fileName = file.name

        JBPopupFactory.getInstance()
            .createPopupChooserBuilder(Scope.entries.toList())
            .setTitle(UpgradeHintsBundle.message("action.upgrade.all.title", fileName))
            .setRenderer(com.intellij.ui.SimpleListCellRenderer.create { label, value, _ -> label.text = value.label })
            .setItemChosenCallback { scope -> apply(project, editor.document, file, scope) }
            .createPopup()
            .showInBestPositionFor(editor)
    }

    private fun apply(project: Project, document: Document, file: VirtualFile, scope: Scope) {
        val hints: List<Hint> = Hints.cachedHints(file, file.name, document)
        val edits = hints.mapNotNull { hint ->
            val version = scope.order.firstNotNullOfOrNull { hint.upgrades[it] } ?: return@mapNotNull null
            hint.declaration.versionSpan to version
        }
        if (edits.isEmpty()) return
        WriteCommandAction.runWriteCommandAction(project, UpgradeHintsBundle.message("action.upgrade.all.command"), null, {
            // From the end backwards, so earlier offsets stay valid.
            for ((span, version) in edits.sortedByDescending { it.first.start }) {
                document.replaceString(span.start, span.end, version)
            }
        })
    }
}
