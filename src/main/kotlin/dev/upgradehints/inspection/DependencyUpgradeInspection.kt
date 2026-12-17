package dev.upgradehints.inspection

import dev.upgradehints.UpgradeHintsBundle
import com.intellij.codeInsight.daemon.HighlightDisplayKey
import com.intellij.codeInspection.InspectionManager
import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.LocalQuickFix
import com.intellij.codeInspection.ProblemDescriptor
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.openapi.progress.util.ProgressIndicatorUtils
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.profile.codeInspection.InspectionProjectProfileManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import dev.upgradehints.hints.Hint
import dev.upgradehints.hints.Hints
import dev.upgradehints.repo.FetchKey
import dev.upgradehints.model.UpdateType
import dev.upgradehints.parse.DependencyFiles
import dev.upgradehints.repo.MetadataService
import dev.upgradehints.settings.UpgradeHintsSettings
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Reports every dependency with a newer version as a problem, so the upgrades show up wherever the
 * IDE's problems go: the Problems view, Code | Inspect Code, Qodana, and tools that read file problems
 * (such as AI agents using the IDE's MCP server). The editor hints are drawn separately and stay as they are.
 */
class DependencyUpgradeInspection : LocalInspectionTool() {

    override fun checkFile(file: PsiFile, manager: InspectionManager, isOnTheFly: Boolean): Array<ProblemDescriptor>? {
        val fileName = file.name
        if (!DependencyFiles.isDependencyFile(fileName)) return null
        val analysis = Hints.analyze(file.virtualFile ?: file.originalFile.virtualFile, fileName, file.viewProvider.contents)
        if (analysis.declarations.isEmpty()) return null

        awaitMetadata(analysis.keys())

        val lookup = analysis.lookup()
        val textLength = file.textLength
        // Without the warning the editor keeps only the quick fixes (Alt+Enter). Inspect Code and
        // Qodana still report the upgrades, since they skip problems marked as information.
        val highlight = if (isOnTheFly && !UpgradeHintsSettings.getInstance().state.reportAsWarning) {
            ProblemHighlightType.INFORMATION
        } else {
            ProblemHighlightType.GENERIC_ERROR_OR_WARNING
        }
        return analysis.declarations
            .mapNotNull { Hints.compute(it, lookup) }
            .filter { !it.upgrades.isEmpty && it.declaration.versionSpan.end <= textLength }
            .map { hint ->
                val span = hint.declaration.versionSpan
                manager.createProblemDescriptor(
                    file,
                    TextRange(span.start, span.end),
                    message(hint),
                    highlight,
                    isOnTheFly,
                    *fixes(hint).toTypedArray(),
                )
            }
            .toTypedArray()
    }

    /**
     * Waits for versions not cached yet. The wait checks for cancellation, so typing interrupts it
     * at once, and the results are cached for the next pass. Usually the editor has loaded them already.
     */
    private fun awaitMetadata(keys: List<FetchKey>) {
        val metadata = MetadataService.getInstance()
        val missing = keys.filter { metadata.getCached(it) == null }
        if (missing.isEmpty()) return
        val all = CompletableFuture.allOf(*missing.map { metadata.fetch(it) }.toTypedArray())
            .completeOnTimeout(null, WAIT_SECONDS, TimeUnit.SECONDS)
        ProgressIndicatorUtils.awaitWithCheckCanceled(all)
    }

    private fun message(hint: Hint): String {
        val upgrades = UpdateType.entries.mapNotNull { type -> hint.upgrades[type]?.let { "${type.displayName} $it" } }.joinToString(", ")
        val message = if (hint.upgrades.currentExists) {
            UpgradeHintsBundle.message("inspection.message", hint.declaration.label, upgrades)
        } else {
            UpgradeHintsBundle.message("inspection.message.not.found", hint.declaration.label, upgrades, hint.declaration.version)
        }
        val held = hint.heldBack ?: return message
        return message + "; " + UpgradeHintsBundle.message("hint.held.back", held.version, Hints.names(held.blockers))
    }

    private fun fixes(hint: Hint): List<LocalQuickFix> =
        UpdateType.entries.mapNotNull { type ->
            hint.upgrades[type]?.let { UpgradeVersionFix(hint.declaration.label, hint.declaration.version, it, type) }
        }

    companion object {
        const val SHORT_NAME = "DependencyUpgradeAvailable"
        private const val WAIT_SECONDS = 10L

        fun isEnabled(project: Project, file: PsiFile): Boolean {
            val key = HighlightDisplayKey.find(SHORT_NAME) ?: return false
            return InspectionProjectProfileManager.getInstance(project).currentProfile.isToolEnabled(key, file)
        }
    }
}


/** Replaces the version the problem points at, if it is still the one that was reported. */
class UpgradeVersionFix(
    private val label: String,
    private val from: String,
    private val to: String,
    private val type: UpdateType,
) : LocalQuickFix {

    override fun getName(): String = UpgradeHintsBundle.message("intention.upgrade.text", label, to, type.displayName)

    override fun getFamilyName(): String = UpgradeHintsBundle.message("intention.upgrade.family", type.displayName)

    override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
        val file = descriptor.psiElement?.containingFile ?: return
        val range = descriptor.textRangeInElement ?: return
        val document = PsiDocumentManager.getInstance(project).getDocument(file) ?: return
        if (range.endOffset > document.textLength || document.getText(range) != from) return
        document.replaceString(range.startOffset, range.endOffset, to)
        PsiDocumentManager.getInstance(project).commitDocument(document)
    }
}
