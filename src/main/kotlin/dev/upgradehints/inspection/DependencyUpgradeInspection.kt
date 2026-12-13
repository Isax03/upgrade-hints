package dev.upgradehints.inspection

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
import dev.upgradehints.model.Coordinate
import dev.upgradehints.model.UpdateType
import dev.upgradehints.parse.DependencyFiles
import dev.upgradehints.repo.MetadataService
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
        val declarations = Hints.declarations(fileName, file.viewProvider.contents)
        if (declarations.isEmpty()) return null

        awaitMetadata(declarations.flatMap { it.coordinates }.distinct())

        val metadata = MetadataService.getInstance()
        val textLength = file.textLength
        return declarations
            .mapNotNull { Hints.compute(it, metadata::getCached) }
            .filter { !it.upgrades.isEmpty && it.declaration.versionSpan.end <= textLength }
            .map { hint ->
                val span = hint.declaration.versionSpan
                manager.createProblemDescriptor(
                    file,
                    TextRange(span.start, span.end),
                    message(hint),
                    ProblemHighlightType.GENERIC_ERROR_OR_WARNING,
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
    private fun awaitMetadata(coordinates: List<Coordinate>) {
        val metadata = MetadataService.getInstance()
        val missing = coordinates.filter { metadata.getCached(it) == null }
        if (missing.isEmpty()) return
        val all = CompletableFuture.allOf(*missing.map { metadata.fetch(it) }.toTypedArray())
            .completeOnTimeout(null, WAIT_SECONDS, TimeUnit.SECONDS)
        ProgressIndicatorUtils.awaitWithCheckCanceled(all)
    }

    private fun message(hint: Hint): String {
        val upgrades = UpdateType.entries.mapNotNull { type -> hint.upgrades[type]?.let { "${type.label} $it" } }
        val notFound = if (hint.upgrades.currentExists) "" else " (current version ${hint.declaration.version} not found in the repositories)"
        return "Newer version available for ${hint.declaration.label}: ${upgrades.joinToString(", ")}$notFound"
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

    override fun getName(): String = "Upgrade $label to $to (${type.label})"

    override fun getFamilyName(): String = "Upgrade dependency (${type.label})"

    override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
        val file = descriptor.psiElement?.containingFile ?: return
        val range = descriptor.textRangeInElement ?: return
        val document = PsiDocumentManager.getInstance(project).getDocument(file) ?: return
        if (range.endOffset > document.textLength || document.getText(range) != from) return
        document.replaceString(range.startOffset, range.endOffset, to)
        PsiDocumentManager.getInstance(project).commitDocument(document)
    }
}
